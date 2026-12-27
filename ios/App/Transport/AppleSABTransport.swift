import CoreBluetooth
import Foundation

/// A single, explicitly selected connection. Each subsequent attempt needs a new
/// instance, central and delegate. No manager exists during initialization.
@MainActor
final class AppleSABTransport: NSObject, @preconcurrency CBCentralManagerDelegate,
                               @preconcurrency CBPeripheralDelegate {
    enum Event {
        case candidate(UUID)
        case scanFinished
        case discovered(SABProfile)
        case closed(SABLinkFailure)
    }

    var receive: ((Event) -> Void)?
    private let catalog: SABGATTCatalog
    private var central: CBCentralManager?
    private var selection = SABSelection()
    private var candidates: [UUID: CBPeripheral] = [:]
    private var scanning = false
    private var waitingForPower = false
    private var peer: CBPeripheral?
    private var discovering: CBService?
    private var services: [CBService] = []
    private var awaitingServices = false
    private var fields: [SABChannel: CBCharacteristic] = [:]
    private var deadline: Task<Void, Never>?
    private var closed = false
    init(catalog: SABGATTCatalog) {
        self.catalog = catalog
    }

    /// The offline demo intentionally has no Bluetooth entitlement text. Leave
    /// CoreBluetooth untouched until a client includes a purpose string.
    func startScan() {
        guard central == nil, !closed else { return }
        guard let purpose = Bundle.main.object(forInfoDictionaryKey: "NSBluetoothAlwaysUsageDescription")
            as? String, !purpose.isEmpty else { return close(.unavailable) }
        waitingForPower = true
        central = CBCentralManager(delegate: self, queue: .main,
                                   options: [CBCentralManagerOptionShowPowerAlertKey: false])
        armTimeout()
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
        receive?(.candidate(token))
    }

    @discardableResult
    func select(_ token: UUID) -> Bool {
        guard let central, central.state == .poweredOn, !closed, peer == nil,
              let identifier = selection.select(token), let candidate = candidates[identifier]
        else { return false }
        scanning = false
        central.stopScan()
        candidates.removeAll()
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

    func peripheral(_ peripheral: CBPeripheral, didModifyServices invalidatedServices: [CBService]) {
        if peripheral === peer { close(.changed) }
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
        if central?.state == .poweredOn {
            if scanning { central?.stopScan() }
            if let peer { central?.cancelPeripheralConnection(peer) }
        }
        if peer?.delegate === self { peer?.delegate = nil }
        central?.delegate = nil
        peer = nil
        central = nil
        candidates.removeAll()
        services.removeAll()
        fields.removeAll()
        discovering = nil
        let notify = receive
        receive = nil
        notify?(.closed(reason))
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
