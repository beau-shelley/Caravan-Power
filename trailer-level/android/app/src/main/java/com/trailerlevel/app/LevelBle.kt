package com.trailerlevel.app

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
import java.util.UUID

/** A level dongle seen nearby. */
data class Dongle(val address: String, val name: String, val rssi: Int, val seenAt: Long)

/**
 * Finds level dongles nearby and keeps a link to one of them.
 *
 * - Runs only while something is showing the level (the phone screen or the
 *   Android Auto screen): [acquire] / [release].
 * - Connects to the dongle used last time if it's in range, otherwise to the
 *   nearest one (strongest signal). [choose] picks a specific one.
 * - Reconnects by itself if the link drops. Bluetooth LE works alongside
 *   Android Auto (wired or wireless).
 */
class LevelBle(private val ctx: Context) {
    enum class Phase { NO_PERMISSION, BLUETOOTH_OFF, SEARCHING, CONNECTING, CONNECTED }

    private val _phase = MutableStateFlow(Phase.SEARCHING)
    val phase: StateFlow<Phase> = _phase
    private val _reading = MutableStateFlow<Reading?>(null)
    val reading: StateFlow<Reading?> = _reading
    private val _nearby = MutableStateFlow<List<Dongle>>(emptyList())
    val nearby: StateFlow<List<Dongle>> = _nearby
    private val _current = MutableStateFlow<String?>(null)  // address of the dongle we're linked/linking to
    val current: StateFlow<String?> = _current
    /** Signal strength of the live link (dBm), for checking range from the driver's seat. */
    private val _linkRssi = MutableStateFlow<Int?>(null)
    val linkRssi: StateFlow<Int?> = _linkRssi
    /** True when the link runs in BLE 5 long-range (Coded) mode. */
    private val _longRange = MutableStateFlow(false)
    val longRange: StateFlow<Boolean> = _longRange
    private var codedAskedAt = 0L

    private val prefs = ctx.getSharedPreferences("level", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val adapter get() = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager?)?.adapter
    private val seen = LinkedHashMap<String, Dongle>()
    private var gatt: BluetoothGatt? = null
    private var cmdChr: BluetoothGattCharacteristic? = null
    private var scanning = false
    private var users = 0
    private var searchSince = 0L
    private var chosen: String? = null  // picked by hand this session

    // ------------------------------------------------------------ public
    fun acquire() {
        if (users++ == 0) begin()
    }

    fun release() {
        if (users > 0 && --users == 0) stopAll()
    }

    /** Call after the permission prompt or turning Bluetooth on. */
    fun restart() {
        if (users == 0) return
        stopAll()
        begin()
    }

    fun hasPermission(): Boolean = permissions().all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** Use this dongle (and remember it). */
    fun choose(address: String) {
        chosen = address
        prefs.edit().putString(KEY_LAST, address).apply()
        if (_current.value != address) {
            closeGatt()
            _phase.value = Phase.SEARCHING
            maybeConnect()
        }
    }

    fun nickname(address: String): String? = prefs.getString("nick_$address", null)?.takeIf { it.isNotBlank() }
    fun setNickname(address: String, name: String) { prefs.edit().putString("nick_$address", name.trim()).apply(); publishNearby() }
    fun displayName(address: String?): String? = address?.let { nickname(it) ?: seen[it]?.name ?: "Level sensor" }

