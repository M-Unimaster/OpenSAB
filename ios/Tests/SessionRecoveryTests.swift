import Foundation
import OpenSABKit
import Testing
@testable import OpenSAB

@MainActor
@Suite("One-shot restoration after shared session teardown")
struct SessionRecoveryTests {
    @MainActor
    private final class Attempt: RecoverySession {
        var observer: (any PilotObserver)?
        var starts = 0
        var stops = 0

        func observe(observer: (any PilotObserver)?) {
            self.observer = observer
            observer?.pilotChanged(state: .ready)
        }
        func start() { starts += 1 }
        func stop() { stops += 1 }
        func retryDisplay() -> Bool { true }
        func send(_ state: PilotState) { observer?.pilotChanged(state: state) }
    }

    @MainActor
    private final class Rig {
        let selection = UUID()
        var clock = ContinuousClock.now
        var attempts = [Attempt]()
        lazy var host = SessionRecovery(now: { [unowned self] in self.clock }) { [unowned self] id in
            guard id == self.selection else { return nil }
            let attempt = Attempt()
            self.attempts.append(attempt)
            return attempt
        }

        func lose() throws -> SessionRecovery.Ticket {
            host.start(selection: selection)
            let first = try #require(attempts.first)
            first.send(.waiting)
            first.send(.stopping)
            return try #require(host.ticket)
        }
    }

    @Test func evidenceDuringTeardownWaitsForTerminalAndCanOnlyRestartOnce() throws {
        let rig = Rig()
        let host = rig.host
        let evidence = try rig.lose()
        let old = try #require(rig.attempts.first)
        let stale = try #require(old.observer)
        host.restore(evidence, selection: UUID())
        #expect(host.ticket == evidence)
        host.restore(evidence, selection: rig.selection)
        host.restore(evidence, selection: rig.selection)
        host.start(selection: rig.selection)
        #expect(rig.attempts.count == 1)
        old.send(.stopped)
        try #require(rig.attempts.count == 2)
        #expect(old.observer == nil)
        #expect(rig.attempts.map(\.starts) == [1, 1])
        let fresh = rig.attempts[1]
        fresh.send(.pageA)
        stale.pilotChanged(state: .failed)
        stale.pilotChanged(state: .stopped)
        #expect(host.isEstablished && host.phase == .pageA && host.restarted)
        fresh.send(.stopping)
        fresh.send(.stopped)
        host.restore(evidence, selection: rig.selection)
        #expect(host.ticket == nil && !host.isRunning)
        #expect(rig.attempts.count == 2)
    }

    @Test func manualStopAndRadioLossCancelEvenAcceptedRestoration() throws {
        for radioLoss in [true, false] {
            let rig = Rig()
            let evidence = try rig.lose()
            rig.host.restore(evidence, selection: rig.selection)
            if radioLoss {
                rig.host.setRadioAvailable(false)
                rig.host.setRadioAvailable(true)
            } else {
                rig.host.stop()
            }
            rig.attempts[0].send(.stopped)
            rig.host.restore(evidence, selection: rig.selection)
            #expect(rig.host.ticket == nil && !rig.host.isRunning)
            #expect(rig.attempts.count == 1)
        }
    }

    @Test func activeStopIsIdempotentAndCannotTriggerRecovery() throws {
        let rig = Rig()
        rig.host.start(selection: rig.selection)
        rig.host.start(selection: UUID())
        let peer = try #require(rig.attempts.first)
        peer.send(.hint)
        #expect(rig.host.retryDisplay())
        rig.host.setForeground(false)
        #expect(!rig.host.retryDisplay())
        #expect(peer.stops == 0)
        rig.host.setForeground(true)
        rig.host.stop()
        rig.host.stop()
        peer.send(.stopping)
        peer.send(.pageA)
        #expect(rig.host.phase == .stopping)
        peer.send(.stopped)
        #expect(peer.stops == 1)
        #expect(!rig.host.isRunning && !rig.host.isEstablished && rig.host.ticket == nil)
    }

    @Test func failedSetupAndUnknownPresenceNeverStartAnAttempt() throws {
        let rig = Rig()
        rig.host.start(selection: rig.selection)
        let first = try #require(rig.attempts.first)
        first.send(.verifying)
        first.send(.stopping)
        first.send(.failed)
        #expect(rig.host.phase == .failed && rig.host.ticket == nil)
        rig.host.start(selection: rig.selection)
        let next = try #require(rig.attempts.last)
        next.send(.pageA)
        next.send(.stopping)
        next.send(.stopped)
        #expect(rig.host.ticket != nil)
        #expect(rig.attempts.count == 2)
        #expect(!rig.host.isRunning)
        let unavailable = SessionRecovery { _ in nil }
        unavailable.start(selection: UUID())
        #expect(unavailable.phase == .failed && !unavailable.isRunning)
    }

