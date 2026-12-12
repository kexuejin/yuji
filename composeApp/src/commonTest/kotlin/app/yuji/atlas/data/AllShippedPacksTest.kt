package app.yuji.atlas.data

import app.yuji.atlas.core.pack.Dimension
import app.yuji.atlas.core.pack.PackCities
import app.yuji.atlas.core.pack.PackContent
import app.yuji.atlas.core.pack.PackJourneys
import app.yuji.atlas.core.pack.PackPolities
import app.yuji.atlas.core.pack.PackSources
import app.yuji.atlas.core.pack.PackStore
import app.yuji.atlas.core.pack.TranslationLoad
import app.yuji.atlas.core.pack.TranslationPackReader
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 真实产物端到端：`packs/index.json` 里的每一个包都必须能被运行期接受，
 * 且它声明的每一个维度都能解码。
 *
 * 与 `verify_packs.py` 互补：那边管构建期协议契约，这里管 Kotlin 反序列化与装载路径——
 * 门禁绿但运行期解码失败（字段名/类型漂移）是这层唯一能抓到的回归。
 */
class AllShippedPacksTest {

    @Test
    fun every_shipped_pack_loads_and_decodes_its_dimensions() = runTest {
        val repo = AtlasRepository(assets = app.yuji.atlas.core.BundledAssetSource())
        assertTrue(repo.load().isSuccess, "真实 base 数据应能加载（jvmTest 跑在 composeResources 上）")
        val load = PackStore(repo.assets).load(AtlasRepository.BASE_SCHEMA_VERSION)
        assertTrue(load.rejected.isEmpty(), "已发布的包不应被拒：${load.rejected}")
        assertTrue(load.packs.size >= 18, "index 里的包应全部装载，实际 ${load.packs.size}")

        val content = PackContent(repo.assets)
        val translations = TranslationPackReader(repo.assets)
        for (pack in load.packs) {
            for (file in pack.files) {
                when (file.dimension?.uppercase()) {
                    "EVENTS" -> content.events(pack)
                    "RELATIONS" -> content.relations(pack)
                    "RESOURCES" -> content.resources(pack)
                    "WORLD_SYNC" -> content.worldSync(pack)
                    "PERSONS" -> content.persons(pack)
                    "ARCS" -> content.arcs(pack)
                    "THEMES" -> content.themes(pack)
                    "CITIES" -> content.cities(pack)
                    "POLITIES" -> content.polities(pack)
                    "JOURNEYS" -> content.journeys(pack)
                    "SOURCES" -> content.sources(pack)
                    "GEOMETRY" -> content.geometry(pack)
                    "TEXT" -> assertTrue(
                        translations.load(pack) is TranslationLoad.Ok,
                        "${pack.id}/${file.path}: 译文包必须能被运行期接受",
                    )
                    null, "UNKNOWN" -> Unit
                }
            }
        }

        // v1 CITIES / POLITIES / JOURNEYS：三个维度从 RESERVED 转 ACTIVE 后，产物、运行期解码、
        // 装载与查询必须整条链路都通。只测 decode 会漏「解码成功但没装进 repo / 查询取不到」的回归。
        val cities = load.packs.flatMap { pack ->
            content.cities(pack).let { list -> if (list.isEmpty()) emptyList() else listOf(PackCities(pack, list)) }
        }
        val polities = load.packs.flatMap { pack ->
            content.polities(pack).let { list -> if (list.isEmpty()) emptyList() else listOf(PackPolities(pack, list)) }
        }
        val journeys = load.packs.flatMap { pack ->
            content.journeys(pack).let { list -> if (list.isEmpty()) emptyList() else listOf(PackJourneys(pack, list)) }
        }
        val sources = load.packs.flatMap { pack ->
            content.sources(pack).let { list -> if (list.isEmpty()) emptyList() else listOf(PackSources(pack, list)) }
        }
        assertTrue(cities.isNotEmpty(), "已发布产物里应有包级城池档案（CITIES）")
        assertTrue(polities.isNotEmpty(), "已发布产物里应有包级政权档案（POLITIES）")
        assertTrue(journeys.isNotEmpty(), "已发布产物里应有包级行旅路线（JOURNEYS）")
        assertTrue(sources.isNotEmpty(), "已发布产物里应有包级史源档案（SOURCES）")

        val packCityCount = cities.sumOf { it.cities.size }
        val packPolityCount = polities.sumOf { it.polities.size }
        val packJourneyCount = journeys.sumOf { it.journeys.size }

        repo.installPackCities(cities)
        repo.installPackPolities(polities)
        repo.installPackJourneys(journeys)
        repo.installPackSources(sources)
        assertTrue(
            repo.cities().size >= packCityCount,
            "包级城池必须真的进 repo.cities()（包 $packCityCount 条，实际 ${repo.cities().size}）",
        )
        for (blob in cities) {
            val sample = blob.cities.first()
            assertTrue(
                repo.cities().any { it.modern == sample.modern },
                "${blob.manifest.id}: 城池 ${sample.modern} 装进 repo 后必须能查到",
            )
        }
        for (blob in polities) {
            val sample = blob.polities.first()
            assertTrue(
                repo.polities().any { it.key == sample.key },
                "${blob.manifest.id}: 政权 ${sample.key} 装进 repo 后必须出现在 repo.polities()",
            )
            val dynastyKey = blob.manifest.scope.dynasties.firstOrNull()
            if (dynastyKey != null && repo.allEvents().any { it.dynastyKey == dynastyKey }) {
                assertTrue(
                    repo.politiesFor(dynastyKey).isNotEmpty(),
                    "${blob.manifest.id}: 朝代 $dynastyKey 的政权查询不应为空",
                )
            }
            assertTrue(packPolityCount >= blob.polities.size, "政权计数自检")
        }
        for (blob in journeys) {
            // 行旅 key 既可能是本包人物（own_<dynasty>_），也可能是 base 人物（tangxuanzong 这类）。
            // 两种都必须在 repo 里按 key 取得到，否则「人物页行迹入口」对名人永远不显示。
            for (journey in blob.journeys) {
                assertTrue(
                    repo.journeyForPerson(journey.key) != null,
                    "${blob.manifest.id}: 行旅 ${journey.key} 必须能按 key 取到（界面按人物 key 取行迹）",
                )
            }
        }
        for (blob in sources) {
            val sample = blob.sources.first { it.sources.isNotEmpty() }
            assertTrue(
                repo.sourcesFor(sample.eventId).isNotEmpty(),
                "${blob.manifest.id}: 史源 ${sample.eventId} 装进 repo 后必须能查到",
            )
        }
        assertTrue(packJourneyCount > 0, "行旅计数必须为正")

        // 行旅英文侧：Journey 的 shortEn/titleEn/spanEn 与站点六个 En 字段都是**派生**的
        // （不调模型、从事件数据换算），所以这里能要求覆盖率 100% —— 缺一个就说明派生规则断了，
        // 用户会在英文界面看到「英文行迹列表 + 中文站点正文」的割裂。
        for (blob in journeys) {
            for (journey in blob.journeys) {
                assertTrue(
                    journey.titleEn.isNotBlank() && journey.spanEn.isNotBlank(),
                    "${blob.manifest.id}: 行旅 ${journey.key} 缺英文标题/跨度",
                )
                for (stop in journey.stops) {
                    assertTrue(
                        stop.ancientEn.isNotBlank() && stop.titleEn.isNotBlank() && stop.descEn.isNotBlank(),
                        "${blob.manifest.id}: 行旅 ${journey.key} 的站点 ${stop.ancientZh} 缺英文",
                    )
                }
            }
        }

        // 包里声明了 arcs，就必须能按它自己的 dynastyKey 取到——否则数据在包里、
        // 界面永远空白（真实回归：探索页兴衰脉络对 8 个朝代整片空白）。
        val overlays = load.packs.mapNotNull { pack ->
            val arcs = if (pack.files.any { it.dimension?.uppercase() == "ARCS" }) content.arcs(pack) else emptyList()
            if (arcs.isEmpty()) null else NarrativeOverlay(
                arcs = arcs,
                priority = pack.priority,
                mergeMode = pack.merge,
                errata = pack.kind == app.yuji.atlas.core.pack.PackKind.ERRATA,
            )
        }
        repo.narrative.installPackOverlays(overlays)
        for (pack in load.packs) {
            if (pack.files.none { it.dimension?.uppercase() == "ARCS" }) continue
            val declared = content.arcs(pack).map { it.dynastyKey }.distinct()
            for (key in declared) {
                val stages = repo.narrative.arcForPolity(key)
                assertTrue(
                    stages.isNotEmpty(),
                    "${pack.id}: 包内 arcs 声明 dynastyKey=$key，但运行期取不到脉络（数据在包里、界面空白）",
                )
                assertEquals(4, stages.size, "${pack.id}/$key: 兴衰脉络应为 4 段")
            }
        }
    }
}
