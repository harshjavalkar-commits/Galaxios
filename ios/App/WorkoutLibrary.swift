import Foundation
import MapKit
import SwiftUI
import WidgetKit

/// Every workout received from the watch, one file each, in the format it arrived in.
@MainActor
final class WorkoutLibrary: ObservableObject {
    /// What the user added to a workout.
    struct Notes: Codable, Equatable {
        var name: String?
        var text: String?
        var isSavedToHealth = false
        var isMapSent = false
    }

    /// Newest first.
    @Published private(set) var workouts: [Workout] = []
    @Published private(set) var notes: [UInt32: Notes] = [:]

    private let folder: URL?
    private var notesFile: URL? { folder?.appending(path: "notes.json") }

    static var defaultFolder: URL { .applicationSupportDirectory.appending(path: "workouts") }

    /// Nil keeps them in memory only.
    init(folder: URL?, workouts: [Workout] = []) {
        self.folder = folder
        self.workouts = workouts
        guard let folder else { return }
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let files = (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? []
        self.workouts = files.filter { $0.pathExtension == "wb" }
            .compactMap { try? Data(contentsOf: $0) }.compactMap(Workout.init)
            .sorted { $0.start > $1.start }
        if let notesFile, let data = try? Data(contentsOf: notesFile) {
            notes = (try? JSONDecoder().decode([UInt32: Notes].self, from: data)) ?? [:]
        }
    }

    /// Nothing ever arrived, e.g. after the app was deleted: the watch should send everything again.
    var isNew: Bool { workouts.isEmpty && notes.isEmpty }

    /// Nil if it can't be read or saved; the watch then keeps it and sends it again.
    func add(_ data: Data) -> Workout? {
        guard let workout = Workout(data) else { return nil }
        if let folder {
            do {
                try data.write(
                    to: folder.appending(path: "\(workout.id).wb"),
                    options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication]
                )
            } catch { return nil }
        }
        workouts = (workouts.filter { $0.id != workout.id } + [workout]).sorted { $0.start > $1.start }
        update(workout.id) { _ in }
        shareWeek()
        return workout
    }

