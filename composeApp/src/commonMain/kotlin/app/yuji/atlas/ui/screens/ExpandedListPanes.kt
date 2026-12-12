package app.yuji.atlas.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yuji.atlas.ui.AppState
import app.yuji.atlas.ui.AtlasScreen
import app.yuji.atlas.ui.Selection
import app.yuji.atlas.ui.text.Text
import app.yuji.atlas.ui.text.tr
import app.yuji.atlas.ui.yearShortLabel
import kotlinx.coroutines.launch

/** 人物搜索口径：中文名 / 英文名 / 别名，一律忽略大小写。 */
private fun matchesPersonQuery(
    p: app.yuji.atlas.model.PersonProfile,
    query: String,
): Boolean {
    if (query.isBlank()) return true
    val q = query.trim()
    return p.zh.contains(q, ignoreCase = true) ||
        p.en.contains(q, ignoreCase = true) ||
        p.aliases.any { a -> a.contains(q, ignoreCase = true) }
}

@Composable
internal fun MapListPane(state: AppState) {
    val passes = state.repo.passes()
    val cities = state.repo.cities()
    var query by remember { mutableStateOf("") }
    val results = remember(query, state.packRevision) {
        if (query.isBlank()) null else state.repo.searchAll(query)
    }
    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        label = { Text(state.text("搜索")) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        singleLine = true,
    )
    LazyColumn {
        item { SectionLabel(tr("城池（{0}）", cities.size)) }
        val hitCities = results?.cities?.map { it.modern }?.toSet() ?: emptySet()
        val cityOrder = cities.sortedBy { c ->
            when {
                results == null -> 0
                c.modern in hitCities -> -1
                else -> 0
            }
        }
        items(
            cityOrder.filter { c ->
                query.isBlank() || results == null || c.modern in hitCities ||
                    c.modern.contains(query) || c.tagZh.contains(query)
            },
            key = { "c:${it.modern}" },
        ) { c ->
            val via = results?.cities?.firstOrNull { it.modern == c.modern }?.viaZh
            SelectableRow(
                if (via != null) "◉ ${c.modern}（${query.trim()}）" else "◉ ${c.modern}",
                onClick = { state.select(Selection.City(c.modern)) },
                selected = state.selection is Selection.City && (state.selection as Selection.City).modern == c.modern,
            )
        }
        item { SectionLabel(tr("关隘（{0}）", passes.size)) }
        items(
            passes.filter { p ->
                query.isBlank() || p.ancientZh.contains(query) ||
                    p.modernZh.contains(query) || p.key.contains(query, ignoreCase = true)
            },
            key = { "p:${it.key}" },
        ) { p ->
            SelectableRow("◆ ${p.ancientZh}（${p.modernZh}）", onClick = {
                state.select(Selection.Pass(p.key))
                state.timeline.seek(p.focusYear)
            })
        }
        if (results != null && results.events.isNotEmpty()) {
            item { SectionLabel(tr("大事（{0}）", results.events.size)) }
            items(results.events, key = { "e:${it.id}" }) { ev ->
                SelectableRow("✎ ${yearShortLabel(ev.year)} ${state.eventBody(ev)}", onClick = {
                    state.select(Selection.Event(ev.id))
                    state.timeline.seek(ev.year)
                })
            }
        }
    }
}

@Composable
internal fun PersonListPane(state: AppState) {
    val persons = state.repo.persons()
    val withJourney = persons.filter { state.repo.journeyForPerson(it.key) != null }
    val profileOnly = persons.filter { state.repo.journeyForPerson(it.key) == null }
    var query by remember { mutableStateOf("") }
    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        label = { Text(state.text("搜古人")) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        singleLine = true,
    )
    LazyColumn {
        item {
            Button(
                onClick = { state.openMultiSelect() },
                modifier = Modifier.fillMaxWidth().padding(12.dp).heightIn(min = 48.dp),
            ) { Text(state.text("多人并看（选 2 人及以上）")) }
        }
        item { SectionLabel(tr("历史事件（{0}）", state.repo.stories().size)) }
        items(state.repo.stories().filter { matchesPersonQuery(it, query) }, key = { "s:${it.key}" }) { s ->
            SelectableRow(
                "◈ ${s.zh}",
                onClick = {
                    state.screen = AtlasScreen.Chronicle
                    state.openEventStory(s.key)
                },
                selected = state.selection is Selection.EventStory &&
                    (state.selection as Selection.EventStory).key == s.key,
            )
        }
        item { SectionLabel(tr("可播放行迹（{0}）", withJourney.size)) }
        items(withJourney.filter { matchesPersonQuery(it, query) }, key = { "j:${it.key}" }) { p ->
            SelectableRow(
                p.zh,
                onClick = { state.select(Selection.Person(p.key)) },
                selected = state.selection is Selection.Person && (state.selection as Selection.Person).key == p.key,
            )
        }
        item { SectionLabel(tr("人物档案（{0}）", profileOnly.size)) }
        items(profileOnly.filter { matchesPersonQuery(it, query) }, key = { "a:${it.key}" }) { p ->
            SelectableRow(
                p.zh,
                onClick = { state.select(Selection.Person(p.key)) },
                selected = state.selection is Selection.Person && (state.selection as Selection.Person).key == p.key,
            )
        }
    }
}

