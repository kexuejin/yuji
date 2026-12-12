package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.theme.bookProseStyle
import app.yuji.atlas.ui.text.tr
import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yuji.atlas.engine.DeepLinkParser
import app.yuji.atlas.map.toSheet
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.components.CopyLinkText
import app.yuji.atlas.ui.toSelection

/** 关隘列表抽屉（点项进详情）。 */
@Composable
fun PassesSheet(state: AppState) {
    val passes = state.repo.passes()
    LazyColumn(Modifier.fillMaxWidth().padding(16.dp)) {
        items(passes, key = { it.key }) { p ->
            Card(
                Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    .clickable {
                        state.focusMapOnCoord(p.coord)
                        state.openSheet(Sheet.PassDetail(p.key))
                    },
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text("${p.ancientZh}（${p.modernZh}）", style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary)
                    Text(p.chokepointZh, style = MaterialTheme.typography.bodySmall, maxLines = 3,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** 关隘详情抽屉。 */
@Composable
fun PassDetailSheet(state: AppState, key: String) {
    val p = state.repo.passes().firstOrNull { it.key == key }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (p == null) {
            Text(state.text("未找到关隘「{0}」", key), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(p.ancientZh, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
            CopyLinkText(
                link = { DeepLinkParser.buildPass(p.key) },
                resetKey = p.key,
                modifier = Modifier.align(Alignment.End),
            )
        }
        Text(state.text("今 {0} · {1}", p.modernZh, p.rangeZh), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (p.chokepointZh.isNotBlank()) {
            app.yuji.atlas.ui.components.AnnotatedNarrativeText(
                state = state,
                text = p.chokepointZh,
                style = bookProseStyle(MaterialTheme.typography.bodyMedium),
                focusKey = p.key,
            )
        }
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedButton(onClick = { state.goBack() }) { Text(state.text("← 返回关隘列表"), maxLines = 1, softWrap = false) }
            Button(onClick = {
                state.timeline.seek(p.focusYear)
                state.focusMapOnCoord(p.coord)
                if (!state.wideLayout) state.clearDetail()
            }) { Text(state.text("在舆图上定位（{0} 年）", p.focusYear), maxLines = 1, softWrap = false) }
        }
    }
}

/**
 * UX H8：地图地标的无障碍替代列表。
 */
@Composable
fun MarkerListSheet(state: AppState) {
    val markers = remember(state.timeline.year(), state.packRevision) {
        app.yuji.atlas.map.buildMarkers(state.repo, state.timeline.year())
    }
    val groups = mapOf(
        tr("城池") to markers.filter { it.kind == app.yuji.atlas.map.MapMarker.Kind.CITY },
        "关隘" to markers.filter { it.kind == app.yuji.atlas.map.MapMarker.Kind.PASS },
        "事件" to markers.filter { it.kind == app.yuji.atlas.map.MapMarker.Kind.EVENT },
    )
    LazyColumn(Modifier.fillMaxWidth().padding(16.dp)) {
        groups.forEach { (groupName, list) ->
            if (list.isNotEmpty()) {
                item { Text("$groupName（${list.size}）", style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 8.dp)) }
                items(list, key = { it.id }) { marker ->
                    ListItem(
                        headlineContent = { Text(marker.label) },
                        supportingContent = { if (marker.detail.isNotBlank()) Text(marker.detail) },
                        modifier = Modifier.clickable {
                            state.focusMapOnCoord(listOf(marker.lon, marker.lat))
                            state.openSheet(marker.toSheet())
                            state.select(marker.id.toSelection())
                        },
                    )
                }
            }
        }
        if (markers.isEmpty()) {
            item { Text(state.text("当前年份暂无地标，可拖动时间轴换一年"), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/**
 * 批次4：原「专题」页的城市沿革列表并入年谱，改从年谱主视图入口打开。
 */
@Composable
fun CitiesSheet(state: AppState) {
    val cities = state.repo.cities()
    LazyColumn(Modifier.fillMaxWidth().padding(16.dp)) {
        item {
            Text(state.text("城市沿革（{0}）", cities.size), style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 8.dp))
        }
        items(cities, key = { it.modern }) { city ->
            ListItem(
                headlineContent = {
                    Text(tr("{0} · {1}", tr(city.tagZh.ifBlank { "古城" }), city.modern))
                },
                supportingContent = {
                    if (city.descZh.isNotBlank()) Text(
                        city.descZh, maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier.clickable {
                    state.focusMapOnCoord(city.coord)
                    state.openDetail(Sheet.City(city.modern))
                },
            )
        }
    }
}
