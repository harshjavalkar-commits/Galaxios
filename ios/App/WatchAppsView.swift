import SwiftUI

/// The watch's apps, as the watch sends them.
@MainActor
final class WatchApps: ObservableObject {
    struct Item: Identifiable, Equatable {
        let id: String
        let name: String
        let version: String?
        let bytes: Int64?
        let isSystem: Bool
    }

    @Published private(set) var apps: [Item] = []
    @Published private(set) var icons: [String: UIImage] = [:]
    @Published private(set) var total: Int64?
    @Published private(set) var free: Int64?
    @Published private(set) var isLoading = false

    func received(_ json: [String: Any]) {
        isLoading = false
        apps = (json["apps"] as? [[String: Any]] ?? []).compactMap { app in
            guard let id = app["p"] as? String, let name = app["n"] as? String else { return nil }
            return Item(
                id: id, name: name, version: app["v"] as? String, bytes: (app["b"] as? NSNumber)?.int64Value,
                isSystem: app["sys"] as? Bool ?? false
            )
        }
        .sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
        total = (json["total"] as? NSNumber)?.int64Value
        free = (json["free"] as? NSNumber)?.int64Value
    }

    func receivedIcons(_ json: [String: Any]) {
        for (name, value) in json["icons"] as? [String: String] ?? [:] {
            if let data = Data(base64Encoded: value), let image = UIImage(data: data) { icons[name] = image }
        }
    }

    func load(_ link: WatchLink) {
        isLoading = link.send(Message.json("apps?", ["icons": icons.isEmpty]))
    }
}

struct WatchAppsView: View {
    @EnvironmentObject private var companion: Companion
    @EnvironmentObject private var link: WatchLink
    @ObservedObject var apps: WatchApps
    @State private var showsSystem = false
    @State private var removing: WatchApps.Item?

    private var shown: [WatchApps.Item] { apps.apps.filter { showsSystem || !$0.isSystem } }

    var body: some View {
        List {
            if let total = apps.total, let free = apps.free, total > 0 {
                Section {
                    VStack(alignment: .leading, spacing: 6) {
                        ProgressView(value: Double(total - free), total: Double(total)).tint(.blue)
                        Text("\(bytes(total - free)) of \(bytes(total)) used")
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                } header: {
                    Text("Storage")
                }
            }
            Section {
                if apps.apps.isEmpty {
                    HStack {
                        Text(apps.isLoading ? "Asking the watch…" : link.canTalk ? "No apps yet" : "The watch isn't connected")
                            .foregroundStyle(.secondary)
                        if apps.isLoading { Spacer(); ProgressView() }
                    }
                }
                ForEach(shown) { app in
                    Menu {
                        Button("Open on Watch", systemImage: "arrow.up.forward.app") {
                            link.send(Message.json("openApp", ["p": app.id]))
                        }
                        if !app.isSystem {
                            Button("Uninstall…", systemImage: "trash", role: .destructive) { removing = app }
                        }
                    } label: {
                        row(app)
                    }
                    .tint(.primary)
                }
            } header: {
                Text("\(shown.count) Apps")
            } footer: {
                Text("Uninstalling asks on the watch first. Apps that came with the watch can't be removed.")
            }
            Section {
                Toggle("Show Apps That Came with the Watch", isOn: $showsSystem)
            }
        }
        .navigationTitle("Apps on Watch")
        .refreshable { apps.load(link) }
        .onAppear { apps.load(link) }
        .confirmationDialog(
            "Uninstall \(removing?.name ?? "")?", isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } }),
            titleVisibility: .visible
        ) {
            Button("Uninstall", role: .destructive) {
                if let app = removing { link.send(Message.json("uninstall", ["p": app.id])) }
                removing = nil
            }
        } message: {
            Text("The watch asks you to confirm.")
        }
    }

    private func row(_ app: WatchApps.Item) -> some View {
        HStack(spacing: 12) {
            Group {
                if let icon = apps.icons[app.id] {
                    Image(uiImage: icon).resizable()
                } else {
                    Circle().fill(.quaternary)
                }
            }
            .frame(width: 36, height: 36)
            VStack(alignment: .leading, spacing: 2) {
                Text(app.name).foregroundStyle(.primary)
                if let version = app.version {
                    Text(version).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                }
            }
            Spacer()
            if let size = app.bytes { Text(bytes(size)).font(.footnote).foregroundStyle(.secondary) }
        }
    }

    private func bytes(_ count: Int64) -> String { count.formatted(.byteCount(style: .file)) }
}

/// The watch's alarms: Samsung's Alarm app keeps the list to itself, so this shows the next one
/// and adds new ones there.
struct WatchAlarmsView: View {
    @EnvironmentObject private var companion: Companion
    @EnvironmentObject private var link: WatchLink
    @State private var time = Calendar.current.date(bySettingHour: 7, minute: 0, second: 0, of: .now) ?? .now
    @State private var label = ""
    @State private var days: Set<Int> = []
    @State private var sent = false

    var body: some View {
        List {
            Section {
                LabeledContent("Next Alarm") {
                    if let next = companion.nextWatchAlarm, next > .now {
                        Text(next.formatted(date: Calendar.current.isDateInToday(next) || Calendar.current.isDateInTomorrow(next) ? .omitted : .abbreviated, time: .shortened)
                             + (Calendar.current.isDateInTomorrow(next) ? ", tomorrow" : ""))
                    } else {
                        Text("None")
                    }
                }
                Button("Show Alarms on Watch", systemImage: "alarm") { link.send(Message.json("alarms", [:])) }
            }
            Section {
                DatePicker("Time", selection: $time, displayedComponents: .hourAndMinute)
                TextField("Label", text: $label)
                HStack {
                    ForEach(1...7, id: \.self) { day in
                        let symbol = Calendar.current.veryShortWeekdaySymbols[day - 1]
                        Button(symbol) {
                            if days.contains(day) { days.remove(day) } else { days.insert(day) }
                        }
                        .buttonStyle(.bordered)
                        .tint(days.contains(day) ? .orange : .gray)
                        .frame(maxWidth: .infinity)
                    }
                }
                Button(sent ? "Added" : "Add to Watch") {
                    let parts = Calendar.current.dateComponents([.hour, .minute], from: time)
                    sent = link.send(Message.json("alarm", [
                        "h": parts.hour ?? 7, "m": parts.minute ?? 0, "label": label, "days": days.sorted()
                    ]))
                }
                .disabled(sent)
            } header: {
                Text("New Alarm")
            } footer: {
                Text("Leave the days off for a one-time alarm. To change or delete alarms, use the Alarm app on the watch.")
            }
        }
        .navigationTitle("Alarms on Watch")
        .disabled(!link.canTalk)
        .onChange(of: time) { sent = false }
        .onChange(of: label) { sent = false }
        .onChange(of: days) { sent = false }
    }
}
