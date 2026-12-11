package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.AppStrings
import com.example.ui.MainUiState
import com.example.ui.MainViewModel
import com.example.ui.components.KeyValueRow
import com.example.ui.components.SectionCard
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalExtendedColors

@Composable
fun CertNscScreen(
    state: MainUiState,
    strings: AppStrings,
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val ext = LocalExtendedColors.current
    val scroll = rememberScrollState()
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var copiedNotice by remember { mutableStateOf(false) }

    val certPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.inspectCertUri(uri)
    }

    val xmlSavePicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/xml")) { uri ->
        if (uri != null) viewModel.exportNscXmlToUri(uri)
    }

    Column(
        modifier = modifier
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = strings.certStudioTitle,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = strings.certStudioSubtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = ext.mutedText
            )
        }

        // X.509 Certificate Inspector
        SectionCard(title = strings.certDetailsTitle) {
            OutlinedButton(
                onClick = { certPicker.launch(arrayOf("*/*")) },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("cert_studio_pick_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.VerifiedUser,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(strings.loadCertButton)
            }

            if (state.isParsingCert) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (state.certError != null) {
                Text(
                    text = state.certError,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }

            state.inspectedCert?.let { cert ->
                KeyValueRow(label = strings.subjectLabel, value = cert.subject)
                KeyValueRow(label = strings.issuerLabel, value = cert.issuer)
                KeyValueRow(
                    label = strings.validityLabel,
                    value = "${cert.notBefore} → ${cert.notAfter}",
                    monoValue = true
                )
                KeyValueRow(label = strings.serialLabel, value = cert.serialHex, monoValue = true)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                        text = "SHA-1: ${cert.sha1}\nSHA-256: ${cert.sha256}",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        // Network Security Config Builder
        val nsc = state.nscConfig
        SectionCard(title = strings.nscBuilderTitle) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                OutlinedTextField(
                    value = nsc.certRawName,
                    onValueChange = { v -> viewModel.updateNscConfig { it.copy(certRawName = v) } },
                    label = { Text(strings.rawNameLabel) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("nsc_raw_name_input")
                )
                OutlinedTextField(
                    value = nsc.domainsText,
                    onValueChange = { v -> viewModel.updateNscConfig { it.copy(domainsText = v) } },
                    label = { Text(strings.domainsLabel) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("nsc_domains_input")
                )
            }

            SwitchOptionRow(
                label = strings.includeCustomCert,
                checked = nsc.includeCustomCert,
                onToggle = { viewModel.updateNscConfig { it.copy(includeCustomCert = !it.includeCustomCert) } },
                testTag = "nsc_custom_cert_switch"
            )
            SwitchOptionRow(
                label = strings.includeSystemCerts,
                checked = nsc.includeSystem,
                onToggle = { viewModel.updateNscConfig { it.copy(includeSystem = !it.includeSystem) } },
                testTag = "nsc_system_cert_switch"
            )
            SwitchOptionRow(
                label = strings.includeUserCerts,
                checked = nsc.includeUser,
                onToggle = { viewModel.updateNscConfig { it.copy(includeUser = !it.includeUser) } },
                testTag = "nsc_user_cert_switch"
            )
            SwitchOptionRow(
                label = strings.cleartextTraffic,
                checked = nsc.cleartextPermitted,
                onToggle = { viewModel.updateNscConfig { it.copy(cleartextPermitted = !it.cleartextPermitted) } },
                testTag = "nsc_cleartext_switch"
            )
            SwitchOptionRow(
                label = strings.overridePins,
                checked = nsc.overridePins,
                onToggle = { viewModel.updateNscConfig { it.copy(overridePins = !it.overridePins) } },
                testTag = "nsc_override_pins_switch"
            )

            // Generated XML Preview
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ext.logBackground,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(12.dp)
                    ) {
                        Text(
                            text = state.generatedNscXml,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.5.sp,
                            lineHeight = 17.sp,
                            color = ext.logText
                        )
                    }
                }
            }

            if (copiedNotice) {
                Text(
                    text = strings.copiedToast,
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.success,
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (state.certMessage != null) {
                Text(
                    text = state.certMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.success,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(state.generatedNscXml))
                        copiedNotice = true
                    },
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("copy_nsc_xml_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(strings.copyXml)
                }

                Button(
                    onClick = { xmlSavePicker.launch("network_security_config.xml") },
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("export_nsc_xml_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SaveAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(strings.exportXml)
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun SwitchOptionRow(
    label: String,
    checked: Boolean,
    onToggle: () -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clickable(onClick = onToggle)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        )
        Switch(
            checked = checked,
            onCheckedChange = { onToggle() }
        )
    }
}
