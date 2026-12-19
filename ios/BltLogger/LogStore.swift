import BltCore
import Foundation

/// Holds the log book and persists it. All changes go through [Ledger]
/// (pure, unit tested); writes are atomic, so a crash mid-write keeps the
/// previous file instead of corrupting it.
@MainActor
final class LogStore: ObservableObject {
    static let shared = LogStore()

    @Published private(set) var state: StoreState

    private let fileURL: URL
    private let writer = DispatchQueue(label: "blt-logger.store", qos: .utility)

    private init() {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        fileURL = dir.appendingPathComponent("blt-logger.json")
        state = (try? Data(contentsOf: fileURL)).map(Ledger.decode) ?? StoreState()
    }

    func apply(_ change: (StoreState) -> StoreState) {
        let new = change(state)
        guard new != state else { return }
        state = new
        let url = fileURL
        writer.async {
            guard let data = try? Ledger.encode(new) else { return }
            // Excluded from iCloud/iTunes backups: the log stays on this phone.
            try? data.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            var mutableURL = url
            try? mutableURL.setResourceValues(values)
        }
    }

    func trust(of deviceId: String) -> Trust { state.devices[deviceId]?.trust ?? .unknown }

    func setTrust(_ deviceId: String, _ trust: Trust) {
        apply { Ledger.setTrust($0, deviceId: deviceId, trust: trust, at: Date()) }
    }

    func remember(_ deviceId: String, name: String, company: String?) {
        apply { Ledger.ensure($0, deviceId: deviceId, name: name, company: company, at: Date()) }
    }

    func remove(_ deviceId: String) {
        apply { Ledger.remove($0, deviceId: deviceId, at: Date()) }
    }

    func clearLog() {
        apply(Ledger.clearLog)
    }

    func system(_ note: String) {
        apply { Ledger.log($0, LogEvent(time: Date(), deviceId: "", name: "Falle", kind: .system, note: note)) }
    }
}
