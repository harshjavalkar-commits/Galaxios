import XCTest
@testable import Galaxios

private func bytes(_ hex: String) -> Data {
    let digits = Array(hex.filter { !$0.isWhitespace })
    return Data(stride(from: 0, to: digits.count, by: 2).map { UInt8(String(digits[$0...$0 + 1]), radix: 16)! })
}

/// The same examples as in FramingTest.kt.
final class FramingTests: XCTestCase {
    func testPieces() {
        XCTAssertEqual(
            Framing.split(Data("hello".utf8), packetSize: 3), [bytes("016865"), bytes("006c6c"), bytes("026f")]
        )
        XCTAssertEqual(Framing.split(Data("hi".utf8), packetSize: 20), [bytes("036869")])
        XCTAssertEqual(Framing.split(Data(), packetSize: 20), [bytes("03")])
    }

    func testJoining() {
        var joiner = Framing.Joiner()
        // Starts in the middle of a message
        XCTAssertNil(joiner.add(bytes("026f")))
        let message = Data((0..<1000).map { UInt8($0 % 251) })
        let pieces = Framing.split(message, packetSize: 182)
        XCTAssertTrue(pieces.allSatisfy { $0.count <= 182 })
        XCTAssertTrue(pieces.dropLast().allSatisfy { joiner.add($0) == nil })
        XCTAssertEqual(joiner.add(pieces.last!), message)
        XCTAssertNil(joiner.add(Data()))
    }
}

/// The hex string is shared with WorkoutFormatTest.kt.
final class WorkoutTests: XCTestCase {
    private let example = bytes(
        "570101 00b83869 58ba3869 4e020000 0000fa44 00801643 00004041 00000000 0200"
            + "0000 a0c9040f 4034f220 1500 5a 00000000 00"
            + "2c01 ffffff7f ffffff7f ff7f 00 00007a44 01"
    )

    func testReadsWhatTheWatchWrites() throws {
        let workout = try XCTUnwrap(Workout(example))
        XCTAssertEqual(workout.sport, .run)
        XCTAssertEqual(workout.start, 1_765_324_800)
        XCTAssertEqual(workout.end, 1_765_325_400)
        XCTAssertEqual(workout.active, 590)
        XCTAssertEqual(workout.distance, 2000)
        XCTAssertEqual(workout.calories, 150.5)
        XCTAssertEqual(workout.ascent, 12)
        XCTAssertEqual(workout.points, [
            WorkoutPoint(time: 0, latitude: 25.1972, longitude: 55.2744, altitude: 10.5, heartRate: 90, distance: 0, isAfterPause: false),
            WorkoutPoint(time: 300, latitude: nil, longitude: nil, altitude: nil, heartRate: 0, distance: 1000, isAfterPause: true)
        ])
        XCTAssertNil(Workout(example.dropLast()))
        XCTAssertNil(Workout(Data()))
    }

    /// A point every ten seconds at the given speeds, with a pause of 100 s after `pausedAt`.
    private func workout(_ speeds: [Double], pausedAt: Int? = nil, start: UInt32 = 1_765_324_800) -> Workout {
        var points = [WorkoutPoint(time: 0, altitude: 0, heartRate: 100, distance: 0, isAfterPause: false)]
        for (index, speed) in speeds.enumerated() {
            let last = points[points.count - 1]
            points.append(WorkoutPoint(
                time: last.time + 10, altitude: last.altitude! + 1, heartRate: 150,
                distance: last.distance + speed * 10, isAfterPause: false
            ))
            if index == pausedAt {
                var resumed = points[points.count - 1]
                (resumed.time, resumed.isAfterPause) = (resumed.time + 100, true)
                points.append(resumed)
            }
        }
        return Workout(
            sport: .run, start: start, end: start + UInt32(points.last!.time), active: speeds.count * 10,
            distance: points.last!.distance, calories: 0, ascent: 0, points: points
        )
    }

