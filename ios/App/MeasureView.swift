import Charts
import QuickLook
import SwiftUI

/// Samsung's sensors on the watch, started from the iPhone, and what they measured.
struct MeasureView: View {
    @EnvironmentObject private var companion: Companion
    @EnvironmentObject private var link: WatchLink
    @ObservedObject var readings: WatchReadings

    var body: some View {
        List {
            if let problem = readings.problem {
                Section { Label(problem, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.orange) }
            }
            ForEach(WatchReading.Kind.allCases.filter(\.isMeasured)) { kind in
                Section {
                    row(kind)
                } footer: {
                    if readings.asked == kind { Text("On the watch: \(kind.how)") }
                }
            }
            NightSection(readings: readings)
            if readings.latest[.sweat] != nil {
                Section { NavigationLink { ReadingHistoryView(kind: .sweat, readings: readings) } label: { summary(.sweat) } }
            }
            Section {} footer: {
                Text("Measured with Samsung's sensors by Galaxios Health on the watch, and saved to Health, except skin temperature and sweat loss, which Health has no place for, and ECGs, which it takes only from Apple Watch: those are here under ECG, and as PDFs in Files › Galaxios › ECG. Stress is Galaxios's own estimate from heart rate variability. For fitness, not for medical use.")
            }
        }
        .navigationTitle("Measure")
    }

    private func row(_ kind: WatchReading.Kind) -> some View {
        HStack(alignment: .firstTextBaseline) {
            NavigationLink {
                if kind == .body {
                    BodyHistoryView(readings: readings)
                } else if kind == .ecg {
                    EcgView(readings: readings)
                } else {
                    ReadingHistoryView(kind: kind, readings: readings)
                }
            } label: { summary(kind) }
            if readings.asked == kind {
                ProgressView()
            } else if kind == .breathe {
                Menu("Start") {
                    ForEach([1, 3, 5], id: \.self) { minutes in
                        Button("\(minutes) Minute\(minutes == 1 ? "" : "s")") { companion.measure(.breathe, minutes: minutes) }
                    }
                }
                .buttonStyle(.bordered)
                .tint(kind.color)
                .disabled(!link.canTalk)
            } else {
                Button("Measure") { companion.measure(kind) }
                    .buttonStyle(.bordered)
                    .tint(kind.color)
                    .disabled(!link.canTalk)
            }
        }
    }

    @ViewBuilder
    private func summary(_ kind: WatchReading.Kind) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Label(kind.title, systemImage: kind.symbol)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(kind.color)
            if let reading = readings.latest[kind] {
                Text(reading.headline).font(.title2.weight(.semibold))
                Text([reading.detail, reading.date.formatted(.relative(presentation: .named))]
                    .compactMap { $0 }.joined(separator: " · "))
                    .font(.footnote).foregroundStyle(.secondary)
            } else {
                Text("Not measured yet").font(.footnote).foregroundStyle(.secondary)
            }
        }
    }
}

/// Overnight HRV and wrist temperature: on or off, and when.
private struct NightSection: View {
    @EnvironmentObject private var companion: Companion
    @EnvironmentObject private var link: WatchLink
    @ObservedObject var readings: WatchReadings

    var body: some View {
        Section {
            if let night = companion.night {
                Toggle(isOn: binding(night, \.on)) {
                    Label("Overnight HRV and Temperature", systemImage: WatchReading.Kind.night.symbol)
                }
                if night.on {
                    DatePicker("Bedtime", selection: time(night, \.start), displayedComponents: .hourAndMinute)
                    DatePicker("Wake Up", selection: time(night, \.end), displayedComponents: .hourAndMinute)
                }
            } else {
                Label(
                    companion.hasHealthApp ? "Waiting for the watch…" : "Needs a newer Galaxios Health on the watch",
                    systemImage: WatchReading.Kind.night.symbol
                )
                .foregroundStyle(.secondary)
            }
            if readings.latest[.night] != nil {
                NavigationLink { ReadingHistoryView(kind: .night, readings: readings) } label: {
                    VStack(alignment: .leading, spacing: 3) {
                        Text("Last Night").font(.subheadline.weight(.semibold)).foregroundStyle(WatchReading.Kind.night.color)
                        if let last = readings.latest[.night] {
                            Text(last.headline).font(.title2.weight(.semibold))
                            if let detail = last.detail { Text(detail).font(.footnote).foregroundStyle(.secondary) }
                        }
                    }
                }
            }
        } header: {
            Text("While You Sleep")
        } footer: {
            Text("The watch measures your heart rate variability whenever you lie still, and your wrist temperature, between bedtime and wake-up. HRV goes to Health; the temperature stays in Galaxios. It uses about a tenth of the battery a night.")
        }
        .disabled(!link.canTalk)
    }

