package app.yuji.atlas.core.pack

import app.yuji.atlas.core.AssetSource
import app.yuji.atlas.model.LandmarkEvent
import com.rafambn.kflate.decompression.Gzip
import com.rafambn.kflate.KFlate
import kotlinx.serialization.json.Json

/**
 * 扩展包内容读取（第一版只覆盖「事件」这类文本层）。
 *
 * 约定：包内事件文件 `<packs>/<id>/events.json.gz`，解压后是 [LandmarkEvent] 数组。
 * 几何层（overlay 边界）等 M3 的 canonical v3 定稿后再接，避免现在就把字段猜错。
 */
class PackContent(
    private val assets: AssetSource,
    private val json: Json = Json { ignoreUnknownKeys = true; coerceInputValues = true },
) {
    suspend fun events(pack: PackManifest): List<LandmarkEvent> {
        val path = "${PackStore.PACKS_DIR}/${pack.id}/events.json.gz"
        val bytes = assets.read(path) ?: return emptyList()
        val text = KFlate.decompress(bytes, Gzip(maxOutputSize = 8 * 1024 * 1024)).decodeToString()
        return json.decodeFromString(text)
    }
}

/**
 * 合并规则与 [MergeMode] 一一对应。纯函数：运行期与构建期门禁共用同一份语义，
 * 不允许两边各写一套「差不多」的合并逻辑。
 *
 * - OVERLAY：只补 base 里没有的 id（默认，最安全）；
 * - OVERRIDE：同 id 用 extra 整条替换，extra 里 base 没有的 id 追加；
 * - REPLACE：整层用 extra（调用前必须由 [PackResolver] 校验覆盖完整年份）。
 */
object ContentMerge {
    fun merge(
        base: List<LandmarkEvent>,
        extra: List<LandmarkEvent>,
        mode: MergeMode,
    ): List<LandmarkEvent> = when (mode) {
        MergeMode.OVERLAY -> {
            val known = base.mapTo(HashSet()) { it.id }
            base + extra.filter { it.id !in known }
        }

        MergeMode.OVERRIDE -> {
            val byId = extra.associateBy { it.id }
            val known = base.mapTo(HashSet()) { it.id }
            base.map { byId[it.id] ?: it } + extra.filter { it.id !in known }
        }

        MergeMode.REPLACE -> extra
    }
}
