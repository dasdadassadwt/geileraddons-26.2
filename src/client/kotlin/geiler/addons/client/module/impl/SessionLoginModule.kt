package geiler.addons.client.module.impl

import geiler.addons.client.module.Category
import geiler.addons.client.module.Module

/**
 * Switch for the title screen's Session button ([geiler.addons.client.account.SessionButton]). Tokens are never
 * stored, logged or put in diagnostics.
 */
class SessionLoginModule private constructor() : Module(
    "Session Login",
    "Adds a Session button to the title screen to sign in with a session token. Never share your token: it gives access to your account.",
    Category.MISCELLANEOUS,
    false,
) {
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 100L, 200)

    override fun onEnable() = diagnostics.enable("")

    override fun onDisable() = diagnostics.disable()

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        diagnostics.status { "enabled=true suppressedEvents=$it" }
    }

    fun buttonAdded() = diagnostics.event("BUTTON_ADDED")

    companion object {
        @JvmField
        val INSTANCE = SessionLoginModule()
    }
}
