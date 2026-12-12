package app.yuji.atlas.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yuji.atlas.core.ai.GuideContext
import app.yuji.atlas.core.pack.DynastyKeys
import app.yuji.atlas.engine.GraphFocus
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Selection
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.components.InteractiveRelationGraphCard
import app.yuji.atlas.ui.components.MediaResourcesCard
import app.yuji.atlas.ui.components.PaperSubTabs
import app.yuji.atlas.ui.components.RiseFallArcCard
import app.yuji.atlas.ui.components.WorldSyncCapsule
import app.yuji.atlas.ui.text.Text
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay

/**
 * M9（WP-27）：平板横屏右侧持久化探索工作台（360dp，与左列表互斥折叠）。
 *
 * 三页签分工：
 * - 脉络故事：监听当前时间轴年份（150ms 防抖），联动展示当期兴衰脉络、同期世界史与延伸书影音；
 * - 人物关系：展示当前选中人物（或精选示范人物圈）的 1–2 跳微型关系图；
 * - AI 导游：独立挂载导游会话，拖动左侧时间轴时**绝不清空对话**，仅在底部显示轻量同步条。
 */
@Composable
fun ExploreWorkbenchPane(state: AppState, guideScope: CoroutineScope = rememberCoroutineScope()) {
    val liveYear = state.timeline.year()
    var debouncedYear by remember { mutableIntStateOf(liveYear) }
    LaunchedEffect(liveYear) {
        delay(150)
        debouncedYear = liveYear
    }

    // AI 导游页签独立记录上下文锚点年份：左图拖动时不清空会话，只弹轻提示条
    var aiAnchorYear by remember { mutableIntStateOf(liveYear) }
    val aiOutOfSync = state.exploreTab == AppState.ExploreTab.Guide && aiAnchorYear != liveYear

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                state.text("探索工作台"),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 6.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 原型工作台头部的「沙盘推演」：直接进入第一条事件行迹的逐站推演。
                TextButton(onClick = {
                    state.repo.stories().firstOrNull()?.let { state.openEventStory(it.key) }
                }) {
                    Text(state.text("沙盘推演"), style = MaterialTheme.typography.labelMedium)
                }
                TextButton(onClick = { state.toggleExplorePane(false) }) {
                    Text(state.text("收起 ✕"), style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        // 原型工作台用宣纸小页签胶囊，不是 Material PrimaryTabRow。
        PaperSubTabs(
            labels = AppState.ExploreTab.entries.map { state.text(it.labelZh) },
            selectedIndex = state.exploreTab.ordinal,
            onSelect = { state.exploreTab = AppState.ExploreTab.entries[it] },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
        )

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (state.exploreTab) {
                AppState.ExploreTab.Story -> StoryWorkbenchTab(state, debouncedYear)
                AppState.ExploreTab.Relations -> RelationsWorkbenchTab(state)
                AppState.ExploreTab.Guide -> {
                    val anchorSnap = remember(aiAnchorYear) { state.repo.snapshotCovering(aiAnchorYear) }
                    val anchorDynasty = remember(anchorSnap, aiAnchorYear) {
                        inferDynastyKey(anchorSnap?.caption.orEmpty(), aiAnchorYear, anchorSnap?.name.orEmpty())
                    }
                    val rev = state.repo.narrative.revision
                    val hints = remember(anchorDynasty, rev) { state.repo.narrative.guideHintsFor(anchorDynasty) }
                    val defaultContext = GuideContext(
                        year = aiAnchorYear,
                        dynastyKey = anchorDynasty.ifBlank { null },
                        entityLabel = state.yearText(aiAnchorYear),
                        locale = state.locale.tag,
                        guideHints = hints,
                    )
                    val effectiveContext = state.aiGuide.activeContextOverride ?: defaultContext
                    val queuedQuestion = state.aiGuide.pendingInitialQuestion.orEmpty()
                    AiGuideSheet(
                        state = state,
                        // 工作台没有「收起 sheet」语义：收起工作台由头部按钮负责。
                        onClose = null,
                        // 切页签 / 收起工作台不该取消正在生成的回答（会话本身已上提到 AppState）。
                        cancelOnLeave = false,
                        fillHeight = true,
                        scope = guideScope,
                        context = effectiveContext,
                        initialQuestion = queuedQuestion,
                        onInitialQuestionConsumed = { state.aiGuide.pendingInitialQuestion = null },
                    )
                }
            }
        }

        if (aiOutOfSync) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        state.text("地图已切至 {0}", state.yearText(liveYear)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        aiAnchorYear = liveYear
                        state.aiGuide.activeContextOverride = null
                    }) {
                        Text(state.text("同步上下文"), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun StoryWorkbenchTab(state: AppState, year: Int) {
    StoryArcContent(
        state = state,
        year = year,
        contentPadding = 12.dp,
        onOpenGuide = { state.openExploreTab(AppState.ExploreTab.Guide) },
    )
}

@Composable
private fun RelationsWorkbenchTab(state: AppState) {
    RelationsContent(state = state, year = state.timeline.year(), contentPadding = 12.dp)
}

/** 手机探索页与平板工作台共用的「兴衰脉络」内容体，避免双份实现与功能漂移。 */
@Composable
internal fun StoryArcContent(
    state: AppState,
    year: Int,
    contentPadding: androidx.compose.ui.unit.Dp = 16.dp,
    // 原型手机探索页不显示同期世界胶囊（入口在舆图底座），平板工作台保留。
    includeWorld: Boolean = true,
    onOpenGuide: (dynastyKey: String) -> Unit,
) {
    val rev = state.repo.narrative.revision
    val snap = remember(year) { state.repo.snapshotCovering(year) }
    val caption = snap?.caption.orEmpty()
    val dynastyKey = remember(caption, year, snap?.name) { inferDynastyKey(caption, year, snap?.name.orEmpty()) }
    val arc = remember(dynastyKey, caption, rev) { state.repo.narrative.arcForPolity(dynastyKey, caption) }
    val resources = remember(dynastyKey, rev) { state.repo.narrative.resourcesFor(dynastyKey = dynastyKey) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "${state.yearText(year)} · ${caption.ifBlank { state.text("历史疆域") }}",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        if (includeWorld) {
            WorldSyncCapsule(state = state, year = year, modifier = Modifier.fillMaxWidth())
        }
        if (arc.isNotEmpty()) {
            RiseFallArcCard(state = state, stages = arc)
        }
        if (resources.isNotEmpty()) {
            MediaResourcesCard(state = state, resources = resources)
        }
        OutlinedButton(
            onClick = { onOpenGuide(dynastyKey) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(state.text("在 AI 导游里深挖这一年 →"))
        }
    }
}

/** 手机探索页与平板工作台共用的「人物关系」内容体（均支持扩展包主题预设）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RelationsContent(
    state: AppState,
    year: Int,
    contentPadding: androidx.compose.ui.unit.Dp = 16.dp,
) {
    val rev = state.repo.narrative.revision
    val selectedPerson = (state.selection as? Selection.Person)?.key
    val snap = remember(year) { state.repo.snapshotCovering(year) }
    val curDynastyKey = remember(snap?.caption, snap?.name, year) {
        inferDynastyKey(snap?.caption.orEmpty(), year, snap?.name.orEmpty())
    }
    var activeFocus by remember(selectedPerson) {
        mutableStateOf<GraphFocus>(GraphFocus.Person(selectedPerson ?: "weiqing"))
    }
    val selectedPersonKey = (activeFocus as? GraphFocus.Person)?.key
    val loadedThemes = remember(rev) { state.repo.narrative.themes() }
    val media = remember(selectedPersonKey, rev) {
        selectedPersonKey?.let { state.repo.narrative.resourcesFor(personKey = it) }.orEmpty()
    }

    var themesExpanded by remember { mutableStateOf(false) }
    val basePresets = listOf(
        Triple("weiqing", GraphFocus.Person("weiqing"), state.text("西汉 · 卫青")),
        Triple("libai", GraphFocus.Person("libai"), state.text("盛唐 · 李白")),
        Triple("liubei", GraphFocus.Person("liubei"), state.text("三国 · 刘备")),
        Triple("place:changan", GraphFocus.Place("长安"), "${state.text("城池")} · 长安"),
        Triple("era:now", GraphFocus.Era(curDynastyKey, year), state.text("当前时代")),
    )
    val themePresets = loadedThemes.mapNotNull { t ->
        val focus = when {
            t.personKeys.size >= 2 -> GraphFocus.Persons(t.personKeys, t.titleZh)
            t.eventIds.isNotEmpty() -> GraphFocus.Event(t.eventIds.first())
            t.cityModerns.isNotEmpty() -> GraphFocus.Place(t.cityModerns.first())
            else -> null
        } ?: return@mapNotNull null
        Triple("theme:${t.id}", focus, t.titleZh)
    }
    val selectedThemeLabel = themePresets.firstOrNull { it.second == activeFocus }?.third

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 单行横滑预设条：把关系图谱本体留在首屏可见区域，扩展包专题默认折叠按需展开
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            basePresets.forEach { (_, focus, label) ->
                val isSelected = when {
                    focus is GraphFocus.Era && activeFocus is GraphFocus.Era -> true
                    else -> activeFocus == focus
                }
                FilterChip(
                    selected = isSelected,
                    onClick = { activeFocus = focus },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                )
            }
            if (themePresets.isNotEmpty()) {
                FilterChip(
                    selected = themesExpanded || selectedThemeLabel != null,
                    onClick = { themesExpanded = !themesExpanded },
                    label = {
                        Text(
                            state.text(
                                if (themesExpanded) "收起专题（{0}）" else "专题（{0}）",
                                themePresets.size,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                        )
                    },
                )
            }
        }
        if (themesExpanded && themePresets.isNotEmpty()) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                themePresets.forEach { (_, focus, label) ->
                    FilterChip(
                        selected = activeFocus == focus,
                        onClick = {
                            activeFocus = focus
                            themesExpanded = false
                        },
                        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }
        }
        InteractiveRelationGraphCard(
            state = state,
            initialFocus = activeFocus,
            onPersonOpen = { key ->
                activeFocus = GraphFocus.Person(key)
                state.openPerson(key)
            },
            onEventOpen = { evId ->
                state.repo.findEventById(evId)?.let { ev ->
                    state.timeline.seek(ev.year)
                    state.openSheet(Sheet.Event(ev.id))
                }
            },
        )
        if (media.isNotEmpty()) {
            MediaResourcesCard(state = state, resources = media)
        }
    }
}

/**
 * 年份锚点 → 朝代 key。**优先用快照名**（`s_zhanguo_a0…` → `zhanguo`），
 * 因为它是权威来源、覆盖全部 17 个朝代前缀；caption / 年份只作兜底。
 *
 * 历史 bug：旧实现只按 caption 关键词与 6 个朝代年份窗猜，战国、三国、西晋、
 * 东晋、南北朝、隋、五代、元 全部落空返回 ""，于是这些朝代的兴衰脉络（arcs）
 * 在探索页整片空白——包里有数据却从不显示。
 */
internal fun inferDynastyKey(caption: String, year: Int, snapshotName: String = ""): String {
    DynastyKeys.of(snapshotName).takeIf { it.isNotEmpty() }?.let { return it }
    DynastyKeys.labelOfCaption(caption).takeIf { it.isNotEmpty() }?.let { return it }
    return when {
        caption.contains("秦") || year in -221..-206 -> "qin"
        caption.contains("西汉") || year in -202..8 -> "xihan"
        caption.contains("唐") || year in 618..907 -> "tang"
        caption.contains("宋") || year in 960..1279 -> "beisong"
        caption.contains("明") || year in 1368..1644 -> "ming"
        caption.contains("清") || year in 1644..1912 -> "qing"
        else -> ""
    }
}
