package app.yuji.atlas.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.yuji.atlas.engine.DeepLinkParser
import app.yuji.atlas.map.EraOwnership
import app.yuji.atlas.map.MapLongPress
import app.yuji.atlas.map.PlaceProbe
import app.yuji.atlas.map.eraChips
import app.yuji.atlas.map.fmtKm
import app.yuji.atlas.map.toSheet
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.Sheet
import app.yuji.atlas.ui.components.CopyLinkText
import app.yuji.atlas.ui.components.ShareLink
import app.yuji.atlas.ui.text.Text
import app.yuji.atlas.ui.text.tr
import app.yuji.atlas.ui.yearShortLabel
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.X

/**
 * 手机端「点地溯源」浮卡：单击地图空白或长按打开，展示当期归属、就近城邑、大事数与历代变迁。
 */
@Composable
internal fun MapProbeCard(
    state: AppState,
    lp: MapLongPress,
    year: Int,
    probe: PlaceProbe?,
    histOpen: Boolean,
    histLoading: Boolean,
    histRows: List<EraOwnership>,
    nowEra: YearAnswer?,
    onHistOpenChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().zIndex(1f)) {
        val appear by animateFloatAsState(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.7f, stiffness = 700f),
            label = "longPressCard",
        )
        val cardWidth = maxWidth - 28.dp
        val offsetX = 14.dp
        val offsetY = 122.dp
        val nearest = probe?.nearest
        val firstEvent = probe?.nearbyEvents?.firstOrNull()
        val evCount = probe?.nearbyEventCount ?: 0

        Surface(
            modifier = Modifier
                .offset(x = offsetX, y = offsetY)
                .width(cardWidth)
                .heightIn(max = maxHeight - 140.dp)
                .graphicsLayer {
                    alpha = appear
                    translationY = (1f - appear) * -10.dp.toPx()
                    scaleX = 0.94f + 0.06f * appear
                    scaleY = 0.94f + 0.06f * appear
                }
                .clickable {
                    val m = lp.marker
                    when {
                        m != null -> state.openSheet(m.toSheet())
                        nearest != null -> state.openSheet(Sheet.City(nearest.modern))
                        firstEvent != null -> state.openSheet(Sheet.Event(firstEvent.id))
                    }
                    onDismiss()
                },
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)),
            shadowElevation = 6.dp,
        ) {
            Column(
                Modifier.padding(horizontal = 12.dp, vertical = 10.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                val m = lp.marker
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = m?.label ?: nearest?.modern ?: "此处",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (m == null) {
                        CopyLinkText(
                            link = { DeepLinkParser.buildProbe(lp.lon, lp.lat, year) },
                            resetKey = lp,
                        )
                        ShareLink(
                            link = { DeepLinkParser.buildProbe(lp.lon, lp.lat, year) },
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(24.dp)) {
                        Icon(
                            Lucide.X,
                            contentDescription = tr("关闭"),
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (m != null) {
                    Text(
                        text = tr("长按 · 轻点查看详情"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = tr("{0} 年 · 东经 {1}° · 北纬 {2}°", state.timeline.year(), fmtDeg(lp.lon), fmtDeg(lp.lat)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                    )
                } else {
                    val polity = probe?.polityZh
                    val region = probe?.regionZh
                    val belong = when {
                        polity != null && region != null -> "$polity · $region"
                        polity != null -> polity
                        region != null -> region
                        else -> tr("此处不在当期疆域内")
                    }
                    Text(
                        text = tr("{0} 年 · {1}", state.timeline.year(), belong),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = nearest?.let { "近「${it.modern}」· 直线 ${fmtKm(it.km)} km · 点开沿革" }
                            ?: "东经 ${fmtDeg(lp.lon)}° · 北纬 ${fmtDeg(lp.lat)}°",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = if (evCount > 0 && firstEvent != null) {
                            "此地 $evCount 条大事 · 最近 ${firstEvent.year} 年"
                        } else {
                            "此处暂无载录大事"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                    )
                    if (!histOpen) {
                        Text(
                            text = tr("此地历代归属 ▸"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clickable { onHistOpenChange(true) }
                                .padding(top = 2.dp, bottom = 2.dp),
                        )
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = when {
                                    histLoading -> "翻检历代疆域…"
                                    nowEra?.error != null -> "历代归属 · 同年片读取失败，只列代表年份"
                                    histRows.size >= 2 -> "历代归属 · 点一期跳到该年"
                                    histRows.size == 1 -> "历代皆属「${histRows.first().polityZh}」· 无变迁"
                                    else -> "历代多不在载籍疆域内"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            if (!histLoading && histRows.isNotEmpty()) {
                                Text(
                                    text = tr("收起"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .clickable { onHistOpenChange(false) }
                                        .padding(start = 4.dp, top = 2.dp, bottom = 2.dp),
                                )
                            }
                        }
                        if (!histLoading && histRows.size >= 2) {
                            val chips = remember(histRows, nowEra) {
                                eraChips(histRows, nowEra?.row)
                            }
                            val chipState = rememberLazyListState()
                            LaunchedEffect(chips, histOpen) {
                                if (!histOpen) return@LaunchedEffect
                                val at = chips.indexOfFirst { it.current }
                                if (at > 0) chipState.scrollToItem(at - 1)
                            }
                            LazyRow(
                                state = chipState,
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                items(chips.size, key = { i -> "$i:${chips[i].row.sliceName}@${chips[i].row.year}" }) { i ->
                                    val c = chips[i]
                                    val body: @Composable () -> Unit = {
                                        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                                            Text(
                                                text = c.row.polityZh ?: if (c.current) "无载" else "—",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = if (c.current) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.onSecondaryContainer,
                                                maxLines = 1,
                                            )
                                            Text(
                                                text = if (c.current) "当前 · ${yearShortLabel(year)}"
                                                else "${c.row.eraZh} · ${yearShortLabel(c.row.year)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (c.current) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.72f),
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                    if (c.jumps) {
                                        Surface(
                                            onClick = { state.timeline.seek(c.row.year) },
                                            shape = MaterialTheme.shapes.small,
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                        ) { body() }
                                    } else {
                                        Surface(
                                            shape = MaterialTheme.shapes.small,
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                                        ) { body() }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 一位小数格式化（经纬度读数），纯 Kotlin 跨平台实现。 */
private fun fmtDeg(v: Double): String {
    val tenths = kotlin.math.round(v * 10.0).toLong()
    val neg = tenths < 0
    val abs = if (neg) -tenths else tenths
    return (if (neg) "-" else "") + "${abs / 10}.${abs % 10}"
}
