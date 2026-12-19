import Foundation

/// All state changes of the log book as pure functions on [StoreState], so
/// they are unit tested without UI or Bluetooth. The app's store applies
/// them and persists the result.
public enum Ledger {
    public static let maxEvents = 1000

    public static func log(_ state: StoreState, _ event: LogEvent) -> StoreState {
        var s = state
        s.events.insert(event, at: 0)
        if s.events.count > maxEvents { s.events.removeLast(s.events.count - maxEvents) }
        return s
    }

    /// Records a trap interaction: creates/updates the device and logs it.
    public static func recordHit(_ state: StoreState, deviceId: String, name: String, kind: EventKind,
                                 note: String, at now: Date) -> StoreState {
        var s = state
        var record = s.devices[deviceId] ?? DeviceRecord(id: deviceId, firstSeen: now, lastSeen: now)
        if !name.isEmpty { record.name = name }
        record.lastSeen = now
        record.trapHits += 1
        s.devices[deviceId] = record
        let suspicious = record.trust != .trusted
        return log(s, LogEvent(time: now, deviceId: deviceId, name: record.label, kind: kind, note: note, suspicious: suspicious))
    }

    /// Remembers a device seen by the radar (name, company) without logging an event.
    public static func noteSeen(_ state: StoreState, deviceId: String, name: String, company: String?, at now: Date) -> StoreState {
        guard var record = state.devices[deviceId] else { return state }
        var s = state
        if !name.isEmpty { record.name = name }
        if let company { record.company = company }
        record.lastSeen = now
        s.devices[deviceId] = record
        return s
    }

    public static func ensure(_ state: StoreState, deviceId: String, name: String, company: String?, at now: Date) -> StoreState {
        if state.devices[deviceId] != nil { return noteSeen(state, deviceId: deviceId, name: name, company: company, at: now) }
        var s = state
        s.devices[deviceId] = DeviceRecord(id: deviceId, name: name, firstSeen: now, lastSeen: now, company: company)
        return s
    }

    public static func setTrust(_ state: StoreState, deviceId: String, trust: Trust, at now: Date) -> StoreState {
        guard var record = state.devices[deviceId], record.trust != trust else { return state }
        let previous = record.trust
        record.trust = trust
        var s = state
        s.devices[deviceId] = record
        let kind: EventKind? = trust == .trusted ? .trusted : trust == .blocked ? .blocked : previous == .blocked ? .unblocked : nil
        guard let kind else { return s }
        return log(s, LogEvent(time: now, deviceId: deviceId, name: record.label, kind: kind))
    }

    public static func remove(_ state: StoreState, deviceId: String, at now: Date) -> StoreState {
        guard let record = state.devices[deviceId] else { return state }
        var s = state
        s.devices[deviceId] = nil
        return log(s, LogEvent(time: now, deviceId: deviceId, name: record.label, kind: .removed))
    }

    public static func clearLog(_ state: StoreState) -> StoreState {
        var s = state
        s.events = []
        return s
    }

    // MARK: Persistence

    public static func encode(_ state: StoreState) throws -> Data {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .millisecondsSince1970
        return try encoder.encode(state)
    }

    /// Broken or foreign files yield an empty state instead of crashing.
    public static func decode(_ data: Data) -> StoreState {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .millisecondsSince1970
        return (try? decoder.decode(StoreState.self, from: data)) ?? StoreState()
    }

    /// Plain-text export for the share sheet.
    public static func report(_ events: [LogEvent], formatter: DateFormatter) -> String {
        if events.isEmpty { return "Log ist leer." }
        return events.map { e in
            "\(formatter.string(from: e.time))  \(e.suspicious ? "⚠ " : "")\(e.name): \(e.kind.label)"
                + (e.note.isEmpty ? "" : " – \(e.note)")
        }.joined(separator: "\n")
    }
}
