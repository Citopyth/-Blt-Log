package com.citopyth.btguard.bt

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.citopyth.btguard.core.MacUtil

data class DeviceKind(val label: String, val input: Boolean)

/**
 * Thin, permission-safe wrappers around the Bluetooth APIs. Every call that
 * needs a runtime permission checks it first and swallows SecurityException,
 * so a revoked permission degrades a feature instead of crashing the app.
 */
@SuppressLint("MissingPermission")
object Bt {
    private const val UUID_HID_CLASSIC = "00001124-0000-1000-8000-00805f9b34fb"
    private const val UUID_HID_GATT = "00001812-0000-1000-8000-00805f9b34fb"

    fun adapter(ctx: Context): BluetoothAdapter? =
        ctx.getSystemService(BluetoothManager::class.java)?.adapter

    fun has(ctx: Context, permission: String): Boolean =
        ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun canConnect(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || has(ctx, Manifest.permission.BLUETOOTH_CONNECT)

    fun canScan(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) has(ctx, Manifest.permission.BLUETOOTH_SCAN)
        else has(ctx, Manifest.permission.ACCESS_FINE_LOCATION)

    fun canAdvertise(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || has(ctx, Manifest.permission.BLUETOOTH_ADVERTISE)

    fun canNotify(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || has(ctx, Manifest.permission.POST_NOTIFICATIONS)

    /** Permissions to request at runtime on this Android version. */
    fun runtimePermissions(): Array<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_CONNECT)
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
        } else {
            // Android 8–11 scans need location; FINE is only granted together with COARSE.
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    fun missingPermissions(ctx: Context): List<String> = runtimePermissions().filterNot { has(ctx, it) }

    fun isEnabled(ctx: Context): Boolean = runCatching { adapter(ctx)?.isEnabled == true }.getOrDefault(false)

    /** null if unknown (permission missing). */
    fun isDiscoverable(ctx: Context): Boolean? {
        if (!canScan(ctx)) return null
        return runCatching { adapter(ctx)?.scanMode == BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE }.getOrNull()
    }

    fun address(device: BluetoothDevice): String = MacUtil.normalize(device.address)

    fun safeName(ctx: Context, device: BluetoothDevice): String =
        if (!canConnect(ctx)) "" else runCatching { device.name }.getOrNull().orEmpty()

    fun adapterName(ctx: Context): String? =
        if (!canConnect(ctx)) null else runCatching { adapter(ctx)?.name }.getOrNull()

    fun setAdapterName(ctx: Context, name: String): Boolean =
        canConnect(ctx) && runCatching { adapter(ctx)?.setName(name) == true }.getOrDefault(false)

    fun bondedDevices(ctx: Context): List<BluetoothDevice> =
        if (!canConnect(ctx)) emptyList() else runCatching { adapter(ctx)?.bondedDevices?.toList() }.getOrNull().orEmpty()

    fun isBonded(ctx: Context, address: String): Boolean =
        bondedDevices(ctx).any { address(it) == MacUtil.normalize(address) }

    fun remoteDevice(ctx: Context, address: String): BluetoothDevice? =
        runCatching { adapter(ctx)?.getRemoteDevice(MacUtil.normalize(address)) }.getOrNull()

    /** Device type from its Bluetooth class and advertised services. */
    fun describe(ctx: Context, device: BluetoothDevice): DeviceKind {
        if (!canConnect(ctx)) return DeviceKind("Typ unbekannt", false)
        val uuids = runCatching { device.uuids?.map { it.uuid.toString().lowercase() } }.getOrNull().orEmpty()
        val hidService = UUID_HID_CLASSIC in uuids || UUID_HID_GATT in uuids
        val cls = runCatching { device.bluetoothClass }.getOrNull()
        val major = cls?.majorDeviceClass ?: BluetoothClass.Device.Major.UNCATEGORIZED
        if (major == BluetoothClass.Device.Major.PERIPHERAL || hidService) {
            val label = when (cls?.deviceClass?.and(0x7C0)) {
                0x540 -> "Tastatur"
                0x580 -> "Maus"
                0x5C0 -> "Tastatur mit Maus"
                else -> "Eingabegerät (Tastatur, Maus, Controller)"
            }
            return DeviceKind(label, true)
        }
        val label = when (major) {
            BluetoothClass.Device.Major.AUDIO_VIDEO -> "Audio (Lautsprecher, Kopfhörer, Auto)"
            BluetoothClass.Device.Major.PHONE -> "Handy"
            BluetoothClass.Device.Major.COMPUTER -> "Computer oder Tablet"
            BluetoothClass.Device.Major.WEARABLE -> "Wearable (Uhr, Armband)"
            BluetoothClass.Device.Major.HEALTH -> "Gesundheitsgerät"
            BluetoothClass.Device.Major.IMAGING -> "Drucker oder Kamera"
            BluetoothClass.Device.Major.NETWORKING -> "Netzwerkgerät"
            BluetoothClass.Device.Major.TOY -> "Spielzeug"
            else -> "Typ unbekannt"
        }
        return DeviceKind(label, false)
    }

    /**
     * Currently connected devices via the public profile proxies (audio,
     * headset, LE). Async; [onResult] gets the union of all answered profiles.
     */
    fun queryConnected(ctx: Context, onResult: (Set<String>) -> Unit) {
        val adapter = adapter(ctx)
        if (adapter == null || !canConnect(ctx)) return onResult(emptySet())
        val manager = ctx.getSystemService(BluetoothManager::class.java)
        val found = HashSet<String>()
        runCatching { manager?.getConnectedDevices(BluetoothProfile.GATT)?.forEach { found += address(it) } }
        val profiles = listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET)
        var pending = profiles.size
        fun done() {
            pending--
            if (pending == 0) onResult(found)
        }
        for (profile in profiles) {
            val ok = runCatching {
                adapter.getProfileProxy(ctx, object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(p: Int, proxy: BluetoothProfile) {
                        runCatching { proxy.connectedDevices.forEach { synchronized(found) { found += address(it) } } }
                        runCatching { adapter.closeProfileProxy(p, proxy) }
                        done()
                    }

                    override fun onServiceDisconnected(p: Int) = Unit
                }, profile)
            }.getOrDefault(false)
            if (!ok) done()
        }
    }

    /** Opens the first intent that resolves; false if none did. */
    fun startFirst(ctx: Context, vararg intents: Intent): Boolean = intents.any { intent ->
        runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    fun openBluetoothSettings(ctx: Context): Boolean = startFirst(
        ctx,
        Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS),
        Intent(android.provider.Settings.ACTION_SETTINGS),
    )
}
