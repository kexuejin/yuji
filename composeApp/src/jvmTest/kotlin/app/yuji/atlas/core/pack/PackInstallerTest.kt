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
        override suspend fun getJson(url: String, headers: Map<String, String>, timeoutMs: Long): HttpResponse {
            val bytes = files[url] ?: return HttpResponse(404, "", "Not found: $url")
            return HttpResponse(200, bytes.decodeToString())
        }

        override suspend fun getBytes(url: String, headers: Map<String, String>, timeoutMs: Long): BinaryHttpResponse {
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
}
