package com.example.ui

import android.app.Application
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.Ch2SourceMode
import com.example.data.ChannelId
import com.example.data.DualLinkSessionLinks
import com.example.data.DualStreamState
import com.example.data.FpsPreset
import com.example.data.ResolutionPreset
import com.example.data.StreamPipelineConfig
import com.example.data.StreamSettingsRepository
import com.example.streaming.DualStreamCoordinator
import com.example.streaming.NetworkUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class DualLinkTab(val route: String, val label: String) {
    STUDIO("studio", "Studio"),
    TERMUX("termux_link", "Termux Link"),
    PIPELINE("pipeline_config", "Pipeline")
}

data class DualLinkUiState(
    val selectedTab: DualLinkTab = DualLinkTab.STUDIO,
    val hasCameraPermission: Boolean = false,
    val streamState: DualStreamState = DualStreamState(),
    val config: StreamPipelineConfig = StreamPipelineConfig(),
    val links: DualLinkSessionLinks = NetworkUtils.buildSessionLinks("127.0.0.1", StreamPipelineConfig()),
    val preferLoopbackLinks: Boolean = true
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepo = StreamSettingsRepository(application)
    private val coordinator = DualStreamCoordinator.getInstance(application)

    private val _selectedTab = MutableStateFlow(DualLinkTab.STUDIO)
    private val _hasCameraPermission = MutableStateFlow(false)
    private val _preferLoopbackLinks = MutableStateFlow(true)
    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    val uiState: StateFlow<DualLinkUiState> = combine(
        _selectedTab,
        _hasCameraPermission,
        coordinator.state,
        settingsRepo.configFlow,
        _preferLoopbackLinks
    ) { tab, camPerm, streamState, config, preferLoopback ->
        coordinator.updateConfig(config)
        val links = NetworkUtils.buildSessionLinks(streamState.lanIpAddress, config)
        DualLinkUiState(
            selectedTab = tab,
            hasCameraPermission = camPerm,
            streamState = streamState,
            config = config,
            links = links,
            preferLoopbackLinks = preferLoopback
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DualLinkUiState()
    )

    fun selectTab(tab: DualLinkTab) {
        _selectedTab.value = tab
    }

    fun onCameraPermissionResult(granted: Boolean) {
        _hasCameraPermission.value = granted
        coordinator.setCameraPermissionGranted(granted)
    }

    fun attachPreviewSurface(channelId: ChannelId, surface: Surface?) {
        coordinator.attachPreviewSurface(channelId, surface)
    }

    fun toggleBroadcast() {
        val current = uiState.value
        if (current.streamState.isBroadcasting) {
            coordinator.stopBroadcast()
            postMessage("Broadcast stopped")
        } else {
            if (!current.hasCameraPermission) {
                postMessage("Grant Camera permission first")
                return
            }
            coordinator.startBroadcast(current.config)
            postMessage("Multichannel RTMP live on port ${current.config.rtmpPort}")
        }
    }

    fun scanHardwareAndNetwork() {
        coordinator.refreshHardwareAndNetwork()
        val hw = coordinator.hardwareDiscovery.inventory.value
        val msg = when {
            hw.externalCamera2Ids.isNotEmpty() ->
                "Detected USB Camera2 HAL (ID ${hw.externalCamera2Ids.first()})"
            hw.usbUvcDevices.isNotEmpty() ->
                "Detected USB UVC: ${hw.usbUvcDevices.first().productName}"
            else -> "No USB-C UVC webcam detected on bus"
        }
        postMessage(msg)
    }

    fun requestUsbPermission(deviceName: String? = null) {
        val ok = coordinator.requestUsbCameraPermission(deviceName)
        if (!ok) {
            postMessage("Plug in a USB-C UVC webcam first")
        }
    }

    fun togglePhoneLens() {
        viewModelScope.launch {
            settingsRepo.updateConfig { it.copy(ch1UseBackCamera = !it.ch1UseBackCamera) }
            if (uiState.value.streamState.isBroadcasting) {
                coordinator.stopBroadcast()
                coordinator.startBroadcast(uiState.value.config.copy(ch1UseBackCamera = !uiState.value.config.ch1UseBackCamera))
            } else {
                coordinator.refreshHardwareAndNetwork()
            }
        }
    }

    fun setCh2SourceMode(mode: Ch2SourceMode) {
        viewModelScope.launch {
            settingsRepo.updateConfig { it.copy(ch2SourceMode = mode) }
            if (!uiState.value.streamState.isBroadcasting) {
                coordinator.refreshHardwareAndNetwork()
            }
        }
    }

    fun setPreferLoopbackLinks(loopback: Boolean) {
        _preferLoopbackLinks.value = loopback
    }

    fun updateCh1Resolution(preset: ResolutionPreset) {
        viewModelScope.launch { settingsRepo.updateConfig { it.copy(ch1Resolution = preset) } }
    }

    fun updateCh2Resolution(preset: ResolutionPreset) {
        viewModelScope.launch { settingsRepo.updateConfig { it.copy(ch2Resolution = preset) } }
    }

    fun updateTargetFps(preset: FpsPreset) {
        viewModelScope.launch { settingsRepo.updateConfig { it.copy(targetFps = preset) } }
    }

    fun updateCh1Bitrate(kbps: Int) {
        viewModelScope.launch { settingsRepo.updateConfig { it.copy(ch1BitrateKbps = kbps) } }
    }

    fun updateCh2Bitrate(kbps: Int) {
        viewModelScope.launch { settingsRepo.updateConfig { it.copy(ch2BitrateKbps = kbps) } }
    }

    fun updateUltraLowLatency(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateConfig { it.copy(ultraLowLatency = enabled) } }
    }

    fun updateKeyframeInterval(seconds: Int) {
        viewModelScope.launch { settingsRepo.updateConfig { it.copy(keyframeIntervalSec = seconds) } }
    }

    fun updatePorts(rtmpPort: Int, manifestPort: Int) {
        viewModelScope.launch {
            settingsRepo.updateConfig {
                it.copy(rtmpPort = rtmpPort, manifestHttpPort = manifestPort)
            }
        }
    }

    fun updateExternalPush(enabled: Boolean, ch1Url: String, ch2Url: String) {
        viewModelScope.launch {
            settingsRepo.updateConfig {
                it.copy(
                    enableExternalPush = enabled,
                    ch1PushUrl = ch1Url,
                    ch2PushUrl = ch2Url
                )
            }
        }
    }

    fun postMessage(message: String) {
        _snackbarMessage.value = message
    }

    fun clearMessage() {
        _snackbarMessage.value = null
    }
}
