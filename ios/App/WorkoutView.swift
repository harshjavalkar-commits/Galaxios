import Charts
import MapKit
import SwiftUI

/// One workout: its map, numbers and graphs. Touching a graph shows that moment on the map.
struct WorkoutView: View {
    @EnvironmentObject private var companion: Companion
    @Environment(\.dismiss) private var dismiss
    let workout: Workout
    @ObservedObject var library: WorkoutLibrary

    @State private var touched: Int?
    @State private var coloring: RouteColoring = .plain
    @State private var showsFullMap = false
    @State private var isRenaming = false
    @State private var isDeleting = false
    @State private var newName = ""
    @State private var share: ShareFiles?
    private let units = DistanceUnits.current

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                header
                if workout.hasRoute { map }
                numbers
                graphs
                splits
                zones
            }
            .padding(.horizontal)
            .padding(.bottom, 24)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle(library.name(of: workout))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { menu }
        .task(id: library.name(of: workout)) {
            share = await ShareFiles(workout, name: library.name(of: workout))
        }
        .fullScreenCover(isPresented: $showsFullMap) {
            NavigationStack {
                RouteMapView(workout: workout, coloring: coloring, touched: nil, maxHeartRate: companion.maxHeartRate)
                    .ignoresSafeArea(edges: .bottom)
                    .navigationTitle(library.name(of: workout))
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar { Button("Done") { showsFullMap = false } }
            }
        }
        .alert("Rename Workout", isPresented: $isRenaming) {
            TextField(workout.defaultName, text: $newName)
            Button("Cancel", role: .cancel) {}
            Button("Save") { library.update(workout.id) { $0.name = newName } }
        }
        .confirmationDialog("Delete this workout?", isPresented: $isDeleting, titleVisibility: .visible) {
            Button("Delete Workout", role: .destructive) {
                library.delete(workout.id)
                dismiss()
            }
        } message: {
            Text("It's removed from this app. A copy in Apple Health stays there.")
        }
    }

    private var menu: some View {
        Menu {
            if let share {
                if let picture = share.picture {
                    ShareLink(item: picture, preview: SharePreview(library.name(of: workout), image: picture)) {
                        Label("Share Picture", systemImage: "photo")
                    }
                }
                if let gpx = share.gpx {
                    ShareLink(item: gpx) { Label("Export GPX", systemImage: "point.topleft.down.to.point.bottomright.curvepath") }
                }
            }
            Button("Rename", systemImage: "pencil") {
                newName = library.notes[workout.id]?.name ?? ""
                isRenaming = true
            }
            Button("Delete", systemImage: "trash", role: .destructive) { isDeleting = true }
        } label: { Image(systemName: "ellipsis.circle") }
        .accessibilityLabel("More")
    }

    private var header: some View {
        HStack(spacing: 12) {
            Image(systemName: workout.sport.symbol)
                .font(.title2)
                .foregroundStyle(workout.sport.color)
                .frame(width: 48, height: 48)
                .background(workout.sport.color.opacity(0.15), in: Circle())
            VStack(alignment: .leading, spacing: 1) {
                Text(workout.sport.title).font(.headline)
                Text(workout.startDate.formatted(date: .complete, time: .shortened))
                    .font(.subheadline).foregroundStyle(.secondary)
            }
        }
        .padding(.top, 4)
    }

    private var map: some View {
        VStack(alignment: .leading, spacing: 10) {
            RouteMapView(workout: workout, coloring: coloring, touched: touched, maxHeartRate: companion.maxHeartRate)
                .frame(height: 300)
                .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                .overlay(alignment: .topTrailing) {
                    Button { showsFullMap = true } label: {
                        Image(systemName: "arrow.up.left.and.arrow.down.right")
                            .font(.subheadline.weight(.semibold))
                            .padding(10)
                            .background(.regularMaterial, in: Circle())
                    }
                    .padding(10)
                    .accessibilityLabel("Show Full Map")
                }
            Picker("Color of the route", selection: $coloring) {
                ForEach(RouteColoring.allCases.filter { $0 != .heartRate || workout.averageHeartRate != nil }) {
                    Text($0.title(workout.sport)).tag($0)
                }
            }
            .pickerStyle(.segmented)
            if coloring == .pace { PaceLegend(sport: workout.sport) }
        }
    }

    private var numbers: some View {
        LazyVGrid(columns: [GridItem(.flexible(), alignment: .leading), GridItem(.flexible(), alignment: .leading)], spacing: 16) {
            Stat("Time", workout.active.clock)
            if workout.distance > 50 {
                Stat("Distance", units.distance(workout.distance), units.name)
                Stat(
                    workout.sport.showsSpeed ? "Average Speed" : "Average Pace",
                    units.rate(workout.speed, workout.sport), units.rateUnit(workout.sport)
                )
            }
            if workout.ascent >= 1 { Stat("Elevation Gain", units.heightText(workout.ascent), units.heightName) }
            if let average = workout.averageHeartRate {
                Stat("Average Heart Rate", "\(average)", "BPM")
                Stat("Highest Heart Rate", "\(workout.heartRates.max() ?? average)", "BPM")
            }
            if workout.calories >= 1 { Stat("Calories", "\(Int(workout.calories))", "kcal") }
            if let effort = workout.effort(maxHeartRate: companion.maxHeartRate) { Stat("Effort", "\(effort)") }
            if Int(workout.end) - Int(workout.start) > workout.active + 30 {
                Stat("Total Time", (Int(workout.end) - Int(workout.start)).clock)
            }
        }
        .card()
    }

    @ViewBuilder private var graphs: some View {
        let isDistance = workout.distance > 200
        if isDistance {
            let speeds = workout.speeds()
            if speeds.count > 5 {
                TraceCard(
                    title: workout.sport.showsSpeed ? "Speed" : "Pace", color: .blue, workout: workout,
                    samples: speeds, isDistance: true, startsAtZero: workout.sport.showsSpeed, touched: $touched
                ) { "\(units.rate($0, workout.sport)) \(units.rateUnit(workout.sport))" }
            }
        }
        let rates = workout.points.indices.filter { workout.points[$0].heartRate > 0 }.map {
            Workout.Sample(index: $0, distance: workout.points[$0].distance, value: Double(workout.points[$0].heartRate))
        }
        if rates.count > 5 {
            TraceCard(
                title: "Heart Rate", color: .pink, workout: workout, samples: rates, isDistance: isDistance,
                touched: $touched
            ) { "\(Int($0)) BPM" }
        }
        let heights = workout.points.indices.compactMap { index in
            workout.points[index].altitude.map {
                Workout.Sample(index: index, distance: workout.points[index].distance, value: units.height($0))
            }
        }
        if isDistance, heights.count > 5 {
            TraceCard(
                title: "Elevation", color: .green, workout: workout, samples: heights, isDistance: true,
                smallestSpan: 20, isFilled: true, touched: $touched
            ) { "\(Int($0.rounded())) \(units.heightName)" }
        }
    }

    @ViewBuilder private var splits: some View {
        let splits = workout.distance > 200 ? workout.splits(every: units.metres) : []
        if let fastest = splits.map(\.speed).max(), fastest > 0 {
            VStack(alignment: .leading, spacing: 10) {
                Text("Splits").font(.headline)
                ForEach(splits) { split in
                    HStack(spacing: 10) {
                        Text(split.length < units.metres * 0.99 ? units.distance(split.length) : "\(split.id)")
                            .font(.subheadline).foregroundStyle(.secondary).frame(width: 38, alignment: .leading)
                        Text(units.rate(split.speed, workout.sport))
                            .font(.subheadline.weight(.semibold)).monospacedDigit().frame(width: 50, alignment: .leading)
                        GeometryReader { space in
                            // Faster ones get longer bars
                            RoundedRectangle(cornerRadius: 4, style: .continuous)
                                .fill(Color.blue.opacity(split.speed == fastest ? 1 : 0.4))
                                .frame(width: max(space.size.width * split.speed / fastest, 4))
                        }
                        .frame(height: 16)
                        if workout.ascent >= 1 {
                            Text("+\(units.heightText(split.ascent)) \(units.heightName)")
                                .font(.caption).foregroundStyle(.secondary).monospacedDigit()
                                .frame(width: 52, alignment: .trailing)
                        }
                    }
                    .accessibilityElement(children: .combine)
                }
            }
            .card()
        }
    }

    @ViewBuilder private var zones: some View {
        let minutes = workout.zoneMinutes(maxHeartRate: companion.maxHeartRate)
        let total = minutes.reduce(0, +)
        if total > 1 {
            VStack(alignment: .leading, spacing: 12) {
                Text("Heart Rate Zones").font(.headline)
                ForEach(Array(minutes.enumerated()).reversed(), id: \.offset) { zone, value in
                    VStack(alignment: .leading, spacing: 4) {
                        HStack {
                            Text("\(zone + 1)  \(HeartZone.names[zone])").font(.subheadline.weight(.medium))
                            Text(HeartZone.range(zone, max: companion.maxHeartRate))
                                .font(.caption).foregroundStyle(.secondary)
                            Spacer()
                            Text(Int(value * 60).clock).font(.subheadline).monospacedDigit()
                        }
                        GeometryReader { space in
                            ZStack(alignment: .leading) {
                                Capsule().fill(Color(.tertiarySystemFill))
                                Capsule().fill(HeartZone.colors[zone].gradient)
                                    .frame(width: value > 0 ? max(space.size.width * value / total, 8) : 0)
                            }
                        }
                        .frame(height: 8)
                    }
                    .accessibilityElement(children: .combine)
                }
            }
            .card()
        }
    }
}

