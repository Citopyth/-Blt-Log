import BltCore
import CoreBluetooth

struct Sighting: Identifiable, Equatable {
    let id: String
    var name: String
    var company: String?
    var rssi: Int
    var smoothed: Double
    var lastSeen: Date
}

/// Finds nearby BLE devices (iOS offers no Classic discovery to apps). Runs
/// only while the radar screen is visible; scanning costs battery.
@MainActor
final class RadarService: NSObject, ObservableObject {
    @Published private(set) var sightings: [Sighting] = []
    @Published private(set) var status: String?

    private var manager: CBCentralManager?
    private var wanted = false
    private var seen: [String: Sighting] = [:]
    private var publishTimer: Timer?

    private static let staleAfter: TimeInterval = 30

    func start() {
        wanted = true
        if manager == nil {
            manager = CBCentralManager(delegate: self, queue: .main)
        } else {
            scanIfPossible()
        }
        // Coalesce UI updates: advertisements arrive dozens of times per second.
        publishTimer?.invalidate()
        publishTimer = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.publish() }
        }
    }

    func stop() {
        wanted = false
        manager?.stopScan()
        publishTimer?.invalidate()
        publishTimer = nil
    }

    private func scanIfPossible() {
        guard wanted, let manager, manager.state == .poweredOn else { return }
        manager.scanForPeripherals(withServices: nil, options: [CBCentralManagerScanOptionAllowDuplicatesKey: true])
        status = nil
    }

    private func publish() {
        let now = Date()
        seen = seen.filter { now.timeIntervalSince($0.value.lastSeen) < Self.staleAfter }
        sightings = seen.values.sorted { $0.smoothed > $1.smoothed }
    }
}

extension RadarService: CBCentralManagerDelegate {
    nonisolated func centralManagerDidUpdateState(_ central: CBCentralManager) {
        MainActor.assumeIsolated {
            switch central.state {
            case .poweredOn: scanIfPossible()
            case .poweredOff: status = "Bluetooth ist aus"
            case .unauthorized: status = "Keine Bluetooth-Berechtigung (Einstellungen → Blt-Logger)"
            case .unsupported: status = "Bluetooth LE wird nicht unterstützt"
            default: status = "Bluetooth wird vorbereitet …"
            }
        }
    }

    nonisolated func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral,
                                    advertisementData: [String: Any], rssi RSSI: NSNumber) {
        let rssi = RSSI.intValue
        guard RssiMath.isValid(rssi) else { return }
        let id = peripheral.identifier.uuidString
        let advertisedName = advertisementData[CBAdvertisementDataLocalNameKey] as? String
        let name = advertisedName ?? peripheral.name ?? ""
        let company = (advertisementData[CBAdvertisementDataManufacturerDataKey] as? Data)
            .flatMap { companyIdentifier(fromManufacturerData: [UInt8]($0)) }
            .flatMap { CompanyTable.bundled.name(for: $0) }
        MainActor.assumeIsolated {
            let old = seen[id]
            seen[id] = Sighting(
                id: id,
                name: name.isEmpty ? (old?.name ?? "") : name,
                company: company ?? old?.company,
                rssi: rssi,
                smoothed: RssiMath.smooth(old?.smoothed, rssi),
                lastSeen: Date()
            )
        }
    }
}
