import SwiftUI
import PhotosUI
import UniformTypeIdentifiers

struct HomeView: View {
    @EnvironmentObject private var link: WatchLink
    @EnvironmentObject private var companion: Companion

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    WatchCard()
                    if link.link == .bluetoothOff || link.link == .notAllowed || link.watch == nil {
                        ConnectCard()
                    }
                    Text("Today")
                        .font(.title2.bold())
                        .padding(.top, 8)
                    ActivityCard(library: companion.library)
                    LazyVGrid(columns: [GridItem(.flexible(), spacing: 12), GridItem(.flexible())], spacing: 12) {
                        NavigationLink(value: Metric.heartRate) { MetricCard(metric: .heartRate) }
                        NavigationLink(value: Metric.heartRate) { RestingCard() }
                        NavigationLink(value: Metric.sleep) { MetricCard(metric: .sleep) }
                        NavigationLink(value: Metric.energy) { MetricCard(metric: .energy) }
                        ReadingCards(readings: companion.readings)
                    }
                    .buttonStyle(.plain)
                    HealthCard(health: link.health)
                    // For a Pixel Watch or another with its data at Google. Galaxy Watches have none there
                    if link.details?.isSamsung == false || GoogleHealthSync.shared.isSignedIn {
                        GoogleHealthCard(google: .shared)
                    }
                    ShareCard()
                }
                .padding(.horizontal)
                .padding(.bottom, 24)
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle("Summary")
            .navigationDestination(for: Metric.self) { MetricView(metric: $0) }
            .refreshable {
                link.refresh()
                await link.findPhoneWalks()
            }
        }
    }
}

extension View {
    /// The rounded card used throughout.
    func card() -> some View {
        padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                Color(.secondarySystemGroupedBackground),
                in: RoundedRectangle(cornerRadius: 20, style: .continuous)
            )
    }
}

/// The watch at a glance: battery ring, name and what it's doing. Opens its details.
private struct WatchCard: View {
    @EnvironmentObject private var link: WatchLink

    var body: some View {
        NavigationLink { WatchDetailsView() } label: {
            HStack(spacing: 18) {
                BatteryRing(battery: link.watch?.battery, isCharging: link.watch?.isCharging ?? false)
                    .frame(width: 84, height: 84)
                VStack(alignment: .leading, spacing: 3) {
                    Text(link.watch?.name ?? "Galaxy Watch")
                        .font(.headline)
                    Text(link.watch?.battery.map { "\($0)%" } ?? "--")
                        .font(.system(.largeTitle, design: .rounded, weight: .semibold))
                        .contentTransition(.numericText())
                    Text(caption)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.tertiary)
            }
            .card()
        }
        .buttonStyle(.plain)
    }

    private var caption: String {
        guard let watch = link.watch else { return link.link.text }
        guard link.link == .connected else {
            return "Last seen \(watch.updatedAt.formatted(.relative(presentation: .named)))"
        }
        if link.isSyncing { return "Updating…" }
        if watch.isCharging { return "Charging" }
        switch watch.isOnWrist {
        case true?: return "On your wrist"
        case false?: return "Not being worn"
        case nil: return "Connected"
        }
    }
}

extension WatchLink.Link {
    var text: String {
        switch self {
        case .bluetoothOff: "Bluetooth is off"
        case .notAllowed: "Bluetooth isn't allowed"
        case .searching: "Looking for your watch…"
        case .connecting: "Connecting…"
        case .connected: "Connected"
        }
    }
}

/// What to do when there's no watch to show.
private struct ConnectCard: View {
    @EnvironmentObject private var link: WatchLink

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).font(.headline)
            Text(message).font(.subheadline).foregroundStyle(.secondary)
            if link.link == .notAllowed, let settings = URL(string: UIApplication.openSettingsURLString) {
                Link("Open Settings", destination: settings)
                    .font(.headline)
                    .padding(.top, 4)
            }
        }
        .card()
    }

    private var title: String {
        switch link.link {
        case .bluetoothOff: "Turn On Bluetooth"
        case .notAllowed: "Allow Bluetooth"
        default: "Connect Your Watch"
        }
    }

    private var message: String {
        switch link.link {
        case .bluetoothOff: "Galaxios uses Bluetooth to reach your watch."
        case .notAllowed: "Galaxios needs Bluetooth to read your watch's battery and health data."
        default: "Open Galaxios on your watch and pair it with this iPhone. It then shows up here by itself."
        }
    }
}

/// Today's movement: the three rings, then what they come from.
private struct ActivityCard: View {
    @EnvironmentObject private var link: WatchLink
    @EnvironmentObject private var companion: Companion
    @ObservedObject var library: WorkoutLibrary

