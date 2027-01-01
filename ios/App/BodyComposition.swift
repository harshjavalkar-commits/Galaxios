import Foundation
import UIKit

/// Height, weight, sex, and age used by Samsung's BIA sensor on the watch.
/// Stored locally so Body Composition works even when Apple Health is unavailable (e.g. SideStore).
struct BodyProfile: Codable, Equatable {
    var heightCm: Double
    var weightKg: Double
    var isMale: Bool
    var age: Int
    /// True only when the user explicitly edited and saved the profile by hand;
    /// otherwise fresh updates from Apple Health continue to flow to the watch.
    var manuallyEdited: Bool

    private static let key = "bodyProfile"

    enum CodingKeys: String, CodingKey {
        case heightCm, weightKg, isMale, age, manuallyEdited
    }

    var isValid: Bool { heightCm > 50 && weightKg > 20 && (5...120).contains(age) }

    var json: [String: Any] {
        ["h": heightCm, "w": weightKg, "male": isMale, "age": age]
    }

    var summaryText: String {
        let h = Int(heightCm.rounded())
        let w = weightKg.formatted(.number.precision(.fractionLength(1)))
        return "\(h) cm · \(w) kg · \(isMale ? "Male" : "Female") · \(age)y"
    }

    func hasSameMeasurements(as other: BodyProfile) -> Bool {
        abs(heightCm - other.heightCm) < 0.05 &&
        abs(weightKg - other.weightKg) < 0.05 &&
        isMale == other.isMale &&
        age == other.age
    }

    /// Prefers fresh Apple Health values whenever available, unless the user explicitly edited
    /// the profile by hand; falls back to the saved local profile when Health is unavailable.
    static func resolve(local: BodyProfile?, health: BodyProfile?) -> BodyProfile? {
        if let local, local.manuallyEdited { return local }
        if let health, health.isValid { return health }
        return local
    }

    static func load(from defaults: UserDefaults = .standard) -> BodyProfile? {
        guard let data = defaults.data(forKey: key),
              let decoded = try? JSONDecoder().decode(BodyProfile.self, from: data),
              decoded.isValid else { return nil }
        return decoded
    }

    func save(to defaults: UserDefaults = .standard) {
        guard isValid, let data = try? JSONEncoder().encode(self) else { return }
        defaults.set(data, forKey: Self.key)
    }

    init(heightCm: Double, weightKg: Double, isMale: Bool, age: Int, manuallyEdited: Bool = false) {
        self.heightCm = heightCm
        self.weightKg = weightKg
        self.isMale = isMale
        self.age = age
        self.manuallyEdited = manuallyEdited
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        heightCm = try c.decode(Double.self, forKey: .heightCm)
        weightKg = try c.decode(Double.self, forKey: .weightKg)
        isMale = try c.decode(Bool.self, forKey: .isMale)
        age = try c.decode(Int.self, forKey: .age)
        manuallyEdited = try c.decodeIfPresent(Bool.self, forKey: .manuallyEdited) ?? false
    }

    init?(dictionary: [String: Any], manuallyEdited: Bool = false) {
        guard let h = (dictionary["h"] as? NSNumber)?.doubleValue,
              let w = (dictionary["w"] as? NSNumber)?.doubleValue,
              h > 50, w > 20 else { return nil }
        self.heightCm = h
        self.weightKg = w
        self.isMale = (dictionary["male"] as? Bool) ?? true
        self.age = (dictionary["age"] as? NSNumber)?.intValue ?? 30
        self.manuallyEdited = manuallyEdited
    }

    init?(reading: WatchReading, manuallyEdited: Bool = false) {
        guard reading.kind == .body,
              let h = reading.value("height"), h > 50,
              let w = reading.value("weight"), w > 20 else { return nil }
        self.heightCm = h
        self.weightKg = w
        self.isMale = (reading.value("male").map { Int($0.rounded()) != 0 }) ?? true
        self.age = reading.value("age").map { Int($0.rounded()) } ?? 30
        self.manuallyEdited = manuallyEdited
    }
}

/// Reference range evaluation and Samsung-style C / I / D body composition breakdown.
struct BodyAnalysis: Equatable {
    enum RangeZone: String, Equatable {
        case low = "Low"
        case normal = "Standard"
        case high = "High"
    }

