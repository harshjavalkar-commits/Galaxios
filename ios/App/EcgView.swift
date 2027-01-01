import QuickLook
import SwiftUI

/// Every ECG from the watch. Apple Health takes them only from Apple Watch, so they live here.
struct EcgView: View {
    @EnvironmentObject private var companion: Companion
    @EnvironmentObject private var link: WatchLink
    @ObservedObject var readings: WatchReadings

    var body: some View {
        let all = readings.all(.ecg)
        List {
            if let problem = readings.problem {
                Section { Label(problem, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.orange) }
            }
            if let last = all.first {
                Section("Latest") {
                    NavigationLink { EcgDetailView(reading: last) } label: {
                        VStack(alignment: .leading, spacing: 8) {
                            summary(last)
                            if let pdf = last.pdf, let trace = EcgPDF.trace(pdf: pdf) {
                                EcgStrip(trace: trace, hz: last.value("hz") ?? 250, seconds: 0..<4, pointsPerSecond: 70)
                                    .frame(height: 110)
                                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                            }
                        }
                    }
                }
            }
            Section {
                Button { companion.measure(.ecg) } label: {
                    HStack {
                        Label("Record an ECG on the Watch", systemImage: WatchReading.Kind.ecg.symbol)
                        if readings.asked == .ecg {
                            Spacer()
                            ProgressView()
                        }
                    }
                }
                .disabled(!link.canTalk || readings.asked == .ecg)
            } footer: {
                Text(WatchReading.Kind.ecg.how)
            }
            if all.count > 1 {
                Section("History") {
                    ForEach(all.dropFirst()) { reading in
                        NavigationLink { EcgDetailView(reading: reading) } label: { summary(reading) }
                    }
                    .onDelete { offsets in
                        let older = Array(all.dropFirst())
                        offsets.map { older[$0] }.forEach(readings.remove)
                    }
                }
            }
            Section {} footer: {
                Text("For your own information, not for medical use. It can't detect a heart attack. If you feel unwell, call emergency services.")
            }
        }
        .navigationTitle("ECG")
    }

    private func summary(_ reading: WatchReading) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(reading.detail ?? "ECG").font(.headline)
            HStack(spacing: 4) {
                Image(systemName: "heart.fill").foregroundStyle(.red)
                Text(reading.headline)
                Text("· " + reading.date.formatted(date: .abbreviated, time: .shortened))
            }
            .font(.subheadline)
            .foregroundStyle(.secondary)
        }
    }
}

/// One ECG, all thirty seconds of it, to scroll through, and its PDF for a doctor.
struct EcgDetailView: View {
    let reading: WatchReading
    @State private var pdf: URL?

    var body: some View {
        let file = reading.pdf.map { EcgPDF.folder.appending(path: $0) }
        List {
            Section {
                if let trace = reading.pdf.flatMap(EcgPDF.trace) {
                    let hz = reading.value("hz") ?? 250
                    let length = max(1, Int((Double(trace.count) / hz).rounded(.up)))
                    ScrollView(.horizontal) {
                        // In pieces: one picture of it all would be too wide
                        LazyHStack(spacing: 0) {
                            ForEach(Array(stride(from: 0, to: length, by: 3)), id: \.self) { start in
                                let end = min(start + 3, length)
                                EcgStrip(trace: trace, hz: hz, seconds: start..<end, pointsPerSecond: 125, showsTime: true)
                                    .frame(width: CGFloat(end - start) * 125)
                            }
                        }
                    }
                    .frame(height: 250)
                    .listRowInsets(EdgeInsets())
                    .accessibilityLabel("ECG trace, \(length) seconds")
                } else {
                    Text("Recorded before Galaxios kept the trace. Its PDF has it.").foregroundStyle(.secondary)
                }
            } footer: {
                Text("25 mm/s, 10 mm/mV, one lead")
            }
            Section {
                LabeledContent("Result", value: reading.result ?? reading.ecgRhythm?.label ?? "--")
                if let regularity = reading.value("regularity") {
                    LabeledContent("Regularity", value: "\(Int(regularity.rounded()))%")
                }
                LabeledContent("Average Heart Rate", value: reading.value("hr").map { "\(Int($0.rounded())) BPM" } ?? "--")
                LabeledContent("Recorded", value: reading.date.formatted(date: .abbreviated, time: .shortened))
            }
            if let file {
                Section {
                    Button { pdf = file } label: { Label("Open PDF", systemImage: "doc.richtext") }
                    ShareLink(item: file) { Label("Share with Your Doctor", systemImage: "square.and.arrow.up") }
                }
            }
            Section {} footer: {
                Text("The result is Galaxios's own estimate, not a diagnosis.")
            }
        }
        .navigationTitle("ECG")
        .navigationBarTitleDisplayMode(.inline)
        .quickLookPreview($pdf)
    }
}

/// A few seconds of an ECG on millimetre paper.
struct EcgStrip: View {
    let trace: [Int16], hz: Double
    let seconds: Range<Int>
    let pointsPerSecond: CGFloat
    var showsTime = false

    var body: some View {
        Canvas { context, size in
            let mm = pointsPerSecond / 25
            for (step, opacity) in [(mm, 0.12), (5 * mm, 0.32)] {
                // Thinner lines than that would only be a red haze
                guard step >= 4 else { continue }
                var grid = Path()
                for x in stride(from: 0, through: size.width, by: step) {
                    grid.move(to: CGPoint(x: x, y: 0))
                    grid.addLine(to: CGPoint(x: x, y: size.height))
                }
                for y in stride(from: 0, through: size.height, by: step) {
                    grid.move(to: CGPoint(x: 0, y: y))
                    grid.addLine(to: CGPoint(x: size.width, y: y))
                }
                context.stroke(grid, with: .color(.red.opacity(opacity)), lineWidth: 0.5)
            }
            let first = Int(Double(seconds.lowerBound) * hz)
            // One more than fits, to meet the next piece
            let last = min(trace.count, Int(Double(seconds.upperBound) * hz) + 2)
            guard first < last else { return }
            var line = Path()
            for index in first..<last {
                let point = CGPoint(
                    x: (Double(index) / hz - Double(seconds.lowerBound)) * pointsPerSecond,
                    y: size.height * 0.6 - Double(trace[index]) / 1000 * 10 * mm
                )
                if index == first { line.move(to: point) } else { line.addLine(to: point) }
            }
            context.stroke(line, with: .color(.primary), style: StrokeStyle(lineWidth: 1.5, lineJoin: .round))
            if showsTime {
                for second in seconds {
                    context.draw(
                        Text("\(second) s").font(.caption2).foregroundStyle(.secondary),
                        at: CGPoint(x: CGFloat(second - seconds.lowerBound) * pointsPerSecond + 4, y: size.height - 10),
                        anchor: .leading
                    )
                }
            }
        }
        .background(Color(.secondarySystemGroupedBackground))
        .accessibilityHidden(!showsTime)
    }
}
