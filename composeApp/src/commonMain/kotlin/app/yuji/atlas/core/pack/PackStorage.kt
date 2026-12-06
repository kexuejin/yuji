package app.yuji.atlas.core.pack

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 外部扩展包的原子存储接缝。
 *
 * 所有在线安装/更新包统一写入 `<dataDir>/files/atlas/packs/<packId>`，
 * 并通过 `<dataDir>/files/atlas/packs/installed.json` 登记，与内置 `index.json` 隔离：
 * - 安装必须经过 staging 目录 → 原子替换 → 原子更新 `installed.json`；
 * - 任一步失败必须回滚到旧版并清理临时目录，绝不留下半包；
 * - 卸载外部覆盖包后，内置同 id 包自动恢复生效。
 */
interface PackStorage {
    fun listInstalled(): List<String>

    fun installAtomic(
        packId: String,
        manifestBytes: ByteArray,
        files: Map<String, ByteArray>,
    ): Result<Unit>

    fun removeInstalled(packId: String): Result<Unit>
}

@Serializable
internal data class InstalledPackEntry(val id: String, val path: String)

@Serializable
internal data class InstalledPackIndex(
    val schemaVersion: Int = PackStore.INDEX_SCHEMA_VERSION,
    val packs: List<InstalledPackEntry> = emptyList(),
)

internal object PackStorageSupport {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun validatePackId(packId: String): String? {
        if (packId.isBlank()) return "包 id 不能为空"
        if (packId.startsWith(".") || packId.contains('/') || packId.contains('\\') || packId.contains("..")) {
            return "包 id 非法：$packId"
        }
        return null
    }

    fun validateRelativePath(relPath: String): String? {
        if (relPath.isBlank() || relPath.startsWith("/") || relPath.contains('\\')) {
            return "非法文件路径：$relPath"
        }
        val parts = relPath.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) {
            return "文件路径越界：$relPath"
        }
        if (relPath == "manifest.json") {
            return "files 列表不得重复声明 manifest.json"
        }
        return null
    }

    fun parseInstalledIds(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json.decodeFromString<InstalledPackIndex>(raw).packs.map { it.id }
        }.getOrDefault(emptyList())
    }

    fun encodeInstalledIndex(ids: List<String>): ByteArray {
        val entries = ids.distinct().sorted().map { InstalledPackEntry(id = it, path = it) }
        return json.encodeToString(InstalledPackIndex(packs = entries)).encodeToByteArray()
    }
}

expect fun platformPackStorage(rootOverride: String? = null): PackStorage
