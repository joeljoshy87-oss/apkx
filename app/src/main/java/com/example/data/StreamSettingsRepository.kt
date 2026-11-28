package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.streamSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "duallink_pipeline_prefs"
)

class StreamSettingsRepository(private val context: Context) {

    private object Keys {
        val RTMP_PORT = intPreferencesKey("rtmp_port")
        val MANIFEST_PORT = intPreferencesKey("manifest_http_port")
        val CH1_RES = stringPreferencesKey("ch1_resolution")
        val CH2_RES = stringPreferencesKey("ch2_resolution")
        val TARGET_FPS = intPreferencesKey("target_fps")
        val CH1_BITRATE = intPreferencesKey("ch1_bitrate_kbps")
        val CH2_BITRATE = intPreferencesKey("ch2_bitrate_kbps")
        val ULTRA_LOW_LATENCY = booleanPreferencesKey("ultra_low_latency")
        val KEYFRAME_SEC = intPreferencesKey("keyframe_interval_sec")
        val CH1_BACK_CAM = booleanPreferencesKey("ch1_use_back_cam")
        val CH2_SOURCE_MODE = stringPreferencesKey("ch2_source_mode")
        val ENABLE_EXTERNAL_PUSH = booleanPreferencesKey("enable_external_push")
        val CH1_PUSH_URL = stringPreferencesKey("ch1_push_url")
        val CH2_PUSH_URL = stringPreferencesKey("ch2_push_url")
    }

    val configFlow: Flow<StreamPipelineConfig> = context.streamSettingsDataStore.data.map { prefs ->
        StreamPipelineConfig(
            rtmpPort = (prefs[Keys.RTMP_PORT] ?: 1935).coerceIn(1024, 65535),
            manifestHttpPort = (prefs[Keys.MANIFEST_PORT] ?: 8088).coerceIn(1024, 65535),
            ch1Resolution = ResolutionPreset.fromName(prefs[Keys.CH1_RES]),
            ch2Resolution = ResolutionPreset.fromName(prefs[Keys.CH2_RES]),
            targetFps = FpsPreset.fromFps(prefs[Keys.TARGET_FPS] ?: 30),
            ch1BitrateKbps = (prefs[Keys.CH1_BITRATE] ?: 3500).coerceIn(500, 12000),
            ch2BitrateKbps = (prefs[Keys.CH2_BITRATE] ?: 3000).coerceIn(500, 12000),
            ultraLowLatency = prefs[Keys.ULTRA_LOW_LATENCY] ?: true,
            keyframeIntervalSec = (prefs[Keys.KEYFRAME_SEC] ?: 1).coerceIn(1, 4),
            ch1UseBackCamera = prefs[Keys.CH1_BACK_CAM] ?: true,
            ch2SourceMode = Ch2SourceMode.entries.firstOrNull {
                it.name == prefs[Keys.CH2_SOURCE_MODE]
            } ?: Ch2SourceMode.AUTO_USB,
            enableExternalPush = prefs[Keys.ENABLE_EXTERNAL_PUSH] ?: false,
            ch1PushUrl = prefs[Keys.CH1_PUSH_URL] ?: "",
            ch2PushUrl = prefs[Keys.CH2_PUSH_URL] ?: ""
        )
    }

    suspend fun updateConfig(transform: (StreamPipelineConfig) -> StreamPipelineConfig) {
        context.streamSettingsDataStore.edit { prefs ->
            val current = StreamPipelineConfig(
                rtmpPort = prefs[Keys.RTMP_PORT] ?: 1935,
                manifestHttpPort = prefs[Keys.MANIFEST_PORT] ?: 8088,
                ch1Resolution = ResolutionPreset.fromName(prefs[Keys.CH1_RES]),
                ch2Resolution = ResolutionPreset.fromName(prefs[Keys.CH2_RES]),
                targetFps = FpsPreset.fromFps(prefs[Keys.TARGET_FPS] ?: 30),
                ch1BitrateKbps = prefs[Keys.CH1_BITRATE] ?: 3500,
                ch2BitrateKbps = prefs[Keys.CH2_BITRATE] ?: 3000,
                ultraLowLatency = prefs[Keys.ULTRA_LOW_LATENCY] ?: true,
                keyframeIntervalSec = prefs[Keys.KEYFRAME_SEC] ?: 1,
                ch1UseBackCamera = prefs[Keys.CH1_BACK_CAM] ?: true,
                ch2SourceMode = Ch2SourceMode.entries.firstOrNull {
                    it.name == prefs[Keys.CH2_SOURCE_MODE]
                } ?: Ch2SourceMode.AUTO_USB,
                enableExternalPush = prefs[Keys.ENABLE_EXTERNAL_PUSH] ?: false,
                ch1PushUrl = prefs[Keys.CH1_PUSH_URL] ?: "",
                ch2PushUrl = prefs[Keys.CH2_PUSH_URL] ?: ""
            )
            val updated = transform(current)
            prefs[Keys.RTMP_PORT] = updated.rtmpPort.coerceIn(1024, 65535)
            prefs[Keys.MANIFEST_PORT] = updated.manifestHttpPort.coerceIn(1024, 65535)
            prefs[Keys.CH1_RES] = updated.ch1Resolution.name
            prefs[Keys.CH2_RES] = updated.ch2Resolution.name
            prefs[Keys.TARGET_FPS] = updated.targetFps.fps
            prefs[Keys.CH1_BITRATE] = updated.ch1BitrateKbps.coerceIn(500, 12000)
            prefs[Keys.CH2_BITRATE] = updated.ch2BitrateKbps.coerceIn(500, 12000)
            prefs[Keys.ULTRA_LOW_LATENCY] = updated.ultraLowLatency
            prefs[Keys.KEYFRAME_SEC] = updated.keyframeIntervalSec.coerceIn(1, 4)
            prefs[Keys.CH1_BACK_CAM] = updated.ch1UseBackCamera
            prefs[Keys.CH2_SOURCE_MODE] = updated.ch2SourceMode.name
            prefs[Keys.ENABLE_EXTERNAL_PUSH] = updated.enableExternalPush
            prefs[Keys.CH1_PUSH_URL] = updated.ch1PushUrl.trim()
            prefs[Keys.CH2_PUSH_URL] = updated.ch2PushUrl.trim()
        }
    }
}
