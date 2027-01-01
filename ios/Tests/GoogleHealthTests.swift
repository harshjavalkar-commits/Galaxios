import HealthKit
import XCTest
@testable import Galaxios

/// The JSON follows the Google Health API v4 discovery document.
final class GoogleHealthTests: XCTestCase {
    private var utc: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        return calendar
    }

    private func json(_ text: String) -> [String: Any] {
        try! JSONSerialization.jsonObject(with: Data(text.utf8)) as! [String: Any]
    }

    func testSleepStages() {
        let point = json("""
        {"name": "users/me/dataTypes/sleep/dataPoints/42",
         "sleep": {"interval": {"startTime": "2026-12-18T23:00:00Z", "endTime": "2026-12-19T07:00:00.500Z"},
                   "metadata": {"processed": true}, "updateTime": "2026-12-19T07:10:00Z", "type": "STAGES",
                   "stages": [{"type": "LIGHT", "startTime": "2026-12-18T23:00:00Z", "endTime": "2026-12-19T01:00:00Z"},
                              {"type": "DEEP", "startTime": "2026-12-19T01:00:00Z", "endTime": "2026-12-19T02:00:00Z"},
                              {"type": "REM", "startTime": "2026-12-19T02:00:00Z", "endTime": "2026-12-19T03:00:00Z"},
                              {"type": "RESTLESS", "startTime": "2026-12-19T03:00:00Z", "endTime": "2026-12-19T03:05:00Z"},
                              {"type": "NEW_KIND", "startTime": "2026-12-19T03:05:00Z", "endTime": "2026-12-19T04:00:00Z"}]}}
        """)
        let samples = GoogleHealthMapper.samples(point)
        XCTAssertEqual(samples.map(\.kind), [.sleep(.inBed), .sleep(.asleepCore), .sleep(.asleepDeep), .sleep(.asleepREM), .sleep(.awake)])
        XCTAssertEqual(samples[0].syncId, "google-health-users/me/dataTypes/sleep/dataPoints/42-inbed")
        XCTAssertEqual(samples[1].syncId, "google-health-users/me/dataTypes/sleep/dataPoints/42-0")
        XCTAssertEqual(samples[0].end.timeIntervalSince(samples[0].start), 8 * 3600 + 0.5, accuracy: 0.001)
        XCTAssertEqual(samples[0].version, Int(GoogleTime.parse("2026-12-19T07:10:00Z")!.timeIntervalSince1970))
    }

    func testUnprocessedSleepWaits() {
        let point = json("""
        {"name": "n", "sleep": {"metadata": {"processed": false},
         "interval": {"startTime": "2026-12-18T23:00:00Z", "endTime": "2026-12-19T07:00:00Z"}}}
        """)
        XCTAssertEqual(GoogleHealthMapper.samples(point), [])
    }

    func testSamples() {
        let oxygen = GoogleHealthMapper.samples(json("""
        {"name": "o", "oxygenSaturation": {"percentage": 96.5, "sampleTime": {"physicalTime": "2026-12-19T03:00:00Z"}}}
        """))
        XCTAssertEqual(oxygen.first?.kind, .oxygen)
        XCTAssertEqual(oxygen.first?.value ?? 0, 0.965, accuracy: 0.0001)

        let hrv = GoogleHealthMapper.samples(json("""
        {"name": "h", "heartRateVariability": {"rootMeanSquareOfSuccessiveDifferencesMilliseconds": 41.2,
         "sampleTime": {"physicalTime": "2026-12-19T03:00:00Z"}}}
        """))
        XCTAssertEqual(hrv.first?.value, 41.2)

        // int64 comes as a string
        let resting = GoogleHealthMapper.samples(json("""
        {"name": "r", "dailyRestingHeartRate": {"beatsPerMinute": "58", "date": {"year": 2026, "month": 12, "day": 19}}}
        """), calendar: utc)
        XCTAssertEqual(resting.first?.value, 58)
        XCTAssertEqual(resting.first?.start, GoogleTime.parse("2026-12-19T00:00:00Z"))
        XCTAssertEqual(resting.first?.end, GoogleTime.parse("2026-12-20T00:00:00Z"))

        XCTAssertEqual(GoogleHealthMapper.samples(json(#"{"name": "s", "steps": {"count": "10"}}"#)), [])
    }

    func testECG() {
        let point = json("""
        {"name": "users/me/dataTypes/electrocardiogram/dataPoints/9",
         "electrocardiogram": {"interval": {"startTime": "2026-12-19T03:00:00Z", "endTime": "2026-12-19T03:00:30Z"},
          "beatsPerMinuteAvg": "64", "samplingFrequencyHertz": 250, "millivoltsScalingFactor": 1000,
          "resultClassification": "NORMAL_SINUS_RHYTHM", "waveformSamples": [500, -250, 40000000]}}
        """)
        XCTAssertEqual(GoogleHealthMapper.samples(point).map(\.kind), [.heartRate])
        XCTAssertEqual(GoogleHealthMapper.samples(point).first?.value, 64)

        let reading = WatchReading(GoogleHealthMapper.ecgReading(point)!)!
        XCTAssertEqual(reading.kind, .ecg)
        XCTAssertEqual(reading.id, "google-health-users/me/dataTypes/electrocardiogram/dataPoints/9")
        XCTAssertEqual(reading.value("hr"), 64)
        XCTAssertEqual(reading.value("hz"), 250)
        XCTAssertEqual(reading.result, "Sinus rhythm")
        // 500/1000 mV = 500 µV, -250 µV, and a value past 16 bits held at the top
        let bytes = [UInt8](reading.trace!)
        let microvolts = stride(from: 0, to: bytes.count, by: 2).map { Int16(bitPattern: UInt16(bytes[$0]) | UInt16(bytes[$0 + 1]) << 8) }
        XCTAssertEqual(microvolts, [500, -250, Int16.max])
    }

    func testVo2Max() {
        let measured = GoogleHealthMapper.samples(json("""
        {"name": "v", "dailyVo2Max": {"vo2Max": 44.5, "estimated": false, "date": {"year": 2026, "month": 12, "day": 19}}}
        """), calendar: utc)
        XCTAssertEqual(measured.first?.kind, .vo2Max)
        XCTAssertEqual(measured.first?.value, 44.5)
        XCTAssertEqual(GoogleHealthMapper.samples(json("""
        {"name": "v", "dailyVo2Max": {"vo2Max": 40, "estimated": true, "date": {"year": 2026, "month": 12, "day": 19}}}
        """)), [])
    }

    func testScopes() {
        XCTAssertEqual(GoogleAuth.scopes.count, 4)
        XCTAssertTrue(GoogleAuth.scopes.contains("https://www.googleapis.com/auth/googlehealth.ecg.readonly"))
        XCTAssertEqual(GoogleDataType.electrocardiogram.filter(since: GoogleTime.parse("2026-12-01T00:00:00Z")!),
                       #"electrocardiogram.interval.start_time >= "2026-12-01T00:00:00Z""#)
    }

    func testWorkout() {
        let point = json("""
        {"name": "users/me/dataTypes/exercise/dataPoints/7",
         "exercise": {"exerciseType": "TREADMILL", "displayName": "Treadmill", "activeDuration": "1500.5s",
          "interval": {"startTime": "2026-12-19T12:00:00Z", "endTime": "2026-12-19T12:30:00Z"},
          "metricsSummary": {"distanceMillimeters": 4200000, "caloriesKcal": 300},
          "updateTime": "2026-12-19T12:31:00Z"}}
        """)
        let workout = GoogleHealthMapper.workout(point)!
        XCTAssertEqual(workout.activity, .running)
        XCTAssertTrue(workout.isIndoor)
        XCTAssertEqual(workout.duration, 1500.5)
        XCTAssertEqual(workout.meters, 4200)
        XCTAssertEqual(workout.name, "Treadmill")
        XCTAssertEqual(workout.syncId, "google-health-users/me/dataTypes/exercise/dataPoints/7")
        XCTAssertEqual(GoogleHealthMapper.samples(point), [])

        let other = GoogleHealthMapper.workout(json("""
        {"name": "x", "exercise": {"exerciseType": "AXE_THROWING", "displayName": "Axe throwing",
         "interval": {"startTime": "2026-12-19T12:00:00Z", "endTime": "2026-12-19T12:20:00Z"}}}
        """))!
        XCTAssertEqual(other.activity, .other)
        XCTAssertEqual(other.duration, 1200)
        XCTAssertNil(other.meters)
        XCTAssertEqual(other.name, "Axe throwing")
        XCTAssertEqual(GoogleDataType.exercise.filter(since: GoogleTime.parse("2026-12-10T05:00:00Z")!, calendar: utc),
                       #"exercise.interval.civil_start_time >= "2026-12-09""#)
        XCTAssertEqual(GoogleDataType.exercise.sourceFamily, "users/me/dataSourceFamilies/google-wearables")
    }

    func testFilters() {
        let since = GoogleTime.parse("2026-12-01T05:06:07Z")!
        XCTAssertEqual(GoogleDataType.sleep.filter(since: since), #"sleep.interval.end_time >= "2026-12-01T05:06:07Z""#)
        XCTAssertEqual(GoogleDataType.oxygenSaturation.filter(since: since),
                       #"oxygen_saturation.sample_time.physical_time >= "2026-12-01T05:06:07Z""#)
        XCTAssertEqual(GoogleDataType.dailyRestingHeartRate.filter(since: since, calendar: utc),
                       #"daily_resting_heart_rate.date >= "2026-12-01""#)
    }

    func testAuth() {
        XCTAssertEqual(GoogleAuth.redirectScheme(clientId: "123-abc.apps.googleusercontent.com"),
                       "com.googleusercontent.apps.123-abc")
        XCTAssertNil(GoogleAuth.redirectScheme(clientId: "123-abc"))
        // RFC 7636 appendix B
        XCTAssertEqual(GoogleAuth.challenge(for: "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
                       "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM")
    }

    func testHealthSample() {
        let sample = GoogleSample(kind: .restingHeartRate, start: Date(timeIntervalSince1970: 0),
                                  end: Date(timeIntervalSince1970: 86_400), value: 58, syncId: "x", version: 1)
        let health = GoogleHealthMapper.healthSample(sample, device: nil) as! HKQuantitySample
        XCTAssertEqual(health.quantity.doubleValue(for: HKUnit.count().unitDivided(by: .minute())), 58)
        XCTAssertEqual(health.metadata?[HKMetadataKeySyncIdentifier] as? String, "x")
    }
}
