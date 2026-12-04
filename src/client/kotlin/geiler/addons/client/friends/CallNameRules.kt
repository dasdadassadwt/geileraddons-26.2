package geiler.addons.client.friends

import com.google.gson.JsonObject
import java.util.Locale

/** Pure rules for /call autofill, after SkyHanni's: the NEU repo's `callNames`, else the bare contact name. */
object CallNameRules {
    @JvmStatic
    fun parse(constants: JsonObject): List<String> {
        val names = LinkedHashSet<String>()
        for ((contact, value) in constants.entrySet()) {
            if (!value.isJsonObject) continue
            val listed = value.asJsonObject.get("callNames")
            if (listed == null) {
                names.add(contact.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() })
            } else if (listed.isJsonArray) {
                for (name in listed.asJsonArray) if (name.isJsonPrimitive) names.add(name.asString)
            }
        }
        return names.filter { it.isNotBlank() }
    }

    /** The contact being typed when [beforeCursor] is at the first argument of `/call`, else null. */
    @JvmStatic
    fun partial(beforeCursor: String): String? {
        if (!beforeCursor.startsWith("/")) return null
        val tokens = beforeCursor.substring(1).split(' ')
        return if (tokens.size == 2 && tokens[0].equals("call", ignoreCase = true)) tokens[1] else null
    }
}
