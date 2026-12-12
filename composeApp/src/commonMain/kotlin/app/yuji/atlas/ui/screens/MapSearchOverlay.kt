package app.yuji.atlas.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yuji.atlas.data.SearchResults
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.components.EventGroups
import app.yuji.atlas.ui.text.Text
import app.yuji.atlas.ui.text.tr

/** 搜索结果的就地浮层（最大高 320dp 且内滚动，避免小屏遮住全图）。 */
@Composable
internal fun SearchOverlay(
    state: AppState,
    results: SearchResults,
    onClose: () -> Unit,
) {
    Card(
        Modifier.fillMaxWidth().heightIn(max = 320.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
            @Composable
            fun groupTitle(t: String) {
                Text(
                    t,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 10.dp, top = 6.dp, bottom = 2.dp),
                )
            }
            if (results.isEmpty) {
                Text(
                    state.text("未找到「{0}」", results.query),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(10.dp),
                )
            }
            if (results.cities.isNotEmpty()) {
                groupTitle(tr("城池"))
                results.cities.forEach { hit ->
                    val via = hit.viaZh
                    SearchRow(
                        title = if (via != null) "${results.query.trim()}（今 $via）" else hit.modern,
                        trailing = via,
                    ) {
                        state.focusMapOnCoord(state.repo.cities().firstOrNull { it.modern == hit.modern }?.coord)
                        state.openDetail(Sheet.City(hit.modern))
                        onClose()
                    }
                }
            }
            if (results.places.isNotEmpty()) {
                groupTitle(tr("古地名"))
                results.places.forEach { p ->
                    SearchRow(p.name, p.modern) {
                        state.focusMapOnCoord(p.coord)
                        state.openDetail(
                            Sheet.City(
                                state.repo.resolveCityName(p.name)
                                    ?: state.repo.resolveCityName(p.modern)
                                    ?: p.name,
                            ),
                        )
                        onClose()
                    }
                }
            }
            if (results.persons.isNotEmpty()) {
                groupTitle(tr("人物"))
                results.persons.forEach { p ->
                    SearchRow("${p.zh} · ${p.en}".trim(' ', '·'), p.courtesyZh.ifBlank { null }) {
                        state.focusMapOnCoord(state.repo.journeyForPerson(p.key)?.stops?.firstOrNull()?.coord)
                        state.openDetail(Sheet.Person(p.key))
                        onClose()
                    }
                }
            }
            if (results.idioms.isNotEmpty()) {
                groupTitle(tr("成语典故"))
                results.idioms.forEach { idiom ->
                    SearchRow(
                        title = idiom.idiomZh,
                        trailing = idiom.pinyin.takeIf { it.isNotBlank() },
                    ) {
                        state.openDetail(Sheet.Idiom(idiom.id))
                        onClose()
                    }
                }
            }
            if (results.events.isNotEmpty()) {
                groupTitle(tr("大事"))
                results.events.forEach { ev ->
                    SearchRow(
                        state.eventHeadline(ev, short = true),
                        EventGroups.zhOf(ev.dynastyKey).takeIf { it != ev.dynastyKey },
                    ) {
                        state.focusMapOnCoord(ev.coord)
                        state.openDetail(Sheet.Event(ev.id))
                        onClose()
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchRow(title: String, trailing: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            Text(
                trailing,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
