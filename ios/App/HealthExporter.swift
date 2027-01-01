import CoreLocation
import Foundation
import HealthKit

/// Saves the watch's records to Apple Health.
@MainActor
final class HealthExporter: ObservableObject {
    enum State: Equatable {
        case off, on
        /// This copy of the app was signed without Apple Health, or the device has none.
        case unavailable
        case failed(String)
    }

    @Published private(set) var state: State
    private let store = HKHealthStore()
    private let defaults = UserDefaults.standard
    private var isExporting = false
    private var isExportingWalks = false

    private static let enabledKey = "healthEnabled"
    private static let cursorKey = "healthCursor"
    private static let energyCursorKey = "healthEnergyCursor"
    private static let walksKey = "healthWalkEnergy"
    private static let walksSinceKey = "healthWalkEnergySince"
    private static let batchSize = 500

    init() {
        if !HKHealthStore.isHealthDataAvailable() || !Signing.allowsHealthKit {
            state = .unavailable
        } else {
            state = defaults.bool(forKey: Self.enabledKey) ? .on : .off
        }
    }

    private static let types: [HealthType: HKSampleType] = [
        .steps: HKQuantityType(.stepCount),
        .distance: HKQuantityType(.distanceWalkingRunning),
        .floors: HKQuantityType(.flightsClimbed),
        .heartRate: HKQuantityType(.heartRate),
        .sleep: HKCategoryType(.sleepAnalysis)
    ]

    /// What Galaxios Health measures with Samsung's sensors.
    private static let readings: Set<HKSampleType> = [
        HKQuantityType(.oxygenSaturation), HKQuantityType(.heartRateVariabilitySDNN),
        HKQuantityType(.bodyFatPercentage), HKQuantityType(.leanBodyMass), HKCategoryType(.mindfulSession)
    ]

    private static let shared = Set(types.values).union([HKWorkoutType.workoutType(), HKSeriesType.workoutRoute()])
        .union(readings).union([HKQuantityType(.activeEnergyBurned)])

    /// Height, weight, sex and age: the watch needs them for body composition. And what the iPhone
    /// counted, for walks without the watch.
    private static let read: Set<HKObjectType> = [
        HKQuantityType(.stepCount), HKQuantityType(.distanceWalkingRunning), HKQuantityType(.flightsClimbed),
        HKQuantityType(.height), HKQuantityType(.bodyMass),
        HKCharacteristicType(.biologicalSex), HKCharacteristicType(.dateOfBirth)
    ]

    /// Turned on by a version that didn't know workouts, Samsung's sensors or active energy yet.
    var shouldAskAgain: Bool {
        state != .off && state != .unavailable
            && (store.authorizationStatus(for: HKWorkoutType.workoutType()) == .notDetermined
                || store.authorizationStatus(for: HKQuantityType(.oxygenSaturation)) == .notDetermined
                || store.authorizationStatus(for: HKCategoryType(.mindfulSession)) == .notDetermined
                || store.authorizationStatus(for: HKQuantityType(.activeEnergyBurned)) == .notDetermined)
    }

    func turnOn() async {
        do {
            try await store.requestAuthorization(toShare: Self.shared, read: Self.read)
            defaults.set(true, forKey: Self.enabledKey)
            state = .on
        } catch {
            state = .failed(error.localizedDescription)
        }
    }

    func turnOff() {
        defaults.set(false, forKey: Self.enabledKey)
        state = .off
    }

    /// The watch as Health lists it as the source: a Galaxy Watch, a Pixel Watch or another.
    /// Nonisolated: it only builds an HKDevice from the watch's details and touches no state.
    nonisolated static func device(_ watch: WatchDetails?) -> HKDevice {
        HKDevice(
            name: watch?.family ?? "Galaxy Watch", manufacturer: watch?.makerName ?? "Samsung", model: watch?.model,
            hardwareVersion: nil, firmwareVersion: nil, softwareVersion: nil, localIdentifier: nil,
            udiDeviceIdentifier: nil
        )
    }

