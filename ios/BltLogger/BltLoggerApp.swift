import SwiftUI

@main
struct BltLoggerApp: App {
    @StateObject private var store = LogStore.shared
    @StateObject private var trap = TrapService.shared

    init() {
        Notifier.shared.setUp()
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(store)
                .environmentObject(trap)
                .onAppear { trap.restore() }
        }
    }
}

struct ContentView: View {
    var body: some View {
        TabView {
            TrapView().tabItem { Label("Falle", systemImage: "antenna.radiowaves.left.and.right") }
            RadarView().tabItem { Label("Radar", systemImage: "dot.radiowaves.left.and.right") }
            DevicesView().tabItem { Label("Geräte", systemImage: "list.bullet") }
            LogView().tabItem { Label("Log", systemImage: "doc.text") }
        }
    }
}

let timeFormatter: DateFormatter = {
    let f = DateFormatter()
    f.locale = Locale(identifier: "de_DE")
    f.dateFormat = "dd.MM. HH:mm:ss"
    return f
}()
