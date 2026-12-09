package app.yuji.atlas.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.decodeToImageBitmap
import app.yuji.atlas.data.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 地形晕渲瓦片的运行时仓库：读索引、按计划解码、LRU 缓存、对外发布「整组就绪」的一帧。
 *
 * 为什么要有 [frame] 这个整体而不是逐片状态：
 * 静态底图是一张 1080×2400+边距 的离屏位图（约 17MB），它的缓存键只能在整个画面内容
 * 稳定时不变。若逐片到达就重画，捏合过程中缓存键每几十毫秒变一次，主线程光上传位图就
 * 吃满——真机实测「每过一档重建 20MB 位图」时 Graphics 峰值 200MB+。所以这里只有
 * 「一整套计划全部解码完成」才发布 frame，绘制与缓存键都只看 frame。
 *
 * 线程约定：本类的方法只在 Compose 的协程（LaunchedEffect）里调用；[bitmaps] 通过
 * 不可变快照发布（每次 load 新建 Map），绘制线程只读快照，不共享可变集合。
 */
class ReliefTileStore(
    /** 读 bundle 字节（默认走 composeResources，见 [Res.readBytes]）。 */
    private val readBytes: suspend (String) -> ByteArray?,
    /** 位图缓存上限。每片 512×512 RGBA ≈ 1MB，默认 24 片 ≈ 24MB。 */
    private val cacheLimit: Int = 24,
) {
    /** 已解析的瓦片索引；null = 还没有索引（老数据包 / 读取失败），此时不铺瓦片。 */
    var index: ReliefTiles? by mutableStateOf(null)
        private set

    /** 一整套已解码完毕、可以直接整组绘制的瓦片；null = 上一帧还没有可用的一整套。 */
    var frame: ReliefFrame? by mutableStateOf(null)
        private set

    private val cache = LruCache<String, ImageBitmap>(cacheLimit)

    companion object {
        const val INDEX_PATH = "files/atlas/terrain/index.json"
    }

    /** 读并解析索引（幂等；失败留 null，不抛）。 */
    suspend fun ensureIndex(): ReliefTiles? {
        index?.let { return it }
        val bytes = readBytes(INDEX_PATH) ?: return null
        val parsed = runCatching {
            withContext(Dispatchers.Default) { ReliefTiles.parse(bytes.decodeToString()) }
        }.getOrNull() ?: return null
        index = parsed
        return parsed
    }

    /** 当前视口该铺哪一套瓦片；null = 这一帧继续用底图。 */
    fun plan(viewport: Viewport, marginPx: Float): ReliefPlan? =
        index?.plan(viewport, marginPx)

    /**
     * 解码 [plan] 里还缺的片；全部就绪后发布 [frame]。
     *
     * 缺片（文件不在包里 / 解码失败）不会阻塞其它片——它们只是不参与这一帧，
     * 下一帧视口变化时会再试一次（[LruCache] 只缓存成功的片）。
     */
    suspend fun load(plan: ReliefPlan) {
        var decoded = false
        for (tile in plan.tiles) {
            if (cache.containsKey(tile.key)) continue
            val bytes = readBytes(tile.assetPath) ?: continue
            val bitmap = runCatching {
                withContext(Dispatchers.Default) { bytes.decodeToImageBitmap() }
            }.getOrNull() ?: continue
            cache[tile.key] = bitmap
            decoded = true
        }
        if (!decoded && frame?.key == plan.key) return
        val tiles = plan.tiles.mapNotNull { tile -> cache[tile.key]?.let { ReliefTileImage(tile, it) } }
        // 一片都没解出来（例如整个数据包没有 terrain/）就不要发布空帧，免得缓存键无谓抖动。
        if (tiles.isEmpty()) return
        if (tiles.size == plan.tiles.size) {
            frame = ReliefFrame(plan.key, tiles)
        }
    }
}

/** 一套与 [ReliefPlan.key] 对应的、已全部解码的瓦片（绘制时整组按同一透明度合成）。 */
class ReliefFrame(val key: String, val tiles: List<ReliefTileImage>)

/** 一片瓦片 + 它的位图。 */
class ReliefTileImage(val tile: ReliefTile, val image: ImageBitmap)
