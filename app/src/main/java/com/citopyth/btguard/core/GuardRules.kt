package com.citopyth.btguard.core

enum class AlertLevel { NONE, INFO, WARN, SIREN }

data class Verdict(val level: AlertLevel, val reasons: List<String>) {
    val suspicious: Boolean get() = level >= AlertLevel.WARN
}

/** Everything known at the moment a device connects. */
data class ConnectionFacts(
    val trust: Trust,
    val input: Boolean,
    val bonded: Boolean,
    /** The device was seen before this connection. */
    val known: Boolean,
    /** Connections of this device within [GuardRules.BURST_WINDOW_MS], including this one. */
    val recentConnects: Int,
    val phoneLocked: Boolean,
    /** Label of a trusted device whose address is almost identical, if any. */
    val similarTrusted: String? = null,
)

/**
 * Decides how loudly to react to a connection. Pure, so every rule is unit tested.
 *
 * - Blocked device, or an untrusted keyboard/mouse (can type on the phone): siren.
 * - Unknown device: warning. Locked phone or repeated attempts raise it to siren.
 * - Trusted device: logged only.
 */
object GuardRules {
    const val BURST_WINDOW_MS = 10 * 60_000L
    const val BURST_THRESHOLD = 3

    /** A connection shorter than this is typically an automatic scan (e.g. Quick Share). */
    const val SHORT_CONTACT_MS = 5_000L

    fun assess(f: ConnectionFacts): Verdict {
        val reasons = mutableListOf<String>()
        if (f.trust == Trust.BLOCKED) {
            reasons += "Blockiertes Gerät"
            if (f.input) reasons += "Eingabegerät: kann dein Handy steuern"
            return Verdict(AlertLevel.SIREN, reasons)
        }
        if (f.trust == Trust.TRUSTED) return Verdict(AlertLevel.NONE, emptyList())

        var level = if (f.known || f.bonded) AlertLevel.INFO else AlertLevel.WARN
        if (!f.known && !f.bonded) reasons += "Unbekanntes Gerät"
        if (f.input) {
            reasons += "Eingabegerät (Tastatur/Maus): kann dein Handy steuern"
            level = AlertLevel.SIREN
        }
        if (f.recentConnects >= BURST_THRESHOLD) {
            reasons += "${f.recentConnects}× in 10 Minuten"
            level = raise(level)
        }
        if (f.phoneLocked && level >= AlertLevel.WARN) {
            reasons += "Handy war gesperrt"
            level = raise(level)
        }
        f.similarTrusted?.let {
            reasons += "Vermutlich zweite Adresse von „$it\""
            if (level > AlertLevel.INFO && !f.input) level = AlertLevel.INFO
        }
        return Verdict(level, reasons)
    }

    fun shortContactNote(durationMs: Long): String? =
        if (durationMs in 0 until SHORT_CONTACT_MS) {
            "Kurzkontakt (${formatDuration(durationMs)}): typisch für automatische Gerätesuche, z. B. Quick Share"
        } else {
            null
        }

    private fun raise(level: AlertLevel): AlertLevel =
        AlertLevel.entries[minOf(level.ordinal + 1, AlertLevel.SIREN.ordinal)]
}

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return when {
        s < 1 -> "${ms} ms"
        s < 60 -> "$s s"
        s < 3600 -> "${s / 60} min ${s % 60} s"
        else -> "${s / 3600} h ${(s % 3600) / 60} min"
    }
}
