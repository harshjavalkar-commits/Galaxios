import CoreLocation
import Foundation

/// The weather for the watch, from Open-Meteo: free, and without an account. Apple's WeatherKit
/// needs a paid developer account. Only an approximate location is sent.
@MainActor
final class WeatherService: NSObject, ObservableObject {
    enum Problem: Equatable { case notAllowed, noLocation, noConnection }

    @Published private(set) var isOn = UserDefaults.standard.bool(forKey: "weatherOn")
    @Published private(set) var problem: Problem?
    private(set) var message: Data? = UserDefaults.standard.data(forKey: "weatherMessage")
    private var updatedAt = UserDefaults.standard.object(forKey: "weatherAt") as? Date ?? .distantPast
    var onUpdate: ((Data) -> Void)?

    private let locations = CLLocationManager()
    private var isLoading = false

    override init() {
        super.init()
        locations.delegate = self
        locations.desiredAccuracy = kCLLocationAccuracyKilometer
    }

    func set(on: Bool) {
        isOn = on
        UserDefaults.standard.set(on, forKey: "weatherOn")
        problem = nil
        if on {
            if locations.authorizationStatus == .notDetermined {
                locations.requestWhenInUseAuthorization()
            } else {
                refresh(olderThan: 0)
            }
        } else {
            message = nil
            updatedAt = .distantPast
            UserDefaults.standard.removeObject(forKey: "weatherMessage")
            UserDefaults.standard.removeObject(forKey: "weatherAt")
            UserDefaults.standard.removeObject(forKey: "weatherPlace")
        }
    }

    func refresh(olderThan age: TimeInterval) {
        guard isOn, !isLoading, -updatedAt.timeIntervalSinceNow >= age else { return }
        switch locations.authorizationStatus {
        case .authorizedWhenInUse, .authorizedAlways:
            isLoading = true
            // In the background iOS gives no new location, but usually the last one
            locations.requestLocation()
        case .denied, .restricted: problem = .notAllowed
        default: break
        }
    }

    private struct Place: Codable { var latitude: Double, longitude: Double, name: String }

    private func load(near location: CLLocation?) async {
        defer { isLoading = false }
        let saved = UserDefaults.standard.data(forKey: "weatherPlace")
            .flatMap { try? JSONDecoder().decode(Place.self, from: $0) }
        var place: Place
        if let location {
            // Two decimals are about a kilometre: enough for the weather, and not an address
            func rounded(_ value: Double) -> Double { (value * 100).rounded() / 100 }
            place = Place(
                latitude: rounded(location.coordinate.latitude), longitude: rounded(location.coordinate.longitude), name: ""
            )
            let found = try? await CLGeocoder().reverseGeocodeLocation(location).first
            place.name = found?.locality ?? found?.administrativeArea ?? saved?.name ?? ""
        } else if let saved {
            place = saved
        } else {
            problem = .noLocation
            return
        }
        UserDefaults.standard.set(try? JSONEncoder().encode(place), forKey: "weatherPlace")
        do {
            let url = Self.url(latitude: place.latitude, longitude: place.longitude, celsius: Self.usesCelsius)
            let (data, _) = try await URLSession.shared.data(from: url)
            guard isOn else { return }
            let forecast = try Self.forecast(from: data)
            let message = Message.weather(forecast, place: place.name)
            self.message = message
            updatedAt = .now
            UserDefaults.standard.set(message, forKey: "weatherMessage")
            UserDefaults.standard.set(updatedAt, forKey: "weatherAt")
            problem = nil
            onUpdate?(message)
        } catch {
            problem = .noConnection
        }
    }

    private static var usesCelsius: Bool { UnitTemperature(forLocale: .current) == .celsius }

    static func url(latitude: Double, longitude: Double, celsius: Bool) -> URL {
        var parts = URLComponents(string: "https://api.open-meteo.com/v1/forecast")!
        parts.queryItems = [
            URLQueryItem(name: "latitude", value: String(format: "%.2f", latitude)),
            URLQueryItem(name: "longitude", value: String(format: "%.2f", longitude)),
            URLQueryItem(name: "current", value: "temperature_2m,apparent_temperature,weather_code,is_day"),
            URLQueryItem(name: "hourly", value: "temperature_2m,weather_code,is_day"),
            URLQueryItem(name: "daily", value: "weather_code,temperature_2m_max,temperature_2m_min"),
            URLQueryItem(name: "forecast_days", value: "5"),
            URLQueryItem(name: "timeformat", value: "unixtime"),
            URLQueryItem(name: "timezone", value: "auto"),
            URLQueryItem(name: "temperature_unit", value: celsius ? "celsius" : "fahrenheit")
        ]
        return parts.url!
    }

    private struct Response: Decodable {
        struct Current: Decodable {
            var time: Int, temperature_2m: Double, apparent_temperature: Double, weather_code: Int, is_day: Int
        }
        struct Hourly: Decodable {
            var time: [Int], temperature_2m: [Double], weather_code: [Int], is_day: [Int]
        }
        struct Daily: Decodable {
            var time: [Int], weather_code: [Int], temperature_2m_max: [Double], temperature_2m_min: [Double]
        }
        var current: Current, hourly: Hourly, daily: Daily
    }

    /// The next day by the hour: the watch goes on with it when the iPhone isn't there.
    static func forecast(from data: Data) throws -> Forecast {
        let response = try JSONDecoder().decode(Response.self, from: data)
        let now = response.current, hourly = response.hourly, daily = response.daily
        func whole(_ value: Double) -> Int { Int(value.rounded()) }
        let hours = hourly.time.indices.filter { hourly.time[$0] > now.time - 3600 }.prefix(24).map {
            Forecast.Hour(
                time: hourly.time[$0], temperature: whole(hourly.temperature_2m[$0]),
                code: hourly.weather_code[$0], isDay: hourly.is_day[$0] == 1
            )
        }
        let days = daily.time.indices.map {
            Forecast.Day(
                time: daily.time[$0], code: daily.weather_code[$0],
                high: whole(daily.temperature_2m_max[$0]), low: whole(daily.temperature_2m_min[$0])
            )
        }
        return Forecast(
            at: now.time, temperature: whole(now.temperature_2m), feelsLike: whole(now.apparent_temperature),
            code: now.weather_code, isDay: now.is_day == 1, high: days.first?.high ?? whole(now.temperature_2m),
            low: days.first?.low ?? whole(now.temperature_2m), hours: Array(hours), days: days
        )
    }
}

extension WeatherService: @preconcurrency CLLocationManagerDelegate {
    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        if isOn { refresh(olderThan: updatedAt == .distantPast ? 0 : 1800) }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        Task { await load(near: locations.last) }
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        Task { await load(near: manager.location) }
    }
}
