import AppIntents
import SwiftUI
import WidgetKit

// MARK: Verse of the day

enum VerseStyle: String, AppEnum {
    case calligraphy, classic, minimal

    static var typeDisplayRepresentation: TypeDisplayRepresentation = "Style"
    static var caseDisplayRepresentations: [VerseStyle: DisplayRepresentation] = [
        .calligraphy: "Calligraphy", .classic: "Arabic and English", .minimal: "English"
    ]
}

enum VerseScript: String, AppEnum {
    case mishafi, farah, naskh

    static var typeDisplayRepresentation: TypeDisplayRepresentation = "Script"
    static var caseDisplayRepresentations: [VerseScript: DisplayRepresentation] = [
        .mishafi: "Mishafi", .farah: "Farah", .naskh: "Naskh"
    ]

    /// Arabic typefaces that come with iOS; the system's own is used if one is missing.
    func font(size: CGFloat) -> Font {
        switch self {
        case .mishafi: .custom("DiwanMishafi", size: size)
        case .farah: .custom("Farah", size: size)
        case .naskh: .custom("GeezaPro", size: size)
        }
    }
}

enum VerseColors: String, AppEnum {
    case emerald, night, sand, system

    static var typeDisplayRepresentation: TypeDisplayRepresentation = "Colours"
    static var caseDisplayRepresentations: [VerseColors: DisplayRepresentation] = [
        .emerald: "Emerald and Gold", .night: "Night", .sand: "Sand", .system: "Light or Dark"
    ]
}

struct VerseWidgetIntent: WidgetConfigurationIntent {
    static var title: LocalizedStringResource = "Verse of the Day"
    static var description = IntentDescription("A verse from the Quran, new each day.")

    @Parameter(title: "Style", default: .calligraphy) var style: VerseStyle
    @Parameter(title: "Script", default: .mishafi) var script: VerseScript
    @Parameter(title: "Colours", default: .emerald) var colors: VerseColors
}

struct VerseEntry: TimelineEntry {
    let date: Date
    /// Nil while it's off in the app.
    let verse: DailyVerse?
    let configuration: VerseWidgetIntent
}

struct VerseProvider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> VerseEntry {
        VerseEntry(date: .now, verse: .example, configuration: VerseWidgetIntent())
    }

    func snapshot(for configuration: VerseWidgetIntent, in context: Context) async -> VerseEntry {
        let verse = FaithSettings.load().verseOn ? await DailyVerse.today() : nil
        return VerseEntry(date: .now, verse: verse ?? (context.isPreview ? .example : nil), configuration: configuration)
    }

    func timeline(for configuration: VerseWidgetIntent, in context: Context) async -> Timeline<VerseEntry> {
        let verse = FaithSettings.load().verseOn ? await DailyVerse.today() : nil
        let tomorrow = Calendar.current.startOfDay(for: .now.addingTimeInterval(86_400)).addingTimeInterval(300)
        return Timeline(entries: [VerseEntry(date: .now, verse: verse, configuration: configuration)], policy: .after(tomorrow))
    }
}

private struct Palette {
    let background: [Color], text: Color, accent: Color, border: Color?

    static func of(_ colors: VerseColors) -> Palette? {
        switch colors {
        case .emerald:
            Palette(background: [Color(red: 0.05, green: 0.25, blue: 0.19), Color(red: 0.02, green: 0.13, blue: 0.10)],
                    text: Color(red: 0.93, green: 0.82, blue: 0.55), accent: Color(red: 0.78, green: 0.64, blue: 0.36),
                    border: Color(red: 0.78, green: 0.64, blue: 0.36).opacity(0.6))
        case .night:
            Palette(background: [Color(red: 0.09, green: 0.10, blue: 0.22), Color(red: 0.03, green: 0.03, blue: 0.09)],
                    text: .white, accent: Color(red: 0.62, green: 0.66, blue: 0.95), border: .white.opacity(0.18))
        case .sand:
            Palette(background: [Color(red: 0.97, green: 0.93, blue: 0.84), Color(red: 0.91, green: 0.84, blue: 0.70)],
                    text: Color(red: 0.25, green: 0.18, blue: 0.10), accent: Color(red: 0.55, green: 0.38, blue: 0.18),
                    border: Color(red: 0.55, green: 0.38, blue: 0.18).opacity(0.45))
        case .system: nil
        }
    }
}

