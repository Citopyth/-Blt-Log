import BltCore
import SwiftUI

struct TrapView: View {
    @EnvironmentObject private var trap: TrapService
    @EnvironmentObject private var store: LogStore

    private var hits: [LogEvent] { store.state.events.filter { $0.kind.isTrapHit }.prefix(50).map { $0 } }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Toggle("Falle scharf", isOn: Binding(
                        get: { trap.armed },
                        set: { $0 ? trap.arm() : trap.disarm() }
                    ))
                    LabeledContent("Status", value: trap.status)
                    if trap.armed {
                        LabeledContent("Treffer seit Start", value: "\(trap.hitsThisRun)")
                    }
                } footer: {
                    Text("Dein iPhone gibt sich als verwundbares Gerät mit seriellem UART-Dienst aus. Normale Geräte ignorieren es; wer es ausliest, abonniert oder Daten sendet, sucht gezielt nach Opfern und wird protokolliert.")
                }

                Section {
                    TextField("Ködername", text: $trap.baitName)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .onSubmit { trap.saveBaitName() }
                    Button("Ködernamen übernehmen") { trap.saveBaitName() }
                    Toggle("Bildschirm wach halten", isOn: $trap.keepAwake)
                } header: {
                    Text("Köder")
                } footer: {
                    Text("iOS sendet den Ködernamen nur, solange die App im Vordergrund ist. Im Hintergrund bleibt die Falle erreichbar, ist aber für Nicht-Apple-Scanner fast unsichtbar. Für einen echten Einsatz (Zug, Café) die App offen lassen und „Bildschirm wach halten“ nutzen.")
                }

                Section("Treffer") {
                    if hits.isEmpty {
                        Text("Noch niemand in die Falle getappt.").foregroundStyle(.secondary)
                    }
                    ForEach(hits) { event in
                        VStack(alignment: .leading, spacing: 2) {
                            Text("\(event.suspicious ? "🚨" : "ℹ️") \(event.name)").bold()
                            Text("\(event.kind.label) · \(timeFormatter.string(from: event.time))").font(.caption)
                            if !event.note.isEmpty { Text(event.note).font(.caption).foregroundStyle(.secondary) }
                        }
                    }
                }

                Section {
                    Text("Grenzen: iOS verbirgt Bluetooth-Adressen. Ein Gerät wird über eine Kennung erkannt, die iOS nur für diese App vergibt; sie identifiziert keine Person. Die Falle sammelt Hinweise, sie wehrt nichts aktiv ab.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
            }
            .navigationTitle("🪤 Falle")
        }
    }
}
