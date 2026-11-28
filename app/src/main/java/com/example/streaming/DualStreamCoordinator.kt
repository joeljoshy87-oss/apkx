package com.example.streaming

import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.Surface
import com.example.camera.Camera2ChannelPipeline
import com.example.camera.CameraHardwareDiscovery
import com.example.camera.HardwareVideoEncoder
import com.example.camera.UsbUvcChannelPipeline
import com.example.data.CameraHardwareInventory
import com.example.data.Ch2SourceMode
import com.example.data.ChannelId
import com.example.data.ChannelTelemetry
import com.example.data.DualStreamState
import com.example.data.StreamPipelineConfig
import com.example.rtmp.RtmpMultichannelServer
import com.example.rtmp.RtmpOutboundPusher
import com.example.rtmp.TermuxManifestServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Process-scoped coordinator orchestrating:
 *  - CH-1 Phone Internal Camera -> Zero-Copy HW MediaCodec H.264 -> RTMP /live/cam1
 *  - CH-2 External USB Webcam (Camera2 External HAL -> Direct UVC fallback -> Optional Concurrent)
 *        -> Zero-Copy HW MediaCodec H.264 -> RTMP /live/cam2
 *  - Embedded Multichannel RTMP 1.0 Server + Embedded Termux HTTP Manifest Server
 *  - Optional Simultaneous Outbound RTMP Pushers
 */
class DualStreamCoordinator private constructor(private val appContext: Context) {

    companion object {
        @Volatile private var instance: DualStreamCoordinator? = null

        fun getInstance(context: Context): DualStreamCoordinator {
            return instance ?: synchronized(this) {
                instance ?: DualStreamCoordinator(context.applicationContext).also { instance = it }
            }
        }
    }

    private val coordinatorScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow(
        DualStreamState(lanIpAddress = NetworkUtils.detectLocalIpv4Address())
    )
    val state: StateFlow<DualStreamState> = _state.asStateFlow()

    @Volatile private var currentConfig: StreamPipelineConfig = StreamPipelineConfig()
    @Volatile private var ch1PreviewSurface: Surface? = null
    @Volatile private var ch2PreviewSurface: Surface? = null
    @Volatile private var hasCameraPermission: Boolean = false

    private val rtmpServer = RtmpMultichannelServer(
        onRequestKeyframe = { channelId ->
            when (channelId) {
                ChannelId.CH1_PHONE -> ch1Encoder?.requestSyncFrame()
                ChannelId.CH2_USB -> ch2Encoder?.requestSyncFrame()
            }
        }
    )

    private val manifestServer = TermuxManifestServer(
        stateProvider = { _state.value },
        configProvider = { currentConfig }
    )

    val hardwareDiscovery = CameraHardwareDiscovery(appContext) { inv ->
        _state.update { it.copy(hardware = inv) }
        if (hasCameraPermission && !_state.value.isBroadcasting) {
            refreshCh2PreviewIfNeeded(inv)
        }
    }

    private var ch1Encoder: HardwareVideoEncoder? = null
    private var ch2Encoder: HardwareVideoEncoder? = null
    private var ch1Pusher: RtmpOutboundPusher? = null
    private var ch2Pusher: RtmpOutboundPusher? = null

    private val ch1CameraPipeline = Camera2ChannelPipeline(
        context = appContext,
        channelTag = "CH1",
        onStateChanged = { active, size, status ->
            _state.update { st ->
                st.copy(
                    ch1Telemetry = st.ch1Telemetry.copy(
                        isPreviewActive = active,
                        resolutionText = "${size.width}×${size.height}",
                        statusMessage = status,
                        errorMessage = null
                    )
                )
            }
        },
        onError = { err ->
            _state.update { st ->
                st.copy(
                    ch1Telemetry = st.ch1Telemetry.copy(
                        isPreviewActive = false,
                        errorMessage = err,
                        statusMessage = "Error"
                    )
                )
            }
        }
    )

