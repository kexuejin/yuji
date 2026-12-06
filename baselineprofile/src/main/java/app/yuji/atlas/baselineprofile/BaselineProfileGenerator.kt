package app.yuji.atlas.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 基线档案（Baseline Profile）采集器。
 *
 * 目的：release 包没有 baseline profile 时，地图首帧与首次拖动还要走解释执行/JIT，
 * 实测「启动后第一次交互」29ms、之后 17ms。这里用 :baselineprofile 测试模块驱动真实
 * 启动 + 地图平移/缩放 + 人物页 + 人物卡 + 时间轴，把 ART 采到的热点方法固化进
 * baseline-prof，随 release 包编译（AOT）后消除这段预热。
 *
 * 运行：./gradlew :baselineprofile:connectedBenchmarkAndroidTest \
 *   -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules=BaselineProfile
 * 产物：androidApp/src/release/generated/baselineProfiles/baseline-prof.txt
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    @Test
    fun startupAndAtlasInteractions() = baselineProfileRule.collect(
        packageName = "app.yuji.atlas",
        includeInStartupProfile = true,
    ) {
        pressHome()
        startActivityAndWait()

        // 首装会弹新手引导卡；点「从这里开始」关掉（已关过则没有这个节点，直接跳过）。
        val intro = device.findObject(By.text("从这里开始"))
        if (intro != null) {
            intro.click()
            device.waitForIdle()
        }

        // 地图：平移四个方向 + 双击放大（覆盖疆域/水系/地名/标签/相机换算等热点）。
        val (w, h) = device.displayWidth to device.displayHeight
        val cx = w / 2f
        val cy = (h * 0.5f).toInt()
        repeat(2) {
            device.swipe((w * 0.25f).toInt(), cy, (w * 0.75f).toInt(), cy, 20)
            device.swipe((w * 0.75f).toInt(), cy, (w * 0.25f).toInt(), cy, 20)
            device.swipe(cx.toInt(), (h * 0.35f).toInt(), cx.toInt(), (h * 0.65f).toInt(), 20)
            device.swipe(cx.toInt(), (h * 0.65f).toInt(), cx.toInt(), (h * 0.35f).toInt(), 20)
        }
        val zoomIn = device.findObject(By.text("＋"))
        repeat(2) {
            zoomIn?.click()
            device.waitForIdle()
        }
        device.findObject(By.text("全图"))?.click()
        device.waitForIdle()

        // 时间轴：拖动年份滚轴（触发快照加载/缓存/重绘）。
        repeat(3) {
            device.swipe((w * 0.15f).toInt(), (h * 0.855f).toInt(), (w * 0.85f).toInt(), (h * 0.855f).toInt(), 20)
            device.swipe((w * 0.85f).toInt(), (h * 0.855f).toInt(), (w * 0.15f).toInt(), (h * 0.855f).toInt(), 20)
        }

        // 人物页：滚动列表 + 打开第一张人物卡（关系图/证据 chips/书影音都在这里）。
        device.findObject(By.text("人物"))?.click()
        device.waitForIdle()
        // 用 swipe 代替 fling：UiObject2.fling(Direction, speed) 的 speed 单位是 px/s，
        // 传 3 会低于最小 fling 速度直接抛 IllegalArgumentException（本项目实测踩到）。
        repeat(2) {
            device.swipe(cx.toInt(), (h * 0.75f).toInt(), cx.toInt(), (h * 0.4f).toInt(), 20)
            device.swipe(cx.toInt(), (h * 0.4f).toInt(), cx.toInt(), (h * 0.75f).toInt(), 20)
        }
        device.waitForIdle()
        device.findObject(By.text("李广"))?.click() ?: device.findObject(By.text("周亚夫"))?.click()
        device.waitForIdle()
        device.swipe(cx.toInt(), (h * 0.75f).toInt(), cx.toInt(), (h * 0.35f).toInt(), 20)
        device.waitForIdle()
        device.pressBack()
        device.waitForIdle()

        // 回到年谱，确保退出时主线程/渲染线程的常用路径都被采到。
        device.findObject(By.text("年谱"))?.click()
        device.waitForIdle()
    }
}
