import HealthKit
import XCTest
@testable import Galaxios

private func bytes(_ hex: String) -> Data {
    var data = Data()
    var rest = Substring(hex)
    while !rest.isEmpty {
        data.append(UInt8(rest.prefix(2), radix: 16)!)
        rest = rest.dropFirst(2)
    }
    return data
}

/// The hex strings are shared with HealthProtocolTest.kt: change them on both sides only.
final class SyncProtocolTests: XCTestCase {
    private let first = "07000000" + "01" + "00b83869" + "2c01" + "0000ce43"
    private let second = "02010000" + "04" + "68b93869" + "0000" + "00008f42"
    private let records = [
        HealthRecord(id: 7, type: .steps, start: 1_765_324_800, duration: 300, value: 412),
        HealthRecord(id: 258, type: .heartRate, start: 1_765_325_160, duration: 0, value: 71.5)
    ]

    func testRecordsFrame() {
        let frame = bytes("0102" + first + second)
        XCTAssertEqual(SyncProtocol.parseFrame(frame), .records(records))
        XCTAssertEqual(SyncProtocol.encode(records), bytes(first + second))
        XCTAssertNil(SyncProtocol.parseFrame(frame.dropLast()))
        XCTAssertNil(SyncProtocol.parseFrame(Data()))
    }

    func testUnknownKindsAreSkipped() {
        let newer = "07000000" + "63" + "00b83869" + "2c01" + "0000ce43"
        XCTAssertEqual(SyncProtocol.parseFrame(bytes("0102" + newer + second)), .records([records[1]]))
    }

    func testStatus() {
        XCTAssertEqual(
            SyncProtocol.parseStatus(bytes("01" + "0807060504030201" + "02010000" + "07000000" + "55" + "17")),
            SyncProtocol.Status(
                storeId: 0x0102030405060708, newestId: 258, ackedId: 7, battery: 85, isCharging: true,
                isOnWrist: true, isBatterySaverOn: false, isRecording: true
            )
        )
        let unknown = SyncProtocol.parseStatus(bytes("01" + "0100000000000000" + "0000000000000000" + "ff00"))
        XCTAssertNotNil(unknown)
        XCTAssertNil(unknown?.battery)
        XCTAssertNil(unknown?.isOnWrist)
        XCTAssertNil(SyncProtocol.parseStatus(bytes("02" + String(repeating: "00", count: 18))))
    }

    func testEndAndCommands() {
        XCTAssertEqual(SyncProtocol.parseFrame(bytes("0202010000")), .end(258))
        XCTAssertEqual(SyncProtocol.readAfter(258), bytes("0102010000"))
        XCTAssertEqual(SyncProtocol.acknowledge(.max), bytes("02ffffffff"))
    }
}

