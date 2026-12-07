package geiler.addons.client.gui

import geiler.addons.client.account.LauncherAccounts
import geiler.addons.client.module.impl.AccountSwitcherModule
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.fabricmc.fabric.api.client.screen.v1.Screens
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.PlayerFaceExtractor
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import net.minecraft.world.item.component.ResolvableProfile
import java.util.UUID

/**
 * The signed-in account (face and name) in the corner of [screen]; a click lists the launcher's other accounts under it.
 * The accounts, and with them their tokens, are only held while the list is open.
 */
class AccountDropdown(private val screen: Screen) {
    private var accounts = emptyList<LauncherAccounts.Account>()
    private var rows = emptyList<Row>()
    private var open = false
    private var first = 0
    private val selected = Row(MARGIN, MARGIN, "", null) { if (open) close() else open() }

    fun attach() {
        showSelected()
        Screens.getWidgets(screen).add(selected)
        // Route both the header button and open rows ahead of the screen so earlier widgets (like ServerSelectionList)
        // cannot steal clicks from the dropdown.
        ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
            val rowIndex = if (open) {
                rows.indexOfFirst { it.isMouseOver(event.x(), event.y()) || it.contains(event.x(), event.y()) }
            } else {
                -1
            }
            val decision = AccountDropdownState.routeClick(
                open = open,
                overSelected = selected.isMouseOver(event.x(), event.y()),
                rowIndex = rowIndex,
                primaryButton = event.button() == 0,
            )
            when (decision.action) {
                AccountDropdownState.ClickAction.TOGGLE_SELECTED -> selected.mouseClicked(event, false)
                AccountDropdownState.ClickAction.CLICK_ROW -> rows[decision.rowIndex].mouseClicked(event, false)
                AccountDropdownState.ClickAction.CLOSE -> close()
                AccountDropdownState.ClickAction.CONSUME, AccountDropdownState.ClickAction.PASS_THROUGH -> Unit
            }
            decision.allowScreenClick
        }
        ScreenMouseEvents.allowMouseScroll(screen).register { _, _, _, _, vertical ->
            if (open) scroll(if (vertical > 0) -1 else 1)
            !open
        }
        // Again after the rest of the screen: the title screen draws its logo over its widgets.
        ScreenEvents.afterForeground(screen).register { _, graphics, mouseX, mouseY, partialTick ->
            if (!open) return@register
            graphics.nextStratum()
            rows.forEach { it.extractContents(graphics, mouseX, mouseY, partialTick) }
        }
        ScreenEvents.remove(screen).register { close() }
    }

    /** Removes every widget this dropdown added and drops any held account list; safe on re-init or resize. */
    fun detach() {
        close()
        val widgets = Screens.getWidgets(screen)
        if (screen.focused === selected) screen.focused = null
        widgets.remove(selected)
    }

    private fun showSelected() {
        val user = Minecraft.getInstance().user
        selected.show(user.name, user.profileId)
    }

    private fun open() {
        val loaded = AccountSwitcherModule.INSTANCE.load()
        val current = Minecraft.getInstance().user.profileId
        accounts = loaded.accounts.filter { it.id != current }
        open = true
        first = 0
        if (accounts.isEmpty()) showMessage(loaded.problem ?: "No other accounts.") else showAccounts()
    }

    private fun close() {
        open = false
        accounts = emptyList()
        replaceRows(emptyList())
    }

    private fun showAccounts() {
        val now = System.currentTimeMillis() / 1000
        replaceRows(accounts.drop(first).take(visibleRows()).mapIndexed { index, account ->
            val expired = account.expired(now)
            Row(selected.x, rowY(index), if (expired) "${account.name} (expired)" else account.name, account.id) { switchTo(account) }.apply {
                active = !expired
                if (expired) setTooltip(Tooltip.create(Component.literal("Open the launcher to refresh this account.")))
            }
        })
    }

    private fun showMessage(text: String) = replaceRows(
        listOf(
            Row(selected.x, rowY(0), text, null) { }.apply {
                active = false
                setTooltip(Tooltip.create(Component.literal(text)))
            },
        ),
    )

    private fun switchTo(account: LauncherAccounts.Account) {
        val problem = AccountSwitcherModule.INSTANCE.switchTo(account)
        showSelected()
        if (problem == null) close() else showMessage(problem)
    }

    private fun scroll(by: Int) {
        val next = (first + by).coerceIn(0, maxOf(0, accounts.size - visibleRows()))
        if (next == first) return
        first = next
        showAccounts()
    }

    private fun replaceRows(next: List<Row>) {
        val widgets = Screens.getWidgets(screen)
        if (rows.any { it === screen.focused }) screen.focused = null
        widgets.removeAll(rows.toSet())
        widgets.addAll(next)
        rows = next
    }

    /** From where the account button is now: other mods move title screen widgets after they are added. */
    private fun rowY(index: Int): Int = selected.y + (index + 1) * HEIGHT

    private fun visibleRows(): Int = maxOf(1, (screen.height - MARGIN - selected.y) / HEIGHT - 1)

    /** A face and a name; [selected] also shows the arrow of the list. */
    private inner class Row(x: Int, y: Int, label: String, private var id: UUID?, onClick: () -> Unit) : Button(
        x, y, WIDTH, HEIGHT, Component.literal(label), Button.OnPress { onClick() }, Button.CreateNarration { it.get() },
    ) {
        private var profile = id?.let { ResolvableProfile.createUnresolved(it) }

        fun show(name: String, id: UUID) {
            message = Component.literal(name)
            if (id == this.id) return
            this.id = id
            profile = ResolvableProfile.createUnresolved(id)
        }

        /** Also true for an inactive row, which must not let the click through or close the list. */
        fun contains(px: Double, py: Double): Boolean = px >= x && px < right && py >= y && py < bottom

        public override fun extractContents(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
            extractDefaultSprite(graphics)
            val font = Minecraft.getInstance().font
            var textX = x + PAD
            profile?.let {
                PlayerFaceExtractor.extractRenderState(graphics, it, textX, y + (HEIGHT - FACE) / 2, FACE)
                textX += FACE + PAD
            }
            val arrow = if (this !== selected) "" else if (open) "▲" else "▼"
            val end = right - PAD - font.width(arrow)
            val color = GuiTheme.withOpacity(if (active) GuiTheme.TEXT_PRIMARY else GuiTheme.TEXT_MUTED, alpha)
            val textY = y + (HEIGHT - 8) / 2
            graphics.text(font, GuiTheme.fit(font, message.string, end - textX - 2), textX, textY, color)
            graphics.text(font, arrow, end, textY, color)
        }
    }

    private companion object {
        const val MARGIN = 4
        const val WIDTH = 130
        const val HEIGHT = 20
        const val FACE = 12
        const val PAD = 4
    }
}
