package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.ApkAnalyzer
import com.example.ui.AppStrings
import com.example.ui.MainUiState
import com.example.ui.MainViewModel
import com.example.ui.components.DashedPickerBox
import com.example.ui.components.KeyValueRow
import com.example.ui.components.SectionCard
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalExtendedColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InspectorScreen(
    state: MainUiState,
    strings: AppStrings,
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val ext = LocalExtendedColors.current
    val scroll = rememberScrollState()
    var pendingSplitToExtract by remember { mutableStateOf<String?>(null) }
    var permissionsExpanded by remember { mutableStateOf(false) }

    val scanPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.scanApkUri(uri)
    }

    val extractSplitPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { uri ->
        val entry = pendingSplitToExtract
        if (uri != null && entry != null) {
            viewModel.exportSplitEntry(entry, uri)
        }
        pendingSplitToExtract = null
    }

    Column(
        modifier = modifier
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = strings.inspectorTitle,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = strings.inspectorSubtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = ext.mutedText
            )
        }

        SectionCard {
            DashedPickerBox(
                prompt = strings.pickToScan,
                subtitle = strings.supportedExts,
                pickedFileName = state.scanResult?.fileName,
                pickedMeta = state.scanResult?.let {
                    "${ApkAnalyzer.formatBytes(it.fileSizeBytes)} • ${it.entryCount} entries"
                },
                onClick = { scanPicker.launch(arrayOf("*/*")) },
                testTag = "inspector_pick_apk_button"
            )

            if (state.isScanningApk) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = strings.scanningWait,
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.mutedText
                )
            }

            if (state.scanError != null) {
                Text(
                    text = state.scanError,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }

            if (state.inspectorMessage != null) {
                Text(
                    text = state.inspectorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = ext.success,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        val scan = state.scanResult
        if (scan == null && !state.isScanningApk) {
            SectionCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Inventory2,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = strings.emptyInspectorTip,
                        style = MaterialTheme.typography.bodyMedium,
                        color = ext.mutedText
                    )
                }
            }
        }

        if (scan != null) {
            // Send to Patcher CTA
            Button(
                onClick = viewModel::sendInspectedApkToPatcher,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("send_inspected_to_patcher_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Send,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(strings.sendToPatcher)
            }

            // Package summary
            SectionCard(title = strings.packageSummary) {
                KeyValueRow(
                    label = strings.appLabel,
                    value = scan.appLabel ?: "—"
                )
                KeyValueRow(
                    label = strings.packageName,
                    value = scan.packageName ?: "—",
                    monoValue = true
                )
                KeyValueRow(
                    label = strings.versionLabel,
                    value = listOfNotNull(
                        scan.versionName,
                        scan.versionCode?.let { "($it)" }
                    ).joinToString(" ").ifBlank { "—" },
                    monoValue = true
                )
                KeyValueRow(
                    label = strings.sdkLabel,
                    value = "min ${scan.minSdk ?: "?"} / target ${scan.targetSdk ?: "?"}",
                    monoValue = true
                )
                KeyValueRow(
                    label = strings.zipIntegrity,
                    value = if (scan.isValidZip) {
                        "OK • Manifest: ${if (scan.hasManifest) "Yes" else "No"}"
                    } else {
                        scan.corruptEntry ?: "Corrupt"
                    }
                )
            }

            // Frameworks & Native Footprint (Scan.py equivalent)
            SectionCard(title = strings.frameworksTitle) {
                KeyValueRow(
                    label = strings.dexCountLabel,
                    value = "${scan.dexCount}",
                    monoValue = true
                )
                KeyValueRow(
                    label = strings.abisLabel,
                    value = if (scan.abis.isEmpty()) "Pure Dalvik / None" else scan.abis.joinToString(", "),
                    monoValue = true
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AssistChip(
                        onClick = {},
                        label = {
                            Text(
                                if (scan.hasFlutterLib) strings.flutterDetected else "Flutter: ${strings.notDetected}"
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (scan.hasFlutterLib) Icons.Outlined.WarningAmber else Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = if (scan.hasFlutterLib) ext.signal else ext.mutedText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    )
                    AssistChip(
                        onClick = {},
                        label = {
                            Text(
                                if (scan.hasPairipLib) strings.pairipDetected else "Pairip: ${strings.notDetected}"
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (scan.hasPairipLib) Icons.Outlined.Shield else Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = if (scan.hasPairipLib) ext.signal else ext.mutedText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    )
                }
            }

            // Split APK Entries (for .apks / .apkm / .xapk)
            if (scan.splitEntries.isNotEmpty()) {
                SectionCard(title = "${strings.splitEntriesTitle} (${scan.splitEntries.size})") {
                    scan.splitEntries.forEachIndexed { idx, split ->
                        if (idx > 0) HorizontalDivider(color = ext.subtleOutline)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                    Text(
                                        text = split.name,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Text(
                                    text = ApkAnalyzer.formatBytes(split.uncompressedBytes),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ext.mutedText
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    pendingSplitToExtract = split.name
                                    val cleanOut = split.name.substringAfterLast('/')
                                    extractSplitPicker.launch(cleanOut)
                                },
                                modifier = Modifier.testTag("extract_split_${idx}")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Download,
                                    contentDescription = strings.extractSplit,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(strings.extractSplit)
                            }
                        }
                    }
                }
            }

            // Signing Certificates
            if (scan.signingCerts.isNotEmpty()) {
                SectionCard(title = strings.signingCertsTitle) {
                    scan.signingCerts.forEachIndexed { idx, cert ->
                        if (idx > 0) HorizontalDivider(color = ext.subtleOutline)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "${cert.fileName} (${cert.sigAlg})",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "${strings.subjectLabel}: ${cert.subject}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Text(
                                    text = "SHA-1: ${cert.sha1}\nSHA-256: ${cert.sha256}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp,
                                    color = ext.mutedText
                                )
                            }
                        }
                    }
                }
            }

            // Permissions
            SectionCard {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { permissionsExpanded = !permissionsExpanded }
                        .testTag("toggle_permissions_list")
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
                            text = "${strings.permissionsTitle} (${scan.permissions.size})",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Icon(
                            imageVector = if (permissionsExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            contentDescription = strings.permissionsTitle
                        )
                    }
                }
                AnimatedVisibility(visible = permissionsExpanded) {
                    if (scan.permissions.isEmpty()) {
                        Text(
                            text = strings.noPermissions,
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.mutedText
                        )
                    } else {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                scan.permissions.forEach { perm ->
                                    Text(
                                        text = perm,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}
