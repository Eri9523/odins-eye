import OdinCore
import SwiftUI

/** The first screen, until this phone has the server's code. */
struct PairingView: View {
    let session: Session
    @State private var address = ""
    @State private var code = ""
    @State private var problem: LocalizedStringKey?
    @State private var isPairing = false

    var body: some View {
        ScrollView {
            VStack(spacing: 16) {
                Image("Tree").resizable().frame(width: 120, height: 120).accessibilityHidden(true)
                Text("Pair with your server").font(.title2.bold())
                Text("Type the address of your server and the 8-digit code that it gives.")
                    .foregroundStyle(Look.soft).multilineTextAlignment(.center)
                TextField("Address", text: $address).keyboardType(.URL).textContentType(.URL).plainTyping().field()
                TextField("Code", text: $code).keyboardType(.numberPad).textContentType(.oneTimeCode).field()
                if let problem { Text(problem).foregroundStyle(Look.bad) }
                Button("Pair", action: pair).buttonStyle(WideButton(isMain: true)).disabled(address.isEmpty || code.isEmpty || isPairing)
            }
            .padding(24)
        }
        .scrollDismissesKeyboard(.interactively)
        .background(Look.ground)
    }

    private func pair() {
        isPairing = true
        problem = nil
        Task {
            do { try await session.pair(address: address, code: code) } catch is Refused {
                problem = "Wrong or expired code"
            } catch is BadAddress {
                problem = "Check the address"
            } catch { problem = "The server does not answer. Check the address, and that Tailscale is on." }
            isPairing = false
        }
    }
}
