import AppKit
import Foundation
import SwiftUI

/// SideScreen's MIT-licensed virtual display and stream pipeline hosted by Frame's Mac companion.
@MainActor
final class FrameDisplayHost: ObservableObject {
    @Published private(set) var status = "Stopped"
    @Published private(set) var touchStatus = "Touch is ready"

    private let port: UInt16 = 54321
    private var display: VirtualDisplayManager?
    private var capture: ScreenCapture?
    private var server: StreamingServer?
    private let touchController = FrameTouchController()

    var reverseScrolling: Bool {
        get { touchController.reverseScrolling }
        set { touchController.reverseScrolling = newValue }
    }

    init() {
        touchController.reverseScrolling = UserDefaults.standard.bool(forKey: "reverseScrolling")
    }

    var connectionInfo: [String: Any] {
        let connectionState = status.hasPrefix("Ready") ? "ready" : (status == "Stopped" ? "stopped" : "starting")
        return [
            "status": connectionState,
            "message": status,
            "host": Self.localHostName(),
            "port": Int(port),
            "token": Self.tokenHex(WirelessAuth.loadOrCreate(defaults: UserDefaults.standard))
        ]
    }

    func start() async {
        guard display == nil else { return }
        status = "Starting virtual display…"

        do {
            guard CGPreflightScreenCaptureAccess() || CGRequestScreenCaptureAccess() else {
                throw NSError(
                    domain: "FrameDisplay",
                    code: 2,
                    userInfo: [NSLocalizedDescriptionKey: "Allow Screen Recording for Frame Companion in System Settings, then start the display again."]
                )
            }

            let manager = VirtualDisplayManager()
            try manager.createDisplay(width: 1920, height: 1200, refreshRate: 60, name: "Frame Display")
            display = manager
            try? manager.disableMirrorMode()
            guard let displayID = manager.displayID else {
                throw NSError(domain: "FrameDisplay", code: 1, userInfo: [NSLocalizedDescriptionKey: "macOS created no display ID"])
            }

            let screenCapture = try await ScreenCapture()
            try await screenCapture.setupForVirtualDisplay(displayID, refreshRate: 60)
            capture = screenCapture

            let streamServer = StreamingServer(port: port)
            streamServer.expectedAuthToken = WirelessAuth.loadOrCreate(defaults: UserDefaults.standard)
            streamServer.touchEnabled = true
            touchController.onPermissionRequired = { [weak self] in
                self?.touchStatus = "Allow Accessibility access in System Settings to use touch input"
            }
            touchController.onPermissionGranted = { [weak self] in
                self?.touchStatus = "Touch is ready"
            }
            streamServer.onTouchEvent = { [weak self] x, y, action, pointerCount, x2, y2 in
                Task { @MainActor in
                    guard let self, let displayID = self.display?.displayID else { return }
                    self.touchController.handle(
                        x: x,
                        y: y,
                        action: action,
                        pointerCount: pointerCount,
                        x2: x2,
                        y2: y2,
                        displayID: displayID
                    )
                }
            }
            server = streamServer
            let desktopSize = (width: 1920, height: 1200)
            let initialSize = ScreenCapture.physicalSize(for: displayID)
            streamServer.setDesktopSize(width: desktopSize.width, height: desktopSize.height)
            streamServer.setDisplaySize(width: initialSize.width, height: initialSize.height)
            streamServer.onCodecNegotiated = { codec in
                screenCapture.negotiate(
                    codec: codec,
                    clientLimit: streamServer.clientDecodeLimits,
                    clientLimitTable: streamServer.clientDecodeLimitTable
                )
                let encodedSize = screenCapture.encodeSize(for: codec)
                streamServer.setDisplaySize(width: encodedSize.width, height: encodedSize.height)
            }
            streamServer.onClientConnected = {
                screenCapture.requestKeyframeOrReplayCachedFrame(force: true)
            }
            streamServer.onKeyframeRequested = { force in
                screenCapture.requestKeyframeOrReplayCachedFrame(force: force)
            }

            try await streamServer.start()
            screenCapture.startStreaming(to: streamServer, bitrateMbps: 30, quality: "high", frameRate: 60)
            status = "Ready · connect from Frame on port \(port)"
        } catch {
            status = "Could not start display: \(error.localizedDescription)"
            server?.stop()
            capture?.stopStreaming()
            display?.destroyDisplay()
            server = nil
            capture = nil
            display = nil
        }
    }

    func stop() {
        touchController.cancel()
        capture?.stopStreaming()
        server?.stop()
        display?.destroyDisplay()
        capture = nil
        server = nil
        display = nil
        status = "Stopped"
        touchStatus = "Touch is ready"
    }

    private static func tokenHex(_ data: Data) -> String {
        data.map { String(format: "%02x", $0) }.joined()
    }

    private static func localHostName() -> String {
        let host = ProcessInfo.processInfo.hostName
        return host.hasSuffix(".local") ? host : "\(host).local"
    }
}

/// Shared diagnostic hook expected by the vendored SideScreen host sources.
func debugLog(_ message: String) {
    NSLog("[Frame Display] %@", message)
}
