package app.yuji.atlas.map

/**
 * 地名标注避让（review-map P2）：放大后 87 城池标签在中原互压。
 *
 * 纯算法、无 Compose 依赖，放 commonMain 供 jvmTest 反向验证：
 * - 按优先级（事件/关隘 > 城池）+ 从上到下、从左到右稳定排序；
 * - 每个锚点尝试 4 个候选位置（右/左/下/上），取第一个「落在画布内且不与已放置标签相交」的位置；
 * - 全部冲突或越界则该标签放弃（返回 null），宁可少标一个也不糊成一团。
 *
 * 坐标均为屏幕像素（Viewport.toScreen 已含 zoom/pan），与 AtlasMapView 的 drawText
 * 在同一空间；每次重组随相机重算，避让结论始终对应当前视野。
 *
 * 尺寸全部来自 textMeasurer 实测（宽 + 高），**不再硬编码**：曾把底衬高写死 19px，
 * 而 11.sp 中文在 420dpi 上约 40px，文字被裁成一条横带、地名完全读不出来——
 * golden 只比像素，把这个「假绿」冻结成了基准（见 2026-12-01 报告）。
 */

/** 一个标签的锚点：mark 点屏幕坐标 + 半径 + 优先级（越小越优先）+ 实测文字宽高。 */
internal data class LabelAnchor(
    val x: Float,
    val y: Float,
    val radius: Float,
    val priority: Int,
    val textWidth: Float,
    val textHeight: Float,
)

/** 已放置标签的矩形（底衬），提供矩形相交判定。 */
internal data class LabelBox(val x: Float, val y: Float, val w: Float, val h: Float) {
    internal fun intersects(o: LabelBox): Boolean =
        x < o.x + o.w && x + w > o.x && y < o.y + o.h && y + h > o.y
}

/** 底衬相对文字的内边距（px）：左右各 3，上下各 2。 */
/** 标签文字宽度护栏（px，density=3 下约 12 个 12sp 汉字）：只为挡脏数据，不参与正常排版。 */
internal const val LABEL_MAX_TEXT_WIDTH = 420f

internal const val LABEL_PAD_X = 3f
internal const val LABEL_PAD_Y = 2f

/**
 * 给每个锚点分配不重叠的位置，返回与 [anchors] 等长的列表（null = 放弃该标签）。
 * [canvasW]/[canvasH] 为画布像素尺寸；盒高由各锚点实测 [LabelAnchor.textHeight] 决定，
 * 不再用常量——常量会裁字（见类注释）。
 * [obstacles] 是界面浮层（图例/搜索框/缩放按钮/时间轴胶囊）的屏幕矩形：标签视为「已被占位」，
 * 不许压到浮层上——真机发现「武威」直接压在「关隘」chip 上、底部标签糊进时间轴胶囊。
 */
internal fun resolveLabelBoxes(
    anchors: List<LabelAnchor>,
    canvasW: Float,
    canvasH: Float,
    obstacles: List<LabelBox> = emptyList(),
): List<LabelBox?> {
    // 浮层先入占位集合：它们不参与结果，只用来挡标签
    val blocked = obstacles.toMutableList()
    val result = arrayOfNulls<LabelBox>(anchors.size)
    // 稳定排序：优先级高者先占位，同级从上到下、从左到右，结果可重现
    val order = anchors.indices.sortedWith(
        compareBy<Int> { anchors[it].priority }.thenBy { anchors[it].y }.thenBy { anchors[it].x }
    )
    for (i in order) {
        val a = anchors[i]
        // 上限是「防脏数据」的护栏，不是排版预算：原值 200px 在 density=3 下只有
        // 12sp 汉字的 6 个字宽，而政权名普遍 6-8 字（大越（安南）、孔雀帝国（槊）…），
        // 于是被这一刀切成「大越（安」——真机 1054 年一眼可见的截断。
        // 抬到 420px（约 12 个汉字）后仍需护栏，但正常名字不再被削。
        val tw = a.textWidth.coerceAtMost(LABEL_MAX_TEXT_WIDTH)
        val th = a.textHeight.coerceAtLeast(1f)
        // 4 个候选位置：右侧（默认）→ 左侧 → 下方 → 上方；纵向默认与锚点居中对齐
        val midY = a.y - th / 2f
        val candidates = listOf(
            a.x + a.radius + 4f to midY,
            a.x - a.radius - 4f - tw to midY,
            a.x + a.radius + 4f to a.y + a.radius + 4f,
            a.x + a.radius + 4f to a.y - a.radius - 4f - th,
        )
        var chosen: LabelBox? = null
        for ((lx, ly) in candidates) {
            // 底衬矩形 = 文字左上角内缩 padding 后的外扩框
            val box = LabelBox(lx - LABEL_PAD_X, ly - LABEL_PAD_Y, tw, th + LABEL_PAD_Y * 2)
            val inCanvas = box.x >= 0f && box.y >= 0f &&
                box.x + box.w <= canvasW && box.y + box.h <= canvasH
            if (inCanvas && blocked.none { it.intersects(box) }) {
                chosen = box
                break
            }
        }
        if (chosen != null) {
            blocked.add(chosen)
            result[i] = chosen
        }
    }
    return result.toList()
}
