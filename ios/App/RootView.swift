import SwiftUI

struct RootView: View {
    @EnvironmentObject private var companion: Companion
    @EnvironmentObject private var link: WatchLink
    @AppStorage(WelcomeView.seenKey) private var welcomeSeen = false
    @State private var showsWelcome = false

    var body: some View {
        TabView {
            HomeView()
                .tabItem { Label("Summary", systemImage: "heart.text.square.fill") }
            WorkoutsView()
                .tabItem { Label("Workouts", systemImage: "figure.run") }
            ControlsView()
                .tabItem { Label("Watch", systemImage: "applewatch") }
        }
        .fullScreenCover(isPresented: $companion.showsCamera) {
            RemoteCameraView(camera: companion.camera) { companion.showsCamera = false }
        }
        .overlay(alignment: .top) { FindingBanner(finder: companion.finder) }
        .sheet(isPresented: $showsWelcome, onDismiss: { welcomeSeen = true }) {
            WelcomeView { showsWelcome = false }
        }
        .onAppear { showsWelcome = WelcomeView.isDue(seen: welcomeSeen, hasWatch: link.watch != nil) }
        .onChange(of: link.watch != nil, initial: true) { _, hasWatch in
            // Set up, so the note isn't needed again, not even if the watch is forgotten later
            if hasWatch { welcomeSeen = true }
        }
    }
}

/// On top of everything while the iPhone rings for the watch.
private struct FindingBanner: View {
    @ObservedObject var finder: PhoneFinder

    var body: some View {
        if finder.isRinging {
            HStack(spacing: 12) {
                Image(systemName: "iphone.radiowaves.left.and.right").font(.title2)
                Text("Found Your iPhone?").font(.headline)
                Spacer()
                Button("Stop") { finder.stop() }.buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
            }
            .padding(14)
            .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
            .padding(.horizontal)
            .shadow(color: .black.opacity(0.15), radius: 12, y: 4)
        }
    }
}

