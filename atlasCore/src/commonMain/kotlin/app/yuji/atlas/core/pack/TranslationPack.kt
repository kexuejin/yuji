package app.yuji.atlas.core.pack

import app.yuji.atlas.core.AssetSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 语言包文件格式（`packs/<id>/translations.json`）。
 *
 * 键与现有 `strings_en.json` 一致：**中文原文 → 译文**。这是 H22 的结构红利——
 * 全站文字已经收口到 `AppState.text(zh)`，语言包不需要给 544 个调用点发明 key，
 * 也不需要改调用点；缺译回退内置词表，再缺回退原文。
 *
 * 语言包只覆盖界面文案。数据字段（事件 `en`、城池 `descEn` 等）由内容包携带，
 * 两条链路不混：界面词表是短文本，内容译文是实体的一部分。
 */
@Serializable
data class TranslationPackFile(
    val schemaVersion: Int = 1,
    val locale: String = "",
    val entries: Map<String, String> = emptyMap(),
)

/** 语言包装载结果：成功给词表，失败给可展示的原因（不静默丢）。 */
sealed interface TranslationLoad {
    data class Ok(val locale: String, val entries: Map<String, String>) : TranslationLoad
    data class Rejected(val reason: String) : TranslationLoad
}

class TranslationPackReader(
    private val assets: AssetSource,
    private val json: Json = Json { ignoreUnknownKeys = false; coerceInputValues = true },
) {
    companion object {
        const val SCHEMA_VERSION = 1
        const val FILE_NAME = "translations.json"
    }

    suspend fun load(pack: PackManifest): TranslationLoad {
        if (pack.kind != PackKind.TRANSLATION) {
            return TranslationLoad.Rejected("不是语言包：kind=${pack.kind}")
        }
        if (Dimension.TEXT !in pack.scope.dimensions) {
            return TranslationLoad.Rejected("语言包必须声明 dimensions=[TEXT]")
        }
        val path = "${PackStore.PACKS_DIR}/${pack.id}/$FILE_NAME"
        val bytes = assets.read(path) ?: return TranslationLoad.Rejected("缺少 $FILE_NAME")
        val parsed = runCatching { json.decodeFromString<TranslationPackFile>(bytes.decodeToString()) }
            .getOrElse { return TranslationLoad.Rejected("JSON 解析失败：${it.message}") }
        if (parsed.schemaVersion != SCHEMA_VERSION) {
            return TranslationLoad.Rejected("schemaVersion=${parsed.schemaVersion}，期望 $SCHEMA_VERSION")
        }
        if (parsed.locale != "en") {
            return TranslationLoad.Rejected("暂只支持 en，实际 locale=${parsed.locale.ifBlank { "空" }}")
        }
        if (parsed.entries.isEmpty()) {
            return TranslationLoad.Rejected("entries 为空")
        }
        return TranslationLoad.Ok(parsed.locale, parsed.entries)
    }
}
