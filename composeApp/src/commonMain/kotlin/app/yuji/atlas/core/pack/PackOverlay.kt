package app.yuji.atlas.core.pack

import app.yuji.atlas.model.LandmarkEvent
import app.yuji.atlas.model.PersonProfile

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

/**
 * 快照名 → 朝代 key。
 *
 * 快照命名是 `s_beisong_a0` 这类；沿革事件用同一个 key（`tang`/`beisong`）。
 * 包的 `scope.dynasties` 统一写 key（可同时接受中文名），避免运行期靠中文串猜。
 */
object DynastyKeys {
    private val labels = mapOf(
        "zhanguo" to "战国", "qin" to "秦", "xihan" to "西汉", "donghan" to "东汉",
        "sanguo" to "三国", "xijin" to "西晋", "dongjin" to "东晋", "nanbeichao" to "南北朝",
        "sui" to "隋", "tang" to "唐", "wudai" to "五代", "beisong" to "北宋",
        "nansong" to "南宋", "liao" to "辽", "jin" to "金", "yuan" to "元",
        "ming" to "明", "qing" to "清",
    )

    fun of(snapshotName: String): String {
        val m = Regex("^s_([a-z]+)").find(snapshotName) ?: return ""
        return m.groupValues[1]
    }

    fun label(key: String): String? = labels[key.lowercase()]

    /** 包的朝代声明是否命中：key 或其中文名任一相等即可（大小写不敏感）。 */
    fun matches(declared: String, key: String): Boolean {
        if (declared.equals(key, ignoreCase = true)) return true
        val label = label(key) ?: return false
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
        if (manifest.kind != PackKind.CONTENT) return false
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
