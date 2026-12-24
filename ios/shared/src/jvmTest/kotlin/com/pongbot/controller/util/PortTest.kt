package com.pongbot.controller.util

import com.pongbot.controller.model.JSONArray
import com.pongbot.controller.model.JSONObject
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The stand-ins for what Android gave the app for free: they must answer exactly like the originals. */
class PortTest {
    @Test
    fun formatMatchesJavaStringFormat() {
        val random = Random(42)
        val patterns = listOf("%.0f", "%.1f", "%.2f", "%.3f", "%+.1f", "%+.2f", "%5.1f", "%f")
        val values = listOf(0.0, -0.0, 0.5, 1.5, 2.5, -0.5, 0.125, 2.675, 1.005, 0.045, -0.04, -0.001, 9.995, 99.95, 999.5,
            1e-7, 5e-7, 123456.789, 1e7, 12345678.9, -3.14159, 0.05, 0.15, 0.25, 0.35, 10.6, 2.03, 1609.4999) +
            List(2000) { (random.nextDouble() - 0.5) * 10.0 * 10.0.pow(random.nextInt(-3, 5)) }
        for (pattern in patterns) {
            for (value in values) {
                assertEquals("$pattern of $value", String.format(Locale.US, pattern, value), format(pattern, value))
            }
        }
        val mixed = "Top wheel %d, %.1f m/s, launched %.0f° up, %s, 100%%"
        assertEquals(String.format(Locale.US, mixed, 750, 9.25, 12.5, "ok"), format(mixed, 750, 9.25, 12.5, "ok"))
        assertEquals(String.format(Locale.US, "t%d is level", 406), format("t%d is level", 406))
    }

    private fun Double.pow(n: Int) = Math.pow(this, n.toDouble())

    @Test
    fun jsonReadsAndWritesLikeOrgJson() {
        val o = JSONObject().put("name", "Short, then long").put("seconds", 2.0).put("balls", 3).put("id", 1234567890123L)
            .put("on", true).put("gone", null)
        o.put("list", JSONArray().put(JSONObject().put("x", 1.5)))
        val back = JSONObject(o.toString())
        assertEquals("Short, then long", back.getString("name"))
        assertEquals(2.0, back.getDouble("seconds"), 0.0)
        assertEquals(3, back.getInt("balls"))
        assertEquals(1234567890123L, back.getLong("id"))
        assertTrue(back.getBoolean("on"))
        assertFalse(back.has("gone"))
        assertEquals(1.5, back.getJSONArray("list").getJSONObject(0).getDouble("x"), 0.0)
        // What org.json allows: ints read as doubles, doubles as ints, numbers as strings, defaults for missing keys
        val text = JSONObject("""{"a":2,"b":2.7,"c":"x","n":{"k":1}}""")
        assertEquals(2.0, text.getDouble("a"), 0.0)
        assertEquals(2, text.getInt("b"))
        assertEquals("2", text.getString("a"))
        assertEquals(7.5, text.optDouble("missing", 7.5), 0.0)
        assertEquals(4, text.optInt("missing", 4))
        assertTrue(text.optBoolean("missing", true))
        assertEquals(null, text.optJSONObject("c"))
        assertEquals(1, text.optJSONObject("n")!!.getInt("k"))
        assertEquals(2, JSONArray("""[{"a":1},{"a":2}]""").length())
    }

    @Test(expected = Exception::class)
    fun missingKeysThrowLikeOrgJson() {
        JSONObject("{}").getString("name")
    }

    @Test
    fun lruCacheKeepsTheMostRecentlyUsed() {
        val cache = LruCache<Int, String>(2)
        var computed = 0
        fun get(k: Int) = cache.getOrPut(k) { computed++; "v$k" }
        get(1); get(2); get(1); get(3) // 2 is the least recently used: it goes
        assertEquals(3, computed)
        get(1)
        assertEquals(3, computed)
        get(2)
        assertEquals(4, computed)
        assertEquals(2, cache.size)
    }
}