    private val ch2Camera2Pipeline = Camera2ChannelPipeline(
        context = appContext,
        channelTag = "CH2",
        onStateChanged = { active, size, status ->
            _state.update { st ->
                st.copy(
                    ch2Telemetry = st.ch2Telemetry.copy(
                        isPreviewActive = active,
                        resolutionText = "${size.width}×${size.height}",
                        statusMessage = status,
                        errorMessage = null
                    )
                )
            }
        },
        onError = { err ->
            _state.update { st ->
                st.copy(
                    ch2Telemetry = st.ch2Telemetry.copy(
                        isPreviewActive = false,
                        errorMessage = err,
                        statusMessage = "Standby"
                    )
                )
            }
        }
    )

    private val ch2UvcPipeline = UsbUvcChannelPipeline(
        context = appContext,
        onStateChanged = { active, status ->
            _state.update { st ->
                st.copy(
                    ch2Telemetry = st.ch2Telemetry.copy(
                        isPreviewActive = active,
                        statusMessage = status,
                        activePipelineTag = "USB UVC DIRECT",
                        errorMessage = null
                    )
                )
            }
        },
        onError = { err ->
            _state.update { st ->
                st.copy(
                    ch2Telemetry = st.ch2Telemetry.copy(
                        isPreviewActive = false,
                        errorMessage = err,
                        statusMessage = "USB UVC Notice"
                    )
                )
            }
        }
    )

    private var uptimeJob: Job? = null

    init {
        hardwareDiscovery.startMonitoring()

        coordinatorScope.launch {
            rtmpServer.subscriberCounts.collect { counts ->
                _state.update { st ->
                    st.copy(
                        ch1Telemetry = st.ch1Telemetry.copy(
                            localSubscribers = counts[ChannelId.CH1_PHONE] ?: 0
                        ),
                        ch2Telemetry = st.ch2Telemetry.copy(
                            localSubscribers = counts[ChannelId.CH2_USB] ?: 0
                        )
                    )
                }
            }
        }

        coordinatorScope.launch {
            rtmpServer.isRunning.collect { running ->
                _state.update { it.copy(isServerListening = running) }
            }
        }

        coordinatorScope.launch {
            manifestServer.isRunning.collect { running ->
                _state.update { it.copy(isManifestServerRunning = running) }
            }
        }
    }

    fun updateConfig(config: StreamPipelineConfig) {
        currentConfig = config
        refreshNetworkIp()
    }

    fun setCameraPermissionGranted(granted: Boolean) {
        hasCameraPermission = granted
        if (granted) {
            val inv = hardwareDiscovery.refresh()
            if (!_state.value.isBroadcasting) {
                startCh1PreviewIfPossible(inv)
                refreshCh2PreviewIfNeeded(inv)
            }
        }
    }

    fun refreshHardwareAndNetwork() {
        refreshNetworkIp()
        val inv = hardwareDiscovery.refresh()
        if (hasCameraPermission && !_state.value.isBroadcasting) {
            startCh1PreviewIfPossible(inv)
            refreshCh2PreviewIfNeeded(inv)
        }
    }

    fun refreshNetworkIp() {
        val ip = NetworkUtils.detectLocalIpv4Address()
        _state.update { it.copy(lanIpAddress = ip) }
    }

    fun attachPreviewSurface(channelId: ChannelId, surface: Surface?) {
        when (channelId) {
            ChannelId.CH1_PHONE -> {
                ch1PreviewSurface = surface
                if (_state.value.isBroadcasting) {
                    ch1CameraPipeline.updateSurfaces(surface, ch1Encoder?.inputSurface)
                } else if (hasCameraPermission && surface != null) {
                    startCh1PreviewIfPossible(hardwareDiscovery.inventory.value)
                } else if (surface == null && !_state.value.isBroadcasting) {
                    ch1CameraPipeline.close()
                }
            }
            ChannelId.CH2_USB -> {
                ch2PreviewSurface = surface
                if (_state.value.isBroadcasting) {
                    ch2Camera2Pipeline.updateSurfaces(surface, ch2Encoder?.inputSurface)
                    ch2UvcPipeline.updateSurfaces(surface, ch2Encoder?.inputSurface)
                } else if (hasCameraPermission && surface != null) {
                    refreshCh2PreviewIfNeeded(hardwareDiscovery.inventory.value)
                } else if (surface == null && !_state.value.isBroadcasting) {
                    ch2Camera2Pipeline.close()
                    ch2UvcPipeline.stop()
                }
            }
        }
    }

