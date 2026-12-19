import BltCore
import CoreBluetooth
import UIKit

/// BLE honeypot for iOS: advertises a bait name plus the Nordic UART Service
/// (the de-facto serial port of countless IoT gadgets, probed by scanners and
/// attack tools) and records every read, write and subscription.
///
/// iOS limits compared to Android: no Classic Bluetooth trap, no plain
/// "connected" callback in the peripheral role (only real GATT access is
/// reported, which is the strong signal anyway), and in the background iOS
/// drops the bait name from the advertisement and hides the service UUID
/// from non-Apple scanners. The trap therefore works best with the app open.
@MainActor
final class TrapService: NSObject, ObservableObject {
    static let shared = TrapService()

    static let nusService = CBUUID(string: "6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
    static let nusRx = CBUUID(string: "6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
    static let nusTx = CBUUID(string: "6E400003-B5A3-F393-E0A9-E50E24DCCA9E")
    static let defaultBaitName = "SmartLock S2"
    private static let readyValue = Array("READY\r\n".utf8)

    @Published private(set) var armed = UserDefaults.standard.bool(forKey: "trapArmed")
    @Published private(set) var advertising = false
    @Published private(set) var status = "Aus"
    @Published private(set) var hitsThisRun = 0
    @Published var baitName = UserDefaults.standard.string(forKey: "baitName") ?? TrapService.defaultBaitName
    @Published var keepAwake = UserDefaults.standard.bool(forKey: "keepAwake") {
        didSet {
            UserDefaults.standard.set(keepAwake, forKey: "keepAwake")
            applyIdleTimer()
        }
    }

    private var manager: CBPeripheralManager?
    private var serviceAdded = false
    /// Last interaction per visitor, to send one alert per visit instead of one per packet.
    private var lastHit: [String: (time: Date, kind: EventKind)] = [:]

    /// Re-arms after a relaunch if the trap was on.
    func restore() {
        if armed { ensureManager() }
        applyIdleTimer()
    }

    func arm() {
        armed = true
        UserDefaults.standard.set(true, forKey: "trapArmed")
        hitsThisRun = 0
        ensureManager()
        if manager?.state == .poweredOn { publish() }
        applyIdleTimer()
    }

    func disarm() {
        armed = false
        UserDefaults.standard.set(false, forKey: "trapArmed")
        manager?.stopAdvertising()
        manager?.removeAllServices()
        serviceAdded = false
        advertising = false
        status = "Aus"
        LogStore.shared.system("Falle entschärft")
        applyIdleTimer()
    }

    func saveBaitName() {
        let trimmed = String(baitName.trimmingCharacters(in: .whitespaces).prefix(20))
        baitName = trimmed.isEmpty ? Self.defaultBaitName : trimmed
        UserDefaults.standard.set(baitName, forKey: "baitName")
        if armed, manager?.state == .poweredOn {
            manager?.stopAdvertising()
            startAdvertising()
        }
    }

    private func ensureManager() {
        guard manager == nil else { return }
        // Creating the manager triggers the Bluetooth permission prompt on first use.
        manager = CBPeripheralManager(delegate: self, queue: .main, options: [
            CBPeripheralManagerOptionShowPowerAlertKey: true,
            CBPeripheralManagerOptionRestoreIdentifierKey: "blt-logger.trap",
        ])
    }

    private func publish() {
        guard let manager, armed else { return }
        if serviceAdded {
            startAdvertising()
            return
        }
        let rx = CBMutableCharacteristic(type: Self.nusRx, properties: [.write, .writeWithoutResponse],
                                         value: nil, permissions: [.writeable])
        let tx = CBMutableCharacteristic(type: Self.nusTx, properties: [.read, .notify],
                                         value: nil, permissions: [.readable])
        let service = CBMutableService(type: Self.nusService, primary: true)
        service.characteristics = [rx, tx]
        manager.removeAllServices()
        manager.add(service)
        status = "Köder wird eingerichtet …"
    }

    private func startAdvertising() {
        manager?.startAdvertising([
            CBAdvertisementDataLocalNameKey: baitName,
            CBAdvertisementDataServiceUUIDsKey: [Self.nusService],
        ])
    }

    private func applyIdleTimer() {
        UIApplication.shared.isIdleTimerDisabled = armed && keepAwake
    }

    private func record(central: CBCentral, kind: EventKind, note: String) {
        let id = central.identifier.uuidString
        let now = Date()
        let store = LogStore.shared
        store.apply { Ledger.recordHit($0, deviceId: id, name: "", kind: kind, note: note, at: now) }
        hitsThisRun += 1

        let previous = lastHit[id]
        lastHit[id] = (now, kind)
        let trust = store.trust(of: id)
        let level = TrapRules.level(trust: trust, kind: kind)
        guard TrapRules.shouldAlert(previousHit: previous?.time, now: now, previousKind: previous?.kind, kind: kind) else { return }
        let label = store.state.devices[id]?.label ?? "Unbekanntes Gerät"
        let title = level == .siren ? "🚨 Erwischt! Jemand ist in die Falle getappt" : "🪤 Jemand testet deinen Köder"
        Notifier.shared.alert(level: level, title: title, body: "\(label) \(kind.label): \(note)", deviceId: id)
    }
}

extension TrapService: CBPeripheralManagerDelegate {
    nonisolated func peripheralManagerDidUpdateState(_ peripheral: CBPeripheralManager) {
        MainActor.assumeIsolated {
            switch peripheral.state {
            case .poweredOn:
                status = armed ? "Bereit" : "Aus"
                publish()
            case .poweredOff:
                advertising = false
                status = "Bluetooth ist aus"
            case .unauthorized:
                status = "Keine Bluetooth-Berechtigung (Einstellungen → Blt-Logger)"
            case .unsupported:
                status = "Dieses Gerät kann keinen BLE-Köder senden"
            default:
                status = "Bluetooth wird vorbereitet …"
            }
        }
    }

    /// Required when a restore identifier is used: iOS relaunched us in the background.
    nonisolated func peripheralManager(_ peripheral: CBPeripheralManager, willRestoreState dict: [String: Any]) {
        MainActor.assumeIsolated {
            let services = dict[CBPeripheralManagerRestoredStateServicesKey] as? [CBMutableService] ?? []
            serviceAdded = services.contains { $0.uuid == Self.nusService }
        }
    }

    nonisolated func peripheralManager(_ peripheral: CBPeripheralManager, didAdd service: CBService, error: Error?) {
        MainActor.assumeIsolated {
            if let error {
                status = "Köder abgelehnt: \(error.localizedDescription)"
                return
            }
            serviceAdded = true
            startAdvertising()
        }
    }

    nonisolated func peripheralManagerDidStartAdvertising(_ peripheral: CBPeripheralManager, error: Error?) {
        MainActor.assumeIsolated {
            if let error {
                advertising = false
                status = "Köder-Signal fehlgeschlagen: \(error.localizedDescription)"
                return
            }
            advertising = true
            status = "Scharf als „\(baitName)“"
            LogStore.shared.system("Falle scharf geschaltet als „\(baitName)“")
        }
    }

    nonisolated func peripheralManager(_ peripheral: CBPeripheralManager, didReceiveRead request: CBATTRequest) {
        MainActor.assumeIsolated {
            let value = request.characteristic.uuid == Self.nusTx ? Self.readyValue : []
            guard request.offset <= value.count else {
                peripheral.respond(to: request, withResult: .invalidOffset)
                return
            }
            request.value = Data(value[request.offset...])
            peripheral.respond(to: request, withResult: .success)
            record(central: request.central, kind: .trapProbe, note: "liest UART-Ausgang")
        }
    }

    nonisolated func peripheralManager(_ peripheral: CBPeripheralManager, didReceiveWrite requests: [CBATTRequest]) {
        MainActor.assumeIsolated {
            guard let first = requests.first else { return }
            // One response for the whole batch, as CoreBluetooth requires.
            peripheral.respond(to: first, withResult: .success)
            var byCentral: [UUID: (CBCentral, [UInt8])] = [:]
            for request in requests {
                let bytes = [UInt8](request.value ?? Data())
                let id = request.central.identifier
                byCentral[id] = (request.central, (byCentral[id]?.1 ?? []) + bytes)
            }
            for (central, bytes) in byCentral.values {
                record(central: central, kind: .trapWrite, note: "sendet \(preview(bytes))")
            }
        }
    }

    nonisolated func peripheralManager(_ peripheral: CBPeripheralManager, central: CBCentral,
                                       didSubscribeTo characteristic: CBCharacteristic) {
        MainActor.assumeIsolated {
            record(central: central, kind: .trapSubscribe, note: "abonniert UART-Ausgang")
        }
    }
}
