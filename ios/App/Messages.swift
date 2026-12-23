import UIKit

/// What the apps tell each other: JSON with its kind in "t", or a letter and raw bytes for
/// something larger. Must match PhoneLink.kt.
enum Message {
    static func json(_ kind: String, _ values: [String: Any] = [:]) -> Data {
        var object = values
        object["t"] = kind
        // Sorted, so the same content is the same bytes
        return (try? JSONSerialization.data(withJSONObject: object, options: .sortedKeys)) ?? Data()
    }

    /// The picture of a workout's map, for its summary on the watch.
    static func map(workout id: UInt32, jpeg: Data) -> Data {
        var data = Data("M".utf8)
        data.append(little: id)
        return data + jpeg
    }

    /// The iPhone's own battery.
    static func battery(isCharging: Bool) -> Data { json("battery", ["charging": isCharging]) }

    static func preview(jpeg: Data) -> Data { Data("P".utf8) + jpeg }

    static func weather(_ forecast: Forecast, place: String) -> Data {
        json("weather", [
            "at": forecast.at, "place": place,
            "temp": forecast.temperature, "feels": forecast.feelsLike,
            "code": forecast.code, "day": forecast.isDay, "hi": forecast.high, "lo": forecast.low,
            "hours": forecast.hours.map { [$0.time, $0.temperature, $0.code, $0.isDay ? 1 : 0] },
            "days": forecast.days.map { [$0.time, $0.code, $0.high, $0.low] }
        ])
    }

    struct Event {
        var title: String, place: String, start: Int, end: Int, isAllDay: Bool, color: Int
    }

    struct Reminder {
        var id: String, title: String, due: Int?, color: Int
    }

    struct CalendarEvent {
        var id: String, title: String, place: String, start: Int, end: Int, isAllDay: Bool, color: Int
    }

    static func agenda(_ events: [Event], _ reminders: [Reminder], week: [CalendarEvent] = []) -> Data {
        json("agenda", [
            "events": events.map { [$0.title, $0.place, $0.start, $0.end, $0.isAllDay ? 1 : 0, $0.color] as [Any] },
            "todos": reminders.map { [$0.id, $0.title, $0.due ?? 0, $0.color] as [Any] },
            "week": week.map { [$0.id, $0.title, $0.place, $0.start, $0.end, $0.isAllDay ? 1 : 0, $0.color] as [Any] }
        ])
    }
}

/// The weather as the watch shows it, in the units of the iPhone's region.
struct Forecast: Equatable {
    struct Hour: Equatable { var time: Int, temperature: Int, code: Int, isDay: Bool }
    struct Day: Equatable { var time: Int, code: Int, high: Int, low: Int }
    var at: Int
    var temperature: Int, feelsLike: Int, code: Int, isDay: Bool, high: Int, low: Int
    var hours: [Hour], days: [Day]
}

extension UIDevice.BatteryState {
    /// Nil when iOS doesn't say, as in the simulator.
    var isPluggedIn: Bool? {
        switch self {
        case .charging, .full: true
        case .unplugged: false
        default: nil
        }
    }
}
