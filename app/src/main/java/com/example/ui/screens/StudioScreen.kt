package com.example.ui.screens

import android.view.Surface
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BroadcastOnHome
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface as ComposeSurface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.Ch2SourceMode
import com.example.data.ChannelId
import com.example.ui.DualLinkUiState
import com.example.ui.components.ChannelMonitorCard
import com.example.ui.theme.AmberChannel2
import com.example.ui.theme.CyanChannel1
import com.example.ui.theme.LiveCrimson
import com.example.ui.theme.MonoTelemetryStyle
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.TermuxEmerald
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun StudioScreen(
    uiState: DualLinkUiState,
    onRequestCameraPermission: () -> Unit,
    onToggleBroadcast: () -> Unit,
    onSurfaceAttached: (ChannelId, Surface?) -> Unit,
    onFlipPhoneLens: () -> Unit,
    onScanHardware: () -> Unit,
    onRequestUsbPermission: () -> Unit,
    onUseConcurrentFront: () -> Unit,
    onCopyText: (label: String, text: String) -> Unit,
    onShareSessionLink: () -> Unit,
    onOpenTermuxTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val streamState = uiState.streamState
    val isLive = streamState.isBroadcasting
    val usbNeedsPerm = streamState.hardware.usbUvcDevices.any { !it.hasPermission } &&
        streamState.hardware.externalCamera2Ids.isEmpty()

    val glowColor by animateColorAsState(
        targetValue = if (isLive) LiveCrimson.copy(alpha = 0.16f) else CyanChannel1.copy(alpha = 0.08f),
        label = "studio_glow"
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(glowColor, Color.Transparent),
                        center = Offset(size.width * 0.5f, 0f),
                        radius = size.width * 0.9f
                    )
                )
            }
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Top Control Room Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "DualLink",
                        style = MaterialTheme.typography.headlineSmall,
                        color = TextPrimary
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (isLive) LiveCrimson.copy(alpha = 0.22f)
                                else StudioSurfaceElevated
                            )
                            .border(
                                1.dp,
                                if (isLive) LiveCrimson else StudioOutline,
                                RoundedCornerShape(6.dp)
                            )
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = if (isLive) formatUptime(streamState.sessionUptimeSec) else "2026 HW RTMP",
                            style = MonoTelemetryStyle.copy(fontWeight = FontWeight.Bold),
                            color = if (isLive) LiveCrimson else CyanChannel1
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "LAN ${streamState.lanIpAddress}:${uiState.config.rtmpPort} · ${uiState.config.targetFps.label} · ${if (uiState.config.ultraLowLatency) "0-BFrame Low-Latency" else "Standard"}",
                    style = MonoTelemetryStyle,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onScanHardware,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(StudioSurfaceElevated)
                    .testTag("refresh_hardware_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = "Rescan USB cameras and network IP",
                    tint = CyanChannel1
                )
            }
        }

        // Camera Permission Gate Banner if needed
        if (!uiState.hasCameraPermission) {
            ComposeSurface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurfaceElevated,
                border = BorderStroke(1.dp, CyanChannel1.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Videocam,
                            contentDescription = null,
                            tint = CyanChannel1
                        )
                        Text(
                            text = "Camera Hardware Access Required",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary
                        )
                    }
                    Text(
                        text = "DualLink needs Camera access to open your phone sensor (CH-1) and external USB-C camera HAL (CH-2) simultaneously with zero-copy MediaCodec encoding.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                    Button(
                        onClick = onRequestCameraPermission,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyanChannel1,
                            contentColor = ObsidianCanvas
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("grant_camera_button")
                    ) {
                        Text("Grant Camera Access", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }

        // Global Error Notice
        streamState.globalError?.let { errorMsg ->
            ComposeSurface(
                shape = RoundedCornerShape(12.dp),
                color = LiveCrimson.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, LiveCrimson.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = errorMsg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = LiveCrimson,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        // Dual Viewfinder Monitors (Adaptive: Side-by-Side on Wide Screens, Stacked on Phones)
        val ch1Url = if (uiState.preferLoopbackLinks) uiState.links.ch1LoopbackRtmp else uiState.links.ch1LanRtmp
        val ch2Url = if (uiState.preferLoopbackLinks) uiState.links.ch2LoopbackRtmp else uiState.links.ch2LanRtmp

        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            if (maxWidth >= 660.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    ChannelMonitorCard(
                        telemetry = streamState.ch1Telemetry,
                        rtmpPathLabel = ch1Url,
                        onSurfaceAttached = { s -> onSurfaceAttached(ChannelId.CH1_PHONE, s) },
                        onFlipPhoneLens = onFlipPhoneLens,
                        modifier = Modifier.weight(1f)
                    )
                    ChannelMonitorCard(
                        telemetry = streamState.ch2Telemetry,
                        rtmpPathLabel = ch2Url,
                        isUsbDetectedWithoutPermission = usbNeedsPerm,
                        canSwitchToConcurrentFront = streamState.hardware.frontCameraId != null &&
                            uiState.config.ch2SourceMode != Ch2SourceMode.CONCURRENT_FRONT,
                        onSurfaceAttached = { s -> onSurfaceAttached(ChannelId.CH2_USB, s) },
                        onScanUsb = onScanHardware,
                        onRequestUsbPermission = onRequestUsbPermission,
                        onUseConcurrentFront = onUseConcurrentFront,
                        modifier = Modifier.weight(1f)
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ChannelMonitorCard(
                        telemetry = streamState.ch1Telemetry,
                        rtmpPathLabel = ch1Url,
                        onSurfaceAttached = { s -> onSurfaceAttached(ChannelId.CH1_PHONE, s) },
                        onFlipPhoneLens = onFlipPhoneLens
                    )
                    ChannelMonitorCard(
                        telemetry = streamState.ch2Telemetry,
                        rtmpPathLabel = ch2Url,
                        isUsbDetectedWithoutPermission = usbNeedsPerm,
                        canSwitchToConcurrentFront = streamState.hardware.frontCameraId != null &&
                            uiState.config.ch2SourceMode != Ch2SourceMode.CONCURRENT_FRONT,
                        onSurfaceAttached = { s -> onSurfaceAttached(ChannelId.CH2_USB, s) },
                        onScanUsb = onScanHardware,
                        onRequestUsbPermission = onRequestUsbPermission,
                        onUseConcurrentFront = onUseConcurrentFront
                    )
                }
            }
        }

        // Master Broadcast Trigger
        Button(
            onClick = onToggleBroadcast,
            enabled = uiState.hasCameraPermission,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isLive) LiveCrimson else CyanChannel1,
                contentColor = if (isLive) TextPrimary else ObsidianCanvas,
                disabledContainerColor = StudioSurfaceElevated,
                disabledContentColor = TextSecondary
            ),
            contentPadding = PaddingValues(vertical = 16.dp, horizontal = 20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .testTag("go_live_button")
        ) {
            Icon(
                imageVector = if (isLive) Icons.Filled.StopCircle else Icons.Filled.BroadcastOnHome,
                contentDescription = null,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = if (isLive) "STOP DUAL-CHANNEL RTMP" else "GO LIVE · DUAL RTMP SERVER",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        }

        // Termux Sharable Quick-Strip
        ComposeSurface(
            shape = RoundedCornerShape(16.dp),
            color = StudioSurface,
            border = BorderStroke(1.dp, if (isLive) TermuxEmerald.copy(alpha = 0.55f) else StudioOutline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(if (streamState.isManifestServerRunning) TermuxEmerald else TextSecondary)
                        )
                        Text(
                            text = "TERMUX SHARABLE SESSION LINK",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenTermuxTab,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        border = BorderStroke(1.dp, TermuxEmerald.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .testTag("open_termux_hub_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Terminal,
                            contentDescription = null,
                            tint = TermuxEmerald,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text("Snippets", style = MonoTelemetryStyle, color = TermuxEmerald)
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ObsidianCanvas)
                        .border(1.dp, StudioOutline, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = uiState.links.termuxOneLinerLoopback,
                        style = MonoTelemetryStyle,
                        color = TermuxEmerald,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onCopyText("Termux command", uiState.links.termuxOneLinerLoopback)
                        },
                        border = BorderStroke(1.dp, StudioOutline),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("copy_termux_cmd_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = null,
                            tint = CyanChannel1,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Copy Cmd", color = TextPrimary)
                    }

                    Button(
                        onClick = onShareSessionLink,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TermuxEmerald,
                            contentColor = ObsidianCanvas
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("share_link_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Share,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Share Link", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
    }
}

private fun formatUptime(seconds: Long): String {
    val hrs = seconds / 3600
    val mins = (seconds % 3600) / 60
    val secs = seconds % 60
    return if (hrs > 0) "%02d:%02d:%02d".format(hrs, mins, secs)
    else "%02d:%02d".format(mins, secs)
}