// MARK: - The map

enum RouteColoring: CaseIterable, Identifiable {
    case plain, pace, heartRate
    var id: Self { self }

    func title(_ sport: Sport) -> String {
        switch self {
        case .plain: "Route"
        case .pace: sport.showsSpeed ? "Speed" : "Pace"
        case .heartRate: "Heart Rate"
        }
    }
}

/// One hue, from light for slow to dark for fast.
private let paceColors: [Color] = [
    Color(red: 1.00, green: 0.80, blue: 0.60), Color(red: 1.00, green: 0.63, blue: 0.33),
    Color(red: 0.96, green: 0.45, blue: 0.12), Color(red: 0.77, green: 0.29, blue: 0.04),
    Color(red: 0.50, green: 0.16, blue: 0.00)
]

private struct PaceLegend: View {
    let sport: Sport

    var body: some View {
        HStack(spacing: 8) {
            Text("Slower")
            HStack(spacing: 2) {
                ForEach(Array(paceColors.enumerated()), id: \.offset) { _, color in
                    RoundedRectangle(cornerRadius: 2).fill(color).frame(width: 26, height: 8)
                }
            }
            Text("Faster")
        }
        .font(.caption)
        .foregroundStyle(.secondary)
        .frame(maxWidth: .infinity)
    }
}