    func testSplitsLeaveOutPauses() {
        // 1000 m in 250 s, 1000 m in 200 s, then 480 m in 120 s
        let speeds = Array(repeating: 4.0, count: 25) + Array(repeating: 5.0, count: 20) + Array(repeating: 4.0, count: 12)
        let splits = workout(speeds, pausedAt: 10).splits(every: 1000)
        XCTAssertEqual(splits.map(\.id), [1, 2, 3])
        XCTAssertEqual(splits[0].seconds, 250, accuracy: 0.01)
        XCTAssertEqual(splits[1].seconds, 200, accuracy: 0.01)
        XCTAssertEqual(splits[2].seconds, 120, accuracy: 0.01)
        XCTAssertEqual(splits[2].length, 480, accuracy: 0.01)
        XCTAssertEqual(workout(speeds).splits(every: 1000, includingRest: false).count, 2)
    }

    func testBestTimeFindsTheFastestStretch() throws {
        let speeds = Array(repeating: 4.0, count: 25) + Array(repeating: 5.0, count: 20) + Array(repeating: 4.0, count: 12)
        XCTAssertEqual(try XCTUnwrap(workout(speeds).bestTime(for: 1000)), 200, accuracy: 0.01)
        XCTAssertNil(workout(speeds).bestTime(for: 5000))
    }

    func testZonesAndEffort() {
        let run = workout(Array(repeating: 4.0, count: 60))
        // 150 of 190 BPM is the third zone
        XCTAssertEqual(run.zoneMinutes(maxHeartRate: 190), [0, 0, 10, 0, 0])
        XCTAssertEqual(run.effort(maxHeartRate: 190), 30)
        XCTAssertEqual(HeartZone.index(of: 80, max: 190), 0)
        XCTAssertEqual(HeartZone.index(of: 190, max: 190), 4)
        XCTAssertEqual(HeartZone.range(2, max: 200), "140–159 BPM")
    }

    func testUnits() {
        let metric = DistanceUnits(isMetric: true)
        XCTAssertEqual(metric.rate(1000 / 330, .run), "5:30")
        XCTAssertEqual(metric.rate(0, .run), "--")
        XCTAssertEqual(3725.clock, "1:02:05")
        XCTAssertEqual(65.clock, "1:05")
    }

    func testRecords() {
        let slow = workout(Array(repeating: 3.0, count: 200)), fast = workout(Array(repeating: 4.0, count: 60), start: 1_765_424_800)
        let records = Training.records([fast, slow], running: true, units: DistanceUnits(isMetric: true))
        XCTAssertEqual(records.first { $0.title == "1 km" }?.value, "4:10")
        XCTAssertEqual(records.first { $0.title == "1 km" }?.workout, fast.id)
        XCTAssertEqual(records.first { $0.title == "Longest Run" }?.workout, slow.id)
        XCTAssertNil(records.first { $0.title == "10 km" })
        XCTAssertTrue(Training.records([fast], running: false).isEmpty)
    }

    func testWeeksAndStreak() {
        let now = Date(timeIntervalSince1970: 1_765_330_000)
        let runs = [0, 1, 3].map { weeks in
            workout([4], start: UInt32(1_765_324_800 - weeks * 7 * 86_400))
        }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        XCTAssertEqual(Training.weeks(runs, count: 4, now: now, calendar: calendar).map(\.count), [1, 0, 1, 1])
        XCTAssertEqual(Training.streak(runs, now: now, calendar: calendar), 2)
        XCTAssertEqual(Training.streak([], now: now, calendar: calendar), 0)
    }

    func testGPX() throws {
        let text = try XCTUnwrap(Workout(example)).gpx(name: "Up & <Down>")
        XCTAssertTrue(XMLParser(data: Data(text.utf8)).parse())
        XCTAssertTrue(text.contains("lat=\"25.1972\" lon=\"55.2744\""))
        XCTAssertTrue(text.contains("2025-12-10T00:00:00Z"))
    }