final class HealthArchiveTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1_765_330_000)
    private let file = FileManager.default.temporaryDirectory.appending(path: "\(UUID()).bin")

    override func tearDown() { try? FileManager.default.removeItem(at: file) }

    private func record(
        _ id: UInt32, _ type: HealthType = .steps, at offset: Double, duration: UInt16 = 60, value: Float = 10
    ) -> HealthRecord {
        HealthRecord(
            id: id, type: type, start: UInt32(now.timeIntervalSince1970 + offset), duration: duration, value: value
        )
    }

    func testSurvivesARestartWithoutDuplicates() {
        var archive = HealthArchive(file: file)
        archive.use(storeId: .max)
        XCTAssertTrue(archive.add([record(1, at: -600), record(2, at: -300)], upTo: 2, now: now))
        // The acknowledgement got lost: the watch sends the second one again
        XCTAssertTrue(archive.add([record(2, at: -300), record(3, at: -60)], upTo: 3, now: now))
        let restored = HealthArchive(file: file)
        XCTAssertEqual(restored.records.map(\.id), [1, 2, 3])
        XCTAssertEqual(restored.lastId, 3)
        XCTAssertEqual(restored.storeId, .max)
    }

    func testAnInterruptedSaveIsIgnored() throws {
        var archive = HealthArchive(file: file)
        archive.use(storeId: 1)
        XCTAssertTrue(archive.add([record(1, at: -600)], upTo: 1, now: now))
        // The records were written, but not yet that they are complete
        let handle = try FileHandle(forUpdating: file)
        try handle.seekToEnd()
        try handle.write(contentsOf: SyncProtocol.encode([record(2, at: -300)]) + Data([1, 2, 3]))
        try handle.close()
        var restored = HealthArchive(file: file)
        XCTAssertEqual(restored.records.map(\.id), [1])
        XCTAssertTrue(restored.add([record(2, at: -300), record(3, .sleep, at: -200)], upTo: 3, now: now))
        XCTAssertTrue(restored.add([record(4, at: -100)], upTo: 4, now: now))
        let again = HealthArchive(file: file)
        XCTAssertEqual(again.records.map(\.id), [1, 2, 3, 4])
        XCTAssertEqual(again.byType[.steps]?.map(\.id), [1, 2, 4])
    }

    func testOldRecordsLeaveTheFile() {
        var archive = HealthArchive(file: file)
        XCTAssertTrue(archive.add([record(1, at: -60), record(2, at: -30)], upTo: 2, now: now))
        let later = now.addingTimeInterval(32 * 86_400)
        XCTAssertTrue(archive.add([record(3, at: 32 * 86_400 - 60)], upTo: 3, now: later))
        XCTAssertEqual(archive.records.map(\.id), [3])
        XCTAssertEqual(HealthArchive(file: file).records.map(\.id), [3])
    }

    func testTrends() throws {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        let midnight = calendar.startOfDay(for: now).timeIntervalSince(now)
        var records: [HealthRecord] = []
        func add(_ type: HealthType, _ offset: Double, _ value: Float) {
            records.append(record(UInt32(records.count + 1), type, at: offset, duration: 0, value: value))
        }
        for day in (1...14).reversed() {
            let noon = midnight - Double(day) * 86_400 + 43_200
            add(.steps, noon, day <= 7 ? 9000 : 6000)
            // Readings of 50, 51, … 69 BPM
            for index in 0..<20 { add(.heartRate, noon + Double(index) * 60, 50 + Float(index)) }
        }
        var archive = HealthArchive(file: nil)
        XCTAssertTrue(archive.add(records, upTo: UInt32(records.count), now: now))
        XCTAssertEqual(archive.weeklyAverage(.steps, ago: 1, now: now, calendar: calendar), 9000)
        XCTAssertEqual(archive.weeklyAverage(.steps, ago: 8, now: now, calendar: calendar), 6000)
        XCTAssertNil(archive.weeklyAverage(.floors, ago: 1, now: now, calendar: calendar))
        // The lowest tenth of twenty is 50 and 51
        XCTAssertEqual(try XCTUnwrap(archive.restingHeartRate(days: 7, now: now, calendar: calendar)), 50.5, accuracy: 0.01)
        XCTAssertNil(archive.restingHeartRate(days: 1, now: now, calendar: calendar))
    }

    func testForgetsAfterThirtyDaysAndWithANewDatabase() {
        var archive = HealthArchive(file: nil)
        archive.use(storeId: 1)
        XCTAssertTrue(archive.add([record(1, at: -31 * 86_400), record(2, at: -60)], upTo: 2, now: now))
        XCTAssertEqual(archive.records.map(\.id), [2])
        archive.use(storeId: 2)
        XCTAssertEqual(archive.lastId, 0)
        XCTAssertTrue(archive.records.isEmpty)
    }

    func testDaysAndNights() {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        let midnight = calendar.startOfDay(for: now).timeIntervalSince(now)
        var archive = HealthArchive(file: nil)
        let records = [
            record(1, at: midnight - 60, value: 100),
            record(2, at: midnight + 60, value: 5),
            record(3, .sleep, at: midnight - 3600, duration: 7 * 3600, value: 1),
            record(4, .heartRate, at: midnight + 120, value: 60),
            record(5, .heartRate, at: midnight + 240, value: 90)
        ]
        XCTAssertTrue(archive.add(records, upTo: 5, now: now))
        XCTAssertEqual(archive.today(.steps, now: now, calendar: calendar), 5)
        XCTAssertEqual(archive.today(.sleep, now: now, calendar: calendar), 7)
        XCTAssertEqual(archive.today(.heartRate, now: now, calendar: calendar), 90)
        XCTAssertNil(archive.today(.floors, now: now, calendar: calendar))
        XCTAssertEqual(archive.daily(.steps, days: 7, now: now, calendar: calendar).map(\.high), [100, 5])
        let hours = archive.hourly(.heartRate, on: now, calendar: calendar)
        XCTAssertEqual(hours.map(\.low), [60])
        XCTAssertEqual(hours.map(\.high), [90])
    }
}

