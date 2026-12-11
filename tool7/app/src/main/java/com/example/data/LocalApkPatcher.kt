package com.example.data

import android.content.Context
import com.example.model.NscConfig
import com.example.model.PatchOptions
import com.example.model.PickedFileInfo
import com.reandroid.apk.ApkBundle
import com.reandroid.apk.ApkModule
import com.reandroid.archive.ByteInputSource
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import com.reandroid.arsc.chunk.xml.ResXmlDocument
import com.reandroid.arsc.value.ValueType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.FileOutputStream
import java.io.StringReader
import java.util.zip.ZipFile

data class LocalPatchResult(
    val outputFile: File,
    val outputName: String,
    val packageName: String?,
    val hasPairip: Boolean = false
)

object LocalApkPatcher {

    private const val ATTR_USES_CLEARTEXT_TRAFFIC = 0x010104ec
    private const val ATTR_NETWORK_SECURITY_CONFIG = 0x01010527

    suspend fun patchLocally(
        context: Context,
        apkFile: PickedFileInfo,
        certFile: PickedFileInfo?,
        options: PatchOptions,
        onLog: (String) -> Unit
    ): Result<LocalPatchResult> = withContext(Dispatchers.IO) {
        runCatching {
            val workDir = File(context.cacheDir, "local_work_${System.currentTimeMillis()}").apply { mkdirs() }
            val outDir = File(context.cacheDir, "patched_outputs").apply {
                mkdirs()
                listFiles()?.forEach { it.delete() }
            }

            try {
                onLog("[Local Engine] Copying ${apkFile.displayName} into workspace…")
                val inputExt = apkFile.extension.ifBlank { "apk" }
                val inputFile = File(workDir, "input.$inputExt")
                context.contentResolver.openInputStream(apkFile.uri)?.use { input ->
                    FileOutputStream(inputFile).use { output -> input.copyTo(output) }
                } ?: error("Cannot open selected package stream")

                val module: ApkModule = loadOrMergeModule(inputFile, inputExt, workDir, options, onLog)
                val manifest: AndroidManifestBlock? = module.androidManifest
                val pkgName = manifest?.packageName ?: apkFile.sourcePackageName
                val minSdk = manifest?.minSdkVersion ?: 24
                onLog("[Manifest] Package: ${pkgName ?: "unknown"} (minSdk=$minSdk)")

                val hasPairipLib = module.zipEntryMap.listInputSources().any {
                    it.name.endsWith("libpairipcore.so", ignoreCase = true)
                }
                val hasPairip = hasPairipLib || LocalDexPatcher.hasPairipDexClasses(module)
                if (hasPairip) {
                    onLog("[Warning] Google Play Pairip protection (libpairipcore / com.pairip) detected.")
                    if (options.pairip) {
                        runCatching {
                            LocalDexPatcher.disablePairipLicenseCheck(module, onLog)
                        }.onFailure { err ->
                            onLog("[Pairip] Could not neutralize license check: ${err.message}")
                        }
                        onLog("[Warning] License check only: full Play Integrity attestation cannot be bypassed on-device; app may still exit.")
                    } else {
                        onLog("[Warning] Enable the \"Pairip App\" option to attempt neutralizing its license check (does not bypass full Play Integrity attestation).")
                    }
                }

                // كشف الجذر (Root) عبر مكتبة RootBeer شائع في التطبيقات التي تريد
                // منع التعديل: قد يستدعي كود التطبيق عرض شاشة "احصل عليه من Play"
                // عند اكتشاف جهاز Root. الفحص الفعلي في مكتبة أصلية (libtoolChecker.so)
                // لا يمكن تعديلها بأمان، لكن الدالة التي تستدعيها من جافا نفسها (native)
                // يمكن تحويلها لدالة عادية تُرجع دائماً "لا يوجد Root"، دون لمس الملف
                // الثنائي إطلاقاً.
                runCatching {
                    LocalDexPatcher.disableRootBeerNativeCheck(module, onLog)
                }.onFailure { err ->
                    onLog("[RootBeer] Could not neutralize root check: ${err.message}")
                }

                if (options.localInjectNsc && manifest != null) {
                    injectNetworkSecurityConfig(
                        context = context,
                        module = module,
                        manifest = manifest,
                        certFile = certFile,
                        cleartext = options.localCleartext,
                        onLog = onLog
                    )
                }

                if (options.byMoon) {
                    if (manifest == null) {
                        onLog("[Moon] AndroidManifest.xml missing — skipping \"by moon\" injection.")
                    } else {
                        runCatching {
                            LocalDexPatcher.injectLauncherToast(
                                module = module,
                                manifest = manifest,
                                onLog = onLog
                            )
                        }.onFailure { err ->
                            onLog("[Moon] Could not patch launcher DEX: ${err.message}")
                        }
                    }
                }

                onLog("[Build] Refreshing resource table & binary manifest…")
                module.refreshTable()
                module.refreshManifest()

                val baseStem = apkFile.displayName.substringBeforeLast('.').ifBlank { "app" }
                val unsignedFile = File(workDir, "${baseStem}_unsigned.apk")
                val finalFile = File(outDir, "${baseStem}_Patched.apk")

                onLog("[Build] Packaging APK with ARSCLib…")
                module.writeApk(unsignedFile)
                module.close()

                if (options.unsigned) {
                    onLog("[Sign] Skipping signature (-u unsigned mode)")
                    unsignedFile.copyTo(finalFile, overwrite = true)
                } else {
                    onLog("[Sign] Signing APK (v1 + v2 + v3) with apksig…")
                    LocalSigner.signApk(
                        context = context,
                        inputApk = unsignedFile,
                        outputApk = finalFile,
                        minSdk = minSdk
                    )
                    onLog("[Sign] Signed successfully ✔")
                }

                onLog("[Done] Output ready: ${finalFile.name} (${ApkAnalyzer.formatBytes(finalFile.length())})")
                LocalPatchResult(
                    outputFile = finalFile,
                    outputName = finalFile.name,
                    packageName = pkgName,
                    hasPairip = hasPairip
                )
            } finally {
                workDir.deleteRecursively()
            }
        }
    }

