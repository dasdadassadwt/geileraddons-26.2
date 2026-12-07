package geiler.addons.client.module.impl

import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.Setting
import geiler.addons.client.pets.PetExpTooltipRules
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack

/** Pet progress to level 100 (or 200) in the pet's tooltip; see [PetExpTooltipRules]. */
class PetExpTooltipModule private constructor(
    private val enabled: BooleanSetting,
    private val showAlways: BooleanSetting,
    private val dragonEgg: BooleanSetting,
) : Module(
    "Pet Experience Tooltip",
    "Shows a pet's progress to level 100 in its tooltip.",
    Category.MISCELLANEOUS,
    false,
    enabled, showAlways, dragonEgg,
) {
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 100L, 300)
    private var added = 0
    private var lastPet = ""

    override fun settingTooltip(setting: Setting): String? = when (setting) {
        enabled -> "Show the progress to level 100 (ignoring rarity) when hovering over a pet while pressing shift key."
        showAlways -> "Show this info always, even if not pressing shift key."
        dragonEgg -> "For a Dragon pets that start as an egg, show progress to level 100 instead of 200."
        else -> null
    }

    override fun onEnable() {
        added = 0
        diagnostics.enable("enabled=${enabled.value()} showAlways=${showAlways.value()} dragonEgg=${dragonEgg.value()}")
    }

    override fun onDisable() = diagnostics.disable()

    fun onTooltip(stack: ItemStack, lines: MutableList<Component>) {
        if (!isEnabled() || !enabled.value() || !SkyblockItems.inSkyblock()) return
        if (!showAlways.value() && !Minecraft.getInstance().hasShiftDown()) return
        val tag = SkyblockItems.readTag(stack) ?: return
        val pet = PetExpTooltipRules.readPetInfo(tag.getStringOr("petInfo", "")) ?: return
        val index = PetExpTooltipRules.insertIndex(lines.map { ChatText.plain(it.string) }) ?: return
        val add = PetExpTooltipRules.lines(pet, stack.hoverName.string, dragonEgg.value())
        if (add.isEmpty()) return
        lines.addAll(index.coerceAtMost(lines.size), add.map { Component.literal(it) })
        added++
        val key = "${pet.type}:${pet.exp}"
        if (key != lastPet) {
            lastPet = key
            diagnostics.advance()
            diagnostics.event("TOOLTIP type=${pet.type} tier=${pet.tier} exp=${pet.exp} index=$index of=${lines.size} added=$added")
        }
    }

    companion object {
        @JvmField
        val INSTANCE = PetExpTooltipModule(
            BooleanSetting("Enabled", true),
            BooleanSetting("Show Always", true),
            BooleanSetting("Dragon Egg", true),
        )
    }
}
