package geiler.addons.client.module.impl

import geiler.addons.client.utility.JavaStringSemantics
import kotlin.jvm.JvmRecord
import kotlin.jvm.JvmStatic

/** Parses a user-clicked inventory action without depending on Minecraft connection state. */
object InventoryButtonTextAction {
    enum class Kind { COMMAND, CHAT }

    @JvmRecord
    data class Dispatch(val kind: Kind?, val payload: String?)

    @JvmStatic
    fun parse(raw: String?): Dispatch? {
        if (raw == null) return null
        val value = JavaStringSemantics.trim(raw)
        if (value.isEmpty()) return null
        if (value.startsWith("/")) {
            val command = JavaStringSemantics.trim(value.substring(1))
            return if (command.isEmpty()) null else Dispatch(Kind.COMMAND, command)
        }
        return Dispatch(Kind.CHAT, value)
    }

}