    var body: some View {
        let today = DailyActivity.days(
            1, archive: link.archive, workouts: library.workouts, profile: companion.bodyProfile
        )[0].activity
        let goals = companion.activityGoals
        VStack(spacing: 14) {
            NavigationLink { ActivityView(library: library) } label: {
                HStack(spacing: 20) {
                    ActivityRings(today, goals: goals, lineWidth: 14)
                        .frame(width: 124, height: 124)
                    VStack(alignment: .leading, spacing: 8) {
                        ring("Move", today.move.map { Int($0.rounded()).formatted() } ?? "--", goals.move, "KCAL", .move)
                        ring("Exercise", today.exercise.formatted(), goals.exercise, "MIN", .exercise)
                        ring("Stand", today.stand.formatted(), goals.stand, "HR", .stand)
                    }
                    Spacer(minLength: 0)
                    Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).foregroundStyle(.tertiary)
                }
                .contentShape(Rectangle())
            }
            Divider()
            HStack(spacing: 0) {
                total(.steps)
                total(.distance)
                total(.floors)
            }
        }
        .buttonStyle(.plain)
        .card()
    }

    private func ring(_ title: String, _ value: String, _ goal: Int, _ unit: String, _ color: Color) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(title).font(.subheadline)
            HStack(alignment: .firstTextBaseline, spacing: 1) {
                Text("\(value)/\(goal.formatted())").font(.system(.title3, design: .rounded, weight: .semibold))
                    .contentTransition(.numericText())
                Text(unit).font(.system(.footnote, design: .rounded, weight: .semibold))
            }
            .foregroundStyle(color)
            .lineLimit(1)
            .minimumScaleFactor(0.7)
        }
        .accessibilityElement(children: .combine)
    }

    private func total(_ metric: Metric) -> some View {
        NavigationLink(value: metric) {
            VStack(alignment: .leading, spacing: 1) {
                Text(metric == .floors ? "Flights" : metric.title).font(.caption).foregroundStyle(.secondary)
                HStack(alignment: .firstTextBaseline, spacing: 2) {
                    Text(link.archive.today(metric).map(metric.text) ?? "--")
                        .font(.system(.title3, design: .rounded, weight: .semibold))
                        .contentTransition(.numericText())
                    if metric == .distance {
                        Text(metric.unit).font(.footnote.weight(.medium)).foregroundStyle(.secondary)
                    }
                }
                .lineLimit(1)
                .minimumScaleFactor(0.7)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
        }
        .accessibilityElement(children: .combine)
    }
}

/// What Samsung's sensors measured last. Only with Galaxios Health on the watch.
private struct ReadingCards: View {
    @EnvironmentObject private var companion: Companion
    @ObservedObject var readings: WatchReadings

    var body: some View {
        if companion.hasHealthApp || readings.latest[.ecg] != nil {
            NavigationLink { EcgView(readings: readings) } label: { card(.ecg, "BPM") }
        }
        if companion.hasHealthApp || readings.latest[.oxygen] != nil {
            NavigationLink { ReadingHistoryView(kind: .oxygen, readings: readings) } label: { card(.oxygen, "%") }
        }
    }

    private func card(_ kind: WatchReading.Kind, _ unit: String) -> some View {
        let latest = readings.latest[kind]
        return ValueCard(
            title: kind.title, symbol: kind.symbol, color: kind.color,
            value: latest?.number.map { Int($0.rounded()).formatted() }, unit: unit,
            caption: latest?.date.formatted(.relative(presentation: .named)) ?? "Not measured yet"
        )
    }
}

private struct MetricCard: View {
    @EnvironmentObject private var link: WatchLink
    let metric: Metric

    var body: some View {
        let value = link.archive.today(metric)
        ValueCard(
            title: metric.title, symbol: metric.symbol, color: metric.color,
            value: value.map(metric.text), unit: metric.unit, caption: caption
        )
    }

    private var caption: String {
        guard let latest = link.archive.latest(metric) else { return "No data yet" }
        return switch metric {
        case .heartRate: latest.startDate.formatted(.relative(presentation: .named))
        case .sleep: "Last night"
        default: "Today"
        }
    }
}

private struct RestingCard: View {
    @EnvironmentObject private var link: WatchLink

    var body: some View {
        let rate = link.archive.restingHeartRate(days: 7)
        ValueCard(
            title: "Resting Rate", symbol: "heart", color: .pink, value: rate.map(Metric.heartRate.text),
            unit: "BPM", caption: rate == nil ? "Needs a day of data" : "Estimate, 7 days"
        )
    }
}

