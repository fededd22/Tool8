package com.example.data

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.example.model.ApkScanResult
import com.example.model.CertInfo
import com.example.model.PickedFileInfo
import com.example.model.SplitEntryInfo
import com.example.model.ZipPreFlight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

object ApkAnalyzer {

    val SUPPORTED_EXTENSIONS = setOf("apk", "apks", "apkm", "xapk")
    private val SPLIT_EXTENSIONS = setOf("apks", "apkm", "xapk")

    fun resolveDisplayName(context: Context, uri: Uri): String {
        var name: String? = null
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) name = cursor.getString(idx)
            }
        }
        if (name.isNullOrBlank()) {
            name = uri.lastPathSegment?.substringAfterLast('/') ?: "package.apk"
        }
        return name!!.replace(Regex("[\\x00-\\x1f\\x7f/\\\\]"), "").trim().ifBlank { "package.apk" }
    }

    fun resolveSizeBytes(context: Context, uri: Uri): Long {
        var size = -1L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && !cursor.isNull(idx)) size = cursor.getLong(idx)
            }
        }
        return size.coerceAtLeast(0L)
    }

    suspend fun preFlightUri(context: Context, uri: Uri): PickedFileInfo = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(context, uri)
        val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        var size = resolveSizeBytes(context, uri)
        val tempFile = File.createTempFile("preflight_", ".$ext", context.cacheDir)
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { out ->
                    input.copyTo(out)
                }
            }
            if (size <= 0L) size = tempFile.length()
            val preFlight = inspectZipPreFlight(tempFile, ext)
            PickedFileInfo(
                uri = uri,
                displayName = displayName,
                extension = ext,
                sizeBytes = size,
                preFlight = preFlight
            )
        } catch (_: Exception) {
            PickedFileInfo(
                uri = uri,
                displayName = displayName,
                extension = ext,
                sizeBytes = size,
                preFlight = ZipPreFlight(
                    isValidZip = false,
                    entryCount = 0,
                    hasManifest = false,
                    corruptEntry = null,
                    isSplitBundle = ext in SPLIT_EXTENSIONS,
                    splitApkCount = 0
                )
            )
        } finally {
            tempFile.delete()
        }
    }

    private fun inspectZipPreFlight(file: File, ext: String): ZipPreFlight {
        var entryCount = 0
        var hasManifest = false
        var splitApkCount = 0
        var hasPairip = false
        var corruptEntry: String? = null
        return try {
            ZipFile(file).use { zf ->
                val entries = zf.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    entryCount++
                    val name = entry.name
                    if (name == "AndroidManifest.xml") hasManifest = true
                    if (name.endsWith("libpairipcore.so", ignoreCase = true)) hasPairip = true
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        splitApkCount++
                        if (!hasPairip && !entry.isDirectory) {
                            runCatching {
                                zf.getInputStream(entry).use { innerStream ->
                                    ZipInputStream(innerStream).use { zis ->
                                        var inner: ZipEntry? = zis.nextEntry
                                        while (inner != null) {
                                            if (inner.name.endsWith("libpairipcore.so", ignoreCase = true)) {
                                                hasPairip = true
                                                break
                                            }
                                            inner = zis.nextEntry
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                ZipPreFlight(
                    isValidZip = entryCount > 0,
                    entryCount = entryCount,
                    hasManifest = hasManifest,
                    corruptEntry = corruptEntry,
                    isSplitBundle = ext in SPLIT_EXTENSIONS || splitApkCount > 0,
                    splitApkCount = splitApkCount,
                    hasPairip = hasPairip
                )
            }
        } catch (e: Exception) {
            ZipPreFlight(
                isValidZip = false,
                entryCount = entryCount,
                hasManifest = hasManifest,
                corruptEntry = e.message,
                isSplitBundle = ext in SPLIT_EXTENSIONS,
                splitApkCount = splitApkCount,
                hasPairip = hasPairip
            )
        }
    }

    suspend fun scanUri(context: Context, uri: Uri): ApkScanResult = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(context, uri)
        val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val tempArchive = File.createTempFile("scan_", ".$ext", context.cacheDir)
        var extractedBaseApk: File? = null
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempArchive).use { out ->
                    input.copyTo(out)
                }
            }
            val fileSize = tempArchive.length()

            var isValidZip = false
            var entryCount = 0
            var hasManifest = false
            var corruptEntry: String? = null
            var dexCount = 0
            val abiSet = linkedSetOf<String>()
            var hasFlutter = false
            var hasPairip = false
            val splits = mutableListOf<SplitEntryInfo>()

            try {
                ZipFile(tempArchive).use { zf ->
                    val entries = zf.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        entryCount++
                        val name = entry.name
                        if (name == "AndroidManifest.xml") hasManifest = true
                        if (name.startsWith("classes") && name.endsWith(".dex")) dexCount++
                        if (name.startsWith("lib/")) {
                            val parts = name.split('/')
                            if (parts.size >= 3 && parts[1].isNotBlank()) abiSet.add(parts[1])
                            if (name.endsWith("libflutter.so")) hasFlutter = true
                            if (name.endsWith("libpairipcore.so")) hasPairip = true
                        }
                        if (name.endsWith(".apk", ignoreCase = true) && !entry.isDirectory) {
                            splits += SplitEntryInfo(
                                name = name,
                                compressedBytes = entry.compressedSize.coerceAtLeast(0L),
                                uncompressedBytes = entry.size.coerceAtLeast(0L)
                            )
                            // Scan inside split APK entries for libs/dex/manifest too
                            runCatching {
                                zf.getInputStream(entry).use { innerStream ->
                                    ZipInputStream(innerStream).use { zis ->
                                        var inner: ZipEntry? = zis.nextEntry
                                        while (inner != null) {
                                            val iname = inner.name
                                            if (iname == "AndroidManifest.xml") hasManifest = true
                                            if (iname.startsWith("classes") && iname.endsWith(".dex")) dexCount++
                                            if (iname.startsWith("lib/")) {
                                                val p = iname.split('/')
                                                if (p.size >= 3 && p[1].isNotBlank()) abiSet.add(p[1])
                                                if (iname.endsWith("libflutter.so")) hasFlutter = true
                                                if (iname.endsWith("libpairipcore.so")) hasPairip = true
                                            }
                                            inner = zis.nextEntry
                                        }
                                    }
                                }
                            }
                        }
                    }
                    isValidZip = entryCount > 0
                }
            } catch (e: Exception) {
                corruptEntry = e.message ?: "Invalid ZIP archive"
            }

            // Pick target APK for PackageManager inspection
            val apkToInspect: File? = if (splits.isEmpty() && isValidZip && hasManifest) {
                tempArchive
            } else if (splits.isNotEmpty()) {
                val preferredSplit = splits.firstOrNull {
                    it.name.equals("base.apk", ignoreCase = true) ||
                        it.name.endsWith("/base.apk", ignoreCase = true)
                } ?: splits.maxByOrNull { it.uncompressedBytes }
                if (preferredSplit != null) {
                    val outBase = File.createTempFile("base_", ".apk", context.cacheDir)
                    ZipFile(tempArchive).use { zf ->
                        val entry = zf.getEntry(preferredSplit.name)
                        if (entry != null) {
                            zf.getInputStream(entry).use { input ->
                                FileOutputStream(outBase).use { out -> input.copyTo(out) }
                            }
                        }
                    }
                    extractedBaseApk = outBase
                    outBase
                } else null
            } else null

            val pkgInfo = apkToInspect?.let { readPackageArchiveInfo(context, it) }
            val appInfo = pkgInfo?.applicationInfo
            val pm = context.packageManager
            if (appInfo != null) {
                appInfo.sourceDir = apkToInspect.absolutePath
                appInfo.publicSourceDir = apkToInspect.absolutePath
            }
            val appLabel = appInfo?.let {
                runCatching { pm.getApplicationLabel(it).toString() }.getOrNull()
            }
            val versionCode = pkgInfo?.let {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) it.longVersionCode else @Suppress("DEPRECATION") it.versionCode.toLong()
            }
            val permissions = pkgInfo?.requestedPermissions?.toList().orEmpty()
            val signingCerts = pkgInfo?.let { extractSigningCerts(it) }.orEmpty()

            ApkScanResult(
                fileName = displayName,
                fileSizeBytes = fileSize,
                extension = ext,
                isValidZip = isValidZip,
                entryCount = entryCount,
                hasManifest = hasManifest,
                corruptEntry = corruptEntry,
                packageName = pkgInfo?.packageName,
                appLabel = appLabel,
                versionName = pkgInfo?.versionName,
                versionCode = versionCode,
                minSdk = appInfo?.minSdkVersion,
                targetSdk = appInfo?.targetSdkVersion,
                dexCount = dexCount,
                abis = abiSet.toList(),
                hasFlutterLib = hasFlutter,
                hasPairipLib = hasPairip,
                splitEntries = splits.sortedByDescending { it.uncompressedBytes },
                permissions = permissions,
                signingCerts = signingCerts
            )
        } finally {
            tempArchive.delete()
            extractedBaseApk?.delete()
        }
    }

    suspend fun extractSplitEntryToUri(
        context: Context,
        bundleUri: Uri,
        entryName: String,
        targetUri: Uri
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val tempBundle = File.createTempFile("bundle_", ".zip", context.cacheDir)
            try {
                context.contentResolver.openInputStream(bundleUri)?.use { input ->
                    FileOutputStream(tempBundle).use { out -> input.copyTo(out) }
                } ?: error("Cannot open bundle stream")

                ZipFile(tempBundle).use { zf ->
                    val entry = zf.getEntry(entryName) ?: error("Entry not found: $entryName")
                    zf.getInputStream(entry).use { entryIn ->
                        context.contentResolver.openOutputStream(targetUri)?.use { out ->
                            entryIn.copyTo(out)
                        } ?: error("Cannot open output destination")
                    }
                }
                Unit
            } finally {
                tempBundle.delete()
            }
        }
    }

    private fun readPackageArchiveInfo(context: Context, apkFile: File): PackageInfo? {
        val pm = context.packageManager
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val flags = (PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES).toLong()
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags))
            } else {
                @Suppress("DEPRECATION")
                val flags = PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            }
        }.getOrNull()
    }

    private fun extractSigningCerts(pkgInfo: PackageInfo): List<CertInfo> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = pkgInfo.signingInfo ?: return emptyList()
            if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners else signingInfo.signingCertificateHistory
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.signatures
        } ?: return emptyList()

        val cf = CertificateFactory.getInstance("X.509")
        val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return signatures.mapIndexedNotNull { index, sig ->
            runCatching {
                val cert = cf.generateCertificate(ByteArrayInputStream(sig.toByteArray())) as X509Certificate
                CertInfo(
                    fileName = "Signer #${index + 1}",
                    subject = cert.subjectX500Principal.name,
                    issuer = cert.issuerX500Principal.name,
                    serialHex = cert.serialNumber.toString(16).uppercase(Locale.US),
                    sigAlg = cert.sigAlgName,
                    notBefore = dateFmt.format(cert.notBefore),
                    notAfter = dateFmt.format(cert.notAfter),
                    sha1 = digestHex(cert.encoded, "SHA-1"),
                    sha256 = digestHex(cert.encoded, "SHA-256")
                )
            }.getOrNull()
        }
    }

    fun digestHex(bytes: ByteArray, algorithm: String): String {
        val digest = MessageDigest.getInstance(algorithm).digest(bytes)
        return digest.joinToString(":") { "%02X".format(it) }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.2f MB", mb)
    }
}
