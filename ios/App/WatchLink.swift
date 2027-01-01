import CoreBluetooth
import UIKit
import WidgetKit

/// Talks to the watch over the Bluetooth link iOS already has with it. The watch announces
/// changes, which also wakes the app in the background. Everything runs on the main queue.
@MainActor
final class WatchLink: NSObject, ObservableObject {
    enum Link: Equatable {
        case bluetoothOff, notAllowed, searching, connecting, connected
    }

    static let shared = WatchLink()

    @Published private(set) var link: Link = .searching
    @Published private(set) var watch: WatchSnapshot?
    @Published private(set) var details: WatchDetails?
    @Published private(set) var archive: HealthArchive
    @Published private(set) var isSyncing = false
    /// The watch app takes messages: false with an older one.
    @Published private(set) var canTalk = false
    let health = HealthExporter()
    let place = WatchPlace()

    var onReady: (() -> Void)?
    var onMessage: ((Data) -> Void)?
    /// The watch was heard from, perhaps in the background.
    var onStatus: (() -> Void)?
    /// What it said before, and what it says now.
    var onChange: ((WatchSnapshot?, WatchSnapshot) -> Void)?
    /// New health records were saved.
    var onRecords: (() -> Void)?

    private var joiner = Framing.Joiner()
    /// Pieces waiting for their turn. A fast one is gone once sent; the others are confirmed.
    private var outbox: [(piece: Data, isFast: Bool)] = []
    private var isWriting = false

    private var central: CBCentralManager?
    private var peripheral: CBPeripheral?
    private var characteristics: [CBUUID: CBCharacteristic] = [:]
    private var incoming: [HealthRecord] = []
    private var status: SyncProtocol.Status?
    private var transferTimeout: Task<Void, Never>?
    private var search: Task<Void, Never>?

    private static let peripheralKey = "peripheral"
    private static let detailsKey = "details"
    private static let services = [SyncProtocol.service]

    override init() {
        #if DEBUG
        if Demo.isOn {
            archive = Demo.archive()
            super.init()
            watch = .example
            details = Demo.details
            link = .connected
            canTalk = true
            return
        }
        #endif
        archive = HealthArchive(file: HealthArchive.defaultFile)
        super.init()
        archive.use(phoneWalks: PhoneWalks.load())
        watch = WatchSnapshot.load()
        details = UserDefaults.standard.data(forKey: Self.detailsKey)
            .flatMap { try? JSONDecoder().decode(WatchDetails.self, from: $0) }
        central = CBCentralManager(
            delegate: self, queue: .main, options: [CBCentralManagerOptionRestoreIdentifierKey: "watch"]
        )
    }

    /// The app came to the front, or the user pulled to refresh.
    func refresh() {
        guard let peripheral, link == .connected else {
            if let peripheral, peripheral.state == .connected {
                peripheral.discoverServices(Self.services)
            } else {
                findWatch()
            }
            return
        }
        if let status = characteristics[SyncProtocol.status] { peripheral.readValue(for: status) }
        if let details = characteristics[SyncProtocol.details] { peripheral.readValue(for: details) }
    }

    func turnOnHealth() async {
        await health.turnOn()
        await health.export(archive, watch: details)
        await findPhoneWalks()
    }

    /// Fills in what the iPhone counted while the watch wasn't worn.
    func findPhoneWalks() async {
        guard let walks = await health.phoneWalks() else { return }
        PhoneWalks.save(walks)
        archive.use(phoneWalks: walks)
        onRecords?()
        await health.exportWalks(archive)
    }

    // MARK: Finding the watch

    private func findWatch() {
        guard let central, central.state == .poweredOn, link != .connected else { return }
        if peripheral == nil {
            let saved = UserDefaults.standard.string(forKey: Self.peripheralKey).flatMap(UUID.init)
            // Connected to iOS already (that's how notifications get to it), or known from before
            peripheral = central.retrieveConnectedPeripherals(withServices: Self.services).first
                ?? saved.flatMap { central.retrievePeripherals(withIdentifiers: [$0]).first }
        }
        if let peripheral {
            peripheral.delegate = self
            link = .connecting
            // Never times out: iOS connects whenever the watch is near, also in the background
            central.connect(peripheral)
        } else {
            link = .searching
            searchAgainSoon()
        }
    }

