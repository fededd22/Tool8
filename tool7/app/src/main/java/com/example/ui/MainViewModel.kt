package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ApkAnalyzer
import com.example.data.CertAnalyzer
import com.example.data.InstalledAppsRepository
import com.example.data.LocalApkPatcher
import com.example.data.PatcherApiClient
import com.example.data.PreferencesRepository
import com.example.model.ApkScanResult
import com.example.model.AppLanguage
import com.example.model.AppTab
import com.example.model.CertInfo
import com.example.model.ExecutionEngine
import com.example.model.InstalledAppItem
import com.example.model.JobPhase
import com.example.model.NscConfig
import com.example.model.PatchJobState
import com.example.model.PatchMode
import com.example.model.PatchOptions
import com.example.model.PickedFileInfo
import com.example.model.ServerHealth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

data class MainUiState(
    val activeTab: AppTab = AppTab.PATCHER,
    val language: AppLanguage = AppLanguage.AR,
    val executionEngine: ExecutionEngine = ExecutionEngine.LOCAL_ON_DEVICE,
    val serverUrl: String = PreferencesRepository.DEFAULT_SERVER_URL,
    val serverHealth: ServerHealth = ServerHealth.UNKNOWN,
    val pickedApk: PickedFileInfo? = null,
    val pickedCert: PickedFileInfo? = null,
    val isPreFlightLoading: Boolean = false,
    val patchOptions: PatchOptions = PatchOptions(),
    val jobState: PatchJobState = PatchJobState(),
    // Installed apps picker
    val showInstalledAppsDialog: Boolean = false,
    val isLoadingInstalledApps: Boolean = false,
    val isExtractingInstalledApp: Boolean = false,
    val installedApps: List<InstalledAppItem> = emptyList(),
    val installStatusNote: String? = null,
    // Inspector tab
    val inspectorUri: Uri? = null,
    val isScanningApk: Boolean = false,
    val scanResult: ApkScanResult? = null,
    val scanError: String? = null,
    val inspectorMessage: String? = null,
    // Cert & NSC Studio tab
    val isParsingCert: Boolean = false,
    val inspectedCert: CertInfo? = null,
    val certError: String? = null,
    val nscConfig: NscConfig = NscConfig(),
    val generatedNscXml: String = CertAnalyzer.generateNscXml(NscConfig()),
    val certMessage: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = PreferencesRepository(application)
    private val api = PatcherApiClient()

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private var activeJobCoroutine: Job? = null

    init {
        viewModelScope.launch {
            prefs.serverUrlFlow.collect { url ->
                _uiState.update { it.copy(serverUrl = url) }
            }
        }
        viewModelScope.launch {
            prefs.languageFlow.collect { lang ->
                _uiState.update { it.copy(language = lang) }
            }
        }
    }

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun toggleLanguage() {
        val next = if (_uiState.value.language == AppLanguage.AR) AppLanguage.EN else AppLanguage.AR
        _uiState.update { it.copy(language = next) }
        viewModelScope.launch {
            prefs.saveLanguage(next)
        }
    }

    fun selectEngine(engine: ExecutionEngine) {
        _uiState.update { it.copy(executionEngine = engine) }
    }

    fun switchToLocalEngine() {
        _uiState.update { current ->
            current.copy(
                executionEngine = ExecutionEngine.LOCAL_ON_DEVICE,
                jobState = if (current.jobState.phase == JobPhase.ERROR) PatchJobState() else current.jobState
            )
        }
    }

    fun updateServerUrl(newUrl: String) {
        val normalized = PreferencesRepository.normalizeBaseUrl(newUrl)
        _uiState.update { it.copy(serverUrl = normalized, serverHealth = ServerHealth.UNKNOWN) }
        viewModelScope.launch {
            prefs.saveServerUrl(normalized)
            checkServerHealth()
        }
    }

    fun checkServerHealth() {
        val url = _uiState.value.serverUrl
        viewModelScope.launch {
            _uiState.update { it.copy(serverHealth = ServerHealth.CHECKING) }
            val result = api.checkHealth(url)
            _uiState.update {
                it.copy(
                    serverHealth = if (result.getOrDefault(false)) ServerHealth.ONLINE else ServerHealth.OFFLINE
                )
            }
        }
    }

    fun openInstalledAppsPicker() {
        _uiState.update { it.copy(showInstalledAppsDialog = true, isLoadingInstalledApps = true) }
        viewModelScope.launch {
            val apps = InstalledAppsRepository.loadInstalledApps(getApplication())
            _uiState.update { it.copy(installedApps = apps, isLoadingInstalledApps = false) }
        }
    }

    fun dismissInstalledAppsPicker() {
        _uiState.update { it.copy(showInstalledAppsDialog = false) }
    }

    fun selectInstalledApp(app: InstalledAppItem) {
        viewModelScope.launch {
            _uiState.update { it.copy(isExtractingInstalledApp = true) }
            val result = InstalledAppsRepository.extractInstalledApp(getApplication(), app)
            result.fold(
                onSuccess = { picked ->
                    _uiState.update {
                        it.copy(
                            pickedApk = picked,
                            isExtractingInstalledApp = false,
                            showInstalledAppsDialog = false,
                            installStatusNote = null
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isExtractingInstalledApp = false,
                            showInstalledAppsDialog = false,
                            jobState = PatchJobState(
                                phase = JobPhase.ERROR,
                                errorMessage = err.message
                            )
                        )
                    }
                }
            )
        }
    }

    fun onPickApkForPatcher(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isPreFlightLoading = true, installStatusNote = null) }
            val info = ApkAnalyzer.preFlightUri(getApplication(), uri)
            _uiState.update { it.copy(pickedApk = info, isPreFlightLoading = false) }
        }
    }

    fun onPickCertForPatcher(uri: Uri) {
        viewModelScope.launch {
            val name = ApkAnalyzer.resolveDisplayName(getApplication(), uri)
            val ext = name.substringAfterLast('.', "").lowercase()
            val size = ApkAnalyzer.resolveSizeBytes(getApplication(), uri)
            _uiState.update {
                it.copy(
                    pickedCert = PickedFileInfo(
                        uri = uri,
                        displayName = name,
                        extension = ext,
                        sizeBytes = size
                    )
                )
            }
        }
    }

    fun clearPickedCert() {
        _uiState.update { it.copy(pickedCert = null) }
    }

    fun updateOptions(transform: (PatchOptions) -> PatchOptions) {
        _uiState.update { it.copy(patchOptions = transform(it.patchOptions)) }
    }

    fun setInstallStatusNote(note: String?) {
        _uiState.update { it.copy(installStatusNote = note) }
    }

    fun startPatchJob() {
        val state = _uiState.value
        val apk = state.pickedApk ?: return
        activeJobCoroutine?.cancel()
        _uiState.update { it.copy(installStatusNote = null) }

        if (state.executionEngine == ExecutionEngine.LOCAL_ON_DEVICE) {
            startLocalPatchJob(apk, state.pickedCert, state.patchOptions, state.language == AppLanguage.AR)
        } else {
            startRemotePatchJob(apk, state.pickedCert, state.patchOptions, state.serverUrl, state.language == AppLanguage.AR)
        }
    }

    private fun startLocalPatchJob(
        apk: PickedFileInfo,
        cert: PickedFileInfo?,
        options: PatchOptions,
        isArabic: Boolean
    ) {
        activeJobCoroutine = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    jobState = PatchJobState(
                        phase = JobPhase.RUNNING,
                        statusMessage = if (isArabic) "جارٍ المعالجة داخلياً على الهاتف…" else "Patching locally on device…",
                        logLines = buildList {
                            apk.preFlight?.let { pf ->
                                add(
                                    "[Pre-flight] ${apk.displayName} (${ApkAnalyzer.formatBytes(apk.sizeBytes)}) — " +
                                        "ZIP: ${if (pf.isValidZip) "OK" else "INVALID"}, Split: ${pf.isSplitBundle}"
                                )
                            }
                        }
                    )
                )
            }

            val result = LocalApkPatcher.patchLocally(
                context = getApplication(),
                apkFile = apk,
                certFile = cert,
                options = options,
                onLog = { line ->
                    _uiState.update { current ->
                        current.copy(
                            jobState = current.jobState.copy(
                                logLines = current.jobState.logLines + line
                            )
                        )
                    }
                }
            )

            result.fold(
                onSuccess = { res ->
                    val langNow = _uiState.value.language == AppLanguage.AR
                    val warn = if (res.hasPairip) {
                        stringsFor(if (langNow) AppLanguage.AR else AppLanguage.EN).pairipLocalWarning
                    } else null
                    _uiState.update { current ->
                        current.copy(
                            jobState = current.jobState.copy(
                                phase = JobPhase.DONE,
                                statusMessage = if (langNow) "اكتملت المعالجة بنجاح" else "Patching complete",
                                warningMessage = warn,
                                outputFileName = res.outputName,
                                localOutputPath = res.outputFile.absolutePath,
                                outputPackageName = res.packageName ?: apk.sourcePackageName
                            )
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update { current ->
                        current.copy(
                            jobState = current.jobState.copy(
                                phase = JobPhase.ERROR,
                                errorMessage = err.message ?: "Local patching failed",
                                logLines = current.jobState.logLines + "[Error] ${err.message}"
                            )
                        )
                    }
                }
            )
        }
    }

    private fun startRemotePatchJob(
        apk: PickedFileInfo,
        cert: PickedFileInfo?,
        options: PatchOptions,
        serverUrl: String,
        isArabic: Boolean
    ) {
        activeJobCoroutine = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    jobState = PatchJobState(
                        phase = JobPhase.UPLOADING,
                        uploadProgress = 0f,
                        statusMessage = if (isArabic) "جارٍ التحقق من الخادم الخارجي…" else "Checking remote server…",
                        logLines = buildList {
                            apk.preFlight?.let { pf ->
                                add(
                                    "[Pre-flight] ${apk.displayName} (${ApkAnalyzer.formatBytes(apk.sizeBytes)}) — " +
                                        "ZIP: ${if (pf.isValidZip) "OK" else "INVALID"}, Entries: ${pf.entryCount}, " +
                                        "Manifest: ${if (pf.hasManifest) "Yes" else "No"}"
                                )
                            }
                            add("[Server] Checking $serverUrl/healthz …")
                        }
                    )
                )
            }

            val healthCheck = api.checkHealth(serverUrl)
            if (healthCheck.isFailure || !healthCheck.getOrDefault(false)) {
                val rawReason = healthCheck.exceptionOrNull()?.message ?: "Server unreachable"
                val isEmulatorHost = serverUrl.contains("10.0.2.2")
                val friendlyError = if (isArabic) {
                    if (isEmulatorHost) {
                        "تعذر الاتصال بالخادم ($serverUrl): العنوان 10.0.2.2 يعمل داخل محاكي الكمبيوتر فقط ولا يعمل على الهاتف. أدخل رابط خادم Docker حقيقي أو بدّل للمعالجة الداخلية على الهاتف."
                    } else {
                        "تعذر الاتصال بالخادم الخارجي ($serverUrl). تأكد من تشغيل حاوية Docker أو بدّل للمعالجة الداخلية على الهاتف."
                    }
                } else {
                    if (isEmulatorHost) {
                        "Cannot reach $serverUrl: 10.0.2.2 only works on a PC emulator, not on a real phone. Enter a real Docker server URL or switch to On-Device mode."
                    } else {
                        "Cannot reach remote server at $serverUrl. Make sure Docker WebUI is running or switch to On-Device mode."
                    }
                }
                _uiState.update { current ->
                    current.copy(
                        serverHealth = ServerHealth.OFFLINE,
                        jobState = current.jobState.copy(
                            phase = JobPhase.ERROR,
                            errorMessage = friendlyError,
                            logLines = current.jobState.logLines + "[Error] $rawReason"
                        )
                    )
                }
                return@launch
            }

            _uiState.update { current ->
                current.copy(
                    serverHealth = ServerHealth.ONLINE,
                    jobState = current.jobState.copy(
                        statusMessage = if (isArabic) "جارٍ رفع الملف…" else "Uploading package…"
                    )
                )
            }

            val certToSend = if (options.mode == PatchMode.DEFAULT) cert else null
            val submitResult = api.submitJob(
                context = getApplication(),
                baseUrl = serverUrl,
                apkFile = apk,
                certFile = certToSend,
                options = options,
                onUploadProgress = { progress ->
                    _uiState.update { current ->
                        current.copy(jobState = current.jobState.copy(uploadProgress = progress))
                    }
                }
            )

            val jobId = submitResult.getOrElse { err ->
                _uiState.update { current ->
                    current.copy(
                        jobState = current.jobState.copy(
                            phase = JobPhase.ERROR,
                            errorMessage = err.message ?: if (isArabic) "تعذر الاتصال بالخادم." else "Failed to reach server.",
                            logLines = current.jobState.logLines + "[Error] ${err.message}"
                        )
                    )
                }
                return@launch
            }

            _uiState.update { current ->
                current.copy(
                    jobState = current.jobState.copy(
                        jobId = jobId,
                        phase = JobPhase.QUEUED,
                        uploadProgress = 1f,
                        statusMessage = if (isArabic) "في الطابور بانتظار البدء…" else "Queued on server…"
                    )
                )
            }

            var cursor = 0
            while (isActive) {
                val poll = api.pollJob(serverUrl, jobId, cursor)
                if (poll.isSuccess) {
                    val data = poll.getOrThrow()
                    cursor = data.next
                    val langNow = _uiState.value.language == AppLanguage.AR
                    when (data.status) {
                        "queued" -> {
                            _uiState.update { current ->
                                current.copy(
                                    jobState = current.jobState.copy(
                                        phase = JobPhase.QUEUED,
                                        statusMessage = if (langNow) "في الطابور بانتظار البدء…" else "Queued on server…",
                                        logLines = current.jobState.logLines + data.lines
                                    )
                                )
                            }
                            delay(1200)
                        }
                        "running" -> {
                            _uiState.update { current ->
                                current.copy(
                                    jobState = current.jobState.copy(
                                        phase = JobPhase.RUNNING,
                                        statusMessage = if (langNow) "جارٍ المعالجة… قد يستغرق ذلك عدة دقائق." else "Patching in progress…",
                                        logLines = current.jobState.logLines + data.lines
                                    )
                                )
                            }
                            delay(1200)
                        }
                        "done" -> {
                            _uiState.update { current ->
                                current.copy(
                                    jobState = current.jobState.copy(
                                        phase = JobPhase.DONE,
                                        statusMessage = if (langNow) "اكتملت المعالجة" else "Patching complete",
                                        outputFileName = data.output,
                                        outputPackageName = apk.sourcePackageName,
                                        logLines = current.jobState.logLines + data.lines
                                    )
                                )
                            }
                            break
                        }
                        "error" -> {
                            _uiState.update { current ->
                                current.copy(
                                    jobState = current.jobState.copy(
                                        phase = JobPhase.ERROR,
                                        errorMessage = if (langNow) {
                                            "فشلت المعالجة. راجع السجل أدناه، وجرّب خيار APKEditor إن لزم."
                                        } else {
                                            "Patching failed. Check logs below or retry with APKEditor (-a)."
                                        },
                                        logLines = current.jobState.logLines + data.lines
                                    )
                                )
                            }
                            break
                        }
                        else -> delay(1200)
                    }
                } else {
                    delay(2500)
                }
            }
        }
    }

    fun saveOutputToUri(targetUri: Uri) {
        val state = _uiState.value
        val localPath = state.jobState.localOutputPath
        val outputName = state.jobState.outputFileName ?: "patched.apk"
        if (localPath != null) {
            viewModelScope.launch {
                _uiState.update { it.copy(jobState = it.jobState.copy(isDownloading = true)) }
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        val src = File(localPath)
                        getApplication<Application>().contentResolver.openOutputStream(targetUri)?.use { out ->
                            FileInputStream(src).use { input -> input.copyTo(out) }
                        } ?: error("Cannot open destination")
                        Unit
                    }
                }
                _uiState.update { current ->
                    if (res.isSuccess) {
                        current.copy(
                            jobState = current.jobState.copy(
                                isDownloading = false,
                                downloadSavedName = outputName
                            )
                        )
                    } else {
                        current.copy(
                            jobState = current.jobState.copy(
                                isDownloading = false,
                                errorMessage = res.exceptionOrNull()?.message
                            )
                        )
                    }
                }
            }
            return
        }

        val jobId = state.jobState.jobId ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(jobState = it.jobState.copy(isDownloading = true)) }
            val result = api.downloadResultToUri(getApplication(), state.serverUrl, jobId, targetUri)
            _uiState.update { current ->
                if (result.isSuccess) {
                    current.copy(
                        jobState = current.jobState.copy(
                            isDownloading = false,
                            downloadSavedName = outputName
                        )
                    )
                } else {
                    current.copy(
                        jobState = current.jobState.copy(
                            isDownloading = false,
                            errorMessage = result.exceptionOrNull()?.message
                        )
                    )
                }
            }
        }
    }

    suspend fun prepareLocalApkForInstall(): Result<Pair<File, String?>> {
        val state = _uiState.value
        val existingPath = state.jobState.localOutputPath
        if (existingPath != null) {
            val file = File(existingPath)
            if (file.exists()) {
                return Result.success(file to state.jobState.outputPackageName)
            }
        }
        val jobId = state.jobState.jobId ?: return Result.failure(IllegalStateException("No output available"))
        val outName = state.jobState.outputFileName ?: "patched.apk"
        val outDir = File(getApplication<Application>().cacheDir, "patched_outputs").apply { mkdirs() }
        val targetFile = File(outDir, outName)
        _uiState.update { it.copy(jobState = it.jobState.copy(isDownloading = true)) }
        val dl = api.downloadResultToUri(
            getApplication(),
            state.serverUrl,
            jobId,
            Uri.fromFile(targetFile)
        )
        _uiState.update { it.copy(jobState = it.jobState.copy(isDownloading = false)) }
        return dl.map {
            val pkg = state.jobState.outputPackageName ?: run {
                val pInfo = ApkAnalyzer.scanUri(getApplication(), Uri.fromFile(targetFile))
                pInfo.packageName
            }
            _uiState.update {
                it.copy(
                    jobState = it.jobState.copy(
                        localOutputPath = targetFile.absolutePath,
                        outputPackageName = pkg
                    )
                )
            }
            targetFile to pkg
        }
    }

    fun resetJob() {
        val currentId = _uiState.value.jobState.jobId
        val url = _uiState.value.serverUrl
        activeJobCoroutine?.cancel()
        if (currentId != null) {
            viewModelScope.launch { api.deleteJob(url, currentId) }
        }
        _uiState.update {
            it.copy(
                pickedApk = null,
                pickedCert = null,
                installStatusNote = null,
                jobState = PatchJobState()
            )
        }
    }

    // ---------------- Inspector Tab ----------------

    fun scanApkUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    inspectorUri = uri,
                    isScanningApk = true,
                    scanError = null,
                    inspectorMessage = null
                )
            }
            val result = runCatching { ApkAnalyzer.scanUri(getApplication(), uri) }
            _uiState.update { current ->
                result.fold(
                    onSuccess = { scan ->
                        current.copy(isScanningApk = false, scanResult = scan)
                    },
                    onFailure = { err ->
                        current.copy(isScanningApk = false, scanError = err.message ?: "Scan failed")
                    }
                )
            }
        }
    }

    fun exportSplitEntry(entryName: String, targetUri: Uri) {
        val bundleUri = _uiState.value.inspectorUri ?: return
        val isArabic = _uiState.value.language == AppLanguage.AR
        viewModelScope.launch {
            val res = ApkAnalyzer.extractSplitEntryToUri(getApplication(), bundleUri, entryName, targetUri)
            _uiState.update {
                it.copy(
                    inspectorMessage = if (res.isSuccess) {
                        if (isArabic) "تم استخراج $entryName بنجاح" else "Extracted $entryName successfully"
                    } else {
                        res.exceptionOrNull()?.message
                    }
                )
            }
        }
    }

    fun sendInspectedApkToPatcher() {
        val uri = _uiState.value.inspectorUri ?: return
        val scan = _uiState.value.scanResult
        onPickApkForPatcher(uri)
        if (scan != null) {
            _uiState.update { current ->
                current.copy(
                    activeTab = AppTab.PATCHER,
                    patchOptions = current.patchOptions.copy(
                        flutter = scan.hasFlutterLib || current.patchOptions.flutter,
                        pairip = scan.hasPairipLib || current.patchOptions.pairip
                    )
                )
            }
        } else {
            selectTab(AppTab.PATCHER)
        }
    }

    // ---------------- Cert & NSC Studio Tab ----------------

    fun inspectCertUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isParsingCert = true, certError = null, certMessage = null) }
            val result = CertAnalyzer.parseCertificateUri(getApplication(), uri)
            _uiState.update { current ->
                result.fold(
                    onSuccess = { cert ->
                        val rawStem = cert.fileName.substringBeforeLast('.')
                            .lowercase()
                            .replace(Regex("[^a-z0-9_]"), "_")
                            .trim('_')
                            .ifBlank { "custom_ca" }
                        val updatedConfig = current.nscConfig.copy(
                            certRawName = rawStem,
                            includeCustomCert = true
                        )
                        current.copy(
                            isParsingCert = false,
                            inspectedCert = cert,
                            nscConfig = updatedConfig,
                            generatedNscXml = CertAnalyzer.generateNscXml(updatedConfig)
                        )
                    },
                    onFailure = { err ->
                        current.copy(isParsingCert = false, certError = err.message ?: "Invalid certificate")
                    }
                )
            }
        }
    }

    fun updateNscConfig(transform: (NscConfig) -> NscConfig) {
        _uiState.update { current ->
            val updated = transform(current.nscConfig)
            current.copy(
                nscConfig = updated,
                generatedNscXml = CertAnalyzer.generateNscXml(updated),
                certMessage = null
            )
        }
    }

    fun exportNscXmlToUri(targetUri: Uri) {
        val xml = _uiState.value.generatedNscXml
        val isArabic = _uiState.value.language == AppLanguage.AR
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openOutputStream(targetUri)?.use { out ->
                        out.write(xml.toByteArray(Charsets.UTF_8))
                    } ?: error("Cannot open output stream")
                }
            }
            _uiState.update {
                it.copy(
                    certMessage = if (res.isSuccess) {
                        if (isArabic) "تم حفظ network_security_config.xml" else "Saved network_security_config.xml"
                    } else {
                        res.exceptionOrNull()?.message
                    }
                )
            }
        }
    }
}
