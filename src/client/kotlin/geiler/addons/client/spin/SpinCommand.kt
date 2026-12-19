package geiler.addons.client.spin

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import geiler.addons.client.gui.CoinFlipScreen
import geiler.addons.client.gui.PlinkoScreen
import geiler.addons.client.gui.SpinWheelScreen
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen

/** `/ga spin`, `/ga roulette`, `/ga plinko` and `/ga coinflip`: the Gambling games. */
object SpinCommand {
    @JvmStatic
    fun appendTo(root: LiteralArgumentBuilder<FabricClientCommandSource>) {
        game(root, "spin") { SpinWheelScreen() }
        game(root, "roulette") { SpinWheelScreen(roulette = true) }
        game(root, "plinko") { PlinkoScreen() }
        game(root, "coinflip") { CoinFlipScreen() }
    }

    private fun game(root: LiteralArgumentBuilder<FabricClientCommandSource>, name: String, screen: () -> Screen) {
        root.then(
            ClientCommands.literal(name).executes {
                // Runs after the chat screen has closed.
                val client = Minecraft.getInstance()
                client.execute { client.gui.setScreen(screen()) }
                1
            },
        )
    }
}