struct RouteMapView: View {
    let workout: Workout
    let coloring: RouteColoring
    /// The point touched in a graph.
    let touched: Int?
    let maxHeartRate: Int

    /// Neighbours with the same color in one line: a map slows down with thousands of them.
    private struct Piece: Identifiable {
        var id: Int
        var color: Color
        var coordinates: [CLLocationCoordinate2D]
    }

    var body: some View {
        let coordinates = workout.points.compactMap(\.coordinate)
        Map(initialPosition: RouteMap.region(coordinates).map { .region($0) } ?? .automatic) {
            ForEach(Array(workout.route.enumerated()), id: \.offset) { _, line in
                MapPolyline(coordinates: line.compactMap(\.coordinate))
                    .stroke(.white, style: StrokeStyle(lineWidth: 8, lineCap: .round, lineJoin: .round))
            }
            ForEach(pieces) { piece in
                MapPolyline(coordinates: piece.coordinates)
                    .stroke(piece.color, style: StrokeStyle(lineWidth: 5, lineCap: .round, lineJoin: .round))
            }
            if let first = coordinates.first, let last = coordinates.last {
                Annotation("Start", coordinate: first) { dot(.green) }.annotationTitles(.hidden)
                Annotation("Finish", coordinate: last) { dot(.red) }.annotationTitles(.hidden)
            }
            if let touched, let coordinate = place(touched) {
                Annotation("", coordinate: coordinate) {
                    Circle().fill(.blue).frame(width: 18, height: 18).overlay(Circle().stroke(.white, lineWidth: 3)).shadow(radius: 3)
                }
            }
        }
        .mapStyle(.standard(elevation: .realistic, emphasis: .muted))
        .mapControls {
            MapCompass()
            MapScaleView()
        }
    }

