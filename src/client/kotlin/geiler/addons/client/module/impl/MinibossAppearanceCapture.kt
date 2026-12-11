package geiler.addons.client.module.impl

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.mojang.authlib.GameProfile
import geiler.addons.client.utility.JavaStringSemantics
import java.io.IOException
import java.io.StringReader
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.NoSuchAlgorithmException
import java.util.Base64
import java.util.Locale

/** Bounded skin-texture identity parsing used to match profiles against the reviewed appearance catalog. */
class MinibossAppearanceCapture {
    companion object {
        private const val MAX_PROFILE_PROPERTY_CHARS = 32_768
        private const val MAX_JSON_DEPTH = 16
        private const val MAX_JSON_TOKENS = 2_048
        private const val MAX_JSON_STRING_CHARS = 4_096

        @JvmStatic
        fun appearanceIdentity(profile: GameProfile?): AppearanceIdentity? {
            if (profile == null) return null
            for (property in profile.properties().get("textures")) {
                if (property == null) continue
                val identity = appearanceIdentityFromTexturePropertyValue(property.value())
                if (identity != null) return identity
            }
            return null
        }

        @JvmStatic
        fun skinSignature(profile: GameProfile?): String? = appearanceIdentity(profile)?.textureSignature

        /** Hashes only the validated stable texture URL identity; signed payloads and URLs are never emitted. */
        @JvmStatic
        fun skinSignatureFromTexturePropertyValue(encodedValue: String?): String? =
            appearanceIdentityFromTexturePropertyValue(encodedValue)?.textureSignature

        @JvmStatic
        fun appearanceIdentityFromTexturePropertyValue(encodedValue: String?): AppearanceIdentity? {
            if (encodedValue == null || JavaStringSemantics.isBlank(encodedValue)
                || encodedValue.length > MAX_PROFILE_PROPERTY_CHARS
            ) return null
            try {
                val decoded = Base64.getDecoder().decode(encodedValue)
                if (decoded.size > MAX_PROFILE_PROPERTY_CHARS) return null
                val json = String(decoded, StandardCharsets.UTF_8)
                if (!hasBoundedJsonStructure(json)) return null
                val root = JsonParser.parseString(json)
                if (!root.isJsonObject) return null
                val textureSet = objectMember(root.asJsonObject, "textures")
                val skin = objectMember(textureSet, "SKIN")
                val urlElement = skin?.get("url")
                if (urlElement == null || !urlElement.isJsonPrimitive || !urlElement.asJsonPrimitive.isString) return null
                val uri = URI.create(urlElement.asString)
                val path = uri.rawPath
                if (!(("http".equals(uri.scheme, ignoreCase = true) || "https".equals(uri.scheme, ignoreCase = true))
                        && "textures.minecraft.net".equals(uri.host, ignoreCase = true)
                        && uri.rawUserInfo == null && uri.port == -1
                        && uri.rawQuery == null && uri.rawFragment == null
                        && path != null && path.matches(TEXTURE_PATH))
                ) return null
                val canonicalIdentity = "textures.minecraft.net" + path!!.lowercase(Locale.ROOT)
                val signature = "sha256:" + geiler.addons.client.utility.Sha256.hex(canonicalIdentity)
                return AppearanceIdentity(signature, skinModel(skin))
            } catch (_: NoSuchAlgorithmException) {
                return null
            } catch (_: RuntimeException) {
                return null
            }
        }

        private fun skinModel(skin: JsonObject): String {
            val metadata = objectMember(skin, "metadata")
            val modelElement = metadata?.get("model")
            if (modelElement == null || modelElement.isJsonNull) return "classic"
            if (!modelElement.isJsonPrimitive || !modelElement.asJsonPrimitive.isString) return "unknown"
            return when (JavaStringSemantics.trim(modelElement.asString).lowercase(Locale.ROOT)) {
                "slim" -> "slim"
                "", "classic", "default" -> "classic"
                else -> "unknown"
            }
        }

        /** Bounds parser depth, values, property names, and scalar lengths before building a Gson tree. */
        private fun hasBoundedJsonStructure(json: String): Boolean {
            val reader = JsonReader(StringReader(json))
            reader.isLenient = false
            val budget = JsonBudget()
            try {
                readBoundedValue(reader, 0, budget)
                return reader.peek() == JsonToken.END_DOCUMENT
            } catch (_: IOException) {
                return false
            } catch (_: RuntimeException) {
                return false
            }
        }

        @Throws(IOException::class)
        private fun readBoundedValue(reader: JsonReader, depth: Int, budget: JsonBudget) {
            budget.consume()
            when (reader.peek()) {
                JsonToken.BEGIN_OBJECT -> {
                    if (depth >= MAX_JSON_DEPTH) throw InvalidProfileJson()
                    reader.beginObject()
                    while (reader.hasNext()) {
                        budget.consume()
                        val name = reader.nextName()
                        if (name.length > MAX_JSON_STRING_CHARS) throw InvalidProfileJson()
                        readBoundedValue(reader, depth + 1, budget)
                    }
                    reader.endObject()
                }
                JsonToken.BEGIN_ARRAY -> {
                    if (depth >= MAX_JSON_DEPTH) throw InvalidProfileJson()
                    reader.beginArray()
                    while (reader.hasNext()) readBoundedValue(reader, depth + 1, budget)
                    reader.endArray()
                }
                JsonToken.STRING -> if (reader.nextString().length > MAX_JSON_STRING_CHARS) throw InvalidProfileJson()
                JsonToken.NUMBER -> if (reader.nextString().length > MAX_JSON_STRING_CHARS) throw InvalidProfileJson()
                JsonToken.BOOLEAN -> reader.nextBoolean()
                JsonToken.NULL -> reader.nextNull()
                else -> throw InvalidProfileJson()
            }
        }

        private fun objectMember(parent: JsonObject?, name: String): JsonObject? {
            if (parent == null) return null
            val child = parent.get(name)
            return if (child != null && child.isJsonObject) child.asJsonObject else null
        }
    }

    @JvmRecord
    data class AppearanceIdentity(val textureSignature: String, val model: String)

    private class JsonBudget {
        private var tokens = 0
        fun consume() {
            tokens++
            if (tokens > MAX_JSON_TOKENS) throw InvalidProfileJson()
        }
    }

    private class InvalidProfileJson : RuntimeException()
}

private val TEXTURE_PATH = Regex("(?i)^/texture/[0-9a-f]{32,64}$")
