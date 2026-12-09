package app.yuji.atlas.core.ai

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ToolRegistryTest {

    private class FakeTool(
        override val spec: ToolSpec,
        private val result: ToolResult,
    ) : AtlasTool {
        var lastArgs: JsonObject? = null
        override suspend fun run(args: JsonObject): ToolResult {
            lastArgs = args
            return result
        }
    }

    private fun spec(id: String = "by_year") = ToolSpec(
        id = id,
        description = "查询某年发生的大事",
        parameters = buildJsonObject { put("year", "integer") },
    )

    private fun citation() = Citation(CitationKind.EVENT, "tang:-755", "安史之乱", 755)

    @Test
    fun `重复工具 id 直接失败`() {
        assertFailsWith<IllegalArgumentException> {
            ToolRegistry(listOf(FakeTool(spec(), ToolResult(ok = true)), FakeTool(spec(), ToolResult(ok = true))))
        }
    }

    @Test
    fun `空描述直接失败`() {
        assertFailsWith<IllegalArgumentException> {
            ToolRegistry(listOf(FakeTool(spec().copy(description = " "), ToolResult(ok = true))))
        }
    }

    @Test
    fun `未知工具返回失败而不是抛异常`() = runBlocking {
        val registry = ToolRegistry(listOf(FakeTool(spec(), ToolResult(ok = true))))
        val result = registry.execute("nope", JsonObject(emptyMap()))
        assertFalse(result.ok)
        assertTrue(result.error!!.contains("nope"))
    }

    @Test
    fun `执行透传参数与引用`() = runBlocking {
        val filled = ToolResult(ok = true, citations = listOf(citation()))
        val tool = FakeTool(spec(), filled)
        val registry = ToolRegistry(listOf(tool))

        val args = buildJsonObject { put("year", 755) }
        val result = registry.execute("by_year", args)

        assertTrue(result.ok)
        assertEquals(listOf(citation()), result.citations)
        assertEquals("755", (tool.lastArgs!!["year"] as kotlinx.serialization.json.JsonPrimitive).content)
    }

    @Test
    fun `specs 按注册顺序暴露`() {
        val registry = ToolRegistry(listOf(FakeTool(spec("a"), ToolResult(ok = true)), FakeTool(spec("b"), ToolResult(ok = true))))
        assertEquals(listOf("a", "b"), registry.specs().map { it.id })
    }
}
