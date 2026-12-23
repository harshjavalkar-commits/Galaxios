import AVFoundation
import Photos
import SwiftUI

/// The camera for the watch's live view: the watch sees the picture and presses the shutter.
@MainActor
final class RemoteCamera: NSObject, ObservableObject {
    enum State: Equatable { case off, starting, on, notAllowed, unavailable }

    @Published private(set) var state: State = .off
    @Published private(set) var lastPhoto: UIImage?
    @Published private(set) var flashes = 0
    @Published private(set) var isRecording = false
    /// Returns false while the last picture is still on its way to the watch.
    var canSendPreview: (() -> Bool)?
    var onPreview: ((Data) -> Void)?

    let session = AVCaptureSession()
    private let photos = AVCapturePhotoOutput()
    private let frames = AVCaptureVideoDataOutput()
    private let sound = AVCaptureAudioDataOutput()
    private let recorder = VideoRecorder()
    private var hasSound = false
    private let queue = DispatchQueue(label: "camera")
    private let previews = PreviewMaker()
    private var position: AVCaptureDevice.Position = .back

    func start() async {
        guard state == .off || state == .notAllowed else { return }
        state = .starting
        guard await AVCaptureDevice.requestAccess(for: .video) else {
            state = .notAllowed
            return
        }
        previews.recorder = recorder
        previews.send = { [weak self] jpeg in
            Task { @MainActor in
                guard let self, self.state == .on, self.canSendPreview?() == true else { return }
                self.onPreview?(jpeg)
            }
        }
        guard configure() else {
            state = .unavailable
            return
        }
        await run(true)
        state = .on
    }

    func stop() async {
        guard state != .off else { return }
        if isRecording { stopRecording() }
        state = .off
        await run(false)
    }

    private func run(_ on: Bool) async {
        let session = session
        await withCheckedContinuation { continuation in
            // Blocks for a moment, so not on the main queue
            queue.async {
                if on { session.startRunning() } else { session.stopRunning() }
                continuation.resume()
            }
        }
    }

    func flip() {
        position = position == .back ? .front : .back
        _ = configure()
    }

    private func configure() -> Bool {
        session.beginConfiguration()
        defer { session.commitConfiguration() }
        // Video in HD while recording; photos at the camera's full size otherwise
        session.sessionPreset = isRecording ? .high : .photo
        session.inputs.forEach(session.removeInput)
        guard let device = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: position),
              let input = try? AVCaptureDeviceInput(device: device), session.canAddInput(input) else { return false }
        session.addInput(input)
        if isRecording, hasSound, let microphone = AVCaptureDevice.default(for: .audio),
           let voice = try? AVCaptureDeviceInput(device: microphone), session.canAddInput(voice) {
            session.addInput(voice)
        }
        if session.outputs.isEmpty {
            frames.alwaysDiscardsLateVideoFrames = true
            frames.setSampleBufferDelegate(previews, queue: queue)
            guard session.canAddOutput(photos), session.canAddOutput(frames) else { return false }
            session.addOutput(photos)
            session.addOutput(frames)
        }
        if isRecording, hasSound, !session.outputs.contains(sound), session.canAddOutput(sound) {
            sound.setSampleBufferDelegate(recorder, queue: queue)
            session.addOutput(sound)
        } else if !isRecording, session.outputs.contains(sound) {
            session.removeOutput(sound)
        }
        for output in [photos, frames] as [AVCaptureOutput] {
            guard let connection = output.connection(with: .video) else { continue }
            if connection.isVideoRotationAngleSupported(90) { connection.videoRotationAngle = 90 }
            if connection.isVideoMirroringSupported {
                connection.automaticallyAdjustsVideoMirroring = false
                connection.isVideoMirrored = position == .front
            }
        }
        return true
    }

    func takePhoto() {
        guard state == .on else { return }
        photos.capturePhoto(with: AVCapturePhotoSettings(), delegate: self)
    }

    /// Video with sound, if the microphone is allowed; saved to Photos when it stops.
    func startRecording() async {
        guard state == .on, !isRecording else { return }
        hasSound = await AVCaptureDevice.requestAccess(for: .audio)
        isRecording = true
        _ = configure()
        let recorder = recorder
        queue.async { recorder.start() }
    }

    func stopRecording() {
        guard isRecording else { return }
        isRecording = false
        let recorder = recorder
        queue.async {
            recorder.stop { url in
                guard let url else { return }
                PHPhotoLibrary.requestAuthorization(for: .addOnly) { status in
                    guard status == .authorized else { return }
                    PHPhotoLibrary.shared().performChanges {
                        let options = PHAssetResourceCreationOptions()
                        options.shouldMoveFile = true
                        PHAssetCreationRequest.forAsset().addResource(with: .video, fileURL: url, options: options)
                    }
                }
            }
        }
        _ = configure()
    }
}

