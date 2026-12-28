#if DEBUG && targetEnvironment(simulator)
import Foundation
import OpenSABKit

/// Closed synthetic loop for the simulator and hosted tests. It cannot accept a real transport.
@MainActor
final class SimulatedMotorcycle: NSObject, @preconcurrency AppleLinkPort, @preconcurrency AppleVerifier,
                          @preconcurrency PilotObserver {
    var verification: VerificationOutcome? = .verified
    var series: [UInt8] = [0x36, 0x05]
    var reply: VerificationReply?
    var state: PilotState = .ready
    var onState: ((PilotState) -> Void)?
    var stopCount = 0
    var rejectedOperations = 0
    var listener: (any AppleLinkListener)?
    var closes = 0
    var attempts = 0
    var reads = 0
    var assignments = 0
    var requests = 0
    var frames = [Data]()
    var pageStatus: UInt8 = 1
    var gate = SABOperationGate(profile: SABProfile(
        properties: Dictionary(uniqueKeysWithValues: SABChannel.allCases.map { ($0, $0.required) }),
        withResponse: 512, withoutResponse: 244
    ), access: .session)

    func open() -> StationarySession {
        let session = StationarySession(port: self, verifier: self, withResponse: 512, withoutResponse: 244)
        session.observe(observer: self)
        session.start()
        return session
    }

    func pilotChanged(state: PilotState) {
        self.state = state
        if state == .stopped { stopCount += 1 }
        onState?(state)
    }

    func begin(reply: VerificationReply) {
        attempts += 1
        self.reply = reply
        if let verification { reply.finish(outcome: verification) }
    }
    func cancel() {}
    func attach(listener: any AppleLinkListener) {
        guard closes == 0, self.listener == nil || self.listener === listener else {
            return listener.disconnected()
        }
        self.listener = listener
    }
    func close() {
        closes += 1
        listener = nil
        gate.retire()
    }

    private func accept(_ token: Int64, _ op: SABOperation, result: Data = Data()) -> Bool {
        guard case .issue = gate.begin(op, capacity: true), gate.complete(op) else {
            rejectedOperations += 1
            listener?.failed(token: token)
            return false
        }
        listener?.completed(token: token, bytes: result.kotlinBytes)
        return true
    }

    func read(token: Int64, channel: String) {
        guard let field = SABChannel(rawValue: channel) else { return }
        reads += 1
        let values: [SABChannel: [UInt8]] = [.series: series, .firmware: [10, 1], .display: [7], .switches: [0]]
        _ = accept(token, .read(field), result: Data(values[field] ?? [1]))
    }

    func subscribe(token: Int64, channel: String) {
        guard let field = SABChannel(rawValue: channel) else { return }
        _ = accept(token, .subscribe(field))
    }

    func write(token: Int64, channel: String, payload: KotlinByteArray, withResponse: Bool) {
        let bytes = Data(sharedBytes: payload)
        guard let field = SABChannel(rawValue: channel),
              accept(token, .write(field, bytes, withResponse: withResponse), result: bytes) else { return }
        if field == .assignment {
            guard bytes.count >= 3 else { return }
            assignments += 1
            notify(field, Array(bytes.prefix(3)) + [1])
        } else if field == .control, bytes.count >= 2 {
            if bytes.first == 10 { requests += 1 } else {
                if frames.count == 8 { frames.removeFirst() }
                frames.append(bytes)
            }
            notify(field, Array(bytes.prefix(2)) + [bytes.first == 10 ? 1 : pageStatus])
        }
    }

    func notify(_ field: SABChannel, _ bytes: [UInt8]) {
        guard gate.acceptsNotification(field) else { return }
        if field == .input { _ = gate.acceptInput(Data(bytes)) }
        listener?.notification(channel: field.rawValue, bytes: Data(bytes).kotlinBytes)
    }
}
#endif
