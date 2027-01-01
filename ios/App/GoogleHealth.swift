import AuthenticationServices
import CryptoKit
import Foundation
import HealthKit
import Security

// Reads what a Pixel Watch (or a Fitbit) measured from Google's cloud, through the Google Health
// API, and saves it to Apple Health: sleep stages, blood oxygen, heart rate variability, resting
// heart rate, breathing rate and cardio fitness (VO2 max). ECGs become PDFs in Galaxios, like the
// Galaxy Watch's: Health takes ECGs only from Apple Watch. Workouts the Pixel tracked itself
// become Health workouts. Wear OS keeps these from other apps on the watch, so the cloud is
// the only way to get them. docs/google-health.md says how to set up the Google Cloud project.

/// One measurement from Google, ready to become a Health sample.
struct GoogleSample: Equatable {
    enum Kind: Equatable {
        case sleep(HKCategoryValueSleepAnalysis)
        /// 0...1
        case oxygen
        /// Milliseconds. Google measures RMSSD; Health only has a place for SDNN.
        case hrv
        case restingHeartRate
        case respiratoryRate
        /// An ECG's average.
        case heartRate
        /// mL/(kg·min)
        case vo2Max
    }

    let kind: Kind
    let start: Date
    let end: Date
    let value: Double
    /// The same measurement always gets the same one, so Health never has it twice.
    let syncId: String
    /// Higher when Google changed it, for example when a sleep was edited.
    let version: Int
}

/// A workout the watch tracked, ready to become a Health workout.
struct GoogleWorkout: Equatable {
    let activity: HKWorkoutActivityType
    let name: String
    let start: Date
    let end: Date
    /// Without the pauses.
    let duration: TimeInterval
    let meters: Double?
    let isIndoor: Bool
    let syncId: String
    let version: Int
}

/// The data types read, with the field their filters use.
enum GoogleDataType: String, CaseIterable {
    case sleep
    case oxygenSaturation = "oxygen-saturation"
    case heartRateVariability = "heart-rate-variability"
    case dailyRestingHeartRate = "daily-resting-heart-rate"
    case dailyRespiratoryRate = "daily-respiratory-rate"
    case dailyVo2Max = "daily-vo2-max"
    case electrocardiogram
    case exercise

    var scope: String {
        let name = switch self {
        case .sleep: "sleep.readonly"
        case .dailyVo2Max, .exercise: "activity_and_fitness.readonly"
        case .electrocardiogram: "ecg.readonly"
        default: "health_metrics_and_measurements.readonly"
        }
        return "https://www.googleapis.com/auth/googlehealth." + name
    }

    /// The most per page. Sleep allows no more than 25, and an ECG carries thousands of samples.
    var pageSize: Int {
        switch self {
        case .sleep, .electrocardiogram, .exercise: 25
        default: 10000
        }
    }

    /// Only what the watch tracked: no manual logs, and nothing other apps wrote, such as
    /// workouts that came from Apple Health and would come back twice.
    var sourceFamily: String? {
        self == .exercise ? "users/me/dataSourceFamilies/google-wearables" : nil
    }

    /// Everything since a moment, in the API's filter language (https://google.aip.dev/160).
    func filter(since: Date, calendar: Calendar = .current) -> String {
        let field = rawValue.replacingOccurrences(of: "-", with: "_")
        switch self {
        case .sleep:
            return "sleep.interval.end_time >= \"\(GoogleTime.format(since))\""
        case .oxygenSaturation, .heartRateVariability:
            return "\(field).sample_time.physical_time >= \"\(GoogleTime.format(since))\""
        case .electrocardiogram:
            return "electrocardiogram.interval.start_time >= \"\(GoogleTime.format(since))\""
        case .exercise:
            // Sessions filter only by local start time, so start a day early
            let day = calendar.dateComponents([.year, .month, .day], from: since.addingTimeInterval(-86_400))
            return String(format: "exercise.interval.civil_start_time >= \"%04d-%02d-%02d\"", day.year!, day.month!, day.day!)
        case .dailyRestingHeartRate, .dailyRespiratoryRate, .dailyVo2Max:
            let day = calendar.dateComponents([.year, .month, .day], from: since)
            return String(format: "\(field).date >= \"%04d-%02d-%02d\"", day.year!, day.month!, day.day!)
        }
    }
}

enum GoogleTime {
    private static let fractional: ISO8601DateFormatter = {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return formatter
    }()
    private static let whole = ISO8601DateFormatter()

    static func parse(_ text: Any?) -> Date? {
        guard let text = text as? String else { return nil }
        return fractional.date(from: text) ?? whole.date(from: text)
    }

