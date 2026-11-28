package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.Ch2SourceMode
import com.example.data.FpsPreset
import com.example.data.ResolutionPreset
import com.example.ui.DualLinkUiState
import com.example.ui.theme.AmberChannel2
import com.example.ui.theme.CyanChannel1
import com.example.ui.theme.MonoTelemetryStyle
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.TermuxEmerald
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlin.math.roundToInt

@Composable
fun PipelineConfigScreen(
    uiState: DualLinkUiState,
    onUpdateCh1Resolution: (ResolutionPreset) -> Unit,
    onUpdateCh2Resolution: (ResolutionPreset) -> Unit,
    onUpdateFps: (FpsPreset) -> Unit,
    onUpdateCh1Bitrate: (Int) -> Unit,
    onUpdateCh2Bitrate: (Int) -> Unit,
    onUpdateUltraLowLatency: (Boolean) -> Unit,
    onUpdateKeyframeSec: (Int) -> Unit,
    onSetCh2SourceMode: (Ch2SourceMode) -> Unit,
    onUpdatePorts: (rtmpPort: Int, manifestPort: Int) -> Unit,
    onUpdateExternalPush: (enabled: Boolean, ch1Url: String, ch2Url: String) -> Unit,
    onRequestUsbPermission: (String) -> Unit,
    onScanHardware: () -> Unit,
    modifier: Modifier = Modifier
) {
    val config = uiState.config
    val hw = uiState.streamState.hardware
    val isLive = uiState.streamState.isBroadcasting

    var rtmpPortInput by remember(config.rtmpPort) { mutableStateOf(config.rtmpPort.toString()) }
    var manifestPortInput by remember(config.manifestHttpPort) { mutableStateOf(config.manifestHttpPort.toString()) }
    var ch1PushInput by remember(config.ch1PushUrl) { mutableStateOf(config.ch1PushUrl) }
    var ch2PushInput by remember(config.ch2PushUrl) { mutableStateOf(config.ch2PushUrl) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column {
            Text(
                text = "Hardware Pipeline",
                style = MaterialTheme.typography.headlineSmall,
                color = TextPrimary
            )
            Text(
                text = if (isLive) "Stop live broadcast to apply resolution/port changes"
                else "MediaCodec Surface Zero-Copy · KEY_LOW_LATENCY · CBR",
                style = MonoTelemetryStyle,
                color = if (isLive) AmberChannel2 else TextSecondary
            )
        }

        // Hardware Camera & USB-C Bus Inventory
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = StudioSurface,
            border = BorderStroke(1.dp, StudioOutline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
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
                        Icon(
                            imageVector = Icons.Filled.Usb,
                            contentDescription = null,
                            tint = AmberChannel2
                        )
                        Text(
                            text = "DETECTED CAMERA HARDWARE",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary
                        )
                    }
                    Button(
                        onClick = onScanHardware,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = StudioSurfaceElevated,
                            contentColor = AmberChannel2
                        ),
                        modifier = Modifier
                            .heightIn(min = 40.dp)
                            .testTag("config_scan_bus_button")
                    ) {
                        Text("Rescan", style = MaterialTheme.typography.labelMedium)
                    }
                }

                HardwareStatusRow(
                    label = "Phone Back / Front IDs",
                    value = "Back=${hw.backCameraId ?: "—"} · Front=${hw.frontCameraId ?: "—"}",
                    accent = CyanChannel1
                )
                HardwareStatusRow(
                    label = "Camera2 External USB HAL",
                    value = if (hw.externalCamera2Ids.isEmpty()) "None detected"
                    else "IDs: ${hw.externalCamera2Ids.joinToString()}",
                    accent = if (hw.externalCamera2Ids.isNotEmpty()) TermuxEmerald else TextSecondary
                )
                HardwareStatusRow(
                    label = "Concurrent Onboard Dual",
                    value = if (hw.supportsConcurrentDualCamera) "Supported (API 30+)" else "Device-limited",
                    accent = if (hw.supportsConcurrentDualCamera) TermuxEmerald else TextSecondary
                )

                if (hw.usbUvcDevices.isNotEmpty()) {
                    hw.usbUvcDevices.forEach { dev ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(ObsidianCanvas)
                                .border(1.dp, AmberChannel2.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = dev.productName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TextPrimary
                                )
                                Text(
                                    text = "USB ${dev.usbIdHex} · ${dev.interfaceSummary}",
                                    style = MonoTelemetryStyle,
                                    color = AmberChannel2
                                )
                            }
                            if (!dev.hasPermission) {
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    onClick = { onRequestUsbPermission(dev.deviceName) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = AmberChannel2,
                                        contentColor = ObsidianCanvas
                                    ),
                                    modifier = Modifier.heightIn(min = 44.dp)
                                ) {
                                    Text("Allow", style = MaterialTheme.typography.labelLarge)
                                }
                            } else {
                                Text(
                                    text = "GRANTED",
                                    style = MonoTelemetryStyle.copy(fontWeight = FontWeight.Bold),
                                    color = TermuxEmerald
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = "No USB-C UVC webcam currently attached. Plug in any UVC webcam via USB-C/OTG to auto-bind CH-2.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }

                Spacer(Modifier.height(4.dp))
                Text(
                    text = "CH-2 Capture Source Priority",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Ch2SourceMode.entries.forEach { mode ->
                        FilterChip(
                            selected = config.ch2SourceMode == mode,
                            onClick = { onSetCh2SourceMode(mode) },
                            label = { Text(mode.label, style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = AmberChannel2.copy(alpha = 0.2f),
                                selectedLabelColor = AmberChannel2
                            )
                        )
                    }
                }
            }
        }

        // Low-Latency Hardware Encoder Tuning
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = StudioSurface,
            border = BorderStroke(1.dp, StudioOutline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Speed,
                        contentDescription = null,
                        tint = CyanChannel1
                    )
                    Text(
                        text = "HW ENCODER · LOW-LATENCY TUNING",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary
                    )
                }

                // Ultra-Low-Latency Switch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Ultra-Low-Latency (KEY_LOW_LATENCY)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextPrimary
                        )
                        Text(
                            text = "Zero B-frames, realtime DSP priority, 1s IDR sync",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    Switch(
                        checked = config.ultraLowLatency,
                        onCheckedChange = onUpdateUltraLowLatency,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianCanvas,
                            checkedTrackColor = CyanChannel1
                        ),
                        modifier = Modifier.testTag("ultra_low_latency_switch")
                    )
                }

                // Target FPS
                Text("Frame Pacing", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FpsPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = config.targetFps == preset,
                            onClick = { onUpdateFps(preset) },
                            label = { Text(preset.label, style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CyanChannel1.copy(alpha = 0.2f),
                                selectedLabelColor = CyanChannel1
                            )
                        )
                    }
                    listOf(1, 2).forEach { idrSec ->
                        FilterChip(
                            selected = config.keyframeIntervalSec == idrSec,
                            onClick = { onUpdateKeyframeSec(idrSec) },
                            label = { Text("IDR ${idrSec}s", style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = TermuxEmerald.copy(alpha = 0.2f),
                                selectedLabelColor = TermuxEmerald
                            )
                        )
                    }
                }

                // CH-1 Resolution & Bitrate
                Text(
                    text = "CH-1 Phone Cam · ${config.ch1Resolution.width}×${config.ch1Resolution.height} @ ${config.ch1BitrateKbps} kbps",
                    style = MonoTelemetryStyle,
                    color = CyanChannel1
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ResolutionPreset.entries.forEach { res ->
                        FilterChip(
                            selected = config.ch1Resolution == res,
                            onClick = { onUpdateCh1Resolution(res) },
                            label = { Text(res.label, style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CyanChannel1.copy(alpha = 0.2f),
                                selectedLabelColor = CyanChannel1
                            )
                        )
                    }
                }
                Slider(
                    value = config.ch1BitrateKbps.toFloat(),
                    onValueChange = { onUpdateCh1Bitrate((it / 250f).roundToInt() * 250) },
                    valueRange = 1000f..8000f,
                    colors = SliderDefaults.colors(
                        thumbColor = CyanChannel1,
                        activeTrackColor = CyanChannel1
                    )
                )

                // CH-2 Resolution & Bitrate
                Text(
                    text = "CH-2 USB Webcam · ${config.ch2Resolution.width}×${config.ch2Resolution.height} @ ${config.ch2BitrateKbps} kbps",
                    style = MonoTelemetryStyle,
                    color = AmberChannel2
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ResolutionPreset.entries.forEach { res ->
                        FilterChip(
                            selected = config.ch2Resolution == res,
                            onClick = { onUpdateCh2Resolution(res) },
                            label = { Text(res.label, style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = AmberChannel2.copy(alpha = 0.2f),
                                selectedLabelColor = AmberChannel2
                            )
                        )
                    }
                }
                Slider(
                    value = config.ch2BitrateKbps.toFloat(),
                    onValueChange = { onUpdateCh2Bitrate((it / 250f).roundToInt() * 250) },
                    valueRange = 1000f..8000f,
                    colors = SliderDefaults.colors(
                        thumbColor = AmberChannel2,
                        activeTrackColor = AmberChannel2
                    )
                )
            }
        }

        // Embedded Server Ports
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = StudioSurface,
            border = BorderStroke(1.dp, StudioOutline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Router,
                        contentDescription = null,
                        tint = TermuxEmerald
                    )
                    Text(
                        text = "EMBEDDED SERVER PORTS",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = rtmpPortInput,
                        onValueChange = { rtmpPortInput = it.filter(Char::isDigit).take(5) },
                        label = { Text("RTMP Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = darkFieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = manifestPortInput,
                        onValueChange = { manifestPortInput = it.filter(Char::isDigit).take(5) },
                        label = { Text("HTTP Link Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = darkFieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                }
                Button(
                    onClick = {
                        val rp = rtmpPortInput.toIntOrNull() ?: 1935
                        val mp = manifestPortInput.toIntOrNull() ?: 8088
                        onUpdatePorts(rp, mp)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StudioSurfaceElevated,
                        contentColor = TermuxEmerald
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("save_ports_button")
                ) {
                    Text("Save Server Ports", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        // Optional Simultaneous External RTMP Push
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = StudioSurface,
            border = BorderStroke(1.dp, StudioOutline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CloudUpload,
                            contentDescription = null,
                            tint = CyanChannel1
                        )
                        Column {
                            Text(
                                text = "SIMULTANEOUS RTMP PUSH",
                                style = MaterialTheme.typography.titleSmall,
                                color = TextPrimary
                            )
                            Text(
                                text = "Also push CH-1 & CH-2 to external RTMP servers (e.g. MediaMTX)",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                    }
                    Switch(
                        checked = config.enableExternalPush,
                        onCheckedChange = { enabled ->
                            onUpdateExternalPush(enabled, ch1PushInput, ch2PushInput)
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianCanvas,
                            checkedTrackColor = CyanChannel1
                        ),
                        modifier = Modifier.testTag("external_push_switch")
                    )
                }

                if (config.enableExternalPush) {
                    OutlinedTextField(
                        value = ch1PushInput,
                        onValueChange = { ch1PushInput = it },
                        label = { Text("CH-1 Outbound RTMP URL") },
                        placeholder = { Text("rtmp://192.168.1.10:1935/live/phone") },
                        singleLine = true,
                        colors = darkFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = ch2PushInput,
                        onValueChange = { ch2PushInput = it },
                        label = { Text("CH-2 Outbound RTMP URL") },
                        placeholder = { Text("rtmp://192.168.1.10:1935/live/usbcam") },
                        singleLine = true,
                        colors = darkFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { onUpdateExternalPush(true, ch1PushInput, ch2PushInput) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyanChannel1,
                            contentColor = ObsidianCanvas
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("save_push_urls_button")
                    ) {
                        Text("Save Outbound RTMP URLs", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }

        // Architecture Spec Footer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(StudioSurfaceElevated)
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Memory,
                contentDescription = null,
                tint = TextSecondary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = "2026 Zero-Copy Architecture: Independent Camera2/UVC threads -> Hardware MediaCodec Surface -> Lock-free Drop-Oldest RTMP 1.0 Multichannel Server (TCP_NODELAY).",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun HardwareStatusRow(
    label: String,
    value: String,
    accent: androidx.compose.ui.graphics.Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )
        Text(
            text = value,
            style = MonoTelemetryStyle.copy(fontWeight = FontWeight.Medium),
            color = accent
        )
    }
}

@Composable
private fun darkFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = CyanChannel1,
    unfocusedBorderColor = StudioOutline,
    focusedLabelColor = CyanChannel1,
    unfocusedLabelColor = TextSecondary,
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary,
    cursorColor = CyanChannel1
)
