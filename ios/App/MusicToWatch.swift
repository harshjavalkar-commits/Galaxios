import Network
import SwiftUI
import UniformTypeIdentifiers

/// Songs from Files to the watch's Music app. Bluetooth would take minutes a song, so the
/// iPhone serves them on the Wi-Fi and the watch fetches them, with a one-time address.
@MainActor
final class MusicToWatch: ObservableObject {
    enum State: Equatable {
        case idle
        case waiting
        case sending(index: Int, count: Int, name: String, fraction: Double)
        case finished(Int)
        case failed(String)
    }

    @Published private(set) var state: State = .idle
    private var server: FileServer?
    private var timeout: Task<Void, Never>?

    var isBusy: Bool {
        switch state {
        case .waiting, .sending: true
        default: false
        }
    }

    func send(_ picked: [URL], link: WatchLink) {
        stop()
        guard let address = Self.wifiAddress() else {
            state = .failed("Your iPhone isn't on Wi-Fi. Join the same Wi-Fi as your watch and try again.")
            return
        }
        // Copies, as Files lends the originals only while they're being picked
        let folder = FileManager.default.temporaryDirectory.appending(path: "ToWatch", directoryHint: .isDirectory)
        try? FileManager.default.removeItem(at: folder)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let files: [URL] = picked.compactMap { url in
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            let copy = folder.appending(path: url.lastPathComponent)
            return (try? FileManager.default.copyItem(at: url, to: copy)) != nil ? copy : nil
        }
        guard !files.isEmpty else {
            state = .failed("Those files couldn't be read.")
            return
        }
        do {
            let server = try FileServer(files: files)
            self.server = server
            state = .waiting
            server.start { [weak self] port in
                Task { @MainActor in
                    guard let self else { return }
                    let list: [[String: Any]] = files.enumerated().map { index, file in
                        [
                            "url": "http://\(address):\(port)/\(server.token)/\(index)",
                            "name": file.lastPathComponent,
                            "size": (try? file.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
                        ]
                    }
                    if !link.send(Message.json("music", ["files": list])) {
                        self.state = .failed("The watch isn't connected.")
                        self.stop()
                    }
                }
            }
            timeout = Task { [weak self] in
                try? await Task.sleep(for: .seconds(30 * 60))
                guard !Task.isCancelled else { return }
                self?.stop()
            }
        } catch {
            state = .failed("Couldn't start sending: \(error.localizedDescription)")
        }
    }

    /// From the watch.
    func progress(_ json: [String: Any]) {
        state = .sending(
            index: json["i"] as? Int ?? 0, count: json["n"] as? Int ?? 1,
            name: json["name"] as? String ?? "", fraction: json["f"] as? Double ?? 0
        )
    }

    func done(_ json: [String: Any]) {
        if json["ok"] as? Bool == true {
            state = .finished(json["count"] as? Int ?? 0)
        } else {
            state = .failed(json["error"] as? String ?? "The watch couldn't get the songs.")
        }
        stop(keepState: true)
    }

    func stop(keepState: Bool = false) {
        server?.stop()
        server = nil
        timeout?.cancel()
        if !keepState, isBusy { state = .idle }
        try? FileManager.default.removeItem(at: FileManager.default.temporaryDirectory.appending(path: "ToWatch"))
    }

    /// The iPhone's address on the Wi-Fi.
    nonisolated static func wifiAddress() -> String? {
        var list: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&list) == 0, let first = list else { return nil }
        defer { freeifaddrs(list) }
        for pointer in sequence(first: first, next: { $0.pointee.ifa_next }) {
            let entry = pointer.pointee
            guard String(cString: entry.ifa_name) == "en0", let address = entry.ifa_addr,
                  address.pointee.sa_family == UInt8(AF_INET) else { continue }
            var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            if getnameinfo(address, socklen_t(address.pointee.sa_len), &host, socklen_t(host.count), nil, 0, NI_NUMERICHOST) == 0 {
                return String(cString: host)
            }
        }
        return nil
    }
}

/// A tiny web server for a few files, each at /token/index, while the page is open.
final class FileServer: @unchecked Sendable {
    let token = UUID().uuidString
    private let files: [URL]
    private let listener: NWListener
    private let queue = DispatchQueue(label: "FileServer")

