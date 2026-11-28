package com.example.rtmp

import com.example.data.DualStreamState
import com.example.data.StreamPipelineConfig
import com.example.streaming.NetworkUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets

/**
 * Lightweight embedded HTTP/1.1 discovery & Termux bootstrap server.
 * Gives the user a single sharable link (http://<ip>:8088/duallink.json or /termux.sh)
 * so Termux can instantly discover and ingest BOTH camera RTMP channels simultaneously.
 */
class TermuxManifestServer(
    private val stateProvider: () -> DualStreamState,
    private val configProvider: () -> StreamPipelineConfig
) {
    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private var serverSocket: ServerSocket? = null
    private var scope: CoroutineScope? = null

    @Synchronized
    fun start(port: Int): Result<Unit> {
        if (_isRunning.value) return Result.success(Unit)
        return try {
            val socket = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("0.0.0.0", port))
            }
            serverSocket = socket
            val newScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            scope = newScope
            _isRunning.value = true

            newScope.launch {
                while (isActive && !socket.isClosed) {
                    try {
                        val client = socket.accept()
                        launch { handleHttpClient(client) }
                    } catch (_: Exception) {
                        if (socket.isClosed) break
                    }
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            _isRunning.value = false
            Result.failure(e)
        }
    }

    @Synchronized
    fun stop() {
        _isRunning.value = false
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        scope?.cancel()
        scope = null
    }

    private fun handleHttpClient(socket: Socket) {
        try {
            socket.soTimeout = 3_000
            socket.tcpNoDelay = true
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val requestLine = reader.readLine().orEmpty()
            val path = requestLine.split(" ").getOrNull(1)?.substringBefore('?').orEmpty()

            val state = stateProvider()
            val config = configProvider()
            val links = NetworkUtils.buildSessionLinks(state.lanIpAddress, config)

            val (status, contentType, body) = when (path) {
                "/termux.sh" -> Triple(
                    "200 OK",
                    "text/x-shellscript; charset=utf-8",
                    buildTermuxScript(links.ch1LoopbackRtmp, links.ch2LoopbackRtmp, links.ch1LanRtmp, links.ch2LanRtmp)
                )
                "/health" -> Triple(
                    "200 OK",
                    "application/json; charset=utf-8",
                    """{"status":"ok","broadcasting":${state.isBroadcasting},"ch1_live":${state.ch1Telemetry.isLiveStreaming},"ch2_live":${state.ch2Telemetry.isLiveStreaming}}"""
                )
                else -> Triple(
                    "200 OK",
                    "application/json; charset=utf-8",
                    buildManifestJson(state, config)
                )
            }

            val bodyBytes = body.toByteArray(StandardCharsets.UTF_8)
            val headers = buildString {
                append("HTTP/1.1 $status\r\n")
                append("Content-Type: $contentType\r\n")
                append("Content-Length: ${bodyBytes.size}\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n\r\n")
            }
            val out = socket.getOutputStream()
            out.write(headers.toByteArray(StandardCharsets.UTF_8))
            out.write(bodyBytes)
            out.flush()
        } catch (_: Exception) {
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun buildManifestJson(state: DualStreamState, config: StreamPipelineConfig): String {
        val links = NetworkUtils.buildSessionLinks(state.lanIpAddress, config)
        return """
{
  "app": "DualLink",
  "protocol": "RTMP-1.0-Multichannel",
  "codec": "H264_AVC_LOW_LATENCY",
  "broadcasting": ${state.isBroadcasting},
  "lan_ip": "${state.lanIpAddress}",
  "rtmp_port": ${config.rtmpPort},
  "channels": {
    "ch1_phone": {
      "stream_key": "cam1",
      "active": ${state.ch1Telemetry.isLiveStreaming},
      "resolution": "${config.ch1Resolution.width}x${config.ch1Resolution.height}",
      "fps": ${config.targetFps.fps},
      "bitrate_kbps": ${config.ch1BitrateKbps},
      "subscribers": ${state.ch1Telemetry.localSubscribers},
      "rtmp_local": "${links.ch1LoopbackRtmp}",
      "rtmp_lan": "${links.ch1LanRtmp}"
    },
    "ch2_usb": {
      "stream_key": "cam2",
      "active": ${state.ch2Telemetry.isLiveStreaming},
      "resolution": "${config.ch2Resolution.width}x${config.ch2Resolution.height}",
      "fps": ${config.targetFps.fps},
      "bitrate_kbps": ${config.ch2BitrateKbps},
      "subscribers": ${state.ch2Telemetry.localSubscribers},
      "rtmp_local": "${links.ch2LoopbackRtmp}",
      "rtmp_lan": "${links.ch2LanRtmp}"
    }
  },
  "termux_script_local": "${links.termuxScriptLoopbackUrl}",
  "termux_script_lan": "${links.termuxScriptLanUrl}"
}
        """.trimIndent()
    }

    private fun buildTermuxScript(
        ch1Local: String,
        ch2Local: String,
        ch1Lan: String,
        ch2Lan: String
    ): String = """
#!/data/data/com.termux/files/usr/bin/bash
# DualLink 2026 Low-Latency Multichannel Termux Ingest Script
set -e
CH1="${ch1Local}"
CH2="${ch2Local}"
echo "[DualLink] CH-1 Phone Cam : ${'$'}CH1 (LAN: ${ch1Lan})"
echo "[DualLink] CH-2 USB Webcam: ${'$'}CH2 (LAN: ${ch2Lan})"
if ! command -v ffmpeg >/dev/null 2>&1; then
  echo "[DualLink] Installing ffmpeg in Termux..."
  pkg install -y ffmpeg
fi
OUT_DIR="${'$'}HOME/duallink_captures"
mkdir -p "${'$'}OUT_DIR"
STAMP=${'$'}(date +%Y%m%d_%H%M%S)
echo "[DualLink] Starting zero-buffer dual-channel capture into ${'$'}OUT_DIR ..."
ffmpeg -hide_banner -loglevel warning \
  -fflags nobuffer -flags low_delay -probesize 32 -analyzeduration 0 -i "${'$'}CH1" \
  -fflags nobuffer -flags low_delay -probesize 32 -analyzeduration 0 -i "${'$'}CH2" \
  -map 0:v -c copy -f matroska "${'$'}OUT_DIR/cam1_${'$'}STAMP.mkv" \
  -map 1:v -c copy -f matroska "${'$'}OUT_DIR/cam2_${'$'}STAMP.mkv"
    """.trimIndent()
}