@MainActor
final class HealthExporterTests: XCTestCase {
    private func sample(_ type: HealthType, _ value: Float) -> HKSample? {
        HealthExporter.sample(
            HealthRecord(id: 9, type: type, start: 1_765_324_800, duration: 300, value: value),
            storeId: 4, device: nil
        )
    }

    func testSamples() throws {
        let steps = try XCTUnwrap(sample(.steps, 412) as? HKQuantitySample)
        XCTAssertEqual(steps.quantity.doubleValue(for: .count()), 412)
        XCTAssertEqual(steps.endDate.timeIntervalSince(steps.startDate), 300)
        XCTAssertEqual(steps.metadata?[HKMetadataKeySyncIdentifier] as? String, "watchbridge-4-9")
        let heart = try XCTUnwrap(sample(.heartRate, 72) as? HKQuantitySample)
        XCTAssertEqual(heart.quantity.doubleValue(for: HKUnit(from: "count/min")), 72)
        XCTAssertTrue(sample(.sleep, 1) is HKCategorySample)
        XCTAssertNil(sample(.calories, 100))
    }

    private func calories(_ id: UInt32, at start: UInt32, _ value: Float, duration: UInt16 = 300) -> HealthRecord {
        HealthRecord(id: id, type: .calories, start: start, duration: duration, value: value)
    }

    func testRestingEnergy() throws {
        let perDay = ActiveEnergy.restingPerDay(heightCm: 175, weightKg: 70, isMale: true, age: 30)
        XCTAssertEqual(perDay, 1648.75, accuracy: 0.01)
        XCTAssertNil(ActiveEnergy.restingRate([], restingPerDay: nil))
        XCTAssertEqual(try XCTUnwrap(ActiveEnergy.restingRate([], restingPerDay: 1728)), 0.02, accuracy: 1e-9)
        func rate(_ kcal: Float) throws -> Double {
            let records = (0..<60).map { calories(UInt32($0 + 1), at: 1_765_324_800 + UInt32($0) * 300, kcal) }
            return try XCTUnwrap(ActiveEnergy.restingRate(records, restingPerDay: 1728))
        }
        // 6 kcal in five minutes is the 0.02 expected
        XCTAssertEqual(try rate(3), 0.02, accuracy: 1e-6)     // never below the profile
        XCTAssertEqual(try rate(6.6), 0.022, accuracy: 1e-6)  // the watch's own, a bit higher
        XCTAssertEqual(try rate(30), 0.026, accuracy: 1e-6)   // only worn on walks
    }

    func testActiveEnergySample() throws {
        func active(_ value: Float, duration: UInt16 = 300) -> HKQuantitySample? {
            let record = calories(9, at: 1_765_324_800, value, duration: duration)
            return ActiveEnergy.samples([record], calories: [record], distance: [], restingRate: 0.02, weightKg: nil).first.flatMap {
                HealthExporter.energySample($0.record, kcal: $0.kcal, storeId: 4, device: nil) as? HKQuantitySample
            }
        }
        let walk = try XCTUnwrap(active(26))
        XCTAssertEqual(walk.quantity.doubleValue(for: .kilocalorie()), 20, accuracy: 0.001)
        XCTAssertEqual(walk.quantityType, HKQuantityType(.activeEnergyBurned))
        XCTAssertEqual(walk.metadata?[HKMetadataKeySyncIdentifier] as? String, "watchbridge-4-9-active")
        XCTAssertNil(active(6))
        XCTAssertNil(active(4))
        XCTAssertNil(active(20, duration: 0))
    }

