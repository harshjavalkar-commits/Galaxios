import AVFoundation
import UserNotifications

/// Find My iPhone from the watch: a loud sound, also when the iPhone is silent, for a minute.
@MainActor
final class PhoneFinder: ObservableObject {
    @Published private(set) var isRinging = false
    var onChange: ((Bool) -> Void)?

    private var player: AVAudioPlayer?
    private var timeout: Task<Void, Never>?
    private static let notification = "find"

    func start() {
        guard !isRinging else { return }
        isRinging = true
        onChange?(true)
        Alerts.show(Self.notification, title: "Here I Am", text: "Your watch is looking for this iPhone.", sound: Self.sound)
        play()
        timeout = Task { [weak self] in
            try? await Task.sleep(for: .seconds(60))
            guard !Task.isCancelled else { return }
            self?.stop()
        }
    }

    func stop() {
        guard isRinging else { return }
        isRinging = false
        timeout?.cancel()
        player?.stop()
        player = nil
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        Alerts.remove(Self.notification)
        onChange?(false)
    }

    private func play() {
        let session = AVAudioSession.sharedInstance()
        do {
            // Playback ignores the silent switch
            try session.setCategory(.playback)
            try session.setActive(true)
        } catch {
            // In the background iOS may not let it interrupt another app's sound, but joining in works
            try? session.setCategory(.playback, options: .mixWithOthers)
            try? session.setActive(true)
        }
        try? session.overrideOutputAudioPort(.none)
        player = try? AVAudioPlayer(data: Self.tone())
        player?.numberOfLoops = -1
        player?.volume = 1
        player?.play()
    }

    // MARK: The sound

    private static let soundFile = "find-iphone.wav"

    /// The notification plays it on its own, in case iOS doesn't let the app make sounds.
    private static let sound: UNNotificationSound = {
        let folder = URL.libraryDirectory.appending(path: "Sounds")
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        do {
            try tone(repeats: 12).write(to: folder.appending(path: soundFile))
            return UNNotificationSound(named: UNNotificationSoundName(soundFile))
        } catch {
            return .default
        }
    }()

    /// Three bright pings and a pause, two seconds in all, as a WAV file.
    static func tone(repeats: Int = 1) -> Data {
        let rate = 22_050.0
        let one = (0..<Int(rate * 2)).map { index -> Int16 in
            let time = Double(index) / rate
            let ping = time.truncatingRemainder(dividingBy: 0.35)
            guard time < 1.05 else { return 0 }
            let envelope = min(ping / 0.004, 1) * exp(-ping * 9)
            let wave = sin(2 * .pi * 1760 * time) * 0.6 + sin(2 * .pi * 2637 * time) * 0.4
            return Int16(wave * envelope * 32_000)
        }
        let samples = (0..<repeats).flatMap { _ in one }
        let size = UInt32(samples.count * 2)
        var data = Data("RIFF".utf8)
        data.append(little: size + 36)
        data += Data("WAVEfmt ".utf8)
        data.append(little: UInt32(16))
        data.append(little: UInt16(1))
        data.append(little: UInt16(1))
        data.append(little: UInt32(rate))
        data.append(little: UInt32(rate * 2))
        data.append(little: UInt16(2))
        data.append(little: UInt16(16))
        data += Data("data".utf8)
        data.append(little: size)
        samples.withUnsafeBytes { data.append(contentsOf: $0) }
        return data
    }
}

/// Notifications from this app.
enum Alerts {
    static let camera = "camera", battery = "battery", goal = "goal", shared = "shared", shortcut = "shortcut",
        leftBehind = "leftBehind"

    static func show(
        _ id: String, title: String, text: String, sound: UNNotificationSound = .default, after seconds: Double? = nil
    ) {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = text
        content.sound = sound
        let trigger = seconds.map { UNTimeIntervalNotificationTrigger(timeInterval: $0, repeats: false) }
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: id, content: content, trigger: trigger))
    }

    /// Takes it away, also before it shows.
    static func cancel(_ id: String) {
        UNUserNotificationCenter.current().removePendingNotificationRequests(withIdentifiers: [id])
        remove(id)
    }

    static func remove(_ id: String) {
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [id])
    }

    static func ask() async -> Bool {
        (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])) ?? false
    }

    static func areAllowed() async -> Bool {
        await UNUserNotificationCenter.current().notificationSettings().authorizationStatus == .authorized
    }
}
