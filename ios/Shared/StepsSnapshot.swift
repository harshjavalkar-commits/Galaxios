import Foundation

/// Today's steps, for the widget. The app writes it, the widget reads it.
struct StepsSnapshot: Codable, Equatable {
    static let widgetKind = "Steps"

    var day: Date
    var steps: Int
    var goal: Int

    static var example: StepsSnapshot {
        StepsSnapshot(day: Calendar.current.startOfDay(for: .now), steps: 6383, goal: 8000)
    }

    private static var file: URL? { Signing.groupContainer?.appending(path: "steps.json") }

    static func load() -> StepsSnapshot? {
        guard let file, let data = try? Data(contentsOf: file) else { return nil }
        return try? JSONDecoder().decode(StepsSnapshot.self, from: data)
    }

    func save() {
        guard let file = Self.file else { return }
        try? JSONEncoder().encode(self).write(to: file, options: .atomic)
    }

    /// A new day starts at zero, even before the watch has been heard from.
    func steps(on date: Date, calendar: Calendar = .current) -> Int {
        calendar.isDate(day, inSameDayAs: date) ? steps : 0
    }
}
