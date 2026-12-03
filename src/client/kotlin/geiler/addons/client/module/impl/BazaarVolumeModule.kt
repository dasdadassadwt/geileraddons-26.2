package geiler.addons.client.module.impl

import geiler.addons.client.bazaar.BazaarMenus
import geiler.addons.client.gui.PlayerInventorySlotScreenAccess
import geiler.addons.client.hunting.ShardPriceFeed
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.pricing.SkyblockItemIds
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.Optional

/**
 * Bazaar Volume: on a bazaar product page, the filler pane above the product (slot 4) is drawn as a sign whose
 * tooltip shows the product's insta-buys and insta-sells per day and per week. Units come from `quick_status`
 * (`buyMovingWeek`, `sellMovingWeek`) of Hypixel's public bazaar endpoint through [ShardPriceFeed]; per day is the
 * week over 7. Nothing is clicked or sent to the server; the real slot stays a glass pane.
 */
class BazaarVolumeModule private constructor() : Module(
    "Bazaar Volume",
    "Shows how many units of a bazaar product are insta-bought and insta-sold per day and per week, on a sign above the product.",
    Category.MISCELLANEOUS,
    false,
) {
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 200L, 300)
    // Lazy: item components are not bound yet when modules register.
    private val sign by lazy { ItemStack(Items.OAK_SIGN) }
    /** Product id of the open page; "" when the page has no known id; null when no product page is open. */
    private var pageId: String? = null
    private var pageSince = 0L
    private var shownFor: String? = null
    private var shardNames: Map<String, String>? = null

    override fun onEnable() {
        diagnostics.enable("slot=$SIGN_SLOT")
    }

    override fun onDisable() {
        pageId = null
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val now = System.currentTimeMillis()
        val id = readPage()
        if (id != pageId) {
            pageId = id
            pageSince = now
            val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*>
            val name = screen?.menu?.slots?.getOrNull(PRODUCT_SLOT)?.item?.let { SkyblockItems.realName(it) }
            diagnostics.event("PAGE id=${id?.ifEmpty { "unknown" } ?: "none"} name=${name?.take(40)}")
        }
        if (!id.isNullOrEmpty()) {
            ShardPriceFeed.wantPage(id, now)
            ShardPriceFeed.tick(now, true)
        }
        diagnostics.statusOnChange {
            val book = id?.let { ShardPriceFeed.prices()[it]?.book }
            "page=${id ?: "none"} book=${book != null} buyWeek=${book?.buyMovingWeek} sellWeek=${book?.sellMovingWeek} prices=${ShardPriceFeed.status(now)}"
        }
    }

    /** The product id when a product page with a filler pane in [SIGN_SLOT] is open, else null. */
    private fun readPage(): String? {
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return null
        return pageOf(screen)
    }

    private fun pageOf(screen: AbstractContainerScreen<*>): String? {
        val slots = screen.menu.slots
        if (slots.size <= PRODUCT_SLOT + PLAYER_SLOTS) return null
        val names = slots.take(slots.size - PLAYER_SLOTS).map { it.item.hoverName.string }
        if (!BazaarMenus.isProductPage(screen.title.string.trim(), names)) return null
        val filler = slots[SIGN_SLOT].item
        if (!BazaarMenus.isFiller(BuiltInRegistries.ITEM.getKey(filler.item).toString(), SkyblockItems.realName(filler))) return null
        val product = slots[PRODUCT_SLOT].item
        val fromData = SkyblockItems.readTag(product)?.let { SkyblockItemIds.apiId(it) }.orEmpty()
        if (fromData.isNotEmpty() && fromData != "ENCHANTED_BOOK") return fromData
        // Bazaar menu books and shards carry no item id; take it from the name.
        val name = SkyblockItems.realName(product)
        if (product.`is`(Items.ENCHANTED_BOOK)) return BazaarMenus.bookId(name).orEmpty()
        return SkyblockItemIds.shardApiId(name, shards()).orEmpty()
    }

    /** Shard table, fetched off the client thread the first time a page without an id opens; parsed once. */
    private fun shards(): Map<String, String> {
        shardNames?.let { return it }
        val cat = geiler.addons.client.hunting.AttributeShards.catalog() ?: return emptyMap()
        return cat.bazaarByDisplayName.also { shardNames = it }
    }

    private fun isSignSlot(screen: AbstractContainerScreen<*>, slot: Slot): Boolean =
        isEnabled() && slot.index == SIGN_SLOT && slot.container !== Minecraft.getInstance().player?.inventory && pageId != null &&
            pageOf(screen) == pageId

    /** Draws the sign in place of the pane; true cancels the vanilla slot draw. */
    fun onExtractSlot(graphics: GuiGraphicsExtractor, screen: AbstractContainerScreen<*>, slot: Slot): Boolean {
        if (!isSignSlot(screen, slot)) return false
        graphics.item(sign, slot.x, slot.y)
        return true
    }

    /** Shows the volume tooltip while the sign is hovered; true cancels the pane's own tooltip. */
    fun onExtractTooltip(graphics: GuiGraphicsExtractor, screen: AbstractContainerScreen<*>, mouseX: Int, mouseY: Int): Boolean {
        val hovered = (screen as? PlayerInventorySlotScreenAccess)?.`geileraddons$hoveredSlot`() ?: return false
        if (!isSignSlot(screen, hovered)) return false
        val id = pageId ?: return false
        val book = if (id.isEmpty()) null else ShardPriceFeed.prices()[id]?.book
        val age = if (book == null) -1L else (System.currentTimeMillis() - ShardPriceFeed.fetchedAt()) / 1000
        val missing = when {
            book != null -> null
            id.isEmpty() -> ""
            ShardPriceFeed.fetchedAt() > pageSince -> id
            else -> null
        }
        val lines = BazaarMenus.volumeLines(book, age, missing).map { Component.literal(it) }
        graphics.setTooltipForNextFrame(Minecraft.getInstance().font, lines, Optional.empty(), mouseX, mouseY)
        if (shownFor != id) {
            shownFor = id
            diagnostics.event("TOOLTIP id=$id book=${book != null} buyWeek=${book?.buyMovingWeek} sellWeek=${book?.sellMovingWeek}")
        }
        return true
    }

    companion object {
        private const val PLAYER_SLOTS = 36
        private const val PRODUCT_SLOT = 13
        private const val SIGN_SLOT = 4

        @JvmField
        val INSTANCE = BazaarVolumeModule()
    }
}
