import UIKit

/// An ECG from the watch as a PDF, laid out the way doctors read them: three 10-second strips at
/// 25 mm/s and 10 mm/mV on red millimetre paper. Apple Health takes ECGs only from Apple Watch.
enum EcgPDF {
    static var folder: URL {
        let folder = URL.documentsDirectory.appending(path: "ECG")
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder
    }

    /// The traces themselves, for drawing them in the app.
    private static var traces: URL {
        let folder = URL.applicationSupportDirectory.appending(path: "ecg")
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder
    }

    /// Microvolts. Nil for an ECG from before the app kept them.
    static func trace(pdf: String) -> [Int16]? {
        (try? Data(contentsOf: traces.appending(path: pdf + ".trace"))).map(microvolts)
    }

    static func remove(_ pdf: String) {
        try? FileManager.default.removeItem(at: folder.appending(path: pdf))
        try? FileManager.default.removeItem(at: traces.appending(path: pdf + ".trace"))
    }

    static func microvolts(_ trace: Data) -> [Int16] {
        let bytes = [UInt8](trace)
        return stride(from: 0, to: bytes.count - 1, by: 2).map {
            Int16(bitPattern: UInt16(bytes[$0]) | UInt16(bytes[$0 + 1]) << 8)
        }
    }

    private static let mm: CGFloat = 72 / 25.4

    /// Writes it and returns its name, or nil without a trace.
    static func write(_ reading: WatchReading, name: String?, source: String = "the Galaxy Watch's sensor with Galaxios Health") -> String? {
        guard let trace = reading.trace, trace.count > 1000 else { return nil }
        let microvolts = Self.microvolts(trace)
        let hz = reading.value("hz") ?? 250
        let format = DateFormatter()
        format.locale = Locale(identifier: "en_US_POSIX")
        format.dateFormat = "yyyy-MM-dd 'at' HH.mm.ss"
        let file = "ECG \(format.string(from: reading.date)).pdf"
        let page = CGRect(x: 0, y: 0, width: 842, height: 595)   // A4, sideways
        let data = UIGraphicsPDFRenderer(bounds: page).pdfData { context in
            context.beginPage()
            draw(microvolts, hz: hz, reading: reading, name: name, source: source, in: page, context: context.cgContext)
        }
        do {
            try data.write(to: folder.appending(path: file), options: .atomic)
            try? trace.write(to: traces.appending(path: file + ".trace"), options: .atomic)
            return file
        } catch {
            return nil
        }
    }

    private static func draw(
        _ samples: [Int16], hz: Double, reading: WatchReading, name: String?, source: String, in page: CGRect, context: CGContext
    ) {
        let margin: CGFloat = 36
        let title: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 17, weight: .semibold)]
        let body: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 10), .foregroundColor: UIColor.darkGray]
        ("ECG" + (name.map { ", \($0)" } ?? "")).draw(at: CGPoint(x: margin, y: margin - 8), withAttributes: title)
        if let summary = reading.ecgScreeningSummary, let rhythm = reading.ecgRhythm {
            let color: UIColor = switch rhythm {
            case .sinus: UIColor(red: 0.09, green: 0.50, blue: 0.24, alpha: 1)
            case .irregular: UIColor(red: 0.78, green: 0.14, blue: 0.14, alpha: 1)
            case .borderline, .lowHr, .highHr: UIColor(red: 0.75, green: 0.42, blue: 0.04, alpha: 1)
            case .inconclusive: UIColor.darkGray
            }
            let badgeAttrs: [NSAttributedString.Key: Any] = [
                .font: UIFont.systemFont(ofSize: 11, weight: .semibold),
                .foregroundColor: color
            ]
            let size = (summary as NSString).size(withAttributes: badgeAttrs)
            (summary as NSString).draw(
                at: CGPoint(x: page.width - margin - size.width, y: margin - 3),
                withAttributes: badgeAttrs
            )
        }
        var facts = [reading.date.formatted(date: .long, time: .shortened)]
        if let result = reading.result { facts.append(result) }
        if let hr = reading.value("hr") { facts.append("Heart rate about \(Int(hr)) bpm") }
        facts.append("25 mm/s, 10 mm/mV, one lead")
        facts.joined(separator: "   ·   ").draw(at: CGPoint(x: margin, y: margin + 14), withAttributes: body)

        let stripWidth = 250 * mm             // ten seconds
        let stripHeight = 36 * mm
        let left = (page.width - stripWidth) / 2
        let perStrip = Int(hz * 10)
        for strip in 0..<3 {
            let top = margin + 40 + CGFloat(strip) * (stripHeight + 8 * mm)
            let box = CGRect(x: left, y: top, width: stripWidth, height: stripHeight)
            grid(box, context: context)
            let start = strip * perStrip
            guard start < samples.count else { continue }
            let part = samples[start..<min(samples.count, start + perStrip)]
            // The middle of the strip is the strip's own average: the trace drifts a little
            let mean = Double(part.reduce(0) { $0 + Int($1) }) / Double(part.count)
            let path = UIBezierPath()
            for (i, value) in part.enumerated() {
                let x = box.minX + CGFloat(Double(i) / hz) * 25 * mm
                let y = box.midY - CGFloat((Double(value) - mean) / 1000) * 10 * mm
                let point = CGPoint(x: x, y: min(max(y, box.minY), box.maxY))
                if i == 0 { path.move(to: point) } else { path.addLine(to: point) }
            }
            UIColor.black.setStroke()
            path.lineWidth = 0.7
            path.lineJoinStyle = .round
            path.stroke()
            "\(strip * 10)–\((strip + 1) * 10) s".draw(at: CGPoint(x: box.minX, y: box.maxY + 2), withAttributes: body)
        }
        let note = "Recorded by \(source), for your own information. It is not a medical "
            + "device and cannot detect a heart attack. If you feel unwell, call emergency services."
        note.draw(in: CGRect(x: margin, y: page.height - margin - 14, width: page.width - 2 * margin, height: 30), withAttributes: body)
    }

    private static func grid(_ box: CGRect, context: CGContext) {
        context.saveGState()
        for (step, alpha, width) in [(1 * mm, 0.18, 0.25), (5 * mm, 0.45, 0.5)] as [(CGFloat, CGFloat, CGFloat)] {
            UIColor.systemRed.withAlphaComponent(alpha).setStroke()
            context.setLineWidth(width)
            var x = box.minX
            while x <= box.maxX + 0.1 {
                context.move(to: CGPoint(x: x, y: box.minY)); context.addLine(to: CGPoint(x: x, y: box.maxY))
                x += step
            }
            var y = box.minY
            while y <= box.maxY + 0.1 {
                context.move(to: CGPoint(x: box.minX, y: y)); context.addLine(to: CGPoint(x: box.maxX, y: y))
                y += step
            }
            context.strokePath()
        }
        context.restoreGState()
    }
}
