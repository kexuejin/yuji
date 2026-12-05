package app.yuji.atlas.core

/**
 * 运行时装配：外部目录优先、内置资产兜底。
 *
 * 外部目录布局与 composeResources 完全一致（`files/atlas/...`），
 * 这样下载的包可以原样落盘，无需复制或重命名。
 */
fun defaultAssetSource(): AssetSource {
    val dir = platformDataDir()
    return if (dir != null) {
        CompositeAssetSource(listOf(DirectoryAssetSource(dir), BundledAssetSource()))
    } else {
        BundledAssetSource()
    }
}
