package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.text.tr
import app.yuji.atlas.ui.text.Text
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import app.yuji.atlas.core.SecretStore
import app.yuji.atlas.core.platformSecretStore
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.components.JacketField
import app.yuji.atlas.ui.components.PaperCard
import app.yuji.atlas.ui.text.AppLocale
import app.yuji.atlas.ui.text.Strings
import app.yuji.atlas.ui.components.JacketSectionTitle
import app.yuji.atlas.ui.components.JacketTabHeader

/**
 * 设置页：打开深链、数据许可与归属。
 *
 * 外观口径与其余页签一致：回字双线框册页 + 朱砂章节标题。
 * 之前用 Material Card，默认容器是偏冷的 surfaceVariant，铺在宣纸上是一块灰紫，
 * 和「书衣年谱」的米纸底完全脱节。
 */
@Composable
fun SettingsScreen(state: AppState) {
    if (state.packManagerOpen) {
        PackManagerScreen(
            state = state,
            onBack = { state.closePackManager() },
            autoCheckUpdates = state.packManagerAutoCheck,
        )
        return
    }

    val b = state.repo.bundleForMeta()
    val uriHandler = LocalUriHandler.current
    var linkInput by remember { mutableStateOf("") }
    var linkError by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize()) {
        JacketTabHeader(tr("典藏"), "古琴 · 扩展包 · AI · 文字与深链", "藏")
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 扩展包摘要卡：把 18 个扩展包收敛到独立管理页，解放「典藏」页首屏滚动高度。
            PaperCard(Modifier.fillMaxWidth()) {
                val packs = state.packs
                val allPacks = packs?.packs.orEmpty()
                val enabledCount = allPacks.count {
                    it.id !in state.disabledPackIds && it.id !in state.packDependencyWarnings
                }
                val geoCount = allPacks.count {
                    it.kind == app.yuji.atlas.core.pack.PackKind.GEOMETRY && it.id !in state.disabledPackIds
                }
                val totalEntries = state.packStats.values.sumOf { it.totalEntries }
                val totalBytes = allPacks.sumOf { p -> p.files.sumOf { it.bytes } }
                val warningCount = state.packConflicts.size +
                    state.packDependencyWarnings.size +
                    (packs?.rejected?.size ?: 0)
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    JacketSectionTitle(state.text("扩展包管理"), state.text("数据 · 可选"), horizontalPadding = 8.dp)
                    Text(
                        when {
                            packs == null -> state.text("正在读取扩展包…")
                            allPacks.isEmpty() && packs.rejected.isEmpty() ->
                                state.text("当前仅运行内置基础包 + 离线种子。进入管理页可扫描本地包或在线获取更新。")
                            else -> buildString {
                                append("${state.text("已启用")} $enabledCount/${allPacks.size}")
                                if (totalEntries > 0) append(state.text(" · {0} 条扩展数据", totalEntries))
                                if (geoCount > 0) append(" · ${state.text("政区几何")} $geoCount")
                                if (totalBytes > 0L) append(" · ${formatPackBytes(totalBytes)}")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    if (warningCount > 0) {
                        Text(
                            "⚠ ${state.text("有")} $warningCount ${state.text("条冲突、依赖暂停或被拒提醒，点管理查看")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilledTonalButton(
                            onClick = { state.openPackManager(autoCheckUpdates = false) },
                        ) { Text(state.text("管理扩展包")) }
                        OutlinedButton(
                            onClick = { state.openPackManager(autoCheckUpdates = true) },
                        ) { Text(state.text("检查更新")) }
                    }
                }
            }

            // M4b + M7：AI 接入（多预设 + 自定义 URL/Model + /models 探测 + 系统安全存储）。
            // 密钥永不回显明文——只显示掩码，防止截屏分享泄漏。
            PaperCard(Modifier.fillMaxWidth()) {
                val scope = rememberCoroutineScope()
                val savedProfile = state.aiProfile
                var preset by remember(savedProfile) { mutableStateOf(savedProfile.preset) }
                var baseUrl by remember(savedProfile) { mutableStateOf(savedProfile.baseUrl) }
                var model by remember(savedProfile) { mutableStateOf(savedProfile.model) }
                var draftKey by remember { mutableStateOf("") }
                var maskedKey by remember(savedProfile) {
                    mutableStateOf(app.yuji.atlas.core.ai.maskSecretText(state.currentAiToken()))
                }
                var statusText by remember { mutableStateOf<String?>(null) }
                var statusError by remember { mutableStateOf(false) }
                var probing by remember { mutableStateOf(false) }
                var discoveredModels by remember { mutableStateOf<List<String>>(emptyList()) }

                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    JacketSectionTitle(state.text("AI 接入"), state.text("多模型 · 自带密钥"), horizontalPadding = 8.dp)
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        state.aiProfiles.forEach { profileItem ->
                            FilterChip(
                                selected = profileItem.id == savedProfile.id,
                                onClick = {
                                    state.selectAiProfile(profileItem.id)
                                    draftKey = ""
                                    discoveredModels = emptyList()
                                    statusText = null
                                },
                                label = { Text(state.text(profileItem.label), style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                        AssistChip(
                            onClick = {
                                state.addAiProfile(app.yuji.atlas.core.ai.AiProviderPreset.DEEPSEEK)
                                draftKey = ""
                                discoveredModels = emptyList()
                                statusError = false
                                statusText = "已新增配置，请保存或测试连接"
                            },
                            label = { Text(state.text("+ 新增"), style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                    Text(
                        state.text("当前密钥：{0} · 支持 OpenAI 兼容接口（OpenCode Go/DeepSeek/豆包/通义/Ollama）", state.text(maskedKey)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        app.yuji.atlas.core.ai.AiProviderPreset.entries.forEach { p ->
                            FilterChip(
                                selected = preset == p,
                                onClick = {
                                    preset = p
                                    if (p.defaultBaseUrl.isNotBlank()) baseUrl = p.defaultBaseUrl
                                    if (p.defaultModel.isNotBlank()) model = p.defaultModel
                                    statusText = null
                                },
                                label = { Text(p.labelZh, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                    JacketField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it; statusText = null },
                        placeholder = "Base URL（如 https://api.deepseek.com/v1）",
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    JacketField(
                        value = model,
                        onValueChange = { model = it; statusText = null },
                        placeholder = "模型 ID（如 deepseek-chat / ep-xxxx）",
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    if (discoveredModels.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            discoveredModels.take(12).forEach { m ->
                                AssistChip(
                                    onClick = { model = m },
                                    label = { Text(m, style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = draftKey,
                        onValueChange = { draftKey = it; statusText = null },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        placeholder = {
                            Text(
                                state.text("粘贴 API Key（留空保持不变）"),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    )
                    Row(
                        Modifier.padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = {
                                val next = savedProfile.copy(
                                    preset = preset,
                                    label = preset.labelZh,
                                    baseUrl = baseUrl.trim(),
                                    model = model.trim(),
                                )
                                val errors = next.validate()
                                if (errors.isNotEmpty()) {
                                    statusError = true
                                    statusText = errors.joinToString("；")
                                } else {
                                    state.saveAiProfile(next, newToken = draftKey.takeIf { it.isNotBlank() })
                                    draftKey = ""
                                    maskedKey = app.yuji.atlas.core.ai.maskSecretText(state.currentAiToken())
                                    statusError = false
                                    statusText = "已保存（${next.label} · ${next.model}）"
                                }
                            },
                        ) { Text(state.text("保存")) }

                        OutlinedButton(
                            enabled = !probing && baseUrl.isNotBlank(),
                            onClick = {
                                probing = true
                                statusText = "正在测试连接并拉取模型…"
                                statusError = false
                                val candidate = savedProfile.copy(
                                    preset = preset,
                                    baseUrl = baseUrl.trim(),
                                    model = model.trim(),
                                )
                                val tempToken = draftKey.trim().ifEmpty { state.currentAiToken().orEmpty() }
                                scope.launch {
                                    try {
                                        val res = app.yuji.atlas.core.ai.OpenAiCompatibleLlmProvider(
                                            profile = candidate,
                                            credentialProvider = { tempToken.ifEmpty { null } },
                                        ).probeModels()
                                        statusError = !res.ok
                                        statusText = res.detail
                                        if (res.models.isNotEmpty()) {
                                            discoveredModels = res.models
                                            if (model.isBlank()) model = res.models.first()
                                        }
                                    } finally {
                                        probing = false
                                    }
                                }
                            },
                        ) { Text(state.text(if (probing) "探测中…" else "测试连接")) }

                        if (state.currentAiToken() != null) {
                            TextButton(onClick = {
                                state.saveAiProfile(savedProfile, clearToken = true)
                                maskedKey = app.yuji.atlas.core.ai.maskSecretText(null)
                                statusError = false
                                statusText = "密钥已清除"
                            }) { Text(state.text("清除密钥")) }
                        }
                        if (state.aiProfiles.size > 1) {
                            TextButton(onClick = {
                                state.deleteAiProfile(savedProfile.id)
                                draftKey = ""
                                discoveredModels = emptyList()
                                statusError = false
                                statusText = "已删除配置"
                            }) { Text(state.text("删除配置")) }
                        }
                    }
                    statusText?.let { msg ->
                        Text(
                            msg,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (statusError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                    Text(
                        state.text("密钥只存入系统安全存储，不写日志、不随数据包分发。"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }

            // v0.4 古琴雅乐入口：一键呼出全局悬浮伴读条，或进入完整五曲页
            PaperCard(Modifier.fillMaxWidth()) {
                val tracks = state.repo.guqin()
                val audio = app.yuji.atlas.ui.LocalAudioState.current
                val playingTitle = audio.current?.zh ?: tracks.firstOrNull()?.zh ?: "流水"
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            state.text("古琴"),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            state.text("{0} · 读图时不打断", playingTitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilledTonalButton(
                            onClick = { state.toggleGuqinBar(true) },
                        ) { Text(state.text("伴读")) }
                        OutlinedButton(
                            onClick = { state.screen = app.yuji.atlas.ui.AtlasScreen.Audio },
                        ) { Text(state.text("曲目")) }
                    }
                }
            }

            // 打开深链（应用内闭环：粘贴 → 解析 → 跳年份 + 打开地点）
            PaperCard(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    JacketSectionTitle(tr("打开深链"), "应用内闭环", horizontalPadding = 8.dp)
                    Text(
                        state.text("粘贴 {0} 链接，跳到对应年份与地点", "yuji://atlas?year=…&place=…"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    JacketField(
                        value = linkInput,
                        onValueChange = { linkInput = it; linkError = null },
                        placeholder = "yuji://atlas?year=1644&place=北京",
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Button(onClick = {
                            if (!state.applyDeepLink(linkInput)) {
                                linkError = "链接格式无法识别，请检查 year 与 place 是否一一对应"
                            }
                        }) { Text(state.text("跳转")) }
                        linkError?.let { err ->
                            Text(
                                state.text(err),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            // 批次 H22：界面文字。只有两档——英文要另配一整套界面词表，不是转码能得到的，
            // 与其先做一个半中半英的「English」按钮，不如等词表齐了再开。
            PaperCard(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    JacketSectionTitle(state.text("文字"), state.text("简繁对照"), horizontalPadding = 8.dp)
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (option in AppLocale.entries.filter { it != AppLocale.En || Strings.englishReady }) {
                            FilterChip(
                                selected = state.locale == option,
                                onClick = { state.chooseLocale(option) },
                                label = { Text(option.label) },
                            )
                        }
                    }
                    Text(
                        state.text("繁体按简繁对照表转换（含「皇后」「于阗」这类历史专名的例外）。"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }

            // 原型「深色墨韵」开关：跟随系统 / 浅色宣纸 / 深色墨韵三档。
            PaperCard(Modifier.fillMaxWidth()) {
                val themeMode = app.yuji.atlas.ui.theme.LocalThemeMode.current
                JacketSectionTitle(state.text("外观"), state.text("宣纸 / 墨韵"), horizontalPadding = 8.dp)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf<Pair<Boolean?, String>>(
                        null to "跟随系统",
                        false to "浅色宣纸",
                        true to "深色墨韵",
                    ).forEach { (value, label) ->
                        FilterChip(
                            selected = themeMode?.value == value,
                            onClick = { themeMode?.value = value },
                            enabled = themeMode != null,
                            label = { Text(state.text(label)) },
                        )
                    }
                }
            }

            // 批次 H21：朗读开关。放在设置里而不是地图上——地图已经被投诉过「按钮碍事」，
            // 而朗读是个开一次就长期有效的偏好，不需要常驻首屏。
            PaperCard(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    JacketSectionTitle(state.text("朗读"), state.text("系统语音 · 可随时关"), horizontalPadding = 8.dp)
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            state.text("开启后，拖时间轴会念出年份、年号与当年大事"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = state.voice.enabled,
                            onCheckedChange = { state.voice.enable(it) },
                        )
                    }
                    Text(
                        state.text(
                            "用系统自带语音引擎（Android 文本转语音 / iOS 语音合成），不联网、不外发任何内容。没声音时先确认系统里装了中文语音包。",
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }

            PaperCard(Modifier.fillMaxWidth()) {
                val activePacks = state.packs?.packs?.filter { it.id !in state.disabledPackIds }.orEmpty()
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    JacketSectionTitle(state.text("数据归属"), state.text("开源数据"), horizontalPadding = 8.dp)
                    Text(
                        state.text("本项目是第三方衍生作品、非官方，与上游项目及作者无隶属关系，也未获背书。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    MetaLine(
                        label = "主数据源",
                        value = "江山时序 Jiangshan Atlas（GPL-3.0）",
                        url = "https://github.com/DeanChensj/jiangshan-map",
                        onOpen = { runCatching { uriHandler.openUri(it) } },
                    )
                    MetaLine(
                        label = "政权轮廓上游",
                        value = "aourednik/historical-basemaps（GPL-3.0）",
                        url = "https://github.com/aourednik/historical-basemaps",
                        onOpen = { runCatching { uriHandler.openUri(it) } },
                    )
                    MetaLine(
                        label = "源码仓库",
                        value = "kexuejin/yuji（GPL-3.0）",
                        url = "https://github.com/kexuejin/yuji",
                        onOpen = { runCatching { uriHandler.openUri(it) } },
                    )
                    if (activePacks.isNotEmpty()) {
                        MetaLine(
                            label = "已启用扩展包",
                            value = activePacks.joinToString("；") { "${it.id}（${it.license}）" },
                        )
                    }
                    Text(
                        state.text("数据以 GPL-3.0 发布；来源、剔除规则与复算方法见 DATA_PROVENANCE.md。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    Spacer(Modifier.height(4.dp))
                    JacketSectionTitle(state.text("边界说明"), horizontalPadding = 8.dp)
                    Text(
                        state.text("疆域为示意性复原，非测绘成果，不可用于精确边界论证。数据止于 1948 年。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** 元信息一行：左标签（朱砂小字）+ 右值（墨色正文，可附带可点击外链），比堆叠两段标题更省纵向。 */
@Composable
private fun MetaLine(
    label: String,
    value: String,
    url: String? = null,
    onOpen: ((String) -> Unit)? = null,
) {
    val translate = app.yuji.atlas.ui.text.LocalTranslate.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            translate(label),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.width(92.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                value,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (url != null) {
                Text(
                    url,
                    style = MaterialTheme.typography.labelSmall.copy(textDecoration = TextDecoration.Underline),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = if (onOpen != null) Modifier.clickable { onOpen(url) } else Modifier,
                )
            }
        }
    }
}
