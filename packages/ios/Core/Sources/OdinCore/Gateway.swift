import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/** Carries requests. The app does it with URLSession, and the tests by themselves. */
public protocol Transport: Sendable {
    func data(for request: URLRequest) async throws -> (Data, status: Int)
    func lines(for request: URLRequest) async throws -> (AsyncThrowingStream<String, Error>, status: Int)
}

public enum MemoryKey: String, CaseIterable, Sendable {
    case address, token, model, auto
}

/** What this phone remembers. */
@MainActor
public protocol Memory: AnyObject {
    subscript(key: MemoryKey) -> String? { get set }
}

/** The gateway answered, so trying the same again is useless. */
public struct Refused: Error, Equatable {
    public let status: Int
}

public struct BadAddress: Error {}

/** Talks to the user's gateway. */
@MainActor
public final class Gateway {
    private let transport: Transport
    private let memory: Memory
    private let retry: Duration
    /** Called when another phone takes this one's place. */
    public var onUnpaired: () -> Void = {}

    public init(transport: Transport, memory: Memory, retry: Duration = .seconds(2)) {
        self.transport = transport
        self.memory = memory
        self.retry = retry
    }

    public var isPaired: Bool { memory[.token] != nil && memory[.address] != nil }

    /** The address as the user writes it, or as they paste it. Without encryption only this same device. */
    public static func url(from written: String) -> URL? {
        let text = written.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let parts = URLComponents(string: text.contains("://") ? text : "https://\(text)"), let host = parts.host, !host.isEmpty else { return nil }
        guard parts.scheme == "https" || parts.scheme == "http" && host == "127.0.0.1" else { return nil }
        var clean = URLComponents()
        clean.scheme = parts.scheme
        clean.host = host
        clean.port = parts.port
        return clean.url
    }

    public func pair(address: String, code: String) async throws {
        struct Sent: Encodable { let code: String }
        struct Answer: Decodable { let token: String }
        guard let url = Self.url(from: address) else { throw BadAddress() }
        memory[.address] = url.absoluteString
        let answer: Answer = try await get("POST", "/pair", Sent(code: code.trimmingCharacters(in: .whitespaces)))
        memory[.token] = answer.token
    }

    public func state() async throws -> ServerState { try await get("GET", "/state") }

    public func messages(of chat: Int) async throws -> [Message] {
        struct Answer: Decodable { let messages: [Message] }
        let answer: Answer = try await insist { try await self.get("GET", "/chats/\(chat)") }
        return answer.messages
    }

    public func delete(chat: Int) async throws { _ = try await send("DELETE", "/chats/\(chat)") }

    public func addProvider(_ provider: NewProvider) async throws -> Provider { try await get("POST", "/providers", provider) }

    public func delete(provider: String) async throws { _ = try await send("DELETE", "/providers/\(provider)") }

    /** The page where the user signs Claude in. */
    public func signIn() async throws -> URL {
        struct Answer: Decodable { let url: URL }
        let answer: Answer = try await get("POST", "/login", [String: String]())
        return answer.url
    }

    public func finishSignIn(code: String) async throws { _ = try await send("POST", "/login/code", ["code": code]) }

    func stop(turn: String) async throws { _ = try await insist { try await self.send("POST", "/stop", ["turn": turn]) } }

    /** Another message while the model works. The gateway takes it once, although it arrives twice. */
    func more(_ draft: Draft, turn: String) async throws {
        struct More: Encodable { let turn: String, id: String, text: String, attachment: Attachment? }
        let more = More(turn: turn, id: UUID().uuidString, text: draft.text, attachment: draft.attachment)
        _ = try await insist { try await self.send("POST", "/more", more) }
    }

    func answer(call: String, text: String, isError: Bool) async {
        struct Content: Encodable { let type = "text"; let text: String }
        struct Result: Encodable { let id: String, content: [Content], isError: Bool }
        let result = Result(id: call, content: [Content(text: text)], isError: isError)
        _ = try? await insist { try await self.send("POST", "/result", result) }  // Refused: nobody waits for it any more.
    }

    /** The events of an answer until it ends, also after losing the connection. `message` is nil for one that the server already has. */
    func events(turn: String, message: Outgoing?, onConnection: @escaping @MainActor (Bool) -> Void) -> AsyncThrowingStream<Event, Error> {
        struct Follow: Encodable { let turn: String, from: Int }
        return AsyncThrowingStream { continuation in
            let task = Task { @MainActor in
                var received = 0
                var first = message
                while !Task.isCancelled {
                    do {
                        let request = if let first { try self.request("POST", "/message", first) } else {
                            try self.request("POST", "/events", Follow(turn: turn, from: received))
                        }
                        let (lines, status) = try await self.transport.lines(for: request)
                        try self.check(status)
                        first = nil
                        onConnection(true)
                        for try await line in lines where !line.allSatisfy(\.isWhitespace) {
                            let event = try JSONDecoder().decode(Event.self, from: Data(line.utf8))
                            received += 1
                            continuation.yield(event)
                            if event.isLast { return continuation.finish() }
                        }
                    } catch let error as Refused {
                        return continuation.finish(throwing: error)
                    } catch {
                        // The message may have arrived or not, so it asks for the turn. A 404 then says that it did not.
                        first = nil
                        onConnection(false)
                    }
                    try? await Task.sleep(for: self.retry)
                }
                continuation.finish()
            }
            continuation.onTermination = { _ in task.cancel() }
        }
    }

    /** Repeats it while there is no connection. */
    private func insist<Answer>(_ action: () async throws -> Answer) async throws -> Answer {
        while true {
            do { return try await action() } catch let error as Refused { throw error } catch let error as DecodingError { throw error } catch {}
            try await Task.sleep(for: retry)
        }
    }

    private func get<Answer: Decodable>(_ method: String, _ path: String, _ body: (some Encodable)? = String?.none) async throws -> Answer {
        try JSONDecoder().decode(Answer.self, from: try await send(method, path, body))
    }

    private func send(_ method: String, _ path: String, _ body: (some Encodable)? = String?.none) async throws -> Data {
        let (data, status) = try await transport.data(for: try request(method, path, body))
        try check(status)
        return data
    }

    private func request(_ method: String, _ path: String, _ body: (some Encodable)?) throws -> URLRequest {
        guard let url = memory[.address].flatMap({ URL(string: $0 + path) }) else { throw BadAddress() }
        var request = URLRequest(url: url, timeoutInterval: 30)
        request.httpMethod = method
        if let token = memory[.token] { request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        if let body {
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try JSONEncoder().encode(body)
        }
        return request
    }

    private func check(_ status: Int) throws {
        if status == 401 {
            memory[.token] = nil
            onUnpaired()
        }
        guard status == 200 else { throw Refused(status: status) }
    }
}

/** A server with the Anthropic API, which the user adds with a key. */
public struct NewProvider: Encodable, Equatable, Sendable {
    public var name = "DeepSeek"
    public var url = "https://api.deepseek.com/anthropic"
    public var key = ""
    public var model = "deepseek-flash"

    public init() {}
}
