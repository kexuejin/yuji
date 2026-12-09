package app.yuji.atlas.core

import app.yuji.atlas.generated.resources.Res

/** 包装函数式读取（测试/旧构造器兼容）：内部与 [readBytes] 同契约。 */
class LambdaAssetSource(
    private val reader: suspend (String) -> ByteArray,
) : AssetSource {
    override val id: String = "lambda"

    override suspend fun read(path: String): ByteArray? =
        runCatching { reader(path) }.getOrNull()

    override suspend fun list(prefix: String): List<String> = emptyList()
}

/** composeResources 内置资产：App 的保底来源，永远存在。 */
class BundledAssetSource : AssetSource {
    override val id: String = "bundled"

    override suspend fun read(path: String): ByteArray? {
        runCatching { Res.readBytes(path) }.getOrNull()?.let { return it }
        // Android 侧 compose 插件把 composeResources 拷进 assets/ 时会按 AGP 的压缩资源约定
        // 去掉 `.gz` 后缀（原名 lore.json.gz → assets 里是 lore.json，读取时透明解压），
        // 按原路径找不到就退一步按去后缀路径再读一次。普通平台第一次就能命中，不受影响。
        if (path.endsWith(".gz")) {
            return runCatching { Res.readBytes(path.removeSuffix(".gz")) }.getOrNull()
        }
        return null
    }

    override suspend fun list(prefix: String): List<String> = emptyList()
}
