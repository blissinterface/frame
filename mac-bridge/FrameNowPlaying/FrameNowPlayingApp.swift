import AppKit
import Foundation
import ImageIO
import Network
import ServiceManagement
import SwiftUI
import UniformTypeIdentifiers

final class BridgeModel: ObservableObject {
    @Published var status = "Starting local server…"
    @Published var address = ""
    @Published var token = ""
    private let authToken: String
    @MainActor lazy var displayHost = FrameDisplayHost()

    private var listener: NWListener?
    private static let appleScriptLock = NSLock()

    init() {
        let savedToken = UserDefaults.standard.string(forKey: "pairingToken")
        authToken = savedToken?.isEmpty == false
            ? savedToken!
            : UUID().uuidString.replacingOccurrences(of: "-", with: "").lowercased()
        token = authToken
        if savedToken?.isEmpty != false { UserDefaults.standard.set(authToken, forKey: "pairingToken") }
        address = "\(Self.localHostName()):49780"
        do {
            let listener = try NWListener(using: .tcp, on: 49780)
            listener.newConnectionHandler = { [weak self] connection in
                self?.handle(connection)
            }
            listener.stateUpdateHandler = { [weak self] state in
                Task { @MainActor in
                    switch state {
                    case .ready: self?.status = "Ready · same Wi-Fi as Frame"
                    case .failed(let error): self?.status = "Server error: \(error.localizedDescription)"
                    default: break
                    }
                }
            }
            listener.start(queue: .global(qos: .userInitiated))
            self.listener = listener
        } catch {
            status = "Could not start local server: \(error.localizedDescription)"
        }
    }

    private func handle(_ connection: NWConnection) {
        connection.start(queue: .global(qos: .userInitiated))
        receiveRequest(connection, accumulated: Data())
    }

