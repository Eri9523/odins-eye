import Observation

/** What can answer, and what the user chose. */
@MainActor
@Observable
public final class Models {
    public struct Option: Identifiable, Equatable, Sendable {
        public let provider: Provider
        public let model: Model?

        public var id: String { "\(provider.id)/\(model?.id ?? "")" }
        public var label: String {
            guard let model else { return provider.name }
            return provider.isAlone ? model.name : "\(model.name) · \(provider.name)"
        }
    }

    private let memory: Memory
    public private(set) var all: [Option] = []
    private var isSignedOut = false
    private var chosenId: String?
    private var wantsAuto: Bool

    init(memory: Memory) {
        self.memory = memory
        chosenId = memory[.model]
        wantsAuto = memory[.auto] != nil
    }

    func update(_ state: ServerState) {
        isSignedOut = state.login?.isIn == false
        all = state.providers.flatMap { provider in
            (provider.isAlone ? [Option(provider: provider, model: nil)] : []) + provider.models.map { Option(provider: provider, model: $0) }
        }
    }

    public var chosen: Option? {
        all.first { $0.id == chosenId } ?? (isSignedOut ? all.first { $0.provider.isCustom } : nil) ?? all.first
    }

    public func choose(_ option: Option) {
        chosenId = option.id
        memory[.model] = option.id
    }

    func choose(_ provider: Provider) { choose(Option(provider: provider, model: nil)) }

    /** Its judge is a model of Claude, so the others always ask. */
    public var canAuto: Bool { chosen.map { !$0.provider.isCustom && $0.provider.canUseServer != false } ?? false }

    public var isAuto: Bool {
        get { canAuto && wantsAuto }
        set {
            wantsAuto = newValue
            memory[.auto] = newValue ? "yes" : nil
        }
    }
}
