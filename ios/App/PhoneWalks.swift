import Foundation

/// Walks without the watch. The iPhone counts steps too, so where the watch has none, or far fewer,
/// the iPhone's fill in, on the app's own screens and the watch. Health has the steps already, but not
/// what they burned, which the Move ring needs: see HealthExporter.exportWalks.
enum PhoneWalks {
    /// Both count in their own rhythm, so they're compared over a quarter of an hour.
    private static let bucket = 900
    /// The watch having this much of it was there: the rest is only counting differently.
    private static let alreadyCounted = 0.6

    /// The last ones read. Health can't be read while the iPhone is locked, and iOS may start the app
    /// then: without these the watch would be told that there were no walks.
    static let file = URL.applicationSupportDirectory.appending(path: "phone-walks.bin")

    static func load(from file: URL = file) -> [HealthType: [HealthRecord]] {
        guard let data = try? Data(contentsOf: file) else { return [:] }
        return Dictionary(grouping: SyncProtocol.parseRecords(data), by: \.type)
    }

    static func save(_ walks: [HealthType: [HealthRecord]], to file: URL = file) {
        try? FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        try? SyncProtocol.encode(walks.values.flatMap { $0 })
            .write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    /// What of the iPhone's the watch missed. One kind at a time.
    static func missing(phone: [HealthRecord], watch: [HealthRecord]) -> [HealthRecord] {
        guard let first = phone.map(\.start).min(), let last = phone.map(\.end).max() else { return [] }
        let phones = totals(phone)
        let watches = totals(watch.filter { $0.end >= Int(first) - bucket && Int($0.start) <= last + bucket })
        return phone.compactMap { record in
            var left = 0.0
            for (key, value) in parts(record) {
                let phone = phones[key] ?? 0, watch = watches[key] ?? 0
                if phone > 0, watch < phone * alreadyCounted { left += value * (phone - watch) / phone }
            }
            guard left >= 0.5 else { return nil }
            var record = record
            record.value = Float(left)
            return record
        }
    }

    struct Energy: Equatable {
        let id: String
        let record: HealthRecord
        let kcal: Double
    }

    /// What to save to Health, and what to take out of it again because the watch had that walk after
    /// all. [missed] is distance; [saved] is what Health got before, kilocalories by id. Older than
    /// [from] stays as it is: the iPhone's walks aren't read that far back.
    static func energy(
        missed: [HealthRecord], weightKg: Double, saved: [String: Double], from: Int
    ) -> (save: [Energy], delete: [String], saved: [String: Double]) {
        var wanted: [String: Energy] = [:]
        for record in missed where Int(record.start) >= from {
            let kcal = ActiveEnergy.walked(metres: Double(record.value), weightKg: weightKg)
            let id = "\(record.start)-\(record.duration)"
            if kcal >= 0.1 { wanted[id] = Energy(id: id, record: record, kcal: kcal) }
        }
        let recent = saved.filter { Int($0.key.split(separator: "-").first ?? "") ?? 0 >= from }
        return (
            wanted.values.filter { abs((recent[$0.id] ?? 0) - $0.kcal) >= 0.1 }.sorted { $0.record.start < $1.record.start },
            recent.keys.filter { wanted[$0] == nil }.sorted(),
            wanted.mapValues(\.kcal)
        )
    }

    private static func totals(_ records: [HealthRecord]) -> [Int: Double] {
        var totals: [Int: Double] = [:]
        for record in records { for (key, value) in parts(record) { totals[key, default: 0] += value } }
        return totals
    }

    /// The record by quarter hour, evenly over its time.
    private static func parts(_ record: HealthRecord) -> [(Int, Double)] {
        let start = Int(record.start), end = start + Int(record.duration)
        guard end > start else { return [(start / bucket, Double(record.value))] }
        return (start / bucket...(end - 1) / bucket).map { key in
            let seconds = min(end, (key + 1) * bucket) - max(start, key * bucket)
            return (key, Double(record.value) * Double(seconds) / Double(end - start))
        }
    }
}