    static func format(_ date: Date) -> String { whole.string(from: date) }
}

/// Turns the API's data points into samples. Pure, so it can be tested.
enum GoogleHealthMapper {
    /// int64 values come as strings, doubles as numbers.
    static func number(_ value: Any?) -> Double? {
        switch value {
        case let value as NSNumber: value.doubleValue
        case let value as String: Double(value)
        default: nil
        }
    }

    /// A day in the user's time zone, as {year, month, day}: the whole of it.
    static func day(_ value: Any?, calendar: Calendar) -> (start: Date, end: Date)? {
        guard let date = value as? [String: Any],
              let start = calendar.date(from: DateComponents(
                year: date["year"] as? Int, month: date["month"] as? Int, day: date["day"] as? Int)),
              let end = calendar.date(byAdding: .day, value: 1, to: start) else { return nil }
        return (start, end)
    }

    static func stage(_ type: String) -> HKCategoryValueSleepAnalysis? {
        switch type {
        case "LIGHT": .asleepCore
        case "DEEP": .asleepDeep
        case "REM": .asleepREM
        case "ASLEEP": .asleepUnspecified
        // Google doesn't count restless minutes as asleep either
        case "AWAKE", "RESTLESS": .awake
        default: nil
        }
    }

    static func samples(_ point: [String: Any], calendar: Calendar = .current) -> [GoogleSample] {
        guard let name = point["name"] as? String else { return [] }
        let id = "google-health-" + name

        if let sleep = point["sleep"] as? [String: Any] {
            let metadata = sleep["metadata"] as? [String: Any] ?? [:]
            // Still being worked on: the next sync picks it up
            if metadata["processed"] as? Bool == false { return [] }
            guard let interval = sleep["interval"] as? [String: Any],
                  let start = GoogleTime.parse(interval["startTime"]),
                  let end = GoogleTime.parse(interval["endTime"]), end > start else { return [] }
            let version = Int(GoogleTime.parse(sleep["updateTime"])?.timeIntervalSince1970 ?? 1)
            var result = [GoogleSample(
                kind: .sleep(.inBed), start: start, end: end, value: 0, syncId: id + "-inbed", version: version
            )]
            let stages = sleep["stages"] as? [[String: Any]] ?? []
            for (index, segment) in stages.enumerated() {
                guard let type = segment["type"] as? String, let value = stage(type),
                      let from = GoogleTime.parse(segment["startTime"]),
                      let to = GoogleTime.parse(segment["endTime"]), to > from else { continue }
                result.append(GoogleSample(
                    kind: .sleep(value), start: from, end: to, value: 0, syncId: "\(id)-\(index)", version: version
                ))
            }
            return result
        }

        func instant(_ body: [String: Any], _ kind: GoogleSample.Kind, _ value: Double?) -> [GoogleSample] {
            guard let value, let sample = body["sampleTime"] as? [String: Any],
                  let time = GoogleTime.parse(sample["physicalTime"]) else { return [] }
            return [GoogleSample(kind: kind, start: time, end: time, value: value, syncId: id, version: 1)]
        }
        func daily(_ body: [String: Any], _ kind: GoogleSample.Kind, _ value: Double?) -> [GoogleSample] {
            guard let value, let range = Self.day(body["date"], calendar: calendar) else { return [] }
            return [GoogleSample(kind: kind, start: range.start, end: range.end, value: value, syncId: id, version: 1)]
        }

        if let body = point["oxygenSaturation"] as? [String: Any] {
            return instant(body, .oxygen, number(body["percentage"]).map { $0 / 100 })
        }
        if let body = point["heartRateVariability"] as? [String: Any] {
            return instant(body, .hrv, number(body["rootMeanSquareOfSuccessiveDifferencesMilliseconds"]))
        }
        if let body = point["dailyRestingHeartRate"] as? [String: Any] {
            return daily(body, .restingHeartRate, number(body["beatsPerMinute"]))
        }
        if let body = point["dailyRespiratoryRate"] as? [String: Any] {
            return daily(body, .respiratoryRate, number(body["breathsPerMinute"]))
        }
        if let body = point["dailyVo2Max"] as? [String: Any] {
            // Estimated from age and sex alone, not measured
            if body["estimated"] as? Bool == true { return [] }
            return daily(body, .vo2Max, number(body["vo2Max"]))
        }
        if let body = point["electrocardiogram"] as? [String: Any] {
            guard let interval = body["interval"] as? [String: Any], let start = GoogleTime.parse(interval["startTime"]),
                  let bpm = number(body["beatsPerMinuteAvg"]) else { return [] }
            let end = GoogleTime.parse(interval["endTime"]) ?? start
            return [GoogleSample(kind: .heartRate, start: start, end: max(start, end), value: bpm, syncId: id, version: 1)]
        }
        return []
    }

