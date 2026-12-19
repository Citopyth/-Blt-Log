import BltCore
import SwiftUI

struct RadarView: View {
    @StateObject private var radar = RadarService()
    @EnvironmentObject private var store: LogStore
    @State private var target: String?

    var body: some View {
        NavigationStack {
            List {
                if let status = radar.status {
                    Text("⚠️ \(status)").foregroundStyle(.red)
                }
                if let target {
                    Section("Suche") {
                        TargetPanel(sighting: radar.sightings.first { $0.id == target }) { self.target = nil }
                    }
                }
                Section {
                    ForEach(radar.sightings) { s in
                        Button { target = s.id } label: { row(s) }
                            .foregroundStyle(.primary)
                            .swipeActions {
                                Button("Merken") { store.remember(s.id, name: s.name, company: s.company) }.tint(.blue)
                            }
                    }
                } header: {
                    Text("In der Nähe (BLE)")
                } footer: {
                    Text("Stärkstes Signal zuerst. Antippen und herumlaufen: heiß = nah. Nach links wischen merkt sich das Gerät in der Geräteliste.")
                }
            }
            .navigationTitle("📡 Radar")
            .onAppear { radar.start() }
            .onDisappear { radar.stop() }
        }
    }

    private func row(_ s: Sighting) -> some View {
        let known = store.state.devices[s.id]
        return HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text((known.map { $0.trust.icon + " " } ?? "") + (s.name.isEmpty ? (known?.label ?? "Unbenannt") : s.name)).bold()
                Text(s.company ?? "Hersteller unbekannt").font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            Text("\(RssiMath.heat(s.smoothed).icon) \(Int(s.smoothed)) dBm").monospacedDigit()
        }
    }
}

private struct TargetPanel: View {
    let sighting: Sighting?
    let onStop: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let s = sighting {
                let heat = RssiMath.heat(s.smoothed)
                Text(heat.icon).font(.system(size: 48))
                Text(heat.label).font(.headline)
                Text("\(s.name.isEmpty ? "Unbenannt" : s.name) · \(Int(s.smoothed)) dBm")
                ProgressView(value: RssiMath.strength(s.smoothed))
            } else {
                Text("Ziel gerade nicht in Reichweite …")
            }
            Button("Suche beenden", action: onStop)
        }
    }
}