    private fun loadOrMergeModule(
        inputFile: File,
        ext: String,
        workDir: File,
        options: PatchOptions,
        onLog: (String) -> Unit
    ): ApkModule {
        val isBundleExt = ext in setOf("apks", "apkm", "xapk")
        if (!isBundleExt) {
            onLog("[Load] Loading single APK module…")
            return ApkModule.loadApkFile(inputFile)
        }

        val splitsDir = File(workDir, "splits").apply { mkdirs() }
        var splitCount = 0
        ZipFile(inputFile).use { zf ->
            val entries = zf.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (!entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true)) {
                    val outName = File(entry.name).name
                    val target = File(splitsDir, outName)
                    zf.getInputStream(entry).use { input ->
                        FileOutputStream(target).use { output -> input.copyTo(output) }
                    }
                    splitCount++
                }
            }
        }

        if (splitCount == 0) {
            error("No .apk files found inside split bundle")
        }

        if (splitCount == 1 || !options.localMergeSplits) {
            val baseFile = splitsDir.listFiles()?.firstOrNull { it.name.equals("base.apk", ignoreCase = true) }
                ?: splitsDir.listFiles()?.maxByOrNull { it.length() }
                ?: error("Base APK not found")
            onLog("[Load] Loading ${baseFile.name}…")
            return ApkModule.loadApkFile(baseFile)
        }

        onLog("[Anti-Split] Merging $splitCount split APKs…")
        val bundle = ApkBundle()
        bundle.loadApkDirectory(splitsDir)
        val merged = bundle.mergeModules()
        onLog("[Anti-Split] Split modules merged cleanly ✔")
        return merged
    }

    private fun injectNetworkSecurityConfig(
        context: Context,
        module: ApkModule,
        manifest: AndroidManifestBlock,
        certFile: PickedFileInfo?,
        cleartext: Boolean,
        onLog: (String) -> Unit
    ) {
        val table = module.tableBlock ?: error("resources.arsc TableBlock not found in APK")
        val pkg = table.pickOne() ?: error("No PackageBlock found in resources.arsc")

        val hasCustomCert = certFile != null
        var rawResId = 0
        if (certFile != null) {
            val certBytes = context.contentResolver.openInputStream(certFile.uri)?.use { it.readBytes() }
                ?: error("Cannot read selected CA certificate")
            val rawPath = "res/raw/apkpatcher_ca.pem"
            val rawEntry = pkg.getOrCreate("", "raw", "apkpatcher_ca")
            rawEntry.setValueAsString(rawPath)
            rawResId = rawEntry.resourceId
            module.zipEntryMap.remove(rawPath)
            module.zipEntryMap.add(ByteInputSource(certBytes, rawPath))
            onLog("[NSC] Embedded custom CA certificate (${certFile.displayName}) → @raw/apkpatcher_ca (0x${Integer.toHexString(rawResId)})")
        }

        val nscXmlText = CertAnalyzer.generateNscXml(
            NscConfig(
                certRawName = "apkpatcher_ca",
                includeCustomCert = hasCustomCert && rawResId != 0,
                includeSystem = true,
                includeUser = true,
                cleartextPermitted = cleartext,
                overridePins = true,
                domainsText = "0.0.0.0, 127.0.0.1"
            )
        )

        val nscDoc = compileXmlToResXml(nscXmlText, pkg)
        val nscPath = "res/xml/network_security_config.xml"
        val xmlEntry = pkg.getOrCreate("", "xml", "network_security_config")
        xmlEntry.setValueAsString(nscPath)
        val nscResId = xmlEntry.resourceId

        module.zipEntryMap.remove(nscPath)
        module.zipEntryMap.add(ByteInputSource(nscDoc.bytes, nscPath))
        onLog("[NSC] Compiled binary $nscPath (0x${Integer.toHexString(nscResId)})")

        val appEl = manifest.orCreateApplicationElement
        if (cleartext) {
            val cleartextAttr = appEl.getOrCreateAndroidAttribute("usesCleartextTraffic", ATTR_USES_CLEARTEXT_TRAFFIC)
            cleartextAttr.setValueAsBoolean(true)
        }
        val nscAttr = appEl.getOrCreateAndroidAttribute("networkSecurityConfig", ATTR_NETWORK_SECURITY_CONFIG)
        nscAttr.setValueType(ValueType.REFERENCE)
        nscAttr.data = nscResId
        onLog("[Manifest] Linked android:networkSecurityConfig & cleartext=$cleartext ✔")
    }

    private fun compileXmlToResXml(
        xmlText: String,
        pkg: com.reandroid.arsc.chunk.PackageBlock
    ): ResXmlDocument {
        val doc = ResXmlDocument()
        doc.setPackageBlock(pkg)
        val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }
        val parser = factory.newPullParser().apply { setInput(StringReader(xmlText)) }
        doc.parse(parser)
        doc.refreshFull()
        return doc
    }
}
