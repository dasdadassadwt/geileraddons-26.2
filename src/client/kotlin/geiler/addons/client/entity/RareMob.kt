package geiler.addons.client.entity

import geiler.addons.client.location.Island
import geiler.addons.client.tree.ChatText

/**
 * The preset rare mobs. [title] is the name on the Hypixel name tag; names and the non-name-tag rules (Special Zealot,
 * Ender Dragon) follow SkyHanni's mob data. [common] mobs get boxes but never a title, sound or party message.
 */
enum class RareMob(
    val title: String,
    val island: Island,
    val color: Int,
    private val common: Boolean = false,
    private val nameTag: Boolean = true,
) {
    ZEALOT("Zealot", Island.THE_END, 0x00AAAA, common = true),
    SPECIAL_ZEALOT("Special Zealot", Island.THE_END, 0xAA0000, nameTag = false),
    ENDSTONE_PROTECTOR("Endstone Protector", Island.THE_END, 0xFF5555),
    ENDER_DRAGON("Ender Dragon", Island.THE_END, 0xAA00AA, nameTag = false),
    ARACHNE("Arachne", Island.SPIDERS_DEN, 0xFF5555),
    ARACHNE_BROOD("Arachne's Brood", Island.SPIDERS_DEN, 0xFFAA00, common = true),
    ASHFANG("Ashfang", Island.CRIMSON_ISLE, 0xFFAA00),
    BARBARIAN_DUKE("Barbarian Duke X", Island.CRIMSON_ISLE, 0xFFFF55),
    MAGE_OUTLAW("Mage Outlaw", Island.CRIMSON_ISLE, 0xAA00AA),
    MAGMA_BOSS("Magma Boss", Island.CRIMSON_ISLE, 0xAA0000),
    BLADESOUL("Bladesoul", Island.CRIMSON_ISLE, 0x555555),
    VANQUISHER("Vanquisher", Island.CRIMSON_ISLE, 0xFF55FF),
    MINOS_INQUISITOR("Minos Inquisitor", Island.HUB, 0xFFAA00),
    KING_MINOS("King Minos", Island.HUB, 0xFFFF55),
    MANTICORE("Manticore", Island.HUB, 0x55FF55),
    SPHINX("Sphinx", Island.HUB, 0x55FFFF),
    SCATHA("Scatha", Island.CRYSTAL_HOLLOWS, 0x55FF55),
    ;

    fun common(): Boolean = common

    /** Hypixel confirms this mob's spawn in chat only to the player who spawned it; other players' copies stay quiet. */
    fun personal(): Boolean = ownSpawnLine(this) != null

    /**
     * Chat confirmations that a [personal] mob is the player's own, matched to the first sighting within
     * [WINDOW_NANOS] either side. Each confirmation covers one mob.
     */
    class OwnSpawnClaims {
        private val claims = java.util.EnumMap<RareMob, Long>(RareMob::class.java)

        fun claim(mob: RareMob, now: Long) {
            claims[mob] = now
        }

        /** Uses up the claim for [mob] when it was made within the window of [now]; a stale claim is dropped. */
        fun take(mob: RareMob, now: Long): Boolean {
            val at = claims.remove(mob) ?: return false
            return Math.abs(now - at) <= WINDOW_NANOS
        }

        fun clear() = claims.clear()
    }

    companion object {
        const val WINDOW_NANOS = 10_000_000_000L

        private val SPECIAL_ZEALOT_LINE = Regex("""^A special Zealot has spawned nearby!$""")
        private val VANQUISHER_LINE = Regex("""^A Vanquisher is spawning nearby!$""")
        private val SCATHA_LINE = Regex("""^You hear the sound of something approaching\.\.\.$""")
        private val DUG_OUT = Regex("""^(?:[A-Za-z ]+! )?You dug out (?:a |an )?(.+?)!$""")

        /** Own-spawn chat lines (plain text), after SkyHanni's spawn patterns. Scatha shares its line with Worm. */
        private fun ownSpawnLine(mob: RareMob): Regex? = when (mob) {
            SPECIAL_ZEALOT -> SPECIAL_ZEALOT_LINE
            VANQUISHER -> VANQUISHER_LINE
            SCATHA -> SCATHA_LINE
            MINOS_INQUISITOR, KING_MINOS, MANTICORE, SPHINX -> DUG_OUT
            else -> null
        }

        /** The personal mob whose own-spawn line [plain] is, or null. */
        @JvmStatic
        fun ownSpawnFromChat(plain: String): RareMob? {
            val line = plain.trim()
            DUG_OUT.find(line)?.let { match ->
                val name = match.groupValues[1]
                return entries.firstOrNull { ownSpawnLine(it) === DUG_OUT && it.title == name }
            }
            return entries.firstOrNull { ownSpawnLine(it)?.matches(line) == true }
        }
        private val LEVEL = Regex("""\[Lv\d+]""")
        private val HEALTH = Regex("""^ [\d.,]+[kKMB]?(?:/[\d.,]+[kKMB]?)?\s*❤""")
        /** Corrupted mobs put an obfuscated character before the word, which reads as a letter in plain text. */
        private val PREFIXES = Regex("""^(?:Runic |.?Corrupted )+""")

        /** The preset whose name tag this is on [island], or null. The name must be followed by a health value. */
        @JvmStatic
        fun fromNameTag(raw: String, island: Island): RareMob? {
            if ('❤' !in raw) return null
            var text = ChatText.stripSection(raw).replace(LEVEL, "").trimStart { !it.isLetter() }
            text = text.replaceFirst(PREFIXES, "")
            return entries.firstOrNull {
                it.nameTag && it.island == island && text.startsWith(it.title) &&
                    HEALTH.containsMatchIn(text.substring(it.title.length))
            }
        }
    }
}
