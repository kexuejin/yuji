package app.yuji.atlas.core.pack

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 包选择与冲突判定的纯逻辑（无 IO、无 UI），这样规则可以被单测与构建门禁共用。
 *
 * 关键不变量：
 * 1. 同一 (朝代, 年份, 维度) 至多一个 REPLACE/OVERRIDE 生效；
 * 2. OVERLAY 可以多优先级同时生效（按 `(priority 升序, id 升序)` 叠加）；
 * 3. 任何校验失败都返回明确原因，不允许"装上了但没生效"。
 */
object PackResolver {

    sealed interface Decision {
        data class Apply(val winners: List<PackManifest>, val mode: MergeMode) : Decision
        data class Reject(val reason: String) : Decision
    }

    /**
     * 解析原始清单 JSON，并校验：
     * 1. 反序列化（`ignoreUnknownKeys = true` 支持未来增量字段）；
     * 2. 检查原始 `scope.dimensions` 字符串：未知维度若不在 `scope.optionalDimensions` 内直接拒绝；
     * 3. 调用 [validate] 校验结构、协议版本、体积与文件名安全规则。
     */
    fun decodeAndValidate(
        rawJson: String,
        json: Json,
        baseSchema: Int = PackSchema.BASE_VERSION,
    ): Pair<PackManifest?, List<String>> {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull()
            ?: return null to listOf("清单解析失败：不是合法 JSON 对象")
        val manifest = runCatching { json.decodeFromString<PackManifest>(rawJson) }.getOrNull()
            ?: return null to listOf("清单解析失败：关键字段缺失或类型错误")

        val errors = validate(manifest, baseSchema).toMutableList()
        val rawDims = runCatching {
            root["scope"]?.jsonObject?.get("dimensions")?.jsonArray
                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
        }.getOrNull().orEmpty()
        val optSet = manifest.scope.optionalDimensions.map { it.trim().uppercase() }.toSet()
        val knownDims = Dimension.entries.filter { it != Dimension.UNKNOWN }.map { it.name }.toSet()
        for (dim in rawDims) {
            val upper = dim.uppercase()
            if (upper !in knownDims && upper !in optSet) {
                errors += "包声明了未识别的必选维度 $dim（不在 optionalDimensions 中），当前应用无法安全装载"
            }
        }
        return manifest to errors
    }

    /** 清单自身的合法性（构建期同样调用这份规则）。 */
    fun validate(manifest: PackManifest, baseSchema: Int = PackSchema.BASE_VERSION): List<String> {
        val errors = mutableListOf<String>()
        if (manifest.protocolVersion !in 1..PackSchema.PROTOCOL_VERSION) {
            errors += "不支持的扩展包协议版本：${manifest.protocolVersion}（当前支持 ≤ ${PackSchema.PROTOCOL_VERSION}）"
        }
        if (manifest.id.isBlank()) {
            errors += "id 不能为空"
        } else if (manifest.id.contains('/') || manifest.id.contains('\\') || manifest.id.contains("..") || manifest.id.startsWith('.')) {
            errors += "非法扩展包 id（禁止路径分隔符或隐藏前缀）：${manifest.id}"
        }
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
        for (file in manifest.files) {
            if (file.path.isBlank() || file.path.contains('/') || file.path.contains('\\') || file.path.contains("..")) {
                errors += "非法文件路径（仅允许单段文件名）：${file.path}"
            }
            val rawBytes = file.uncompressedBytes
            if (rawBytes != null && (rawBytes < 0L || rawBytes > PackSchema.MAX_UNCOMPRESSED_FILE_BYTES)) {
                errors += "${file.path} 解压后体积 $rawBytes 超出上限（最大 ${PackSchema.MAX_UNCOMPRESSED_FILE_BYTES} 字节）"
            }
        }
        return errors
    }

    /** 检查包间依赖是否满足；返回 `packId -> 缺失依赖原因列表`。 */
    fun validateDependencies(packs: List<PackManifest>): Map<String, List<String>> {
        val byId = packs.associateBy { it.id }
        val failures = linkedMapOf<String, List<String>>()
        for (pack in packs) {
            if (pack.dependencies.isEmpty()) continue
            val missing = pack.dependencies.mapNotNull { dep ->
                val found = byId[dep.id]
                when {
                    found == null -> "缺少前置依赖包 ${dep.id}（要求 version ≥ ${dep.minVersion}）"
                    found.version < dep.minVersion ->
                        "前置依赖包 ${dep.id} 版本过低（当前 ${found.version}，要求 ≥ ${dep.minVersion}）"
                    else -> null
                }
            }
            if (missing.isNotEmpty()) failures[pack.id] = missing
        }
        return failures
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

        if (eligible.none { it.merge != MergeMode.OVERLAY }) {
            return Decision.Apply(
                eligible.sortedWith(compareBy({ it.priority }, { it.id })),
                MergeMode.OVERLAY,
            )
        }

        val topPriority = eligible.maxOf { it.priority }
        val top = eligible.filter { it.priority == topPriority }
        val strict = top.filter { it.merge != MergeMode.OVERLAY }

        return when {
            strict.size > 1 -> Decision.Reject(
                "同优先级($topPriority)的覆盖包冲突：${strict.joinToString { it.id }}，请显式设置 priority"
            )
            strict.size == 1 -> Decision.Apply(listOf(strict.single()), strict.single().merge)
            else -> Decision.Apply(
                eligible.sortedWith(compareBy({ it.priority }, { it.id })),
                MergeMode.OVERLAY,
            )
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
