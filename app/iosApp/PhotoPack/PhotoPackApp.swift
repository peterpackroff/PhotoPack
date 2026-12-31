import BackgroundTasks
import SwiftUI
import Shared
import UIKit
import UserNotifications
import WidgetKit

private let syncTask = "io.github.vandmollevej.photopack.sync"
// A short round that iOS also gives when the phone does not charge, for the messages of the phone.
private let checkTask = "io.github.vandmollevej.photopack.check"

@main
struct PhotoPackApp: App {
    @Environment(\.scenePhase) private var scenePhase
    @UIApplicationDelegateAdaptor(PushDelegate.self) private var push

    init() {
        // The watch app gets its login from here, also when it wakes this app to ask for it.
        WatchLink.shared.start()
        // Has to be registered before the app has finished starting.
        for identifier in [syncTask, checkTask] {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: identifier, using: .main) { task in
            askForBackgroundTime()
            let stop = IosBackgroundKt.startBackgroundSync(secureStore: KeychainStore()) { success in
                task.setTaskCompleted(success: success.boolValue)
            }
            task.expirationHandler = { stop() }
        }
        }
    }

    var body: some Scene {
        WindowGroup {
            ComposeView()
                .ignoresSafeArea()
                // A tapped widget: photopack://photo/<id>.
                .onOpenURL { url in
                    if url.scheme == "photopack", url.host == "photo" {
                        PhotoOpen.shared.open(photoId: url.lastPathComponent)
                    }
                }
        }
        .onChange(of: scenePhase) { _, phase in
            // A login or a logout made just now reaches the watch.
            WatchLink.shared.send()
            if phase == .background {
                askForBackgroundTime()
                // After a logout or a change of the lock the widgets must not go on showing what they had.
                WidgetCenter.shared.reloadAllTimelines()
            }
        }
    }
}

/// Notifications about new photos: the address of the phone, and the tap on one.
final class PushDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    func application(_ application: UIApplication, didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        return true
    }

    func application(_ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data) {
        // An app that Xcode installed has a development profile and talks to Apple's sandbox.
        let profile = Bundle.main.url(forResource: "embedded", withExtension: "mobileprovision").flatMap { try? Data(contentsOf: $0) }
        let sandbox = profile.map { String(decoding: $0, as: UTF8.self).contains("<string>development</string>") } ?? false
        PushBridge.shared.registered(token: deviceToken.map { String(format: "%02x", $0) }.joined(), sandbox: sandbox)
    }

    func application(_ application: UIApplication, didFailToRegisterForRemoteNotificationsWithError error: Error) {
        PushBridge.shared.failed()
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification) async -> UNNotificationPresentationOptions {
        [.banner, .list, .sound]
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse) async {
        let info = response.notification.request.content.userInfo
        if let folder = info["folder_id"] as? String {
            let path = info["path"] as? String ?? ""
            await MainActor.run { PushOpen.shared.open(folderId: folder, path: path) }
        }
    }
}

/// iOS chooses when, usually while the phone charges. The round itself does nothing when the upload is off.
private func askForBackgroundTime() {
    let request = BGProcessingTaskRequest(identifier: syncTask)
    request.requiresNetworkConnectivity = true
    request.earliestBeginDate = Date(timeIntervalSinceNow: 60 * 60)
    try? BGTaskScheduler.shared.submit(request)
    let check = BGAppRefreshTaskRequest(identifier: checkTask)
    check.earliestBeginDate = Date(timeIntervalSinceNow: 4 * 60 * 60)
    try? BGTaskScheduler.shared.submit(check)
}

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController(secureStore: KeychainStore())
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
