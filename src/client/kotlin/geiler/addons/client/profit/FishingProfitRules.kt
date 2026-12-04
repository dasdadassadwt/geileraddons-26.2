package geiler.addons.client.profit

import com.google.gson.JsonObject
import java.util.Locale

/**
 * When the player counts as fishing, which reel was a catch, the sea creature list and trophy fish fillets. Behavior
 * after SkyHanni's `IsFishingDetection`, `FishingApi` and `FishingProfitTracker` (LGPL-2.1, behavior only).
 */
object FishingProfitRules {
    private const val CAST_MS = 120_000L
    private const val FRESH_MS = 5_000L
    private const val CAST_RADIUS = 10.0
    private const val PLING_MS = 1_500L
    private const val REEL_MS = 500L
    private const val NEVER = -1_000_000L

    /** Casts, sea creature spots and catch sounds; all times are epoch milliseconds. */
    class Watch {
        private var castMs = NEVER
        private var cast = Triple(0.0, 0.0, 0.0)
        private var inAreaMs = NEVER
        private var killMs = NEVER
        private var kill = Triple(0.0, 0.0, 0.0)
        private var plingMs = NEVER
        private var catchSoundMs = NEVER
        private var catchMs = NEVER
        private var creatureMs = NEVER

        /** Your bobber reached water or lava while you stood at x, y, z. */
        fun inLiquid(x: Double, y: Double, z: Double, now: Long) {
            cast = Triple(x, y, z)
            castMs = now
        }

        fun fishing(x: Double, y: Double, z: Double, ownCreatureNear: Boolean, now: Long): Boolean {
            val area = now - castMs < CAST_MS && near(cast, x, y, z)
            if (area) inAreaMs = now
            return area || now - castMs < FRESH_MS || (now - killMs < CAST_MS && near(kill, x, y, z)) || ownCreatureNear
        }

        /** A sea creature stands next to you at x, y, z; right after fishing there it keeps the spot alive. */
        fun creatureHere(x: Double, y: Double, z: Double, now: Long) {
            if (now - inAreaMs >= FRESH_MS) return
            kill = Triple(x, y, z)
            killMs = now
        }

        private fun near(spot: Triple<Double, Double, Double>, x: Double, y: Double, z: Double): Boolean {
            val dx = spot.first - x
            val dy = spot.second - y
            val dz = spot.third - z
            return dx * dx + dy * dy + dz * dz < CAST_RADIUS * CAST_RADIUS
        }

        /** A catch plays a note pling, then a quiet experience orb pickup, both at the player. */
        fun sound(id: String, volume: Float, pitch: Float, distance: Double, now: Long) {
            if (distance >= 1.0) return
            if (id.endsWith("block.note_block.pling") && pitch == 1f && volume == 1f) plingMs = now
            if (id.endsWith("entity.experience_orb.pickup") && volume == 0.1f && now - plingMs < PLING_MS) catchSoundMs = now
        }

        fun creatureFished(now: Long) {
            creatureMs = now
        }

        /** The bobber is gone: true when that was a catch not already counted as a sea creature. */
        fun reel(now: Long): Boolean {
            if (now - catchSoundMs >= REEL_MS || now - catchMs <= REEL_MS || now - creatureMs <= REEL_MS) return false
            catchMs = now
            return true
        }
    }

    /** Catch chat line to sea creature name, from SkyHanni-REPO's `SeaCreatures` constants. */
    @JvmStatic
    fun seaCreatures(json: JsonObject): Map<String, String> {
        val out = HashMap<String, String>()
        for ((_, group) in json.entrySet()) {
            val creatures = (group as? JsonObject)?.get("sea_creatures") as? JsonObject ?: continue
            for ((name, data) in creatures.entrySet()) {
                (data as? JsonObject)?.get("chat_message")?.takeIf { it.isJsonPrimitive }?.let { out[it.asString] = name }
            }
        }
        return out
    }

    /** Whether a name tag belongs to one of [names]; `'` marks a summoned soul or a player's pet. */
    @JvmStatic
    fun isNametag(plain: String, names: Collection<String>): Boolean = '\'' !in plain && names.any { it in plain }

    private val TIERS = listOf("BRONZE", "SILVER", "GOLD", "DIAMOND")

    @JvmStatic
    fun isTrophyTier(id: String): Boolean = id.substringAfterLast('_') in TIERS

    /** Magma Fish a trophy fish fillets into (`SULPHUR_SKITTER_GOLD`), from the `TrophyFish` constants; else null. */
    @JvmStatic
    fun fillet(id: String, json: JsonObject?): Int? {
        if (!isTrophyTier(id)) return null
        val name = id.substringBeforeLast('_').replace("_", "").lowercase(Locale.ROOT)
        val fish = (json?.get("trophy_fish") as? JsonObject)?.get(name) as? JsonObject ?: return null
        val tier = id.substringAfterLast('_').lowercase(Locale.ROOT)
        return (fish.get("fillet") as? JsonObject)?.get(tier)?.takeIf { it.isJsonPrimitive }?.asInt
    }
}
