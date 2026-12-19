package geiler.addons.client.module.impl

import geiler.addons.client.access.AbstractContainerScreenAccess
import geiler.addons.client.accessory.AccessoryBagScanner
import geiler.addons.client.accessory.AccessoryBagStore
import geiler.addons.client.accessory.AccessoryCatalog
import geiler.addons.client.accessory.AccessoryOptimizer
import geiler.addons.client.accessory.AccessoryRules
import geiler.addons.client.chat.OutgoingChat
import geiler.addons.client.hud.PanelStyle
import geiler.addons.client.hunting.MenuSidePanel
import geiler.addons.client.itemlist.ItemListRepository
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.pricing.NeuRecipes
import geiler.addons.client.pricing.PriceSnapshot
import geiler.addons.client.pricing.SkyblockItemIds
import geiler.addons.client.profileviewer.PvConstants
import geiler.addons.client.utility.SkyblockItems
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.registries.BuiltInRegistries

/**
 * Accessory Helper: scans the revamped Accessory Bag pages, cross-references every accessory in the full item list,
 * and shows a scrollable profit-tracker-style panel docked to the left of the inventory with clickable Type, Price
 * and Soulbound toggles, left-click AH/BZ and right-click /recipe actions, plus right-click BZ/AH search inside
 * SkyBlock's `/recipe` menu.
 */