    /// Saves what hasn't been saved yet. Harmless to repeat: every sample carries a sync
    /// identifier, so Health never ends up with one twice.
    func export(_ archive: HealthArchive, watch: WatchDetails?) async {
        guard defaults.bool(forKey: Self.enabledKey), state != .unavailable, !isExporting else { return }
        isExporting = true
        defer { isExporting = false }

        let device = Self.device(watch)
        let allowed = Set(Self.types.filter { store.authorizationStatus(for: $0.value) == .sharingAuthorized }.keys)
        guard !allowed.isEmpty else {
            state = .failed("Allow Galaxios in Health › your picture › Apps.")
            return
        }
        // "store/id", so a reinstalled watch app starts from the beginning
        let saved = defaults.string(forKey: Self.cursorKey)?.split(separator: "/") ?? []
        let cursor = saved.first.map(String.init) == String(archive.storeId) ? UInt32(saved.last ?? "") ?? 0 : 0
        let waiting = archive.records.filter { $0.id > cursor }
        do {
            for start in stride(from: 0, to: waiting.count, by: Self.batchSize) {
                let batch = waiting[start..<min(start + Self.batchSize, waiting.count)]
                let samples = batch.filter { allowed.contains($0.type) }
                    .compactMap { Self.sample($0, storeId: archive.storeId, device: device) }
                if !samples.isEmpty { try await store.save(samples) }
                defaults.set("\(archive.storeId)/\(batch.last!.id)", forKey: Self.cursorKey)
            }
            try await exportEnergy(archive, device: device)
            state = .on
        } catch {
            state = .failed(error.localizedDescription)
        }
    }

    /// Kilocalories a second at rest, for taking them off the watch's.
    private static func restingRate(_ records: [HealthRecord]) -> Double? {
        ActiveEnergy.restingRate(records, profile: BodyProfile.load())
    }

    /// With a cursor of its own: it came later than the others, and starts with the day it's allowed.
    private func exportEnergy(_ archive: HealthArchive, device: HKDevice) async throws {
        let calories = archive.byType[.calories] ?? [], distance = archive.byType[.distance] ?? []
        guard store.authorizationStatus(for: HKQuantityType(.activeEnergyBurned)) == .sharingAuthorized else { return }
        let rate = Self.restingRate(calories), weight = BodyProfile.load()?.weightKg
        guard rate != nil || weight != nil else { return }
        let waiting = Self.waitingEnergy(
            (calories + distance).sorted { $0.id < $1.id }, storeId: archive.storeId,
            cursor: defaults.string(forKey: Self.energyCursorKey)
        )
        guard let last = waiting.last else { return }
        let samples = ActiveEnergy.samples(
            waiting, calories: calories, distance: distance, restingRate: rate, weightKg: weight
        ).map { Self.energySample($0.record, kcal: $0.kcal, storeId: archive.storeId, device: device) }
        for start in stride(from: 0, to: samples.count, by: Self.batchSize) {
            try await store.save(Array(samples[start..<min(start + Self.batchSize, samples.count)]))
        }
        // All or nothing: a sample saved twice replaces itself
        defaults.set("\(archive.storeId)/\(last.id)", forKey: Self.energyCursorKey)
    }

    /// What walks without the watch burned, for the Move ring. They have the times of the iPhone's own
    /// records: should it ever count their energy itself, Health takes only one of the two.
    func exportWalks(_ archive: HealthArchive, now: Date = .now, calendar: Calendar = .current) async {
        let type = HKQuantityType(.activeEnergyBurned)
        guard defaults.bool(forKey: Self.enabledKey), state != .unavailable, !isExportingWalks,
              store.authorizationStatus(for: type) == .sharingAuthorized,
              let weight = BodyProfile.load()?.weightKg else { return }
        isExportingWalks = true
        defer { isExportingWalks = false }
        // Older days were lived without them
        if defaults.object(forKey: Self.walksSinceKey) == nil {
            defaults.set(calendar.startOfDay(for: now).timeIntervalSince1970, forKey: Self.walksSinceKey)
        }
        // The iPhone's walks are read a week back: the day at the edge is no longer whole
        let from = max(defaults.double(forKey: Self.walksSinceKey), now.timeIntervalSince1970 - 6 * 86_400)
        let change = PhoneWalks.energy(
            missed: archive.missed[.distance] ?? [], weightKg: weight,
            saved: defaults.dictionary(forKey: Self.walksKey) as? [String: Double] ?? [:], from: Int(from)
        )
        do {
            if !change.delete.isEmpty {
                try await store.deleteObjects(of: type, predicate: HKQuery.predicateForObjects(
                    withMetadataKey: HKMetadataKeySyncIdentifier, allowedValues: change.delete.map(Self.walkIdentifier)
                ))
            }
            if !change.save.isEmpty {
                // A later version replaces the one before
                try await store.save(change.save.map { Self.walkSample($0, version: Int(now.timeIntervalSince1970)) })
            }
            defaults.set(change.saved, forKey: Self.walksKey)
        } catch {
            // Health is locked with the iPhone: the next time has the same to do
        }
    }

