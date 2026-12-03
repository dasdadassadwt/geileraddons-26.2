package geiler.addons.client.presentation

import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.Style
import java.util.ArrayList
import java.util.Optional
import java.util.function.ToIntFunction

/** Truncates visible component text to a measured width while retaining each displayed run's style. */
object ComponentWidthLimiter {
    private const val ELLIPSIS = "…"

    @JvmStatic
    fun fit(source: Component?, maximumWidth: Int, measureWidth: ToIntFunction<Component>?): Component? {
        if (source == null || measureWidth == null) return source
        if (maximumWidth <= 0) return Component.empty()
        if (measureWidth.applyAsInt(source) <= maximumWidth) return source

        val runs = ArrayList<StyledText>()
        source.visit({ style, text ->
            if (text.isNotEmpty()) runs.add(StyledText(text, style))
            Optional.empty<Void>()
        }, Style.EMPTY)
        if (runs.isEmpty()) return Component.empty()

        val emptyPrefixStyle = runs.first().style
        val ellipsis = Component.literal(ELLIPSIS).withStyle(emptyPrefixStyle)
        if (measureWidth.applyAsInt(ellipsis) > maximumWidth) return Component.empty()

        val codePointRuns = ArrayList<Pair<String, Style>>()
        for (run in runs) {
            var offset = 0
            while (offset < run.text.length) {
                val next = offset + Character.charCount(Character.codePointAt(run.text, offset))
                codePointRuns.add(run.text.substring(offset, next) to run.style)
                offset = next
            }
        }
        fun buildPrefix(count: Int): Component {
            val prefix = ArrayList<StyledText>()
            for (i in 0 until count) addStyled(prefix, codePointRuns[i].first, codePointRuns[i].second)
            return build(prefix, if (prefix.isEmpty()) emptyPrefixStyle else prefix.last().style)
        }
        var low = 0
        var high = codePointRuns.size
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (measureWidth.applyAsInt(buildPrefix(mid)) <= maximumWidth) low = mid else high = mid - 1
        }
        return buildPrefix(low)
    }

    private fun build(prefix: List<StyledText>, ellipsisStyle: Style): Component {
        val result: MutableComponent = Component.empty()
        for (run in prefix) result.append(Component.literal(run.text).withStyle(run.style))
        result.append(Component.literal(ELLIPSIS).withStyle(ellipsisStyle))
        return result
    }

    private fun addStyled(output: MutableList<StyledText>, text: String, style: Style) {
        val last = output.lastIndex
        if (last >= 0 && output[last].style == style) {
            val previous = output[last]
            output[last] = StyledText(previous.text + text, style)
        } else {
            output.add(StyledText(text, style))
        }
    }

    private data class StyledText(val text: String, val style: Style)
}