    fun requestUsbCameraPermission(deviceName: String? = null): Boolean {
        return hardwareDiscovery.requestUsbPermission(deviceName)
    }

    fun startBroadcast(config: StreamPipelineConfig) {
        if (_state.value.isBroadcasting) return
        currentConfig = config
        refreshNetworkIp()

        if (!hasCameraPermission) {
            _state.update { it.copy(globalError = "Grant Camera permission to start streaming") }
            return
        }

        val inv = hardwareDiscovery.refresh()
        val rtmpRes = rtmpServer.start(config.rtmpPort)
        if (rtmpRes.isFailure) {
            _state.update {
                it.copy(
                    globalError = "RTMP server bind failed on port ${config.rtmpPort}: ${rtmpRes.exceptionOrNull()?.message}"
                )
            }
            return
        }

        manifestServer.start(config.manifestHttpPort)
        startForegroundServiceSafe()

        // Start CH-1 (Phone Internal Camera)
        startCh1Broadcast(config, inv)

        // Start CH-2 (USB External Camera or selected source)
        startCh2Broadcast(config, inv)

        _state.update {
            it.copy(
                isBroadcasting = true,
                globalError = null,
                sessionUptimeSec = 0L
            )
        }

        uptimeJob?.cancel()
        uptimeJob = coordinatorScope.launch {
            while (isActive && _state.value.isBroadcasting) {
                delay(1_000L)
                _state.update { it.copy(sessionUptimeSec = it.sessionUptimeSec + 1L) }
            }
        }
    }

    fun stopBroadcast() {
        uptimeJob?.cancel()
        uptimeJob = null

        ch1CameraPipeline.close()
        ch2Camera2Pipeline.close()
        ch2UvcPipeline.stop()

        ch1Encoder?.stop()
        ch1Encoder = null
        ch2Encoder?.stop()
        ch2Encoder = null

        ch1Pusher?.stop()
        ch1Pusher = null
        ch2Pusher?.stop()
        ch2Pusher = null

        rtmpServer.stop()
        manifestServer.stop()
        stopForegroundServiceSafe()

        _state.update { st ->
            st.copy(
                isBroadcasting = false,
                sessionUptimeSec = 0L,
                ch1Telemetry = ChannelTelemetry(
                    channelId = ChannelId.CH1_PHONE,
                    activeSourceLabel = st.ch1Telemetry.activeSourceLabel
                ),
                ch2Telemetry = ChannelTelemetry(
                    channelId = ChannelId.CH2_USB,
                    activeSourceLabel = st.ch2Telemetry.activeSourceLabel
                )
            )
        }

        if (hasCameraPermission) {
            val inv = hardwareDiscovery.refresh()
            startCh1PreviewIfPossible(inv)
            refreshCh2PreviewIfNeeded(inv)
        }
    }

    private fun startCh1PreviewIfPossible(inv: CameraHardwareInventory) {
        val surface = ch1PreviewSurface ?: return
        val camId = if (currentConfig.ch1UseBackCamera) {
            inv.backCameraId ?: inv.frontCameraId
        } else {
            inv.frontCameraId ?: inv.backCameraId
        } ?: return

        val label = if (camId == inv.backCameraId) "Phone Back Cam (ID $camId)" else "Phone Front Cam (ID $camId)"
        _state.update {
            it.copy(
                ch1Telemetry = it.ch1Telemetry.copy(
                    activeSourceLabel = label,
                    activePipelineTag = "CAMERA2 PREVIEW"
                )
            )
        }
        ch1CameraPipeline.open(
            cameraId = camId,
            requestedWidth = currentConfig.ch1Resolution.width,
            requestedHeight = currentConfig.ch1Resolution.height,
            requestedFps = currentConfig.targetFps.fps,
            previewSurface = surface,
            encoderSurface = null
        )
    }