    func testEnergyStartsTodayAndIsSentOnce() {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        let midnight: UInt32 = 1_765_324_800, now = Date(timeIntervalSince1970: 1_765_330_000)
        let records = [calories(1, at: midnight - 300, 9), calories(2, at: midnight, 9), calories(3, at: midnight + 300, 9)]
        func waiting(_ cursor: String?) -> [UInt32] {
            HealthExporter.waitingEnergy(records, storeId: 4, cursor: cursor, now: now, calendar: calendar).map(\.id)
        }
        XCTAssertEqual(waiting(nil), [2, 3])
        XCTAssertEqual(waiting("4/2"), [3])
        XCTAssertEqual(waiting("4/3"), [])
        // A reinstalled watch app counts from the beginning
        XCTAssertEqual(waiting("5/900"), [1, 2, 3])
    }
}

final class SigningTests: XCTestCase {
    func testAppAndWidgetPickTheSameGroup() {
        let shared = "group.com.watchbridge.companion.TEAM"
        let app = ["group.com.watchbridge.companion.TEAM.TEAM", shared]
        let widget = ["group.com.watchbridge.companion.TEAM.widget.TEAM", shared]
        XCTAssertEqual(Signing.candidates(app).first, shared)
        XCTAssertEqual(Signing.candidates(widget).first, shared)
        XCTAssertEqual(Signing.candidates([]), [Signing.declaredGroup])
    }

    func testReadsEntitlementsFromAProfile() {
        let plist = """
        <?xml version="1.0" encoding="UTF-8"?><plist version="1.0"><dict><key>Entitlements</key><dict>
        <key>com.apple.security.application-groups</key><array><string>group.x</string></array></dict></dict></plist>
        """
        let profile = bytes("3082ff00") + Data(plist.utf8) + bytes("00ff")
        let entitlements = Signing.entitlements(inProfile: profile)
        XCTAssertEqual(entitlements?["com.apple.security.application-groups"] as? [String], ["group.x"])
        XCTAssertNil(Signing.entitlements(inProfile: bytes("3082ff00")))
    }
}

/// The same bytes as SharingTest.kt.
final class SharingTests: XCTestCase {
    func testFileMessageRoundTrip() {
        let message = Sharing.fileMessage(name: "a.txt", type: "text/plain", data: Data("hi".utf8))
        XCTAssertEqual(message.first, UInt8(ascii: "F"))
        let file = Sharing.parseFile(message)
        XCTAssertEqual(file?.name, "a.txt")
        XCTAssertEqual(file?.type, "text/plain")
        XCTAssertEqual(file?.data, Data("hi".utf8))
    }

    func testReadsTheWatchsFormat() {
        // "F", header length 33 little-endian, {"name":"b.jpg","type":"image/jpeg"}, then 0xFF 0xD8
        let header = Data(#"{"name":"b.jpg","type":"image/jpeg"}"#.utf8)
        var message = Data("F".utf8)
        message.append(UInt8(header.count))
        message.append(0)
        message += header + Data([0xFF, 0xD8])
        let file = Sharing.parseFile(message)
        XCTAssertEqual(file?.name, "b.jpg")
        XCTAssertEqual(file?.data, Data([0xFF, 0xD8]))
    }
}

final class SpokenReminderTests: XCTestCase {
    func testWithoutADate() {
        let (title, due) = AgendaService.reminder(from: "remind me to buy milk")
        XCTAssertEqual(title, "Buy milk")
        XCTAssertNil(due)
    }

    func testWithADate() {
        let (title, due) = AgendaService.reminder(from: "Remind me to call Omar tomorrow at 5 pm")
        XCTAssertEqual(title, "Call Omar")
        let date = try! XCTUnwrap(due)
        XCTAssertTrue(Calendar.current.isDateInTomorrow(date))
        XCTAssertEqual(Calendar.current.component(.hour, from: date), 17)
    }
}

final class VerseTests: XCTestCase {
    func testReadsTheService() throws {
        let json = """
        {"code":200,"status":"OK","data":[{"number":6095,"text":"فَإِنَّ مَعَ ٱلْعُسْرِ يُسْرًا","edition":{"identifier":"quran-uthmani"},"surah":{"number":94,"englishName":"Ash-Sharh"},"numberInSurah":5},{"number":6095,"text":"For indeed, with hardship [will be] ease.","edition":{"identifier":"en.sahih"},"surah":{"number":94,"englishName":"Ash-Sharh"},"numberInSurah":5}]}
        """
        let verse = try XCTUnwrap(DailyVerse.parse(Data(json.utf8)))
        XCTAssertEqual(verse.english, "For indeed, with hardship [will be] ease.")
        XCTAssertEqual(verse.reference, "Ash-Sharh 94:5")
        XCTAssertFalse(verse.arabic.isEmpty)
    }

