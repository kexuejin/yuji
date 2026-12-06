package app.yuji.atlas.core.pack

import app.yuji.atlas.core.AssetSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 一个被拒绝的包：路径 + 原因，供设置页/日志展示（不静默丢弃）。 */
data class PackRejection(val path: String, val reasons: List<String>)

/** 包装载结果：可用包 + 被拒包。空列表是合法状态（还没装任何扩展包）。 */
data class PackLoadResult(
    val packs: List<PackManifest>,
    val rejected: List<PackRejection>,
) {
    fun select(dynasty: String, year: Int, dimension: Dimension): PackResolver.Decision =
        PackResolver.select(packs, dynasty, year, dimension)
}

/**
 * 运行时包仓库：读 `packs/index.json` → 逐包读 `manifest.json` → 校验。
 *
 * 这一层只做**声明与选择**，不搬数据：具体文件由调用方按 [PackManifest.files]
 * 以 `packs/<id>/<path>` 读取。这样加包不需要改任何业务代码。
 */
class PackStore(
    private val assets: AssetSource,
    // 包清单是契约，未知字段必须报错（M2b）：宽松解析会让「写错字段名」静默生效，
    // 等用户看到「包装了但没效果」时已经无从定位。基础数据仍保持宽松，等 canonical v3 再收紧。
    private val json: Json = Json { ignoreUnknownKeys = false; coerceInputValues = true },
) {
    companion object {
        const val INDEX_PATH = "files/atlas/packs/index.json"
        const val PACKS_DIR = "files/atlas/packs"
        const val INDEX_SCHEMA_VERSION = 1
    }

    suspend fun load(baseSchema: Int = PackSchema.BASE_VERSION): PackLoadResult {
        val indexBytes = assets.read(INDEX_PATH)
            ?: return PackLoadResult(emptyList(), emptyList())

        val index = runCatching {
            json.parseToJsonElement(indexBytes.decodeToString())
        }.getOrNull()
            ?: return PackLoadResult(
                emptyList(),
                listOf(PackRejection(INDEX_PATH, listOf("索引不是合法 JSON"))),
            )

        val root = index as? kotlinx.serialization.json.JsonObject
            ?: return PackLoadResult(
                emptyList(),
                listOf(PackRejection(INDEX_PATH, listOf("索引必须是 JSON 对象"))),
            )

        val schema = root["schemaVersion"]?.jsonPrimitive?.intOrNull ?: INDEX_SCHEMA_VERSION
        if (schema > INDEX_SCHEMA_VERSION) {
            return PackLoadResult(
                emptyList(),
                listOf(
                    PackRejection(
                        INDEX_PATH,
                        listOf("索引版本 $schema 高于支持版本 $INDEX_SCHEMA_VERSION"),
                    ),
                ),
            )
        }

        val entriesElement = root["packs"]
            ?: return PackLoadResult(
                emptyList(),
                listOf(PackRejection(INDEX_PATH, listOf("缺少 packs 字段"))),
            )
        val entries = runCatching {
            json.decodeFromString<List<PackIndexEntry>>(entriesElement.toString())
        }.getOrNull()
            ?: return PackLoadResult(
                emptyList(),
                listOf(PackRejection(INDEX_PATH, listOf("packs 格式错误"))),
            )

        val packs = mutableListOf<PackManifest>()
        val rejected = mutableListOf<PackRejection>()
        for (entry in entries) {
            val manifestPath = "$PACKS_DIR/${entry.path}/manifest.json"
            val bytes = assets.read(manifestPath)
            if (bytes == null) {
                rejected += PackRejection(manifestPath, listOf("清单文件缺失"))
                continue
            }
            val manifest = runCatching {
                json.decodeFromString<PackManifest>(bytes.decodeToString())
            }.getOrNull()
            if (manifest == null) {
                rejected += PackRejection(manifestPath, listOf("清单解析失败"))
                continue
            }
            val reasons = buildList {
                if (manifest.id != entry.id) {
                    add("清单 id=${manifest.id} 与索引 id=${entry.id} 不一致")
                }
                addAll(PackResolver.validate(manifest, baseSchema))
            }
            if (reasons.isEmpty()) packs += manifest else rejected += PackRejection(manifestPath, reasons)
        }
        return PackLoadResult(packs, rejected)
    }
}

@Serializable
private data class PackIndexEntry(val id: String, val path: String)
