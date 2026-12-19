package geiler.addons.client.accessory

import geiler.addons.client.itemlist.Entry
import geiler.addons.client.itemlist.ItemListRepository
import net.minecraft.world.item.ItemStack
import java.util.Locale

/**
 * Extracts every accessory from the full compiled NEU item list ([ItemListRepository.Compiled]),
 * including items the player does not own yet, along with rarity, soulbound status and icons.
 */
object AccessoryCatalog {
    private var cachedCompiled: ItemListRepository.Compiled? = null
    private var cachedCatalog: Map<String, AccessoryOptimizer.CatalogItem> = emptyMap()

    fun current(): Map<String, AccessoryOptimizer.CatalogItem> {
        val compiled = ItemListRepository.compiled ?: return emptyMap()
        if (compiled === cachedCompiled) return cachedCatalog
        val built = buildFromEntries(compiled.entries)
        cachedCompiled = compiled
        cachedCatalog = built
        return built
    }

    fun iconFor(id: String): ItemStack? {
        val compiled = ItemListRepository.compiled ?: return null
        val entry = compiled.byId[id] ?: return null
        return compiled.stacks.get(entry).takeIf { !it.isEmpty }
    }

    @JvmStatic
    fun buildFromEntries(entries: List<Entry>): Map<String, AccessoryOptimizer.CatalogItem> {
        val out = LinkedHashMap<String, AccessoryOptimizer.CatalogItem>()
        for (entry in entries) {
            if (!isAccessoryEntry(entry)) continue
            val rarity = AccessoryRules.Rarity.parse(entry.rarity) ?: continue
            val soulbound = entry.lore.any { it.contains("Soulbound", ignoreCase = true) }
            out[entry.id] = AccessoryOptimizer.CatalogItem(
                id = entry.id,
                name = entry.plainName,
                rarity = rarity,
                soulbound = soulbound,
            )
        }
        return out
    }

    @JvmStatic
    fun isAccessoryEntry(entry: Entry): Boolean {
        if (entry.id.isBlank() || entry.plainName.isBlank()) return false
        val upperType = entry.type.uppercase(Locale.ROOT)
        if (upperType == "ACCESSORY" || upperType == "DUNGEON ACCESSORY" || upperType == "HATCESSORY") return true
        val upperCat = entry.category.uppercase(Locale.ROOT)
        if (upperCat == "ACCESSORY") return true
        // Fallback: check the bottom lore line for "<RARITY> [DUNGEON] ACCESSORY"
        val last = entry.lore.lastOrNull { it.isNotBlank() }?.let { AccessoryBagScanner.stripIcons(it) } ?: return false
        return last.endsWith("ACCESSORY") && !last.contains("POWER STONE")
    }
}
