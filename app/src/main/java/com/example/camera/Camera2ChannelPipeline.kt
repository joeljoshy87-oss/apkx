package com.example.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Range
import android.util.Size
import android.view.Surface
import kotlin.math.abs

/**
 * Independent Camera2 zero-copy dual-surface pipeline (Preview Surface + MediaCodec Input Surface).
 * Runs on its own dedicated HandlerThread so CH-1 (Phone Cam) and CH-2 (External USB HAL Cam or
 * Concurrent Secondary Cam) execute concurrently with zero shared locks.
 */
class Camera2ChannelPipeline(
    private val context: Context,
    private val channelTag: String,
    private val onStateChanged: (active: Boolean, resolution: Size, status: String) -> Unit,
    private val onError: (String) -> Unit
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null

    private var activeCameraId: String? = null
    private var previewSurface: Surface? = null
    private var encoderSurface: Surface? = null
    private var targetWidth: Int = 1280
    private var targetHeight: Int = 720
    private var targetFps: Int = 30
    private var resolvedSize: Size = Size(1280, 720)

    @Synchronized
    fun open(
        cameraId: String,
        requestedWidth: Int,
        requestedHeight: Int,
        requestedFps: Int,
        previewSurface: Surface?,
        encoderSurface: Surface?
    ) {
        close()
        this.activeCameraId = cameraId
        this.targetWidth = requestedWidth
        this.targetHeight = requestedHeight
        this.targetFps = requestedFps
        this.previewSurface = previewSurface
        this.encoderSurface = encoderSurface

        val thread = HandlerThread("DualLinkCam-$channelTag", Process.THREAD_PRIORITY_DISPLAY)
        thread.start()
        cameraThread = thread
        val handler = Handler(thread.looper)
        cameraHandler = handler

        resolvedSize = chooseOptimalSize(cameraId, requestedWidth, requestedHeight)
        openCameraInternal(cameraId, handler)
    }

    @Synchronized
    fun updateSurfaces(newPreviewSurface: Surface?, newEncoderSurface: Surface?) {
        this.previewSurface = newPreviewSurface
        this.encoderSurface = newEncoderSurface
        val device = cameraDevice ?: return
        val handler = cameraHandler ?: return
        handler.post {
            createSession(device, handler)
        }
    }

    @SuppressLint("MissingPermission")
    private fun openCameraInternal(cameraId: String, handler: Handler) {
        try {
            cameraManager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        cameraDevice = camera
                        createSession(camera, handler)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        if (cameraDevice === camera) cameraDevice = null
                        onStateChanged(false, resolvedSize, "Camera $cameraId disconnected")
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        if (cameraDevice === camera) cameraDevice = null
                        onError("Camera2 error ($error) on ID $cameraId")
                    }
                },
                handler
            )
        } catch (se: SecurityException) {
            onError("Camera permission required")
        } catch (e: Exception) {
            onError("Failed to open camera $cameraId: ${e.message}")
        }
    }

    private fun createSession(device: CameraDevice, handler: Handler) {
        closeSessionOnly()
        val targets = buildList {
            previewSurface?.takeIf { it.isValid }?.let { add(it) }
            encoderSurface?.takeIf { it.isValid }?.let { add(it) }
        }
        if (targets.isEmpty()) {
            onStateChanged(false, resolvedSize, "Waiting for surface")
            return
        }

        val stateCallback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                if (cameraDevice !== device) {
                    session.close()
                    return
                }
                captureSession = session
                try {
                    val template = if (encoderSurface?.isValid == true) {
                        CameraDevice.TEMPLATE_RECORD
                    } else {
                        CameraDevice.TEMPLATE_PREVIEW
                    }
                    val builder = device.createCaptureRequest(template).apply {
                        targets.forEach { addTarget(it) }
                        set(
                            CaptureRequest.CONTROL_AF_MODE,
                            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                        )
                        set(
                            CaptureRequest.CONTROL_AE_MODE,
                            CaptureRequest.CONTROL_AE_MODE_ON
                        )
                        selectBestFpsRange(device.id, targetFps)?.let { fpsRange ->
                            set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                        }
                    }
                    session.setRepeatingRequest(builder.build(), null, handler)
                    val modeText = if (encoderSurface?.isValid == true) {
                        "Zero-Copy HW Surface"
                    } else {
                        "Live Preview"
                    }
                    onStateChanged(true, resolvedSize, modeText)
                } catch (e: Exception) {
                    onError("Capture request failed: ${e.message}")
                }
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                onError("Camera2 session configure failed (ID ${device.id})")
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val outputConfigs = targets.map { OutputConfiguration(it) }
                val sessionConfig = SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    outputConfigs,
                    { runnable -> handler.post(runnable) },
                    stateCallback
                )
                device.createCaptureSession(sessionConfig)
            } else {
                @Suppress("DEPRECATION")
                device.createCaptureSession(targets, stateCallback, handler)
            }
        } catch (e: Exception) {
            onError("Failed to create capture session: ${e.message}")
        }
    }

    private fun chooseOptimalSize(cameraId: String, reqW: Int, reqH: Int): Size {
        return try {
            val chars = cameraManager.getCameraCharacteristics(cameraId)
            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val sizes = map?.getOutputSizes(MediaRecorder::class.java)
                ?: map?.getOutputSizes(SurfaceTexture::class.java)
                ?: return Size(reqW, reqH)
            sizes.minByOrNull { s ->
                abs(s.width - reqW) + abs(s.height - reqH)
            } ?: Size(reqW, reqH)
        } catch (_: Exception) {
            Size(reqW, reqH)
        }
    }

    private fun selectBestFpsRange(cameraId: String, desiredFps: Int): Range<Int>? {
        return try {
            val chars = cameraManager.getCameraCharacteristics(cameraId)
            val ranges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                ?: return null
            // Prefer fixed [fps, fps] range for lowest jitter
            ranges.firstOrNull { it.lower == desiredFps && it.upper == desiredFps }
                ?: ranges.filter { it.upper >= desiredFps }.minByOrNull { abs(it.lower - desiredFps) }
                ?: ranges.maxByOrNull { it.upper }
        } catch (_: Exception) {
            null
        }
    }

    private fun closeSessionOnly() {
        try {
            captureSession?.stopRepeating()
        } catch (_: Exception) {
        }
        try {
            captureSession?.close()
        } catch (_: Exception) {
        }
        captureSession = null
    }

    @Synchronized
    fun close() {
        closeSessionOnly()
        try {
            cameraDevice?.close()
        } catch (_: Exception) {
        }
        cameraDevice = null
        cameraThread?.quitSafely()
        cameraThread = null
        cameraHandler = null
        activeCameraId = null
    }
}