struct VerseWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: VerseEntry

    private var style: VerseStyle { entry.configuration.style }
    private var script: VerseScript { entry.configuration.script }
    private var palette: Palette? { Palette.of(entry.configuration.colors) }

    var body: some View {
        if let verse = entry.verse {
            content(verse)
        } else {
            TurnOnView(feature: "Verse of the Day", symbol: "book.closed.fill")
        }
    }

    @ViewBuilder
    private func content(_ verse: DailyVerse) -> some View {
        switch family {
        case .accessoryInline:
            Label(verse.english, systemImage: "book.closed")
        case .accessoryRectangular:
            // The Lock Screen tints it: only shapes and weights, no colours
            VStack(alignment: style == .calligraphy ? .center : .leading, spacing: 1) {
                if style == .calligraphy {
                    Text(verse.arabic)
                        .font(script.font(size: 17))
                        .multilineTextAlignment(.center)
                        .lineLimit(2)
                        .minimumScaleFactor(0.5)
                        .environment(\.layoutDirection, .rightToLeft)
                } else {
                    Text(verse.english).font(.system(size: 13, weight: .medium, design: .serif)).lineLimit(3)
                        .minimumScaleFactor(0.8)
                }
                Text(verse.reference).font(.system(size: 10, weight: .semibold)).foregroundStyle(.secondary).lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: style == .calligraphy ? .center : .leading)
            .widgetAccentable()
        default:
            home(verse)
        }
    }

    private var textColor: Color { palette?.text ?? .primary }
    private var accentColor: Color { palette?.accent ?? .secondary }

    @ViewBuilder
    private func home(_ verse: DailyVerse) -> some View {
        let large = family == .systemLarge
        VStack(spacing: large ? 14 : 8) {
            switch style {
            case .calligraphy:
                Spacer(minLength: 0)
                Text(verse.arabic)
                    .font(script.font(size: large ? 38 : family == .systemSmall ? 24 : 30))
                    .foregroundStyle(textColor)
                    .multilineTextAlignment(.center)
                    .lineSpacing(large ? 10 : 4)
                    .minimumScaleFactor(0.35)
                    .environment(\.layoutDirection, .rightToLeft)
                Spacer(minLength: 0)
                ornament(verse.reference)
            case .classic:
                Text(verse.arabic)
                    .font(script.font(size: large ? 28 : 20))
                    .foregroundStyle(textColor)
                    .multilineTextAlignment(.center)
                    .minimumScaleFactor(0.4)
                    .environment(\.layoutDirection, .rightToLeft)
                Rectangle().fill(accentColor.opacity(0.5)).frame(width: 40, height: 1)
                Text(verse.english)
                    .font(.system(size: large ? 17 : 13, design: .serif))
                    .foregroundStyle(textColor)
                    .multilineTextAlignment(.center)
                    .minimumScaleFactor(0.5)
                ornament(verse.reference)
            case .minimal:
                Spacer(minLength: 0)
                Text("\u{201C}\(verse.english)\u{201D}")
                    .font(.system(size: large ? 24 : family == .systemSmall ? 15 : 18, weight: .regular, design: .serif))
                    .foregroundStyle(textColor)
                    .multilineTextAlignment(.center)
                    .minimumScaleFactor(0.45)
                Spacer(minLength: 0)
                Text(verse.reference.uppercased())
                    .font(.system(size: 10, weight: .semibold))
                    .tracking(1.2)
                    .foregroundStyle(accentColor)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .padding(family == .systemSmall ? 2 : 6)
        .overlay {
            if style == .calligraphy, let border = palette?.border {
                RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(border, lineWidth: 1)
                    .padding(-6)
            }
        }
    }

    private func ornament(_ reference: String) -> some View {
        HStack(spacing: 6) {
            Image(systemName: "sparkle").font(.system(size: 7))
            Text(reference).font(.system(size: 11, weight: .semibold)).lineLimit(1)
            Image(systemName: "sparkle").font(.system(size: 7))
        }
        .foregroundStyle(accentColor)
    }

}

struct VerseWidget: Widget {
    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: FaithSettings.verseKind, intent: VerseWidgetIntent.self, provider: VerseProvider()) { entry in
            VerseWidgetView(entry: entry)
                .environment(\.colorScheme, entry.configuration.colors.scheme ?? .light)
                .containerBackground(for: .widget) { VerseBackground(colors: entry.configuration.colors) }
        }
        .configurationDisplayName("Verse of the Day")
        .description("A verse from the Quran each day, in calligraphy, Arabic and English, or English. Turn it on in Galaxios first.")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge, .accessoryRectangular, .accessoryInline])
    }
}

