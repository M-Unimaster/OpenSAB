import SwiftUI

struct InspectionView: View {
    @State private var model = InspectionModel()

    var body: some View {
        Form {
            Section {
                Text("Sample data only. This demo does not use Bluetooth.")
                    .accessibilityIdentifier("inspection.notice")
            }
            switch model.phase {
            case .idle:
                scenarios
            case .failed(let reason):
                Text(reason == .denied ? LocalizedStringKey("Simulated access denied. Try another scenario.")
                     : LocalizedStringKey("Inspection failed. Try another scenario."))
                    .accessibilityIdentifier("inspection.failure")
                scenarios
            case .searching:
                ProgressView("Looking for a demo motorcycle…")
                disconnect
            case .choosing(let token):
                Section("Choose a simulated motorcycle") {
                    Button("Inspect demo motorcycle") { model.select(token) }
                        .accessibilityIdentifier("inspection.select")
                }
                disconnect
            case .inspecting:
                ProgressView("Checking simulated services…")
                disconnect
            case .profile(let profile):
                Section("Simulated services") {
                    if profile.missing.isEmpty {
                        Text("All required channels present")
                            .accessibilityIdentifier("inspection.complete")
                    } else {
                        Text("Required channels missing: \(profile.missing.count)")
                            .accessibilityIdentifier("inspection.incomplete")
                        if profile.missing.contains(.input) {
                            Text("Handlebar notifications unavailable")
                        }
                    }
                }
                Section("Simulated write limits") {
                    LabeledContent("With response") { Text("\(profile.withResponse) bytes") }
                    LabeledContent("Without response") { Text("\(profile.withoutResponse) bytes") }
                }
                disconnect
            }
        }
        .navigationTitle("Simulated inspection")
        .navigationBarTitleDisplayMode(.inline)
        .onDisappear { model.disconnect() }
    }

    private var scenarios: some View {
        Section("Choose a scenario") {
            Button("Complete profile") { model.start(.complete) }
                .accessibilityIdentifier("inspection.start")
            Button("Incomplete profile") { model.start(.incomplete) }
                .accessibilityIdentifier("inspection.partial")
            Button("Access denied") { model.start(.denied) }
                .accessibilityIdentifier("inspection.denied")
        }
    }

    private var disconnect: some View {
        Button("End simulation") { model.disconnect() }
            .accessibilityIdentifier("inspection.disconnect")
    }
}
