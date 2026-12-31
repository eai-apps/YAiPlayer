// Copyright (C) 2026 YAi. All rights reserved.
import AVFoundation
import SwiftUI

/// Камера читает QR-код со ссылкой на плейлист.
struct QrScan: View {
    @EnvironmentObject var store: AppStore
    @Environment(\.dismiss) private var dismiss
    let found: (String) -> Void
    @State private var allowed: Bool?

    var body: some View {
        NavigationStack {
            ZStack {
                if allowed == true, AVCaptureDevice.default(for: .video) != nil { QrCamera { text in found(text); dismiss() }.ignoresSafeArea() }
                else if allowed != nil { Text(store.t("qr_denied")).multilineTextAlignment(.center).padding(30) }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity).background(CanvasBackground()).foregroundStyle(store.palette.text)
            .navigationTitle(store.t("qr_scan")).navigationBarTitleDisplayMode(.inline)
            .toolbar { Button(store.t("cancel")) { dismiss() } }
        }
        .task { allowed = await AVCaptureDevice.requestAccess(for: .video) }
    }

    /// Ссылка вида get.php?username=…&password=… — это сервер Xtream, а не файл.
    static func xtream(_ text: String) -> (server: String, login: String, password: String)? {
        guard let parts = URLComponents(string: text), let host = parts.host, let scheme = parts.scheme, parts.path.hasSuffix("get.php") || parts.path.hasSuffix("player_api.php"),
              let login = parts.queryItems?.first(where: { $0.name == "username" })?.value, let password = parts.queryItems?.first(where: { $0.name == "password" })?.value else { return nil }
        return (scheme + "://" + host + (parts.port.map { ":" + String($0) } ?? ""), login, password)
    }
}

private struct QrCamera: UIViewRepresentable {
    let found: (String) -> Void

    final class Screen: UIView {
        override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
        var preview: AVCaptureVideoPreviewLayer { layer as! AVCaptureVideoPreviewLayer }
    }

    final class Reader: NSObject, AVCaptureMetadataOutputObjectsDelegate {
        let session = AVCaptureSession()
        let queue = DispatchQueue(label: "yai.qr")
        let found: (String) -> Void
        private var done = false
        init(_ found: @escaping (String) -> Void) { self.found = found }

        func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput objects: [AVMetadataObject], from connection: AVCaptureConnection) {
            guard !done, let text = objects.compactMap({ ($0 as? AVMetadataMachineReadableCodeObject)?.stringValue }).first(where: { $0.hasPrefix("http") }) else { return }
            done = true
            found(text)
        }
    }

    func makeCoordinator() -> Reader { Reader(found) }

    func makeUIView(context: Context) -> Screen {
        let view = Screen(), reader = context.coordinator, output = AVCaptureMetadataOutput()
        if let camera = AVCaptureDevice.default(for: .video), let input = try? AVCaptureDeviceInput(device: camera), reader.session.canAddInput(input), reader.session.canAddOutput(output) {
            reader.session.addInput(input)
            reader.session.addOutput(output)
            output.setMetadataObjectsDelegate(reader, queue: .main)
            if output.availableMetadataObjectTypes.contains(.qr) { output.metadataObjectTypes = [.qr] }
        }
        view.preview.session = reader.session
        view.preview.videoGravity = .resizeAspectFill
        reader.queue.async { reader.session.startRunning() }
        return view
    }

    func updateUIView(_ view: Screen, context: Context) {}
    static func dismantleUIView(_ view: Screen, coordinator: Reader) { coordinator.queue.async { coordinator.session.stopRunning() } }
}
