package app.yuji.atlas

import app.yuji.atlas.map.MapCameraState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 折带「复位」只在用户手动动过镜头后出现，自动取景后必须消失。 */
class MapCameraStateTest {
    @Test
    fun manualMoveFlagSurvivesUntilResetOrAutoFit() {
        val cam = MapCameraState()
        assertFalse(cam.userMoved, "初始相机不应显示复位入口")

        cam.markUserMoved()
        assertTrue(cam.userMoved)

        // 自动取景写回：镜头已是 fit 结果，复位入口应消失
        cam.clearUserMoved()
        assertFalse(cam.userMoved)

        // 复位：既清标记，也把相机交还给「未初始化」让 fit 重算
        cam.zoom = 3.2f
        cam.panX = 120f
        cam.panY = -40f
        cam.markUserMoved()
        cam.reset()
        assertFalse(cam.userMoved)
        assertEquals(-1f, cam.zoom)
        assertEquals(0f, cam.panX)
        assertEquals(0f, cam.panY)
    }
}
