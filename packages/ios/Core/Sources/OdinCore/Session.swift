import Foundation
import Observation

/** What the screens show: the talk in front, the ones that go on behind it, and the user's chats and accounts. */
@MainActor
@Observable
public final class Session: TalkListener {
    public let gateway: Gateway
    public let models: Models
    public let approvals: Approvals
    public private(set) var state = ServerState()
    public private(set) var isPaired: Bool
    public private(set) var isOffline = false
    public private(set) var talk: Talk!
    public var draft = Draft()
    public var isSigningIn = false
    private var running: [Talk] = []
    /** A state that was on its way can still say that they go on. */
    private var finished: Set<String> = []

    public init(transport: Transport, memory: Memory, retry: Duration = .seconds(2)) {
        gateway = Gateway(transport: transport, memory: memory, retry: retry)
        models = Models(memory: memory)
        approvals = Approvals(gateway: gateway)
        isPaired = gateway.isPaired
        talk = Talk(gateway: gateway, listener: self)
        gateway.onUnpaired = { [weak self] in self?.isPaired = false }
    }

    public func pair(address: String, code: String) async throws {
        try await gateway.pair(address: address, code: code)
        startNew()
        isPaired = true
        await refresh()
    }

    public func refresh() async {
        guard isPaired else { return }
        do {
            state = try await gateway.state()
            models.update(state)
            isOffline = false
        } catch {
            isOffline = !(error is Refused)
            return
        }
        for work in state.working where !finished.contains(work.turn) && !running.contains(where: { $0.turn == work.turn }) { await resume(work) }
    }

    public func startNew() { talk = Talk(gateway: gateway, listener: self) }

    public func open(_ chat: Chat) async {
        if let going = running.first(where: { $0.chat == chat.id }) { return talk = going }
        let opened = Talk(gateway: gateway, listener: self, chat: chat.id, title: chat.title)
        talk = opened
        await opened.load()
    }

    public func send() {
        let sent = Draft(text: draft.text.trimmingCharacters(in: .whitespacesAndNewlines), attachment: draft.attachment)
        guard canSend else { return }
        draft = Draft()
        send(sent)
    }

    /** One of the options of an answer. */
    public func choose(_ option: Choice.Option) { send(Draft(text: option.title)) }

    public var canSend: Bool { !draft.text.allSatisfy(\.isWhitespace) && models.chosen != nil }

    public func stop() { Task { [talk] in await talk?.stop() } }

    public func delete(_ chat: Chat) async {
        do {
            try await gateway.delete(chat: chat.id)
            if talk.chat == chat.id { startNew() }
        } catch { talk.notice = .failed }
        await refresh()
    }

    public func add(_ provider: NewProvider) async throws {
        models.choose(try await gateway.addProvider(provider))
        await refresh()
    }

    public func delete(_ provider: Provider) async {
        do { try await gateway.delete(provider: provider.id) } catch { talk.notice = .failed }
        await refresh()
    }

    public func finishSignIn(code: String) async {
        do {
            try await gateway.finishSignIn(code: code)
            talk.notice = .signedIn
        } catch { talk.notice = .wrongCode }
        await refresh()
    }

    private func send(_ draft: Draft) {
        guard let option = models.chosen, let talk else { return }
        if !running.contains(where: { $0 === talk }) { running.append(talk) }
        Task { [isAuto = models.isAuto] in
            await talk.send(draft, to: option, isAuto: isAuto)
        }
    }

    private func resume(_ work: ServerState.Work) async {
        let isHere = work.chat != nil && talk.chat == work.chat
        let title = state.chats.first { $0.id == work.chat }?.title ?? ""
        let found: Talk = isHere ? talk : Talk(gateway: gateway, listener: self, chat: work.chat, title: title)
        running.append(found)
        if !isHere { await found.load() }
        if talk.isEmpty { talk = found }
        Task { await found.resume(work) }
    }

    // What a talk tells.

    func called(_ talk: Talk, _ call: Call) { approvals.ask(talk, call) }
    func expired(call: String) { approvals.forget(call) }
    func signedOut() { isSigningIn = true }

    func lost(_ talk: Talk, _ draft: Draft) {
        if talk === self.talk, self.draft == Draft() { self.draft = draft }
    }

    func ended(_ talk: Talk, turn: String) {
        finished.insert(turn)
        running.removeAll { $0 === talk }
        approvals.forget(talk)
        Task { await refresh() }
    }
}
