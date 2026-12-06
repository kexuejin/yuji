package app.yuji.atlas.core.pack

import app.yuji.atlas.core.ai.HttpTransport
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class PackCatalog(
    val schemaVersion: Int = 1,
    val packs: List<RemotePackEntry> = emptyList(),
)

@Serializable
data class RemotePackEntry(
    val id: String,
    val version: Int,
    val versionName: String = "",
    val kind: PackKind = PackKind.CONTENT,
    val title: String = "",
    val summary: String = "",
    val description: String = "",
    val author: String = "",
    val updatedAt: String = "",
    val homepage: String = "",
    val license: String = "GPL-3.0",
    val manifestUrl: String,
    val baseUrl: String,
    val manifestSha256: String? = null,
)

sealed interface InstallResult {
    data class Installed(val manifest: PackManifest) : InstallResult
    data class Failed(val reason: String) : InstallResult
}

/**
 * 扩展包在线拉取与安装器：
 * 1. 拉取目录或 `manifest.json`（可选校验 `manifestSha256`）；
 * 2. 以严格契约（`ignoreUnknownKeys = false`）解析并执行 [PackResolver.validate]；
 * 3. 逐个下载 `manifest.files`，强校验字节数与 [Sha256] 摘要；
 * 4. 全部校验通过后交由 [PackStorage.installAtomic] 原子落盘，任何校验失败绝不写坏既有包。
 */
