package app.yuji.atlas

import app.yuji.atlas.data.LruCache
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 跨平台 LRU 的反向钉（2026-12-01）：
 *
 * 旧实现用 `object : LinkedHashMap(cap, 0.75f, true) { removeEldestEntry }`——JVM 专属，
 * Kotlin/Native 上 `linkedHashMap` 是 final 类、无 accessOrder 构造器，**iOS 直接编不过**，
 * 而 jvmTest 全绿，于是错误被"Android 侧验证通过"掩盖了整整一轮。
 * 这里把 access-order 语义逐条钉死：只留容量、刷访问序、淘汰最久未用，缺一条就翻红。
 */
class LruCacheTest {

    @Test
    fun `exceeding capacity evicts least recently used`() {
        val c = LruCache<String, Int>(2)
        c["a"] = 1
        c["b"] = 2
        c["c"] = 3  // 淘汰 a
        assertEquals(2, c.size)
        assertNull(c["a"], "a 应作为最久未用被淘汰")
        assertEquals(2, c["b"])
        assertEquals(3, c["c"])
        assertEquals(listOf("b", "c"), c.keysInOrder())
    }

    @Test
    fun `get refreshes access order - evicted key changes`() {
        val c = LruCache<String, Int>(2)
        c["a"] = 1
        c["b"] = 2
        assertEquals(1, c["a"], "命中 a")
        c["c"] = 3  // a 刚被访问过，应淘汰 b 而不是 a
        assertNull(c["b"], "b 才是本次最久未用")
        assertEquals(1, c["a"])
        assertEquals(3, c["c"])
        assertEquals(listOf("a", "c"), c.keysInOrder())
    }

    @Test
    fun `overwriting existing key does not grow size and refreshes order`() {
        val c = LruCache<String, Int>(2)
        c["a"] = 1
        c["b"] = 2
        c["a"] = 10  // 覆盖：不增 size，且 a 变最近
        assertEquals(2, c.size)
        assertEquals(listOf("b", "a"), c.keysInOrder())
        c["c"] = 3
        assertNull(c["b"], "b 已是最久未用")
        assertEquals(10, c["a"])
    }

    @Test
    fun `getOrPut computes once and respects recency`() {
        val c = LruCache<String, Int>(2)
        var calls = 0
        val first = c.getOrPut("k") { calls++; 7 }
        val second = c.getOrPut("k") { calls++; 99 }
        assertEquals(7, first)
        assertEquals(7, second, "已存在时不得重算")
        assertEquals(1, calls)
        assertEquals(1, c.size)
    }

    @Test
    fun `capacity must be positive`() {
        assertFailsWith<IllegalArgumentException> { LruCache<String, Int>(0) }
    }

    @Test
    fun `clear and remove drop entries and free capacity`() {
        val c = LruCache<String, Int>(2)
        c["a"] = 1
        c["b"] = 2
        assertTrue(c.remove("a") == 1)
        c["c"] = 3  // 已有空位，b 不该被淘汰
        assertEquals(2, c["b"])
        c.clear()
        assertEquals(0, c.size)
    }
}