extension RemoteCamera: AVCapturePhotoCaptureDelegate {
    nonisolated func photoOutput(
        _ output: AVCapturePhotoOutput, willCapturePhotoFor resolvedSettings: AVCaptureResolvedPhotoSettings
    ) {
        Task { @MainActor in self.flashes += 1 }
    }

    nonisolated func photoOutput(
        _ output: AVCapturePhotoOutput, didFinishProcessingPhoto photo: AVCapturePhoto, error: Error?
    ) {
        guard let data = photo.fileDataRepresentation() else { return }
        PHPhotoLibrary.requestAuthorization(for: .addOnly) { status in
            guard status == .authorized else { return }
            PHPhotoLibrary.shared().performChanges {
                PHAssetCreationRequest.forAsset().addResource(with: .photo, data: data, options: nil)
            }
        }
        let small = UIImage(data: data)?.preparingThumbnail(of: CGSize(width: 180, height: 240))
        Task { @MainActor in self.lastPhoto = small }
    }
}

/// Makes the small pictures for the watch, on the camera's queue.
private final class PreviewMaker: NSObject, AVCaptureVideoDataOutputSampleBufferDelegate {
    var send: ((Data) -> Void)?
    var recorder: VideoRecorder?
    private let context = CIContext()
    private var last = Date.distantPast
    private static let side = 216.0

    func captureOutput(_ output: AVCaptureOutput, didOutput buffer: CMSampleBuffer, from connection: AVCaptureConnection) {
        recorder?.append(video: buffer)
        // Bluetooth carries a few of these per second
        guard -last.timeIntervalSinceNow > 0.12, let pixels = CMSampleBufferGetImageBuffer(buffer) else { return }
        last = .now
        let image = CIImage(cvPixelBuffer: pixels)
        let side = min(image.extent.width, image.extent.height)
        let square = image.cropped(to: CGRect(
            x: image.extent.midX - side / 2, y: image.extent.midY - side / 2, width: side, height: side
        ))
        let scaled = square.transformed(by: CGAffineTransform(scaleX: Self.side / side, y: Self.side / side))
        let quality = kCGImageDestinationLossyCompressionQuality as CIImageRepresentationOption
        guard let jpeg = context.jpegRepresentation(
            of: scaled, colorSpace: CGColorSpaceCreateDeviceRGB(), options: [quality: 0.35]
        ) else { return }
        send?(jpeg)
    }
}

/// The camera on the iPhone's own screen.
struct RemoteCameraView: View {
    @ObservedObject var camera: RemoteCamera
    let close: () -> Void
    @State private var isFlashing = false

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            switch camera.state {
            case .notAllowed:
                ContentUnavailableView {
                    Label("Camera Not Allowed", systemImage: "camera.fill")
                } description: {
                    Text("Allow the camera for Galaxios in Settings.")
                } actions: {
                    Link("Open Settings", destination: URL(string: UIApplication.openSettingsURLString)!)
                }
            case .unavailable:
                ContentUnavailableView("No Camera", systemImage: "camera.fill")
            default:
                CameraPreview(session: camera.session).ignoresSafeArea()
            }
            Color.white.opacity(isFlashing ? 0.8 : 0).ignoresSafeArea()
            VStack {
                Text(camera.isRecording ? "Recording" : "Use your watch to take a photo or video")
                    .font(.subheadline.weight(.medium))
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(camera.isRecording ? AnyShapeStyle(.red) : AnyShapeStyle(.ultraThinMaterial), in: Capsule())
                Spacer()
                controls
            }
            .padding(.vertical)
        }
        .environment(\.colorScheme, .dark)
        .onChange(of: camera.flashes) {
            isFlashing = true
            withAnimation(.easeOut(duration: 0.4)) { isFlashing = false }
        }
        .task { await camera.start() }
        .onDisappear { Task { await camera.stop() } }
    }

    private var controls: some View {
        HStack {
            Group {
                if let photo = camera.lastPhoto {
                    Image(uiImage: photo).resizable().scaledToFill()
                        .frame(width: 52, height: 52)
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                } else {
                    Button("Done", action: close).font(.headline)
                }
            }
            .frame(width: 72)
            Spacer()
            Button { camera.takePhoto() } label: {
                Circle().fill(.white).frame(width: 62, height: 62).padding(5)
                    .overlay(Circle().stroke(.white, lineWidth: 4))
            }
            .accessibilityLabel("Take Photo")
            Spacer()
            HStack(spacing: 18) {
                Button { camera.flip() } label: { Image(systemName: "arrow.triangle.2.circlepath.camera").font(.title2) }
                    .accessibilityLabel("Switch Camera")
                if camera.lastPhoto != nil {
                    Button(action: close) { Image(systemName: "xmark").font(.title2) }.accessibilityLabel("Close")
                }
            }
            .frame(width: 72)
        }
        .foregroundStyle(.white)
        .padding(.horizontal, 24)
    }
}

