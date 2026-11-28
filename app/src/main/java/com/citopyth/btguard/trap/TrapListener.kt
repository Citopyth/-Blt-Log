package com.citopyth.btguard.trap

import android.bluetooth.BluetoothDevice

/** What one visitor did in the BLE trap between connect and disconnect. */
data class GattSession(
    val address: String,
    val start: Long,
    val reads: Int,
    val writes: Int,
    val subscriptions: Int,
    /** Hex/text previews of written payloads, oldest first, capped. */
    val payloads: List<String>,
    val baitTouched: Boolean,
    val durationMs: Long,
)

interface TrapListener {
    fun onGattConnected(device: BluetoothDevice)

    /** First interaction with a bait service in a session: strong evidence of probing. */
    fun onGattBaitTouched(device: BluetoothDevice, what: String)

    fun onGattSessionEnded(device: BluetoothDevice, session: GattSession)

    fun onRfcommHit(device: BluetoothDevice, received: ByteArray)

    fun onTrapError(component: String, message: String)
}

/** Readable preview of captured bytes: text if printable, otherwise hex. */
fun preview(bytes: ByteArray, max: Int = 48): String {
    if (bytes.isEmpty()) return "(keine Daten)"
    val shown = bytes.take(max).toByteArray()
    val printable = shown.all { it in 0x20..0x7E || it == 0x0A.toByte() || it == 0x0D.toByte() }
    val body = if (printable) "„" + String(shown, Charsets.US_ASCII).replace("\n", "⏎").replace("\r", "") + "\""
    else shown.joinToString(" ") { "%02X".format(it) }
    return if (bytes.size > max) "$body … (${bytes.size} Bytes)" else body
}
