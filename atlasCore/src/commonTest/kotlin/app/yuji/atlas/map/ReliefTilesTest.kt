package app.yuji.atlas.map

import kotlin.math.abs
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 地形晕渲瓦片规划器的数学门禁。
 *
 * 这些用例都在钉「不测就会悄悄错」的几处：
 *  - 墨卡托行列 ↔ 经纬度的换算（错一格整幅图就平移半个瓦片）；
 *  - 层级阈值与迟滞（错了要么一直用糊底图，要么捏合时每档重取一屏瓦片）；
 *  - 视口枚举（少算一列就在屏幕边缘留纸色空带）；
 *  - 细级缺片的粗级回退（上游只发布含陆地的片，海上没有 z7，不回退就露底）；
 *  - 单屏片数上限退级（低端机一次解码几十张会掉帧）。
 */
class ReliefTilesTest {

    /** 512px 一片：z5 = 45.5、z6 = 91.0、z7 = 182.0 像素/度。 */
    @Test
    fun pixelsPerDegree_matchesTileGrid() {
        val tiles = ReliefTiles(512, mapOf(5 to setOf("22_10")))
        assertEquals(45.5111, tiles.pixelsPerDegreeAt(5), 0.001)
        assertEquals(91.0222, tiles.pixelsPerDegreeAt(6), 0.001)
        assertEquals(182.0444, tiles.pixelsPerDegreeAt(7), 0.001)
    }

    @Test
    fun mercator_tileEdges_areKnownValues() {
        // 反子午线与本初子午线：z5 共 32 列，每列 11.25°
        assertEquals(22.0, ReliefTiles.tileX(67.5, 5), 1e-9)
        assertEquals(0.0, ReliefTiles.tileX(-180.0, 5), 1e-9)
        assertEquals(32.0, ReliefTiles.tileX(180.0, 5), 1e-9)
        assertEquals(67.5, ReliefTiles.lonOfTile(22.0, 5), 1e-9)
        // 墨卡托的 y：北界是 85.05112878°，赤道在 16 行
        assertEquals(0.0, ReliefTiles.tileY(ReliefTiles.MERCATOR_MAX_LAT, 5), 1e-6)
        assertEquals(16.0, ReliefTiles.tileY(0.0, 5), 1e-6)
        assertEquals(ReliefTiles.MERCATOR_MAX_LAT, ReliefTiles.latOfTile(0.0, 5), 1e-6)
        // 标准 XYZ 网格的已知值：z5 第 10 行上边界 55.7766°N、第 12 行 40.9799°N
        assertEquals(55.776573, ReliefTiles.latOfTile(10.0, 5), 1e-5)
        assertEquals(40.979898, ReliefTiles.latOfTile(12.0, 5), 1e-6)
        // 超出投影极限的纬度要被夹住，不能算出无穷
        assertTrue(ReliefTiles.tileY(89.0, 5).isFinite())
    }

    /** 底图（15 px/度）没被明显放大时不铺瓦片；放大后按「不小于所需的 90%」挑层级。 */
    @Test
    fun levelFor_respectsBaseResolutionAndThresholds() {
        val tiles = ReliefTiles(512, mapOf(5 to setOf("22_10"), 6 to setOf("44_20"), 7 to setOf("88_40")))
        // 15 × 1.2 = 18：默认手机视口 11.49 px/度，连底图都没放满 ⇒ 不铺
        assertNull(tiles.levelFor(11.49f))
        assertNull(tiles.levelFor(18f))
        // 20 → z5（45.5 ≥ 20×0.9=18）
        assertEquals(5, tiles.levelFor(20f))
        assertEquals(5, tiles.levelFor(45f))
        // 60 → z6（91 ≥ 54）；120 → z7（182 ≥ 108）
        assertEquals(6, tiles.levelFor(60f))
        assertEquals(7, tiles.levelFor(120f))
        // 比最细层级还细：用最细的，宁可放大
        assertEquals(7, tiles.levelFor(400f))
    }

