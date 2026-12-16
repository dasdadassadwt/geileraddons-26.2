package geiler.addons.client.command

import geiler.addons.client.diana.DianaCore
import geiler.addons.client.utility.ChatNotice
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands

/** `/ga diana ...`; Brigadier merges this `ga` node with the main one. */
object DianaCommands {
    @JvmStatic
    fun register() {
        ClientCommandRegistrationCallback.EVENT.register { dispatcher, _ ->
            dispatcher.register(
                ClientCommands.literal("ga").then(
                    ClientCommands.literal("diana").then(
                        ClientCommands.literal("clear").executes {
                            DianaCore.clear()
                            ChatNotice.send("Diana burrows cleared.")
                            1
                        },
                    ),
                ),
            )
        }
    }
}
