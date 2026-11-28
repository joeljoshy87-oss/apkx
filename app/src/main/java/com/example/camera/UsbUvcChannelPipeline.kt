package com.example.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.view.Surface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

/**
 * Direct Android USB Host UVC 1.1/1.5 Fallback Pipeline.
 * Used automatically when a plugged-in USB webcam is NOT exposed via the device's
 * Camera2 External Camera HAL (LENS_FACING_EXTERNAL).
 *
 * Performs UVC VideoStreaming VS_PROBE/VS_COMMIT control negotiation, reads MJPEG frames
 * over USB bulk streaming endpoints, and draws directly onto both the UI preview Surface
 * and the hardware MediaCodec H.264 encoder Surface via hardware-accelerated Canvas.
 */
class UsbUvcChannelPipeline(
    private val context: Context,
    private val onStateChanged: (active: Boolean, status: String) -> Unit,
    private val onError: (String) -> Unit
) {
    companion object {
        private const val UVC_SUBCLASS_VIDEOCONTROL = 1
        private const val UVC_SUBCLASS_VIDEOSTREAMING = 2
        private const val REQ_TYPE_SET_CLASS_INTF = 0x21
        private const val REQ_TYPE_GET_CLASS_INTF = 0xA1
        private const val UVC_SET_CUR = 0x01
        private const val UVC_GET_CUR = 0x81
        private const val VS_PROBE_CONTROL = 0x0100
        private const val VS_COMMIT_CONTROL = 0x0200
    }

    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager

    private var scope: CoroutineScope? = null
    private var streamingJob: Job? = null
    private var connection: UsbDeviceConnection? = null
    private var claimedInterfaces = mutableListOf<UsbInterface>()

    @Volatile private var previewSurface: Surface? = null
    @Volatile private var encoderSurface: Surface? = null

    fun updateSurfaces(newPreview: Surface?, newEncoder: Surface?) {
        this.previewSurface = newPreview
        this.encoderSurface = newEncoder
    }

    fun start(
        device: UsbDevice,
        previewSurface: Surface?,
        encoderSurface: Surface?
    ) {
        stop()
        this.previewSurface = previewSurface
        this.encoderSurface = encoderSurface

        if (!usbManager.hasPermission(device)) {
            onError("USB permission not granted for ${device.productName ?: "UVC Camera"}")
            return
        }

        val conn = usbManager.openDevice(device)
        if (conn == null) {
            onError("Unable to open USB device ${device.deviceName}")
            return
        }
        connection = conn

        var controlInterface: UsbInterface? = null
        var streamingInterface: UsbInterface? = null
        var bulkInEndpoint: UsbEndpoint? = null
        var hasIsoEndpoint = false

        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass != UsbConstants.USB_CLASS_VIDEO) continue
            when (intf.interfaceSubclass) {
                UVC_SUBCLASS_VIDEOCONTROL -> if (controlInterface == null) controlInterface = intf
                UVC_SUBCLASS_VIDEOSTREAMING -> {
                    for (e in 0 until intf.endpointCount) {
                        val ep = intf.getEndpoint(e)
                        if (ep.direction == UsbConstants.USB_DIR_IN) {
                            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK && bulkInEndpoint == null) {
                                streamingInterface = intf
                                bulkInEndpoint = ep
                            } else if (ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC) {
                                hasIsoEndpoint = true
                            }
                        }
                    }
                }
            }
        }

        val targetBulk = bulkInEndpoint
        val targetStreamIntf = streamingInterface
        if (targetBulk == null || targetStreamIntf == null) {
            val msg = if (hasIsoEndpoint) {
                "Webcam uses USB Isochronous mode without Camera2 External HAL on this ROM. Connect a UVC Bulk webcam or Android External-Camera HAL device."
            } else {
                "No UVC VideoStreaming IN endpoint found on ${device.productName ?: device.deviceName}"
            }
            stop()
            onError(msg)
            return
        }

        controlInterface?.let {
            if (conn.claimInterface(it, true)) claimedInterfaces.add(it)
        }
        if (!conn.claimInterface(targetStreamIntf, true)) {
            stop()
            onError("Failed to claim USB VideoStreaming interface")
            return
        }
        claimedInterfaces.add(targetStreamIntf)

        // Negotiate UVC 1.1 VS_PROBE_CONTROL -> VS_COMMIT_CONTROL
        negotiateUvcStream(conn, targetStreamIntf.id)

        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = newScope
        onStateChanged(true, "Direct USB UVC Bulk · ${device.productName ?: "Webcam"}")

        streamingJob = newScope.launch {
            runBulkMjpegLoop(conn, targetBulk)
        }
    }

    private fun negotiateUvcStream(conn: UsbDeviceConnection, streamingInterfaceId: Int) {
        val probe = ByteArray(26)
        probe[0] = 0x01 // bmHint: dwFrameInterval
        probe[2] = 0x01 // bFormatIndex = 1
        probe[3] = 0x01 // bFrameIndex = 1
        // 333333 (30 FPS in 100ns units) little-endian: 0x00051615
        probe[4] = 0x15
        probe[5] = 0x16
        probe[6] = 0x05
        probe[7] = 0x00

        // SET_CUR Probe
        conn.controlTransfer(
            REQ_TYPE_SET_CLASS_INTF,
            UVC_SET_CUR,
            VS_PROBE_CONTROL,
            streamingInterfaceId,
            probe,
            probe.size,
            1000
        )
        // GET_CUR Probe
        conn.controlTransfer(
            REQ_TYPE_GET_CLASS_INTF,
            UVC_GET_CUR,
            VS_PROBE_CONTROL,
            streamingInterfaceId,
            probe,
            probe.size,
            1000
        )
        // SET_CUR Commit
        conn.controlTransfer(
            REQ_TYPE_SET_CLASS_INTF,
            UVC_SET_CUR,
            VS_COMMIT_CONTROL,
            streamingInterfaceId,
            probe,
            probe.size,
            1000
        )
    }

    private fun runBulkMjpegLoop(conn: UsbDeviceConnection, endpoint: UsbEndpoint) {
        val transferBuf = ByteArray(maxOf(endpoint.maxPacketSize * 16, 16 * 1024))
        val frameAccumulator = ByteArrayOutputStream(128 * 1024)
        var lastFid = -1

        while (scope?.isActive == true) {
            val read = conn.bulkTransfer(endpoint, transferBuf, transferBuf.size, 500)
            if (read <= 0) continue

            val headerLen = transferBuf[0].toInt() and 0xFF
            if (headerLen < 2 || headerLen > read) continue
            val headerInfo = transferBuf[1].toInt() and 0xFF
            val hasError = (headerInfo and 0x40) != 0
            if (hasError) {
                frameAccumulator.reset()
                continue
            }

            val fid = headerInfo and 0x01
            val isEof = (headerInfo and 0x02) != 0

            if (lastFid != -1 && fid != lastFid && frameAccumulator.size() > 0) {
                renderMjpegFrame(frameAccumulator.toByteArray())
                frameAccumulator.reset()
            }
            lastFid = fid

            val payloadLen = read - headerLen
            if (payloadLen > 0) {
                frameAccumulator.write(transferBuf, headerLen, payloadLen)
            }

            if (isEof && frameAccumulator.size() > 0) {
                renderMjpegFrame(frameAccumulator.toByteArray())
                frameAccumulator.reset()
            }
        }
    }

    private fun renderMjpegFrame(jpegBytes: ByteArray) {
        val bitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size) ?: return
        try {
            drawBitmapToSurface(previewSurface, bitmap)
            drawBitmapToSurface(encoderSurface, bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    private fun drawBitmapToSurface(surface: Surface?, bitmap: Bitmap) {
        if (surface == null || !surface.isValid) return
        var canvas: Canvas? = null
        try {
            canvas = surface.lockHardwareCanvas()
            val dst = Rect(0, 0, canvas.width, canvas.height)
            canvas.drawBitmap(bitmap, null, dst, null)
        } catch (_: Exception) {
        } finally {
            if (canvas != null) {
                try {
                    surface.unlockCanvasAndPost(canvas)
                } catch (_: Exception) {
                }
            }
        }
    }

    fun stop() {
        streamingJob?.cancel()
        streamingJob = null
        scope?.cancel()
        scope = null

        val conn = connection
        if (conn != null) {
            for (intf in claimedInterfaces) {
                try {
                    conn.releaseInterface(intf)
                } catch (_: Exception) {
                }
            }
            try {
                conn.close()
            } catch (_: Exception) {
            }
        }
        claimedInterfaces.clear()
        connection = null
    }
}
