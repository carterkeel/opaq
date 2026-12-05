import Foundation
import WatchConnectivity

/// What the iPhone sends (Kotlin `WatchSnapshots`). Names, status and rough position; no coordinates.
struct Snapshot: Decodable {
    struct Circle: Decodable, Identifiable {
        let id: String
        let name: String
        let paused: Bool
        let pausedUntil: Double
    }

    struct Person: Decodable, Identifiable {
        let id: String
        let name: String
        let color: Int?
        /// exact, approximate, offline, paused or none.
        let state: String
        /// still, walking, driving or unknown.
        let activity: String
        let speed: Double?
        let battery: Int?
        let time: Double
        let offlineAt: Double
        let meters: Int?
        let bearing: Int?
        let place: String?
    }

    let at: Double
    let sharing: Bool
    let sharingResumeAt: Double
    let circles: [Circle]
    let people: [Person]
}

/// Talks to the iPhone. Snapshots arrive as the application context (kept in memory only), and
/// requests go as messages that the phone answers with a sentence to show.
final class WatchModel: NSObject, ObservableObject, WCSessionDelegate {
    @Published private(set) var snapshot: Snapshot?
    /// The phone's last answer to a request, shown briefly.
    @Published var notice: String?
    @Published private(set) var reachable = false
    @Published private(set) var busy = false

    override init() {
        super.init()
        guard WCSession.isSupported() else { return }
        let session = WCSession.default
        session.delegate = self
        session.activate()
        apply(session.receivedApplicationContext)
    }

    // MARK: Requests

    func refresh() { send(["cmd": "snapshot"], quiet: true) }

    func setSharing(_ on: Bool, minutes: Int = 0) { send(["cmd": "setSharing", "on": on, "minutes": minutes]) }

    func setCircle(_ id: String, paused: Bool, minutes: Int = 0) {
        send(["cmd": "setCircle", "circle": id, "paused": paused, "minutes": minutes])
    }

    func updateLocation() { send(["cmd": "update"]) }

    private func send(_ message: [String: Any], quiet: Bool = false) {
        let session = WCSession.default
        guard session.activationState == .activated, session.isReachable else {
            if !quiet { notice = "Your iPhone isn't in reach." }
            return
        }
        busy = true
        session.sendMessage(message, replyHandler: { [weak self] reply in
            DispatchQueue.main.async {
                self?.busy = false
                if let text = reply["text"] as? String, !quiet { self?.notice = text }
                if let json = reply["snapshot"] as? String { self?.decode(json) }
            }
        }, errorHandler: { [weak self] _ in
            DispatchQueue.main.async {
                self?.busy = false
                if !quiet { self?.notice = "Your iPhone didn't answer." }
            }
        })
    }

    // MARK: Receiving

    private func apply(_ context: [String: Any]) {
        if let json = context["snapshot"] as? String { decode(json) }
    }

    private func decode(_ json: String) {
        guard let data = json.data(using: .utf8), let s = try? JSONDecoder().decode(Snapshot.self, from: data) else { return }
        snapshot = s
    }

    func session(_ session: WCSession, activationDidCompleteWith activationState: WCSessionActivationState, error: Error?) {
        DispatchQueue.main.async {
            self.reachable = session.isReachable
            self.apply(session.receivedApplicationContext)
            if session.isReachable { self.refresh() }
        }
    }

    func sessionReachabilityDidChange(_ session: WCSession) {
        DispatchQueue.main.async {
            self.reachable = session.isReachable
            if session.isReachable { self.refresh() }
        }
    }

    func session(_ session: WCSession, didReceiveApplicationContext applicationContext: [String: Any]) {
        DispatchQueue.main.async { self.apply(applicationContext) }
    }
}
