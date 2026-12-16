package geiler.addons.client.diana

import geiler.addons.client.entity.RareMob
import geiler.addons.client.waypoint.ChatWaypointParser
import java.util.Locale

/**
 * The chat lines rare Diana mobs are shared with: `x: X, y: Y, z: Z | <Mob>` (the coordinate form other players' mods
 * and Chat Waypoints read), and the `<Mob> dead!` lines that end a share.
 */
object DianaShare {
    class Received(val sender: String, val mob: RareMob, val x: Int, val y: Int, val z: Int, val party: Boolean)

    /** Words that name a mob in a share, longest first; the repo's short names plus the full ones. */
    private val WORDS = listOf(
        "minos inquisitor" to RareMob.MINOS_INQUISITOR, "inquisitor" to RareMob.MINOS_INQUISITOR, "inq" to RareMob.MINOS_INQUISITOR,
        "king minos" to RareMob.KING_MINOS, "king" to RareMob.KING_MINOS,
        "manticore" to RareMob.MANTICORE, "manti" to RareMob.MANTICORE,
        "sphinx" to RareMob.SPHINX,
    )
    private val DEAD = Regex(
        """^(?:Party > |Guild > )?(?:\[[^\]]*] ?)*(\w{1,16})(?: \[[^\]]*])?(?: [^\w\s]{1,2})?: .*?""" +
            """\b(?:Inquisitor|King Minos|Manticore|Sphinx|Rare Diana Mob) dead!""",
    )
    private val WORD = Regex("""[a-z]+(?: [a-z]+)?""")

    @JvmStatic
    fun format(x: Int, y: Int, z: Int, mob: RareMob): String = "x: $x, y: $y, z: $z | ${mob.title}"

    /** A share in party or all chat, or null; guild lines and coordinates without a Diana mob are not shares. */
    @JvmStatic
    fun parse(plain: String): Received? {
        val p = ChatWaypointParser.parse(plain) ?: return null
        if (p.channel == ChatWaypointParser.Channel.GUILD) return null
        val mob = mobIn(p.tail) ?: return null
        return Received(p.sender, mob, p.x, p.y, p.z, p.channel == ChatWaypointParser.Channel.PARTY)
    }

    private fun mobIn(tail: String): RareMob? {
        val text = tail.lowercase(Locale.ROOT)
        val words = text.split(' ', '|', ',', '!', '.', '-').filter { it.isNotEmpty() }
        for ((word, mob) in WORDS) {
            if (' ' in word) { if (word in text) return mob } else if (word in words) return mob
        }
        return null
    }

    /** The sender of a `<Mob> dead!` or `Rare Diana Mob dead!` line, or null. */
    @JvmStatic
    fun deadSender(plain: String): String? = DEAD.find(plain.trim())?.groupValues?.get(1)
}
