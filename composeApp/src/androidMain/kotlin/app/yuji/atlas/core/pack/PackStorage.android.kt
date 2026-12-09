package app.yuji.atlas.core.pack

import app.yuji.atlas.core.platformDataDir
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal class AndroidPackStorage(private val rootPath: String?) : PackStorage {
    private fun packsDir(): File? = rootPath?.let { File(it, PackStore.PACKS_DIR) }

    private fun installedIndexFile(packs: File): File = File(packs, "installed.json")

    override fun listInstalled(): List<String> {
        val packs = packsDir() ?: return emptyList()
        val indexFile = installedIndexFile(packs)
        if (!indexFile.isFile) return emptyList()
        return PackStorageSupport.parseInstalledIds(runCatching { indexFile.readText() }.getOrNull())
    }

    override fun installAtomic(
        packId: String,
        manifestBytes: ByteArray,
        files: Map<String, ByteArray>,
    ): Result<Unit> = runCatching {
        PackStorageSupport.validatePackId(packId)?.let { error(it) }
        files.keys.forEach { rel ->
            PackStorageSupport.validateRelativePath(rel)?.let { error(it) }
        }
        val packs = packsDir() ?: error("没有可写的数据目录")
        packs.mkdirs()

        val nonce = System.nanoTime().toString()
        val stagingRoot = File(packs, ".staging").apply { mkdirs() }
        val backupRoot = File(packs, ".backup").apply { mkdirs() }
        val stagingDir = File(stagingRoot, "$packId-$nonce")
        val backupDir = File(backupRoot, "$packId-$nonce")
        val targetDir = File(packs, packId)

        var backedUp = false
        try {
            stagingDir.mkdirs()
            File(stagingDir, "manifest.json").writeBytes(manifestBytes)
            for ((rel, data) in files) {
                val out = File(stagingDir, rel)
                out.parentFile?.mkdirs()
                out.writeBytes(data)
            }

            if (targetDir.exists()) {
                moveDir(targetDir, backupDir)
                backedUp = true
            }
            moveDir(stagingDir, targetDir)

            val updatedIds = (listInstalled() + packId).distinct().sorted()
            writeInstalledIndexAtomic(packs, updatedIds)
            backupDir.deleteRecursively()
        } catch (t: Throwable) {
            stagingDir.deleteRecursively()
            if (backedUp && backupDir.exists()) {
                if (targetDir.exists()) targetDir.deleteRecursively()
                runCatching { moveDir(backupDir, targetDir) }
            }
            throw t
        }
    }

    override fun removeInstalled(packId: String): Result<Unit> = runCatching {
        PackStorageSupport.validatePackId(packId)?.let { error(it) }
        val packs = packsDir() ?: error("没有可写的数据目录")
        val nextIds = listInstalled().filter { it != packId }
        if (packs.exists()) {
            writeInstalledIndexAtomic(packs, nextIds)
        }
        val targetDir = File(packs, packId)
        if (targetDir.exists()) {
            targetDir.deleteRecursively()
        }
    }

    private fun writeInstalledIndexAtomic(packs: File, ids: List<String>) {
        val indexFile = installedIndexFile(packs)
        val tmpFile = File(packs, "installed.json.tmp.${System.nanoTime()}")
        tmpFile.writeBytes(PackStorageSupport.encodeInstalledIndex(ids))
        try {
            Files.move(
                tmpFile.toPath(),
                indexFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Throwable) {
            Files.move(tmpFile.toPath(), indexFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun moveDir(from: File, to: File) {
        to.parentFile?.mkdirs()
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Throwable) {
            Files.move(from.toPath(), to.toPath())
        }
    }
}

actual fun platformPackStorage(rootOverride: String?): PackStorage =
    AndroidPackStorage(rootOverride ?: platformDataDir())