    /// "1800s" or "1800.5s", as Google writes durations.
    static func duration(_ value: Any?) -> TimeInterval? {
        guard let text = value as? String, text.hasSuffix("s") else { return nil }
        return TimeInterval(text.dropLast())
    }

    static func workout(_ point: [String: Any]) -> GoogleWorkout? {
        guard let name = point["name"] as? String, let body = point["exercise"] as? [String: Any],
              let interval = body["interval"] as? [String: Any],
              let start = GoogleTime.parse(interval["startTime"]), let end = GoogleTime.parse(interval["endTime"]),
              end > start else { return nil }
        let type = body["exerciseType"] as? String ?? "OTHER"
        let summary = body["metricsSummary"] as? [String: Any] ?? [:]
        let meters = number(summary["distanceMillimeters"]).map { $0 / 1000 }
        return GoogleWorkout(
            activity: activities[type] ?? .other,
            name: body["displayName"] as? String ?? "Workout",
            start: start, end: end,
            duration: min(duration(body["activeDuration"]) ?? end.timeIntervalSince(start), end.timeIntervalSince(start)),
            meters: meters.flatMap { $0 > 0 ? $0 : nil },
            isIndoor: indoor.contains(type),
            syncId: "google-health-" + name,
            version: Int(GoogleTime.parse(body["updateTime"])?.timeIntervalSince1970 ?? 1)
        )
    }

