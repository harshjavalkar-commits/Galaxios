import SwiftUI

/// The watch's display and sound settings, as the watch last sent them. A missing value is one
/// Galaxios may not change on this watch.
struct WatchDisplay: Equatable {
    var values: [String: Any] = [:]

    init(_ values: [String: Any] = [:]) { self.values = values }

    var isEmpty: Bool { values.isEmpty }
    func bool(_ key: String) -> Bool? { values[key] as? Bool }
    func int(_ key: String) -> Int? { (values[key] as? NSNumber)?.intValue }
    func string(_ key: String) -> String? { values[key] as? String }

    static func == (a: WatchDisplay, b: WatchDisplay) -> Bool {
        NSDictionary(dictionary: a.values).isEqual(to: b.values)
    }
}

/// Display and Sound on the watch, as Galaxy Wearable has them.
struct WatchDisplayView: View {
    @EnvironmentObject private var companion: Companion
    @EnvironmentObject private var link: WatchLink
    @State private var brightness: Double?

    private var display: WatchDisplay { companion.watchDisplay }
    private static let timeouts = [15, 30, 60, 120, 300, 600]

    var body: some View {
        List {
            if display.int("bright") != nil {
                Section {
                    if let auto = display.bool("auto") {
                        Toggle("Auto Brightness", isOn: bool("auto", auto))
                    }
                    if let level = display.int("bright") {
                        HStack {
                            Image(systemName: "sun.min").foregroundStyle(.secondary)
                            Slider(value: Binding(get: { brightness ?? Double(level) }, set: { brightness = $0 }),
                                   in: 1...255) { editing in
                                if !editing, let brightness {
                                    companion.setWatch("bright", Int(brightness))
                                    self.brightness = nil
                                }
                            }
                            Image(systemName: "sun.max").foregroundStyle(.secondary)
                        }
                        .accessibilityLabel("Brightness")
                    }
                } header: {
                    Text("Brightness")
                } footer: {
                    if display.bool("auto") == true { Text("Moving the slider turns Auto Brightness off.") }
                }
            }

            Section {
                if let aod = display.bool("aod") {
                    Toggle("Always On Display", isOn: bool("aod", aod))
                }
                if let raise = display.bool("raise") {
                    Toggle("Raise Wrist to Wake", isOn: bool("raise", raise))
                }
                if let tap = display.bool("tap") {
                    Toggle("Touch Screen to Wake", isOn: bool("tap", tap))
                }
                if let timeout = display.int("timeout") {
                    Picker("Screen Timeout", selection: Binding(
                        get: { Self.timeouts.contains(timeout) ? timeout : Self.timeouts.min { abs($0 - timeout) < abs($1 - timeout) }! },
                        set: { companion.setWatch("timeout", $0) }
                    )) {
                        ForEach(Self.timeouts, id: \.self) { Text(Self.label($0)).tag($0) }
                    }
                }
                if let touch = display.bool("touch") {
                    Toggle("Touch Sensitivity", isOn: bool("touch", touch))
                }
                if let noIcon = display.bool("noIcon") {
                    Toggle("Hide \u{201C}No Phone\u{201D} Icon", isOn: bool("noIcon", noIcon))
                }
            } header: {
                Text("Screen")
            } footer: {
                if display.bool("aod") == nil, display.int("bright") != nil || display.string("ring") != nil {
                    Text("To change Always On Display and wake from here, run install-watch.ps1 once more with the watch on Wi-Fi debugging.")
                } else {
                    Text((display.bool("touch") != nil ? "Touch Sensitivity makes the screen work with gloves. " : "")
                        + "The \u{201C}No Phone\u{201D} icon shows when the watch has no Android phone, even while the iPhone is connected.")
                }
            }

            if let ring = display.string("ring") {
                Section("Sound") {
                    Picker("Sound Mode", selection: Binding(get: { ring }, set: { companion.setWatch("ring", $0) })) {
                        Text("Sound").tag("sound")
                        Text("Vibrate").tag("vibrate")
                        Text("Mute").tag("mute")
                    }
                    .pickerStyle(.segmented)
                }
            }

            if display.isEmpty {
                ContentUnavailableView(
                    "Watch Not Connected", systemImage: "applewatch.slash",
                    description: Text("The watch's settings show up here when it's connected.")
                )
            }
        }
        .disabled(!link.canTalk)
        .navigationTitle("Display & Sound")
    }

    private func bool(_ key: String, _ value: Bool) -> Binding<Bool> {
        Binding(get: { value }, set: { companion.setWatch(key, $0) })
    }

    private static func label(_ seconds: Int) -> String {
        seconds < 60 ? "\(seconds) seconds" : seconds == 60 ? "1 minute" : "\(seconds / 60) minutes"
    }
}
