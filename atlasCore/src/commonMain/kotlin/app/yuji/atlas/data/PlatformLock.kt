package app.yuji.atlas.data

/** 跨平台可重入互斥锁，供 [LruCache] 在后台协程与 UI 线程并发读写时保护内部状态。 */
internal expect class PlatformLock() {
    fun lock()
    fun unlock()
}

internal inline fun <T> PlatformLock.withLock(block: () -> T): T {
    lock()
    return try {
        block()
    } finally {
        unlock()
    }
}
