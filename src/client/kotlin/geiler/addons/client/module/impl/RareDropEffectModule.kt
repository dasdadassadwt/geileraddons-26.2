package geiler.addons.client.module.impl

import geiler.addons.client.dungeon.f7.RareDropRatRules
import geiler.addons.client.itemlist.ItemListRepository
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

/**
 * A small pickup animation for listed rare drops: when a rare drop chat line names one, its icon spins while it grows
 * above the crosshair, with the item name under it, then fades. The icon comes from the item list once it is loaded.
 */
class RareDropEffectModule private constructor() : Module(
    "Rare Drop Effect",
    "Spins the icon and name of a listed rare drop (Judgement Core, Necron's Handle, Wither scrolls, ...) on screen.",
    Category.VISUAL,
    false,
    *spec.settings.toTypedArray(),
) {
    private val drops = spec.text("drops")
    private val size = spec.slider("size")
    private val growMs = spec.slider("growMs")
    private val holdMs = spec.slider("holdMs")
    private val fadeMs = spec.slider("fadeMs")
    private val spinMs = spec.slider("spinMs")

    private var name: String? = null
    private var stack: ItemStack = ItemStack.EMPTY
    private var startedAtMs = -1L
    private var shown = 0
    private val iconCache = HashMap<String, ItemStack>()
    private val diagnostics = moduleDiagnostics(Category.VISUAL, 8, 100L, 200)

    override fun onEnable() {
        startedAtMs = -1L
        diagnostics.enable("drops=${RareDropEffectRules.parseList(drops.value()).size} size=${size.value()} grow=${growMs.intValue()} hold=${holdMs.intValue()} fade=${fadeMs.intValue()} spin=${spinMs.intValue()}")
    }

    override fun onDisable() {
        startedAtMs = -1L
        iconCache.clear()
        diagnostics.event("DISABLE shown=$shown")
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        diagnostics.status { "shown=$shown active=${startedAtMs >= 0} itemList=${ItemListRepository.compiled != null} suppressedEvents=$it" }
    }

    private var cachedDropsRaw: String? = null
    private var cachedDropsList: List<String> = emptyList()

    fun onChatMessage(plain: String) {
        if (!isEnabled()) return
        val raw = drops.value()
        if (raw != cachedDropsRaw) {
            cachedDropsRaw = raw
            cachedDropsList = RareDropEffectRules.parseList(raw)
        }
        val item = RareDropEffectRules.match(plain, cachedDropsList) ?: return
        show(item)
    }

    /** Starts the animation for [item] (also used to test it). */
    fun show(item: String) {
        if (!isEnabled()) return
        name = item
        stack = icon(item)
        startedAtMs = System.currentTimeMillis()
        shown++
        diagnostics.event("SHOW item=${item.take(48)} icon=${if (stack.`is`(Items.NETHER_STAR)) "fallback" else "item-list"} shown=$shown")
    }

    private fun icon(item: String): ItemStack {
        iconCache[item]?.let { return it }
        val compiled = ItemListRepository.compiled ?: return FALLBACK
        val wanted = item.removePrefix("Shiny ").trim()
        val entry = compiled.entries.firstOrNull { it.plainName.equals(wanted, ignoreCase = true) }
        val found = entry?.let { compiled.stacks.get(it) }?.takeIf { !it.isEmpty } ?: return FALLBACK
        iconCache[item] = found
        return found
    }

    fun renderHud(graphics: GuiGraphicsExtractor) {
        val label = name
        if (!isEnabled() || startedAtMs < 0 || label == null) return
        val ms = System.currentTimeMillis() - startedAtMs
        val grow = growMs.value().toLong()
        val hold = holdMs.value().toLong()
        val fade = fadeMs.value().toLong()
        if (RareDropRatRules.done(ms, grow, hold, fade)) {
            startedAtMs = -1L
            return
        }
        val scale = RareDropRatRules.scale(ms, grow, hold, fade)
        if (scale <= 0.0) return
        val alpha = (RareDropRatRules.alpha(ms, grow, hold, fade) * 255).toInt().coerceIn(0, 255)
        val itemScale = (size.value() * scale).toFloat()
        val spin = RareDropEffectRules.spin(ms, spinMs.value().toLong()).toFloat()
        val cx = graphics.guiWidth() / 2f
        val cy = graphics.guiHeight() * 0.32f
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(cx, cy)
        // A flat icon turns by squeezing its width through zero; a tiny floor keeps it from vanishing edge-on.
        pose.scale(itemScale * (if (kotlin.math.abs(spin) < 0.05f) 0.05f else spin), itemScale)
        graphics.item(stack, -8, -8)
        pose.popMatrix()
        val font = Minecraft.getInstance().font
        val textY = (cy + 8f * itemScale + 4f).toInt()
        graphics.centeredText(font, label, cx.toInt(), textY, (alpha shl 24) or 0xFFAA00)
    }

    companion object {
        private val spec = ModuleSettingsSpec.of("Rare Drop Effect")
        // Lazy: an ItemStack cannot be built before the item registry has its default components.
        private val FALLBACK by lazy { ItemStack(Items.NETHER_STAR) }

        @JvmField
        val INSTANCE = RareDropEffectModule()
    }
}
