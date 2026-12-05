package app.yuji.atlas.core

/**
 * 桌面/JVM 只用于测试：不写应用数据目录，除非显式设置 YUJI_DATA_DIR。
 * （桌面端将来要发布时再补标准目录。）
 */
actual fun platformDataDir(): String? = System.getenv("YUJI_DATA_DIR")
