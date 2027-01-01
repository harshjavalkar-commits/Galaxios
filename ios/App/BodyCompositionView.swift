import Charts
import QuickLook
import SwiftUI

/// Samsung Health-style Body Composition hub on the iPhone:
/// profile setup (works without HealthKit), multi-metric trends, and detailed per-reading reports.
struct BodyHistoryView: View {
    @EnvironmentObject private var companion: Companion
    @EnvironmentObject private var link: WatchLink
    @ObservedObject var readings: WatchReadings

    enum ChartMetric: String, CaseIterable, Identifiable {
        case fat = "Fat %"
        case muscle = "Muscle"
        case weight = "Weight"
        case bmi = "BMI"
        case water = "Water"
        case bmr = "BMR"

        var id: String { rawValue }

        var unit: String {
            switch self {
            case .fat: "%"
            case .muscle, .weight, .water: "kg"
            case .bmi: "BMI"
            case .bmr: "kcal"
            }
        }

        func value(in analysis: BodyAnalysis) -> Double? {
            switch self {
            case .fat: analysis.fatPct
            case .muscle: analysis.muscleKg
            case .weight: analysis.weightKg
            case .bmi: analysis.bmi
            case .water: analysis.waterKg
            case .bmr: analysis.bmrKcal.map(Double.init)
            }
        }
    }

    @State private var selectedMetric: ChartMetric = .fat
    @State private var showingProfileEditor = false

    var body: some View {
        let all = readings.all(.body)
        let analyses = all.compactMap { r in BodyAnalysis(reading: r, fallbackProfile: companion.bodyProfile).map { (r, $0) } }
        let points = analyses.prefix(60).compactMap { pair -> (Date, Double)? in
            selectedMetric.value(in: pair.1).map { (pair.0.date, $0) }
        }

        List {
            // Body Profile Card (editable directly in Galaxios — no Apple Health required)
            Section {
                Button {
                    showingProfileEditor = true
                } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 3) {
                            Label("Body Profile", systemImage: "person.text.rectangle")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(.green)
                            if let p = companion.bodyProfile {
                                Text(p.summaryText)
                                    .font(.body.weight(.medium))
                                    .foregroundStyle(.primary)
                            } else {
                                Text("Tap to set height, weight, sex, and age")
                                    .font(.footnote)
                                    .foregroundStyle(.secondary)
                            }
                        }
                        Spacer()
                        Text(companion.bodyProfile == nil ? "Set Up" : "Edit")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.green)
                    }
                }
            } footer: {
                Text("Synced with your watch automatically. You can also edit your height and weight directly on the watch before measuring.")
            }

            // Latest Full Report shortcut card
            if let latest = analyses.first {
                let prev = analyses.dropFirst().first?.1
                Section("Latest Report") {
                    NavigationLink {
                        BodyReportDetailView(analysis: latest.1, previous: prev, watchName: link.watch?.name)
                    } label: {
                        VStack(alignment: .leading, spacing: 6) {
                            HStack(alignment: .firstTextBaseline) {
                                Text(String(format: "%.1f%% body fat", latest.1.fatPct))
                                    .font(.title2.weight(.bold))
                                Spacer()
                                Text(latest.1.bodyType.rawValue)
                                    .font(.caption.weight(.semibold))
                                    .padding(.horizontal, 8)
                                    .padding(.vertical, 3)
                                    .background(bodyTypeColor(latest.1.bodyType).opacity(0.16), in: Capsule())
                                    .foregroundStyle(bodyTypeColor(latest.1.bodyType))
                            }
                            HStack(spacing: 14) {
                                miniStat("Weight", String(format: "%.1f kg", latest.1.weightKg))
                                if let bmi = latest.1.bmi { miniStat("BMI", String(format: "%.1f", bmi)) }
                                if let m = latest.1.muscleKg { miniStat("Muscle", String(format: "%.1f kg", m)) }
                                if let bmr = latest.1.bmrKcal { miniStat("BMR", "\(bmr)") }
                            }
                            Text(latest.0.date.formatted(date: .abbreviated, time: .shortened))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        .padding(.vertical, 4)
                    }
                }
            }

            // Multi-Metric Trend Chart
            if analyses.count >= 2 {
                Section("Trends") {
                    Picker("Metric", selection: $selectedMetric) {
                        ForEach(ChartMetric.allCases) { metric in
                            Text(metric.rawValue).tag(metric)
                        }
                    }
                    .pickerStyle(.segmented)

                    if points.count >= 2 {
                        Chart(points, id: \.0) { item in
                            LineMark(x: .value("Date", item.0), y: .value(selectedMetric.unit, item.1))
                                .foregroundStyle(.green)
                                .interpolationMethod(.monotone)
                            PointMark(x: .value("Date", item.0), y: .value(selectedMetric.unit, item.1))
                                .foregroundStyle(.green)
                                .symbolSize(28)
                        }
                        .chartYScale(domain: .automatic(includesZero: false))
                        .frame(height: 180)
                        .padding(.vertical, 6)
                    } else {
                        Text("Not enough readings for \(selectedMetric.rawValue) yet.")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }
            }

            // History list
            Section("History") {
                if all.isEmpty {
                    Text("No body composition measurements yet.")
                        .foregroundStyle(.secondary)
                }
                ForEach(Array(all.enumerated()), id: \.element.id) { idx, reading in
                    let parsed = BodyAnalysis(reading: reading, fallbackProfile: companion.bodyProfile)
                    let prevParsed = all.indices.contains(idx + 1)
                        ? BodyAnalysis(reading: all[idx + 1], fallbackProfile: companion.bodyProfile)
                        : nil
                    if let parsed {
                        NavigationLink {
                            BodyReportDetailView(analysis: parsed, previous: prevParsed, watchName: link.watch?.name)
                        } label: {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(reading.headline).font(.body.weight(.semibold))
                                Text([reading.detail, reading.date.formatted(date: .abbreviated, time: .shortened)]
                                    .compactMap { $0 }.joined(separator: " · "))
                                    .font(.footnote).foregroundStyle(.secondary)
                            }
                        }
                    } else {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(reading.headline).font(.body.weight(.semibold))
                            Text([reading.detail, reading.date.formatted(date: .abbreviated, time: .shortened)]
                                .compactMap { $0 }.joined(separator: " · "))
                                .font(.footnote).foregroundStyle(.secondary)
                        }
                    }
                }
                .onDelete { offsets in offsets.map { all[$0] }.forEach(readings.remove) }
            }
        }
        .navigationTitle("Body Composition")
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button("Measure") { companion.measure(.body) }
                    .disabled(!link.canTalk)
            }
        }
        .sheet(isPresented: $showingProfileEditor) {
            BodyProfileEditorView(
                initial: companion.bodyProfile,
                canUseHealth: link.health.state == .on && companion.bodyProfile?.manuallyEdited == true,
                onUseHealth: { companion.syncBodyProfileFromHealth() }
            ) { updated in
                companion.updateBodyProfile(updated)
            }
        }
    }

    private func miniStat(_ label: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(label).font(.caption2).foregroundStyle(.secondary)
            Text(value).font(.footnote.weight(.semibold))
        }
    }
}

