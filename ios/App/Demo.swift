#if DEBUG
import SwiftUI

/// Example data for screenshots: start the app with `-demo home`, `activity`, `steps`, `heart`, `ecg`, `details`,
/// `workouts`, `workout`, `graphs`, `records`, `routes`, `watch`, `settings`, `widget`
/// or `welcome`. Debug builds only.
enum Demo {
    private static let argument: String? = {
        let arguments = ProcessInfo.processInfo.arguments
        return arguments.firstIndex(of: "-demo").map { $0 + 1 < arguments.count ? arguments[$0 + 1] : "home" }
    }()

    static var isOn: Bool { argument != nil }

    static let details = WatchDetails(
        model: "SM-L310", android: "16", app: "0.1.5", freeMB: 16_200, totalMB: 25_000,
        uptimeS: 260_000, batteryC: 31.5
    )

    @MainActor static var screen: AnyView? {
        switch argument {
        case "steps": AnyView(NavigationStack { MetricView(metric: .steps) })
        case "heart": AnyView(NavigationStack { MetricView(metric: .heartRate) })
        case "activity": AnyView(NavigationStack { ActivityView(library: Companion.shared.library) })
        case "ecg": AnyView(NavigationStack { EcgView(readings: Companion.shared.readings) })
        case "details": AnyView(NavigationStack { WatchDetailsView() })
        case "workouts": AnyView(WorkoutsView())
        case "workout": AnyView(NavigationStack { WorkoutView(workout: workouts[0], library: Companion.shared.library) })
        case "graphs": AnyView(NavigationStack { WorkoutView(workout: workouts[0], library: Companion.shared.library) }
            .defaultScrollAnchor(.bottom))
        case "records": AnyView(NavigationStack { RecordsView(library: Companion.shared.library) })
        case "routes": AnyView(NavigationStack { HeatmapView(workouts: workouts) })
        case "watch": AnyView(ControlsView())
        case "settings": AnyView(ControlsView().defaultScrollAnchor(.bottom))
        case "widget": AnyView(widgets)
        case "welcome": AnyView(WelcomeView {})
        default: nil
        }
    }

    /// An ECG of a made-up heart at 64 BPM, and a blood oxygen reading.
    static var readings: [WatchReading] {
        let hz = 250.0
        func bump(_ t: Double, _ at: Double, _ width: Double, _ height: Double) -> Double {
            height * exp(-pow((t - at) / width, 2))
        }
        var trace = Data()
        for index in 0..<Int(30 * hz) {
            let t = (Double(index) / hz).truncatingRemainder(dividingBy: 60.0 / 64)
            let microvolts = bump(t, 0.18, 0.025, 110) + bump(t, 0.315, 0.008, -120) + bump(t, 0.34, 0.011, 1050)
                + bump(t, 0.367, 0.009, -240) + bump(t, 0.59, 0.045, 260)
            let bits = UInt16(bitPattern: Int16(microvolts))
            trace.append(contentsOf: [UInt8(bits & 0xff), UInt8(bits >> 8)])
        }
        let now = Date.now.timeIntervalSince1970
        var ecg = WatchReading([
            "id": "demo-ecg", "kind": "ecg", "at": now - 5400, "hr": 64.0, "rhythm": 1.0, "regularity": 96.0, "hz": hz,
            "trace": trace.base64EncodedString()
        ])!
        ecg.pdf = EcgPDF.write(ecg, name: nil)
        let oxygen = WatchReading(["id": "demo-oxygen", "kind": "oxygen", "at": now - 7200, "spo2": 97.0, "hr": 62.0])!
        return [ecg, oxygen]
    }

    /// The Home Screen widgets at their real size.
    @MainActor private static var widgets: some View {
        let charging = WatchSnapshot(battery: 64, isCharging: true, updatedAt: .now)
        let low = WatchSnapshot(battery: 14, updatedAt: .now.addingTimeInterval(-3 * 3600))
        func tile(_ content: some View) -> some View {
            content.padding(16)
                .frame(width: 158, height: 158)
                .background(.background, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
        }
        return VStack(spacing: 22) {
            HStack(spacing: 22) {
                tile(SmallBatteryView(watch: .example, now: .now))
                tile(SmallStepsView(steps: 6383, goal: 8000))
            }
            HStack(spacing: 22) {
                tile(SmallBatteryView(watch: charging, now: .now))
                tile(SmallBatteryView(watch: low, now: .now))
            }
            TrainingView(training: .example, now: .now)
                .padding(16)
                .frame(width: 338, height: 158)
                .background(.background, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color.teal.gradient)
    }

    /// Two weeks and a half with a walk in the morning and evening, and nights of about seven hours.
    static func archive() -> HealthArchive {
        let calendar = Calendar.current
        var records: [HealthRecord] = []
        func add(_ type: HealthType, _ date: Date, _ duration: Int, _ value: Double) {
            guard date < .now else { return }
            records.append(HealthRecord(
                id: 0, type: type, start: UInt32(date.timeIntervalSince1970),
                duration: UInt16(duration), value: Float(value)
            ))
        }
        let busyHours: [Int: Double] = [8: 1.0, 9: 0.5, 12: 0.6, 13: 0.4, 17: 0.9, 18: 1.2, 19: 0.4]
        for daysAgo in (0..<18).reversed() {
            let day = calendar.date(byAdding: .day, value: -daysAgo, to: calendar.startOfDay(for: .now))!
            add(.sleep, day.addingTimeInterval(-1800), 24_000 + daysAgo * 900 % 4000, 1)
            for hour in 0..<24 {
                let time = day.addingTimeInterval(Double(hour) * 3600 + 300)
                let awake = hour > 6 && hour < 23
                let busy = busyHours[hour] ?? (awake ? 0.15 : 0)
                let steps = busy * Double(1500 + (daysAgo * 37 + hour * 11) % 500)
                if steps > 0 {
                    add(.steps, time, 300, steps)
                    add(.distance, time, 300, steps * 0.74)
                    if busy > 0.5 { add(.floors, time, 300, 2) }
                }
                add(.calories, time, 300, 68 + steps * 0.04)
                add(.heartRate, time, 0, 56 + busy * 45 + Double((hour * 7) % 9))
                add(.heartRate, time.addingTimeInterval(1500), 0, 62 + busy * 60 + Double((hour * 5) % 11))
            }
        }
        records.sort { $0.start < $1.start }
        for index in records.indices { records[index].id = UInt32(index + 1) }
        var archive = HealthArchive(file: nil)
        _ = archive.add(records, upTo: UInt32(records.count))
        return archive
    }
}
#endif
