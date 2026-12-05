package app.yuji.atlas.core

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

actual class DirectoryAssetSource actual constructor(
    private val root: String,
) : AssetSource {
    override val id: String = "dir:$root"

    private fun resolve(path: String): File? {
        if (path.startsWith("/") || path.split('/').any { it == ".." }) return null
        return File(root, path)
    }

    override suspend fun read(path: String): ByteArray? = withContext(Dispatchers.IO) {
        val file = resolve(path) ?: return@withContext null
        if (!file.isFile) return@withContext null
        runCatching { file.readBytes() }.getOrNull()
    }

    override suspend fun list(prefix: String): List<String> = withContext(Dispatchers.IO) {
        val base = File(root)
        if (!base.isDirectory) return@withContext emptyList()
        base.walkTopDown()
            .filter { it.isFile }
            .map { it.relativeTo(base).invariantSeparatorsPath }
            .filter { it.startsWith(prefix) }
            .sorted()
            .toList()
    }
}
