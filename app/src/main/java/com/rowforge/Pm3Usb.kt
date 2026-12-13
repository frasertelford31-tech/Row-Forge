package com.rowforge

import android.app.PendingIntent
import android.content.*
import android.hardware.usb.*
import android.os.Build
import org.json.JSONObject

/**
 * Concept2 PM3 over USB OTG. The PM3 is a HID device (vendor 0x17A4) speaking CSAFE.
 * EXPERIMENTAL: report IDs/sizes and the force-plot command need testing on real hardware.
 */
class Pm3Usb(private val ctx: Context, private val br: Bridge) {
    private val mgr = ctx.getSystemService(UsbManager::class.java)
    private val act = "com.rowforge.USB_PERM"
    private var conn: UsbDeviceConnection? = null
    @Volatile private var run = false
    private val plot = ArrayList<Double>()

    private val rcv = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val d: UsbDevice? = i.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            if (d != null && i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) open(d)
            else br.msg("USB permission denied.")
        }
    }

    fun start() {
        val d = mgr.deviceList.values.firstOrNull { it.vendorId == 0x17A4 }
            ?: return br.msg("No PM3 found. Check the OTG cable and monitor power.")
        if (mgr.hasPermission(d)) { open(d); return }
        val f = IntentFilter(act)
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(rcv, f, 4) else ctx.registerReceiver(rcv, f)
        mgr.requestPermission(d, PendingIntent.getBroadcast(ctx, 0, Intent(act).setPackage(ctx.packageName), PendingIntent.FLAG_MUTABLE))
    }

    fun stop() {
        run = false
        try { ctx.unregisterReceiver(rcv) } catch (_: Exception) {}
        conn?.close(); conn = null
    }

    private fun open(d: UsbDevice) {
        val c = mgr.openDevice(d) ?: return br.msg("Could not open PM3.")
        var inEp: UsbEndpoint? = null; var outEp: UsbEndpoint? = null; var itf: UsbInterface? = null
        for (i in 0 until d.interfaceCount) {
            val x = d.getInterface(i)
            if (x.interfaceClass != UsbConstants.USB_CLASS_HID) continue
            itf = x
            for (e in 0 until x.endpointCount) {
                val ep = x.getEndpoint(e)
                if (ep.type != UsbConstants.USB_ENDPOINT_XFER_INT) continue
                if (ep.direction == UsbConstants.USB_DIR_IN) inEp = ep else outEp = ep
            }
        }
        if (itf == null || inEp == null) return br.msg("PM3 HID interface not found.")
        c.claimInterface(itf, true); conn = c; run = true
        br.msg("PM3 connected over USB.")
        val ie = inEp; val oe = outEp; val ii = itf
        Thread {
            while (run) {
                exchange(c, ie, oe, ii, byteArrayOf(0xA1.toByte(), 0xA6.toByte(), 0xA7.toByte(), 0xB4.toByte(), 0xA3.toByte(), 0xB0.toByte(), 0xA0.toByte()))
                exchange(c, ie, oe, ii, byteArrayOf(0x76, 0x03, 0x6B, 0x01, 0x20)) // force plot block (32 bytes)
                Thread.sleep(250)
            }
        }.start()
    }

    private fun exchange(c: UsbDeviceConnection, ie: UsbEndpoint, oe: UsbEndpoint?, itf: UsbInterface, cmds: ByteArray) {
        var chk = 0; for (x in cmds) chk = chk xor (x.toInt() and 0xFF)
        val frame = byteArrayOf(0xF1.toByte()) + cmds + byteArrayOf(chk.toByte(), 0xF2.toByte())
        val rep = ByteArray(21); rep[0] = 1 // report ID 1 (20 byte payload)
        System.arraycopy(frame, 0, rep, 1, frame.size.coerceAtMost(20))
        if (oe != null) c.bulkTransfer(oe, rep, rep.size, 100)
        else c.controlTransfer(0x21, 0x09, (2 shl 8) or 1, itf.id, rep, rep.size, 100)
        val buf = ByteArray(ie.maxPacketSize.coerceAtLeast(64))
        val n = c.bulkTransfer(ie, buf, buf.size, 200)
        if (n > 3) parse(buf.copyOf(n))
    }

    private fun parse(r: ByteArray) {
        val s = r.indexOfFirst { it == 0xF1.toByte() }; if (s < 0) return
        var e = r.indexOfLast { it == 0xF2.toByte() }; if (e < 0) e = r.size
        val o = JSONObject()
        walk(r, s + 2, e, o) // skip start flag + status byte
        if (o.length() > 0) br.data(o)
    }

    private fun walk(r: ByteArray, from: Int, end: Int, o: JSONObject) {
        var i = from
        fun w(p: Int) = (r[p].toInt() and 0xFF) or ((r[p + 1].toInt() and 0xFF) shl 8)
        while (i + 1 < end) {
            val cmd = r[i].toInt() and 0xFF; val n = r[i + 1].toInt() and 0xFF; val p = i + 2
            if (p + n > r.size) return
            when (cmd) {
                0x76 -> walk(r, p, p + n, o)
                0xA0 -> if (n >= 3) o.put("t", (r[p].toInt() and 0xFF) * 3600.0 + (r[p + 1].toInt() and 0xFF) * 60 + (r[p + 2].toInt() and 0xFF))
                0xA1 -> if (n >= 2) o.put("d", w(p).toDouble())
                0xA6 -> if (n >= 2) o.put("pace", w(p) / 2.0) // CSAFE pace is s/km
                0xA7 -> if (n >= 2) o.put("rate", w(p))
                0xB4 -> if (n >= 2) o.put("pw", w(p).toDouble())
                0xA3 -> if (n >= 2) o.put("kcal", w(p).toDouble())
                0xB0 -> if (n >= 1) o.put("hr", r[p].toInt() and 0xFF)
                0x6B -> { // force plot: bytesRead, then 16-bit words (0.1 lbf)
                    val got = r[p].toInt() and 0xFF
                    if (got > 0) { var k = p + 1; while (k + 1 < p + 1 + got) { plot.add(w(k) / 10.0); k += 2 } }
                    else if (plot.size > 3) { br.curve(plot.toList(), 0.0); plot.clear() }
                }
            }
            i += 2 + n
        }
    }
}