    /// Google has hundreds of exercise types; the rest are "other", under Google's own name.
    static let activities: [String: HKWorkoutActivityType] = [
        "RUNNING": .running, "TREADMILL": .running, "TRAIL_RUN": .running, "TRACK_RUN": .running,
        "INCLINE_RUN": .running, "ULTRA_RUNNING": .running, "STROLLER_RUN": .running, "SKYRUNNING": .running,
        "WALKING": .walking, "TREADMILL_WALK": .walking, "INCLINE_WALK": .walking, "POWER_WALKING": .walking,
        "NORDIC_WALKING": .walking, "DOG_WALKING": .walking, "STROLLER_WALK": .walking, "RACE_WALKING": .walking,
        "WALK_WITH_WEIGHTS": .walking, "RUCKING": .walking,
        "HIKING": .hiking, "BACKPACKING": .hiking, "MOUNTAINEERING": .climbing,
        "BIKING": .cycling, "OUTDOOR_BIKE": .cycling, "MOUNTAIN_BIKE": .cycling, "GRAVEL_BIKING": .cycling,
        "STATIONARY_BIKE": .cycling, "SPINNING": .cycling, "SOULCYCLE": .cycling, "TRACK_CYCLING": .cycling,
        "ELECTRIC_BIKE": .cycling, "BMX": .cycling, "CYCLOCROSS": .cycling, "HAND_CYCLING": .handCycling,
        "SWIMMING": .swimming, "SWIMMING_POOL": .swimming, "SWIMMING_OPEN_WATER": .swimming,
        "ELLIPTICAL": .elliptical, "STAIRCLIMBER": .stairClimbing, "ROWING_MACHINE": .rowing, "ROWING": .rowing,
        "WEIGHTS": .traditionalStrengthTraining, "WEIGHTLIFTING": .traditionalStrengthTraining,
        "FREE_WEIGHTS": .traditionalStrengthTraining, "WEIGHT_MACHINES": .traditionalStrengthTraining,
        "STRENGTH_TRAINING": .traditionalStrengthTraining, "POWERLIFTING": .traditionalStrengthTraining,
        "OLYMPIC_WEIGHTLIFTING": .traditionalStrengthTraining,
        "FUNCTIONAL_STRENGTH_TRAINING": .functionalStrengthTraining, "BODY_WEIGHT": .functionalStrengthTraining,
        "CALISTHENICS": .functionalStrengthTraining, "CROSSFIT": .crossTraining, "CROSS_TRAINING": .crossTraining,
        "CIRCUIT_TRAINING": .highIntensityIntervalTraining, "HIIT": .highIntensityIntervalTraining,
        "TABATA_WORKOUT": .highIntensityIntervalTraining, "INTERVAL_WORKOUT": .highIntensityIntervalTraining,
        "BOOTCAMP": .highIntensityIntervalTraining, "CORE_TRAINING": .coreTraining,
        "YOGA": .yoga, "YOGA_ASHTANGA": .yoga, "YOGA_BIKRAM": .yoga, "YOGA_HATHA": .yoga, "YOGA_POWER": .yoga,
        "YOGA_VINYASA": .yoga, "YOGA_YIN": .yoga, "YOGA_RESTORATIVE": .yoga, "YOGA_KUNDALINI": .yoga,
        "PILATES": .pilates, "MAT_PILATES": .pilates, "PILATES_REFORMER": .pilates, "CLUB_PILATES": .pilates,
        "BARRE_CLASS": .barre, "PURE_BARRE": .barre, "STRETCHING": .flexibility, "MOBILITY_TRAINING": .flexibility,
        "TAI_CHI": .taiChi, "MEDITATE": .mindAndBody, "DANCING": .socialDance, "ZUMBA": .cardioDance,
        "DANCE_CARDIO": .cardioDance, "AEROBIC_WORKOUT": .mixedCardio, "CARDIO_WORKOUT": .mixedCardio,
        "STEP_AEROBICS": .stepTraining, "STEP_TRAINING": .stepTraining, "JUMPING_ROPE": .jumpRope,
        "BOXING": .boxing, "KICKBOXING": .kickboxing, "CARDIO_KICKBOXING": .kickboxing, "MARTIAL_ARTS": .martialArts,
        "KARATE": .martialArts, "TAEKWONDO": .martialArts, "JUDO": .martialArts, "JIU_JITSU": .martialArts,
        "MIXED_MARTIAL_ARTS": .martialArts, "WRESTLING": .wrestling,
        "TENNIS": .tennis, "PICKELBALL": .pickleball, "PADEL": .paddleSports, "BADMINTON": .badminton,
        "TABLE_TENNIS": .tableTennis, "SQUASH": .squash, "RACQUETBALL": .racquetball, "GOLF": .golf,
        "SOCCER": .soccer, "BASKETBALL": .basketball, "VOLLEYBALL": .volleyball, "VOLLEYBALL_BEACH": .volleyball,
        "BASEBALL": .baseball, "SOFTBALL": .softball, "FOOTBALL_AMERICAN": .americanFootball,
        "FOOTBALL_AUSTRALIAN": .australianFootball, "RUGBY": .rugby, "HOCKEY": .hockey, "FIELD_HOCKEY": .hockey,
        "LACROSSE": .lacrosse, "CRICKET": .cricket, "HANDBALL": .handball, "BOWLING": .bowling,
        "CLIMBING": .climbing, "ROCK_CLIMBING": .climbing, "INDOOR_CLIMBING": .climbing, "BOULDERING": .climbing,
        "SKIING": .downhillSkiing, "DOWNHILL_SKI": .downhillSkiing, "CROSS_COUNTRY_SKI": .crossCountrySkiing,
        "SNOWBOARDING": .snowboarding, "SNOWSHOEING": .snowSports, "ICE_SKATING": .skatingSports,
        "SKATING": .skatingSports, "ROLLERBLADING": .skatingSports, "SKATEBOARDING": .skatingSports,
        "KAYAKING": .paddleSports, "CANOEING": .paddleSports, "PADDLEBOARDING": .paddleSports,
        "SURFING": .surfingSports, "SAILING": .sailing, "WATER_AEROBICS": .waterFitness,
        "WATER_POLO": .waterPolo, "GYMNASTICS": .gymnastics, "FENCING": .fencing, "EQUESTRIAN_SPORTS": .equestrianSports,
        "HORSEBACK_RIDING": .equestrianSports, "FISHING": .fishing, "HUNTING": .hunting, "GARDENING": .other,
        "WHEELCHAIR": .wheelchairWalkPace, "TRIATHLON": .swimBikeRun, "DUATHLON": .swimBikeRun
    ]

    static let indoor: Set<String> = [
        "TREADMILL", "TREADMILL_WALK", "INCLINE_RUN", "INCLINE_WALK", "STATIONARY_BIKE", "SPINNING", "SOULCYCLE",
        "SWIMMING_POOL", "ELLIPTICAL", "STAIRCLIMBER", "ROWING_MACHINE", "INDOOR_CLIMBING", "WEIGHTS",
        "WEIGHTLIFTING", "FREE_WEIGHTS", "WEIGHT_MACHINES", "STRENGTH_TRAINING", "YOGA", "PILATES",
        "PILATES_REFORMER", "BARRE_CLASS", "HIIT", "CIRCUIT_TRAINING", "CROSSFIT", "BOXING", "BASKETBALL"
    ]

