import Foundation
import Observation
import OpenSABKit

@MainActor
protocol RecoverySession: AnyObject {
    func observe(observer: (any PilotObserver)?)
    func start()
    func stop()
    func retryDisplay() -> Bool
}

extension StationarySession: RecoverySession {}

/// The caller binds an ephemeral selection to one peer. Only its explicit positive
/// restoration event may consume a loss ticket. Cold launch never recovers a link.
@MainActor @Observable
final class SessionRecovery {
    typealias Ticket = PilotTicket

    private(set) var phase: PilotState = .ready
    private(set) var ticket: Ticket?
    private(set) var isEstablished = false
    private(set) var restarted = false
    var isRunning: Bool { generation != nil }

    private let makeSession: @MainActor (UUID) -> (any RecoverySession)?
    private let now: @MainActor () -> ContinuousClock.Instant
    private var generation: UUID?
    private var selection: UUID?
    private let policy = PilotRecovery()
    private let origin: ContinuousClock.Instant
    @ObservationIgnored private var current: (any RecoverySession)?

    init(now: @escaping @MainActor () -> ContinuousClock.Instant = { .now },
         makeSession: @escaping @MainActor (UUID) -> (any RecoverySession)?) {
        origin = now()
        self.now = now
        self.makeSession = makeSession
    }

    isolated deinit {
        current?.observe(observer: nil)
        current?.stop()
    }

    func start(selection: UUID) {
        guard policy.start() else { return }
        self.selection = selection
        open(selection)
    }

    func stop() {
        retire(stopOwner: policy.stop())
    }

    func setForeground(_ active: Bool) {
        policy.foreground(active: active)
        refresh()
    }

    func setRadioAvailable(_ available: Bool) {
        let stopOwner = policy.radio(available: available)
        if !available { retire(stopOwner: stopOwner) }
    }

    private func retire(stopOwner: Bool) {
        selection = nil
        refresh()
        guard stopOwner else { return }
        phase = .stopping
        current?.stop()
    }

    @discardableResult
    func retryDisplay() -> Bool {
        guard phase == .hint, policy.interactive else { return false }
        return current?.retryDisplay() ?? false
    }

    /// The selection never crosses the framework boundary. The shared policy checks
    /// the opaque evidence against this owner and the time of the original loss.
    func restore(_ evidence: Ticket, selection: UUID) {
        guard self.selection == selection else { return }
        if policy.present(evidence: evidence, nanos: elapsedNanos) {
            open(selection)
        } else {
            refresh()
        }
    }

    private var elapsedNanos: Int64 {
        let elapsed = origin.duration(to: now()).components
        guard elapsed.seconds >= 0, elapsed.attoseconds >= 0 else { return -1 }
        // ContinuousClock is nanosecond-based. Keep the 30-second boundary exact.
        return elapsed.seconds * 1_000_000_000 + elapsed.attoseconds / 1_000_000_000
    }

    private func refresh() {
        ticket = policy.ticket
        isEstablished = policy.established
        restarted = policy.restarted
    }

    private func open(_ token: UUID) {
        let id = UUID()
        generation = id
        refresh()
        phase = .starting
        guard let session = makeSession(token) else {
            selection = nil
            receive(.failed, from: id)
            return
        }
        current = session
        let observer = RecoveryObserver { [weak self] state in
            self?.receive(state, from: id)
        }
        session.observe(observer: observer)
        guard generation == id else { return }
        guard selection == token, phase != .stopping else { return session.stop() }
        session.start()
    }

    private func receive(_ state: PilotState, from id: UUID) {
        guard generation == id else { return }
        let transition = policy.receive(state: state, nanos: elapsedNanos)
        guard transition != .ignore else { return }
        if transition == .closed || transition == .reopen {
            // Terminal state is published after KMP teardown and native link retirement.
            generation = nil
            current?.observe(observer: nil)
            current = nil
        }
        refresh()
        phase = state
        if transition == .reopen, let selection { open(selection) }
    }
}

/// KMP delivers callbacks on its main dispatcher. Each attempt gets its own observer.
@MainActor
private final class RecoveryObserver: NSObject, @preconcurrency PilotObserver {
    private let receive: @MainActor (PilotState) -> Void

    init(_ receive: @escaping @MainActor (PilotState) -> Void) {
        self.receive = receive
    }

    func pilotChanged(state: PilotState) { receive(state) }
}
