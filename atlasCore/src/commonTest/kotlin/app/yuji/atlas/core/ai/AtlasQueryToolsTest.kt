package app.yuji.atlas.core.ai

import app.yuji.atlas.data.AtlasRepository
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AtlasQueryToolsTest {
    private fun repo(): AtlasRepository {
        val r = AtlasRepository(Json { ignoreUnknownKeys = true; coerceInputValues = true })
        val ok = r.loadFromJsonText(
            """
            {"lore":{
              "PLACE_LANDMARK_EVENTS":[
                {"id":"e1","year":755,"coord":[108.94,34.26],"site":"长安","zh":"安史之乱","dynastyKey":"tang"},
                {"id":"e2","year":755,"coord":[121.47,31.23],"site":"扬州","zh":"永王东巡","dynastyKey":"tang"},
                {"id":"e3","year":200,"coord":[108.94,34.26],"site":"长安","zh":"旧事","dynastyKey":"han"}
              ],
              "PERSON_PROFILES":[{"key":"libai","zh":"李白","span":[701,762],"descZh":"诗人"}],
              "PLACE_GAZETTEER":[{"name":"长安","modern":"西安","coord":[108.94,34.26]}]
            },"snapshots":[{"name":"s_tang_a0","caption":"唐","from":740,"to":760}]}
            """.trimIndent(),
        )
        check(ok.isSuccess) { ok.exceptionOrNull()?.message ?: "" }
        return r
    }

    @Test
    fun every_tool_declares_required_schema_fields() = runTest {
        val tools = AtlasQueryTools(repo()).all()
        assertEquals(5, tools.size)
        for (tool in tools) {
            assertTrue(tool.spec.description.isNotBlank(), tool.spec.id)
            val params = tool.spec.parameters
            assertEquals("object", params["type"]?.toString()?.trim('"'))
            assertTrue(params["required"].toString().contains("\"") || params["required"].toString() == "[]")
            assertTrue(params.toString().contains("properties"))
        }
    }

    @Test
    fun events_by_year_returns_citations() = runTest {
        val result = AtlasQueryTools(repo()).eventsByYear().run(buildJsonObject { put("year", 755) })
        assertTrue(result.ok)
        assertEquals(2, result.citations.size)
        assertTrue(result.citations.all { it.kind == CitationKind.EVENT })
        assertEquals(setOf("e1", "e2"), result.citations.map { it.id }.toSet())
    }

    @Test
    fun events_by_year_reports_empty_year_instead_of_empty_success() = runTest {
        val result = AtlasQueryTools(repo()).eventsByYear().run(buildJsonObject { put("year", 1999) })
        assertFalse(result.ok)
        assertTrue(result.error?.contains("1999") == true)
    }

    @Test
    fun events_near_filters_by_radius() = runTest {
        val tools = AtlasQueryTools(repo())
        val near = tools.eventsNear().run(buildJsonObject { put("lat", 34.26); put("lon", 108.94); put("radiusKm", 100) })
        assertTrue(near.ok)
        assertEquals(setOf("e1", "e3"), near.citations.map { it.id }.toSet())

        // 同一半径内换一个远处中心（太平洋），应一个都不命中
        val far = tools.eventsNear().run(buildJsonObject { put("lat", 0.0); put("lon", -160.0); put("radiusKm", 500) })
        assertEquals(emptyList(), far.citations)
    }

    @Test
    fun person_and_place_resolve_or_fail_loudly() = runTest {
        val tools = AtlasQueryTools(repo())
        val p = tools.person().run(buildJsonObject { put("name", "李白") })
        assertTrue(p.ok)
        assertEquals("libai", p.citations.first { it.kind == CitationKind.PERSON }.id)

        val missing = tools.person().run(buildJsonObject { put("name", "不存在") })
        assertFalse(missing.ok)

        val place = tools.place().run(buildJsonObject { put("name", "长安") })
        assertTrue(place.ok)
        assertEquals("长安", place.citations.single().id)
    }

    @Test
    fun snapshot_for_year_covers_range_and_rejects_gaps() = runTest {
        val tools = AtlasQueryTools(repo())
        val hit = tools.snapshotForYear().run(buildJsonObject { put("year", 755) })
        assertTrue(hit.ok)
        assertEquals("s_tang_a0", hit.citations.single().id)

        val miss = tools.snapshotForYear().run(buildJsonObject { put("year", 1600) })
        assertFalse(miss.ok)
    }

    @Test
    fun grounded_answer_requires_citations_and_dedupes() {
        val citation = Citation(CitationKind.EVENT, "e1", "安史之乱", 755)
        assertTrue(AnswerBuilder.grounded("755 年发生安史之乱", listOf(citation, citation)).isSuccess)
        assertTrue(AnswerBuilder.grounded("755 年发生安史之乱", emptyList()).isFailure)
        assertTrue(AnswerBuilder.grounded("  ", listOf(citation)).isFailure)
    }

    @Test
    fun no_llm_reports_not_configured() = runTest {
        val turn = NoLlm.complete(LlmRequest(system = "s", user = "u", tools = emptyList()))
        assertEquals("none", NoLlm.id)
        assertTrue(turn.error?.contains("未配置") == true)
    }
}
