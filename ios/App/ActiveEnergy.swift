import Foundation

/// The watch counts everything burned, including at rest. Apple Health keeps active energy apart,
/// and only that fills the Move ring, so what the body burns at rest is taken off here.
enum ActiveEnergy {
    /// Mifflin-St Jeor: kilocalories a day at rest.
    static func restingPerDay(heightCm: Double, weightKg: Double, isMale: Bool, age: Int) -> Double {
        10 * weightKg + 6.25 * heightCm - 5 * Double(age) + (isMale ? 5 : -161)
    }

    /// Kilocalories a second at rest. The watch has its own idea of it, which its quietest tenth
    /// shows. The higher of the two counts, so that rest doesn't pass for movement, but not much
    /// more than the body profile says: a watch worn only on walks has no quiet readings.
    /// Nil with nothing to go by.
    static func restingRate(_ records: [HealthRecord], restingPerDay: Double?) -> Double? {
        let rates = records.filter { $0.duration >= 60 && $0.value > 0 }
            .map { Double($0.value) / Double($0.duration) }.sorted()
        let measured = rates.count >= 50 ? rates[rates.count / 10] : nil
        guard let expected = restingPerDay.map({ $0 / 86_400 }) else { return measured }
        return max(expected, min(measured ?? 0, expected * 1.3))
    }

    static func restingRate(_ records: [HealthRecord], profile: BodyProfile?) -> Double? {
        restingRate(records, restingPerDay: profile.map {
            restingPerDay(heightCm: $0.heightCm, weightKg: $0.weightKg, isMale: $0.isMale, age: $0.age)
        })
    }

    /// Kilocalories on top of rest for carrying a kilogram a kilometre, on foot. The watch leaves the
    /// calories of short walks out, or gives none at all: then the distance has to tell. 0.6 is what the
    /// height-weight-speed equation (Ludlow and Weyand, 2016) comes to without rest, nearly the same at
    /// any walking speed; running takes about 1. The same numbers are in DailyActivity.kt.
    static let walking = 0.6, running = 1.0
    /// Metres a second: nobody walks this fast for long.
    static let runningSpeed = 2.2

    static func walked(metres: Double, seconds: Double, weightKg: Double) -> Double {
        let isRun = seconds >= 60 && metres / seconds >= runningSpeed
        return (isRun ? running : walking) * weightKg * metres / 1000
    }

    static func walked(_ record: HealthRecord, weightKg: Double) -> Double {
        walked(metres: Double(record.value), seconds: Double(record.duration), weightKg: weightKg)
    }

    /// For Health: every record of [calories] and [distance] after the cursor, as active energy. A
    /// distance counts with the calories of its time, and on its own only where there are none.
    static func samples(
        _ waiting: [HealthRecord], calories: [HealthRecord], distance: [HealthRecord], restingRate: Double?, weightKg: Double?
    ) -> [(record: HealthRecord, kcal: Double)] {
        guard let first = waiting.map(\.start).min(), let last = waiting.map(\.start).max() else { return [] }
        // A record lasts at most this long
        let near = Int(first) - Int(UInt16.max)...Int(last) + Int(UInt16.max)
        let calories = calories.filter { near.contains(Int($0.start)) }, distance = distance.filter { near.contains(Int($0.start)) }
        func covers(_ energy: HealthRecord, _ walk: HealthRecord) -> Bool {
            energy.start <= walk.start && Int(walk.start) < max(energy.end, Int(energy.start) + 1)
        }
        return waiting.compactMap { record in
            var kcal = 0.0
            if record.type == .calories {
                if let restingRate {
                    kcal = active(total: Double(record.value), seconds: Double(record.duration), restingRate: restingRate) ?? 0
                }
                if let weightKg {
                    // Records may overlap: a walk counts with the first that has it
                    let walks = distance.filter { walk in
                        covers(record, walk) && calories.first { covers($0, walk) }?.id == record.id
                    }
                    kcal = max(kcal, walks.reduce(0) { $0 + walked($1, weightKg: weightKg) })
                }
            } else if let weightKg, !calories.contains(where: { covers($0, record) }) {
                kcal = walked(record, weightKg: weightKg)
            }
            return kcal >= 0.1 ? (record, kcal) : nil
        }
    }

    /// What was burned on top of rest. Nil when that's nothing worth keeping.
    static func active(total: Double, seconds: Double, restingRate: Double) -> Double? {
        guard seconds > 0 else { return nil }
        let active = total - restingRate * seconds
        return active >= 0.1 ? active : nil
    }
}