    func testEveryReferenceIsAVerse() {
        for reference in DailyVerse.references {
            let parts = reference.split(separator: ":").compactMap { Int($0) }
            XCTAssertEqual(parts.count, 2, reference)
            XCTAssertTrue((1...114).contains(parts[0]), reference)
        }
        XCTAssertEqual(Set(DailyVerse.references).count, DailyVerse.references.count)
    }

    @MainActor
    func testADifferentVerseTomorrow() {
        let today = Date.now, tomorrow = Calendar.current.date(byAdding: .day, value: 1, to: today)!
        XCTAssertNotEqual(DailyVerse.reference(for: today), DailyVerse.reference(for: tomorrow))
    }
}

final class PrayerTimesTests: XCTestCase {
    private var settings: FaithSettings {
        var settings = FaithSettings()
        settings.prayersOn = true
        settings.method = .dubai
        settings.latitude = 24.45
        settings.longitude = 54.38
        return settings
    }

    private var calendar: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Dubai")!
        return calendar
    }

    func testADayInOrder() throws {
        let noon = try XCTUnwrap(calendar.date(from: DateComponents(year: 2026, month: 12, day: 14, hour: 12)))
        let day = try XCTUnwrap(PrayerDay(on: noon, settings: settings, calendar: calendar))
        XCTAssertEqual(day.times.map(\.name), PrayerDay.Name.allCases)
        XCTAssertEqual(day.times.map(\.date), day.times.map(\.date).sorted())
        XCTAssertEqual(day.prayers.count, 5)
        // Abu Dhabi in December: Fajr a little after 5, Maghrib before 6
        XCTAssertEqual(calendar.component(.hour, from: day.times[0].date), 5)
        XCTAssertEqual(calendar.component(.hour, from: day.times[4].date), 17)
    }

    func testAfterIshaComesTomorrowsFajr() throws {
        let late = try XCTUnwrap(calendar.date(from: DateComponents(year: 2026, month: 12, day: 14, hour: 23)))
        let next = try XCTUnwrap(PrayerDay.next(after: late, settings: settings, calendar: calendar))
        XCTAssertEqual(next.name, .fajr)
        XCTAssertEqual(calendar.component(.day, from: next.date), 15)
    }

    func testNoTimesWithoutAPlace() {
        XCTAssertNil(PrayerDay(on: .now, settings: FaithSettings()))
    }

    func testOffUnlessTurnedOn() {
        let settings = FaithSettings()
        XCTAssertFalse(settings.verseOn)
        XCTAssertFalse(settings.prayersOn)
    }
}

final class ShortcutRunnerTests: XCTestCase {
    func testLinkKeepsTheNameWhole() throws {
        let url = try XCTUnwrap(ShortcutRunner.url(for: "Lights & Fan 50%"))
        let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems
        XCTAssertEqual(url.scheme, "shortcuts")
        XCTAssertEqual(url.host, "run-shortcut")
        XCTAssertEqual(items?.first { $0.name == "name" }?.value, "Lights & Fan 50%")
    }
}

final class WatchDetailsTests: XCTestCase {
    func testFamily() {
        XCTAssertEqual(WatchDetails(model: "SM-L310", maker: "samsung").family, "Galaxy Watch")
        XCTAssertEqual(WatchDetails(model: "Pixel Watch 5", maker: "Google").family, "Pixel Watch")
        XCTAssertEqual(WatchDetails(model: "Pixel Watch 5", maker: "Google").makerName, "Google")
        XCTAssertEqual(WatchDetails(model: "TicWatch Pro 5", maker: "Mobvoi").family, "Watch")
        // Watch apps from before "maker" ran on Galaxy Watches
        XCTAssertEqual(WatchDetails(model: "SM-R960").family, "Galaxy Watch")
        XCTAssertEqual(HealthExporter.device(WatchDetails(model: "Pixel Watch 5", maker: "Google")).manufacturer, "Google")
    }
}