    private fun refreshCh2PreviewIfNeeded(inv: CameraHardwareInventory) {
        val surface = ch2PreviewSurface ?: return
        val mode = currentConfig.ch2SourceMode

        val externalCamId = inv.externalCamera2Ids.firstOrNull()
        val uvcDevice = hardwareDiscovery.getPrimaryUvcDevice()

        when {
            mode == Ch2SourceMode.CONCURRENT_FRONT && inv.frontCameraId != null -> {
                ch2UvcPipeline.stop()
                _state.update {
                    it.copy(
                        ch2Telemetry = it.ch2Telemetry.copy(
                            activeSourceLabel = "Phone Front Cam (Concurrent ID ${inv.frontCameraId})",
                            activePipelineTag = "CONCURRENT CAM2"
                        )
                    )
                }
                ch2Camera2Pipeline.open(
                    cameraId = inv.frontCameraId,
                    requestedWidth = currentConfig.ch2Resolution.width,
                    requestedHeight = currentConfig.ch2Resolution.height,
                    requestedFps = currentConfig.targetFps.fps,
                    previewSurface = surface,
                    encoderSurface = null
                )
            }
            mode != Ch2SourceMode.USB_UVC_DIRECT && externalCamId != null -> {
                ch2UvcPipeline.stop()
                _state.update {
                    it.copy(
                        ch2Telemetry = it.ch2Telemetry.copy(
                            activeSourceLabel = "USB Webcam (External HAL ID $externalCamId)",
                            activePipelineTag = "EXT CAMERA2 HAL"
                        )
                    )
                }
                ch2Camera2Pipeline.open(
                    cameraId = externalCamId,
                    requestedWidth = currentConfig.ch2Resolution.width,
                    requestedHeight = currentConfig.ch2Resolution.height,
                    requestedFps = currentConfig.targetFps.fps,
                    previewSurface = surface,
                    encoderSurface = null
                )
            }
            uvcDevice != null && inv.usbUvcDevices.any { it.hasPermission } -> {
                ch2Camera2Pipeline.close()
                _state.update {
                    it.copy(
                        ch2Telemetry = it.ch2Telemetry.copy(
                            activeSourceLabel = uvcDevice.productName ?: "USB UVC Webcam",
                            activePipelineTag = "USB HOST UVC"
                        )
                    )
                }
                ch2UvcPipeline.start(uvcDevice, surface, null)
            }
            else -> {
                ch2Camera2Pipeline.close()
                ch2UvcPipeline.stop()
                val waitingStatus = if (uvcDevice != null) {
                    "USB webcam detected — tap Authorize USB Cam"
                } else {
                    "Plug in a USB-C webcam"
                }
                _state.update {
                    it.copy(
                        ch2Telemetry = it.ch2Telemetry.copy(
                            isPreviewActive = false,
                            activeSourceLabel = uvcDevice?.productName ?: "USB Webcam Standby",
                            activePipelineTag = "AWAITING USB",
                            statusMessage = waitingStatus
                        )
                    )
                }
            }
        }
    }

