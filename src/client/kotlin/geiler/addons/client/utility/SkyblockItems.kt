package geiler.addons.client.utility

import net.minecraft.nbt.CompoundTag
import net.minecraft.world.item.component.CustomData
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.presentation.WeakIdentityCache
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.ItemStack

/** SkyBlock item facts read from a stack: its Hypixel id, unique id, plain lore and right-click ability line. */
object SkyblockItems {
    /** The Hypixel `id` from the stack's custom data, or an empty string. The one id reader; do not parse it again. */
    @JvmStatic
    fun skyBlockId(stack: ItemStack): String = if (stack.isEmpty) "" else skyBlockId(stack.get(DataComponents.CUSTOM_DATA))

    @JvmStatic
    fun skyBlockId(data: CustomData?): String = if (data == null || data.isEmpty) "" else skyBlockId(readTag(data)!!)

    /**
     * The custom data as a tag that is **read only**: `CustomData.copyTag()` deep-copies the whole NBT on every call,
     * so inventory scans and per-frame slot overlays copied it once per stack per frame. A stack keeps the same
     * `CustomData` instance until its data changes, so the copy is made once per instance and reused (C-17). Never
     * mutate the result; null when the stack has no custom data. Safe from any thread.
     */
    @JvmStatic
    fun readTag(data: CustomData?): CompoundTag? {
        if (data == null) return null
        synchronized(tagCache) {
            tagCache[data]?.let { return it }
            val copy = data.copyTag()
            tagCache[data] = copy
            return copy
        }
    }

    /** [readTag] of the stack's custom data component. */
    @JvmStatic
    fun readTag(stack: ItemStack): CompoundTag? = if (stack.isEmpty) null else readTag(stack.get(DataComponents.CUSTOM_DATA))

    private const val MAX_CACHED_TAGS = 1024
    private val tagCache = WeakIdentityCache<CustomData, CompoundTag>(MAX_CACHED_TAGS)

    /** Top-level `id` (26.x Hypixel items), falling back to the legacy `ExtraAttributes.id`. Reads the tag, never its text. */
    @JvmStatic
    fun skyBlockId(tag: CompoundTag): String =
        tag.getStringOr("id", "").ifEmpty { tag.getCompoundOrEmpty("ExtraAttributes").getStringOr("id", "") }

    /** [skyBlockId] or null when the stack has none. */
    @JvmStatic
    fun skyBlockIdOrNull(stack: ItemStack): String? = skyBlockId(stack).ifEmpty { null }

    /** The Hypixel per-item `uuid` from the stack's custom data, or an empty string. */
    @JvmStatic
    fun itemUuid(stack: ItemStack): String =
        readTag(stack)?.getStringOr("uuid", "") ?: ""

    /** The item's display name as the server sent it; Item Rename overrides never leak into name-based logic. */
    @JvmStatic
    fun realName(stack: ItemStack): String = geiler.addons.client.rename.RenameApplier.original(stack).hoverName.string

    /** Lore lines as plain text (formatting codes already dropped by the component string). */
    @JvmStatic
    fun loreLines(stack: ItemStack): List<String> =
        if (stack.isEmpty) emptyList() else stack.get(DataComponents.LORE)?.lines()?.map { it.string } ?: emptyList()

    /** The lore line naming a right-click ability, e.g. `Ability: Instant Transmission  RIGHT CLICK`, or "". */
    @JvmStatic
    fun rightClickAbility(stack: ItemStack): String = rightClickAbility(loreLines(stack))

    @JvmStatic
    fun rightClickAbility(lore: List<String>): String =
        lore.firstOrNull { it.contains("Ability: ") && it.endsWith("RIGHT CLICK") } ?: ""

    /** Whether the Hypixel Mod API has named an island, i.e. the player is on SkyBlock. */
    @JvmStatic
    fun inSkyblock(): Boolean = HypixelModApi.currentIsland() != Island.NONE
}