    /** Send a command ("zero", "front", "reset", "dims:1600,3000"). False if not connected. */
    @SuppressLint("MissingPermission")
    fun send(cmd: String): Boolean {
        val g = gatt ?: return false
        val c = cmdChr ?: return false
        val v = cmd.toByteArray()
        return try {
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, v, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                c.value = v
                c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                @Suppress("DEPRECATION")
                g.writeCharacteristic(c)
            }
        } catch (e: Exception) { false }
    }

    // ------------------------------------------------------------ lifecycle
    private fun begin() {
        if (users == 0) return
        if (!hasPermission()) { _phase.value = Phase.NO_PERMISSION; return }
        val a = adapter
        if (a == null || !a.isEnabled) {
            _phase.value = Phase.BLUETOOTH_OFF
            main.postDelayed({ if (users > 0 && !scanning) begin() }, 3000)
            return
        }
        _phase.value = Phase.SEARCHING
        searchSince = System.currentTimeMillis()
        startScan()
        main.post(housekeeping)
    }

    private fun stopAll() {
        main.removeCallbacksAndMessages(null)
        stopScan()
        closeGatt()
        seen.clear()
        publishNearby()
    }

    /** Every second: forget dongles not heard for a while, connect if due, keep the scan alive. */
    private val housekeeping = object : Runnable {
        override fun run() {
            if (users == 0) return
            val now = System.currentTimeMillis()
            seen.values.removeAll { now - it.seenAt > 15_000 && it.address != _current.value }
            publishNearby()
            if (!scanning && hasPermission() && adapter?.isEnabled == true) startScan()
            if (adapter?.isEnabled != true) { closeGatt(); _phase.value = Phase.BLUETOOTH_OFF }
            else if (_phase.value == Phase.BLUETOOTH_OFF) { _phase.value = Phase.SEARCHING; searchSince = now }
            maybeConnect()
            main.postDelayed(this, 1000)
        }
    }

    private fun publishNearby() {
        _nearby.value = seen.values.sortedByDescending { it.rssi }
    }

    /** Which dongle to link to: picked by hand, else last used if in range, else the nearest after 4 s. */
    private fun maybeConnect() {
        if (gatt != null || _phase.value == Phase.NO_PERMISSION || _phase.value == Phase.BLUETOOTH_OFF) return
        val now = System.currentTimeMillis()
        val fresh = seen.values.filter { now - it.seenAt < 6000 }
        val waited = now - searchSince
        val want = chosen?.let { a -> fresh.firstOrNull { it.address == a } }
            ?: prefs.getString(KEY_LAST, null)?.let { a -> fresh.firstOrNull { it.address == a } }
            // Nothing we know is in range: take the nearest (longer wait if one was picked by hand).
            ?: if (waited > (if (chosen != null) 15_000 else 4000)) fresh.maxByOrNull { it.rssi } else null
        if (want != null) connect(want.address)
    }

    // ------------------------------------------------------------ scan
    private val scanCb = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) {
            val name = r.scanRecord?.deviceName ?: "Level sensor"
            val d = Dongle(r.device.address, name, r.rssi, System.currentTimeMillis())
            main.post {
                val isNew = !seen.containsKey(d.address)
                seen[d.address] = d
                if (isNew) publishNearby()
                maybeConnect()
            }
        }
        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "scan failed $errorCode")
            main.post { scanning = false }  // housekeeping retries
        }
    }

    @SuppressLint("MissingPermission")
    private fun startScan() {
        val scanner = adapter?.bluetoothLeScanner ?: return
        val f = ScanFilter.Builder().setServiceUuid(ParcelUuid(SVC)).build()
        val s = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanning = try { scanner.startScan(listOf(f), s, scanCb); true } catch (e: Exception) { false }
    }

    @SuppressLint("MissingPermission")
    private fun stopScan() {
        if (!scanning) return
        scanning = false
        try { adapter?.bluetoothLeScanner?.stopScan(scanCb) } catch (_: Exception) {}
    }

    // ------------------------------------------------------------ connection
    @SuppressLint("MissingPermission")
    private fun connect(address: String) {
        val a = adapter ?: return
        _phase.value = Phase.CONNECTING
        _current.value = address
        _reading.value = null
        val dev = try { a.getRemoteDevice(address) } catch (e: Exception) { return }
        gatt = dev.connectGatt(ctx, false, gattCb, BluetoothDevice.TRANSPORT_LE)
        // Give up on this attempt if it hangs, and look again.
        val g = gatt
        main.postDelayed({ if (gatt === g && _phase.value == Phase.CONNECTING) { closeGatt(); _phase.value = Phase.SEARCHING } }, 10_000)
    }

    @SuppressLint("MissingPermission")
    private fun closeGatt() {
        try { gatt?.disconnect() } catch (_: Exception) {}
        try { gatt?.close() } catch (_: Exception) {}
        gatt = null
        cmdChr = null
        _current.value = null
        _reading.value = null
        _linkRssi.value = null
        _longRange.value = false
    }

    /** Every 2 s while linked: read the signal strength. */
    private val rssiPoll = object : Runnable {
        @SuppressLint("MissingPermission")
        override fun run() {
            val g = gatt ?: return
            if (_phase.value != Phase.CONNECTED) return
            try { g.readRemoteRssi() } catch (_: Exception) {}
            main.postDelayed(this, 2000)
        }
    }

    private val gattCb = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                g.discoverServices()
            } else main.post {
                if (gatt === g) {
                    // Dropped soon after switching to long range: this phone/sensor pair
                    // doesn't get on with it, so stay on the normal radio mode from now on.
                    if (codedAskedAt != 0L && System.currentTimeMillis() - codedAskedAt < 15_000) {
                        _current.value?.let { prefs.edit().putBoolean("no_coded_$it", true).apply() }
                    }
                    codedAskedAt = 0L
                    closeGatt()
                    if (users > 0) { _phase.value = Phase.SEARCHING; searchSince = System.currentTimeMillis() }
                } else try { g.close() } catch (_: Exception) {}
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val svc = g.getService(SVC)
            val data = svc?.getCharacteristic(DATA)
            val cccd = data?.getDescriptor(CCCD)
            if (data == null || cccd == null) { g.disconnect(); return }
            g.setCharacteristicNotification(data, true)
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            } else {
                @Suppress("DEPRECATION")
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
            val cmd = svc.getCharacteristic(CMD)
            main.post { if (gatt === g) cmdChr = cmd }
        }

        /** Notifications are on: the link is ready. */
        @SuppressLint("MissingPermission")
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            main.post {
                if (gatt !== g) return@post
                _phase.value = Phase.CONNECTED
                val addr = _current.value ?: return@post
                prefs.edit().putString(KEY_LAST, addr).apply()
                // Long-range radio mode (BLE 5 Coded, ~4x range) if the phone has it.
                if (Build.VERSION.SDK_INT >= 26 && adapter?.isLeCodedPhySupported == true && !prefs.getBoolean("no_coded_$addr", false)) {
                    codedAskedAt = System.currentTimeMillis()
                    try {
                        g.setPreferredPhy(BluetoothDevice.PHY_LE_CODED_MASK, BluetoothDevice.PHY_LE_CODED_MASK, BluetoothDevice.PHY_OPTION_S8)
                    } catch (_: Exception) {}
                }
                main.removeCallbacks(rssiPoll)
                main.postDelayed(rssiPoll, 1500)
            }
        }

        override fun onPhyUpdate(g: BluetoothGatt, txPhy: Int, rxPhy: Int, status: Int) {
            main.post { if (gatt === g) _longRange.value = status == BluetoothGatt.GATT_SUCCESS && txPhy == BluetoothDevice.PHY_LE_CODED }
        }

        override fun onReadRemoteRssi(g: BluetoothGatt, rssi: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) main.post { if (gatt === g) _linkRssi.value = rssi }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            Reading.parse(value)?.let { r -> main.post { if (gatt === g) _reading.value = r } }
        }

        @Deprecated("Android 12 and older")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT >= 33) return
            @Suppress("DEPRECATION")
            val v = c.value ?: return
            Reading.parse(v)?.let { r -> main.post { if (gatt === g) _reading.value = r } }
        }
    }

    companion object {
        private const val TAG = "LevelBle"
        private const val KEY_LAST = "last_address"
        // Must match trailer-level/firmware/src/main.cpp and web/trailer-level.html.
        val SVC: UUID = UUID.fromString("8d5c0101-6b0e-4e4f-9c6a-2f1c7a4e0001")
        val DATA: UUID = UUID.fromString("8d5c0102-6b0e-4e4f-9c6a-2f1c7a4e0001")
        val CMD: UUID = UUID.fromString("8d5c0103-6b0e-4e4f-9c6a-2f1c7a4e0001")
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        fun permissions(): List<String> =
            if (Build.VERSION.SDK_INT >= 31) listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            else listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
}
