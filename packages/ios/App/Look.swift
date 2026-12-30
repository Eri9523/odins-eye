import OdinCore
import SwiftUI

enum Look {
    static let ground = Color(hex: 0x0F1415)
    static let panel = Color(hex: 0x1B2324)
    static let raised = Color(hex: 0x283334)
    static let line = Color(hex: 0x334142)
    static let ink = Color(hex: 0xEEF4F3)
    static let soft = Color(hex: 0x9FB0B1)
    static let ice = Color(hex: 0x9BE3E6)
    static let bad = Color(hex: 0xF2B8A0)
}

private extension Color {
    init(hex: Int) {
        self.init(red: Double(hex >> 16) / 255, green: Double(hex >> 8 & 255) / 255, blue: Double(hex & 255) / 255)
    }
}

struct WideButton: ButtonStyle {
    var isMain = false
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .fontWeight(.semibold)
            .frame(maxWidth: .infinity, minHeight: 48)
            .foregroundStyle(isMain ? Look.ground : Look.ink)
            .background(isMain ? Look.ice : Look.raised, in: .rect(cornerRadius: 14))
            .opacity(isEnabled ? configuration.isPressed ? 0.7 : 1 : 0.4)
    }
}

extension View {
    func field() -> some View {
        padding(14).background(Look.panel, in: .rect(cornerRadius: 14)).overlay(RoundedRectangle(cornerRadius: 14).stroke(Look.line))
    }

    /** For addresses, keys and codes. */
    func plainTyping() -> some View { textInputAutocapitalization(.never).autocorrectionDisabled() }
}

extension Notice {
    var text: LocalizedStringKey {
        switch self {
        case .offline: "No connection. Trying again…"
        case .failed: "It could not answer. Try again."
        case .busy: "This chat is already being answered."
        case .noQuota: "There is no quota left for now."
        case .badFile: "This file can't be used"
        case .signedIn: "Signed in"
        case .wrongCode: "Wrong or expired code"
        }
    }
}
