package app.yuji.atlas.ui.share

/** JVM 目标没有系统分享面板：用于测试与桌面调试，静默忽略。 */
actual fun platformShare(text: String) = Unit
