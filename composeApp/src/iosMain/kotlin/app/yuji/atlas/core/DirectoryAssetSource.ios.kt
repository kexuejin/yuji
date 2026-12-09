package app.yuji.atlas.core

import kotlinx.cinterop.BooleanVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.dataWithContentsOfFile
import platform.posix.memcpy

@OptIn(ExperimentalForeignApi::class)
actual class DirectoryAssetSource actual constructor(
    private val root: String,
) : AssetSource {
    override val id: String = "dir:$root"

    private fun resolve(path: String): String? {
        if (path.startsWith("/") || path.split('/').any { it == ".." }) return null
        return "$root/$path"
    }

    override suspend fun read(path: String): ByteArray? {
        val full = resolve(path) ?: return null
        val data = NSData.dataWithContentsOfFile(full) ?: return null
        val size = data.length.toInt()
        if (size == 0) return ByteArray(0)
        val out = ByteArray(size)
        out.usePinned { pinned ->
            memcpy(pinned.addressOf(0), data.bytes, data.length)
        }
        return out
    }

    override suspend fun list(prefix: String): List<String> = memScoped {
        val fm = NSFileManager.defaultManager
        val enumerator = fm.enumeratorAtPath(root) ?: return emptyList()
        val out = mutableListOf<String>()
        val isDir = alloc<BooleanVar>()
        while (true) {
            val rel = enumerator.nextObject() as? String ?: break
            if (!rel.startsWith(prefix)) continue
            val exists = fm.fileExistsAtPath("$root/$rel", isDirectory = isDir.ptr)
            if (exists && !isDir.value) out += rel
        }
        out.sorted()
    }
}