    static func healthWorkout(_ workout: GoogleWorkout, device: HKDevice?) -> HKWorkout {
        HKWorkout(
            activityType: workout.activity, start: workout.start, end: workout.end, duration: workout.duration,
            // Google's calories include those burned at rest, which Health would count as active
            totalEnergyBurned: nil,
            totalDistance: workout.meters.map { HKQuantity(unit: .meter(), doubleValue: $0) },
            device: device,
            metadata: [
                HKMetadataKeySyncIdentifier: workout.syncId, HKMetadataKeySyncVersion: workout.version,
                HKMetadataKeyIndoorWorkout: workout.isIndoor, HKMetadataKeyWorkoutBrandName: workout.name
            ]
        )
    }

    /// What Google's ECG results are called, in the order WatchReading's "class" value counts them.
    static let ecgResults = [
        "NORMAL_SINUS_RHYTHM": "Sinus rhythm", "ATRIAL_FIBRILLATION": "Atrial fibrillation",
        "INCONCLUSIVE": "Inconclusive", "INCONCLUSIVE_HIGH_HEART_RATE": "Inconclusive: high heart rate",
        "INCONCLUSIVE_LOW_HEART_RATE": "Inconclusive: low heart rate", "UNREADABLE": "Unreadable",
        "NOT_ANALYZED": "Not analyzed"
    ]

    /// A Pixel ECG as the watch's "reading" message, so it joins the Galaxy Watch's ECGs: the
    /// trace in microvolts, 16-bit little-endian, base64.
    static func ecgReading(_ point: [String: Any]) -> [String: Any]? {
        guard let name = point["name"] as? String, let body = point["electrocardiogram"] as? [String: Any],
              let interval = body["interval"] as? [String: Any], let start = GoogleTime.parse(interval["startTime"])
        else { return nil }
        var json: [String: Any] = ["id": "google-health-" + name, "kind": "ecg", "at": start.timeIntervalSince1970]
        if let bpm = number(body["beatsPerMinuteAvg"]) { json["hr"] = bpm }
        if let hz = number(body["samplingFrequencyHertz"]), hz > 0 { json["hz"] = hz }
        if let result = body["resultClassification"] as? String, let text = ecgResults[result] { json["result"] = text }
        let scale = number(body["millivoltsScalingFactor"]).flatMap { $0 > 0 ? $0 : nil } ?? 1
        if let samples = body["waveformSamples"] as? [Any] {
            var trace = Data(capacity: samples.count * 2)
            for sample in samples {
                let microvolts = (number(sample) ?? 0) / scale * 1000
                let value = UInt16(bitPattern: Int16(clamping: Int(microvolts.rounded())))
                trace.append(UInt8(value & 0xff))
                trace.append(UInt8(value >> 8))
            }
            json["trace"] = trace.base64EncodedString()
        }
        return json
    }

    static func healthSample(_ sample: GoogleSample, device: HKDevice?) -> HKSample {
        let metadata: [String: Any] = [
            HKMetadataKeySyncIdentifier: sample.syncId, HKMetadataKeySyncVersion: sample.version,
            HKMetadataKeyWasUserEntered: false
        ]
        let bpm = HKUnit.count().unitDivided(by: .minute())
        func quantity(_ type: HKQuantityTypeIdentifier, _ unit: HKUnit) -> HKSample {
            HKQuantitySample(
                type: HKQuantityType(type), quantity: HKQuantity(unit: unit, doubleValue: sample.value),
                start: sample.start, end: sample.end, device: device, metadata: metadata
            )
        }
        switch sample.kind {
        case .sleep(let stage):
            return HKCategorySample(
                type: HKCategoryType(.sleepAnalysis), value: stage.rawValue, start: sample.start, end: sample.end,
                device: device, metadata: metadata
            )
        case .oxygen: return quantity(.oxygenSaturation, .percent())
        case .hrv: return quantity(.heartRateVariabilitySDNN, .secondUnit(with: .milli))
        case .restingHeartRate: return quantity(.restingHeartRate, bpm)
        case .respiratoryRate: return quantity(.respiratoryRate, bpm)
        case .heartRate: return quantity(.heartRate, bpm)
        case .vo2Max:
            let unit = HKUnit.literUnit(with: .milli).unitDivided(by: HKUnit.gramUnit(with: .kilo).unitMultiplied(by: .minute()))
            return quantity(.vo2Max, unit)
        }
    }
}

/// Signs in to Google with the user's own OAuth client, the way Google wants native apps to:
/// in the system browser, with PKCE and no client secret.
enum GoogleAuth {
    static let scopes = Array(Set(GoogleDataType.allCases.map(\.scope))).sorted()

