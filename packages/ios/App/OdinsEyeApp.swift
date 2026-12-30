import OdinCore
import SwiftUI

@main
struct OdinsEyeApp: App {
    @State private var session = Session(transport: WebTransport(), memory: KeychainMemory())
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            Group {
                if session.isPaired { HomeView(session: session) } else { PairingView(session: session) }
            }
            .foregroundStyle(Look.ink)
            .tint(Look.ice)
            .preferredColorScheme(.dark)
            .environment(\.openURL, OpenURLAction { ["https", "http", "mailto"].contains($0.scheme) ? .systemAction : .discarded })
        }
        .onChange(of: phase, initial: true) {
            if phase == .active { Task { await session.refresh() } }
        }
    }
}
