package app.yuji.atlas.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import app.yuji.atlas.core.pack.PackInstaller
import app.yuji.atlas.core.pack.PackKind
import app.yuji.atlas.core.pack.PackManifest
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.components.JacketField
import app.yuji.atlas.ui.components.JacketSectionTitle
import app.yuji.atlas.ui.components.PaperCard
import app.yuji.atlas.ui.text.Text
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private enum class PackFilter(val labelZh: String) {
    ALL("全部"),
    CONTENT("朝代详包"),
    GEOMETRY("政区几何"),
    TRANSLATION("翻译"),
    ERRATA("纠错"),
    DISABLED("已停用"),
    EXTERNAL("外部更新"),
}

/**
 * 独立的扩展包管理二级页（手机与平板共用）：
 * - 顶部告警条：同优先级冲突、依赖级联暂停、被拒清单；
 * - 筛选与搜索：按类型/状态筛选、关键词检索、批量启停；
 * - 精简列表行 + 单包详情弹窗（覆盖年份、维度徽章、体积、外链、直达地图体验）；
 * - 在线包源：检查更新、一键更新全部、单包安装/升级/卸载。
 */
@Composable
fun PackManagerScreen(
    state: AppState,
    onBack: () -> Unit,
    autoCheckUpdates: Boolean = false,
) {
    val packScope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(PackFilter.ALL) }
    var detailPack by remember { mutableStateOf<PackManifest?>(null) }
    var disableConfirmPack by remember { mutableStateOf<Pair<PackManifest, List<PackManifest>>?>(null) }
    var catalogUrlDraft by remember(state.packCatalogUrl) { mutableStateOf(state.packCatalogUrl) }
    var directManifestUrl by remember { mutableStateOf("") }

    LaunchedEffect(autoCheckUpdates) {
        if (autoCheckUpdates && !state.packOpBusy) {
            state.checkPackUpdates(catalogUrlDraft)
        }
    }

    val packsResult = state.packs
    val allPacks = packsResult?.packs.orEmpty()
    val installedIds = packsResult?.installedIds.orEmpty()
    val enabledCount = remember(allPacks, state.disabledPackIds, state.packDependencyWarnings) {
        allPacks.count { it.id !in state.disabledPackIds && it.id !in state.packDependencyWarnings }
    }
    val totalBytes = remember(allPacks) { allPacks.sumOf { p -> p.files.sumOf { it.bytes } } }

    val filteredPacks = remember(allPacks, searchQuery, activeFilter, state.disabledPackIds, installedIds) {
        val q = searchQuery.trim().lowercase()
        allPacks.filter { pack ->
            val filterOk = when (activeFilter) {
                PackFilter.ALL -> true
                PackFilter.CONTENT -> pack.kind == PackKind.CONTENT
                PackFilter.GEOMETRY -> pack.kind == PackKind.GEOMETRY
                PackFilter.TRANSLATION -> pack.kind == PackKind.TRANSLATION
                PackFilter.ERRATA -> pack.kind == PackKind.ERRATA
                PackFilter.DISABLED -> pack.id in state.disabledPackIds
                PackFilter.EXTERNAL -> pack.id in installedIds
            }
            if (!filterOk) return@filter false
            if (q.isEmpty()) return@filter true
            val dynastyLabels = pack.scope.dynasties.mapNotNull { DynastyKeys.label(it) }
            pack.id.lowercase().contains(q) ||
                pack.title.lowercase().contains(q) ||
                pack.summary.lowercase().contains(q) ||
                pack.description.lowercase().contains(q) ||
                pack.scope.dynasties.any { it.lowercase().contains(q) } ||
                dynastyLabels.any { it.lowercase().contains(q) }
        }
    }

    val pendingUpdatesCount = remember(state.remoteCatalog, allPacks) {
        val localById = allPacks.associateBy { it.id }
        state.remoteCatalog.count { r ->
            val local = localById[r.id]
            local == null || r.version > local.version
        }
    }

    Column(Modifier.fillMaxSize()) {
        // 顶部返回栏
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onBack) {
                Text(state.text("← 返回"), style = MaterialTheme.typography.labelLarge)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    state.text("扩展包管理"),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    "${state.text("已启用")} $enabledCount/${allPacks.size} · ${formatPackBytes(totalBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                enabled = !scanning && !state.packOpBusy,
                onClick = {
                    scanning = true
                    packScope.launch {
                        try {
                            state.loadPacks(forceReload = true)
                        } finally {
                            scanning = false
                        }
                    }
                },
            ) {
                Text(
                    state.text(if (scanning) "扫描中…" else "重新扫描"),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 冲突 / 依赖暂停 / 被拒告警区
            if (state.packConflicts.isNotEmpty() || state.packDependencyWarnings.isNotEmpty() || !packsResult?.rejected.isNullOrEmpty()) {
                PaperCard(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        JacketSectionTitle(state.text("状态告警"), state.text("需留意"), horizontalPadding = 2.dp)
                        state.packConflicts.forEach { conflict ->
                            Text(
                                "⚠ $conflict",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        state.packDependencyWarnings.forEach { (packId, reasons) ->
                            Text(
                                "⏸ $packId：${reasons.joinToString("；")}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                        packsResult?.rejected?.forEach { rejected ->
                            Text(
                                "✕ ${rejected.path}：${rejected.reasons.joinToString("；")}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            // 筛选 + 搜索 + 列表卡片
            PaperCard(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    JacketField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = state.text("搜朝代、标题或包 ID…"),
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PackFilter.entries.forEach { filter ->
                            FilterChip(
                                selected = activeFilter == filter,
                                onClick = { activeFilter = filter },
                                label = { Text(state.text(filter.labelZh), style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "${state.text("匹配")} ${filteredPacks.size} / ${allPacks.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(
                                enabled = !state.packOpBusy && state.disabledPackIds.isNotEmpty(),
                                onClick = {
                                    state.setAllPacksEnabled(true)
                                    packScope.launch { state.loadPacks() }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) { Text(state.text("全部启用"), style = MaterialTheme.typography.labelSmall) }
                            TextButton(
                                enabled = !state.packOpBusy && allPacks.isNotEmpty() && state.disabledPackIds.size < allPacks.size,
                                onClick = {
                                    state.setAllPacksEnabled(false)
                                    packScope.launch { state.loadPacks() }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) { Text(state.text("全部停用"), style = MaterialTheme.typography.labelSmall) }
                        }
                    }

                    if (filteredPacks.isEmpty()) {
                        Text(
                            state.text("当前筛选条件下暂无扩展包"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    } else {
                        filteredPacks.forEachIndexed { idx, pack ->
                            if (idx > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                )
                            }
                            PackCompactRow(
                                state = state,
                                pack = pack,
                                enabled = pack.id !in state.disabledPackIds,
                                isExternal = pack.id in installedIds,
                                pausedByDep = pack.id in state.packDependencyWarnings,
                                onOpenDetail = { detailPack = pack },
                                onToggle = { next ->
                                    if (!next) {
                                        val dependents = state.dependentPacksOf(pack.id)
                                        if (dependents.isNotEmpty()) {
                                            disableConfirmPack = pack to dependents
                                            return@PackCompactRow
                                        }
                                    }
                                    state.togglePackEnabled(pack.id, next)
                                    packScope.launch { state.loadPacks() }
                                },
                            )
                        }
                    }
                }
            }

            // 在线包源与批量更新卡片
            PaperCard(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    JacketSectionTitle(state.text("在线包源"), state.text("SHA-256 原子更新"), horizontalPadding = 8.dp)
                    JacketField(
                        value = catalogUrlDraft,
                        onValueChange = { catalogUrlDraft = it },
                        placeholder = PackInstaller.DEFAULT_CATALOG_URL,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            enabled = !state.packOpBusy,
                            onClick = { packScope.launch { state.checkPackUpdates(catalogUrlDraft) } },
                        ) { Text(state.text(if (state.packOpBusy) "校验中…" else "检查更新")) }
                        if (pendingUpdatesCount > 0) {
                            FilledTonalButton(
                                enabled = !state.packOpBusy,
                                onClick = { packScope.launch { state.installAllRemoteUpdates() } },
                            ) { Text("${state.text("一键更新全部")} ($pendingUpdatesCount)") }
                        }
                        TextButton(
                            enabled = !state.packOpBusy,
                            onClick = {
                                val def = PackInstaller.DEFAULT_CATALOG_URL
                                catalogUrlDraft = def
                                state.updatePackCatalogUrl(def)
                            },
                        ) { Text(state.text("恢复默认")) }
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                    Text(
                        state.text("单包直链安装（粘贴 manifest.json 地址）"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        JacketField(
                            value = directManifestUrl,
                            onValueChange = { directManifestUrl = it },
                            placeholder = "https://…/manifest.json",
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            enabled = !state.packOpBusy && directManifestUrl.isNotBlank(),
                            onClick = {
                                val url = directManifestUrl
                                packScope.launch { state.installPackFromManifestUrl(url) }
                            },
                        ) { Text(state.text("安装单包")) }
                    }
                    state.packOpMessage?.let { msg ->
                        Text(
                            msg,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                    state.remoteCatalog.forEach { remote ->
                        val local = allPacks.firstOrNull { it.id == remote.id }
                        val actionLabel = when {
                            local == null -> state.text("安装")
                            remote.version > local.version -> state.text("更新")
                            else -> state.text("已最新")
                        }
                        val canInstall = local == null || remote.version > local.version
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                val remoteVer = remote.versionName.ifBlank { "v${remote.version}" }
                                val headerParts = buildList {
                                    add("${remote.title.ifBlank { remote.id }} $remoteVer")
                                    if (remote.author.isNotBlank()) add(remote.author)
                                    if (remote.updatedAt.isNotBlank()) add(remote.updatedAt)
                                    add(state.text(packKindLabel(remote.kind)))
                                }
                                Text(
                                    headerParts.joinToString(" · "),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                val remoteBlurb = remote.description.ifBlank { remote.summary }
                                Text(
                                    remoteBlurb.ifBlank { "${remote.id} · ${remote.license}" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextButton(
                                enabled = canInstall && !state.packOpBusy,
                                onClick = { packScope.launch { state.installRemotePack(remote) } },
                            ) { Text(actionLabel, style = MaterialTheme.typography.labelMedium) }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }

    // 单包详情弹窗
    detailPack?.let { pack ->
        PackDetailDialog(
            state = state,
            pack = pack,
            enabled = pack.id !in state.disabledPackIds && pack.id !in state.packDependencyWarnings,
            isExternal = pack.id in installedIds,
            onDismiss = { detailPack = null },
            onExplore = {
                detailPack = null
                state.openPackInMap(pack)
            },
            onUninstall = {
                detailPack = null
                packScope.launch { state.uninstallExternalPack(pack.id) }
            },
        )
    }

    // 停用被依赖包时的前置确认弹窗
    disableConfirmPack?.let { (target, dependents) ->
        AlertDialog(
            onDismissRequest = { disableConfirmPack = null },
            title = { Text(state.text("停用前置扩展包"), style = MaterialTheme.typography.titleMedium) },
            text = {
                val names = dependents.joinToString("、") { it.title.ifBlank { it.id } }
                Text(
                    state.text("停用「{0}」后，依赖它的扩展包（{1}）也将暂停生效。是否继续？", target.title.ifBlank { target.id }, names),
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        disableConfirmPack = null
                        state.togglePackEnabled(target.id, false)
                        packScope.launch { state.loadPacks() }
                    },
                ) { Text(state.text("确认停用")) }
            },
            dismissButton = {
                TextButton(onClick = { disableConfirmPack = null }) { Text(state.text("取消")) }
            },
        )
    }
}
