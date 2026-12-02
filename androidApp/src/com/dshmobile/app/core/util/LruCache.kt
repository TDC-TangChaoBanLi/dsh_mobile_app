/**
 * 文件作用：带容量上限的最近最少使用缓存，供 WebView 后台页面复用等场景使用。
 */
package com.dshmobile.app.core.util

class LruCache<K, V>(
    limit: Int,
    private val onEvict: (V) -> Unit = {},
) {
    private var capacity = limit.coerceAtLeast(0)
    private val entries = LinkedHashMap<K, V>(16, 0.75f, true)

    /** 读取并标记为最近使用。 */
    @Synchronized
    fun get(key: K): V? = entries[key]

    /** 写入一项；超出容量时按最近最少使用顺序淘汰。 */
    @Synchronized
    fun put(key: K, value: V) {
        val previous = entries.put(key, value)
        if (previous != null && previous !== value) onEvict(previous)
        trimLocked()
    }

    /** 移除一项，不触发淘汰回调。 */
    @Synchronized
    fun remove(key: K): V? = entries.remove(key)

    /** 清空全部项，并对每一项触发淘汰回调。 */
    @Synchronized
    fun clear() {
        val removed = entries.values.toList()
        entries.clear()
        removed.forEach(onEvict)
    }

    /** 调整容量；缩小时立即淘汰多余项。 */
    @Synchronized
    fun resize(limit: Int) {
        capacity = limit.coerceAtLeast(0)
        trimLocked()
    }

    /** 当前所有键的快照。 */
    @Synchronized
    fun keys(): Set<K> = entries.keys.toSet()

    /** 移除满足条件的项，并对被移除项触发淘汰回调。 */
    @Synchronized
    fun removeWhere(predicate: (K) -> Boolean) {
        val removed = mutableListOf<V>()
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (predicate(entry.key)) {
                removed.add(entry.value)
                iterator.remove()
            }
        }
        removed.forEach(onEvict)
    }

    private fun trimLocked() {
        val removed = mutableListOf<V>()
        val iterator = entries.entries.iterator()
        while (entries.size > capacity && iterator.hasNext()) {
            removed.add(iterator.next().value)
            iterator.remove()
        }
        removed.forEach(onEvict)
    }
}