/// The same day is in DailyActivityTest.kt: change it on both sides only.
final class DailyActivityTests: XCTestCase {
    private let midnight = 1_765_324_800

    private func record(_ type: HealthType, _ minute: Int, _ value: Float, seconds: UInt16 = 300) -> HealthRecord {
        HealthRecord(id: 1, type: type, start: UInt32(midnight + minute * 60), duration: seconds, value: value)
    }

    private func day(rate: Double? = 0.02) -> DailyActivity {
        DailyActivity(
            day: midnight..<(midnight + 86_400),
            calories: [record(.calories, -5, 50), record(.calories, 0, 6), record(.calories, 480, 26), record(.calories, 600, 16)],
            steps: [
                record(.steps, -5, 600),
                record(.steps, 480, 550),               // a brisk walk, 110 a minute
                record(.steps, 600, 200),               // around the house: a minute of walking
                record(.steps, 660, 30),                // hardly
                record(.steps, 720, 40, seconds: 20)    // fast, but too short to say
            ],
            // Two minutes of it are the walk's; the rest goes over the hour
            workouts: [(start: midnight + 483 * 60, active: 60 * 60), (start: midnight - 7200, active: 1800)],
            restingRate: rate
        )
    }

    func testADay() {
        let day = self.day()
        XCTAssertEqual(day.move ?? 0, 30, accuracy: 0.001)
        XCTAssertEqual(day.moveHours?[8] ?? 0, 20, accuracy: 0.001)
        XCTAssertEqual(day.exercise, 64)
        XCTAssertEqual(day.exerciseHours[8], 60)
        XCTAssertEqual(day.exerciseHours[9], 3)
        XCTAssertEqual(day.exerciseHours[10], 1)
        XCTAssertEqual(day.standHours.indices.filter { day.standHours[$0] }, [8, 9, 10])
        XCTAssertEqual(day.stand, 3)
    }

    func testNothingToGoBy() {
        XCTAssertNil(self.day(rate: nil).move)
        XCTAssertEqual(self.day(rate: nil).exercise, 64)
        let empty = DailyActivity(day: midnight..<(midnight + 86_400), calories: [], steps: [], workouts: [], restingRate: nil)
        XCTAssertEqual(empty.exercise, 0)
        XCTAssertEqual(empty.stand, 0)
    }

    /// As the watch really reports it: 144 steps, 110 metres, and no calories for them.
    func testAShortWalkWithoutCalories() {
        let day = DailyActivity(
            day: midnight..<(midnight + 86_400), calories: [record(.calories, 600, 6)], steps: [record(.steps, 600, 144)],
            distance: [record(.distance, 600, 110)], workouts: [], restingRate: 0.02, weightKg: 75
        )
        XCTAssertEqual(day.move ?? 0, 4.95, accuracy: 0.001)
        XCTAssertEqual(day.exercise, 1)
        XCTAssertEqual(day.stand, 1)
    }

    func testAWalkWithoutTheWatch() {
        let day = DailyActivity(
            day: midnight..<(midnight + 86_400), calories: [record(.calories, 600, 26)], steps: [record(.steps, 610, 1100, seconds: 600)],
            distance: [], missed: [record(.distance, 610, 1000, seconds: 600)], workouts: [], restingRate: 0.02, weightKg: 75
        )
        XCTAssertEqual(day.move ?? 0, 20 + 45, accuracy: 0.001)
        XCTAssertEqual(day.exercise, 10)
    }

