import BltCore
import SwiftUI

struct LogView: View {
    @EnvironmentObject private var store: LogStore
    @State private var onlySuspicious = false
    @State private var confirmClear = false

    private var events: [LogEvent] {
        onlySuspicious ? store.state.events.filter(\.suspicious) : store.state.events
    }

    var body: some View {
        NavigationStack {
            List {
                Toggle("Nur verdächtige", isOn: $onlySuspicious)
                if events.isEmpty {
                    Text("Keine Einträge.").foregroundStyle(.secondary)
                }
                ForEach(events) { e in
                    VStack(alignment: .leading, spacing: 2) {
                        Text("\(e.suspicious ? "⚠️" : "•") \(e.name)")
                            .bold()
                            .foregroundStyle(e.suspicious ? Color.red : Color.primary)
                        Text("\(e.kind.label) · \(timeFormatter.string(from: e.time))").font(.caption)
                        if !e.note.isEmpty { Text(e.note).font(.caption).foregroundStyle(.secondary) }
                    }
                }
            }
            .navigationTitle("📜 Log")
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Button("Leeren", role: .destructive) { confirmClear = true }
                        .disabled(store.state.events.isEmpty)
                }
                ToolbarItem(placement: .navigationBarTrailing) {
                    ShareLink(item: Ledger.report(events, formatter: timeFormatter), subject: Text("Blt-Logger"))
                }
            }
            .confirmationDialog("Log leeren?", isPresented: $confirmClear, titleVisibility: .visible) {
                Button("Alle \(store.state.events.count) Einträge löschen", role: .destructive) { store.clearLog() }
            } message: {
                Text("Geräte und ihre Einstufung bleiben erhalten.")
            }
        }
    }
}
