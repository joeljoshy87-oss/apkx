package com.example.ui.components

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface as ComposeSurface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.data.ChannelId
import com.example.data.ChannelTelemetry
import com.example.ui.theme.AmberChannel2
import com.example.ui.theme.CyanChannel1
import com.example.ui.theme.LiveCrimson
import com.example.ui.theme.MonoTelemetryStyle
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.TermuxEmerald
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun ChannelMonitorCard(
    telemetry: ChannelTelemetry,
    rtmpPathLabel: String,
    isUsbDetectedWithoutPermission: Boolean = false,
    canSwitchToConcurrentFront: Boolean = false,
    onSurfaceAttached: (Surface?) -> Unit,
    onFlipPhoneLens: (() -> Unit)? = null,
    onScanUsb: (() -> Unit)? = null,
    onRequestUsbPermission: (() -> Unit)? = null,
    onUseConcurrentFront: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val isPhoneChannel = telemetry.channelId == ChannelId.CH1_PHONE
    val channelAccent = if (isPhoneChannel) CyanChannel1 else AmberChannel2

    val borderColor by animateColorAsState(
        targetValue = when {
            telemetry.isLiveStreaming -> LiveCrimson
            telemetry.isPreviewActive -> channelAccent.copy(alpha = 0.7f)
            else -> StudioOutline
        },
        label = "monitor_border"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "tally_pulse")
    val tallyAlpha by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 650),
            repeatMode = RepeatMode.Reverse
        ),
        label = "tally_dot_alpha"
    )

    ComposeSurface(
        modifier = modifier
            .fillMaxWidth()
            .testTag(if (isPhoneChannel) "ch1_monitor_card" else "ch2_monitor_card"),
        shape = RoundedCornerShape(16.dp),
        color = StudioSurface,
        border = BorderStroke(if (telemetry.isLiveStreaming) 1.5.dp else 1.dp, borderColor)
    ) {
        Column {
            // Live Viewfinder Area
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(ObsidianCanvas)
            ) {
                // Hardware TextureView Surface
                CameraSurfaceView(
                    channelId = telemetry.channelId,
                    onSurfaceAttached = onSurfaceAttached,
                    modifier = Modifier.fillMaxSize()
                )

                // Standby Visual Overlay when camera preview is not active
                if (!telemetry.isPreviewActive) {
                    if (!isPhoneChannel) {
                        Image(
                            painter = painterResource(id = R.drawable.img_usb_standby_1795873440531),
                            contentDescription = "USB webcam standby calibration monitor",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .alpha(0.65f)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        ObsidianCanvas.copy(alpha = 0.45f),
                                        ObsidianCanvas.copy(alpha = 0.80f)
                                    )
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 20.dp)
                        ) {
                            Icon(
                                imageVector = if (isPhoneChannel) Icons.Filled.Videocam else Icons.Filled.Usb,
                                contentDescription = null,
                                tint = channelAccent,
                                modifier = Modifier.size(30.dp)
                            )
                            Text(
                                text = telemetry.errorMessage ?: telemetry.statusMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!isPhoneChannel) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (isUsbDetectedWithoutPermission && onRequestUsbPermission != null) {
                                        FilledTonalButton(
                                            onClick = onRequestUsbPermission,
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                            colors = ButtonDefaults.filledTonalButtonColors(
                                                containerColor = AmberChannel2,
                                                contentColor = ObsidianCanvas
                                            ),
                                            modifier = Modifier.testTag("authorize_usb_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.LockOpen,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text("Authorize USB", style = MaterialTheme.typography.labelLarge)
                                        }
                                    } else if (onScanUsb != null) {
                                        FilledTonalButton(
                                            onClick = onScanUsb,
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                            colors = ButtonDefaults.filledTonalButtonColors(
                                                containerColor = AmberChannel2.copy(alpha = 0.2f),
                                                contentColor = AmberChannel2
                                            ),
                                            modifier = Modifier.testTag("scan_usb_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Refresh,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text("Scan USB-C", style = MaterialTheme.typography.labelLarge)
                                        }
                                    }
                                    if (canSwitchToConcurrentFront && onUseConcurrentFront != null) {
                                        OutlinedButton(
                                            onClick = onUseConcurrentFront,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                            border = BorderStroke(1.dp, StudioOutline),
                                            modifier = Modifier.testTag("use_concurrent_front_button")
                                        ) {
                                            Text(
                                                "Use Front Cam",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = TextPrimary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Top HUD Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    ObsidianCanvas.copy(alpha = 0.82f),
                                    Color.Transparent
                                )
                            )
                        )
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(channelAccent.copy(alpha = 0.2f))
                                .border(1.dp, channelAccent.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = telemetry.channelId.displayCode,
                                style = MonoTelemetryStyle.copy(fontWeight = FontWeight.Bold),
                                color = channelAccent
                            )
                        }
                        Text(
                            text = telemetry.activePipelineTag,
                            style = MonoTelemetryStyle,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (telemetry.localSubscribers > 0) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(TermuxEmerald.copy(alpha = 0.2f))
                                    .border(1.dp, TermuxEmerald.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 7.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = "${telemetry.localSubscribers} CLIENT${if (telemetry.localSubscribers > 1) "S" else ""}",
                                    style = MonoTelemetryStyle.copy(fontWeight = FontWeight.Bold),
                                    color = TermuxEmerald
                                )
                            }
                        }

                        // ON AIR / STANDBY Pill
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (telemetry.isLiveStreaming) LiveCrimson.copy(alpha = 0.25f)
                                    else ObsidianCanvas.copy(alpha = 0.7f)
                                )
                                .border(
                                    1.dp,
                                    if (telemetry.isLiveStreaming) LiveCrimson else StudioOutline,
                                    RoundedCornerShape(6.dp)
                                )
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .alpha(if (telemetry.isLiveStreaming) tallyAlpha else 1f)
                                    .clip(CircleShape)
                                    .background(
                                        if (telemetry.isLiveStreaming) LiveCrimson else TextSecondary
                                    )
                            )
                            Text(
                                text = if (telemetry.isLiveStreaming) "ON AIR" else "STANDBY",
                                style = MonoTelemetryStyle.copy(fontWeight = FontWeight.Bold),
                                color = if (telemetry.isLiveStreaming) LiveCrimson else TextSecondary
                            )
                        }
                    }
                }

                // Bottom Telemetry Bar inside Monitor
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    ObsidianCanvas.copy(alpha = 0.88f)
                                )
                            )
                        )
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val fpsText = if (telemetry.isLiveStreaming) {
                        "%.1f FPS".format(telemetry.fps)
                    } else {
                        "READY"
                    }
                    val kbpsText = if (telemetry.isLiveStreaming) {
                        "${telemetry.bitrateKbps} kbps"
                    } else {
                        telemetry.resolutionText
                    }
                    val latencyText = if (telemetry.isLiveStreaming && telemetry.encoderLatencyMs > 0) {
                        "${telemetry.encoderLatencyMs}ms"
                    } else {
                        "HW ZERO-COPY"
                    }
                    Text(
                        text = "$fpsText · $kbpsText · $latencyText",
                        style = MonoTelemetryStyle,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    if (isPhoneChannel && onFlipPhoneLens != null) {
                        IconButton(
                            onClick = onFlipPhoneLens,
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("flip_phone_lens_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Cameraswitch,
                                contentDescription = "Switch phone camera lens",
                                tint = CyanChannel1,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            // Channel Route Strip Footer
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioSurface)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Sensors,
                        contentDescription = null,
                        tint = channelAccent,
                        modifier = Modifier.size(16.dp)
                    )
                    Column {
                        Text(
                            text = telemetry.activeSourceLabel,
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = rtmpPathLabel,
                            style = MonoTelemetryStyle,
                            color = channelAccent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (telemetry.externalPushConnected) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(TermuxEmerald.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = "PUSH OK",
                            style = MonoTelemetryStyle,
                            color = TermuxEmerald
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CameraSurfaceView(
    channelId: ChannelId,
    onSurfaceAttached: (Surface?) -> Unit,
    modifier: Modifier = Modifier
) {
    var activeSurface by remember(channelId) { mutableStateOf<Surface?>(null) }

    DisposableEffect(channelId) {
        onDispose {
            onSurfaceAttached(null)
            activeSurface?.release()
            activeSurface = null
        }
    }

    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                isOpaque = true
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(
                        surfaceTexture: SurfaceTexture,
                        width: Int,
                        height: Int
                    ) {
                        val s = Surface(surfaceTexture)
                        activeSurface?.release()
                        activeSurface = s
                        onSurfaceAttached(s)
                    }

                    override fun onSurfaceTextureSizeChanged(
                        surfaceTexture: SurfaceTexture,
                        width: Int,
                        height: Int
                    ) {
                    }

                    override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                        onSurfaceAttached(null)
                        activeSurface?.release()
                        activeSurface = null
                        return true
                    }

                    override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) {
                    }
                }
            }
        },
        modifier = modifier
    )
}
