package geiler.addons.client.module.impl

import geiler.addons.client.dungeon.DungeonFloor
import geiler.addons.client.dungeon.PartyFinderEntries
import geiler.addons.client.dungeon.PartyFinderListing
import geiler.addons.client.dungeon.PartyMemberStats
import geiler.addons.client.gui.ContainerSkin
import geiler.addons.client.gui.ContainerSkins
import geiler.addons.client.gui.GenericMenuGrid
import geiler.addons.client.gui.GuiTheme
import geiler.addons.client.gui.TextFieldInput
import geiler.addons.client.gui.TextFieldModel
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.item.ItemStack
import kotlin.math.max
import kotlin.math.min

/**
 * Custom Party Finder: replaces the Party Finder chest menu with a scrolling list of parties (leader, floor, note,
 * members with class and level, requirements) plus each member's cached stats, chosen in Party Finder Listings.
 * Behavior follows Skyblocker's Party Finder screen; every button is a click on the real menu slot. The header names
 * the floor being searched (a click opens Search Settings); scrolling past the last party turns to the next page. The
 * menus around it (Catacombs Gate, Search Settings, floor and class pickers) get the generic themed card view in the
 * same frame, and the last view stays up while the next menu's contents are still on the way.
 */
class CustomPartyFinderModule private constructor(private val memberStats: BooleanSetting) : Module(
    "Custom Party Finder",
    "Replaces the Party Finder menu with a searchable party list that also shows each member's dungeon stats.",
    Category.F7,
    false,
    memberStats,
), ContainerSkin {
    private val diagnostics = moduleDiagnostics(Category.F7, 8, 100L, 300)
    private val search = TextFieldModel(32)
    var searchFocused = false
        private set
    private var scroll = 0
    /** Drawn scroll position in rows, eased toward [scroll]. */
    private var scrollAnim = 0f
    private var pageNumber = 1
    private var lastPageClickMs = 0L
    private var lastContainer = -1
    private var bypassContainer = -1
    private var heldContainer = -1
    private var cacheKey = Long.MIN_VALUE
    private var view: View? = null
    private var kuudra = false
    private var lastClickMs = 0L
    private var hovered: PartyFinderEntries.Party? = null
    private var joins = 0
    private var buttons = 0

    /** What was last read from a menu; [page] is null for a generic menu. */
    private class View(
        val containerId: Int,
        val title: String,
        val items: List<ItemStack>,
        val page: PartyFinderEntries.Page?,
        val floor: String,
        val back: Int,
    )

    private data class Rect(val x: Int, val y: Int, val w: Int, val h: Int) {
        fun contains(px: Double, py: Double) = px >= x && px < x + w && py >= y && py < y + h
    }

    private val targets = ArrayList<Pair<Rect, () -> Unit>>()

    override fun onEnable() {
        diagnostics.enable("memberStats=${memberStats.value()}")
    }

    override fun onDisable() {
        val lookup = PartyMemberStats.shared
        diagnostics.event("COUNTS joins=$joins buttons=$buttons lookupsOk=${lookup.done} lookupsFailed=${lookup.failed}")
        lookup.drop()
        targets.clear()
        view = null
        hovered = null
        searchFocused = false
        bypassContainer = -1
        heldContainer = -1
        lastContainer = -1
        cacheKey = Long.MIN_VALUE
        diagnostics.disable()
    }

    override fun onClose(screen: AbstractContainerScreen<*>) {
        if (screen.menu.containerId == bypassContainer) bypassContainer = -1
        if (screen.menu.containerId == lastContainer) {
            targets.clear()
            hovered = null
            searchFocused = false
            PartyMemberStats.shared.drop()
        }
    }

    // ---- ownership --------------------------------------------------------------------------------------------

    override fun owns(screen: AbstractContainerScreen<*>): Boolean {
        if (!isEnabled() || screen.menu !is ChestMenu || screen.menu.containerId == bypassContainer) return false
        // A freshly opened menu is empty for a few frames; do not let vanilla (or a differently sized panel) flash.
        if (loading(screen)) {
            val title = screen.title.string
            if (PartyFinderEntries.isFinderTitle(title)) return !kuudra
            return PartyFinderEntries.isDungeonMenu(title, null) || holding()
        }
        refresh(screen)
        return view?.containerId == screen.menu.containerId
    }

    private fun loading(screen: AbstractContainerScreen<*>) = GenericMenuGrid.chestItems(screen).all { it.isEmpty }

    /** True shortly after one of our own clicks, while the menu it opens has not filled yet. */
    private fun holding() = view != null && System.currentTimeMillis() - lastClickMs < HOLD_MS

    /** Re-reads the menu when its contents changed (the state id moves with every server update). */
    private fun refresh(screen: AbstractContainerScreen<*>) {
        val menu = screen.menu as ChestMenu
        val key = menu.containerId.toLong() * 1_000_003L + menu.stateId
        if (key == cacheKey) return
        cacheKey = key
        if (menu.containerId == heldContainer) {
            heldContainer = -1
            diagnostics.event("MENU loaded afterClickMs=${System.currentTimeMillis() - lastClickMs}")
        }
        // Copies: a click moves the real stack to the cursor client-side, which would blank its card until the server answers.
        val items = GenericMenuGrid.chestItems(screen).map { it.copy() }
        val title = screen.title.string
        val back = items.indexOfFirst { !it.isEmpty && SkyblockItems.realName(it) == "Go Back" }
        if (!PartyFinderEntries.isFinderTitle(title)) {
            val backLore = items.getOrNull(back)?.let { SkyblockItems.loreLines(it).firstOrNull() }
            view = if (PartyFinderEntries.isDungeonMenu(title, backLore)) View(newContainer(menu), title, items, null, "", back) else null
            return
        }
        val slots = items.mapIndexed { i, stack ->
            PartyFinderEntries.SlotInfo(
                i,
                if (stack.isEmpty) "" else BuiltInRegistries.ITEM.getKey(stack.item).toString(),
                if (stack.isEmpty) "" else SkyblockItems.realName(stack),
                SkyblockItems.loreLines(stack),
            )
        }
        kuudra = slots.any { s -> s.lore.any { it.contains("Kuudra") } && s.itemId != "minecraft:player_head" } ||
            slots.any { s -> s.itemId == "minecraft:player_head" && s.lore.any { it.trim().startsWith("Dungeon:") && it.contains("Kuudra") } }
        if (kuudra) {
            view = null
            return
        }
        val read = PartyFinderEntries.page(slots, menu.rowCount)
        val floor = slots.getOrNull(read.settings)?.let { PartyFinderEntries.searchedFloor(it.lore) }.orEmpty()
        view = View(newContainer(menu), title, items, read, floor, read.back)
        if (showStats()) {
            PartyMemberStats.shared.want((listOfNotNull(read.yourParty) + read.parties).flatMap { party -> party.members.map { it.name } })
        }
        diagnostics.event(
            "PAGE parties=${read.parties.size} joinable=${read.parties.count { it.joinable }} empty=${read.empty} " +
                "buttons=prev:${read.previous},next:${read.next},refresh:${read.refresh},settings:${read.settings}," +
                "create:${read.create},delist:${read.delist},back:${read.back}",
        )
    }

    private fun newContainer(menu: ChestMenu): Int {
        if (menu.containerId != lastContainer) {
            lastContainer = menu.containerId
            // A new menu that our own page click did not open is page 1 of a fresh search.
            if (System.currentTimeMillis() - lastPageClickMs > PAGE_MEMORY_MS) pageNumber = 1
            scroll = 0
            scrollAnim = 0f
        }
        return menu.containerId
    }

    // ---- drawing ----------------------------------------------------------------------------------------------

    /** One frame for the finder and every menu around it. */
    private fun panel(screen: AbstractContainerScreen<*>): Rect {
        val w = min(W, screen.width - 16)
        val h = min(H, screen.height - 16)
        return Rect((screen.width - w) / 2, (screen.height - h) / 2, w, h)
    }

    override fun render(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        targets.clear()
        hovered = null
        diagnostics.advance()
        val p = panel(screen)
        graphics.fill(0, 0, screen.width, screen.height, GuiTheme.DIALOG_SHADE)
        val id = screen.menu.containerId
        val loading = loading(screen)
        if (loading && heldContainer != id) {
            heldContainer = id
            diagnostics.event("MENU hold title=${screen.title.string.take(30)} previous=${holding()}")
        }
        // The previous view stays up (without click targets) until the new contents arrive.
        val shown = view?.takeIf { it.containerId == id || (loading && holding()) }
        val live = shown?.containerId == id
        val read = shown?.page
        if (read == null) {
            drawMenu(screen, graphics, shown, p, mouseX, mouseY)
        } else {
            drawFinder(screen, graphics, shown, read, p, mouseX, mouseY)
        }
        if (!live) targets.clear()
    }

    private fun drawMenu(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, shown: View?, p: Rect, mouseX: Int, mouseY: Int) {
        val title = shown?.title ?: screen.title.string
        val cards = GenericMenuGrid.draw(screen, graphics, title, mouseX, mouseY, shown?.items ?: emptyList(), intArrayOf(p.x, p.y, p.w, p.h))
        var right = p.x + p.w - 8
        right = headerButton(graphics, "Vanilla", right, p.y, 44, true, mouseX, mouseY) { vanilla(screen) }
        if (shown != null && shown.back >= 0) {
            headerButton(graphics, "Back", right, p.y, 36, true, mouseX, mouseY) { press(screen, shown.back, "back") }
        }
        for (c in cards) targets.add(Rect(c.x, c.y, c.w, c.h) to { press(screen, c.slot, "menu:${title.take(20)}") })
    }

    private fun vanilla(screen: AbstractContainerScreen<*>) {
        bypassContainer = screen.menu.containerId
        diagnostics.event("VANILLA menu=${screen.title.string.take(30)}")
    }

    /** A button ending at [right]; returns the right edge for the next one. */
    private fun headerButton(
        graphics: GuiGraphicsExtractor, label: String, right: Int, top: Int, width: Int, active: Boolean,
        mouseX: Int, mouseY: Int, onClick: () -> Unit,
    ): Int {
        val font = Minecraft.getInstance().font
        val r = Rect(right - width, top + 4, width, 14)
        val hover = active && r.contains(mouseX.toDouble(), mouseY.toDouble())
        GuiTheme.roundedRect(graphics, r.x, r.y, r.w, r.h, 3, if (hover) GuiTheme.BUTTON_HOVER else GuiTheme.BUTTON_BG)
        graphics.centeredText(font, label, r.x + r.w / 2, r.y + 3, if (active) GuiTheme.TEXT_PRIMARY else GuiTheme.TEXT_MUTED)
        if (active) targets.add(r to onClick)
        return r.x - 3
    }

    private fun showStats() = memberStats.value() && PartyFinderListingsModule.INSTANCE.statChoice().any()

    private fun rowHeight() = if (showStats()) ROW_WITH_STATS else ROW

    private fun drawFinder(
        screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, shown: View, read: PartyFinderEntries.Page,
        p: Rect, mouseX: Int, mouseY: Int,
    ) {
        val font = Minecraft.getInstance().font
        GuiTheme.roundedRectBordered(graphics, p.x, p.y, p.w, p.h, GuiTheme.RADIUS_SMALL, GuiTheme.PANEL_TOP, GuiTheme.PANEL_BOTTOM, GuiTheme.BORDER)
        graphics.text(font, "§lParty Finder", p.x + 8, p.y + 7, GuiTheme.TEXT_PRIMARY, false)
        // Top buttons.
        var bx = p.x + p.w - 8
        fun button(label: String, slot: Int, width: Int, onClick: (() -> Unit)? = null) {
            bx = headerButton(graphics, label, bx, p.y, width, slot >= 0 || onClick != null, mouseX, mouseY, onClick ?: { press(screen, slot, label) })
        }
        button("Vanilla", -1, 44) { vanilla(screen) }
        button("Back", shown.back, 36)
        button("▶", read.next, 14) { turnPage(screen, read.next, +1) }
        button("◀", read.previous, 14) { turnPage(screen, read.previous, -1) }
        button("⟳", read.refresh, 14)
        if (read.delist >= 0) button("De-list", read.delist, 44) else button("Create", read.create, 44)
        button("Settings", read.settings, 48)
        // The floor being searched, from the Search Settings button; a click opens the settings to change it. It gets
        // the room the buttons leave so the two never overlap.
        val floorX = p.x + 8 + font.width("§lParty Finder") + 6
        val floorText = GuiTheme.fit(font, "§b" + shown.floor.ifEmpty { "Floor ?" } + " §8· §7Page $pageNumber", max(0, bx - 4 - floorX - 6))
        val floorRect = Rect(floorX, p.y + 5, font.width(floorText) + 6, 12)
        if (floorRect.contains(mouseX.toDouble(), mouseY.toDouble())) GuiTheme.roundedRect(graphics, floorRect.x, floorRect.y, floorRect.w, floorRect.h, 3, GuiTheme.BUTTON_HOVER)
        graphics.text(font, floorText, floorRect.x + 3, floorRect.y + 2, GuiTheme.TEXT_PRIMARY, false)
        if (read.settings >= 0) targets.add(floorRect to { press(screen, read.settings, "floor") })
        // Search box.
        val box = Rect(p.x + 8, p.y + 22, p.w - 16, 14)
        GuiTheme.roundedRect(graphics, box.x, box.y, box.w, box.h, 3, GuiTheme.CARD_BG)
        if (search.text.isEmpty() && !searchFocused) graphics.text(font, "Search leader, member, note, floor...", box.x + 4, box.y + 3, GuiTheme.TEXT_MUTED, false)
        TextFieldInput.draw(graphics, font, search, box.x + 4, box.y + 3, box.w - 8, GuiTheme.TEXT_PRIMARY, 0xAA3366CC.toInt(), searchFocused)
        // Party list.
        val list = ArrayList<PartyFinderEntries.Party>()
        read.yourParty?.let(list::add)
        read.parties.filterTo(list) { it.slot != read.yourParty?.slot && PartyFinderEntries.matches(it, search.text) }
        val view = Rect(p.x + 8, p.y + 40, p.w - 16, p.h - 52)
        val row = rowHeight()
        val visible = view.h / row
        scroll = scroll.coerceIn(0, max(0, list.size - visible))
        scrollAnim += (scroll - scrollAnim) * SCROLL_EASE
        if (kotlin.math.abs(scroll - scrollAnim) < 0.01f) scrollAnim = scroll.toFloat()
        if (read.empty || list.isEmpty()) {
            graphics.centeredText(font, if (read.empty) "No parties are listed." else "No party matches.", view.x + view.w / 2, view.y + 20, GuiTheme.TEXT_SECONDARY)
        }
        graphics.enableScissor(view.x, view.y, view.x + view.w, view.y + view.h)
        val first = scrollAnim.toInt()
        for (i in first until min(list.size, first + visible + 1)) {
            val party = list[i]
            val r = Rect(view.x, view.y + ((i - scrollAnim) * row).toInt(), view.w, row - 3)
            val own = party === read.yourParty
            val hover = r.contains(mouseX.toDouble(), mouseY.toDouble())
            if (hover) hovered = party
            val bg = when {
                own -> GuiTheme.CATEGORY_SELECTED
                hover && party.joinable -> GuiTheme.CARD_BG_HOVER
                else -> GuiTheme.CARD_BG
            }
            GuiTheme.roundedRect(graphics, r.x, r.y, r.w, r.h, 4, bg)
            val join = if (own) null else PartyFinderEntries.joinState(party)
            if (join != null) graphics.fill(r.x, r.y + 3, r.x + 3, r.y + r.h - 3, if (join) JOIN_EDGE else BLOCKED_EDGE)
            drawParty(graphics, party, r, own)
            if (party.joinable && !own && r.y >= view.y && r.y + r.h <= view.y + view.h) targets.add(r to { press(screen, party.slot, "join") })
        }
        graphics.disableScissor()
        // Scroll progress: where the visible rows sit in the page's list.
        if (list.size > visible) {
            val thumbH = max(8, view.h * visible / list.size)
            val ty = view.y + ((view.h - thumbH) * (scrollAnim / max(1, list.size - visible))).toInt()
            graphics.fill(p.x + p.w - 5, view.y, p.x + p.w - 3, view.y + view.h, GuiTheme.CARD_BG)
            graphics.fill(p.x + p.w - 5, ty, p.x + p.w - 3, ty + thumbH, GuiTheme.SLIDER_FILL)
            graphics.text(font, "§8${scroll + 1}-${min(list.size, scroll + visible)} of ${list.size}", p.x + 8, p.y + p.h - 10, GuiTheme.TEXT_MUTED, false)
        }
        if (showStats()) hovered?.let { party -> PartyMemberStats.shared.prioritize(party.members.map { it.name }) }
    }

    private fun drawParty(graphics: GuiGraphicsExtractor, party: PartyFinderEntries.Party, r: Rect, own: Boolean) {
        val font = Minecraft.getInstance().font
        val code = PartyFinderEntries.shortFloor("${party.dungeon} ${party.floor}")
        val floor = "§b" + (code ?: "${party.dungeon.removePrefix("The ")} ${party.floor}")
        graphics.text(font, floor, r.x + r.w - 6 - font.width(floor), r.y + 4, GuiTheme.TEXT_PRIMARY, false)
        val title = GuiTheme.fit(font, (if (own) "§aYour party: " else "§e") + party.leader + "'s Party", r.w - 12 - font.width(floor) - 8)
        graphics.text(font, title, r.x + 6, r.y + 4, GuiTheme.TEXT_PRIMARY, false)
        val reason = party.blocked?.let { "§c" + GuiTheme.fit(font, it, r.w / 2) }
        reason?.let { graphics.text(font, it, r.x + r.w - 6 - font.width(it), r.y + 14, GuiTheme.TEXT_PRIMARY, false) }
        val req = buildString {
            if (party.classRequired > 0) append("Class ").append(party.classRequired)
            if (party.dungeonRequired > 0) { if (isNotEmpty()) append(" · "); append("Cata ").append(party.dungeonRequired) }
        }
        val noteRoom = r.w - 12 - (reason?.let { font.width(it) + 8 } ?: 0)
        val note = GuiTheme.fit(font, (if (party.note.isNotEmpty()) "§f" + party.note else "§8no note") + if (req.isNotEmpty()) "  §7Req: $req" else "", noteRoom)
        graphics.text(font, note, r.x + 6, r.y + 14, GuiTheme.TEXT_PRIMARY, false)
        val choice = PartyFinderListingsModule.INSTANCE.statChoice()
        val dungeonFloor = DungeonFloor.entries.firstOrNull { it.displayName() == code }
        val cell = (r.w - 12) / PartyFinderListing.MAX_MEMBERS
        for (i in 0 until PartyFinderListing.MAX_MEMBERS) {
            val x = r.x + 6 + i * cell
            val y = r.y + 26
            val member = party.members.getOrNull(i)
            if (member == null) {
                val open = party.openClasses().getOrNull(i - party.members.size)
                graphics.text(font, GuiTheme.fit(font, "§8Empty" + (if (open != null && i == party.members.size) " §7(${party.openClasses().joinToString("") { it.displayName().take(1) }})" else ""), cell - 4), x, y, GuiTheme.TEXT_MUTED, false)
                continue
            }
            val cls = member.dungeonClass?.displayName()?.take(1) ?: "?"
            graphics.text(font, GuiTheme.fit(font, member.name, cell - 4), x, y, GuiTheme.TEXT_PRIMARY, false)
            val level = "$cls ${member.level}"
            graphics.text(font, level, x, y + 10, PartyFinderListing.levelColor(member.level), true)
            if (!memberStats.value()) continue
            // Stats follow the level and wrap once.
            var px = x + font.width(level) + 6
            var line = y + 10
            for (part in PartyMemberStats.parts(PartyMemberStats.shared.get(member.name), dungeonFloor, choice)) {
                val width = font.width(part.text)
                if (px + width > x + cell - 4) {
                    if (line > y + 10) break
                    line += 10
                    px = x
                }
                graphics.text(font, part.text, px, line, 0xFF000000.toInt() or part.color, true)
                px += width + 5
            }
        }
    }

    private fun press(screen: AbstractContainerScreen<*>, slot: Int, what: String) {
        val now = System.currentTimeMillis()
        if (slot < 0 || now - lastClickMs < CLICK_GUARD_MS) return
        lastClickMs = now
        buttons++
        if (what == "join") joins++
        diagnostics.event("CLICK what=$what slot=$slot")
        Minecraft.getInstance().soundManager.play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f))
        ContainerSkins.clickSlot(screen, slot)
    }

    // ---- input ------------------------------------------------------------------------------------------------

    private fun onFinder(screen: AbstractContainerScreen<*>) = view?.let { it.containerId == screen.menu.containerId && it.page != null } == true

    override fun click(screen: AbstractContainerScreen<*>, event: MouseButtonEvent): Boolean {
        val p = panel(screen)
        val box = Rect(p.x + 8, p.y + 22, p.w - 16, 14)
        // Search Settings and pickers have no search box; its old rect must not take their clicks or keys.
        searchFocused = onFinder(screen) && box.contains(event.x(), event.y())
        if (searchFocused) {
            TextFieldInput.mousePressed(search, Minecraft.getInstance().font, event.x(), event.y(), box.x + 4, box.w - 8, event.hasShiftDown())
            return true
        }
        if (event.button() != 0) return true
        targets.firstOrNull { it.first.contains(event.x(), event.y()) }?.second?.invoke()
        return true
    }

    override fun scroll(screen: AbstractContainerScreen<*>, mouseX: Double, mouseY: Double, amount: Double): Boolean {
        if (!onFinder(screen)) return true
        val read = view?.page ?: return true
        val p = panel(screen)
        val visible = (p.h - 52) / rowHeight()
        val count = read.parties.count { it.slot != read.yourParty?.slot && PartyFinderEntries.matches(it, search.text) } +
            (if (read.yourParty != null) 1 else 0)
        val maxScroll = max(0, count - visible)
        // Past the last party turns to the next page, above the first to the previous one.
        if (amount < 0 && scroll >= maxScroll && read.next >= 0) {
            turnPage(screen, read.next, +1)
            return true
        }
        if (amount > 0 && scroll <= 0 && read.previous >= 0) {
            turnPage(screen, read.previous, -1)
            return true
        }
        scroll = (scroll - amount.toInt()).coerceIn(0, maxScroll)
        return true
    }

    private fun turnPage(screen: AbstractContainerScreen<*>, slot: Int, delta: Int) {
        if (slot < 0 || System.currentTimeMillis() - lastClickMs < CLICK_GUARD_MS) return
        press(screen, slot, if (delta > 0) "next" else "previous")
        lastPageClickMs = System.currentTimeMillis()
        pageNumber = max(1, pageNumber + delta)
        diagnostics.event("PAGE page=$pageNumber")
    }

    override fun key(screen: AbstractContainerScreen<*>, event: KeyEvent): Boolean {
        if (searchFocused && onFinder(screen)) {
            if (TextFieldInput.handleKey(search, event, "pf-search") == TextFieldInput.Outcome.CHANGED) scroll = 0
            return true
        }
        // The hidden vanilla slots must not take hotbar, drop or swap keys; the inventory key still closes the menu.
        return !Minecraft.getInstance().options.keyInventory.matches(event)
    }

    override fun type(screen: AbstractContainerScreen<*>, event: CharacterEvent): Boolean {
        if (!searchFocused || !onFinder(screen)) return false
        if (TextFieldInput.handleChar(search, event, "pf-search") == TextFieldInput.Outcome.CHANGED) scroll = 0
        return true
    }

    companion object {
        private const val W = 812
        private const val H = 400
        private const val ROW = 50
        private const val ROW_WITH_STATS = 60
        private const val CLICK_GUARD_MS = 300L
        private const val PAGE_MEMORY_MS = 3_000L
        private const val HOLD_MS = 1_000L
        private const val SCROLL_EASE = 0.3f
        private const val JOIN_EDGE = 0xFF55FF55.toInt()
        private const val BLOCKED_EDGE = 0xFFFF5555.toInt()

        @JvmField
        val INSTANCE = CustomPartyFinderModule(BooleanSetting("Member Stats", true))
    }
}
