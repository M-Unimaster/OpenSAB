import Foundation
import OpenSABKit
import Testing
@testable import OpenSAB

#if DEBUG && targetEnvironment(simulator)
private extension SimulatedMotorcycle {
    func wait(_ expected: PilotState) async throws {
        for _ in 0..<200 {
            if state == expected { return }
            try await Task.sleep(for: .milliseconds(10))
        }
        try #require(state == expected)
    }
}

@MainActor
@Suite("Shared owner through the Swift framework")
struct StationarySessionTests {
    @Test func grantButtonsLossRedrawAndManualStop() async throws {
        let peer = SimulatedMotorcycle()
        let session = peer.open()
        defer { session.stop() }
        session.start()
        try await peer.wait(.waiting)
        #expect(peer.attempts == 1)
        #expect(peer.assignments == 27)
        #expect(peer.requests == 1)
        #expect(peer.frames.isEmpty)
        peer.notify(.input, [9])
        try await peer.wait(.pageA)
        peer.notify(.input, [2])
        try await peer.wait(.pageB)
        peer.notify(.input, [10])
        try await peer.wait(.honda)
        peer.notify(.input, [1])
        peer.notify(.input, [9])
        try await peer.wait(.pageA)
        #expect(peer.frames.count == 3)
        #expect(peer.rejectedOperations == 0)
        #expect(!session.retryDisplay())
        session.stop()
        session.stop()
        try await peer.wait(.stopped)
        #expect(peer.closes == 1)
        #expect(peer.listener == nil)
        #expect(peer.stopCount == 1)
    }

    @Test func singleManualRetryAfterHintDoesNotFabricateAGrant() async throws {
        let peer = SimulatedMotorcycle()
        let session = peer.open()
        defer { session.stop() }
        try await peer.wait(.waiting)
        #expect(!session.retryDisplay())
        for _ in 0..<150 where peer.state != .hint { try await Task.sleep(for: .milliseconds(100)) }
        try #require(peer.state == .hint)
        let before = peer.requests
        #expect(session.retryDisplay())
        #expect(!session.retryDisplay())
        for _ in 0..<100 where peer.requests == before { try await Task.sleep(for: .milliseconds(10)) }
        #expect(peer.requests == before + 1)
        #expect(peer.frames.isEmpty)
        peer.notify(.input, [9])
        try await peer.wait(.pageA)
        session.stop()
        try await peer.wait(.stopped)
    }

    @Test func refusedPageNeedsAnotherGrant() async throws {
        let peer = SimulatedMotorcycle()
        peer.pageStatus = 12
        let session = peer.open()
        defer { session.stop() }
        try await peer.wait(.waiting)
        peer.notify(.input, [9])
        try await peer.wait(.drawFailed)
        peer.pageStatus = 1
        peer.notify(.input, [10])
        try await peer.wait(.honda)
        peer.notify(.input, [9])
        try await peer.wait(.pageA)
        #expect(peer.frames.count == 2)
        session.stop()
        try await peer.wait(.stopped)
    }

    @Test func unavailableVerificationStopsBeforeVehicleReads() async throws {
        for (result, state) in [(VerificationOutcome.missing, PilotState.missing),
                                (.locked, .locked), (.denied, .denied), (.failed, .failed)] {
            let peer = SimulatedMotorcycle()
            peer.verification = result
            let session = peer.open()
            try await peer.wait(state)
            #expect(peer.reads == 0)
            #expect(peer.closes == 1)
            session.stop()
        }
    }

    @Test func cancellationDetachesObserverAndIgnoresLateReply() async throws {
        let peer = SimulatedMotorcycle()
        peer.verification = nil
        let session = peer.open()
        try await peer.wait(.verifying)
        session.observe(observer: nil)
        session.stop()
        for _ in 0..<200 where peer.closes == 0 { try await Task.sleep(for: .milliseconds(10)) }
        peer.reply?.finish(outcome: .verified)
        #expect(peer.state == .verifying)
        #expect(peer.closes == 1)
        #expect(peer.reads == 0)
    }

    @Test func lossDuringVerificationAndAfterGrantDoesNotRestart() async throws {
        for active in [false, true] {
            let peer = SimulatedMotorcycle()
            if !active { peer.verification = nil }
            let session = peer.open()
            defer { session.stop() }
            if active {
                try await peer.wait(.waiting)
                peer.notify(.input, [9])
                try await peer.wait(.pageA)
            } else {
                try await peer.wait(.verifying)
            }
            let old = try #require(peer.listener)
            old.disconnected()
            try await peer.wait(active ? .stopped : .failed)
            old.notification(channel: "input", bytes: Data([9]).kotlinBytes)
            peer.reply?.finish(outcome: .verified)
            session.start()
            session.stop()
            #expect(peer.attempts == 1)
            #expect(peer.closes == 1)
            #expect(peer.frames.count == (active ? 1 : 0))
            #expect(peer.listener == nil)
        }
    }

    @Test func stopBeforeOpeningDoesNotAttach() async throws {
        let peer = SimulatedMotorcycle()
        let session = peer.open()
        session.stop()
        try await peer.wait(.stopped)
        #expect(peer.attempts == 0)
        #expect(peer.closes == 1)
    }

    @Test func unexpectedProfileNeverStartsAssignment() async throws {
        let peer = SimulatedMotorcycle()
        peer.series = [0, 0]
        let session = peer.open()
        try await peer.wait(.failed)
        #expect(peer.assignments == 0)
        #expect(peer.requests == 0)
        #expect(peer.closes == 1)
        session.stop()
    }
}
#endif
