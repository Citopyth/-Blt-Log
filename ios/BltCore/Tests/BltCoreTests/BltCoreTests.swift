import Foundation
import XCTest
@testable import BltCore

final class TrapRulesTests: XCTestCase {
    func testLevels() {
        XCTAssertEqual(TrapRules.level(trust: .trusted, kind: .trapWrite), .none)
        XCTAssertEqual(TrapRules.level(trust: .blocked, kind: .trapProbe), .siren)
        XCTAssertEqual(TrapRules.level(trust: .unknown, kind: .trapProbe), .warn)
        XCTAssertEqual(TrapRules.level(trust: .unknown, kind: .trapWrite), .siren)
        XCTAssertEqual(TrapRules.level(trust: .unknown, kind: .system), .none)
    }

    func testOneAlertPerVisit() {
        let t0 = Date(timeIntervalSince1970: 1000)
        XCTAssertTrue(TrapRules.shouldAlert(previousHit: nil, now: t0, previousKind: nil, kind: .trapProbe))
        XCTAssertFalse(TrapRules.shouldAlert(previousHit: t0, now: t0 + 5, previousKind: .trapProbe, kind: .trapProbe))
        // First payload of a visit still alerts, further ones don't.
        XCTAssertTrue(TrapRules.shouldAlert(previousHit: t0, now: t0 + 5, previousKind: .trapProbe, kind: .trapWrite))
        XCTAssertFalse(TrapRules.shouldAlert(previousHit: t0, now: t0 + 6, previousKind: .trapWrite, kind: .trapWrite))
        XCTAssertTrue(TrapRules.shouldAlert(previousHit: t0, now: t0 + 120, previousKind: .trapWrite, kind: .trapProbe))
    }
}

final class RssiTests: XCTestCase {
    func testSmoothingAndHeat() {
        XCTAssertEqual(RssiMath.smooth(nil, -70), -70, accuracy: 0.001)
        XCTAssertEqual(RssiMath.smooth(-70, -60), -67, accuracy: 0.001)
        XCTAssertEqual(RssiMath.heat(-45), .hot)
        XCTAssertEqual(RssiMath.heat(-60), .warm)
        XCTAssertEqual(RssiMath.heat(-75), .lukewarm)
        XCTAssertEqual(RssiMath.heat(-95), .cold)
        XCTAssertEqual(RssiMath.strength(-120), 0)
        XCTAssertEqual(RssiMath.strength(-30), 1)
        XCTAssertFalse(RssiMath.isValid(127))
        XCTAssertTrue(RssiMath.isValid(-60))
    }
}

final class HelpersTests: XCTestCase {
    func testPreview() {
        XCTAssertEqual(preview(Array("AT+GMR\r\n".utf8)), "„AT+GMR⏎\"")
        XCTAssertEqual(preview([1, 255]), "01 FF")
        XCTAssertEqual(preview([]), "(keine Daten)")
        XCTAssertTrue(preview(Array(repeating: 0x41, count: 100), max: 10).hasSuffix("(100 Bytes)"))
    }

    func testCompanyIdentifier() {
        XCTAssertEqual(companyIdentifier(fromManufacturerData: [0x4C, 0x00, 0x02, 0x15]), 0x004C)
        XCTAssertNil(companyIdentifier(fromManufacturerData: [0x4C]))
    }

    func testCompanyTable() {
        let table = CompanyTable(tsv: "004C\tApple, Inc.\nbroken\n00E0\tGoogle\n")
        XCTAssertEqual(table.count, 2)
        XCTAssertEqual(table.name(for: 0x004C), "Apple, Inc.")
        XCTAssertNil(table.name(for: 0x1234))
    }

    func testBundledCompanyTableLoads() {
        XCTAssertGreaterThan(CompanyTable.bundled.count, 3000)
        XCTAssertEqual(CompanyTable.bundled.name(for: 0x0075), "Samsung Electronics Co. Ltd.")
    }

