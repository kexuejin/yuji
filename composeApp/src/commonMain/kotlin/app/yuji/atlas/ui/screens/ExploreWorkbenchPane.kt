package app.yuji.atlas.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yuji.atlas.core.ai.GuideContext
import app.yuji.atlas.data.NarrativeIndex
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Selection
import app.yuji.atlas.ui.components.MediaResourcesCard
import app.yuji.atlas.ui.components.RelationGraphCard
import app.yuji.atlas.ui.components.RiseFallArcCard
import app.yuji.atlas.ui.components.WorldSyncCapsule
import app.yuji.atlas.ui.text.Text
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
fun ExploreWorkbenchPane(state: AppState) {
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
            TextButton(onClick = { state.toggleExplorePane(false) }) {
                Text(state.text("收起 ✕"), style = MaterialTheme.typography.labelMedium)
            }
        }

        PrimaryTabRow(selectedTabIndex = state.exploreTab.ordinal) {
            AppState.ExploreTab.entries.forEach { tab ->
                Tab(
                    selected = state.exploreTab == tab,
                    onClick = { state.exploreTab = tab },
                    text = { Text(state.text(tab.labelZh), style = MaterialTheme.typography.labelMedium) },
                )
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (state.exploreTab) {
                AppState.ExploreTab.Story -> StoryWorkbenchTab(state, debouncedYear)
                AppState.ExploreTab.Relations -> RelationsWorkbenchTab(state)
                AppState.ExploreTab.Guide -> {
                    val anchorSnap = remember(aiAnchorYear) { state.repo.snapshotCovering(aiAnchorYear) }
                    val anchorDynasty = remember(anchorSnap, aiAnchorYear) {
                        inferDynastyKey(anchorSnap?.caption.orEmpty(), aiAnchorYear)
                    }
                    val rev = NarrativeIndex.revision
                    val hints = remember(anchorDynasty, rev) { NarrativeIndex.guideHintsFor(anchorDynasty) }
                    AiGuideSheet(
                        state = state,
                        context = GuideContext(
                            year = aiAnchorYear,
                            dynastyKey = anchorDynasty.ifBlank { null },
                            entityLabel = state.yearText(aiAnchorYear),
                            locale = state.locale.tag,
                            guideHints = hints,
                        ),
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
                        state.text("地图已切至 ${state.yearText(liveYear)}"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { aiAnchorYear = liveYear }) {
                        Text(state.text("同步上下文"), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun StoryWorkbenchTab(state: AppState, year: Int) {
    val rev = NarrativeIndex.revision
    val snap = remember(year) { state.repo.snapshotCovering(year) }
    val caption = snap?.caption.orEmpty()
    val dynastyKey = remember(caption, year) { inferDynastyKey(caption, year) }
    val arc = remember(dynastyKey, caption, rev) { NarrativeIndex.arcForPolity(dynastyKey, caption) }
    val resources = remember(dynastyKey, rev) { NarrativeIndex.resourcesFor(dynastyKey = dynastyKey) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "${state.yearText(year)} · ${caption.ifBlank { state.text("历史疆域") }}",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        WorldSyncCapsule(state = state, year = year, modifier = Modifier.fillMaxWidth())
        if (arc.isNotEmpty()) {
            RiseFallArcCard(state = state, stages = arc)
        }
        if (resources.isNotEmpty()) {
            MediaResourcesCard(state = state, resources = resources)
        }
        OutlinedButton(
            onClick = { state.openExploreTab(AppState.ExploreTab.Guide) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(state.text("在 AI 导游里深挖这一年 →"))
        }
    }
}

@Composable
private fun RelationsWorkbenchTab(state: AppState) {
    val rev = NarrativeIndex.revision
    val selectedPerson = (state.selection as? Selection.Person)?.key
    var demoCenter by remember(selectedPerson) { mutableStateOf(selectedPerson ?: "weiqing") }
    val circles = listOf("weiqing" to "西汉 · 卫青", "libai" to "盛唐 · 李白", "liubei" to "三国 · 刘备")
    val centerZh = state.repo.findPerson(demoCenter)?.zh
        ?: circles.firstOrNull { it.first == demoCenter }?.second?.substringAfter("· ")
        ?: demoCenter
    val rels = remember(demoCenter, centerZh, rev) { NarrativeIndex.relationsForPerson(demoCenter, centerZh) }
    val media = remember(demoCenter, rev) { NarrativeIndex.resourcesFor(personKey = demoCenter) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            circles.forEach { (k, label) ->
                FilterChip(
                    selected = demoCenter == k,
                    onClick = { demoCenter = k },
                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                )
            }
        }
        if (rels.isNotEmpty()) {
            RelationGraphCard(
                state = state,
                centerKey = demoCenter,
                centerZh = centerZh,
                relations = rels,
                onPersonClick = { key ->
                    demoCenter = key
                    state.openPerson(key)
                },
            )
        }
        if (media.isNotEmpty()) {
            MediaResourcesCard(state = state, resources = media)
        }
    }
}

private fun inferDynastyKey(caption: String, year: Int): String = when {
    caption.contains("秦") || year in -221..-206 -> "qin"
    caption.contains("西汉") || year in -202..8 -> "xihan"
    caption.contains("唐") || year in 618..907 -> "tang"
    caption.contains("宋") || year in 960..1279 -> "beisong"
    caption.contains("明") || year in 1368..1644 -> "ming"
    caption.contains("清") || year in 1644..1912 -> "qing"
    else -> ""
}