// MARK: Prayer times

struct PrayerEntry: TimelineEntry {
    let date: Date
    let settings: FaithSettings
    let today: PrayerDay?
    let next: PrayerDay.Time?
    /// The prayer before [next], for how far along it is.
    let previous: Date?
}

struct PrayerProvider: TimelineProvider {
    func placeholder(in context: Context) -> PrayerEntry { Self.entry(at: .now, settings: .example) }

    func getSnapshot(in context: Context, completion: @escaping (PrayerEntry) -> Void) {
        let settings = FaithSettings.load()
        completion(Self.entry(at: .now, settings: settings.prayersOn || !context.isPreview ? settings : .example))
    }

    /// A new entry at each prayer, so the next one is always right; the countdowns run by themselves.
    func getTimeline(in context: Context, completion: @escaping (Timeline<PrayerEntry>) -> Void) {
        let settings = FaithSettings.load()
        let now = Date.now
        var dates = [now]
        if settings.prayersOn {
            for offset in 0...1 {
                guard let day = Calendar.current.date(byAdding: .day, value: offset, to: now),
                      let times = PrayerDay(on: day, settings: settings) else { continue }
                dates += times.times.map(\.date).filter { $0 > now }
            }
            dates.append(Calendar.current.startOfDay(for: now.addingTimeInterval(86_400)))
        }
        let entries = dates.sorted().prefix(14).map { Self.entry(at: $0, settings: settings) }
        let end: TimelineReloadPolicy = settings.prayersOn ? .atEnd : .never
        completion(Timeline(entries: Array(entries), policy: end))
    }

    static func entry(at date: Date, settings: FaithSettings) -> PrayerEntry {
        guard settings.prayersOn else { return PrayerEntry(date: date, settings: settings, today: nil, next: nil, previous: nil) }
        let today = PrayerDay(on: date, settings: settings)
        let next = PrayerDay.next(after: date, settings: settings)
        let yesterday = Calendar.current.date(byAdding: .day, value: -1, to: date).flatMap { PrayerDay(on: $0, settings: settings) }
        let earlier = ((yesterday?.prayers ?? []) + (today?.prayers ?? [])).map(\.date).filter { $0 <= date }
        return PrayerEntry(date: date, settings: settings, today: today, next: next, previous: earlier.max())
    }
}

extension FaithSettings {
    static var example: FaithSettings {
        var settings = FaithSettings()
        settings.prayersOn = true
        settings.method = .dubai
        settings.latitude = 24.45
        settings.longitude = 54.38
        settings.place = "Abu Dhabi"
        return settings
    }
}

