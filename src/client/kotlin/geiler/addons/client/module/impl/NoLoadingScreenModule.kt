package geiler.addons.client.module.impl

import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import java.util.UUID

/**
 * Closes the terrain loading screen shown after joining a world or changing dimension, so the game is visible at once.
 * While connecting (no world yet) the previous screen stays drawn with a small "Connecting" line instead.
 * The chunks still load in the background and the player does not move until its chunk is loaded, as in vanilla.
 *
 * Hypixel's server pack: the server holds the join until the client reports the pack as loaded, so that is reported at
 * once, the real reports for that pack are dropped, and the reload that applies it runs without its overlay.
 */
class NoLoadingScreenModule private constructor() : Module(
    "No Loading Screen",
    "Skips the terrain loading screen, keeps the previous screen while connecting, and joins Hypixel while its server pack is still downloading.",
    Category.MISCELLANEOUS,
    false,
) {
    companion object {
        @JvmField
        val INSTANCE = NoLoadingScreenModule()

        /** The corner line shown over the previous screen while connecting: `Connecting · Logging in...`. */
        @JvmStatic
        fun connectingLine(status: String?): String =
            if (status.isNullOrBlank() || status.startsWith("Connecting", ignoreCase = true)) "Connecting..." else "Connecting \u00b7 $status"
    }

    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS)
    private var skipped = 0
    private val earlyAnswered = HashSet<UUID>()
    private var inServerPackReload = false
    private var packFromHypixel = false
    private var hiddenOverlay: Any? = null
    private var hiddenSince = 0L

    override fun onEnable() {
        skipped = 0
        diagnostics.enable("screens=LevelLoadingScreen,ConnectScreen,serverPack=Hypixel")
    }

    override fun onDisable() {
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        diagnostics.status { suppressed -> "skippedSinceEnable=$skipped suppressedEvents=$suppressed" }
    }

    /** True while the loading screen should be skipped. */
    fun shouldSkip(): Boolean = isEnabled()

    /** Called once per connecting screen that the mixin draws as the previous screen instead. */
    fun recordConnectHidden(parent: String) {
        diagnostics.event("HIDDEN ConnectScreen parent=$parent")
    }

    /** Called by the mixin each time it closes a loading screen. */
    fun recordSkip(reason: String) {
        skipped++
        diagnostics.event("SKIPPED LevelLoadingScreen reason=$reason")
    }

    /**
     * Called for every server pack push. True when the caller must report the pack as loaded now. Only for Hypixel and
     * only when server packs are already allowed, so the prompt and "disabled" behave as in vanilla.
     */
    fun answerPackEarly(id: UUID, address: String?, packsAllowed: Boolean): Boolean {
        earlyAnswered.remove(id)
        // Remembered for the reload overlay, including the reload after Hypixel removes the pack again.
        packFromHypixel = LegacyTexturesRules.isHypixelAddress(address)
        if (!isEnabled()) return false
        if (!packsAllowed || !packFromHypixel) {
            diagnostics.event("PACK result=vanilla,id=$id,hypixel=$packFromHypixel,packsAllowed=$packsAllowed")
            return false
        }
        earlyAnswered.add(id)
        diagnostics.event("PACK result=answeredEarly,id=$id")
        return true
    }

    /** True when the game's own report for [id] must not reach the server, which already got one. */
    fun dropsPackReport(id: UUID): Boolean = id in earlyAnswered

    fun serverPackReload(running: Boolean) {
        inServerPackReload = running
    }

    /** Called for every new resource loading overlay; hides the ones a Hypixel server pack started. */
    fun onLoadingOverlay(overlay: Any) {
        if (!inServerPackReload || !isEnabled() || !packFromHypixel) return
        hiddenOverlay = overlay
        hiddenSince = System.currentTimeMillis()
        diagnostics.event("RELOAD overlay=hidden")
    }

    fun isHidden(overlay: Any?): Boolean = overlay != null && overlay === hiddenOverlay

    fun onHiddenReloadDone(error: Throwable?) {
        hiddenOverlay = null
        diagnostics.event("RELOAD done,ms=${System.currentTimeMillis() - hiddenSince},error=${error?.javaClass?.simpleName ?: "none"}")
    }
}
