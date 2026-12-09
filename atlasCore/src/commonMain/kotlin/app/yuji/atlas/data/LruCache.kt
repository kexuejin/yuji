package app.yuji.atlas.data

/**
 * 有界 LRU 缓存（access-order：每次 get 刷新该键为最近使用，超上限淘汰最久未用）。
 *
 * 为什么不用 `object : LinkedHashMap<K, V>(cap, 0.75f, true) { override fun removeEldestEntry(...) }`：
 * 那是 **JVM 专属**写法。commonMain 里 `LinkedHashMap` 解析到 `kotlin.collections.LinkedHashMap`，
 * 在 JVM 上它被 typealias 成 `java.util.LinkedHashMap`（有三参构造器 + accessOrder + removeEldestEntry），
 * 所以在 Android/jvmTest 上一直是绿的；在 Kotlin/Native 上它是 **final 类**，没有 accessOrder 构造器、
 * 也没有 removeEldestEntry —— 直接编译失败：
 *
 * ```
 * e: AtlasRepository.kt:32:42 This type is final, so it cannot be extended.
 * e: AtlasRepository.kt:33:9 Argument type mismatch: actual type is 'Int', but 'Array<String>' was expected.
 * ```
 *
 * 也就是说 iOS 侧从批次3（快照几何缓存）起就编不过，iPad 基准一直冻在更早的构建上。
 * 跨平台容器只能建立在 Kotlin 标准库的**可移植**部分之上：`LinkedHashMap`（保留插入序）+
 * 「取走再放回」刷新访问序 + 超限淘汰 `keys.first()`。语义与 accessOrder=true 等价，
 * 由 `LruCacheTest` 逐条钉住（淘汰顺序 / 访问刷新 / 容量下界）。
 */
class LruCache<K, V>(private val maxSize: Int) {
    init {
        require(maxSize > 0) { "LruCache maxSize 必须 > 0，实际 $maxSize" }
    }

    private val lock = PlatformLock()
    private val map = LinkedHashMap<K, V>()

    val size: Int get() = lock.withLock { map.size }

    /** 取值并把该键标记为最近使用。 */
    operator fun get(key: K): V? = lock.withLock {
        val v = map.remove(key) ?: return@withLock null
        map[key] = v
        v
    }

    /** 写入并把该键标记为最近使用；超出上限时淘汰最久未用的键。 */
    operator fun set(key: K, value: V) = lock.withLock {
        map.remove(key)
        map[key] = value
        while (map.size > maxSize) {
            // LinkedHashMap 保留插入序，首个键即最久未用
            val eldest = map.keys.first()
            map.remove(eldest)
        }
    }

    /**
     * 与 `MutableMap.getOrPut` 同签名，命中时同样刷新访问序。
     * 必须 `inline`：调用点在 `withContext(Dispatchers.Default)` 里传入带挂起调用的 lambda
     * （解压 + 反序列化），非 inline 时编译器报「Suspension functions can only be called within coroutine body」。
     * 锁仅包裹读/写操作，绝不在持有 OS 锁期间执行挂起体。
     */
    inline fun getOrPut(key: K, defaultValue: () -> V): V = get(key) ?: defaultValue().also { set(key, it) }

    fun remove(key: K): V? = lock.withLock { map.remove(key) }

    fun containsKey(key: K): Boolean = lock.withLock { map.containsKey(key) }

    fun clear() = lock.withLock { map.clear() }

    /** 当前内容快照（最久未用在前），供测试断言淘汰顺序。 */
    fun keysInOrder(): List<K> = lock.withLock { map.keys.toList() }
}
