package app.yuji.atlas.core.ai

import app.yuji.atlas.core.pack.Dimension
import app.yuji.atlas.data.NarrativeStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * M8/M9 立体内容工具包插件（实现 [AtlasToolPackage]）：
 * 提供 `person_relations` 与 `world_sync` 两个只读工具，让 AI 导游能直接引用本地关系网与同期世界史。
 */
class NarrativeToolPackage(
    private val narrative: NarrativeStore = NarrativeStore(),
) : AtlasToolPackage {
    override val id: String = "narrative-pack"
    override val requiredDimensions: Set<Dimension> = setOf(Dimension.RELATIONS, Dimension.WORLD_SYNC)

    override fun tools(): List<AtlasTool> = listOf(personRelations(), worldSync())

    fun personRelations(): AtlasTool = object : AtlasTool {
        override val spec = ToolSpec(
            id = "person_relations",
            description = "查询某历史人物的 1–2 跳关系网（君臣/亲属/师友/同盟/对手）及简要说明。",
            parameters = buildJsonObject {
                put("type", "object")
                put("required", JsonArray(listOf(JsonPrimitive("name"))))
                putJsonObject("properties") {
                    putJsonObject("name") {
                        put("type", "string")
                        put("description", "人物姓名或 key，例如 卫青 / weiqing / 李白")
                    }
                }
            },
        )

        override suspend fun run(args: JsonObject): ToolResult {
            val name = args["name"]?.toString()?.trim('"')?.trim().orEmpty()
            if (name.isEmpty()) return ToolResult.failure("参数 name 缺失")
            val edges = narrative.relationsForPerson(name, name)
            if (edges.isEmpty()) return ToolResult.failure("关系网暂未收录：$name")
            return ToolResult(
                ok = true,
                data = buildJsonObject {
                    put("query", name)
                    putJsonArray("relations") {
                        edges.forEach { e ->
                            add(buildJsonObject {
                                put("from", e.fromZh)
                                put("to", e.toZh)
                                put("label", e.labelZh)
                                put("note", e.noteZh)
                            })
                        }
                    }
                },
                citations = edges.flatMap { e ->
                    listOf(
                        Citation(CitationKind.PERSON, e.fromKey, e.fromZh),
                        Citation(CitationKind.PERSON, e.toKey, e.toZh),
                    )
                }.distinctBy { it.id },
            )
        }
    }

    fun worldSync(): AtlasTool = object : AtlasTool {
        override val spec = ToolSpec(
            id = "world_sync",
            description = "查询某公元年前后的同期世界史大事与中西发展反差。",
            parameters = buildJsonObject {
                put("type", "object")
                put("required", JsonArray(listOf(JsonPrimitive("year"))))
                putJsonObject("properties") {
                    putJsonObject("year") {
                        put("type", "number")
                        put("description", "公元年份（负数为公元前，例如 -119 / 744 / 1776）")
                    }
                }
            },
        )

        override suspend fun run(args: JsonObject): ToolResult {
            val year = args["year"]?.toString()?.toIntOrNull()
                ?: return ToolResult.failure("参数 year 缺失或不是整数")
            val hits = narrative.worldSyncForYear(year, maxCount = 3)
            if (hits.isEmpty()) return ToolResult.failure("公元 $year 年前后 ±50 年暂无同期世界史节点")
            return ToolResult(
                ok = true,
                data = buildJsonObject {
                    put("year", year)
                    putJsonArray("worldEvents") {
                        hits.forEach { e ->
                            add(buildJsonObject {
                                put("id", e.id)
                                put("fromYear", e.fromYear)
                                e.endYear?.let { put("endYear", it) }
                                put("title", e.titleZh)
                                put("summary", e.summaryZh)
                                put("contrast", e.contrastZh)
                            })
                        }
                    }
                },
                citations = hits.map { Citation(CitationKind.EVENT, it.id, it.titleZh, it.fromYear) },
            )
        }
    }
}
