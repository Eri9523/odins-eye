import OdinCore
import SwiftUI

/** The talk in front, and the way to everything else. */
struct HomeView: View {
    enum Sheet: Identifiable {
        case chats, signIn, page(Attachment)

        var id: String {
            switch self {
            case .chats: "chats"
            case .signIn: "signIn"
            case .page: "page"
            }
        }
    }

    @Bindable var session: Session
    @State private var sheet: Sheet?

    var body: some View {
        NavigationStack {
            TalkView(session: session) { sheet = .page($0) }
                .safeAreaInset(edge: .bottom, spacing: 0) {
                    VStack(spacing: 8) {
                        if let request = session.approvals.current {
                            ApprovalView(request: request, isElsewhere: request.talk !== session.talk) { session.approvals.answer(request, isAllowed: $0) }
                        }
                        Composer(session: session)
                    }
                    .padding(.horizontal, 12).padding(.vertical, 8).background(Look.ground)
                }
                .background(Look.ground)
                .navigationTitle(session.talk.title.isEmpty ? "Odin's Eye" : session.talk.title)
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .topBarLeading) {
                        Button("Chats", systemImage: "list.bullet") { sheet = .chats }
                    }
                    ToolbarItem(placement: .topBarTrailing) {
                        Button("New chat", systemImage: "square.and.pencil") { session.startNew() }
                    }
                }
        }
        .sheet(item: $sheet) { shown in
            Group {
                switch shown {
                case .chats: ChatsView(session: session)
                case .signIn: NavigationStack { SignInView(session: session) { sheet = nil }.toolbar { Button("Close") { sheet = nil } } }
                case let .page(page): PageView(page: page)
                }
            }
            .foregroundStyle(Look.ink)
            .tint(Look.ice)
        }
        .onChange(of: session.isSigningIn) {
            guard session.isSigningIn else { return }
            session.isSigningIn = false
            sheet = .signIn
        }
    }
}

/** What the model wants to do on the server. Nothing runs until the user answers. */
struct ApprovalView: View {
    let request: Approvals.Request
    let isElsewhere: Bool
    let answer: (Bool) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Allow this?").font(.headline)
            if isElsewhere { Text(request.talk.title).font(.footnote).foregroundStyle(Look.soft) }
            ScrollView { Text(request.what).font(.callout.monospaced()).textSelection(.enabled).frame(maxWidth: .infinity, alignment: .leading) }
                .frame(maxHeight: 160).fixedSize(horizontal: false, vertical: true)
            HStack {
                Button("No") { answer(false) }.buttonStyle(WideButton())
                Button("Allow") { answer(true) }.buttonStyle(WideButton(isMain: true))
            }
        }
        .padding(16)
        .background(Look.panel, in: .rect(cornerRadius: 20))
        .overlay(RoundedRectangle(cornerRadius: 20).stroke(Look.ice))
        .id(request.id)
    }
}
