package geiler.addons.client.profit

import geiler.addons.client.hunting.AttributeShards
import geiler.addons.client.hunting.HuntingProfitRules
import geiler.addons.client.hunting.ShardIcons
import geiler.addons.client.hunting.ShardPriceFeed
import geiler.addons.client.hunting.ShardValue
import geiler.addons.client.inventory.SkyblockRarity
import geiler.addons.client.itemlist.ItemListRepository
import geiler.addons.client.module.impl.PriceDisplayModule
import geiler.addons.client.pricing.SkyblockItemIds
import geiler.addons.client.tree.ChatText
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.TextColor
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.Locale

/** Item ids, names, rarity colors and unit prices for the profit trackers. Ids are NEU ids; client thread only. */
object ProfitItems {
    const val FOSSIL_DUST = "FOSSIL_DUST"

    private const val COIN_COLOR = 0xFFFFAA00.toInt()

    private var nameSource: ItemListRepository.Compiled? = null
    private var names: Map<String, String> = emptyMap()
    private var shardSource: AttributeShards.Catalog? = null
    private var shardsById: Map<String, AttributeShards.Entry> = emptyMap()
    private var shardsByName: Map<String, AttributeShards.Entry> = emptyMap()
    private val shardAsked = HashSet<String>()

    private fun shards() {
        val catalog = AttributeShards.catalog() ?: return
        if (catalog === shardSource) return
        val byId = HashMap<String, AttributeShards.Entry>()
        val byName = HashMap<String, AttributeShards.Entry>()
        for (entry in catalog.byShardId.values) {
            byId[entry.itemId] = entry
            byName[HuntingProfitRules.key(entry.displayName)] = entry
        }
        shardsById = byId
        shardsByName = byName
        shardSource = catalog
    }

    /** The id of the shard shown as [displayName] (`Bal`); a bare Bazaar id until the shard list has loaded. */
    fun shardId(displayName: String): String {
        shards()
        return shardsByName[HuntingProfitRules.key(displayName)]?.itemId
            ?: "SHARD_" + displayName.trim().uppercase(Locale.ROOT).replace(' ', '_')
    }

    /** The Bazaar product of a shard id, or null for any other item. */
    fun shardBazaarId(id: String): String? {
        if (id.startsWith("SHARD_")) return id
        if (!id.startsWith("ATTRIBUTE_SHARD_")) return null
        shards()
        return shardsById[id]?.bazaarName
    }

    /** Item id for a display name (exact, case-insensitive), including `Karma I` style book names. */
    fun id(name: String): String? {
        val compiled = ItemListRepository.compiled
        if (compiled == null) {
            ItemListRepository.request()
            return null
        }
        if (compiled !== nameSource) {
            val index = HashMap<String, String>()
            for (entry in compiled.entries) index.putIfAbsent(entry.plainName.lowercase(Locale.ROOT), entry.id)
            names = index
            nameSource = compiled
        }
        val trimmed = name.trim()
        names[trimmed.lowercase(Locale.ROOT)]?.let { return it }
        // Rune items are listed with their symbol, which chat rows are stripped of.
        if (trimmed.contains(" Rune ")) names["◆ ${trimmed.lowercase(Locale.ROOT)}"]?.let { return it }
        if (trimmed.endsWith(" Shard")) {
            shards()
            shardsByName[HuntingProfitRules.key(trimmed.removeSuffix(" Shard"))]?.let { return it.itemId }
        }
        val (book, level) = ProfitText.bookName(trimmed) ?: return null
        return sequenceOf("$book;$level", "ULTIMATE_$book;$level").firstOrNull { it in compiled.byId }
    }

    class Display(val name: String, val argb: Int)

    private val COINS_ICON: ItemStack by lazy { ItemStack(Items.GOLD_NUGGET) }

    /** The item's icon for a panel row, or null while the item list is still loading or the id is unknown. */
    fun icon(id: String): ItemStack? {
        if (id.endsWith(ProfitRules.LOOTSHARE_SUFFIX)) return icon(id.removeSuffix(ProfitRules.LOOTSHARE_SUFFIX))
        if (id == ProfitRules.COINS) return COINS_ICON
        val compiled = ItemListRepository.compiled ?: return null
        val shard = shardBazaarId(id)
        if (shard != null) return ShardIcons.icon(shard, display(id).name)
        val entry = compiled.byId[id] ?: return null
        return compiled.stacks.get(entry).takeIf { !it.isEmpty }
    }