    enum BodyType: String, Equatable {
        case dShape = "D-Type · Athletic"
        case iShape = "I-Type · Balanced"
        case cShape = "C-Type · Higher Fat"

        var code: String {
            switch self {
            case .dShape: "D"
            case .iShape: "I"
            case .cShape: "C"
            }
        }

        var explanation: String {
            switch self {
            case .dShape: "Strong skeletal muscle relative to body fat."
            case .iShape: "Weight, skeletal muscle, and body fat are balanced."
            case .cShape: "Body fat is elevated relative to skeletal muscle."
            }
        }
    }

    struct MetricRange: Equatable {
        let low: Double
        let high: Double
        let scaleMin: Double
        let scaleMax: Double

        func zone(_ value: Double) -> RangeZone {
            if value < low { return .low }
            if value > high { return .high }
            return .normal
        }

        /// Maps [value] onto [0, 1] for a 3-segment Low | Standard | High gauge
        /// where [low] sits at 1/3 and [high] sits at 2/3.
        func barPosition(_ value: Double) -> Double {
            let third = 1.0 / 3.0
            if value <= scaleMin { return 0.02 }
            if value >= scaleMax { return 0.98 }
            if value < low {
                let frac = (value - scaleMin) / max(0.001, low - scaleMin)
                return min(third, max(0.02, frac * third))
            }
            if value <= high {
                let frac = (value - low) / max(0.001, high - low)
                return min(2 * third, max(third, third + frac * third))
            }
            let frac = (value - high) / max(0.001, scaleMax - high)
            return min(0.98, max(2 * third, 2 * third + frac * third))
        }
    }

    static let bmiRange = MetricRange(low: 18.5, high: 24.9, scaleMin: 14.0, scaleMax: 35.0)

    static func fatRange(isMale: Bool) -> MetricRange {
        isMale
            ? MetricRange(low: 10.0, high: 20.0, scaleMin: 4.0, scaleMax: 38.0)
            : MetricRange(low: 18.0, high: 28.0, scaleMin: 10.0, scaleMax: 44.0)
    }

    static func muscleRange(isMale: Bool) -> MetricRange {
        isMale
            ? MetricRange(low: 36.0, high: 45.0, scaleMin: 24.0, scaleMax: 56.0)
            : MetricRange(low: 28.0, high: 36.0, scaleMin: 18.0, scaleMax: 46.0)
    }

    static func waterRange(isMale: Bool) -> MetricRange {
        isMale
            ? MetricRange(low: 50.0, high: 65.0, scaleMin: 38.0, scaleMax: 75.0)
            : MetricRange(low: 45.0, high: 60.0, scaleMin: 34.0, scaleMax: 70.0)
    }

    static func bmi(heightCm: Double, weightKg: Double) -> Double? {
        guard heightCm > 50, weightKg > 10 else { return nil }
        let hm = heightCm / 100.0
        return (weightKg / (hm * hm) * 10.0).rounded() / 10.0
    }

    let date: Date
    let weightKg: Double
    let heightCm: Double?
    let isMale: Bool
    let age: Int?
    let bmi: Double?
    let fatPct: Double
    let fatMassKg: Double
    let muscleKg: Double?
    let musclePct: Double?
    let waterKg: Double?
    let waterPct: Double?
    let leanKg: Double
    let leanPct: Double
    let bmrKcal: Int?
    let impedanceOhm: Double?
    let phaseAngleDeg: Double?
    let bmiZone: RangeZone?
    let fatZone: RangeZone
    let muscleZone: RangeZone?
    let waterZone: RangeZone?
    let bodyType: BodyType

