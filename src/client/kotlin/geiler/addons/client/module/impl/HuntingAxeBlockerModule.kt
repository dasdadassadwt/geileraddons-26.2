package geiler.addons.client.module.impl

import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import java.util.Locale

/**
 * Hunting Axe Blocker: while armed, right clicks with a Huntaxe in hand are cancelled at `Minecraft.startUseItem`, before
 * any use packet is built, so the server never sees them. Right clicking a Huntaxe in an inventory arms or disarms it
 * (that click is swallowed too). It starts disarmed each session.
 */
class HuntingAxeBlockerModule private constructor() : Module(
    "Hunting Axe Blocker",
    "Blocks right clicks with a Huntaxe. Right click the Huntaxe in your inventory to switch blocking on or off.",
    Category.HUNTING,
    false,
) {
    private val diagnostics = moduleDiagnostics(Category.HUNTING, 4, 200L, 300)
    private var armed = false
    private var blocked = 0L

    override fun onEnable() {
        blocked = 0L
        diagnostics.enable("armed=$armed")
    }

    override fun onDisable() {
        diagnostics.event("DISABLE armed=$armed blocked=$blocked")
        diagnostics.disable()
    }

    /** `Minecraft.startUseItem` HEAD: true cancels the use, so nothing reaches the server. */
    fun blocksUse(): Boolean {
        if (!isEnabled() || !armed) return false
        if (geiler.addons.client.macros.tiki.TikiMacro.isClickingSkull()) return false
        val held = Minecraft.getInstance().player?.mainHandItem ?: return false
        if (!isHuntaxe(held)) return false
        blocked++
        diagnostics.statusOnChangeBy(20L, { (blocked / 20).toString() }) { "armed=true blocked=$blocked" }
        return true
    }

    /** `AbstractContainerScreen.slotClicked` HEAD: a right click on a Huntaxe flips blocking; true swallows the click. */
    fun onSlotClicked(stack: ItemStack?, button: Int): Boolean {
        if (!isEnabled() || button != 1 || stack == null || !isHuntaxe(stack)) return false
        armed = !armed
        diagnostics.event("ARMED ${if (armed) "on" else "off"} blocked=$blocked")
        Minecraft.getInstance().gui.hud.getChat().addClientSystemMessage(Component.literal(
            if (armed) "§6Huntaxe right clicks: §cBLOCKED" else "§6Huntaxe right clicks: §aALLOWED",
        ))
        return true
    }

    private fun isHuntaxe(stack: ItemStack): Boolean =
        !stack.isEmpty && HuntingAxeBlockerRules.isHuntaxe(ChatFormatting.stripFormatting(stack.hoverName.string))

    companion object {
        @JvmField
        val INSTANCE = HuntingAxeBlockerModule()
    }
}

/** Hunting Axe Blocker's item rule without Minecraft types. */
object HuntingAxeBlockerRules {
    /** Any item whose name contains "Huntaxe", case ignored. */
    @JvmStatic
    fun isHuntaxe(name: String?): Boolean = name != null && name.lowercase(Locale.ROOT).contains("huntaxe")
}
