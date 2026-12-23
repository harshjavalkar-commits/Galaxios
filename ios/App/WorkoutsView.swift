import Charts
import MapKit
import SwiftUI

/// The training log: how the week is going, then every workout with its map.
struct WorkoutsView: View {
    @EnvironmentObject private var companion: Companion

    var body: some View { WorkoutFeed(library: companion.library) }
}

private struct WorkoutFeed: View {
    @ObservedObject var library: WorkoutLibrary
    @State private var sport: SportGroup = .all

    private enum SportGroup: String, CaseIterable, Identifiable {
        case all = "All", runs = "Runs", rides = "Rides", walks = "Walks", gym = "Gym"
        var id: Self { self }

        func contains(_ sport: Sport) -> Bool {
            switch self {
            case .all: true
            case .runs: sport.isRunning
            case .rides: sport.showsSpeed
            case .walks: sport == .walk || sport == .hike
            case .gym: [.strength, .hiit, .yoga, .other].contains(sport)
            }
        }
    }

    var body: some View {
        let shown = library.workouts.filter { sport.contains($0.sport) }
        NavigationStack {
            ScrollView {
                if library.workouts.isEmpty {
                    ContentUnavailableView(
                        "No Workouts Yet", systemImage: "figure.run",
                        description: Text("Start one with the Workout app on your watch. It shows up here with its map when you finish.")
                    )
                    .padding(.top, 80)
                } else {
                    LazyVStack(alignment: .leading, spacing: 16) {
                        Picker("Sport", selection: $sport) {
                            ForEach(SportGroup.allCases) { Text($0.rawValue).tag($0) }
                        }
                        .pickerStyle(.segmented)
                        WeeklyCard(workouts: shown)
                        HStack(spacing: 12) {
                            NavigationLink { RecordsView(library: library) } label: {
                                ShortcutCard(title: "Records", symbol: "trophy.fill", color: .yellow)
                            }
                            NavigationLink { HeatmapView(workouts: library.workouts) } label: {
                                ShortcutCard(title: "All Routes", symbol: "map.fill", color: .green)
                            }
                        }
                        .buttonStyle(.plain)
                        if shown.isEmpty {
                            Text("No workouts of this kind yet").foregroundStyle(.secondary)
                                .frame(maxWidth: .infinity).padding(.top, 24)
                        }
                        ForEach(shown) { workout in
                            NavigationLink { WorkoutView(workout: workout, library: library) } label: {
                                WorkoutCard(workout: workout, name: library.name(of: workout))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal)
                    .padding(.bottom, 24)
                }
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle("Workouts")
        }
    }
}

private struct ShortcutCard: View {
    let title: String, symbol: String, color: Color

    var body: some View {
        HStack {
            Image(systemName: symbol).foregroundStyle(color)
            Text(title).font(.headline)
            Spacer(minLength: 0)
            Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).foregroundStyle(.tertiary)
        }
        .card()
    }
}

/// Twelve weeks of training. Touch a bar to see that week.
private struct WeeklyCard: View {
    let workouts: [Workout]
    @State private var touched: Date?
    private let units = DistanceUnits.current

    var body: some View {
        let weeks = Training.weeks(workouts, count: 12)
        let shown = week(in: weeks)
        // Without any distance, e.g. in the gym, the time says more
        let usesTime = weeks.allSatisfy { $0.distance < 100 }
        VStack(alignment: .leading, spacing: 14) {
            HStack(alignment: .firstTextBaseline) {
                Text(title(shown)).font(.headline)
                Spacer()
                let streak = Training.streak(workouts)
                if streak > 1 {
                    Label("\(streak) weeks", systemImage: "flame.fill")
                        .font(.subheadline.weight(.semibold)).foregroundStyle(.orange)
                }
            }
            HStack(spacing: 24) {
                Stat("Distance", units.distance(shown.distance, digits: 1), units.name)
                Stat("Time", shown.active.hoursAndMinutes)
                Stat("Workouts", "\(shown.count)")
            }
            Chart(weeks) { week in
                BarMark(
                    x: .value("Week", week.start, unit: .weekOfYear),
                    y: .value(
                        usesTime ? "Hours" : "Distance",
                        usesTime ? Double(week.active) / 3600 : week.distance / units.metres
                    ),
                    width: .ratio(0.62)
                )
                .foregroundStyle(Color.orange.opacity(week.start == shown.start ? 1 : 0.4))
                .clipShape(RoundedRectangle(cornerRadius: 4, style: .continuous))
            }
            .chartXSelection(value: $touched)
            .chartXAxis {
                AxisMarks(values: .stride(by: .month)) {
                    AxisGridLine()
                    AxisValueLabel(format: .dateTime.month(.abbreviated))
                }
            }
            .chartYAxis {
                AxisMarks(values: .automatic(desiredCount: 3)) {
                    AxisGridLine()
                    AxisValueLabel()
                }
            }
            .frame(height: 120)
            .accessibilityLabel("Training of the last twelve weeks")
        }
        .card()
    }

    private func week(in weeks: [TrainingWeek]) -> TrainingWeek {
        guard let touched else { return weeks[weeks.count - 1] }
        return weeks.last { $0.start <= touched } ?? weeks[0]
    }

    private func title(_ week: TrainingWeek) -> String {
        if Calendar.current.isDate(week.start, equalTo: .now, toGranularity: .weekOfYear) { return "This Week" }
        return "Week of \(week.start.formatted(.dateTime.day().month()))"
    }
}

extension Int {
    /// Seconds as "3h 12m" or "45m".
    var hoursAndMinutes: String {
        self >= 3600 ? "\(self / 3600)h \(self / 60 % 60)m" : "\(self / 60)m"
    }
}

/// A small title over a number.
struct Stat: View {
    let title: String, value: String, unit: String?

    init(_ title: String, _ value: String, _ unit: String? = nil) {
        (self.title, self.value, self.unit) = (title, value, unit)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).font(.caption).foregroundStyle(.secondary)
            HStack(alignment: .firstTextBaseline, spacing: 2) {
                Text(value).font(.system(.title2, design: .rounded, weight: .semibold)).monospacedDigit()
                if let unit { Text(unit).font(.caption.weight(.medium)).foregroundStyle(.secondary) }
            }
            .lineLimit(1)
            .minimumScaleFactor(0.7)
        }
        .accessibilityElement(children: .combine)
    }
}

