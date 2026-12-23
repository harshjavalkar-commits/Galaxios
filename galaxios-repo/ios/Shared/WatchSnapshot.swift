import Foundation

/// The watch as last heard from. The app writes it, the widget reads it.
struct WatchSnapshot: Codable, Equatable {
    static let widgetKind = "WatchBattery"

    var name = "Galaxy Watch"
    /// Percent; nil when the watch doesn't know.
    var battery: Int?
    var isCharging = false
    /// Nil when the watch can't tell.
    var isOnWrist: Bool?
    var isBatterySaverOn = false
    var isRecording = false
    var updatedAt = Date.distantPast

    static let example = WatchSnapshot(battery: 82, isOnWrist: true, isRecording: true, updatedAt: .now)

    private static var file: URL {
        (Signing.groupContainer ?? .applicationSupportDirectory).appending(path: "watch.json")
    }

    static func load() -> WatchSnapshot? {
        guard let data = try? Data(contentsOf: file) else { return nil }
        return try? JSONDecoder().decode(WatchSnapshot.self, from: data)
    }

    func save() {
        let folder = Self.file.deletingLastPathComponent()
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? JSONEncoder().encode(self).write(to: Self.file, options: .atomic)
    }
}
