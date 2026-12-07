package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.text.tr
import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Sparkles
import app.yuji.atlas.core.ai.GuideContext
import app.yuji.atlas.data.NarrativeIndex
import app.yuji.atlas.engine.GraphFocus
import app.yuji.atlas.model.PersonProfile
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Selection
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.components.InteractiveRelationGraphCard
import app.yuji.atlas.ui.components.JacketField
import app.yuji.atlas.ui.components.JacketSectionTitle
import app.yuji.atlas.ui.components.JacketTabHeader
import app.yuji.atlas.ui.components.MediaResourcesCard
import app.yuji.atlas.ui.components.PaperCard
import app.yuji.atlas.ui.components.PaperSubTabs
import app.yuji.atlas.ui.components.RiseFallArcCard

/** 顺序对齐原型 sub-tabs：兴衰脉络 / 人物关系 / 行迹沙盘。 */
private enum class ExploreSection(val labelZh: String) {
    Arc(labelZh = "兴衰脉络"),
    Relations(labelZh = "人物关系"),
    Journeys(labelZh = "行迹沙盘"),
}

/**
 * v0.4 探索页（原人物页升级）：三分段收束「行迹沙盘 / 兴衰脉络 / 人物关系」，
 * 自动锚定当前地图年份，打通手机端 v0.3 立体探索闭环。
 */
@Composable
fun PersonsScreen(state: AppState) {
    // 原型默认停在「兴衰脉络」。
    var activeSection by remember { mutableStateOf(ExploreSection.Arc) }
    val year = state.timeline.year()

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Box(Modifier.weight(1f)) {
                JacketTabHeader(
                    tr("探索 · 脉络与行迹"),
                    "${state.text("当前锚定：")}${state.yearText(year)}",
                    "探",
                )
            }
            // 原型页头右上的 AI 星形快捷入口
            Surface(
                onClick = {
                    state.openAiGuide(
                        GuideContext(
                            year = year,
                            entityLabel = state.yearText(year),
                            locale = state.locale.tag,
                        ),
                    )
                },
                modifier = Modifier.padding(top = 12.dp, end = 12.dp).size(34.dp),
                shape = RoundedCornerShape(11.dp),
                color = MaterialTheme.colorScheme.primary,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Lucide.Sparkles,
                        contentDescription = state.text("AI 导游"),
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        PaperSubTabs(
            labels = ExploreSection.entries.map { state.text(it.labelZh) },
            selectedIndex = activeSection.ordinal,
            onSelect = { activeSection = ExploreSection.entries[it] },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        when (activeSection) {
            ExploreSection.Journeys -> JourneysAndSandboxTab(state)
            ExploreSection.Arc -> StoryArcTab(state, year)
            ExploreSection.Relations -> RelationsTab(state, year)
        }
    }
}

@Composable
private fun JourneysAndSandboxTab(state: AppState) {
    var query by remember { mutableStateOf("") }
    val persons = remember(query) {
        val all = state.repo.persons()
        if (query.isBlank()) all else all.filter {
            it.zh.contains(query, ignoreCase = true) || it.en.contains(query, ignoreCase = true) ||
                it.aliases.any { a -> a.contains(query, ignoreCase = true) }
        }
    }

    Column(Modifier.fillMaxSize()) {
        JacketField(
            value = query,
            onValueChange = { query = it },
            placeholder = tr("搜索古人（苏轼、李白、玄奘…）"),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            leading = {
                Text(state.text("寻"), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
            },
            trailing = if (query.isNotEmpty()) {
                {
                    Text(state.text("清"), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { query = "" })
                }
            } else null,
        )
        if (persons.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    state.text("没有找到「$query」\n试试别的名字"),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            val withJourney = persons.filter { state.repo.journeyForPerson(it.key) != null }
            val profileOnly = persons.filter { state.repo.journeyForPerson(it.key) == null }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                item {
                    PaperCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    state.text("多人并看"),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    state.text("同图分色走一遍，共同时段有标尺"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Button(
                                onClick = { state.openMultiSelect() },
                                modifier = Modifier.heightIn(min = 44.dp),
                            ) { Text(state.text("选人")) }
                        }
                    }
                }
                item {
                    val stories = state.repo.stories()
                    Column(Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            JacketSectionTitle(
                                tr("历史事件 · 双阵营沙盘"),
                                "${stories.size} 条",
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = { state.openEvents() },
                                modifier = Modifier.padding(end = 8.dp),
                            ) { Text(state.text("总览")) }
                        }
                        Text(
                            state.text("逐站推进，看攻守路线与版图易手"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 27.dp, vertical = 2.dp),
                        )
                    }
                }
                items(state.repo.stories(), key = { "s:${it.key}" }) { story ->
                    EventRow(story) { state.openEventStory(story.key) }
                }
                item { JacketSectionTitle(tr("可播放行迹"), "${withJourney.size} 人") }
                items(withJourney, key = { "j:${it.key}" }) { person ->
                    PersonRow(person) { key -> state.openSheet(Sheet.Person(key)) }
                }
                item { JacketSectionTitle(tr("人物档案"), "${profileOnly.size} 人 · 仅有史料出处") }
                items(profileOnly, key = { "p:${it.key}" }) { person ->
                    PersonRow(person) { key -> state.openSheet(Sheet.Person(key)) }
                }
            }
        }
    }
}

@Composable
private fun StoryArcTab(state: AppState, year: Int) {
    StoryArcContent(
        state = state,
        year = year,
        contentPadding = 16.dp,
        // 原型手机兴衰脉络不塞同期世界胶囊（世界史入口在舆图底座）。
        includeWorld = false,
        onOpenGuide = { dynastyKey ->
            state.openAiGuide(
                GuideContext(
                    year = year,
                    dynastyKey = dynastyKey.ifBlank { null },
                    entityLabel = state.yearText(year),
                    locale = state.locale.tag,
                ),
            )
        },
    )
}

@Composable
private fun RelationsTab(state: AppState, year: Int) {
    RelationsContent(state = state, year = year, contentPadding = 16.dp)
}

@Composable
private fun PersonRow(person: PersonProfile, onClick: (String) -> Unit) {
    ListItem(
        headlineContent = { Text(person.zh) },
        supportingContent = {
            Text(buildString {
                if (person.courtesyZh.isNotBlank()) append(person.courtesyZh)
                if (person.span.size >= 2) append("  ·  ${person.span[0]} — ${person.span[1]}")
            })
        },
        leadingContent = { Text("◉", color = MaterialTheme.colorScheme.primary) },
        modifier = Modifier.clickable { onClick(person.key) },
    )
    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
}

/** 事件条目：朱砂菱形 + 标题 + 生卒/梗概两行 + 右侧「N 站」徽标。 */
@Composable
private fun EventRow(story: PersonProfile, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("◈", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(story.zh, style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface)
            Text(
                story.courtesyZh,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
                .padding(horizontal = 8.dp, vertical = 3.dp),
        ) {
            Text(tr("${story.stops.size} 站"), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary)
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
}
