import CoreLocation
import HealthKit
import SwiftUI

/// The codes are part of the wire format: see Workout.kt.
enum Sport: UInt8, CaseIterable, Identifiable {
    case run = 1, walk, ride, hike, treadmill, spin, strength, hiit, yoga, other

    var id: Self { self }

    var title: String {
        switch self {
        case .run: "Outdoor Run"
        case .walk: "Outdoor Walk"
        case .ride: "Outdoor Cycle"
        case .hike: "Hiking"
        case .treadmill: "Indoor Run"
        case .spin: "Indoor Cycle"
        case .strength: "Strength"
        case .hiit: "HIIT"
        case .yoga: "Yoga"
        case .other: "Workout"
        }
    }

    /// As in "Morning Run".
    var noun: String {
        switch self {
        case .run, .treadmill: "Run"
        case .walk: "Walk"
        case .ride, .spin: "Ride"
        case .hike: "Hike"
        default: title
        }
    }

    var symbol: String {
        switch self {
        case .run: "figure.run"
        case .treadmill: "figure.run"
        case .walk: "figure.walk"
        case .ride: "figure.outdoor.cycle"
        case .spin: "figure.indoor.cycle"
        case .hike: "figure.hiking"
        case .strength: "figure.strengthtraining.traditional"
        case .hiit: "figure.highintensity.intervaltraining"
        case .yoga: "figure.yoga"
        case .other: "figure.mixed.cardio"
        }
    }

    var color: Color {
        switch self {
        case .run, .treadmill: .orange
        case .walk, .hike: .green
        case .ride, .spin: .blue
        case .yoga: .indigo
        default: .pink
        }
    }

    /// Speed instead of pace.
    var showsSpeed: Bool { self == .ride || self == .spin }
    var isRunning: Bool { self == .run || self == .treadmill }

    var healthType: HKWorkoutActivityType {
        switch self {
        case .run, .treadmill: .running
        case .walk: .walking
        case .ride, .spin: .cycling
        case .hike: .hiking
        case .strength: .traditionalStrengthTraining
        case .hiit: .highIntensityIntervalTraining
        case .yoga: .yoga
        case .other: .other
        }
    }

    var isIndoor: Bool { ![.run, .walk, .ride, .hike].contains(self) }
}

struct WorkoutPoint: Equatable {
    /// Seconds since the start.
    var time: Int
    var latitude: Double?
    var longitude: Double?
    var altitude: Double?
    /// 0 when unknown.
    var heartRate: Int
    /// Metres since the start.
    var distance: Double
    /// The workout was paused right before this point.
    var isAfterPause: Bool

    var coordinate: CLLocationCoordinate2D? {
        guard let latitude, let longitude else { return nil }
        return CLLocationCoordinate2D(latitude: latitude, longitude: longitude)
    }
}

/// A finished workout from the watch. Its start, in seconds since 1970, identifies it.
struct Workout: Equatable, Identifiable {
    var sport: Sport
    var start: UInt32
    var end: UInt32
    /// Seconds without the pauses.
    var active: Int
    var distance: Double
    var calories: Double
    var ascent: Double
    var points: [WorkoutPoint]

    var id: UInt32 { start }
    var startDate: Date { Date(timeIntervalSince1970: TimeInterval(start)) }
    var endDate: Date { Date(timeIntervalSince1970: TimeInterval(end)) }

    private static let headerSize = 33, pointSize = 18

    /// The bytes the watch sends and the app keeps; see WorkoutFormat in Workout.kt.
    init?(_ data: Data) {
        guard data.count >= Self.headerSize, data.prefix(2) == Data([0x57, 1]) else { return nil }
        var reader = SyncProtocol.Reader(data.dropFirst(2))
        func float(_ bits: UInt32) -> Double { Double(Float(bitPattern: bits)) }
        sport = Sport(rawValue: reader.next(UInt8.self)) ?? .other
        start = reader.next(UInt32.self)
        end = reader.next(UInt32.self)
        active = Int(reader.next(UInt32.self))
        distance = float(reader.next(UInt32.self))
        calories = float(reader.next(UInt32.self))
        ascent = float(reader.next(UInt32.self))
        _ = reader.next(UInt32.self)
        let count = Int(reader.next(UInt16.self))
        guard data.count == Self.headerSize + count * Self.pointSize else { return nil }
        points = (0..<count).map { _ in
            let time = Int(reader.next(UInt16.self))
            let latitude = Int32(bitPattern: reader.next(UInt32.self))
            let longitude = Int32(bitPattern: reader.next(UInt32.self))
            let altitude = Int16(bitPattern: reader.next(UInt16.self))
            let heartRate = Int(reader.next(UInt8.self))
            let distance = float(reader.next(UInt32.self))
            let flags = reader.next(UInt8.self)
            return WorkoutPoint(
                time: time,
                latitude: latitude == .max ? nil : Double(latitude) / 1e7,
                longitude: longitude == .max ? nil : Double(longitude) / 1e7,
                altitude: altitude == .max ? nil : Double(altitude) / 2,
                heartRate: heartRate, distance: distance, isAfterPause: flags & 1 != 0
            )
        }
        guard distance.isFinite, calories.isFinite, ascent.isFinite,
              points.allSatisfy({ $0.distance.isFinite }) else { return nil }
    }

