import AppIntents

struct SetWatchDoNotDisturbIntent: AppIntent {
    static let title: LocalizedStringResource = "Set Watch Do Not Disturb"
    static let description = IntentDescription("Turns Do Not Disturb on your Galaxy Watch on or off.")
    static var parameterSummary: some ParameterSummary { Summary("Turn Do Not Disturb on the watch \(\.$isOn)") }

    @Parameter(title: "On", default: true) var isOn: Bool

    @MainActor
    func perform() async throws -> some IntentResult {
        WatchActions.setDoNotDisturb?(isOn)
        return .result()
    }
}

/// Settings > Focus > a Focus > Add Filter: the watch goes quiet with the iPhone.
struct WatchFocusFilter: SetFocusFilterIntent {
    static let title: LocalizedStringResource = "Galaxy Watch"
    static let description = IntentDescription("Turns on Do Not Disturb on your watch during this Focus.")

    /// Off by default: iOS runs the filter with the defaults when the Focus ends.
    @Parameter(title: "Do Not Disturb on Watch", default: false) var isQuiet: Bool

    var displayRepresentation: DisplayRepresentation {
        DisplayRepresentation(title: "Do Not Disturb on Watch", subtitle: isQuiet ? "On" : "Off")
    }

    @MainActor
    func perform() async throws -> some IntentResult {
        WatchActions.setDoNotDisturb?(isQuiet)
        return .result()
    }
}

struct WatchBatteryIntent: AppIntent {
    static let title: LocalizedStringResource = "Get Watch Battery"
    static let description = IntentDescription("How much charge your Galaxy Watch has left, in percent.")

    @MainActor
    func perform() async throws -> some IntentResult & ReturnsValue<Int> & ProvidesDialog {
        guard let battery = WatchLink.shared.watch?.battery else { throw WatchNotNear() }
        return .result(value: battery, dialog: "Your watch has \(battery) percent left.")
    }
}

struct StepsIntent: AppIntent {
    static let title: LocalizedStringResource = "Get Today's Steps"
    static let description = IntentDescription("The steps your Galaxy Watch counted today.")

    @MainActor
    func perform() async throws -> some IntentResult & ReturnsValue<Int> & ProvidesDialog {
        let steps = Int(WatchLink.shared.archive.today(.steps) ?? 0)
        return .result(value: steps, dialog: "You've taken \(steps) steps today.")
    }
}

enum WatchMeasurement: String, AppEnum {
    case heart, oxygen, skin, hrv, body, ecg

    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Measurement"
    static let caseDisplayRepresentations: [WatchMeasurement: DisplayRepresentation] = [
        .heart: "Heart Rate", .oxygen: "Blood Oxygen", .skin: "Skin Temperature",
        .hrv: "Stress and HRV", .body: "Body Composition", .ecg: "ECG"
    ]
}

struct MeasureOnWatchIntent: AppIntent {
    static let title: LocalizedStringResource = "Measure on Watch"
    static let description = IntentDescription("Starts a measurement on your Galaxy Watch with Galaxios Health. The reading comes to Galaxios and Health.")
    static var parameterSummary: some ParameterSummary { Summary("Measure \(\.$kind) on the watch") }

    @Parameter(title: "Measurement", default: .heart) var kind: WatchMeasurement

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        guard WatchActions.measure?(kind.rawValue, 0) == true else { throw WatchNotNear() }
        return .result(dialog: "Look at your watch.")
    }
}

struct BreatheOnWatchIntent: AppIntent {
    static let title: LocalizedStringResource = "Breathe on Watch"
    static let description = IntentDescription("Starts a breathing session on your Galaxy Watch, saved to Health as Mindful Minutes.")
    static var parameterSummary: some ParameterSummary { Summary("Breathe for \(\.$minutes) minutes on the watch") }

    @Parameter(title: "Minutes", default: 1, inclusiveRange: (1, 10)) var minutes: Int

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        guard WatchActions.measure?("breathe", minutes) == true else { throw WatchNotNear() }
        return .result(dialog: "Look at your watch.")
    }
}

struct LatestReadingIntent: AppIntent {
    static let title: LocalizedStringResource = "Get Latest Watch Reading"
    static let description = IntentDescription("The last heart rate, blood oxygen or other measurement from your Galaxy Watch.")
    static var parameterSummary: some ParameterSummary { Summary("Latest \(\.$kind)") }

