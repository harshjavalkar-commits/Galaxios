import Foundation

/// A day of Move, Exercise and Stand, worked out from what the watch recorded. Apple keeps its own
/// numbers for Apple Watch, so these are Galaxios's. Must match DailyActivity.kt on the watch.
struct DailyActivity: Equatable {
    struct Goals: Equatable {
        /// Active kilocalories, minutes and hours.
        var move = 400, exercise = 30, stand = 12
    }

    /// Steps a minute that make a walk brisk, and steps an hour that count as having been up.
    static let briskPace = 90.0, standingSteps = 50.0
    /// The watch may report a short walk with the quiet minutes around it. From this many steps on
    /// they count as minutes at a usual pace.
    static let walkSteps = 100.0, usualPace = 110.0

    /// Active kilocalories each hour: what the watch says, or at least what the distance takes.
    /// Nil without a body profile or enough data to tell rest apart.
    var moveHours: [Double]?
    /// Minutes each hour.
    var exerciseHours: [Int]
    var standHours: [Bool]

    var move: Double? { moveHours?.reduce(0, +) }
    var exercise: Int { exerciseHours.reduce(0, +) }
    var stand: Int { standHours.filter { $0 }.count }

    /// [day] is its first second and the first of the day after. [workouts] are start and active seconds.
    /// [steps] include those without the watch, whose distance is [missed].
    init(
        day: Range<Int>, calories: [HealthRecord], steps: [HealthRecord], distance: [HealthRecord] = [],
        missed: [HealthRecord] = [], workouts: [(start: Int, active: Int)], restingRate: Double?, weightKg: Double? = nil
    ) {
        let hours = max(1, (day.count + 3599) / 3600)
        func hour(_ second: Int) -> Int { (second - day.lowerBound) / 3600 }

        func byHour(_ records: [HealthRecord], _ value: (HealthRecord) -> Double) -> [Double] {
            var result = [Double](repeating: 0, count: hours)
            for record in records where day.contains(Int(record.start)) { result[hour(Int(record.start))] += value(record) }
            return result
        }
        if restingRate == nil, weightKg == nil {
            moveHours = nil
        } else {
            let burned = byHour(calories) { record in
                restingRate.flatMap {
                    ActiveEnergy.active(total: Double(record.value), seconds: Double(record.duration), restingRate: $0)
                } ?? 0
            }
            func walked(_ record: HealthRecord) -> Double {
                weightKg.map { ActiveEnergy.walked(metres: Double(record.value), weightKg: $0) } ?? 0
            }
            let walks = byHour(distance, walked), without = byHour(missed, walked)
            moveHours = (0..<hours).map { max(burned[$0], walks[$0]) + without[$0] }
        }

        // Minutes of the day, each only once: a walk may also have been recorded as a workout
        var minutes = Set<Int>()
        func add(_ start: Int, seconds: Int) {
            let first = Int((Double(start - day.lowerBound) / 60).rounded(.down))
            for minute in first..<(first + Int((Double(seconds) / 60).rounded())) where (0..<day.count / 60).contains(minute) {
                minutes.insert(minute)
            }
        }
        var stepsByHour = [Double](repeating: 0, count: hours)
        for record in steps where day.contains(Int(record.start)) {
            stepsByHour[hour(Int(record.start))] += Double(record.value)
            if record.duration >= 60, Double(record.value) * 60 / Double(record.duration) >= Self.briskPace {
                add(Int(record.start), seconds: Int(record.duration))
            } else if Double(record.value) >= Self.walkSteps {
                add(Int(record.start), seconds: Int(Double(record.value) / Self.usualPace) * 60)
            }
        }
        for workout in workouts { add(workout.start, seconds: max(0, workout.active)) }

        var exercise = [Int](repeating: 0, count: hours)
        for minute in minutes { exercise[minute / 60] += 1 }
        exerciseHours = exercise
        standHours = (0..<hours).map { stepsByHour[$0] >= Self.standingSteps || exercise[$0] > 0 }
    }
}

extension DailyActivity {
    struct Day {
        let date: Date, activity: DailyActivity
    }

    /// The days up to today, the last one today.
    static func days(
        _ count: Int, archive: HealthArchive, workouts: [Workout], profile: BodyProfile?, withPhone: Bool = true,
        now: Date = .now, calendar: Calendar = .current
    ) -> [Day] {
        let calories = archive.byType[.calories] ?? [], distance = archive.byType[.distance] ?? []
        let steps = withPhone ? archive.all(.steps) : archive.byType[.steps] ?? []
        let missed = withPhone ? archive.missed[.distance] ?? [] : []
        let rate = ActiveEnergy.restingRate(calories, profile: profile)
        let today = calendar.startOfDay(for: now)
        return (0..<count).reversed().map { ago in
            let start = calendar.date(byAdding: .day, value: -ago, to: today)!
            let end = calendar.date(byAdding: .day, value: 1, to: start)!
            return Day(date: start, activity: DailyActivity(
                day: Int(start.timeIntervalSince1970)..<Int(end.timeIntervalSince1970), calories: calories, steps: steps,
                distance: distance, missed: missed,
                workouts: workouts.map { (start: Int($0.start), active: $0.active) }, restingRate: rate,
                weightKg: profile?.weightKg
            ))
        }
    }
}
