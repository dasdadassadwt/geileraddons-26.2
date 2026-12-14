package geiler.addons.client.module.impl

import geiler.addons.client.utility.SkyblockItems
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.module.TextSetting
import geiler.addons.client.utility.PlayerAlerts
import geiler.addons.client.gui.ContainerSurfaces.clickSlot
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen

private fun key(setting: TextSetting): String = ContainerKeybindRules.normalize(setting.value())

/** Keys for Next/Previous page, Unequip and each set in the Wardrobe menu, after Odin's Wardrobe Keybinds. */
class WardrobeKeybindsModule private constructor() : Module(
    "Wardrobe Keybinds",
    "Allows you to use keybinds to navigate the wardrobe.",
    Category.MISCELLANEOUS,
    false,
    *spec.settings.toTypedArray(),
) {
    private val nextPage = spec.text("nextPage")
    private val previousPage = spec.text("previousPage")
    private val unequip = spec.text("unequip")
    private val disableUnequip = spec.toggle("disableUnequip")
    private val setKeys = (1..9).map { spec.text("wardrobe$it") }
    private var clicks = 0L
    private var blocked = 0L
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 100L, 300)

    init {
        group(*spec.groups.toTypedArray())
    }

    override fun onEnable() {
        clicks = 0L
        blocked = 0L
        diagnostics.enable("disableUnequip=${disableUnequip.value()}")
    }

    override fun onDisable() {
        diagnostics.event("DISABLE clicks=$clicks blocked=$blocked")
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        diagnostics.status { "enabled=true clicks=$clicks alreadyEquipped=$blocked suppressedEvents=$it" }
    }

    /** A key press in a container screen; true means the press was used and must not reach the screen. */
    fun onKey(screen: AbstractContainerScreen<*>, pressedKeyName: String): Boolean {
        if (!isEnabled()) return false
        val title = screen.title.string
        if (!ContainerKeybindRules.isWardrobeTitle(title)) return false
        // A key bound to nothing here must not cost a scan of every slot (L-119).
        val next = key(nextPage)
        val previous = key(previousPage)
        val unequipKey = key(unequip)
        val sets = setKeys.map(::key)
        if (pressedKeyName != next && pressedKeyName != previous && pressedKeyName != unequipKey && pressedKeyName !in sets) return false
        val slots = screen.menu.slots
        val equipped = ContainerKeybindRules.equippedWardrobeSlot(slots.map { it.index to it.item.hoverName.string })
        val outcome = ContainerKeybindRules.wardrobe(
            title, pressedKeyName, next, previous, unequipKey, sets, equipped,
            disableUnequip.value(),
        ) { slots.getOrNull(it)?.item?.isEmpty ?: true }
        outcome.message?.let {
            blocked++
            PlayerAlerts.chat(it)
            diagnostics.event("alreadyEquipped key=$pressedKeyName")
        }
        if (!outcome.handled) return false
        val clicked = clickSlot(screen, outcome.slot)
        if (clicked) {
            clicks++
            diagnostics.event("click slot=${outcome.slot} key=$pressedKeyName")
        }
        return clicked
    }

    companion object {
        private val spec = ModuleSettingsSpec.of("Wardrobe Keybinds")

        @JvmField
        val INSTANCE = WardrobeKeybindsModule()
    }
}

