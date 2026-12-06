package app.yuji.atlas.data

import app.yuji.atlas.core.pack.Dimension
import app.yuji.atlas.core.pack.MergeMode
import app.yuji.atlas.core.pack.PackKind
import app.yuji.atlas.core.pack.PackManifest
import app.yuji.atlas.core.pack.PackPersons
import app.yuji.atlas.core.pack.PackScope
import app.yuji.atlas.model.PersonProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * PERSONS 维度（v0.4）：扩展包可以声明式新增人物画像。
 *
 * 规则与关系/事件层共用 `ContentMerge`：OVERLAY 只补 base 没有的 key，OVERRIDE 同 key 替换；
 * 卸载/禁用包必须整体回退，不能残留半装状态。
 */
class PersonPackOverlayTest {

    private fun repo(): AtlasRepository {
        val json = """
        {
          "snapshots": [{"name":"s_xihan_a0","from":-202,"to":8,"caption":"西汉","features":[]}],
          "lore": {
            "PERSON_PROFILES": [
              {"key":"hanwudi","zh":"汉武帝","en":"Emperor Wu","dynastyKey":"xihan","span":[-156,-87]},
              {"key":"zhangqian","zh":"张骞","en":"Zhang Qian","dynastyKey":"xihan","span":[-164,-114],"aliases":["博望侯"]}
            ],
            "POLITY_PROFILES": [{"key":"xihan_state","zh":"西汉","from":-202,"to":8}]
          }
        }
        """.trimIndent()
        return AtlasRepository().apply { check(loadFromJsonText(json).isSuccess) }
    }

    private fun manifest(id: String, merge: MergeMode = MergeMode.OVERLAY, priority: Int = 20) = PackManifest(
        id = id,
        version = 1,
        kind = PackKind.CONTENT,
        scope = PackScope(dynasties = listOf("xihan"), dimensions = listOf(Dimension.PERSONS)),
        license = "GPL-3.0",
        merge = merge,
        priority = priority,
        reviewedBy = "tester",
    )

    private fun person(key: String, zh: String, span: List<Int> = emptyList()) = PersonProfile(
        key = key,
        zh = zh,
        en = "En $zh",
        dynastyKey = "xihan",
        span = span,
        descZh = "$zh 的简介",
    )

    private fun repoWithPack(): Pair<AtlasRepository, PackPersons> {
        val r = repo()
        val pack = PackPersons(manifest("xihan-extra"), listOf(person("own_xihan_pe_jingdi", "汉景帝", listOf(-188, -141))))
        r.installPackPersons(listOf(pack))
        return r to pack
    }

    @Test
    fun `包装载后新增人物进入列表与检索索引`() {
        val (r, _) = repoWithPack()
        assertEquals(3, r.persons().size)
        assertEquals("汉景帝", r.findPerson("own_xihan_pe_jingdi")?.zh)
        // 中文名与 key 两路都要能查（人物卡、检索、AI 引用三处共用 personIndex）
        assertEquals("own_xihan_pe_jingdi", r.findPerson("汉景帝")?.key)
        assertNotNull(r.findPerson("博望侯"), "base 别名不能被包覆盖掉")
    }

    @Test
    fun `卸载包后人物索引整体回退`() {
        val (r, _) = repoWithPack()
        r.installPackPersons(emptyList())
        assertEquals(2, r.persons().size)
        assertNull(r.findPerson("own_xihan_pe_jingdi"))
        assertNull(r.findPerson("汉景帝"))
    }

    @Test
    fun `OVERLAY 不覆盖 base 同 key 画像`() {
        val r = repo()
        val pack = PackPersons(
            manifest("dup-overlay"),
            listOf(person("hanwudi", "汉武帝（包改）")),
        )
        r.installPackPersons(listOf(pack))
        assertEquals("汉武帝", r.findPerson("hanwudi")?.zh, "OVERLAY 只补空缺，不能改 base")
    }

    @Test
    fun `OVERRIDE 可替换同 key 画像`() {
        val r = repo()
        val pack = PackPersons(
            manifest("revise-override", MergeMode.OVERRIDE),
            listOf(person("hanwudi", "汉武帝（校订）")),
        )
        r.installPackPersons(listOf(pack))
        assertEquals("汉武帝（校订）", r.findPerson("hanwudi")?.zh)
    }

    @Test
    fun `多包按 priority 从低到高叠加 高优先级胜出`() {
        val r = repo()
        val low = PackPersons(manifest("low", MergeMode.OVERRIDE, priority = 10), listOf(person("own_xihan_pe_x", "低优先级")))
        val high = PackPersons(manifest("high", MergeMode.OVERRIDE, priority = 30), listOf(person("own_xihan_pe_x", "高优先级")))
        r.installPackPersons(listOf(high, low)) // 顺序无关，按 priority 排
        assertEquals("高优先级", r.findPerson("own_xihan_pe_x")?.zh)
    }

    @Test
    fun `跨包相同 sameAs 人物自动去重且双 key 与 QID 均可检索`() {
        val r = repo()
        val p1 = PersonProfile(
            key = "own_a_pe_cencan",
            zh = "岑参",
            dynastyKey = "tang",
            aliases = listOf("岑嘉州"),
            sameAs = listOf("wikidata:Q1280316"),
        )
        val p2 = PersonProfile(
            key = "own_b_pe_cencan",
            zh = "岑参",
            dynastyKey = "tang",
            aliases = listOf("岑补阙"),
            sameAs = listOf("wikidata:Q1280316"),
        )
        r.installPackPersons(
            listOf(
                PackPersons(manifest("pack-a", MergeMode.OVERLAY, priority = 10), listOf(p1)),
                PackPersons(manifest("pack-b", MergeMode.OVERLAY, priority = 20), listOf(p2)),
            ),
        )
        assertEquals(3, r.persons().size, "两包同 sameAs 人物必须去重为 1 条")
        val byA = r.findPerson("own_a_pe_cencan")
        val byB = r.findPerson("own_b_pe_cencan")
        val byQid = r.findPerson("wikidata:Q1280316")
        assertNotNull(byA)
        assertEquals(byA.key, byB?.key, "次要包 key 应别名映射到主画像，避免事件/关系断链")
        assertEquals(byA.key, byQid?.key)
        assertEquals(setOf("岑嘉州", "岑补阙"), byA.aliases.toSet())
    }

    @Test
    fun `全局检索 searchAll 能搜到扩展包新增人物`() {
        val (r, _) = repoWithPack()
        val hits = r.searchAll("汉景帝")
        assertEquals(listOf("own_xihan_pe_jingdi"), hits.persons.map { it.key })
    }
}
