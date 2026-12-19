package geiler.addons.client.accessory

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ModPaths
import geiler.addons.client.utility.bool
import geiler.addons.client.utility.int
import geiler.addons.client.utility.obj
import geiler.addons.client.utility.str
import java.nio.file.Path

/**
 * Persistent snapshot of the player's scanned Accessory Bag pages, stored through [ClientJsonFile] / [AtomicFiles]
 * so the HUD stays populated between visits and outside the Accessory Bag.
 */
class AccessoryBagStore {
    private val pages = LinkedHashMap<Int, List<AccessoryBagScanner.OwnedAccessory>>()
    private val missingPages = LinkedHashMap<Int, List<AccessoryBagScanner.MissingPlaceholder>>()
    var knownTotalPages: Int = 0
        private set
    var header: AccessoryBagScanner.BagHeader? = null
        private set
    var loadFailed: Boolean = false
        private set

    fun visitedCount(): Int = pages.size

    fun hasAllPages(): Boolean = knownTotalPages > 0 && pages.size >= knownTotalPages

    fun allOwned(): List<AccessoryBagScanner.OwnedAccessory> {
        val seen = LinkedHashMap<String, AccessoryBagScanner.OwnedAccessory>()
        for (list in pages.values) {
            for (item in list) seen[item.id] = item
        }
        return seen.values.toList()
    }

    fun allMissingPlaceholders(): List<AccessoryBagScanner.MissingPlaceholder> {
        val seen = LinkedHashMap<String, AccessoryBagScanner.MissingPlaceholder>()
        for (list in missingPages.values) {
            for (item in list) seen[item.name] = item
        }
        return seen.values.toList()
    }

    fun update(scan: AccessoryBagScanner.PageScan): Boolean {
        var changed = false
        if (scan.totalPages != knownTotalPages) {
            if (scan.totalPages < knownTotalPages) {
                pages.keys.removeIf { it > scan.totalPages }
                missingPages.keys.removeIf { it > scan.totalPages }
            }
            knownTotalPages = scan.totalPages
            changed = true
        }
        if (scan.header != null && scan.header != header) {
            header = scan.header
            changed = true
        }
        pages[scan.page] = scan.owned
        missingPages[scan.page] = scan.missing
        changed = true
        return changed
    }

    fun clear() {
        pages.clear()
        missingPages.clear()
        knownTotalPages = 0
        header = null
    }

    fun toJson(): JsonObject {
        val root = JsonObject()
        root.addProperty("version", 1)
        root.addProperty("totalPages", knownTotalPages)
        header?.let { h ->
            val ho = JsonObject()
            ho.addProperty("totalAp", h.totalAp)
            ho.addProperty("selectedPower", h.selectedPower)
            ho.addProperty("usedSlots", h.usedSlots)
            ho.addProperty("maxSlots", h.maxSlots)
            root.add("header", ho)
        }
        val pagesObj = JsonObject()
        for ((p, list) in pages) {
            val arr = JsonArray()
            for (item in list) {
                val o = JsonObject()
                o.addProperty("id", item.id)
                o.addProperty("name", item.name)
                o.addProperty("rarity", item.rarity.name)
                o.addProperty("recomb", item.recombobulated)
                o.addProperty("enriched", item.enriched)
                o.addProperty("soulbound", item.soulbound)
                o.addProperty("ap", item.accessoryPower)
                if (item.upgradeHint.isNotEmpty()) o.addProperty("hint", item.upgradeHint)
                if (item.gameStage.isNotEmpty()) o.addProperty("stage", item.gameStage)
                arr.add(o)
            }
            pagesObj.add(p.toString(), arr)
        }
        root.add("pages", pagesObj)

        val missingObj = JsonObject()
        for ((p, list) in missingPages) {
            val arr = JsonArray()
            for (m in list) {
                val o = JsonObject()
                o.addProperty("name", m.name)
                if (m.gameStage.isNotEmpty()) o.addProperty("stage", m.gameStage)
                if (m.hint.isNotEmpty()) o.addProperty("hint", m.hint)
                arr.add(o)
            }
            missingObj.add(p.toString(), arr)
        }
        root.add("missingPages", missingObj)
        return root
    }

    fun loadJson(root: JsonObject): Boolean {
        if (root.int("version") != 1) return false
        clear()
        knownTotalPages = (root.int("totalPages") ?: 0).coerceIn(0, 32)
        root.obj("header")?.let { ho ->
            header = AccessoryBagScanner.BagHeader(
                totalAp = ho.int("totalAp") ?: 0,
                selectedPower = ho.str("selectedPower") ?: "",
                usedSlots = ho.int("usedSlots") ?: 0,
                maxSlots = ho.int("maxSlots") ?: 0,
            )
        }
        root.obj("pages")?.entrySet()?.forEach { (key, value) ->
            val page = key.toIntOrNull() ?: return@forEach
            if (!value.isJsonArray) return@forEach
            val list = ArrayList<AccessoryBagScanner.OwnedAccessory>()
            for (el in value.asJsonArray) {
                val o = el.obj() ?: continue
                val id = o.str("id") ?: continue
                val name = o.str("name") ?: continue
                val rarity = AccessoryRules.Rarity.parse(o.str("rarity")) ?: continue
                list.add(
                    AccessoryBagScanner.OwnedAccessory(
                        id = id,
                        name = name,
                        rarity = rarity,
                        recombobulated = o.bool("recomb"),
                        enriched = o.bool("enriched"),
                        soulbound = o.bool("soulbound"),
                        accessoryPower = o.int("ap") ?: AccessoryRules.mpFor(id, rarity),
                        upgradeHint = o.str("hint") ?: "",
                        gameStage = o.str("stage") ?: "",
                    )
                )
            }
            pages[page] = list
        }
        root.obj("missingPages")?.entrySet()?.forEach { (key, value) ->
            val page = key.toIntOrNull() ?: return@forEach
            if (!value.isJsonArray) return@forEach
            val list = ArrayList<AccessoryBagScanner.MissingPlaceholder>()
            for (el in value.asJsonArray) {
                val o = el.obj() ?: continue
                val name = o.str("name") ?: continue
                list.add(
                    AccessoryBagScanner.MissingPlaceholder(
                        name = name,
                        gameStage = o.str("stage") ?: "",
                        hint = o.str("hint") ?: "",
                    )
                )
            }
            missingPages[page] = list
        }
        return true
    }

    fun loadFromDisk() {
        val result = ClientJsonFile.readResult(PATH, JsonObject::class.java)
        if (!result.valid()) {
            loadFailed = true
            return
        }
        val root = result.value ?: return
        if (!loadJson(root)) loadFailed = true
    }

    fun saveToDisk() {
        if (loadFailed) return
        ClientJsonFile.writeAsync(PATH, toJson().toString())
    }

    companion object {
        private val PATH: Path by lazy { ModPaths.dir().resolve("accessory-bag-scan.json") }
    }
}
