import Foundation

/// Walks without the watch. The iPhone counts steps too, so where the watch has none, or far fewer,
/// the iPhone's fill in. Only for the app's own screens and the watch: Health has them already.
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
