package com.pongbot.controller.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The part of Android's org.json that the preset store uses, on kotlinx.serialization's JSON, so the store reads
 * and writes the same text as the Android app.
 */
class JSONException(message: String) : Exception(message)

class JSONObject private constructor(private val values: LinkedHashMap<String, Any>) {
    constructor() : this(LinkedHashMap())

    constructor(text: String) : this(
        (parse(text) as? JSONObject ?: throw JSONException("Not a JSON object: ${text.take(40)}")).values,
    )

    fun has(key: String): Boolean = key in values

    /** Puts [value] (a string, number, boolean, JSONObject or JSONArray); null removes the key, like org.json. */
    fun put(key: String, value: Any?): JSONObject {
        if (value == null) values.remove(key) else values[key] = checkValue(value)
        return this
    }

    fun getString(key: String): String = when (val v = get(key)) {
        is String -> v
        is JSONObject, is JSONArray -> throw JSONException("$key is not a string")
        else -> v.toString()
    }

    fun getInt(key: String): Int = toNumber(key, get(key)).toInt()

    fun getLong(key: String): Long = when (val v = get(key)) {
        is Long -> v
        is Int -> v.toLong()
        else -> toNumber(key, v).toLong()
    }

    fun getDouble(key: String): Double = toNumber(key, get(key)).toDouble()

    fun getBoolean(key: String): Boolean = toBoolean(key, get(key)) ?: throw JSONException("$key is not a boolean")

    fun getJSONObject(key: String): JSONObject = get(key) as? JSONObject ?: throw JSONException("$key is not an object")

    fun getJSONArray(key: String): JSONArray = get(key) as? JSONArray ?: throw JSONException("$key is not an array")

    fun optJSONObject(key: String): JSONObject? = values[key] as? JSONObject

    fun optDouble(key: String, fallback: Double): Double =
        values[key]?.let { runCatching { toNumber(key, it).toDouble() }.getOrNull() } ?: fallback

    fun optInt(key: String, fallback: Int): Int =
        values[key]?.let { runCatching { toNumber(key, it).toInt() }.getOrNull() } ?: fallback

    fun optBoolean(key: String, fallback: Boolean): Boolean = values[key]?.let { toBoolean(key, it) } ?: fallback

    private fun get(key: String): Any = values[key] ?: throw JSONException("No value for $key")

    internal fun toElement(): JsonElement = JsonObject(values.mapValues { (_, v) -> element(v) })

    override fun toString(): String = toElement().toString()
}

class JSONArray private constructor(private val items: MutableList<Any>) {
    constructor() : this(mutableListOf())

    constructor(text: String) : this(
        (parse(text) as? JSONArray ?: throw JSONException("Not a JSON array: ${text.take(40)}")).items,
    )

    fun length(): Int = items.size

    fun put(value: Any): JSONArray {
        items.add(checkValue(value))
        return this
    }

    fun getJSONObject(index: Int): JSONObject = items[index] as? JSONObject ?: throw JSONException("Item $index is not an object")

    internal fun toElement(): JsonElement = JsonArray(items.map(::element))

    override fun toString(): String = toElement().toString()

    internal companion object {
        fun of(items: List<Any>) = JSONArray(items.toMutableList())
    }
}

private fun checkValue(value: Any): Any = when (value) {
    is String, is Boolean, is Int, is Long, is JSONObject, is JSONArray -> value
    is Double -> if (value.isNaN() || value.isInfinite()) throw JSONException("JSON can't hold $value") else value
    is Float -> checkValue(value.toDouble())
    is Number -> value.toLong()
    else -> throw JSONException("JSON can't hold a ${value::class.simpleName}")
}

private fun toNumber(key: String, value: Any): Number = when (value) {
    is Number -> value
    is String -> value.toLongOrNull() ?: value.toDoubleOrNull() ?: throw JSONException("$key is not a number")
    else -> throw JSONException("$key is not a number")
}

private fun toBoolean(key: String, value: Any): Boolean? = when (value) {
    is Boolean -> value
    is String -> value.lowercase().toBooleanStrictOrNull()
    else -> null
}

private fun element(value: Any): JsonElement = when (value) {
    is JSONObject -> value.toElement()
    is JSONArray -> value.toElement()
    is String -> JsonPrimitive(value)
    is Boolean -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    else -> throw JSONException("JSON can't hold a ${value::class.simpleName}")
}

private fun parse(text: String): Any {
    val root = try {
        Json.parseToJsonElement(text)
    } catch (e: Exception) {
        throw JSONException(e.message ?: "Bad JSON")
    }
    return fromElement(root) ?: throw JSONException("JSON is null")
}

private fun fromElement(e: JsonElement): Any? = when (e) {
    is JsonNull -> null
    is JsonObject -> JSONObject().also { o -> e.forEach { (k, v) -> o.put(k, fromElement(v)) } }
    is JsonArray -> JSONArray.of(e.mapNotNull(::fromElement))
    is JsonPrimitive -> when {
        e.isString -> e.content
        e.content == "true" -> true
        e.content == "false" -> false
        else -> e.content.toLongOrNull() ?: e.content.toDoubleOrNull() ?: e.content
    }
}
