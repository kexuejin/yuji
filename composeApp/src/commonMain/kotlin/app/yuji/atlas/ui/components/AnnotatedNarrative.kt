package app.yuji.atlas.ui.components

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import app.yuji.atlas.engine.Mention
import app.yuji.atlas.engine.MentionIndex
import app.yuji.atlas.engine.MentionKind
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.theme.AtlasColors

/**
 * 带「内容高亮点击」的叙述正文（原型方向 C 的运行时实现）。
 *
 * 原型 `docs/prototypes/relation-graph/dir-c-editorial.html` 的正文是作者手写分段
 * （`{type:"person", key}`），渲染成 `<span class="tok-person">` 并绑 `onclick`。
 * App 正文是整段纯字符串或轻量 Markdown [AnnotatedString]，所以在渲染时用 [MentionIndex]
 * 识别实体并标色，点按再按实体类型跳转：人物→人物抽屉、政权→政权档案、城池→沿革、关隘→关隘详情，
 * 并同步平滑聚焦地图镜头。
 *
 * 为什么不用 `LinkAnnotation.Clickable` + `withLink`：
 * 同一份正文在沿革卡里试过链接内联方案，实测**点按穿透到了下层地图**（卡片关闭 + 弹出
 * 地图「此处」气泡），说明这个容器里的 Text 没接住 link 的点击。改成自己算命中：
 * `onTextLayout` 拿到 [TextLayoutResult]，点按位置经 `getOffsetForPosition` 换成字符
 * 下标，再落到 [Mention] 区间上——不依赖 Text 内部链接实现，跨端行为一致。
 *
 * 视觉分两级：
 * 1. 可点提示：类型配色 + 下划线（人物朱砂、政权青、城池黛、关隘赭金，深色墨韵自动提亮）；
 * 2. 焦点高亮：[focusKey] 命中时加淡底——从关系图/人物页进来时，
 *    正文里提到他的地方整段亮起，对应原型里的双向高亮。
 */
@Composable
fun AnnotatedNarrativeText(
    state: AppState,
    text: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    focusKey: String? = null,
    dynastyKey: String? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    if (text.isBlank()) return
    val base = remember(text) { AnnotatedString(text) }
    AnnotatedNarrativeText(
        state = state,
        annotated = base,
        modifier = modifier,
        style = style,
        focusKey = focusKey,
        dynastyKey = dynastyKey,
        maxLines = maxLines,
        overflow = overflow,
    )
}

/**
 * 富文本重载：在保留已有 [AnnotatedString] 样式（如 AI 导游的 Markdown 加粗/列表）的前提下，
 * 叠加 [MentionIndex] 实体高亮与点按回跳，全站共用同一套点击命中与深色对比度逻辑。
 */
@Composable
fun AnnotatedNarrativeText(
    state: AppState,
    annotated: AnnotatedString,
    modifier: Modifier = Modifier.fillMaxWidth(),
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    focusKey: String? = null,
    dynastyKey: String? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    if (annotated.text.isBlank()) return
    // 词典仅收录中文实体名，英文界面直接渲染原文本跳过无意义扫描
    if (state.locale == app.yuji.atlas.ui.text.AppLocale.En) {
        Text(annotated, modifier = modifier, style = style, maxLines = maxLines, overflow = overflow)
        return
    }
    val index = state.mentionIndex()
    val effectiveDynasty = dynastyKey?.takeIf { it.isNotBlank() }
        ?: state.repo.dynastyKeyForYear(state.timeline.year()).ifBlank { null }
    // 正文或朝代上下文变化才重建标注：长文（事件 200 字、小传 500 字）在滚动里会重组很多次
    val mentions = remember(annotated.text, index, effectiveDynasty) {
        index.annotate(annotated.text, effectiveDynasty)
    }
    if (mentions.isEmpty()) {
        Text(annotated, modifier = modifier, style = style, maxLines = maxLines, overflow = overflow)
        return
    }
    MentionText(
        base = annotated,
        mentions = mentions,
        focusKey = focusKey,
        modifier = modifier,
        style = style,
        maxLines = maxLines,
        overflow = overflow,
        onOpen = { openMention(state, it) },
    )
}

/**
 * 正文 + 命中区间 → 可点文本。抽成独立 composable 是为了能在 JVM 上做 UI 门禁：
 * [AnnotatedNarrativeText] 需要整个 AppState，这里只要一段文字和回调。
 */
@Composable
internal fun MentionText(
    text: String,
    mentions: List<Mention>,
    focusKey: String?,
    modifier: Modifier = Modifier.fillMaxWidth(),
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    onOpen: (Mention) -> Unit,
) {
    val base = remember(text) { AnnotatedString(text) }
    MentionText(
        base = base,
        mentions = mentions,
        focusKey = focusKey,
        modifier = modifier,
        style = style,
        maxLines = maxLines,
        overflow = overflow,
        onOpen = onOpen,
    )
}

