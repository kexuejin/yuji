package app.yuji.atlas

import app.yuji.atlas.data.AtlasRepository
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * review P1 回归门禁：
 *  - load() 半装载锁死：lore 先赋值、index 失败后 isLoaded=true 且重试被早退封死 →
 *    必须失败可重试、成功才置位。
 *  - snapshotCache 无上限：214 片约 56MB 常驻会 OOM → 必须有界 LRU（上限 4）。
 *
 * 用可注入的 readBytes seam 精确控制"哪一步失败"，不依赖真实资源文件。
 */
class AtlasRepositoryStateTest {
    // 最小合法 Lore（JSON）：只需要能被 decode 成 Lore；index 用最小 Snapshot 列表。
    private val loreJson = """{"PERSON_PROFILES":[{"key":"p","zh":"测试"}]}"""
    private val indexJson = """[{"name":"a","from":-403,"to":-221},{"name":"b","from":-221,"to":220}]"""

    private fun gz(s: String): ByteArray {
        // KFlate.decompress 需要 gzip 流；用 JDK GZIPOutputStream 生成
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(out).use { it.write(s.toByteArray(Charsets.UTF_8)) }
        return out.toByteArray()
    }

    @Test
    fun `load failure on index is retryable - no half-loaded lock`() = runBlocking {
        var failIndex = true
        val repo = AtlasRepository(readBytes = { path ->
            when {
                path.endsWith("lore.json.gz") -> gz(loreJson)
                path.endsWith("index.json.gz") && failIndex -> throw IllegalStateException("simulated index IO failure")
                path.endsWith("index.json.gz") -> gz(indexJson)
                else -> throw IllegalArgumentException("unexpected path: $path")
            }
        })

        // 第一次：index 读失败 → 必须整批回滚为未装载
        val first = repo.load()
        assertFalse(first.isSuccess, "第一次 load 应失败")
        assertFalse(repo.isLoaded, "index 失败后 isLoaded 必须为 false（不能被 lore 半装载骗过）")
        assertEquals(0, repo.snapshots().size)

        // 第二次：修好后重试必须能成功（旧实现被 lore!=null 早退封死，这里正是回归点）
        failIndex = false
        val second = repo.load()
        assertTrue(second.isSuccess, "修复后重试 load 应成功")
        assertTrue(repo.isLoaded)
        assertEquals(2, repo.snapshots().size)
    }

    @Test
    fun `snapshot cache is bounded LRU`() = runBlocking {
        // 注入 20 个快照，每个带 1 个 feature → cache 若无限会留 20 片
        val snaps = (0 until 20).joinToString(",") { i ->
            """{"name":"s$i","from":$i,"to":${i + 1},"features":[]}"""
        }
        val bundle = """{"lore":{},"snapshots":[$snaps]}"""
        // 被 LRU 淘汰后 loadSnapshot 会走 readBytes 重读，注入空几何 gzip 避免依赖真实资源
        val repo = AtlasRepository(readBytes = { gz("[]") })
        assertTrue(repo.loadFromJsonText(bundle).isSuccess)

        // 逐个 loadSnapshot 触发 LRU 淘汰
        for (i in 0 until 20) {
            val r = repo.loadSnapshot("s$i")
            assertTrue(r.isSuccess, "loadSnapshot s$i 应成功")
        }
        // 只保留最近 MAX_CACHED_SNAPSHOTS 片：早期片被 evict 后重读仍成功即可，
        // 这里通过 evictSnapshot 返回 false 间接证明早期片已不在缓存中。
        assertFalse(repo.evictSnapshot("s0"), "s0 应已被 LRU 淘汰（缓存上限 ${AtlasRepository.MAX_CACHED_SNAPSHOTS}）")
        assertTrue(repo.evictSnapshot("s19"), "最近的 s19 应在缓存中")
        assertTrue(AtlasRepository.MAX_CACHED_SNAPSHOTS <= 4, "缓存上限必须 <=4 以防 OOM")
    }

