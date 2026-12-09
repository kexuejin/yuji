package app.yuji.atlas.ui.screens

import app.yuji.atlas.core.pack.DynastyKeys
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 年份锚点 → 朝代 key 的解析必须覆盖全部快照前缀。
 *
 * 历史 bug：旧实现只按 caption 关键词与 6 个朝代年份窗猜，战国/三国/西晋/东晋/
 * 南北朝/隋/五代/元 全部返回 ""，于是这些朝代的兴衰脉络（arcs）在探索页永远空白——
 * 包里明明有数据。这里按快照前缀逐个钉住，防止再退回「只认六朝」。
 */
class DynastyAnchorTest {

    private val prefixes = listOf(
        "zhanguo", "qin", "xihan", "donghan", "sanguo", "xijin", "dongjin",
        "nanbei", "sui", "tang", "wudai", "beisong", "nansong", "liao", "jin",
        "yuan", "ming", "qing",
    )

    @Test
    fun every_snapshot_prefix_resolves_to_its_dynasty_key() {
        for (key in prefixes) {
            assertEquals(key, inferDynastyKey(caption = "", year = 0, snapshotName = "s_${key}_a0"))
        }
        // 快照名优先于 caption 与年份：1279 年既可能是南宋末年也可能是元初，
        // 权威来源只能是当期快照。
        assertEquals("yuan", inferDynastyKey("南宋", 1279, "s_yuan_a"))
        assertEquals("nansong", inferDynastyKey("南宋", 1279, "s_nansong_j"))
    }

    @Test
    fun caption_is_used_when_snapshot_is_missing_and_longest_label_wins() {
        assertEquals("donghan", inferDynastyKey("东汉·光武中兴", 57, ""))
        assertEquals("xihan", inferDynastyKey("西汉·文景之治", -150, ""))
        assertEquals("nansong", inferDynastyKey("南宋·绍兴和议", 1141, ""))
        assertEquals("zhanguo", inferDynastyKey("战国初期（前403—前331年）", -403, ""))
    }

    @Test
    fun legacy_alias_is_canonicalised() {
        // 包作者可能写旧的 nanbeichao，必须与正名 nanbei 视为同一朝代。
        assertEquals(true, DynastyKeys.matches("nanbeichao", "nanbei"))
        assertEquals(true, DynastyKeys.matches("南北朝", "nanbei"))
        assertEquals("南北朝", DynastyKeys.label("nanbeichao"))
    }

    @Test
    fun unknown_anchor_returns_blank_instead_of_guessing() {
        assertEquals("", inferDynastyKey("", 2000, ""))
    }
}
