import Foundation
import Observation

/** What to tell the user. The screens put the words. */
public enum Notice: Equatable, Sendable {
    case offline, failed, busy, noQuota, badFile, signedIn, wrongCode
}

@MainActor
protocol TalkListener: AnyObject {
    func called(_ talk: Talk, _ call: Call)
    func expired(call: String)
    func signedOut()
    /** The message did not arrive, so the user gets it back. */
    func lost(_ talk: Talk, _ draft: Draft)
    func ended(_ talk: Talk, turn: String)
}

/** One chat, with the answer in progress if there is one. */
@MainActor
@Observable
public final class Talk: Identifiable {
    public struct Item: Identifiable, Equatable, Sendable {
        public let id: Int
        public let message: Message
    }

    /** What the model is doing. */
    public struct Progress: Equatable, Sendable {
        public var unfinished = ""
        public var steps: [String] = []
        public var current = 0
        public var doing: String?
        public var isStopping = false
    }

    public private(set) var chat: Int?
    public private(set) var title: String
    public private(set) var items: [Item] = []
    public private(set) var progress = Progress()
    public var notice: Notice?
    private(set) var turn: String?

    @ObservationIgnored private let gateway: Gateway
    @ObservationIgnored private weak var listener: TalkListener?

    init(gateway: Gateway, listener: TalkListener, chat: Int? = nil, title: String = "") {
        self.gateway = gateway
        self.listener = listener
        self.chat = chat
        self.title = title
    }

    public var isWorking: Bool { turn != nil }
    public var isEmpty: Bool { items.isEmpty && !isWorking }

    func load() async {
        guard let chat else { return }
        do {
            let messages = try await gateway.messages(of: chat)
            items = []
            messages.forEach(add)
        } catch { notice = .failed }
    }

    /** Goes on with an answer that the server already has. */
    func resume(_ work: ServerState.Work) async {
        work.texts.forEach { add(Message(role: .user, text: $0)) }
        if title.isEmpty { title = work.texts.first ?? "" }
        turn = work.turn
        await follow(work.turn, nil)
    }

    func send(_ draft: Draft, to option: Models.Option, isAuto: Bool) async {
        add(Message(role: .user, text: draft.text, attachment: draft.attachment))
        notice = nil
        if let turn {
            if (try? await gateway.more(draft, turn: turn)) != nil { return }
            while isWorking { try? await Task.sleep(for: .milliseconds(100)) }  // It came too late, so it starts another answer.
        }
        let new = UUID().uuidString
        turn = new
        if title.isEmpty { title = String(draft.text.prefix(60)) }
        await follow(new, Outgoing(
            turn: new, chat: chat, text: draft.text, attachment: draft.attachment, provider: option.provider.id, model: option.model?.id, auto: isAuto
        ))
    }

    func stop() async {
        guard let turn else { return }
        progress.isStopping = true
        try? await gateway.stop(turn: turn)
    }

    private func follow(_ turn: String, _ message: Outgoing?) async {
        var hasEvents = false
        do {
            let events = gateway.events(turn: turn, message: message) { [weak self] isOn in
                if !isOn { self?.notice = .offline } else if self?.notice == .offline { self?.notice = nil }
            }
            for try await event in events {
                hasEvents = true
                take(event)
            }
        } catch {
            notice = (error as? Refused)?.status == 409 ? .busy : .failed
            if let message, !hasEvents {
                items.removeLast()
                listener?.lost(self, Draft(text: message.text, attachment: message.attachment))
            }
        }
        self.turn = nil
        progress = Progress()
        listener?.ended(self, turn: turn)
    }

    private func take(_ event: Event) {
        switch event {
        case let .reply(text, chat, _, choice):
            say(text, choice)
            self.chat = chat.id
            title = chat.title
        case .failed: notice = .failed
        case .noQuota: notice = .noQuota
        case .signedOut: listener?.signedOut()
        case let .part(text): say(text)
        case let .show(attachment, caption): say(caption, attachment)
        case let .delta(text, isNew): progress.unfinished = (isNew ? "" : progress.unfinished) + text
        case let .steps(steps, current): (progress.steps, progress.current) = (steps, current)
        case let .doing(doing): progress.doing = doing
        case let .call(call): listener?.called(self, call)
        case let .expired(call): listener?.expired(call: call)
        case .unknown: break
        }
    }

    private func say(_ text: String, _ attachment: Attachment? = nil) {
        if !text.isEmpty || attachment != nil { add(Message(role: .assistant, text: text, attachment: attachment)) }
        progress.unfinished = ""
    }

    private func add(_ message: Message) { items.append(Item(id: (items.last?.id ?? -1) + 1, message: message)) }
}