    private func receiveRequest(_ connection: NWConnection, accumulated: Data) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { [weak self] data, _, isComplete, _ in
            guard let self, let data else { connection.cancel(); return }
            var requestData = accumulated
            requestData.append(data)
            guard let headerEnd = requestData.range(of: Data("\r\n\r\n".utf8))?.upperBound,
                  let header = String(data: requestData[..<headerEnd], encoding: .utf8) else {
                if isComplete { connection.cancel() }
                else { self.receiveRequest(connection, accumulated: requestData) }
                return
            }
            let contentLength = header.components(separatedBy: "\r\n")
                .first { $0.lowercased().hasPrefix("content-length:") }
                .flatMap { Int($0.split(separator: ":", maxSplits: 1).last?.trimmingCharacters(in: .whitespaces) ?? "0") } ?? 0
            let expectedLength = headerEnd + contentLength
            guard requestData.count >= expectedLength else {
                if isComplete { connection.cancel() }
                else { self.receiveRequest(connection, accumulated: requestData) }
                return
            }
            let request = String(decoding: requestData[..<expectedLength], as: UTF8.self)
            let parts = request.components(separatedBy: "\r\n\r\n")
            let head = parts.first ?? ""
            let body = parts.dropFirst().joined(separator: "\r\n\r\n")
            let lines = head.components(separatedBy: "\r\n")
            let requestLine = lines.first?.split(separator: " ").map(String.init) ?? []
            let authorized = lines.contains { $0.lowercased() == "authorization: bearer \(self.authToken.lowercased())" }
            if authorized {
                Task { @MainActor in self.status = "Frame connected · same Wi-Fi" }
            } else {
                Task { @MainActor in self.status = "Frame request received · check pairing token" }
            }
            let response: (Int, String, String)
            if !authorized {
                response = (401, "Unauthorized", "{\"error\":\"Pair Frame with this token\"}")
            } else if requestLine.count >= 2 && requestLine[1] == "/display/start" {
                Task { @MainActor [weak self] in await self?.displayHost.start() }
                response = (202, "Accepted", "{\"status\":\"starting\"}")
            } else if requestLine.count >= 2 && requestLine[1] == "/display/status" {
                Task { @MainActor [weak self] in
                    guard let self,
                          let data = try? JSONSerialization.data(withJSONObject: self.displayHost.connectionInfo),
                          let json = String(data: data, encoding: .utf8) else {
                        connection.cancel()
                        return
                    }
                    self.sendResponse((200, "OK", json), to: connection)
                }
                return
            } else if requestLine.count >= 2 && requestLine[1] == "/display/stop" {
                Task { @MainActor [weak self] in self?.displayHost.stop() }
                response = (200, "OK", "{\"status\":\"stopping\"}")
            } else if requestLine.count >= 2 && requestLine[1] == "/now-playing" {
                response = (200, "OK", Self.nowPlayingJSON())
            } else if requestLine.count >= 2 && requestLine[1] == "/artwork" {
                if let artwork = Self.artworkJSON() {
                    response = (200, "OK", artwork)
                } else {
                    response = (404, "Not Found", "{\"error\":\"Artwork unavailable\"}")
                }
            } else if requestLine.count >= 2 && requestLine[1] == "/command" {
                let command = Self.applyCommand(body)
                response = command ? (200, "OK", "{\"ok\":true}") : (400, "Bad Request", "{\"error\":\"Unsupported command\"}")
            } else {
                response = (404, "Not Found", "{\"error\":\"Not found\"}")
            }
            self.sendResponse(response, to: connection)
        }
    }

    private func sendResponse(_ response: (Int, String, String), to connection: NWConnection) {
        let payload = "HTTP/1.1 \(response.0) \(response.1)\r\nContent-Type: application/json\r\nCache-Control: no-store\r\nConnection: close\r\nContent-Length: \(response.2.utf8.count)\r\n\r\n\(response.2)"
        connection.send(content: payload.data(using: .utf8), completion: .contentProcessed { _ in connection.cancel() })
    }

    private static func nowPlayingJSON() -> String {
        let players = ["Music", "Spotify"].compactMap { app -> (String, PlayerValue)? in
            guard isRunning(app), let value = readPlayer(app), !value.title.isEmpty else { return nil }
            return (app, value)
        }
        if let (app, value) = players.first(where: { $0.1.isPlaying }) ?? players.first {
            let json: [String: Any] = [
                "source": app,
                "title": value.title,
                "artist": value.artist,
                "album": value.album,
                "artworkKey": artworkKey(app: app, value: value),
                "durationMs": value.durationMs,
                "positionMs": value.positionMs,
                "isPlaying": value.isPlaying,
                "volume": systemVolume()
            ]
            if let data = try? JSONSerialization.data(withJSONObject: json),
               let string = String(data: data, encoding: .utf8) { return string }
        }
        return "{\"source\":\"Mac\",\"title\":\"\",\"artist\":\"\",\"album\":\"\",\"durationMs\":0,\"positionMs\":0,\"isPlaying\":false}"
    }

    private static func artworkJSON() -> String? {
        let players = ["Music", "Spotify"].compactMap { app -> (String, PlayerValue)? in
            guard isRunning(app), let value = readPlayer(app), !value.title.isEmpty else { return nil }
            return (app, value)
        }
        guard let (app, value) = players.first(where: { $0.1.isPlaying }) ?? players.first,
              let data = artworkData(for: app),
              let image = jpegThumbnail(data) else { return nil }
        let payload: [String: Any] = [
            "artworkKey": artworkKey(app: app, value: value),
            "image": image.base64EncodedString()
        ]
        guard let json = try? JSONSerialization.data(withJSONObject: payload) else { return nil }
        return String(data: json, encoding: .utf8)
    }

    private static func artworkKey(app: String, value: PlayerValue) -> String {
        [app, value.title, value.artist, value.album].joined(separator: "|")
    }

    private struct PlayerValue {
        let title: String
        let artist: String
        let album: String
        let durationMs: Int
        let positionMs: Int
        let isPlaying: Bool
    }

    private static func readPlayer(_ app: String) -> PlayerValue? {
        let script: String
        if app == "Music" {
            script = "tell application \"Music\"\nset t to current track\nreturn (get name of t) & linefeed & (get artist of t) & linefeed & (get album of t) & linefeed & (get duration of t) & linefeed & (get player position) & linefeed & (get player state as text)\nend tell"
        } else {
            script = "tell application \"Spotify\"\nset t to current track\nreturn (get name of t) & linefeed & (get artist of t) & linefeed & (get album of t) & linefeed & (get duration of t) & linefeed & (get player position) & linefeed & (get player state as text)\nend tell"
        }
        guard let output = runAppleScript(script) else { return nil }
        let fields = output.components(separatedBy: .newlines)
        guard fields.count >= 6 else { return nil }
        let duration = Double(fields[3].trimmingCharacters(in: .whitespacesAndNewlines)) ?? 0
        let position = Double(fields[4].trimmingCharacters(in: .whitespacesAndNewlines)) ?? 0
        let durationMs = app == "Spotify" ? Int(duration) : Int(duration * 1000)
        let state = fields[5].trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return PlayerValue(
            title: fields[0].trimmingCharacters(in: .whitespacesAndNewlines),
            artist: fields[1].trimmingCharacters(in: .whitespacesAndNewlines),
            album: fields[2].trimmingCharacters(in: .whitespacesAndNewlines),
            durationMs: durationMs,
            positionMs: Int(position * 1000),
            isPlaying: state == "playing"
        )
    }

    private static func artworkData(for app: String) -> Data? {
        if app == "Spotify" {
            guard let artworkURL = runAppleScript("tell application \"Spotify\" to get artwork url of current track"),
                  let url = URL(string: artworkURL), url.scheme == "https" else { return nil }
            let semaphore = DispatchSemaphore(value: 0)
            var result: Data?
            URLSession.shared.dataTask(with: url) { data, response, _ in
                if let response = response as? HTTPURLResponse, (200..<300).contains(response.statusCode) {
                    result = data
                }
                semaphore.signal()
            }.resume()
            guard semaphore.wait(timeout: .now() + 5) == .success else { return nil }
            return result
        }

        let fileURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("frame-artwork-\(UUID().uuidString).img")
        defer { try? FileManager.default.removeItem(at: fileURL) }
        guard FileManager.default.createFile(atPath: fileURL.path, contents: nil) else { return nil }
        let path = fileURL.path.replacingOccurrences(of: "\\", with: "\\\\")
            .replacingOccurrences(of: "\"", with: "\\\"")
        let script = "tell application \"Music\"\nset t to current track\nset imageData to raw data of artwork 1 of t\nset imageFile to open for access POSIX file \"\(path)\" with write permission\nset eof imageFile to 0\nwrite imageData to imageFile\nclose access imageFile\nreturn \"saved\"\nend tell"
        guard runAppleScript(script) != nil else { return nil }
        return try? Data(contentsOf: fileURL)
    }

    private static func jpegThumbnail(_ data: Data) -> Data? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: 512
              ] as CFDictionary) else { return nil }
        let output = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(output, UTType.jpeg.identifier as CFString, 1, nil) else { return nil }
        CGImageDestinationAddImage(destination, image, [kCGImageDestinationLossyCompressionQuality: 0.84] as CFDictionary)
        guard CGImageDestinationFinalize(destination) else { return nil }
        return output as Data
    }

    private static func applyCommand(_ body: String) -> Bool {
        guard let data = body.data(using: .utf8),
              let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let action = object["action"] as? String else { return false }
        guard let app = object["source"] as? String,
              ["Music", "Spotify"].contains(app), isRunning(app) else { return false }
        let script: String
        switch action {
        case "playPause": script = "tell application \"\(app)\" to playpause"
        case "next": script = "tell application \"\(app)\" to next track"
        case "previous": script = "tell application \"\(app)\" to previous track"
        case "seek":
            guard let milliseconds = object["positionMs"] as? Double else { return false }
            script = "tell application \"\(app)\" to set player position to \(max(0, milliseconds / 1000))"
        case "volume":
            guard let volume = object["volume"] as? Int else { return false }
            script = "set volume output volume \(min(100, max(0, volume)))"
        default: return false
        }
        return runAppleScript(script) != nil
    }

    private static func systemVolume() -> Int {
        guard let value = runAppleScript("get output volume of (get volume settings)"),
              let volume = Int(value) else { return 0 }
        return min(100, max(0, volume))
    }

    private static func isRunning(_ name: String) -> Bool {
        NSWorkspace.shared.runningApplications.contains { $0.localizedName == name }
    }

    private static func runAppleScript(_ source: String) -> String? {
        // Execute in-process to avoid starting a fresh osascript process for every tap/poll.
        // NSAppleScript instances aren't safe to execute concurrently, so serialize access.
        appleScriptLock.lock()
        defer { appleScriptLock.unlock() }
        guard let script = NSAppleScript(source: source) else { return nil }
        var error: NSDictionary?
        let result = script.executeAndReturnError(&error)
        guard error == nil else { return nil }
        return result.stringValue ?? ""
    }

    private static func localHostName() -> String {
        let host = ProcessInfo.processInfo.hostName
        return host.hasSuffix(".local") ? host : "\(host).local"
    }
}

