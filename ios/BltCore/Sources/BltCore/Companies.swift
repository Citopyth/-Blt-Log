import Foundation

/// Offline lookup of Bluetooth SIG company identifiers ("4C00…" in
/// manufacturer data → "Apple, Inc."). iOS hides device addresses, so this
/// replaces the MAC-based manufacturer table of the Android app.
public struct CompanyTable: Sendable {
    private let names: [UInt16: String]

    public var count: Int { names.count }

    public init(tsv: String) {
        var map: [UInt16: String] = [:]
        for line in tsv.split(separator: "\n") {
            let parts = line.split(separator: "\t", maxSplits: 1)
            guard parts.count == 2, parts[0].count == 4, let id = UInt16(parts[0], radix: 16) else { continue }
            let name = parts[1].trimmingCharacters(in: .whitespaces)
            if !name.isEmpty { map[id] = name }
        }
        names = map
    }

    public func name(for id: UInt16) -> String? { names[id] }

    /// The table bundled with the package; empty if the resource is missing.
    public static let bundled: CompanyTable = {
        guard let url = Bundle.module.url(forResource: "companies", withExtension: "tsv"),
              let text = try? String(contentsOf: url, encoding: .utf8) else { return CompanyTable(tsv: "") }
        return CompanyTable(tsv: text)
    }()
}
