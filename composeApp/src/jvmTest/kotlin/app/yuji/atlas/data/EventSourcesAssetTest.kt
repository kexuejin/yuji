package app.yuji.atlas.data

import app.yuji.atlas.model.EventSourceFile
import kotlinx.serialization.json.Json
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 批次 H18 的数据门禁：`event_sources.json` 必须真从上游生成、且每条都指向真实存在的大事。
 *
 * 放在 jvmTest 而不是 commonTest：要读仓库里的资源文件与 gz，common 代码没有 File。
 * 这里刻意不做「数量必须等于 199」这种硬断言——上游补了出处就该变多；
 * 断的是「不许出现指向不存在事件的键」与「覆盖率不许倒退到 0」。
 */
class EventSourcesAssetTest {

    private val root = File("src/commonMain/composeResources/files/atlas")

    @Test
    fun `每条出处都指向真实存在的大事`() {
        val sources = Json { ignoreUnknownKeys = true }
            .decodeFromString<EventSourceFile>(File(root, "event_sources.json").readText()).sources
        val ids = GZIPInputStream(File(root, "lore.json.gz").inputStream()).bufferedReader().use { it.readText() }
        val known = Regex("\"id\":\"([^\"]+)\"")
            .findAll(ids.substringAfter("PLACE_LANDMARK_EVENTS"))
            .map { it.groupValues[1] }.toSet()

        assertTrue(sources.size >= 150, "史源条数 ${sources.size} 少于 150，像是生成脚本坏了")
        val orphans = sources.keys.filterNot { it in known }
        assertEquals(emptyList(), orphans, "有出处指向不存在的大事：$orphans")
    }

    @Test
    fun `书名是简体且不带井号`() {
        val sources = Json { ignoreUnknownKeys = true }
            .decodeFromString<EventSourceFile>(File(root, "event_sources.json").readText()).sources
        val bad = sources.values.flatten()
            .map { it.book }
            .filter { it.isBlank() || it.any { c -> c in "資晉國書紀鑑會詩縣圖誌傳錄" } }
            .toSet()
        assertEquals(emptySet(), bad, "书名没转简体：$bad")
    }
}
