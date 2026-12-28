import Foundation

/// UUIDs come from the shared catalog. A channel carries only its permitted operations.
enum SABChannel: String, CaseIterable {
    case status, security, source, assignment, control, input
    case display, switches, series, vehicleType, category, destination, firmware

    enum Group { case security, assignment, data, vehicle, firmware }

    var group: Group {
        switch self {
        case .status, .security, .source: .security
        case .assignment: .assignment
        case .control, .input: .data
        case .firmware: .firmware
        default: .vehicle
        }
    }

    var required: Set<SABProperty> {
        switch self {
        case .security: [.write]
        case .control, .assignment: [.notify, .send]
        case .input: [.notify]
        default: [.read]
        }
    }
}

enum SABProperty { case read, write, send, notify }

struct SABGATTCatalog {
    private(set) var services: [SABChannel.Group: UUID] = [:]
    private(set) var channels: [UUID: SABChannel] = [:]

    init?(resolve: (SABChannel) -> (service: String, characteristic: String)) {
        for channel in SABChannel.allCases {
            let pair = resolve(channel)
            guard let service = UUID(uuidString: pair.service),
                  let characteristic = UUID(uuidString: pair.characteristic),
                  channels[characteristic] == nil else { return nil }
            if let existing = services[channel.group] {
                guard existing == service else { return nil }
            } else {
                guard !services.values.contains(service) else { return nil }
                services[channel.group] = service
            }
            channels[characteristic] = channel
        }
    }
}

/// Session-local handles keep native peripheral identifiers out of the UI.
struct SABSelection {
    private var tokens: [UUID: UUID] = [:]
    private var selected = false

    mutating func offer(_ peer: UUID) -> UUID? {
        guard !selected else { return nil }
        if let token = tokens[peer] { return token }
        let token = UUID()
        tokens[peer] = token
        return token
    }

    mutating func select(_ token: UUID) -> UUID? {
        guard !selected, let match = tokens.first(where: { $0.value == token }) else { return nil }
        selected = true
        tokens.removeAll()
        return match.key
    }
}

struct SABProfile {
    var properties: [SABChannel: Set<SABProperty>]
    let withResponse: Int
    let withoutResponse: Int

    /// The stationary pilot needs a readable firmware version to select its measured profile.
    var missing: [SABChannel] {
        SABChannel.allCases.filter { !$0.required.isSubset(of: properties[$0] ?? []) }
    }
}

enum SABLinkFailure: Error, Equatable {
    case unavailable, denied, lost, changed, timeout, failed, ambiguous, incomplete, unarmed
    case inspection, closed, busy, unsupported, oversize
}