    @Test func expiryAfterTeardownNeedsANewManualStart() throws {
        let rig = Rig()
        let ticket = try rig.lose()
        rig.attempts[0].send(.stopped)
        rig.clock += .seconds(30)
        rig.host.restore(ticket, selection: rig.selection)
        #expect(rig.host.ticket == nil && rig.attempts.count == 1)
        rig.host.start(selection: rig.selection)
        #expect(rig.attempts.count == 2 && !rig.host.restarted)
    }

    @Test func expiredBackgroundOrPreviousLaunchEvidenceIsDiscarded() throws {
        for expire in [true, false] {
            let rig = Rig()
            let evidence = try rig.lose()
            let cold = Rig()
            cold.host.restore(evidence, selection: cold.selection)
            #expect(cold.attempts.isEmpty)
            rig.host.restore(evidence, selection: rig.selection)
            if expire {
                rig.clock += .seconds(30)
            } else {
                rig.host.setForeground(false)
                rig.host.setForeground(true)
            }
            rig.attempts[0].send(.stopped)
            rig.host.restore(evidence, selection: rig.selection)
            #expect(rig.attempts.count == 1)
            #expect(!rig.host.isRunning && rig.host.ticket == nil)
        }
    }

    @Test func aReplacedLossFromTheSameSelectionCannotSpendTheFreshTicket() throws {
        let rig = Rig()
        let old = try rig.lose()
        let previous = try #require(rig.attempts.first)
        let stale = try #require(previous.observer)
        previous.send(.stopped)
        rig.host.start(selection: rig.selection)
        let next = try #require(rig.attempts.last)
        next.send(.pageB)
        next.send(.stopping)
        let fresh = try #require(rig.host.ticket)
        stale.pilotChanged(state: .failed)
        next.send(.stopped)
        rig.host.restore(old, selection: rig.selection)
        #expect(rig.host.ticket == fresh && rig.attempts.count == 2)
        rig.clock += .seconds(30) - .nanoseconds(1)
        rig.host.restore(fresh, selection: rig.selection)
        #expect(rig.host.restarted && rig.attempts.count == 3)
        #expect(rig.host.ticket == nil && !rig.host.isEstablished)
    }

    @Test func failedRecoveryCreationReleasesTheOwnerForAManualStart() throws {
        var attempts = [Attempt]()
        var calls = 0
        let host = SessionRecovery { _ in
            calls += 1
            if calls == 2 { return nil }
            let attempt = Attempt()
            attempts.append(attempt)
            return attempt
        }
        let selection = UUID()
        host.start(selection: selection)
        let first = try #require(attempts.first)
        first.send(.waiting)
        first.send(.stopping)
        first.send(.stopped)
        let offer = try #require(host.ticket)
        host.restore(offer, selection: selection)
        #expect(host.phase == .failed && host.ticket == nil && !host.isRunning)
        host.start(selection: selection)
        #expect(attempts.map(\.starts) == [1, 1])
        #expect(host.isRunning && !host.restarted)
    }

    #if DEBUG && targetEnvironment(simulator)
    @Test func sharedOwnerRestartsOnlyAfterFreshSimulatedPeerEvidence() async throws {
        var peers = [SimulatedMotorcycle]()
        let id = UUID()
        let host = SessionRecovery { selection in
            guard selection == id else { return nil }
            let peer = SimulatedMotorcycle()
            peers.append(peer)
            return StationarySession(port: peer, verifier: peer, withResponse: 512, withoutResponse: 244)
        }
        defer { host.stop() }
        func wait(_ phase: PilotState) async throws {
            for _ in 0..<300 {
                if host.phase == phase { return }
                try await Task.sleep(for: .milliseconds(10))
            }
            try #require(host.phase == phase)
        }

        host.start(selection: id)
        try await wait(.waiting)
        let first = try #require(peers.first)
        first.notify(.input, [9])
        try await wait(.pageA)
        let stale = try #require(first.listener)
        stale.disconnected()
        try await wait(.stopped)
        #expect(first.closes == 1 && peers.count == 1)
        let evidence = try #require(host.ticket)
        host.restore(evidence, selection: id)
        try await wait(.waiting)
        try #require(peers.count == 2)
        #expect(peers[1].frames.isEmpty && peers[1].assignments == 27)
        stale.disconnected()
        stale.notification(channel: "input", bytes: Data([9]).kotlinBytes)
        #expect(host.phase == .waiting)
        peers[1].notify(.input, [9])
        try await wait(.pageA)
        host.stop()
        try await wait(.stopped)
        #expect(host.ticket == nil && peers[1].closes == 1)
    }
    #endif
}
