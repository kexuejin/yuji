package app.yuji.atlas.ui.screens

import app.yuji.atlas.ui.text.tr
import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.yuji.atlas.core.SecretStore
import app.yuji.atlas.core.platformSecretStore
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.components.JacketField
import app.yuji.atlas.ui.components.JacketFrame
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
    val b = state.repo.bundleForMeta()
    var linkInput by remember { mutableStateOf("") }
    var linkError by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize()) {
        JacketTabHeader(tr("设置与说明"), "数据许可 · 深链 · 归属", "设")
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 打开深链（应用内闭环：粘贴 → 解析 → 跳年份 + 打开地点）
            JacketFrame(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    JacketSectionTitle(tr("打开深链"), "应用内闭环", horizontalPadding = 8.dp)
                    Text(
                        "粘贴 yuji://atlas?year=…&place=… 链接，跳到对应年份与地点",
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
                        if (linkError != null) {
                            Text(
                                state.text(linkError!!),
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
            JacketFrame(Modifier.fillMaxWidth()) {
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

            // M2b：扩展包状态。被拒的包必须给出原因——「装了却没效果」是最难排查的故障，
            // 所以这里不做「失败就静默」：装了哪些、为什么被拒，都要看得见。
            JacketFrame(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val packs = state.packs
                    JacketSectionTitle(state.text("扩展包"), state.text("数据 · 可选"), horizontalPadding = 8.dp)
                    Text(
                        when {
                            packs == null -> state.text("正在读取扩展包…")
                            packs.packs.isEmpty() && packs.rejected.isEmpty() ->
                                state.text("未安装扩展包。放入外部数据目录或随版本分发后，这里会列出已生效的包。")
                            else -> state.text("已生效 ${packs.packs.size} 个；被拒 ${packs.rejected.size} 个。")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    packs?.packs?.forEach { pack ->
                        Text(
                            "· ${pack.id} v${pack.version} · ${pack.kind} · priority ${pack.priority}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                    packs?.rejected?.forEach { rejected ->
                        Text(
                            "✕ ${rejected.path}：${rejected.reasons.joinToString("；")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }
            }

            // M4b：AI 接入。密钥只进系统安全存储，界面永不回显明文——
            // 一旦回显，截屏分享就会带着 key 出门。
            JacketFrame(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    JacketSectionTitle(state.text("AI 接入"), state.text("自带密钥 · 可选"), horizontalPadding = 8.dp)
                    val store = remember { platformSecretStore() }
                    var hasKey by remember { mutableStateOf(!store.get(SecretStore.LLM_API_KEY).isNullOrBlank()) }
                    var draft by remember { mutableStateOf("") }
                    Text(
                        if (hasKey) state.text("已配置密钥。提问时仅用于当前设备的请求。")
                        else state.text("未配置。配置后供 AI 问答调用本地查询工具。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        placeholder = {
                            Text(
                                state.text("粘贴 API Key"),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    )
                    Row(
                        Modifier.padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                if (draft.isNotBlank()) {
                                    store.put(SecretStore.LLM_API_KEY, draft.trim())
                                    hasKey = true
                                    draft = ""
                                }
                            },
                            enabled = draft.isNotBlank(),
                        ) { Text(state.text("保存")) }
                        if (hasKey) {
                            TextButton(onClick = { store.clear(SecretStore.LLM_API_KEY); hasKey = false }) {
                                Text(state.text("清除"))
                            }
                        }
                    }
                    Text(
                        state.text("密钥只存入系统安全存储，不写日志、不随数据包分发。"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }

            // 批次 H21：朗读开关。放在设置里而不是地图上——地图已经被投诉过「按钮碍事」，
            // 而朗读是个开一次就长期有效的偏好，不需要常驻首屏。
            JacketFrame(Modifier.fillMaxWidth()) {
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
                            "用系统自带语音引擎（Android 文本转语音 / iOS 语音合成），不联网、不外发任何内容。"
                                + "没声音时先确认系统里装了中文语音包。",
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }

            JacketFrame(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    JacketSectionTitle(state.text("数据归属"), state.text("开源数据"), horizontalPadding = 8.dp)
                    Text(
                        state.text("数据以 ")
                            + (b.license.ifBlank { "GPL-3.0" }) + state.text(" 数据层。"),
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
                    MetaLine(state.text("数据版本"), b.vendorCommit)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** 元信息一行：左标签（朱砂小字）+ 右值（墨色正文），比堆叠两段标题更省纵向。 */
@Composable
private fun MetaLine(label: String, value: String) {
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
        Text(
            value,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}
