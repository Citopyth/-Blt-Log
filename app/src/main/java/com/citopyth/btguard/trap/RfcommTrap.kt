package com.citopyth.btguard.trap

import android.annotation.SuppressLint
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import com.citopyth.btguard.bt.Bt
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID
import kotlin.concurrent.thread

/**
 * Classic Bluetooth honeypot: an *insecure* RFCOMM listener registered in SDP
 * as a serial port — the service attack tools enumerate first. Insecure means
 * no pairing is needed, so even a drive-by connection is recorded.
 *
 * Each visitor is accepted, the first bytes it sends are captured for a few
 * seconds, then the connection is closed. Nothing received is ever
 * interpreted or executed.
 */
@SuppressLint("MissingPermission")
class RfcommTrap(private val ctx: Context, private val listener: TrapListener) {
    @Volatile private var server: BluetoothServerSocket? = null
    @Volatile private var stopping = false
    private var acceptThread: Thread? = null

    fun start(): String? {
        if (server != null) return null
        if (!Bt.canConnect(ctx)) return "Berechtigung „Geräte in der Nähe“ fehlt"
        val adapter = Bt.adapter(ctx) ?: return "Kein Bluetooth"
        if (!adapter.isEnabled) return "Bluetooth ist aus"
        val socket = try {
            adapter.listenUsingInsecureRfcommWithServiceRecord(SERVICE_NAME, SPP_UUID)
        } catch (e: IOException) {
            return "Classic-Port konnte nicht geöffnet werden"
        } catch (e: SecurityException) {
            return "Berechtigung „Geräte in der Nähe“ fehlt"
        }
        stopping = false
        server = socket
        acceptThread = thread(name = "rfcomm-trap", isDaemon = true) { acceptLoop(socket) }
        return null
    }

    fun stop() {
        stopping = true
        runCatching { server?.close() } // unblocks accept()
        server = null
        acceptThread = null
    }

    val isRunning: Boolean get() = server != null

    private fun acceptLoop(socket: BluetoothServerSocket) {
        while (!stopping) {
            val client = try {
                socket.accept()
            } catch (e: IOException) {
                if (!stopping) {
                    server = null
                    listener.onTrapError(COMPONENT, "Classic-Port wurde geschlossen (Bluetooth aus?)")
                }
                return
            }
            thread(name = "rfcomm-visitor", isDaemon = true) { handle(client) }
        }
    }

    private fun handle(client: BluetoothSocket) {
        val device = client.remoteDevice
        val captured = ByteArrayOutputStream()
        // BluetoothSocket has no read timeout: read on a helper thread and close after the window.
        val reader = thread(isDaemon = true) {
            runCatching {
                val input = client.inputStream
                val buffer = ByteArray(256)
                while (captured.size() < MAX_CAPTURE) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    synchronized(captured) { captured.write(buffer, 0, minOf(n, MAX_CAPTURE - captured.size())) }
                }
            }
        }
        reader.join(CAPTURE_WINDOW_MS)
        runCatching { client.close() }
        val bytes = synchronized(captured) { captured.toByteArray() }
        listener.onRfcommHit(device, bytes)
    }

    companion object {
        const val COMPONENT = "Classic-Falle"
        private const val SERVICE_NAME = "Serial Port"
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")
        private const val MAX_CAPTURE = 1024
        private const val CAPTURE_WINDOW_MS = 5_000L
    }
}