    nonisolated private static func walkIdentifier(_ id: String) -> String { "watchbridge-phone-\(id)-active" }

    nonisolated static func walkSample(_ energy: PhoneWalks.Energy, version: Int) -> HKSample {
        HKQuantitySample(
            type: HKQuantityType(.activeEnergyBurned), quantity: HKQuantity(unit: .kilocalorie(), doubleValue: energy.kcal),
            start: energy.record.startDate, end: energy.record.endDate,
            metadata: [HKMetadataKeySyncIdentifier: walkIdentifier(energy.id), HKMetadataKeySyncVersion: version]
        )
    }

    /// Steps, distance and floors this iPhone counted in the last week. Nil if they can't be read,
    /// as while it's locked; an empty answer may also mean it isn't allowed.
    func phoneWalks(now: Date = .now) async -> [HealthType: [HealthRecord]]? {
        guard defaults.bool(forKey: Self.enabledKey), state != .unavailable else { return nil }
        let week = HKQuery.predicateForSamples(withStart: now.addingTimeInterval(-7 * 86_400), end: nil)
        var result: [HealthType: [HealthRecord]] = [:]
        for (type, kind, unit) in [
            (HealthType.steps, HKQuantityTypeIdentifier.stepCount, HKUnit.count()),
            (.distance, .distanceWalkingRunning, .meter()), (.floors, .flightsClimbed, .count())
        ] {
            let descriptor = HKSampleQueryDescriptor(
                predicates: [.quantitySample(type: HKQuantityType(kind), predicate: week)],
                sortDescriptors: [SortDescriptor(\.startDate)]
            )
            guard let samples = try? await descriptor.result(for: store) else { return nil }
            result[type] = samples.filter {
                // Counted by the iPhone itself, not written by an app or an Apple Watch
                $0.sourceRevision.source.bundleIdentifier.hasPrefix("com.apple.health")
                    && $0.sourceRevision.productType?.hasPrefix("iPhone") == true
            }.map {
                HealthRecord(
                    id: 0, type: type, start: UInt32($0.startDate.timeIntervalSince1970),
                    duration: UInt16(clamping: Int($0.endDate.timeIntervalSince($0.startDate).rounded())),
                    value: Float($0.quantity.doubleValue(for: unit))
                )
            }
        }
        return result
    }

    /// The first time only today's: older days were lived without them.
    nonisolated static func waitingEnergy(
        _ records: [HealthRecord], storeId: UInt64, cursor: String?, now: Date = .now, calendar: Calendar = .current
    ) -> [HealthRecord] {
        guard let saved = cursor?.split(separator: "/"), let last = saved.last.flatMap({ UInt32($0) }) else {
            let today = calendar.startOfDay(for: now)
            return records.filter { $0.startDate >= today }
        }
        return saved.first.map(String.init) == String(storeId) ? records.filter { $0.id > last } : records
    }

    nonisolated static func energySample(
        _ record: HealthRecord, kcal: Double, storeId: UInt64, device: HKDevice?
    ) -> HKSample {
        HKQuantitySample(
            type: HKQuantityType(.activeEnergyBurned), quantity: HKQuantity(unit: .kilocalorie(), doubleValue: kcal),
            start: record.startDate, end: record.endDate, device: device,
            metadata: [HKMetadataKeySyncIdentifier: "watchbridge-\(storeId)-\(record.id)-active", HKMetadataKeySyncVersion: 1]
        )
    }

