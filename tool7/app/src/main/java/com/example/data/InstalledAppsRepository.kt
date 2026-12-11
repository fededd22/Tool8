package com.example.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import com.example.model.InstalledAppItem
import com.example.model.PickedFileInfo
import com.example.model.ZipPreFlight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object InstalledAppsRepository {

    suspend fun loadInstalledApps(context: Context): List<InstalledAppItem> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolves = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }

        val seen = HashSet<String>()
        val result = mutableListOf<InstalledAppItem>()

        for (ri in resolves) {
            val appInfo = ri.activityInfo?.applicationInfo ?: continue
            val pkg = appInfo.packageName ?: continue
            if (pkg == context.packageName || !seen.add(pkg)) continue

            val sourceDir = appInfo.sourceDir ?: continue
            val baseFile = File(sourceDir)
            if (!baseFile.canRead()) continue

            val splits = appInfo.splitSourceDirs?.filter { File(it).canRead() }.orEmpty()
            val totalBytes = baseFile.length() + splits.sumOf { File(it).length() }
            val label = runCatching { pm.getApplicationLabel(appInfo).toString() }.getOrDefault(pkg)
            val versionName = runCatching {
                val pInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }
                pInfo.versionName ?: "1.0"
            }.getOrDefault("1.0")
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0

            result += InstalledAppItem(
                packageName = pkg,
                appName = label,
                versionName = versionName,
                sourceDir = sourceDir,
                splitSourceDirs = splits,
                totalSizeBytes = totalBytes,
                isSystemApp = isSystem
            )
        }

        result.sortedWith(compareBy<InstalledAppItem> { it.isSystemApp }.thenBy { it.appName.lowercase() })
    }

    suspend fun extractInstalledApp(
        context: Context,
        app: InstalledAppItem
    ): Result<PickedFileInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val pickedDir = File(context.cacheDir, "picked_apps").apply {
                mkdirs()
                listFiles()?.forEach { it.delete() }
            }

            val safeLabel = app.appName.replace(Regex("[^a-zA-Z0-9._-]"), "_").trim('_').ifBlank { app.packageName }
            val safeVer = app.versionName.replace(Regex("[^a-zA-Z0-9._-]"), "_")

            val outFile: File
            val ext: String
            val preFlight: ZipPreFlight

            val hasPairip = (listOf(File(app.sourceDir)) + app.splitSourceDirs.map { File(it) }).any { split ->
                runCatching {
                    java.util.zip.ZipFile(split).use { zf ->
                        val entries = zf.entries()
                        var found = false
                        while (entries.hasMoreElements()) {
                            if (entries.nextElement().name.endsWith("libpairipcore.so", ignoreCase = true)) {
                                found = true
                                break
                            }
                        }
                        found
                    }
                }.getOrDefault(false)
            }

            if (app.splitSourceDirs.isEmpty()) {
                ext = "apk"
                outFile = File(pickedDir, "${safeLabel}_${safeVer}.apk")
                FileInputStream(app.sourceDir).use { input ->
                    FileOutputStream(outFile).use { output ->
                        input.copyTo(output)
                    }
                }
                preFlight = ZipPreFlight(
                    isValidZip = true,
                    entryCount = 1,
                    hasManifest = true,
                    corruptEntry = null,
                    isSplitBundle = false,
                    splitApkCount = 0,
                    hasPairip = hasPairip
                )
            } else {
                ext = "apks"
                outFile = File(pickedDir, "${safeLabel}_${safeVer}.apks")
                val allSplits = listOf(File(app.sourceDir)) + app.splitSourceDirs.map { File(it) }
                ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { zos ->
                    zos.setMethod(ZipOutputStream.STORED)
                    allSplits.forEachIndexed { idx, splitFile ->
                        val entryName = if (idx == 0) "base.apk" else splitFile.name
                        val crc = CRC32()
                        val buf = ByteArray(64 * 1024)
                        FileInputStream(splitFile).use { fis ->
                            var len: Int
                            while (fis.read(buf).also { len = it } != -1) {
                                crc.update(buf, 0, len)
                            }
                        }
                        val entry = ZipEntry(entryName).apply {
                            method = ZipEntry.STORED
                            size = splitFile.length()
                            compressedSize = splitFile.length()
                            this.crc = crc.value
                        }
                        zos.putNextEntry(entry)
                        FileInputStream(splitFile).use { fis ->
                            fis.copyTo(zos)
                        }
                        zos.closeEntry()
                    }
                }
                preFlight = ZipPreFlight(
                    isValidZip = true,
                    entryCount = allSplits.size,
                    hasManifest = true,
                    corruptEntry = null,
                    isSplitBundle = true,
                    splitApkCount = allSplits.size,
                    hasPairip = hasPairip
                )
            }

            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outFile
            )
            PickedFileInfo(
                uri = contentUri,
                displayName = outFile.name,
                extension = ext,
                sizeBytes = outFile.length(),
                sourcePackageName = app.packageName,
                preFlight = preFlight
            )
        }
    }
}
