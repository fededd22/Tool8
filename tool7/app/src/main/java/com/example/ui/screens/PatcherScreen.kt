package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.ApkAnalyzer
import com.example.data.AppInstaller
import com.example.model.ExecutionEngine
import com.example.model.JobPhase
import com.example.model.PatchMode
import com.example.ui.AppStrings
import com.example.ui.MainUiState
import com.example.ui.MainViewModel
import com.example.ui.components.CustomCertPickerRow
import com.example.ui.components.DashedPickerBox
import com.example.ui.components.EngineChipCard
import com.example.ui.components.FlagCheckboxRow
import com.example.ui.components.InstalledAppsDialog
import com.example.ui.components.JobResultCard
import com.example.ui.components.ModeOptionRow
import com.example.ui.components.SectionCard
import com.example.ui.components.ServerConnectionBar
import com.example.ui.theme.LocalExtendedColors
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun PatcherScreen(
    state: MainUiState,
    strings: AppStrings,
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val ext = LocalExtendedColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    var globalExpanded by remember { mutableStateOf(false) }

    var pendingInstallFile by remember { mutableStateOf<File?>(null) }
    var pendingInstallPkg by remember { mutableStateOf<String?>(null) }

    val apkPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.onPickApkForPatcher(uri)
    }

    val certPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.onPickCertForPatcher(uri)
    }

    val saveResultPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { uri ->
        if (uri != null) viewModel.saveOutputToUri(uri)
    }

    val uninstallLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val apkFile = pendingInstallFile
        val pkg = pendingInstallPkg
        if (apkFile != null && apkFile.exists()) {
            val stillInstalled = AppInstaller.isPackageInstalled(context, pkg)
            if (!stillInstalled) {
                viewModel.setInstallStatusNote(null)
                context.startActivity(AppInstaller.buildInstallIntent(context, apkFile))
            } else {
                viewModel.setInstallStatusNote(strings.uninstallCancelledMsg)
            }
        }
    }

    val unknownSourcesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val apkFile = pendingInstallFile
        val pkg = pendingInstallPkg
        if (apkFile != null && apkFile.exists() && AppInstaller.canRequestPackageInstalls(context)) {
            if (!pkg.isNullOrBlank() && AppInstaller.isPackageInstalled(context, pkg)) {
                uninstallLauncher.launch(AppInstaller.buildUninstallIntent(pkg))
            } else {
                context.startActivity(AppInstaller.buildInstallIntent(context, apkFile))
            }
        }
    }

    fun triggerDirectInstall() {
        scope.launch {
            val prepared = viewModel.prepareLocalApkForInstall()
            prepared.fold(
                onSuccess = { (file, pkg) ->
                    pendingInstallFile = file
                    pendingInstallPkg = pkg
                    if (!AppInstaller.canRequestPackageInstalls(context)) {
                        viewModel.setInstallStatusNote(strings.grantInstallPermission)
                        unknownSourcesLauncher.launch(AppInstaller.buildUnknownSourcesIntent(context))
                        return@launch
                    }
                    viewModel.setInstallStatusNote(null)
                    if (!pkg.isNullOrBlank() && AppInstaller.isPackageInstalled(context, pkg)) {
                        uninstallLauncher.launch(AppInstaller.buildUninstallIntent(pkg))
                    } else {
                        context.startActivity(AppInstaller.buildInstallIntent(context, file))
                    }
                },
                onFailure = { err ->
                    viewModel.setInstallStatusNote(err.message)
                }
            )
        }
    }

    val isBusy = state.jobState.phase in setOf(JobPhase.UPLOADING, JobPhase.QUEUED, JobPhase.RUNNING)
    val options = state.patchOptions
    val isLocalEngine = state.executionEngine == ExecutionEngine.LOCAL_ON_DEVICE
    val isDefaultMode = options.mode == PatchMode.DEFAULT

    if (state.showInstalledAppsDialog) {
        InstalledAppsDialog(
            apps = state.installedApps,
            isLoading = state.isLoadingInstalledApps,
            isExtracting = state.isExtractingInstalledApp,
            strings = strings,
            onSelectApp = viewModel::selectInstalledApp,
            onDismiss = viewModel::dismissInstalledAppsPicker
        )
    }

    Column(
        modifier = modifier
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = strings.subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = ext.mutedText
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = strings.privacyNotice,
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.mutedText
                )
            }
        }

        SectionCard(title = strings.engineTitle) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EngineChipCard(
                    selected = isLocalEngine,
                    enabled = !isBusy,
                    icon = Icons.Outlined.PhoneAndroid,
                    title = strings.engineLocal,
                    subtitle = strings.engineLocalSub,
                    onClick = { viewModel.selectEngine(ExecutionEngine.LOCAL_ON_DEVICE) },
                    testTag = "engine_local_option",
                    modifier = Modifier.weight(1f)
                )
                EngineChipCard(
                    selected = !isLocalEngine,
                    enabled = !isBusy,
                    icon = Icons.Outlined.Cloud,
                    title = strings.engineRemote,
                    subtitle = strings.engineRemoteSub,
                    onClick = { viewModel.selectEngine(ExecutionEngine.REMOTE_SERVER) },
                    testTag = "engine_remote_option",
                    modifier = Modifier.weight(1f)
                )
            }
        }

        AnimatedVisibility(visible = !isLocalEngine) {
            ServerConnectionBar(
                serverUrl = state.serverUrl,
                health = state.serverHealth,
                strings = strings,
                onCheckHealth = viewModel::checkServerHealth,
                onSaveServerUrl = viewModel::updateServerUrl
            )
        }

        SectionCard(title = strings.fileSectionTitle) {
            OutlinedButton(
                onClick = { if (!isBusy) viewModel.openInstalledAppsPicker() },
                enabled = !isBusy,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("pick_installed_app_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Android,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(strings.pickInstalledApp)
            }

            val preFlightMeta = when {
                state.isPreFlightLoading -> strings.preFlightChecking
                state.pickedApk?.preFlight != null -> {
                    val pf = state.pickedApk.preFlight
                    val sizeStr = ApkAnalyzer.formatBytes(state.pickedApk.sizeBytes)
                    val pkgPart = state.pickedApk.sourcePackageName?.let { "$it • " }.orEmpty()
                    val zipState = if (pf.isValidZip) "ZIP OK" else "Invalid ZIP"
                    val bundleTag = if (pf.isSplitBundle) " • ${pf.splitApkCount} splits" else ""
                    "$pkgPart$sizeStr • $zipState$bundleTag"
                }
                else -> null
            }

            DashedPickerBox(
                prompt = strings.pickFilePrompt,
                subtitle = strings.supportedExts,
                pickedFileName = state.pickedApk?.displayName,
                pickedMeta = preFlightMeta,
                onClick = { if (!isBusy) apkPicker.launch(arrayOf("*/*")) },
                testTag = "patcher_pick_apk_button"
            )

            if (isLocalEngine && state.pickedApk?.preFlight?.hasPairip == true) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = strings.pairipLocalWarning,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        if (isLocalEngine) {
            SectionCard(title = strings.localOptionsTitle) {
                FlagCheckboxRow(
                    checked = options.localInjectNsc,
                    enabled = !isBusy,
                    title = strings.localInjectNscTitle,
                    subtitle = strings.localInjectNscSub,
                    flag = "NSC",
                    onToggle = { viewModel.updateOptions { it.copy(localInjectNsc = !it.localInjectNsc) } },
                    testTag = "local_nsc_checkbox"
                )
                FlagCheckboxRow(
                    checked = options.localMergeSplits,
                    enabled = !isBusy,
                    title = strings.localMergeSplitsTitle,
                    subtitle = strings.localMergeSplitsSub,
                    flag = "Split",
                    onToggle = { viewModel.updateOptions { it.copy(localMergeSplits = !it.localMergeSplits) } },
                    testTag = "local_merge_splits_checkbox"
                )
                FlagCheckboxRow(
                    checked = options.localCleartext,
                    enabled = !isBusy && options.localInjectNsc,
                    title = strings.localCleartextTitle,
                    flag = "HTTP",
                    onToggle = { viewModel.updateOptions { it.copy(localCleartext = !it.localCleartext) } },
                    testTag = "local_cleartext_checkbox"
                )
                FlagCheckboxRow(
                    checked = options.unsigned,
                    enabled = !isBusy,
                    title = strings.localUnsignedTitle,
                    flag = "-u",
                    onToggle = { viewModel.updateOptions { it.copy(unsigned = !it.unsigned) } },
                    testTag = "local_unsigned_checkbox"
                )
                FlagCheckboxRow(
                    checked = options.byMoon,
                    enabled = !isBusy,
                    title = strings.flagByMoon,
                    subtitle = strings.flagByMoonSub,
                    flag = "-moon",
                    onToggle = { viewModel.updateOptions { it.copy(byMoon = !it.byMoon) } },
                    testTag = "local_moon_checkbox"
                )

                CustomCertPickerRow(
                    label = strings.customCertLabel,
                    pickedCertName = state.pickedCert?.displayName,
                    pickLabel = strings.pickCert,
                    clearDesc = strings.clearCert,
                    enabled = !isBusy && options.localInjectNsc,
                    onPick = { certPicker.launch(arrayOf("*/*")) },
                    onClear = viewModel::clearPickedCert
                )
            }
        } else {
            SectionCard(title = strings.modeSectionTitle) {
                ModeOptionRow(
                    selected = options.mode == PatchMode.DEFAULT,
                    title = strings.modeDefaultTitle,
                    subtitle = strings.modeDefaultSub,
                    onClick = { viewModel.updateOptions { it.copy(mode = PatchMode.DEFAULT) } },
                    testTag = "mode_default_option"
                )
                ModeOptionRow(
                    selected = options.mode == PatchMode.ADS,
                    title = strings.modeAdsTitle,
                    subtitle = strings.modeAdsSub,
                    onClick = { viewModel.updateOptions { it.copy(mode = PatchMode.ADS) } },
                    testTag = "mode_ads_option"
                )
                ModeOptionRow(
                    selected = options.mode == PatchMode.INFO,
                    title = strings.modeInfoTitle,
                    subtitle = strings.modeInfoSub,
                    onClick = { viewModel.updateOptions { it.copy(mode = PatchMode.INFO) } },
                    testTag = "mode_info_option"
                )

                Spacer(modifier = Modifier.height(4.dp))

                Column(
                    modifier = Modifier.alpha(if (isDefaultMode) 1f else 0.45f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = strings.addonsLegend,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    FlagCheckboxRow(
                        checked = options.flutter,
                        enabled = isDefaultMode && !isBusy,
                        title = strings.flagFlutter,
                        flag = "-f",
                        onToggle = { viewModel.updateOptions { it.copy(flutter = !it.flutter) } },
                        testTag = "addon_flutter_checkbox"
                    )
                    FlagCheckboxRow(
                        checked = options.pairip,
                        enabled = isDefaultMode && !isBusy,
                        title = strings.flagPairip,
                        subtitle = strings.flagPairipSub,
                        flag = "-p",
                        onToggle = { viewModel.updateOptions { it.copy(pairip = !it.pairip) } },
                        testTag = "addon_pairip_checkbox"
                    )
                    FlagCheckboxRow(
                        checked = options.noScreenshotBlock,
                        enabled = isDefaultMode && !isBusy,
                        title = strings.flagNoScreenshot,
                        flag = "-rmss",
                        onToggle = { viewModel.updateOptions { it.copy(noScreenshotBlock = !it.noScreenshotBlock) } },
                        testTag = "addon_rmss_checkbox"
                    )
                    FlagCheckboxRow(
                        checked = options.noUsbCheck,
                        enabled = isDefaultMode && !isBusy,
                        title = strings.flagNoUsb,
                        flag = "-rmusb",
                        onToggle = { viewModel.updateOptions { it.copy(noUsbCheck = !it.noUsbCheck) } },
                        testTag = "addon_rmusb_checkbox"
                    )
                    FlagCheckboxRow(
                        checked = options.spoofPkg,
                        enabled = isDefaultMode && !isBusy,
                        title = strings.flagSpoofPkg,
                        flag = "-pkg",
                        onToggle = { viewModel.updateOptions { it.copy(spoofPkg = !it.spoofPkg) } },
                        testTag = "addon_pkg_checkbox"
                    )

                    CustomCertPickerRow(
                        label = strings.customCertLabel,
                        pickedCertName = state.pickedCert?.displayName,
                        pickLabel = strings.pickCert,
                        clearDesc = strings.clearCert,
                        enabled = isDefaultMode && !isBusy,
                        onPick = { certPicker.launch(arrayOf("*/*")) },
                        onClear = viewModel::clearPickedCert
                    )
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { globalExpanded = !globalExpanded }
                        .testTag("toggle_global_settings")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = strings.globalSettings,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Icon(
                            imageVector = if (globalExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            contentDescription = strings.globalSettings
                        )
                    }
                }

                AnimatedVisibility(visible = globalExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FlagCheckboxRow(
                            checked = options.apkEditor,
                            enabled = !isBusy,
                            title = strings.flagApkEditor,
                            subtitle = strings.flagApkEditorSub,
                            flag = "-a",
                            onToggle = { viewModel.updateOptions { it.copy(apkEditor = !it.apkEditor) } },
                            testTag = "global_apkeditor_checkbox"
                        )
                        FlagCheckboxRow(
                            checked = options.unsigned,
                            enabled = !isBusy,
                            title = strings.flagUnsigned,
                            flag = "-u",
                            onToggle = { viewModel.updateOptions { it.copy(unsigned = !it.unsigned) } },
                            testTag = "global_unsigned_checkbox"
                        )
                        FlagCheckboxRow(
                            checked = options.emulator,
                            enabled = !isBusy,
                            title = strings.flagEmulator,
                            flag = "-e",
                            onToggle = { viewModel.updateOptions { it.copy(emulator = !it.emulator) } },
                            testTag = "global_emulator_checkbox"
                        )
                        FlagCheckboxRow(
                            checked = options.byMoon,
                            enabled = !isBusy,
                            title = strings.flagByMoon,
                            subtitle = strings.flagByMoonSub,
                            flag = "-moon",
                            onToggle = { viewModel.updateOptions { it.copy(byMoon = !it.byMoon) } },
                            testTag = "global_moon_checkbox"
                        )
                    }
                }
            }
        }

        Button(
            onClick = viewModel::startPatchJob,
            enabled = state.pickedApk != null && !isBusy,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("start_patching_button"),
            shape = RoundedCornerShape(10.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = strings.startProcessing,
                style = MaterialTheme.typography.labelLarge
            )
        }

        if (state.jobState.phase != JobPhase.IDLE) {
            JobResultCard(
                state = state,
                strings = strings,
                onInstallDirectlyClick = ::triggerDirectInstall,
                onSaveFileClick = {
                    val outName = state.jobState.outputFileName ?: "patched.apk"
                    saveResultPicker.launch(outName)
                },
                onSwitchToLocalClick = viewModel::switchToLocalEngine,
                onResetClick = viewModel::resetJob
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}
