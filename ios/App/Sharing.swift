import Photos
import UIKit
import UniformTypeIdentifiers

/// Text and files between the iPhone and the watch. Only what someone sends: nothing is watched
/// or copied in the background. See Sharing.kt for the other side.
///
/// A file travels as "F", the length of a JSON header (2 bytes, little-endian), the header
/// ({"name", "type"}) and the bytes.
enum Sharing {
    /// Enough for photos, apps and watch faces. Larger ones would take many minutes over Bluetooth.
    static let largestFile = 16 * 1024 * 1024
    /// Photos are made this small on the long side: plenty for a watch, and quick to send.
    static let photoSide: CGFloat = 1600

    enum Failure: Error, CustomLocalizedStringResourceConvertible {
        case notNear, tooLarge
        var localizedStringResource: LocalizedStringResource {
            switch self {
            case .notNear: "Your watch isn't connected. Open Galaxios on it and try again."
            case .tooLarge: "That file is too large to send over Bluetooth. Files up to 16 MB can be sent."
            }
        }
    }

    static func fileMessage(name: String, type: String, data: Data) -> Data {
        let header = (try? JSONSerialization.data(withJSONObject: ["name": name, "type": type])) ?? Data("{}".utf8)
        var message = Data("F".utf8)
        message.append(little: UInt16(header.count))
        return message + header + data
    }

    static func parseFile(_ message: Data) -> (name: String, type: String, data: Data)? {
        let bytes = [UInt8](message)
        guard bytes.count >= 3, bytes[0] == UInt8(ascii: "F") else { return nil }
        let size = Int(bytes[1]) | Int(bytes[2]) << 8
        guard bytes.count >= 3 + size,
              let header = try? JSONSerialization.jsonObject(with: Data(bytes[3..<3 + size])) as? [String: Any]
        else { return nil }
        let name = (header["name"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "File"
        return (name.replacingOccurrences(of: "/", with: "_"), header["type"] as? String ?? "", Data(bytes[(3 + size)...]))
    }

    // MARK: Sending

    @MainActor
    static func send(text: String) throws {
        guard WatchLink.shared.send(Message.json("clip", ["text": text])) else { throw Failure.notNear }
    }

    /// Photos are made smaller first; anything else goes as it is.
    @MainActor
    static func send(file data: Data, name: String, type: UTType?) throws {
        var data = data, name = name
        var mime = type?.preferredMIMEType
            ?? (name.lowercased().hasSuffix(".apk") ? "application/vnd.android.package-archive" : "application/octet-stream")
        if type?.conforms(to: .image) == true, let jpeg = smallerPhoto(data) {
            data = jpeg
            mime = "image/jpeg"
            name = (name as NSString).deletingPathExtension + ".jpg"
        }
        guard data.count <= largestFile else { throw Failure.tooLarge }
        // Without waiting for an answer to each piece, as the camera picture: many times quicker
        guard WatchLink.shared.send(fileMessage(name: name, type: mime, data: data), fast: true) else { throw Failure.notNear }
    }

    static func smallerPhoto(_ data: Data) -> Data? {
        guard let image = UIImage(data: data) else { return nil }
        let scale = min(1, photoSide / max(image.size.width, image.size.height))
        let size = CGSize(width: (image.size.width * scale).rounded(), height: (image.size.height * scale).rounded())
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: size, format: format).image { _ in
            image.draw(in: CGRect(origin: .zero, size: size))
        }.jpegData(compressionQuality: 0.8)
    }

    // MARK: Receiving

    /// Text from the watch: on the clipboard, ready to paste.
    @MainActor
    static func receive(text: String) {
        UIPasteboard.general.string = text
        Alerts.show(Alerts.shared, title: "Copied from Watch", text: text, sound: .default)
    }

    /// Photos go to Photos, the rest to Galaxios in the Files app.
    @MainActor
    static func receive(file message: Data) {
        guard let file = parseFile(message) else { return }
        if file.type.hasPrefix("image/") || file.type.hasPrefix("video/") {
            let isVideo = file.type.hasPrefix("video/")
            PHPhotoLibrary.requestAuthorization(for: .addOnly) { status in
                guard status == .authorized else {
                    Task { @MainActor in saveToFiles(file.name, file.data) }
                    return
                }
                PHPhotoLibrary.shared().performChanges {
                    PHAssetCreationRequest.forAsset().addResource(with: isVideo ? .video : .photo, data: file.data, options: nil)
                }
            }
            Alerts.show(Alerts.shared, title: isVideo ? "Video from Watch" : "Photo from Watch", text: "Saved to Photos.")
        } else {
            saveToFiles(file.name, file.data)
        }
    }

    private static func saveToFiles(_ name: String, _ data: Data) {
        let folder = URL.documentsDirectory.appending(path: "From Watch")
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        var url = folder.appending(path: name)
        // Never over an earlier file of the same name
        var number = 2
        while FileManager.default.fileExists(atPath: url.path()) {
            let base = (name as NSString).deletingPathExtension, ext = (name as NSString).pathExtension
            url = folder.appending(path: ext.isEmpty ? "\(base) \(number)" : "\(base) \(number).\(ext)")
            number += 1
        }
        try? data.write(to: url)
        Alerts.show(Alerts.shared, title: "File from Watch", text: "\(url.lastPathComponent) is in Files > On My iPhone > Galaxios.")
    }
}

extension Sharing {
    /// Woken by Shortcuts, the app may need a few seconds to reach the watch again.
    @MainActor
    static func waitForWatch(seconds: Int = 8) async {
        for _ in 0..<seconds * 4 where WatchLink.shared.link != .connected {
            try? await Task.sleep(for: .milliseconds(250))
        }
    }
}