/** Keys for Next/Previous page, Unequip and nine pets in the Pets menu, after Odin Pet Keybinds. */
class PetKeybindsModule private constructor() : Module(
    "Pet Keybinds",
    "Allows you to use keybinds to navigate and pick pets in the Pets menu.",
    Category.MISCELLANEOUS,
    false,
    *spec.settings.toTypedArray(),
) {
    private val nextPage = spec.text("nextPage")
    private val previousPage = spec.text("previousPage")
    private val unequip = spec.text("unequip")
    private val disableUnequip = spec.toggle("disableUnequip")
    private val closeIfEquipped = spec.toggle("closeIfEquipped")
    private val petKeys = (1..9).map { spec.text("pet$it") }
    private var clicks = 0L
    private var blocked = 0L

    /** Menu whose first click was already scheduled; a different menu starts a new sequence. */
    private var sequenceScreen: AbstractContainerScreen<*>? = null
    private val delayed = ArrayDeque<DelayedClick>()

    private class DelayedClick(val screen: AbstractContainerScreen<*>, val slot: Int, val dueMs: Long, val key: String)
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 100L, 300)

    init {
        group(*spec.groups.toTypedArray())
    }

    override fun onEnable() {
        clicks = 0L
        blocked = 0L
        diagnostics.enable("disableUnequip=${disableUnequip.value()} closeIfEquipped=${closeIfEquipped.value()}")
    }

    override fun onDisable() {
        delayed.clear()
        sequenceScreen = null
        diagnostics.event("DISABLE clicks=$clicks blocked=$blocked")
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        runDueClicks()
        diagnostics.advance()
        diagnostics.status { "enabled=true clicks=$clicks alreadyEquipped=$blocked suppressedEvents=$it" }
    }

    /** A key press in a container screen; true means the press was used and must not reach the screen. */
    fun onKey(screen: AbstractContainerScreen<*>, pressedKeyName: String): Boolean {
        if (!isEnabled()) return false
        if (!ContainerKeybindRules.isPetsTitle(screen.title.string)) return false
        val next = key(nextPage)
        val previous = key(previousPage)
        val unequipKey = key(unequip)
        val pets = petKeys.map(::key)
        if (pressedKeyName != next && pressedKeyName != previous && pressedKeyName != unequipKey && pressedKeyName !in pets) return false
        val equipped = ContainerKeybindRules.equippedPetSlot(screen.menu.slots.map { slot ->
            slot.index to SkyblockItems.loreLines(slot.item)
        })
        val outcome = ContainerKeybindRules.pets(
            screen.title.string, pressedKeyName, next, previous, unequipKey, pets,
            equipped, disableUnequip.value(), closeIfEquipped.value(),
        )
        if (!outcome.handled) return false
        outcome.message?.let {
            blocked++
            PlayerAlerts.chat(it)
            diagnostics.event("alreadyEquipped key=$pressedKeyName close=${outcome.close}")
            if (outcome.close) Minecraft.getInstance().gui.setScreen(null)
            return true
        }
        if (outcome.slot !in screen.menu.slots.indices) return false
        val now = System.currentTimeMillis()
        if (sequenceScreen !== screen) {
            sequenceScreen = screen
            delayed.clear()
            delayed.addLast(DelayedClick(screen, outcome.slot, now + FIRST_CLICK_DELAY_MS, pressedKeyName))
        } else if (delayed.isEmpty()) {
            return clickNow(screen, outcome.slot, pressedKeyName)
        } else {
            // keep order behind the delayed first click
            delayed.addLast(DelayedClick(screen, outcome.slot, delayed.last().dueMs, pressedKeyName))
        }
        diagnostics.event("click queued slot=${outcome.slot} key=$pressedKeyName")
        return true
    }

    private fun clickNow(screen: AbstractContainerScreen<*>, slot: Int, key: String): Boolean {
        val clicked = clickSlot(screen, slot)
        if (clicked) {
            clicks++
            diagnostics.event("click slot=$slot key=$key")
        }
        return clicked
    }

    private fun runDueClicks() {
        val now = System.currentTimeMillis()
        while (delayed.isNotEmpty() && delayed.first().dueMs <= now) {
            val click = delayed.removeFirst()
            if (Minecraft.getInstance().gui.screen() === click.screen) clickNow(click.screen, click.slot, click.key)
        }
    }

    companion object {
        private val spec = ModuleSettingsSpec.of("Pet Keybinds")

        /** The first click after the Pets menu opens waits this long; later presses click at once. */
        private const val FIRST_CLICK_DELAY_MS = 200L

        @JvmField
        val INSTANCE = PetKeybindsModule()
    }
}

/** One key per preset command (pets, storage, wardrobe ...), after Odin Command Keybinds. Works in the world view only. */
class CommandKeybindsModule private constructor() : Module(
    "Command Keybinds",
    "Binds keys to common SkyBlock commands such as /pets, /storage and /stats.",
    Category.MISCELLANEOUS,
    false,
    *spec.settings.toTypedArray(),
) {
    private val keys = ContainerKeybindRules.COMMAND_PRESETS.map { spec.text(it.id) }
    private var sent = 0L
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 100L, 300)

    // No group(): module-settings.json declares no groups for these keys, and an empty list would hide them all.

    override fun onEnable() {
        sent = 0L
        diagnostics.enable("presets=${keys.count { it.value().isNotBlank() }} bound")
    }

    override fun onDisable() {
        diagnostics.event("DISABLE sent=$sent")
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        diagnostics.status { "enabled=true sent=$sent suppressedEvents=$it" }
    }

    /** A key press with no screen open; true means a preset command was sent and the press is used. */
    fun onKey(pressedKeyName: String): Boolean {
        if (!isEnabled()) return false
        val command = ContainerKeybindRules.commandFor(pressedKeyName, keys.map(::key)) ?: return false
        PlayerAlerts.command(command)
        sent++
        diagnostics.event("COMMAND key=$pressedKeyName command=$command")
        return true
    }

    companion object {
        private val spec = ModuleSettingsSpec.of("Command Keybinds")

        @JvmField
        val INSTANCE = CommandKeybindsModule()
    }
}

