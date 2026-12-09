package app.yuji.atlas.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import app.yuji.atlas.map.RegionLayer
import app.yuji.atlas.model.PolityProfile
import app.yuji.atlas.model.Snapshot
import app.yuji.atlas.ui.AppState
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

internal data class MapSnapshotState(
    val snapshot: Snapshot?,
    val ghost: Snapshot?,
    val loading: Boolean,
    val error: String?,
    val retry: () -> Unit,
)

/**
 * 手机与平板共用的快照加载状态：按年份懒加载主快照（可选并行加载上一片作朱砂残影），
 * 同时初始化水系/廊道增强图层并保留失败原因与重试入口。
 */
@Composable
internal fun rememberMapSnapshotState(
    state: AppState,
    includeGhost: Boolean = false,
): MapSnapshotState {
    val year = state.timeline.year()
    val loaded = remember { mutableStateOf<Pair<Snapshot?, Snapshot?>>(null to null) }
    val loadError = remember { mutableStateOf<String?>(null) }
    val mapLoading = remember { mutableStateOf(false) }
    val retryTrigger = remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) { state.loadExtraLayers() }
    LaunchedEffect(year, retryTrigger.intValue, state.packRevision, includeGhost) {
        val meta = state.timeline.currentSnapshot()
        if (meta == null) {
            loaded.value = null to null
            loadError.value = if (includeGhost) null else "这一年没有对应的疆域分片"
            mapLoading.value = false
            return@LaunchedEffect
        }
        val ghostMeta = if (includeGhost) {
            val all = state.repo.snapshots()
            all.getOrNull(all.indexOf(meta) - 1)
        } else null
        val cached = state.repo.isSnapshotCached(meta.name)
        if (!cached) mapLoading.value = true
        coroutineScope {
            val curJob = async { state.repo.loadSnapshot(meta.name) }
            val ghostJob = ghostMeta?.let { async { state.repo.loadSnapshot(it.name).getOrNull() } }
            val curResult = curJob.await()
            if (curResult.isFailure) {
                loadError.value = curResult.exceptionOrNull()?.message ?: "疆域分片读取失败"
                loaded.value = null to null
                mapLoading.value = false
            } else {
                loadError.value = null
                val curSnap = curResult.getOrNull()
                val reuseGhost = if (includeGhost) loaded.value.second?.takeIf { it.name == ghostMeta?.name } else null
                if (loaded.value.first !== curSnap || loaded.value.second !== reuseGhost) {
                    loaded.value = curSnap to reuseGhost
                }
                mapLoading.value = false
                if (includeGhost) {
                    val gh = ghostJob?.await()
                    if (loaded.value.second !== gh) {
                        loaded.value = curSnap to gh
                    }
                }
            }
        }
    }

    return MapSnapshotState(
        snapshot = loaded.value.first,
        ghost = loaded.value.second,
        loading = mapLoading.value,
        error = loadError.value,
        retry = { retryTrigger.intValue++ },
    )
}

/**
 * 手机与平板共用的政权高亮解析与多边形质心自动对焦。
 */
@Composable
internal fun rememberHighlightedPolity(
    state: AppState,
    snapshot: Snapshot?,
): PolityProfile? {
    val highlightedPolity = remember(state.highlightedPolityKey, state.packRevision) {
        state.highlightedPolityKey?.let { k -> state.repo.polities().firstOrNull { it.key == k } }
    }
    LaunchedEffect(highlightedPolity?.key, snapshot?.name) {
        val pol = highlightedPolity ?: return@LaunchedEffect
        if (state.politySeatCoord(pol) == null) {
            RegionLayer.polityAnchor(snapshot, pol)?.let { anchor ->
                state.focusMapOnCoord(anchor, minZoom = 1.8f)
            }
        }
    }
    return highlightedPolity
}

internal fun AppState.toggleMapLayer(which: String) {
    val l = mapLayers
    mapLayers = when (which) {
        "relief" -> l.copy(relief = !l.relief)
        "ghost" -> l.copy(ghost = !l.ghost)
        "hydro" -> l.copy(hydro = !l.hydro)
        "corridors" -> l.copy(corridors = !l.corridors)
        "labels" -> l.copy(labels = !l.labels)
        "territory" -> l.copy(territory = !l.territory)
        "markers" -> l.copy(markers = !l.markers)
        "regions" -> l.copy(regions = !l.regions)
        else -> l
    }
}

internal fun AppState.setAllMapLayers(on: Boolean) {
    mapLayers = mapLayers.copy(
        relief = on, territory = on, ghost = on,
        hydro = on, corridors = on, markers = on, labels = on, regions = on,
    )
}
