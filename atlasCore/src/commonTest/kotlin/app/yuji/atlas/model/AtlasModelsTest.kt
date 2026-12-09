package app.yuji.atlas.model

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AtlasModelsTest {

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    @Test
    fun decodesSnapshotWithGeojsonGeometry() {
        val raw = """
            {"name":"北宋","from":960,"to":1127,"bbox":[73,18,135,54],
             "features":[{"type":"Feature","properties":{"layer":"region","title":"北宋","tint":"#7a4988"},
              "geometry":{"type":"Polygon","coordinates":[[[100.0,30.0],[101.0,30.0],[101.0,31.0],[100.0,30.0]]]}}]}
        """.trimIndent()
        val snap = json.decodeFromString<Snapshot>(raw)
        assertEquals("北宋", snap.name)
        assertEquals(960, snap.fromYear)
        assertEquals(1127, snap.toYear)
        assertEquals(1, snap.features.size)
        assertEquals("region", snap.features[0].properties.layer)
        assertEquals("#7a4988", snap.features[0].properties.tint)
        assertEquals("Polygon", snap.features[0].geometry?.type)
    }

    @Test
    fun missingYearFieldsStayNullNotZero() {
        // 回归：appear/vanish 用 Int 会被 coerceInputValues 变成 0（公元前 1 年），区间就空了
        val raw = """{"name":"唐","features":[{"properties":{"layer":"pass"}}]}"""
        val snap = json.decodeFromString<Snapshot>(raw)
        assertNull(snap.features[0].properties.appear)
        assertNull(snap.features[0].properties.vanish)
    }

    @Test
    fun decodesBundleRootWithMixedEraSpanArrays() {
        val raw = """
            {"license":"GPL-3.0","generated":"2026-12-05","vendorCommit":"7debb31",
             "lore":{"CHINESE_ERA_SPANS":[[-2070,"夏",1,"禹","Yu"]],
                     "LICENSE_NOTE":"源自 DeanChensj/jiangshan-map"}}
        """.trimIndent()
        val bundle = json.decodeFromString<AtlasBundle>(raw)
        assertEquals("7debb31", bundle.vendorCommit)
        assertEquals(1, bundle.lore.eraSpans.size)
        assertEquals("夏", bundle.lore.eraSpans[0][1].toString().trim('"'))
        assertTrue(bundle.lore.licenseNote.isNotEmpty())
    }
}