    private fun startCh1Broadcast(config: StreamPipelineConfig, inv: CameraHardwareInventory) {
        val camId = if (config.ch1UseBackCamera) {
            inv.backCameraId ?: inv.frontCameraId
        } else {
            inv.frontCameraId ?: inv.backCameraId
        }
        if (camId == null) {
            _state.update {
                it.copy(
                    ch1Telemetry = it.ch1Telemetry.copy(
                        errorMessage = "No onboard phone camera found"
                    )
                )
            }
            return
        }

        if (config.enableExternalPush && config.ch1PushUrl.isNotBlank()) {
            ch1Pusher = RtmpOutboundPusher { connected, err ->
                _state.update { st ->
                    st.copy(
                        ch1Telemetry = st.ch1Telemetry.copy(
                            externalPushConnected = connected,
                            errorMessage = err ?: st.ch1Telemetry.errorMessage
                        )
                    )
                }
            }.also {
                it.start(
                    config.ch1PushUrl,
                    config.ch1Resolution.width,
                    config.ch1Resolution.height,
                    config.targetFps.fps
                )
            }
        }

        val encoder = HardwareVideoEncoder(
            tag = "CH1",
            width = config.ch1Resolution.width,
            height = config.ch1Resolution.height,
            fps = config.targetFps.fps,
            bitrateKbps = config.ch1BitrateKbps,
            keyframeIntervalSec = config.keyframeIntervalSec,
            ultraLowLatency = config.ultraLowLatency,
            onSequenceHeader = { seqHeader, codecName ->
                rtmpServer.updateChannelFormat(
                    ChannelId.CH1_PHONE,
                    config.ch1Resolution.width,
                    config.ch1Resolution.height,
                    config.targetFps.fps,
                    seqHeader
                )
                ch1Pusher?.updateSequenceHeader(seqHeader)
                _state.update { st ->
                    st.copy(
                        ch1Telemetry = st.ch1Telemetry.copy(
                            codecName = codecName,
                            isLiveStreaming = true
                        )
                    )
                }
            },
            onEncodedFrame = { frame ->
                rtmpServer.publishVideoFrame(ChannelId.CH1_PHONE, frame)
                ch1Pusher?.enqueueFrame(frame)
            },
            onStatsUpdated = { stats ->
                _state.update { st ->
                    st.copy(
                        ch1Telemetry = st.ch1Telemetry.copy(
                            isLiveStreaming = true,
                            fps = stats.fps,
                            bitrateKbps = stats.bitrateKbps,
                            encoderLatencyMs = stats.latencyMs,
                            framesEncoded = stats.framesEncoded,
                            codecName = stats.codecName
                        )
                    )
                }
            },
            onError = { err ->
                _state.update { st ->
                    st.copy(ch1Telemetry = st.ch1Telemetry.copy(errorMessage = err))
                }
            }
        )
        ch1Encoder = encoder
        val encSurface = encoder.start().getOrNull() ?: return

        val label = if (camId == inv.backCameraId) "Phone Back Cam (ID $camId)" else "Phone Front Cam (ID $camId)"
        _state.update { st ->
            st.copy(
                ch1Telemetry = st.ch1Telemetry.copy(
                    isLiveStreaming = true,
                    activeSourceLabel = label,
                    activePipelineTag = "HW ZERO-COPY RTMP",
                    errorMessage = null
                )
            )
        }

        ch1CameraPipeline.open(
            cameraId = camId,
            requestedWidth = config.ch1Resolution.width,
            requestedHeight = config.ch1Resolution.height,
            requestedFps = config.targetFps.fps,
            previewSurface = ch1PreviewSurface,
            encoderSurface = encSurface
        )
    }

