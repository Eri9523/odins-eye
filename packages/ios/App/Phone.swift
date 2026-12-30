import Foundation
import OdinCore
import Security

/** Carries the requests of the gateway. */
struct WebTransport: Transport {
    private let session: URLSession

    init() {
        let configuration = URLSessionConfiguration.ephemeral  // Chats stay on the server, not in a cache here.
        configuration.timeoutIntervalForResource = 24 * 60 * 60
        session = URLSession(configuration: configuration, delegate: NoRedirects(), delegateQueue: nil)
    }

    func data(for request: URLRequest) async throws -> (Data, status: Int) {
        let (data, response) = try await session.data(for: request)
        return (data, (response as? HTTPURLResponse)?.statusCode ?? 0)
    }

    func lines(for request: URLRequest) async throws -> (AsyncThrowingStream<String, Error>, status: Int) {
        let (bytes, response) = try await session.bytes(for: request)
        let lines = AsyncThrowingStream<String, Error> { continuation in
            let task = Task {
                do {
                    for try await line in bytes.lines { continuation.yield(line) }
                    continuation.finish()
                } catch { continuation.finish(throwing: error) }
            }
            continuation.onTermination = { _ in task.cancel() }
        }
        return (lines, (response as? HTTPURLResponse)?.statusCode ?? 0)
    }

    /** The token goes only to the address that the user wrote. */
    private final class NoRedirects: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest) async -> URLRequest? { nil }
    }
}

/** Keeps the token where only this app, on this phone, can read it. */
@MainActor
final class KeychainMemory: Memory {
    subscript(key: MemoryKey) -> String? {
        get {
            var found: CFTypeRef?
            SecItemCopyMatching(query(key).merging([kSecReturnData: true]) { $1 } as CFDictionary, &found)
            return (found as? Data).map { String(decoding: $0, as: UTF8.self) }
        }
        set {
            SecItemDelete(query(key) as CFDictionary)
            guard let newValue else { return }
            let item: [CFString: Any] = [kSecValueData: Data(newValue.utf8), kSecAttrAccessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly]
            SecItemAdd(query(key).merging(item) { $1 } as CFDictionary, nil)
        }
    }

    private func query(_ key: MemoryKey) -> [CFString: Any] {
        [kSecClass: kSecClassGenericPassword, kSecAttrService: "gateway", kSecAttrAccount: key.rawValue]
    }
}
