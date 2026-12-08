package com.caravan.monitor.auto

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** One reading from the trailer level dongle (trailer-level/ in the repo). */
data class TrailerReading(
    val sensorOk: Boolean,
    val zeroed: Boolean,
    val frontLearned: Boolean,
    val calibrating: Boolean,
    val pitch: Double,      // + front high
    val roll: Double,       // + left high
    val trackMm: Int,
    val hitchMm: Int,
    val atMs: Long,
)

/**
 * Bluetooth link to the trailer level dongle. Only runs while the Android Auto
 * level screen is open (start/stop), so it costs nothing the rest of the time.
 * Finds the dongle by its service UUID, subscribes to its 5 Hz readings and
 * reconnects by itself if the link drops.
 */
class TrailerBle(private val ctx: Context) {
    enum class Phase { NO_PERMISSION, BLUETOOTH_OFF, SEARCHING, CONNECTING, CONNECTED }

    private val _phase = MutableStateFlow(Phase.SEARCHING)
    val phase: StateFlow<Phase> = _phase
    private val _reading = MutableStateFlow<TrailerReading?>(null)
    val reading: StateFlow<TrailerReading?> = _reading

    private val main = Handler(Looper.getMainLooper())
    private val adapter get() = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager?)?.adapter
    private var gatt: BluetoothGatt? = null
    private var scanning = false
    private var running = false

    fun hasPermission(): Boolean = permissions().all {
        ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    fun start() {
        if (running) return
        running = true
        begin()
    }

    fun stop() {
        running = false
        main.removeCallbacksAndMessages(null)
        stopScan()
        closeGatt()
    }

    private fun begin() {
        if (!running) return
        if (!hasPermission()) { _phase.value = Phase.NO_PERMISSION; return }
        val a = adapter
        if (a == null || !a.isEnabled) {
            _phase.value = Phase.BLUETOOTH_OFF
            retry(3000)
            return
        }
        scan()
    }

    private fun retry(ms: Long) {
        main.postDelayed({ if (running && gatt == null && !scanning) begin() }, ms)
    }

    // ------------------------------------------------------------ scan
    private val scanCb = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) {
            main.post { if (scanning) { stopScan(); connect(r.device) } }
        }
        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "scan failed $errorCode")
            main.post { scanning = false; retry(3000) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun scan() {
        val scanner = adapter?.bluetoothLeScanner ?: run { retry(3000); return }
        _phase.value = Phase.SEARCHING
        scanning = true
        val f = ScanFilter.Builder().setServiceUuid(ParcelUuid(SVC)).build()
        val s = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try { scanner.startScan(listOf(f), s, scanCb) } catch (e: Exception) { scanning = false; retry(3000); return }
        // Android limits scans per 30 s: stop after 20 s and try again a bit later.
        main.postDelayed({ if (scanning) { stopScan(); retry(5000) } }, 20000)
    }

    @SuppressLint("MissingPermission")
    private fun stopScan() {
        if (!scanning) return
        scanning = false
        try { adapter?.bluetoothLeScanner?.stopScan(scanCb) } catch (_: Exception) {}
    }

    // ------------------------------------------------------------ connection
    @SuppressLint("MissingPermission")
    private fun connect(d: BluetoothDevice) {
        if (!running) return
        _phase.value = Phase.CONNECTING
        gatt = d.connectGatt(ctx, false, gattCb, BluetoothDevice.TRANSPORT_LE)
    }

    @SuppressLint("MissingPermission")
    private fun closeGatt() {
        try { gatt?.close() } catch (_: Exception) {}
        gatt = null
        _reading.value = null
    }

    private val gattCb = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                g.discoverServices()
            } else {
                main.post {
                    if (gatt === g) closeGatt() else try { g.close() } catch (_: Exception) {}
                    _phase.value = Phase.SEARCHING
                    retry(2000)
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val chr = g.getService(SVC)?.getCharacteristic(DATA)
            if (chr == null) { g.disconnect(); return }
            g.setCharacteristicNotification(chr, true)
            val cccd = chr.getDescriptor(CCCD) ?: run { g.disconnect(); return }
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            } else {
                @Suppress("DEPRECATION")
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
            main.post { _phase.value = Phase.CONNECTED }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            parse(value)?.let { _reading.value = it }
        }

        @Deprecated("Android 12 and older")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 33) parse(c.value ?: return)?.let { _reading.value = it }
        }
    }

    companion object {
        private const val TAG = "TrailerBle"
        // Must match trailer-level/firmware/src/main.cpp and web/trailer-level.html.
        val SVC: UUID = UUID.fromString("8d5c0101-6b0e-4e4f-9c6a-2f1c7a4e0001")
        val DATA: UUID = UUID.fromString("8d5c0102-6b0e-4e4f-9c6a-2f1c7a4e0001")
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        fun permissions(): List<String> =
            if (Build.VERSION.SDK_INT >= 31) listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            else listOf(Manifest.permission.ACCESS_FINE_LOCATION)

        /** 9 bytes LE: int16 pitch*100, int16 roll*100, flags, uint16 track, uint16 hitch. */
        fun parse(b: ByteArray, now: Long = System.currentTimeMillis()): TrailerReading? {
            if (b.size < 9) return null
            val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            val p = bb.getShort(0) / 100.0
            val r = bb.getShort(2) / 100.0
            val f = b[4].toInt() and 0xFF
            return TrailerReading(
                sensorOk = f and 1 != 0, zeroed = f and 2 != 0, frontLearned = f and 4 != 0, calibrating = f and 8 != 0,
                pitch = p, roll = r,
                trackMm = bb.getShort(5).toInt() and 0xFFFF, hitchMm = bb.getShort(7).toInt() and 0xFFFF, atMs = now,
            )
        }
    }
}
