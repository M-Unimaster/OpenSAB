#if OPENSAB_STATIONARY || (DEBUG && targetEnvironment(simulator))
import Foundation
import Observation
import OpenSABKit

@MainActor
protocol PilotLink: AnyObject {
    var receive: ((AppleSABTransport.Event) -> Void)? { get set }
    func startScan()
    func name(for token: UUID) -> String?
    func select(_ token: UUID) -> Bool
    func handOff() -> (any RecoverySession)?
    func close(_ reason: SABLinkFailure)
}

/// One foreground attempt. Scanning, inspecting services and running a verified
/// session are three separate decisions. No presence or restoration is inferred.
@MainActor @Observable
final class StationaryPilot {
    struct Choice: Identifiable {
        let id: UUID
        let name: String
    }

    enum Phase {
        case idle, scanning, choosing([Choice]), inspecting, profile(SABProfile)
        case failed(SABLinkFailure), session(SessionRecovery)
    }

    private(set) var phase: Phase = .idle
    @ObservationIgnored private var choices: [Choice] = []
    @ObservationIgnored private var selection: UUID?
    @ObservationIgnored private var link: (any PilotLink)?
    @ObservationIgnored private var generation: UUID?
    private let makeLink: @MainActor () -> (any PilotLink)?

    init(makeLink: @escaping @MainActor () -> (any PilotLink)?) {
        self.makeLink = makeLink
    }

    func scan() {
        guard case .idle = phase else { return }
        guard let next = makeLink() else {
            phase = .failed(.unavailable)
            return
        }
        let id = UUID()
        generation = id
        link = next
        phase = .scanning
        next.receive = { [weak self] event in
            guard let self, self.generation == id else { return }
            self.handle(event)
        }
        next.startScan()
    }

    private func handle(_ event: AppleSABTransport.Event) {
        switch (phase, event) {
        case (.scanning, .candidate(let token)):
            guard !choices.contains(where: { $0.id == token }),
                  let label = link?.name(for: token),
                  !label.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
                  label.count <= 64,
                  !label.unicodeScalars.contains(where: { CharacterSet.controlCharacters.contains($0) })
            else { return }
            choices.append(Choice(id: token, name: label))
        case (.scanning, .scanFinished):
            // Identical advertised names are ambiguous. A label helps a rider
            // select their own bike but never serves as verification evidence.
            let labels = choices.map { $0.name.trimmingCharacters(in: .whitespaces).lowercased() }
            guard !labels.isEmpty else { return retire(.failed(.unavailable)) }
            guard Set(labels).count == labels.count else { return retire(.failed(.ambiguous)) }
            phase = .choosing(choices)
        case (.inspecting, .discovered(let profile)):
            phase = .profile(profile)
        case (_, .closed(let failure)):
            retire(.failed(failure))
        default: break
        }
    }

    func inspect(_ token: UUID) {
        guard case .choosing(let offered) = phase, offered.contains(where: { $0.id == token })
        else { return }
        choices.removeAll()
        selection = token
        phase = .inspecting
        if link?.select(token) != true { retire(.failed(.lost)) }
    }

    func startDisplayTest() {
        guard case .profile(let profile) = phase, profile.missing.isEmpty,
              profile.withResponse >= 18, profile.withoutResponse > 0,
              let token = selection, let link else { return }
        generation = nil
        link.receive = nil
        let owner = SessionRecovery { [weak link] selected in
            guard token == selected else { return nil }
            return link?.handOff()
        }
        phase = .session(owner)
        owner.start(selection: token)
        if !owner.isRunning { retire(.failed(.lost)) }
    }

    func stop() {
        if case .session(let owner) = phase, owner.isRunning {
            // The Kotlin owner finishes asynchronously. Revoke its retry intent
            // first, then retire the native gate before any capacity callback can
            // release an unsent page. Keep SharedPort's listener until close.
            let activeLink = link
            link = nil
            owner.stop()
            activeLink?.close(.closed)
            return
        }
        retire(.idle)
    }

    private func retire(_ next: Phase) {
        generation = nil
        choices.removeAll()
        selection = nil
        let old = link
        link = nil
        phase = next
        old?.receive = nil
        old?.close(.closed)
    }
}
#endif
