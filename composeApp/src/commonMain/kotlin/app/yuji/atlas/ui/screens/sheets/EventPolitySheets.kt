package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.theme.bookProseStyle
import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yuji.atlas.engine.DeepLinkParser
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.components.CopyLinkText
import app.yuji.atlas.ui.components.EventWhen
import app.yuji.atlas.ui.yearLabel
import app.yuji.atlas.ui.yearShortLabel
import app.yuji.atlas.ui.yearSpanLabel

/** 事件详情抽屉。 */
@Composable
fun EventSheet(state: AppState, id: String) {
    val ev = state.repo.findEventById(id)
        ?: state.repo.bundleForMeta().lore.events.firstOrNull { it.id == id }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (ev == null) Text(state.text("事件不存在"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        else {
            Text("${yearLabel(ev.year)}${EventWhen.monthZh(ev.month)?.let { " · $it" } ?: ""} · ${state.eventSite(ev)}",
                style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
            state.repo.packForEvent(ev.id)?.let { pack ->
                PackProvenanceTag(state, pack)
            }
            val story = state.eventStory(ev)
            var showStory by remember(ev.id) { mutableStateOf(false) }
            if (story != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    listOf("史实版" to false, "白话版" to true).forEach { (label, wantStory) ->
                        TextButton(onClick = { showStory = wantStory }) {
                            Text(
                                state.text(label),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (showStory == wantStory) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            app.yuji.atlas.ui.components.AnnotatedNarrativeText(
                state = state,
                text = if (showStory && story != null) story else state.eventBody(ev),
                style = MaterialTheme.typography.bodyMedium,
                focusKey = null,
            )
            val sources = state.repo.sourcesFor(ev.id)
            if (sources.isNotEmpty()) {
                val srcPack = state.repo.packForSource(ev.id)
                val srcHeader = if (srcPack != null) {
                    "${state.text("出处")} · ${srcPack.title.ifBlank { srcPack.id }}"
                } else {
                    state.text("出处")
                }
                Text(srcHeader, style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                sources.forEach { src ->
                    Text(
                        buildString {
                            append("《${src.book}》")
                            if (src.loc.isNotBlank()) append(src.loc)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    src.url?.takeIf { it.isNotBlank() }?.let { u ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(u, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f))
                            CopyLinkText(link = { u }, resetKey = u)
                        }
                    }
                }
            }
            IdiomChips(state, "相关成语", state.repo.idiomsForEvent(ev.id))
            val maxYear = state.repo.yearRange().last
            if (ev.year > maxYear) {
                Text(state.text("疆域图止于 {0} 年，此条无对应版图。", maxYear),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedButton(onClick = { state.goBack() }) { Text(state.text("← 返回"), maxLines = 1, softWrap = false) }
                Button(onClick = {
                    state.focusMapOnCoord(ev.coord)
                    state.jumpToYear(ev.year)
                }, enabled = ev.year <= maxYear) {
                    Text(state.text("跳到这一年"), maxLines = 1, softWrap = false)
                }
                OutlinedButton(onClick = {
                    state.openAiGuide(
                        context = app.yuji.atlas.core.ai.GuideContext(
                            year = ev.year,
                            dynastyKey = ev.dynastyKey,
                            entityKind = app.yuji.atlas.core.ai.CitationKind.EVENT,
                            entityId = ev.id,
                            entityLabel = state.eventBody(ev).take(24),
                        ),
                        initialQuestion = "讲讲公元 ${ev.year} 年「${state.eventBody(ev)}」的来龙去脉与关键人物",
                    )
                }) { Text(state.text("讲活这段"), maxLines = 1, softWrap = false) }
            }
            app.yuji.atlas.ui.components.InteractiveRelationGraphCard(
                state = state,
                initialFocus = app.yuji.atlas.engine.GraphFocus.Event(ev.id),
                onPersonOpen = { state.openPerson(it) },
                onEventOpen = { openGraphEvent(state, it) },
            )
        }
    }
}

/** 政权档案抽屉（批次 H12）。 */
@Composable
fun PolitySheet(state: AppState, key: String) {
    val p = state.repo.polities().firstOrNull { it.key == key }
    Column(Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (p == null) {
            Text(state.text("政权档案不存在"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(p.zh.ifBlank { p.key }, style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
            CopyLinkText(link = { DeepLinkParser.buildPolity(p.key) }, resetKey = p.key)
        }
        val span = if (p.from != 0 || p.to != 0) yearSpanLabel(p.from, p.to) else ""
        Text(listOfNotNull(span.ifBlank { null }, p.seatZh.ifBlank { null }?.let { "都城 $it" })
                .joinToString(" · "),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (p.rulersZh.isNotBlank()) {
            Text(state.text("国君：{0}", p.rulersZh), style = MaterialTheme.typography.bodySmall)
        }
        if (p.keywords.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                p.keywords.take(8).forEach { k ->
                    AssistChip(onClick = {}, label = { Text(k, style = MaterialTheme.typography.labelSmall) })
                }
            }
        }
        if (p.summaryZh.isNotBlank()) {
            app.yuji.atlas.ui.components.AnnotatedNarrativeText(
                state = state,
                text = p.summaryZh,
                style = bookProseStyle(MaterialTheme.typography.bodyMedium),
                focusKey = p.key,
            )
        }
        val arc = remember(p.key, p.zh, state.packRevision) { state.repo.narrative.arcForPolity(p.key, p.zh) }
        if (arc.isNotEmpty()) {
            app.yuji.atlas.ui.components.RiseFallArcCard(state = state, stages = arc)
        }
        val media = remember(p.key, state.packRevision) { state.repo.narrative.resourcesFor(dynastyKey = p.key) }
        if (media.isNotEmpty()) {
            app.yuji.atlas.ui.components.MediaResourcesCard(state = state, resources = media)
        }
        val focus = state.polityFocusYear(key)
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedButton(onClick = { state.goBack() }) { Text(state.text("← 返回"), maxLines = 1, softWrap = false) }
            if (focus != null) {
                val maxYear = state.repo.yearRange().last
                val minYear = state.repo.yearRange().first
                Button(onClick = { state.locatePolityOnMap(key) },
                    enabled = focus in minYear..maxYear) {
                    Text(state.text("定位（{0}）", yearShortLabel(focus)), maxLines = 1, softWrap = false)
                }
            }
            OutlinedButton(onClick = {
                state.openAiGuide(
                    context = app.yuji.atlas.core.ai.GuideContext(
                        year = focus,
                        dynastyKey = p.key,
                        entityKind = app.yuji.atlas.core.ai.CitationKind.POLITY,
                        entityId = p.key,
                        entityLabel = p.zh.ifBlank { p.key },
                    ),
                    initialQuestion = "讲讲「${p.zh.ifBlank { p.key }}」是如何走向鼎盛又如何衰落的",
                )
            }) { Text(state.text("讲兴衰")) }
        }
    }
}
