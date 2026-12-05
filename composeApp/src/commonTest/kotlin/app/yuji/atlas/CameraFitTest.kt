package app.yuji.atlas

import app.yuji.atlas.map.Viewport
import app.yuji.atlas.map.fitToBbox
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 多人并看自动取景的数学门禁。
 *
 * 关注点不是「数字好看」，而是：取景后整条路线真的落在视口内（用 Viewport 反投影验证），
 * 否则等于什么都没做——而这正是并看最容易假绿的地方（代码跑了、路线仍在画面外）。
 */
class CameraFitTest {

    private val world = listOf(58.0, 2.0, 152.0, 62.0)

    /** 李白：碎叶城(75.2, 42.7) → 苏州(121.0, 31.3)，横跨约 46° 经度。 */
    private val libaiRoute = listOf(75.2, 30.5, 121.0, 42.7)

    @Test
    fun 取景后路线两端都落在手机竖屏视口内() {
        val w = 1080f
        val h = 2400f
        val fit = fitToBbox(world, libaiRoute, w, h)
        val vp = Viewport(world, w, h, fit.zoom, fit.panX, fit.panY)

        val (westX, northY) = vp.toScreen(75.2, 42.7)
        val (eastX, southY) = vp.toScreen(121.0, 30.5)

        assertTrue(westX in 0f..w, "西端 x=$westX 越界（zoom=${fit.zoom}, panX=${fit.panX}）")
        assertTrue(eastX in 0f..w, "东端 x=$eastX 越界（zoom=${fit.zoom}, panX=${fit.panX}）")
        assertTrue(northY in 0f..h, "北端 y=$northY 越界（panY=${fit.panY}）")
        assertTrue(southY in 0f..h, "南端 y=$southY 越界（panY=${fit.panY}）")
    }

    @Test
    fun 跨西域路线必须真的放大_而不是沿用全国视野() {
        val fit = fitToBbox(world, libaiRoute, 1080f, 2400f)
        // 默认 cover 视野在竖屏是 3.4× 左右，路线仍露出大半在画面外；
        // 取景后必须比 1× 明显更近，否则说明根本没算
        assertTrue(fit.zoom > 1.5f, "zoom=${fit.zoom} 太小，等于没取景")
    }

    @Test
    fun 平板宽屏取景不越界() {
        val w = 2048f
        val h = 2732f
        val fit = fitToBbox(world, libaiRoute, w, h)
        val vp = Viewport(world, w, h, fit.zoom, fit.panX, fit.panY)
        val (westX, _) = vp.toScreen(75.2, 42.7)
        val (eastX, _) = vp.toScreen(121.0, 30.5)
        assertTrue(westX in 0f..w && eastX in 0f..w, "west=$westX east=$eastX")
    }

    @Test
    fun 单点目标不会把镜头推到上限() {
        // 同一城市多站：bbox 退化成一条线，必须靠最小跨度兜住
        val fit = fitToBbox(world, listOf(108.9, 34.2, 108.9, 34.2), 1080f, 2400f)
        assertTrue(fit.zoom <= 16f, "zoom=${fit.zoom} 触顶")
        assertTrue(fit.zoom >= 1f, "zoom=${fit.zoom} 小于 1，会缩到露白边")
    }

    @Test
    fun 目标等于全图时退化为整幅居中() {
        val fit = fitToBbox(world, world, 1080f, 2400f)
        assertEquals(1f, fit.zoom, 0.01f)
        assertEquals(0f, fit.panX, 1f)
        assertEquals(0f, fit.panY, 1f)
    }

    // ---- 并看图版：视口按路线比例开窗，要求「路线完整」且「底图盖满」，两者同时成立 ----

    /** 快照自带 bbox（实测值），与代码兜底的 [58,2,152,62] 不是同一个盒——纬度跨度 56.5° 而非 60°。 */
    private val snapshotBox = listOf(57.62, 5.93, 152.0, 62.43)

    /** 三人并看的真实包围盒：碎叶城(75.29,42.83) → 江南(119.41,29.56)。 */
    private val trioRoute = listOf(75.29, 29.56, 119.41, 42.83)

    @Test
    fun 图版开窗后路线完整且底图盖满视口() {
        // 按路线比例开窗：1080 宽、1080/3.32 ≈ 325 高（真机尺寸）
        val w = 1080f
        val h = 325f
        val fit = fitToBbox(snapshotBox, trioRoute, w, h)
        val vp = Viewport(snapshotBox, w, h, fit.zoom, fit.panX, fit.panY)

        val (westX, northY) = vp.toScreen(75.29, 42.83)
        val (eastX, southY) = vp.toScreen(119.41, 29.56)
        assertTrue(westX >= 0f && eastX <= w, "路线东西端越界：west=$westX east=$eastX")
        assertTrue(northY >= 0f && southY <= h, "路线南北端越界：north=$northY south=$southY")

        // 底图盖满：世界四角必须全部在视口外（否则视口里会露出纸底）
        val (wl, wn) = vp.toScreen(snapshotBox[0], snapshotBox[3])
        val (er, ss) = vp.toScreen(snapshotBox[2], snapshotBox[1])
        assertTrue(wl <= 0f && er >= w, "底图未横向盖满：left=$wl right=$er")
        assertTrue(wn <= 0f && ss >= h, "底图未纵向盖满：top=$wn bottom=$ss")
    }

    /**
     * 回归守卫：取景的世界盒与投影的世界盒必须一致。
     *
     * 真机 bug：取景用兜底 [58,2,152,62]、投影用快照 bbox，差 7.8%，路线被视口下沿切掉半截。
     * 这里刻意用错配复现切边——如果哪天有人把两处又改成不同源，这个断言会立刻变红。
     */
    @Test
    fun 世界盒错配会切边_所以两处必须同源() {
        val w = 1080f
        val h = 325f
        val wrong = fitToBbox(world, trioRoute, w, h)          // 兜底世界盒
        val vp = Viewport(snapshotBox, w, h, wrong.zoom, wrong.panX, wrong.panY) // 快照世界盒
        val (_, southY) = vp.toScreen(119.41, 29.56)
        assertTrue(southY > h, "错配后南端应当在视口外（实测 y=$southY > $h），否则本断言失去意义")
    }
}
