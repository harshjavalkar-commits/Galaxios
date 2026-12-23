import EventKit
import UIKit

/// What's next in Calendar and Reminders, for the watch.
@MainActor
final class AgendaService: ObservableObject {
    @Published private(set) var isOn = UserDefaults.standard.bool(forKey: "agendaOn")
    @Published private(set) var isDenied = false
    private(set) var message: Data?
    var onUpdate: ((Data) -> Void)?

    private let store = EKEventStore()
    private var changes: NSObjectProtocol?
    private static let days = 3, mostEvents = 12, mostReminders = 12
    /** For the watch's own Calendar app. */
    private static let weekDays = 14, mostWeekEvents = 80

    init() {
        changes = NotificationCenter.default.addObserver(
            forName: .EKEventStoreChanged, object: nil, queue: .main
        ) { [weak self] _ in
            Task { @MainActor in await self?.refresh() }
        }
    }

    func set(on: Bool) async {
        isOn = on
        UserDefaults.standard.set(on, forKey: "agendaOn")
        isDenied = false
        message = nil
        guard on else { return }
        let events = (try? await store.requestFullAccessToEvents()) ?? false
        let reminders = (try? await store.requestFullAccessToReminders()) ?? false
        isDenied = !events && !reminders
        await refresh()
    }

    /// Tells the watch only when something is different.
    func refresh(always: Bool = false) async {
        guard isOn else { return }
        let events = events(), reminders = await reminders()
        let new = Message.agenda(events, reminders, week: week())
        guard always || new != message else { return }
        message = new
        onUpdate?(new)
    }

    /// The next two weeks, for the watch's own Calendar app: one row per occurrence.
    private func week() -> [Message.CalendarEvent] {
        guard EKEventStore.authorizationStatus(for: .event) == .fullAccess else { return [] }
        let end = Calendar.current.date(byAdding: .day, value: Self.weekDays, to: Calendar.current.startOfDay(for: .now))!
        let start = Calendar.current.startOfDay(for: .now)
        return store.events(matching: store.predicateForEvents(withStart: start, end: end, calendars: nil))
            .filter { event in
                event.status != .canceled
                    && event.attendees?.contains { $0.isCurrentUser && $0.participantStatus == .declined } != true
            }
            .sorted { $0.startDate < $1.startDate }
            .prefix(Self.mostWeekEvents)
            .map {
                let start = Int($0.startDate.timeIntervalSince1970)
                return Message.CalendarEvent(
                    id: "\($0.calendarItemIdentifier)@\(start)", title: Self.short($0.title), place: Self.short($0.location),
                    start: start, end: Int($0.endDate.timeIntervalSince1970), isAllDay: $0.isAllDay,
                    color: Self.rgb($0.calendar?.cgColor)
                )
            }
    }

    func complete(_ id: String) {
        guard let reminder = store.calendarItem(withIdentifier: id) as? EKReminder else { return }
        reminder.isCompleted = true
        try? store.save(reminder, commit: true)
    }

