package app.yuji.atlas.core

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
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

    override suspend fun list(prefix: String): List<String> {
        val enumerator = NSFileManager.defaultManager.enumeratorAtPath(root) ?: return emptyList()
        val out = mutableListOf<String>()
        while (true) {
            val rel = enumerator.nextObject() as? String ?: break
            if (!rel.startsWith(prefix)) continue
            if (NSData.dataWithContentsOfFile("$root/$rel") != null) out += rel
        }
        return out.sorted()
    }
}