    /** 迟滞：当前层级的分辨率落在所需的 0.65×–2.4× 之间就保留，捏合时不再换层级。 */
    @Test
    fun levelFor_hysteresis_keepsCurrentLevel() {
        val tiles = ReliefTiles(512, mapOf(5 to setOf("22_10"), 6 to setOf("44_20"), 7 to setOf("88_40")))
        // 从 z6 起步：91 px/度 在 40×0.65=26 与 40×2.4=96 之间 ⇒ 保留 z6（不跳 z5）
        assertEquals(6, tiles.levelFor(40f, current = 6))
        // 需求滑到 100：z6 的 91 < 100×0.65=65？不，91 ≥ 65 且 ≤ 240 ⇒ 仍保留
        assertEquals(6, tiles.levelFor(100f, current = 6))
        // 需求滑到 250：z6 的 91 < 250×0.65=162 ⇒ 换到 z7（182 ≥ 225×0.9）
        assertEquals(7, tiles.levelFor(250f, current = 6))
        // 需求缩到 20：z6 的 91 > 20×2.4=48 ⇒ 换到 z5
        assertEquals(5, tiles.levelFor(20f, current = 6))
    }

    @Test
    fun plan_isNull_beforeBaseIsUpscaled() {
        val tiles = fullGrid(5)
        // 手机默认视野：1080×2400 竖屏，bbox 94°×60° ⇒ 11.49 px/度
        assertNull(tiles.plan(Viewport(BBOX, 1080f, 2400f), marginPx = 0f))
    }

    /** zoom=4 时 25.5 px/度 ⇒ z5；枚举结果要真的盖住视口，不能少一列。 */
    @Test
    fun plan_coversViewport() {
        val tiles = fullGrid(5)
        val vp = Viewport(BBOX, 600f, 600f, zoom = 4f)
        val plan = assertNotNull(tiles.plan(vp, 0f))
        assertEquals(5, plan.level)
        assertTrue(plan.tiles.isNotEmpty())
        val (west, north) = vp.fromScreen(0f, 0f)
        val (east, south) = vp.fromScreen(vp.width, vp.height)
        // 视口四角都被某片盖住（取片中心点判断，容许 1e-9 的边界误差）
        for ((lon, lat) in listOf(west to north, east to south)) {
            assertTrue(
                plan.tiles.any { t ->
                    lon >= t.lonWest - 1e-9 && lon <= t.lonEast + 1e-9 &&
                        lat >= t.latSouth - 1e-9 && lat <= t.latNorth + 1e-9
                },
                "视口角 (${lon}, ${lat}) 没有被覆盖",
            )
        }
        // 每片四角都自洽（东南象限的片：西<东、南<北）
        for (t in plan.tiles) {
            assertTrue(t.lonWest < t.lonEast && t.latSouth < t.latNorth, "片 ${t.key} 四角不自洽")
        }
    }

    /** 上游只发布含陆地的片：细层级缺片要退回粗层级，而不是留空。 */
    @Test
    fun plan_fallsBackToCoarserLevel_whenDetailTileMissing() {
        // 视口中心定在 (83°E, 31°N)：z6/z5 各有该处的片，z7 只有别处一片
        val lon = 83.0
        val lat = 31.0
        val z7 = "${floor(ReliefTiles.tileX(lon, 7)).toInt()}_${floor(ReliefTiles.tileY(lat, 7)).toInt()}"
        val z6 = "${floor(ReliefTiles.tileX(lon, 6)).toInt()}_${floor(ReliefTiles.tileY(lat, 6)).toInt()}"
        val z5 = "${floor(ReliefTiles.tileX(lon, 5)).toInt()}_${floor(ReliefTiles.tileY(lat, 5)).toInt()}"
        // z7 有片、但不在视口里 ⇒ 规划会选 z7，然后逐片回退
        val tiles = ReliefTiles(512, mapOf(5 to setOf(z5), 6 to setOf(z6), 7 to setOf("0_0")))
        val vp = Viewport(listOf(80.0, 29.0, 86.0, 33.0), 600f, 600f, zoom = 3f)
        assertTrue(vp.pixelsPerDegree >= 182f, "用例前提：该视口应处于 z7 分辨率")
        val plan = assertNotNull(tiles.plan(vp, 0f))
        assertEquals(7, plan.level, "规划层级应为 z7")
        assertTrue(plan.tiles.isNotEmpty())
        val covering = plan.tiles.filter { t ->
            lon >= t.lonWest && lon <= t.lonEast && lat >= t.latSouth && lat <= t.latNorth
        }
        assertTrue(covering.isNotEmpty(), "视口中心必须有片覆盖")
        // z7 不在包里 ⇒ 覆盖中心的片是 z6（或更粗），且被标记为非顶层
        val centerTile = covering.minBy { if (it.z == 7) 0 else 1 }
        assertEquals(6, centerTile.z, "应回退到 z6 片，实际 ${centerTile.z}")
        assertTrue(!centerTile.topLevel, "回退片必须标 topLevel=false")
        // 视口里根本没有 z7 片：回退之后不该出现「索引里有、但不在视口」的幽灵片
        assertTrue(plan.tiles.none { it.z == 7 }, "视口外的 z7 片不应进入计划")
    }

