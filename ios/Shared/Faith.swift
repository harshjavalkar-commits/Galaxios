import Adhan
import Foundation

/// Islamic features: a verse from the Quran each day, and prayer times. Off until someone turns
/// them on in the app, so nobody gets them who didn't ask. The app writes these settings; the
/// widgets read them.
struct FaithSettings: Codable, Equatable {
    static let verseKind = "Verse"
    static let prayersKind = "Prayers"

    var verseOn = false
    var prayersOn = false
    var method: PrayerMethod = .suggested(region: Locale.current.region?.identifier)
    /// The later Asr of the Hanafi school.
    var laterAsr = false
    /// Rounded to about a kilometre: enough for prayer times, and not an address.
    var latitude: Double?
    var longitude: Double?
    var place = ""

    var coordinates: Coordinates? {
        guard let latitude, let longitude else { return nil }
        return Coordinates(latitude: latitude, longitude: longitude)
    }

    private static var file: URL? { Signing.groupContainer?.appending(path: "faith.json") }

    static func load() -> FaithSettings {
        guard let file, let data = try? Data(contentsOf: file),
              let settings = try? JSONDecoder().decode(FaithSettings.self, from: data) else { return FaithSettings() }
        return settings
    }

    func save() {
        guard let file = Self.file else { return }
        try? JSONEncoder().encode(self).write(to: file, options: .atomic)
    }
}

/// How the times are worked out: each region follows its own authority.
enum PrayerMethod: String, Codable, CaseIterable, Identifiable {
    case muslimWorldLeague, ummAlQura, dubai, qatar, kuwait, egyptian, karachi, turkey, singapore, tehran,
         northAmerica, moonsightingCommittee

    var id: String { rawValue }

    var name: String {
        switch self {
        case .muslimWorldLeague: "Muslim World League"
        case .ummAlQura: "Umm al-Qura, Makkah"
        case .dubai: "UAE"
        case .qatar: "Qatar"
        case .kuwait: "Kuwait"
        case .egyptian: "Egypt"
        case .karachi: "Karachi"
        case .turkey: "Türkiye (Diyanet)"
        case .singapore: "Singapore, Malaysia, Indonesia"
        case .tehran: "Tehran"
        case .northAmerica: "North America (ISNA)"
        case .moonsightingCommittee: "Moonsighting Committee"
        }
    }

    var parameters: CalculationParameters {
        switch self {
        case .muslimWorldLeague: CalculationMethod.muslimWorldLeague.params
        case .ummAlQura: CalculationMethod.ummAlQura.params
        case .dubai: CalculationMethod.dubai.params
        case .qatar: CalculationMethod.qatar.params
        case .kuwait: CalculationMethod.kuwait.params
        case .egyptian: CalculationMethod.egyptian.params
        case .karachi: CalculationMethod.karachi.params
        case .turkey: CalculationMethod.turkey.params
        case .singapore: CalculationMethod.singapore.params
        case .tehran: CalculationMethod.tehran.params
        case .northAmerica: CalculationMethod.northAmerica.params
        case .moonsightingCommittee: CalculationMethod.moonsightingCommittee.params
        }
    }

    /// A first choice from the iPhone's region; it can be changed.
    static func suggested(region: String?) -> PrayerMethod {
        switch region {
        case "AE": .dubai
        case "SA", "YE", "BH", "OM": .ummAlQura
        case "QA": .qatar
        case "KW": .kuwait
        case "EG", "SD", "LY", "SY", "LB", "IQ", "JO", "PS": .egyptian
        case "PK", "IN", "BD", "AF": .karachi
        case "TR": .turkey
        case "SG", "MY", "ID", "BN": .singapore
        case "IR": .tehran
        case "US", "CA": .northAmerica
        case "GB", "IE": .moonsightingCommittee
        default: .muslimWorldLeague
        }
    }
}

/// One day's prayer times, with sunrise.
struct PrayerDay {
    enum Name: String, CaseIterable {
        case fajr, sunrise, dhuhr, asr, maghrib, isha

        var title: String {
            switch self {
            case .fajr: "Fajr"
            case .sunrise: "Sunrise"
            case .dhuhr: "Dhuhr"
            case .asr: "Asr"
            case .maghrib: "Maghrib"
            case .isha: "Isha"
            }
        }

        var arabic: String {
            switch self {
            case .fajr: "الفجر"
            case .sunrise: "الشروق"
            case .dhuhr: "الظهر"
            case .asr: "العصر"
            case .maghrib: "المغرب"
            case .isha: "العشاء"
            }
        }

        var isPrayer: Bool { self != .sunrise }
    }

    struct Time: Hashable {
        var name: Name
        var date: Date
    }

    let times: [Time]

    init?(on day: Date, settings: FaithSettings, calendar: Calendar = .current) {
        guard let coordinates = settings.coordinates else { return nil }
        var parameters = settings.method.parameters
        parameters.madhab = settings.laterAsr ? .hanafi : .shafi
        let date = Calendar(identifier: .gregorian).dateComponents(in: calendar.timeZone, from: day)
        let components = DateComponents(year: date.year, month: date.month, day: date.day)
        guard let prayers = PrayerTimes(coordinates: coordinates, date: components, calculationParameters: parameters)
        else { return nil }
        times = [
            Time(name: .fajr, date: prayers.fajr), Time(name: .sunrise, date: prayers.sunrise),
            Time(name: .dhuhr, date: prayers.dhuhr), Time(name: .asr, date: prayers.asr),
            Time(name: .maghrib, date: prayers.maghrib), Time(name: .isha, date: prayers.isha)
        ]
    }

