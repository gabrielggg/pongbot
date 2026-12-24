package com.pongbot.controller.model

/** Text kept on the phone between runs, by key: NSUserDefaults on iPhone. */
interface KeyValueStore {
    fun getString(key: String, fallback: String?): String?

    fun putString(key: String, value: String)
}

/** Kept in memory only, for tests and screenshots. */
class MemoryStore : KeyValueStore {
    private val values = mutableMapOf<String, String>()

    override fun getString(key: String, fallback: String?): String? = values[key] ?: fallback

    override fun putString(key: String, value: String) {
        values[key] = value
    }
}
