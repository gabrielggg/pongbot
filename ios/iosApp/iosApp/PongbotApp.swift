import Shared
import SwiftUI

/// The iPhone app: a window showing the shared Compose UI, which draws under the status bar and home indicator
/// and keeps its own content clear of them.
@main
struct PongbotApp: App {
    var body: some Scene {
        WindowGroup {
            ComposeView()
                .ignoresSafeArea()
                .preferredColorScheme(.dark)
        }
    }
}

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
