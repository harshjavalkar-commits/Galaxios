import Foundation

/// The last 30 days from the watch, kept in the app: its screens work without Apple Health, and
/// nothing is lost if Health is only turned on later. One small file that new records are added to.
struct HealthArchive {
    static let retention = 30 * 86_400
    private static let headerSize = 12

    /// Identifies the watch's database; ids start over when the watch app is reinstalled.
    private(set) var storeId: UInt64 = 0
    /// Everything up to this id has been received.
    private(set) var lastId: UInt32 = 0
    private(set) var records: [HealthRecord] = []
    /// The same records by kind: a screen asks for one kind at a time.
    private(set) var byType: [HealthType: [HealthRecord]] = [:]

    /// What the iPhone counted itself, and the part of it that the watch missed. Kept apart
    /// from the watch's: see PhoneWalks.saved.
    private var phoneWalks: [HealthType: [HealthRecord]] = [:]
    private(set) var missed: [HealthType: [HealthRecord]] = [:]

    private let file: URL?
    /// How many records the file holds. Nil when it has to be written whole.
    private var savedCount: Int?

    /// Nil keeps it in memory only.
    init(file: URL?) {
        self.file = file
        guard let file, let data = try? Data(contentsOf: file), data.count >= Self.headerSize else { return }
        var reader = SyncProtocol.Reader(data)
        storeId = reader.next(UInt64.self)
        let newest = reader.next(UInt32.self)
        lastId = newest
        // Newer ones are left from a save that was interrupted: the watch sends them again
        records = SyncProtocol.parseRecords(data.dropFirst(Self.headerSize)).filter { $0.id <= newest }
        byType = Dictionary(grouping: records, by: \.type)
        if data.count == Self.headerSize + records.count * SyncProtocol.recordSize { savedCount = records.count }
    }

    static var defaultFile: URL { .applicationSupportDirectory.appending(path: "health.bin") }

    /// A different database on the watch: its ids have nothing to do with the old ones.
    mutating func use(storeId: UInt64) {
        guard storeId != self.storeId else { return }
        self.storeId = storeId
        lastId = 0
        records = []
        byType = [:]
        savedCount = nil
    }

    /// The watch's and what it missed.
    func all(_ type: HealthType) -> [HealthRecord] {
        let records = byType[type] ?? []
        guard let missed = missed[type], !missed.isEmpty else { return records }
        return (records + missed).sorted { $0.start < $1.start }
    }

    mutating func use(phoneWalks: [HealthType: [HealthRecord]]) {
        self.phoneWalks = phoneWalks
        findMissed()
    }

    private mutating func findMissed() {
        missed = [:]
        for (type, records) in phoneWalks {
            missed[type] = PhoneWalks.missing(phone: records, watch: byType[type] ?? [])
        }
    }

    /// False if it couldn't be saved; the watch then keeps the records and sends them again.
    mutating func add(_ new: [HealthRecord], upTo id: UInt32, now: Date = .now) -> Bool {
        let before = self
        let known = lastId, oldest = Int(now.timeIntervalSince1970) - Self.retention
        let added = new.filter { $0.id > known && $0.end > oldest }
        // Once a day is enough to let go of old ones: then the file is written whole
        if let first = records.first, first.end + 86_400 < oldest {
            records.removeAll { $0.end <= oldest }
            byType = Dictionary(grouping: records, by: \.type)
            savedCount = nil
        }
        records += added
        for record in added { byType[record.type, default: []].append(record) }
        lastId = max(lastId, id)
        guard save(added) else {
            self = before
            savedCount = nil
            return false
        }
        if !phoneWalks.isEmpty { findMissed() }
        return true
    }

    private mutating func save(_ added: [HealthRecord]) -> Bool {
        guard let file else { return true }
        if let count = savedCount, append(added, to: file, after: count) {
            savedCount = count + added.count
            return true
        }
        var data = Data()
        data.append(little: storeId)
        data.append(little: lastId)
        data.append(SyncProtocol.encode(records))
        do {
            try FileManager.default.createDirectory(
                at: file.deletingLastPathComponent(), withIntermediateDirectories: true
            )
            // Also writable while the phone is locked, when most syncs happen
            try data.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            savedCount = records.count
            return true
        } catch {
            return false
        }
    }

    private func append(_ added: [HealthRecord], to file: URL, after count: Int) -> Bool {
        guard let handle = try? FileHandle(forUpdating: file) else { return false }
        defer { try? handle.close() }
        do {
            try handle.seek(toOffset: UInt64(Self.headerSize + count * SyncProtocol.recordSize))
            try handle.write(contentsOf: SyncProtocol.encode(added))
            // Last, so that an interrupted save leaves the old state
            var id = Data()
            id.append(little: lastId)
            try handle.seek(toOffset: 8)
            try handle.write(contentsOf: id)
            return true
        } catch {
            return false
        }
    }
}
