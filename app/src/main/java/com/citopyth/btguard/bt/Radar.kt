package com.citopyth.btguard.bt

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.content.ContextCompat
import com.citopyth.btguard.core.RssiMath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

data class Sighting(
    val address: String,
    val name: String,
    val rssi: Int,
    val smoothed: Double,
    val lastSeen: Long,
    val viaLe: Boolean,
)

/**
 * Finds nearby devices: BLE scan plus repeated Classic discovery. Runs only
 * while the radar screen is visible (scanning costs battery and, on some
 * phones, disturbs audio connections).
 */
@SuppressLint("MissingPermission")
class Radar(private val ctx: Context) {
    private val sightings = ConcurrentHashMap<String, Sighting>()
    private val _list = MutableStateFlow<List<Sighting>>(emptyList())
    val list: StateFlow<List<Sighting>> = _list.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    @Volatile private var running = false
    private var receiverRegistered = false

    private val leCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            report(result.device, result.scanRecord?.deviceName, result.rssi, viaLe = true)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach { onScanResult(0, it) }
        }

        override fun onScanFailed(errorCode: Int) {
            _error.value = "BLE-Scan fehlgeschlagen (Code $errorCode)"
        }
    }

    private val classicReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            when (intent.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device = intent.bluetoothDevice() ?: return
                    val rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt()
                    if (rssi != Short.MIN_VALUE.toInt()) report(device, null, rssi, viaLe = false)
                }
                // Discovery stops after ~12 s; keep it going while the radar is open.
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED ->
                    if (running) runCatching { Bt.adapter(ctx)?.startDiscovery() }
            }
        }
    }

    fun start() {
        if (running) return
        _error.value = null
        if (!Bt.canScan(ctx)) {
            _error.value = "Scan-Berechtigung fehlt"
            return
        }
        val adapter = Bt.adapter(ctx)
        if (adapter == null || !Bt.isEnabled(ctx)) {
            _error.value = "Bluetooth ist ausgeschaltet"
            return
        }
        running = true
        runCatching {
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            adapter.bluetoothLeScanner?.startScan(null, settings, leCallback)
        }.onFailure { _error.value = "BLE-Scan nicht möglich" }
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }
        // System broadcasts reach NOT_EXPORTED receivers; other apps cannot inject fake results.
        ContextCompat.registerReceiver(ctx, classicReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
        runCatching { adapter.startDiscovery() }
    }

    fun stop() {
        if (!running) return
        running = false
        val adapter = Bt.adapter(ctx)
        runCatching { adapter?.bluetoothLeScanner?.stopScan(leCallback) }
        runCatching { adapter?.cancelDiscovery() }
        if (receiverRegistered) {
            runCatching { ctx.unregisterReceiver(classicReceiver) }
            receiverRegistered = false
        }
    }

    private fun report(device: BluetoothDevice, advertisedName: String?, rssi: Int, viaLe: Boolean) {
        val address = Bt.address(device)
        val now = System.currentTimeMillis()
        val old = sightings[address]
        val name = advertisedName?.takeIf { it.isNotBlank() } ?: Bt.safeName(ctx, device).ifBlank { old?.name.orEmpty() }
        sightings[address] = Sighting(address, name, rssi, RssiMath.smooth(old?.smoothed, rssi), now, viaLe)
        // Forget devices not heard for 30 s; strongest first.
        sightings.values.removeIf { now - it.lastSeen > STALE_MS }
        _list.value = sightings.values.sortedByDescending { it.smoothed }
    }

    private companion object {
        const val STALE_MS = 30_000L
    }
}

/** Version-safe access to the device extra of Bluetooth broadcasts. */
fun Intent.bluetoothDevice(): BluetoothDevice? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
    } else {
        @Suppress("DEPRECATION")
        getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
    }
