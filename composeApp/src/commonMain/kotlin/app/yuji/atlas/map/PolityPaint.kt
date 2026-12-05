package app.yuji.atlas.map

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * 疆域配色与水系分级（2026-12-01 「地图要比网页好」改造）。
 *
 * 上游快照的 polity feature 本来就带 `tint`（十六进制）与 `role`（main/rival），水系带 `rank`，
 * 但这两组字段此前没有解析，所有朝代都被画成同一个青绿色、所有河流同一个线宽——
 * 于是「战国七雄」与「大一统」在移动端看起来是同一张图，这是与网页版观感差距最大的一处。
 *
 * 解析放在纯函数里：颜色转换与分级都是有唯一正确答案的事，必须能单测，
 * 不能埋在 Canvas 的 draw 作用域里靠截图判定。
 */

/** 上游 tint → Color。接受 `#RRGGBB` / `RRGGBB` / `#AARRGGBB`；非法或缺省返回 null（回退主题青）。 */
internal fun parseTint(hex: String?): Color? {
    val s = hex?.trim()?.removePrefix("#") ?: return null
    if (s.length != 6 && s.length != 8) return null
    val v = s.toLongOrNull(16) ?: return null
    return if (s.length == 6) Color(0xFF000000L or v) else Color(v)
}

/**
 * 疆域填充色：把上游 tint 往宣纸色上抬一档。
 *
 * 直接用 tint 会「脏」——上游的 #3d3934（秦）、#7a4988（魏）是给白底网页配的深色，
 * 叠在晕渲地形上 alpha=0.3 就变成一片灰绿，七个国看起来都是同一块土。
 * 与纸色混合后是「纸上的淡彩」，色相还在、明度提上来，地形也压不住它。
 */
internal fun territoryFill(tint: Color, paper: Color, isMain: Boolean): Color =
    lerp(tint, paper, if (isMain) 0.34f else 0.5f)

/**
 * 批次 E3：深色模式下的疆域配色。
 *
 * 浅色的「抬向纸色」逻辑在暗底上会把七雄一起抬成同一片深灰——纸是暗的，抬向暗就是压暗，
 * 色相全糊掉；政权名用上游 tint 直接画则更糟：秦是 #3d3934、魏是 #7a4988，
 * 深字压深底，真机上几乎读不出来。
 * 深色下改成「抬向中间调」：填充往 #4A4034（surfaceVariant）靠，描边与题字往亮纸色靠，
 * 明度上去了、色相还认得住，与浅色模式是同一套上游色，只是换了混色基准。
 */
internal fun territoryFillDark(tint: Color, isMain: Boolean): Color =
    lerp(tint, Color(0xFF4A4034), if (isMain) 0.26f else 0.42f)

/** 深色下巴/界线：往亮纸色提一档，否则相邻两块地盘的缝在暗底上消失。 */
internal fun territoryStrokeDark(tint: Color): Color = lerp(tint, Color(0xFFEDE3CF), 0.38f)

/** 深色下政权题字的墨色：比描边再亮一档，小字号才站得住。 */
internal fun polityLabelInk(tint: Color, dark: Boolean): Color =
    if (dark) lerp(tint, Color(0xFFF6EEDC), 0.62f) else tint

/**
 * 疆域填充/描边不透明度。主角政权（role=main）稍重，其余（rival/未标）略轻：
 * 一张图上七八个政权若同权重，边界会糊成一片，反而看不出「谁在这年当主角」。
 */
internal fun territoryFillAlpha(role: String?): Float = if (role == "main") 0.92f else 0.82f

/** 河流线宽按上游 rank（1–5）分级：主干 1.9px、次干 1.35px、支流 0.95px。 */
internal fun riverWidth(rank: Int?): Float = when {
    rank == null -> 0.95f
    rank >= 4 -> 1.9f
    rank == 3 -> 1.35f
    else -> 0.95f
}

/** 湖泊填充不透明度：大湖（rank≥3）更深一点，小湖轻，避免满屏都是同色水塘。 */
internal fun lakeFillAlpha(rank: Int?): Float = if ((rank ?: 0) >= 3) 0.26f else 0.18f
