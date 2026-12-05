package app.yuji.atlas.core

/**
 * 平台数据目录：外部资产（数据包/语言包/音频）的落盘位置。
 * 返回 null 表示该平台没有可写数据目录（桌面/JVM 测试），此时只用内置资产。
 */
expect fun platformDataDir(): String?