    /// Saves a workout with its route; true when it's there. The steps, distance and heart rate
    /// of that time come with the other records, so they aren't added again.
    /// A measurement from Galaxios Health. Returns true when Health has it, or doesn't want it.
    func save(reading: WatchReading, watch: WatchDetails?) async -> Bool {
        guard defaults.bool(forKey: Self.enabledKey), state != .unavailable else { return true }
        let device = Self.device(watch)
        func sample(
            _ type: HKQuantityTypeIdentifier, _ unit: HKUnit, _ value: Double?, at: Date? = nil, part: String = ""
        ) -> HKSample? {
            let quantityType = HKQuantityType(type)
            guard let value, store.authorizationStatus(for: quantityType) == .sharingAuthorized else { return nil }
            return HKQuantitySample(
                type: quantityType, quantity: HKQuantity(unit: unit, doubleValue: value),
                start: at ?? reading.date, end: at ?? reading.date, device: device,
                metadata: [HKMetadataKeySyncIdentifier: "watchbridge-\(reading.id)\(part)-\(type.rawValue)", HKMetadataKeySyncVersion: 1]
            )
        }
        func mindful() -> HKSample? {
            let type = HKCategoryType(.mindfulSession)
            guard store.authorizationStatus(for: type) == .sharingAuthorized else { return nil }
            let start = reading.value("start").map { Date(timeIntervalSince1970: $0) }
                ?? reading.date.addingTimeInterval(-60 * (reading.value("minutes") ?? 1))
            return HKCategorySample(
                type: type, value: HKCategoryValue.notApplicable.rawValue, start: start, end: reading.date, device: device,
                metadata: [HKMetadataKeySyncIdentifier: "watchbridge-\(reading.id)", HKMetadataKeySyncVersion: 1]
            )
        }
        let bpm = HKUnit.count().unitDivided(by: .minute())
        let samples: [HKSample?] = switch reading.kind {
        case .heart: [sample(.heartRate, bpm, reading.value("hr"))]
        case .oxygen: [sample(.oxygenSaturation, .percent(), reading.value("spo2").map { $0 / 100 }),
                       sample(.heartRate, bpm, reading.value("hr"))]
        case .hrv: [sample(.heartRateVariabilitySDNN, .secondUnit(with: .milli), reading.value("sdnn")),
                    sample(.heartRate, bpm, reading.value("hr"))]
        case .body: [sample(.bodyFatPercentage, .percent(), reading.value("fat").map { $0 / 100 }),
                     sample(.leanBodyMass, .gramUnit(with: .kilo), reading.value("lean"))]
        case .breathe: [mindful(), sample(.heartRate, bpm, reading.value("hr"))]
        // Every five still minutes of the night, as Apple Watch does it
        case .night: (reading.windows ?? []).map { window in
            window.count >= 2
                ? sample(.heartRateVariabilitySDNN, .secondUnit(with: .milli), window[1],
                         at: Date(timeIntervalSince1970: window[0]), part: "-\(Int(window[0]))")
                : nil
        }
        case .ecg: [sample(.heartRate, bpm, reading.value("hr"))]
        // Apple Health has no place for skin temperature or sweat loss: they stay in Galaxios
        case .skin, .sweat: []
        }
        let ready = samples.compactMap { $0 }
        guard !ready.isEmpty else { return true }
        do {
            try await store.save(ready)
            return true
        } catch {
            return false
        }
    }

    /// For body composition on the watch, from what Health knows.
    func profile() async -> [String: Any]? {
        guard defaults.bool(forKey: Self.enabledKey), state != .unavailable else { return nil }
        func latest(_ type: HKQuantityTypeIdentifier, _ unit: HKUnit) async -> Double? {
            let descriptor = HKSampleQueryDescriptor(
                predicates: [.quantitySample(type: HKQuantityType(type))],
                sortDescriptors: [SortDescriptor(\.endDate, order: .reverse)], limit: 1
            )
            return try? await descriptor.result(for: store).first?.quantity.doubleValue(for: unit)
        }
        guard let height = await latest(.height, .meterUnit(with: .centi)),
              let weight = await latest(.bodyMass, .gramUnit(with: .kilo)) else { return nil }
        var profile: [String: Any] = ["h": height, "w": weight]
        if let sex = try? store.biologicalSex().biologicalSex, sex == .male || sex == .female {
            profile["male"] = sex == .male
        }
        if let birth = try? store.dateOfBirthComponents(), let date = Calendar.current.date(from: birth),
           let age = Calendar.current.dateComponents([.year], from: date, to: .now).year {
            profile["age"] = age
        }
        return profile
    }

