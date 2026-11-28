package com.citopyth.btguard.trap

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.os.ParcelUuid
import com.citopyth.btguard.bt.Bt
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * BLE honeypot: a connectable advertisement backed by a real GATT server.
 *
 * Bait services, chosen because scanners and attack tools look for them:
 * - Nordic UART Service (NUS) — the de-facto serial port of countless IoT
 *   gadgets; tools probe it for debug consoles.
 * - Battery and Device Information — make the bait look like a real gadget.
 *
 * Nothing is ever executed: reads return fixed dummy values, writes are only
 * recorded. Note that Android delivers *every* LE connection of the phone to
 * every GATT server (also e.g. your smartwatch), so a bare connection is a
 * weak signal; touching a bait service is the strong one.
 */
@SuppressLint("MissingPermission")
class GattTrap(private val ctx: Context, private val listener: TrapListener) {

    private class Session(val start: Long) {
        var reads = 0
        var writes = 0
        var subscriptions = 0
        var baitTouched = false
        val payloads = ArrayList<String>()
    }

    private val manager = ctx.getSystemService(BluetoothManager::class.java)
    private var server: BluetoothGattServer? = null
    private val pendingServices = ArrayDeque<BluetoothGattService>()
    private val sessions = ConcurrentHashMap<String, Session>()
    @Volatile private var advertising = false
    private var triedWithoutName = false

    /** Starts the trap; returns an error message or null. Advertising begins once all services are added. */
    fun start(): String? {
        if (server != null) return null
        if (!Bt.canConnect(ctx) || !Bt.canAdvertise(ctx)) return "Berechtigung „Geräte in der Nähe“ fehlt"
        val adapter = Bt.adapter(ctx) ?: return "Kein Bluetooth"
        if (!adapter.isEnabled) return "Bluetooth ist aus"
        if (!adapter.isMultipleAdvertisementSupported || adapter.bluetoothLeAdvertiser == null) {
            return "Dieses Handy kann keine BLE-Köder senden"
        }
        val opened = runCatching { manager?.openGattServer(ctx, callback) }.getOrNull()
            ?: return "GATT-Server konnte nicht geöffnet werden"
        server = opened
        pendingServices.clear()
        pendingServices.addAll(buildServices())
        triedWithoutName = false
        addNextService()
        return null
    }

    fun stop() {
        stopAdvertising()
        runCatching { server?.clearServices() }
        runCatching { server?.close() }
        server = null
        sessions.clear()
    }

    val isAdvertising: Boolean get() = advertising

    private fun addNextService() {
        val next = pendingServices.removeFirstOrNull()
        if (next == null) {
            startAdvertising(includeName = true)
            return
        }
        // addService is asynchronous: the next one may only be added in onServiceAdded.
        val ok = runCatching { server?.addService(next) == true }.getOrDefault(false)
        if (!ok) listener.onTrapError(COMPONENT, "Köder-Dienst konnte nicht angelegt werden")
    }

