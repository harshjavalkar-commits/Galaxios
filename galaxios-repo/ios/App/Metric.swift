import SwiftUI

/// One kind of health data as the app shows it, named and colored as in Apple Health.
enum Metric: String, CaseIterable, Identifiable {
    case steps, heartRate, distance, sleep, energy, floors

    var id: Self { self }

    var type: HealthType {
        switch self {
        case .steps: .steps
        case .heartRate: .heartRate
        case .distance: .distance
        case .sleep: .sleep
        case .energy: .calories
        case .floors: .floors
        }
    }

    var title: String {
        switch self {
        case .steps: "Steps"
        case .heartRate: "Heart Rate"
        case .distance: "Distance"
        case .sleep: "Sleep"
        case .energy: "Total Energy"
        case .floors: "Flights Climbed"
        }
    }

    var symbol: String {
        switch self {
        case .steps: "figure.walk"
        case .heartRate: "heart.fill"
        case .distance: "point.topleft.down.to.point.bottomright.curvepath"
        case .sleep: "bed.double.fill"
        case .energy: "flame.fill"
        case .floors: "figure.stairs"
        }
    }

    var color: Color {
        switch self {
        case .steps: .move
        case .energy, .floors, .distance: .orange
        case .heartRate: .pink
        case .sleep: .teal
        }
    }

    /// Seconds for sleep, metres for distance.
    func raw(_ record: HealthRecord) -> Double {
        self == .sleep ? Double(record.duration) : Double(record.value)
    }

    /// From that to the unit shown: hours, and kilometres or miles.
    var scale: Double {
        switch self {
        case .sleep: 1 / 3600
        case .distance: 1 / DistanceUnits.current.metres
        default: 1
        }
    }

    func converted(_ record: HealthRecord) -> Double { raw(record) * scale }

    var unit: String {
        switch self {
        case .steps: "steps"
        case .heartRate: "BPM"
        case .distance: DistanceUnits.current.name
        case .sleep: "hr"
        case .energy: "kcal"
        case .floors: "floors"
        }
    }

    func text(_ value: Double) -> String {
        switch self {
        case .distance: value.formatted(.number.precision(.fractionLength(2)))
        case .sleep: value.formatted(.number.precision(.fractionLength(1)))
        default: value.formatted(.number.precision(.fractionLength(0)))
        }
    }
}

/// A bar in a chart. Heart rate has a range, the others only a total.
struct ChartValue: Identifiable, Equatable {
    var date: Date
    var low: Double
    var high: Double
    var id: Date { date }
}

extension HealthArchive {
    /// The moment that decides which day a record counts for, in seconds since 1970. A night
    /// belongs to the day it ends on, so evenings count ahead.
    private static func moment(_ record: HealthRecord, _ metric: Metric) -> Int {
        metric == .sleep ? record.end + 6 * 3600 : Int(record.start)
    }

    /// Records by the day they count for: `days` days, the last one `ago` days before today.
    private func byDay(
        _ metric: Metric, days: Int, ago: Int = 0, now: Date, calendar: Calendar
    ) -> [Date: [HealthRecord]] {
        let today = calendar.startOfDay(for: now)
        let starts = (0...days).map { calendar.date(byAdding: .day, value: $0 + 1 - days - ago, to: today)! }
        let seconds = starts.map { Int($0.timeIntervalSince1970) }
        var result: [Date: [HealthRecord]] = [:]
        for record in byType[metric.type] ?? [] {
            let moment = Self.moment(record, metric)
            guard moment >= seconds[0], let next = seconds.firstIndex(where: { $0 > moment }) else { continue }
            result[starts[next - 1], default: []].append(record)
        }
        return result
    }

    func latest(_ metric: Metric) -> HealthRecord? { byType[metric.type]?.last }

    /// The number on the card: the latest heart rate, or today's total. Nil without data.
    func today(_ metric: Metric, now: Date = .now, calendar: Calendar = .current) -> Double? {
        if metric == .heartRate { return latest(metric).map(metric.converted) }
        return daily(metric, days: 1, now: now, calendar: calendar).first?.high
    }

    func hourly(_ metric: Metric, on date: Date, calendar: Calendar = .current) -> [ChartValue] {
        let day = byDay(metric, days: 1, now: date, calendar: calendar).values.first ?? []
        return chart(Dictionary(grouping: day) { calendar.dateInterval(of: .hour, for: $0.startDate)!.start }, metric)
    }

    func daily(
        _ metric: Metric, days: Int, ago: Int = 0, now: Date = .now, calendar: Calendar = .current
    ) -> [ChartValue] {
        chart(byDay(metric, days: days, ago: ago, now: now, calendar: calendar), metric)
    }

    private func chart(_ groups: [Date: [HealthRecord]], _ metric: Metric) -> [ChartValue] {
        let scale = metric.scale
        return groups.map { date, group in
            let values = group.map(metric.raw)
            return metric == .heartRate
                ? ChartValue(date: date, low: values.min()!, high: values.max()!)
                : ChartValue(date: date, low: 0, high: values.reduce(0, +) * scale)
        }
        .sorted { $0.date < $1.date }
    }

    /// The daily average of a week that ended `ago` days before today. Nil with too little to compare.
    func weeklyAverage(
        _ metric: Metric, ago: Int, now: Date = .now, calendar: Calendar = .current
    ) -> Double? {
        if metric == .heartRate { return restingHeartRate(days: 7, ago: ago, now: now, calendar: calendar) }
        let days = daily(metric, days: 7, ago: ago, now: now, calendar: calendar)
        return days.count < 3 ? nil : days.reduce(0) { $0 + $1.high } / Double(days.count)
    }

    /// An estimate: the average of each day's lowest tenth. A day with few readings says too little.
    func restingHeartRate(
        days: Int, ago: Int = 0, now: Date = .now, calendar: Calendar = .current
    ) -> Double? {
        let rates = byDay(.heartRate, days: days, ago: ago, now: now, calendar: calendar).values
            .filter { $0.count >= 20 }
            .map { day -> Double in
                let lowest = day.map { Double($0.value) }.sorted().prefix(day.count / 10)
                return lowest.reduce(0, +) / Double(lowest.count)
            }
        return rates.isEmpty ? nil : rates.reduce(0, +) / Double(rates.count)
    }
}
