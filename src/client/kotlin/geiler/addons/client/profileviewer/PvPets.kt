package geiler.addons.client.profileviewer

import geiler.addons.client.combat.DamageIndicatorRules
import geiler.addons.client.itemlist.ItemListData
import geiler.addons.client.itemlist.ItemListRepository
import geiler.addons.client.pets.PetExpTooltipRules

/**
 * A pet's tooltip as the Pets menu shows it. The profile API sends only type, rarity, XP, held item and skin, so the text
 * comes from the item repository with the numbers of the pet's level. Stat boosts from the held item are not added in.
 */
object PvPets {
    private val RARITIES = listOf("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC")
    private val RARITY_COLORS = listOf("§f", "§a", "§9", "§5", "§6", "§d")
    private const val TIER_BOOST = "PET_ITEM_TIER_BOOST"

    /** Item List id (`ENDERMAN;4`) of the rarity the pet shows: a Tier Boost lifts it by one where that rarity [exists]. */
    @JvmStatic
    fun id(pet: PvProfile.Pet, exists: (String) -> Boolean): String {
        val rarity = RARITIES.indexOf(pet.tier).coerceAtLeast(0)
        val boosted = "${pet.type};${rarity + 1}"
        return if (pet.heldItem == TIER_BOOST && exists(boosted)) boosted else "${pet.type};$rarity"
    }

    fun id(pet: PvProfile.Pet): String = id(pet) { ItemListRepository.compiled?.byId?.containsKey(it) == true }

    @JvmStatic
    fun tooltip(pet: PvProfile.Pet, items: ItemListRepository.Compiled?): List<String> {
        val id = id(pet) { items?.byId?.containsKey(it) == true }
        val entry = items?.byId?.get(id)
        val name = entry?.name?.replace("{LVL}", pet.level.toString())
            ?: "§7[Lvl ${pet.level}] ${RARITY_COLORS[id.substringAfter(';').toInt()]}${ProfileViewerScreen.title(pet.type)}"
        val out = mutableListOf(if (pet.skin == null) name else "$name ✦")
        val lore = items?.pets?.get(id)?.lore(pet.level) ?: emptyList()
        if (lore.isNotEmpty()) {
            val skin = pet.skin?.let { items?.byId?.get("PET_SKIN_$it") }
            out.add(lore.first() + if (skin == null) "" else "§8, ${skin.plainName}")
            // The last line is the rarity; the lines from "Right-click to add" on belong to the item, not to the menu.
            out.addAll(lore.drop(1).dropLast(1).takeWhile { !it.contains("Right-click to add this pet") }.dropLastWhile { it.isBlank() })
        }
        pet.heldItem?.let { held ->
            val item = items?.byId?.get(held)
            out.add("")
            out.add("§6Held Item: " + (item?.name ?: "§f${ProfileViewerScreen.title(held.removePrefix("PET_ITEM_"))}"))
            item?.let { out.addAll(heldItemEffect(it.lore)) }
        }
        if (pet.candyUsed > 0) {
            out.add("")
            out.add("§a(${pet.candyUsed}/10) Pet Candy Used")
        }
        out.add("")
        val progress = PvLevels.petLevel(pet.tier, pet.exp, pet.type)
        if (progress.need == 0L) {
            out.add("§b§lMAX LEVEL")
            out.add("§8▸ ${PetExpTooltipRules.separators(pet.exp.toDouble())} XP")
        } else {
            val fraction = progress.into.toDouble() / progress.need
            out.add("§7Progress to Level ${pet.level + 1}: §e${PetExpTooltipRules.percent(fraction)}")
            out.add("${PetExpTooltipRules.progressBar(fraction)} §e${PetExpTooltipRules.separators(progress.into.toDouble())}§6/§e${DamageIndicatorRules.shortFormat(progress.need)}")
            out.add("§8▸ ${PetExpTooltipRules.separators(pet.exp.toDouble())} XP")
        }
        if (pet.active) {
            out.add("")
            out.add("§aActive")
        }
        if (lore.isNotEmpty()) {
            out.add("")
            out.add(lore.last())
        }
        return out
    }

    /** What a pet item does: the paragraphs of its [lore] between the general pet item text and the "how to use" line. */
    @JvmStatic
    fun heldItemEffect(lore: List<String>): List<String> {
        val general = lore.indexOfFirst { ItemListData.plain(it).startsWith("Pet Items can boost pets") }
        if (general < 0) return emptyList()
        return lore.drop(general).dropWhile { it.isNotBlank() }
            .takeWhile { !it.contains("Right-click on your summoned pet") }
            .dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }
    }
}
