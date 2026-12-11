package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.FindInPage
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.FindInPage
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.AppLanguage
import com.example.model.AppTab
import com.example.ui.MainViewModel
import com.example.ui.screens.CertNscScreen
import com.example.ui.screens.InspectorScreen
import com.example.ui.screens.PatcherScreen
import com.example.ui.stringsFor
import com.example.ui.theme.ApkPatcherTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ApkPatcherTheme {
                ApkPatcherRoot()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApkPatcherRoot(viewModel: MainViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val strings = stringsFor(state.language)
    val layoutDirection = if (state.language.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr

    if (state.activeTab != AppTab.PATCHER) {
        BackHandler { viewModel.selectTab(AppTab.PATCHER) }
    }

    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 840.dp

            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets.safeDrawing,
                topBar = {
                    TopAppBar(
                        title = {
                            Text(
                                text = strings.appTitle,
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        actions = {
                            TextButton(
                                onClick = viewModel::toggleLanguage,
                                modifier = Modifier.testTag("toggle_language_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Translate,
                                    contentDescription = "Switch Language"
                                )
                                Text(
                                    text = if (state.language == AppLanguage.AR) " EN" else " عربي",
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background,
                            titleContentColor = MaterialTheme.colorScheme.onBackground
                        )
                    )
                },
                bottomBar = {
                    if (!useRail) {
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                            NavigationBarItem(
                                selected = state.activeTab == AppTab.PATCHER,
                                onClick = { viewModel.selectTab(AppTab.PATCHER) },
                                icon = {
                                    Icon(
                                        imageVector = if (state.activeTab == AppTab.PATCHER) Icons.Filled.Build else Icons.Outlined.Build,
                                        contentDescription = strings.navPatcher
                                    )
                                },
                                label = { Text(strings.navPatcher) },
                                modifier = Modifier.testTag("nav_patcher")
                            )
                            NavigationBarItem(
                                selected = state.activeTab == AppTab.INSPECTOR,
                                onClick = { viewModel.selectTab(AppTab.INSPECTOR) },
                                icon = {
                                    Icon(
                                        imageVector = if (state.activeTab == AppTab.INSPECTOR) Icons.Filled.FindInPage else Icons.Outlined.FindInPage,
                                        contentDescription = strings.navInspector
                                    )
                                },
                                label = { Text(strings.navInspector) },
                                modifier = Modifier.testTag("nav_inspector")
                            )
                            NavigationBarItem(
                                selected = state.activeTab == AppTab.CERT_NSC,
                                onClick = { viewModel.selectTab(AppTab.CERT_NSC) },
                                icon = {
                                    Icon(
                                        imageVector = if (state.activeTab == AppTab.CERT_NSC) Icons.Filled.VerifiedUser else Icons.Outlined.VerifiedUser,
                                        contentDescription = strings.navCertNsc
                                    )
                                },
                                label = { Text(strings.navCertNsc) },
                                modifier = Modifier.testTag("nav_cert_nsc")
                            )
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxHeight()
                        ) {
                            NavigationRailItem(
                                selected = state.activeTab == AppTab.PATCHER,
                                onClick = { viewModel.selectTab(AppTab.PATCHER) },
                                icon = {
                                    Icon(
                                        imageVector = if (state.activeTab == AppTab.PATCHER) Icons.Filled.Build else Icons.Outlined.Build,
                                        contentDescription = strings.navPatcher
                                    )
                                },
                                label = { Text(strings.navPatcher) },
                                modifier = Modifier.testTag("rail_patcher")
                            )
                            NavigationRailItem(
                                selected = state.activeTab == AppTab.INSPECTOR,
                                onClick = { viewModel.selectTab(AppTab.INSPECTOR) },
                                icon = {
                                    Icon(
                                        imageVector = if (state.activeTab == AppTab.INSPECTOR) Icons.Filled.FindInPage else Icons.Outlined.FindInPage,
                                        contentDescription = strings.navInspector
                                    )
                                },
                                label = { Text(strings.navInspector) },
                                modifier = Modifier.testTag("rail_inspector")
                            )
                            NavigationRailItem(
                                selected = state.activeTab == AppTab.CERT_NSC,
                                onClick = { viewModel.selectTab(AppTab.CERT_NSC) },
                                icon = {
                                    Icon(
                                        imageVector = if (state.activeTab == AppTab.CERT_NSC) Icons.Filled.VerifiedUser else Icons.Outlined.VerifiedUser,
                                        contentDescription = strings.navCertNsc
                                    )
                                },
                                label = { Text(strings.navCertNsc) },
                                modifier = Modifier.testTag("rail_cert_nsc")
                            )
                        }
                    }

                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        val contentMod = Modifier.widthIn(max = 700.dp)
                        when (state.activeTab) {
                            AppTab.PATCHER -> PatcherScreen(
                                state = state,
                                strings = strings,
                                viewModel = viewModel,
                                modifier = contentMod
                            )
                            AppTab.INSPECTOR -> InspectorScreen(
                                state = state,
                                strings = strings,
                                viewModel = viewModel,
                                modifier = contentMod
                            )
                            AppTab.CERT_NSC -> CertNscScreen(
                                state = state,
                                strings = strings,
                                viewModel = viewModel,
                                modifier = contentMod
                            )
                        }
                    }
                }
            }
        }
    }
}
