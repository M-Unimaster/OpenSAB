import Foundation
import OpenSABKit
import Testing
@testable import OpenSAB

@MainActor
@Suite("Selected link handoff")
struct SharedPortTests {
    private final class Link: SelectedLink {
        var receive: ((AppleSABTransport.Event) -> Void)?
        var requests: [SABOperation] = []
        var callback: AppleSABTransport.Completion?
        var closes = 0

        func perform(_ op: SABOperation, completion: @escaping AppleSABTransport.Completion) {
            requests.append(op)
            callback = completion
        }
        func close(_ reason: SABLinkFailure) {
            closes += 1
            receive?(.closed(reason))
        }
    }

    private final class Listener: NSObject, AppleLinkListener {
        var completed = [Int64: Data]()
        var failures = [Int64]()
        var input = [String: Data]()
        var losses = 0
        func completed(token: Int64, bytes: KotlinByteArray) { completed[token] = Data(sharedBytes: bytes) }
        func failed(token: Int64) { failures.append(token) }
        func notification(channel: String, bytes: KotlinByteArray) { input[channel] = Data(sharedBytes: bytes) }
        func disconnected() { losses += 1 }
    }

    @Test func noSessionFromAnUnselectedOrInspectionConnection() throws {
        let catalog = try #require(SABGATTCatalog.shared())
        for access in [SABAccess.inspectOnly, .session] {
            let native = AppleSABTransport(catalog: catalog, access: access)
            #expect(native.takePairedSession() == nil)
            native.close()
            #expect(native.takePairedSession() == nil)
        }
    }

    @Test func bytesTokensAndRetirementCrossTheActualSwiftAdapter() {
        let link = Link()
        let port = SharedPort(native: link)
        let sink = Listener()
        port.attach(listener: sink)
        let bytes = Data([0, 127, 128, 255])
        port.read(token: 1, channel: "series")
        link.callback?(.success(bytes))
        port.subscribe(token: 2, channel: "input")
        link.callback?(.success(Data()))
        link.receive?(.notification(.input, bytes))
        port.write(token: 3, channel: "control", payload: bytes.kotlinBytes, withResponse: false)
        link.callback?(.failure(.failed))
        port.read(token: 4, channel: "nonexistent")
        #expect(link.requests == [.read(.series), .subscribe(.input), .write(.control, bytes, withResponse: false)])
        #expect(sink.completed == [1: bytes, 2: Data()])
        #expect(sink.input == ["input": bytes])
        #expect(sink.failures == [3, 4])
        let old = link.receive
        old?(.closed(.lost))
        old?(.notification(.input, Data()))
        old?(.closed(.lost))
        link.callback?(.success(bytes))
        port.close()
        #expect(link.closes == 1)
        #expect(sink.losses == 1)
        #expect(sink.input == ["input": bytes])
        #expect(sink.completed[3] == nil)
    }

    @Test func lossBeforeAttachIsTerminal() {
        let link = Link()
        let port = SharedPort(native: link)
        link.receive?(.closed(.lost))
        let sink = Listener()
        port.attach(listener: sink)
        #expect(sink.losses == 1)
        #expect(link.closes == 1)
    }
}
