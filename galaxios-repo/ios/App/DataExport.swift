import SwiftUI

/// Everything the app has from the watch, in files other apps can read.
enum DataExport {
    struct Failed: Error {}

    /// A zip with a route for each workout, and tables of the workouts and health records.
    static func make(workouts: [(workout: Workout, name: String)], records: [HealthRecord]) throws -> URL {
        let files = FileManager.default
        let folder = files.temporaryDirectory.appending(path: "Galaxios Export")
        let zip = files.temporaryDirectory.appending(path: "Galaxios Export.zip")
        try? files.removeItem(at: folder)
        try? files.removeItem(at: zip)
        let routes = folder.appending(path: "Routes")
        try files.createDirectory(at: routes, withIntermediateDirectories: true)
        defer { try? files.removeItem(at: folder) }

        try Data(workoutTable(workouts).utf8).write(to: folder.appending(path: "Workouts.csv"))
        try Data(healthTable(records).utf8).write(to: folder.appending(path: "Health.csv"))
        for (workout, name) in workouts where workout.hasRoute {
            let day = workout.startDate.formatted(.iso8601.year().month().day())
            try Data(workout.gpx(name: name).utf8)
                .write(to: routes.appending(path: "\(day) \(workout.id).gpx"))
        }

        // The system zips a folder that is read "for uploading"
        var problem: NSError?
        var copied = false
        NSFileCoordinator().coordinate(readingItemAt: folder, options: .forUploading, error: &problem) { packed in
            copied = (try? files.copyItem(at: packed, to: zip)) != nil
        }
        guard problem == nil, copied else { throw Failed() }
        return zip
    }

    static func workoutTable(_ workouts: [(workout: Workout, name: String)]) -> String {
        let time = ISO8601DateFormatter()
        let rows = workouts.map { workout, name in
            [
                time.string(from: workout.startDate), quoted(workout.sport.title), quoted(name),
                "\(workout.active)", number(workout.distance), number(workout.ascent), number(workout.calories),
                workout.averageHeartRate.map(String.init) ?? ""
            ].joined(separator: ",")
        }
        return (["Start,Sport,Name,Seconds,Metres,Ascent (m),Calories (kcal),Average Heart Rate"] + rows)
            .joined(separator: "\n") + "\n"
    }

    static func healthTable(_ records: [HealthRecord]) -> String {
        let time = ISO8601DateFormatter()
        let rows = records.map { record in
            let kind: (name: String, unit: String) = switch record.type {
            case .steps: ("Steps", "count")
            case .distance: ("Distance", "m")
            case .floors: ("Flights Climbed", "count")
            case .heartRate: ("Heart Rate", "BPM")
            case .sleep: ("Sleep", "s")
            case .calories: ("Total Energy", "kcal")
            }
            let value = record.type == .sleep ? "\(record.duration)" : number(Double(record.value))
            return "\(kind.name),\(time.string(from: record.startDate)),\(time.string(from: record.endDate)),\(value),\(kind.unit)"
        }
        return (["Kind,Start,End,Value,Unit"] + rows).joined(separator: "\n") + "\n"
    }

    /// With a point in every region, as tables need it.
    private static func number(_ value: Double) -> String {
        String(format: "%.1f", locale: Locale(identifier: "en_US_POSIX"), value)
    }

    private static func quoted(_ text: String) -> String {
        "\"" + text.replacingOccurrences(of: "\"", with: "\"\"") + "\""
    }
}

/// The row that makes the export, then opens the share sheet.
struct ExportRow: View {
    @EnvironmentObject private var companion: Companion
    @State private var isWorking = false
    @State private var hasFailed = false
    @State private var file: ExportedFile?

    private struct ExportedFile: Identifiable {
        let url: URL
        var id: URL { url }
    }

    var body: some View {
        Button {
            Task { await export() }
        } label: {
            HStack {
                IconLabel("Export All Data", symbol: "square.and.arrow.up", color: .blue)
                Spacer()
                if isWorking { ProgressView() }
            }
        }
        .disabled(isWorking)
        .sheet(item: $file) { ShareSheet(file: $0.url).presentationDetents([.medium, .large]) }
        .alert("Couldn't Export", isPresented: $hasFailed) {} message: { Text("Check that your iPhone has free space.") }
    }

    private func export() async {
        isWorking = true
        defer { isWorking = false }
        let library = companion.library, records = companion.link.archive.records
        let workouts = library.workouts.map { (workout: $0, name: library.name(of: $0)) }
        let made = await Task.detached { try? DataExport.make(workouts: workouts, records: records) }.value
        if let made { file = ExportedFile(url: made) } else { hasFailed = true }
    }
}

private struct ShareSheet: UIViewControllerRepresentable {
    let file: URL

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [file], applicationActivities: nil)
    }

    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}