    @Parameter(title: "Measurement", default: .heart) var kind: WatchMeasurement

    @MainActor
    func perform() async throws -> some IntentResult & ReturnsValue<String> & ProvidesDialog {
        guard let item = ReadingsSnapshot.load()?.items.first(where: { $0.kind == kind.rawValue }) else {
            return .result(value: "", dialog: "There's no reading of that yet.")
        }
        let when = item.date.formatted(.relative(presentation: .named))
        return .result(value: item.headline, dialog: "\(item.headline), \(when).")
    }
}

struct SetWatchAlarmIntent: AppIntent {
    static let title: LocalizedStringResource = "Set Watch Alarm"
    static let description = IntentDescription("Adds an alarm to the Alarm app on your Galaxy Watch.")
    static var parameterSummary: some ParameterSummary { Summary("Set an alarm on the watch for \(\.$time)") }

    @Parameter(title: "Time") var time: Date
    @Parameter(title: "Label", default: "") var label: String

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        let parts = Calendar.current.dateComponents([.hour, .minute], from: time)
        guard WatchActions.setAlarm?(parts.hour ?? 7, parts.minute ?? 0, label) == true else { throw WatchNotNear() }
        return .result(dialog: "Alarm set on your watch for \(time.formatted(date: .omitted, time: .shortened)).")
    }
}

struct WatchShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: MeasureOnWatchIntent(),
            phrases: ["Measure my \(\.$kind) with \(.applicationName)", "Measure on my watch with \(.applicationName)"],
            shortTitle: "Measure on Watch", systemImageName: "heart.text.square"
        )
        AppShortcut(
            intent: BreatheOnWatchIntent(),
            phrases: ["Breathe with \(.applicationName)", "Start breathing on my watch with \(.applicationName)"],
            shortTitle: "Breathe", systemImageName: "wind"
        )
        AppShortcut(
            intent: LatestReadingIntent(),
            phrases: ["My latest \(\.$kind) in \(.applicationName)", "Last watch reading in \(.applicationName)"],
            shortTitle: "Latest Reading", systemImageName: "waveform.path.ecg"
        )
        AppShortcut(
            intent: FindWatchIntent(),
            phrases: ["Find my watch with \(.applicationName)", "Ring my watch with \(.applicationName)"],
            shortTitle: "Find My Watch", systemImageName: "applewatch.radiowaves.left.and.right"
        )
        AppShortcut(
            intent: WatchBatteryIntent(),
            phrases: ["Watch battery in \(.applicationName)", "How much battery does my watch have in \(.applicationName)"],
            shortTitle: "Watch Battery", systemImageName: "battery.75percent"
        )
        AppShortcut(
            intent: StepsIntent(),
            phrases: ["My steps in \(.applicationName)", "How many steps today in \(.applicationName)"],
            shortTitle: "Today's Steps", systemImageName: "figure.walk"
        )
    }
}

/// With Get Clipboard before it, this puts the iPhone's clipboard on the watch.
struct SendTextToWatchIntent: AppIntent {
    static let title: LocalizedStringResource = "Send Text to Watch"
    static let description = IntentDescription("Puts text on your Galaxy Watch's clipboard, ready to paste.")
    static var parameterSummary: some ParameterSummary { Summary("Send \(\.$text) to the watch") }

    @Parameter(title: "Text") var text: String

    @MainActor
    func perform() async throws -> some IntentResult {
        await Sharing.waitForWatch()
        try Sharing.send(text: text)
        return .result()
    }
}

/// Photos land in the watch's Gallery; other files in its Downloads.
struct SendFileToWatchIntent: AppIntent {
    static let title: LocalizedStringResource = "Send File to Watch"
    static let description = IntentDescription("Sends a photo or file to your Galaxy Watch over Bluetooth. Photos are made smaller first.")
    static var parameterSummary: some ParameterSummary { Summary("Send \(\.$file) to the watch") }

    @Parameter(title: "File") var file: IntentFile

    @MainActor
    func perform() async throws -> some IntentResult {
        await Sharing.waitForWatch()
        try Sharing.send(file: file.data, name: file.filename, type: file.type)
        return .result()
    }
}
