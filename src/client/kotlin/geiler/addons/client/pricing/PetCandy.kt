package geiler.addons.client.pricing

import com.google.gson.JsonParser

/** Pet Candy used, as written in a pet's `petInfo` JSON. Pure. */
object PetCandy {
    @JvmStatic
    fun used(petInfo: String): Int {
        if (petInfo.isEmpty()) return 0
        return try {
            (JsonParser.parseString(petInfo).asJsonObject.get("candyUsed")?.asInt ?: 0).coerceAtLeast(0)
        } catch (_: RuntimeException) {
            0
        }
    }
}
