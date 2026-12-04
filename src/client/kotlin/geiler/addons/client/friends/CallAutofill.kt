package geiler.addons.client.friends

import com.google.gson.JsonObject
import com.mojang.brigadier.suggestion.Suggestions
import geiler.addons.client.module.Category
import geiler.addons.client.module.impl.GeneralModule
import geiler.addons.client.module.impl.ModuleDiagnostics
import geiler.addons.client.profileviewer.PvConstants
import geiler.addons.client.utility.SkyblockItems

/**
 * General setting "Call Autofill": Tab suggestions for `/call` on SkyBlock, from every Abiphone contact in the
 * NotEnoughUpdates repository (`constants/abiphone.json`), not only the ones the player owns.
 */
object CallAutofill {
    private val diagnostics = ModuleDiagnostics(Category.MISCELLANEOUS, { "Call Autofill" }, 8, 200L, 64)
    private var source: JsonObject? = null
    private var names: List<String> = emptyList()
    private var diagnosticsOn = false
    private var merges = 0

    @JvmStatic
    fun isEnabled(): Boolean = GeneralModule.INSTANCE.callAutofill().value()

    fun tick() {
        val on = isEnabled()
        if (on != diagnosticsOn) {
            diagnosticsOn = on
            if (on) diagnostics.enable("on") else diagnostics.disable()
        }
        if (!on) return
        diagnostics.advance()
        if (SkyblockItems.inSkyblock()) load()
        diagnostics.statusOnChange { "contacts=${names.size} constants=${PvConstants.status} merges=$merges" }
    }

    @JvmStatic
    fun merge(beforeCursor: String, server: Suggestions): Suggestions {
        if (!isEnabled() || !SkyblockItems.inSkyblock()) return server
        val partial = CallNameRules.partial(beforeCursor) ?: return server
        load()
        val merged = FriendsAutofill.withNames(beforeCursor, partial, names, server)
        if (merged !== server) merges++
        return merged
    }

    /** The first call starts the download; until it lands there are no names. */
    private fun load() {
        val constants = PvConstants.get("abiphone") ?: return
        if (constants === source) return
        source = constants
        names = CallNameRules.parse(constants)
        diagnostics.event("CONTACTS count=${names.size}")
    }
}
