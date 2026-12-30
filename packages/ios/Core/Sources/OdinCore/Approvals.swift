import Observation

/** What the models want to do on the server and the user has to allow, one at a time. */
@MainActor
@Observable
public final class Approvals {
    public struct Request: Identifiable {
        public let id: String
        public let what: String
        public let talk: Talk
    }

    @ObservationIgnored private let gateway: Gateway
    private var waiting: [Request] = []

    init(gateway: Gateway) { self.gateway = gateway }

    public var current: Request? { waiting.first }

    func ask(_ talk: Talk, _ call: Call) {
        guard call.name == "use_server", let what = call.arguments.what else {
            Task { await gateway.answer(call: call.id, text: "This tool is not available", isError: true) }
            return
        }
        waiting.append(Request(id: call.id, what: what, talk: talk))
    }

    public func answer(_ request: Request, isAllowed: Bool) {
        guard waiting.contains(where: { $0.id == request.id }) else { return }
        forget(request.id)
        Task { await gateway.answer(call: request.id, text: isAllowed ? "Allowed" : "The user said no", isError: !isAllowed) }
    }

    func forget(_ id: String) { waiting.removeAll { $0.id == id } }
    func forget(_ talk: Talk) { waiting.removeAll { $0.talk === talk } }
}
