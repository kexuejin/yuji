package app.yuji.atlas.core.pack

/**
 * base 数据 schema 的单一权威值。
 *
 * 三处必须共用同一个数，否则会出现「仓库加载了 base、包却按另一个 schema 判兼容」的裂脑：
 * - `AtlasRepository.BASE_SCHEMA_VERSION`（仓库拒绝不匹配的 base 数据）；
 * - `PackResolver.validate(..., baseSchema)`（包声明 requiresBaseSchema 更高即拒绝）；
 * - `tools/build-data/verify_packs.py`（构建期要求示范包与 base 完全对齐）。
 */
object PackSchema {
    /**
     * v1 / Schema 5：Pack Protocol v1（`protocolVersion = 1`、时态/溯源 RELATIONS、THEMES 维度、
     * `optionalDimensions` 优雅降级、包间 `dependencies`、`files[].dimension` 与 8 MiB 解压上限）。
     */
    const val BASE_VERSION = 5
    const val PROTOCOL_VERSION = 1
    const val MAX_UNCOMPRESSED_FILE_BYTES = 8L * 1024L * 1024L
}