    /// [calories] are the archive's, to tell what the body burns at rest.
    func save(_ workout: Workout, name: String, watch: WatchDetails?, calories: [HealthRecord]) async -> Bool {
        guard defaults.bool(forKey: Self.enabledKey), state != .unavailable,
              store.authorizationStatus(for: HKWorkoutType.workoutType()) == .sharingAuthorized else { return false }
        let device = Self.device(watch)
        // Only the workout's own total. The samples of that time come with the other records, so
        // they aren't added again
        let energy = Self.restingRate(calories).flatMap {
            ActiveEnergy.active(total: workout.calories, seconds: Double(workout.active), restingRate: $0)
        }
        let saved = HKWorkout(
            activityType: workout.sport.healthType, start: workout.startDate, end: workout.endDate,
            duration: TimeInterval(workout.active), totalEnergyBurned: energy.map { HKQuantity(unit: .kilocalorie(), doubleValue: $0) },
            totalDistance: workout.distance > 0 ? HKQuantity(unit: .meter(), doubleValue: workout.distance) : nil,
            device: device,
            metadata: [
                HKMetadataKeySyncIdentifier: "watchbridge-workout-\(workout.id)", HKMetadataKeySyncVersion: 1,
                HKMetadataKeyIndoorWorkout: workout.sport.isIndoor, HKMetadataKeyWorkoutBrandName: name
            ]
        )
        do {
            try await store.save(saved)
        } catch { return false }
        guard workout.hasRoute, store.authorizationStatus(for: HKSeriesType.workoutRoute()) == .sharingAuthorized
        else { return true }
        let locations = workout.points.compactMap { point -> CLLocation? in
            guard let coordinate = point.coordinate else { return nil }
            return CLLocation(
                coordinate: coordinate, altitude: point.altitude ?? 0, horizontalAccuracy: 8,
                verticalAccuracy: point.altitude == nil ? -1 : 5,
                timestamp: workout.startDate.addingTimeInterval(TimeInterval(point.time))
            )
        }
        let route = HKWorkoutRouteBuilder(healthStore: store, device: device)
        // Without the route the workout is still worth keeping
        try? await route.insertRouteData(locations)
        _ = try? await route.finishRoute(with: saved, metadata: nil)
        return true
    }

    static func sample(_ record: HealthRecord, storeId: UInt64, device: HKDevice?) -> HKSample? {
        let metadata: [String: Any] = [
            HKMetadataKeySyncIdentifier: "watchbridge-\(storeId)-\(record.id)",
            HKMetadataKeySyncVersion: 1
        ]
        func quantity(_ type: HKQuantityTypeIdentifier, _ unit: HKUnit, _ value: Double) -> HKSample {
            HKQuantitySample(
                type: HKQuantityType(type), quantity: HKQuantity(unit: unit, doubleValue: value),
                start: record.startDate, end: record.endDate, device: device, metadata: metadata
            )
        }
        let value = Double(record.value)
        switch record.type {
        case .steps: return quantity(.stepCount, .count(), value.rounded())
        case .distance: return quantity(.distanceWalkingRunning, .meter(), value)
        case .floors: return quantity(.flightsClimbed, .count(), value.rounded())
        case .heartRate: return quantity(.heartRate, .count().unitDivided(by: .minute()), value)
        case .sleep:
            return HKCategorySample(
                type: HKCategoryType(.sleepAnalysis),
                value: HKCategoryValueSleepAnalysis.asleepUnspecified.rawValue,
                start: record.startDate, end: record.endDate, device: device, metadata: metadata
            )
        // Includes energy burned at rest: see exportEnergy
        case .calories: return nil
        }
    }
}