/// What the iPhone does for the watch, and the other way round.
struct ControlsView: View {
    @EnvironmentObject private var companion: Companion
    @EnvironmentObject private var link: WatchLink
    @State private var alertsAllowed = true

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Button {
                        companion.findWatch(!companion.isWatchRinging)
                    } label: {
                        IconLabel(
                            companion.isWatchRinging ? "Stop Sound" : "Find My Watch",
                            symbol: "applewatch.radiowaves.left.and.right", color: .green
                        )
                    }
                    Toggle(isOn: doNotDisturb) {
                        IconLabel("Do Not Disturb on Watch", symbol: "moon.fill", color: .indigo)
                    }
                    .disabled(!companion.canSetDoNotDisturb)
                    Button { companion.showsCamera = true } label: {
                        IconLabel("Camera for Watch", symbol: "camera.fill", color: .gray)
                    }
                    // Only with Galaxios Health on the watch, which isn't in the public release
                    if companion.hasHealthApp || !companion.readings.history.isEmpty {
                        NavigationLink { MeasureView(readings: companion.readings) } label: {
                            IconLabel("Measure on Watch", symbol: "heart.text.square.fill", color: .pink)
                        }
                    }
                    NavigationLink { WatchDisplayView() } label: {
                        IconLabel("Display & Sound", symbol: "sun.max.fill", color: .blue)
                    }
                    NavigationLink { WatchAlarmsView() } label: {
                        IconLabel("Alarms on Watch", symbol: "alarm.fill", color: .orange)
                    }
                    NavigationLink { WatchAppsView(apps: companion.watchApps) } label: {
                        IconLabel("Apps on Watch", symbol: "square.grid.2x2.fill", color: .gray)
                    }
                    NavigationLink { MusicToWatchView(music: companion.music) } label: {
                        IconLabel("Music to Watch", symbol: "music.note", color: .red)
                    }
                } footer: { Text(controlsNote) }
                .disabled(!link.canTalk)

                Section {
                    NavigationLink { WatchPlaceView(place: link.place) } label: {
                        LabeledContent {
                            if link.place.isLeftBehind { Text("Left Behind").foregroundStyle(.orange) }
                        } label: {
                            IconLabel("Where You Left It", symbol: "mappin.and.ellipse", color: .orange)
                        }
                    }
                }

                Section {
                    WeatherRow(weather: companion.weather)
                    AgendaRow(agenda: companion.agenda)
                } header: {
                    Text("Show on Watch")
                } footer: {
                    Text("Weather sends your approximate location to Open-Meteo.com. Calendar and Reminders only go to your watch.")
                }

                Section {
                    NavigationLink { ShortcutsEditor(shortcuts: companion.shortcuts) } label: {
                        IconLabel("Shortcuts on Watch", symbol: "bolt.fill", color: .purple)
                    }
                } footer: {
                    Text("Run your shortcuts from the watch.")
                }

                FaithSection(faith: companion.faith)

                Section {
                    Stepper(value: $companion.stepGoal, in: 1000...50_000, step: 500) {
                        LabeledContent("Daily Steps", value: companion.stepGoal.formatted())
                    }
                    ActivityGoalSteppers()
                } header: {
                    Text("Goals")
                } footer: {
                    Text("Also for the rings on the watch.")
                }

                Section {
                    Toggle(isOn: $companion.batteryAlerts) {
                        IconLabel("Watch Battery", symbol: "battery.25percent", color: .green)
                    }
                    Toggle(isOn: $companion.goalAlerts) {
                        IconLabel("Step Goal", symbol: "figure.walk", color: .pink)
                    }
                    if !alertsAllowed {
                        Button("Allow Notifications") {
                            Task {
                                if await !Alerts.ask(), let url = URL(string: UIApplication.openNotificationSettingsURLString) {
                                    await UIApplication.shared.open(url)
                                }
                                alertsAllowed = await Alerts.areAllowed()
                            }
                        }
                    }
                } header: {
                    Text("Alerts")
                } footer: {
                    Text(alertsAllowed
                        ? "When the watch's battery is low or full, and when you reach your goal."
                        : "Notifications are off for Galaxios. Find iPhone and the camera need them too.")
                }

                Section {
                    Stepper(value: $companion.maxHeartRate, in: 140...220) {
                        LabeledContent("Maximum Heart Rate", value: "\(companion.maxHeartRate) BPM")
                    }
                } header: {
                    Text("Heart Rate Zones")
                } footer: {
                    Text("A common estimate is 220 minus your age.")
                }

                Section {
                    NavigationLink { WatchDetailsView() } label: {
                        IconLabel("About \(link.watch?.name ?? "Your Watch")", symbol: "info", color: .blue)
                    }
                    ExportRow()
                } footer: {
                    Text("Workouts as GPX files, and the last 30 days of health data as a table.")
                }
            }
            .navigationTitle("Watch")
            .task { alertsAllowed = await Alerts.areAllowed() }
        }
    }

    private var doNotDisturb: Binding<Bool> {
        Binding(get: { companion.watchDoNotDisturb ?? false }, set: { companion.setDoNotDisturb($0) })
    }

    private var controlsNote: String {
        if link.link != .connected { return "Your watch isn't connected right now." }
        if !link.canTalk { return "Update Galaxios on your watch to use these." }
        if !companion.canSetDoNotDisturb {
            return "For Do Not Disturb, run install-watch.ps1 again, or allow Galaxios under Do Not Disturb access on the watch."
        }
        return "To silence the watch with your iPhone, add the Galaxy Watch filter to a Focus in Settings."
    }
}

/// A row with a symbol on a colored square, as in Settings.
struct IconLabel: View {
    let title: String, symbol: String, color: Color

    init(_ title: String, symbol: String, color: Color) {
        (self.title, self.symbol, self.color) = (title, symbol, color)
    }

    var body: some View {
        Label {
            Text(title).foregroundStyle(Color.primary)
        } icon: {
            Image(systemName: symbol)
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(.white)
                .frame(width: 29, height: 29)
                .background(color.gradient, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
        }
    }
}

private struct WeatherRow: View {
    @EnvironmentObject private var companion: Companion
    @ObservedObject var weather: WeatherService

