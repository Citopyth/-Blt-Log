package com.citopyth.btguard.guard

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.nfc.NfcAdapter
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.citopyth.btguard.bt.Bt
import com.citopyth.btguard.core.StoreState
import com.citopyth.btguard.core.Trust
import com.citopyth.btguard.data.DeviceStore
import com.citopyth.btguard.data.Prefs
import com.citopyth.btguard.service.WatchService
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class Check(
    val title: String,
    val ok: Boolean,
    val detail: String,
    val fixLabel: String? = null,
    val fix: ((Context) -> Unit)? = null,
)

/** Hardening checklist for the "Schutz" screen. */
object Defense {

    fun run(ctx: Context, state: StoreState): List<Check> = buildList {
        val missing = Bt.missingPermissions(ctx)
        add(
            Check(
                "Berechtigungen",
                missing.isEmpty(),
                if (missing.isEmpty()) "Alle Berechtigungen erteilt, die Überwachung ist aktiv."
                else "Es fehlen ${missing.size} Berechtigungen. Ohne sie sieht die App keine Verbindungen.",
                if (missing.isEmpty()) null else "App-Einstellungen",
                ::openAppSettings,
            ),
        )

        val enabled = Bt.isEnabled(ctx)
        add(
            Check(
                "Bluetooth",
                !enabled || Prefs.watchEnabled(ctx),
                if (enabled) "Bluetooth ist an. Aus ist am sichersten, wenn du es gerade nicht brauchst."
                else "Bluetooth ist aus. Niemand kann sich verbinden.",
                if (enabled) "Bluetooth-Einstellungen" else null,
            ) { Bt.openBluetoothSettings(it) },
        )

        when (Bt.isDiscoverable(ctx)) {
            true -> add(
                Check(
                    "Sichtbarkeit", false,
                    "Dein Handy ist gerade für alle sichtbar. Das passiert, solange die Bluetooth-Einstellungen " +
                        "offen sind oder die Falle es angefordert hat.",
                ),
            )
            false -> add(Check("Sichtbarkeit", true, "Dein Handy ist für fremde Geräte nicht sichtbar."))
            null -> add(Check("Sichtbarkeit", false, "Unbekannt (Scan-Berechtigung fehlt)."))
        }

        val bonded = Bt.bondedDevices(ctx).map(Bt::address).toSet()
        val bondedRecords = state.devices.values.filter { it.address in bonded }
        val blockedBonded = bondedRecords.filter { it.trust == Trust.BLOCKED }
        val untrusted = bondedRecords.filter { it.trust == Trust.UNKNOWN }
        add(
            when {
                blockedBonded.isNotEmpty() -> Check(
                    "Gekoppelte Geräte", false,
                    "${blockedBonded.size} blockierte Geräte sind noch gekoppelt: " +
                        blockedBonded.joinToString { it.label } + ". Unbedingt entkoppeln!",
                    "Entkoppeln",
                ) { Bt.openBluetoothSettings(it) }
                untrusted.isNotEmpty() -> Check(
                    "Gekoppelte Geräte", false,
                    "${untrusted.size} gekoppelte Geräte sind nicht als vertraut markiert: " +
                        untrusted.joinToString { it.label } + ". Kennst du alle?",
                    "Alle als vertraut markieren",
                ) { c -> untrusted.forEach { DeviceStore.setTrust(c, it.address, Trust.TRUSTED) } }
                else -> Check("Gekoppelte Geräte", true, "Alle ${bonded.size} gekoppelten Geräte sind als vertraut markiert.")
            },
        )

        val inputs = bondedRecords.filter { it.input }
        val strangeInputs = inputs.filter { it.trust != Trust.TRUSTED }
        add(
            when {
                strangeInputs.isNotEmpty() -> Check(
                    "Eingabegeräte (Tastatur, Maus)", false,
                    "Nicht vertraute Eingabegeräte sind gekoppelt: ${strangeInputs.joinToString { it.label }}. " +
                        "Sie könnten dein Handy steuern. Kennst du sie nicht: sofort entkoppeln!",
                    "Entkoppeln",
                ) { Bt.openBluetoothSettings(it) }
                inputs.isNotEmpty() -> Check("Eingabegeräte (Tastatur, Maus)", true, "${inputs.size} gekoppelte Eingabegeräte, alle vertraut.")
                else -> Check("Eingabegeräte (Tastatur, Maus)", true, "Keine Tastatur oder Maus gekoppelt.")
            },
        )

        val watch = Prefs.watchEnabled(ctx)
        add(
            Check(
                "Wächter dauerhaft aktiv",
                watch && WatchService.running,
                when {
                    watch && WatchService.running -> "Läuft im Hintergrund und startet nach einem Neustart automatisch."
                    watch -> "Eingeschaltet, läuft aber gerade nicht. Antippen startet ihn neu."
                    else -> "Aus. Verbindungen werden trotzdem protokolliert, Kopplungsversuche und die Falle aber nur mit Wächter."
                },
                if (watch && WatchService.running) null else "Einschalten",
            ) { c ->
                Prefs.setWatchEnabled(c, true)
                WatchService.refresh(c)
            },
        )

        val unrestricted = ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) == true
        add(
            Check(
                "Überwachung im Hintergrund",
                unrestricted,
                if (unrestricted) "Der Akku-Sparmodus bremst die App nicht; der Wächter kann sich selbst neu starten."
                else "Der Akku-Sparmodus kann den Wächter beenden, und Android verbietet dann den automatischen Neustart. " +
                    "Stelle die App auf „Nicht eingeschränkt“.",
                if (unrestricted) null else "Akku-Optimierung aus",
                ::requestBatteryExemption,
            ),
        )

