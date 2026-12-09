package app.yuji.atlas.data

import app.yuji.atlas.core.pack.PackContent
import app.yuji.atlas.core.pack.PackPersons
import app.yuji.atlas.core.pack.PackStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 示范包端到端（v0.4.0 PERSONS 维度）。
 *
 * 这个测试读的是仓库里真实打包出的 `packs/xihan-wudi`：PackStore 必须接受、
 * persons 维度必须能解码、装包后人物进检索索引、卸载后整体回退。
 * 与 tools/build-data/verify_packs.py 的双向门禁互补——那边管构建期契约，这里管运行期。
 */
class XihanPackTest {

    @Test
    fun shipped_demo_pack_loads_and_merges_persons() = runTest {
        val repo = AtlasRepository(assets = app.yuji.atlas.core.BundledAssetSource())
        assertTrue(repo.load().isSuccess, "真实 base 数据应能加载（jvmTest 跑在 composeResources 上）")
        val load = PackStore(repo.assets).load(AtlasRepository.BASE_SCHEMA_VERSION)
        assertTrue(load.rejected.isEmpty(), "示范包不应被拒：${load.rejected}")
        val pack = load.packs.single { it.id == "xihan-wudi" }
        assertEquals(5, pack.requiresBaseSchema, "包必须声明当前 base schema（Pack Protocol v1 = 5）")

        val persons = PackContent(repo.assets).persons(pack)
        assertEquals(5, persons.size, "示范包声明 5 位 base 人物表里没有的西汉人物")
        assertTrue(persons.all { it.key.startsWith("own_xihan_pe_") }, "新增人物必须自带命名空间")
        assertEquals("汉景帝", persons.single { it.key == "own_xihan_pe_jingdi" }.zh)

        // 装包：人物进 persons() 与 personIndex（中文名/别名/key 三路都要能查）
        repo.installPackPersons(listOf(PackPersons(pack, persons)))
        assertEquals("汉景帝", repo.findPerson("own_xihan_pe_jingdi")?.zh)
        assertEquals("own_xihan_pe_liguang", repo.findPerson("飞将军")?.key)
        assertNotNull(repo.findPerson("周亚夫"))

        // 卸包：整体回退，不能残留半装状态
        repo.installPackPersons(emptyList())
        assertNull(repo.findPerson("own_xihan_pe_jingdi"))
        assertNotNull(repo.findPerson("hanwudi"), "base 人物必须仍在")
    }
}