    init(
        sport: Sport, start: UInt32, end: UInt32, active: Int, distance: Double, calories: Double,
        ascent: Double, points: [WorkoutPoint]
    ) {
        (self.sport, self.start, self.end, self.active) = (sport, start, end, active)
        (self.distance, self.calories, self.ascent, self.points) = (distance, calories, ascent, points)
    }
}

// MARK: - What can be read from it

extension Workout {
    /// "Morning Run", like the name Strava would give it.
    var defaultName: String {
        let part = switch Calendar.current.component(.hour, from: startDate) {
        case 4..<11: "Morning"
        case 11..<14: "Lunch"
        case 14..<18: "Afternoon"
        case 18..<22: "Evening"
        default: "Night"
        }
        return "\(part) \(sport.noun)"
    }

    var heartRates: [Int] { points.map(\.heartRate).filter { $0 > 0 } }
    var averageHeartRate: Int? {
        let rates = heartRates
        return rates.isEmpty ? nil : rates.reduce(0, +) / rates.count
    }
    /// Metres per second over the whole workout.
    var speed: Double { active > 0 ? distance / Double(active) : 0 }
    var hasRoute: Bool { points.lazy.filter { $0.latitude != nil }.prefix(2).count == 2 }

    /// The route, in separate lines where it was paused.
    var route: [[WorkoutPoint]] {
        points.filter { $0.latitude != nil }.reduce(into: [[WorkoutPoint]]()) { lines, point in
            if lines.isEmpty || point.isAfterPause { lines.append([point]) } else { lines[lines.count - 1].append(point) }
        }
    }

    /// Active seconds at each point: pauses don't count.
    var activeTimes: [Double] {
        var total = 0.0
        return points.indices.map { index in
            if index > 0, !points[index].isAfterPause {
                total += Double(points[index].time - points[index - 1].time)
            }
            return total
        }
    }

    struct Split: Equatable, Identifiable {
        /// Counted from 1.
        var id: Int
        var seconds: Double
        /// In metres; only the last can be shorter than the others.
        var length: Double
        var ascent: Double
        var speed: Double { seconds > 0 ? length / seconds : 0 }
    }

    /// The time for each kilometre or mile, and for the rest at the end.
    func splits(every length: Double, includingRest: Bool = true) -> [Split] {
        let times = activeTimes
        var splits: [Split] = []
        var startTime = 0.0, climbed = 0.0
        for index in points.indices.dropFirst() {
            let a = points[index - 1], b = points[index]
            if let from = a.altitude, let to = b.altitude { climbed += max(to - from, 0) }
            let metres = b.distance - a.distance
            while metres > 0, b.distance >= Double(splits.count + 1) * length {
                let target = Double(splits.count + 1) * length
                let time = times[index - 1] + (times[index] - times[index - 1]) * (target - a.distance) / metres
                splits.append(Split(id: splits.count + 1, seconds: time - startTime, length: length, ascent: climbed))
                (startTime, climbed) = (time, 0)
            }
        }
        if includingRest, let last = points.last {
            let rest = last.distance - Double(splits.count) * length
            if rest > length * 0.05, let end = times.last, end > startTime {
                splits.append(Split(id: splits.count + 1, seconds: end - startTime, length: rest, ascent: climbed))
            }
        }
        return splits
    }

    /// The shortest active time for any stretch of this many metres.
    func bestTime(for length: Double) -> Double? {
        guard distance >= length, points.count > 1 else { return nil }
        let times = activeTimes
        var best: Double?
        var first = 0
        for last in points.indices {
            while first + 1 < last, points[last].distance - points[first + 1].distance >= length { first += 1 }
            let covered = points[last].distance - points[first].distance
            guard covered >= length else { continue }
            // The stretch is a bit too long: take off the same share of its time
            let time = (times[last] - times[first]) * length / covered
            if time > 0, time < best ?? .infinity { best = time }
        }
        return best
    }

    struct Sample: Identifiable, Equatable {
        var index: Int
        /// Metres since the start.
        var distance: Double
        var value: Double
        var id: Int { index }
    }

    /// Speed around each point, smoothed over about half a minute.
    func speeds(window: Double = 15) -> [Sample] {
        let times = activeTimes
        var low = 0, high = 0
        return points.indices.compactMap { index in
            while times[index] - times[low] > window { low += 1 }
            while high + 1 < points.count, times[high + 1] - times[index] <= window { high += 1 }
            let seconds = times[high] - times[low]
            guard seconds >= 5 else { return nil }
            return Sample(
                index: index, distance: points[index].distance,
                value: (points[high].distance - points[low].distance) / seconds
            )
        }
    }

