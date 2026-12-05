package app.yuji.atlas.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 大事编年页的分组口径（批次 H12）。
 *
 * 分 18 朝而不是复用 [ChronicleData] 的 14 朝：数据的 `dynastyKey` 把北宋/南宋分开
 * （`beisong` 57 条、`nansong` 59 条），合成一个「宋」会让读者找不到「靖康」前后的分界。
 */
class EventGroupsTest {

    @Test
    fun `十八朝`() {
        assertEquals(18, EventGroups.all.size)
    }

    @Test
    fun `已知键给中文名`() {
        assertEquals("唐", EventGroups.zhOf("tang"))
        assertEquals("北宋", EventGroups.zhOf("beisong"))
        assertEquals("南宋", EventGroups.zhOf("nansong"))
        assertEquals("当代", EventGroups.zhOf("prc"))
    }

    @Test
    fun `未知键原样返回而不是丢掉`() {
        // 上游以后加了新 dynastyKey，这一页不该把那些事件静默吞掉
        assertEquals("weird_key", EventGroups.zhOf("weird_key"))
        assertTrue(EventGroups.orderOf("weird_key") >= EventGroups.all.size)
    }

    @Test
    fun `排序按时间先后`() {
        val keys = EventGroups.all.map { it.first }
        assertEquals(keys.sortedBy { EventGroups.orderOf(it) }, keys)
        assertTrue(EventGroups.orderOf("zhanguo") < EventGroups.orderOf("tang"))
        assertTrue(EventGroups.orderOf("tang") < EventGroups.orderOf("qing"))
    }

    @Test
    fun `与数据里的 dynastyKey 全覆盖`() {
        // 数据实测的 18 个键，一个都不能漏（漏了就是「这一朝一条大事都看不到」）
        val dataKeys = listOf(
            "zhanguo", "qin", "xihan", "donghan", "sanguo", "xijin", "dongjin",
            "nanbei", "sui", "tang", "wudai", "beisong", "nansong", "yuan",
            "ming", "qing", "roc", "prc",
        )
        for (k in dataKeys) {
            assertTrue(EventGroups.all.any { it.first == k }, "缺朝代分组：$k")
        }
    }
}
