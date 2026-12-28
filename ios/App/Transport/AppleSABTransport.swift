import CoreBluetooth
import Foundation
import OpenSABKit

/// A single, explicitly selected connection. Each subsequent attempt needs a new
/// instance, central and delegate. No manager exists during initialization.
@MainActor
final class AppleSABTransport: NSObject, @preconcurrency CBCentralManagerDelegate,
                               @preconcurrency CBPeripheralDelegate {
    enum Event {
        case candidate(UUID)
        case scanFinished
        case discovered(SABProfile)
        case notification(SABChannel, Data)
        case closed(SABLinkFailure)
    }

    typealias Completion = (Result<Data, SABLinkFailure>) -> Void

    var receive: ((Event) -> Void)?
    private let catalog: SABGATTCatalog
    private let access: SABAccess
    private var central: CBCentralManager?
    private var selection = SABSelection()
    private var candidates: [UUID: CBPeripheral] = [:]
    private var labels: [UUID: String] = [:]
    private var scanning = false
    private var waitingForPower = false
    private var peer: CBPeripheral?
    private var discovering: CBService?
    private var services: [CBService] = []
    private var awaitingServices = false
    private var fields: [SABChannel: CBCharacteristic] = [:]
    private var gate: SABOperationGate?
    private var completion: Completion?
    private var deadline: Task<Void, Never>?
    private var closed = false
    private var handedOff = false

    /// Consume this connection exactly once, after a deliberate full-session selection.
    /// The credential lookup must use the peripheral, never the temporary UI token.
    func takePairedSession() -> StationarySession? {
        guard access == .session, !handedOff, !closed, let peer, peer.state == .connected,
              let gate, gate.pending == nil, gate.profile.missing.isEmpty,
              let withResponse = Int32(exactly: gate.profile.withResponse), withResponse >= 18,
              let withoutResponse = Int32(exactly: gate.profile.withoutResponse), withoutResponse > 0
        else { return nil }
        handedOff = true
        return StationarySession(
            port: SharedPort(native: self),
            verifier: PairedVerifier(native: self, peripheral: peer.identifier),
            withResponse: withResponse, withoutResponse: withoutResponse)
    }

    init(catalog: SABGATTCatalog, access: SABAccess = .inspectOnly) {
        self.catalog = catalog
        self.access = access
    }

    /// The offline demo intentionally has no Bluetooth entitlement text. Leave
    /// CoreBluetooth untouched until a client includes a purpose string.
    func startScan() {
        #if OPENSAB_STATIONARY && !targetEnvironment(simulator)
        guard central == nil, !closed else { return }
        guard let purpose = Bundle.main.object(forInfoDictionaryKey: "NSBluetoothAlwaysUsageDescription")
            as? String, !purpose.isEmpty else { return close(.unavailable) }
        waitingForPower = true
        central = CBCentralManager(delegate: self, queue: .main,
                                   options: [CBCentralManagerOptionShowPowerAlertKey: false])
        armTimeout()
        #else
        close(.unavailable)
        #endif
    }

    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        guard central === self.central else { return }
        switch central.state {
        case .unknown where waitingForPower: return
        case .poweredOn:
            guard waitingForPower else { return }
            waitingForPower = false
            scanning = true
            let ids = catalog.services.compactMap { group, uuid in
                group == .firmware ? nil : CBUUID(string: uuid.uuidString)
            }
            central.scanForPeripherals(withServices: ids)
            deadline?.cancel()
            deadline = Task { [weak self] in
                do { try await Task.sleep(for: .seconds(12)) } catch { return }
                guard !Task.isCancelled, let self, scanning else { return }
                scanning = false
                self.central?.stopScan()
                receive?(.scanFinished)
            }
        case .unauthorized: close(.denied)
        default: close(.unavailable)
        }
    }

    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral,
                        advertisementData: [String: Any], rssi RSSI: NSNumber) {
        guard central === self.central, scanning, candidates[peripheral.identifier] == nil,
              let token = selection.offer(peripheral.identifier) else { return }
        candidates[peripheral.identifier] = peripheral
        labels[token] = advertisementData[CBAdvertisementDataLocalNameKey] as? String ?? peripheral.name
        receive?(.candidate(token))
    }

    func name(for token: UUID) -> String? { labels[token] }

    @discardableResult
    func select(_ token: UUID) -> Bool {
        guard let central, central.state == .poweredOn, !closed, peer == nil,
              let identifier = selection.select(token), let candidate = candidates[identifier]
        else { return false }
        scanning = false
        central.stopScan()
        candidates.removeAll()
        labels.removeAll()
        peer = candidate
        armTimeout()
        central.connect(candidate)
        return true
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        guard central === self.central, peripheral === peer, peripheral.delegate !== self else { return }
        peripheral.delegate = self
        awaitingServices = true
        armTimeout()
        peripheral.discoverServices(catalog.services.values.map { CBUUID(string: $0.uuidString) })
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral,
                        error: Error?) {
        if central === self.central, peripheral === peer { close(.lost) }
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral,
                        error: Error?) {
        if central === self.central, peripheral === peer { close(.lost) }
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard peripheral === peer, awaitingServices else { return }
        awaitingServices = false
        guard error == nil else { return close(.failed) }
        let allowed = Set(catalog.services.values)
        services = (peripheral.services ?? []).filter {
            guard let id = UUID(uuidString: $0.uuid.uuidString) else { return false }
            return allowed.contains(id)
        }
        guard Set(services.map(\.uuid)).count == services.count else { return close(.ambiguous) }
        nextService(peripheral)
    }

    private func nextService(_ peripheral: CBPeripheral) {
        guard let service = services.popLast() else {
            deadline?.cancel()
            let profile = SABProfile(
                properties: fields.mapValues { $0.properties.sabProperties },
                withResponse: peripheral.maximumWriteValueLength(for: .withResponse),
                withoutResponse: peripheral.maximumWriteValueLength(for: .withoutResponse))
            gate = SABOperationGate(profile: profile, access: access)
            receive?(.discovered(profile))
            return
        }
        discovering = service
        let ids = catalog.channels.compactMap { id, channel -> CBUUID? in
            guard catalog.services[channel.group] == UUID(uuidString: service.uuid.uuidString)
            else { return nil }
            return CBUUID(string: id.uuidString)
        }
        peripheral.discoverCharacteristics(ids, for: service)
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService,
                    error: Error?) {
        guard peripheral === peer, service === discovering else { return }
        discovering = nil
        let serviceID = UUID(uuidString: service.uuid.uuidString)
        if error != nil {
            if serviceID == catalog.services[.firmware] { nextService(peripheral) }
            else { close(.failed) }
            return
        }
        for field in service.characteristics ?? [] {
            guard let id = UUID(uuidString: field.uuid.uuidString), let channel = catalog.channels[id],
                  catalog.services[channel.group] == serviceID else { continue }
            guard fields[channel] == nil else { return close(.ambiguous) }
            fields[channel] = field
        }
        nextService(peripheral)
    }

    func perform(_ op: SABOperation, completion: @escaping Completion) {
        guard handedOff else { return completion(.failure(.inspection)) }
        guard let peer, peer.state == .connected, gate != nil else {
            return completion(.failure(closed ? .closed : .unavailable))
        }
        let decision = gate?.begin(op, capacity: peer.canSendWriteWithoutResponse)
        if case .reject(let reason) = decision { return completion(.failure(reason)) }
        self.completion = completion
        armTimeout(seconds: 5)
        if case .issue(let issued) = decision { issue(issued, on: peer) }
    }

    private func issue(_ op: SABOperation, on peripheral: CBPeripheral) {
        guard let field = fields[op.channel] else { return close(.changed) }
        switch op {
        case .read: peripheral.readValue(for: field)
        case .subscribe(let channel):
            if gate?.isSubscribed(channel) == true && field.isNotifying {
                finish(op)
            } else {
                peripheral.setNotifyValue(true, for: field)
            }
        case .write(_, let bytes, let response):
            let kind: CBCharacteristicWriteType = response ? .withResponse : .withoutResponse
            guard bytes.count <= peripheral.maximumWriteValueLength(for: kind) else {
                return close(.oversize)
            }
            peripheral.writeValue(bytes, for: field, type: kind)
            if !response { finish(op, .success(bytes)) }
        }
    }

    func peripheralIsReady(toSendWriteWithoutResponse peripheral: CBPeripheral) {
        guard peripheral === peer, let op = gate?.ready(capacity: peripheral.canSendWriteWithoutResponse)
        else { return }
        issue(op, on: peripheral)
    }

    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic,
                    error: Error?) {
        guard peripheral === peer, let op = gate?.pending,
              case .write(let channel, let bytes, true) = op, fields[channel] === characteristic else { return }
        if error != nil { close(.failed) } else { finish(op, .success(bytes)) }
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateNotificationStateFor field: CBCharacteristic,
                    error: Error?) {
        guard peripheral === peer, let channel = channel(for: field) else { return }
        guard error == nil, field.isNotifying else { return close(.unarmed) }
        finish(.subscribe(channel))
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor field: CBCharacteristic, error: Error?) {
        guard peripheral === peer, let channel = channel(for: field) else { return }
        if gate?.pending == .read(channel) {
            if error == nil, let bytes = field.value { finish(.read(channel), .success(bytes)) }
            else if channel == .firmware { finish(.read(channel), .failure(.failed)) }
            else { close(.failed) }
        } else if gate?.isSubscribed(channel) == true {
            guard error == nil, let bytes = field.value else { return close(.failed) }
            guard gate?.acceptsNotification(channel) == true else { return }
            if channel == .input, gate?.acceptInput(bytes) == true {
                deadline?.cancel()
                let cancelled = completion
                completion = nil
                receive?(.notification(channel, bytes))
                cancelled?(.failure(.unarmed))
            } else {
                receive?(.notification(channel, bytes))
            }
        }
    }

    func peripheral(_ peripheral: CBPeripheral, didModifyServices invalidatedServices: [CBService]) {
        if peripheral === peer { close(.changed) }
    }

    private func channel(for field: CBCharacteristic) -> SABChannel? {
        guard let id = UUID(uuidString: field.uuid.uuidString), let channel = catalog.channels[id],
              fields[channel] === field else { return nil }
        return channel
    }

    private func finish(_ op: SABOperation, _ result: Result<Data, SABLinkFailure> = .success(Data())) {
        guard gate?.complete(op) == true else { return }
        deadline?.cancel()
        let callback = completion
        completion = nil
        callback?(result)
    }

    private func armTimeout(seconds: Int = 20) {
        deadline?.cancel()
        deadline = Task { [weak self] in
            do { try await Task.sleep(for: .seconds(seconds)) } catch { return }
            if !Task.isCancelled { self?.close(.timeout) }
        }
    }

    /// CoreBluetooth does not echo an operation token. Retire this link on
    /// cancellation or timeout so a late callback cannot satisfy a new request.
    func close(_ reason: SABLinkFailure = .closed) {
        guard !closed else { return }
        closed = true
        deadline?.cancel()
        gate?.retire()
        if central?.state == .poweredOn {
            if scanning { central?.stopScan() }
            if let peer { central?.cancelPeripheralConnection(peer) }
        }
        if peer?.delegate === self { peer?.delegate = nil }
        central?.delegate = nil
        peer = nil
        central = nil
        candidates.removeAll()
        labels.removeAll()
        services.removeAll()
        fields.removeAll()
        discovering = nil
        let callback = completion
        let notify = receive
        completion = nil
        receive = nil
        Self.finishRetirement(reason, notify: notify, completion: callback)
    }

    /// Retire the shared listener before an operation failure can synchronously
    /// resume Kotlin on a dead link. Native-only completions still need delivery.
    static func finishRetirement(_ reason: SABLinkFailure, notify: ((Event) -> Void)?,
                                 completion: Completion?) {
        notify?(.closed(reason))
        completion?(.failure(reason))
    }
}

private extension CBCharacteristicProperties {
    var sabProperties: Set<SABProperty> {
        var result: Set<SABProperty> = []
        if contains(.read) { result.insert(.read) }
        if contains(.write) { result.insert(.write) }
        if contains(.writeWithoutResponse) { result.insert(.send) }
        if !intersection([.notify, .indicate, .notifyEncryptionRequired, .indicateEncryptionRequired]).isEmpty {
            result.insert(.notify)
        }
        return result
    }
}
