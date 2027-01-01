package geiler.addons.client.cosmetics

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.regex.Pattern

/**
 * Reads hosted cosmetics from a player entry's `effect` object:
 * `"effect": {"cosmetics": {"wings": {"style": "angel", "color": "#FFFFFF"}, "halo": {}, "body": {"chest": 0.5}}}`.
 * `effect` is opaque to older mod versions, so adding cosmetics never breaks their profile parsing.
 * A bad piece is skipped and reported; the rest of the loadout still applies.
 */
object CosmeticProfileCodec {
    const val MAX_EFFECT_CHARS = 2 * 1024
    private val HEX_COLOR = Pattern.compile("#[0-9A-Fa-f]{6}")
    private val PIECE_KEYS = setOf("style", "color", "color2", "size", "up", "back", "speed")

    @JvmRecord
    data class Result(val loadout: CosmeticLoadout, val problems: List<String>)

    private val NONE = Result(CosmeticLoadout.EMPTY, emptyList())

    @JvmStatic
    fun parse(effectJson: String?): Result {
        if (effectJson.isNullOrBlank()) return NONE
        if (effectJson.length > MAX_EFFECT_CHARS) return Result(CosmeticLoadout.EMPTY, listOf("effect is too long"))
        val root = try {
            JsonParser.parseString(effectJson)
        } catch (_: RuntimeException) {
            return Result(CosmeticLoadout.EMPTY, listOf("effect is not valid JSON"))
        }
        if (!root.isJsonObject) return NONE
        val cosmetics = root.asJsonObject.get("cosmetics") ?: return NONE
        if (!cosmetics.isJsonObject) return Result(CosmeticLoadout.EMPTY, listOf("cosmetics must be an object"))
        val problems = ArrayList<String>()
        val pieces = ArrayList<CosmeticPiece>()
        var body: BodyShape? = null
        for ((key, value) in cosmetics.asJsonObject.entrySet()) {
            if (key == "body") {
                try {
                    body = body(value, problems)
                } catch (invalid: IllegalArgumentException) {
                    problems.add("body: ${invalid.message}")
                }
                continue
            }
            val slot = CosmeticSlot.byId(key)
            if (slot == null) {
                problems.add("unknown slot $key")
                continue
            }
            if (!value.isJsonObject) {
                problems.add("$key must be an object")
                continue
            }
            try {
                pieces.add(piece(slot, value.asJsonObject, problems))
            } catch (invalid: IllegalArgumentException) {
                problems.add("$key: ${invalid.message}")
            }
        }
        return Result(CosmeticLoadout.of(pieces, body), problems)
    }

    /**
     * The inverse of [parse]'s `cosmetics` object, for the sync upload. Fields equal to the style's own defaults are left
     * out to keep the upload small; the custom cape is local-only and never written.
     */
    @JvmStatic
    fun encode(loadout: CosmeticLoadout): JsonObject {
        val out = JsonObject()
        for (piece in loadout.pieces()) {
            val style = piece.style
            if (style == CosmeticStyle.CUSTOM_CAPE) continue
            val slot = style.slot
            val json = JsonObject()
            json.addProperty("style", style.id)
            if (piece.color != style.color) json.addProperty("color", hex(piece.color))
            if (piece.color2 != style.color2) json.addProperty("color2", hex(piece.color2))
            number(json, "size", piece.size, slot.defaultSize)
            number(json, "up", piece.up, slot.defaultUp)
            number(json, "back", piece.back, slot.defaultBack)
            number(json, "speed", piece.speed, slot.defaultSpeed)
            out.add(slot.id, json)
        }
        val body = loadout.body()
        if (body != null) {
            val json = JsonObject()
            if (body.chest != 0f) json.addProperty("chest", round(body.chest))
            if (body.waist != 0f) json.addProperty("waist", round(body.waist))
            if (body.belly != 0f) json.addProperty("belly", round(body.belly))
            if (json.size() > 0) out.add("body", json)
        }
        return out
    }

    private fun hex(rgb: Int): String = String.format(java.util.Locale.ROOT, "#%06X", rgb and 0xFFFFFF)

    private fun round(value: Float): Float = Math.round(value * 100f) / 100f

    private fun number(json: JsonObject, key: String, value: Float, default: Float) {
        if (Math.abs(value - default) > 0.005f) json.addProperty(key, round(value))
    }

    /** `"body": {"chest": 0.5, "waist": 0.3, "belly": 0.4}`, each 0..1 and optional; unknown fields from newer versions are noted and ignored. */
    private fun body(value: JsonElement, problems: MutableList<String>): BodyShape {
        require(value.isJsonObject) { "must be an object" }
        val json = value.asJsonObject
        for (key in json.keySet()) {
            if (key != "chest" && key != "waist" && key != "belly") problems.add("body: unknown field $key")
        }
        return BodyShape(
            number(json.get("chest"), 0f, 1f, 0f, "chest"), number(json.get("waist"), 0f, 1f, 0f, "waist"),
            number(json.get("belly"), 0f, 1f, 0f, "belly"),
        )
    }

    private fun piece(slot: CosmeticSlot, json: JsonObject, problems: MutableList<String>): CosmeticPiece {
        for (key in json.keySet()) {
            if (key !in PIECE_KEYS) problems.add("${slot.id}: unknown field $key")
        }
        val styles = slot.styles()
        val styleId = text(json.get("style"))
        val style = if (styleId == null) {
            // The halo slot had one style when profiles started writing `"halo": {}`; that still means the plain halo.
            require(styles.size == 1 || slot == CosmeticSlot.HALO) { "style is required" }
            styles[0]
        } else {
            val resolved = CosmeticStyle.byId(slot, styleId) ?: throw IllegalArgumentException("unknown style $styleId")
            require(resolved != CosmeticStyle.CUSTOM_CAPE) { "custom cape is local-only" }
            resolved
        }
        return CosmeticPiece(
            style,
            color(json.get("color")) ?: style.color,
            color(json.get("color2")) ?: style.color2,
            number(json.get("size"), CosmeticPiece.MIN_SIZE, CosmeticPiece.MAX_SIZE, slot.defaultSize, "size"),
            number(json.get("up"), -CosmeticPiece.MAX_OFFSET, CosmeticPiece.MAX_OFFSET, slot.defaultUp, "up"),
            number(json.get("back"), -CosmeticPiece.MAX_OFFSET, CosmeticPiece.MAX_OFFSET, slot.defaultBack, "back"),
            number(json.get("speed"), 0f, CosmeticPiece.MAX_SPEED, slot.defaultSpeed, "speed"),
        )
    }

    private fun text(value: JsonElement?): String? {
        if (value == null || value.isJsonNull) return null
        require(value.isJsonPrimitive && value.asJsonPrimitive.isString) { "style must be text" }
        return value.asString
    }

    private fun color(value: JsonElement?): Int? {
        val text = text(value) ?: return null
        require(HEX_COLOR.matcher(text).matches()) { "color must be #RRGGBB" }
        return text.substring(1).toInt(16)
    }

    private fun number(value: JsonElement?, min: Float, max: Float, fallback: Float, field: String): Float {
        if (value == null || value.isJsonNull) return fallback
        require(value.isJsonPrimitive && value.asJsonPrimitive.isNumber) { "$field must be a number" }
        val parsed = value.asDouble
        require(parsed.isFinite() && parsed >= min && parsed <= max) { "$field must be between $min and $max" }
        return parsed.toFloat()
    }
}
