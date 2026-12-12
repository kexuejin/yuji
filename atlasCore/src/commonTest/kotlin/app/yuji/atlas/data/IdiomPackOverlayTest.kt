package app.yuji.atlas.data

import app.yuji.atlas.core.pack.Dimension
import app.yuji.atlas.core.pack.PackIdioms
import app.yuji.atlas.core.pack.PackKind
import app.yuji.atlas.core.pack.PackManifest
import app.yuji.atlas.core.pack.PackScope
import app.yuji.atlas.model.IdiomProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * IDIOMS 维度：成语/典故要能按 id 合并、按事件/人物/地名反查、卸载后整体回退。
 * 这四个查询是界面上三处 chips 的唯一入口，任一断掉界面上就是「有数据但看不见」。
 */
class IdiomPackOverlayTest {

    private fun repo(): AtlasRepository {
        val json = """
        {
          "snapshots": [{"name":"s_xihan_a0","from":-202,"to":8,"caption":"西汉","features":[]}],
          "lore": {
            "PLACE_LANDMARK_EVENTS": [{"id":"e1","dynastyKey":"xihan","year":-150,"zh":"张骞出使"}],
            "PERSON_PROFILES": [{"key":"zhangqian","zh":"张骞","dynastyKey":"xihan","span":[-164,-114]}],
            "CITY_LORE": [{"modern":"西安","coord":[108.94,34.34],"tagZh":"长安","descZh":"汉都长安"}]
          }
        }
        """.trimIndent()
        return AtlasRepository().apply { check(loadFromJsonText(json).isSuccess) }
    }

    private fun manifest(id: String) = PackManifest(
        id = id,
        version = 1,
        kind = PackKind.CONTENT,
        scope = PackScope(dynasties = listOf("xihan"), dimensions = listOf(Dimension.IDIOMS)),
        license = "GPL-3.0",
        priority = 20,
        reviewedBy = "tester",
    )

    private fun idiom(
        id: String,
        zh: String = "凿空西域",
        year: Int = -138,
        eventId: String? = "e1",
        persons: List<String> = listOf("zhangqian"),
        places: List<String> = listOf("西安"),
    ) = IdiomProfile(
        id = id,
        idiomZh = zh,
        pinyin = "zao2 kong1 xi1 yu4",
        kind = "CHENGYU",
        meaningZh = "比喻开通了前所未有的通道。",
        meaningEn = "To open a route that never existed before.",
        storyZh = "张骞奉汉武帝之命出使西域，被匈奴扣留十余年仍不忘使命，终于打通了中原与西域的通道。",
        storyEn = "Zhang Qian was sent west by Emperor Wu and held by the Xiongnu for years, yet he still completed his mission and opened the road to the Western Regions.",
        year = year,
        dynastyKey = "xihan",
        personKeys = persons,
        eventId = eventId,
        placeModerns = places,
        sourceBook = "史记",
        sourceLoc = "卷一百二十三 大宛列传",
        tags = listOf("外交"),
    )

    @Test
    fun `两个包的成语按 id 合并`() {
        val r = repo()
        r.installPackIdioms(
            listOf(
                PackIdioms(manifest("xihan-idioms-a"), listOf(idiom("own_xihan_idm_a"))),
                PackIdioms(manifest("xihan-idioms-b"), listOf(idiom("own_xihan_idm_b", zh = "封狼居胥"))),
            ),
        )
        assertEquals(listOf("own_xihan_idm_a", "own_xihan_idm_b"), r.idioms().map { it.id })
    }

    @Test
    fun `同 id 的成语以后装载的包为准`() {
        val r = repo()
        r.installPackIdioms(listOf(PackIdioms(manifest("a"), listOf(idiom("own_xihan_idm_a", zh = "旧")))))
        r.installPackIdioms(listOf(PackIdioms(manifest("b"), listOf(idiom("own_xihan_idm_a", zh = "订正后")))))
        assertEquals("订正后", r.idiomById("own_xihan_idm_a")?.idiomZh)
    }

    @Test
    fun `按事件 人物 地名三路反查`() {
        val r = repo()
        r.installPackIdioms(listOf(PackIdioms(manifest("xihan-idioms"), listOf(idiom("own_xihan_idm_a")))))
        assertEquals(1, r.idiomsForEvent("e1").size)
        assertEquals(1, r.idiomsForPerson("zhangqian").size)
        assertEquals(1, r.idiomsForPlace("西安").size)
        assertTrue(r.idiomsForEvent("missing").isEmpty())
        assertTrue(r.idiomsForPerson("missing").isEmpty())
        assertTrue(r.idiomsForPlace("missing").isEmpty())
    }

    @Test
    fun `地名带行政后缀也能命中城池卡`() {
        val r = repo()
        r.installPackIdioms(
            listOf(PackIdioms(manifest("xihan-idioms"), listOf(
                idiom("own_xihan_idm_a", places = listOf("西安市")),
                idiom("own_xihan_idm_b", zh = "封狼居胥", places = listOf("邢台市")),
            ))),
        )
        assertEquals(listOf("own_xihan_idm_a"), r.idiomsForPlace("西安").map { it.id })
        assertEquals(listOf("own_xihan_idm_b"), r.idiomsForPlace("邢台").map { it.id })
        // 原名照样能查；两条不同成语不会因为共享某个键被互相污染。
        assertEquals(1, r.idiomsForPlace("西安市").size)
        assertTrue(r.idiomsForPlace("济南").isEmpty())
    }

    @Test
    fun `搜索能按中文名 拼音 释义三路命中成语`() {
        val r = repo()
        r.installPackIdioms(listOf(PackIdioms(manifest("xihan-idioms"), listOf(idiom("own_xihan_idm_a")))))
        assertEquals(listOf("own_xihan_idm_a"), r.searchAll("凿空西域").idioms.map { it.id })
        assertEquals(listOf("own_xihan_idm_a"), r.searchAll("zaokongxiyu").idioms.map { it.id })
        assertEquals(listOf("own_xihan_idm_a"), r.searchAll("zao2 kong1 xi1 yu4").idioms.map { it.id })
        assertEquals(listOf("own_xihan_idm_a"), r.searchAll("前所未有的通道").idioms.map { it.id })
        assertTrue(r.searchAll("完全不存在的词").idioms.isEmpty())
    }

    @Test
    fun `卸载成语包后整体回退`() {
        val r = repo()
        r.installPackIdioms(listOf(PackIdioms(manifest("xihan-idioms"), listOf(idiom("own_xihan_idm_a")))))
        assertEquals(1, r.idioms().size)
        r.installPackIdioms(emptyList())
        assertTrue(r.idioms().isEmpty())
        assertNull(r.idiomById("own_xihan_idm_a"))
        assertTrue(r.idiomsForEvent("e1").isEmpty())
    }
}
