import Foundation

/// Cuts a message into pieces that fit one Bluetooth packet, and joins them again. The first byte
/// of a piece says whether the message starts or ends with it. Must match Framing.kt.
enum Framing {
    private static let first: UInt8 = 1, last: UInt8 = 2

    static func split(_ message: Data, packetSize: Int) -> [Data] {
        let room = max(packetSize - 1, 1)
        let bytes = [UInt8](message)
        let count = max((bytes.count + room - 1) / room, 1)
        return (0..<count).map { index in
            let flags = (index == 0 ? first : 0) | (index == count - 1 ? last : 0)
            return Data([flags] + bytes[index * room..<min((index + 1) * room, bytes.count)])
        }
    }

    struct Joiner {
        private var buffer: Data?

        /// The whole message once its last piece is in.
        mutating func add(_ piece: Data) -> Data? {
            guard let flags = piece.first else { return nil }
            if flags & Framing.first != 0 { buffer = Data() }
            // Joined in the middle: wait for the next message
            guard buffer != nil else { return nil }
            buffer!.append(piece.dropFirst())
            guard flags & Framing.last != 0 else { return nil }
            defer { buffer = nil }
            return buffer
        }
    }
}