    private func dot(_ color: Color) -> some View {
        Circle().fill(color).frame(width: 13, height: 13).overlay(Circle().stroke(.white, lineWidth: 2.5))
    }

    private func place(_ index: Int) -> CLLocationCoordinate2D? {
        workout.points[...index].last { $0.latitude != nil }?.coordinate
    }

    private var pieces: [Piece] {
        let colors = colors
        var pieces: [Piece] = []
        var previous: CLLocationCoordinate2D?
        for (index, point) in workout.points.enumerated() {
            guard let coordinate = point.coordinate else { continue }
            let color = colors[index]
            if let from = previous, !point.isAfterPause {
                if let last = pieces.last, last.color == color, last.coordinates.last?.latitude == from.latitude,
                   last.coordinates.last?.longitude == from.longitude {
                    pieces[pieces.count - 1].coordinates.append(coordinate)
                } else {
                    pieces.append(Piece(id: index, color: color, coordinates: [from, coordinate]))
                }
            }
            previous = coordinate
        }
        return pieces
    }

    /// A color for every point.
    private var colors: [Color] {
        let plain = [Color](repeating: Color(RouteMap.lineColor), count: workout.points.count)
        switch coloring {
        case .plain: return plain
        case .heartRate:
            return workout.points.map {
                $0.heartRate > 0 ? HeartZone.colors[HeartZone.index(of: $0.heartRate, max: maxHeartRate)] : .gray
            }
        case .pace:
            let speeds = workout.speeds()
            let sorted = speeds.map(\.value).sorted()
            guard sorted.count > 5 else { return plain }
            // As many points in each color, so one sprint doesn't make all the rest look slow
            let limits = (1..<paceColors.count).map { sorted[sorted.count * $0 / paceColors.count] }
            var colors = [Color](repeating: paceColors[0], count: workout.points.count)
            for speed in speeds {
                colors[speed.index] = paceColors[limits.lastIndex { speed.value >= $0 }.map { $0 + 1 } ?? 0]
            }
            return colors
        }
    }
}

// MARK: - The graphs

/// A value along the way. Touch it to read the value there.
private struct TraceCard: View {
    let title: String
    let color: Color
    let workout: Workout
    let samples: [Workout.Sample]
    /// Along the distance, or the time for a workout in one place.
    let isDistance: Bool
    var startsAtZero = false
    /// Keeps a flat route looking flat.
    var smallestSpan = 1.0
    var isFilled = false
    @Binding var touched: Int?
    let text: (Double) -> String
    private let units = DistanceUnits.current

