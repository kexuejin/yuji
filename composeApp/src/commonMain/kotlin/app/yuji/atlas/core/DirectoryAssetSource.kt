package app.yuji.atlas.core

/**
 * 外部目录资产源：用于下载的数据包 / 语言包 / 音频。
 *
 * 路径语义与 composeResources 一致（如 `files/atlas/snapshots/index.json.gz`），
 * 因此可以和 [BundledAssetSource] 直接组成链，无需两套路径。
 */
expect class DirectoryAssetSource(root: String) : AssetSource
