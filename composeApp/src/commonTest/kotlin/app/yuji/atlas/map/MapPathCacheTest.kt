package app.yuji.atlas.map

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class MapPathCacheTest {
    private fun key(year: Int) = MapVectorCacheKey(
        snapshotName = "y_$year",
        snapshotFeatureSig = "0:0:false",
        ghostName = null,
        highlightedPolityKey = null,
        year = year,
        hydroSize = 0,
        corridorsSize = 0,
        w = 800f,
        h = 600f,
        bbox = listOf(58.0, 2.0, 152.0, 62.0),
        zoomBucket = 1f,
    )

    private fun emptyGeometry() = MapVectorGeometry(
        territoryGroups = emptyList(),
        highlightedPolityPaths = emptyList<androidx.compose.ui.graphics.Path>() to null,
        ghostPaths = emptyList<androidx.compose.ui.graphics.Path>() to null,
        lakePathsByAlpha = emptyList(),
        riverPathsByWidth = emptyList(),
        corridorPaths = emptyList<androidx.compose.ui.graphics.Path>() to null,
        regionPaths = emptyList<androidx.compose.ui.graphics.Path>() to null,
        polityClipPath = null,
    )

    @Test
    fun lruEvictsLeastRecentlyUsedEntry() {
        val cache = MapVectorGeometryCache(maxEntries = 2)
        val g1 = emptyGeometry()
        val g2 = emptyGeometry()
        val g3 = emptyGeometry()

        cache.put(key(744), g1)
        cache.put(key(755), g2)
        // 访问 744 使其成为最近使用，淘汰目标变为 755
        assertSame(g1, cache.get(key(744)))

        cache.put(key(763), g3)
        assertSame(g1, cache.get(key(744)))
        assertNull(cache.get(key(755)))
        assertSame(g3, cache.get(key(763)))
    }

    @Test
    fun buildMapVectorGeometryHandlesNullSnapshotCleanly() {
        val geom = buildMapVectorGeometry(
            snapshot = null,
            ghost = null,
            highlightedPolity = null,
            hydro = emptyList(),
            corridors = emptyList(),
            year = 744,
            w = 800f,
            h = 600f,
            bbox = listOf(58.0, 2.0, 152.0, 62.0),
            zoomBucket = 1f,
        )
        assertEquals(0, geom.territoryGroups.size)
        assertNull(geom.polityClipPath)
    }
}
