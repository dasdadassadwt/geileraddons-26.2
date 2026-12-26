package geiler.addons.client.profileviewer

import com.google.gson.JsonObject
import geiler.addons.client.utility.bool
import geiler.addons.client.utility.obj
import geiler.addons.client.utility.str

/** Hypixel's answer to "is this player online": `{success, session: {online, gameType, mode, map}}`. */
class PvStatus(val online: Boolean, val game: String?, val mode: String?, val map: String?) {
    companion object {
        /** Null when the answer holds no session. */
        @JvmStatic
        fun parse(json: JsonObject): PvStatus? {
            if (!json.bool("success")) return null
            val session = json.obj("session") ?: return null
            return PvStatus(session.bool("online"), session.str("gameType"), session.str("mode"), session.str("map"))
        }
    }
}