struct PrayerWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: PrayerEntry

    var body: some View {
        if let next = entry.next {
            content(next)
        } else if !entry.settings.prayersOn {
            TurnOnView(feature: "Prayer Times", symbol: "moon.stars.fill")
        } else {
            Text("Open Galaxios to find where you are.").font(.footnote).multilineTextAlignment(.center)
        }
    }

    private func time(_ date: Date) -> String { date.formatted(date: .omitted, time: .shortened) }

    @ViewBuilder
    private func content(_ next: PrayerDay.Time) -> some View {
        switch family {
        case .accessoryInline:
            Label("\(next.name.title) \(time(next.date))", systemImage: "moon.stars")
        case .accessoryCircular:
            // Fills up between one prayer and the next
            if let previous = entry.previous, previous < next.date {
                ProgressView(timerInterval: previous...next.date, countsDown: false) {
                    Text(next.name.title)
                } currentValueLabel: {
                    VStack(spacing: -1) {
                        Text(next.name.title).font(.system(size: 11, weight: .semibold))
                        Text(next.date, format: .dateTime.hour(.defaultDigits(amPM: .omitted)).minute())
                            .font(.system(size: 13, weight: .bold, design: .rounded))
                    }
                }
                .progressViewStyle(.circular)
                .widgetAccentable()
            } else {
                VStack(spacing: 0) {
                    Text(next.name.title).font(.caption2.weight(.semibold))
                    Text(next.date, format: .dateTime.hour(.defaultDigits(amPM: .omitted)).minute()).font(.headline)
                }
            }
        case .accessoryRectangular:
            VStack(alignment: .leading, spacing: 0) {
                HStack(spacing: 4) {
                    Image(systemName: "moon.stars.fill").font(.system(size: 12))
                    Text("\(next.name.title) \(time(next.date))").font(.system(size: 16, weight: .semibold)).lineLimit(1)
                }
                .widgetAccentable()
                Text(timerInterval: entry.date...next.date, countsDown: true)
                    .font(.system(size: 14, weight: .medium, design: .rounded))
                    .monospacedDigit()
                if let after = after(next) {
                    Text("\(after.name.title) \(time(after.date))").font(.system(size: 12)).foregroundStyle(.secondary).lineLimit(1)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        case .systemSmall:
            VStack(alignment: .leading, spacing: 2) {
                Text(next.name.arabic).font(.system(size: 15)).foregroundStyle(.white.opacity(0.7))
                Text(next.name.title).font(.system(size: 26, weight: .semibold, design: .rounded))
                Text(time(next.date)).font(.system(size: 20, weight: .medium, design: .rounded))
                Spacer(minLength: 0)
                Text(timerInterval: entry.date...next.date, countsDown: true)
                    .font(.system(size: 15, weight: .medium, design: .rounded)).monospacedDigit()
                    .foregroundStyle(Color(red: 0.93, green: 0.82, blue: 0.55))
                Text(entry.settings.place).font(.caption2).foregroundStyle(.white.opacity(0.6)).lineLimit(1)
            }
            .foregroundStyle(.white)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        default:
            schedule(next)
        }
    }

    /// The prayer after the next one, for the Lock Screen.
    private func after(_ next: PrayerDay.Time) -> PrayerDay.Time? {
        PrayerDay.next(after: next.date.addingTimeInterval(1), settings: entry.settings)
    }

    /// Every prayer of the day, the next one marked.
    private func schedule(_ next: PrayerDay.Time) -> some View {
        let large = family == .systemLarge
        let rows = (entry.today?.times ?? []).filter { large || $0.name.isPrayer }
        return VStack(alignment: .leading, spacing: large ? 8 : 6) {
            HStack(alignment: .firstTextBaseline) {
                Text("\(next.name.title) in").font(.system(size: 14, weight: .semibold))
                Text(timerInterval: entry.date...next.date, countsDown: true)
                    .font(.system(size: 14, weight: .semibold, design: .rounded)).monospacedDigit()
                    .foregroundStyle(Color(red: 0.93, green: 0.82, blue: 0.55))
                Spacer(minLength: 4)
                Text(entry.settings.place).font(.caption).foregroundStyle(.white.opacity(0.6)).lineLimit(1)
            }
            if large {
                ForEach(rows, id: \.self) { row in
                    let isNext = row == next
                    HStack {
                        Text(row.name.title).font(.system(size: 17, weight: isNext ? .bold : .regular))
                        Spacer()
                        Text(row.name.arabic).font(.system(size: 15)).foregroundStyle(.white.opacity(0.6))
                        Text(time(row.date)).font(.system(size: 17, weight: isNext ? .bold : .regular, design: .rounded))
                            .frame(width: 92, alignment: .trailing)
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 7)
                    .background(isNext ? Color.white.opacity(0.14) : .clear, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .opacity(row.date < entry.date && !isNext ? 0.5 : 1)
                }
                Spacer(minLength: 0)
            } else {
                HStack(spacing: 4) {
                    ForEach(rows, id: \.self) { row in
                        let isNext = row == next
                        VStack(spacing: 3) {
                            Text(row.name.title).font(.system(size: 11, weight: .semibold)).lineLimit(1).minimumScaleFactor(0.8)
                            Text(row.date, format: .dateTime.hour(.defaultDigits(amPM: .omitted)).minute())
                                .font(.system(size: 15, weight: .semibold, design: .rounded)).lineLimit(1).minimumScaleFactor(0.7)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                        .background(isNext ? Color.white.opacity(0.16) : .clear, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                        .opacity(row.date < entry.date && !isNext ? 0.5 : 1)
                    }
                }
            }
        }
        .foregroundStyle(.white)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
    }
}

struct PrayerWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: FaithSettings.prayersKind, provider: PrayerProvider()) { entry in
            PrayerWidgetView(entry: entry)
                .environment(\.colorScheme, .dark)
                .containerBackground(for: .widget) {
                    LinearGradient(
                        colors: [Color(red: 0.10, green: 0.17, blue: 0.33), Color(red: 0.04, green: 0.06, blue: 0.14)],
                        startPoint: .top, endPoint: .bottom
                    )
                }
        }
        .configurationDisplayName("Prayer Times")
        .description("The next prayer and today's times, worked out on your iPhone. Turn it on in Galaxios first.")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge, .accessoryCircular, .accessoryRectangular, .accessoryInline])
    }
}

