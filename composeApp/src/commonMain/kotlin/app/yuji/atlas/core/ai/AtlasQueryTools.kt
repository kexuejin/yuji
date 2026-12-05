package app.yuji.atlas.core.ai

import app.yuji.atlas.data.AtlasRepository
import app.yuji.atlas.engine.GeoMath
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * 五个只读工具：模型能问的每一件事，都必须落回本地实体。
 *
 * 设计约束（DEVELOPMENT.md R10/R11）：
 * - 参数用 JSON Schema 描述，和 OpenAI/Anthropic 的 tool calling 格式一致，接任意 provider 不改工具；
 * - 返回值必须带 [Citation]，且 id 是仓库里能查到的实体 id（事件 id / 人物 key / 地名 / 快照名）；
 * - 查询失败返回 [ToolResult.failure] 并说明原因，绝不返回"看似成功但空"的结果——
 *   模型会把空数据编成结论，这是引用门禁要挡住的第一类问题。
 */
class AtlasQueryTools(private val repo: AtlasRepository) {

    fun all(): List<AtlasTool> = listOf(eventsByYear(), eventsNear(), person(), place(), snapshotForYear())

    fun eventsByYear(): AtlasTool = object : AtlasTool {
        override val spec = ToolSpec(
            id = "events_by_year",
            description = "查询某一公元年发生的历史事件；返回事件 id、标题、地点与坐标。",
            parameters = schema("year" to num("公元年份，例如 755")),
        )

        override suspend fun run(args: JsonObject): ToolResult {
            val year = args.int("year") ?: return ToolResult.failure("参数 year 缺失或不是整数")
            val events = repo.eventsForYear(year)
            if (events.isEmpty()) return ToolResult.failure("公元 $year 年没有收录事件")
            return ToolResult(
                ok = true,
                data = buildJsonObject {
                    put("year", year)
                    putJsonArray("events") {
                        events.forEach { e ->
                            add(buildJsonObject {
                                put("id", e.id); put("zh", e.zh); put("site", e.site)
                                putJsonArray("coord") { e.coord.forEach { add(JsonPrimitive(it)) } }
                            })
                        }
                    }
                },
                citations = events.map { Citation(CitationKind.EVENT, it.id, it.zh, it.year) },
            )
        }
    }

    fun eventsNear(): AtlasTool = object : AtlasTool {
        override val spec = ToolSpec(
            id = "events_near",
            description = "查询某坐标半径内发生的历史事件；参数为 lat/lon（WGS84）与半径公里数。",
            parameters = schema(
                "lat" to num("纬度"),
                "lon" to num("经度"),
                "radiusKm" to num("半径，公里；缺省 300，上限 5000"),
            ),
        )

        override suspend fun run(args: JsonObject): ToolResult {
            val lat = args.double("lat") ?: return ToolResult.failure("参数 lat 缺失或不是数字")
            val lon = args.double("lon") ?: return ToolResult.failure("参数 lon 缺失或不是数字")
            val radius = args.double("radiusKm") ?: 300.0
            if (radius <= 0 || radius > 5000) return ToolResult.failure("radiusKm 必须在 (0, 5000] 内")
            val center = listOf(lon, lat)
            val hits = repo.eventsInSpan(Int.MIN_VALUE / 2, Int.MAX_VALUE / 2)
                .filter { it.coord.size >= 2 }
                .map { it to GeoMath.haversineKm(center, it.coord) }
                .filter { (_, km) -> km <= radius }
                .sortedBy { (_, km) -> km }
            return ToolResult(
                ok = true,
                data = buildJsonObject {
                    put("count", hits.size)
                    putJsonArray("events") {
                        hits.forEach { (e, km) ->
                            add(buildJsonObject {
                                put("id", e.id); put("zh", e.zh)
                                put("km", (km * 10).toInt() / 10.0)
                            })
                        }
                    }
                },
                citations = hits.map { (e, _) -> Citation(CitationKind.EVENT, e.id, e.zh, e.year) },
            )
        }
    }