    private fun startAdvertising(includeName: Boolean) {
        val advertiser = Bt.adapter(ctx)?.bluetoothLeAdvertiser ?: return
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(NUS_SERVICE))
            .build()
        // The name goes into the scan response: the 31-byte advertisement is full with the 128-bit UUID.
        val scanResponse = AdvertiseData.Builder().setIncludeDeviceName(includeName).build()
        runCatching { advertiser.startAdvertising(settings, data, scanResponse, advertiseCallback) }
            .onFailure { listener.onTrapError(COMPONENT, "Köder-Signal konnte nicht starten") }
    }

    private fun stopAdvertising() {
        runCatching { Bt.adapter(ctx)?.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback) }
        advertising = false
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            advertising = true
        }

        override fun onStartFailure(errorCode: Int) {
            advertising = false
            if (errorCode == ADVERTISE_FAILED_DATA_TOO_LARGE && !triedWithoutName) {
                // Bluetooth name too long for the scan response: advertise without it.
                triedWithoutName = true
                startAdvertising(includeName = false)
                return
            }
            if (errorCode == ADVERTISE_FAILED_ALREADY_STARTED) {
                advertising = true
                return
            }
            val reason = when (errorCode) {
                ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> "BLE-Senden wird nicht unterstützt"
                ADVERTISE_FAILED_TOO_MANY_ADVERTISERS -> "Zu viele aktive BLE-Sender (andere Apps)"
                else -> "Köder-Signal fehlgeschlagen (Code $errorCode)"
            }
            listener.onTrapError(COMPONENT, reason)
        }
    }

    private val callback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            if (status != BluetoothGatt.GATT_SUCCESS) listener.onTrapError(COMPONENT, "Köder-Dienst abgelehnt (Status $status)")
            addNextService()
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            val address = Bt.address(device)
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    sessions[address] = Session(System.currentTimeMillis())
                    listener.onGattConnected(device)
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    val s = sessions.remove(address) ?: return
                    listener.onGattSessionEnded(
                        device,
                        GattSession(
                            address, s.start, s.reads, s.writes, s.subscriptions,
                            s.payloads.toList(), s.baitTouched, System.currentTimeMillis() - s.start,
                        ),
                    )
                }
            }
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic,
        ) {
            val value = valueFor(characteristic.uuid)
            respond(device, requestId, offset, value)
            touch(device, "liest ${nameOf(characteristic.uuid)}", isBait(characteristic.uuid)) { it.reads++ }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            if (responseNeeded) runCatching { server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value) }
            val payload = value ?: ByteArray(0)
            touch(device, "schreibt an ${nameOf(characteristic.uuid)}: ${preview(payload)}", isBait(characteristic.uuid)) {
                it.writes++
                if (it.payloads.size < MAX_PAYLOADS) it.payloads += preview(payload)
            }
        }

        override fun onDescriptorReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, descriptor: BluetoothGattDescriptor,
        ) {
            respond(device, requestId, offset, BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE)
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            if (responseNeeded) runCatching { server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value) }
            val owner = descriptor.characteristic?.uuid
            touch(device, "abonniert ${owner?.let(::nameOf) ?: "Benachrichtigungen"}", owner != null && isBait(owner)) {
                it.subscriptions++
            }
        }

        override fun onExecuteWrite(device: BluetoothDevice, requestId: Int, execute: Boolean) {
            runCatching { server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null) }
        }
    }

    private fun respond(device: BluetoothDevice, requestId: Int, offset: Int, value: ByteArray) {
        val (status, slice) = if (offset > value.size) {
            BluetoothGatt.GATT_INVALID_OFFSET to null
        } else {
            BluetoothGatt.GATT_SUCCESS to value.copyOfRange(offset, value.size)
        }
        runCatching { server?.sendResponse(device, requestId, status, offset, slice) }
    }

    /**
     * Cars and watches read Battery/Device Information on their own when they
     * connect (the GATT database is shared by all apps), so only the UART
     * bait counts as "taking the bait".
     */
    private fun isBait(uuid: UUID): Boolean = uuid == NUS_RX || uuid == NUS_TX

    /** Updates the visitor's session; reports the first bait interaction. */
    private inline fun touch(device: BluetoothDevice, what: String, bait: Boolean, update: (Session) -> Unit) {
        val session = sessions.getOrPut(Bt.address(device)) { Session(System.currentTimeMillis()) }
        val first = synchronized(session) {
            update(session)
            val wasTouched = session.baitTouched
            if (bait) session.baitTouched = true
            bait && !wasTouched
        }
        if (first) listener.onGattBaitTouched(device, what)
    }

    private fun buildServices(): List<BluetoothGattService> {
        val nus = BluetoothGattService(NUS_SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
            addCharacteristic(characteristic(NUS_RX, write = true))
            addCharacteristic(characteristic(NUS_TX, read = true, notify = true))
        }
        val battery = BluetoothGattService(BATTERY_SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
            addCharacteristic(characteristic(BATTERY_LEVEL, read = true, notify = true))
        }
        val info = BluetoothGattService(DEVICE_INFO_SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
            addCharacteristic(characteristic(MANUFACTURER, read = true))
            addCharacteristic(characteristic(MODEL, read = true))
            addCharacteristic(characteristic(FIRMWARE, read = true))
        }
        return listOf(nus, battery, info)
    }

    private fun characteristic(
        uuid: UUID,
        read: Boolean = false,
        write: Boolean = false,
        notify: Boolean = false,
    ): BluetoothGattCharacteristic {
        var properties = 0
        var permissions = 0
        if (read) {
            properties = properties or BluetoothGattCharacteristic.PROPERTY_READ
            permissions = permissions or BluetoothGattCharacteristic.PERMISSION_READ
        }
        if (write) {
            properties = properties or BluetoothGattCharacteristic.PROPERTY_WRITE or
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
            permissions = permissions or BluetoothGattCharacteristic.PERMISSION_WRITE
        }
        if (notify) properties = properties or BluetoothGattCharacteristic.PROPERTY_NOTIFY
        return BluetoothGattCharacteristic(uuid, properties, permissions).apply {
            if (notify) {
                addDescriptor(
                    BluetoothGattDescriptor(
                        CCCD,
                        BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE,
                    ),
                )
            }
        }
    }

    private fun valueFor(uuid: UUID): ByteArray = when (uuid) {
        BATTERY_LEVEL -> byteArrayOf(87)
        MANUFACTURER -> "HomeSec".toByteArray()
        MODEL -> "SmartLock S2".toByteArray()
        FIRMWARE -> "2.4.1".toByteArray()
        NUS_TX -> "READY\r\n".toByteArray()
        else -> ByteArray(0)
    }

    private fun nameOf(uuid: UUID): String = when (uuid) {
        NUS_RX -> "UART-Eingang"
        NUS_TX -> "UART-Ausgang"
        BATTERY_LEVEL -> "Akkustand"
        MANUFACTURER -> "Hersteller"
        MODEL -> "Modell"
        FIRMWARE -> "Firmware-Version"
        else -> uuid.toString()
    }

    companion object {
        const val COMPONENT = "BLE-Falle"
        private const val MAX_PAYLOADS = 10

        private fun sig(short: Int): UUID = UUID.fromString(String.format("%08x-0000-1000-8000-00805f9b34fb", short))

        val NUS_SERVICE: UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
        val NUS_RX: UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
        val NUS_TX: UUID = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
        val BATTERY_SERVICE: UUID = sig(0x180F)
        val BATTERY_LEVEL: UUID = sig(0x2A19)
        val DEVICE_INFO_SERVICE: UUID = sig(0x180A)
        val MANUFACTURER: UUID = sig(0x2A29)
        val MODEL: UUID = sig(0x2A24)
        val FIRMWARE: UUID = sig(0x2A26)
        val CCCD: UUID = sig(0x2902)
    }
}