struct BodyProfileEditorView: View {
    @Environment(\.dismiss) private var dismiss
    let canUseHealth: Bool
    let onUseHealth: () -> Void
    let onSave: (BodyProfile) -> Void

    @State private var heightCm: Double
    @State private var weightKg: Double
    @State private var isMale: Bool
    @State private var age: Int

    init(
        initial: BodyProfile?,
        canUseHealth: Bool = false,
        onUseHealth: @escaping () -> Void = {},
        onSave: @escaping (BodyProfile) -> Void
    ) {
        self.canUseHealth = canUseHealth
        self.onUseHealth = onUseHealth
        self.onSave = onSave
        _heightCm = State(initialValue: initial?.heightCm ?? 170)
        _weightKg = State(initialValue: initial?.weightKg ?? 65)
        _isMale = State(initialValue: initial?.isMale ?? true)
        _age = State(initialValue: initial?.age ?? 25)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Measurements") {
                    Stepper(value: $heightCm, in: 100...230, step: 1) {
                        HStack {
                            Text("Height")
                            Spacer()
                            Text("\(Int(heightCm.rounded())) cm").foregroundStyle(.secondary)
                        }
                    }
                    Stepper(value: $weightKg, in: 25...200, step: 0.5) {
                        HStack {
                            Text("Weight")
                            Spacer()
                            Text(String(format: "%.1f kg", weightKg)).foregroundStyle(.secondary)
                        }
                    }
                    Picker("Sex", selection: $isMale) {
                        Text("Male").tag(true)
                        Text("Female").tag(false)
                    }
                    .pickerStyle(.segmented)
                    Stepper(value: $age, in: 10...99, step: 1) {
                        HStack {
                            Text("Age")
                            Spacer()
                            Text("\(age) years").foregroundStyle(.secondary)
                        }
                    }
                }
                if let bmi = BodyAnalysis.bmi(heightCm: heightCm, weightKg: weightKg) {
                    Section {
                        HStack {
                            Text("Calculated BMI")
                            Spacer()
                            Text(String(format: "%.1f", bmi)).fontWeight(.semibold)
                        }
                    }
                }
                if canUseHealth {
                    Section {
                        Button("Use Apple Health Automatically") {
                            onUseHealth()
                            dismiss()
                        }
                    } footer: {
                        Text("Automatically picks up height and weight changes from Apple Health.")
                    }
                }
            }
            .navigationTitle("Body Profile")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        onSave(BodyProfile(heightCm: heightCm, weightKg: weightKg, isMale: isMale, age: age, manuallyEdited: true))
                        dismiss()
                    }
                    .fontWeight(.semibold)
                }
            }
        }
    }
}

