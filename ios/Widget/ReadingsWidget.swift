import SwiftUI
import WidgetKit

struct ReadingsEntry: TimelineEntry {
    let date: Date
    let readings: ReadingsSnapshot?
}

/// The app reloads it with every new reading.
struct ReadingsProvider: TimelineProvider {
    func placeholder(in context: Context) -> ReadingsEntry { ReadingsEntry(date: .now, readings: .example) }

    func getSnapshot(in context: Context, completion: @escaping (ReadingsEntry) -> Void) {
        completion(ReadingsEntry(date: .now, readings: ReadingsSnapshot.load() ?? (context.isPreview ? .example : nil)))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<ReadingsEntry>) -> Void) {
        completion(Timeline(entries: [ReadingsEntry(date: .now, readings: ReadingsSnapshot.load())], policy: .never))
    }
}

struct ReadingsWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: ReadingsEntry

    private var items: [ReadingsSnapshot.Item] {
        let all = entry.readings?.items ?? []
        // The everyday ones first
        let order = ["heart", "oxygen", "night", "hrv", "skin", "ecg", "body", "breathe", "sweat"]
        return all.sorted { (order.firstIndex(of: $0.kind) ?? 99) < (order.firstIndex(of: $1.kind) ?? 99) }
    }

    var body: some View {
        if items.isEmpty {
            VStack(spacing: 4) {
                Image(systemName: "heart.text.square").font(.title2).foregroundStyle(.pink)
                Text("Measure on your watch to see it here").font(.caption).multilineTextAlignment(.center).foregroundStyle(.secondary)
            }
        } else {
            switch family {
            case .accessoryRectangular:
                VStack(alignment: .leading, spacing: 1) {
                    ForEach(items.prefix(3)) { item in
                        Label(item.headline, systemImage: item.symbol).font(.caption).lineLimit(1)
                    }
                }
                .widgetAccentable()
            case .accessoryInline:
                if let first = items.first { Label(first.headline, systemImage: first.symbol) }
            default:
                VStack(alignment: .leading, spacing: family == .systemSmall ? 6 : 8) {
                    ForEach(items.prefix(family == .systemSmall ? 3 : 4)) { item in
                        HStack(spacing: 8) {
                            Image(systemName: item.symbol)
                                .foregroundStyle(color(item.kind))
                                .frame(width: 18)
                            VStack(alignment: .leading, spacing: 0) {
                                Text(item.headline).font(.subheadline.weight(.semibold)).lineLimit(1)
                                if family != .systemSmall {
                                    Text("\(item.title), \(item.date.formatted(.relative(presentation: .named)))")
                                        .font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                                }
                            }
                        }
                    }
                    Spacer(minLength: 0)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
    }

    private func color(_ kind: String) -> Color {
        switch kind {
        case "heart": .red
        case "oxygen": .teal
        case "skin", "sweat": .orange
        case "hrv", "night": .indigo
        case "body": .green
        case "ecg": .pink
        default: .cyan
        }
    }
}

struct ReadingsWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: ReadingsSnapshot.widgetKind, provider: ReadingsProvider()) { entry in
            ReadingsWidgetView(entry: entry)
                .containerBackground(.background, for: .widget)
        }
        .configurationDisplayName("Watch Health")
        .description("Your latest measurements from the watch.")
        .supportedFamilies([.systemSmall, .systemMedium, .accessoryRectangular, .accessoryInline])
    }
}