    @MainActor
    func testLibraryKeepsWorkoutsAndNames() throws {
        let folder = FileManager.default.temporaryDirectory.appending(path: "\(UUID())")
        defer { try? FileManager.default.removeItem(at: folder) }
        let library = WorkoutLibrary(folder: folder)
        XCTAssertTrue(library.isNew)
        XCTAssertNil(library.add(Data("W?".utf8)))
        let workout = try XCTUnwrap(library.add(example))
        // The acknowledgement got lost: the watch sends it again
        XCTAssertNotNil(library.add(example))
        library.update(workout.id) { $0.name = "Canal" }
        let restored = WorkoutLibrary(folder: folder)
        XCTAssertEqual(restored.workouts, [workout])
        XCTAssertEqual(restored.name(of: workout), "Canal")
        restored.delete(workout.id)
        let empty = WorkoutLibrary(folder: folder)
        XCTAssertTrue(empty.workouts.isEmpty)
        XCTAssertFalse(empty.isNew)
    }
}

final class MessageTests: XCTestCase {
    private func json(_ data: Data) throws -> NSDictionary {
        try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? NSDictionary)
    }

    func testAgenda() throws {
        let message = Message.agenda(
            [.init(title: "Lunch", place: "Soho", start: 100, end: 200, isAllDay: false, color: 0xFF0000)],
            [.init(id: "a", title: "Milk", due: nil, color: 255)]
        )
        XCTAssertEqual(try json(message), [
            "t": "agenda", "events": [["Lunch", "Soho", 100, 200, 0, 0xFF0000] as [Any]], "todos": [["a", "Milk", 0, 255] as [Any]], "week": [] as [Any]
        ])
    }

    func testBattery() throws {
        XCTAssertEqual(try json(Message.battery(isCharging: true)), ["t": "battery", "charging": true])
        XCTAssertEqual(UIDevice.BatteryState.full.isPluggedIn, true)
        XCTAssertEqual(UIDevice.BatteryState.unplugged.isPluggedIn, false)
        XCTAssertNil(UIDevice.BatteryState.unknown.isPluggedIn)
    }

    func testPictures() {
        XCTAssertEqual(Message.map(workout: 258, jpeg: bytes("ffd8")), bytes("4d 02010000 ffd8"))
        XCTAssertEqual(Message.preview(jpeg: bytes("ffd8")), bytes("50 ffd8"))
    }

    @MainActor
    func testForecast() throws {
        let answer = """
        {"latitude":25.2,"current":{"time":7300,"interval":900,"temperature_2m":24.6,"apparent_temperature":23.4,"weather_code":2,"is_day":1},
        "hourly":{"time":[0,3600,7200,10800],"temperature_2m":[20,21,24.5,26.2],"weather_code":[0,1,2,61],"is_day":[0,0,1,1]},
        "daily":{"time":[0],"weather_code":[61],"temperature_2m_max":[27.5],"temperature_2m_min":[18.2]}}
        """
        let forecast = try WeatherService.forecast(from: Data(answer.utf8))
        XCTAssertEqual(forecast.hours.map(\.time), [7200, 10800])
        XCTAssertEqual(try json(Message.weather(forecast, place: "London")), [
            "t": "weather", "at": 7300, "place": "London", "temp": 25, "feels": 23, "code": 2, "day": true, "hi": 28, "lo": 18,
            "hours": [[7200, 25, 2, 1], [10800, 26, 61, 1]], "days": [[0, 61, 28, 18]]
        ])
        XCTAssertThrowsError(try WeatherService.forecast(from: Data("{}".utf8)))
        let url = WeatherService.url(latitude: 25.2, longitude: 55.27, celsius: true).absoluteString
        XCTAssertTrue(url.contains("latitude=25.20&longitude=55.27"))
    }

    @MainActor
    func testFindSoundIsAWaveFile() {
        let tone = PhoneFinder.tone()
        XCTAssertEqual(tone.count, 44 + 44_100 * 2)
        XCTAssertEqual(tone.prefix(4), Data("RIFF".utf8))
    }
}

final class WatchAlertTests: XCTestCase {
    private func alert(_ before: Int?, _ battery: Int?, charging: Bool = false) -> WatchAlert? {
        WatchAlert.of(WatchSnapshot(battery: before), WatchSnapshot(battery: battery, isCharging: charging))
    }