    struct Tokens: Codable {
        var access: String
        var expires: Date
        var refresh: String?
        /// What the user allowed: Google lets them untick some. Nil from an older version.
        var scopes: [String]?
    }

    enum Failure: LocalizedError {
        case badClientId, cancelled, refused(String), signInExpired

        var errorDescription: String? {
            switch self {
            case .badClientId: "That doesn't look like an iOS client ID. It ends in .apps.googleusercontent.com."
            case .cancelled: "Sign-in was cancelled."
            case .refused(let reason): "Google said: \(reason)"
            case .signInExpired: "Sign in to Google again. Google ends test sign-ins after 7 days."
            }
        }
    }

    /// "123-abc.apps.googleusercontent.com" signs in back to "com.googleusercontent.apps.123-abc".
    static func redirectScheme(clientId: String) -> String? {
        let suffix = ".apps.googleusercontent.com"
        guard clientId.hasSuffix(suffix), clientId.count > suffix.count else { return nil }
        return "com.googleusercontent.apps." + clientId.dropLast(suffix.count)
    }

    static func base64URL(_ data: Data) -> String {
        data.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }

    static func challenge(for verifier: String) -> String {
        base64URL(Data(SHA256.hash(data: Data(verifier.utf8))))
    }

    /// Kept until it ends: iOS doesn't hold on to it.
    @MainActor private static var session: ASWebAuthenticationSession?

    @MainActor
    static func signIn(clientId: String, anchor: ASPresentationAnchor) async throws -> Tokens {
        guard let scheme = redirectScheme(clientId: clientId) else { throw Failure.badClientId }
        let redirect = scheme + ":/oauth2redirect"
        var random = [UInt8](repeating: 0, count: 32)
        _ = SecRandomCopyBytes(kSecRandomDefault, random.count, &random)
        let verifier = base64URL(Data(random))
        let state = UUID().uuidString

        var url = URLComponents(string: "https://accounts.google.com/o/oauth2/v2/auth")!
        url.queryItems = [
            .init(name: "client_id", value: clientId), .init(name: "redirect_uri", value: redirect),
            .init(name: "response_type", value: "code"), .init(name: "scope", value: scopes.joined(separator: " ")),
            .init(name: "code_challenge", value: challenge(for: verifier)),
            .init(name: "code_challenge_method", value: "S256"), .init(name: "state", value: state),
            // So Google hands out a refresh token every time, not only the first
            .init(name: "prompt", value: "consent"), .init(name: "access_type", value: "offline")
        ]

        let presenter = Presenter(anchor: anchor)
        defer { session = nil }
        let callback: URL = try await withCheckedThrowingContinuation { continuation in
            let session = ASWebAuthenticationSession(url: url.url!, callbackURLScheme: scheme) { url, error in
                if let url {
                    continuation.resume(returning: url)
                } else if (error as? ASWebAuthenticationSessionError)?.code == .canceledLogin {
                    continuation.resume(throwing: Failure.cancelled)
                } else {
                    continuation.resume(throwing: error ?? Failure.cancelled)
                }
            }
            session.presentationContextProvider = presenter
            Self.session = session
            session.start()
        }
        withExtendedLifetime(presenter) {}

        let items = URLComponents(url: callback, resolvingAgainstBaseURL: false)?.queryItems ?? []
        func item(_ name: String) -> String? { items.first { $0.name == name }?.value }
        if let error = item("error") { throw Failure.refused(error) }
        guard item("state") == state, let code = item("code") else { throw Failure.refused("no code") }
        return try await token([
            "client_id": clientId, "code": code, "code_verifier": verifier,
            "grant_type": "authorization_code", "redirect_uri": redirect
        ], keeping: nil)
    }

    static func refresh(_ tokens: Tokens, clientId: String) async throws -> Tokens {
        guard let refresh = tokens.refresh else { throw Failure.signInExpired }
        return try await token(
            ["client_id": clientId, "refresh_token": refresh, "grant_type": "refresh_token"], keeping: refresh
        )
    }