private struct WorkoutCard: View {
    let workout: Workout, name: String
    private let units = DistanceUnits.current

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 12) {
                Image(systemName: workout.sport.symbol)
                    .font(.title3)
                    .foregroundStyle(workout.sport.color)
                    .frame(width: 42, height: 42)
                    .background(workout.sport.color.opacity(0.15), in: Circle())
                VStack(alignment: .leading, spacing: 1) {
                    Text(name).font(.headline).lineLimit(1)
                    Text(workout.startDate.formatted(.dateTime.weekday(.wide).day().month().hour().minute()))
                        .font(.subheadline).foregroundStyle(.secondary).lineLimit(1)
                }
            }
            HStack(spacing: 24) {
                if workout.distance > 50 {
                    Stat("Distance", units.distance(workout.distance), units.name)
                    Stat(
                        workout.sport.showsSpeed ? "Speed" : "Pace",
                        units.rate(workout.speed, workout.sport), units.rateUnit(workout.sport)
                    )
                }
                Stat("Time", workout.active.clock)
                if workout.distance <= 50, let rate = workout.averageHeartRate {
                    Stat("Avg Heart Rate", "\(rate)", "BPM")
                }
            }
            if workout.hasRoute {
                RoutePicture(workout: workout)
                    .frame(height: 170)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            }
        }
        .card()
    }
}

/// The route on a map that doesn't move; light in a long list.
private struct RoutePicture: View {
    @Environment(\.colorScheme) private var colorScheme
    let workout: Workout
    @State private var image: UIImage?

    var body: some View {
        GeometryReader { space in
            ZStack {
                Color(.tertiarySystemFill)
                if let image {
                    Image(uiImage: image).resizable().scaledToFill()
                        .frame(width: space.size.width, height: space.size.height)
                }
            }
            .task(id: "\(workout.id)\(colorScheme)") {
                guard space.size.width > 10 else { return }
                image = await RouteMap.picture(of: workout, size: space.size, scale: 3, dark: colorScheme == .dark)
            }
        }
        .accessibilityLabel("Map of the route")
    }
}

// MARK: - Records

struct RecordsView: View {
    @ObservedObject var library: WorkoutLibrary
    @State private var isRunning = true
    /// Nil while they are worked out, which takes a moment with many workouts.
    @State private var records: [PersonalRecord]?

    var body: some View {
        List {
            Section {
                Picker("Sport", selection: $isRunning) {
                    Text("Running").tag(true)
                    Text("Cycling").tag(false)
                }
                .pickerStyle(.segmented)
                .listRowBackground(Color.clear)
                .listRowInsets(EdgeInsets())
            }
            if let records, records.isEmpty {
                Text("Your best times and longest distances show up here.").foregroundStyle(.secondary)
            }
            ForEach(records ?? []) { record in
                if let workout = library.workouts.first(where: { $0.id == record.workout }) {
                    NavigationLink { WorkoutView(workout: workout, library: library) } label: { row(record) }
                }
            }
        }
        .navigationTitle("Records")
        .task(id: "\(isRunning) \(library.workouts.count)") {
            let workouts = library.workouts, running = isRunning
            records = await Task.detached { Training.records(workouts, running: running) }.value
        }
    }

    private func row(_ record: PersonalRecord) -> some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(record.title).font(.headline)
                Text(record.date.formatted(date: .abbreviated, time: .omitted))
                    .font(.subheadline).foregroundStyle(.secondary)
            }
            Spacer()
            Text(record.value).font(.system(.title3, design: .rounded, weight: .semibold)).monospacedDigit()
        }
    }
}

// MARK: - All routes

/// Every route on one map. Where they overlap often, the lines get stronger.
struct HeatmapView: View {
    let workouts: [Workout]

    var body: some View {
        let routed = workouts.filter(\.hasRoute)
        Map(initialPosition: position(routed)) {
            ForEach(routed) { workout in
                ForEach(Array(workout.route.enumerated()), id: \.offset) { _, line in
                    MapPolyline(coordinates: line.compactMap(\.coordinate))
                        .stroke(Color(RouteMap.lineColor).opacity(0.55), style: StrokeStyle(lineWidth: 4, lineCap: .round, lineJoin: .round))
                }
            }
        }
        .mapStyle(.standard(elevation: .flat, emphasis: .muted, pointsOfInterest: .excludingAll))
        .overlay {
            if routed.isEmpty { ContentUnavailableView("No Routes Yet", systemImage: "map") }
        }
        .navigationTitle("All Routes")
        .navigationBarTitleDisplayMode(.inline)
    }

    /// Around the newest route, which is usually near home.
    private func position(_ routed: [Workout]) -> MapCameraPosition {
        guard let newest = routed.first,
              let region = RouteMap.region(newest.points.compactMap(\.coordinate), padding: 2.5) else { return .automatic }
        return .region(region)
    }
}