    var body: some View {
        let shown = thinned
        let current = touched.flatMap { index in samples.min { abs($0.index - index) < abs($1.index - index) } }
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline) {
                Text(title).font(.headline)
                Spacer()
                if let current {
                    Text(text(current.value)).font(.subheadline.weight(.semibold)).monospacedDigit()
                    Text(position(current)).font(.subheadline).foregroundStyle(.secondary).monospacedDigit()
                }
            }
            Chart {
                ForEach(shown) { sample in
                    if isFilled {
                        AreaMark(
                            x: .value("Position", x(sample)), yStart: .value(title, range.lowerBound),
                            yEnd: .value(title, sample.value)
                        )
                        .foregroundStyle(color.opacity(0.2))
                    }
                    LineMark(x: .value("Position", x(sample)), y: .value(title, sample.value))
                        .foregroundStyle(color)
                        .lineStyle(StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
                }
                if let current {
                    RuleMark(x: .value("Position", x(current))).foregroundStyle(Color.secondary.opacity(0.5))
                    PointMark(x: .value("Position", x(current)), y: .value(title, current.value))
                        .foregroundStyle(color).symbolSize(70)
                }
            }
            .chartYScale(domain: range)
            .chartXScale(domain: 0...max(x(samples[samples.count - 1]), 0.01))
            .chartXSelection(value: selection)
            .chartYAxis {
                AxisMarks(values: .automatic(desiredCount: 3)) { value in
                    AxisGridLine()
                    AxisValueLabel {
                        if let number = value.as(Double.self) { Text(shortened(text(number))) }
                    }
                }
            }
            .chartXAxis {
                AxisMarks(values: .automatic(desiredCount: 5)) { value in
                    AxisGridLine()
                    AxisValueLabel {
                        if let number = value.as(Double.self) {
                            Text(isDistance ? number.formatted() : "\(number.formatted()) min")
                        }
                    }
                }
            }
            .frame(height: 130)
            if isDistance { Text(units.name).font(.caption2).foregroundStyle(.secondary) }
        }
        .card()
    }

    private func x(_ sample: Workout.Sample) -> Double {
        isDistance ? sample.distance / units.metres : Double(workout.points[sample.index].time) / 60
    }

    private func position(_ sample: Workout.Sample) -> String {
        isDistance ? "\(units.distance(sample.distance)) \(units.name)" : workout.points[sample.index].time.clock
    }

    /// "5:32 /km" to "5:32": the unit is already in the number above.
    private func shortened(_ text: String) -> String { text.split(separator: " ").first.map(String.init) ?? text }

    private var range: ClosedRange<Double> {
        // Standing at a crossing would squeeze everything else together
        let values = samples.map(\.value).sorted()
        let low = startsAtZero ? 0 : values[values.count / 50], high = values[values.count - 1]
        let space = max((high - low) * 0.08, (smallestSpan - (high - low)) / 2, 0.01)
        return (startsAtZero ? 0 : low - space)...(high + space)
    }

    /// No more than a screen can show.
    private var thinned: [Workout.Sample] {
        let step = max(samples.count / 240, 1)
        let limits = range
        return samples.enumerated().filter { $0.offset % step == 0 }.map {
            var sample = $0.element
            sample.value = min(max(sample.value, limits.lowerBound), limits.upperBound)
            return sample
        }
    }

    private var selection: Binding<Double?> {
        Binding(get: { nil }, set: { position in
            touched = position.flatMap { position in
                samples.min { abs(x($0) - position) < abs(x($1) - position) }?.index
            }
        })
    }
}

// MARK: - Sharing

/// Made ahead, so the share sheet opens at once.
@MainActor
struct ShareFiles {
    var picture: Image?
    var gpx: URL?

    init(_ workout: Workout, name: String) async {
        let map = await RouteMap.picture(of: workout, size: CGSize(width: 360, height: 300), scale: 3, dark: false)
        let renderer = ImageRenderer(content: SharePicture(workout: workout, name: name, map: map))
        renderer.scale = 3
        picture = renderer.uiImage.map { Image(uiImage: $0) }
        guard workout.hasRoute else { return }
        let safe = name.components(separatedBy: CharacterSet(charactersIn: "/:\\")).joined(separator: "-")
        let file = FileManager.default.temporaryDirectory.appending(path: "\(safe).gpx")
        if (try? Data(workout.gpx(name: name).utf8).write(to: file)) != nil { gpx = file }
    }
}

private struct SharePicture: View {
    let workout: Workout, name: String, map: UIImage?
    private let units = DistanceUnits.current

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if let map { Image(uiImage: map).resizable().scaledToFill().frame(width: 360, height: 300).clipped() }
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    Image(systemName: workout.sport.symbol).foregroundStyle(workout.sport.color)
                    Text(name).font(.headline)
                    Spacer()
                    Text(workout.startDate.formatted(date: .abbreviated, time: .omitted))
                        .font(.subheadline).foregroundStyle(.secondary)
                }
                HStack(spacing: 26) {
                    if workout.distance > 50 {
                        Stat("Distance", units.distance(workout.distance), units.name)
                        Stat(
                            workout.sport.showsSpeed ? "Speed" : "Pace",
                            units.rate(workout.speed, workout.sport), units.rateUnit(workout.sport)
                        )
                    }
                    Stat("Time", workout.active.clock)
                }
            }
            .padding(18)
        }
        .frame(width: 360)
        .background(.white)
        .environment(\.colorScheme, .light)
    }
}
