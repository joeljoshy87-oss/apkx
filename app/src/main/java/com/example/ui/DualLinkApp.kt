package com.example.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.Ch2SourceMode
import com.example.ui.screens.PipelineConfigScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.screens.TermuxLinkScreen
import com.example.ui.theme.CyanChannel1
import com.example.ui.theme.CyanChannel1Container
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.TextSecondary

@Composable
fun DualLinkApp(
    viewModel: MainViewModel = viewModel()
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val requiredPermissions = remember {
        buildList {
            add(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val cameraGranted = results[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        viewModel.onCameraPermissionResult(cameraGranted)
        if (!cameraGranted) {
            viewModel.postMessage("Camera permission is required for live dual streaming")
        }
    }

    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        viewModel.onCameraPermissionResult(granted)
        if (!granted) {
            permissionLauncher.launch(requiredPermissions)
        }
    }

    LaunchedEffect(snackbarMessage) {
        snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearMessage()
        }
    }

    // Back gesture on secondary tabs returns cleanly to Studio
    BackHandler(enabled = uiState.selectedTab != DualLinkTab.STUDIO) {
        viewModel.selectTab(DualLinkTab.STUDIO)
    }

    val copyToClipboard: (String, String) -> Unit = { label, text ->
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        viewModel.postMessage("Copied $label")
    }

    val shareBundle: () -> Unit = {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "DualLink Multichannel RTMP Links")
            putExtra(Intent.EXTRA_TEXT, uiState.links.shareableBundleText)
        }
        context.startActivity(Intent.createChooser(shareIntent, "Share DualLink Session Links"))
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 700.dp

        Scaffold(
            containerColor = ObsidianCanvas,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar(
                        containerColor = StudioSurface,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        DualLinkTab.entries.forEach { tab ->
                            val selected = uiState.selectedTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(tab) },
                                icon = {
                                    Icon(
                                        imageVector = tabIcon(tab, selected),
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = CyanChannel1,
                                    selectedTextColor = CyanChannel1,
                                    indicatorColor = CyanChannel1Container,
                                    unselectedIconColor = TextSecondary,
                                    unselectedTextColor = TextSecondary
                                ),
                                modifier = Modifier.testTag("nav_${tab.route}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(
                        containerColor = StudioSurface,
                        modifier = Modifier.statusBarsPadding()
                    ) {
                        DualLinkTab.entries.forEach { tab ->
                            val selected = uiState.selectedTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(tab) },
                                icon = {
                                    Icon(
                                        imageVector = tabIcon(tab, selected),
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = CyanChannel1,
                                    selectedTextColor = CyanChannel1,
                                    indicatorColor = CyanChannel1Container,
                                    unselectedIconColor = TextSecondary,
                                    unselectedTextColor = TextSecondary
                                ),
                                modifier = Modifier.testTag("nav_${tab.route}")
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (uiState.selectedTab) {
                        DualLinkTab.STUDIO -> StudioScreen(
                            uiState = uiState,
                            onRequestCameraPermission = {
                                permissionLauncher.launch(requiredPermissions)
                            },
                            onToggleBroadcast = viewModel::toggleBroadcast,
                            onSurfaceAttached = viewModel::attachPreviewSurface,
                            onFlipPhoneLens = viewModel::togglePhoneLens,
                            onScanHardware = viewModel::scanHardwareAndNetwork,
                            onRequestUsbPermission = { viewModel.requestUsbPermission(null) },
                            onUseConcurrentFront = {
                                viewModel.setCh2SourceMode(Ch2SourceMode.CONCURRENT_FRONT)
                            },
                            onCopyText = copyToClipboard,
                            onShareSessionLink = shareBundle,
                            onOpenTermuxTab = { viewModel.selectTab(DualLinkTab.TERMUX) }
                        )

                        DualLinkTab.TERMUX -> TermuxLinkScreen(
                            uiState = uiState,
                            onSetPreferLoopback = viewModel::setPreferLoopbackLinks,
                            onCopyText = copyToClipboard,
                            onShareSessionLink = shareBundle
                        )

                        DualLinkTab.PIPELINE -> PipelineConfigScreen(
                            uiState = uiState,
                            onUpdateCh1Resolution = viewModel::updateCh1Resolution,
                            onUpdateCh2Resolution = viewModel::updateCh2Resolution,
                            onUpdateFps = viewModel::updateTargetFps,
                            onUpdateCh1Bitrate = viewModel::updateCh1Bitrate,
                            onUpdateCh2Bitrate = viewModel::updateCh2Bitrate,
                            onUpdateUltraLowLatency = viewModel::updateUltraLowLatency,
                            onUpdateKeyframeSec = viewModel::updateKeyframeInterval,
                            onSetCh2SourceMode = viewModel::setCh2SourceMode,
                            onUpdatePorts = { rtmpPort, manifestPort ->
                                viewModel.updatePorts(rtmpPort, manifestPort)
                                viewModel.postMessage("Saved RTMP:$rtmpPort & HTTP:$manifestPort")
                            },
                            onUpdateExternalPush = { enabled, ch1, ch2 ->
                                viewModel.updateExternalPush(enabled, ch1, ch2)
                                if (enabled) viewModel.postMessage("Saved outbound RTMP push settings")
                            },
                            onRequestUsbPermission = { devName ->
                                viewModel.requestUsbPermission(devName)
                            },
                            onScanHardware = viewModel::scanHardwareAndNetwork
                        )
                    }
                }
            }
        }
    }
}

private fun tabIcon(tab: DualLinkTab, selected: Boolean) = when (tab) {
    DualLinkTab.STUDIO -> if (selected) Icons.Filled.Videocam else Icons.Outlined.Videocam
    DualLinkTab.TERMUX -> if (selected) Icons.Filled.Terminal else Icons.Outlined.Terminal
    DualLinkTab.PIPELINE -> if (selected) Icons.Filled.Tune else Icons.Outlined.Tune
}
