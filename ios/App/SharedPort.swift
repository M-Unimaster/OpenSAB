import Foundation
import OpenSABKit

extension Data {
    var kotlinBytes: KotlinByteArray {
        let bytes = KotlinByteArray(size: Int32(count))
        for (index, byte) in enumerated() {
            bytes.set(index: Int32(index), value: Int8(bitPattern: byte))
        }
        return bytes
    }

    init(sharedBytes: KotlinByteArray) {
        self.init((0..<sharedBytes.size).map { UInt8(bitPattern: sharedBytes.get(index: $0)) })
    }
}

/// Single-link boundary. No operation can request another peer or change inspection access.
@MainActor
protocol SelectedLink: AnyObject {
    var receive: ((AppleSABTransport.Event) -> Void)? { get set }
    func perform(_ op: SABOperation, completion: @escaping AppleSABTransport.Completion)
    func close(_ reason: SABLinkFailure)
}

extension AppleSABTransport: SelectedLink {}

/// One discovered peripheral per port. The Kotlin adapter calls on Dispatchers.Main.
/// Neither the session nor the UI ever receives a native identifier.
@MainActor
final class SharedPort: NSObject, @preconcurrency AppleLinkPort {
    /// The Kotlin token correlates results. Reference identity also distinguishes
    /// late callbacks when a caller reuses a token after completion.
    private final class Request {
        let token: Int64
        init(_ token: Int64) { self.token = token }
    }

    private var pending: Request?
    private let native: any SelectedLink
    private var listener: (any AppleLinkListener)?
    private var closed = false

    init(native: any SelectedLink) {
        self.native = native
        super.init()
        native.receive = { [weak self] event in
            guard let self, !self.closed else { return }
            switch event {
            case let .notification(channel, bytes):
                self.listener?.notification(channel: channel.rawValue, bytes: bytes.kotlinBytes)
            case .closed:
                let sink = self.listener
                self.close()
                sink?.disconnected()
            default: break
            }
        }
    }

    func attach(listener: any AppleLinkListener) {
        guard !closed else { return listener.disconnected() }
        if let current = self.listener {
            if current !== listener { listener.disconnected() }
            return
        }
        self.listener = listener
    }

    func read(token: Int64, channel: String) {
        perform(token, channel, SABOperation.read)
    }

    func subscribe(token: Int64, channel: String) {
        perform(token, channel, SABOperation.subscribe)
    }

    func write(token: Int64, channel: String, payload: KotlinByteArray, withResponse: Bool) {
        perform(token, channel) { .write($0, Data(sharedBytes: payload), withResponse: withResponse) }
    }

    private func perform(_ token: Int64, _ name: String, _ operation: (SABChannel) -> SABOperation) {
        guard let listener else { return }
        if let pending {
            // A second failure for the current token would cancel its original request.
            if pending.token != token { listener.failed(token: token) }
            return
        }
        guard let channel = SABChannel(rawValue: name) else { return listener.failed(token: token) }
        let request = Request(token)
        pending = request
        native.perform(operation(channel)) { [weak self] result in
            guard let self, self.pending === request, let sink = self.listener else { return }
            // Dispatchers.Main.immediate may submit the next operation synchronously.
            self.pending = nil
            switch result {
            case .success(let bytes): sink.completed(token: token, bytes: bytes.kotlinBytes)
            case .failure: sink.failed(token: token)
            }
        }
    }

    func close() {
        guard !closed else { return }
        closed = true
        pending = nil
        listener = nil
        native.receive = nil
        native.close(.closed)
    }
}
