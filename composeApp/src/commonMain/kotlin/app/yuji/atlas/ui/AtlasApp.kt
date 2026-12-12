package app.yuji.atlas.ui

import app.yuji.atlas.ui.text.tr
import app.yuji.atlas.ui.text.Text
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.yuji.atlas.core.defaultAssetSource
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.ui.AtlasScreen
import app.yuji.atlas.ui.screens.*
import app.yuji.atlas.ui.theme.AtlasTheme

/**
 * 江山时序 App 根 Composable。
 * 加载数据 → 成功进入地图主界面（全屏地图 + 底部抽屉分层）；失败给原因与重试出路。
 */
@Composable
fun AtlasApp(
    deepLink: String? = null,
    repo: AtlasRepository = remember { AtlasRepository(assets = defaultAssetSource()) },
    // 批次 H21：朗读引擎由平台入口注入（Android/iOS 各一份），默认空实现。
    speaker: app.yuji.atlas.voice.Speaker = app.yuji.atlas.voice.NoSpeaker,
    deepLinkSeq: Long = 0L,
) {
    // 原型「深色墨韵」开关：null 跟随系统，设置页可手动覆盖。
    val themeMode = remember { mutableStateOf<Boolean?>(null) }
    AtlasTheme(darkTheme = themeMode.value ?: androidx.compose.foundation.isSystemInDarkTheme()) {
        androidx.compose.runtime.CompositionLocalProvider(
            app.yuji.atlas.ui.theme.LocalThemeMode provides themeMode,
        ) {
        // review P1-7：播放器在 App 顶层持有，切页签不 release
        ProvideAudioState {
        var loadState by remember { mutableStateOf<LoadState>(LoadState.Loading) }
        // review P0-2：重试必须重新触发 load()，key 用 retryCount 而非 Unit
        var retryCount by remember { mutableIntStateOf(0) }

        LaunchedEffect(retryCount) {
            loadState = LoadState.Loading
            loadState = repo.load().fold(
                onSuccess = {
                    // 简繁对照表与英文词表放在后台线程解析完再进入 Ready，
                    // 既保证首帧之前就绪（冷启繁體/英文不错乱），又不阻塞主线程首帧。
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        app.yuji.atlas.ui.text.HanConverter.load(repo.hantTableJson())
                        app.yuji.atlas.ui.text.Strings.load(repo.englishStringsJson())
                    }
                    LoadState.Ready
                },
                onFailure = { LoadState.Error(it.message ?: "未知错误") },
            )
        }

        when (val s = loadState) {
            is LoadState.Loading -> LoadingScreen()
            is LoadState.Error -> ErrorScreen(s.message) {
                retryCount++
            }
            is LoadState.Ready -> {
                val state = rememberAppState(repo, speaker)
                // M2b：数据就绪后再读扩展包（同一资产链：外部目录优先、内置兜底）
                LaunchedEffect(state) { state.loadPacks() }
                // 外部深链：数据就绪后自动跳转一次（deepLinkSeq 递增确保连续打开相同 URI 也能重新触发）
                LaunchedEffect(deepLink, deepLinkSeq) {
                    if (deepLink == null) return@LaunchedEffect
                    // 深链可能指向扩展包声明的人物（own_<朝代>_pe_*）：这类人物要等
                    // installPackPersons 建好索引后才可查，否则冷启动会撞「人物不存在」竞态。
                    while (!state.packsLoaded) kotlinx.coroutines.delay(50)
                    val ok = state.applyDeepLink(deepLink)
                    if (ok) {
                        // 深链是有明确目的的访问：跳过新手引导，避免遮住刚跳到的详情
                        state.introShown = true
                    } else {
                        // 交互 M3：失败时确保停在年谱主视图，让错误横幅可见
                        state.screen = AtlasScreen.Chronicle
                    }
                }
                androidx.compose.runtime.CompositionLocalProvider(
                    app.yuji.atlas.ui.text.LocalTranslate provides state::text,
                    app.yuji.atlas.ui.text.LocalTranslateArgs provides { t, a -> state.text(t, *a) },
                ) {
                    MainShell(state)
                }
            }
        }
        } // ProvideAudioState
        } // CompositionLocalProvider(LocalThemeMode)
    }
}

private sealed interface LoadState {
    data object Loading : LoadState
    data class Error(val message: String) : LoadState
    data object Ready : LoadState
}

@Composable
private fun LoadingScreen() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Text(tr("正在展开舆图…"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ErrorScreen(message: String, onRetry: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(tr("舆图载入失败"), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.error)
            Text(message, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onRetry) { Text(tr("重试")) }
        }
    }
}
