package app.yuji.atlas

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

/** iOS 入口：Swift 侧 MainViewControllerKt.MainViewController()。 */
fun MainViewController(): UIViewController = ComposeUIViewController { App() }
