import Foundation
import Testing
@testable import OpenSAB

@MainActor
@Suite("Simulated service inspection")
struct InspectionTests {
    @MainActor
    private final class Probe: InspectionSession {
        var callback: (@MainActor (InspectionEvent) -> Void)?
        var selections: [UUID] = []
        var closes = 0

        func start(receive: @escaping @MainActor (InspectionEvent) -> Void) { callback = receive }
        func select(_ token: UUID) { selections.append(token) }
        func disconnect() {
            closes += 1
            // A stale event may be delivered during the close or after a replacement session starts.
            callback?(.failed(.lost))
        }
    }

    @Test func explicitSelectionAndLateEvents() {
        let first = Probe()
        let next = Probe()
        var starts = 0
        let model = InspectionModel { _ in
            starts += 1
            return starts == 1 ? first : next
        }
        let profile = SABProfile(properties: [:], withResponse: 0, withoutResponse: 0)
        let token = UUID()
        #expect(starts == 0)
        model.start(.complete)
        model.start(.complete)
        #expect(starts == 1)
        first.callback?(.candidate(token))
        first.callback?(.discovered(profile))
        model.select(UUID())
        #expect(first.selections.isEmpty)
        model.select(token)
        model.select(token)
        #expect(first.selections == [token])
        model.disconnect()
        model.disconnect()
        #expect(first.closes == 1)
        guard case .idle = model.phase else { Issue.record("Close was overwritten"); return }

        model.start(.incomplete)
        let other = UUID()
        next.callback?(.candidate(other))
        model.select(token)
        #expect(next.selections.isEmpty)
        model.select(other)
        first.callback?(.discovered(profile))
        first.callback?(.failed(.lost))
        guard case .inspecting = model.phase else { Issue.record("Old attempt changed state"); return }
        next.callback?(.discovered(profile))
        guard case .profile = model.phase else { Issue.record("Current attempt was ignored"); return }
        model.disconnect()
        #expect(next.closes == 1)
    }

    @Test func denialAllowsRetryAndOnlyMissingRequiredFieldsFail() {
        let model = InspectionModel()
        model.start(.denied)
        guard case .failed(.denied) = model.phase else { Issue.record("Expected denial"); return }
        for scenario in [InspectionScenario.incomplete, .complete] {
            model.start(scenario)
            guard case .choosing(let token) = model.phase else { Issue.record("Expected a choice"); return }
            model.select(token)
            guard case .profile(let profile) = model.phase else { Issue.record("Expected metadata"); return }
            #expect(profile.missing == (scenario == .incomplete ? [.input] : []))
            #expect(profile.withResponse == 512)
            #expect(profile.withoutResponse == 244)
            model.disconnect()
        }
    }

    @Test func powerLossDuringDiscoveryRetiresTheSelection() {
        let session = Probe()
        let model = InspectionModel { _ in session }
        model.start(.complete)
        let token = UUID()
        session.callback?(.candidate(token))
        model.select(token)
        session.callback?(.failed(.unavailable))
        session.callback?(.discovered(SABProfile(properties: [:], withResponse: 0, withoutResponse: 0)))
        guard case .failed(.unavailable) = model.phase else {
            Issue.record("A late discovery replaced a radio failure")
            return
        }
        #expect(session.closes == 1)
    }
}
