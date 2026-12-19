import BltCore
import SwiftUI

struct DevicesView: View {
    @EnvironmentObject private var store: LogStore
    @State private var filter: Trust?

    private var devices: [DeviceRecord] {
        store.state.devices.values
            .filter { filter == nil || $0.trust == filter }
            .sorted { $0.lastSeen > $1.lastSeen }
    }

    var body: some View {
        NavigationStack {
            List {
                Picker("Filter", selection: $filter) {
                    Text("Alle").tag(Trust?.none)
                    ForEach(Trust.allCases, id: \.self) { Text($0.label).tag(Trust?.some($0)) }
                }
                .pickerStyle(.segmented)

                if devices.isEmpty {
                    Text("Noch keine Geräte. Treffer der Falle und im Radar gemerkte Geräte erscheinen hier.")
                        .foregroundStyle(.secondary)
                }
                ForEach(devices) { d in
                    NavigationLink {
                        DeviceDetail(deviceId: d.id)
                    } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("\(d.trust.icon) \(d.label)").bold()
                            Text([d.company, "zuletzt \(timeFormatter.string(from: d.lastSeen))",
                                  d.trapHits > 0 ? "🪤 \(d.trapHits)× in der Falle" : nil]
                                .compactMap { $0 }.joined(separator: " · "))
                                .font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }
            }
            .navigationTitle("Geräte")
        }
    }
}

private struct DeviceDetail: View {
    let deviceId: String
    @EnvironmentObject private var store: LogStore
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        if let d = store.state.devices[deviceId] {
            Form {
                Section {
                    LabeledContent("Name", value: d.label)
                    LabeledContent("Hersteller", value: d.company ?? "–")
                    LabeledContent("Zuerst gesehen", value: timeFormatter.string(from: d.firstSeen))
                    LabeledContent("Zuletzt gesehen", value: timeFormatter.string(from: d.lastSeen))
                    LabeledContent("Fallen-Treffer", value: "\(d.trapHits)")
                    Text("Kennung: \(d.id)").font(.caption.monospaced()).textSelection(.enabled)
                }
                Section("Einstufung") {
                    Picker("Status", selection: Binding(get: { d.trust }, set: { store.setTrust(deviceId, $0) })) {
                        ForEach(Trust.allCases, id: \.self) { Text("\($0.icon) \($0.label)").tag($0) }
                    }
                    .pickerStyle(.inline)
                    .labelsHidden()
                }
                Section {
                    Text("iOS vergibt diese Kennung nur für Blt-Logger. Dasselbe Gerät kann als Falle-Besucher und im Radar unterschiedliche Kennungen haben.")
                        .font(.footnote).foregroundStyle(.secondary)
                    Button("Entfernen", role: .destructive) {
                        store.remove(deviceId)
                        dismiss()
                    }
                }
            }
            .navigationTitle(d.label)
        } else {
            Text("Gerät entfernt.").foregroundStyle(.secondary)
        }
    }
}