    private fun startCh2Broadcast(config: StreamPipelineConfig, inv: CameraHardwareInventory) {
        val externalCamId = inv.externalCamera2Ids.firstOrNull()
        val uvcDevice = hardwareDiscovery.getPrimaryUvcDevice()
        val useConcurrentFront = config.ch2SourceMode == Ch2SourceMode.CONCURRENT_FRONT &&
            inv.frontCameraId != null &&
            !(config.ch1UseBackCamera.not() && inv.backCameraId == null)

        val targetCamera2Id = when {
            useConcurrentFront -> inv.frontCameraId
            config.ch2SourceMode != Ch2SourceMode.USB_UVC_DIRECT && externalCamId != null -> externalCamId
            else -> null
        }

        val canUseUvcDirect = targetCamera2Id == null &&
            uvcDevice != null &&
            inv.usbUvcDevices.any { it.hasPermission }

        if (targetCamera2Id == null && !canUseUvcDirect) {
            _state.update { st ->
                st.copy(
                    ch2Telemetry = st.ch2Telemetry.copy(
                        isLiveStreaming = false,
                        activePipelineTag = "STANDBY · NO USB",
                        statusMessage = if (uvcDevice != null) {
                            "USB cam detected — authorize USB to activate CH-2"
                        } else {
                            "Waiting for USB-C webcam (CH-1 streaming live)"
                        }
                    )
                )
            }
            return
        }

        if (config.enableExternalPush && config.ch2PushUrl.isNotBlank()) {
            ch2Pusher = RtmpOutboundPusher { connected, err ->
                _state.update { st ->
                    st.copy(
                        ch2Telemetry = st.ch2Telemetry.copy(
                            externalPushConnected = connected,
                            errorMessage = err ?: st.ch2Telemetry.errorMessage
                        )
                    )
                }
            }.also {
                it.start(
                    config.ch2PushUrl,
                    config.ch2Resolution.width,
                    config.ch2Resolution.height,
                    config.targetFps.fps
                )
            }
        }

        val encoder = HardwareVideoEncoder(
            tag = "CH2",
            width = config.ch2Resolution.width,
            height = config.ch2Resolution.height,
            fps = config.targetFps.fps,
            bitrateKbps = config.ch2BitrateKbps,
            keyframeIntervalSec = config.keyframeIntervalSec,
            ultraLowLatency = config.ultraLowLatency,
            onSequenceHeader = { seqHeader, codecName ->
                rtmpServer.updateChannelFormat(
                    ChannelId.CH2_USB,
                    config.ch2Resolution.width,
                    config.ch2Resolution.height,
                    config.targetFps.fps,
                    seqHeader
                )
                ch2Pusher?.updateSequenceHeader(seqHeader)
                _state.update { st ->
                    st.copy(
                        ch2Telemetry = st.ch2Telemetry.copy(
                            codecName = codecName,
                            isLiveStreaming = true
                        )
                    )
                }
            },
            onEncodedFrame = { frame ->
                rtmpServer.publishVideoFrame(ChannelId.CH2_USB, frame)
                ch2Pusher?.enqueueFrame(frame)
            },
            onStatsUpdated = { stats ->
                _state.update { st ->
                    st.copy(
                        ch2Telemetry = st.ch2Telemetry.copy(
                            isLiveStreaming = true,
                            fps = stats.fps,
                            bitrateKbps = stats.bitrateKbps,
                            encoderLatencyMs = stats.latencyMs,
                            framesEncoded = stats.framesEncoded,
                            codecName = stats.codecName
                        )
                    )
                }
            },
            onError = { err ->
                _state.update { st ->
                    st.copy(ch2Telemetry = st.ch2Telemetry.copy(errorMessage = err))
                }
            }
        )
        ch2Encoder = encoder
        val encSurface = encoder.start().getOrNull() ?: return

        if (targetCamera2Id != null) {
            val sourceLabel = if (useConcurrentFront) {
                "Phone Front Cam (Concurrent ID $targetCamera2Id)"
            } else {
                "USB Webcam (External HAL ID $targetCamera2Id)"
            }
            _state.update { st ->
                st.copy(
                    ch2Telemetry = st.ch2Telemetry.copy(
                        isLiveStreaming = true,
                        activeSourceLabel = sourceLabel,
                        activePipelineTag = if (useConcurrentFront) "CONCURRENT HW RTMP" else "USB HAL HW RTMP",
                        errorMessage = null
                    )
                )
            }
            ch2Camera2Pipeline.open(
                cameraId = targetCamera2Id,
                requestedWidth = config.ch2Resolution.width,
                requestedHeight = config.ch2Resolution.height,
                requestedFps = config.targetFps.fps,
                previewSurface = ch2PreviewSurface,
                encoderSurface = encSurface
            )
        } else if (uvcDevice != null) {
            _state.update { st ->
                st.copy(
                    ch2Telemetry = st.ch2Telemetry.copy(
                        isLiveStreaming = true,
                        activeSourceLabel = uvcDevice.productName ?: "USB UVC Webcam",
                        activePipelineTag = "USB UVC HW RTMP",
                        errorMessage = null
                    )
                )
            }
            ch2UvcPipeline.start(uvcDevice, ch2PreviewSurface, encSurface)
        }
    }

    private fun startForegroundServiceSafe() {
        try {
            val intent = Intent(appContext, DualStreamForegroundService::class.java).apply {
                action = DualStreamForegroundService.ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                appContext.startForegroundService(intent)
            } else {
                appContext.startService(intent)
            }
        } catch (_: Exception) {
        }
    }

    private fun stopForegroundServiceSafe() {
        try {
            val intent = Intent(appContext, DualStreamForegroundService::class.java).apply {
                action = DualStreamForegroundService.ACTION_STOP
            }
            appContext.startService(intent)
        } catch (_: Exception) {
        }
    }
}
