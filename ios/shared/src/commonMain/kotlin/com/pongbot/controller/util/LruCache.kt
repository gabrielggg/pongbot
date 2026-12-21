package com.pongbot.controller.util

/** Keeps the [maxSize] most recently used values, like Java's access-ordered LinkedHashMap with removeEldestEntry. */
class LruCache<K, V>(private val maxSize: Int) {
    private val map = LinkedHashMap<K, V>()

    val size: Int get() = map.size

    fun getOrPut(key: K, compute: () -> V): V {
        if (key in map) {
            // Move it to the newest end
            @Suppress("UNCHECKED_CAST")
            val value = map.remove(key) as V
            map[key] = value
            return value
        }
        val value = compute()
        map[key] = value
        while (map.size > maxSize) map.remove(map.keys.first())
        return value
    }
}
