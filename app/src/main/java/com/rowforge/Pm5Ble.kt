package com.rowforge

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import org.json.JSONObject
import java.util.UUID

/** Concept2 PM5 over Bluetooth LE (rowing service ce060030-...). */
@SuppressLint("MissingPermission")
class Pm5Ble(private val ctx: Context, private val br: Bridge) {
    private fun u(n: Int) = UUID.fromString("ce06%04x-43e5-11e4-916c-0800200c9a66".format(n))
    private val cccd = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private val ids = listOf(0x31, 0x32, 0x35, 0x3D) // general, additional, stroke, force curve
    private var gatt: BluetoothGatt? = null
    private val cur = ArrayList<Double>()
    private val scanner get() = ctx.getSystemService(BluetoothManager::class.java).adapter.bluetoothLeScanner

    private val scan = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) {
            if (r.device.name?.startsWith("PM5") == true) {
                scanner.stopScan(this)
                gatt = r.device.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
            }
        }
    }

    fun start() { br.msg("Scanning for PM5. Wake the monitor."); scanner.startScan(scan) }
    fun stop() { try { scanner.stopScan(scan) } catch (_: Exception) {}; gatt?.close(); gatt = null }

    private fun enable(g: BluetoothGatt, i: Int) {
        if (i >= ids.size) { br.msg("PM5 connected."); return }
        val c = g.getService(u(0x30)).getCharacteristic(u(ids[i]))
        g.setCharacteristicNotification(c, true)
        val d = c.getDescriptor(cccd)
        d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        g.writeDescriptor(d)
    }

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, s: Int, n: Int) {
            if (n == BluetoothProfile.STATE_CONNECTED) g.discoverServices()
            else if (n == BluetoothProfile.STATE_DISCONNECTED) br.msg("PM5 disconnected.")
        }
        override fun onServicesDiscovered(g: BluetoothGatt, s: Int) = enable(g, 0)
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, s: Int) {
            val id = d.characteristic.uuid.toString().substring(4, 8).toInt(16)
            enable(g, ids.indexOf(id) + 1)
        }
        @Deprecated("API<33 callback")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            handle(c.uuid.toString().substring(4, 8).toInt(16), c.value)
        }
    }

    private fun b(v: ByteArray, i: Int) = v[i].toInt() and 0xFF
    private fun u16(v: ByteArray, i: Int) = b(v, i) or (b(v, i + 1) shl 8)
    private fun u24(v: ByteArray, i: Int) = u16(v, i) or (b(v, i + 2) shl 16)

    private fun handle(id: Int, v: ByteArray) {
        when (id) {
            0x31 -> if (v.size >= 6) br.data(JSONObject().put("t", u24(v, 0) / 100.0).put("d", u24(v, 3) / 10.0))
            0x32 -> if (v.size >= 9) {
                val pace = u16(v, 7) / 100.0
                val o = JSONObject().put("rate", b(v, 5)).put("pace", pace)
                if (pace > 0) o.put("pw", 2.8 / Math.pow(pace / 500.0, 3.0))
                if (b(v, 6) < 255) o.put("hr", b(v, 6))
                br.data(o)
            }
            0x35 -> if (v.size >= 7) {
                if (cur.size > 3) br.curve(cur.toList(), b(v, 6) / 100.0)
                cur.clear()
            }
            0x3D -> { // VERIFY packet layout against the C2 BLE spec on your firmware
                val n = b(v, 0) shr 4
                for (i in 0 until n) if (3 + 2 * i < v.size) cur.add(u16(v, 2 + 2 * i) / 10.0)
            }
        }
    }
}