    private func searchAgainSoon() {
        search?.cancel()
        search = Task { [weak self] in
            try? await Task.sleep(for: .seconds(3))
            guard !Task.isCancelled else { return }
            self?.findWatch()
        }
    }

    private func forgetLink() {
        characteristics = [:]
        canTalk = false
        outbox = []
        isWriting = false
        joiner = Framing.Joiner()
        endTransfer()
    }

    // MARK: Messages

    @discardableResult
    func send(_ message: Data, fast: Bool = false) -> Bool {
        guard canTalk, let peripheral else { return false }
        let size = peripheral.maximumWriteValueLength(for: .withoutResponse)
        outbox += Framing.split(message, packetSize: size).map { ($0, fast) }
        sendWaiting()
        return true
    }

    /// Nothing is waiting, and Bluetooth has room.
    var isIdle: Bool { canTalk && outbox.isEmpty && !isWriting && peripheral?.canSendWriteWithoutResponse == true }

    private func sendWaiting() {
        guard let peripheral, let target = characteristics[SyncProtocol.toWatch] else { return }
        while !isWriting, let next = outbox.first {
            if next.isFast {
                guard peripheral.canSendWriteWithoutResponse else { return }
            } else {
                isWriting = true
            }
            outbox.removeFirst()
            peripheral.writeValue(next.piece, for: target, type: next.isFast ? .withoutResponse : .withResponse)
        }
    }

    // MARK: Syncing

    private func handle(_ new: SyncProtocol.Status) {
        status = new
        var snapshot = watch ?? WatchSnapshot()
        if let details { snapshot.name = details.family }
        snapshot.battery = new.battery
        snapshot.isCharging = new.isCharging
        snapshot.isOnWrist = new.isOnWrist
        snapshot.isBatterySaverOn = new.isBatterySaverOn
        snapshot.isRecording = new.isRecording
        snapshot.updatedAt = .now
        // iOS limits how often a widget may reload: only for something it shows
        let changed = watch?.battery != snapshot.battery || watch?.isCharging != snapshot.isCharging
            || watch?.isStale(at: .now) != false
        onChange?(watch, snapshot)
        watch = snapshot
        snapshot.save()
        if changed { WidgetCenter.shared.reloadTimelines(ofKind: WatchSnapshot.widgetKind) }
        requestRecords()
        onStatus?()
    }

    private func requestRecords() {
        guard let status, !isSyncing, let peripheral,
              let control = characteristics[SyncProtocol.control],
              characteristics[SyncProtocol.data]?.isNotifying == true else { return }
        archive.use(storeId: status.storeId)
        guard status.newestId > archive.lastId else { return }
        isSyncing = true
        incoming = []
        keepTransferAlive()
        peripheral.writeValue(SyncProtocol.readAfter(archive.lastId), for: control, type: .withResponse)
    }

    /// Gives up on a transfer that stopped halfway; the next status starts it again.
    private func keepTransferAlive() {
        transferTimeout?.cancel()
        transferTimeout = Task { [weak self] in
            try? await Task.sleep(for: .seconds(15))
            guard !Task.isCancelled else { return }
            self?.endTransfer()
        }
    }

    private func endTransfer() {
        transferTimeout?.cancel()
        isSyncing = false
        incoming = []
    }

    private func handle(_ frame: SyncProtocol.Frame) {
        guard isSyncing else { return }
        switch frame {
        case .records(let records):
            incoming += records
            keepTransferAlive()
        case .end(let id):
            let saved = archive.add(incoming, upTo: id)
            endTransfer()
            guard saved else { return }
            if let peripheral, let control = characteristics[SyncProtocol.control] {
                peripheral.writeValue(SyncProtocol.acknowledge(id), for: control, type: .withResponse)
            }
            // Woken in the background there are only seconds; ask for enough to finish saving
            let background = UIApplication.shared.beginBackgroundTask()
            onRecords?()
            Task {
                await health.export(archive, watch: details)
                await findPhoneWalks()
                UIApplication.shared.endBackgroundTask(background)
                requestRecords()
            }
        }
    }
}

