import Foundation

// What the gateway sends and receives. Its README lists the requests.

public struct Chat: Codable, Identifiable, Equatable, Sendable {
    public let id: Int
    public let title: String
}

public struct Attachment: Codable, Equatable, Sendable {
    public static let choiceType = "application/vnd.odinseye.choice+json"

    public let name: String
    public let type: String
    public let data: Data

    public init(name: String, type: String, data: Data) {
        self.name = name
        self.type = type
        self.data = data
    }

    public var isPicture: Bool { type.hasPrefix("image/") }
    public var isPage: Bool { type == "text/html" }
    public var text: String { String(decoding: data, as: UTF8.self) }
    public var choice: Choice? { type == Self.choiceType ? try? JSONDecoder().decode(Choice.self, from: data) : nil }
}

/** Options under an answer. The title of the one that the user taps is their next message. */
public struct Choice: Codable, Equatable, Sendable {
    public struct Option: Codable, Equatable, Sendable {
        public let title: String
        public let detail: String
        public let recommended: Bool
    }

    public let question: String
    public let options: [Option]
}

public struct Message: Codable, Equatable, Sendable {
    public enum Role: String, Codable, Sendable { case user, assistant, task }

    public let role: Role
    public let text: String
    public let attachment: Attachment?

    public init(role: Role, text: String, attachment: Attachment? = nil) {
        self.role = role
        self.text = text
        self.attachment = attachment
    }
}

public struct Model: Codable, Equatable, Sendable {
    public let id: String
    public let name: String
}

public struct Provider: Codable, Identifiable, Equatable, Sendable {
    public let id: String
    public let name: String
    public let models: [Model]
    public let isCustom: Bool
    public let canUseServer: Bool?  // Older gateways do not say it.

    /** Whether it also answers without choosing a model. */
    var isAlone: Bool { isCustom || id == "claude" }
}

public struct ServerState: Decodable, Sendable {
    public struct Login: Decodable, Equatable, Sendable { public let isIn: Bool }

    /** An answer in progress, for an app that started again. */
    public struct Work: Decodable, Sendable {
        public let turn: String
        public let chat: Int?
        public let texts: [String]
    }

    public var providers: [Provider] = []
    public var chats: [Chat] = []
    public var working: [Work] = []
    public var login: Login?

    public init() {}
}

/** Something that the model wants from the phone. */
public struct Call: Decodable, Equatable, Sendable {
    struct Arguments: Decodable, Equatable, Sendable { let what: String? }

    public let id: String
    public let name: String
    let arguments: Arguments
}

/** One line of an answer. */
public enum Event: Decodable, Equatable, Sendable {
    case reply(String, chat: Chat, isStopped: Bool, choice: Attachment?)
    case failed
    case noQuota
    case signedOut
    case part(String)
    case show(Attachment, caption: String)
    case delta(String, isNew: Bool)
    case steps([String], current: Int)
    case doing(String)
    case call(Call)
    case expired(String)
    case unknown

    private enum Key: String, CodingKey {
        case reply, chat, stopped, choice, error, limit, signIn, part, show, caption, delta, isNew, steps, current, doing, call, expired
    }

    public init(from decoder: Decoder) throws {
        let from = try decoder.container(keyedBy: Key.self)
        if from.contains(.reply) {
            self = .reply(
                try from.decode(String.self, forKey: .reply), chat: try from.decode(Chat.self, forKey: .chat),
                isStopped: try from.decode(Bool.self, forKey: .stopped), choice: try from.decodeIfPresent(Attachment.self, forKey: .choice)
            )
        } else if from.contains(.error) {
            self = from.contains(.signIn) ? .signedOut : from.contains(.limit) ? .noQuota : .failed
        } else if from.contains(.part) {
            self = .part(try from.decode(String.self, forKey: .part))
        } else if from.contains(.show) {
            self = .show(try from.decode(Attachment.self, forKey: .show), caption: try from.decode(String.self, forKey: .caption))
        } else if from.contains(.delta) {
            self = .delta(try from.decode(String.self, forKey: .delta), isNew: try from.decode(Bool.self, forKey: .isNew))
        } else if from.contains(.steps) {
            self = .steps(try from.decode([String].self, forKey: .steps), current: try from.decode(Int.self, forKey: .current))
        } else if from.contains(.doing) {
            self = .doing(try from.decode(String.self, forKey: .doing))
        } else if from.contains(.call) {
            self = .call(try from.decode(Call.self, forKey: .call))
        } else if from.contains(.expired) {
            self = .expired(try from.decode(String.self, forKey: .expired))
        } else {
            self = .unknown
        }
    }

    var isLast: Bool {
        switch self {
        case .reply, .failed, .noQuota, .signedOut: true
        default: false
        }
    }
}

/** What the user writes. */
public struct Draft: Equatable, Sendable {
    public var text: String
    public var attachment: Attachment?

    public init(text: String = "", attachment: Attachment? = nil) {
        self.text = text
        self.attachment = attachment
    }
}

/** A message on its way, with what this app can do. */
struct Outgoing: Encodable, Sendable {
    struct Tool: Encodable, Sendable { let name: String }

    let turn: String
    let chat: Int?
    let text: String
    let attachment: Attachment?
    let provider: String
    let model: String?
    let auto: Bool
    let tools = [Tool(name: "use_server")]
    let stream = true, keep = true, show = true, live = true, web = true
}
