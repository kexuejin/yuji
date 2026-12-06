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
     * v0.4.0：PERSONS 维度落地（包可声明式新增人物画像，declare-before-use）。
     * 升版是为了让旧 App 明确拒绝新包（旧 App 解码未知维度会解析失败），
     * 而不是静默忽略后留下死链。旧包（requiresBaseSchema ≤ 4）继续放行。
     */
    const val BASE_VERSION = 4
}
