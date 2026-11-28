package com.citopyth.btguard.core

/** How the user classified a device. */
enum class Trust(val label: String) {
    UNKNOWN("Unbekannt"),
    TRUSTED("Vertraut"),
    BLOCKED("Blockiert"),
}

enum class EventKind(val label: String) {
    CONNECTED("mit deinem Handy verbunden"),
    DISCONNECTED("von deinem Handy getrennt"),
    BLOCKED_CONNECTED("BLOCKIERTES Gerät mit deinem Handy verbunden"),
    TRUSTED("als vertraut markiert"),
    BLOCKED("blockiert"),
    UNBLOCKED("Blockierung aufgehoben"),
    REMOVED("entfernt"),
    PAIRED("neu gekoppelt"),
    UNPAIRED("Kopplung entfernt"),
    PAIRING_ATTEMPT("Kopplungsversuch"),
    PAIRING_FAILED("Kopplung abgebrochen oder abgelehnt"),
    PAIRING_REQUEST("Kopplungsanfrage"),
    TRAP_CONNECT("hat sich mit der Falle verbunden"),
    TRAP_PROBE("hat die Falle ausgelesen"),
    TRAP_WRITE("hat Daten an die Falle gesendet"),
    TRAP_RFCOMM("hat den Falle-Port (Classic) geöffnet"),
    WATCH("Wächter"),
}

/** A device that has connected to, paired with or touched the phone. */
data class DeviceRecord(
    val address: String,
    val name: String,
    val kind: String = "",
    /** Keyboard, mouse or other HID device: can type on the phone. */
    val input: Boolean = false,
    val firstSeen: Long,
    val lastSeen: Long,
    val connectCount: Int = 0,
    val connected: Boolean = false,
    val connectedSince: Long = 0,
    val trust: Trust = Trust.UNKNOWN,
    val vendor: String? = null,
    val trapHits: Int = 0,
) {
    val label: String get() = name.ifBlank { address }
}

data class LogEvent(
    val time: Long,
    val address: String,
    val name: String,
    val kind: EventKind,
    val note: String = "",
    val suspicious: Boolean = false,
    val durationMs: Long? = null,
)

data class StoreState(
    val devices: Map<String, DeviceRecord> = emptyMap(),
    /** Newest first. */
    val events: List<LogEvent> = emptyList(),
    /** Addresses that were bonded at the last check; null until the first baseline. */
    val bonds: Set<String>? = null,
)
