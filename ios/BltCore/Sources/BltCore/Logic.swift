import Foundation

public enum AlertLevel: Int, Comparable, Sendable {
    case none, info, warn, siren

    public static func < (a: AlertLevel, b: AlertLevel) -> Bool { a.rawValue < b.rawValue }
}

/// How loudly to react to someone touching the trap. iOS reports no plain
/// connections in the peripheral role, only real reads/writes/subscriptions
/// of the bait service — each one is already deliberate probing.
public enum TrapRules {
    /// Several interactions within this window form one visit (one alert).
    public static let visitWindow: TimeInterval = 60

    public static func level(trust: Trust, kind: EventKind) -> AlertLevel {
        guard kind.isTrapHit else { return .none }
        switch trust {
        case .trusted: return .none
        case .blocked: return .siren
        case .unknown: return kind == .trapWrite ? .siren : .warn
        }
    }

    /// True if an alert should be shown: first interaction of a visit, or a
    /// write (payload) after only reads. Avoids one notification per packet.
    public static func shouldAlert(previousHit: Date?, now: Date, previousKind: EventKind?, kind: EventKind) -> Bool {
        guard let previous = previousHit, now.timeIntervalSince(previous) < visitWindow else { return true }
        return kind == .trapWrite && previousKind != .trapWrite
    }
}

/// Signal-strength helpers for the radar ("hot/cold" search).
public enum RssiMath {
    /// Exponential smoothing; single RSSI readings jump by ±10 dB.
    public static func smooth(_ previous: Double?, _ rssi: Int, alpha: Double = 0.3) -> Double {
        guard let previous else { return Double(rssi) }
        return previous + alpha * (Double(rssi) - previous)
    }

    public enum Heat: Sendable {
        case hot, warm, lukewarm, cold

        public var icon: String {
            switch self {
            case .hot: return "🔥"
            case .warm: return "♨️"
            case .lukewarm: return "🌤️"
            case .cold: return "❄️"
            }
        }

        public var label: String {
            switch self {
            case .hot: return "Heiß! Direkt neben dir"
            case .warm: return "Warm, ganz in der Nähe"
            case .lukewarm: return "Lauwarm, im selben Raum oder nebenan"
            case .cold: return "Kalt, weiter weg"
            }
        }
    }

    public static func heat(_ smoothed: Double) -> Heat {
        if smoothed >= -50 { return .hot }
        if smoothed >= -65 { return .warm }
        if smoothed >= -80 { return .lukewarm }
        return .cold
    }

    /// 0...1 for progress bars: -100 dBm → 0, -40 dBm → 1.
    public static func strength(_ smoothed: Double) -> Double { min(max((smoothed + 100) / 60, 0), 1) }

    /// CoreBluetooth reports 127 when no RSSI is available.
    public static func isValid(_ rssi: Int) -> Bool { rssi < 0 && rssi > -127 }
}

/// Readable preview of captured bytes: text if printable, otherwise hex.
public func preview(_ bytes: [UInt8], max: Int = 48) -> String {
    if bytes.isEmpty { return "(keine Daten)" }
    let shown = Array(bytes.prefix(max))
    let printable = shown.allSatisfy { (0x20...0x7E).contains($0) || $0 == 0x0A || $0 == 0x0D }
    let body: String
    if printable {
        let text = String(decoding: shown, as: UTF8.self)
            .replacingOccurrences(of: "\n", with: "⏎")
            .replacingOccurrences(of: "\r", with: "")
        body = "„\(text)\""
    } else {
        body = shown.map { String(format: "%02X", $0) }.joined(separator: " ")
    }
    return bytes.count > max ? "\(body) … (\(bytes.count) Bytes)" : body
}

/// Bluetooth SIG company identifier from advertised manufacturer data (first two bytes, little endian).
public func companyIdentifier(fromManufacturerData data: [UInt8]) -> UInt16? {
    guard data.count >= 2 else { return nil }
    return UInt16(data[0]) | (UInt16(data[1]) << 8)
}

public func formatDuration(_ seconds: TimeInterval) -> String {
    let s = Int(seconds)
    if s < 60 { return "\(s) s" }
    if s < 3600 { return "\(s / 60) min \(s % 60) s" }
    return "\(s / 3600) h \((s % 3600) / 60) min"
}