    init(files: [URL]) throws {
        self.files = files
        listener = try NWListener(using: .tcp, on: .any)
    }

    func start(ready: @escaping (UInt16) -> Void) {
        listener.stateUpdateHandler = { [weak self] state in
            if case .ready = state, let port = self?.listener.port?.rawValue { ready(port) }
        }
        listener.newConnectionHandler = { [weak self] connection in self?.serve(connection) }
        listener.start(queue: queue)
    }

    func stop() { listener.cancel() }

    private func serve(_ connection: NWConnection) {
        connection.start(queue: queue)
        connection.receive(minimumIncompleteLength: 1, maximumLength: 8192) { [weak self] data, _, _, _ in
            guard let self, let data, let request = String(data: data, encoding: .utf8),
                  let line = request.split(separator: "\r\n").first else {
                connection.cancel()
                return
            }
            let parts = line.split(separator: " ")
            let path = parts.count > 1 ? parts[1].split(separator: "/") : []
            guard parts.first == "GET", path.count == 2, path[0] == self.token,
                  let index = Int(path[1]), self.files.indices.contains(index),
                  let handle = try? FileHandle(forReadingFrom: self.files[index]) else {
                connection.send(content: Data("HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\n".utf8), completion: .contentProcessed { _ in
                    connection.cancel()
                })
                return
            }
            let size = (try? self.files[index].resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
            let header = "HTTP/1.1 200 OK\r\nContent-Length: \(size)\r\nContent-Type: application/octet-stream\r\nConnection: close\r\n\r\n"
            connection.send(content: Data(header.utf8), completion: .contentProcessed { _ in
                self.stream(handle, to: connection)
            })
        }
    }

    private func stream(_ handle: FileHandle, to connection: NWConnection) {
        let chunk = (try? handle.read(upToCount: 64 * 1024)) ?? nil
        guard let chunk, !chunk.isEmpty else {
            try? handle.close()
            connection.send(content: nil, contentContext: .finalMessage, isComplete: true, completion: .contentProcessed { _ in
                connection.cancel()
            })
            return
        }
        connection.send(content: chunk, completion: .contentProcessed { [weak self] error in
            if error != nil {
                try? handle.close()
                connection.cancel()
            } else {
                self?.stream(handle, to: connection)
            }
        })
    }
}

struct MusicToWatchView: View {
    @EnvironmentObject private var link: WatchLink
    @ObservedObject var music: MusicToWatch
    @State private var picking = false

    var body: some View {
        List {
            Section {
                Button("Choose Songs", systemImage: "music.note.list") { picking = true }
                    .disabled(music.isBusy || !link.canTalk)
                switch music.state {
                case .idle:
                    EmptyView()
                case .waiting:
                    HStack { Text("Waiting for the watch…"); Spacer(); ProgressView() }
                case .sending(let index, let count, let name, let fraction):
                    VStack(alignment: .leading, spacing: 6) {
                        Text("Song \(index + 1) of \(count)").font(.subheadline.weight(.semibold))
                        Text(name).font(.footnote).foregroundStyle(.secondary).lineLimit(1)
                        ProgressView(value: fraction)
                    }
                case .finished(let count):
                    Label("\(count) song\(count == 1 ? "" : "s") on your watch", systemImage: "checkmark.circle.fill")
                        .foregroundStyle(.green)
                case .failed(let problem):
                    Label(problem, systemImage: "exclamationmark.triangle.fill").foregroundStyle(.orange)
                }
                if music.isBusy {
                    Button("Stop", role: .destructive) { music.stop() }
                }
            } footer: {
                Text("Songs go over Wi-Fi: keep your iPhone and watch on the same Wi-Fi, and Galaxios open until they're done. They play in the watch's Music app. Songs from Apple Music are protected and can't be sent; files in the Files app can.")
            }
        }
        .navigationTitle("Music to Watch")
        .fileImporter(isPresented: $picking, allowedContentTypes: [.audio], allowsMultipleSelection: true) { result in
            if case .success(let urls) = result { music.send(urls, link: link) }
        }
    }
}
