package app.yuji.atlas.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 正文实体识别（方向 C「内容高亮点击」的运行时实现）。
 *
 * 这些用例钉的是「标注坐标对不对、贪心会不会吞错」——可视化效果好不好看不该由单测判断，
 * 但**点错人**（标了「李密」跳到「李世民」）是硬缺陷，必须在这里拦住。
 */
class MentionIndexTest {

    private fun indexOf(vararg names: String): MentionIndex = MentionIndex.build(
        names.map { MentionEntry(it, MentionKind.PERSON, "k_$it", it) },
    )

    private fun spans(text: String, index: MentionIndex): List<String> =
        index.annotate(text).map { text.substring(it.start, it.end) }

    @Test
    fun finds_single_mention_with_exact_offsets() {
        val idx = indexOf("杨玄感")
        val text = "大业九年，杨玄感起兵黎阳。"
        val hits = idx.annotate(text)
        assertEquals(1, hits.size)
        val hit = hits.single()
        assertEquals("杨玄感", text.substring(hit.start, hit.end))
        assertEquals(5, hit.start)
        assertEquals(8, hit.end)
        assertEquals("k_杨玄感", hit.key)
    }

    @Test
    fun longest_match_wins_over_shorter_prefix() {
        val idx = indexOf("杨玄感", "杨玄")
        assertEquals(listOf("杨玄感"), spans("杨玄感起兵", idx))
    }

    @Test
    fun mentions_do_not_overlap_and_keep_text_order() {
        val idx = indexOf("杨玄感", "黎阳", "李密")
        val text = "杨玄感据黎阳，李密往投。"
        val hits = idx.annotate(text)
        assertEquals(listOf("杨玄感", "黎阳", "李密"), hits.map { text.substring(it.start, it.end) })
        // 区间严格递增且互不重叠
        hits.zipWithNext().forEach { (a, b) -> assertTrue(a.end <= b.start, "重叠: $a / $b") }
    }

    @Test
    fun single_char_names_are_never_matched() {
        // 单字国号/姓氏在正文里满屏出现，误标比不标更糟
        val idx = MentionIndex.build(listOf(MentionEntry("唐", MentionKind.POLITY, "tang")))
        assertEquals(emptyList(), idx.annotate("唐太宗时期，唐军东征。"))
    }

    @Test
    fun same_name_prefers_person_over_city() {
        // 「李密」既是人名也可能撞地名；同名时人物优先跳人物
        val idx = MentionIndex.build(
            listOf(
                MentionEntry("李密", MentionKind.CITY, "city_limi"),
                MentionEntry("李密", MentionKind.PERSON, "person_limi"),
            ),
        )
        val hit = idx.annotate("李密据洛口仓。").single()
        assertEquals(MentionKind.PERSON, hit.kind)
        assertEquals("person_limi", hit.key)
    }

    @Test
    fun aliases_point_to_canonical_key() {
        val idx = MentionIndex.build(
            listOf(
                MentionEntry("李世民", MentionKind.PERSON, "li_shimin", "李世民"),
                MentionEntry("秦王府", MentionKind.PERSON, "li_shimin", "李世民"),
            ),
        )
        val hit = idx.annotate("秦王府旧部拱卫玄武门，李世民登基。").first()
        assertEquals("li_shimin", hit.key)
        assertEquals("李世民", hit.label)
    }

    @Test
    fun empty_text_and_unknown_text_return_nothing() {
        val idx = indexOf("杨玄感")
        assertEquals(emptyList(), idx.annotate(""))
        assertEquals(emptyList(), idx.annotate("这一年风调雨顺。"))
    }

    @Test
    fun repeated_mentions_are_all_reported() {
        val idx = indexOf("李密")
        val hits = idx.annotate("李密投李密，再由李密自陈。")
        assertEquals(3, hits.size)
    }

    @Test
    fun works_on_mixed_cjk_and_punctuation_boundaries() {
        val idx = indexOf("玄武门", "李世民")
        val text = "「玄武门之变」后，李世民即位。"
        assertEquals(listOf("玄武门", "李世民"), spans(text, idx))
    }

    @Test
    fun cross_dynasty_homonyms_disambiguate_by_dynasty_key() {
        val idx = MentionIndex.build(
            listOf(
                MentionEntry("李贤", MentionKind.PERSON, "tang_lixian", "李贤", dynastyKey = "tang"),
                MentionEntry("李贤", MentionKind.PERSON, "ming_lixian", "李贤", dynastyKey = "ming"),
            ),
        )
        assertEquals("tang_lixian", idx.annotate("李贤监国。", dynastyKey = "tang").single().key)
        assertEquals("ming_lixian", idx.annotate("李贤入阁。", dynastyKey = "ming").single().key)
    }
}
