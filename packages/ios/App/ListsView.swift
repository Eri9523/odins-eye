import OdinCore
import SwiftUI

struct ChatsView: View {
    let session: Session
    @State private var deleting: Chat?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                if session.state.chats.isEmpty { Text("There are no chats yet").foregroundStyle(Look.soft).listRowBackground(Look.panel) }
                ForEach(session.state.chats) { chat in
                    Button(chat.title) {
                        dismiss()
                        Task { await session.open(chat) }
                    }
                    .foregroundStyle(Look.ink)
                    .swipeActions { Button("Delete", systemImage: "trash") { deleting = chat }.tint(.red) }
                    .listRowBackground(Look.panel)
                }
                Section {
                    NavigationLink { AccountsView(session: session, close: { dismiss() }) } label: { Label("Accounts and models", systemImage: "person.crop.circle") }
                        .listRowBackground(Look.panel)
                }
            }
            .scrollContentBackground(.hidden).background(Look.ground)
            .navigationTitle("Chats").navigationBarTitleDisplayMode(.inline)
            .toolbar { Button("Close") { dismiss() } }
            .confirmationDialog("Delete this chat?", isPresented: .constant(deleting != nil), titleVisibility: .visible, presenting: deleting) { chat in
                Button("Delete", role: .destructive) {
                    deleting = nil
                    Task { await session.delete(chat) }
                }
                Button("Cancel", role: .cancel) { deleting = nil }
            } message: { Text($0.title) }
        }
        .task { await session.refresh() }
    }
}

/** The user's own accounts: Claude, and the models with an API key. */
struct AccountsView: View {
    let session: Session
    let close: () -> Void
    @State private var new = NewProvider()
    @State private var deleting: Provider?
    @State private var isBad = false
    @State private var isAdding = false

    var body: some View {
        Form {
            Section("Claude") {
                NavigationLink { SignInView(session: session, close: close) } label: {
                    HStack {
                        Text("Sign in to Claude")
                        if session.state.login?.isIn == true { Spacer(); Image(systemName: "checkmark").accessibilityLabel("Signed in") }
                    }
                }
            }
            .listRowBackground(Look.panel)
            let added = session.state.providers.filter(\.isCustom)
            if !added.isEmpty {
                Section("Models with an API key") {
                    ForEach(added) { provider in
                        HStack {
                            Text(provider.name)
                            Spacer()
                            Button("Delete", systemImage: "trash") { deleting = provider }.labelStyle(.iconOnly).foregroundStyle(Look.bad)
                        }
                    }
                }
                .listRowBackground(Look.panel)
            }
            Section {
                LabeledContent("Name") { TextField("Name", text: $new.name) }
                LabeledContent("Address") { TextField("Address", text: $new.url).keyboardType(.URL).plainTyping() }
                LabeledContent("Model") { TextField("Model", text: $new.model).plainTyping() }
                LabeledContent("API key") { SecureField("API key", text: $new.key).textContentType(.none).plainTyping() }
                Button("Add", action: add).disabled(new.key.isEmpty || isAdding)
            } header: { Text("Add a model with an API key") } footer: {
                if isBad { Text("Check the address and the key").foregroundStyle(Look.bad) }
            }
            .multilineTextAlignment(.trailing)
            .listRowBackground(Look.panel)
        }
        .scrollContentBackground(.hidden).background(Look.ground)
        .navigationTitle("Accounts and models").navigationBarTitleDisplayMode(.inline)
        .confirmationDialog("Delete this model?", isPresented: .constant(deleting != nil), titleVisibility: .visible, presenting: deleting) { provider in
            Button("Delete", role: .destructive) {
                deleting = nil
                Task { await session.delete(provider) }
            }
            Button("Cancel", role: .cancel) { deleting = nil }
        } message: { Text($0.name) }
        .task { await session.refresh() }
    }

    private func add() {
        isAdding = true
        isBad = false
        Task {
            do {
                try await session.add(new)
                close()
            } catch { isBad = true }
            isAdding = false
        }
    }
}

/** The password only goes to Claude's own page, in the browser. */
struct SignInView: View {
    let session: Session
    let close: () -> Void
    @State private var page: URL?
    @State private var hasFailed = false
    @State private var isFinishing = false
    @State private var code = ""

    var body: some View {
        VStack(spacing: 16) {
            if let page {
                Text("Sign in with your account on Claude's page and paste here the code that it gives you.").foregroundStyle(Look.soft)
                Link("Open Claude's page", destination: page).buttonStyle(WideButton())
                TextField("Code", text: $code).plainTyping().field()
                Button("Finish") {
                    isFinishing = true
                    Task {
                        await session.finishSignIn(code: code.trimmingCharacters(in: .whitespacesAndNewlines))
                        close()
                    }
                }
                .buttonStyle(WideButton(isMain: true)).disabled(code.isEmpty || isFinishing)
            } else if hasFailed {
                Text("It could not answer. Try again.").foregroundStyle(Look.bad)
            } else {
                ProgressView("Getting the page…")
            }
            Spacer()
        }
        .padding(24).frame(maxWidth: .infinity).background(Look.ground)
        .navigationTitle("Sign in to Claude").navigationBarTitleDisplayMode(.inline)
        .task {
            do { page = try await session.gateway.signIn() } catch { hasFailed = true }
        }
    }
}
