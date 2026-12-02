/**
 * 文件作用：校验最近最少使用缓存的淘汰顺序和容量调整。
 */
package com.dshmobile.app

import com.dshmobile.app.core.util.LruCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LruCacheTest {
    @Test
    fun evictsLeastRecentlyUsed() {
        val evicted = mutableListOf<String>()
        val cache = LruCache<String, String>(2) { evicted.add(it) }
        cache.put("a", "A")
        cache.put("b", "B")
        assertEquals("A", cache.get("a"))
        cache.put("c", "C")
        assertEquals(listOf("B"), evicted)
        assertEquals(setOf("a", "c"), cache.keys())
        assertNull(cache.get("b"))
    }

    @Test
    fun resizeEvictsImmediately() {
        val evicted = mutableListOf<String>()
        val cache = LruCache<String, String>(3) { evicted.add(it) }
        cache.put("a", "A")
        cache.put("b", "B")
        cache.put("c", "C")
        cache.resize(1)
        assertEquals(listOf("A", "B"), evicted)
        assertEquals(setOf("c"), cache.keys())
    }

    @Test
    fun removeWhereEvictsOnlyMatches() {
        val evicted = mutableListOf<String>()
        val cache = LruCache<String, String>(4) { evicted.add(it) }
        cache.put("m1/i1", "one")
        cache.put("m1/i2", "two")
        cache.put("m2/i3", "three")
        cache.removeWhere { it.startsWith("m1/") }
        assertEquals(listOf("one", "two"), evicted)
        assertEquals(setOf("m2/i3"), cache.keys())
    }

    @Test
    fun replacingKeyEvictsOldValue() {
        val evicted = mutableListOf<String>()
        val cache = LruCache<String, String>(2) { evicted.add(it) }
        cache.put("a", "old")
        cache.put("a", "new")
        assertEquals(listOf("old"), evicted)
        assertEquals("new", cache.get("a"))
    }

    @Test
    fun clearEvictsEverything() {
        val evicted = mutableListOf<String>()
        val cache = LruCache<String, String>(2) { evicted.add(it) }
        cache.put("a", "A")
        cache.put("b", "B")
        cache.clear()
        assertEquals(listOf("A", "B"), evicted)
        assertEquals(emptySet<String>(), cache.keys())
    }
}
