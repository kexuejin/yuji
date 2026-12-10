package app.yuji.atlas.core.pack

import app.yuji.atlas.core.CompositeAssetSource
import app.yuji.atlas.core.DirectoryAssetSource
import app.yuji.atlas.core.InMemoryAssetSource
import app.yuji.atlas.core.ai.BinaryHttpResponse
import app.yuji.atlas.core.ai.HttpResponse
import app.yuji.atlas.core.ai.HttpTransport
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PackInstallerTest {

    private class FakeHttpTransport(private val files: Map<String, ByteArray>) : HttpTransport {
        val requestCounts = mutableMapOf<String, Int>()

        override suspend fun getJson(url: String, headers: Map<String, String>, timeoutMs: Long): HttpResponse {
            requestCounts[url] = (requestCounts[url] ?: 0) + 1
            val bytes = files[url] ?: return HttpResponse(404, "", "Not found: $url")
            return HttpResponse(200, bytes.decodeToString())
        }

        override suspend fun getBytes(url: String, headers: Map<String, String>, timeoutMs: Long): BinaryHttpResponse {
            requestCounts[url] = (requestCounts[url] ?: 0) + 1
            val bytes = files[url] ?: return BinaryHttpResponse(404, error = "Not found: $url")
            return BinaryHttpResponse(200, bytes = bytes)
        }

        override suspend fun postJson(
            url: String,
            headers: Map<String, String>,
            body: String,
            timeoutMs: Long,
        ): HttpResponse = HttpResponse(405, "", "Method Not Allowed")
    }

    private fun manifestBytes(
        id: String,
        version: Int,
        payload: ByteArray,
        payloadName: String = "events.json.gz",
        requiresBaseSchema: Int = PackSchema.BASE_VERSION,
        declaredSha: String = Sha256.hex(payload),
    ): ByteArray = """
        {
          "id": "$id",
          "version": $version,
          "kind": "CONTENT",
          "scope": {"dynasties": ["tang"], "from": 618, "to": 907, "dimensions": ["EVENTS"]},
          "license": "GPL-3.0",
          "priority": 20,
          "merge": "OVERLAY",
          "requiresBaseSchema": $requiresBaseSchema,
          "files": [{"path": "$payloadName", "sha256": "$declaredSha", "bytes": ${payload.size}}]
        }
    """.trimIndent().encodeToByteArray()

    @Test
    fun installsUpgradesAndFallsBackToBundledOnUninstall() = runTest {
        val tempRoot = Files.createTempDirectory("yuji-pack-test").toFile()
        try {
            val storage = platformPackStorage(tempRoot.absolutePath)
            val v1Payload = """[{"id":"ev1","dynastyKey":"tang","year":700,"zh":"v1"}]""".encodeToByteArray()
            val v2Payload = """[{"id":"ev1","dynastyKey":"tang","year":700,"zh":"v2"}]""".encodeToByteArray()
            val v3Payload = """[{"id":"ev1","dynastyKey":"tang","year":700,"zh":"v3"}]""".encodeToByteArray()

            val bundledManifest = manifestBytes("tang-extra", version = 1, payload = v1Payload)
            val bundled = InMemoryAssetSource(
                "bundled",
                mapOf(
                    PackStore.INDEX_PATH to """{"schemaVersion":1,"packs":[{"id":"tang-extra","path":"tang-extra"}]}""".encodeToByteArray(),
                    "${PackStore.PACKS_DIR}/tang-extra/manifest.json" to bundledManifest,
                    "${PackStore.PACKS_DIR}/tang-extra/events.json.gz" to v1Payload,
                ),
            )
            val assets = CompositeAssetSource(listOf(DirectoryAssetSource(tempRoot.absolutePath), bundled))

            // 1. 拉取目录并安装 v2
            val v2Manifest = manifestBytes("tang-extra", version = 2, payload = v2Payload)
            val catalogJson = """
                {
                  "schemaVersion": 1,
                  "packs": [{
                    "id": "tang-extra",
                    "version": 2,
                    "kind": "CONTENT",
                    "title": "唐扩展包",
                    "manifestUrl": "https://example.test/tang-extra/manifest.json",
                    "baseUrl": "https://example.test/tang-extra",
                    "manifestSha256": "${Sha256.hex(v2Manifest)}"
                  }]
                }
            """.trimIndent().encodeToByteArray()

            val installer = PackInstaller(
                FakeHttpTransport(
                    mapOf(
                        "https://example.test/catalog.json" to catalogJson,
                        "https://example.test/tang-extra/manifest.json" to v2Manifest,
                        "https://example.test/tang-extra/events.json.gz" to v2Payload,
                    ),
                ),
                storage,
            )

            val cat = installer.fetchCatalog("https://example.test/catalog.json").getOrThrow()
            assertEquals(1, cat.packs.size)
            val res2 = installer.install(cat.packs.single())
            assertTrue(res2 is InstallResult.Installed)
            assertEquals(2, res2.manifest.version)

            val loadAfterV2 = PackStore(assets).load()
            assertEquals(2, loadAfterV2.packs.single().version)
            assertTrue("tang-extra" in loadAfterV2.installedIds)

            // 2. 尝试安装篡改过 sha256 的 v3：必须失败且本地保留完好的 v2
            val badV3Manifest = manifestBytes(
                id = "tang-extra",
                version = 3,
                payload = v3Payload,
                declaredSha = "0".repeat(64),
            )
            val badInstaller = PackInstaller(
                FakeHttpTransport(
                    mapOf(
                        "https://example.test/tang-extra/manifest.json" to badV3Manifest,
                        "https://example.test/tang-extra/events.json.gz" to v3Payload,
                    ),
                ),
                storage,
            )
            val badRes = badInstaller.install(
                RemotePackEntry(
                    id = "tang-extra",
                    version = 3,
                    manifestUrl = "https://example.test/tang-extra/manifest.json",
                    baseUrl = "https://example.test/tang-extra",
                ),
            )
            assertTrue(badRes is InstallResult.Failed)
            assertTrue(badRes.reason.contains("SHA-256"))

            val loadAfterFail = PackStore(assets).load()
            assertEquals(2, loadAfterFail.packs.single().version)
            assertEquals(v2Payload.decodeToString(), File(tempRoot, "${PackStore.PACKS_DIR}/tang-extra/events.json.gz").readText())

            // 3. 卸载外部包：应回退到内置 v1
            assertTrue(storage.removeInstalled("tang-extra").isSuccess)
            val loadAfterRemove = PackStore(assets).load()
            assertEquals(1, loadAfterRemove.packs.single().version)
            assertFalse("tang-extra" in loadAfterRemove.installedIds)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun rejectsTooNewBaseSchemaAndTamperedManifest() = runTest {
        val tempRoot = Files.createTempDirectory("yuji-pack-reject").toFile()
        try {
            val storage = platformPackStorage(tempRoot.absolutePath)
            val payload = "[]".encodeToByteArray()
            val tooNew = manifestBytes("future-pack", version = 1, payload = payload, requiresBaseSchema = 999)
            val installer = PackInstaller(
                FakeHttpTransport(
                    mapOf(
                        "https://example.test/future/manifest.json" to tooNew,
                        "https://example.test/future/events.json.gz" to payload,
                    ),
                ),
                storage,
            )

            // 清单 SHA-256 不匹配
            val tamperedEntry = RemotePackEntry(
                id = "future-pack",
                version = 1,
                manifestUrl = "https://example.test/future/manifest.json",
                baseUrl = "https://example.test/future",
                manifestSha256 = "f".repeat(64),
            )
            val resTampered = installer.install(tamperedEntry)
            assertTrue(resTampered is InstallResult.Failed)

            // requiresBaseSchema 过高
            val schemaEntry = tamperedEntry.copy(manifestSha256 = Sha256.hex(tooNew))
            val resSchema = installer.install(schemaEntry)
            assertTrue(resSchema is InstallResult.Failed)
            assertTrue(resSchema.reason.contains("base schema"))
            assertTrue(storage.listInstalled().isEmpty())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun rejectsInsecureHttpAndOversizedDeclaredFiles() = runTest {
        val tempRoot = Files.createTempDirectory("yuji-pack-guard").toFile()
        try {
            val storage = platformPackStorage(tempRoot.absolutePath)
            val payload = "[]".encodeToByteArray()
            val oversizedManifest = """
                {
                  "id": "big-pack",
                  "version": 1,
                  "kind": "CONTENT",
                  "scope": {"dynasties": ["tang"], "from": 618, "to": 907, "dimensions": ["EVENTS"]},
                  "license": "GPL-3.0",
                  "priority": 20,
                  "merge": "OVERLAY",
                  "requiresBaseSchema": ${PackSchema.BASE_VERSION},
                  "files": [{"path": "events.json.gz", "sha256": "${"a".repeat(64)}", "bytes": ${PackInstaller.MAX_FILE_BYTES + 1}}]
                }
            """.trimIndent().encodeToByteArray()
            val installer = PackInstaller(
                FakeHttpTransport(
                    mapOf(
                        "https://example.test/big/manifest.json" to oversizedManifest,
                        "http://127.0.0.1:8080/big/manifest.json" to oversizedManifest,
                        "http://127.0.0.1:8080/big/events.json.gz" to payload,
                    ),
                ),
                storage,
            )

            // 明文 http 域名与 localhost 伪造域名均被拒
            assertTrue(installer.fetchCatalog("http://evil.example/catalog.json").isFailure)
            assertTrue(installer.fetchCatalog("http://localhost.evil.com/catalog.json").isFailure)
            val httpInstall = installer.install(
                RemotePackEntry(
                    id = "big-pack",
                    version = 1,
                    manifestUrl = "http://evil.example/big/manifest.json",
                    baseUrl = "http://evil.example/big",
                ),
            )
            assertTrue(httpInstall is InstallResult.Failed)
            assertTrue(httpInstall.reason.contains("HTTPS"))

            // 本地回环地址允许连接，但超大文件声明仍被体积上限拦住
            assertTrue(PackInstaller.isAllowedUrl("http://127.0.0.1:8080/catalog.json"))
            val oversizedInstall = installer.install(
                RemotePackEntry(
                    id = "big-pack",
                    version = 1,
                    manifestUrl = "http://127.0.0.1:8080/big/manifest.json",
                    baseUrl = "http://127.0.0.1:8080/big",
                ),
            )
            assertTrue(oversizedInstall is InstallResult.Failed)
            assertTrue(oversizedInstall.reason.contains("上限"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun installWithDependenciesAutoInstallsPrerequisiteAndSupportsLocalImport() = runTest {
        val tempRoot = Files.createTempDirectory("yuji-pack-deps").toFile()
        try {
            val storage = platformPackStorage(tempRoot.absolutePath)
            val basePayload = "[]".encodeToByteArray()
            val childPayload = "[]".encodeToByteArray()
            val baseManifest = manifestBytes("base-pack", version = 1, payload = basePayload)
            val childManifest = """
                {
                  "id": "child-pack",
                  "version": 1,
                  "kind": "CONTENT",
                  "scope": {"dynasties": ["tang"], "from": 618, "to": 907, "dimensions": ["EVENTS"]},
                  "license": "GPL-3.0",
                  "priority": 20,
                  "merge": "OVERLAY",
                  "requiresBaseSchema": ${PackSchema.BASE_VERSION},
                  "dependencies": [{"id": "base-pack", "minVersion": 1}],
                  "files": [{"path": "events.json.gz", "sha256": "${Sha256.hex(childPayload)}", "bytes": ${childPayload.size}}]
                }
            """.trimIndent().encodeToByteArray()

            val baseEntry = RemotePackEntry(
                id = "base-pack",
                version = 1,
                manifestUrl = "https://example.test/base/manifest.json",
                baseUrl = "https://example.test/base",
            )
            val childEntry = RemotePackEntry(
                id = "child-pack",
                version = 1,
                manifestUrl = "https://example.test/child/manifest.json",
                baseUrl = "https://example.test/child",
            )
            val installer = PackInstaller(
                FakeHttpTransport(
                    mapOf(
                        baseEntry.manifestUrl to baseManifest,
                        "${baseEntry.baseUrl}/events.json.gz" to basePayload,
                        childEntry.manifestUrl to childManifest,
                        "${childEntry.baseUrl}/events.json.gz" to childPayload,
                    ),
                ),
                storage,
            )

            val res = installer.installWithDependencies(
                entry = childEntry,
                installedPacks = emptyList(),
                catalog = listOf(baseEntry, childEntry),
            )
            assertTrue(res is InstallResult.Installed)
            assertEquals(listOf("base-pack", "child-pack"), storage.listInstalled().sorted())

            // 离线本地导入：校验通过后原子落盘
            val localPayload = "[]".encodeToByteArray()
            val localManifest = manifestBytes("local-pack", version = 1, payload = localPayload)
            val localRes = installer.importLocalPack(
                manifestBytes = localManifest,
                files = mapOf("events.json.gz" to localPayload),
            )
            assertTrue(localRes is InstallResult.Installed)
            assertTrue("local-pack" in storage.listInstalled())

            // 单包 manifest.json 直链安装：自动推导 baseUrl 并完成 SHA-256 校验落盘
            val directRes = installer.installFromManifestUrl("https://example.test/base/manifest.json")
            assertTrue(directRes is InstallResult.Installed)
            assertEquals("base-pack", directRes.manifest.id)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun installWithDependenciesValidatesManifestBeforeDepsAndFetchesOnce() = runTest {
        val tempRoot = Files.createTempDirectory("yuji-pack-dep-guard").toFile()
        try {
            val storage = platformPackStorage(tempRoot.absolutePath)
            val basePayload = "[]".encodeToByteArray()
            val childPayload = "[]".encodeToByteArray()
            val baseManifest = manifestBytes("base-pack", version = 1, payload = basePayload)
            val childManifest = """
                {
                  "id": "child-pack",
                  "version": 1,
                  "kind": "CONTENT",
                  "scope": {"dynasties": ["tang"], "from": 618, "to": 907, "dimensions": ["EVENTS"]},
                  "license": "GPL-3.0",
                  "priority": 20,
                  "merge": "OVERLAY",
                  "requiresBaseSchema": ${PackSchema.BASE_VERSION},
                  "dependencies": [{"id": "base-pack", "minVersion": 1}],
                  "files": [{"path": "events.json.gz", "sha256": "${Sha256.hex(childPayload)}", "bytes": ${childPayload.size}}]
                }
            """.trimIndent().encodeToByteArray()

            val baseEntry = RemotePackEntry(
                id = "base-pack",
                version = 1,
                manifestUrl = "https://example.test/base/manifest.json",
                baseUrl = "https://example.test/base",
                manifestSha256 = Sha256.hex(baseManifest),
            )
            val childEntry = RemotePackEntry(
                id = "child-pack",
                version = 1,
                manifestUrl = "https://example.test/child/manifest.json",
                baseUrl = "https://example.test/child",
                manifestSha256 = Sha256.hex(childManifest),
            )
            val transport = FakeHttpTransport(
                mapOf(
                    baseEntry.manifestUrl to baseManifest,
                    "${baseEntry.baseUrl}/events.json.gz" to basePayload,
                    childEntry.manifestUrl to childManifest,
                    "${childEntry.baseUrl}/events.json.gz" to childPayload,
                ),
            )
            val installer = PackInstaller(transport, storage)

            // 1. manifestSha256 不匹配必须在安装任何前置依赖之前直接拒绝
            val badRes = installer.installWithDependencies(
                entry = childEntry.copy(manifestSha256 = "0".repeat(64)),
                installedPacks = emptyList(),
                catalog = listOf(baseEntry, childEntry),
            )
            assertTrue(badRes is InstallResult.Failed)
            assertTrue(storage.listInstalled().isEmpty(), "父包清单校验失败时不应残留已安装的前置依赖")

            // 2. 合法安装：child manifest.json 仅拉取一次（不再重复下载）
            transport.requestCounts.clear()
            val okRes = installer.installWithDependencies(
                entry = childEntry,
                installedPacks = emptyList(),
                catalog = listOf(baseEntry, childEntry),
            )
            assertTrue(okRes is InstallResult.Installed)
            assertEquals(1, transport.requestCounts[childEntry.manifestUrl])
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun importLocalPackRejectsDuplicateFilePath() = runTest {
        val tempRoot = Files.createTempDirectory("yuji-pack-dup-path").toFile()
        try {
            val storage = platformPackStorage(tempRoot.absolutePath)
            val payload = "[]".encodeToByteArray()
            val sha = Sha256.hex(payload)
            val dupManifest = """
                {
                  "id": "dup-pack",
                  "version": 1,
                  "kind": "CONTENT",
                  "scope": {"dynasties": ["tang"], "from": 618, "to": 907, "dimensions": ["EVENTS"]},
                  "license": "GPL-3.0",
                  "priority": 20,
                  "merge": "OVERLAY",
                  "requiresBaseSchema": ${PackSchema.BASE_VERSION},
                  "files": [
                    {"path": "events.json.gz", "sha256": "$sha", "bytes": ${payload.size}},
                    {"path": "events.json.gz", "sha256": "$sha", "bytes": ${payload.size}}
                  ]
                }
            """.trimIndent().encodeToByteArray()
            val installer = PackInstaller(FakeHttpTransport(emptyMap()), storage)
            val res = installer.importLocalPack(dupManifest, mapOf("events.json.gz" to payload))
            assertTrue(res is InstallResult.Failed)
            assertTrue(res.reason.contains("重复声明"))
            assertTrue(storage.listInstalled().isEmpty())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun rejectsActualResponseExceedingByteCap() = runTest {
        val tempRoot = Files.createTempDirectory("yuji-pack-cap").toFile()
        try {
            val storage = platformPackStorage(tempRoot.absolutePath)
            val oversizedCatalog = ByteArray((PackInstaller.MAX_MANIFEST_BYTES + 1).toInt()) { ' '.code.toByte() }
            val installer = PackInstaller(
                FakeHttpTransport(mapOf("https://example.test/catalog.json" to oversizedCatalog)),
                storage,
            )
            val res = installer.fetchCatalog("https://example.test/catalog.json")
            assertTrue(res.isFailure, "超过上限的响应体必须被拒绝")
            assertTrue(res.exceptionOrNull()?.message?.contains("上限") == true)
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