@Composable
internal fun MentionText(
    base: AnnotatedString,
    mentions: List<Mention>,
    focusKey: String?,
    modifier: Modifier = Modifier.fillMaxWidth(),
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    onOpen: (Mention) -> Unit,
) {
    val darkTheme = MaterialTheme.colorScheme.surface.red < 0.5f
    val annotated = remember(base, mentions, focusKey, darkTheme) {
        applyMentionsToAnnotated(base, mentions, focusKey, darkTheme)
    }
    var layout by remember(annotated) { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text = annotated,
        modifier = modifier.pointerInput(annotated, mentions, onOpen) {
            detectTapGestures { pos ->
                val offset = layout?.getOffsetForPosition(pos) ?: return@detectTapGestures
                mentionAt(mentions, offset)?.let(onOpen)
            }
        },
        style = style,
        maxLines = maxLines,
        overflow = overflow,
        onTextLayout = { layout = it },
    )
}

/**
 * 字符下标 → 命中的实体。下标落在实体区间内才算命中；落在标点/空白上返回 null，
 * 这样「点句子缝隙」不会误开别人的档案。区间是半开的 [start, end)。
 */
internal fun mentionAt(mentions: List<Mention>, offset: Int): Mention? =
    mentions.firstOrNull { offset >= it.start && offset < it.end }

/** 纯函数：正文 + 命中区间 → 带样式的 [AnnotatedString]，便于单测与复用。 */
internal fun buildNarrative(
    text: String,
    mentions: List<Mention>,
    focusKey: String?,
    darkTheme: Boolean = false,
): AnnotatedString = applyMentionsToAnnotated(AnnotatedString(text), mentions, focusKey, darkTheme)

/** 纯函数：在保留基础 [AnnotatedString] 样式（如 Markdown 加粗）的前提下叠加实体高亮配色与下划线。 */
internal fun applyMentionsToAnnotated(
    base: AnnotatedString,
    mentions: List<Mention>,
    focusKey: String? = null,
    darkTheme: Boolean = false,
): AnnotatedString {
    if (mentions.isEmpty()) return base
    return buildAnnotatedString {
        append(base)
        for (m in mentions) {
            if (m.start >= 0 && m.end <= base.length && m.start < m.end) {
                val lit = focusKey != null && m.key == focusKey
                addStyle(spanStyleFor(m, lit, darkTheme), m.start, m.end)
            }
        }
    }
}

/** 四种实体的配色：人物朱砂、政权石青、城池黛、关隘赭（深色墨韵下自动提亮保证对比度）。 */
internal fun spanStyleFor(m: Mention, lit: Boolean, darkTheme: Boolean = false): SpanStyle {
    val color = if (darkTheme) {
        when (m.kind) {
            MentionKind.PERSON -> androidx.compose.ui.graphics.Color(0xFFE07A5F)
            MentionKind.POLITY -> androidx.compose.ui.graphics.Color(0xFF6BB5A2)
            MentionKind.CITY -> androidx.compose.ui.graphics.Color(0xFF84ACD1)
            MentionKind.PASS -> androidx.compose.ui.graphics.Color(0xFFD9B36C)
        }
    } else {
        when (m.kind) {
            MentionKind.PERSON -> AtlasColors.Cinnabar
            MentionKind.POLITY -> AtlasColors.Jade
            MentionKind.CITY -> AtlasColors.Water
            MentionKind.PASS -> AtlasColors.Gold
        }
    }
    return SpanStyle(
        color = color,
        fontWeight = if (m.kind == MentionKind.PERSON) FontWeight.SemiBold else FontWeight.Normal,
        textDecoration = TextDecoration.Underline,
        background = if (lit) color.copy(alpha = 0.16f) else androidx.compose.ui.graphics.Color.Unspecified,
    )
}

internal fun openMention(state: AppState, m: Mention) {
    when (m.kind) {
        MentionKind.PERSON -> {
            state.openPerson(m.key)
            state.focusMapOnCoord(state.repo.journeyForPerson(m.key)?.stops?.firstOrNull()?.coord)
        }
        MentionKind.POLITY -> state.openPolity(m.key)
        MentionKind.CITY -> {
            state.focusMapOnCoord(state.repo.cities().firstOrNull { it.modern == m.key }?.coord)
            state.openDetail(Sheet.City(m.key))
        }
        MentionKind.PASS -> {
            state.focusMapOnCoord(state.repo.passes().firstOrNull { it.key == m.key }?.coord)
            state.openDetail(Sheet.PassDetail(m.key))
        }
    }
}
