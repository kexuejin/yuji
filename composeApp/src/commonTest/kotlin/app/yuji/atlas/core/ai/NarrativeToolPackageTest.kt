package app.yuji.atlas.core.ai

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NarrativeToolPackageTest {

    @Test
    fun person_relations_and_world_sync_tools_return_citations() = runTest {
        val pkg = NarrativeToolPackage()
        val reg = ToolRegistry(pkg.tools())

        val rel = reg.execute("person_relations", buildJsonObject { put("name", "卫青") })
        assertTrue(rel.ok)
        assertTrue(rel.citations.any { it.id == "huoqubing" })

        val ws = reg.execute("world_sync", buildJsonObject { put("year", 1776) })
        assertTrue(ws.ok)
        assertTrue(ws.citations.any { it.id == "ws_1776" })

        val miss = reg.execute("world_sync", buildJsonObject { put("year", -600) })
        assertFalse(miss.ok)
    }
}