@Composable
internal fun QuizListPane(state: AppState) {
    val quiz = state.quiz
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(state.text("舆图寻址"), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
        Text(
            state.text("隐去地名，凭山川直觉在右侧地图扎针，按距离算分。"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!quiz.isFinished() && quiz.totalQuestions() > 0) {
            Text(
                state.text("第 {0} / {1} 题", quiz.questionNumber(), quiz.totalQuestions()),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(quiz.current()?.prompt ?: "", style = MaterialTheme.typography.titleMedium)
        } else if (quiz.isFinished() && quiz.totalQuestions() > 0) {
            Text(state.text("封官：{0}", state.text(quiz.rank())), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text(state.text("总分 {0} / 100", quiz.score()))
        }
        val inProgress = quiz.totalQuestions() > 0 && !quiz.isFinished()
        Button(
            onClick = { quiz.start() },
            enabled = !inProgress,
        ) {
            Text(
                when {
                    inProgress -> "答题中…"
                    quiz.isFinished() && quiz.totalQuestions() > 0 -> "再来一局"
                    else -> "开始挑战（10 题）"
                },
            )
        }
    }
}

@Composable
internal fun AudioListPane(state: AppState) {
    val tracks = state.repo.guqin()
    val audio = app.yuji.atlas.ui.LocalAudioState.current
    val scope = rememberCoroutineScope()
    LazyColumn {
        items(tracks, key = { it.mp3 }) { t ->
            SelectableRow(
                text = if (audio.current?.mp3 == t.mp3 && audio.isPlaying) "♪ ${t.zh}（正在播放）" else "♪ ${t.zh}",
                onClick = {
                    state.select(Selection.Track(t.mp3))
                    scope.launch { audio.playTrack(t) }
                },
            )
        }
    }
}

@Composable
internal fun SettingsListPane(state: AppState) {
    Column(Modifier.fillMaxWidth()) {
        SelectableRow(
            tr("📦 扩展包管理"),
            onClick = { state.openPackManager() },
            selected = state.packManagerOpen,
        )
        SelectableRow(tr("🔗 打开深链"), onClick = { state.closePackManager(); state.select(Selection.SettingsDeepLink) })
        SelectableRow(tr("📄 数据归属与许可"), onClick = { state.closePackManager(); state.select(Selection.SettingsAbout) })
    }
}

/** 寻址页右栏：盲猜地图（showMarkers=false），点选交 QuizEngine。 */
@Composable
internal fun QuizMapPane(state: AppState) {
    val quiz = state.quiz
    var answer by remember { mutableStateOf<app.yuji.atlas.engine.QuizEngine.Answer?>(null) }
    var lastPin by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var answeredTarget by remember { mutableStateOf<List<Double>?>(null) }
    var answeredReveal by remember { mutableStateOf<String?>(null) }
    fun clearAnswer() {
        answer = null; lastPin = null; answeredTarget = null; answeredReveal = null
    }
    LaunchedEffect(quiz.round) { if (quiz.round > 0) clearAnswer() }
    val loaded = remember { mutableStateOf<app.yuji.atlas.model.Snapshot?>(null) }
    LaunchedEffect(Unit) {
        state.repo.snapshots().firstOrNull()?.let { loaded.value = state.repo.loadSnapshot(it.name).getOrNull() }
    }
    val snapshot = loaded.value
    Box(Modifier.fillMaxSize()) {
        app.yuji.atlas.map.AtlasMapView(
            snapshot = snapshot,
            ghost = null,
            markers = emptyList(),
            onMarkerClick = {},
            onMapClick = if (answer == null) {
                { lon, lat ->
                    lastPin = lon to lat
                    answeredTarget = quiz.current()?.target
                    answeredReveal = quiz.current()?.reveal
                    answer = quiz.answer(listOf(lon, lat))
                }
            } else null,
            showMarkers = false,
            quizPin = lastPin,
            quizTarget = answeredTarget?.takeIf { it.size >= 2 }?.let { it[0] to it[1] },
            modifier = Modifier.fillMaxSize(),
        )
        if (!quiz.isFinished()) {
            app.yuji.atlas.ui.components.PaperIsland(
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 16.dp)
                    .widthIn(max = 640.dp).fillMaxWidth(0.9f),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val era = state.timeline.currentEra()
                        val eraSuffix = era?.era?.takeIf { it.isNotBlank() }
                            ?.let { " · ${state.text(it)} (${state.timeline.year()})" }.orEmpty()
                        Text(
                            state.text("舆图寻址 · 第 {0} / {1} 题", quiz.questionNumber(), quiz.totalQuestions()) + eraSuffix,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            state.text("退出寻址"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.clickable { state.screen = AtlasScreen.Chronicle }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    val prompt = quiz.current()?.prompt.orEmpty()
                    val promptTitle = prompt.lineSequence().firstOrNull().orEmpty()
                    val promptClue = prompt.lineSequence().drop(1).joinToString(" ")
                    Text(
                        state.text("请扎针定址：") + "「$promptTitle」",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (promptClue.isNotBlank()) {
                        Text(
                            promptClue,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        answer?.let {
                            state.text("落针距目标约 {0} km · 本题 +{1} 分 · 点「下一题」继续", it.distanceKm.toInt(), it.points)
                        } ?: state.text("地名已隐藏 · 凭山河线索，在地图上轻点落针"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        answer?.let {
            Card(Modifier.align(Alignment.BottomCenter).padding(16.dp)) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                ) {
                    Text(
                        state.text("距目标 {0} km · 得 {1} 分", it.distanceKm.toInt(), it.points),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    answeredReveal?.let { revealText ->
                        Text(
                            revealText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Button(onClick = { clearAnswer() }) {
                        Text(if (quiz.isFinished()) "看封官" else "下一题 →")
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun SelectableRow(text: String, onClick: () -> Unit, selected: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    )
    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
}