    init?(reading: WatchReading, fallbackProfile: BodyProfile? = nil) {
        guard reading.kind == .body, let fat = reading.value("fat"), fat > 0 else { return nil }
        let weight = reading.value("weight").flatMap { $0 > 10 ? $0 : nil }
            ?? fallbackProfile?.weightKg
            ?? 0
        guard weight > 10 else { return nil }
        let height = reading.value("height").flatMap { $0 > 50 ? $0 : nil } ?? fallbackProfile?.heightCm
        let male = reading.value("male").map { Int($0.rounded()) != 0 } ?? fallbackProfile?.isMale ?? true
        let ageVal = reading.value("age").map { Int($0.rounded()) }.flatMap { (5...120).contains($0) ? $0 : nil }
            ?? fallbackProfile?.age
        let bmiVal = reading.value("bmi").flatMap { (8...80).contains($0) ? $0 : nil }
            ?? height.flatMap { Self.bmi(heightCm: $0, weightKg: weight) }

        let fatMass = reading.value("fatMass").flatMap { $0 > 0 ? $0 : nil }
            ?? ((weight * fat / 100.0) * 10.0).rounded() / 10.0
        let muscle = reading.value("muscle").flatMap { $0 > 0 ? $0 : nil }
        let muscleRatio = reading.value("musclePct").flatMap { $0 > 0 ? $0 : nil }
            ?? muscle.map { (($0 / weight) * 1000.0).rounded() / 10.0 }
        let water = reading.value("water").flatMap { $0 > 0 ? $0 : nil }
        let waterRatio = water.map { (($0 / weight) * 1000.0).rounded() / 10.0 }
        let lean = reading.value("lean").flatMap { $0 > 0 ? $0 : nil }
            ?? ((weight - fatMass) * 10.0).rounded() / 10.0
        let leanRatio = reading.value("leanPct").flatMap { $0 > 0 ? $0 : nil }
            ?? ((lean / weight) * 1000.0).rounded() / 10.0
        let bmr = reading.value("bmr").flatMap { $0 > 0 ? Int($0.rounded()) : nil }
        let impedance = reading.value("impedance").flatMap { $0 > 0 ? $0 : nil }
        let phase = reading.value("phaseAngle").flatMap { $0 != 0 ? $0 : nil }

        let bmiZ = bmiVal.map { Self.bmiRange.zone($0) }
        let fatZ = Self.fatRange(isMale: male).zone(fat)
        let muscleZ = muscleRatio.map { Self.muscleRange(isMale: male).zone($0) }
        let waterZ = waterRatio.map { Self.waterRange(isMale: male).zone($0) }

        let type: BodyType
        if (muscleZ == .high && fatZ != .high) || (muscleZ == .normal && fatZ == .low) {
            type = .dShape
        } else if (fatZ == .high && muscleZ != .high) || (muscleZ == .low && fatZ != .low) {
            type = .cShape
        } else {
            type = .iShape
        }

        self.date = reading.date
        self.weightKg = weight
        self.heightCm = height
        self.isMale = male
        self.age = ageVal
        self.bmi = bmiVal
        self.fatPct = fat
        self.fatMassKg = fatMass
        self.muscleKg = muscle
        self.musclePct = muscleRatio
        self.waterKg = water
        self.waterPct = waterRatio
        self.leanKg = lean
        self.leanPct = leanRatio
        self.bmrKcal = bmr
        self.impedanceOhm = impedance
        self.phaseAngleDeg = phase
        self.bmiZone = bmiZ
        self.fatZone = fatZ
        self.muscleZone = muscleZ
        self.waterZone = waterZ
        self.bodyType = type
    }
}

/// Generates a printable A4 Body Composition PDF report saved to Documents/BodyComposition.
enum BodyReportPDF {
    static var folder: URL {
        let base = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        return base.appending(path: "BodyComposition", directoryHint: .isDirectory)
    }

    static func write(_ analysis: BodyAnalysis, previous: BodyAnalysis? = nil, watchName: String? = nil) -> URL? {
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let stamp = Self.stamp.string(from: analysis.date)
        let url = folder.appending(path: "Body Composition \(stamp).pdf")
        let page = CGRect(x: 0, y: 0, width: 595, height: 842) // A4 portrait

        let data = UIGraphicsPDFRenderer(bounds: page).pdfData { context in
            context.beginPage()
            draw(analysis, previous: previous, watchName: watchName, in: page, context: context.cgContext)
        }
        do {
            try data.write(to: url, options: .atomic)
            return url
        } catch {
            return nil
        }
    }

