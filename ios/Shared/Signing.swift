import Foundation

/// What this copy of the app was really signed with. Sideloading tools rename app groups and may
/// leave capabilities out, so the names in the project can't be trusted at runtime.
enum Signing {
    static let declaredGroup = "group.com.watchbridge.companion"

    /// The entitlements in the provisioning profile; nil in the simulator.
    private static let entitlements: [String: Any]? = {
        guard let url = Bundle.main.url(forResource: "embedded", withExtension: "mobileprovision"),
              let data = try? Data(contentsOf: url) else { return nil }
        return entitlements(inProfile: data)
    }()

    /// The profile is a signed container with a property list inside.
    static func entitlements(inProfile data: Data) -> [String: Any]? {
        guard let start = data.range(of: Data("<?xml".utf8)),
              let end = data.range(of: Data("</plist>".utf8), in: start.lowerBound..<data.endIndex),
              let plist = try? PropertyListSerialization.propertyList(
                from: data.subdata(in: start.lowerBound..<end.upperBound), format: nil
              ) as? [String: Any]
        else { return nil }
        return plist["Entitlements"] as? [String: Any]
    }

    /// Storage shared by the app and its widget; nil if the signature has no working app group.
    static let groupContainer: URL? = {
        let signed = entitlements?["com.apple.security.application-groups"] as? [String] ?? []
        let altStore = Bundle.main.object(forInfoDictionaryKey: "ALTAppGroups") as? [String] ?? []
        return candidates(signed + altStore).lazy.compactMap {
            FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: $0)
        }.first
    }()

    /// Tools add their team to the group's name, and some give the app and the widget an extra
    /// group each. Both must pick the same one: the shortest is the one they share.
    static func candidates(_ groups: [String]) -> [String] {
        groups.filter { $0.contains(declaredGroup) }.sorted { ($0.count, $0) < ($1.count, $1) } + [declaredGroup]
    }

    /// False only when the signature certainly lacks Apple Health.
    static var allowsHealthKit: Bool {
        guard let entitlements else { return true }
        return entitlements["com.apple.developer.healthkit"] as? Bool == true
    }
}