class AccessoryHelperModule private constructor() : Module(
    "Accessory Helper",
    "Shows best Coins/MP accessory upgrades, missing talismans, recombobulators and enrichments beside the inventory, plus right-click BZ/AH search in /recipe.",
    Category.MISCELLANEOUS,
    false,
    *spec.settings.toTypedArray(),
) {
    private val typeSetting = spec.choice("type")
    private val priceSetting = spec.choice("price")
    private val soulboundSetting = spec.choice("soulbound")
    private val tierSetting = spec.choice("tier")
    private val showInSetting = spec.choice("showIn")
    private val iconsSetting = spec.toggle("icons")
    private val recipeSearchSetting = spec.toggle("recipeSearch")

    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 250L, 300)
    private val store = AccessoryBagStore()
    private val panel = MenuSidePanel()

    private var storeLoaded = false
    private var panelOpen = false
    private var marketSessionPendingUntilMs = 0L
    private var marketSessionActive = false
    private var lastScanHash = 0
    private var lastPriceRef: PriceSnapshot? = null
    private var lastCatalogSize = -1
    private var lastSettingsKey = ""
    private var craftCalc: NeuRecipes.Calculator? = null
    private var craftCalcPrices: PriceSnapshot? = null

    private var recs: List<AccessoryOptimizer.Recommendation> = emptyList()
    private var recById: Map<String, AccessoryOptimizer.Recommendation> = emptyMap()
    private var panelRows: List<PanelStyle.Row> = emptyList()

    override fun onEnable() {
        if (!storeLoaded) {
            store.loadFromDisk()
            storeLoaded = true
        }
        panelOpen = false
        marketSessionPendingUntilMs = 0L
        marketSessionActive = false
        panel.resetScroll()
        panel.hide()
        PriceDisplayModule.INSTANCE.setDemand(PriceDisplayModule.Demand.ACCESSORY_HELPER, true)
        ItemListRepository.request()
        PvConstants.get("misc")
        invalidate()
        diagnostics.enable("type=${typeSetting.value()} price=${priceSetting.value()} soulbound=${soulboundSetting.value()} tier=${tierSetting.value()} showIn=${showInSetting.value()}")
    }

    override fun onDisable() {
        panelOpen = false
        marketSessionPendingUntilMs = 0L
        marketSessionActive = false
        panel.resetScroll()
        panel.hide()
        PriceDisplayModule.INSTANCE.setDemand(PriceDisplayModule.Demand.ACCESSORY_HELPER, false)
        recs = emptyList()
        recById = emptyMap()
        panelRows = emptyList()
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        panelOpen = false
        marketSessionPendingUntilMs = 0L
        marketSessionActive = false
        panel.resetScroll()
        panel.hide()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        if (!SkyblockItems.inSkyblock()) {
            panelOpen = false
            marketSessionActive = false
            panel.hide()
            return
        }
        ItemListRepository.request()
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*>
        val title = screen?.title?.string ?: ""

        if (screen == null) {
            marketSessionActive = false
        } else if (AccessoryBagScanner.isAccessoryBag(title)) {
            scanOpenBagPage(screen, title)
            marketSessionActive = false
        } else if (isMarketOrRecipeMenu(screen, title)) {
            if (System.currentTimeMillis() <= marketSessionPendingUntilMs) {
                marketSessionActive = true
                marketSessionPendingUntilMs = 0L
            }
        } else {
            marketSessionActive = false
        }

        val shouldShow = screen != null && shouldShowOn(screen, title)
        if (shouldShow != panelOpen) {
            panelOpen = shouldShow
            if (!shouldShow) panel.hide()
        }

        if (panelOpen) {
            rebuildIfNeeded()
        }

        diagnostics.statusOnChange {
            "open=$panelOpen marketSession=$marketSessionActive pages=${store.visitedCount()}/${store.knownTotalPages} owned=${store.allOwned().size} " +
                "recs=${recs.size} type=${typeSetting.value()} price=${priceSetting.value()} soulbound=${soulboundSetting.value()} tier=${tierSetting.value()}"
        }
    }

    private fun shouldShowOn(screen: AbstractContainerScreen<*>, title: String): Boolean {
        if (AccessoryBagScanner.isAccessoryBag(title)) return true
        return when (showInSetting.value()) {
            SHOW_BAG_ONLY -> false
            SHOW_ALL_MENUS -> true
            else -> marketSessionActive && isMarketOrRecipeMenu(screen, title)
        }
    }

    private fun isMarketOrRecipeMenu(screen: AbstractContainerScreen<*>, title: String): Boolean {
        val lower = title.lowercase(java.util.Locale.ROOT)
        if (lower.contains("auction") || lower.contains("bazaar") || lower.contains("bin")) return true
        val slots = screen.menu.slots
        if (slots.size >= 36) {
            val s23 = slots[23].item
            val s32 = slots[32].item
            if (AccessoryRules.isRecipeMenu(SkyblockItems.realName(s23), SkyblockItems.loreLines(s23), SkyblockItems.realName(s32))) {
                return true
            }
        }
        return false
    }

    private fun scanOpenBagPage(screen: AbstractContainerScreen<*>, title: String) {
        val ref = AccessoryBagScanner.parseTitle(title) ?: return
        val slots = screen.menu.slots
        if (slots.size < 54) return
        val header = AccessoryBagScanner.parseHeader(
            SkyblockItems.loreLines(slots[4].item),
            SkyblockItems.loreLines(slots[47].item),
        )
        val owned = ArrayList<AccessoryBagScanner.OwnedAccessory>()
        val missing = ArrayList<AccessoryBagScanner.MissingPlaceholder>()
        var hash = ref.page * 31 + ref.total
        for (idx in AccessoryBagScanner.BAG_SLOTS) {
            val stack = slots[idx].item
            if (stack.isEmpty) continue
            val itemKey = BuiltInRegistries.ITEM.getKey(stack.item).toString()
            val tag = SkyblockItems.readTag(stack)
            val id = SkyblockItems.skyBlockId(stack)
            val nbtRecomb = (tag?.getIntOr("rarity_upgrades", 0) ?: 0) > 0
            val nbtEnriched = !tag?.getStringOr("talisman_enrichment", "").isNullOrEmpty()
            val parsed = AccessoryBagScanner.parseSlot(
                itemKey = itemKey,
                rawName = SkyblockItems.realName(stack),
                lore = SkyblockItems.loreLines(stack),
                skyblockId = id,
                nbtRecomb = nbtRecomb,
                nbtEnriched = nbtEnriched,
            ) ?: continue
            when (parsed) {
                is AccessoryBagScanner.OwnedAccessory -> {
                    owned += parsed
                    hash = hash * 31 + parsed.id.hashCode() + (if (parsed.recombobulated) 7 else 0) + (if (parsed.enriched) 13 else 0)
                }
                is AccessoryBagScanner.MissingPlaceholder -> {
                    missing += parsed
                    hash = hash * 31 + parsed.name.hashCode()
                }
            }
        }
        if (hash == lastScanHash && store.visitedCount() > 0) return
        lastScanHash = hash
        if (store.update(AccessoryBagScanner.PageScan(ref.page, ref.total, header, owned, missing))) {
            store.saveToDisk()
            invalidate()
        }
    }

    private fun invalidate() {
        lastSettingsKey = ""
    }

    private fun rebuildIfNeeded() {
        val prices = PriceDisplayModule.INSTANCE.prices()
        val catalog = AccessoryCatalog.current()
        val key = "${typeSetting.value()}|${priceSetting.value()}|${soulboundSetting.value()}|${tierSetting.value()}|${iconsSetting.value()}|$lastScanHash|${store.hasAllPages()}"
        if (key == lastSettingsKey && prices === lastPriceRef && catalog.size == lastCatalogSize) return

        lastSettingsKey = key
        lastPriceRef = prices
        lastCatalogSize = catalog.size

        val recipes = ItemListRepository.craftTable()
        if (recipes != null && recipes.isNotEmpty() && craftCalcPrices !== prices) {
            craftCalc = NeuRecipes.Calculator(
                recipes,
                prices.bazaar ?: emptyMap(),
                prices.lowestBin ?: emptyMap(),
                false,
            )
            craftCalcPrices = prices
        }

        val computed = AccessoryOptimizer.compute(
            owned = store.allOwned(),
            bagMissing = store.allMissingPlaceholders(),
            catalog = catalog,
            misc = PvConstants.get("misc"),
            prices = prices,
            craftCalculator = craftCalc,
            typeMode = typeSetting.value(),
            priceMode = priceSetting.value(),
            soulboundMode = soulboundSetting.value(),
            tierMode = tierSetting.value(),
            hasAllPages = store.hasAllPages(),
        )
        recs = computed
        recById = computed.associateBy { it.rowId }
        val showIcons = iconsSetting.value()
        panelRows = computed.map { r ->
            PanelStyle.Row(
                id = r.rowId,
                amount = r.amountLabel(),
                name = r.displayLabel,
                argb = MenuSidePanel.rarityArgb(r.rarity.display),
                value = r.valueLabel(),
                icon = if (showIcons) AccessoryCatalog.iconFor(r.targetId) else null,
                compactIcon = true,
            )
        }
    }

    fun render(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        if (!isEnabled() || !panelOpen) {
            panel.hide()
            return
        }
        rebuildIfNeeded()

        val footer = ArrayList<String>(2)
        val header = store.header
        val apText = if (header != null) "AP: §6${String.format(java.util.Locale.ROOT, "%,d", header.totalAp)}" else "AP: §7?"
        val slotText = if (header != null && header.maxSlots > 0) " §7(${header.usedSlots}/${header.maxSlots} slots)" else ""
        footer += "$apText$slotText"

        val pageNote = when {
            store.knownTotalPages == 0 -> "§eOpen Accessory Bag pages to scan"
            !store.hasAllPages() -> "§eScanned ${store.visitedCount()}/${store.knownTotalPages} pages (flip pages)"
            else -> "§7Scanned ${store.visitedCount()}/${store.knownTotalPages} pages (${store.allOwned().size} owned)"
        }
        footer += pageNote

        val typeVal = typeSetting.value()
        val priceVal = priceSetting.value()
        val sbVal = soulboundSetting.value()
        val tierVal = tierSetting.value()

        val links = ArrayList<PanelStyle.Link>(4)
        links += PanelStyle.Link(
            "Type: ",
            typeVal,
            ACTION_TYPE,
            "Click for ${AccessoryOptimizer.next(AccessoryOptimizer.TYPES, typeVal)}",
        )
        links += PanelStyle.Link(
            "Price: ",
            priceVal,
            ACTION_PRICE,
            "Click for ${AccessoryOptimizer.next(AccessoryOptimizer.PRICE_MODES, priceVal)}",
        )
        if (typeVal != AccessoryOptimizer.TYPE_ENRICHMENTS && typeVal != AccessoryOptimizer.TYPE_UNBUYABLE) {
            links += PanelStyle.Link(
                "Soulbound: ",
                sbVal,
                ACTION_SOULBOUND,
                "Click for ${AccessoryOptimizer.next(AccessoryOptimizer.SOULBOUND_MODES, sbVal)}",
            )
        }
        if (typeVal != AccessoryOptimizer.TYPE_ENRICHMENTS) {
            links += PanelStyle.Link(
                "Tier: ",
                tierVal,
                ACTION_TIER,
                "Click for ${AccessoryOptimizer.next(AccessoryOptimizer.TIER_MODES, tierVal)}",
            )
        }

        panel.render(
            screen = screen,
            graphics = graphics,
            mouseX = mouseX,
            mouseY = mouseY,
            title = "Accessory Helper",
            rows = panelRows,
            footer = footer,
            links = links,
            rowTooltips = { row -> recById[row.id]?.tooltip() ?: "" },
            interactiveRows = true,
        )
    }

    fun onMouseClick(screen: AbstractContainerScreen<*>, mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (!isEnabled()) return false

        // 1. Handle clicks on the Accessory Helper side panel (left-click AH/BZ, right-click /recipe, links)
        if (panelOpen) {
            val handled = panel.onMouseClick(
                mouseX = mouseX,
                mouseY = mouseY,
                button = button,
                onRowClick = { id, btn -> handleRowClick(id, btn) },
                onAction = { action -> handleLinkClick(action) },
            )
            if (handled) return true
        }

        // 2. Right-click any ingredient or result inside SkyBlock's `/recipe` menu -> search BZ or AH
        if (button == 1 && recipeSearchSetting.value()) {
            return handleRecipeRightClick(screen, mouseX, mouseY)
        }
        return false
    }

    private fun handleRowClick(rowId: String, button: Int): Boolean {
        if (button != 0 && button != 1) return false
        val rec = recById[rowId] ?: return false
        val cmd = AccessoryRules.hudClickCommand(rec.targetName, rec.isBazaar, rightClick = (button == 1)) ?: return false
        marketSessionPendingUntilMs = System.currentTimeMillis() + MARKET_SESSION_GRACE_MS
        OutgoingChat.send(cmd)
        diagnostics.event("HUD_CLICK btn=$button cmd=$cmd")
        return true
    }

    private fun handleLinkClick(action: String): Boolean = when (action) {
        ACTION_TYPE -> {
            typeSetting.setValue(AccessoryOptimizer.next(AccessoryOptimizer.TYPES, typeSetting.value()))
            panel.resetScroll()
            invalidate()
            rebuildIfNeeded()
            true
        }
        ACTION_PRICE -> {
            priceSetting.setValue(AccessoryOptimizer.next(AccessoryOptimizer.PRICE_MODES, priceSetting.value()))
            invalidate()
            rebuildIfNeeded()
            true
        }
        ACTION_SOULBOUND -> {
            soulboundSetting.setValue(AccessoryOptimizer.next(AccessoryOptimizer.SOULBOUND_MODES, soulboundSetting.value()))
            panel.resetScroll()
            invalidate()
            rebuildIfNeeded()
            true
        }
        ACTION_TIER -> {
            tierSetting.setValue(AccessoryOptimizer.next(AccessoryOptimizer.TIER_MODES, tierSetting.value()))
            panel.resetScroll()
            invalidate()
            rebuildIfNeeded()
            true
        }
        else -> false
    }

    private fun handleRecipeRightClick(screen: AbstractContainerScreen<*>, mouseX: Double, mouseY: Double): Boolean {
        val slots = screen.menu.slots
        if (slots.size < 36) return false
        val slot23 = slots[23].item
        val slot32 = slots[32].item
        if (!AccessoryRules.isRecipeMenu(
                SkyblockItems.realName(slot23),
                SkyblockItems.loreLines(slot23),
                SkyblockItems.realName(slot32),
            )
        ) return false

        val access = screen as AbstractContainerScreenAccess
        val left = access.`geileraddons$getLeftPos`()
        val top = access.`geileraddons$getTopPos`()
        val hit = slots.firstOrNull { s ->
            s.index in AccessoryRules.RECIPE_CLICKABLE_SLOTS &&
                !s.item.isEmpty &&
                mouseX >= left + s.x && mouseX < left + s.x + 16 &&
                mouseY >= top + s.y && mouseY < top + s.y + 16
        } ?: return false

        val stack = hit.item
        val tag = SkyblockItems.readTag(stack)
        val apiId = if (tag != null) SkyblockItemIds.apiId(tag) else SkyblockItems.skyBlockId(stack)
        val prices = PriceDisplayModule.INSTANCE.prices()
        val isBazaar = apiId.isNotEmpty() && prices.bazaar?.containsKey(apiId) == true
        val cmd = AccessoryRules.recipeRightClickCommand(SkyblockItems.realName(stack), isBazaar) ?: return false
        if (marketSessionActive) marketSessionPendingUntilMs = System.currentTimeMillis() + MARKET_SESSION_GRACE_MS
        OutgoingChat.send(cmd)
        diagnostics.event("RECIPE_RCLICK slot=${hit.index} apiId=$apiId bz=$isBazaar cmd=$cmd")
        return true
    }

    fun onMouseScroll(mouseX: Double, mouseY: Double, vertical: Double): Boolean {
        if (!isEnabled() || !panelOpen) return false
        return panel.onMouseScroll(mouseX, mouseY, vertical)
    }

    companion object {
        private const val SHOW_BAG_ONLY = "Accessory Bag"
        private const val SHOW_ALL_MENUS = "All Containers"
        private const val MARKET_SESSION_GRACE_MS = 15_000L

        private const val ACTION_TYPE = "type"
        private const val ACTION_PRICE = "price"
        private const val ACTION_SOULBOUND = "soulbound"
        private const val ACTION_TIER = "tier"

        private val spec = ModuleSettingsSpec.of("Accessory Helper")

        @JvmField
        val INSTANCE = AccessoryHelperModule()

        init {
            ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
                if (screen is AbstractContainerScreen<*>) {
                    ScreenEvents.afterForeground(screen).register { _, graphics, mouseX, mouseY, _ ->
                        INSTANCE.render(screen, graphics, mouseX, mouseY)
                    }
                    ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
                        !INSTANCE.onMouseClick(screen, event.x(), event.y(), event.button())
                    }
                    ScreenMouseEvents.allowMouseScroll(screen).register { _, x, y, _, vertical ->
                        !INSTANCE.onMouseScroll(x, y, vertical)
                    }
                }
            }
        }
    }
}
