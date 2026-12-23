import CoreLocation
import Foundation
import WidgetKit

/// The Islamic features, off unless turned on: the day's verse for the watch and the widgets, and
/// prayer times for the widgets, from the iPhone's approximate location.
@MainActor
final class FaithService: NSObject, ObservableObject {
    @Published private(set) var settings = FaithSettings.load()
    @Published private(set) var locationDenied = false
    var onVerse: ((Data) -> Void)?
    /// Turned off: the watch should forget the verse it has.
    var onVerseOff: (() -> Void)?

    private let locations = CLLocationManager()
    private var sentDay: String?
    private var isLoading = false

    override init() {
        super.init()
        locations.delegate = self
        locations.desiredAccuracy = kCLLocationAccuracyKilometer
    }

    /// For the watch, when it connects: today's verse, if it's on and already here.
    var message: Data? {
        guard settings.verseOn, let verse = DailyVerse.saved() else { return nil }
        return Self.message(verse)
    }

    static func message(_ verse: DailyVerse) -> Data {
        Message.json("verse", ["ar": verse.arabic, "en": verse.english, "ref": verse.reference, "day": verse.day])
    }

    func setVerse(_ on: Bool) {
        change { $0.verseOn = on }
        if on {
            Task { await refresh() }
        } else {
            sentDay = nil
            onVerseOff?()
        }
    }

    func setPrayers(_ on: Bool) {
        change { $0.prayersOn = on }
        if on { locate() }
    }

    func setMethod(_ method: PrayerMethod) { change { $0.method = method } }
    func setLaterAsr(_ on: Bool) { change { $0.laterAsr = on } }

    private func change(_ edit: (inout FaithSettings) -> Void) {
        var new = settings
        edit(&new)
        guard new != settings else { return }
        settings = new
        new.save()
        WidgetCenter.shared.reloadTimelines(ofKind: FaithSettings.verseKind)
        WidgetCenter.shared.reloadTimelines(ofKind: FaithSettings.prayersKind)
    }

    /// Once a day: a new verse for the watch and the widget. Where the iPhone is, for the times.
    func refresh() async {
        if settings.prayersOn { locate() }
        guard settings.verseOn, !isLoading else { return }
        let today = DailyVerse.dayKey(.now)
        guard sentDay != today else { return }
        isLoading = true
        defer { isLoading = false }
        guard let verse = await DailyVerse.today(), verse.day == today else { return }
        sentDay = today
        WidgetCenter.shared.reloadTimelines(ofKind: FaithSettings.verseKind)
        onVerse?(Self.message(verse))
    }

    private func locate() {
        switch locations.authorizationStatus {
        case .notDetermined: locations.requestWhenInUseAuthorization()
        case .authorizedWhenInUse, .authorizedAlways:
            locationDenied = false
            locations.requestLocation()
        default: locationDenied = true
        }
    }

    private func found(_ location: CLLocation) async {
        func rounded(_ value: Double) -> Double { (value * 100).rounded() / 100 }
        let (latitude, longitude) = (rounded(location.coordinate.latitude), rounded(location.coordinate.longitude))
        var place = settings.place
        if latitude != settings.latitude || longitude != settings.longitude || place.isEmpty {
            let found = try? await CLGeocoder().reverseGeocodeLocation(location).first
            place = found?.locality ?? found?.administrativeArea ?? place
        }
        change {
            $0.latitude = latitude
            $0.longitude = longitude
            $0.place = place
        }
    }
}

extension FaithService: CLLocationManagerDelegate {
    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        Task { @MainActor in if self.settings.prayersOn { self.locate() } }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateLocations found: [CLLocation]) {
        guard let location = found.last else { return }
        Task { @MainActor in await self.found(location) }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {}
}
