package com.example.camera

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.example.data.CameraHardwareInventory
import com.example.data.UsbCameraDeviceInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Real-time dual-path hardware discovery:
 *  1. Android Camera2 API (Back, Front, LENS_FACING_EXTERNAL USB HAL, concurrentCameraIds)
 *  2. Android USB Host API (UVC Video Class 14 / IAD composite webcams + hot-plug + permissions)
 */
class CameraHardwareDiscovery(
    private val context: Context,
    private val onHardwareChanged: (CameraHardwareInventory) -> Unit = {}
) {
    companion object {
        const val ACTION_USB_PERMISSION = "com.aistudio.duallink.USB_PERMISSION"
        private const val USB_CLASS_MISC = 0xEF
    }

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager

    private val _inventory = MutableStateFlow(CameraHardwareInventory())
    val inventory: StateFlow<CameraHardwareInventory> = _inventory.asStateFlow()

    private var registered = false

    private val cameraAvailabilityCallback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(cameraId: String) {
            refresh()
        }

        override fun onCameraUnavailable(cameraId: String) {
            refresh()
        }
    }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED,
                UsbManager.ACTION_USB_DEVICE_DETACHED,
                ACTION_USB_PERMISSION -> refresh()
            }
        }
    }

    fun startMonitoring() {
        if (registered) {
            refresh()
            return
        }
        try {
            cameraManager.registerAvailabilityCallback(
                cameraAvailabilityCallback,
                Handler(Looper.getMainLooper())
            )
        } catch (_: Exception) {
        }

        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(ACTION_USB_PERMISSION)
        }
        ContextCompat.registerReceiver(
            context,
            usbReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        registered = true
        refresh()
    }

    fun stopMonitoring() {
        if (!registered) return
        try {
            cameraManager.unregisterAvailabilityCallback(cameraAvailabilityCallback)
        } catch (_: Exception) {
        }
        try {
            context.unregisterReceiver(usbReceiver)
        } catch (_: Exception) {
        }
        registered = false
    }

    fun refresh(): CameraHardwareInventory {
        var backId: String? = null
        var frontId: String? = null
        val externalIds = mutableListOf<String>()
        var concurrentDual = false

        try {
            for (id in cameraManager.cameraIdList) {
                val chars = cameraManager.getCameraCharacteristics(id)
                when (chars.get(CameraCharacteristics.LENS_FACING)) {
                    CameraMetadata.LENS_FACING_BACK -> if (backId == null) backId = id
                    CameraMetadata.LENS_FACING_FRONT -> if (frontId == null) frontId = id
                    CameraMetadata.LENS_FACING_EXTERNAL -> externalIds.add(id)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val concurrentSets = cameraManager.concurrentCameraIds
                concurrentDual = concurrentSets.any { set ->
                    backId != null && frontId != null && set.contains(backId) && set.contains(frontId)
                } || concurrentSets.any { it.size >= 2 }
            }
        } catch (_: Exception) {
        }

        val uvcDevices = scanUsbVideoDevices()
        val updated = CameraHardwareInventory(
            backCameraId = backId,
            frontCameraId = frontId,
            externalCamera2Ids = externalIds,
            supportsConcurrentDualCamera = concurrentDual,
            usbUvcDevices = uvcDevices
        )
        _inventory.value = updated
        onHardwareChanged(updated)
        return updated
    }

    fun findUsbDeviceByName(deviceName: String): UsbDevice? {
        return try {
            usbManager.deviceList[deviceName]
        } catch (_: Exception) {
            null
        }
    }

    fun getPrimaryUvcDevice(): UsbDevice? {
        return try {
            usbManager.deviceList.values.firstOrNull { isUvcCamera(it) }
        } catch (_: Exception) {
            null
        }
    }

    fun requestUsbPermission(deviceName: String? = null): Boolean {
        val device = if (deviceName != null) {
            findUsbDeviceByName(deviceName)
        } else {
            getPrimaryUvcDevice()
        } ?: return false

        if (usbManager.hasPermission(device)) {
            refresh()
            return true
        }

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(context.packageName)
        val pendingIntent = PendingIntent.getBroadcast(context, 4201, intent, flags)
        usbManager.requestPermission(device, pendingIntent)
        return true
    }

    private fun scanUsbVideoDevices(): List<UsbCameraDeviceInfo> {
        return try {
            usbManager.deviceList.values
                .filter { isUvcCamera(it) }
                .map { device ->
                    var hasBulk = false
                    var hasIso = false
                    var videoInterfaces = 0
                    for (i in 0 until device.interfaceCount) {
                        val intf = device.getInterface(i)
                        if (intf.interfaceClass == UsbConstants.USB_CLASS_VIDEO) {
                            videoInterfaces++
                            for (e in 0 until intf.endpointCount) {
                                when (intf.getEndpoint(e).type) {
                                    UsbConstants.USB_ENDPOINT_XFER_BULK -> hasBulk = true
                                    UsbConstants.USB_ENDPOINT_XFER_ISOC -> hasIso = true
                                }
                            }
                        }
                    }
                    val xferMode = when {
                        hasBulk && hasIso -> "UVC Bulk+Iso"
                        hasBulk -> "UVC Bulk"
                        hasIso -> "UVC Isochronous"
                        else -> "UVC Class 14"
                    }
                    UsbCameraDeviceInfo(
                        deviceName = device.deviceName,
                        productName = device.productName?.takeIf { it.isNotBlank() }
                            ?: "USB UVC Camera",
                        vendorId = device.vendorId,
                        productId = device.productId,
                        hasPermission = usbManager.hasPermission(device),
                        isUvcCompliant = videoInterfaces > 0,
                        interfaceSummary = "$xferMode · $videoInterfaces intf"
                    )
                }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun isUvcCamera(device: UsbDevice): Boolean {
        if (device.deviceClass == UsbConstants.USB_CLASS_VIDEO) return true
        for (i in 0 until device.interfaceCount) {
            if (device.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_VIDEO) {
                return true
            }
        }
        return device.deviceClass == USB_CLASS_MISC && device.deviceSubclass == 0x02 &&
            (0 until device.interfaceCount).any {
                device.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_VIDEO
            }
    }
}
