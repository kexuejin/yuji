package app.yuji.atlas.core.pack

import app.yuji.atlas.core.platformDataDir
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataWithBytes
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.timeIntervalSince1970

@OptIn(ExperimentalForeignApi::class)
internal class IosPackStorage(private val rootPath: String?) : PackStorage {
    private val fm = NSFileManager.defaultManager

    private fun packsPath(): String? = rootPath?.let { "$it/${PackStore.PACKS_DIR}" }

    private fun installedIndexPath(packs: String): String = "$packs/installed.json"

    override fun listInstalled(): List<String> {
        val packs = packsPath() ?: return emptyList()
        val path = installedIndexPath(packs)
        if (!fm.fileExistsAtPath(path)) return emptyList()
        val text = NSString.stringWithContentsOfFile(path, encoding = NSUTF8StringEncoding, error = null)
        return PackStorageSupport.parseInstalledIds(text)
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
        val packs = packsPath() ?: error("没有可写的数据目录")
        ensureDir(packs)

        val nonce = (NSDate().timeIntervalSince1970 * 1_000_000.0).toLong().toString()
        val stagingRoot = "$packs/.staging".also { ensureDir(it) }
        val backupRoot = "$packs/.backup".also { ensureDir(it) }
        val stagingDir = "$stagingRoot/$packId-$nonce"
        val backupDir = "$backupRoot/$packId-$nonce"
        val targetDir = "$packs/$packId"

        var backedUp = false
        try {
            ensureDir(stagingDir)
            writeBytes("$stagingDir/manifest.json", manifestBytes)
            for ((rel, data) in files) {
                val outPath = "$stagingDir/$rel"
                val parent = outPath.substringBeforeLast('/')
                ensureDir(parent)
                writeBytes(outPath, data)
            }

            if (fm.fileExistsAtPath(targetDir)) {
                if (!fm.moveItemAtPath(targetDir, toPath = backupDir, error = null)) {
                    error("无法备份旧版包目录")
                }
                backedUp = true
            }
            if (!fm.moveItemAtPath(stagingDir, toPath = targetDir, error = null)) {
                error("无法原子落盘新包目录")
            }

            val updatedIds = (listInstalled() + packId).distinct().sorted()
            writeInstalledIndexAtomic(packs, updatedIds, nonce)
            if (fm.fileExistsAtPath(backupDir)) {
                fm.removeItemAtPath(backupDir, error = null)
            }
        } catch (t: Throwable) {
            if (fm.fileExistsAtPath(stagingDir)) {
                fm.removeItemAtPath(stagingDir, error = null)
            }
            if (backedUp && fm.fileExistsAtPath(backupDir)) {
                if (fm.fileExistsAtPath(targetDir)) {
                    fm.removeItemAtPath(targetDir, error = null)
                }
                fm.moveItemAtPath(backupDir, toPath = targetDir, error = null)
            }
            throw t
        }
    }

    override fun removeInstalled(packId: String): Result<Unit> = runCatching {
        PackStorageSupport.validatePackId(packId)?.let { error(it) }
        val packs = packsPath() ?: error("没有可写的数据目录")
        val nextIds = listInstalled().filter { it != packId }
        if (fm.fileExistsAtPath(packs)) {
            val nonce = (NSDate().timeIntervalSince1970 * 1_000_000.0).toLong().toString()
            writeInstalledIndexAtomic(packs, nextIds, nonce)
        }
        val targetDir = "$packs/$packId"
        if (fm.fileExistsAtPath(targetDir)) {
            fm.removeItemAtPath(targetDir, error = null)
        }
    }

    private fun ensureDir(path: String) {
        if (!fm.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)) {
            if (!fm.fileExistsAtPath(path)) error("无法创建目录：$path")
        }
    }

    private fun writeBytes(path: String, bytes: ByteArray) {
        val data = if (bytes.isEmpty()) {
            NSData()
        } else {
            bytes.usePinned { pinned ->
                NSData.dataWithBytes(bytes = pinned.addressOf(0), length = bytes.size.toULong())
            }
        }
        if (!fm.createFileAtPath(path, contents = data, attributes = null)) {
            error("写入文件失败：$path")
        }
    }

    private fun writeInstalledIndexAtomic(packs: String, ids: List<String>, nonce: String) {
        val indexPath = installedIndexPath(packs)
        val tmpPath = "$packs/installed.json.tmp.$nonce"
        writeBytes(tmpPath, PackStorageSupport.encodeInstalledIndex(ids))
        val indexUrl = NSURL.fileURLWithPath(indexPath)
        val tmpUrl = NSURL.fileURLWithPath(tmpPath)
        if (!fm.replaceItemAtURL(
                originalItemURL = indexUrl,
                withItemAtURL = tmpUrl,
                backupItemName = null,
                options = 0u,
                resultingItemURL = null,
                error = null,
            )
        ) {
            if (fm.fileExistsAtPath(indexPath)) {
                fm.removeItemAtPath(indexPath, error = null)
            }
            if (!fm.moveItemAtPath(tmpPath, toPath = indexPath, error = null)) {
                fm.removeItemAtPath(tmpPath, error = null)
                error("无法原子更新 installed.json")
            }
        }
    }
}

actual fun platformPackStorage(rootOverride: String?): PackStorage =
    IosPackStorage(rootOverride ?: platformDataDir())
