package app.yuji.atlas.core.pack

import app.yuji.atlas.model.LandmarkEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PackOverlayTest {
    private fun event(id: String, year: Int, dynasty: String = "tang") =
        LandmarkEvent(id = id, year = year, dynastyKey = dynasty, zh = id)

    private fun manifest(
        id: String = "tang-detail",
        dynasties: List<String> = listOf("唐"),
        from: Int? = 618,
        to: Int? = 907,
        merge: MergeMode = MergeMode.OVERLAY,
    ) = PackManifest(
        id = id,
        version = 1,
        kind = PackKind.CONTENT,
        scope = PackScope(dynasties = dynasties, from = from, to = to, dimensions = listOf(Dimension.EVENTS)),
        license = "GPL-3.0",
        merge = merge,
    )

    @Test
    fun snapshot_name_maps_to_dynasty_key() {
        assertEquals("tang", DynastyKeys.of("s_tang_a0"))
        assertEquals("beisong", DynastyKeys.of("s_beisong_d"))
        assertEquals("", DynastyKeys.of("unknown"))
    }

    @Test
    fun chinese_dynasty_label_matches_key() {
        assertTrue(DynastyKeys.matches("唐", "tang"))
        assertTrue(DynastyKeys.matches("tang", "tang"))
        assertFalse(DynastyKeys.matches("明", "tang"))
    }

    @Test
    fun year_range_and_dynasty_both_required() {
        val pack = PackEvents(manifest(), listOf(event("own:1", 755)))
        assertTrue(PackOverlay.appliesTo(manifest(), 755, "tang"))
        assertFalse(PackOverlay.appliesTo(manifest(), 755, "ming"))   // 朝代不符
        assertFalse(PackOverlay.appliesTo(manifest(), 1000, "tang"))  // 年份不符
        assertTrue(PackOverlay.apply(emptyList(), 755, "tang", listOf(pack)).any { it.id == "own:1" })
        assertTrue(PackOverlay.apply(emptyList(), 755, "ming", listOf(pack)).isEmpty())
    }

    @Test
    fun overlay_does_not_duplicate_or_override_same_year() {
        val base = listOf(event("up:1", 755))
        val pack = PackEvents(
            manifest(),
            listOf(event("up:1", 755), event("own:1", 755)),
        )
        val merged = PackOverlay.apply(base, 755, "tang", listOf(pack))
        assertEquals(listOf("up:1", "own:1"), merged.map { it.id })
    }

    @Test
    fun override_pack_replaces_same_id() {
        val base = listOf(event("up:1", 755))
        val pack = PackEvents(manifest(merge = MergeMode.OVERRIDE), listOf(event("up:1", 755)))
        val merged = PackOverlay.apply(base, 755, "tang", listOf(pack))
        assertEquals(listOf("up:1"), merged.map { it.id })
    }

    @Test
    fun non_content_kind_is_ignored() {
        val geometry = manifest().copy(kind = PackKind.GEOMETRY, merge = MergeMode.REPLACE)
        assertFalse(PackOverlay.appliesTo(geometry, 755, "tang"))
    }
}
