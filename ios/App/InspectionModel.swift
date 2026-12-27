import Foundation
import Observation

enum InspectionScenario { case complete, incomplete, denied }

/// Discovery metadata only. There is deliberately no read, subscribe, write or session API.
@MainActor
protocol InspectionSession: AnyObject {
    func start(receive: @escaping @MainActor (InspectionEvent) -> Void)
    func select(_ token: UUID)
    func disconnect()
}

enum InspectionEvent {
    case candidate(UUID)
    case discovered(SABProfile)
    case failed(SABLinkFailure)
}

@MainActor @Observable
final class InspectionModel {
    enum Phase {
        case idle, searching, choosing(UUID), inspecting, profile(SABProfile), failed(SABLinkFailure)
    }

    private(set) var phase: Phase = .idle
    @ObservationIgnored private var attempt: UUID?
    @ObservationIgnored private var session: (any InspectionSession)?
    private let makeSession: @MainActor (InspectionScenario) -> any InspectionSession

    init(makeSession: @escaping @MainActor (InspectionScenario) -> any InspectionSession = { SimulatedInspection($0) }) {
        self.makeSession = makeSession
    }

    func start(_ scenario: InspectionScenario) {
        guard session == nil else { return }
        let id = UUID()
        let next = makeSession(scenario)
        session = next
        attempt = id
        phase = .searching
        next.start { [weak self] event in
            guard let self, self.attempt == id else { return }
            switch (self.phase, event) {
            case (.searching, .candidate(let token)):
                self.phase = .choosing(token)
            case (.inspecting, .discovered(let profile)):
                self.phase = .profile(profile)
            case (_, .failed(let reason)):
                self.retire(as: .failed(reason))
            default:
                break
            }
        }
    }

    func select(_ token: UUID) {
        guard case .choosing(let offered) = phase, token == offered else { return }
        phase = .inspecting
        session?.select(token)
    }

    func disconnect() { retire(as: .idle) }

    private func retire(as final: Phase) {
        // Invalidate before disconnect, which may itself deliver a final callback.
        attempt = nil
        let previous = session
        session = nil
        phase = final
        previous?.disconnect()
    }
}

@MainActor
private final class SimulatedInspection: InspectionSession {
    private let scenario: InspectionScenario
    private var selection = SABSelection()
    private var receive: (@MainActor (InspectionEvent) -> Void)?

    init(_ scenario: InspectionScenario) { self.scenario = scenario }

    func start(receive: @escaping @MainActor (InspectionEvent) -> Void) {
        self.receive = receive
        if scenario == .denied {
            receive(.failed(.denied))
        } else if let token = selection.offer(UUID()) {
            receive(.candidate(token))
        }
    }

    func select(_ token: UUID) {
        guard selection.select(token) != nil else { return }
        var fields = Dictionary(uniqueKeysWithValues: SABChannel.allCases.map { ($0, $0.required) })
        if scenario == .incomplete { fields[.input] = nil }
        receive?(.discovered(SABProfile(properties: fields, withResponse: 512, withoutResponse: 244)))
    }

    func disconnect() { receive = nil }
}
