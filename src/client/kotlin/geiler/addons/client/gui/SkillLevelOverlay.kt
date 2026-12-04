package geiler.addons.client.gui

import geiler.addons.client.module.Category
import geiler.addons.client.module.impl.GeneralModule
import geiler.addons.client.module.impl.ModuleDiagnostics
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.item.ItemStack

/** General setting "Skill Level Number": the level of each skill, small in the top left of its Your Skills slot. */
object SkillLevelOverlay {
    private const val SCALE = 0.65f
    private val diagnostics = ModuleDiagnostics(Category.MISCELLANEOUS, { "Skill Level Number" }, 8, 200L, 64)
    private var diagnosticsOn = false
    private var menuOpen = false
    private var drawn = 0
    private var unread = 0

    fun tick() {
        val on = GeneralModule.INSTANCE.skillLevelNumber().value()
        if (on != diagnosticsOn) {
            diagnosticsOn = on
            if (on) diagnostics.enable("on") else diagnostics.disable()
        }
        menuOpen = on && Minecraft.getInstance().gui.screen()?.let { SkillLevelRules.isSkillsMenu(it.title.string) } == true
        if (!on) return
        diagnostics.advance()
        diagnostics.statusOnChange { "menuOpen=$menuOpen numbersDrawn=${drawn > 0} itemsWithoutLevel=${unread > 0}" }
        if (!menuOpen) {
            drawn = 0
            unread = 0
        }
    }

    fun draw(graphics: GuiGraphicsExtractor, stack: ItemStack, x: Int, y: Int) {
        if (!menuOpen || stack.isEmpty) return
        val level = SkillLevelRules.level(stack.hoverName.string)
        if (level <= 0) {
            unread++
            return
        }
        drawn++
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(x.toFloat(), y.toFloat())
        pose.scale(SCALE, SCALE)
        graphics.text(Minecraft.getInstance().font, level.toString(), 1, 1, 0xFF55FFFF.toInt(), true)
        pose.popMatrix()
    }
}
