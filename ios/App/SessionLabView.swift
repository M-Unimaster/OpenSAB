#if DEBUG && targetEnvironment(simulator)
import OpenSABKit
import SwiftUI

@MainActor @Observable
private final class LabModel {
    private final class Link {
        var peer: SimulatedMotorcycle?
    }

    private let link = Link()
    private let selection = UUID()
    let recovery: SessionRecovery
    private var retried = false

    init() {
        let link = self.link
        recovery = SessionRecovery { _ in
            let peer = SimulatedMotorcycle()
            link.peer = peer
            return StationarySession(port: peer, verifier: peer, withResponse: 512, withoutResponse: 244)
        }
    }

    var phase: PilotState { recovery.phase }
    var running: Bool { recovery.isRunning }
    var retryAvailable: Bool { phase == .hint && !retried }
    var hasPage: Bool { phase == .pageA || phase == .pageB }

    var label: LocalizedStringKey {
        switch phase {
        case .ready: "Ready to simulate"
        case .waiting: "Waiting for display grant"
        case .hint: "Use the simulated D-pad to grant the display."
        case .honda: "Honda menu"
        case .drawing: "Waiting for page receipt"
        case .drawFailed: "Page not confirmed"
        case .pageA: "Test A"
        case .pageB: "Test B"
        case .stopping: "Stopping…"
        case .stopped: "Simulation stopped"
        case .failed, .missing, .denied, .locked: "Simulation failed"
        default: "Preparing session…"
        }
    }

    func start() {
        retried = false
        recovery.start(selection: selection)
    }

    func restore(_ ticket: SessionRecovery.Ticket) {
        retried = false
        recovery.restore(ticket, selection: selection)
    }

    func drop() { link.peer?.listener?.disconnected() }
    func press(_ code: UInt8) { link.peer?.notify(.input, [code]) }
    func retry() { retried = recovery.retryDisplay() }
    func stop() { recovery.stop() }
}

struct SessionLabView: View {
    @Environment(\.scenePhase) private var scenePhase
    @State private var model = LabModel()

    var body: some View {
        Form {
            Section {
                Text("Sample data only. This demo does not use Bluetooth.")
                Text(model.label)
                    .font(.title2.bold())
                    .accessibilityIdentifier("lab.state")
                if model.running {
                    Button("End simulation", role: .destructive) { model.stop() }
                        .disabled(model.phase == .stopping)
                        .accessibilityIdentifier("lab.stop")
                } else if let ticket = model.recovery.ticket {
                    Text("Reconnect once within 30 seconds of the loss. After that, start a new simulation.")
                        .foregroundStyle(.secondary)
                    Button("Simulate the same bike returning") { model.restore(ticket) }
                        .accessibilityIdentifier("lab.restore")
                    Button("End simulation", role: .destructive) { model.stop() }
                        .accessibilityIdentifier("lab.stop")
                } else {
                    Button("Start simulation") { model.start() }.accessibilityIdentifier("lab.start")
                }
            }
            if model.running {
                Section("Simulated D-pad") {
                    if model.retryAvailable { Button("Request display again") { model.retry() } }
                    if [.waiting, .hint, .honda].contains(model.phase) {
                        Button("Grant display") { model.press(9) }.accessibilityIdentifier("lab.grant")
                    }
                    if model.hasPage || model.phase == .drawFailed {
                        Button("Return to Honda") { model.press(10) }.accessibilityIdentifier("lab.honda")
                    }
                    if model.hasPage {
                        Button("Next page") { model.press(2) }.accessibilityIdentifier("lab.next")
                        Button("Previous page") { model.press(1) }.accessibilityIdentifier("lab.previous")
                    }
                }
                if model.recovery.isEstablished {
                    Button("Simulate connection loss") { model.drop() }
                        .accessibilityIdentifier("lab.drop")
                }
            }
        }
        .onChange(of: scenePhase, initial: true) { _, phase in
            model.recovery.setForeground(phase == .active)
        }
        .navigationTitle("Shared session")
        .onDisappear { model.stop() }
    }
}
#endif