@main
struct FrameNowPlayingApp: App {
    @StateObject private var model = BridgeModel()
    @AppStorage("reverseScrolling") private var reverseScrolling = false

    init() {
        let loginService = SMAppService.mainApp
        NSLog("Frame Companion login item status before registration: %@", String(describing: loginService.status))
        if loginService.status == .notRegistered {
            do {
                try loginService.register()
            } catch {
                NSLog("Frame Companion login item registration failed: %@", error.localizedDescription)
            }
        }
        NSLog("Frame Companion login item status after registration: %@", String(describing: loginService.status))
    }

    var body: some Scene {
        MenuBarExtra("Frame Companion", systemImage: "macbook.and.ipad") {
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 8) {
                    Label(model.status, systemImage: model.status.hasPrefix("Ready") ? "checkmark.circle.fill" : "circle.fill")
                        .font(.callout)
                        .foregroundStyle(model.status.hasPrefix("Ready") ? Color.green : Color.secondary)
                        .lineLimit(1)
                    Spacer(minLength: 0)
                    Button("Quit") { NSApplication.shared.terminate(nil) }
                        .controlSize(.small)
                }

                VStack(alignment: .leading, spacing: 7) {
                    Text("Connection")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                    HStack(spacing: 8) {
                        Text(model.address)
                            .font(.system(.callout, design: .monospaced))
                            .lineLimit(1)
                            .textSelection(.enabled)
                        Spacer(minLength: 0)
                        Button("Copy") {
                            NSPasteboard.general.clearContents()
                            NSPasteboard.general.setString(model.address, forType: .string)
                        }
                        .controlSize(.small)
                    }
                    HStack(spacing: 8) {
                        Text(model.token)
                            .font(.system(size: 11, design: .monospaced))
                            .lineLimit(1)
                            .minimumScaleFactor(0.75)
                            .textSelection(.enabled)
                        Spacer(minLength: 0)
                        Button("Copy") {
                            NSPasteboard.general.clearContents()
                            NSPasteboard.general.setString(model.token, forType: .string)
                        }
                        .controlSize(.small)
                    }
                }

                Toggle(isOn: $reverseScrolling) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Reverse scrolling")
                        Text("Flip wheel and touch scroll direction")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                .onChange(of: reverseScrolling) { value in
                    model.displayHost.reverseScrolling = value
                }

                Divider()

                VStack(alignment: .leading, spacing: 8) {
                    HStack {
                        Text("Virtual display")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.secondary)
                        Spacer()
                        Text(model.displayHost.status)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    Label(model.displayHost.touchStatus, systemImage: "hand.draw")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                    HStack(spacing: 8) {
                        Button {
                            Task { await model.displayHost.start() }
                        } label: {
                            Label("Start display", systemImage: "play.fill")
                        }
                        .buttonStyle(.borderedProminent)
                        .controlSize(.small)
                        Button {
                            model.displayHost.stop()
                        } label: {
                            Label("Stop", systemImage: "stop.fill")
                        }
                        .controlSize(.small)
                        Spacer(minLength: 0)
                        Button("Accessibility…") {
                            if let url = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_Accessibility") {
                                NSWorkspace.shared.open(url)
                            }
                        }
                        .controlSize(.small)
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 14)
            .padding(.bottom, 14)
            .frame(width: 330)
        }
        .menuBarExtraStyle(.window)
    }
}