private struct ValueCard: View {
    let title: String, symbol: String, color: Color
    let value: String?, unit: String, caption: String

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Label(title, systemImage: symbol)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(color)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            Spacer(minLength: 10)
            HStack(alignment: .firstTextBaseline, spacing: 3) {
                Text(value ?? "--")
                    .font(.system(.title, design: .rounded, weight: .semibold))
                    .contentTransition(.numericText())
                Text(unit)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.secondary)
            }
            .lineLimit(1)
            .minimumScaleFactor(0.7)
            Text(caption)
                .font(.caption)
                .foregroundStyle(.secondary)
                .lineLimit(1)
        }
        .frame(minHeight: 92)
        .card()
        .accessibilityElement(children: .combine)
    }
}

/// Turns on saving to Apple Health, or says why it can't.
private struct HealthCard: View {
    @EnvironmentObject private var link: WatchLink
    @ObservedObject var health: HealthExporter

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: "heart.fill")
                .font(.title3)
                .foregroundStyle(.pink)
                .frame(width: 40, height: 40)
                .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            VStack(alignment: .leading, spacing: 2) {
                Text("Apple Health").font(.headline)
                Text(message).font(.subheadline).foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
            if health.state != .unavailable {
                Toggle("Apple Health", isOn: isOn).labelsHidden()
            }
        }
        .card()
        .padding(.top, 8)
    }

    private var isOn: Binding<Bool> {
        Binding(
            get: { health.state != .off },
            set: { on in
                if on {
                    Task { await link.turnOnHealth() }
                } else {
                    health.turnOff()
                }
            }
        )
    }

    private var message: String {
        switch health.state {
        case .off: "Save your watch's data to Health"
        case .on: "Saving steps, heart rate and sleep"
        case .unavailable: "This install of Galaxios can't use Health. Your data stays in this app."
        case .failed(let reason): reason
        }
    }
}

/// Sends the clipboard or a photo to the watch.
private struct ShareCard: View {
    @EnvironmentObject private var link: WatchLink
    @State private var photo: PhotosPickerItem?
    @State private var picksFile = false
    @State private var status: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Share with Watch").font(.headline)
            HStack(spacing: 10) {
                Button {
                    guard let text = UIPasteboard.general.string, !text.isEmpty else {
                        status = "The clipboard is empty."
                        return
                    }
                    report { try Sharing.send(text: text) } done: { "Copied to the watch's clipboard." }
                } label: {
                    Label("Clipboard", systemImage: "doc.on.clipboard").frame(maxWidth: .infinity)
                }
                PhotosPicker(selection: $photo, matching: .images) {
                    Label("Photo", systemImage: "photo").frame(maxWidth: .infinity)
                }
                Button {
                    picksFile = true
                } label: {
                    Label("File", systemImage: "doc").frame(maxWidth: .infinity)
                }
            }
            .buttonStyle(.bordered)
            .disabled(link.link != .connected)
            Text(status ?? "Text you copy on the watch comes to this iPhone's clipboard. Send a Wear OS app or watch face as a file, and the watch offers to install it.")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
        .card()
        .fileImporter(isPresented: $picksFile, allowedContentTypes: [.item]) { result in
            guard case .success(let url) = result else { return }
            let opened = url.startAccessingSecurityScopedResource()
            defer { if opened { url.stopAccessingSecurityScopedResource() } }
            guard let data = try? Data(contentsOf: url) else {
                status = "Couldn't open that file."
                return
            }
            let isApp = url.pathExtension.lowercased() == "apk"
            status = "Sending…"
            report { try Sharing.send(file: data, name: url.lastPathComponent, type: UTType(filenameExtension: url.pathExtension)) } done: {
                isApp ? "On its way. The watch asks before it installs it." : "On its way. It's in the watch's Downloads, Music or Gallery."
            }
        }
        .onChange(of: photo) { _, item in
            guard let item else { return }
            photo = nil
            status = "Sending…"
            Task {
                guard let data = try? await item.loadTransferable(type: Data.self) else {
                    status = "Couldn't open that photo."
                    return
                }
                report { try Sharing.send(file: data, name: "Photo.jpg", type: .image) } done: {
                    "On its way. It shows up in the watch's Gallery."
                }
            }
        }
    }

    private func report(_ send: () throws -> Void, done: () -> String) {
        do {
            try send()
            status = done()
        } catch let failure as Sharing.Failure {
            status = String(localized: failure.localizedStringResource)
        } catch {
            status = error.localizedDescription
        }
    }
}