    func update(_ id: UInt32, _ change: (inout Notes) -> Void) {
        var new = notes[id] ?? Notes()
        change(&new)
        notes[id] = new
        guard let notesFile, let data = try? JSONEncoder().encode(notes) else { return }
        try? data.write(to: notesFile, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    /// Its notes stay, so it's still known that it was once here.
    func delete(_ id: UInt32) {
        workouts.removeAll { $0.id == id }
        if let folder { try? FileManager.default.removeItem(at: folder.appending(path: "\(id).wb")) }
        shareWeek()
    }

    func name(of workout: Workout) -> String {
        notes[workout.id]?.name.flatMap { $0.isEmpty ? nil : $0 } ?? workout.defaultName
    }

    /// For the widget.
    func shareWeek() {
        let calendar = Calendar.current
        let units = DistanceUnits.current
        guard folder != nil, let first = calendar.date(byAdding: .day, value: -6, to: calendar.startOfDay(for: .now))
        else { return }
        let days = (0..<7).map { offset -> Double in
            let day = calendar.date(byAdding: .day, value: offset, to: first)!
            return workouts.filter { calendar.isDate($0.startDate, inSameDayAs: day) }
                .reduce(0) { $0 + $1.distance } / units.metres
        }
        let recent = workouts.filter { $0.startDate >= first }
        TrainingSnapshot(
            lastDay: calendar.startOfDay(for: .now), distances: days, unit: units.name,
            activeSeconds: recent.reduce(0) { $0 + $1.active }, count: recent.count
        ).save()
        WidgetCenter.shared.reloadTimelines(ofKind: TrainingSnapshot.widgetKind)
    }
}

// MARK: - Statistics

/// The totals of one week.
struct TrainingWeek: Identifiable, Equatable {
    var start: Date
    var distance = 0.0
    var active = 0
    var count = 0
    var ascent = 0.0
    var id: Date { start }
}

/// The best a person did, and in which workout.
struct PersonalRecord: Identifiable, Equatable {
    var title: String
    var value: String
    var workout: UInt32
    var date: Date
    var id: String { title }
}

enum Training {
    /// Empty weeks too, oldest first.
    static func weeks(
        _ workouts: [Workout], count: Int, now: Date = .now, calendar: Calendar = .current
    ) -> [TrainingWeek] {
        let this = calendar.dateInterval(of: .weekOfYear, for: now)!.start
        var weeks = (0..<count).reversed().map {
            TrainingWeek(start: calendar.date(byAdding: .weekOfYear, value: -$0, to: this)!)
        }
        for workout in workouts {
            guard let start = calendar.dateInterval(of: .weekOfYear, for: workout.startDate)?.start,
                  let index = weeks.firstIndex(where: { $0.start == start }) else { continue }
            weeks[index].distance += workout.distance
            weeks[index].active += workout.active
            weeks[index].ascent += workout.ascent
            weeks[index].count += 1
        }
        return weeks
    }

    /// Weeks in a row with a workout; this week only counts once it has one.
    static func streak(_ workouts: [Workout], now: Date = .now, calendar: Calendar = .current) -> Int {
        let active = Set(workouts.compactMap { calendar.dateInterval(of: .weekOfYear, for: $0.startDate)?.start })
        var week = calendar.dateInterval(of: .weekOfYear, for: now)!.start
        if !active.contains(week) { week = calendar.date(byAdding: .weekOfYear, value: -1, to: week)! }
        var count = 0
        while active.contains(week) {
            count += 1
            week = calendar.date(byAdding: .weekOfYear, value: -1, to: week)!
        }
        return count
    }

    static let runDistances: [(String, Double)] = [
        ("400 m", 400), ("1 km", 1000), ("1 mile", 1609.344), ("5 km", 5000), ("10 km", 10_000),
        ("Half Marathon", 21_097.5), ("Marathon", 42_195)
    ]
    static let rideDistances: [(String, Double)] = [
        ("5 km", 5000), ("10 km", 10_000), ("20 km", 20_000), ("40 km", 40_000), ("100 km", 100_000)
    ]

    /// `kind` is any sport of the group: running, cycling, walking and hiking.
    static func records(_ workouts: [Workout], running: Bool, units: DistanceUnits = .current) -> [PersonalRecord] {
        let group = workouts.filter { running ? $0.sport.isRunning : $0.sport == .ride }
        var records = (running ? runDistances : rideDistances).compactMap { title, length -> PersonalRecord? in
            group.compactMap { workout in workout.bestTime(for: length).map { (workout, $0) } }
                .min { $0.1 < $1.1 }
                .map { PersonalRecord(title: title, value: Int($1.rounded()).clock, workout: $0.id, date: $0.startDate) }
        }
        func longest(_ title: String, _ value: (Workout) -> Double, _ text: (Workout) -> String) {
            guard let best = group.max(by: { value($0) < value($1) }), value(best) > 0 else { return }
            records.append(PersonalRecord(title: title, value: text(best), workout: best.id, date: best.startDate))
        }
        longest(running ? "Longest Run" : "Longest Ride", \.distance) { "\(units.distance($0.distance)) \(units.name)" }
        longest("Longest Time", { Double($0.active) }) { $0.active.clock }
        longest("Biggest Climb", \.ascent) { "\(units.heightText($0.ascent)) \(units.heightName)" }
        return records
    }
}

// MARK: - Maps as pictures

@MainActor
enum RouteMap {
    static let lineColor = UIColor(red: 1, green: 0.42, blue: 0.13, alpha: 1)
    private static let cache = NSCache<NSString, UIImage>()

    static func region(_ coordinates: [CLLocationCoordinate2D], padding: Double = 1.35) -> MKCoordinateRegion? {
        guard let first = coordinates.first else { return nil }
        var (south, north, west, east) = (first.latitude, first.latitude, first.longitude, first.longitude)
        for point in coordinates {
            (south, north) = (min(south, point.latitude), max(north, point.latitude))
            (west, east) = (min(west, point.longitude), max(east, point.longitude))
        }
        return MKCoordinateRegion(
            center: CLLocationCoordinate2D(latitude: (south + north) / 2, longitude: (west + east) / 2),
            // At least a few streets
            span: MKCoordinateSpan(
                latitudeDelta: max((north - south) * padding, 0.003),
                longitudeDelta: max((east - west) * padding, 0.003)
            )
        )
    }

    /// The route on a map. Nil without a route or without a connection for the map.
    static func picture(of workout: Workout, size: CGSize, scale: CGFloat = 2, dark: Bool) async -> UIImage? {
        let key = "\(workout.id)-\(size.width)x\(size.height)@\(scale)-\(dark)" as NSString
        if let image = cache.object(forKey: key) { return image }
        guard workout.hasRoute, let region = region(workout.points.compactMap(\.coordinate)) else { return nil }
        let options = MKMapSnapshotter.Options()
        options.region = region
        options.size = size
        options.traitCollection = UITraitCollection { traits in
            traits.userInterfaceStyle = dark ? .dark : .light
            traits.displayScale = scale
        }
        let configuration = MKStandardMapConfiguration(emphasisStyle: .muted)
        configuration.pointOfInterestFilter = .excludingAll
        options.preferredConfiguration = configuration
        guard let snapshot = try? await MKMapSnapshotter(options: options).start() else { return nil }

        let format = UIGraphicsImageRendererFormat()
        format.scale = scale
        let image = UIGraphicsImageRenderer(size: size, format: format).image { _ in
            snapshot.image.draw(at: .zero)
            let path = UIBezierPath()
            for line in workout.route {
                for (index, point) in line.compactMap(\.coordinate).enumerated() {
                    let at = snapshot.point(for: point)
                    if index == 0 { path.move(to: at) } else { path.addLine(to: at) }
                }
            }
            path.lineCapStyle = .round
            path.lineJoinStyle = .round
            UIColor.white.setStroke()
            path.lineWidth = 6
            path.stroke()
            lineColor.setStroke()
            path.lineWidth = 3.5
            path.stroke()
            let ends = workout.route.flatMap { $0.compactMap(\.coordinate) }
            for (point, color) in [(ends.first, UIColor.systemGreen), (ends.last, UIColor.systemRed)] {
                guard let point else { continue }
                let center = snapshot.point(for: point)
                UIColor.white.setFill()
                UIBezierPath(arcCenter: center, radius: 6, startAngle: 0, endAngle: 2 * .pi, clockwise: true).fill()
                color.setFill()
                UIBezierPath(arcCenter: center, radius: 4, startAngle: 0, endAngle: 2 * .pi, clockwise: true).fill()
            }
        }
        cache.setObject(image, forKey: key)
        return image
    }
}
