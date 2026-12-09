package app.yuji.atlas.data

import platform.Foundation.NSRecursiveLock

internal actual class PlatformLock actual constructor() {
    private val delegate = NSRecursiveLock()
    actual fun lock() = delegate.lock()
    actual fun unlock() = delegate.unlock()
}
