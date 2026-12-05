package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.text.tr
import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuji.atlas.model.PersonProfile
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.components.JacketField
import app.yuji.atlas.ui.components.JacketSectionTitle
import app.yuji.atlas.ui.components.JacketTabHeader

/** 人物页：搜索 + 列表，点击进入人物行迹（在地图上层打开 Sheet）。 */
@Composable
fun PersonsScreen(state: AppState) {
    var query by remember { mutableStateOf("") }
    val persons = remember(query) {
        val all = state.repo.persons()
        if (query.isBlank()) all else all.filter {
            it.zh.contains(query, ignoreCase = true) || it.en.contains(query, ignoreCase = true) ||
                it.aliases.any { a -> a.contains(query, ignoreCase = true) }
        }
    }

    Column(Modifier.fillMaxSize()) {
        JacketTabHeader(tr("人物"), "搜古人，跟着他走一遍山河", "人")
        JacketField(
            value = query,
            onValueChange = { query = it },
            placeholder = tr("搜索古人（苏轼、李白、玄奘…）"),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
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
            Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                Text(state.text("没有找到「$query」\n试试别的名字"), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            // review P1-8：144 人只有 6 条行迹，如实分组标注，不让 96% 点击进「暂无资料」
            val withJourney = persons.filter { state.repo.journeyForPerson(it.key) != null }
            val profileOnly = persons.filter { state.repo.journeyForPerson(it.key) == null }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                item {
                    // 多人并看：不受"只有 6 条正式行迹"限制——史料事件标签可合成其余人的轨道。
                    Column {
                        JacketSectionTitle(tr("多人并看"), "2 人及以上")
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(state.text("同图分色走一遍，共同时段有标尺"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f))
                            Button(onClick = { state.openMultiSelect() },
                                modifier = Modifier.heightIn(min = 44.dp)) { Text(state.text("选人")) }
                        }
                    }
                }
                item {
                    // 事件行迹：与人物分开入口，不混进「人物档案」（它们没有生卒/今名）
                    //
                    // 为什么自己画行而不是用 ListItem：ListItem 的 supporting 文字是整段折行，
                    // 实测「安史之乱」那行折成三行、末尾孤零零一个「· 10 站」；站数是可扫读的
                    // 元信息，应该在右侧成徽标，正文只留两行并省略。
                    val stories = state.repo.stories()
                    Column(Modifier.fillMaxWidth()) {
                        // 批次 D1：事件页有了独立总览，这里保留入口并给出「全部」——
                        // 五条事件在人物页占掉近两屏，想「只找事件」的人不该被迫滚人物列表。
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            JacketSectionTitle(tr("历史事件 · 双阵营沙盘"), "${stories.size} 条",
                                modifier = Modifier.weight(1f))
                            TextButton(onClick = { state.openEvents() },
                                modifier = Modifier.padding(end = 8.dp)) { Text(state.text("总览")) }
                        }
                        Text(state.text("逐站推进，看攻守路线与版图易手"), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 27.dp, vertical = 2.dp))
                    }
                }
                items(state.repo.stories(), key = { "s:${it.key}" }) { story ->
                    EventRow(story) { state.openEventStory(story.key) }
                }
                item { JacketSectionTitle(tr("可播放行迹"), "${withJourney.size} 人") }
                items(withJourney, key = { "j:${it.key}" }) { person -> PersonRow(person) { key -> state.openSheet(Sheet.Person(key)) } }
                item { JacketSectionTitle(tr("人物档案"), "${profileOnly.size} 人 · 仅有史料出处") }
                items(profileOnly, key = { "p:${it.key}" }) { person -> PersonRow(person) { key -> state.openSheet(Sheet.Person(key)) } }
            }
        }
    }
}

@Composable
private fun PersonRow(person: PersonProfile, onClick: (String) -> Unit) {
    ListItem(
        headlineContent = { Text(person.zh) },
        supportingContent = { Text(buildString {
            if (person.courtesyZh.isNotBlank()) append(person.courtesyZh)
            if (person.span.size >= 2) append("  ·  ${person.span[0]} — ${person.span[1]}")
        }) },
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