    private static func token(_ form: [String: String], keeping refresh: String?) async throws -> Tokens {
        var request = URLRequest(url: URL(string: "https://oauth2.googleapis.com/token")!)
        request.httpMethod = "POST"
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        var body = URLComponents()
        body.queryItems = form.map { URLQueryItem(name: $0.key, value: $0.value) }
        request.httpBody = Data((body.percentEncodedQuery ?? "").replacingOccurrences(of: "+", with: "%2B").utf8)
        let (data, _) = try await URLSession.shared.data(for: request)
        let json = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? [:]
        if let error = json["error"] as? String {
            // A refresh token that ran out, or access taken back in the Google account
            if error == "invalid_grant" { throw Failure.signInExpired }
            throw Failure.refused(json["error_description"] as? String ?? error)
        }
        guard let access = json["access_token"] as? String else { throw Failure.refused("no access token") }
        let lifetime = GoogleHealthMapper.number(json["expires_in"]) ?? 3600
        return Tokens(
            access: access, expires: Date().addingTimeInterval(lifetime - 60),
            refresh: json["refresh_token"] as? String ?? refresh,
            scopes: (json["scope"] as? String)?.split(separator: " ").map(String.init)
        )
    }

    private final class Presenter: NSObject, ASWebAuthenticationPresentationContextProviding {
        let anchor: ASPresentationAnchor
        init(anchor: ASPresentationAnchor) { self.anchor = anchor }
        func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor { anchor }
    }
}

/// The tokens, in the keychain and only on this iPhone.
enum GoogleKeychain {
    private static let query: [String: Any] = [
        kSecClass as String: kSecClassGenericPassword,
        kSecAttrService as String: "com.watchbridge.companion.google-health",
        kSecAttrAccount as String: "tokens"
    ]

    static func load() -> GoogleAuth.Tokens? {
        var result: AnyObject?
        var search = query
        search[kSecReturnData as String] = true
        guard SecItemCopyMatching(search as CFDictionary, &result) == errSecSuccess, let data = result as? Data
        else { return nil }
        return try? JSONDecoder().decode(GoogleAuth.Tokens.self, from: data)
    }

    static func save(_ tokens: GoogleAuth.Tokens?) {
        SecItemDelete(query as CFDictionary)
        guard let tokens, let data = try? JSONEncoder().encode(tokens) else { return }
        var item = query
        item[kSecValueData as String] = data
        item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(item as CFDictionary, nil)
    }
}

/// Signs in, fetches and saves. Runs when the app opens, at most once an hour.
@MainActor
final class GoogleHealthSync: ObservableObject {
    static let shared = GoogleHealthSync()

    enum State: Equatable {
        case signedOut
        case signedIn
        case syncing
        /// Test sign-ins end after 7 days.
        case needsSignIn
        case failed(String)
    }

    @Published private(set) var state: State
    @Published private(set) var lastSync: Date?
    @Published private(set) var lastCount = 0
    /// A new version reads more than the user allowed when they signed in.
    @Published private(set) var missesScopes = false
    /// A Pixel ECG, as the watch's "reading" message.
    var onECG: (([String: Any]) -> Void)?
    @Published var clientId: String {
        didSet { defaults.set(clientId.trimmingCharacters(in: .whitespaces), forKey: Self.clientIdKey) }
    }

    private let store = HKHealthStore()
    private let defaults = UserDefaults.standard
    private var tokens: GoogleAuth.Tokens?

    private static let clientIdKey = "googleHealthClientId"
    private static let lastSyncKey = "googleHealthLastSync"
    /// The first sync goes back this far.
    private static let firstDays = 30.0
    /// Google sometimes finishes a night's numbers late, so every sync looks back this far again.
    private static let overlap: TimeInterval = 2 * 86_400

    static let healthTypes: Set<HKSampleType> = [
        HKCategoryType(.sleepAnalysis), HKQuantityType(.oxygenSaturation),
        HKQuantityType(.heartRateVariabilitySDNN), HKQuantityType(.restingHeartRate),
        HKQuantityType(.respiratoryRate), HKQuantityType(.heartRate), HKQuantityType(.vo2Max),
        HKWorkoutType.workoutType()
    ]

    init() {
        clientId = defaults.string(forKey: Self.clientIdKey) ?? ""
        tokens = GoogleKeychain.load()
        lastSync = defaults.object(forKey: Self.lastSyncKey) as? Date
        state = tokens == nil ? .signedOut : .signedIn
        missesScopes = Self.missing(tokens) != []
    }

    /// Asked for but not allowed. Unknown with tokens from before scopes were kept: then nothing.
    private static func missing(_ tokens: GoogleAuth.Tokens?) -> Set<String> {
        guard let granted = tokens?.scopes else { return [] }
        return Set(GoogleAuth.scopes).subtracting(granted)
    }

    var isSignedIn: Bool { tokens != nil }

