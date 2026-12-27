import BackgroundTasks
import SwiftUI
import Shared

private let syncTask = "io.github.vandmollevej.photopack.sync"

@main
struct PhotoPackApp: App {
    @Environment(\.scenePhase) private var scenePhase

    init() {
        // Has to be registered before the app has finished starting.
        BGTaskScheduler.shared.register(forTaskWithIdentifier: syncTask, using: .main) { task in
            askForBackgroundTime()
            let stop = IosBackgroundKt.startBackgroundSync(secureStore: KeychainStore()) { success in
                task.setTaskCompleted(success: success.boolValue)
            }
            task.expirationHandler = { stop() }
        }
    }

    var body: some Scene {
        WindowGroup {
            ComposeView().ignoresSafeArea()
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .background { askForBackgroundTime() }
        }
    }
}

/// iOS chooses when, usually while the phone charges. The round itself does nothing when the upload is off.
private func askForBackgroundTime() {
    let request = BGProcessingTaskRequest(identifier: syncTask)
    request.requiresNetworkConnectivity = true
    request.earliestBeginDate = Date(timeIntervalSinceNow: 60 * 60)
    try? BGTaskScheduler.shared.submit(request)
}

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController(secureStore: KeychainStore())
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
