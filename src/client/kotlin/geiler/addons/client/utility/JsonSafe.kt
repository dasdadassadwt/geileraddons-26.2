@file:JvmName("JsonSafe")

package geiler.addons.client.utility

import com.google.gson.JsonElement
import com.google.gson.JsonObject

/*
 * Tolerant Gson readers for files and API replies the mod does not own: a missing key or a value of the wrong type is
 * null (false for [bool]), never an exception. Import the ones you use (`import geiler.addons.client.utility.str`).
 */

/** This element as an object, or null. */
fun JsonElement?.obj(): JsonObject? = if (this != null && isJsonObject) asJsonObject else null

fun JsonObject?.obj(key: String): JsonObject? = this?.get(key).obj()

/** A primitive's text (numbers and booleans included), or null for anything else. */
fun JsonElement?.str(): String? = if (this != null && isJsonPrimitive) asString else null

fun JsonObject?.str(key: String): String? = this?.get(key).str()

/** A numeric primitive as a double, or null. */
@JvmName("doubleOrNull")
fun JsonElement?.double(): Double? = if (this != null && isJsonPrimitive && asJsonPrimitive.isNumber) asDouble else null

@JvmName("doubleOrNull")
fun JsonObject?.double(key: String): Double? = this?.get(key).double()

/** A numeric primitive as a long (a fraction is cut off), or null. */
@JvmName("longOrNull")
fun JsonElement?.long(): Long? = if (this != null && isJsonPrimitive && asJsonPrimitive.isNumber) asLong else null

@JvmName("longOrNull")
fun JsonObject?.long(key: String): Long? = this?.get(key).long()

/** A numeric primitive as an int, or null. */
@JvmName("intOrNull")
fun JsonObject?.int(key: String): Int? = this?.get(key)?.let { if (it.isJsonPrimitive && it.asJsonPrimitive.isNumber) it.asInt else null }

/** A boolean primitive, or false. */
fun JsonObject?.bool(key: String): Boolean {
    val element = this?.get(key)
    return element != null && element.isJsonPrimitive && element.asJsonPrimitive.isBoolean && element.asBoolean
}
