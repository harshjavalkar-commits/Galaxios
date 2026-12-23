#if DEBUG
import Foundation

extension Demo {
    /// Three months of made-up training around Hyde Park.
    static let workouts: [Workout] = {
        let calendar = Calendar.current
        var list: [Workout] = []
        for daysAgo in stride(from: 0, to: 84, by: 1) where [0, 2, 3, 5].contains(daysAgo % 7) {
            let sport: Sport = daysAgo % 7 == 3 ? .strength : daysAgo % 7 == 5 ? .ride : .run
            let hour = daysAgo % 2 == 0 ? 6 : 18
            guard let start = calendar.date(
                bySettingHour: hour, minute: 12, second: 0,
                of: calendar.date(byAdding: .day, value: -daysAgo, to: .now)!
            ), start < .now else { continue }
            let length = sport == .ride ? 21_400.0 : 5200 + Double(84 - daysAgo) * 35 + Double(daysAgo % 5) * 700
            list.append(sport == .strength ? gym(start) : route(sport, start, length))
        }
        return list
    }()

    private static func gym(_ start: Date) -> Workout {
        let points = (0...260).map { index in
            WorkoutPoint(
                time: index * 10, latitude: nil, longitude: nil, altitude: nil,
                heartRate: 102 + Int(26 * sin(Double(index) / 7)) + index / 20, distance: 0, isAfterPause: false
            )
        }
        let begin = UInt32(start.timeIntervalSince1970)
        return Workout(
            sport: .strength, start: begin, end: begin + 2600, active: 2600, distance: 0, calories: 240,
            ascent: 0, points: points
        )
    }

    private static func route(_ sport: Sport, _ start: Date, _ length: Double) -> Workout {
        let pace = sport == .ride ? 7.1 : 2.95
        let count = Int(length / pace / 5)
        // A loop with bends, closed at the end
        func radius(_ turn: Double) -> Double { 1 + 0.22 * sin(turn * 3) + 0.1 * cos(turn * 7 + length) }
        let size = length / 7.1
        var points: [WorkoutPoint] = []
        var covered = 0.0, climbed = 0.0
        for index in 0...count {
            let turn = Double(index) / Double(count) * 2 * .pi
            let x = cos(turn) * radius(turn) * size, y = sin(turn) * radius(turn) * size * 0.8
            let effort = sin(Double(index) / 22) * 0.12 + sin(Double(index) / 61) * 0.1
            if index > 0 { covered += 5 * pace * (1 + effort) }
            let altitude = 8 + 7 * sin(turn * 2) + 3 * sin(turn * 9)
            if let last = points.last?.altitude { climbed += max(altitude - last, 0) }
            points.append(WorkoutPoint(
                time: index * 5, latitude: 51.5073 + y / 111_000, longitude: -0.1657 + x / 69_300, altitude: altitude,
                heartRate: 128 + min(index / 8, 22) + Int(effort * 70), distance: covered, isAfterPause: false
            ))
        }
        let begin = UInt32(start.timeIntervalSince1970), time = count * 5
        return Workout(
            sport: sport, start: begin, end: begin + UInt32(time) + 70, active: time, distance: covered,
            calories: covered * (sport == .ride ? 0.028 : 0.071), ascent: climbed, points: points
        )
    }
}
#endif
