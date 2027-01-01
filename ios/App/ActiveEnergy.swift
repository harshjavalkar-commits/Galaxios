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

    /// What was burned on top of rest. Nil when that's nothing worth keeping.
    static func active(total: Double, seconds: Double, restingRate: Double) -> Double? {
        guard seconds > 0 else { return nil }
        let active = total - restingRate * seconds
        return active >= 0.1 ? active : nil
    }
}
