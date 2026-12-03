package geiler.addons.client.dungeon.secretroutes

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import geiler.addons.client.module.impl.SecretRoutesModule
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource

/** Subcommands under `/ga routes` (and alias `/ga sr`) for Secret Routes control, recording, PBs, and profiles. */
object SecretRouteCommands {
    @JvmStatic
    fun appendTo(root: LiteralArgumentBuilder<FabricClientCommandSource>) {
        root.then(buildTree("routes"))
        root.then(buildTree("sr"))
    }

    private fun buildTree(name: String): LiteralArgumentBuilder<FabricClientCommandSource> =
        ClientCommands.literal(name)
            .executes { SecretRoutesModule.INSTANCE.printStatus(); 1 }
            .then(ClientCommands.literal("next").executes { SecretRoutesModule.INSTANCE.commandNext(); 1 })
            .then(ClientCommands.literal("prev").executes { SecretRoutesModule.INSTANCE.commandPrev(); 1 })
            .then(ClientCommands.literal("cycle").executes { SecretRoutesModule.INSTANCE.commandCycle(); 1 })
            .then(ClientCommands.literal("reload").executes { SecretRoutesModule.INSTANCE.commandReload(); 1 })
            .then(ClientCommands.literal("sync").executes { SecretRoutesModule.INSTANCE.commandSync(); 1 })
            .then(ClientCommands.literal("list").executes { SecretRoutesModule.INSTANCE.commandListRoutes(); 1 })
            .then(
                ClientCommands.literal("pack")
                    .then(
                        ClientCommands.argument("pack", StringArgumentType.word())
                            .suggests { _, builder ->
                                listOf("fow", "3ppopka", "custom").forEach(builder::suggest)
                                builder.buildFuture()
                            }
                            .executes { ctx ->
                                SecretRoutesModule.INSTANCE.commandSetPack(StringArgumentType.getString(ctx, "pack"))
                                1
                            },
                    ),
            )
            .then(
                ClientCommands.literal("load")
                    .then(
                        ClientCommands.argument("filename", StringArgumentType.greedyString())
                            .suggests { _, builder ->
                                SecretRouteCatalog.listCustomRouteFiles().forEach(builder::suggest)
                                builder.buildFuture()
                            }
                            .executes { ctx ->
                                SecretRoutesModule.INSTANCE.commandLoadCustomFile(StringArgumentType.getString(ctx, "filename"))
                                1
                            },
                    ),
            )
            .then(
                ClientCommands.literal("room")
                    .then(ClientCommands.literal("info").executes { SecretRoutesModule.INSTANCE.commandRoomInfo(); 1 })
                    .then(
                        ClientCommands.literal("toggle")
                            .executes { SecretRoutesModule.INSTANCE.commandToggleRoom(null); 1 }
                            .then(
                                ClientCommands.argument("room", StringArgumentType.greedyString())
                                    .executes { ctx ->
                                        SecretRoutesModule.INSTANCE.commandToggleRoom(StringArgumentType.getString(ctx, "room"))
                                        1
                                    },
                            ),
                    )
                    .then(
                        ClientCommands.literal("pack")
                            .then(
                                ClientCommands.argument("pack", StringArgumentType.word())
                                    .suggests { _, builder ->
                                        listOf("default", "fow", "3ppopka", "custom").forEach(builder::suggest)
                                        builder.buildFuture()
                                    }
                                    .executes { ctx ->
                                        SecretRoutesModule.INSTANCE.commandSetRoomPack(StringArgumentType.getString(ctx, "pack"), null)
                                        1
                                    }
                                    .then(
                                        ClientCommands.argument("room", StringArgumentType.greedyString())
                                            .executes { ctx ->
                                                SecretRoutesModule.INSTANCE.commandSetRoomPack(
                                                    StringArgumentType.getString(ctx, "pack"),
                                                    StringArgumentType.getString(ctx, "room"),
                                                )
                                                1
                                            },
                                    ),
                            ),
                    ),
            )
            .then(
                ClientCommands.literal("pb")
                    .executes { SecretRoutesModule.INSTANCE.commandShowPb(null); 1 }
                    .then(
                        ClientCommands.literal("clear")
                            .executes { SecretRoutesModule.INSTANCE.commandClearPb(null); 1 }
                            .then(
                                ClientCommands.argument("room", StringArgumentType.greedyString())
                                    .executes { ctx ->
                                        SecretRoutesModule.INSTANCE.commandClearPb(StringArgumentType.getString(ctx, "room"))
                                        1
                                    },
                            ),
                    )
                    .then(
                        ClientCommands.argument("room", StringArgumentType.greedyString())
                            .executes { ctx ->
                                SecretRoutesModule.INSTANCE.commandShowPb(StringArgumentType.getString(ctx, "room"))
                                1
                            },
                    ),
            )
            .then(
                ClientCommands.literal("profile")
                    .then(ClientCommands.literal("list").executes { SecretRoutesModule.INSTANCE.commandListProfiles(); 1 })
                    .then(ClientCommands.literal("reset").executes { SecretRoutesModule.INSTANCE.resetDefaultColors(); 1 })
                    .then(
                        ClientCommands.literal("save")
                            .then(
                                ClientCommands.argument("name", StringArgumentType.word())
                                    .executes { ctx ->
                                        SecretRoutesModule.INSTANCE.saveColorProfile(StringArgumentType.getString(ctx, "name"))
                                        1
                                    },
                            ),
                    )
                    .then(
                        ClientCommands.literal("load")
                            .then(
                                ClientCommands.argument("name", StringArgumentType.word())
                                    .suggests { _, builder ->
                                        SecretRoutePreferencesStore.listColorProfiles().forEach(builder::suggest)
                                        builder.buildFuture()
                                    }
                                    .executes { ctx ->
                                        SecretRoutesModule.INSTANCE.loadColorProfile(StringArgumentType.getString(ctx, "name"))
                                        1
                                    },
                            ),
                    ),
            )
            .then(
                ClientCommands.literal("record")
                    .then(ClientCommands.literal("start").executes { SecretRoutesModule.INSTANCE.startRecording(); 1 })
                    .then(ClientCommands.literal("stop").executes { SecretRoutesModule.INSTANCE.stopRecording(); 1 })
                    .then(ClientCommands.literal("cancel").executes { SecretRoutesModule.INSTANCE.cancelRecording(); 1 })
                    .then(ClientCommands.literal("setbat").executes { SecretRoutesModule.INSTANCE.markBatSecret(); 1 })
                    .then(ClientCommands.literal("setexit").executes { SecretRoutesModule.INSTANCE.markExitAndStop(); 1 })
                    .then(ClientCommands.literal("room").executes { SecretRoutesModule.INSTANCE.commandRoomInfo(); 1 })
                    .then(
                        ClientCommands.literal("export")
                            .executes { SecretRoutesModule.INSTANCE.exportRecordedRoutes(null); 1 }
                            .then(
                                ClientCommands.argument("filename", StringArgumentType.greedyString())
                                    .executes { ctx ->
                                        SecretRoutesModule.INSTANCE.exportRecordedRoutes(StringArgumentType.getString(ctx, "filename"))
                                        1
                                    },
                            ),
                    )
                    .then(
                        ClientCommands.literal("import")
                            .then(
                                ClientCommands.argument("filename", StringArgumentType.greedyString())
                                    .suggests { _, builder ->
                                        SecretRouteCatalog.listCustomRouteFiles().forEach(builder::suggest)
                                        builder.buildFuture()
                                    }
                                    .executes { ctx ->
                                        SecretRoutesModule.INSTANCE.importRecordedRoutes(StringArgumentType.getString(ctx, "filename"))
                                        1
                                    },
                            ),
                    ),
            )
}
