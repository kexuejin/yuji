package app.yuji.atlas.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yuji.atlas.model.IdiomProfile
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.text.AppLocale
import app.yuji.atlas.ui.text.Text
import app.yuji.atlas.ui.yearLabel

/**
 * 成语/典故的入口 chips（事件卡「相关成语」、人物卡「出自他手」、城池卡「此地典故」共用）。
 *
 * [header] 是界面文案（走 `state.text`，英文界面自动翻译）；成语本体始终显示中文原文，
 * 翻成英文就没有意义了——英文读者靠 IdiomSheet 里的拼音与释义理解。
 */
@Composable
internal fun IdiomChips(state: AppState, header: String, idioms: List<IdiomProfile>) {
    if (idioms.isEmpty()) return
    Text(
        state.text(header),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        idioms.forEach { idiom ->
            AssistChip(
                onClick = { state.openDetail(Sheet.Idiom(idiom.id)) },
                label = { Text(idiom.idiomZh, style = MaterialTheme.typography.labelMedium) },
            )
        }
    }
}

/**
 * 成语详情抽屉：成语原文 + 拼音 + 释义 + 典故 + 出处 + 实体互链。
 *
 * 互链是关键：一条成语必须能顺着走到「哪一年、哪个人、哪座城」，否则它只是一条词典条目，
 * 和这张历史地图没有关系。
 */
@Composable
fun IdiomSheet(state: AppState, id: String) {
    val idiom = state.repo.idiomById(id)
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (idiom == null) {
            Text(state.text("典故不存在或已随扩展包卸载"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        Text(
            state.idiomTitle(idiom),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        if (state.locale != AppLocale.En && idiom.pinyin.isNotBlank()) {
            Text(
                idiom.pinyin,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (idiom.year != 0) {
            Text(
                yearLabel(idiom.year),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        state.idiomMeaning(idiom).takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium)
        }
        state.idiomStory(idiom).takeIf { it.isNotBlank() }?.let { story ->
            Text(
                state.text("典故"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(story, style = MaterialTheme.typography.bodyMedium)
        }
        state.idiomSource(idiom).takeIf { it.isNotBlank() }?.let { src ->
            Text(
                state.text("出处"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(src, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val persons = idiom.personKeys.mapNotNull { state.repo.findPerson(it) }
        if (persons.isNotEmpty()) {
            Text(
                state.text("相关人物"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                persons.forEach { person ->
                    AssistChip(
                        onClick = { state.openPerson(person.key) },
                        label = { Text(person.zh, style = MaterialTheme.typography.labelMedium) },
                    )
                }
            }
        }
        idiom.eventId?.let { eventId ->
            state.repo.findEventById(eventId)?.let { ev ->
                Text(
                    state.text("同一年的大事"),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AssistChip(
                    onClick = { state.openDetail(Sheet.Event(ev.id)) },
                    label = {
                        Text(
                            "${yearLabel(ev.year)} · ${state.eventBody(ev).take(20)}",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    },
                )
            }
        }
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            Modifier.padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(onClick = { state.goBack() }) { Text(state.text("← 返回"), maxLines = 1, softWrap = false) }
            if (idiom.year != 0 && idiom.year <= state.repo.yearRange().last) {
                Button(onClick = { state.jumpToYear(idiom.year) }) { Text(state.text("跳到这一年"), maxLines = 1, softWrap = false) }
            }
        }
        idiom.tags.takeIf { it.isNotEmpty() }?.let { tags ->
            Text(
                tags.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
