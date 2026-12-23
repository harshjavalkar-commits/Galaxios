import Foundation

/// The last seven days of workouts, for the widget.
struct TrainingSnapshot: Codable, Equatable {
    static let widgetKind = "Training"

    /// The day of the last distance.
    var lastDay: Date
    var distances: [Double]
    var unit: String
    var activeSeconds: Int
    var count: Int

    static let example = TrainingSnapshot(
        lastDay: Calendar.current.startOfDay(for: .now), distances: [5.2, 0, 8.1, 0, 3.4, 12.6, 4.8],
        unit: "km", activeSeconds: 11_460, count: 5
    )

    private static var file: URL? { Signing.groupContainer?.appending(path: "training.json") }

    static func load() -> TrainingSnapshot? {
        guard let file, let data = try? Data(contentsOf: file) else { return nil }
        return try? JSONDecoder().decode(TrainingSnapshot.self, from: data)
    }

    func save() {
        guard let file = Self.file else { return }
        try? JSONEncoder().encode(self).write(to: file, options: .atomic)
    }

    /// Days that went by since it was written move the bars along.
    func distances(endingOn day: Date, calendar: Calendar = .current) -> [Double] {
        let passed = max(calendar.dateComponents([.day], from: lastDay, to: calendar.startOfDay(for: day)).day ?? 0, 0)
        return Array((distances + [Double](repeating: 0, count: min(passed, 7))).suffix(7))
    }
}