    /** 细层级真有的片要标 topLevel=true（绘制层据此区分「顶格清晰」与「回退凑数」）。 */
    @Test
    fun plan_marksDetailTileAsTopLevel_whenPresent() {
        val lon = 83.0
        val lat = 31.0
        val z7 = "${floor(ReliefTiles.tileX(lon, 7)).toInt()}_${floor(ReliefTiles.tileY(lat, 7)).toInt()}"
        val tiles = ReliefTiles(512, mapOf(7 to setOf(z7)))
        val vp = Viewport(listOf(80.0, 29.0, 86.0, 33.0), 600f, 600f, zoom = 3f)
        val plan = assertNotNull(tiles.plan(vp, 0f))
        assertEquals(7, plan.level)
        val top = plan.tiles.firstOrNull { it.z == 7 }
        assertNotNull(top, "z7 片在包里，计划里必须有它")
        assertTrue(top.topLevel)
        assertTrue(lon >= top.lonWest && lon <= top.lonEast)
        assertTrue(lat >= top.latSouth && lat <= top.latNorth)
    }

    /** 片数超过上限就往粗层级退：宁可糊一点，也不要在低端机上一次解码几十张。 */
    @Test
    fun plan_demotesLevel_whenTooManyTiles() {
        val tiles = fullGrid(5, 6)
        // 巨大缓存边距 ⇒ 视口外扩到几乎全球，z6 需要几百片
        val vp = Viewport(BBOX, 400f, 400f, zoom = 14f)
        assertTrue(vp.pixelsPerDegree > 50f, "用例前提：该视口应处于 z6 分辨率")
        val plan = assertNotNull(tiles.plan(vp, marginPx = 4000f))
        assertEquals(5, plan.level, "片数超限应退到 z5")
    }

    @Test
    fun parse_readsIndexJson() {
        val json = """{"tileSize":512,"levels":{"5":["22_10","23_10"],"6":["44_20"]}}"""
        val tiles = ReliefTiles.parse(json)
        assertEquals(listOf(5, 6), tiles.availableLevels)
        assertTrue(tiles.contains(5, 22, 10))
        assertTrue(tiles.contains(6, 44, 20))
        assertTrue(!tiles.contains(6, 22, 10), "粗层级片号不能在细层级命中")
        assertTrue(!tiles.contains(7, 88, 40), "索引里没有的层级不算命中")
    }

    /** 老数据包没有 terrain/：索引为空时一律不铺瓦片，不能崩。 */
    @Test
    fun emptyLevels_neverPlan() {
        val tiles = ReliefTiles.parse("""{"tileSize":512,"levels":{}}""")
        assertTrue(tiles.availableLevels.isEmpty())
        assertNull(tiles.levelFor(500f))
        assertNull(tiles.plan(Viewport(BBOX, 600f, 600f, zoom = 4f), 0f))
    }

    @Test
    fun assetPath_matchesBundleLayout() {
        val tiles = fullGrid(6)
        val plan = assertNotNull(tiles.plan(Viewport(BBOX, 600f, 600f, zoom = 4f), 0f))
        for (t in plan.tiles) {
            assertEquals("files/atlas/terrain/${t.z}/${t.x}/${t.y}.webp", t.assetPath)
            assertEquals("${t.z}/${t.x}/${t.y}", t.key)
        }
    }

    private fun fullGrid(vararg levels: Int): ReliefTiles {
        val map = levels.associateWith { z ->
            val n = 1 shl z
            buildSet {
                for (x in 0 until n) for (y in 0 until n) add("${x}_${y}")
            }
        }
        return ReliefTiles(512, map)
    }

    private companion object {
        /** App 的经纬 bbox（与 Projection.kt 的 Viewport 默认一致）。 */
        val BBOX = listOf(58.0, 2.0, 152.0, 62.0)
    }
}
