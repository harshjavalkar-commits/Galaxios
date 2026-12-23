import SwiftUI
import WidgetKit

struct BatteryEntry: TimelineEntry {
    let date: Date
    let watch: WatchSnapshot?
}

/// The app reloads the widget whenever the battery changes; these entries only add
/// "this is from 14:32" once nothing has been heard for a while.
struct BatteryProvider: TimelineProvider {
    func placeholder(in context: Context) -> BatteryEntry {
        BatteryEntry(date: .now, watch: .example)
    }

    func getSnapshot(in context: Context, completion: @escaping (BatteryEntry) -> Void) {
        completion(BatteryEntry(date: .now, watch: WatchSnapshot.load() ?? (context.isPreview ? .example : nil)))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<BatteryEntry>) -> Void) {
        let watch = WatchSnapshot.load()
        var entries = [BatteryEntry(date: .now, watch: watch)]
        if let watch, !watch.isStale(at: .now) {
            entries.append(BatteryEntry(date: watch.updatedAt.addingTimeInterval(91 * 60), watch: watch))
        }
        completion(Timeline(entries: entries, policy: .after(.now.addingTimeInterval(3 * 3600))))
    }
}

struct BatteryWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: BatteryEntry

    private var level: Double { Double(entry.watch?.battery ?? 0) / 100 }
    private var percent: String { entry.watch?.battery.map { "\($0)%" } ?? "--" }

    var body: some View {
        switch family {
        case .accessoryCircular:
            Gauge(value: level) {
                WatchGlyph().fill(.primary).frame(width: 12, height: 12)
            } currentValueLabel: {
                Text(entry.watch?.battery.map(String.init) ?? "--")
            }
            .gaugeStyle(.accessoryCircular)
        case .accessoryRectangular:
            HStack(spacing: 8) {
                WatchGlyph().fill(.primary).frame(width: 26, height: 26)
                VStack(alignment: .leading, spacing: 2) {
                    Text(entry.watch?.caption(at: entry.date) ?? "Galaxy Watch").font(.headline).lineLimit(1)
                    Gauge(value: level) { EmptyView() }.gaugeStyle(.accessoryLinearCapacity)
                    Text(percent).font(.caption)
                }
            }
            .widgetAccentable()
        case .accessoryInline:
            Text("Watch \(percent)")
        default:
            SmallBatteryView(watch: entry.watch, now: entry.date)
        }
    }
}

struct BatteryWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: WatchSnapshot.widgetKind, provider: BatteryProvider()) { entry in
            BatteryWidgetView(entry: entry)
                .containerBackground(.background, for: .widget)
        }
        .configurationDisplayName("Watch Battery")
        .description("See how much charge your Galaxy Watch has left.")
        .supportedFamilies([.systemSmall, .accessoryCircular, .accessoryRectangular, .accessoryInline])
    }
}
