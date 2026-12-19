package geiler.addons.client.command

import com.mojang.brigadier.arguments.StringArgumentType
import geiler.addons.client.config.ConfigClipboard
import geiler.addons.client.config.ConfigTransferService
import geiler.addons.client.dungeon.DungeonStatsCommand
import geiler.addons.client.gui.ClickGuiStyle
import geiler.addons.client.module.impl.VisualModule
import geiler.addons.client.macros.command.MacroCommands
import geiler.addons.client.utility.ChatNotice
import geiler.addons.client.waypoint.WaypointCommands
import geiler.addons.client.gui.ConfigResetScreen
import geiler.addons.client.gui.ConfigTransferScreen
import geiler.addons.client.module.impl.PartyFinderStatsModule
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import java.util.concurrent.CompletableFuture

/** Brigadier commands owned by the client mod, including tab-completable /ga commands. */
object GeilerAddonsCommand {
    @JvmStatic
    fun register() {
        ClientCommandRegistrationCallback.EVENT.register { dispatcher, _ ->
            val root = ClientCommands.literal("ga")
                .executes { openClickGui() }
                .then(
                    ClientCommands.literal("reset")
                        .executes { openResetScreen() },
                )
                .then(
                    ClientCommands.literal("mouselock")
                        .executes { toggleMouseLock() },
                )
                .then(
                    ClientCommands.literal("config")
                        .then(
                            ClientCommands.literal("export")
                                .executes { exportConfig("") }
                                .then(
                                    ClientCommands.argument("name", StringArgumentType.greedyString())
                                        .executes { context ->
                                            exportConfig(StringArgumentType.getString(context, "name"))
                                        },
                                ),
                        )
                        .then(
                            ClientCommands.literal("import")
                                .executes { openConfigTransfer() },
                        )
                        .then(ClientCommands.literal("copy").executes { copyConfig(share = false) })
                        .then(ClientCommands.literal("share").executes { copyConfig(share = true) })
                        .then(ClientCommands.literal("paste").executes { pasteConfig() })
                        .then(
                            ClientCommands.literal("get")
                                .then(
                                    ClientCommands.argument("code", StringArgumentType.word())
                                        .executes { context -> getConfig(StringArgumentType.getString(context, "code")) },
                                ),
                        )
                        .then(ClientCommands.literal("confirm").executes { confirmConfig() })
                        .then(
                            ClientCommands.literal("save")
                                .executes { saveConfig() },
                        )
                        .then(
                            ClientCommands.literal("reload")
                                .executes { reloadConfig() },
                        )
                        .then(
                            ClientCommands.literal("folder")
                                .executes { openConfigFolder() },
                        ),
                )
                .then(
                    ClientCommands.literal("dstats")
                        .executes { DungeonStatsCommand.lookupLocalPlayer() }
                        .then(
                            ClientCommands.argument("name", StringArgumentType.string())
                                .suggests { _, builder ->
                                    val player = Minecraft.getInstance().player
                                    if (player != null && player.connection != null) {
                                        val profileNames: List<String?> = player.connection.getListedOnlinePlayers()
                                            .map { info -> info.getProfile().name() }
                                        for (suggestion in DungeonStatsCommand.suggestions(
                                            profileNames,
                                            builder.getRemaining(),
                                        )) {
                                            builder.suggest(suggestion)
                                        }
                                    }
                                    builder.buildFuture()
                                }
                                .executes { context ->
                                    DungeonStatsCommand.lookup(StringArgumentType.getString(context, "name"))
                                },
                        ),
                )
                .then(
                    ClientCommands.literal("startdoor")
                        .executes { StartDoorAnchorCaptureCommand.usage() }
                        .then(
                            ClientCommands.literal("mark")
                                .executes { StartDoorAnchorCaptureCommand.mark() },
                        )
                        .then(
                            ClientCommands.literal("cancel")
                                .executes { StartDoorAnchorCaptureCommand.cancel() },
                        )
                        .then(
                            ClientCommands.literal("reset")
                                .executes { StartDoorAnchorCaptureCommand.cancel() },
                        ),
                )
                .then(
                    ClientCommands.literal("pfretry")
                        .executes { DungeonStatsCommand.showRetryUsage() }
                        .then(
                            ClientCommands.argument("name", StringArgumentType.word())
                                .executes { context ->
                                    DungeonStatsCommand.retryPartyMember(
                                        StringArgumentType.getString(context, "name"),
                                    )
                                },
                        ),
                )
                .then(
                    ClientCommands.literal("pfstats")
                        .executes { PartyFinderStatsModule.INSTANCE.showLoadedPartyStats() },
                )
            UtilityCommandBuilder.appendTo(root)
            MacroCommands.appendTo(root)
            WaypointCommands.appendTo(root)
            geiler.addons.client.module.impl.CrystalHollowsCommands.appendTo(root)
            geiler.addons.client.termsim.TermSimCommand.appendTo(root)
            root.then(ClientCommands.literal("case").executes {
                Minecraft.getInstance().execute { geiler.addons.client.termsim.CaseSim.open() }
                1
            })
            geiler.addons.client.dungeon.CataCommand.appendTo(root)
            geiler.addons.client.dungeon.secretroutes.SecretRouteCommands.appendTo(root)
            geiler.addons.client.module.impl.DungeonAutoRecordModule.INSTANCE.appendCommand(root)
            geiler.addons.client.profit.ProfitTrackers.appendTo(root)
            for (name in listOf("hunt", "hunting")) root.then(
                ClientCommands.literal(name)
                    .executes { geiler.addons.client.module.impl.HuntingMethodsModule.INSTANCE.openScreen(null); 1 }
                    .then(ClientCommands.argument("fortune", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 1000))
                        .executes {
                            geiler.addons.client.module.impl.HuntingMethodsModule.INSTANCE.openScreen(
                                com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(it, "fortune"))
                            1
                        }),
            )
            for (name in listOf("fusion", "fuse")) root.then(
                ClientCommands.literal(name).executes { geiler.addons.client.module.impl.ShardFusionModule.INSTANCE.openScreen("command"); 1 }
                    .then(ClientCommands.literal("unpin").executes { geiler.addons.client.module.impl.ShardFusionModule.INSTANCE.unpin("command"); 1 }),
            )
            root.then(ClientCommands.literal("discord").executes { geiler.addons.client.module.impl.DiscordChatModule.INSTANCE.command() })
            geiler.addons.client.sim.DeviceSimCommand.appendTo(root)
            geiler.addons.client.spin.SpinCommand.appendTo(root)
            geiler.addons.client.rename.AnyRenameCommand.appendTo(root)
            fun pv(literal: String, always: Boolean) = ClientCommands.literal(literal)
                .executes { geiler.addons.client.module.impl.ProfileViewerModule.INSTANCE.command(null, always) }
                .then(ClientCommands.argument("name", StringArgumentType.word())
                    .executes { geiler.addons.client.module.impl.ProfileViewerModule.INSTANCE.command(StringArgumentType.getString(it, "name"), always) })
            root.then(pv("pv", true))
            dispatcher.register(pv("pv", false))
            geiler.addons.client.module.impl.ShitterListModule.INSTANCE.appendCommands(root, dispatcher)
            val registeredRoot = dispatcher.register(root)
            for (alias in arrayOf("Ga", "gA", "GA")) {
                dispatcher.register(
                    ClientCommands.literal(alias)
                        .executes { openClickGui() }
                        .redirect(registeredRoot),
                )
            }
        }
    }

    private fun openClickGui(): Int {
        if (ConfigTransferService.isBusy()) return busyNotice()
        Minecraft.getInstance().execute {
            Minecraft.getInstance().gui.setScreen(ClickGuiStyle.screen(VisualModule.INSTANCE.clickGuiStyle()))
        }
        return 1
    }

    private fun openResetScreen(): Int {
        if (ConfigTransferService.isBusy()) return busyNotice()
        val gui = Minecraft.getInstance().gui
        gui.setScreen(ConfigResetScreen(gui.screen()))
        return 1
    }

    private fun openConfigTransfer(): Int {
        if (ConfigTransferService.isBusy()) return busyNotice()
        val gui = Minecraft.getInstance().gui
        gui.setScreen(ConfigTransferScreen(gui.screen()))
        return 1
    }

    private fun exportConfig(name: String): Int {
        if (ConfigTransferService.isBusy()) return busyNotice()
        ChatNotice.send("Exporting configuration…")
        ConfigTransferService.exportProfile(name, ::reportResult)
        return 1
    }

    /** `/ga config copy` puts the whole config on the clipboard as one line; `share` also uploads it and copies a short code. */
    private fun copyConfig(share: Boolean): Int {
        if (ConfigTransferService.isBusy()) return busyNotice()
        ChatNotice.send("Packing configuration…")
        ConfigTransferService.exportProfile("clipboard") { result ->
            val archive = result.path()
            if (!result.success() || archive == null) {
                reportResult(result)
                return@exportProfile
            }
            CompletableFuture.supplyAsync {
                val text = ConfigClipboard.encode(java.nio.file.Files.readAllBytes(archive))
                text to (if (share) ConfigClipboard.upload(text) else null)
            }.whenComplete { done, failure ->
                Minecraft.getInstance().execute {
                    if (failure != null || done == null) {
                        ChatNotice.send("Could not read the exported configuration.")
                        return@execute
                    }
                    val (text, code) = done
                    val client = Minecraft.getInstance()
                    client.keyboardHandler.setClipboard(code ?: text)
                    ChatNotice.send(
                        when {
                            code != null -> "Share code $code copied (valid for 7 days). Friends run /ga config get $code"
                            share -> "Upload failed or the config is too big to upload; the full config text was copied instead (/ga config paste)."
                            else -> "Configuration copied (${text.length / 1024} KB). Friends run /ga config paste."
                        },
                    )
                }
            }
        }
        return 1
    }

    private fun pasteConfig(): Int {
        if (ConfigTransferService.isBusy()) return busyNotice()
        stageAndPreview(Minecraft.getInstance().keyboardHandler.clipboard) { it }
        return 1
    }

    private fun getConfig(code: String): Int {
        if (ConfigTransferService.isBusy()) return busyNotice()
        ChatNotice.send("Downloading configuration…")
        stageAndPreview(code) { ConfigClipboard.download(it) }
        return 1
    }

    /** Decodes [source] off the client thread, checks it as a profile, then offers a one-click import. */
    private fun stageAndPreview(source: String, text: (String) -> String) {
        CompletableFuture.supplyAsync { ConfigClipboard.stage(ConfigClipboard.decode(text(source))) }
            .whenComplete { path, failure ->
                Minecraft.getInstance().execute {
                    if (failure != null || path == null) {
                        ChatNotice.send("Import blocked: ${(failure?.cause ?: failure)?.message ?: "unknown error"}")
                        return@execute
                    }
                    ConfigTransferService.preview(path) { preview ->
                        if (!preview.success()) {
                            ChatNotice.send("Import blocked: ${preview.message()}")
                            return@preview
                        }
                        val profile = preview.profile()
                        Minecraft.getInstance().gui.hud.getChat().addClientSystemMessage(
                            Component.literal(
                                "[GeilerAddons] Config with ${profile?.entries() ?: 0} files is valid. Importing REPLACES your current " +
                                    "configuration (a recovery copy is made first).  [Click to import]",
                            ).withStyle { style ->
                                style.withUnderlined(true).withClickEvent(ClickEvent.RunCommand("/ga config confirm"))
                            },
                        )
                    }
                }
            }
    }

    private fun confirmConfig(): Int {
        if (ConfigTransferService.isBusy()) return busyNotice()
        val path = ConfigClipboard.takePending()
        if (path == null) {
            ChatNotice.send("Nothing to import. Run /ga config paste or /ga config get <code> first.")
            return 0
        }
        ChatNotice.send("Creating recovery copy and importing…")
        ConfigTransferService.importProfile(path, ::reportResult)
        return 1
    }

    private fun saveConfig(): Int {
        if (ConfigTransferService.isBusy()) return busyNotice()
        ChatNotice.send("Saving configuration…")
        ConfigTransferService.saveCurrent(::reportResult)
        return 1
    }

    private fun toggleMouseLock(): Int {
        val module = geiler.addons.client.module.impl.MouseLockModule.INSTANCE
        module.toggle()
        Minecraft.getInstance().gui.hud.getChat().addClientSystemMessage(
            Component.literal("[GeilerAddons] Mouse lock ${if (module.isEnabled()) "on" else "off"}."),
        )
        return 1
    }

    private fun reloadConfig(): Int {
        if (ConfigTransferService.isBusy()) return busyNotice()
        ConfigTransferService.reloadFromDisk(::reportResult)
        return 1
    }

    private fun openConfigFolder(): Int {
        if (ConfigTransferService.isBusy()) return busyNotice()
        ConfigTransferService.openFolder(ConfigTransferService.configDirectory())
        return 1
    }

    private fun busyNotice(): Int {
        ChatNotice.send("A configuration operation is in progress; wait for it to finish first.")
        return 0
    }

    private fun reportResult(result: ConfigTransferService.Result) {
        val chat = Minecraft.getInstance().gui.hud.getChat()
        ChatNotice.send("${result.message()}")
        result.path()?.let { path ->
            val label = path.toAbsolutePath().toString()
            chat.addClientSystemMessage(
                Component.literal("Saved: $label  [Open GeilerAddons folder]")
                    .withStyle { style ->
                        style.withUnderlined(true)
                            .withClickEvent(ClickEvent.RunCommand("/ga config folder"))
                    },
            )
        }
        result.recoveryPath()?.let { recoveryPath ->
            chat.addClientSystemMessage(
                Component.literal("Recovery profile: ${recoveryPath.toAbsolutePath()}  [Open folder]")
                    .withStyle { style ->
                        style.withUnderlined(true)
                            .withClickEvent(ClickEvent.RunCommand("/ga config folder"))
                    },
            )
        }
    }
}
