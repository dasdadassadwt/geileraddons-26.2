package geiler.addons.client.module.impl

import geiler.addons.client.chat.ChatChannelsBackend
import geiler.addons.client.mixin.ChatComponentPresentationAccessor
import geiler.addons.client.mixin.GuiMessagePresentationAccessor
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import net.minecraft.ChatFormatting
import net.minecraft.client.gui.components.ChatComponent
import net.minecraft.network.chat.Component

/** Merges a chat line that repeats within 60 seconds into one line with an `(xN)` counter at its end. */
class ChatStackingModule private constructor() : Module(
    "Chat Stacking",
    "Identical chat lines within 60 seconds merge into one line with a counter (x2, x3, ...).",
    Category.MISCELLANEOUS,
    false,
) {
    private val logic = ChatStackLogic(WINDOW_MILLIS, MAX_TRACKED)
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 100L, 240)
    private var stacked = 0L
    private var missedOld = 0L

    override fun onEnable() {
        logic.clear()
        stacked = 0L
        missedOld = 0L
        diagnostics.enable("windowSeconds=${WINDOW_MILLIS / 1000} maxTracked=$MAX_TRACKED")
    }

    override fun onDisable() {
        logic.clear()
        diagnostics.event("COUNTS stacked=$stacked missedOld=$missedOld")
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        diagnostics.status { "stacked=$stacked missedOld=$missedOld tracked=${logic.size()} suppressedEvents=$it" }
    }

    /**
     * Called by the chat mixin before [chat] adds [component] (client thread). Returns the component to add: the
     * same one, or a copy ending in its counter after the previous copy was taken out of chat.
     */
    fun stack(chat: ChatComponent, component: Component): Component {
        if (!isEnabled()) return component
        val plain = component.string
        if (!ChatStackLogic.stackable(plain)) return component
        val count = logic.observe(plain, System.currentTimeMillis())
        if (count <= 1) return component
        val removed = removePrevious(chat, ChatStackLogic.label(plain, count - 1))
        if (!removed) missedOld++
        stacked++
        diagnostics.event("STACK count=$count removedOld=$removed length=${plain.length}")
        val stackedLine = component.copy().append(Component.literal(" (x$count)").withStyle(ChatFormatting.GRAY))
        ChatChannelsBackend.carryLocalRoute(component, stackedLine)
        return stackedLine
    }

    /** Takes the newest message showing [shown] out of the history and the visible lines. */
    private fun removePrevious(chat: ChatComponent, shown: String): Boolean {
        val access = chat as ChatComponentPresentationAccessor
        val all = access.`geileraddons$allMessages`()
        val index = all.indexOfFirst {
            (it as GuiMessagePresentationAccessor).`geileraddons$rawContent`().string == shown
        }
        if (index < 0) return false
        val old = all.removeAt(index)
        access.`geileraddons$trimmedMessages`().removeIf { it.parent() === old }
        return true
    }

    companion object {
        private const val WINDOW_MILLIS = 60_000L
        private const val MAX_TRACKED = 256

        @JvmField
        val INSTANCE = ChatStackingModule()
    }
}
