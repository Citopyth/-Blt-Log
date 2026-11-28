package com.citopyth.btguard.guard

import android.app.KeyguardManager
import android.bluetooth.BluetoothDevice
import android.content.Context
import com.citopyth.btguard.bt.Bt
import com.citopyth.btguard.core.AlertLevel
import com.citopyth.btguard.core.ConnectionFacts
import com.citopyth.btguard.core.EventKind
import com.citopyth.btguard.core.GuardRules
import com.citopyth.btguard.core.MacUtil
import com.citopyth.btguard.core.Trust
import com.citopyth.btguard.data.DeviceStore
import com.citopyth.btguard.data.Prefs

/**
 * Reacts to Bluetooth events. Receivers and the service only translate system
 * broadcasts into these calls; all decisions live in [GuardRules].
 */
object Guard {

    fun onAclConnected(ctx: Context, device: BluetoothDevice) {
        val address = Bt.address(device)
        val name = Bt.safeName(ctx, device)
        val kind = Bt.describe(ctx, device)
        val bonded = Bt.isBonded(ctx, address)
        val (before, record) = DeviceStore.recordConnect(ctx, address, name, kind.label, kind.input)

        val similarTrusted = DeviceStore.state.value.devices.values.firstOrNull {
            it.trust == Trust.TRUSTED && MacUtil.likelySameDevice(it.address, address)
        }?.label
        val facts = ConnectionFacts(
            trust = record.trust,
            input = record.input,
            bonded = bonded,
            known = before != null,
            recentConnects = DeviceStore.recentConnects(ctx, address, GuardRules.BURST_WINDOW_MS) + 1,
            phoneLocked = isLocked(ctx),
            similarTrusted = similarTrusted,
        )
        val verdict = GuardRules.assess(facts)
        val note = verdict.reasons.joinToString(" · ")
        val eventKind = if (record.trust == Trust.BLOCKED) EventKind.BLOCKED_CONNECTED else EventKind.CONNECTED
        DeviceStore.logEvent(ctx, address, record.label, eventKind, note, verdict.suspicious)

        if (record.vendor == null) DeviceStore.setVendor(ctx, address, com.citopyth.btguard.bt.Vendors.describe(ctx, address))

        val title = when {
            record.trust == Trust.BLOCKED -> "🚨 Erwischt: ${record.label} ist zurück!"
            record.input && record.trust != Trust.TRUSTED -> "⌨️ ALARM: Fremdes Eingabegerät verbunden!"
            !facts.known && !bonded -> "👀 Unbekanntes Gerät verbunden"
            else -> "🔗 ${record.label} verbunden"
        }
        val text = buildString {
            append("${record.label} (${address}, ${kind.label}) hat sich mit deinem Handy verbunden.")
            if (note.isNotEmpty()) append("\n$note")
            if (record.input && record.trust != Trust.TRUSTED) {
                append("\nKennst du es nicht: sofort Bluetooth ausschalten und das Gerät entkoppeln.")
            }
        }
        // INFO (known or bonded, not yet trusted) stays in the log only: a notification on every
        // headphone reconnect would bury the alarms that matter.
        if (verdict.level >= AlertLevel.WARN) Alarm.alert(ctx, verdict.level, title, text, address)
    }

    fun onAclDisconnected(ctx: Context, device: BluetoothDevice) {
        val address = Bt.address(device)
        val duration = DeviceStore.recordDisconnect(ctx, address)
        val record = DeviceStore.device(ctx, address)
        val label = record?.label ?: Bt.safeName(ctx, device).ifBlank { address }
        val note = duration?.let { GuardRules.shortContactNote(it) ?: "nach ${com.citopyth.btguard.core.formatDuration(it)} getrennt" }.orEmpty()
        DeviceStore.logEvent(ctx, address, label, EventKind.DISCONNECTED, note, durationMs = duration)
    }

    fun onBondStateChanged(ctx: Context, device: BluetoothDevice, state: Int, previous: Int) {
        val address = Bt.address(device)
        val name = Bt.safeName(ctx, device).ifBlank { address }
        when {
            state == BluetoothDevice.BOND_BONDING ->
                DeviceStore.logEvent(ctx, address, name, EventKind.PAIRING_ATTEMPT, "Ein Gerät wird gerade gekoppelt")
            state == BluetoothDevice.BOND_BONDED -> onNewBond(ctx, device, address, name, whileAway = false)
            state == BluetoothDevice.BOND_NONE && previous == BluetoothDevice.BOND_BONDING -> {
                DeviceStore.logEvent(ctx, address, name, EventKind.PAIRING_FAILED, "Kopplungsversuch ohne Erfolg", suspicious = true)
                Alarm.alert(
                    ctx, AlertLevel.INFO, "Kopplungsversuch abgebrochen",
                    "$name ($address) wollte sich koppeln, die Kopplung kam aber nicht zustande. " +
                        "Hast du sie selbst abgebrochen, ist alles in Ordnung.",
                    address, tag = "bond",
                )
            }
            state == BluetoothDevice.BOND_NONE && previous == BluetoothDevice.BOND_BONDED ->
                DeviceStore.logEvent(ctx, address, name, EventKind.UNPAIRED)
        }
        // Keep the baseline current so checkBonds() does not report it again.
        DeviceStore.syncBonds(ctx, Bt.bondedDevices(ctx).map(Bt::address).toSet())
    }

