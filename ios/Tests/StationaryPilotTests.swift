#if DEBUG && targetEnvironment(simulator)
import Foundation
import OpenSABKit
import Testing
@testable import OpenSAB

@MainActor
@Suite("Stationary pilot decisions without CoreBluetooth")
struct StationaryPilotTests {
    private final class Link: PilotLink {
        var receive: ((AppleSABTransport.Event) -> Void)?
        var scans = 0
        var names: [UUID: String] = [:]
        var choices: [UUID] = []
        var handoffs = 0
        var closes = 0
        var attempt: Attempt?
        var gate: SABOperationGate?
        func startScan() { scans += 1 }
        func name(for token: UUID) -> String? { names[token] }
        func select(_ token: UUID) -> Bool {
            choices.append(token)
            return names[token] != nil
        }
        func handOff() -> (any RecoverySession)? {
            handoffs += 1
            return attempt
        }
        func close(_ reason: SABLinkFailure) {
            closes += 1
            gate?.retire()
        }
        func offer(_ name: String) -> UUID {
            let id = UUID()
            names[id] = name
            receive?(.candidate(id))
            return id
        }
    }

    private final class Attempt: RecoverySession {
        var observer: (any PilotObserver)?
        var starts = 0
        var stops = 0
        func observe(observer: (any PilotObserver)?) { self.observer = observer }
        func start() { starts += 1 }
        func stop() { stops += 1 }
        func retryDisplay() -> Bool { false }
    }

    private func profile() -> SABProfile {
        SABProfile(properties: Dictionary(uniqueKeysWithValues: SABChannel.allCases.map { ($0, $0.required) }),
                   withResponse: 512, withoutResponse: 244)
    }

    @Test func explicitInspectionAndSeparateHandoff() {
        let link = Link()
        let attempt = Attempt()
        link.attempt = attempt
        let pilot = StationaryPilot { link }
        #expect(link.scans == 0)
        pilot.scan()
        pilot.scan()
        #expect(link.scans == 1)
        _ = link.offer("Example 1")
        let second = link.offer("Example 2")
        pilot.inspect(second)
        link.receive?(.scanFinished)
        pilot.inspect(UUID())
        #expect(link.choices.isEmpty)
        pilot.inspect(second)
        #expect(link.choices == [second])
        let oldEvent = link.receive
        link.receive?(.discovered(profile()))
        #expect(link.handoffs == 0)
        pilot.startDisplayTest()
        pilot.startDisplayTest()
        oldEvent?(.closed(.lost))
        #expect(link.handoffs == 1)
        #expect(attempt.starts == 1)
        pilot.stop()
        pilot.stop()
        pilot.scan()
        #expect(attempt.stops == 1)
        #expect(link.scans == 1)
        attempt.observer?.pilotChanged(state: .stopped)
        pilot.stop()
        #expect(link.closes == 1)
    }

    @Test func stopRevokesCapacityBeforeTheOwnerFinishes() {
        let link = Link()
        let attempt = Attempt()
        link.attempt = attempt
        let pilot = StationaryPilot { link }
        pilot.scan()
        let token = link.offer("Example")
        link.receive?(.scanFinished)
        pilot.inspect(token)
        link.receive?(.discovered(profile()))
        pilot.startDisplayTest()
        var gate = SABOperationGate(profile: profile(), access: .session)
        for channel in [SABChannel.input, .control, .assignment] {
            _ = gate.begin(.subscribe(channel), capacity: true)
            #expect(gate.complete(.subscribe(channel)) == true)
        }
        let request = SABOperation.write(.control, Data([10, 4]), withResponse: false)
        #expect(gate.begin(request, capacity: false) == .wait)
        link.gate = gate
        pilot.stop()
        #expect(link.closes == 1)
        let late = link.gate?.ready(capacity: true)
        #expect(late == nil)
        #expect(link.gate?.pending == nil)
        pilot.stop()
        #expect(link.closes == 1)
        #expect(attempt.stops == 1)
        attempt.observer?.pilotChanged(state: .stopped)
        pilot.stop()
        #expect(link.closes == 1)
    }

    @Test func duplicateNamesDenialAndLateEventsCannotStartAnInspection() {
        let link = Link()
        let pilot = StationaryPilot { link }
        pilot.scan()
        let stale = link.receive
        let first = link.offer("Example")
        _ = link.offer("example ")
        link.receive?(.scanFinished)
        pilot.inspect(first)
        guard case .failed(.ambiguous) = pilot.phase else { Issue.record("Ambiguous peers"); return }
        pilot.stop()
        pilot.scan()
        stale?(.closed(.lost))
        link.receive?(.closed(.denied))
        guard case .failed(.denied) = pilot.phase else { Issue.record("Stale callback"); return }
        #expect(link.choices.isEmpty)
        #expect(link.handoffs == 0)
    }

    @Test func incompleteProfileAndMissingHandoffFailClosed() {
        for complete in [false, true] {
            let link = Link()
            let pilot = StationaryPilot { link }
            pilot.scan()
            let token = link.offer("Example")
            link.receive?(.scanFinished)
            pilot.inspect(token)
            var found = profile()
            if !complete { found.properties[.firmware] = nil }
            link.receive?(.discovered(found))
            pilot.startDisplayTest()
            #expect(link.handoffs == (complete ? 1 : 0))
            if complete {
                guard case .failed(.lost) = pilot.phase else { Issue.record("Missing handoff"); return }
            }
            pilot.stop()
            #expect(link.closes == 1)
        }
    }
}
#endif