    fun person(): AtlasTool = object : AtlasTool {
        override val spec = ToolSpec(
            id = "person",
            description = "按姓名或别名查人物；返回 key、生卒、简介与代表事件 id。",
            parameters = schema("name" to str("人物姓名，例如 李白")),
        )

        override suspend fun run(args: JsonObject): ToolResult {
            val name = args.str("name")?.takeIf { it.isNotBlank() } ?: return ToolResult.failure("参数 name 缺失")
            val p = repo.findPerson(name) ?: return ToolResult.failure("没有找到人物：$name")
            val events = repo.eventsForPerson(p.key)
            return ToolResult(
                ok = true,
                data = buildJsonObject {
                    put("key", p.key); put("zh", p.zh); put("desc", p.descZh)
                    putJsonArray("events") { events.forEach { add(JsonPrimitive(it.id)) } }
                },
                citations = listOf(Citation(CitationKind.PERSON, p.key, p.zh, p.span.firstOrNull())) +
                    events.map { Citation(CitationKind.EVENT, it.id, it.zh, it.year) },
            )
        }
    }

    fun place(): AtlasTool = object : AtlasTool {
        override val spec = ToolSpec(
            id = "place",
            description = "查地名：古名/今名/别名 → 坐标、所属现代城市。",
            parameters = schema("name" to str("地名，例如 长安")),
        )

        override suspend fun run(args: JsonObject): ToolResult {
            val name = args.str("name")?.takeIf { it.isNotBlank() } ?: return ToolResult.failure("参数 name 缺失")
            val g = repo.findPlace(name) ?: return ToolResult.failure("没有找到地名：$name")
            return ToolResult(
                ok = true,
                data = buildJsonObject {
                    put("name", g.name); put("modern", g.modern)
                    putJsonArray("coord") { g.coord.forEach { add(JsonPrimitive(it)) } }
                },
                citations = listOf(Citation(CitationKind.PLACE, g.name, g.name)),
            )
        }
    }

    fun snapshotForYear(): AtlasTool = object : AtlasTool {
        override val spec = ToolSpec(
            id = "snapshot_for_year",
            description = "查某年对应的疆域图快照（可用年份范围与快照名）。",
            parameters = schema("year" to num("公元年份")),
        )

        override suspend fun run(args: JsonObject): ToolResult {
            val year = args.int("year") ?: return ToolResult.failure("参数 year 缺失或不是整数")
            // 必须"真正覆盖"该年：snapshotForYear 会回退到更早的一片（地图上合理，回答问题时是错的）
            val s = repo.snapshotCovering(year) ?: return ToolResult.failure("载籍里没有覆盖 $year 年的疆域图")
            return ToolResult(
                ok = true,
                data = buildJsonObject {
                    put("name", s.name); put("caption", s.caption)
                    put("from", s.fromYear ?: 0); put("to", s.toYear ?: 0)
                },
                citations = listOf(Citation(CitationKind.SNAPSHOT, s.name, s.caption, year)),
            )
        }
    }

    private fun schema(vararg props: Pair<String, JsonObject>): JsonObject = buildJsonObject {
        put("type", "object")
        put("required", JsonArray(props.map { JsonPrimitive(it.first) }))
        putJsonObject("properties") { props.forEach { (name, spec) -> put(name, spec) } }
    }

    private fun num(description: String): JsonObject = buildJsonObject {
        put("type", "number"); put("description", description)
    }

    private fun str(description: String): JsonObject = buildJsonObject {
        put("type", "string"); put("description", description)
    }
}

private fun JsonObject.int(key: String): Int? =
    this[key]?.let { runCatching { it.toString().toInt() }.getOrNull() }

private fun JsonObject.double(key: String): Double? =
    this[key]?.let { runCatching { it.toString().toDouble() }.getOrNull() }

private fun JsonObject.str(key: String): String? =
    this[key]?.let { runCatching { it.toString().trim('"') }.getOrNull() }
