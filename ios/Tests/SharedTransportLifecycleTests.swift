import Foundation
import OpenSABKit
import Testing
@testable import OpenSAB

@MainActor
@Suite("Native transport callback lifetime")
struct SharedTransportLifecycleTests {
    /// Deliberately keep completions after close and allow synchronous re-entry.
    private final class Link: SelectedLink {
        var receive: ((AppleSABTransport.Event) -> Void)?
        var callbacks: [AppleSABTransport.Completion] = []
        var closes = 0

        func perform(_ op: SABOperation, completion: @escaping AppleSABTransport.Completion) {
            callbacks.append(completion)
        }

        func close(_ reason: SABLinkFailure) {
            closes += 1
            callbacks.last?(.failure(reason))
            receive?(.closed(reason))
        }
    }

    @MainActor
    private final class Listener: NSObject, @preconcurrency AppleLinkListener {
        var successes: [Int64] = []
        var failures: [Int64] = []
        var notifications = 0
        var losses = 0
        var onSuccess: (() -> Void)?

        func completed(token: Int64, bytes: KotlinByteArray) {
            successes.append(token)
            onSuccess?()
        }
        func failed(token: Int64) { failures.append(token) }
        func notification(channel: String, bytes: KotlinByteArray) { notifications += 1 }
        func disconnected() { losses += 1 }
    }

    @Test func repeatedAttachDoesNotDisconnectOrReplaceTheOwner() {
        let link = Link()
        let port = SharedPort(native: link)
        let owner = Listener()
        let other = Listener()
        port.attach(listener: owner)
        port.attach(listener: owner)
        port.attach(listener: other)
        link.receive?(.notification(.input, Data([9])))
        #expect(owner.losses == 0)
        #expect(owner.notifications == 1)
        #expect(other.losses == 1)
        #expect(other.notifications == 0)
    }

    @Test func overlapCannotReplaceOrFailTheCurrentOperation() throws {
        let link = Link()
        let port = SharedPort(native: link)
        let owner = Listener()
        port.attach(listener: owner)
        port.read(token: 1, channel: "series")
        port.read(token: 1, channel: "series")
        port.subscribe(token: 2, channel: "input")
        #expect(link.callbacks.count == 1)
        #expect(owner.failures == [2])
        let first = try #require(link.callbacks.first)
        first(.success(Data()))
        first(.failure(.failed))
        #expect(owner.successes == [1])
        #expect(owner.failures == [2])
    }

    @Test func completionCanReenterWithoutAStaleCallbackFinishingItsSuccessor() throws {
        let link = Link()
        let port = SharedPort(native: link)
        let owner = Listener()
        port.attach(listener: owner)
        owner.onSuccess = { [weak port] in port?.read(token: 3, channel: "series") }
        port.read(token: 3, channel: "series")
        let first = try #require(link.callbacks.first)
        first(.success(Data()))
        owner.onSuccess = nil
        try #require(link.callbacks.count == 2)
        first(.failure(.failed))
        #expect(owner.failures.isEmpty)
        let second = link.callbacks[1]
        second(.failure(.failed))
        second(.success(Data()))
        #expect(owner.failures == [3])
        #expect(owner.successes == [3])
    }

    @Test func nativeLossPrecedesThePendingCompletion() throws {
        let link = Link()
        let port = SharedPort(native: link)
        let owner = Listener()
        port.attach(listener: owner)
        port.read(token: 1, channel: "series")
        let callback = try #require(link.callbacks.first)
        var nativeFailure: SABLinkFailure?
        AppleSABTransport.finishRetirement(.lost, notify: link.receive) { result in
            if case let .failure(reason) = result { nativeFailure = reason }
            callback(result)
        }
        #expect(nativeFailure == .lost)
        #expect(owner.losses == 1)
        #expect(owner.failures.isEmpty)
        #expect(link.closes == 1)
    }

    @Test(arguments: [true, false])
    func closingRetiresInFlightWorkBeforeNativeReentry(unexpected: Bool) throws {
        let link = Link()
        let port = SharedPort(native: link)
        let owner = Listener()
        port.attach(listener: owner)
        port.subscribe(token: 1, channel: "input")
        let callback = try #require(link.callbacks.first)
        let event = try #require(link.receive)
        if unexpected { event(.closed(.lost)) } else { port.close() }
        port.close()
        event(.notification(.input, Data([9])))
        event(.closed(.lost))
        callback(.success(Data()))
        port.read(token: 2, channel: "series")
        #expect(link.closes == 1)
        #expect(link.callbacks.count == 1)
        #expect(owner.successes.isEmpty)
        #expect(owner.failures.isEmpty)
        #expect(owner.notifications == 0)
        #expect(owner.losses == (unexpected ? 1 : 0))
    }
}