    func testEnergyOfWalksIsSavedOnce() {
        func at(_ id: UInt32, _ type: HealthType, _ minute: Int, _ value: Float) -> HealthRecord {
            HealthRecord(id: id, type: type, start: UInt32(midnight + minute * 60), duration: 300, value: value)
        }
        let calories = [at(1, .calories, 0, 6), at(3, .calories, 10, 30)]
        let distance = [at(2, .distance, 0, 100), at(4, .distance, 10, 100), at(5, .distance, 30, 100)]
        let samples = ActiveEnergy.samples(
            (calories + distance).sorted { $0.id < $1.id }, calories: calories, distance: distance, restingRate: 0.02, weightKg: 100
        )
        // The first has no calories for its walk, the second has more than it takes, the third has none at all
        XCTAssertEqual(samples.map(\.record.id), [1, 3, 5])
        for (sample, expected) in zip(samples, [6.0, 24, 6]) { XCTAssertEqual(sample.kcal, expected, accuracy: 0.001) }
    }

    func testOnlyWhatTheWatchMissed() {
        func steps(_ minute: Int, _ value: Float, seconds: UInt16 = 300) -> HealthRecord { record(.steps, minute, value, seconds: seconds) }
        // With the watch on: the iPhone counts a little differently, and that isn't another walk
        XCTAssertTrue(PhoneWalks.missing(phone: [steps(0, 500)], watch: [steps(1, 450)]).isEmpty)
        // Without it
        XCTAssertEqual(PhoneWalks.missing(phone: [steps(60, 500)], watch: [steps(0, 450)]).map(\.value), [500])
        // Put on halfway, a quarter of an hour into it
        let half = PhoneWalks.missing(phone: [steps(0, 3000, seconds: 1800)], watch: [steps(15, 1500, seconds: 900)])
        XCTAssertEqual(half.map(\.value), [1500])
        XCTAssertTrue(PhoneWalks.missing(phone: [], watch: [steps(0, 450)]).isEmpty)
    }

    func testPhoneWalksAreKeptForWhenHealthIsLocked() {
        let file = FileManager.default.temporaryDirectory.appending(path: "walks-\(UUID().uuidString).bin")
        defer { try? FileManager.default.removeItem(at: file) }
        XCTAssertTrue(PhoneWalks.load(from: file).isEmpty)
        PhoneWalks.save([.steps: [record(.steps, 60, 3770)], .distance: [record(.distance, 60, 2800)]], to: file)
        let walks = PhoneWalks.load(from: file)
        XCTAssertEqual(walks[.steps]?.map(\.value) ?? [], [3770])
        XCTAssertEqual(walks[.distance]?.map(\.value) ?? [], [2800])
    }

    func testRunningTakesMoreThanWalking() {
        XCTAssertEqual(ActiveEnergy.walked(metres: 1000, seconds: 720, weightKg: 70), 42, accuracy: 0.001)
        XCTAssertEqual(ActiveEnergy.walked(metres: 1000, seconds: 360, weightKg: 70), 70, accuracy: 0.001)
        // Too short to tell
        XCTAssertEqual(ActiveEnergy.walked(metres: 100, seconds: 20, weightKg: 70), 4.2, accuracy: 0.001)
    }

    /// The Move ring gets what walks without the watch burned, once.
    func testWalksWithoutTheWatchCountForTheMoveRing() throws {
        let walk = record(.distance, 600, 2000, seconds: 1200), id = "\(walk.start)-1200"
        let first = PhoneWalks.energy(missed: [walk], weightKg: 70, saved: [:], from: midnight)
        XCTAssertEqual(first.save.map(\.id), [id])
        XCTAssertEqual(try XCTUnwrap(first.save.first).kcal, 84, accuracy: 0.01)
        XCTAssertTrue(first.delete.isEmpty)
        // Again: nothing to do
        let again = PhoneWalks.energy(missed: [walk], weightKg: 70, saved: first.saved, from: midnight)
        XCTAssertTrue(again.save.isEmpty && again.delete.isEmpty)
        // The watch had half of it, then all
        var half = walk
        half.value = 1000
        XCTAssertEqual(PhoneWalks.energy(missed: [half], weightKg: 70, saved: first.saved, from: midnight).save.map { $0.kcal.rounded() }, [42])
        let none = PhoneWalks.energy(missed: [], weightKg: 70, saved: first.saved, from: midnight)
        XCTAssertEqual(none.delete, [id])
        XCTAssertTrue(none.saved.isEmpty)
        // Too long ago to be read: stays in Health, and older walks aren't added
        let later = PhoneWalks.energy(missed: [walk], weightKg: 70, saved: first.saved, from: midnight + 86_400)
        XCTAssertTrue(later.save.isEmpty && later.delete.isEmpty && later.saved.isEmpty)
    }

