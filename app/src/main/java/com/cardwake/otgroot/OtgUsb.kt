package com.cardwake.otgroot

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * Standard Android OTG access (UsbManager + UsbDeviceConnection), no root needed.
 * Exposes raw bulk transfers on a USB Mass Storage (Bulk-Only, SCSI) interface;
 * the web UI's existing SCSI driver runs on top of this via a WebUSB-compatible shim.
 */
class UsbOtgSession(private val usbManager: UsbManager) {
    private var conn: UsbDeviceConnection? = null
    private var iface: UsbInterface? = null
    private var epIn: UsbEndpoint? = null
    private var epOut: UsbEndpoint? = null

    private val chunk = 16384
    private val timeoutMs = 5000

    private fun err(msg: String): String = JSONObject().put("ok", false).put("error", msg).toString()

    private data class Msc(val itf: UsbInterface, val ein: UsbEndpoint, val eout: UsbEndpoint)

    private fun findMsc(dev: UsbDevice): Msc? {
        for (i in 0 until dev.interfaceCount) {
            val itf = dev.getInterface(i)
            if (itf.interfaceClass == 8 && itf.interfaceSubclass == 6 && itf.interfaceProtocol == 80) {
                var ein: UsbEndpoint? = null
                var eout: UsbEndpoint? = null
                for (e in 0 until itf.endpointCount) {
                    val ep = itf.getEndpoint(e)
                    if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                        if (ep.direction == UsbConstants.USB_DIR_IN) ein = ep else eout = ep
                    }
                }
                if (ein != null && eout != null) return Msc(itf, ein, eout)
            }
        }
        return null
    }

    fun listStorage(): String {
        val arr = JSONArray()
        usbManager.deviceList.values.forEach { dev ->
            if (findMsc(dev) != null) {
                arr.put(JSONObject().apply {
                    put("deviceName", dev.deviceName)
                    put("vid", dev.vendorId)
                    put("pid", dev.productId)
                    put("hasPermission", usbManager.hasPermission(dev))
                })
            }
        }
        return arr.toString()
    }

    @Synchronized
    fun open(deviceName: String): String {
        close()
        val dev = usbManager.deviceList[deviceName] ?: return err("USB device not found")
        if (!usbManager.hasPermission(dev)) return err("USB permission not granted")
        val msc = findMsc(dev) ?: return err("Device has no USB Mass Storage (SCSI bulk-only) interface")
        val c = usbManager.openDevice(dev) ?: return err("Android could not open the USB device")
        if (!c.claimInterface(msc.itf, true)) {
            c.close()
            return err("Could not claim the USB storage interface")
        }
        conn = c; iface = msc.itf; epIn = msc.ein; epOut = msc.eout
        return JSONObject().apply {
            put("ok", true)
            put("vendorId", dev.vendorId)
            put("productId", dev.productId)
            put("product", try { dev.productName } catch (_: Exception) { null } ?: "")
            put("manufacturer", try { dev.manufacturerName } catch (_: Exception) { null } ?: "")
            put("serial", try { dev.serialNumber } catch (_: Exception) { null } ?: "")
            put("interfaceNumber", msc.itf.id)
            put("epIn", msc.ein.endpointNumber)
            put("epOut", msc.eout.endpointNumber)
        }.toString()
    }

    @Synchronized
    fun bulkIn(len: Int): String {
        val c = conn ?: return err("USB not open")
        val e = epIn ?: return err("USB not open")
        val n = minOf(maxOf(len, 1), chunk)
        val buf = ByteArray(n)
        val r = c.bulkTransfer(e, buf, n, timeoutMs)
        if (r < 0) return err("USB read failed")
        return JSONObject().put("ok", true).put("data", Base64.encodeToString(buf, 0, r, Base64.NO_WRAP)).toString()
    }

    @Synchronized
    fun bulkOut(b64: String): String {
        val c = conn ?: return err("USB not open")
        val e = epOut ?: return err("USB not open")
        val raw = Base64.decode(b64, Base64.DEFAULT)
        var off = 0
        while (off < raw.size) {
            val n = minOf(chunk, raw.size - off)
            val r = c.bulkTransfer(e, raw, off, n, timeoutMs)
            if (r <= 0) return err("USB write failed")
            off += r
        }
        return JSONObject().put("ok", true).put("written", raw.size).toString()
    }

    @Synchronized
    fun close() {
        try { iface?.let { conn?.releaseInterface(it) } } catch (_: Exception) {}
        try { conn?.close() } catch (_: Exception) {}
        conn = null; iface = null; epIn = null; epOut = null
    }
}
