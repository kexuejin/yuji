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

    override suspend fun read(path: String): ByteArray? =
        runCatching { Res.readBytes(path) }.getOrNull()

    override suspend fun list(prefix: String): List<String> = emptyList()
}
