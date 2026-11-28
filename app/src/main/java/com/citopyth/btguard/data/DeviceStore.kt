package com.citopyth.btguard.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import com.citopyth.btguard.core.DeviceRecord
import com.citopyth.btguard.core.EventKind
import com.citopyth.btguard.core.LogEvent
import com.citopyth.btguard.core.MacUtil
import com.citopyth.btguard.core.StoreCodec
import com.citopyth.btguard.core.StoreState
import com.citopyth.btguard.core.Trust
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Single source of truth for devices and the event log. Called from the UI,
 * the service and broadcast receivers (possibly in parallel), so every
 * mutation runs under one lock and is written atomically: a crash mid-write
 * keeps the previous file instead of corrupting it.
 */
object DeviceStore {
    private const val TAG = "BtGuardStore"
    private const val FILE_NAME = "btguard.json"
    private const val MAX_EVENTS = 1000

    private val lock = Any()
    private var file: AtomicFile? = null
    private val _state = MutableStateFlow(StoreState())
    val state: StateFlow<StoreState> = _state.asStateFlow()

    fun init(ctx: Context) {
        synchronized(lock) {
            if (file != null) return
            val f = AtomicFile(File(ctx.applicationContext.filesDir, FILE_NAME))
            file = f
            _state.value = runCatching { StoreCodec.decode(String(f.readFully(), Charsets.UTF_8)) }
                .getOrElse { StoreState() }
        }
    }

    private fun update(ctx: Context, change: (StoreState) -> StoreState): StoreState = synchronized(lock) {
        init(ctx)
        val old = _state.value
        val new = change(old)
        if (new != old) {
            _state.value = new
            save(new)
        }
        new
    }

    private fun save(state: StoreState) {
        val f = file ?: return
        val out = runCatching { f.startWrite() }.getOrElse { Log.w(TAG, "save failed", it); return }
        try {
            out.write(StoreCodec.encode(state).toByteArray(Charsets.UTF_8))
            f.finishWrite(out)
        } catch (e: Exception) {
            f.failWrite(out)
            Log.w(TAG, "save failed", e)
        }
    }

    fun device(ctx: Context, address: String): DeviceRecord? {
        init(ctx)
        return _state.value.devices[MacUtil.normalize(address)]
    }

    /** Records a connection; returns (record before, record after). */
    fun recordConnect(
        ctx: Context,
        address: String,
        name: String,
        kind: String,
        input: Boolean,
        now: Long = System.currentTimeMillis(),
    ): Pair<DeviceRecord?, DeviceRecord> {
        val key = MacUtil.normalize(address)
        var before: DeviceRecord? = null
        val state = update(ctx) { s ->
            before = s.devices[key]
            val old = before
            val record = (old ?: DeviceRecord(address = key, name = name, firstSeen = now, lastSeen = now)).copy(
                name = name.ifBlank { old?.name.orEmpty() },
                kind = kind.ifBlank { old?.kind.orEmpty() },
                input = input || old?.input == true,
                lastSeen = now,
                connectCount = (old?.connectCount ?: 0) + 1,
                connected = true,
                connectedSince = now,
            )
            s.copy(devices = s.devices + (key to record))
        }
        return before to state.devices.getValue(key)
    }

    /** Marks a device disconnected; returns how long it was connected, if known. */
    fun recordDisconnect(ctx: Context, address: String, now: Long = System.currentTimeMillis()): Long? {
        val key = MacUtil.normalize(address)
        var duration: Long? = null
        update(ctx) { s ->
            val old = s.devices[key] ?: return@update s
            if (old.connected && old.connectedSince > 0) duration = now - old.connectedSince
            s.copy(devices = s.devices + (key to old.copy(connected = false, connectedSince = 0, lastSeen = now)))
        }
        return duration
    }

    /** Creates the device if needed (e.g. first seen by the trap) and counts a trap hit. */
    fun recordTrapHit(ctx: Context, address: String, name: String, now: Long = System.currentTimeMillis()) {
        val key = MacUtil.normalize(address)
        update(ctx) { s ->
            val old = s.devices[key] ?: DeviceRecord(address = key, name = name, firstSeen = now, lastSeen = now)
            s.copy(devices = s.devices + (key to old.copy(
                name = name.ifBlank { old.name },
                lastSeen = now,
                trapHits = old.trapHits + 1,
            )))
        }
    }

