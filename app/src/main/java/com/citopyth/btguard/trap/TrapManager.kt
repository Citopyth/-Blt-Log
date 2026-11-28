package com.citopyth.btguard.trap

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.Context
import com.citopyth.btguard.bt.Bt
import com.citopyth.btguard.bt.Vendors
import com.citopyth.btguard.core.AlertLevel
import com.citopyth.btguard.core.EventKind
import com.citopyth.btguard.core.Trust
import com.citopyth.btguard.core.formatDuration
import com.citopyth.btguard.data.DeviceStore
import com.citopyth.btguard.data.Prefs
import com.citopyth.btguard.guard.Alarm
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class TrapState(
    val running: Boolean = false,
    val gattActive: Boolean = false,
    val rfcommActive: Boolean = false,
    val baitName: String? = null,
    val errors: List<String> = emptyList(),
    val hitsThisRun: Int = 0,
)

/**
 * Runs both traps inside the watcher service, applies/restores the bait name
 * and turns visitors into log entries and alarms.
 *
 * Alarm policy (keeps false alarms low):
 * - RFCOMM visitor or UART bait touched by an untrusted device → siren.
 * - Plain BLE connection by an unknown, unbonded device → warning.
 * - Trusted or bonded devices → logged only (Android routes all LE links
 *   through every GATT server, e.g. your own smartwatch).
 */
// Holds only the application context (set in start()), which lives as long as the process.
@SuppressLint("StaticFieldLeak")
object TrapManager : TrapListener {
    private val _state = MutableStateFlow(TrapState())
    val state: StateFlow<TrapState> = _state.asStateFlow()

    private lateinit var appContext: Context
    private var gatt: GattTrap? = null
    private var rfcomm: RfcommTrap? = null

    @Synchronized
    fun start(ctx: Context) {
        appContext = ctx.applicationContext
        if (_state.value.running) return
        val errors = mutableListOf<String>()
        val baitName = applyBaitName(appContext)

        val g = GattTrap(appContext, this)
        val gattError = g.start()
        if (gattError == null) gatt = g else errors += "${GattTrap.COMPONENT}: $gattError"

        val r = RfcommTrap(appContext, this)
        val rfcommError = r.start()
        if (rfcommError == null) rfcomm = r else errors += "${RfcommTrap.COMPONENT}: $rfcommError"

        val running = gatt != null || rfcomm != null
        _state.value = TrapState(running, gatt != null, rfcomm != null, baitName, errors)
        if (running) {
            DeviceStore.logEvent(appContext, "", "Falle", EventKind.WATCH, "Falle scharf geschaltet" + (baitName?.let { " als „$it“" } ?: ""))
        } else {
            restoreName(appContext)
        }
    }

    @Synchronized
    fun stop(ctx: Context) {
        val c = ctx.applicationContext
        val wasRunning = _state.value.running
        gatt?.stop()
        rfcomm?.stop()
        gatt = null
        rfcomm = null
        restoreName(c)
        _state.value = TrapState()
        if (wasRunning) DeviceStore.logEvent(c, "", "Falle", EventKind.WATCH, "Falle entschärft")
    }

    /** After Bluetooth was switched off and on again the sockets are dead: rebuild them. */
    fun restartIfEnabled(ctx: Context) {
        if (!Prefs.trapEnabled(ctx)) return
        stop(ctx)
        start(ctx)
    }

    // ── Bait name ──────────────────────────────────────────────────────────

    private fun applyBaitName(ctx: Context): String? {
        if (!Prefs.renameForTrap(ctx)) return null
        val bait = Prefs.baitName(ctx).trim().take(MAX_NAME)
        if (bait.isEmpty()) return null
        val current = Bt.adapterName(ctx) ?: return null
        // Remember the real name only once, so a crash with the bait applied can't overwrite it.
        if (Prefs.originalName(ctx) == null && current != bait) Prefs.setOriginalName(ctx, current)
        return if (current == bait || Bt.setAdapterName(ctx, bait)) bait else null
    }

    /** Also called at boot: restores the real name if the app died while the trap was armed. */
    fun restoreName(ctx: Context) {
        val original = Prefs.originalName(ctx) ?: return
        if (Bt.adapterName(ctx) == original || Bt.setAdapterName(ctx, original)) Prefs.setOriginalName(ctx, null)
    }

    // ── Visitors ───────────────────────────────────────────────────────────

