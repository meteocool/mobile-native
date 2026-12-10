package com.meteocool.app.map

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Turns plain Kotlin maps, lists, strings, numbers and booleans into JSON, so
 * style layers and expressions read as they do in a MapLibre style file.
 */
fun js(value: Any?): JsonElement = when (value) {
    null -> JsonNull
    is JsonElement -> value
    is String -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    is Boolean -> JsonPrimitive(value)
    is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k.toString() to js(v) })
    is List<*> -> JsonArray(value.map(::js))
    else -> error("Not JSON: $value")
}