    fun ensureDevice(ctx: Context, address: String, name: String, kind: String = "", input: Boolean = false) {
        val key = MacUtil.normalize(address)
        val now = System.currentTimeMillis()
        update(ctx) { s ->
            val old = s.devices[key]
            val record = old?.copy(
                name = name.ifBlank { old.name },
                kind = kind.ifBlank { old.kind },
                input = input || old.input,
            ) ?: DeviceRecord(address = key, name = name, kind = kind, input = input, firstSeen = now, lastSeen = now)
            s.copy(devices = s.devices + (key to record))
        }
    }

    fun setTrust(ctx: Context, address: String, trust: Trust) {
        val key = MacUtil.normalize(address)
        var changedFrom: Trust? = null
        var label = key
        update(ctx) { s ->
            val old = s.devices[key] ?: return@update s
            if (old.trust == trust) return@update s
            changedFrom = old.trust
            label = old.label
            s.copy(devices = s.devices + (key to old.copy(trust = trust)))
        }
        val from = changedFrom ?: return
        val kind = when {
            trust == Trust.TRUSTED -> EventKind.TRUSTED
            trust == Trust.BLOCKED -> EventKind.BLOCKED
            from == Trust.BLOCKED -> EventKind.UNBLOCKED
            else -> null
        }
        kind?.let { logEvent(ctx, key, label, it) }
    }

    fun setVendor(ctx: Context, address: String, vendor: String) {
        val key = MacUtil.normalize(address)
        update(ctx) { s ->
            val old = s.devices[key] ?: return@update s
            s.copy(devices = s.devices + (key to old.copy(vendor = vendor)))
        }
    }

    fun remove(ctx: Context, address: String) {
        val key = MacUtil.normalize(address)
        val label = device(ctx, key)?.label ?: key
        update(ctx) { s -> s.copy(devices = s.devices - key) }
        logEvent(ctx, key, label, EventKind.REMOVED)
    }

    fun logEvent(
        ctx: Context,
        address: String,
        name: String,
        kind: EventKind,
        note: String = "",
        suspicious: Boolean = false,
        durationMs: Long? = null,
    ) {
        val event = LogEvent(System.currentTimeMillis(), address, name, kind, note, suspicious, durationMs)
        update(ctx) { s -> s.copy(events = (listOf(event) + s.events).take(MAX_EVENTS)) }
    }

    fun clearLog(ctx: Context) {
        update(ctx) { s -> s.copy(events = emptyList()) }
    }

    /** Connections of [address] within the last [windowMs], counted from the log. */
    fun recentConnects(ctx: Context, address: String, windowMs: Long, now: Long = System.currentTimeMillis()): Int {
        init(ctx)
        val key = MacUtil.normalize(address)
        return _state.value.events.count {
            it.address == key && now - it.time <= windowMs &&
                (it.kind == EventKind.CONNECTED || it.kind == EventKind.BLOCKED_CONNECTED)
        }
    }

    /**
     * Compares the currently bonded devices with the stored baseline and
     * stores the new baseline. Returns (added, removed); both empty on the
     * very first call, which only records the baseline.
     */
    fun syncBonds(ctx: Context, bonded: Set<String>): Pair<Set<String>, Set<String>> {
        var result: Pair<Set<String>, Set<String>> = emptySet<String>() to emptySet()
        update(ctx) { s ->
            val previous = s.bonds
            if (previous != null) result = (bonded - previous) to (previous - bonded)
            if (previous == bonded) s else s.copy(bonds = bonded)
        }
        return result
    }

    fun markAllDisconnected(ctx: Context) {
        update(ctx) { s ->
            if (s.devices.values.none { it.connected }) return@update s
            s.copy(devices = s.devices.mapValues { (_, d) -> if (d.connected) d.copy(connected = false, connectedSince = 0) else d })
        }
    }

    fun markConnected(ctx: Context, connected: Set<String>) {
        val now = System.currentTimeMillis()
        update(ctx) { s ->
            s.copy(devices = s.devices.mapValues { (address, d) ->
                val isOn = address in connected
                when {
                    isOn && !d.connected -> d.copy(connected = true, connectedSince = now)
                    !isOn && d.connected -> d.copy(connected = false, connectedSince = 0)
                    else -> d
                }
            })
        }
    }
}