    @Test
    fun `loadLayer preserves null year fields - no coerce to zero`() = runBlocking {
        // 一个河流 feature：appear/vanish 缺省（JSON 里根本没有这两个键），from/to/year 也没有。
        // 用 Int? 接收后应保持 null；若误用 Int + coerceInputValues 会变成 0（公元前1年）。
        val feats = """[{"type":"Feature","properties":{"name":"古河道","rank":3},"geometry":{"type":"LineString","coordinates":[[100.0,30.0],[101.0,31.0]]}}]"""
        val repo = AtlasRepository(readBytes = { gz(feats) })
        val result = repo.loadLayer("rivers")
        assertTrue(result.isSuccess, "loadLayer 应成功")
        val list = result.getOrThrow()
        assertEquals(1, list.size)
        val p = list[0].properties
        assertEquals(null, p.appear, "appear 缺省必须是 null（永存），不能被 coerce 成 0")
        assertEquals(null, p.vanish, "vanish 缺省必须是 null（永存），不能被 coerce 成 0")
        assertEquals("古河道", p.name)
    }

    @Test
    fun `loadLayer keeps explicit year values`() = runBlocking {
        val feats = """[{"type":"Feature","properties":{"name":"长城","from":-300,"to":-215,"appear":null,"vanish":null},"geometry":{"type":"LineString","coordinates":[[110.0,40.0]]}}]"""
        val repo = AtlasRepository(readBytes = { gz(feats) })
        val p = repo.loadLayer("corridors").getOrThrow()[0].properties
        assertEquals(-300, p.fromYear)
        assertEquals(-215, p.toYear)
        assertEquals(null, p.appear, "显式 null 也要保 null")
    }

    @Test
    fun `installPackBundle swaps overlay state atomically under concurrent reads`() = runBlocking {
        val repo = AtlasRepository(readBytes = { gz("[]") })
        val bundle = """{"lore":{"PERSON_PROFILES":[{"key":"base_p","zh":"基础人物"}]},"snapshots":[]}"""
        assertTrue(repo.loadFromJsonText(bundle).isSuccess)

        val readerErrors = java.util.concurrent.atomic.AtomicInteger(0)
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val reader = Thread {
            while (!stop.get()) {
                try {
                    repo.allEvents()
                    repo.findPerson("p0")
                    repo.persons().size
                } catch (_: Throwable) {
                    readerErrors.incrementAndGet()
                }
            }
        }
        reader.start()
        try {
            repeat(30) { round ->
                val evManifest = app.yuji.atlas.core.pack.PackManifest(
                    id = "pack-ev-$round",
                    version = 1,
                    kind = app.yuji.atlas.core.pack.PackKind.CONTENT,
                    scope = app.yuji.atlas.core.pack.PackScope(
                        dynasties = listOf("tang"),
                        dimensions = listOf(app.yuji.atlas.core.pack.Dimension.EVENTS),
                    ),
                    license = "GPL-3.0",
                )
                val personManifest = evManifest.copy(
                    id = "pack-p-$round",
                    scope = app.yuji.atlas.core.pack.PackScope(
                        dynasties = listOf("tang"),
                        dimensions = listOf(app.yuji.atlas.core.pack.Dimension.PERSONS),
                    ),
                )
                val events = listOf(
                    app.yuji.atlas.core.pack.PackEvents(
                        evManifest,
                        listOf(
                            app.yuji.atlas.model.LandmarkEvent(
                                id = "ev_$round",
                                dynastyKey = "tang",
                                year = 700 + round,
                                zh = "事件$round",
                            ),
                        ),
                    ),
                )
                val persons = listOf(
                    app.yuji.atlas.core.pack.PackPersons(
                        personManifest,
                        listOf(
                            app.yuji.atlas.model.PersonProfile(
                                key = "p$round",
                                zh = "人物$round",
                            ),
                        ),
                    ),
                )
                repo.installPackBundle(
                    app.yuji.atlas.data.PackInstallPayload(events = events, persons = persons),
                )
            }
        } finally {
            stop.set(true)
            reader.join(2000)
        }
        assertEquals(0, readerErrors.get(), "并发读写叠加状态不能抛异常")
        assertEquals("事件29", repo.allEvents().single().zh)
        assertEquals("人物29", repo.findPerson("p29")?.zh)
    }
}
