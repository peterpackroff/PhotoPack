import Foundation
import WatchConnectivity

/// Gives the watch app the login that the phone remembers, so that the watch can show the photos. Nothing remembered
/// (logged out, or "Remember me on this device" not ticked) is sent as an empty login, which makes the watch forget.
final class WatchLink: NSObject, WCSessionDelegate {
    static let shared = WatchLink()

    private let keys = ["base_url", "account", "session_id", "syno_token", "password", "device_id", "device_account", "photopack_device"]

    func start() {
        guard WCSession.isSupported() else { return }
        WCSession.default.delegate = self
        WCSession.default.activate()
    }

    /// The system keeps the last one and hands it to the watch when the watch app runs.
    func send() {
        guard WCSession.isSupported() else { return }
        let watch = WCSession.default
        guard watch.activationState == .activated, watch.isPaired, watch.isWatchAppInstalled else { return }
        try? watch.updateApplicationContext(["login": login()])
    }

    private func login() -> [String: String] {
        let store = KeychainStore()
        guard store.read(key: "remember") != "no", store.read(key: "session_id") != nil else { return [:] }
        var login: [String: String] = [:]
        for key in keys { login[key] = store.read(key: key) }
        return login
    }

    func session(_ session: WCSession, activationDidCompleteWith activationState: WCSessionActivationState, error: Error?) {
        send()
    }

    /// The watch asks when it has no login, or DSM has ended the one it has.
    func session(_ session: WCSession, didReceiveMessage message: [String: Any], replyHandler: @escaping ([String: Any]) -> Void) {
        replyHandler(["login": login()])
    }

    func sessionWatchStateDidChange(_ session: WCSession) {
        send()
    }

    func sessionDidBecomeInactive(_ session: WCSession) {}

    /// Another watch is now the active one.
    func sessionDidDeactivate(_ session: WCSession) {
        session.activate()
    }
}
