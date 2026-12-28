import Foundation
import OpenSABKit
import Security
import Testing
@testable import OpenSAB

/// Synthetic #56 fixtures only. No Keychain operations or Bluetooth manager.
@MainActor
@Suite("Paired verification boundary")
struct PairedVerificationTests {
    private static let key = Data(0..<16)
    private static let answer = Data([
        1, 0, 0x2B, 0x88, 0xB1, 0x3F, 0x99, 0xE6, 0xFE, 0x6F, 0x65, 0xEE, 0x92, 0x34, 0x9C, 0xBA, 0x70, 0x95
    ])

    @MainActor
    private final class Probe {
        var status = Data([1])
        var answers = [PairedVerificationTests.answer]
        var reads = 0
        var writes = 0
        var lookups = 0
        var failure: PairedCredential.Failure?
        var frozen: SABChannel?
        var delayed: AppleSABTransport.Completion?
        var results = [VerificationOutcome]()
        var failWrite = false
        var duplicate = false

        lazy var verifier = PairedVerifier(perform: { [unowned self] operation, done in
            if frozen == operation.channel {
                delayed = done
                return
            }
            switch operation {
            case .read(.status): done(.success(status))
            case .write(.security, let bytes, true) where bytes.count == 18 && bytes.starts(with: [1, 0]):
                writes += 1
                done(failWrite ? .failure(.lost) : .success(bytes))
            case .read(.source):
                reads += 1
                done(answers.isEmpty ? .failure(.lost) : .success(answers.removeFirst()))
            default:
                Issue.record("Unexpected operation during paired verification")
                done(.failure(.failed))
            }
            if duplicate { done(.failure(.failed)) }
        }, load: { [unowned self] in
            lookups += 1
            if let failure { throw failure }
            return PairedVerificationTests.key
        })

        func begin() { verifier.start { [weak self] in self?.results.append($0) } }

        func wait(until predicate: () -> Bool) async throws {
            for _ in 0..<100 {
                if predicate() { return }
                try await Task.sleep(for: .milliseconds(5))
            }
            try #require(predicate())
        }
    }

    @Test func existingWireVectors() throws {
        let bytes = Array(Self.key)
        let request = try PairedCompatibility.validation(bytes)
        let matches = request.map { String(format: "%02X", $0) }.joined() == "0100DB4BC948F1988C0B82D74D332F9F2275"
        #expect(matches)
        #expect(try PairedCompatibility.verify(Array(Self.answer), key: bytes) == 42)
        let unpadded = try PairedCompatibility.aes([1, 42] + [UInt8](repeating: 0, count: 14), key: bytes, padding: false)
        #expect(try PairedCompatibility.verify([1, 0] + unpadded, key: bytes) == 42)
        #expect(PairedCompatibility.crc(Array("123456789".utf8)) == [0x3D, 0xBB])
    }

    @Test func storageStatusClassificationUsesNoRealItems() throws {
        for (status, failure) in [(errSecItemNotFound, PairedCredential.Failure.missing),
                                  (errSecInteractionNotAllowed, .locked), (errSecMissingEntitlement, .denied),
                                  (errSecAuthFailed, .denied), (errSecUserCanceled, .denied),
                                  (errSecDecode, .invalid), (errSecSuccess, .invalid)] {
            do {
                _ = try PairedCredential.decode(status, item: Data([0]))
                Issue.record("Unexpected stored credential")
            } catch let error as PairedCredential.Failure {
                #expect(error == failure)
            }
        }
        let count = try PairedCredential.decode(errSecSuccess, item: Self.key).count
        #expect(count == 16)
    }

    @Test func unpairedOrUnknownStatusNeverLoadsOrWrites() {
        for status in [Data([0]), Data(), Data([2]), Data([1, 0])] {
            let probe = Probe()
            probe.status = status
            probe.begin()
            #expect(probe.results == [status == Data([0]) ? .missing : .failed])
            #expect(probe.lookups == 0)
            #expect(probe.writes == 0)
        }
    }

