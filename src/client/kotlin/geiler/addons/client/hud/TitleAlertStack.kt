package geiler.addons.client.hud

import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.TextColor

/** Routes short module alerts through Minecraft's fixed-position title line. */
object TitleAlertStack {
    /** Each new alert replaces the current title, matching vanilla title behavior. */
    @Suppress("UNUSED_PARAMETER")
    fun submit(source: String?, text: String?, durationTicks: Int, colorArgb: Int) {
        if (text.isNullOrBlank()) return
        val client = Minecraft.getInstance()

        val duration = durationTicks.coerceIn(1, 1200)
        var title: MutableComponent = Component.literal(text)
        if ((colorArgb ushr 24) != 0 || (colorArgb and 0x00FFFFFF) != 0x00FFFFFF) {
            title = title.withStyle { style -> style.withColor(TextColor.fromRgb(colorArgb and 0x00FFFFFF)) }
        }
        client.gui.hud.setTimes(0, duration, 0)
        client.gui.hud.setTitle(title)
    }

    /** Countdown overlays intentionally use the subtitle line beneath Minecraft's title. */
    @Suppress("UNUSED_PARAMETER")
    fun submitSubtitle(source: String?, text: String?, durationTicks: Int, colorArgb: Int) {
        if (text.isNullOrBlank()) return
        val client = Minecraft.getInstance()

        val duration = durationTicks.coerceIn(1, 1200)
        var subtitle: MutableComponent = Component.literal(text)
        if ((colorArgb ushr 24) != 0 || (colorArgb and 0x00FFFFFF) != 0x00FFFFFF) {
            subtitle = subtitle.withStyle { style -> style.withColor(TextColor.fromRgb(colorArgb and 0x00FFFFFF)) }
        }
        client.gui.hud.setTimes(0, duration, 0)
        client.gui.hud.setSubtitle(subtitle)
    }

    /**
     * A title with a live countdown subtitle. Vanilla only draws a subtitle under a live title, so both are set
     * together; callers re-submit every tick, which restarts the stay and wins back the line from other alerts.
     */
    fun submitCountdown(source: String?, title: String?, subtitle: String?, stayTicks: Int, colorArgb: Int) {
        if (title.isNullOrBlank()) return
        val hud = Minecraft.getInstance().gui.hud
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
        gui.hud.setTimes(fadeInTicks, stayTicks.coerceIn(1, 1200), fadeOutTicks)
        gui.hud.setTitle(title)
        if (subtitle != null) gui.hud.setSubtitle(subtitle)
    }

    /** Clear requests are intentionally ignored because clearing could erase another module's alert. */
    @Suppress("UNUSED_PARAMETER")
    fun clearSource(source: String?) { }

    fun clear() { }
}
