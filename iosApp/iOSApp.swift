import SwiftUI
import YujiKit

@main
struct YujiApp: App {
    var body: some Scene {
        WindowGroup {
            ComposeView()
                .ignoresSafeArea(.keyboard)
                // 外部深链：yuji://atlas?year=&place= → Kotlin 侧信箱 → 重组触发跳转。
                // scheme 已在 Info.plist 的 CFBundleURLTypes 注册。
                .onOpenURL { url in
                    DeepLinkInbox.shared.submit(url: url.absoluteString)
                }
        }
    }
}

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
