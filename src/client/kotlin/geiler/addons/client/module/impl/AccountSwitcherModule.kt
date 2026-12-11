package geiler.addons.client.module.impl

import geiler.addons.client.account.LauncherAccounts
import geiler.addons.client.account.SessionSwitcher
import geiler.addons.client.gui.AccountDropdown
import geiler.addons.client.gui.AccountDropdownState
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.TitleScreen
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen
import java.io.IOException
import java.nio.file.Path

/**
 * A dropdown on the title and multiplayer screens that signs the game in as another account of the launcher it was
 * started from. Nothing about the accounts is stored, logged or put in diagnostics.
 */
class AccountSwitcherModule private constructor() : Module(
    "Account Switcher",
    "Switch between your launcher's accounts from the title or multiplayer screen. Reads its accounts file, never writes it.",
    Category.MISCELLANEOUS,
    false,
) {
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 100L, 200)
    private val attachments = AccountDropdownState.AttachmentTracker<Screen, AccountDropdown>()

    /** What the list shows: the file read (null when none was found), its accounts and why there are none. */
    class Loaded(val file: Path?, val accounts: List<LauncherAccounts.Account>, val problem: String?)

    override fun onEnable() = diagnostics.enable("")

    override fun onDisable() = diagnostics.disable()

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        diagnostics.status { "enabled=true suppressedEvents=$it" }
    }

    fun load(): Loaded {
        val file = LauncherAccounts.find(FabricLoader.getInstance().gameDir, System.getenv("INST_DIR"))
        if (file == null) {
            diagnostics.event("OPEN found=false")
            return Loaded(null, emptyList(), "No launcher with an accounts.json was found above this game folder.")
        }
        return try {
            val accounts = LauncherAccounts.read(file)
            val now = System.currentTimeMillis() / 1000
            diagnostics.event("OPEN found=true accounts=${accounts.size} expired=${accounts.count { it.expired(now) }}")
            Loaded(file, accounts, if (accounts.isEmpty()) "No Microsoft accounts in this file." else null)
        } catch (failure: IOException) {
            diagnostics.event("OPEN found=true readFailed=${failure.javaClass.simpleName}")
            Loaded(file, emptyList(), "The accounts file could not be read.")
        }
    }

    /** Null once switched, else the problem to show. */
    fun switchTo(account: LauncherAccounts.Account): String? = try {
        SessionSwitcher.switchTo(account)
        diagnostics.event("SWITCH ok")
        null
    } catch (failure: RuntimeException) {
        diagnostics.event("SWITCH failed=${failure.javaClass.simpleName}")
        "Switching failed (${failure.javaClass.simpleName}). Restart the game if anything behaves oddly."
    }

    /** Shows the signed-in account again on [screen]'s dropdown after something else switched it. */
    fun refreshSelected(screen: Screen) = attachments.current(screen)?.showSelected()

    fun registerScreenEvents() {
        // Screens that keep widgets across repositionElements() (JoinMultiplayerScreen) lose per-screen Fabric events
        // in beforeInit; detaching first prevents stale header buttons from stacking and eating clicks.
        ScreenEvents.BEFORE_INIT.register { _, screen, _, _ ->
            attachments.beforeInit(screen) { it.detach() }
        }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            val shouldAttach = isEnabled() && (screen is TitleScreen || screen is JoinMultiplayerScreen) && !SessionSwitcher.inWorld()
            val outcome = attachments.afterInit(screen, shouldAttach, { it.detach() }) {
                AccountDropdown(screen).also { it.attach() }
            }
            if (outcome.attached) {
                diagnostics.event("ATTACH screen=${screen.javaClass.simpleName} replaced=${outcome.replaced}")
            }
        }
    }

    companion object {
        @JvmField
        val INSTANCE = AccountSwitcherModule()
    }
}