    /// The five prayers, without sunrise.
    var prayers: [Time] { times.filter { $0.name.isPrayer } }

    /// The next prayer after [now]: tomorrow's Fajr once Isha has passed.
    static func next(after now: Date, settings: FaithSettings, calendar: Calendar = .current) -> Time? {
        if let today = PrayerDay(on: now, settings: settings, calendar: calendar),
           let next = today.prayers.first(where: { $0.date > now }) {
            return next
        }
        guard let tomorrow = calendar.date(byAdding: .day, value: 1, to: now) else { return nil }
        return PrayerDay(on: tomorrow, settings: settings, calendar: calendar)?.prayers.first
    }
}

/// A verse from the Quran for each day, in Arabic and English. The text comes from AlQuran Cloud
/// (free, without an account), in the Uthmani script and the Saheeh International translation;
/// only which verse is chosen here.
struct DailyVerse: Codable, Equatable {
    static let verseKind = FaithSettings.verseKind

    var day: String
    var arabic: String
    var english: String
    var reference: String

    static let example = DailyVerse(
        day: "", arabic: "فَإِنَّ مَعَ ٱلْعُسْرِ يُسْرًا", english: "For indeed, with hardship [will be] ease.",
        reference: "Ash-Sharh 94:5"
    )

    /// Verses that stand on their own, one a day in turn.
    static let references = [
        "2:152", "2:153", "2:186", "2:201", "2:255", "2:286", "2:45", "2:156", "2:195", "2:261", "2:263",
        "3:8", "3:26", "3:31", "3:92", "3:134", "3:139", "3:159", "3:173", "3:185", "3:191", "3:200",
        "4:28", "4:36", "4:58", "4:110", "5:2", "6:59", "6:160", "6:162", "7:23", "7:31", "7:55", "7:56",
        "7:199", "8:2", "8:46", "9:51", "9:129", "10:57", "10:62", "11:6", "11:88", "11:115", "12:86",
        "12:87", "13:11", "13:28", "14:7", "14:34", "15:49", "16:18", "16:90", "16:97", "16:125",
        "16:128", "17:23", "17:24", "17:36", "17:37", "17:53", "17:80", "17:82", "18:10", "18:46",
        "20:25", "20:46", "20:114", "21:35", "21:87", "22:77", "23:1", "23:118", "24:35", "25:63",
        "25:74", "26:80", "27:62", "28:24", "28:77", "29:2", "29:45", "29:69", "30:21", "30:60", "31:14",
        "31:17", "31:18", "31:19", "32:16", "33:3", "33:21", "33:41", "33:70", "35:15", "36:58", "38:29",
        "39:9", "39:10", "39:36", "39:53", "40:44", "40:60", "41:30", "41:34", "42:19", "42:43", "47:7",
        "49:6", "49:10", "49:12", "49:13", "50:16", "50:18", "51:56", "52:48", "53:39", "54:17", "55:13",
        "55:27", "55:60", "57:22", "57:23", "58:11", "59:18", "61:2", "62:10", "63:9", "64:11", "64:16",
        "65:3", "65:7", "67:2", "67:14", "70:5", "71:10", "84:6", "87:14", "89:27", "91:9", "93:3",
        "93:4", "93:5", "94:5", "94:6", "94:7", "94:8", "95:4", "96:1", "97:3", "99:7", "110:3", "112:1"
    ]

    static func reference(for date: Date) -> String {
        let number = Calendar.current.ordinality(of: .day, in: .era, for: date) ?? 0
        return references[number % references.count]
    }

    static func dayKey(_ date: Date) -> String {
        let parts = Calendar.current.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", parts.year ?? 0, parts.month ?? 0, parts.day ?? 0)
    }

    private static var file: URL? { Signing.groupContainer?.appending(path: "verse.json") }

    static func saved() -> DailyVerse? {
        guard let file, let data = try? Data(contentsOf: file) else { return nil }
        return try? JSONDecoder().decode(DailyVerse.self, from: data)
    }

    func save() {
        guard let file = Self.file else { return }
        try? JSONEncoder().encode(self).write(to: file, options: .atomic)
    }

    /// Today's verse: the saved one if it's today's, else downloaded and saved.
    static func today(now: Date = .now) async -> DailyVerse? {
        let day = dayKey(now)
        if let saved = saved(), saved.day == day { return saved }
        let reference = reference(for: now)
        guard let url = URL(string: "https://api.alquran.cloud/v1/ayah/\(reference)/editions/quran-uthmani,en.sahih"),
              let response = try? await URLSession.shared.data(from: url),
              var verse = parse(response.0) else { return saved() }
        verse.day = day
        verse.save()
        return verse
    }

    static func parse(_ data: Data) -> DailyVerse? {
        guard let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let editions = json["data"] as? [[String: Any]] else { return nil }
        func text(_ edition: String) -> String? {
            editions.first { ($0["edition"] as? [String: Any])?["identifier"] as? String == edition }?["text"] as? String
        }
        guard let arabic = text("quran-uthmani"), let english = text("en.sahih"),
              let first = editions.first, let surah = first["surah"] as? [String: Any],
              let name = surah["englishName"] as? String, let number = surah["number"] as? Int,
              let ayah = first["numberInSurah"] as? Int else { return nil }
        return DailyVerse(day: "", arabic: arabic, english: english, reference: "\(name) \(number):\(ayah)")
    }
}
