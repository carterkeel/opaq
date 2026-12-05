import Foundation
import UIKit
import WatchConnectivity
import OpaqUI

/// The link to the Apple Watch app (OpaqWatch). The watch has no keys and no network of its own:
/// this sends it a snapshot of who's where (names, status, rough position, no coordinates; see
/// `WatchSnapshots` in Kotlin) and runs the few things it asks for. Nothing here sends a
/// coordinate or key, and the watch can't ask for either.
///
/// Snapshots go as the application context, which iOS delivers when it suits the link (the latest one
/// only), so this adds no wake-ups of its own. Requests from the watch arrive as messages, which
/// start the app in the background if needed, and only run while the phone is unlocked, like
/// Shortcuts and Control Center.
final class OpaqWatchBridge: NSObject, WCSessionDelegate {
    static let shared = OpaqWatchBridge()

    private var latest: String?

    func start() {
        guard WCSession.isSupported() else { return }
        let session = WCSession.default
        session.delegate = self
        session.activate()
        OpaqWatch.shared.watch { [weak self] json in
            self?.latest = json
            self?.push()
        }
    }

    /// Hands the newest snapshot to iOS to deliver. Does nothing without a paired watch with Opaq on it.
    private func push() {
        guard let json = latest, UIApplication.shared.isProtectedDataAvailable else { return }
        let session = WCSession.default
        guard session.activationState == .activated, session.isPaired, session.isWatchAppInstalled else { return }
        try? session.updateApplicationContext(["snapshot": json])
    }

    // MARK: WCSessionDelegate

    func session(_ session: WCSession, activationDidCompleteWith activationState: WCSessionActivationState, error: Error?) {
        DispatchQueue.main.async { self.push() }
    }

    func sessionWatchStateDidChange(_ session: WCSession) {
        DispatchQueue.main.async { self.push() }
    }

    func sessionDidBecomeInactive(_ session: WCSession) {}

    func sessionDidDeactivate(_ session: WCSession) {
        WCSession.default.activate()
    }

    /// A request from the watch. Always answered, so the watch can say what happened.
    func session(_ session: WCSession, didReceiveMessage message: [String: Any], replyHandler: @escaping ([String: Any]) -> Void) {
        Task { @MainActor in
            replyHandler(await self.handle(message))
        }
    }

    @MainActor
    private func handle(_ message: [String: Any]) async -> [String: Any] {
        // Saved state is only readable while the phone is unlocked.
        guard UIApplication.shared.isProtectedDataAvailable else {
            return ["text": "Unlock your iPhone first."]
        }
        let minutes = (message["minutes"] as? Int) ?? 0
        do {
            switch message["cmd"] as? String {
            case "snapshot":
                if let json = OpaqWatch.shared.snapshot() { return ["snapshot": json] }
                return ["text": "Open Opaq on your iPhone first."]
            case "setSharing":
                let on = (message["on"] as? Bool) ?? true
                let wasSharing = OpaqShortcuts.shared.isSharing()
                let text = try await OpaqShortcuts.shared.setSharing(on: on, minutes: Int32(minutes))
                let sharing = OpaqShortcuts.shared.isSharing()
                if sharing {
                    ShortcutNotices.cancelPauseEnd()
                    if !wasSharing { ShortcutNotices.sharingStarted(from: "your Apple Watch") }
                } else {
                    ShortcutNotices.schedulePauseEnd(afterMinutes: Int32(minutes))
                }
                OpaqSharedState.save(sharing: sharing)
                return reply(text)
            case "setCircle":
                guard let id = message["circle"] as? String else { return ["text": "That circle isn't on this phone any more."] }
                let paused = (message["paused"] as? Bool) ?? true
                let text = try await OpaqShortcuts.shared.setCirclePaused(circleId: id, paused: paused, minutes: Int32(minutes))
                return reply(text)
            case "update":
                return reply(OpaqShortcuts.shared.updateLocation())
            default:
                return ["text": "Opaq on your iPhone doesn't know that request."]
            }
        } catch {
            return ["text": "That didn't work. Try again from your iPhone."]
        }
    }

    /// The sentence to show, and the snapshot with the change in it.
    private func reply(_ text: String) -> [String: Any] {
        var out: [String: Any] = ["text": text]
        if let json = OpaqWatch.shared.snapshot() { out["snapshot"] = json }
        return out
    }
}
