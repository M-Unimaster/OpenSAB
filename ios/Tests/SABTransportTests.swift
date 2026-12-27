import Foundation
import Testing
@testable import OpenSAB

@Suite("Offline Apple GATT boundaries")
struct SABTransportTests {
    private func profile() -> SABProfile {
        SABProfile(
            properties: Dictionary(uniqueKeysWithValues: SABChannel.allCases.map { ($0, $0.required) }),
            withResponse: 129, withoutResponse: 20
        )
    }

    @Test func missingRequiredFieldsAndFirmware() {
        var capabilities = profile()
        capabilities.properties[.firmware] = nil
        #expect(capabilities.missing == [.firmware])
        var missing = SABOperationGate(profile: capabilities, access: .session)
        #expect(missing.begin(.read(.status), capacity: true) == .reject(.incomplete))
        capabilities.properties[.firmware] = [.notify]
        #expect(capabilities.missing == [.firmware])
        capabilities.properties[.firmware] = [.read]
        for channel in [SABChannel.vehicleType, .category, .destination] {
            capabilities.properties[channel] = nil
        }
        capabilities.properties[.control] = [.send]
        #expect(Set(capabilities.missing) == [.vehicleType, .category, .destination, .control])
        var gate = SABOperationGate(profile: capabilities, access: .session)
        #expect(gate.begin(.read(.series), capacity: true) == .reject(.incomplete))
    }

    @Test func inspectionNeverPerformsCharacteristicOperations() {
        var gate = SABOperationGate(profile: profile(), access: .inspectOnly)
        for op in [SABOperation.read(.series), .subscribe(.input),
                   .write(.assignment, Data([3]), withResponse: false)] {
            #expect(gate.begin(op, capacity: true) == .reject(.inspection))
        }
        #expect(gate.pending == nil)
    }

    @Test func subscriptionsGateEvenTheAssignmentEndMarker() {
        var gate = SABOperationGate(profile: profile(), access: .session)
        let end = SABOperation.write(.assignment, Data([3]), withResponse: false)
        for channel in [SABChannel.control, .input, .assignment] {
            #expect(gate.begin(end, capacity: true) == .reject(.unarmed))
            #expect(gate.begin(.subscribe(channel), capacity: true) == .issue(.subscribe(channel)))
            #expect(gate.complete(.read(channel)) == false)
            #expect(!gate.isSubscribed(channel))
            #expect(gate.complete(.subscribe(channel)) == true)
        }
        #expect(gate.begin(end, capacity: false) == .wait)
        #expect(gate.begin(.read(.series), capacity: true) == .reject(.busy))
        #expect(gate.ready(capacity: false) == nil)
        #expect(!gate.acceptsNotification(.assignment))
        #expect(gate.acceptsNotification(.control))
        #expect(gate.acceptsNotification(.input))
        #expect(gate.ready(capacity: true) == end)
        #expect(gate.acceptsNotification(.assignment))
        #expect(gate.ready(capacity: true) == nil)
        #expect(gate.complete(end) == true)
        #expect(gate.complete(end) == false)
    }

