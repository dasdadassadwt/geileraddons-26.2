package geiler.addons.client.gui

import geiler.addons.client.module.Category
import geiler.addons.client.module.impl.GeneralModule
import geiler.addons.client.module.impl.ModuleDiagnostics
import geiler.addons.client.presentation.WeakIdentityCache
import geiler.addons.client.pricing.PetCandy
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.CustomData

/** General setting "Pet Candy Number": the Pet Candy a pet used, small in the top left of its slot. */
object PetCandyOverlay {
    private const val SCALE = 0.65f
    private val diagnostics = ModuleDiagnostics(Category.MISCELLANEOUS, { "Pet Candy Number" }, 8, 200L, 64)
    private val cache = WeakIdentityCache<CustomData, Int>(1024)
    private var diagnosticsOn = false
    private var pets = 0
    private var withCandy = 0

    fun tick() {
        val on = GeneralModule.INSTANCE.petCandyNumber().value()
        if (on != diagnosticsOn) {
            diagnosticsOn = on
            if (on) diagnostics.enable("on") else diagnostics.disable()
        }
        if (!on) return
        diagnostics.advance()
        diagnostics.statusOnChange { "petsRead=$pets withCandy=$withCandy" }
    }

    fun draw(graphics: GuiGraphicsExtractor, stack: ItemStack, x: Int, y: Int) {
        if (stack.isEmpty || !GeneralModule.INSTANCE.petCandyNumber().value()) return
        val data = stack.get(DataComponents.CUSTOM_DATA) ?: return
        // Runs per visible slot per frame: the petInfo JSON is parsed once per data instance.
        val used = cache[data] ?: read(data).also { cache[data] = it }
        if (used <= 0) return
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(x.toFloat(), y.toFloat())
        pose.scale(SCALE, SCALE)
        graphics.text(Minecraft.getInstance().font, used.toString(), 1, 1, 0xFFFFAA00.toInt(), true)
        pose.popMatrix()
    }

    private fun read(data: CustomData): Int {
        val tag = SkyblockItems.readTag(data) ?: return 0
        if (SkyblockItems.skyBlockId(tag) != "PET") return 0
        pets++
        val used = PetCandy.used(tag.getStringOr("petInfo", ""))
        if (used > 0) withCandy++
        return used
    }
}
