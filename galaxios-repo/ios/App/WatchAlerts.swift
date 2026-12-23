import Foundation

/// When the iPhone has something to say about the watch. iOS shows these on the watch too.
enum WatchAlert: Equatable {
    case lowBattery(Int), fullyCharged

    static let lowLevel = 20

    /// Only for the moment it happens, not for every report after it.
    static func of(_ old: WatchSnapshot?, _ new: WatchSnapshot) -> WatchAlert? {
        guard let before = old?.battery, let battery = new.battery else { return nil }
        if new.isCharging { return battery >= 100 && before < 100 ? .fullyCharged : nil }
        return battery <= lowLevel && before > lowLevel ? .lowBattery(battery) : nil
    }
}
