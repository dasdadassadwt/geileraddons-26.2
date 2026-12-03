package geiler.addons.client.hud

import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.TextColor

/**
 * Routes short module alerts through Minecraft's fixed-position title line. The last submitting source owns the
 * line, so [clearSource] only erases a title its own source put there and never another module's alert.
 */
object TitleAlertStack {
    /** Source of the title currently on the line; null when none, or when an untracked caller replaced it. */
    @JvmStatic
    var owner: String? = null
        private set

    /** Records who now owns the title line. Split from the HUD calls so ownership is checkable headless. */
    @JvmStatic
    fun claim(source: String?) {
        owner = source
    }

    /** Each new alert replaces the current title, matching vanilla title behavior. */
    fun submit(source: String?, text: String?, durationTicks: Int, colorArgb: Int) =
        submitLine(source, text, durationTicks, colorArgb, subtitle = false)

    /** The text, tinted unless the color is the opaque default white. */
    private fun styled(text: String, colorArgb: Int): MutableComponent {
        val component = Component.literal(text)
        if ((colorArgb ushr 24) == 0 && (colorArgb and 0x00FFFFFF) == 0x00FFFFFF) return component
        return component.withStyle { style -> style.withColor(TextColor.fromRgb(colorArgb and 0x00FFFFFF)) }
    }

    /** Countdown overlays intentionally use the subtitle line beneath Minecraft's title. */
    fun submitSubtitle(source: String?, text: String?, durationTicks: Int, colorArgb: Int) =
        submitLine(source, text, durationTicks, colorArgb, subtitle = true)

    private fun submitLine(source: String?, text: String?, durationTicks: Int, colorArgb: Int, subtitle: Boolean) {
        if (text.isNullOrBlank()) return
        val hud = Minecraft.getInstance().gui.hud
        claim(source)
        hud.setTimes(0, durationTicks.coerceIn(1, 1200), 0)
        if (subtitle) hud.setSubtitle(styled(text, colorArgb)) else hud.setTitle(styled(text, colorArgb))
    }

    /**
     * A title with a live countdown subtitle. Vanilla only draws a subtitle under a live title, so both are set
     * together; callers re-submit every tick, which restarts the stay and wins back the line from other alerts.
     */
    fun submitCountdown(source: String?, title: String?, subtitle: String?, stayTicks: Int, colorArgb: Int) {
        if (title.isNullOrBlank()) return
        val hud = Minecraft.getInstance().gui.hud
        claim(source)
        hud.setTimes(0, stayTicks.coerceIn(1, 1200), 0)
        hud.setTitle(Component.literal(title).withStyle { it.withColor(TextColor.fromRgb(colorArgb and 0x00FFFFFF)) })
        hud.setSubtitle(Component.literal(subtitle.orEmpty()).withStyle { it.withColor(TextColor.fromRgb(colorArgb and 0x00FFFFFF)) })
    }

    /**
     * The one way a module shows a vanilla title: sets the timing every time (so a title never inherits another
     * caller's duration), then the title and optional subtitle. Ignored before the HUD exists.
     */
    @JvmStatic
    @JvmOverloads
    fun show(title: Component, subtitle: Component? = null, stayTicks: Int, fadeInTicks: Int = 0, fadeOutTicks: Int = 0) {
        val gui = Minecraft.getInstance().gui ?: return
        claim(null)
        gui.hud.setTimes(fadeInTicks, stayTicks.coerceIn(1, 1200), fadeOutTicks)
        gui.hud.setTitle(title)
        if (subtitle != null) gui.hud.setSubtitle(subtitle)
    }

    /** Clears the title only while [source] still owns the line. Returns true when it cleared. */
    @JvmStatic
    fun clearSource(source: String?): Boolean {
        if (source == null || source != owner) return false
        clear()
        return true
    }

    /** Clears the title line whoever owns it. */
    @JvmStatic
    fun clear() {
        owner = null
        Minecraft.getInstance()?.gui?.hud?.clearTitles()
    }
}
