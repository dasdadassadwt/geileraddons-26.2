package geiler.addons.client.gui

/** Tells a Hypixel input sign (amount, price, search) from a sign the player is writing. Pure. */
object SignPrompt {
    /** [lines] are the four sign lines; the first is the typed value, so only the others are the server's hint. */
    @JvmStatic
    fun isInput(lines: List<String>): Boolean {
        val hint = lines.drop(1)
        return hint.any { it.isNotBlank() && it.trim().all { c -> c == '^' } } || FancySignOverlay.kind(hint) != null
    }
}
