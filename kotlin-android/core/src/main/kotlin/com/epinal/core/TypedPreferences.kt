package com.epinal.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** Lossless value types for Android SharedPreferences; rejects unknown types rather than dropping them. */
object TypedPreferences {
    fun encode(values: Map<String, *>): String {
        val result = JSONObject()
        for ((key, value) in values.toSortedMap()) {
            val type: String
            val encoded: Any
            when (value) {
                is String -> { type = "string"; encoded = value }
                is Boolean -> { type = "boolean"; encoded = value }
                is Int -> { type = "int"; encoded = value }
                is Long -> { type = "long"; encoded = value }
                is Float -> { if (!value.isFinite()) throw IOException("Préférence numérique invalide."); type = "float"; encoded = value.toDouble() }
                is Set<*> -> {
                    if (value.any { it !is String }) throw IOException("Préférence de type inconnu.")
                    type = "string-set"; encoded = JSONArray(value.map { it as String }.sorted())
                }
                else -> throw IOException("Préférence de type inconnu.")
            }
            result.put(key, JSONObject().put("type", type).put("value", encoded))
        }
        return result.toString()
    }
    fun decode(json: String): Map<String, Any> {
        val input = JSONObject(json)
        val result = mutableMapOf<String, Any>()
        for (key in input.keys()) {
            val entry = input.getJSONObject(key)
            val value: Any = when (entry.getString("type")) {
                "string" -> entry.getString("value")
                "boolean" -> entry.getBoolean("value")
                "int" -> entry.getInt("value")
                "long" -> entry.getLong("value")
                "float" -> entry.getDouble("value").toFloat().also { if (!it.isFinite()) throw IOException("Préférence numérique invalide.") }
                "string-set" -> { val a = entry.getJSONArray("value"); (0 until a.length()).map { a.getString(it) }.toSet() }
                else -> throw IOException("Préférence de type inconnu.")
            }
            result[key] = value
        }
        return result
    }
}