private struct CameraPreview: UIViewRepresentable {
    final class Layer: UIView {
        override static var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
    }

    let session: AVCaptureSession

    func makeUIView(context: Context) -> Layer {
        let view = Layer()
        let layer = view.layer as? AVCaptureVideoPreviewLayer
        layer?.session = session
        layer?.videoGravity = .resizeAspect
        return view
    }

    func updateUIView(_ view: Layer, context: Context) {}
}

/// Writes the camera's frames and the microphone's sound to a movie, on the camera's queue.
/// Uses the same frames as the watch's preview, so taking a video changes nothing else.
final class VideoRecorder: NSObject, AVCaptureAudioDataOutputSampleBufferDelegate, @unchecked Sendable {
    private var writer: AVAssetWriter?
    private var video: AVAssetWriterInput?
    private var audio: AVAssetWriterInput?
    private var url: URL?
    private var isRecording = false
    private var hasStarted = false

    func start() {
        url = FileManager.default.temporaryDirectory.appending(path: "Galaxios \(UUID().uuidString).mov")
        writer = nil
        hasStarted = false
        isRecording = true
    }

    func append(video buffer: CMSampleBuffer) {
        guard isRecording else { return }
        if writer == nil { setUp(for: buffer) }
        guard let writer, let video else { return }
        if !hasStarted {
            guard writer.startWriting() else {
                isRecording = false
                return
            }
            writer.startSession(atSourceTime: CMSampleBufferGetPresentationTimeStamp(buffer))
            hasStarted = true
        }
        if video.isReadyForMoreMediaData { video.append(buffer) }
    }

    func captureOutput(_ output: AVCaptureOutput, didOutput buffer: CMSampleBuffer, from connection: AVCaptureConnection) {
        guard isRecording, hasStarted, let audio, audio.isReadyForMoreMediaData else { return }
        audio.append(buffer)
    }

    /// [done] gets the movie, or nil when nothing was recorded.
    func stop(done: @escaping @Sendable (URL?) -> Void) {
        isRecording = false
        guard let writer, hasStarted, let url else {
            done(nil)
            return
        }
        video?.markAsFinished()
        audio?.markAsFinished()
        writer.finishWriting { done(writer.status == .completed ? url : nil) }
        self.writer = nil
        video = nil
        audio = nil
    }

    private func setUp(for buffer: CMSampleBuffer) {
        guard let url, let format = CMSampleBufferGetFormatDescription(buffer),
              let writer = try? AVAssetWriter(outputURL: url, fileType: .mov) else { return }
        let size = CMVideoFormatDescriptionGetDimensions(format)
        let video = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.hevc, AVVideoWidthKey: size.width, AVVideoHeightKey: size.height
        ])
        video.expectsMediaDataInRealTime = true
        let audio = AVAssetWriterInput(mediaType: .audio, outputSettings: [
            AVFormatIDKey: kAudioFormatMPEG4AAC, AVNumberOfChannelsKey: 1, AVSampleRateKey: 44_100, AVEncoderBitRateKey: 96_000
        ])
        audio.expectsMediaDataInRealTime = true
        guard writer.canAdd(video) else { return }
        writer.add(video)
        if writer.canAdd(audio) {
            writer.add(audio)
            self.audio = audio
        }
        self.writer = writer
        self.video = video
    }
}