/// Shown until the feature is turned on in the app.
private struct TurnOnView: View {
    @Environment(\.widgetFamily) private var family
    let feature: String, symbol: String

    var body: some View {
        switch family {
        case .accessoryInline: Label("Turn on in Galaxios", systemImage: symbol)
        case .accessoryCircular: Image(systemName: symbol).font(.title2)
        case .accessoryRectangular:
            VStack(alignment: .leading) {
                Label(feature, systemImage: symbol).font(.headline)
                Text("Turn it on in Galaxios").font(.caption)
            }
        default:
            VStack(spacing: 6) {
                Image(systemName: symbol).font(.title2)
                Text("Turn on \(feature) in Galaxios, under Watch > Islamic.")
                    .font(.footnote).multilineTextAlignment(.center)
            }
            .padding()
        }
    }
}

private struct VerseBackground: View {
    let colors: VerseColors

    var body: some View {
        if let palette = Palette.of(colors) {
            LinearGradient(colors: palette.background, startPoint: .topLeading, endPoint: .bottomTrailing)
        } else {
            Color(uiColor: .systemBackground)
        }
    }
}

extension VerseColors {
    /// Light text on the dark palettes; the system's own for Light or Dark.
    var scheme: ColorScheme? {
        switch self {
        case .emerald, .night: .dark
        case .sand: .light
        case .system: nil
        }
    }
}
