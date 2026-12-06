package app.yuji.atlas.core.ai

import app.yuji.atlas.core.pack.Dimension

/**
 * 工具包插件接缝（对标 Firefly `toolpackages/`）：
 * 按领域成组注册只读工具，并声明其依赖的数据维度；用户未装对应数据包时自动禁用，
 * 不向模型暴露空工具，省 token 且避免误调用。
 */
interface AtlasToolPackage {
    val id: String
    val requiredDimensions: Set<Dimension> get() = emptySet()
    fun tools(): List<AtlasTool>
}

/** 根据当前已启用的数据维度动态装配 [ToolRegistry]。 */
class ToolPackageRegistry(private val packages: List<AtlasToolPackage>) {
    fun buildRegistry(availableDimensions: Set<Dimension>): ToolRegistry {
        val active = packages
            .filter { pkg -> pkg.requiredDimensions.all { it in availableDimensions } }
            .flatMap { it.tools() }
        return ToolRegistry(active)
    }

    fun activePackageIds(availableDimensions: Set<Dimension>): List<String> =
        packages
            .filter { pkg -> pkg.requiredDimensions.all { it in availableDimensions } }
            .map { it.id }
}
