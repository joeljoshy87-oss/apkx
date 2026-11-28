package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.DualLinkUiState
import com.example.ui.theme.AmberChannel2
import com.example.ui.theme.CyanChannel1
import com.example.ui.theme.MonoCodeStyle
import com.example.ui.theme.MonoTelemetryStyle
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.TermuxEmerald
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun TermuxLinkScreen(
    uiState: DualLinkUiState,
    onSetPreferLoopback: (Boolean) -> Unit,
    onCopyText: (label: String, text: String) -> Unit,
    onShareSessionLink: () -> Unit,
    modifier: Modifier = Modifier
) {
    val links = uiState.links
    val loopback = uiState.preferLoopbackLinks
    var selectedSnippet by rememberSaveable { mutableIntStateOf(0) }

    val ch1Rtmp = if (loopback) links.ch1LoopbackRtmp else links.ch1LanRtmp
    val ch2Rtmp = if (loopback) links.ch2LoopbackRtmp else links.ch2LanRtmp
    val manifestUrl = if (loopback) links.manifestLoopbackUrl else links.manifestLanUrl
    val scriptUrl = if (loopback) links.termuxScriptLoopbackUrl else links.termuxScriptLanUrl
    val quickOneLiner = if (loopback) links.termuxOneLinerLoopback else links.termuxOneLinerLan

    val activeSnippetCode = when (selectedSnippet) {
        0 -> "# Auto-discover & ingest BOTH cameras in Termux:\n$quickOneLiner"
        1 -> links.termuxFfmpegDualCmd
            .replace(links.ch1LoopbackRtmp, ch1Rtmp)
            .replace(links.ch2LoopbackRtmp, ch2Rtmp)
        else -> links.termuxPythonDualCmd.replace(links.manifestLoopbackUrl, manifestUrl)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Termux & Multichannel Links",
                    style = MaterialTheme.typography.headlineSmall,
                    color = TextPrimary
                )
                Text(
                    text = if (uiState.streamState.isBroadcasting)
                        "LIVE · Embedded RTMP + Manifest HTTP serving"
                    else
                        "Start broadcast on Studio tab to activate endpoints",
                    style = MonoTelemetryStyle,
                    color = if (uiState.streamState.isBroadcasting) TermuxEmerald else TextSecondary
                )
            }
        }

        // Transport Mode Selector (Loopback 127.0.0.1 vs LAN Wi-Fi)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FilterChip(
                selected = loopback,
                onClick = { onSetPreferLoopback(true) },
                label = {
                    Text(
                        "Same Phone (127.0.0.1 · Fastest)",
                        style = MaterialTheme.typography.labelMedium
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = TermuxEmerald.copy(alpha = 0.2f),
                    selectedLabelColor = TermuxEmerald
                ),
                modifier = Modifier.testTag("mode_loopback_chip")
            )
            FilterChip(
                selected = !loopback,
                onClick = { onSetPreferLoopback(false) },
                label = {
                    Text(
                        "LAN (${links.lanIp})",
                        style = MaterialTheme.typography.labelMedium
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = CyanChannel1.copy(alpha = 0.2f),
                    selectedLabelColor = CyanChannel1
                ),
                modifier = Modifier.testTag("mode_lan_chip")
            )
        }

        // Single Sharable Bundle Link Card
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = StudioSurface,
            border = BorderStroke(1.dp, TermuxEmerald.copy(alpha = 0.5f)),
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
                        imageVector = Icons.Filled.Link,
                        contentDescription = null,
                        tint = TermuxEmerald
                    )
                    Text(
                        text = "SHARABLE DUAL-CHANNEL MANIFEST",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary
                    )
                }
                Text(
                    text = "Share this single link with Termux or another machine on your network. It serves real-time JSON metadata for both RTMP channels and an executable bash ingest script.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )

                EndpointCopyRow(
                    badge = "JSON",
                    accent = TermuxEmerald,
                    url = manifestUrl,
                    onCopy = { onCopyText("Manifest URL", manifestUrl) }
                )
                EndpointCopyRow(
                    badge = "BASH",
                    accent = TermuxEmerald,
                    url = scriptUrl,
                    onCopy = { onCopyText("Termux Script URL", scriptUrl) }
                )

                Button(
                    onClick = onShareSessionLink,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TermuxEmerald,
                        contentColor = ObsidianCanvas
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("termux_share_bundle_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Share,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Share Full Session Bundle", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        // Direct Multichannel RTMP Endpoints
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
                Text(
                    text = "DIRECT MULTICHANNEL RTMP STREAMS",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary
                )
                EndpointCopyRow(
                    badge = "CH-1",
                    accent = CyanChannel1,
                    url = ch1Rtmp,
                    subtitle = "Phone Camera · ${uiState.streamState.ch1Telemetry.localSubscribers} connected",
                    onCopy = { onCopyText("CH-1 RTMP URL", ch1Rtmp) }
                )
                EndpointCopyRow(
                    badge = "CH-2",
                    accent = AmberChannel2,
                    url = ch2Rtmp,
                    subtitle = "USB Webcam · ${uiState.streamState.ch2Telemetry.localSubscribers} connected",
                    onCopy = { onCopyText("CH-2 RTMP URL", ch2Rtmp) }
                )
            }
        }

        // Termux Command Recipes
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
                        imageVector = Icons.Filled.Terminal,
                        contentDescription = null,
                        tint = CyanChannel1
                    )
                    Text(
                        text = "TERMUX LOW-LATENCY RECIPES",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("One-Liner", "FFmpeg Dual", "Python JSON").forEachIndexed { idx, title ->
                        FilterChip(
                            selected = selectedSnippet == idx,
                            onClick = { selectedSnippet = idx },
                            label = { Text(title, style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CyanChannel1.copy(alpha = 0.2f),
                                selectedLabelColor = CyanChannel1
                            )
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ObsidianCanvas)
                        .border(1.dp, StudioOutline, RoundedCornerShape(10.dp))
                        .padding(12.dp)
                ) {
                    Text(
                        text = activeSnippetCode,
                        style = MonoCodeStyle,
                        color = TermuxEmerald
                    )
                }

                Button(
                    onClick = { onCopyText("Termux snippet", activeSnippetCode) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StudioSurfaceElevated,
                        contentColor = CyanChannel1
                    ),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("copy_snippet_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Copy Recipe to Clipboard", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun EndpointCopyRow(
    badge: String,
    accent: Color,
    url: String,
    subtitle: String? = null,
    onCopy: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ObsidianCanvas)
            .border(1.dp, StudioOutline, RoundedCornerShape(10.dp))
            .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(accent.copy(alpha = 0.18f))
                .padding(horizontal = 7.dp, vertical = 4.dp)
        ) {
            Text(
                text = badge,
                style = MonoTelemetryStyle.copy(fontWeight = FontWeight.Bold),
                color = accent
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = url,
                style = MonoTelemetryStyle,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        IconButton(
            onClick = onCopy,
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.ContentCopy,
                contentDescription = "Copy $badge URL",
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