    func signIn(anchor: ASPresentationAnchor) async {
        do {
            try await store.requestAuthorization(toShare: Self.healthTypes, read: [])
            let tokens = try await GoogleAuth.signIn(clientId: clientId, anchor: anchor)
            self.tokens = tokens
            GoogleKeychain.save(tokens)
            state = .signedIn
            missesScopes = Self.missing(tokens) != []
            await sync()
        } catch GoogleAuth.Failure.cancelled {
            state = tokens == nil ? .signedOut : state
        } catch {
            state = .failed(error.localizedDescription)
        }
    }

    func signOut() {
        tokens = nil
        GoogleKeychain.save(nil)
        state = .signedOut
    }

    func syncIfDue() async {
        guard isSignedIn, state != .needsSignIn else { return }
        if let lastSync, Date().timeIntervalSince(lastSync) < 3600 { return }
        await sync()
    }

    func sync() async {
        guard tokens != nil, state != .syncing else { return }
        state = .syncing
        let since = (lastSync?.addingTimeInterval(-Self.overlap)) ?? Date().addingTimeInterval(-Self.firstDays * 86_400)
        let device = HKDevice(
            name: "Pixel Watch", manufacturer: "Google", model: nil, hardwareVersion: nil, firmwareVersion: nil,
            softwareVersion: nil, localIdentifier: nil, udiDeviceIdentifier: nil
        )
        do {
            var saved = 0
            let missing = Self.missing(tokens)
            for type in GoogleDataType.allCases where !missing.contains(type.scope) {
                let points = try await list(type, since: since)
                if type == .electrocardiogram {
                    points.compactMap(GoogleHealthMapper.ecgReading).forEach { onECG?($0) }
                }
                if type == .exercise, store.authorizationStatus(for: HKWorkoutType.workoutType()) == .sharingAuthorized {
                    let workouts = points.compactMap(GoogleHealthMapper.workout)
                        .map { GoogleHealthMapper.healthWorkout($0, device: device) }
                    if !workouts.isEmpty { try await store.save(workouts) }
                    saved += workouts.count
                }
                let samples = points.flatMap { GoogleHealthMapper.samples($0) }
                    .map { GoogleHealthMapper.healthSample($0, device: device) }
                    .filter { store.authorizationStatus(for: $0.sampleType) == .sharingAuthorized }
                for start in stride(from: 0, to: samples.count, by: 500) {
                    try await store.save(Array(samples[start..<min(start + 500, samples.count)]))
                }
                saved += samples.count
            }
            lastSync = Date()
            lastCount = saved
            defaults.set(lastSync, forKey: Self.lastSyncKey)
            state = .signedIn
        } catch GoogleAuth.Failure.signInExpired {
            state = .needsSignIn
        } catch {
            state = .failed(error.localizedDescription)
        }
    }

    private func accessToken() async throws -> String {
        guard var tokens else { throw GoogleAuth.Failure.signInExpired }
        if tokens.expires < Date() {
            let granted = tokens.scopes
            tokens = try await GoogleAuth.refresh(tokens, clientId: clientId)
            if tokens.scopes == nil { tokens.scopes = granted }
            self.tokens = tokens
            GoogleKeychain.save(tokens)
        }
        return tokens.access
    }

    /// Every data point of a type since a moment, page by page.
    private func list(_ type: GoogleDataType, since: Date) async throws -> [[String: Any]] {
        var points: [[String: Any]] = []
        var pageToken: String?
        repeat {
            var url = URLComponents(string: "https://health.googleapis.com/v4/users/me/dataTypes/\(type.rawValue)/dataPoints")!
            var query = [
                URLQueryItem(name: "filter", value: type.filter(since: since)),
                URLQueryItem(name: "pageSize", value: String(type.pageSize))
            ]
            if let pageToken { query.append(URLQueryItem(name: "pageToken", value: pageToken)) }
            if let family = type.sourceFamily { query.append(URLQueryItem(name: "dataSourceFamily", value: family)) }
            url.queryItems = query
            let token = try await accessToken()
            var request = URLRequest(url: url.url!)
            request.setValue("Bearer " + token, forHTTPHeaderField: "Authorization")
            let (data, response) = try await URLSession.shared.data(for: request)
            let json = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? [:]
            let status = (response as? HTTPURLResponse)?.statusCode ?? 0
            if status == 401 { throw GoogleAuth.Failure.signInExpired }
            guard status == 200 else {
                let message = (json["error"] as? [String: Any])?["message"] as? String ?? "HTTP \(status)"
                throw GoogleAuth.Failure.refused("\(type.rawValue): \(message)")
            }
            points += json["dataPoints"] as? [[String: Any]] ?? []
            pageToken = (json["nextPageToken"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        } while pageToken != nil
        return points
    }
}
