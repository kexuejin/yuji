package app.yuji.atlas.core.media

import app.yuji.atlas.core.platformDataDir

/**
 * 古琴音频的「内置兜底 + 按需下载」。
 *
 * 5 首 Ogg 共约 18.7MB，不进 git、也不进 APK：用户点曲目时再下载到外部数据目录。
 * 下载后落到 `audio/<name>.ogg`，下次直接播本地文件；校验只做 OggS 魔数与体积下限——
 * 上游是 Wikimedia Commons 的公有领域录音，没有发布方可签的 sha256 清单。
 */
object AudioStore {
    /** 测试注入的根目录；为空时用平台数据目录。 */
    var rootOverride: String? = null

    fun fileName(mp3: String): String =
        mp3.substringAfterLast('/').substringBeforeLast('.').ifEmpty { "unknown" } + ".ogg"

    fun localUri(fileName: String): String? = platformLocalAudioUri(fileName)

    /**
     * 返回可播放的 URI：本地已有就直接给，否则从 [remoteUrl] 下载。
     * 没有下载来源时抛异常——界面上要显示原因，不能静默失败。
     */
    suspend fun ensure(fileName: String, remoteUrl: String?): String {
        localUri(fileName)?.let { return it }
        if (remoteUrl.isNullOrBlank()) throw IllegalStateException("该曲目没有可下载来源")
        return platformDownloadAudio(fileName, remoteUrl)
    }
}

internal fun audioRoot(): String? = AudioStore.rootOverride ?: platformDataDir()

expect fun platformLocalAudioUri(fileName: String): String?
expect suspend fun platformDownloadAudio(fileName: String, url: String): String
