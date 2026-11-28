package com.example.data

enum class ChannelId(
    val streamKey: String,
    val displayCode: String,
    val defaultLabel: String
) {
    CH1_PHONE(streamKey = "cam1", displayCode = "CH-1", defaultLabel = "Phone Camera"),
    CH2_USB(streamKey = "cam2", displayCode = "CH-2", defaultLabel = "USB Webcam")
}

enum class ResolutionPreset(
    val label: String,
    val width: Int,
    val height: Int
) {
    FAST_480P("480p", 854, 480),
    LOW_LATENCY_540P("540p", 960, 540),
    HD_720P("720p", 1280, 720),
    FHD_1080P("1080p", 1920, 1080);

    companion object {
        fun fromName(name: String?): ResolutionPreset =
            entries.firstOrNull { it.name == name } ?: HD_720P
    }
}

enum class FpsPreset(val fps: Int, val label: String) {
    FPS_30(30, "30 FPS"),
    FPS_60(60, "60 FPS");

    companion object {
        fun fromFps(fps: Int): FpsPreset =
            entries.firstOrNull { it.fps == fps } ?: FPS_30
    }
}

enum class Ch2SourceMode(val label: String, val subtitle: String) {
    AUTO_USB("Auto USB-C", "External Camera2 HAL -> Direct UVC fallback"),
    USB_UVC_DIRECT("Direct USB UVC", "Force Android USB Host UVC driver"),
    CONCURRENT_FRONT("Phone Front Cam", "Use onboard secondary camera if concurrent")
}

data class StreamPipelineConfig(
    val rtmpPort: Int = 1935,
    val manifestHttpPort: Int = 8088,
    val ch1Resolution: ResolutionPreset = ResolutionPreset.HD_720P,
    val ch2Resolution: ResolutionPreset = ResolutionPreset.HD_720P,
    val targetFps: FpsPreset = FpsPreset.FPS_30,
    val ch1BitrateKbps: Int = 3500,
    val ch2BitrateKbps: Int = 3000,
    val ultraLowLatency: Boolean = true,
    val keyframeIntervalSec: Int = 1,
    val ch1UseBackCamera: Boolean = true,
    val ch2SourceMode: Ch2SourceMode = Ch2SourceMode.AUTO_USB,
    val enableExternalPush: Boolean = false,
    val ch1PushUrl: String = "",
    val ch2PushUrl: String = ""
)

data class ChannelTelemetry(
    val channelId: ChannelId,
    val isPreviewActive: Boolean = false,
    val isLiveStreaming: Boolean = false,
    val fps: Float = 0f,
    val bitrateKbps: Int = 0,
    val encoderLatencyMs: Long = 0L,
    val framesEncoded: Long = 0L,
    val droppedFrames: Long = 0L,
    val localSubscribers: Int = 0,
    val externalPushConnected: Boolean = false,
    val activeSourceLabel: String = channelId.defaultLabel,
    val activePipelineTag: String = "STANDBY",
    val codecName: String = "H.264 HW",
    val resolutionText: String = "1280×720",
    val statusMessage: String = "Ready",
    val errorMessage: String? = null
)

data class UsbCameraDeviceInfo(
    val deviceName: String,
    val productName: String,
    val vendorId: Int,
    val productId: Int,
    val hasPermission: Boolean,
    val isUvcCompliant: Boolean,
    val interfaceSummary: String
) {
    val usbIdHex: String
        get() = "%04X:%04X".format(vendorId, productId)
}

data class CameraHardwareInventory(
    val backCameraId: String? = null,
    val frontCameraId: String? = null,
    val externalCamera2Ids: List<String> = emptyList(),
    val supportsConcurrentDualCamera: Boolean = false,
    val usbUvcDevices: List<UsbCameraDeviceInfo> = emptyList()
) {
    val hasAnyUsbCamera: Boolean
        get() = externalCamera2Ids.isNotEmpty() || usbUvcDevices.isNotEmpty()
}

data class DualLinkSessionLinks(
    val lanIp: String,
    val rtmpPort: Int,
    val manifestPort: Int,
    val ch1LoopbackRtmp: String,
    val ch2LoopbackRtmp: String,
    val ch1LanRtmp: String,
    val ch2LanRtmp: String,
    val manifestLoopbackUrl: String,
    val manifestLanUrl: String,
    val termuxScriptLoopbackUrl: String,
    val termuxScriptLanUrl: String,
    val termuxOneLinerLoopback: String,
    val termuxOneLinerLan: String,
    val termuxFfmpegDualCmd: String,
    val termuxPythonDualCmd: String,
    val shareableBundleText: String
)

data class DualStreamState(
    val isBroadcasting: Boolean = false,
    val isServerListening: Boolean = false,
    val isManifestServerRunning: Boolean = false,
    val ch1Telemetry: ChannelTelemetry = ChannelTelemetry(ChannelId.CH1_PHONE),
    val ch2Telemetry: ChannelTelemetry = ChannelTelemetry(ChannelId.CH2_USB),
    val hardware: CameraHardwareInventory = CameraHardwareInventory(),
    val lanIpAddress: String = "127.0.0.1",
    val sessionUptimeSec: Long = 0L,
    val globalError: String? = null
)
