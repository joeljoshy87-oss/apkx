package com.example.streaming

import com.example.data.ChannelId
import com.example.data.DualLinkSessionLinks
import com.example.data.StreamPipelineConfig
import java.net.Inet4Address
import java.net.NetworkInterface

object NetworkUtils {

    fun detectLocalIpv4Address(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            val preferred = interfaces
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .sortedBy { iface ->
                    val name = iface.name.lowercase()
                    when {
                        name.startsWith("wlan") -> 0
                        name.startsWith("ap") || name.startsWith("swlan") -> 1
                        name.startsWith("eth") || name.startsWith("rndis") || name.startsWith("usb") -> 2
                        else -> 3
                    }
                }
            for (iface in preferred) {
                val addr = iface.inetAddresses.toList()
                    .filterIsInstance<Inet4Address>()
                    .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
                if (addr != null) {
                    return addr.hostAddress ?: "127.0.0.1"
                }
            }
            "127.0.0.1"
        } catch (_: Exception) {
            "127.0.0.1"
        }
    }

    fun buildSessionLinks(
        lanIp: String,
        config: StreamPipelineConfig
    ): DualLinkSessionLinks {
        val rtmpPort = config.rtmpPort
        val httpPort = config.manifestHttpPort
        val ch1Loop = "rtmp://127.0.0.1:$rtmpPort/live/${ChannelId.CH1_PHONE.streamKey}"
        val ch2Loop = "rtmp://127.0.0.1:$rtmpPort/live/${ChannelId.CH2_USB.streamKey}"
        val ch1Lan = "rtmp://$lanIp:$rtmpPort/live/${ChannelId.CH1_PHONE.streamKey}"
        val ch2Lan = "rtmp://$lanIp:$rtmpPort/live/${ChannelId.CH2_USB.streamKey}"

        val manifestLoop = "http://127.0.0.1:$httpPort/duallink.json"
        val manifestLan = "http://$lanIp:$httpPort/duallink.json"
        val scriptLoop = "http://127.0.0.1:$httpPort/termux.sh"
        val scriptLan = "http://$lanIp:$httpPort/termux.sh"

        val oneLinerLoop = "curl -fsSL $scriptLoop | bash"
        val oneLinerLan = "curl -fsSL $scriptLan | bash"

        val ffmpegDualCmd = buildString {
            appendLine("# Ingest BOTH cameras in Termux with zero-buffer low latency:")
            appendLine("ffmpeg -fflags nobuffer -flags low_delay -probesize 32 -analyzeduration 0 \\")
            appendLine("  -i $ch1Loop \\")
            appendLine("  -fflags nobuffer -flags low_delay -probesize 32 -analyzeduration 0 \\")
            appendLine("  -i $ch2Loop \\")
            appendLine("  -map 0:v -c copy -f matroska cam1_phone.mkv \\")
            append("  -map 1:v -c copy -f matroska cam2_usb.mkv")
        }

        val pythonDualCmd = buildString {
            appendLine("python3 - <<'PY'")
            appendLine("import urllib.request, json, subprocess")
            appendLine("m = json.loads(urllib.request.urlopen('$manifestLoop').read())")
            appendLine("print('CH1:', m['channels']['ch1_phone']['rtmp_local'])")
            appendLine("print('CH2:', m['channels']['ch2_usb']['rtmp_local'])")
            append("PY")
        }

        val shareBundle = buildString {
            appendLine("DualLink Multichannel RTMP Session")
            appendLine("Manifest Link: $manifestLan")
            appendLine("Termux Quick-Run (Same Phone): $oneLinerLoop")
            appendLine("CH-1 Phone Cam (Local): $ch1Loop")
            appendLine("CH-2 USB Webcam (Local): $ch2Loop")
            appendLine("CH-1 Phone Cam (LAN): $ch1Lan")
            append("CH-2 USB Webcam (LAN): $ch2Lan")
        }

        return DualLinkSessionLinks(
            lanIp = lanIp,
            rtmpPort = rtmpPort,
            manifestPort = httpPort,
            ch1LoopbackRtmp = ch1Loop,
            ch2LoopbackRtmp = ch2Loop,
            ch1LanRtmp = ch1Lan,
            ch2LanRtmp = ch2Lan,
            manifestLoopbackUrl = manifestLoop,
            manifestLanUrl = manifestLan,
            termuxScriptLoopbackUrl = scriptLoop,
            termuxScriptLanUrl = scriptLan,
            termuxOneLinerLoopback = oneLinerLoop,
            termuxOneLinerLan = oneLinerLan,
            termuxFfmpegDualCmd = ffmpegDualCmd,
            termuxPythonDualCmd = pythonDualCmd,
            shareableBundleText = shareBundle
        )
    }
}
