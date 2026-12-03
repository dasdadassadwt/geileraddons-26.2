package geiler.addons.client.utility

/** A local chat line from the mod: the `[GeilerAddons]` prefix lives here and nowhere else. */
object ChatNotice {
    const val PREFIX = "[GeilerAddons] "
    const val GOLD_PREFIX = "§6$PREFIX"
    const val PURPLE_PREFIX = "§d${PREFIX}§r"

    /** [text] behind the plain prefix. */
    @JvmStatic
    fun prefixed(text: String): String = PREFIX + text

    /** [text] behind the gold prefix; [text] carries its own colours after it. */
    @JvmStatic
    fun goldPrefixed(text: String): String = GOLD_PREFIX + text

    /** [text] behind the purple prefix used by the F7 helpers. */
    @JvmStatic
    fun purplePrefixed(text: String): String = PURPLE_PREFIX + text

    /** Adds a plain-prefix line to the local chat (client thread, no HUD yet means no line). */
    @JvmStatic
    fun send(text: String) = PlayerAlerts.chat(prefixed(text))

    /** Adds a gold-prefix line to the local chat. */
    @JvmStatic
    fun sendGold(text: String) = PlayerAlerts.chat(goldPrefixed(text))
}
