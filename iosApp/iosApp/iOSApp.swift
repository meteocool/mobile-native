import SwiftUI
import WidgetKit
import ComposeApp

@main
struct iOSApp: App {
    @Environment(\.scenePhase) private var scenePhase

    init() {
        // iOS requires background tasks to be registered before launch finishes.
        RainAlertTaskKt.registerRainAlerts()
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .ignoresSafeArea(.keyboard) // Compose handles the keyboard insets itself
        }
        .onChange(of: scenePhase) { _, phase in
            // The app has just saved a fresh location fix; let the nowcast widget use it.
            if phase == .background { WidgetCenter.shared.reloadAllTimelines() }
        }
    }
}
