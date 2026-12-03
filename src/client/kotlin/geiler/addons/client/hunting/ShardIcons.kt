package geiler.addons.client.hunting

import geiler.addons.client.itemlist.ItemListRepository
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

/**
 * A shard's head from the item list once it is loaded; a prismarine shard until then. The item list keys shards by
 * attribute ("ATTRIBUTE_SHARD_FORAGING_SPEED;1" is the Foxtrot Shard), so the display name finds them. Client thread only.
 */
object ShardIcons {
    private val FALLBACK: ItemStack by lazy { ItemStack(Items.PRISMARINE_SHARD) }
    private val cache = HashMap<String, ItemStack>()
    private var cachedFor: Any? = null

    /** [shardId] is the bazaar id (`SHARD_FOXTROT`), [name] the shard name with or without " Shard". */
    @JvmStatic
    fun icon(shardId: String, name: String): ItemStack {
        val compiled = ItemListRepository.compiled ?: return FALLBACK
        if (cachedFor !== compiled) {
            cache.clear()
            cachedFor = compiled
        }
        cache[shardId]?.let { return it }
        val full = if (name.endsWith(" Shard")) name else "$name Shard"
        val entry = compiled.byId[shardId] ?: compiled.byId["ATTRIBUTE_$shardId"]
            ?: compiled.entries.firstOrNull { it.id.startsWith("ATTRIBUTE_SHARD_") && (it.plainName.equals(name, ignoreCase = true) || it.plainName.equals(full, ignoreCase = true)) }
        val stack = entry?.let { compiled.stacks.get(it) }?.takeIf { !it.isEmpty } ?: return FALLBACK.also {
            if (entry == null) cache[shardId] = FALLBACK
        }
        cache[shardId] = stack
        return stack
    }
}