// MARK: - CoreBluetooth

extension WatchLink: @preconcurrency CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        switch central.state {
        case .poweredOn:
            if peripheral?.state == .connected {
                link = .connecting
                peripheral?.discoverServices(Self.services)
            } else {
                link = .searching
                findWatch()
            }
        case .unauthorized:
            link = .notAllowed
        default:
            link = .bluetoothOff
            forgetLink()
        }
    }

    /// iOS ended the app to free memory and started it again for the watch.
    func centralManager(_ central: CBCentralManager, willRestoreState dict: [String: Any]) {
        let restored = dict[CBCentralManagerRestoredStatePeripheralsKey] as? [CBPeripheral]
        peripheral = restored?.first
        peripheral?.delegate = self
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        peripheral.discoverServices(Self.services)
    }

    func centralManager(
        _ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?
    ) {
        self.peripheral = nil
        link = .searching
        searchAgainSoon()
    }

    func centralManager(
        _ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?
    ) {
        forgetLink()
        place.disconnected()
        link = .connecting
        central.connect(peripheral)
    }
}

extension WatchLink: @preconcurrency CBPeripheralDelegate {
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard let service = peripheral.services?.first(where: { $0.uuid == SyncProtocol.service }) else {
            // Galaxios isn't running on the watch (yet): didModifyServices tells when it is
            link = .searching
            return
        }
        UserDefaults.standard.set(peripheral.identifier.uuidString, forKey: Self.peripheralKey)
        peripheral.discoverCharacteristics(nil, for: service)
    }

    /// The watch app was restarted or updated.
    func peripheral(_ peripheral: CBPeripheral, didModifyServices invalidated: [CBService]) {
        guard characteristics.isEmpty || invalidated.contains(where: { $0.uuid == SyncProtocol.service })
        else { return }
        forgetLink()
        link = .connecting
        peripheral.discoverServices(Self.services)
    }

    func peripheral(
        _ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?
    ) {
        for characteristic in service.characteristics ?? [] {
            characteristics[characteristic.uuid] = characteristic
        }
        guard let status = characteristics[SyncProtocol.status],
              let data = characteristics[SyncProtocol.data] else { return }
        link = .connected
        place.connected()
        peripheral.setNotifyValue(true, for: data)
        peripheral.setNotifyValue(true, for: status)
        if let messages = characteristics[SyncProtocol.fromWatch] { peripheral.setNotifyValue(true, for: messages) }
        refresh()
    }

    func peripheral(
        _ peripheral: CBPeripheral, didUpdateNotificationStateFor characteristic: CBCharacteristic, error: Error?
    ) {
        if characteristic.uuid == SyncProtocol.data { requestRecords() }
        if characteristic.uuid == SyncProtocol.fromWatch {
            let isNew = characteristic.isNotifying && !canTalk
            canTalk = characteristic.isNotifying
            if isNew { onReady?() }
        }
    }

    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        guard characteristic.uuid == SyncProtocol.toWatch else { return }
        isWriting = false
        // The rest of a broken message would be of no use
        if error != nil { outbox = [] }
        sendWaiting()
    }

    func peripheralIsReady(toSendWriteWithoutResponse peripheral: CBPeripheral) {
        sendWaiting()
    }

    func peripheral(
        _ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?
    ) {
        guard error == nil, let value = characteristic.value else { return }
        switch characteristic.uuid {
        case SyncProtocol.status:
            if let status = SyncProtocol.parseStatus(value) { handle(status) }
        case SyncProtocol.data:
            if let frame = SyncProtocol.parseFrame(value) { handle(frame) }
        case SyncProtocol.fromWatch:
            if let message = joiner.add(value) { onMessage?(message) }
        case SyncProtocol.details:
            if let new = try? JSONDecoder().decode(WatchDetails.self, from: value) {
                details = new
                UserDefaults.standard.set(value, forKey: Self.detailsKey)
            }
        default:
            break
        }
    }
}