class PackInstaller(
    private val http: HttpTransport,
    private val storage: PackStorage,
    private val catalogJson: Json = Json { ignoreUnknownKeys = true; coerceInputValues = true },
    private val manifestJson: Json = Json { ignoreUnknownKeys = true; coerceInputValues = true },
) {
    companion object {
        const val DEFAULT_CATALOG_URL =
            "https://github.com/kexuejin/yuji/releases/latest/download/packs-catalog.json"
        const val CATALOG_SCHEMA_VERSION = 1
        const val MAX_MANIFEST_BYTES = 1L * 1024L * 1024L
        const val MAX_FILE_BYTES = 32L * 1024L * 1024L
        const val MAX_PACK_BYTES = 64L * 1024L * 1024L

        private val LOOPBACK_PREFIXES = listOf("http://localhost", "http://127.0.0.1", "http://10.0.2.2")

        /** 仅允许 https://，或本地开发回环 http://（要求 host 边界，防 localhost.evil.com）。 */
        internal fun isAllowedUrl(rawUrl: String): Boolean {
            val u = rawUrl.trim()
            val lower = u.lowercase()
            if (lower.startsWith("https://") && u.length > "https://".length) return true
            for (prefix in LOOPBACK_PREFIXES) {
                if (lower.startsWith(prefix)) {
                    val rest = lower.removePrefix(prefix)
                    if (rest.isEmpty() || rest.startsWith(":") || rest.startsWith("/")) return true
                }
            }
            return false
        }
    }

    suspend fun fetchCatalog(catalogUrl: String): Result<PackCatalog> {
        val url = catalogUrl.trim()
        if (url.isEmpty()) return Result.failure(IllegalArgumentException("包源地址不能为空"))
        if (!isAllowedUrl(url)) {
            return Result.failure(IllegalArgumentException("包源地址仅支持 HTTPS 或本地回环地址"))
        }
        return try {
            val resp = http.getBytes(url, timeoutMs = 15_000L)
            if (!resp.isOk) {
                return Result.failure(IllegalStateException(resp.error ?: "拉取目录失败（HTTP ${resp.statusCode}）"))
            }
            if (resp.bytes.size.toLong() > MAX_MANIFEST_BYTES) {
                return Result.failure(IllegalStateException("包源目录超出大小上限"))
            }
            val catalog = catalogJson.decodeFromString<PackCatalog>(resp.bytes.decodeToString())
            if (catalog.schemaVersion > CATALOG_SCHEMA_VERSION) {
                return Result.failure(
                    IllegalStateException("目录版本 ${catalog.schemaVersion} 高于支持版本 $CATALOG_SCHEMA_VERSION"),
                )
            }
            Result.success(catalog)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun install(
        entry: RemotePackEntry,
        baseSchema: Int = PackSchema.BASE_VERSION,
        onProgress: (String) -> Unit = {},
    ): InstallResult {
        try {
            if (!isAllowedUrl(entry.manifestUrl) || !isAllowedUrl(entry.baseUrl)) {
                return InstallResult.Failed("仅允许从 HTTPS 或本地回环地址下载扩展包")
            }
            onProgress("正在获取清单 ${entry.id}…")
            val manifestResp = http.getBytes(entry.manifestUrl, timeoutMs = 20_000L)
            if (!manifestResp.isOk) {
                return InstallResult.Failed(manifestResp.error ?: "清单下载失败（HTTP ${manifestResp.statusCode}）")
            }
            val manifestBytes = manifestResp.bytes
            if (manifestBytes.size.toLong() > MAX_MANIFEST_BYTES) {
                return InstallResult.Failed("清单体积超出上限（最大 $MAX_MANIFEST_BYTES 字节）")
            }
            val expectedManifestHash = entry.manifestSha256?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            if (expectedManifestHash != null) {
                val actualHash = Sha256.hex(manifestBytes)
                if (actualHash != expectedManifestHash) {
                    return InstallResult.Failed("清单 SHA-256 校验失败（期望 $expectedManifestHash，实际 $actualHash）")
                }
            }

            val (manifest, decodeErrors) = PackResolver.decodeAndValidate(
                manifestBytes.decodeToString(),
                manifestJson,
                baseSchema,
            )
            if (manifest == null) {
                return InstallResult.Failed(decodeErrors.joinToString("；"))
            }
            if (manifest.id != entry.id) {
                return InstallResult.Failed("清单 id=${manifest.id} 与目录 id=${entry.id} 不一致")
            }
            if (decodeErrors.isNotEmpty()) {
                return InstallResult.Failed(decodeErrors.joinToString("；"))
            }
            var declaredTotalBytes = 0L
            for (file in manifest.files) {
                if (file.bytes < 0L || file.bytes > MAX_FILE_BYTES) {
                    return InstallResult.Failed("${file.path} 声明大小超出上限（最大 $MAX_FILE_BYTES 字节）")
                }
                declaredTotalBytes += file.bytes
                if (declaredTotalBytes > MAX_PACK_BYTES) {
                    return InstallResult.Failed("扩展包总大小超出上限（最大 $MAX_PACK_BYTES 字节）")
                }
            }

            val base = entry.baseUrl.trimEnd('/')
            val downloaded = linkedMapOf<String, ByteArray>()
            val total = manifest.files.size
            manifest.files.forEachIndexed { idx, file ->
                PackStorageSupport.validateRelativePath(file.path)?.let {
                    return InstallResult.Failed(it)
                }
                if (downloaded.containsKey(file.path)) {
                    return InstallResult.Failed("清单重复声明文件：${file.path}")
                }
                onProgress("正在下载并校验 ${file.path}（${idx + 1}/$total）…")
                val fileUrl = "$base/${file.path}"
                val fileResp = http.getBytes(fileUrl, timeoutMs = 45_000L)
                if (!fileResp.isOk) {
                    return InstallResult.Failed("${file.path} 下载失败：${fileResp.error ?: "HTTP ${fileResp.statusCode}"}")
                }
                val bytes = fileResp.bytes
                if (bytes.size.toLong() != file.bytes) {
                    return InstallResult.Failed(
                        "${file.path} 大小不匹配（期望 ${file.bytes} 字节，实际 ${bytes.size} 字节）",
                    )
                }
                val actualSha = Sha256.hex(bytes)
                val expectedSha = file.sha256.trim().lowercase()
                if (actualSha != expectedSha) {
                    return InstallResult.Failed("${file.path} SHA-256 校验失败")
                }
                downloaded[file.path] = bytes
            }

            onProgress("正在原子写入 ${manifest.id}…")
            val writeResult = storage.installAtomic(manifest.id, manifestBytes, downloaded)
            return writeResult.fold(
                onSuccess = { InstallResult.Installed(manifest) },
                onFailure = { InstallResult.Failed(it.message ?: "原子写入失败") },
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            return InstallResult.Failed(t.message ?: "安装异常")
        }
    }
}
