import Charts
import SwiftUI

/// Move, Exercise and Stand around each other, as in the Fitness app. Past the goal a ring goes on
/// over its own start.
struct ActivityRings: View {
    /// From the outside in: how much is done, and the color.
    private let rings: [(progress: Double, color: Color)]
    private let lineWidth: CGFloat

    init(_ activity: DailyActivity, goals: DailyActivity.Goals, lineWidth: CGFloat) {
        func part(_ value: Double, _ goal: Int) -> Double { value / Double(max(goal, 1)) }
        rings = [
            (part(activity.move ?? 0, goals.move), .move), (part(Double(activity.exercise), goals.exercise), .exercise),
            (part(Double(activity.stand), goals.stand), .stand)
        ]
        self.lineWidth = lineWidth
    }

    var body: some View {
        ZStack {
            ForEach(0..<3, id: \.self) { index in
                ring(rings[index].progress, rings[index].color)
                    .padding(lineWidth / 2 + CGFloat(index) * (lineWidth * 1.12))
            }
        }
        .aspectRatio(1, contentMode: .fit)
        .accessibilityHidden(true)
    }

    private func ring(_ progress: Double, _ color: Color) -> some View {
        ZStack {
            Circle().stroke(color.opacity(0.2), lineWidth: lineWidth)
            Circle()
                .trim(from: 0, to: min(max(progress, 0), 1))
                .stroke(color, style: StrokeStyle(lineWidth: lineWidth, lineCap: .round))
                .rotationEffect(.degrees(-90))
            if progress > 1 {
                // The end, with its shadow on what it has passed
                GeometryReader { area in
                    Circle().fill(color)
                        .frame(width: lineWidth, height: lineWidth)
                        .shadow(color: .black.opacity(0.45), radius: lineWidth / 6, x: lineWidth / 5)
                        .position(x: area.size.width / 2, y: 0)
                        .rotationEffect(.degrees(360 * progress.truncatingRemainder(dividingBy: 1)))
                }
            }
        }
        .animation(.smooth, value: progress)
    }
}

/// The three goals, in Settings and from the rings.
struct ActivityGoalSteppers: View {
    @EnvironmentObject private var companion: Companion

    var body: some View {
        Stepper(value: $companion.activityGoals.move, in: 50...2000, step: 10) {
            LabeledContent("Move", value: "\(companion.activityGoals.move) kcal")
        }
        Stepper(value: $companion.activityGoals.exercise, in: 5...180, step: 5) {
            LabeledContent("Exercise", value: "\(companion.activityGoals.exercise) min")
        }
        Stepper(value: $companion.activityGoals.stand, in: 4...16) {
            LabeledContent("Stand", value: "\(companion.activityGoals.stand) hr")
        }
    }
}

/// A day's rings with their hours, and the week above to choose the day from.
struct ActivityView: View {
    @EnvironmentObject private var link: WatchLink
    @EnvironmentObject private var companion: Companion
    @ObservedObject var library: WorkoutLibrary
    /// Nil is today, also after midnight.
    @State private var chosen: Date?
    @State private var showsGoals = false

    private struct Hour: Identifiable {
        let id: Int, date: Date, value: Double
    }

    var body: some View {
        let days = DailyActivity.days(
            7, archive: link.archive, workouts: library.workouts, profile: companion.bodyProfile
        )
        let day = days.first { $0.date == chosen } ?? days[days.count - 1]
        let goals = companion.activityGoals
        ScrollView {
            VStack(spacing: 16) {
                week(days, shown: day.date)
                ActivityRings(day.activity, goals: goals, lineWidth: 27)
                    .frame(width: 236, height: 236)
                    .padding(.vertical, 8)
                section(
                    "Move", day.activity.move.map { Int($0.rounded()).formatted() } ?? "--", goals.move, "KCAL", .move,
                    day.date, day.activity.moveHours ?? []
                )
                if day.activity.move == nil {
                    Text("Needs your height, weight, age and sex: on the Watch tab, open Measure on Watch › Body Composition.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
                section(
                    "Exercise", day.activity.exercise.formatted(), goals.exercise, "MIN", .exercise,
                    day.date, day.activity.exerciseHours.map(Double.init)
                )
                section(
                    "Stand", day.activity.stand.formatted(), goals.stand, "HR", .stand,
                    day.date, day.activity.standHours.map { $0 ? 1 : 0 }
                )
                Text("Galaxios's own estimates from your Galaxy Watch. Move is what you burn on top of resting, Exercise is workouts and walking, and Stand counts the hours you were up and moving. Walks without the watch come from your iPhone. Fitness keeps its Exercise and Stand rings for Apple Watch.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal)
            .padding(.bottom, 24)
        }
        .background(Color(.systemGroupedBackground))
        .navigationTitle(
            Calendar.current.isDateInToday(day.date) ? "Today" : day.date.formatted(.dateTime.weekday(.wide).day().month())
        )
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { Button("Goals") { showsGoals = true } }
        .sheet(isPresented: $showsGoals) {
            NavigationStack {
                Form { ActivityGoalSteppers() }
                    .navigationTitle("Goals")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar { Button("Done") { showsGoals = false } }
            }
            .presentationDetents([.medium])
        }
    }

    private func week(_ days: [DailyActivity.Day], shown: Date) -> some View {
        HStack(spacing: 0) {
            ForEach(days, id: \.date) { day in
                Button { chosen = Calendar.current.isDateInToday(day.date) ? nil : day.date } label: {
                    VStack(spacing: 6) {
                        Text(day.date.formatted(.dateTime.weekday(.narrow)))
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(day.date == shown ? Color(.systemBackground) : .secondary)
                            .frame(width: 22, height: 22)
                            .background(day.date == shown ? Color.primary : .clear, in: Circle())
                        ActivityRings(day.activity, goals: companion.activityGoals, lineWidth: 4.5)
                            .frame(width: 38, height: 38)
                    }
                    .frame(maxWidth: .infinity)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(day.date.formatted(date: .complete, time: .omitted))
            }
        }
        .padding(.top, 8)
    }

    private func section(
        _ title: String, _ value: String, _ goal: Int, _ unit: String, _ color: Color, _ day: Date, _ hours: [Double]
    ) -> some View {
        let bars = hours.enumerated().map {
            Hour(id: $0.offset, date: day.addingTimeInterval(Double($0.offset) * 3600), value: $0.element)
        }
        return VStack(alignment: .leading, spacing: 10) {
            VStack(alignment: .leading, spacing: 0) {
                Text(title).font(.headline)
                HStack(alignment: .firstTextBaseline, spacing: 2) {
                    Text("\(value)/\(goal.formatted())").font(.system(.title, design: .rounded, weight: .semibold))
                    Text(unit).font(.system(.headline, design: .rounded))
                }
                .foregroundStyle(color)
            }
            .accessibilityElement(children: .combine)
            Chart(bars) { hour in
                BarMark(x: .value("Hour", hour.date, unit: .hour), y: .value(title, hour.value), width: .ratio(0.6))
                    .foregroundStyle(color)
                    .cornerRadius(2)
            }
            .chartXScale(domain: day...day.addingTimeInterval(Double(max(hours.count, 24)) * 3600))
            .chartXAxis {
                AxisMarks(values: .stride(by: .hour, count: 6)) {
                    AxisGridLine()
                    AxisValueLabel(format: .dateTime.hour())
                }
            }
            .chartYAxis(.hidden)
            .chartYScale(domain: 0...max(bars.map(\.value).max() ?? 0, 1))
            .frame(height: 74)
        }
        .card()
    }
}