    fun display(id: String): Display {
        if (id.endsWith(ProfitRules.LOOTSHARE_SUFFIX)) {
            val item = display(id.removeSuffix(ProfitRules.LOOTSHARE_SUFFIX))
            return Display("${item.name} (Lootshare)", item.argb)
        }
        if (id == ProfitRules.COINS) return Display("Coins", COIN_COLOR)
        if (shardBazaarId(id) != null) {
            shards()
            val shard = shardsById[id]
            val name = shard?.displayName ?: pretty(id.removePrefix("SHARD_").removePrefix("ATTRIBUTE_").substringBefore(';').removePrefix("SHARD_"))
            return Display("$name Shard", color(shard?.rarity))
        }
        val entry = ItemListRepository.compiled?.byId?.get(id) ?: return Display(pretty(id.substringBefore(';')), color(null))
        val name = entry.plainName.replace("[Lvl {LVL}] ", "")
        if (name == "Enchanted Book") {
            val line = ProfitText.bookLine(entry.lore)
            if (line != null) return Display(ChatText.stripSection(line).trim(), lineColor(line) ?: color(entry.rarity))
        }
        return Display(name, color(entry.rarity))
    }

    /** The color of the first `§x` color code of a lore line. */
    private fun lineColor(line: String): Int? = LINE_COLOR.find(line)?.let { match ->
        ChatFormatting.getByCode(match.groupValues[1][0])?.let { TextColor.fromLegacyFormat(it) }?.let { 0xFF000000.toInt() or it.value }
    }

    private val LINE_COLOR = Regex("§([0-9a-f])")

    private fun color(rarity: String?): Int {
        val found = SkyblockRarity.entries.firstOrNull { it.display.equals(rarity, ignoreCase = true) } ?: SkyblockRarity.COMMON
        return 0xFF000000.toInt() or found.color(true)
    }

    private fun pretty(id: String): String =
        id.lowercase(Locale.ROOT).split('_').joinToString(" ") { part -> part.replaceFirstChar { it.uppercase(Locale.ROOT) } }

    fun isPet(id: String): Boolean = ItemListRepository.compiled?.byId?.get(id)?.plainName?.startsWith("[Lvl") == true

    /** Coins one of [id] sells for in [mode] (Bazaar sales after tax, else lowest BIN), or null when unknown. */
    fun price(id: String, mode: String): Double? {
        if (id.endsWith(ProfitRules.LOOTSHARE_SUFFIX)) return price(id.removeSuffix(ProfitRules.LOOTSHARE_SUFFIX), mode)
        if (id == ProfitRules.COINS) return 1.0
        // Fossil Dust is not sold; 500 of it make a Suspicious Scrap.
        if (id == FOSSIL_DUST) return price("SUSPICIOUS_SCRAP", mode)?.div(500.0)
        // A trophy fish is worth the Magma Fish it fillets into.
        if (FishingProfitRules.isTrophyTier(id)) {
            FishingProfitRules.fillet(id, DropLists.get("TrophyFish"))?.let { return price("MAGMA_FISH", mode)?.times(it) }
        }
        val snapshot = PriceDisplayModule.INSTANCE.prices()
        val offers = mode == ProfitRules.SELL_OFFER
        val shard = shardBazaarId(id)
        val apiId = shard ?: SkyblockItemIds.priceId(id, id.contains(';') && isPet(id))
        if (mode == ProfitRules.NPC) return snapshot.npc?.get(apiId)
        if (shard != null) {
            if (shardAsked.add(shard)) ShardPriceFeed.extraWanted(listOf(shard))
            ShardPriceFeed.prices()[shard]?.let { price ->
                val each = price.each(offers)
                if (each > 0) return each * (1.0 - ShardValue.TAX)
            }
        }
        val product = snapshot.bazaar?.get(apiId)
        val bazaar = if (offers) product?.buyPrice else product?.sellPrice
        if (bazaar != null && bazaar > 0) return bazaar * (1.0 - ShardValue.TAX)
        return snapshot.lowestBin?.get(apiId)
    }

    /** Shard ids that are priced from the live order book, so the feed keeps running for them. */
    fun wantsShardPrices(ids: Collection<String>): List<String> = ids.mapNotNull { shardBazaarId(it) }
}
