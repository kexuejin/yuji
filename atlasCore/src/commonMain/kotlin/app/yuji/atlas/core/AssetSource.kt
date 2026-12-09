package app.yuji.atlas.core

/**
 * 资产来源：数据包、语言包、音频、图标等一切「可替换的字节」的统一入口。
 *
 * 为什么要有这一层：数据不能永远编译进 APK。内置包是保底，外部目录（下载/更新）
 * 是常态。上层（AtlasRepository、PackStore）只认这个接口，不认 composeResources、
 * 也不认文件系统——换实现不动业务代码。
 *
 * 纪律：
 * - 读取失败返回 null，不抛异常（缺文件是常态：可选包、没下载的音频）。
 * - 同一路径多个来源时，**先注册者优先**（内置 → 外部覆盖的前提是顺序可配置）。
 */
interface AssetSource {
    /** 稳定标识，用于状态展示与测试断言，如 "bundled" / "packs/tang-detail"。 */
    val id: String

    suspend fun read(path: String): ByteArray?

    /** 列出前缀下所有文件（相对路径），用于装配与完整性检查。 */
    suspend fun list(prefix: String): List<String>
}

/** 内存实现：测试与"内置最小资产"用。 */
class InMemoryAssetSource(
    override val id: String,
    private val files: Map<String, ByteArray>,
) : AssetSource {
    override suspend fun read(path: String): ByteArray? = files[path]

    override suspend fun list(prefix: String): List<String> =
        files.keys.filter { it.startsWith(prefix) }.sorted()
}

/**
 * 组合来源：按顺序尝试，先命中者生效。
 *
 * 典型配置：`CompositeAssetSource("bundled", "external")` —— 外部包覆盖内置，
 * 外部缺失时回退内置；反过来则用于"只读内置、忽略脏外部"。
 */
class CompositeAssetSource(
    private val sources: List<AssetSource>,
) : AssetSource {
    init {
        require(sources.isNotEmpty()) { "CompositeAssetSource 至少需要一个来源" }
    }

    override val id: String = sources.joinToString("+") { it.id }

    override suspend fun read(path: String): ByteArray? {
        for (source in sources) {
            source.read(path)?.let { return it }
        }
        return null
    }

    override suspend fun list(prefix: String): List<String> =
        sources.flatMap { it.list(prefix) }.distinct().sorted()

    /** 某路径实际来自哪个来源；用于"数据来源"展示与排障。 */
    suspend fun originOf(path: String): String? =
        sources.firstOrNull { it.read(path) != null }?.id
}

/** 包装函数式读取（测试/旧构造器兼容）：内部与 [readBytes] 同契约。 */
class LambdaAssetSource(
    private val reader: suspend (String) -> ByteArray,
) : AssetSource {
    override val id: String = "lambda"

    override suspend fun read(path: String): ByteArray? =
        runCatching { reader(path) }.getOrNull()

    override suspend fun list(prefix: String): List<String> = emptyList()
}

/** 空资产源：无参构造 AtlasRepository 并走 loadFromJsonText() 时使用，零外部依赖。 */
object EmptyAssetSource : AssetSource {
    override val id: String = "empty"
    override suspend fun read(path: String): ByteArray? = null
    override suspend fun list(prefix: String): List<String> = emptyList()
}
