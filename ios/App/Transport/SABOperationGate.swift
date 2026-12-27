import Foundation

enum SABAccess { case inspectOnly, session }

enum SABOperation: Equatable {
    case read(SABChannel)
    case subscribe(SABChannel)
    case write(SABChannel, Data, withResponse: Bool)

    var requestsMode: Bool {
        if case .write(.control, let bytes, false) = self { return bytes.first == 10 }
        return false
    }

    var isMenu: Bool {
        if case .write(.control, let bytes, false) = self { return bytes.first == 1 }
        return false
    }

    var channel: SABChannel {
        switch self {
        case .read(let channel), .subscribe(let channel), .write(let channel, _, _): channel
        }
    }

    /// Keep the stationary pilot allowlist. No arbitrary GATT or DFU operations.
    var permitted: Bool {
        switch self {
        case .read(let channel): channel.required.contains(.read)
        case .subscribe(let channel): channel.required.contains(.notify)
        case .write(.security, let bytes, true):
            (bytes.count == 129 && bytes.first == 2) ||
                (bytes.count == 18 && bytes.starts(with: [1, 0]))
        case .write(.assignment, let bytes, false):
            bytes.first == 1 || bytes.first == 2 || bytes == Data([3])
        case .write(.control, let bytes, false): bytes.first == 10 || bytes.first == 1
        default: false
        }
    }
}

/// Only the shared session schedules commands. One peripheral delegate owns one
/// gate for its entire life. A local completion never implies a protocol receipt.
struct SABOperationGate {
    enum Decision: Equatable {
        case reject(SABLinkFailure)
        case wait
        case issue(SABOperation)
    }

    let profile: SABProfile
    let access: SABAccess
    private(set) var pending: SABOperation?
    private var subscriptions: Set<SABChannel> = []
    private var waitingForCapacity = false
    private var retired = false
    private var hasGrant = false
    private var everGranted = false

    init(profile: SABProfile, access: SABAccess) {
        self.profile = profile
        self.access = access
    }

    func isSubscribed(_ channel: SABChannel) -> Bool { subscriptions.contains(channel) }

    /// An unsolicited response cannot acknowledge a write still waiting for capacity.
    /// Input and receipts on other channels remain independent.
    func acceptsNotification(_ channel: SABChannel) -> Bool {
        !retired && isSubscribed(channel) && !(waitingForCapacity && pending?.channel == channel)
    }

    /// Recheck ownership at the *physical* write boundary too. After a return to Honda,
    /// even a subsequent grant must never release the old queued menu.
    mutating func acceptInput(_ bytes: Data) -> Bool {
        guard acceptsNotification(.input) else { return false }
        switch bytes.first {
        case 9:
            hasGrant = true
            everGranted = true
            guard waitingForCapacity, pending?.requestsMode == true else { return false }
        case 10:
            hasGrant = false
            guard waitingForCapacity, pending?.isMenu == true else { return false }
        default: return false
        }
        waitingForCapacity = false
        pending = nil
        return true
    }

    mutating func begin(_ op: SABOperation, capacity: Bool) -> Decision {
        guard !retired else { return .reject(.closed) }
        guard access == .session else { return .reject(.inspection) }
        guard profile.missing.isEmpty else { return .reject(.incomplete) }
        guard pending == nil else { return .reject(.busy) }
        guard op.permitted, op.channel.required.isSubset(of: profile.properties[op.channel] ?? [])
        else { return .reject(.unsupported) }
        if case .write(let channel, let bytes, let response) = op {
            guard bytes.count <= (response ? profile.withResponse : profile.withoutResponse)
            else { return .reject(.oversize) }
            if channel == .assignment || channel == .control {
                guard subscriptions.isSuperset(of: [.control, .input, .assignment])
                else { return .reject(.unarmed) }
            }
            if op.requestsMode && everGranted { return .reject(.unsupported) }
            if op.isMenu && !hasGrant { return .reject(.unarmed) }
            waitingForCapacity = !response && !capacity
        }
        pending = op
        return waitingForCapacity ? .wait : .issue(op)
    }

    mutating func ready(capacity: Bool) -> SABOperation? {
        guard !retired, capacity, waitingForCapacity else { return nil }
        waitingForCapacity = false
        return pending
    }

    mutating func complete(_ op: SABOperation) -> Bool {
        guard !retired, !waitingForCapacity, pending == op else { return false }
        if case .subscribe(let channel) = op { subscriptions.insert(channel) }
        pending = nil
        return true
    }

    mutating func retire() {
        retired = true
        hasGrant = false
        pending = nil
        subscriptions.removeAll()
    }
}
