package app.yuji.atlas.core.pack

import app.yuji.atlas.core.InMemoryAssetSource
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TranslationPackTest {
    private fun manifest(kind: PackKind = PackKind.TRANSLATION, dims: List<Dimension> = listOf(Dimension.TEXT)) =
        PackManifest(
            id = "en-base",
            version = 1,
            kind = kind,
            scope = PackScope(dimensions = dims),
            license = "GPL-3.0",
        )

    private fun reader(json: String?, path: String = "files/atlas/packs/en-base/translations.json"): TranslationPackReader {
        val files = if (json == null) emptyMap() else mapOf(path to json.encodeToByteArray())
        return TranslationPackReader(InMemoryAssetSource("test", files))
    }

    @Test
    fun reads_valid_pack() = runTest {
        val load = reader("""{"schemaVersion":1,"locale":"en","entries":{"设置":"Settings"}}""").load(manifest())
        assertTrue(load is TranslationLoad.Ok)
        assertEquals("Settings", (load as TranslationLoad.Ok).entries["设置"])
    }

    @Test
    fun rejects_missing_file() = runTest {
        val load = reader(null).load(manifest())
        assertTrue(load is TranslationLoad.Rejected)
    }

    @Test
    fun rejects_wrong_kind() = runTest {
        val load = reader("""{"locale":"en","entries":{"a":"b"}}""").load(manifest(kind = PackKind.CONTENT))
        assertTrue((load as TranslationLoad.Rejected).reason.contains("不是语言包"))
    }

    @Test
    fun rejects_missing_text_dimension() = runTest {
        val load = reader("""{"locale":"en","entries":{"a":"b"}}""").load(manifest(dims = listOf(Dimension.EVENTS)))
        assertTrue((load as TranslationLoad.Rejected).reason.contains("TEXT"))
    }

    @Test
    fun rejects_unknown_schema_and_locale_and_empty_entries() = runTest {
        val schema = reader("""{"schemaVersion":9,"locale":"en","entries":{"a":"b"}}""").load(manifest())
        assertTrue((schema as TranslationLoad.Rejected).reason.contains("schemaVersion"))

        val locale = reader("""{"schemaVersion":1,"locale":"fr","entries":{"a":"b"}}""").load(manifest())
        assertTrue((locale as TranslationLoad.Rejected).reason.contains("en"))

        val empty = reader("""{"schemaVersion":1,"locale":"en","entries":{}}""").load(manifest())
        assertTrue((empty as TranslationLoad.Rejected).reason.contains("entries"))
    }
}