    var body: some View {
        Toggle(isOn: Binding(get: { weather.isOn }, set: { companion.setWeather($0) })) {
            IconLabel("Weather", symbol: "cloud.sun.fill", color: .blue)
            if let note { Text(note).font(.footnote).foregroundStyle(.secondary) }
        }
    }

    private var note: String? {
        switch weather.problem {
        case .notAllowed: "Allow location for Galaxios in Settings."
        case .noLocation: "Your location isn't known yet."
        case .noConnection: "The forecast couldn't be loaded."
        case nil: nil
        }
    }
}

private struct AgendaRow: View {
    @EnvironmentObject private var companion: Companion
    @ObservedObject var agenda: AgendaService

    var body: some View {
        Toggle(isOn: Binding(get: { agenda.isOn }, set: { on in Task { await companion.setAgenda(on) } })) {
            IconLabel("Calendar and Reminders", symbol: "calendar", color: .red)
            if agenda.isDenied {
                Text("Allow calendars for Galaxios in Settings.").font(.footnote).foregroundStyle(.secondary)
            }
        }
    }
}

/// Off unless someone turns it on: not everyone wants it.
private struct FaithSection: View {
    @ObservedObject var faith: FaithService

    var body: some View {
        Section {
            Toggle(isOn: Binding(get: { faith.settings.verseOn }, set: { faith.setVerse($0) })) {
                IconLabel("Verse of the Day", symbol: "book.closed.fill", color: .teal)
            }
            Toggle(isOn: Binding(get: { faith.settings.prayersOn }, set: { faith.setPrayers($0) })) {
                IconLabel("Prayer Times", symbol: "moon.stars.fill", color: .indigo)
                if faith.locationDenied {
                    Text("Allow location for Galaxios in Settings.").font(.footnote).foregroundStyle(.secondary)
                }
            }
            if faith.settings.prayersOn {
                Picker("Method", selection: Binding(get: { faith.settings.method }, set: { faith.setMethod($0) })) {
                    ForEach(PrayerMethod.allCases) { Text($0.name).tag($0) }
                }
                Toggle("Later Asr (Hanafi)", isOn: Binding(get: { faith.settings.laterAsr }, set: { faith.setLaterAsr($0) }))
                if let day = PrayerDay(on: .now, settings: faith.settings) {
                    ForEach(day.times, id: \.self) { time in
                        LabeledContent(time.name.title, value: time.date.formatted(date: .omitted, time: .shortened))
                    }
                } else {
                    Text("Finding where you are…").foregroundStyle(.secondary)
                }
            }
        } header: {
            Text("Islamic")
        } footer: {
            Text(footer)
        }
    }

    private var footer: String {
        var text = "Off unless you turn them on. The verse, in Arabic and English, shows on your watch and in the Verse widget; it comes from AlQuran Cloud. "
        text += "Prayer times are worked out on this iPhone, for the Prayer Times widget"
        if !faith.settings.place.isEmpty { text += ", in \(faith.settings.place)" }
        return text + "."
    }
}

/// Which shortcuts the watch shows. iOS has no list of them for apps, so they're typed by name.
private struct ShortcutsEditor: View {
    @ObservedObject var shortcuts: ShortcutRunner
    @State private var name = ""

    var body: some View {
        List {
            Section {
                ForEach(shortcuts.names, id: \.self) { name in
                    Label(name, systemImage: "bolt.fill")
                }
                .onDelete { shortcuts.names.remove(atOffsets: $0) }
                .onMove { shortcuts.names.move(fromOffsets: $0, toOffset: $1) }
                HStack {
                    TextField("Shortcut Name", text: $name)
                        .submitLabel(.done)
                        .onSubmit(add)
                    Button("Add", action: add).disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            } footer: {
                Text("Type each name exactly as it is in the Shortcuts app. A shortcut runs straight away while Galaxios is open; otherwise the iPhone shows a notification, and tapping it runs the shortcut.")
            }
        }
        .navigationTitle("Shortcuts on Watch")
        .toolbar { EditButton() }
    }

    private func add() {
        shortcuts.add(name)
        name = ""
    }
}