/** Keys for Next/Previous page and each of the twelve slots in the Loadout menu, after Odin's Loadout Keybinds. */
class LoadoutKeybindsModule private constructor() : Module(
    "Loadout Keybinds",
    "Allows you to use keybinds to navigate the loadout.",
    Category.MISCELLANEOUS,
    false,
    *spec.settings.toTypedArray(),
) {
    private val nextPage = spec.text("nextPage")
    private val previousPage = spec.text("previousPage")
    private val loadoutKeys = (1..12).map { spec.text("loadout$it") }
    private var clicks = 0L
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 100L, 300)

    init {
        group(*spec.groups.toTypedArray())
    }

    override fun onEnable() {
        clicks = 0L
        diagnostics.enable("loadoutKeys=${loadoutKeys.count { it.value().isNotBlank() }} nextPage=${nextPage.value().isNotBlank()} previousPage=${previousPage.value().isNotBlank()}")
    }

    override fun onDisable() {
        diagnostics.event("DISABLE clicks=$clicks")
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        diagnostics.status { "enabled=true clicks=$clicks suppressedEvents=$it" }
    }

    /** A key press in a container screen; true means the press was used and must not reach the screen. */
    fun onKey(screen: AbstractContainerScreen<*>, pressedKeyName: String): Boolean {
        if (!isEnabled()) return false
        val title = screen.title.string
        if (!ContainerKeybindRules.isLoadoutTitle(title)) return false
        val outcome = ContainerKeybindRules.loadout(
            title, pressedKeyName, key(nextPage), key(previousPage), loadoutKeys.map(::key),
        )
        if (!outcome.handled) return false
        val clicked = clickSlot(screen, outcome.slot)
        if (clicked) {
            clicks++
            diagnostics.event("click slot=${outcome.slot} key=$pressedKeyName")
        }
        return clicked
    }

    companion object {
        private val spec = ModuleSettingsSpec.of("Loadout Keybinds")

        @JvmField
        val INSTANCE = LoadoutKeybindsModule()
    }
}

/** Repeat Fusion and Confirm Fusion keys for the Fusion Machine menus, after SkyHanni Fusion Keybinds. */
class FusionKeybindsModule private constructor() : Module(
    "Fusion Keybinds",
    "Keys to repeat the previous shard fusion and to confirm it in the Fusion Machine. The two keys must differ.",
    Category.HUNTING,
    false,
    *spec.settings.toTypedArray(),
) {
    private val repeatFusion = spec.text("repeatFusion")
    private val confirmFusion = spec.text("confirmFusion")
    private var lastRepeat = ""
    private var lastConfirm = ""
    private var clicks = 0L
    private val diagnostics = moduleDiagnostics(Category.HUNTING, 8, 100L, 300)

    override fun onEnable() {
        clicks = 0L
        lastRepeat = key(repeatFusion)
        lastConfirm = key(confirmFusion)
        diagnostics.enable("repeat=$lastRepeat confirm=$lastConfirm")
    }

    override fun onDisable() {
        diagnostics.event("DISABLE clicks=$clicks")
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        clearDuplicateKey()
        diagnostics.advance()
        diagnostics.status { "enabled=true clicks=$clicks repeat=$lastRepeat confirm=$lastConfirm suppressedEvents=$it" }
    }

    /** Like SkyHanni: a key set to the other key's value is cleared again, with a chat warning. */
    private fun clearDuplicateKey() {
        val repeat = key(repeatFusion)
        val confirm = key(confirmFusion)
        if (repeat.isNotEmpty() && repeat == confirm) {
            val changed = if (repeat != lastRepeat) repeatFusion else confirmFusion
            changed.setValue("")
            PlayerAlerts.chat(ContainerKeybindRules.DUPLICATE_FUSION_KEYS)
            diagnostics.event("DUPLICATE key=$repeat cleared=${if (changed === repeatFusion) "repeat" else "confirm"}")
        }
        lastRepeat = key(repeatFusion)
        lastConfirm = key(confirmFusion)
    }

    /** A key press in a container screen; true means the press was used and must not reach the screen. */
    fun onKey(screen: AbstractContainerScreen<*>, pressedKeyName: String): Boolean {
        if (!isEnabled()) return false
        val outcome = ContainerKeybindRules.fusion(
            screen.title.string, pressedKeyName, key(repeatFusion), key(confirmFusion),
        )
        if (!outcome.handled) return false
        val clicked = clickSlot(screen, outcome.slot, outcome.middle)
        if (clicked) {
            clicks++
            diagnostics.event("click slot=${outcome.slot} title=${screen.title.string} key=$pressedKeyName")
        }
        return clicked
    }

    companion object {
        private val spec = ModuleSettingsSpec.of("Fusion Keybinds")

        @JvmField
        val INSTANCE = FusionKeybindsModule()
    }
}
