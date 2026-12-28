import Foundation
import OpenSABKit

/// One verifier per selected, already-paired link. Only the outcome crosses the
/// framework boundary. The owner bounds verification and closes the link on failure.
@MainActor
final class PairedVerifier: NSObject, @preconcurrency AppleVerifier {
    typealias Perform = @MainActor (SABOperation, @escaping AppleSABTransport.Completion) -> Void
    typealias Load = @MainActor () async throws -> Data

    private let perform: Perform
    private let load: Load
    private var readTask: Task<Void, Never>?
    private var completion: ((VerificationOutcome) -> Void)?
    private var started = false
    private var sequence = 0
    private var key = [UInt8]()

    convenience init(native: AppleSABTransport, peripheral: UUID) {
        self.init(perform: { operation, complete in
            native.perform(operation, completion: complete)
        }, load: { try await PairedCredential.load(peripheral: peripheral) })
    }

    init(perform: @escaping Perform, load: @escaping Load) {
        self.perform = perform
        self.load = load
    }

    func begin(reply: VerificationReply) {
        start { reply.finish(outcome: $0) }
    }

    func start(completion: @escaping (VerificationOutcome) -> Void) {
        guard !started else { return completion(.failed) }
        started = true
        self.completion = completion
        submit(.read(.status)) { owner, status in
            guard status == Data([1]) else {
                // A fresh pairing needs a separate, explicitly authorized workflow.
                return owner.finish(status == Data([0]) ? .missing : .failed)
            }
            owner.fetchCredential()
        }
    }

    private func fetchCredential() {
        readTask = Task { [weak self, load] in
            do {
                let item = try await load()
                guard let self, self.completion != nil, !Task.isCancelled else { return }
                guard item.count == 16 else { return self.finish(.failed) }
                self.key = Array(item)
                self.validate(attempt: 1)
            } catch PairedCredential.Failure.missing { self?.finish(.missing) }
            catch PairedCredential.Failure.locked { self?.finish(.locked) }
            catch PairedCredential.Failure.denied { self?.finish(.denied) }
            catch { self?.finish(.failed) }
        }
    }

    private func validate(attempt: Int) {
        guard let request = try? PairedCompatibility.validation(key) else { return finish(.failed) }
        submit(.write(.security, Data(request), withResponse: true)) { owner, _ in
            owner.submit(.read(.source)) { owner, source in
                do {
                    _ = try PairedCompatibility.verify(Array(source), key: owner.key)
                    owner.finish(.verified)
                } catch PairedCompatibility.Failure.invalid where attempt == 1 {
                    // Same single malformed-reply retry as #56. No retry on rejection.
                    owner.validate(attempt: 2)
                } catch { owner.finish(.failed) }
            }
        }
    }

    private func submit(_ operation: SABOperation, next: @escaping @MainActor (PairedVerifier, Data) -> Void) {
        guard completion != nil else { return }
        sequence += 1
        perform(operation) { [weak self, sequence] result in
            guard let self, self.completion != nil, self.sequence == sequence else { return }
            self.sequence += 1
            switch result {
            case .success(let bytes): next(self, bytes)
            case .failure: self.finish(.failed)
            }
        }
    }

    func cancel() {
        started = true
        finish(.failed)
    }

    private func finish(_ result: VerificationOutcome) {
        guard let callback = completion else { return }
        completion = nil
        readTask?.cancel()
        readTask = nil
        key.removeAll(keepingCapacity: false)
        callback(result)
    }
}
