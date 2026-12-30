import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
import XCTest
@testable import OdinCore

/** Plays the gateway. Each path has what it answers, in order; the last answer repeats. */
final class FakeTransport: Transport, @unchecked Sendable {
    enum Answer {
        case status(Int, String)
        case lines([String])
        /** Ends as when the connection is lost. */
        case cut([String])
        case offline
        /** Lines that wait until the test lets them go. */
        case held([String], after: [String])
    }

    private let lock = NSLock()
    private var answers: [String: [Answer]] = [:]
    private var requests: [(path: String, body: [String: Any])] = []
    private var isReleased = false

    func on(_ path: String, _ next: Answer...) { lock.withLock { answers[path] = next } }
    func release() { lock.withLock { isReleased = true } }
    func bodies(_ path: String) -> [[String: Any]] { lock.withLock { requests.filter { $0.path == path }.map(\.body) } }

    private func next(_ request: URLRequest) throws -> Answer {
        try lock.withLock {
            let path = "\(request.httpMethod ?? "") \(request.url!.path)"
            let body = request.httpBody.flatMap { try? JSONSerialization.jsonObject(with: $0) as? [String: Any] } ?? [:]
            requests.append((path, body))
            guard var left = answers[path], let first = left.first else { return .status(404, "{}") }
            if left.count > 1 { left.removeFirst(); answers[path] = left }
            if case .offline = first { throw URLError(.notConnectedToInternet) }
            return first
        }
    }

    func data(for request: URLRequest) async throws -> (Data, status: Int) {
        guard case let .status(status, text) = try next(request) else { throw URLError(.badServerResponse) }
        return (Data(text.utf8), status)
    }

    func lines(for request: URLRequest) async throws -> (AsyncThrowingStream<String, Error>, status: Int) {
        let answer = try next(request)
        if case let .status(status, _) = answer { return (AsyncThrowingStream { $0.finish() }, status) }
        return (AsyncThrowingStream { continuation in
            switch answer {
            case let .lines(lines):
                lines.forEach { continuation.yield($0) }
                continuation.finish()
            case let .cut(lines):
                lines.forEach { continuation.yield($0) }
                continuation.finish(throwing: URLError(.networkConnectionLost))
            case let .held(lines, after):
                lines.forEach { continuation.yield($0) }
                Task {
                    while !self.lock.withLock({ self.isReleased }) { try? await Task.sleep(for: .milliseconds(2)) }
                    after.forEach { continuation.yield($0) }
                    continuation.finish()
                }
            default: continuation.finish()
            }
        }, 200)
    }
}

@MainActor
final class FakeMemory: Memory {
    var values: [MemoryKey: String]
    init(_ values: [MemoryKey: String] = [.address: "https://home.test:1", .token: "t"]) { self.values = values }
    subscript(key: MemoryKey) -> String? {
        get { values[key] }
        set { values[key] = newValue }
    }
}

@MainActor
func eventually(_ what: String = "", file: StaticString = #filePath, line: UInt = #line, _ isTrue: () -> Bool) async {
    for _ in 0..<1000 {
        if isTrue() { return }
        try? await Task.sleep(for: .milliseconds(3))
    }
    XCTFail("Never: \(what)", file: file, line: line)
}

let claude = #"{"id":"claude","name":"Claude","models":[{"id":"opus","name":"Opus","photos":false}],"efforts":[],"defaultModel":"","isCustom":false,"isFree":false,"canUseServer":true}"#
let deepSeek = #"{"id":"custom1","name":"DeepSeek","models":[],"efforts":[],"defaultModel":"","isCustom":true,"isFree":false,"canUseServer":true}"#

func stateText(_ providers: [String] = [claude], isIn: Bool = true, working: String = "", chats: String = #"{"id":7,"title":"Old","updated":1.5}"#) -> String {
    #"{"providers":[\#(providers.joined(separator: ","))],"chats":[\#(chats)],"app":null,"login":{"isIn":\#(isIn),"expires":null},"working":[\#(working)]}"#
}

func replyText(_ text: String, extra: String = "") -> String { #"{"reply":"\#(text)","chat":{"id":7,"title":"T","updated":1.0},"stopped":false\#(extra)}"# }
