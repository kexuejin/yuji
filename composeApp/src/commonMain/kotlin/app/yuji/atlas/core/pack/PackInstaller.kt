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
 * 1. 拉取目录或 `manifest.json`（强校验体积上限与可选 `manifestSha256`）；
 * 2. 以向前兼容模式（`ignoreUnknownKeys = true`）解析并执行 [PackResolver.decodeAndValidate]；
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
            val resp = http.getBytesCapped(
                url = url,
                timeoutMs = 15_000L,
                maxBytes = MAX_MANIFEST_BYTES.toInt(),
                urlValidator = ::isAllowedUrl,
            )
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

    private sealed interface ManifestFetchResult {
        data class Valid(val manifest: PackManifest, val bytes: ByteArray) : ManifestFetchResult
        data class Invalid(val reason: String) : ManifestFetchResult
    }

    /**
     * 统一下载并校验清单：HTTPS/回环限制 → 体积上限 → `manifestSha256` 强校验 → 契约解码 → id 对齐。
     * 所有安装入口共享此单点校验，避免先信未验签清单装依赖或重复拉取 manifest 带来的 TOCTOU。
     */
    private suspend fun fetchAndValidateManifest(
        manifestUrl: String,
        expectedId: String?,
        expectedSha256: String?,
        baseSchema: Int,
        progressText: String,
        onProgress: (String) -> Unit,
    ): ManifestFetchResult {
        onProgress(progressText)
        val manifestResp = try {
            http.getBytesCapped(
                url = manifestUrl,
                timeoutMs = 20_000L,
                maxBytes = MAX_MANIFEST_BYTES.toInt(),
                urlValidator = ::isAllowedUrl,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            return ManifestFetchResult.Invalid(t.message ?: "清单下载异常")
        }
        if (!manifestResp.isOk) {
            return ManifestFetchResult.Invalid(manifestResp.error ?: "清单下载失败（HTTP ${manifestResp.statusCode}）")
        }
        val manifestBytes = manifestResp.bytes
        if (manifestBytes.size.toLong() > MAX_MANIFEST_BYTES) {
            return ManifestFetchResult.Invalid("清单体积超出上限（最大 $MAX_MANIFEST_BYTES 字节）")
        }
        val expectedHash = expectedSha256?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (expectedHash != null) {
            val actualHash = Sha256.hex(manifestBytes)
            if (actualHash != expectedHash) {
                return ManifestFetchResult.Invalid("清单 SHA-256 校验失败（期望 $expectedHash，实际 $actualHash）")
            }
        }
        val (manifest, decodeErrors) = PackResolver.decodeAndValidate(
            manifestBytes.decodeToString(),
            manifestJson,
            baseSchema,
        )
        if (manifest == null) {
            return ManifestFetchResult.Invalid(decodeErrors.joinToString("；").ifBlank { "清单校验失败" })
        }
        if (expectedId != null && manifest.id != expectedId) {
            return ManifestFetchResult.Invalid("清单 id=${manifest.id} 与目录 id=$expectedId 不一致")
        }
        if (decodeErrors.isNotEmpty()) {
            return ManifestFetchResult.Invalid(decodeErrors.joinToString("；"))
        }
        return ManifestFetchResult.Valid(manifest, manifestBytes)
    }

    /** 基于已验签的清单下载包内全部文件、校验大小与 SHA-256 并原子落盘。 */
    private suspend fun installValidated(
        baseUrl: String,
        manifest: PackManifest,
        manifestBytes: ByteArray,
        onProgress: (String) -> Unit,
    ): InstallResult {
        try {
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

            val base = baseUrl.trimEnd('/')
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
                val cap = file.bytes.coerceIn(0L, MAX_FILE_BYTES).toInt()
                val fileResp = http.getBytesCapped(
                    url = fileUrl,
                    timeoutMs = 45_000L,
                    maxBytes = cap,
                    urlValidator = ::isAllowedUrl,
                )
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

    suspend fun install(
        entry: RemotePackEntry,
        baseSchema: Int = PackSchema.BASE_VERSION,
        onProgress: (String) -> Unit = {},
    ): InstallResult {
        if (!isAllowedUrl(entry.manifestUrl) || !isAllowedUrl(entry.baseUrl)) {
            return InstallResult.Failed("仅允许从 HTTPS 或本地回环地址下载扩展包")
        }
        val fetched = fetchAndValidateManifest(
            manifestUrl = entry.manifestUrl,
            expectedId = entry.id,
            expectedSha256 = entry.manifestSha256,
            baseSchema = baseSchema,
            progressText = "正在获取清单 ${entry.id}…",
            onProgress = onProgress,
        )
        return when (fetched) {
            is ManifestFetchResult.Invalid -> InstallResult.Failed(fetched.reason)
            is ManifestFetchResult.Valid -> installValidated(entry.baseUrl, fetched.manifest, fetched.bytes, onProgress)
        }
    }

    /**
     * 带依赖联动的在线安装：先完成目标包清单的体积/SHA-256/契约校验，再检查 `dependencies`，
     * 若本地缺失则从 `catalog` 自动先装前置依赖（带环路防护），最后直接基于已验签清单落盘。
     */
    suspend fun installWithDependencies(
        entry: RemotePackEntry,
        installedPacks: List<PackManifest>,
        catalog: List<RemotePackEntry>,
        baseSchema: Int = PackSchema.BASE_VERSION,
        onProgress: (String) -> Unit = {},
        visiting: Set<String> = emptySet(),
    ): InstallResult {
        if (entry.id in visiting) {
            return InstallResult.Failed("检测到扩展包循环依赖：${entry.id}")
        }
        if (!isAllowedUrl(entry.manifestUrl) || !isAllowedUrl(entry.baseUrl)) {
            return InstallResult.Failed("仅允许从 HTTPS 或本地回环地址下载扩展包")
        }
        val fetched = fetchAndValidateManifest(
            manifestUrl = entry.manifestUrl,
            expectedId = entry.id,
            expectedSha256 = entry.manifestSha256,
            baseSchema = baseSchema,
            progressText = "正在检查 ${entry.id} 清单与依赖关系…",
            onProgress = onProgress,
        )
        val (manifest, manifestBytes) = when (fetched) {
            is ManifestFetchResult.Invalid -> return InstallResult.Failed(fetched.reason)
            is ManifestFetchResult.Valid -> fetched.manifest to fetched.bytes
        }

        val currentInstalled = installedPacks.associateBy { it.id }.toMutableMap()
        val nextVisiting = visiting + entry.id
        for (dep in manifest.dependencies) {
            val existing = currentInstalled[dep.id]
            if (existing != null && existing.version >= dep.minVersion) continue
            val remoteDep = catalog.firstOrNull { it.id == dep.id && it.version >= dep.minVersion }
                ?: return InstallResult.Failed("缺少前置依赖包 ${dep.id}（要求 version ≥ ${dep.minVersion}），且在线目录未提供")
            onProgress("正在先安装前置依赖 ${dep.id}…")
            when (
                val depRes = installWithDependencies(
                    entry = remoteDep,
                    installedPacks = currentInstalled.values.toList(),
                    catalog = catalog,
                    baseSchema = baseSchema,
                    onProgress = onProgress,
                    visiting = nextVisiting,
                )
            ) {
                is InstallResult.Installed -> currentInstalled[depRes.manifest.id] = depRes.manifest
                is InstallResult.Failed -> return InstallResult.Failed("前置依赖 ${dep.id} 安装失败：${depRes.reason}")
            }
        }
        return installValidated(entry.baseUrl, manifest, manifestBytes, onProgress)
    }

    /**
     * 离线导入扩展包（复用同一套清单校验、SHA-256 校验与原子落盘管道）。
     */
    fun importLocalPack(
        manifestBytes: ByteArray,
        files: Map<String, ByteArray>,
        baseSchema: Int = PackSchema.BASE_VERSION,
    ): InstallResult {
        if (manifestBytes.size.toLong() > MAX_MANIFEST_BYTES) {
            return InstallResult.Failed("清单体积超出上限（最大 $MAX_MANIFEST_BYTES 字节）")
        }
        val (manifest, decodeErrors) = PackResolver.decodeAndValidate(
            manifestBytes.decodeToString(),
            manifestJson,
            baseSchema,
        )
        if (manifest == null || decodeErrors.isNotEmpty()) {
            return InstallResult.Failed(decodeErrors.joinToString("；").ifBlank { "清单校验失败" })
        }
        var totalBytes = 0L
        val verified = linkedMapOf<String, ByteArray>()
        for (file in manifest.files) {
            PackStorageSupport.validateRelativePath(file.path)?.let {
                return InstallResult.Failed(it)
            }
            if (verified.containsKey(file.path)) {
                return InstallResult.Failed("清单重复声明文件：${file.path}")
            }
            val payload = files[file.path]
                ?: return InstallResult.Failed("缺少包内文件：${file.path}")
            if (payload.size.toLong() != file.bytes) {
                return InstallResult.Failed("${file.path} 大小不匹配（期望 ${file.bytes} 字节，实际 ${payload.size} 字节）")
            }
            totalBytes += payload.size.toLong()
            if (payload.size.toLong() > MAX_FILE_BYTES || totalBytes > MAX_PACK_BYTES) {
                return InstallResult.Failed("扩展包体积超出上限")
            }
            val actualSha = Sha256.hex(payload)
            if (actualSha != file.sha256.trim().lowercase()) {
                return InstallResult.Failed("${file.path} SHA-256 校验失败")
            }
            verified[file.path] = payload
        }
        return storage.installAtomic(manifest.id, manifestBytes, verified).fold(
            onSuccess = { InstallResult.Installed(manifest) },
            onFailure = { InstallResult.Failed(it.message ?: "原子写入失败") },
        )
    }

    /**
     * 通过单个 `manifest.json` 直链安装扩展包：自动以清单所在目录作为 `baseUrl`，
     * 走与目录安装完全一致的 HTTPS 校验、契约校验、SHA-256 校验与原子落盘管线。
     */
    suspend fun installFromManifestUrl(
        manifestUrl: String,
        baseSchema: Int = PackSchema.BASE_VERSION,
        onProgress: (String) -> Unit = {},
    ): InstallResult {
        val cleaned = manifestUrl.trim()
        if (cleaned.isEmpty()) return InstallResult.Failed("清单直链不能为空")
        if (!isAllowedUrl(cleaned)) {
            return InstallResult.Failed("仅允许从 HTTPS 或本地回环地址下载扩展包")
        }
        val baseUrl = cleaned.substringBeforeLast('/', missingDelimiterValue = "")
        if (baseUrl.isEmpty() || !isAllowedUrl(baseUrl)) {
            return InstallResult.Failed("无法从清单直链推导包目录地址")
        }
        val fetched = fetchAndValidateManifest(
            manifestUrl = cleaned,
            expectedId = null,
            expectedSha256 = null,
            baseSchema = baseSchema,
            progressText = "正在获取单包清单…",
            onProgress = onProgress,
        )
        return when (fetched) {
            is ManifestFetchResult.Invalid -> InstallResult.Failed(fetched.reason)
            is ManifestFetchResult.Valid -> installValidated(baseUrl, fetched.manifest, fetched.bytes, onProgress)
        }
    }
}
