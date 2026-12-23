import SwiftUI
import WidgetKit

struct StepsEntry: TimelineEntry {
    let date: Date
    let today: StepsSnapshot?

    var steps: Int { today?.steps(on: date) ?? 0 }
    var goal: Int { max(today?.goal ?? 8000, 1) }
}

/// The app reloads it when the watch sends steps; at midnight it starts over.
struct StepsProvider: TimelineProvider {
    func placeholder(in context: Context) -> StepsEntry { StepsEntry(date: .now, today: .example) }

    func getSnapshot(in context: Context, completion: @escaping (StepsEntry) -> Void) {
        completion(StepsEntry(date: .now, today: StepsSnapshot.load() ?? (context.isPreview ? .example : nil)))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<StepsEntry>) -> Void) {
        let today = StepsSnapshot.load()
        let calendar = Calendar.current
        let midnight = calendar.date(byAdding: .day, value: 1, to: calendar.startOfDay(for: .now))!
        completion(Timeline(
            entries: [StepsEntry(date: .now, today: today), StepsEntry(date: midnight, today: today)], policy: .atEnd
        ))
    }
}

struct StepsWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: StepsEntry

    private var progress: Double { min(Double(entry.steps) / Double(entry.goal), 1) }

    var body: some View {
        switch family {
        case .accessoryCircular:
            Gauge(value: progress) {
                Image(systemName: "figure.walk")
            } currentValueLabel: {
                Text(entry.steps, format: .number.notation(.compactName))
            }
            .gaugeStyle(.accessoryCircular)
        case .accessoryRectangular:
            VStack(alignment: .leading, spacing: 2) {
                Label("\(entry.steps.formatted()) steps", systemImage: "figure.walk").font(.headline).lineLimit(1)
                Gauge(value: progress) { EmptyView() }.gaugeStyle(.accessoryLinearCapacity)
                Text("of \(entry.goal.formatted())").font(.caption)
            }
            .widgetAccentable()
        case .accessoryInline:
            Label("\(entry.steps.formatted()) steps", systemImage: "figure.walk")
        default:
            SmallStepsView(steps: entry.steps, goal: entry.goal)
        }
    }
}

struct StepsWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: StepsSnapshot.widgetKind, provider: StepsProvider()) { entry in
            StepsWidgetView(entry: entry)
                .containerBackground(.background, for: .widget)
        }
        .configurationDisplayName("Steps")
        .description("Today's steps from your Galaxy Watch, and how far your goal is.")
        .supportedFamilies([.systemSmall, .accessoryCircular, .accessoryRectangular, .accessoryInline])
    }
}
