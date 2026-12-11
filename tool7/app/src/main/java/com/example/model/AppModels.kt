package com.example.model

import android.net.Uri

enum class AppTab {
    PATCHER,
    INSPECTOR,
    CERT_NSC
}

enum class AppLanguage(val code: String, val isRtl: Boolean) {
    AR("ar", true),
    EN("en", false)
}

enum class ExecutionEngine {
    LOCAL_ON_DEVICE,
    REMOTE_SERVER
}

enum class PatchMode(val apiValue: String) {
    DEFAULT("default"),
    ADS("ads"),
    INFO("info")
}

data class PatchOptions(
    val mode: PatchMode = PatchMode.DEFAULT,
    val flutter: Boolean = false,
    val pairip: Boolean = false,
    val noScreenshotBlock: Boolean = false,
    val noUsbCheck: Boolean = false,
    val spoofPkg: Boolean = false,
    val apkEditor: Boolean = false,
    val unsigned: Boolean = false,
    val emulator: Boolean = false,
    val byMoon: Boolean = false,
    // Local on-device options
    val localInjectNsc: Boolean = true,
    val localMergeSplits: Boolean = true,
    val localCleartext: Boolean = true
)

data class ZipPreFlight(
    val isValidZip: Boolean,
    val entryCount: Int,
    val hasManifest: Boolean,
    val corruptEntry: String?,
    val isSplitBundle: Boolean,
    val splitApkCount: Int,
    val hasPairip: Boolean = false
)

data class PickedFileInfo(
    val uri: Uri,
    val displayName: String,
    val extension: String,
    val sizeBytes: Long,
    val sourcePackageName: String? = null,
    val preFlight: ZipPreFlight? = null
)

data class InstalledAppItem(
    val packageName: String,
    val appName: String,
    val versionName: String,
    val sourceDir: String,
    val splitSourceDirs: List<String>,
    val totalSizeBytes: Long,
    val isSystemApp: Boolean
)

data class SplitEntryInfo(
    val name: String,
    val compressedBytes: Long,
    val uncompressedBytes: Long
)

data class CertInfo(
    val fileName: String,
    val subject: String,
    val issuer: String,
    val serialHex: String,
    val sigAlg: String,
    val notBefore: String,
    val notAfter: String,
    val sha1: String,
    val sha256: String
)

data class NscConfig(
    val certRawName: String = "custom_ca",
    val includeCustomCert: Boolean = true,
    val includeSystem: Boolean = true,
    val includeUser: Boolean = true,
    val cleartextPermitted: Boolean = true,
    val overridePins: Boolean = true,
    val domainsText: String = "0.0.0.0, 127.0.0.1"
)

data class ApkScanResult(
    val fileName: String,
    val fileSizeBytes: Long,
    val extension: String,
    val isValidZip: Boolean,
    val entryCount: Int,
    val hasManifest: Boolean,
    val corruptEntry: String?,
    val packageName: String?,
    val appLabel: String?,
    val versionName: String?,
    val versionCode: Long?,
    val minSdk: Int?,
    val targetSdk: Int?,
    val dexCount: Int,
    val abis: List<String>,
    val hasFlutterLib: Boolean,
    val hasPairipLib: Boolean,
    val splitEntries: List<SplitEntryInfo>,
    val permissions: List<String>,
    val signingCerts: List<CertInfo>
)

enum class ServerHealth {
    UNKNOWN,
    CHECKING,
    ONLINE,
    OFFLINE
}

enum class JobPhase {
    IDLE,
    UPLOADING,
    QUEUED,
    RUNNING,
    DONE,
    ERROR
}

data class PatchJobState(
    val jobId: String? = null,
    val phase: JobPhase = JobPhase.IDLE,
    val uploadProgress: Float = 0f,
    val statusMessage: String? = null,
    val warningMessage: String? = null,
    val errorMessage: String? = null,
    val logLines: List<String> = emptyList(),
    val outputFileName: String? = null,
    val localOutputPath: String? = null,
    val outputPackageName: String? = null,
    val isDownloading: Boolean = false,
    val downloadSavedName: String? = null
)
