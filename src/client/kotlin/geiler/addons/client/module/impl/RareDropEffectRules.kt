package geiler.addons.client.module.impl

import kotlin.math.PI
import kotlin.math.cos

/** Rare Drop Effect without Minecraft types: the drop list, the chat match and the spin curve. */
object RareDropEffectRules {
    const val DEFAULT_LIST = "Judgement Core, Necron's Handle, Implosion, Shadow Warp, Wither Shield"

    private val CHAT_DROP =
        Regex("""^(?:RARE DROP!|RNG METER!|CRAZY RARE DROP!|INSANE DROP!|PRAY TO RNGESUS DROP!|VERY RARE DROP!) (.+?)(?: \(\+[\d,.]+% ✯ Magic Find\))?$""")

    @JvmStatic
    fun parseList(text: String): List<String> = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** The dropped item's name when [line] is a rare drop line naming one of [drops], else null. */
    @JvmStatic
    fun match(line: String, drops: List<String>): String? {
        val item = CHAT_DROP.find(line.trim())?.groupValues?.get(1)?.trim() ?: return null
        return item.takeIf { name -> drops.any { name.contains(it, ignoreCase = true) } }
    }

    /** Horizontal scale of the spinning icon at [ms]: 1 facing you, -1 turned round, one turn per [periodMs]. */
    @JvmStatic
    fun spin(ms: Long, periodMs: Long): Double = cos(2 * PI * ms / periodMs.coerceAtLeast(1L))
}
