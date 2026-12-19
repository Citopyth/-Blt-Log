import Foundation

/// How the user classified a device.
public enum Trust: String, Codable, CaseIterable, Sendable {
    case unknown, trusted, blocked

    public var label: String {
        switch self {
        case .unknown: return "Unbekannt"
        case .trusted: return "Vertraut"
        case .blocked: return "Blockiert"
        }
    }

    public var icon: String {
        switch self {
        case .unknown: return "❔"
        case .trusted: return "✅"
        case .blocked: return "⛔"
        }
    }
}

public enum EventKind: String, Codable, CaseIterable, Sendable {
    /// Read of a bait characteristic.
    case trapProbe
    /// Data written to the bait.
    case trapWrite
    /// Subscribed to bait notifications.
    case trapSubscribe
    case trusted, blocked, unblocked, removed
    /// Trap armed / disarmed and other app-level notes.
    case system

    public var label: String {
        switch self {
        case .trapProbe: return "hat die Falle ausgelesen"
        case .trapWrite: return "hat Daten an die Falle gesendet"
        case .trapSubscribe: return "hat die Falle abonniert"
        case .trusted: return "als vertraut markiert"
        case .blocked: return "blockiert"
        case .unblocked: return "Blockierung aufgehoben"
        case .removed: return "entfernt"
        case .system: return "System"
        }
    }

    public var isTrapHit: Bool { self == .trapProbe || self == .trapWrite || self == .trapSubscribe }
}

/// A device seen by the trap or the radar. iOS hides Bluetooth addresses:
/// `id` is the identifier iOS assigns to this device for this app.
public struct DeviceRecord: Codable, Equatable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var firstSeen: Date
    public var lastSeen: Date
    public var trust: Trust
    public var company: String?
    public var trapHits: Int

    public init(id: String, name: String = "", firstSeen: Date, lastSeen: Date,
                trust: Trust = .unknown, company: String? = nil, trapHits: Int = 0) {
        self.id = id
        self.name = name
        self.firstSeen = firstSeen
        self.lastSeen = lastSeen
        self.trust = trust
        self.company = company
        self.trapHits = trapHits
    }

    public var label: String { name.isEmpty ? "Gerät \(id.prefix(8))" : name }

    // Tolerant decoding: a field added in a later version must not wipe old data.
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        firstSeen = try c.decodeIfPresent(Date.self, forKey: .firstSeen) ?? Date(timeIntervalSince1970: 0)
        lastSeen = try c.decodeIfPresent(Date.self, forKey: .lastSeen) ?? firstSeen
        trust = (try? c.decodeIfPresent(Trust.self, forKey: .trust)) ?? .unknown
        company = try c.decodeIfPresent(String.self, forKey: .company)
        trapHits = try c.decodeIfPresent(Int.self, forKey: .trapHits) ?? 0
    }
}

public struct LogEvent: Codable, Equatable, Identifiable, Sendable {
    public var id: UUID
    public var time: Date
    public var deviceId: String
    public var name: String
    public var kind: EventKind
    public var note: String
    public var suspicious: Bool

    public init(id: UUID = UUID(), time: Date, deviceId: String, name: String,
                kind: EventKind, note: String = "", suspicious: Bool = false) {
        self.id = id
        self.time = time
        self.deviceId = deviceId
        self.name = name
        self.kind = kind
        self.note = note
        self.suspicious = suspicious
    }
}

public struct StoreState: Codable, Equatable, Sendable {
    public var version: Int
    public var devices: [String: DeviceRecord]
    /// Newest first.
    public var events: [LogEvent]

    public init(devices: [String: DeviceRecord] = [:], events: [LogEvent] = []) {
        self.version = 1
        self.devices = devices
        self.events = events
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        version = try c.decodeIfPresent(Int.self, forKey: .version) ?? 1
        devices = (try? c.decodeIfPresent([String: DeviceRecord].self, forKey: .devices)) ?? [:]
        // Events of unknown kinds (from a newer version) are skipped one by one.
        var list: [LogEvent] = []
        if var array = try? c.nestedUnkeyedContainer(forKey: .events) {
            while !array.isAtEnd {
                if let event = try? array.decode(LogEvent.self) {
                    list.append(event)
                } else {
                    _ = try? array.decode(Skip.self)
                }
            }
        }
        events = list
    }

    private struct Skip: Decodable {}
}