    /// Words from the watch, such as "call Omar tomorrow at 5". The date and time in them become
    /// when it's due. Returns what to show on the watch.
    func add(spoken text: String) -> String {
        guard EKEventStore.authorizationStatus(for: .reminder) == .fullAccess else {
            return "Galaxios may not add reminders. On the iPhone, turn on Calendar and Reminders in Galaxios."
        }
        let (title, due) = Self.reminder(from: text)
        guard !title.isEmpty else { return "That had nothing to remind you of." }
        let reminder = EKReminder(eventStore: store)
        reminder.title = title
        reminder.calendar = store.defaultCalendarForNewReminders()
        if let due {
            reminder.dueDateComponents = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: due)
            reminder.addAlarm(EKAlarm(absoluteDate: due))
        }
        do {
            try store.save(reminder, commit: true)
        } catch {
            return "The iPhone couldn't add it."
        }
        Task { await refresh() }
        guard let due else { return "Added \u{201C}\(title)\u{201D} to Reminders." }
        let calendar = Calendar.current
        let when = calendar.isDateInToday(due) ? "today" : calendar.isDateInTomorrow(due) ? "tomorrow"
            : due.formatted(.dateTime.weekday(.wide).day().month(.wide))
        return "Added \u{201C}\(title)\u{201D}, \(when) at \(due.formatted(date: .omitted, time: .shortened))."
    }

    /// The title without "remind me to" and without the date, and the date.
    nonisolated static func reminder(from text: String) -> (title: String, due: Date?) {
        var words = text.trimmingCharacters(in: .whitespacesAndNewlines)
        for start in ["remind me to ", "remind me ", "remember to ", "don't forget to "]
        where words.lowercased().hasPrefix(start) {
            words = String(words.dropFirst(start.count))
            break
        }
        var due: Date?
        let detector = try? NSDataDetector(types: NSTextCheckingResult.CheckingType.date.rawValue)
        if let found = detector?.firstMatch(in: words, range: NSRange(words.startIndex..., in: words)),
           let date = found.date, let range = Range(found.range, in: words) {
            due = date
            words.removeSubrange(range)
            // "at 5" said after five o'clock means tomorrow
            if date < .now { due = Calendar.current.date(byAdding: .day, value: 1, to: date) }
        }
        var parts = words.split(separator: " ").map(String.init)
        let joining: Set<String> = ["at", "on", "by", "in", "for", "this"]
        while let last = parts.last, joining.contains(last.lowercased()) { parts.removeLast() }
        var title = parts.joined(separator: " ").trimmingCharacters(in: .punctuationCharacters.union(.whitespaces))
        if let first = title.first { title = first.uppercased() + title.dropFirst() }
        return (title, due)
    }

    private func events() -> [Message.Event] {
        guard EKEventStore.authorizationStatus(for: .event) == .fullAccess else { return [] }
        let end = Calendar.current.date(byAdding: .day, value: Self.days, to: .now)!
        return store.events(matching: store.predicateForEvents(withStart: .now, end: end, calendars: nil))
            .filter { event in
                // What was declined isn't coming up
                event.status != .canceled
                    && event.attendees?.contains { $0.isCurrentUser && $0.participantStatus == .declined } != true
            }
            .sorted { ($0.startDate, $0.isAllDay ? 0 : 1) < ($1.startDate, $1.isAllDay ? 0 : 1) }
            .prefix(Self.mostEvents)
            .map {
                Message.Event(
                    title: Self.short($0.title), place: Self.short($0.location),
                    start: Int($0.startDate.timeIntervalSince1970), end: Int($0.endDate.timeIntervalSince1970),
                    isAllDay: $0.isAllDay, color: Self.rgb($0.calendar?.cgColor)
                )
            }
    }

    private func reminders() async -> [Message.Reminder] {
        guard EKEventStore.authorizationStatus(for: .reminder) == .fullAccess else { return [] }
        // Until the end of tomorrow, and everything late
        let end = Calendar.current.date(byAdding: .day, value: 2, to: Calendar.current.startOfDay(for: .now))!
        let predicate = store.predicateForIncompleteReminders(withDueDateStarting: nil, ending: end, calendars: nil)
        return await withCheckedContinuation { continuation in
            store.fetchReminders(matching: predicate) { found in
                let rows = (found ?? []).map { reminder -> Message.Reminder in
                    let due = reminder.dueDateComponents.flatMap { Calendar.current.date(from: $0) }
                    return Message.Reminder(
                        id: reminder.calendarItemIdentifier, title: Self.short(reminder.title),
                        due: due.map { Int($0.timeIntervalSince1970) }, color: Self.rgb(reminder.calendar?.cgColor)
                    )
                }
                let sorted = rows.sorted { ($0.due ?? .max, $0.title) < ($1.due ?? .max, $1.title) }
                continuation.resume(returning: Array(sorted.prefix(Self.mostReminders)))
            }
        }
    }

    nonisolated private static func short(_ text: String?) -> String {
        let line = (text ?? "").split(whereSeparator: \.isNewline).first.map(String.init) ?? ""
        return line.count > 60 ? line.prefix(59) + "…" : line
    }

    nonisolated private static func rgb(_ color: CGColor?) -> Int {
        var (red, green, blue, alpha) = (CGFloat(0), CGFloat(0), CGFloat(0), CGFloat(0))
        guard let color, UIColor(cgColor: color).getRed(&red, green: &green, blue: &blue, alpha: &alpha) else { return 0x8E8E93 }
        func byte(_ value: CGFloat) -> Int { Int((min(max(value, 0), 1) * 255).rounded()) }
        return byte(red) << 16 | byte(green) << 8 | byte(blue)
    }
}