    @Test func lengthAndWriteKindAreIndependent() {
        var gate = SABOperationGate(profile: profile(), access: .session)
        var synthetic = Data(repeating: 0, count: 129)
        synthetic[0] = 2
        // The entire first-pairing command would fit but is outside the paired-only pilot.
        #expect(gate.begin(.write(.security, synthetic, withResponse: true), capacity: true)
            == .reject(.unsupported))
        #expect(gate.begin(.write(.security, synthetic, withResponse: false), capacity: true)
            == .reject(.unsupported))
        #expect(gate.begin(.write(.assignment, Data([0xff]), withResponse: false), capacity: true)
            == .reject(.unsupported))
        #expect(gate.begin(.write(.control, Data([1]) + Data(repeating: 0, count: 20),
                                 withResponse: false), capacity: true) == .reject(.oversize))
        let allowed = SABOperation.write(.security, Data([1, 0]) + Data(repeating: 0, count: 16),
                                          withResponse: true)
        let caps = SABProfile(properties: profile().properties, withResponse: 17, withoutResponse: 20)
        var limited = SABOperationGate(profile: caps, access: .session)
        #expect(limited.begin(allowed, capacity: true) == .reject(.oversize))
        #expect(gate.begin(allowed, capacity: false) == .issue(allowed))
        #expect(gate.complete(allowed) == true)
    }

    @Test func lostGrantInvalidatesQueuedPageEvenAfterReentry() {
        var gate = SABOperationGate(profile: profile(), access: .session)
        for channel in [SABChannel.control, .input, .assignment] {
            _ = gate.begin(.subscribe(channel), capacity: true)
            #expect(gate.complete(.subscribe(channel)) == true)
        }
        let menu = SABOperation.write(.control, Data([1, 2]), withResponse: false)
        #expect(gate.begin(menu, capacity: true) == .reject(.unarmed))
        #expect(gate.acceptInput(Data([9])) == false)
        #expect(gate.begin(menu, capacity: false) == .wait)
        #expect(!gate.acceptsNotification(.control))
        #expect(gate.acceptInput(Data([10])) == true)
        #expect(gate.ready(capacity: true) == nil)
        #expect(gate.begin(menu, capacity: true) == .reject(.unarmed))
        #expect(gate.acceptInput(Data([9])) == false)
        #expect(gate.ready(capacity: true) == nil)
        #expect(gate.begin(menu, capacity: true) == .issue(menu))
    }

    @Test func grantCancelsUnsentRetryEvenIfHondaRegainsTheDisplay() {
        var gate = SABOperationGate(profile: profile(), access: .session)
        for channel in [SABChannel.control, .input, .assignment] {
            _ = gate.begin(.subscribe(channel), capacity: true)
            #expect(gate.complete(.subscribe(channel)) == true)
        }
        let request = SABOperation.write(.control, Data([10, 4]), withResponse: false)
        #expect(gate.begin(request, capacity: false) == .wait)
        #expect(gate.acceptInput(Data([9])) == true)
        #expect(gate.acceptInput(Data([10])) == false)
        #expect(gate.ready(capacity: true) == nil)
        #expect(gate.begin(request, capacity: true) == .reject(.unsupported))
        #expect(gate.acceptInput(Data([9])) == false)
        let menu = SABOperation.write(.control, Data([1, 5]), withResponse: false)
        #expect(gate.begin(menu, capacity: true) == .issue(menu))
    }

    @Test func retiringWhileBlockedDropsQueuedWrites() {
        var gate = SABOperationGate(profile: profile(), access: .session)
        for channel in [SABChannel.control, .input, .assignment] {
            _ = gate.begin(.subscribe(channel), capacity: true)
            #expect(gate.complete(.subscribe(channel)) == true)
        }
        let op = SABOperation.write(.control, Data([10]), withResponse: false)
        #expect(gate.begin(op, capacity: false) == .wait)
        #expect(gate.complete(op) == false)
        gate.retire()
        #expect(gate.ready(capacity: true) == nil)
        #expect(gate.pending == nil)
        #expect(!gate.isSubscribed(.input))
    }

    @Test func unexpectedValueUpdates() {
        var gate = SABOperationGate(profile: profile(), access: .session)
        #expect(gate.begin(.read(.input), capacity: true) == .reject(.unsupported))
        #expect(gate.begin(.read(.vehicleType), capacity: true) == .issue(.read(.vehicleType)))
        #expect(gate.complete(.read(.category)) == false)
        #expect(gate.pending == .read(.vehicleType))
        #expect(gate.complete(.read(.vehicleType)) == true)
    }

    @Test func retiredLinkCannotAcceptLateOrWrongCallbacks() {
        var gate = SABOperationGate(profile: profile(), access: .session)
        #expect(gate.begin(.subscribe(.assignment), capacity: false) == .issue(.subscribe(.assignment)))
        #expect(gate.complete(.subscribe(.control)) == false)
        gate.retire()
        #expect(gate.complete(.subscribe(.assignment)) == false)
        #expect(!gate.isSubscribed(.assignment))
        #expect(gate.begin(.read(.status), capacity: true) == .reject(.closed))
        #expect(gate.ready(capacity: true) == nil)
    }
}