    /** Someone asked to pair (the system dialog is showing). Logged only; Android handles the dialog. */
    fun onPairingRequest(ctx: Context, device: BluetoothDevice, variant: Int) {
        val address = Bt.address(device)
        val name = Bt.safeName(ctx, device).ifBlank { address }
        val trust = DeviceStore.device(ctx, address)?.trust
        val method = when (variant) {
            BluetoothDevice.PAIRING_VARIANT_PIN -> "PIN"
            BluetoothDevice.PAIRING_VARIANT_PASSKEY_CONFIRMATION -> "Zahlenvergleich"
            else -> "Variante $variant"
        }
        DeviceStore.logEvent(ctx, address, name, EventKind.PAIRING_REQUEST, "Methode: $method", suspicious = trust != Trust.TRUSTED)
        if (trust == Trust.BLOCKED) {
            Alarm.alert(
                ctx, AlertLevel.SIREN, "🚨 Blockiertes Gerät will sich koppeln",
                "$name ($address) fragt eine Kopplung an. Im Dialog auf „Abbrechen“ tippen!",
                address, tag = "bond",
            )
        }
    }

    /**
     * Pairings that happened while the watcher was not running (no BOND
     * broadcast reaches a dead app): compare against the stored baseline.
     */
    fun checkBonds(ctx: Context) {
        val bonded = Bt.bondedDevices(ctx)
        if (bonded.isEmpty() && !Bt.canConnect(ctx)) return
        val (added, removed) = DeviceStore.syncBonds(ctx, bonded.map(Bt::address).toSet())
        bonded.filter { Bt.address(it) in added }.forEach {
            onNewBond(ctx, it, Bt.address(it), Bt.safeName(ctx, it).ifBlank { Bt.address(it) }, whileAway = true)
        }
        removed.forEach { address ->
            DeviceStore.logEvent(ctx, address, DeviceStore.device(ctx, address)?.label ?: address, EventKind.UNPAIRED)
        }
    }

    private fun onNewBond(ctx: Context, device: BluetoothDevice, address: String, name: String, whileAway: Boolean) {
        val kind = Bt.describe(ctx, device)
        DeviceStore.ensureDevice(ctx, address, name, kind.label, kind.input)
        val record = DeviceStore.device(ctx, address)
        val trust = record?.trust ?: Trust.UNKNOWN
        val note = buildString {
            append(if (whileAway) "Neue Kopplung, entdeckt beim Start des Wächters" else "Neue Kopplung. Warst du das?")
            if (kind.input) append(" · Eingabegerät: kann dein Handy steuern")
        }
        DeviceStore.logEvent(ctx, address, name, EventKind.PAIRED, note, suspicious = trust != Trust.TRUSTED)
        if (trust == Trust.TRUSTED) return
        val level = if (trust == Trust.BLOCKED || kind.input) AlertLevel.SIREN else AlertLevel.WARN
        Alarm.alert(
            ctx, level,
            if (kind.input) "⌨️ Neues Eingabegerät gekoppelt!" else "🔗 Neue Kopplung: $name",
            "$name ($address, ${kind.label}) ist jetzt mit deinem Handy gekoppelt. Warst du das? " +
                "Wenn nicht: Blockieren und in den Bluetooth-Einstellungen entkoppeln.",
            address, tag = "bond",
        )
    }

    /** Fresh install: remember already bonded devices so they don't all trigger alarms. */
    fun importBondedOnce(ctx: Context) {
        if (Prefs.bondedImported(ctx) || !Bt.canConnect(ctx)) return
        val bonded = Bt.bondedDevices(ctx)
        bonded.forEach {
            val kind = Bt.describe(ctx, it)
            DeviceStore.ensureDevice(ctx, Bt.address(it), Bt.safeName(ctx, it), kind.label, kind.input)
        }
        DeviceStore.syncBonds(ctx, bonded.map(Bt::address).toSet())
        Prefs.setBondedImported(ctx)
    }

    fun isLocked(ctx: Context): Boolean =
        ctx.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
}
