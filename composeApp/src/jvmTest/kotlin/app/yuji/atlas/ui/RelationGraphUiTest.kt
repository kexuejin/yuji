package app.yuji.atlas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.yuji.atlas.core.pack.PackContent
import app.yuji.atlas.core.pack.PackEvents
import app.yuji.atlas.core.pack.PackKind
import app.yuji.atlas.core.pack.PackPersons
import app.yuji.atlas.core.pack.PackStore
import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.data.NarrativeOverlay
import app.yuji.atlas.engine.GraphFocus
import app.yuji.atlas.ui.components.InteractiveRelationGraphCard
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RelationGraphUiTest {

    private fun loadRealState(): AppState = runBlocking {
        val repo = AtlasRepository(assets = app.yuji.atlas.core.BundledAssetSource())
        assertTrue(repo.load().isSuccess)
        val packs = PackStore(repo.assets).load(AtlasRepository.BASE_SCHEMA_VERSION)
        val content = PackContent(repo.assets)
        val contentPacks = packs.packs.filter { it.kind == PackKind.CONTENT }
        repo.installPackEvents(
            contentPacks.map { PackEvents(it, runCatching { content.events(it) }.getOrDefault(emptyList())) },
        )
        repo.installPackPersons(
            contentPacks.map { PackPersons(it, runCatching { content.persons(it) }.getOrDefault(emptyList())) },
        )
        repo.narrative.installPackOverlays(
            contentPacks.map { pack ->
                NarrativeOverlay(
                    relations = runCatching { content.relations(pack) }.getOrDefault(emptyList()),
                    resources = runCatching { content.resources(pack) }.getOrDefault(emptyList()),
                    worldSync = runCatching { content.worldSync(pack) }.getOrDefault(emptyList()),
                    arcs = runCatching { content.arcs(pack) }.getOrDefault(emptyList()),
                    mergeMode = pack.merge,
                    priority = pack.priority,
                )
            },
        )
        AppState(repo)
    }

    @Test
    fun personFocusSupportsModeSwitchProseAndPivot() = runComposeUiTest {
        val state = loadRealState()
        val openedPersons = mutableListOf<String>()
        val openedEvents = mutableListOf<String>()
        setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp).verticalScroll(rememberScrollState())) {
                    InteractiveRelationGraphCard(
                        state = state,
                        initialFocus = GraphFocus.Person("weiqing"),
                        onPersonOpen = { openedPersons += it },
                        onEventOpen = { openedEvents += it },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        onNodeWithText("人物视角").assertExists()
        onAllNodesWithText("卫青").onFirst().assertExists()
        onAllNodesWithText("霍去病").onFirst().assertExists()
        onAllNodesWithText("舅甥同袍").onFirst().assertExists()

        // 切换「交汇轨」再切回「关系网」
        onNodeWithText("交汇轨").performClick()
        onNodeWithText("关系网").performClick()

        // 切换「全圈史略」并切回「当前批注」
        onNodeWithText("全圈史略").performClick()
        onNodeWithText("当前批注").performClick()

        // 选中霍去病并点击换轴，验证视角切到霍去病
        onAllNodesWithText("霍去病").onFirst().performClick()
        onNodeWithText("换轴：霍去病").performClick()
        onNodeWithText("›").assertExists()
    }

    @Test
    fun placeAndEventFocusRenderWithRealData() = runComposeUiTest {
        val state = loadRealState()
        setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp).verticalScroll(rememberScrollState())) {
                    androidx.compose.foundation.layout.Column {
                        InteractiveRelationGraphCard(
                            state = state,
                            initialFocus = GraphFocus.Place("洛阳"),
                            onPersonOpen = {},
                            onEventOpen = {},
                        )
                        InteractiveRelationGraphCard(
                            state = state,
                            initialFocus = GraphFocus.Event("donghan:208"),
                            onPersonOpen = {},
                            onEventOpen = {},
                        )
                    }
                }
            }
        }

        onNodeWithText("城池视角").assertExists()
        onNodeWithText("事件视角").assertExists()
        onAllNodesWithText("曹操").onFirst().assertExists()
    }
}
