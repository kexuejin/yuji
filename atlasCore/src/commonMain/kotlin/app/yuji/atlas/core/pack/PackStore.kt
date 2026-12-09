package app.yuji.atlas.core.pack

import app.yuji.atlas.core.AssetSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 一个被拒绝的包：路径 + 原因，供设置页/日志展示（不静默丢弃）。 */
data class PackRejection(val path: String, val reasons: List<String>)

/** 包装载结果：可用包 + 被拒包 + 外部安装来源集合。空列表是合法状态（还没装任何扩展包）。 */
data class PackLoadResult(
    val packs: List<PackManifest>,
    val rejected: List<PackRejection>,
    val installedIds: Set<String> = emptySet(),
) {
    fun select(dynasty: String, year: Int, dimension: Dimension): PackResolver.Decision =
        PackResolver.select(packs, dynasty, year, dimension)
}

/**
 * 运行时包仓库：合并读 `packs/index.json`（内置）与 `packs/installed.json`（外部已装）
 * → 逐包读 `manifest.json` → 校验。
 *
 * 这一层只做**声明与选择**，不搬数据：具体文件由调用方按 [PackManifest.files]
 * 以 `packs/<id>/<path>` 读取。这样加包不需要改任何业务代码。
 */
class PackStore(
    private val assets: AssetSource,
    // Pack Protocol v1：运行时宽容忽略小版本新增清单字段（严格校验由构建门禁 verify_packs.py 承担），
    // 并结合 scope.optionalDimensions 对未知维度做优雅降级或明确拒绝。
    private val json: Json = Json { ignoreUnknownKeys = true; coerceInputValues = true },
) {
    companion object {
        const val INDEX_PATH = "files/atlas/packs/index.json"
        const val INSTALLED_INDEX_PATH = "files/atlas/packs/installed.json"
        const val PACKS_DIR = "files/atlas/packs"
        const val INDEX_SCHEMA_VERSION = 1
    }

    suspend fun load(baseSchema: Int = PackSchema.BASE_VERSION): PackLoadResult {
        val rejected = mutableListOf<PackRejection>()
        val bundled = readIndex(INDEX_PATH, rejected)
        val installed = readIndex(INSTALLED_INDEX_PATH, rejected)

        if (bundled == null && installed == null) {
            return PackLoadResult(emptyList(), rejected)
        }

        // 同 id 以外部 installed.json 为准；其余内置包保留。
        val merged = linkedMapOf<String, PackIndexEntry>()
        bundled.orEmpty().forEach { merged[it.id] = it }
        val installedIds = mutableSetOf<String>()
        installed.orEmpty().forEach {
            merged[it.id] = it
            installedIds += it.id
        }

        val candidates = mutableListOf<Pair<String, PackManifest>>()
        for (entry in merged.values) {
            val safePath = entry.path.trim()
            if (safePath.isEmpty() || safePath.startsWith("/") || safePath.contains("\\") ||
                safePath.split('/').any { it.isEmpty() || it == "." || it == ".." }
            ) {
                rejected += PackRejection(entry.id, listOf("非法包路径：${entry.path}"))
                continue
            }
            val manifestPath = "$PACKS_DIR/$safePath/manifest.json"
            val bytes = assets.read(manifestPath)
            if (bytes == null) {
                rejected += PackRejection(manifestPath, listOf("清单文件缺失"))
                continue
            }
            val (manifest, decodeErrors) = PackResolver.decodeAndValidate(bytes.decodeToString(), json, baseSchema)
            if (manifest == null) {
                rejected += PackRejection(manifestPath, decodeErrors)
                continue
            }
            val reasons = buildList {
                if (manifest.id != entry.id) {
                    add("清单 id=${manifest.id} 与索引 id=${entry.id} 不一致")
                }
                addAll(decodeErrors)
            }
            if (reasons.isEmpty()) candidates += manifestPath to manifest else rejected += PackRejection(manifestPath, reasons)
        }

        // 校验跨包依赖（多轮收敛，防止 A 依赖 B、B 因缺 C 被拒后留下失效 A）。
        val active = candidates.toMutableList()
        while (true) {
            val depFailures = PackResolver.validateDependencies(active.map { it.second })
            if (depFailures.isEmpty()) break
            val iter = active.iterator()
            while (iter.hasNext()) {
                val (path, m) = iter.next()
                val errs = depFailures[m.id] ?: continue
                rejected += PackRejection(path, errs)
                iter.remove()
            }
        }
        return PackLoadResult(active.map { it.second }, rejected, installedIds)
    }

    private suspend fun readIndex(
        path: String,
        rejected: MutableList<PackRejection>,
    ): List<PackIndexEntry>? {
        val indexBytes = assets.read(path) ?: return null
        val index = runCatching {
            json.parseToJsonElement(indexBytes.decodeToString())
        }.getOrNull()
        if (index == null) {
            rejected += PackRejection(path, listOf("索引不是合法 JSON"))
            return emptyList()
        }
        val root = index as? kotlinx.serialization.json.JsonObject
        if (root == null) {
            rejected += PackRejection(path, listOf("索引必须是 JSON 对象"))
            return emptyList()
        }
        val schema = root["schemaVersion"]?.jsonPrimitive?.intOrNull ?: INDEX_SCHEMA_VERSION
        if (schema > INDEX_SCHEMA_VERSION) {
            rejected += PackRejection(path, listOf("索引版本 $schema 高于支持版本 $INDEX_SCHEMA_VERSION"))
            return emptyList()
        }
        val entriesElement = root["packs"]
        if (entriesElement == null) {
            rejected += PackRejection(path, listOf("缺少 packs 字段"))
            return emptyList()
        }
        val entries = runCatching {
            json.decodeFromString<List<PackIndexEntry>>(entriesElement.toString())
        }.getOrNull()
        if (entries == null) {
            rejected += PackRejection(path, listOf("packs 格式错误"))
            return emptyList()
        }
        return entries
    }
}

@Serializable
private data class PackIndexEntry(val id: String, val path: String)
