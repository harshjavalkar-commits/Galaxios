import Foundation
import UIKit
import UserNotifications

/// Shortcuts to run from the watch, by their names in the Shortcuts app. iOS lets an app open
/// a shortcut only while it's on the screen; otherwise a notification asks for one tap, and
/// only that tap runs it.
@MainActor
final class ShortcutRunner: NSObject, ObservableObject {
    @Published var names: [String] {
        didSet {
            UserDefaults.standard.set(names, forKey: "watchShortcuts")
            onChange?()
        }
    }
    var onChange: (() -> Void)?

    override init() {
        names = UserDefaults.standard.stringArray(forKey: "watchShortcuts") ?? []
        super.init()
        // Here, at launch: a tap on the notification can be what starts the app
        UNUserNotificationCenter.current().delegate = self
    }

    var message: Data { Message.json("shortcuts", ["names": names]) }

    func add(_ name: String) {
        let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty, !names.contains(name) else { return }
        names.append(name)
    }

    /// Runs it now, or asks with a notification; returns what to tell the watch.
    func run(_ name: String) -> String {
        guard names.contains(name) else { return "“\(name)” isn't in Galaxios's list anymore." }
        if UIApplication.shared.applicationState == .active {
            open(name)
            return "Running “\(name)” on the iPhone."
        }
        let content = UNMutableNotificationContent()
        content.title = "Run “\(name)”"
        content.body = "From your watch. Tap to run it."
        content.sound = .default
        content.userInfo = ["shortcut": name]
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: Alerts.shortcut, content: content, trigger: nil))
        return "Tap the notification on the iPhone to run “\(name)”."
    }

    nonisolated static func url(for name: String) -> URL? {
        var components = URLComponents(string: "shortcuts://run-shortcut")
        components?.queryItems = [URLQueryItem(name: "name", value: name)]
        return components?.url
    }

    private func open(_ name: String) {
        guard let url = Self.url(for: name) else { return }
        UIApplication.shared.open(url)
    }
}

extension ShortcutRunner: UNUserNotificationCenterDelegate {
    /// Only a tap on that notification, and only soon after the watch asked.
    nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse
    ) async {
        let notification = response.notification
        guard response.actionIdentifier == UNNotificationDefaultActionIdentifier,
              let name = notification.request.content.userInfo["shortcut"] as? String,
              Date.now.timeIntervalSince(notification.date) < 300 else { return }
        await MainActor.run {
            if names.contains(name) { open(name) }
        }
    }

    /// While Galaxios is open the shortcut has already run; others show as banners, as before.
    nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter, willPresent notification: UNNotification
    ) async -> UNNotificationPresentationOptions {
        []
    }
}