    private static func draw(
        _ a: BodyAnalysis, previous: BodyAnalysis?, watchName: String?, in page: CGRect, context: CGContext
    ) {
        let margin: CGFloat = 40
        let contentW = page.width - margin * 2
        var y: CGFloat = margin

        let titleAttr: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 20, weight: .bold)]
        let subAttr: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 11), .foregroundColor: UIColor.darkGray]
        let sectionAttr: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 13, weight: .semibold)]
        let labelAttr: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 11, weight: .medium), .foregroundColor: UIColor.darkGray]
        let valAttr: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 13, weight: .bold)]

        "Body Composition Report".draw(at: CGPoint(x: margin, y: y), withAttributes: titleAttr)
        y += 26

        var meta = [a.date.formatted(date: .long, time: .shortened)]
        if let watchName { meta.append(watchName) }
        if let h = a.heightCm {
            let sex = a.isMale ? "Male" : "Female"
            let ageStr = a.age.map { " · \($0)y" } ?? ""
            meta.append("\(Int(h.rounded())) cm · \(String(format: "%.1f", a.weightKg)) kg · \(sex)\(ageStr)")
        }
        meta.joined(separator: "   ·   ").draw(at: CGPoint(x: margin, y: y), withAttributes: subAttr)
        y += 28

        // Summary box
        let box = CGRect(x: margin, y: y, width: contentW, height: 84)
        context.setFillColor(UIColor(red: 0.94, green: 0.98, blue: 0.95, alpha: 1).cgColor)
        let path = UIBezierPath(roundedRect: box, cornerRadius: 10)
        context.addPath(path.cgPath)
        context.fillPath()

        String(format: "%.1f%% Body Fat", a.fatPct).draw(
            at: CGPoint(x: margin + 16, y: y + 14),
            withAttributes: [.font: UIFont.systemFont(ofSize: 22, weight: .bold), .foregroundColor: UIColor(red: 0.08, green: 0.50, blue: 0.24, alpha: 1)]
        )
        a.bodyType.rawValue.draw(
            at: CGPoint(x: margin + 16, y: y + 46),
            withAttributes: [.font: UIFont.systemFont(ofSize: 12, weight: .semibold), .foregroundColor: UIColor.black]
        )
        a.bodyType.explanation.draw(
            at: CGPoint(x: margin + 16, y: y + 63),
            withAttributes: subAttr
        )
        y += 104

        "Detailed Metrics".draw(at: CGPoint(x: margin, y: y), withAttributes: sectionAttr)
        y += 22

        func drawRow(
            _ title: String, primary: String, secondary: String?, delta: String?,
            zone: BodyAnalysis.RangeZone?, barPos: Double?
        ) {
            title.draw(at: CGPoint(x: margin, y: y), withAttributes: labelAttr)
            if let zone {
                let zColor: UIColor = switch zone {
                case .low: UIColor(red: 0.05, green: 0.45, blue: 0.78, alpha: 1)
                case .normal: UIColor(red: 0.08, green: 0.50, blue: 0.24, alpha: 1)
                case .high: UIColor(red: 0.80, green: 0.35, blue: 0.05, alpha: 1)
                }
                let zStr = zone.rawValue as NSString
                let zAttr: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 11, weight: .semibold), .foregroundColor: zColor]
                let zSize = zStr.size(withAttributes: zAttr)
                zStr.draw(at: CGPoint(x: page.width - margin - zSize.width, y: y), withAttributes: zAttr)
            }
            y += 17
            let line = [primary, secondary, delta].compactMap { $0 }.joined(separator: "   ·   ")
            line.draw(at: CGPoint(x: margin, y: y), withAttributes: valAttr)
            y += 20

            if let barPos {
                let barY = y + 3
                let barH: CGFloat = 6
                let gap: CGFloat = 4
                let segW = (contentW - gap * 2) / 3
                let colors = [
                    UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1),
                    UIColor(red: 0.13, green: 0.77, blue: 0.37, alpha: 1),
                    UIColor(red: 0.98, green: 0.57, blue: 0.24, alpha: 1)
                ]
                for i in 0..<3 {
                    let r = CGRect(x: margin + CGFloat(i) * (segW + gap), y: barY, width: segW, height: barH)
                    context.setFillColor(colors[i].cgColor)
                    context.addPath(UIBezierPath(roundedRect: r, cornerRadius: 3).cgPath)
                    context.fillPath()
                }
                let cx = margin + CGFloat(min(0.98, max(0.02, barPos))) * contentW
                context.setFillColor(UIColor.black.cgColor)
                context.fillEllipse(in: CGRect(x: cx - 5, y: barY - 2, width: 10, height: 10))
                context.setFillColor(UIColor.white.cgColor)
                context.fillEllipse(in: CGRect(x: cx - 3, y: barY, width: 6, height: 6))
                y += 20
            }

            context.setStrokeColor(UIColor(white: 0.9, alpha: 1).cgColor)
            context.setLineWidth(0.6)
            context.move(to: CGPoint(x: margin, y: y + 4))
            context.addLine(to: CGPoint(x: page.width - margin, y: y + 4))
            context.strokePath()
            y += 14
        }

        func fmtDelta(_ now: Double, _ prev: Double?, suffix: String) -> String? {
            guard let prev else { return nil }
            let d = now - prev
            guard abs(d) >= 0.05 else { return "0.0\(suffix) vs prev" }
            return String(format: "%+.1f%@ vs prev", d, suffix)
        }

        drawRow(
            "Weight & BMI",
            primary: String(format: "%.1f kg", a.weightKg),
            secondary: a.bmi.map { String(format: "BMI %.1f", $0) },
            delta: fmtDelta(a.weightKg, previous?.weightKg, suffix: " kg"),
            zone: a.bmiZone,
            barPos: a.bmi.map { BodyAnalysis.bmiRange.barPosition($0) }
        )
        if a.muscleKg != nil || a.musclePct != nil {
            drawRow(
                "Skeletal Muscle",
                primary: a.muscleKg.map { String(format: "%.1f kg", $0) } ?? String(format: "%.1f%%", a.musclePct ?? 0),
                secondary: a.muscleKg != nil ? a.musclePct.map { String(format: "%.1f%%", $0) } : nil,
                delta: a.muscleKg.flatMap { fmtDelta($0, previous?.muscleKg, suffix: " kg") },
                zone: a.muscleZone,
                barPos: a.musclePct.map { BodyAnalysis.muscleRange(isMale: a.isMale).barPosition($0) }
            )
        }
        drawRow(
            "Body Fat",
            primary: String(format: "%.1f kg", a.fatMassKg),
            secondary: String(format: "%.1f%%", a.fatPct),
            delta: fmtDelta(a.fatPct, previous?.fatPct, suffix: "%"),
            zone: a.fatZone,
            barPos: BodyAnalysis.fatRange(isMale: a.isMale).barPosition(a.fatPct)
        )
        if let water = a.waterKg {
            drawRow(
                "Total Body Water",
                primary: String(format: "%.1f kg", water),
                secondary: a.waterPct.map { String(format: "%.1f%%", $0) },
                delta: fmtDelta(water, previous?.waterKg, suffix: " kg"),
                zone: a.waterZone,
                barPos: a.waterPct.map { BodyAnalysis.waterRange(isMale: a.isMale).barPosition($0) }
            )
        }
        drawRow(
            "Fat-Free Mass",
            primary: String(format: "%.1f kg", a.leanKg),
            secondary: String(format: "%.1f%%", a.leanPct),
            delta: fmtDelta(a.leanKg, previous?.leanKg, suffix: " kg"),
            zone: nil, barPos: nil
        )
        if let bmr = a.bmrKcal {
            drawRow(
                "Basal Metabolic Rate (BMR)",
                primary: "\(bmr) kcal/day",
                secondary: nil, delta: nil, zone: nil, barPos: nil
            )
        }
        if let imp = a.impedanceOhm {
            drawRow(
                "Bioimpedance",
                primary: String(format: "%.1f Ω", imp),
                secondary: a.phaseAngleDeg.map { String(format: "Phase %.1f°", $0) },
                delta: nil, zone: nil, barPos: nil
            )
        }

        let note = "Measured with the Galaxy Watch BIA sensor via Galaxios Health. Reference ranges are for general wellness and fitness tracking only and are not a medical diagnosis."
        note.draw(
            in: CGRect(x: margin, y: page.height - margin - 34, width: contentW, height: 34),
            withAttributes: [.font: UIFont.systemFont(ofSize: 9.5), .foregroundColor: UIColor.gray]
        )
    }

    private static let stamp: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd 'at' HH.mm.ss"
        return f
    }()
}