    func testDuration() {
        XCTAssertEqual(formatDuration(5), "5 s")
        XCTAssertEqual(formatDuration(125), "2 min 5 s")
        XCTAssertEqual(formatDuration(3720), "1 h 2 min")
    }
}

final class LedgerTests: XCTestCase {
    let now = Date(timeIntervalSince1970: 1_700_000_000)

    func testHitCreatesDeviceAndSuspiciousEvent() {
        let s = Ledger.recordHit(StoreState(), deviceId: "A", name: "Flipper", kind: .trapWrite, note: "x", at: now)
        XCTAssertEqual(s.devices["A"]?.trapHits, 1)
        XCTAssertEqual(s.events.first?.kind, .trapWrite)
        XCTAssertEqual(s.events.first?.suspicious, true)
    }

    func testTrustedHitNotSuspicious() {
        var s = Ledger.ensure(StoreState(), deviceId: "A", name: "Uhr", company: nil, at: now)
        s = Ledger.setTrust(s, deviceId: "A", trust: .trusted, at: now)
        s = Ledger.recordHit(s, deviceId: "A", name: "", kind: .trapProbe, note: "", at: now)
        XCTAssertEqual(s.events.first?.suspicious, false)
        XCTAssertEqual(s.devices["A"]?.name, "Uhr")
    }

    func testTrustEvents() {
        var s = Ledger.ensure(StoreState(), deviceId: "A", name: "X", company: nil, at: now)
        s = Ledger.setTrust(s, deviceId: "A", trust: .blocked, at: now)
        s = Ledger.setTrust(s, deviceId: "A", trust: .unknown, at: now)
        XCTAssertEqual(s.events.map(\.kind), [.unblocked, .blocked])
        XCTAssertEqual(Ledger.setTrust(s, deviceId: "A", trust: .unknown, at: now), s)
    }

    func testEventCap() {
        var s = StoreState()
        for i in 0..<(Ledger.maxEvents + 5) {
            s = Ledger.log(s, LogEvent(time: now + Double(i), deviceId: "A", name: "A", kind: .system))
        }
        XCTAssertEqual(s.events.count, Ledger.maxEvents)
        XCTAssertEqual(s.events.first?.time, now + Double(Ledger.maxEvents + 4))
    }

    func testRemoveAndClear() {
        var s = Ledger.recordHit(StoreState(), deviceId: "A", name: "A", kind: .trapProbe, note: "", at: now)
        s = Ledger.remove(s, deviceId: "A", at: now)
        XCTAssertNil(s.devices["A"])
        XCTAssertEqual(s.events.first?.kind, .removed)
        XCTAssertTrue(Ledger.clearLog(s).events.isEmpty)
    }

    func testRoundTrip() throws {
        var s = Ledger.recordHit(StoreState(), deviceId: "A", name: "Flipper", kind: .trapWrite, note: "„AT\"", at: now)
        s = Ledger.setTrust(s, deviceId: "A", trust: .blocked, at: now)
        s.devices["A"]?.company = "Apple, Inc."
        XCTAssertEqual(Ledger.decode(try Ledger.encode(s)), s)
    }

    func testTolerantDecoding() {
        XCTAssertEqual(Ledger.decode(Data("{not json".utf8)), StoreState())
        let json = """
        {"devices":{"A":{"id":"A","trust":"???"}},
         "events":[{"kind":"FUTURE","id":"00000000-0000-0000-0000-000000000000"},
                   {"id":"00000000-0000-0000-0000-000000000001","time":1,"deviceId":"A","name":"A","kind":"trapProbe","note":"","suspicious":true}]}
        """
        let s = Ledger.decode(Data(json.utf8))
        XCTAssertEqual(s.devices["A"]?.trust, .unknown)
        XCTAssertEqual(s.events.count, 1)
        XCTAssertEqual(s.events.first?.kind, .trapProbe)
    }
}
