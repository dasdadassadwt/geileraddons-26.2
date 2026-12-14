package geiler.addons.client.module.impl

import geiler.addons.client.dungeon.f7.RareDropRatRules
import kotlin.math.PI
import kotlin.math.cos

/** Rare Drop Effect without Minecraft types: the drop list, the chat match and the spin curve. */
object RareDropEffectRules {
    /** Up to the release that widened the list; a saved value equal to this is replaced by [DEFAULT_LIST]. */
    const val LEGACY_DEFAULT_LIST = "Judgement Core, Necron's Handle, Implosion, Shadow Warp, Wither Shield"

    /** Rare drops of Dungeon floors F1-F7/M1-M7, the Slayers and Kuudra that print a rare-drop chat line. */
    const val DEFAULT_LIST =
        "Judgement Core, Necron's Handle, Implosion, Shadow Warp, Wither Shield, Giant's Sword, Shadow Fury, Dark Claymore, Master Star, Recombobulator 3000, Scythe Blade, Warden Heart, Shard of the Shredded, Overflux Capacitor, Handy Blood Chalice, Bonzo's Staff, Red Nose, Adaptive Blade, Spirit Sword, Spirit Shortbow, Last Breath, Livid Dagger, Precursor Eye, Necromancer's Brooch, Beheaded Horror, Revenant Catalyst, Snake Rune, Digested Mosquito, Fly Swatter, Bite Rune, Red Claw Egg, Couture Rune, Grizzly Bait, Hamster Wheel, Summoning Eye, Etherwarp Merger, Void Conqueror Enderman Skin, Pocket Espresso Machine, Scorched Power Crystal, Archfiend Dice, Derelict Ashe, Subzero Inverter, Kelvin Inverter, Inferno Vertex, Inferno Apex, Bubba Blister, Hemovibe, Wheel of Fate, Burning Kuudra Core, Enrager, Tentacle Dye, Necron Dye, Livid Dye"

    @JvmStatic
    fun parseList(text: String): List<String> = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** The dropped item's name when [line] is a rare drop line naming one of [drops], else null. */
    @JvmStatic
    fun match(line: String, drops: List<String>): String? {
        val item = RareDropRatRules.chatItem(line) ?: return null
        return item.takeIf { name -> drops.any { name.contains(it, ignoreCase = true) } }
    }

    /** Horizontal scale of the spinning icon at [ms]: 1 facing you, -1 turned round, one turn per [periodMs]. */
    @JvmStatic
    fun spin(ms: Long, periodMs: Long): Double = cos(2 * PI * ms / periodMs.coerceAtLeast(1L))
}
