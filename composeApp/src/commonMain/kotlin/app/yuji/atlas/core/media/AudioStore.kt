package app.yuji.atlas.core.media

import app.yuji.atlas.core.platformDataDir
import app.yuji.atlas.generated.resources.Res

/**
 * 古琴音频：随数据资产内置、离线可用，不再运行时下载。
 *
 * 5 首公版录音由上游 mp3 转码为 48k 单声道 AAC（m4a，合计约 10.2MB），随
 * `atlas-data-v1.zip` 发布，`scripts/fetch-atlas.sh` 装配进 bundle 后由 Gradle 打进 APK。
 * 音频本身仍不进 git（AGENTS.md 第 4 条）。转运脚本见 `tools/build-data/transcode-audio.sh`。
 *
 * 首次点播时把内置字节落到外部数据目录（`audio/<name>.m4a`），之后直接播本地文件。
 * 校验只做体积下限与 MP4 `ftyp` 盒标记——数据资产本身带逐文件 sha256 清单，
 * 这里只需挡住「装配漏了 / 文件损坏」这两种现场。
 */
object AudioStore {
    /** 测试注入的根目录；为空时用平台数据目录。 */
    @kotlin.concurrent.Volatile
    var rootOverride: String? = null

    /** 测试注入的内置读取器；为空时读 composeResources 的 [AUDIO_ASSET_DIR]。 */
    @kotlin.concurrent.Volatile
    var bundledReader: (suspend (String) -> ByteArray)? = null

    fun fileName(mp3: String): String =
        mp3.substringAfterLast('/').substringBeforeLast('.').ifEmpty { "unknown" } + AUDIO_SUFFIX

    fun localUri(fileName: String): String? = platformLocalAudioUri(fileName)

    /**
     * 返回可播放的 URI：本地已有就直接给，否则把内置音频落盘。
     * 内置资产缺失或损坏时抛异常——界面上要显示原因，不能静默失败。
     */
    suspend fun ensure(fileName: String): String {
        localUri(fileName)?.let { return it }
        val bytes = readBundled(fileName)
        if (bytes.size <= AUDIO_MIN_BYTES) {
            throw IllegalStateException("音频资产不完整：$fileName（${bytes.size} 字节）")
        }
        val magic = bytes.decodeToString(AUDIO_MAGIC_OFFSET, AUDIO_MAGIC_OFFSET + AUDIO_MAGIC.length)
        if (magic != AUDIO_MAGIC) throw IllegalStateException("音频资产损坏：$fileName（不是 m4a）")
        return platformSaveAudio(fileName, bytes)
    }

    /**
     * 读 bundle 内置音频。缺文件时给的动作必须是可执行的（跑 fetch-atlas 再重装），
     * 而不是「音频不可用」这种用户无法自救的提示。
     */
    private suspend fun readBundled(fileName: String): ByteArray {
        val path = "$AUDIO_ASSET_DIR/$fileName"
        val injected = bundledReader
        if (injected != null) {
            return try {
                injected(path)
            } catch (e: Exception) {
                throw missingAudio(fileName, e)
            }
        }
        return try {
            Res.readBytes(path)
        } catch (e: Exception) {
            throw missingAudio(fileName, e)
        }
    }

    private fun missingAudio(fileName: String, cause: Throwable): IllegalStateException =
        IllegalStateException(
            "音频资产未装配：$fileName（先运行 bash scripts/fetch-atlas.sh 再重新安装）",
            cause,
        )
}

internal fun audioRoot(): String? = AudioStore.rootOverride ?: platformDataDir()

/** bundle 内音频目录（composeResources 相对路径）。 */
internal const val AUDIO_ASSET_DIR = "files/atlas/audio"

/** 内置音频格式：48k 单声道 AAC（m4a）。 */
internal const val AUDIO_SUFFIX = ".m4a"

/** 低于这个字节数一律视为坏文件（最短一曲约 0.97MB）。 */
internal const val AUDIO_MIN_BYTES = 100_000

private const val AUDIO_MAGIC = "ftyp"
private const val AUDIO_MAGIC_OFFSET = 4

expect fun platformLocalAudioUri(fileName: String): String?
expect suspend fun platformSaveAudio(fileName: String, bytes: ByteArray): String
