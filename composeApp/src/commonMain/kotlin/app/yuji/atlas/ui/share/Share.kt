package app.yuji.atlas.ui.share

/**
 * 调起系统分享面板。文本由调用方拼（通常是一条 `yuji://` 深链）。
 *
 * 为什么不在 common 里自己造分享 UI：分享的目标应用是系统级能力，Android 的 chooser 与
 * iOS 的 UIActivityViewController 各自处理应用列表、权限与取消；自造一个只会更差。
 * JVM 目标（测试/桌面调试）没有分享面板，静默忽略而不是抛异常——分享是旁路动作，
 * 不该因为它让主流程崩掉。
 */
expect fun platformShare(text: String)
