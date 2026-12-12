package app.yuji.atlas.core.pack

import app.yuji.atlas.model.CityLore
import app.yuji.atlas.model.IdiomProfile
import app.yuji.atlas.model.Journey
import app.yuji.atlas.model.LandmarkEvent
import app.yuji.atlas.model.PackEventSource
import app.yuji.atlas.model.PersonProfile
import app.yuji.atlas.model.PolityProfile

/** 已装载的包事件：清单 + 包内事件（启动时一次读入，事件层很小）。 */
data class PackEvents(
    val manifest: PackManifest,
    val events: List<LandmarkEvent>,
)

/**
 * 已装载的包人物画像（PERSONS 维度）。
 *
 * 与 [PackEvents] 分开是因为人物索引是「实体表」而不是「按年切片」：它不进 eventsForYear，
 * 而是在装载时并进 `AtlasRepository.personIndex`，卸载时整体重建回退。
 */
data class PackPersons(
    val manifest: PackManifest,
    val persons: List<PersonProfile>,
)

/** 已装载的包城池沿革（CITIES 维度，主键 `modern`）。 */
data class PackCities(
    val manifest: PackManifest,
    val cities: List<CityLore>,
)

/** 已装载的包政权档案（POLITIES 维度，主键 `key`）。 */
data class PackPolities(
    val manifest: PackManifest,
    val polities: List<PolityProfile>,
)

/** 已装载的包行旅路线（JOURNEYS 维度，主键 `key`）。 */
data class PackJourneys(
    val manifest: PackManifest,
    val journeys: List<Journey>,
)

/** 已装载的包史源（SOURCES 维度，主键 `eventId`）。 */
data class PackSources(
    val manifest: PackManifest,
    val sources: List<PackEventSource>,
)

/** 已装载的包成语/典故（IDIOMS 维度，主键 `id`）。 */
data class PackIdioms(
    val manifest: PackManifest,
    val idioms: List<IdiomProfile>,
)

/**
 * 快照名 → 朝代 key。
 *
 * 快照命名是 `s_beisong_a0` 这类；沿革事件用同一个 key（`tang`/`beisong`）。
 * 包的 `scope.dynasties` 统一写 key（可同时接受中文名），避免运行期靠中文串猜。
 */
object DynastyKeys {
    private val labels = mapOf(
        "zhanguo" to "战国", "qin" to "秦", "xihan" to "西汉", "donghan" to "东汉",
        "sanguo" to "三国", "xijin" to "西晋", "dongjin" to "东晋", "nanbei" to "南北朝",
        "sui" to "隋", "tang" to "唐", "wudai" to "五代", "beisong" to "北宋",
        "nansong" to "南宋", "liao" to "辽", "jin" to "金", "yuan" to "元",
        "ming" to "明", "qing" to "清",
    )

    /** 历史写法 → 现行 key。快照前缀是 `s_nanbei_*`，旧包可能写 `nanbeichao`。 */
    private val aliases = mapOf("nanbeichao" to "nanbei")

    private fun canonical(key: String): String = key.trim().lowercase().let { aliases[it] ?: it }

    private val snapshotPrefix = Regex("^s_([a-z]+)")

    fun of(snapshotName: String): String {
        val m = snapshotPrefix.find(snapshotName) ?: return ""
        return m.groupValues[1]
    }

    fun label(key: String): String? = labels[canonical(key)]

    /**
     * 从快照 caption 里认出朝代（最长标签优先，避免「东汉」被「汉」抢先）。
     * 找不到返回 ""，调用方继续用年份兜底。
     */
    fun labelOfCaption(caption: String): String {
        if (caption.isBlank()) return ""
        return labels.entries
            .filter { (_, label) -> caption.contains(label) }
            .maxByOrNull { (_, label) -> label.length }
            ?.key
            .orEmpty()
    }

    /** 包的朝代声明是否命中：key（含旧写法）或其中文名任一相等即可（大小写不敏感）。 */
    fun matches(declared: String, key: String): Boolean {
        val d = canonical(declared)
        val k = canonical(key)
        if (d == k) return true
        val label = labels[k] ?: return false
        return declared == label
    }
}

/**
 * 运行期 overlay：把已装载的 CONTENT 包按「年份区间 + 朝代 key」叠到基础事件上。
 *
 * 为什么用「年份 + dynastyKey」而不是快照名匹配：包作者写「唐」比写
 * 「s_tang_a0…s_tang_j」可维护得多；key 与沿革事件同源，不会随着切片改名失效。
 */
object PackOverlay {
    fun appliesTo(manifest: PackManifest, year: Int, dynastyKey: String): Boolean {
        // ERRATA 是「内容包之后的最终纠错层」：与 CONTENT 一样走事件叠加，
        // 但不参与 PackResolver 的同维度竞争（由调用方排在 CONTENT 之后装载）。
        if (manifest.kind != PackKind.CONTENT && manifest.kind != PackKind.ERRATA) return false
        if (Dimension.EVENTS !in manifest.scope.dimensions) return false
        val scope = manifest.scope
        if (scope.from != null && year < scope.from) return false
        if (scope.to != null && year > scope.to) return false
        if (scope.dynasties.isEmpty()) return true
        return scope.dynasties.any { DynastyKeys.matches(it, dynastyKey) }
    }

    /** 按清单顺序叠加；同一优先级内部顺序即包顺序（[PackResolver] 已判冲突）。 */
    fun apply(
        base: List<LandmarkEvent>,
        year: Int,
        dynastyKey: String,
        packs: List<PackEvents>,
    ): List<LandmarkEvent> {
        var out = base
        for (pack in packs) {
            if (!appliesTo(pack.manifest, year, dynastyKey)) continue
            out = ContentMerge.merge(out, pack.events.filter { it.year == year }, pack.manifest.merge)
        }
        return out
    }
}
