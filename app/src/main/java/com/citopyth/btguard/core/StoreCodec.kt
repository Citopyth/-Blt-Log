package com.citopyth.btguard.core

import org.json.JSONArray
import org.json.JSONObject

/** JSON (de)serialisation of [StoreState]. Unknown or broken entries are skipped, never fatal. */
object StoreCodec {
    private const val VERSION = 2

    fun encode(state: StoreState): String {
        val root = JSONObject()
        root.put("version", VERSION)
        root.put("devices", JSONArray().apply {
            state.devices.values.forEach { d ->
                put(JSONObject().apply {
                    put("address", d.address)
                    put("name", d.name)
                    put("kind", d.kind)
                    put("input", d.input)
                    put("firstSeen", d.firstSeen)
                    put("lastSeen", d.lastSeen)
                    put("connectCount", d.connectCount)
                    put("connected", d.connected)
                    put("connectedSince", d.connectedSince)
                    put("trust", d.trust.name)
                    d.vendor?.let { put("vendor", it) }
                    put("trapHits", d.trapHits)
                })
            }
        })
        root.put("events", JSONArray().apply {
            state.events.forEach { e ->
                put(JSONObject().apply {
                    put("time", e.time)
                    put("address", e.address)
                    put("name", e.name)
                    put("kind", e.kind.name)
                    put("note", e.note)
                    put("suspicious", e.suspicious)
                    e.durationMs?.let { put("durationMs", it) }
                })
            }
        })
        state.bonds?.let { bonds -> root.put("bonds", JSONArray(bonds.sorted())) }
        return root.toString()
    }

    fun decode(json: String): StoreState {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return StoreState()
        val devices = LinkedHashMap<String, DeviceRecord>()
        root.optJSONArray("devices")?.let { array ->
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                val address = o.optString("address").takeIf { MacUtil.isValid(it) } ?: continue
                devices[address] = DeviceRecord(
                    address = address,
                    name = o.optString("name"),
                    kind = o.optString("kind"),
                    input = o.optBoolean("input"),
                    firstSeen = o.optLong("firstSeen"),
                    lastSeen = o.optLong("lastSeen"),
                    connectCount = o.optInt("connectCount"),
                    connected = o.optBoolean("connected"),
                    connectedSince = o.optLong("connectedSince"),
                    trust = enumOrDefault(o.optString("trust"), Trust.UNKNOWN),
                    vendor = o.optString("vendor").takeIf { o.has("vendor") && it.isNotEmpty() },
                    trapHits = o.optInt("trapHits"),
                )
            }
        }
        val events = ArrayList<LogEvent>()
        root.optJSONArray("events")?.let { array ->
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                val kind = runCatching { EventKind.valueOf(o.optString("kind")) }.getOrNull() ?: continue
                events += LogEvent(
                    time = o.optLong("time"),
                    address = o.optString("address"),
                    name = o.optString("name"),
                    kind = kind,
                    note = o.optString("note"),
                    suspicious = o.optBoolean("suspicious"),
                    durationMs = if (o.has("durationMs")) o.optLong("durationMs") else null,
                )
            }
        }
        val bonds = root.optJSONArray("bonds")?.let { array ->
            (0 until array.length()).mapNotNull { array.optString(it).takeIf(MacUtil::isValid) }.toSet()
        }
        return StoreState(devices, events, bonds)
    }

    private inline fun <reified E : Enum<E>> enumOrDefault(name: String, default: E): E =
        runCatching { enumValueOf<E>(name) }.getOrDefault(default)
}