    private fun trustOf(address: String): Trust? = DeviceStore.device(appContext, address)?.trust

    private fun isFriendly(address: String): Boolean =
        trustOf(address) == Trust.TRUSTED || Bt.isBonded(appContext, address)

    private fun countHit(device: BluetoothDevice): Pair<String, String> {
        val address = Bt.address(device)
        val name = Bt.safeName(appContext, device)
        DeviceStore.recordTrapHit(appContext, address, name)
        if (DeviceStore.device(appContext, address)?.vendor == null) {
            DeviceStore.setVendor(appContext, address, Vendors.describe(appContext, address))
        }
        _state.value = _state.value.copy(hitsThisRun = _state.value.hitsThisRun + 1)
        return address to name.ifBlank { address }
    }

    override fun onGattConnected(device: BluetoothDevice) {
        val address = Bt.address(device)
        if (isFriendly(address)) return
        val (_, label) = countHit(device)
        val blocked = trustOf(address) == Trust.BLOCKED
        DeviceStore.logEvent(appContext, address, label, EventKind.TRAP_CONNECT, "Verbindung zum BLE-Köder", suspicious = true)
        Alarm.alert(
            appContext,
            if (blocked) AlertLevel.SIREN else AlertLevel.WARN,
            "🪤 Jemand testet deinen Köder",
            "$label ($address) hat sich mit dem BLE-Köder verbunden. Ein normales Gerät tut das nicht von selbst.",
            address, tag = "trap",
        )
    }

    override fun onGattBaitTouched(device: BluetoothDevice, what: String) {
        val address = Bt.address(device)
        if (trustOf(address) == Trust.TRUSTED) return
        val label = DeviceStore.device(appContext, address)?.label ?: Bt.safeName(appContext, device).ifBlank { address }
        DeviceStore.logEvent(appContext, address, label, EventKind.TRAP_PROBE, what, suspicious = true)
        Alarm.alert(
            appContext, AlertLevel.SIREN, "🚨 Erwischt! Jemand ist in die Falle getappt",
            "$label ($address) $what. Das ist gezieltes Ausforschen — merke dir, wo du gerade bist.",
            address, tag = "trap",
        )
    }

    override fun onGattSessionEnded(device: BluetoothDevice, session: GattSession) {
        val address = Bt.address(device)
        if (!session.baitTouched && isFriendly(address)) return
        if (session.reads + session.writes + session.subscriptions == 0 && !session.baitTouched) return
        val label = DeviceStore.device(appContext, address)?.label ?: address
        val note = buildString {
            append("${session.reads}× gelesen, ${session.writes}× geschrieben, ${session.subscriptions}× abonniert")
            append(", Dauer ${formatDuration(session.durationMs)}")
            if (session.payloads.isNotEmpty()) append("\nGesendet: ${session.payloads.joinToString(" | ")}")
        }
        DeviceStore.logEvent(
            appContext, address, label,
            if (session.writes > 0) EventKind.TRAP_WRITE else EventKind.TRAP_PROBE,
            note, suspicious = session.baitTouched, durationMs = session.durationMs,
        )
    }

    override fun onRfcommHit(device: BluetoothDevice, received: ByteArray) {
        val (address, label) = countHit(device)
        if (trustOf(address) == Trust.TRUSTED) {
            DeviceStore.logEvent(appContext, address, label, EventKind.TRAP_RFCOMM, "Vertrautes Gerät · ${preview(received)}")
            return
        }
        DeviceStore.logEvent(
            appContext, address, label, EventKind.TRAP_RFCOMM,
            "Serieller Port geöffnet · empfangen: ${preview(received)}", suspicious = true,
        )
        Alarm.alert(
            appContext, AlertLevel.SIREN, "🚨 Erwischt! Zugriff auf den Classic-Köder",
            "$label ($address) hat den seriellen Port der Falle geöffnet. Empfangen: ${preview(received)}",
            address, tag = "trap",
        )
    }

    override fun onTrapError(component: String, message: String) {
        val s = _state.value
        _state.value = s.copy(
            errors = (s.errors + "$component: $message").takeLast(5),
            gattActive = if (component == GattTrap.COMPONENT) gatt?.isAdvertising == true else s.gattActive,
            rfcommActive = if (component == RfcommTrap.COMPONENT) rfcomm?.isRunning == true else s.rfcommActive,
        )
    }

    private const val MAX_NAME = 26
}