    /// 3770 steps with only the iPhone, then 144 with the watch.
    func testADayPartlyWithoutTheWatch() {
        var archive = HealthArchive(file: nil)
        XCTAssertTrue(archive.add([record(.steps, 900, 144)], upTo: 1, now: Date(timeIntervalSince1970: Double(midnight + 86_000))))
        archive.use(phoneWalks: [.steps: [record(.steps, 480, 2000, seconds: 1200), record(.steps, 600, 1770, seconds: 1200)]])
        XCTAssertEqual(archive.all(.steps).reduce(0) { $0 + $1.value }, 3914)
    }

    func testArchiveShowsButDoesNotKeepPhoneWalks() {
        var archive = HealthArchive(file: nil)
        let now = Date(timeIntervalSince1970: Double(midnight + 7200))
        XCTAssertTrue(archive.add([record(.steps, 0, 450)], upTo: 1, now: now))
        archive.use(phoneWalks: [.steps: [record(.steps, 0, 500), record(.steps, 60, 300)]])
        XCTAssertEqual(archive.all(.steps).map(\.value), [450, 300])
        XCTAssertEqual(archive.records.count, 1)
        // The watch had them after all, and sends them later
        var late = record(.steps, 60, 290)
        late.id = 2
        XCTAssertTrue(archive.add([late], upTo: 2, now: now))
        XCTAssertEqual(archive.all(.steps).map(\.value), [450, 290])
    }

    func testTheDayClocksGoBack() {
        let long = DailyActivity(
            day: midnight..<(midnight + 90_000), calories: [], steps: [record(.steps, 24 * 60 + 30, 550)], workouts: [], restingRate: nil
        )
        XCTAssertEqual(long.standHours.count, 25)
        XCTAssertEqual(long.exercise, 5)
    }
}

final class AutomaticReadingsTests: XCTestCase {
    func testAutomaticReadingsDontPushOutAnEcg() throws {
        func reading(_ i: Int, _ kind: String, auto: Bool) throws -> WatchReading {
            var json: [String: Any] = ["id": "\(kind)-\(i)", "kind": kind, "at": Double(1_000_000 - i), "hr": 60.0]
            if auto { json["auto"] = 1.0 }
            return try XCTUnwrap(WatchReading(json))
        }
        let automatic = try (0..<20).map { try reading($0, "heart", auto: true) }
        let ecg = try reading(99, "ecg", auto: false)
        let kept = WatchReadings.trimmed(automatic + [ecg], keep: 10)
        XCTAssertEqual(kept.count, 11)
        XCTAssertEqual(kept.last, ecg)
        XCTAssertEqual(kept.first?.id, "heart-0")
    }
}

final class EcgTraceTests: XCTestCase {
    func testTraceIsKeptAndRemoved() throws {
        var trace = Data()
        for value in 0..<1000 { trace.append(contentsOf: [UInt8(value & 0xff), UInt8(value >> 8)]) }
        let reading = try XCTUnwrap(WatchReading([
            "id": "trace-test", "kind": "ecg", "at": 1_000_000.0, "hr": 60.0, "hz": 250.0, "trace": trace.base64EncodedString()
        ]))
        let pdf = try XCTUnwrap(EcgPDF.write(reading, name: nil))
        XCTAssertEqual(EcgPDF.trace(pdf: pdf), (0..<1000).map { Int16($0) })
        EcgPDF.remove(pdf)
        XCTAssertNil(EcgPDF.trace(pdf: pdf))
        XCTAssertFalse(FileManager.default.fileExists(atPath: EcgPDF.folder.appending(path: pdf).path))
    }

    func testNegativeMicrovolts() {
        XCTAssertEqual(EcgPDF.microvolts(Data([0xff, 0xff, 0x00, 0x80, 0x01])), [-1, .min])
    }
}