struct BodyReportDetailView: View {
    let analysis: BodyAnalysis
    let previous: BodyAnalysis?
    let watchName: String?

    @State private var pdfURL: URL?

    var body: some View {
        List {
            // Hero overview
            Section {
                VStack(alignment: .leading, spacing: 8) {
                    HStack(alignment: .firstTextBaseline) {
                        Text(String(format: "%.1f%%", analysis.fatPct))
                            .font(.system(size: 36, weight: .bold, design: .rounded))
                            .foregroundStyle(zoneColor(analysis.fatZone))
                        Text("Body Fat")
                            .font(.headline)
                            .foregroundStyle(.secondary)
                        Spacer()
                        Text(analysis.bodyType.rawValue)
                            .font(.caption.weight(.semibold))
                            .padding(.horizontal, 10)
                            .padding(.vertical, 4)
                            .background(bodyTypeColor(analysis.bodyType).opacity(0.16), in: Capsule())
                            .foregroundStyle(bodyTypeColor(analysis.bodyType))
                    }
                    Text(analysis.bodyType.explanation)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    Text(analysis.date.formatted(date: .long, time: .shortened))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                .padding(.vertical, 4)
            }

            // Samsung-style C / I / D Balance silhouette
            Section("C / I / D Balance") {
                cidBar("Weight", value: String(format: "%.1f kg", analysis.weightKg),
                       position: analysis.bmi.map { BodyAnalysis.bmiRange.barPosition($0) } ?? 0.5,
                       color: .blue)
                if let mPct = analysis.musclePct {
                    cidBar("Skeletal Muscle",
                           value: analysis.muscleKg.map { String(format: "%.1f kg (%.1f%%)", $0, mPct) } ?? String(format: "%.1f%%", mPct),
                           position: BodyAnalysis.muscleRange(isMale: analysis.isMale).barPosition(mPct),
                           color: .green)
                }
                cidBar("Body Fat",
                       value: String(format: "%.1f kg (%.1f%%)", analysis.fatMassKg, analysis.fatPct),
                       position: BodyAnalysis.fatRange(isMale: analysis.isMale).barPosition(analysis.fatPct),
                       color: .orange)
            }

            // Detailed metrics with Low | Standard | High gauges
            Section("Detailed Breakdown") {
                metricRow(
                    title: "Weight & BMI",
                    primary: String(format: "%.1f kg", analysis.weightKg),
                    secondary: analysis.bmi.map { String(format: "BMI %.1f", $0) },
                    delta: deltaText(analysis.weightKg, previous?.weightKg, suffix: " kg"),
                    zone: analysis.bmiZone,
                    position: analysis.bmi.map { BodyAnalysis.bmiRange.barPosition($0) }
                )
                if analysis.muscleKg != nil || analysis.musclePct != nil {
                    metricRow(
                        title: "Skeletal Muscle",
                        primary: analysis.muscleKg.map { String(format: "%.1f kg", $0) } ?? String(format: "%.1f%%", analysis.musclePct ?? 0),
                        secondary: analysis.muscleKg != nil ? analysis.musclePct.map { String(format: "%.1f%%", $0) } : nil,
                        delta: analysis.muscleKg.flatMap { deltaText($0, previous?.muscleKg, suffix: " kg") },
                        zone: analysis.muscleZone,
                        position: analysis.musclePct.map { BodyAnalysis.muscleRange(isMale: analysis.isMale).barPosition($0) }
                    )
                }
                metricRow(
                    title: "Body Fat",
                    primary: String(format: "%.1f kg", analysis.fatMassKg),
                    secondary: String(format: "%.1f%%", analysis.fatPct),
                    delta: deltaText(analysis.fatPct, previous?.fatPct, suffix: "%"),
                    zone: analysis.fatZone,
                    position: BodyAnalysis.fatRange(isMale: analysis.isMale).barPosition(analysis.fatPct)
                )
                if let water = analysis.waterKg {
                    metricRow(
                        title: "Total Body Water",
                        primary: String(format: "%.1f kg", water),
                        secondary: analysis.waterPct.map { String(format: "%.1f%%", $0) },
                        delta: deltaText(water, previous?.waterKg, suffix: " kg"),
                        zone: analysis.waterZone,
                        position: analysis.waterPct.map { BodyAnalysis.waterRange(isMale: analysis.isMale).barPosition($0) }
                    )
                }
                metricRow(
                    title: "Fat-Free Mass",
                    primary: String(format: "%.1f kg", analysis.leanKg),
                    secondary: String(format: "%.1f%%", analysis.leanPct),
                    delta: deltaText(analysis.leanKg, previous?.leanKg, suffix: " kg"),
                    zone: nil,
                    position: nil
                )
                if let bmr = analysis.bmrKcal {
                    metricRow(
                        title: "Basal Metabolic Rate (BMR)",
                        primary: "\(bmr) kcal/day",
                        secondary: nil,
                        delta: nil,
                        zone: nil,
                        position: nil
                    )
                }
                if let imp = analysis.impedanceOhm {
                    metricRow(
                        title: "Bioimpedance",
                        primary: String(format: "%.1f Ω", imp),
                        secondary: analysis.phaseAngleDeg.map { String(format: "Phase %.1f°", $0) },
                        delta: nil,
                        zone: nil,
                        position: nil
                    )
                }
            }

            Section {
                Button {
                    pdfURL = BodyReportPDF.write(analysis, previous: previous, watchName: watchName)
                } label: {
                    Label("Export PDF Report", systemImage: "doc.richtext")
                }
            } footer: {
                Text("Reference bands are general fitness ranges for your profile, not a medical diagnosis.")
            }
        }
        .navigationTitle("Body Report")
        .navigationBarTitleDisplayMode(.inline)
        .quickLookPreview($pdfURL)
    }

    private func cidBar(_ label: String, value: String, position: Double, color: Color) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text(label).font(.caption).foregroundStyle(.secondary)
                Spacer()
                Text(value).font(.caption.weight(.semibold))
            }
            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Capsule().fill(Color.secondary.opacity(0.15)).frame(height: 8)
                    Capsule().fill(color.gradient).frame(width: max(12, geo.size.width * min(1, max(0.08, position))), height: 8)
                }
            }
            .frame(height: 8)
        }
        .padding(.vertical, 2)
    }

    private func metricRow(
        title: String, primary: String, secondary: String?, delta: String?,
        zone: BodyAnalysis.RangeZone?, position: Double?
    ) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(title).font(.subheadline).foregroundStyle(.secondary)
                Spacer()
                if let zone {
                    Text(zone.rawValue)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(zoneColor(zone))
                }
            }
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Text(primary).font(.title3.weight(.semibold))
                if let secondary {
                    Text(secondary).font(.subheadline).foregroundStyle(.secondary)
                }
                Spacer()
                if let delta {
                    Text(delta).font(.caption).foregroundStyle(.secondary)
                }
            }
            if let position {
                RangeGaugeView(position: position)
            }
        }
        .padding(.vertical, 4)
    }

    private func deltaText(_ now: Double, _ prev: Double?, suffix: String) -> String? {
        guard let prev else { return nil }
        let d = now - prev
        guard abs(d) >= 0.05 else { return "0.0\(suffix)" }
        return String(format: "%+.1f%@", d, suffix)
    }
}

private struct RangeGaugeView: View {
    let position: Double

    var body: some View {
        GeometryReader { geo in
            let w = geo.size.width
            let gap: CGFloat = 4
            let segW = max(1, (w - gap * 2) / 3)
            let cx = min(w - 5, max(5, w * position))
            ZStack(alignment: .leading) {
                HStack(spacing: gap) {
                    Capsule().fill(Color.cyan).frame(width: segW, height: 6)
                    Capsule().fill(Color.green).frame(width: segW, height: 6)
                    Capsule().fill(Color.orange).frame(width: segW, height: 6)
                }
                Circle()
                    .fill(.white)
                    .overlay(Circle().stroke(Color.primary, lineWidth: 1.5))
                    .frame(width: 11, height: 11)
                    .offset(x: cx - 5.5)
            }
        }
        .frame(height: 12)
    }
}

private func zoneColor(_ zone: BodyAnalysis.RangeZone) -> Color {
    switch zone {
    case .low: .cyan
    case .normal: .green
    case .high: .orange
    }
}

private func bodyTypeColor(_ type: BodyAnalysis.BodyType) -> Color {
    switch type {
    case .dShape: .teal
    case .iShape: .green
    case .cShape: .orange
    }
}