    /// Minutes in each of the five zones.
    func zoneMinutes(maxHeartRate: Int) -> [Double] {
        var seconds = [Int](repeating: 0, count: 5)
        for (a, b) in zip(points, points.dropFirst()) where b.heartRate > 0 && !b.isAfterPause {
            seconds[HeartZone.index(of: b.heartRate, max: maxHeartRate)] += b.time - a.time
        }
        return seconds.map { Double($0) / 60 }
    }

    /// How hard it was, in one number: a minute counts more in a higher zone.
    func effort(maxHeartRate: Int) -> Int? {
        guard !heartRates.isEmpty else { return nil }
        let weighted = zip(zoneMinutes(maxHeartRate: maxHeartRate), 1...).reduce(0) { $0 + $1.0 * Double($1.1) }
        return Int(weighted.rounded())
    }
}

enum HeartZone {
    static let names = ["Warm Up", "Easy", "Aerobic", "Threshold", "Maximum"]
    static let colors: [Color] = [.blue, .teal, .green, .orange, .red]
    private static let limits = [0.6, 0.7, 0.8, 0.9]

    static func index(of heartRate: Int, max: Int) -> Int {
        limits.firstIndex { Double(heartRate) < Double(max) * $0 } ?? 4
    }

    static func range(_ index: Int, max: Int) -> String {
        func limit(_ i: Int) -> Int { Int((Double(max) * limits[i]).rounded(.up)) }
        switch index {
        case 0: return "under \(limit(0)) BPM"
        case 4: return "\(limit(3)) BPM and up"
        default: return "\(limit(index - 1))–\(limit(index) - 1) BPM"
        }
    }
}

/// Kilometres or miles, as the region has it.
struct DistanceUnits: Equatable {
    var isMetric: Bool
    static var current: DistanceUnits { DistanceUnits(isMetric: Locale.current.measurementSystem == .metric) }

    var metres: Double { isMetric ? 1000 : 1609.344 }
    var name: String { isMetric ? "km" : "mi" }
    var heightName: String { isMetric ? "m" : "ft" }

    func distance(_ value: Double, digits: Int = 2) -> String {
        (value / metres).formatted(.number.precision(.fractionLength(digits)))
    }
    func height(_ value: Double) -> Double { isMetric ? value : value * 3.28084 }
    func heightText(_ value: Double) -> String { height(value).formatted(.number.precision(.fractionLength(0))) }

    /// The number for a speed in m/s: minutes per unit, or units per hour on a bike.
    func rate(_ speed: Double, _ sport: Sport) -> String {
        if sport.showsSpeed { return (speed * 3600 / metres).formatted(.number.precision(.fractionLength(1))) }
        guard speed > 0.2 else { return "--" }
        let seconds = Int((metres / speed).rounded())
        return "\(seconds / 60):" + String(format: "%02d", seconds % 60)
    }
    func rateUnit(_ sport: Sport) -> String { sport.showsSpeed ? "\(name)/h" : "/\(name)" }
}

extension Int {
    /// Seconds as 42:07 or 1:02:07.
    var clock: String {
        self >= 3600
            ? String(format: "%d:%02d:%02d", self / 3600, self / 60 % 60, self % 60)
            : String(format: "%d:%02d", self / 60, self % 60)
    }
}

extension Workout {
    /// The file other apps and Strava's website understand.
    func gpx(name: String) -> String {
        func escaped(_ text: String) -> String {
            text.replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "<", with: "&lt;")
        }
        let time = ISO8601DateFormatter()
        let lines = route.map { line in
            "<trkseg>" + line.map { point in
                let date = startDate.addingTimeInterval(TimeInterval(point.time))
                var text = "<trkpt lat=\"\(point.latitude!)\" lon=\"\(point.longitude!)\">"
                if let altitude = point.altitude { text += "<ele>\(altitude)</ele>" }
                text += "<time>\(time.string(from: date))</time>"
                if point.heartRate > 0 {
                    text += "<extensions><gpxtpx:TrackPointExtension><gpxtpx:hr>\(point.heartRate)</gpxtpx:hr></gpxtpx:TrackPointExtension></extensions>"
                }
                return text + "</trkpt>"
            }.joined(separator: "\n") + "</trkseg>"
        }.joined(separator: "\n")
        return """
        <?xml version="1.0" encoding="UTF-8"?>
        <gpx version="1.1" creator="Galaxios" xmlns="http://www.topografix.com/GPX/1/1" xmlns:gpxtpx="http://www.garmin.com/xmlschemas/TrackPointExtension/v1">
        <metadata><time>\(time.string(from: startDate))</time></metadata>
        <trk><name>\(escaped(name))</name><type>\(sport.noun.lowercased())</type>
        \(lines)
        </trk></gpx>
        """
    }
}
