import SwiftUI
import WidgetKit

extension View {
    func widgetAccentableIfAvailable() -> some View { widgetAccentable() }
}

/// The Home Screen widget. Kept apart from the widget itself so the app can show it too.
struct SmallBatteryView: View {
    let watch: WatchSnapshot?
    let now: Date

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            BatteryRing(battery: watch?.battery, isCharging: watch?.isCharging ?? false, lineWidth: 6.5)
                .frame(width: 62, height: 62)
            Spacer(minLength: 8)
            if let battery = watch?.battery {
                Text(battery, format: .percent)
                    .font(.system(.title, design: .rounded, weight: .semibold))
                    .contentTransition(.numericText())
            } else {
                Text("--")
                    .font(.system(.title, design: .rounded, weight: .semibold))
            }
            Text(watch.map { $0.caption(at: now) } ?? "Open Galaxios")
                .font(.footnote)
                .foregroundStyle(.secondary)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
    }
}

extension WatchSnapshot {
    /// Old enough that the number may be wrong, so the widget says when it's from.
    func isStale(at now: Date) -> Bool { now.timeIntervalSince(updatedAt) > 90 * 60 }

    func caption(at now: Date) -> String {
        if isStale(at: now) {
            let sameDay = Calendar.current.isDate(updatedAt, inSameDayAs: now)
            return updatedAt.formatted(
                sameDay ? .dateTime.hour().minute() : .dateTime.day().month(.abbreviated)
            )
        }
        return isCharging ? "Charging" : name
    }
}

/// A week of workouts: the total on the left, a bar for each day on the right.
struct TrainingView: View {
    let training: TrainingSnapshot?
    let now: Date

    var body: some View {
        let distances = training?.distances(endingOn: now) ?? Array(repeating: 0, count: 7)
        let longest = max(distances.max() ?? 0, 0.1)
        HStack(alignment: .bottom, spacing: 20) {
            VStack(alignment: .leading, spacing: 2) {
                Label("Last 7 Days", systemImage: "figure.run")
                    .font(.footnote.weight(.semibold)).foregroundStyle(.secondary)
                Spacer(minLength: 4)
                HStack(alignment: .firstTextBaseline, spacing: 3) {
                    Text(distances.reduce(0, +), format: .number.precision(.fractionLength(1)))
                        .font(.system(.largeTitle, design: .rounded, weight: .semibold))
                    Text(training?.unit ?? "km").font(.headline).foregroundStyle(.secondary)
                }
                .lineLimit(1)
                .minimumScaleFactor(0.6)
            }
            .fixedSize(horizontal: true, vertical: false)
            HStack(alignment: .bottom, spacing: 6) {
                ForEach(Array(distances.enumerated()), id: \.offset) { index, distance in
                    VStack(spacing: 5) {
                        GeometryReader { space in
                            VStack {
                                Spacer(minLength: 0)
                                RoundedRectangle(cornerRadius: 4, style: .continuous)
                                    .fill(distance > 0 ? Color.orange : Color.primary.opacity(0.12))
                                    .frame(height: distance > 0 ? max(space.size.height * distance / longest, 6) : 4)
                                    .widgetAccentable()
                            }
                        }
                        Text(letter(index)).font(.caption2.weight(index == 6 ? .bold : .regular))
                            .foregroundStyle(index == 6 ? .primary : .secondary)
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .accessibilityElement(children: .combine)
    }

    private func letter(_ index: Int) -> String {
        let day = Calendar.current.date(byAdding: .day, value: index - 6, to: now) ?? now
        return day.formatted(.dateTime.weekday(.narrow))
    }
}

/// Today's steps on the Home Screen.
struct SmallStepsView: View {
    let steps: Int, goal: Int

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ProgressRing(progress: Double(steps) / Double(max(goal, 1)), lineWidth: 8) {
                Image(systemName: "figure.walk").font(.title3.weight(.semibold)).foregroundStyle(Color.move)
            }
            .frame(width: 62, height: 62)
            Spacer(minLength: 8)
            Text(steps, format: .number)
                .font(.system(.title, design: .rounded, weight: .semibold))
                .contentTransition(.numericText())
                .lineLimit(1)
                .minimumScaleFactor(0.7)
            Text(steps >= goal ? "Goal reached" : "of \(goal.formatted()) steps")
                .font(.footnote)
                .foregroundStyle(.secondary)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
    }
}
