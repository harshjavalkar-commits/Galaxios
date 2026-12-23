import Foundation

/// The latest of each watch measurement, for the widget.
struct ReadingsSnapshot: Codable, Equatable {
    static let widgetKind = "Readings"

    struct Item: Codable, Equatable, Identifiable {
        var kind: String
        var title: String
        var headline: String
        var symbol: String
        var date: Date
        var id: String { kind }
    }

    var items: [Item]

    static let example = ReadingsSnapshot(items: [
        Item(kind: "heart", title: "Heart Rate", headline: "64 bpm", symbol: "heart.fill", date: .now.addingTimeInterval(-600)),
        Item(kind: "oxygen", title: "Blood Oxygen", headline: "97%", symbol: "drop.fill", date: .now.addingTimeInterval(-3600)),
        Item(kind: "night", title: "Overnight", headline: "HRV 48 ms", symbol: "bed.double.fill", date: .now.addingTimeInterval(-7200)),
        Item(kind: "hrv", title: "Stress and HRV", headline: "Low stress", symbol: "waveform.path.ecg", date: .now.addingTimeInterval(-9000)),
    ])

    private static var file: URL? { Signing.groupContainer?.appending(path: "readings.json") }

    static func load() -> ReadingsSnapshot? {
        guard let file, let data = try? Data(contentsOf: file) else { return nil }
        return try? JSONDecoder().decode(ReadingsSnapshot.self, from: data)
    }

    func save() {
        guard let file = Self.file else { return }
        try? JSONEncoder().encode(self).write(to: file, options: .atomic)
    }
}
