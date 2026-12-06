package app.yuji.atlas.core.pack

/**
 * 包选择与冲突判定的纯逻辑（无 IO、无 UI），这样规则可以被单测与构建门禁共用。
 *
 * 关键不变量：
 * 1. 同一 (朝代, 年份, 维度) 至多一个 REPLACE/OVERRIDE 生效；
 * 2. OVERLAY 可以多个同时生效（各自补自己的实体），但同 id 冲突由上层按实体判；
 * 3. 任何校验失败都返回明确原因，不允许"装上了但没生效"。
 */
object PackResolver {

    sealed interface Decision {
        data class Apply(val winners: List<PackManifest>, val mode: MergeMode) : Decision
        data class Reject(val reason: String) : Decision
    }

    /** 清单自身的合法性（构建期同样调用这份规则）。 */
    fun validate(manifest: PackManifest, baseSchema: Int = PackSchema.BASE_VERSION): List<String> {
        val errors = mutableListOf<String>()
        if (manifest.id.isBlank()) errors += "id 不能为空"
        // 包里声明的 base schema 比当前应用更新 → 数据可能缺字段，明确拒绝而不是「装了没效果」；
        // 反向（旧包声明的 schema 更旧）必须放行，否则每次升 base 都要重发全部内容包。
        if (manifest.requiresBaseSchema > baseSchema) {
            errors += "包需要 base schema ${manifest.requiresBaseSchema}，当前为 $baseSchema；请先更新数据包"
        }
        if (manifest.version < 1) errors += "version 必须 ≥ 1"
        if (manifest.priority < 0) errors += "priority 不能为负"
        if (manifest.kind == PackKind.GEOMETRY && manifest.merge != MergeMode.REPLACE) {
            errors += "GEOMETRY 包必须声明 merge=REPLACE"
        }
        if (manifest.merge == MergeMode.REPLACE && !manifest.scope.hasYearRange()) {
            errors += "REPLACE 包必须声明 from/to 完整年份区间"
        }
        if (manifest.merge == MergeMode.OVERRIDE && manifest.reviewedBy.isNullOrBlank()) {
            errors += "OVERRIDE 包必须经人审（reviewedBy 非空）"
        }
        if (manifest.kind == PackKind.TRANSLATION && manifest.scope.dimensions.isEmpty()) {
            errors += "TRANSLATION 包必须声明 dimensions"
        }
        return errors
    }

    /**
     * 对某个 (朝代, 年份, 维度) 选出生效包。
     *
     * - 无候选 → Reject
     * - 最高优先级并列且涉及 REPLACE/OVERRIDE → Reject（必须显式定优先级）
     * - 其余取最高优先级的一组：OVERLAY 全部生效，REPLACE/OVERRIDE 只允许一个
     */
    fun select(
        packs: List<PackManifest>,
        dynasty: String,
        year: Int,
        dimension: Dimension,
    ): Decision {
        if (packs.isEmpty()) return Decision.Reject("没有可用的数据包")

        val eligible = packs.filter { it.scope.covers(dynasty, year, dimension) }
        if (eligible.isEmpty()) {
            return Decision.Reject("没有数据包覆盖 $dynasty $year $dimension")
        }

        val structural = eligible.firstNotNullOfOrNull { manifest ->
            validate(manifest).takeIf { it.isNotEmpty() }?.let { "${manifest.id}: ${it.joinToString("；")}" }
        }
        if (structural != null) return Decision.Reject(structural)

        val topPriority = eligible.maxOf { it.priority }
        val top = eligible.filter { it.priority == topPriority }
        val strict = top.filter { it.merge != MergeMode.OVERLAY }

        return when {
            strict.size > 1 -> Decision.Reject(
                "同优先级($topPriority)的覆盖包冲突：${strict.joinToString { it.id }}，请显式设置 priority"
            )
            strict.size == 1 -> Decision.Apply(listOf(strict.single()), strict.single().merge)
            top.size == 1 -> Decision.Apply(top, top.single().merge)
            else -> Decision.Apply(top, MergeMode.OVERLAY)
        }
    }

    /**
     * 找出同 (朝代, 年份, 维度) 下互相竞争的包，供管理界面与门禁报告。
     * 空 dynasties/dimensions 视为全域，null 年份边界视为无界，避免 WORLD_SYNC 等全域包冲突漏检。
     */
    fun conflicts(packs: List<PackManifest>): List<String> {
        val out = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        for (a in packs) {
            for (b in packs) {
                if (a.id >= b.id) continue
                if (a.merge == MergeMode.OVERLAY && b.merge == MergeMode.OVERLAY) continue
                if (a.priority != b.priority) continue

                val dynOverlap = scopesOverlap(a.scope.dynasties, b.scope.dynasties)
                val dimOverlap = scopesOverlap(a.scope.dimensions, b.scope.dimensions)
                val yearOverlap = yearsOverlap(a.scope.from, a.scope.to, b.scope.from, b.scope.to)
                if (!dynOverlap || !dimOverlap || !yearOverlap) continue

                val label = when {
                    a.scope.dynasties.isEmpty() && b.scope.dynasties.isEmpty() -> "全域"
                    a.scope.dynasties.isEmpty() -> b.scope.dynasties.sorted().joinToString(",")
                    b.scope.dynasties.isEmpty() -> a.scope.dynasties.sorted().joinToString(",")
                    else -> a.scope.dynasties.intersect(b.scope.dynasties.toSet()).sorted().joinToString(",")
                }
                val key = "${a.id}:${b.id}:${a.priority}"
                if (seen.add(key)) {
                    out += "包 ${a.id} 与 ${b.id} 在 [$label] 同优先级(${a.priority})竞争"
                }
            }
        }
        return out
    }

    private fun <T> scopesOverlap(a: List<T>, b: List<T>): Boolean =
        a.isEmpty() || b.isEmpty() || a.any { it in b }

    private fun yearsOverlap(aFrom: Int?, aTo: Int?, bFrom: Int?, bTo: Int?): Boolean {
        val lo = maxOf(aFrom ?: Int.MIN_VALUE, bFrom ?: Int.MIN_VALUE)
        val hi = minOf(aTo ?: Int.MAX_VALUE, bTo ?: Int.MAX_VALUE)
        return lo <= hi
    }
}