    @Test func unavailableStorageNeverTriggersExchange() async throws {
        for (failure, state) in [(PairedCredential.Failure.missing, VerificationOutcome.missing),
                                 (.locked, .locked), (.denied, .denied), (.invalid, .failed)] {
            let probe = Probe()
            probe.failure = failure
            probe.begin()
            try await probe.wait { !probe.results.isEmpty }
            #expect(probe.results == [state])
            #expect(probe.writes == 0)
            #expect(probe.lookups == 1)
        }
    }

    @Test func duplicateCallbacksCannotCompleteAnotherOperation() async throws {
        let probe = Probe()
        probe.duplicate = true
        probe.begin()
        try await probe.wait { !probe.results.isEmpty }
        #expect(probe.results == [.verified])
        #expect(probe.lookups == 1)
        #expect(probe.reads == 1)
        #expect(probe.writes == 1)
        probe.begin()
        #expect(probe.results == [.verified, .failed])
        #expect(probe.writes == 1)
    }

    @Test func retriesOnlyOneMalformedReplyAndNeverRejectionOrTransportLoss() async throws {
        let rejected = try PairedCompatibility.aes([0, 0, 0, 0, 0], key: Array(Self.key))
        for (answers, result, reads) in [
            ([Data(), Self.answer], VerificationOutcome.verified, 2),
            ([Data(), Data(), Self.answer], .failed, 2),
            ([Data([1, 0] + rejected), Self.answer], .failed, 1),
            ([], .failed, 1)
        ] {
            let probe = Probe()
            probe.answers = answers
            probe.begin()
            try await probe.wait { !probe.results.isEmpty }
            #expect(probe.results == [result])
            #expect(probe.reads == reads)
            #expect(probe.writes == reads)
        }
        let probe = Probe()
        probe.failWrite = true
        probe.begin()
        try await probe.wait { !probe.results.isEmpty }
        #expect(probe.results == [.failed])
        #expect(probe.reads == 0)
    }

    @Test func dismissedDuringStorageLookupCannotWriteWhenLookupReturns() async throws {
        let probe = Probe()
        var pending: CheckedContinuation<Data, Never>?
        var returned = false
        let verifier = PairedVerifier(perform: { operation, complete in
            guard operation == .read(.status) else {
                Issue.record("Unexpected operation after cancelled credential lookup")
                return
            }
            complete(.success(Data([1])))
        }, load: {
            let item = await withCheckedContinuation { pending = $0 }
            returned = true
            return item
        })
        verifier.start { probe.results.append($0) }
        try await probe.wait { pending != nil }
        verifier.cancel()
        pending?.resume(returning: Self.key)
        try await probe.wait { returned }
        #expect(probe.results == [.failed])
    }

    @Test func cancelIgnoresDelayedOperations() async throws {
        for channel in [SABChannel.status, .security, .source] {
            let probe = Probe()
            probe.frozen = channel
            probe.begin()
            try await probe.wait { probe.delayed != nil }
            let delayed = try #require(probe.delayed)
            probe.verifier.cancel()
            probe.verifier.cancel()
            delayed(.success(channel == .status ? Data([1]) : Self.answer))
            #expect(probe.results == [.failed])
            #expect(probe.reads == 0)
        }
    }

    #if DEBUG && targetEnvironment(simulator)
    @Test func onlyAVerifiedNativeOutcomeAllowsSharedAssignment() async throws {
        for paired in [false, true] {
            let probe = Probe()
            if !paired { probe.failure = .locked }
            let peer = SimulatedMotorcycle()
            let session = StationarySession(port: peer, verifier: probe.verifier, withResponse: 512, withoutResponse: 244)
            session.observe(observer: peer)
            session.start()
            defer { session.stop() }
            try await probe.wait { peer.state == (paired ? .waiting : .locked) }
            #expect(peer.assignments == (paired ? 27 : 0))
            #expect(peer.frames.isEmpty)
            #expect(probe.writes == (paired ? 1 : 0))
            #expect(peer.attempts == 0)
            session.stop()
            try await probe.wait { peer.closes == 1 }
        }
    }
    #endif
}
