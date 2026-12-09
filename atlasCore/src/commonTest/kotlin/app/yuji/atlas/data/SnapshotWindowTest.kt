package app.yuji.atlas.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 批次 H2：`snapshotCovering` 与 `snapshotForYear` 的区别是这批的地基。
 *
 * 前者答「这一年**有没有**疆域图」，后者答「这一年**该怎么画**」（找不到就退到最近的前一片）。
 * 把后者用在「此刻此地归谁」上，就等于用 1038 年的疆域回答 1120 年——年份上完全看不出来。
 */
class SnapshotWindowTest {

    private fun repo(): AtlasRepository {
        val json = """
        {
          "snapshots": [
            {"name":"a","from":-403,"to":-331,"caption":"战国","features":[]},
            {"name":"b","from":679,"to":685,"caption":"唐","features":[]},
            {"name":"c","from":1038,"to":1071,"caption":"北宋","features":[]}
          ],
          "lore": {}
        }
        """.trimIndent()
        return AtlasRepository().apply { check(loadFromJsonText(json).isSuccess) }
    }

    @Test
    fun `片内返回该片`() {
        val r = repo()
        assertEquals("b", r.snapshotCovering(680)?.name)
        assertEquals("b", r.snapshotCovering(679)?.name)
        assertEquals("b", r.snapshotCovering(685)?.name)
    }

    @Test
    fun `片与片之间的空档不含糊`() {
        val r = repo()
        // 686..1037 没有任何片：答 null，而不是悄悄用 679 或 1038 的疆域
        assertNull(r.snapshotCovering(700))
        assertNull(r.snapshotCovering(1037))
        // 同一年份，画图要退到最近的前一片（a 与 b 之间的空档也一样）
        assertEquals("b", r.snapshotForYear(700)?.name)
    }

    @Test
    fun `超出范围的年份不去猜`() {
        val r = repo()
        assertNull(r.snapshotCovering(-500))
        assertNull(r.snapshotCovering(1200))
        // 画图侧仍会给一个「最近的前一片」，这正是两者不能混用的地方
        assertEquals("c", r.snapshotForYear(1200)?.name)
    }
}
