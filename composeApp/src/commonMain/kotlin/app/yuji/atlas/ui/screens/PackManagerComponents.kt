package app.yuji.atlas.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuji.atlas.core.pack.Dimension
import app.yuji.atlas.core.pack.DynastyKeys
import app.yuji.atlas.core.pack.PackKind
import app.yuji.atlas.core.pack.PackManifest
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.text.Text
import kotlin.math.roundToInt

/**
 * 扩展包管理二级页的独立无状态 UI 子组件（列表行、详情弹窗、维度与体积格式化）。
 */
@Composable
internal fun PackCompactRow(
    state: AppState,
    pack: PackManifest,
    enabled: Boolean,
    isExternal: Boolean,
    pausedByDep: Boolean,
    onOpenDetail: () -> Unit,
    onToggle: (Boolean) -> Unit,
) {
    val sizeBytes = remember(pack) { pack.files.sumOf { it.bytes } }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenDetail)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    pack.title.ifBlank { pack.id },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                val originLabel = state.text(if (isExternal) "外部" else "内置")
                Text(
                    "$originLabel · ${pack.versionName.ifBlank { "v${pack.version}" }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            val stats = state.packStats[pack.id]
            val meta = buildList {
                add(state.text(packKindLabel(pack.kind)))
                scopeSummary(state, pack)?.let { add(it) }
                if (stats != null && stats.totalEntries > 0) add("${stats.totalEntries} ${state.text("条")}")
                if (sizeBytes > 0L) add(formatPackBytes(sizeBytes))
            }.joinToString(" · ")
            Text(
                meta,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (pausedByDep) {
                Text(
                    state.text("⏸ 缺少前置依赖，当前已暂停"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
        }
        val statusDesc = state.text(if (enabled) "已启用" else "已停用")
        Switch(
            checked = enabled,
            modifier = Modifier.semantics { contentDescription = "${pack.id} $statusDesc" },
            onCheckedChange = onToggle,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PackDetailDialog(
    state: AppState,
    pack: PackManifest,
    enabled: Boolean,
    isExternal: Boolean,
    onDismiss: () -> Unit,
    onExplore: () -> Unit,
    onUninstall: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val totalBytes = remember(pack) { pack.files.sumOf { it.bytes } }
    val canExplore = enabled && (pack.scope.from != null || pack.scope.dynasties.isNotEmpty())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    pack.title.ifBlank { pack.id },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    "${pack.id} · ${pack.versionName.ifBlank { "v${pack.version}" }} · ${state.text(packKindLabel(pack.kind))}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val desc = pack.description.ifBlank { pack.summary }
                if (desc.isNotBlank()) {
                    Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                }
                scopeSummary(state, pack)?.let { scopeStr ->
                    Text(
                        "${state.text("覆盖范围")}：$scopeStr",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val dims = pack.scope.dimensions.filter { it != Dimension.UNKNOWN }
                val stats = state.packStats[pack.id]
                if (dims.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        dims.forEach { d ->
                            val count = stats?.countFor(d) ?: 0
                            val label = if (count > 0) "${state.text(dimensionLabel(d))} $count" else state.text(dimensionLabel(d))
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Text(
                                    label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
                val techMeta = buildList {
                    if (pack.author.isNotBlank()) add(pack.author)
                    if (pack.updatedAt.isNotBlank()) add(pack.updatedAt)
                    add("${state.text("许可")} ${pack.license}")
                    add("${state.text("合并")} ${pack.merge}")
                    add("${state.text("优先级")} ${pack.priority}")
                    if (pack.files.isNotEmpty()) add("${pack.files.size} ${state.text("个文件")} · ${formatPackBytes(totalBytes)}")
                }
                Text(
                    techMeta.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (pack.dependencies.isNotEmpty()) {
                    val depText = pack.dependencies.joinToString("、") { "${it.id} (≥v${it.minVersion})" }
                    Text(
                        "${state.text("前置依赖")}：$depText",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (pack.guideHints.isNotEmpty()) {
                    Text(
                        "${state.text("AI 导游视角")}：${pack.guideHints.joinToString("；")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (pack.homepage.isNotBlank()) {
                    Text(
                        pack.homepage,
                        style = MaterialTheme.typography.labelSmall.copy(textDecoration = TextDecoration.Underline),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { runCatching { uriHandler.openUri(pack.homepage) } },
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isExternal) {
                    TextButton(enabled = !state.packOpBusy, onClick = onUninstall) {
                        Text(state.text("卸载"))
                    }
                }
                if (canExplore) {
                    Button(onClick = onExplore) {
                        Text(state.text("去逛此包"))
                    }
                } else {
                    TextButton(onClick = onDismiss) {
                        Text(state.text("关闭"))
                    }
                }
            }
        },
        dismissButton = {
            if (canExplore) {
                TextButton(onClick = onDismiss) { Text(state.text("关闭")) }
            }
        },
    )
}

internal fun packKindLabel(kind: PackKind): String = when (kind) {
    PackKind.CONTENT -> "朝代详包"
    PackKind.GEOMETRY -> "政区几何"
    PackKind.TRANSLATION -> "翻译包"
    PackKind.ERRATA -> "纠错包"
}

private fun dimensionLabel(dim: Dimension): String = when (dim) {
    Dimension.EVENTS -> "大事"
    Dimension.CITIES -> "城池"
    Dimension.PERSONS -> "人物"
    Dimension.POLITIES -> "政权"
    Dimension.GEOMETRY -> "政区几何"
    Dimension.TEXT -> "界面译文"
    Dimension.RELATIONS -> "人物关系"
    Dimension.RESOURCES -> "延伸资源"
    Dimension.WORLD_SYNC -> "同期世界"
    Dimension.ARCS -> "兴衰脉络"
    Dimension.THEMES -> "专题"
    Dimension.JOURNEYS -> "行旅"
    Dimension.SOURCES -> "史源"
    Dimension.IDIOMS -> "成语典故"
    Dimension.UNKNOWN -> "扩展"
}

private fun scopeSummary(state: AppState, pack: PackManifest): String? {
    val parts = mutableListOf<String>()
    if (pack.scope.dynasties.isNotEmpty()) {
        parts += pack.scope.dynasties.joinToString("、") { DynastyKeys.label(it) ?: it }
    }
    val from = pack.scope.from
    val to = pack.scope.to
    if (from != null && to != null) {
        parts += state.spanLine(from, to)
    } else if (from != null) {
        parts += "${state.yearShort(from)} 起"
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

internal fun formatPackBytes(bytes: Long): String = when {
    bytes <= 0L -> "0 B"
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${(bytes / 1024.0).roundToInt()} KB"
    else -> {
        val tenths = (bytes * 10.0 / (1024.0 * 1024.0)).roundToInt()
        "${tenths / 10}.${tenths % 10} MB"
    }
}