    private func binding(_ night: NightSettings, _ key: WritableKeyPath<NightSettings, Bool>) -> Binding<Bool> {
        Binding(get: { night[keyPath: key] }, set: { value in
            var changed = night
            changed[keyPath: key] = value
            companion.setNight(changed)
        })
    }

    private func time(_ night: NightSettings, _ key: WritableKeyPath<NightSettings, Int>) -> Binding<Date> {
        Binding(
            get: { Calendar.current.startOfDay(for: .now).addingTimeInterval(Double(night[keyPath: key]) * 60) },
            set: { date in
                let parts = Calendar.current.dateComponents([.hour, .minute], from: date)
                var changed = night
                changed[keyPath: key] = (parts.hour ?? 0) * 60 + (parts.minute ?? 0)
                companion.setNight(changed)
            }
        )
    }
}

/// Every reading of one kind, with a chart.
struct ReadingHistoryView: View {
    let kind: WatchReading.Kind
    @ObservedObject var readings: WatchReadings
    @State private var pdf: URL?

    var body: some View {
        let all = readings.all(kind)
        let charted = all.filter { $0.number != nil }.prefix(60)
        List {
            if charted.count >= 2 {
                Section {
                    Chart(Array(charted)) { reading in
                        LineMark(x: .value("Date", reading.date), y: .value(reading.unit, reading.number ?? 0))
                            .foregroundStyle(kind.color)
                            .interpolationMethod(.monotone)
                        PointMark(x: .value("Date", reading.date), y: .value(reading.unit, reading.number ?? 0))
                            .foregroundStyle(kind.color)
                            .symbolSize(24)
                    }
                    .chartYScale(domain: .automatic(includesZero: false))
                    .frame(height: 180)
                    .padding(.vertical, 6)
                } footer: {
                    Text(charted.first?.unit == "ms" ? "Heart rate variability (SDNN): higher is usually more rested." : "")
                }
            }
            if kind == .night, let last = all.first, let temps = last.temps, temps.count >= 2 {
                Section("Wrist Temperature, Last Night") {
                    Chart(temps.filter { $0.count >= 2 }, id: \.[0]) { row in
                        LineMark(x: .value("Time", Date(timeIntervalSince1970: row[0])), y: .value("°C", row[1]))
                            .foregroundStyle(.orange)
                            .interpolationMethod(.monotone)
                    }
                    .chartYScale(domain: .automatic(includesZero: false))
                    .frame(height: 140)
                    .padding(.vertical, 6)
                }
            }
            Section {
                if all.isEmpty { Text("Nothing yet").foregroundStyle(.secondary) }
                ForEach(all) { reading in
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(reading.headline).font(.body.weight(.semibold))
                            Text([reading.detail, reading.date.formatted(date: .abbreviated, time: .shortened)]
                                .compactMap { $0 }.joined(separator: " · "))
                                .font(.footnote).foregroundStyle(.secondary)
                        }
                        Spacer()
                        if let file = reading.pdf {
                            Button("PDF") { pdf = EcgPDF.folder.appending(path: file) }
                                .buttonStyle(.bordered)
                        }
                    }
                }
                .onDelete { offsets in offsets.map { all[$0] }.forEach(readings.remove) }
            } footer: {
                Text("Kept on this iPhone. Deleting here doesn't remove what's in Health.")
            }
        }
        .navigationTitle(kind.title)
        .quickLookPreview($pdf)
    }
}

extension WatchReading.Kind {
    var color: Color {
        switch self {
        case .heart: .red
        case .oxygen: .teal
        case .skin: .orange
        case .hrv: .indigo
        case .body: .green
        case .ecg: .pink
        case .breathe: .cyan
        case .night: .indigo
        case .sweat: .orange
        }
    }
}