        val adb = globalInt(ctx, Settings.Global.ADB_ENABLED) == 1
        add(
            Check(
                "USB-Debugging", !adb,
                if (adb) "Ist an. Damit kann ein angeschlossener Computer dein Handy steuern." else "Ist aus.",
                if (adb) "Entwickleroptionen" else null,
                ::openDeveloperSettings,
            ),
        )
        if (globalInt(ctx, "adb_wifi_enabled") == 1) {
            add(
                Check(
                    "Debugging über WLAN", false,
                    "Ist an. Geräte im selben WLAN können sich mit deinem Handy koppeln. Ausschalten!",
                    "Entwickleroptionen", ::openDeveloperSettings,
                ),
            )
        }

        val nfc = runCatching { NfcAdapter.getDefaultAdapter(ctx)?.isEnabled == true }.getOrDefault(false)
        if (nfc) {
            add(
                Check(
                    "NFC", true,
                    "Ist an. Wenn du nicht mit dem Handy bezahlst, kannst du es ausschalten.",
                    "NFC-Einstellungen",
                ) { Bt.startFirst(it, Intent(Settings.ACTION_NFC_SETTINGS), Intent(Settings.ACTION_SETTINGS)) },
            )
        }

        add(patchCheck())
    }

    private fun patchCheck(): Check {
        val patch = runCatching { LocalDate.parse(Build.VERSION.SECURITY_PATCH) }.getOrNull()
            ?: return Check("Sicherheitsupdate", false, "Stand unbekannt.")
        val days = ChronoUnit.DAYS.between(patch, LocalDate.now())
        val ok = days <= 90
        return Check(
            "Sicherheitsupdate", ok,
            if (ok) "Stand $patch. Aktuell genug."
            else "Stand $patch, also $days Tage alt. Updates schließen bekannte Bluetooth-Lücken.",
            if (ok) null else "Nach Updates suchen",
        ) {
            Bt.startFirst(it, Intent("android.settings.SYSTEM_UPDATE_SETTINGS"), Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))
        }
    }

    private fun globalInt(ctx: Context, key: String): Int =
        runCatching { Settings.Global.getInt(ctx.contentResolver, key, 0) }.getOrDefault(0)

    fun openAppSettings(ctx: Context) {
        Bt.startFirst(
            ctx,
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)),
            Intent(Settings.ACTION_SETTINGS),
        )
    }

    private fun openDeveloperSettings(ctx: Context) {
        Bt.startFirst(ctx, Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), Intent(Settings.ACTION_SETTINGS))
    }

    @SuppressLint("BatteryLife")
    fun requestBatteryExemption(ctx: Context) {
        Bt.startFirst(
            ctx,
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", ctx.packageName, null)),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)),
        )
    }
}