    func testOnlyWhenItHappens() {
        XCTAssertEqual(alert(21, 20), .lowBattery(20))
        XCTAssertEqual(alert(40, 12), .lowBattery(12))
        XCTAssertNil(alert(20, 19))
        XCTAssertNil(alert(30, 15, charging: true))
        XCTAssertEqual(alert(99, 100, charging: true), .fullyCharged)
        XCTAssertNil(alert(100, 100, charging: true))
        XCTAssertNil(alert(nil, 5))
        XCTAssertNil(WatchAlert.of(nil, WatchSnapshot(battery: 5)))
    }
}

final class ExportTests: XCTestCase {
    private let run = Workout(
        sport: .run, start: 1_765_324_800, end: 1_765_325_400, active: 590, distance: 2000, calories: 150.5, ascent: 12,
        points: [
            WorkoutPoint(time: 0, latitude: 51.5, longitude: -0.1, altitude: 1, heartRate: 140, distance: 0, isAfterPause: false),
            WorkoutPoint(time: 10, latitude: 51.6, longitude: -0.1, altitude: 1, heartRate: 150, distance: 30, isAfterPause: false)
        ]
    )

    func testTables() {
        let workouts = DataExport.workoutTable([(run, "The \"long\" one")]).split(separator: "\n")
        XCTAssertEqual(workouts.last, "2025-12-10T00:00:00Z,\"Outdoor Run\",\"The \"\"long\"\" one\",590,2000.0,12.0,150.5,145")
        let sleep = HealthRecord(id: 1, type: .sleep, start: 1_765_324_800, duration: 600, value: 1)
        XCTAssertEqual(
            DataExport.healthTable([sleep]).split(separator: "\n").last,
            "Sleep,2025-12-10T00:00:00Z,2025-12-10T00:10:00Z,600,s"
        )
    }

    func testMakesAZip() throws {
        let zip = try DataExport.make(workouts: [(run, "Run")], records: [])
        XCTAssertEqual(try Data(contentsOf: zip).prefix(2), Data("PK".utf8))
        // Doing it again replaces the old one
        XCTAssertNoThrow(try DataExport.make(workouts: [], records: []))
    }
}

final class StepsSnapshotTests: XCTestCase {
    func testStartsOverAtMidnight() {
        let today = StepsSnapshot.example
        XCTAssertEqual(today.steps(on: today.day.addingTimeInterval(3600)), 6383)
        XCTAssertEqual(today.steps(on: today.day.addingTimeInterval(30 * 3600)), 0)
    }
}

final class TrainingSnapshotTests: XCTestCase {
    func testDaysMoveAlong() {
        let today = Calendar.current.startOfDay(for: .now)
        let training = TrainingSnapshot(lastDay: today, distances: [1, 2, 3, 4, 5, 6, 7], unit: "km", activeSeconds: 0, count: 7)
        XCTAssertEqual(training.distances(endingOn: .now), [1, 2, 3, 4, 5, 6, 7])
        let later = Calendar.current.date(byAdding: .day, value: 2, to: today)!
        XCTAssertEqual(training.distances(endingOn: later), [3, 4, 5, 6, 7, 0, 0])
        XCTAssertEqual(training.distances(endingOn: .distantFuture), Array(repeating: 0, count: 7))
    }
}

final class EcgReadingTests: XCTestCase {
    func testParsesRhythmAndRegularity() throws {
        let reading = try XCTUnwrap(WatchReading([
            "id": "ecg-1",
            "kind": "ecg",
            "at": 1_765_324_800.0,
            "hr": 61,
            "rhythm": 1,
            "regularity": 92
        ]))
        XCTAssertEqual(reading.ecgRhythm, .sinus)
        XCTAssertEqual(reading.ecgScreeningSummary, "Regular Rhythm (Sinus Tendency) · Regularity 92%")
        XCTAssertEqual(reading.detail, "Regular Rhythm (Sinus Tendency) · Regularity 92%")

        let legacy = try XCTUnwrap(WatchReading([
            "id": "ecg-legacy",
            "kind": "ecg",
            "at": 1_765_324_800.0,
            "hr": 65
        ]))
        XCTAssertNil(legacy.ecgRhythm)
        XCTAssertEqual(legacy.detail, "30 seconds, one lead")
    }
}
