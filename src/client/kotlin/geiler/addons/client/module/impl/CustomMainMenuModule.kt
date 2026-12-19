package geiler.addons.client.module.impl

import geiler.addons.client.config.ClickGuiState
import geiler.addons.client.config.ConfigTransferService
import geiler.addons.client.config.ModConfig
import geiler.addons.client.gui.ClickGuiScreen
import geiler.addons.client.gui.GuiTheme
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.ColorSetting
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.Module
import geiler.addons.client.render.PanoramaRenderer
import geiler.addons.client.visual.PanoramaMath
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.Screens
import net.fabricmc.fabric.api.event.Event
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ServerData
import net.minecraft.client.multiplayer.resolver.ServerAddress
import net.minecraft.client.Screenshot
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.AbstractButton
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.FriendsButton
import net.minecraft.client.gui.components.PlainTextButton
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.gui.screens.ConnectScreen
import net.minecraft.client.gui.screens.PauseScreen
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.TitleScreen
import net.minecraft.client.gui.screens.options.OptionsScreen
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.contents.TranslatableContents
import net.minecraft.resources.Identifier
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.roundToInt
import java.util.Locale

/**
 * The menus outside a world: the player's own photo or a flying 3D golden-hour desert behind them,
 * vanilla buttons in the Click GUI background colour, and the title screen's logo, version text and
 * copyright hidden on request. A settings button sits in the title screen's bottom-right corner.
 */
class CustomMainMenuModule private constructor() : Module(
    "Custom Main Menu",
    "Your photo or a flying 3D desert behind the menus, Click GUI buttons, and a cleaner title screen.",
    Category.VISUAL,
    false,
    TITLE,
    MENUS,
    BUTTONS,
    RESOLUTION,
    ANIMATE,
    SCENE,
    DUNES,
    DUNE_HEIGHT,
    SAND_DARK,
    SAND_LIGHT,
    SKY,
    SUNSET,
    DEEP_WATER,
    SHALLOW_WATER,
    FOAM,
    WAVE_HEIGHT,
    WAVE_SPEED,
    BEACH_SAND_DARK,
    BEACH_SAND_LIGHT,
    ISLAND_HEIGHT,
    LEAVES_DARK,
    LEAVES_LIGHT,
    DRY_PATCHES,
    HILL_HEIGHT,
    CLOUD_SHADOW,
    CLOUD_LIGHT,
    CLOUD_COVER,
    CLOUD_SPEED,
    FLUID_DYE_1,
    FLUID_DYE_2,
    MOUSE_DYE,
    FLUID_BACKGROUND,
    DYE_FADE,
    LOGO,
    VERSION,
    COPYRIGHT,
    EXTRA_BUTTONS,
    QUIT_BUTTON,
    JOIN_BUTTONS,
) {
    private val diagnostics = moduleDiagnostics(Category.VISUAL, 8, 200L, 300)
    private val startNanos = System.nanoTime()
    private var lastDrawNanos = 0L
    private var desertFrames = 0L
    private var photoFrames = 0L
    private var styledButtons = 0L
    private var hiddenLogoFrames = 0L
    private var hiddenVersionFrames = 0L
    private var titleInits = 0L
    private var hiddenButtons = 0
    private var windowFrames = 0
    private var windowNanos = 0L
    private var windowMaxNanos = 0L
    private var windowStart = 0L
    private var lastFps = 0
    private var lastAvgMs = 0.0
    private var lastMaxMs = 0.0
    private var reportedFailure: String? = null
    private var reportedPhoto = ""
    private var photoStamp: String? = null
    private var photoCheckTicks = 0

    /** Settings were saved under the module's first name. */
    override fun configName(): String = "Custom Panorama"

    override fun settingTooltip(setting: geiler.addons.client.module.Setting): String? = when (setting) {
        TITLE -> "Photo reads config/geileraddons/panorama.png (or panorama.jpg) and shows it behind every menu outside a world. Without it the desert is shown."
        MENUS -> "Desert (or your photo) replaces the panorama behind other menus outside a world. In a world menus keep the blurred game."
        BUTTONS -> "Click GUI draws every vanilla button as a see-through rounded button in the theme background colour. Sliders stay vanilla."
        RESOLUTION -> "The desert is drawn at this share of the window and scaled up. Lower is faster on weak graphics cards."
        ANIMATE -> "Off stops the camera on one view and the photo drift."
        SCENE -> "The animated scene behind the menus: the desert, an ocean at sunset, a beach, a forest, a flight above the clouds, or Fluid, a live 2D fluid you stir with the mouse."
        DUNES -> "The mix of dunes in the desert: Mixed is the original; Gentle is calm, Towering is tall and wild, Long ridges and Star dunes favour one dune type, Rolling is soft hills."
        DUNE_HEIGHT -> "Scales the height of every dune; 1 is the original."
        SAND_DARK -> "Sand in the shadowed troughs of the desert."
        SAND_LIGHT -> "Sunlit sand on the crests of the desert."
        SKY -> "The sky overhead; it fades to the sunset colour toward the horizon."
        SUNSET -> "The glow on the horizon toward the sun."
        DEEP_WATER -> "Water colour far from the shore and between the waves."
        SHALLOW_WATER -> "Water colour where the sea is shallow, near the beach."
        FOAM -> "Foam on wave crests and along the waterline."
        WAVE_HEIGHT -> "Scales the height of the waves; 1 is the original."
        WAVE_SPEED -> "Scales how fast the waves roll; 1 is the original."
        BEACH_SAND_DARK -> "Beach sand in the shade and the wet sand by the water."
        BEACH_SAND_LIGHT -> "Sunlit beach sand, also seen through shallow water."
        ISLAND_HEIGHT -> "Scales the height of the sand islands; 1 is the original. Taller islands lift the camera."
        LEAVES_DARK -> "Tree canopy in its darker patches."
        LEAVES_LIGHT -> "Tree canopy in its lighter patches."
        DRY_PATCHES -> "Colour of the scattered dry, autumn-tinted patches in the canopy."
        HILL_HEIGHT -> "Scales the hills under the forest; 1 is the original."
        CLOUD_SHADOW -> "Cloud colour at the bottom of the puffs."
        CLOUD_LIGHT -> "Cloud colour on the sunlit tops."
        CLOUD_COVER -> "How much of the view the clouds cover; 1 is the original."
        CLOUD_SPEED -> "How fast the clouds drift; 0 stops them, 1 is the original."
        FLUID_DYE_1 -> "Dye of the first jet circling the screen."
        FLUID_DYE_2 -> "Dye of the second jet circling the screen."
        MOUSE_DYE -> "Dye your mouse stirs into the fluid."
        FLUID_BACKGROUND -> "Colour behind the fluid where no dye is."
        DYE_FADE -> "Share of the dye kept each second; higher leaves longer trails."
        LOGO -> "The Minecraft logo, the Java Edition banner and the yellow splash text on the title screen."
        VERSION -> "The version line in the title screen's bottom-left corner, including mod counts other mods add."
        COPYRIGHT -> "The Mojang copyright line in the title screen's bottom-right corner."
        EXTRA_BUTTONS -> "Minecraft Realms (and its notification icons), friends, language and accessibility buttons on the title screen; in the pause menu the advancements, statistics, feedback, bug report, friends, player reporting, Mods and server links buttons. Off removes them and closes the gaps."
        JOIN_BUTTONS -> "Replaces the title screen's Multiplayer button with Join Hypixel (hypixel.net) and Join Alpha (alpha.hypixel.net), which connect at once without the server list. Off keeps Multiplayer."
        QUIT_BUTTON -> "Adds a Quit to Desktop button under the pause menu's buttons; one click closes the game the vanilla way."
        else -> null
    }

    /** Each scene shows only its own look settings; the general ones stay. */
    override fun isSettingVisible(setting: geiler.addons.client.module.Setting): Boolean {
        val scene = SCENE.value()
        return when (setting) {
            DUNES, DUNE_HEIGHT, SAND_DARK, SAND_LIGHT -> scene == "Desert"
            SKY, SUNSET, RESOLUTION -> scene != "Fluid"
            DEEP_WATER, SHALLOW_WATER, FOAM, WAVE_HEIGHT, WAVE_SPEED -> scene == "Ocean" || scene == "Beach"
            BEACH_SAND_DARK, BEACH_SAND_LIGHT, ISLAND_HEIGHT -> scene == "Beach"
            LEAVES_DARK, LEAVES_LIGHT, DRY_PATCHES, HILL_HEIGHT -> scene == "Forest"
            CLOUD_SHADOW, CLOUD_LIGHT, CLOUD_COVER, CLOUD_SPEED -> scene == "Clouds"
            FLUID_DYE_1, FLUID_DYE_2, MOUSE_DYE, FLUID_BACKGROUND, DYE_FADE -> scene == "Fluid"
            else -> true
        }
    }

    override fun onEnable() {
        PanoramaRenderer.clearFailure()
        PanoramaRenderer.reloadPhoto()
        reportedFailure = null
        reportedPhoto = ""
        photoStamp = null
        diagnostics.enable(
            "title=${TITLE.value()} menus=${MENUS.value()} buttons=${BUTTONS.value()} resolution=${RESOLUTION.value()} " +
                "animate=${ANIMATE.value()} scene=${SCENE.value()} dunes=${DUNES.value()} height=${DUNE_HEIGHT.value()} " +
                "sand=#${hex(SAND_DARK.argb())}/#${hex(SAND_LIGHT.argb())} sky=#${hex(SKY.argb())} sunset=#${hex(SUNSET.argb())} " +
                "logo=${LOGO.value()} version=${VERSION.value()} copyright=${COPYRIGHT.value()} extraButtons=${EXTRA_BUTTONS.value()} photo=${photoPath()} " +
                "sceneLook=${sceneSummary()}",
        )
    }

    override fun onDisable() {
        diagnostics.event("DISABLE desertFrames=$desertFrames photoFrames=$photoFrames styledButtons=$styledButtons")
        PanoramaRenderer.release(includePhoto = true)
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        if (probe) runProbe(++probeTicks)
        // Free GPU memory once no menu has drawn a background for a while (e.g. while playing).
        if (lastDrawNanos != 0L && System.nanoTime() - lastDrawNanos > IDLE_RELEASE_NANOS && PanoramaRenderer.hasGpuResources()) {
            PanoramaRenderer.release(includePhoto = true)
            diagnostics.event("RELEASE reason=idle")
            lastDrawNanos = 0L
        }
        if (++photoCheckTicks >= PHOTO_CHECK_TICKS) {
            photoCheckTicks = 0
            val stamp = photoStamp()
            if (photoStamp != null && stamp != photoStamp) {
                PanoramaRenderer.reloadPhoto()
                diagnostics.event("PHOTO CHANGED reloading")
            }
            photoStamp = stamp
        }
        val failure = PanoramaRenderer.failure
        if (failure != null && failure != reportedFailure) {
            reportedFailure = failure
            diagnostics.event("DESERT FAILED fallback=vanilla error=$failure")
        }
        val photo = PanoramaRenderer.photoState
        if (photo != reportedPhoto) {
            reportedPhoto = photo
            diagnostics.event("PHOTO state=$photo")
        }
        diagnostics.status {
            "desertFrames=$desertFrames photoFrames=$photoFrames desertFps=$lastFps gameFps=${Minecraft.getInstance().fps} cpuMsAvg=${"%.3f".format(Locale.ROOT, lastAvgMs)} " +
                "cpuMsMax=${"%.3f".format(Locale.ROOT, lastMaxMs)} gpuMs=${"%.2f".format(Locale.ROOT, PanoramaRenderer.gpuMillis)} target=${PanoramaRenderer.lastTargetWidth}x${PanoramaRenderer.lastTargetHeight} " +
                "scale=${PanoramaMath.resolutionScale(RESOLUTION.value())} cameraY=${"%.1f".format(Locale.ROOT, PanoramaRenderer.lastCameraHeight)} " +
                "clearance=${"%.1f".format(Locale.ROOT, PanoramaRenderer.lastClearance)} fluidMs=${"%.2f".format(Locale.ROOT, PanoramaRenderer.fluidMillis)} photo=$photo styledButtons=$styledButtons titleInits=$titleInits hiddenButtons=$hiddenButtons " +
                "hiddenLogoFrames=$hiddenLogoFrames hiddenVersionFrames=$hiddenVersionFrames failure=${failure ?: "none"} suppressedEvents=$it"
        }
    }

    /** Called instead of the vanilla panorama; true means it was drawn and vanilla must be skipped. */
    fun drawPanorama(screen: Screen, graphics: GuiGraphicsExtractor): Boolean {
        if (!isEnabled()) return false
        if (screen !is TitleScreen && MENUS.value() == "Vanilla") return false
        val now = System.nanoTime()
        lastDrawNanos = now
        val time = if (ANIMATE.value()) PanoramaMath.loopTime((now - startNanos) / 1e9) else STILL_TIME
        // The photo covers every menu the desert would, not only the title screen.
        if (TITLE.value() == "Photo" &&
            PanoramaRenderer.drawPhoto(graphics, screen.width, screen.height, photoPath(), time, ANIMATE.value())
        ) {
            photoFrames++
            return true
        }
        val scene = PanoramaMath.sceneIndex(SCENE.value())
        val drawn = if (scene == PanoramaMath.SCENE_FLUID) {
            val client = Minecraft.getInstance()
            val window = client.window
            val mx = (client.mouseHandler.xpos() / window.screenWidth.coerceAtLeast(1)).toFloat()
            val my = (client.mouseHandler.ypos() / window.screenHeight.coerceAtLeast(1)).toFloat()
            PanoramaRenderer.drawFluid(
                graphics, screen.width, screen.height, (now - startNanos) / 1e9f, mx, my,
                intArrayOf(FLUID_DYE_1.argb(), FLUID_DYE_2.argb(), MOUSE_DYE.argb(), FLUID_BACKGROUND.argb()), DYE_FADE.value(),
            )
        } else {
            PanoramaRenderer.drawDesert(graphics, screen.width, screen.height, time, PanoramaMath.resolutionScale(RESOLUTION.value()), desertLook())
        }
        if (drawn) {
            desertFrames++
            recordFrame(System.nanoTime() - now)
        }
        return drawn
    }

    /** Called before a vanilla button body; true means the Click GUI body was drawn instead. */
    fun drawButton(graphics: GuiGraphicsExtractor, x: Int, y: Int, w: Int, h: Int, active: Boolean, highlighted: Boolean, alpha: Float): Boolean {
        if (!isEnabled() || BUTTONS.value() != "Click GUI" || w <= 0 || h <= 0) return false
        GuiTheme.roundedRect(graphics, x, y, w, h, GuiTheme.RADIUS_SMALL, buttonColor(GuiTheme.PANEL_TOP, GuiTheme.SWITCH_ON, active, highlighted, alpha))
        styledButtons++
        return true
    }

    /**
     * The chosen scene's look as set now. The desert's dune style and height also move the camera over the sand; the
     * beach puts its own sand in the sand slots; the other scenes fill the three scene slots (see `SceneA` in the shader).
     */
    private fun desertLook(): PanoramaMath.DesertLook {
        val scene = PanoramaMath.sceneIndex(SCENE.value())
        val style = PanoramaMath.duneStyle(DUNES.value(), DUNE_HEIGHT.value())
        val beach = scene == 2
        val sandDark = if (beach) BEACH_SAND_DARK.argb() else SAND_DARK.argb()
        val sandLight = if (beach) BEACH_SAND_LIGHT.argb() else SAND_LIGHT.argb()
        return when (scene) {
            1, 2 -> PanoramaMath.DesertLook(
                sandDark, sandLight, SKY.argb(), SUNSET.argb(), style, scene,
                DEEP_WATER.argb(), SHALLOW_WATER.argb(), FOAM.argb(),
                WAVE_HEIGHT.value(), WAVE_SPEED.value(), if (beach) ISLAND_HEIGHT.value() else 1f,
            )
            3 -> PanoramaMath.DesertLook(
                sandDark, sandLight, SKY.argb(), SUNSET.argb(), style, scene,
                LEAVES_DARK.argb(), LEAVES_LIGHT.argb(), DRY_PATCHES.argb(), HILL_HEIGHT.value(), 1f, 1f,
            )
            4 -> PanoramaMath.DesertLook(
                sandDark, sandLight, SKY.argb(), SUNSET.argb(), style, scene,
                CLOUD_SHADOW.argb(), CLOUD_LIGHT.argb(), 0, CLOUD_COVER.value(), CLOUD_SPEED.value(), 1f,
            )
            else -> PanoramaMath.DesertLook(sandDark, sandLight, SKY.argb(), SUNSET.argb(), style, scene)
        }
    }

    private fun sceneSummary(): String = when (SCENE.value()) {
        "Ocean", "Beach" -> "water=#${hex(DEEP_WATER.argb())}/#${hex(SHALLOW_WATER.argb())} foam=#${hex(FOAM.argb())} " +
            "waves=${WAVE_HEIGHT.value()}x${WAVE_SPEED.value()} beachSand=#${hex(BEACH_SAND_DARK.argb())}/#${hex(BEACH_SAND_LIGHT.argb())} " +
            "islands=${ISLAND_HEIGHT.value()}"
        "Forest" -> "leaves=#${hex(LEAVES_DARK.argb())}/#${hex(LEAVES_LIGHT.argb())} dry=#${hex(DRY_PATCHES.argb())} hills=${HILL_HEIGHT.value()}"
        "Clouds" -> "clouds=#${hex(CLOUD_SHADOW.argb())}/#${hex(CLOUD_LIGHT.argb())} cover=${CLOUD_COVER.value()} speed=${CLOUD_SPEED.value()}"
        "Fluid" -> "dyes=#${hex(FLUID_DYE_1.argb())}/#${hex(FLUID_DYE_2.argb())} mouse=#${hex(MOUSE_DYE.argb())} " +
            "bg=#${hex(FLUID_BACKGROUND.argb())} fade=${DYE_FADE.value()}"
        else -> "desert"
    }

    /** Title-screen pieces; each stays when the module is off. Counted so a broken hook shows in the log. */
    fun showLogo(): Boolean = (!isEnabled() || LOGO.value()).also { if (!it) hiddenLogoFrames++ }

    fun showVersion(): Boolean = (!isEnabled() || VERSION.value()).also { if (!it) hiddenVersionFrames++ }

    fun showCopyright(): Boolean = !isEnabled() || COPYRIGHT.value()

    fun showExtraButtons(): Boolean = !isEnabled() || EXTRA_BUTTONS.value()

    /** The pause menu's Quit to Desktop button; it only exists while this module is on. */
    fun showsQuitButton(): Boolean = isEnabled() && QUIT_BUTTON.value()

    /**
     * Runs after other mods have laid out the title screen: Mod Menu moves every lower widget down, which
     * pushed the settings button off the window.
     */
    fun register() {
        ScreenEvents.AFTER_INIT.addPhaseOrdering(Event.DEFAULT_PHASE, LAYOUT_PHASE)
        ScreenEvents.AFTER_INIT.register(LAYOUT_PHASE) { _, screen, width, height ->
            if (!isEnabled()) return@register
            val widgets = Screens.getWidgets(screen)
            if (screen is PauseScreen && screen.showsPauseMenu() && !showExtraButtons()) removeExtraButtons(widgets, "PAUSE", PAUSE_KEYS)
            if (screen !is TitleScreen) return@register
            if (!showExtraButtons()) removeExtraButtons(widgets, "TITLE", EXTRA_KEYS)
            if (JOIN_BUTTONS.value()) replaceMultiplayer(screen, widgets)
            settingsButton(width, height)?.let { widgets.add(it) }
        }
    }

    /** Swaps the Multiplayer button for two half-width buttons in the same spot that connect straight to Hypixel. */
    private fun replaceMultiplayer(screen: Screen, widgets: MutableList<AbstractWidget>) {
        val multiplayer = widgets.firstOrNull { (it.message.contents as? TranslatableContents)?.key == "menu.multiplayer" } ?: return
        val (leftWidth, rightX, rightWidth) = splitJoinButtons(multiplayer.x, multiplayer.width)
        widgets.remove(multiplayer)
        widgets.add(joinButton("Join Hypixel", HYPIXEL, screen, multiplayer.x, multiplayer.y, leftWidth, multiplayer.height))
        widgets.add(joinButton("Join Alpha", ALPHA, screen, rightX, multiplayer.y, rightWidth, multiplayer.height))
        diagnostics.event("TITLE JOIN_BUTTONS replaced=multiplayer")
    }

    private fun joinButton(label: String, address: String, screen: Screen, x: Int, y: Int, w: Int, h: Int): Button =
        Button.builder(Component.literal(label)) {
            diagnostics.event("JOIN address=$address")
            val client = Minecraft.getInstance()
            ConnectScreen.startConnecting(screen, client, ServerAddress.parseString(address), ServerData(address, address, ServerData.Type.OTHER), false, null)
        }.bounds(x, y, w, h).build()

    private fun removeExtraButtons(widgets: MutableList<AbstractWidget>, menu: String, keys: Set<String>) {
        // The copyright line stays at the bottom of the window.
        val shown = widgets.filter { it.visible && it !is PlainTextButton }
        val hidden = BooleanArray(shown.size) { isExtraButton(shown[it], keys) }
        val moved = closeGaps(IntArray(shown.size) { shown[it].y }, IntArray(shown.size) { shown[it].height }, hidden)
        shown.forEachIndexed { index, widget -> if (!hidden[index]) widget.y = moved[index] }
        widgets.removeAll(shown.filterIndexed { index, _ -> hidden[index] }.toSet())
        hiddenButtons = hidden.count { it }
        diagnostics.event("$menu BUTTONS removed=$hiddenButtons of=${shown.size}")
    }

    private fun isExtraButton(widget: AbstractWidget, keys: Set<String>): Boolean =
        widget is FriendsButton || (widget.message.contents as? TranslatableContents)?.key in keys

    /** The bottom-right settings button for a freshly laid-out title screen, or null when the module is off. */
    fun settingsButton(screenWidth: Int, screenHeight: Int): AbstractButton? {
        if (!isEnabled()) return null
        titleInits++
        // Above the copyright line while it is shown, otherwise in the corner.
        val bottom = screenHeight - BUTTON_MARGIN - if (showCopyright()) COPYRIGHT_LINE else 0
        return SettingsButton(screenWidth - BUTTON_MARGIN - BUTTON_SIZE, bottom - BUTTON_SIZE) { openSettings() }
    }

    /** Same state hand-off Move Elements uses to land on a module's settings page; closing returns here. */
    private fun openSettings() {
        diagnostics.event("OPEN SETTINGS from=title")
        ClickGuiState.setWorkspace(category().workspace)
        ClickGuiState.setCategory(category())
        ClickGuiState.setOpenModule(this)
        ClickGuiState.setExpandedColor(null)
        ClickGuiState.setSettingsScroll(0)
        ModConfig.markDirty()
        Minecraft.getInstance().gui.setScreen(ClickGuiScreen())
    }

    private fun hex(argb: Int): String = (argb and 0xFFFFFF).toString(16).padStart(6, '0')

    private class SettingsButton(x: Int, y: Int, onClick: () -> Unit) : Button(
        x, y, BUTTON_SIZE, BUTTON_SIZE, Component.literal("Custom Main Menu settings"),
        Button.OnPress { onClick() }, Button.CreateNarration { it.get() },
    ) {
        init {
            setTooltip(Tooltip.create(Component.literal("Custom Main Menu settings")))
        }

        override fun extractContents(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
            extractDefaultSprite(graphics)
            val color = GuiTheme.withOpacity(if (isHoveredOrFocused) GuiTheme.TEXT_PRIMARY else GuiTheme.TEXT_SECONDARY, alpha)
            val inset = (BUTTON_SIZE - ICON_SIZE) / 2
            graphics.blit(RenderPipelines.GUI_TEXTURED, GEAR, x + inset, y + inset, 0f, 0f, ICON_SIZE, ICON_SIZE, ICON_SIZE, ICON_SIZE, color)
        }
    }

    /**
     * Dev-only visual check: in a development run with `config/geileraddons/panorama-probe` present, steps
     * through the title and options screens and every style, saving a screenshot of each to `screenshots/`.
     */
    private val probe: Boolean by lazy {
        FabricLoader.getInstance().isDevelopmentEnvironment &&
            Files.exists(ConfigTransferService.configDirectory().resolve("panorama-probe"))
    }
    private var probeTicks = 0

    private fun runProbe(t: Int) {
        val client = Minecraft.getInstance()
        when (t) {
            160 -> probeShot(client, "1-title-photo-clickgui")
            170 -> TITLE.setValue("Desert")
            220 -> probeShot(client, "2-title-desert")
            230 -> ANIMATE.setValue(false)
            250 -> probeShot(client, "3-title-desert-still")
            255 -> ANIMATE.setValue(true)
            290 -> client.setScreenAndShow(OptionsScreen(TitleScreen(), client.options, false))
            340 -> probeShot(client, "4-options-balanced")
            350 -> RESOLUTION.setValue("Performance")
            400 -> probeShot(client, "5-options-performance")
            410 -> RESOLUTION.setValue("Quality")
            460 -> probeShot(client, "6-options-quality")
            470 -> { BUTTONS.setValue("Minecraft"); ANIMATE.setValue(false) }
            510 -> probeShot(client, "7-options-minecraft-buttons-still")
            520 -> {
                TITLE.setValue("Photo"); BUTTONS.setValue("Click GUI"); RESOLUTION.setValue("Balanced"); ANIMATE.setValue(true)
                client.setScreenAndShow(TitleScreen())
            }
            600 -> probeShot(client, "8-title-photo-again")
        }
    }

    private fun probeShot(client: Minecraft, name: String) {
        diagnostics.event("PROBE $name fps=${client.fps} gpuMs=${"%.2f".format(Locale.ROOT, PanoramaRenderer.gpuMillis)} " +
            "target=${PanoramaRenderer.lastTargetWidth}x${PanoramaRenderer.lastTargetHeight} photo=${PanoramaRenderer.photoState} failure=${PanoramaRenderer.failure ?: "none"}")
        Screenshot.grab(client.gameDirectory, "panorama-probe-$name.png", client.gameRenderer.mainRenderTarget(), 1) {}
    }

    private fun recordFrame(nanos: Long) {
        val now = System.nanoTime()
        if (windowStart == 0L) windowStart = now
        windowFrames++
        windowNanos += nanos
        windowMaxNanos = maxOf(windowMaxNanos, nanos)
        if (now - windowStart >= 1_000_000_000L) {
            lastFps = windowFrames
            lastAvgMs = windowNanos / 1e6 / windowFrames
            lastMaxMs = windowMaxNanos / 1e6
            windowFrames = 0
            windowNanos = 0L
            windowMaxNanos = 0L
            windowStart = now
        }
    }

    private var cachedPhotoPath: Path? = null

    /** `panorama.png`, or a `.jpg`/`.jpeg` of the same name; the file content decides the format. */
    private fun photoPath(): Path = cachedPhotoPath ?: resolvePhotoPath().also { cachedPhotoPath = it }

    private fun resolvePhotoPath(): Path {
        val dir = ConfigTransferService.configDirectory()
        return PHOTO_FILES.map(dir::resolve).firstOrNull(Files::isRegularFile) ?: dir.resolve(PHOTO_FILES[0])
    }

    private fun photoStamp(): String = try {
        val path = resolvePhotoPath()
        cachedPhotoPath = path
        if (Files.isRegularFile(path)) "${Files.size(path)}:${Files.getLastModifiedTime(path).toMillis()}" else "missing"
    } catch (_: java.io.IOException) {
        "unreadable"
    }

    companion object {
        private val LAYOUT_PHASE: Identifier = Identifier.fromNamespaceAndPath("geileraddons", "main_menu_layout")
        private val EXTRA_KEYS = setOf("menu.online", "options.language", "options.accessibility", "accessibility.onboarding.accessibility.button")
        private val PAUSE_KEYS = setOf(
            "gui.advancements", "gui.stats", "menu.sendFeedback", "menu.reportBugs", "menu.playerReporting", "menu.server_links", "modmenu.title",
        )
        private val PHOTO_FILES = listOf("panorama.png", "panorama.jpg", "panorama.jpeg")
        /** A still view with the sun low over a long ridge field. */
        private const val STILL_TIME = 40f
        private const val IDLE_RELEASE_NANOS = 10_000_000_000L
        private const val PHOTO_CHECK_TICKS = 40
        private const val BUTTON_SIZE = 20
        private const val ICON_SIZE = 14
        private const val BUTTON_MARGIN = 8
        /** Height vanilla gives the copyright line at the bottom of the title screen. */
        private const val COPYRIGHT_LINE = 12
        private val GEAR: Identifier = Identifier.fromNamespaceAndPath("geileraddons", "textures/gui/octicon-gear-16.png")

        private val TITLE = ChoiceSetting("Title background", "Photo", "Photo", "Desert")
        private val MENUS = ChoiceSetting("Menu background", "Desert", "Desert", "Vanilla")
        private val BUTTONS = ChoiceSetting("Buttons", "Minecraft", "Minecraft", "Click GUI")
        private val RESOLUTION = ChoiceSetting("Resolution", "Balanced", "Performance", "Balanced", "Quality")
        private val ANIMATE = BooleanSetting("Animate", true)
        private val SCENE = ChoiceSetting("Scene", "Desert", *PanoramaMath.SCENES.toTypedArray())
        private val DUNES = ChoiceSetting("Dune style", "Mixed", *PanoramaMath.DUNE_STYLES.toTypedArray())
        private val DUNE_HEIGHT = NumberSetting("Dune height", PanoramaMath.MIN_DUNE_HEIGHT, PanoramaMath.MAX_DUNE_HEIGHT, 1.0f)
        private val SAND_DARK = ColorSetting("Sand shadow", 211, 174, 141)
        private val SAND_LIGHT = ColorSetting("Sand light", 236, 205, 168)
        private val SKY = ColorSetting("Sky", 104, 141, 194)
        private val SUNSET = ColorSetting("Sunset glow", 255, 208, 156)
        // Scene defaults are the shader's original linear constants written as sRGB.
        private val DEEP_WATER = ColorSetting("Deep water", 31, 71, 97)
        private val SHALLOW_WATER = ColorSetting("Shallow water", 52, 143, 148)
        private val FOAM = ColorSetting("Foam", 237, 241, 243)
        private val WAVE_HEIGHT = NumberSetting("Wave height", 0.25f, 2f, 1f)
        private val WAVE_SPEED = NumberSetting("Wave speed", 0.25f, 2f, 1f)
        private val BEACH_SAND_DARK = ColorSetting("Beach sand shadow", 211, 174, 141)
        private val BEACH_SAND_LIGHT = ColorSetting("Beach sand light", 236, 205, 168)
        private val ISLAND_HEIGHT = NumberSetting("Island height", 0.5f, 1.5f, 1f)
        private val LEAVES_DARK = ColorSetting("Leaves dark", 52, 90, 52)
        private val LEAVES_LIGHT = ColorSetting("Leaves light", 90, 128, 65)
        private val DRY_PATCHES = ColorSetting("Dry patches", 128, 111, 65)
        private val HILL_HEIGHT = NumberSetting("Hill height", 0.5f, 1.5f, 1f)
        private val CLOUD_SHADOW = ColorSetting("Cloud shadow", 205, 208, 222)
        private val CLOUD_LIGHT = ColorSetting("Cloud light", 255, 255, 255)
        private val CLOUD_COVER = NumberSetting("Cloud cover", 0f, 2f, 1f)
        private val CLOUD_SPEED = NumberSetting("Cloud speed", 0f, 3f, 1f)
        private val FLUID_DYE_1 = ColorSetting("Fluid dye 1", 104, 141, 194)
        private val FLUID_DYE_2 = ColorSetting("Fluid dye 2", 255, 119, 170)
        private val MOUSE_DYE = ColorSetting("Mouse dye", 255, 208, 156)
        private val FLUID_BACKGROUND = ColorSetting("Fluid background", 12, 14, 22)
        private val DYE_FADE = NumberSetting("Dye fade", 0.2f, 0.9f, 0.55f)
        private val LOGO = BooleanSetting("Minecraft logo", false)
        private val VERSION = BooleanSetting("Version text", false)
        private val COPYRIGHT = BooleanSetting("Copyright", false)
        private val EXTRA_BUTTONS = BooleanSetting("Realms and icon buttons", true)
        // Moved here from General; ModConfigMigrations carries the saved value over.
        private val QUIT_BUTTON = BooleanSetting("Quit To Desktop Button", true)
        private val JOIN_BUTTONS = BooleanSetting("Hypixel join buttons", true)
        private const val HYPIXEL = "hypixel.net"
        private const val ALPHA = "alpha.hypixel.net"
        private const val JOIN_GAP = 4

        /** Left width, right x and right width of two buttons that share the [x], [width] slot with a small gap. */
        @JvmStatic
        fun splitJoinButtons(x: Int, width: Int): Triple<Int, Int, Int> {
            val left = (width - JOIN_GAP) / 2
            return Triple(left, x + left + JOIN_GAP, width - JOIN_GAP - left)
        }

        /**
         * New top of every widget after the [hidden] ones go: a row with nothing left in it is closed, and
         * everything below moves up by the distance to the next row. A shared row stays.
         */
        @JvmStatic
        fun closeGaps(tops: IntArray, heights: IntArray, hidden: BooleanArray): IntArray {
            val kept = tops.indices.filterNot { hidden[it] }
            val gaps = tops.indices.filter { hidden[it] }.map { tops[it] to heights[it] }.distinctBy { it.first }
                .filter { (top, height) -> kept.none { tops[it] < top + height && top < tops[it] + heights[it] } }
                .mapNotNull { (top, _) -> tops.filter { it > top }.minOrNull()?.let { next -> top to next - top } }
            return IntArray(tops.size) { i -> tops[i] - gaps.filter { it.first < tops[i] }.sumOf { it.second } }
        }

        /**
         * A Click GUI button body: the theme background colour, see-through, no border. Hover tints it toward
         * the accent and makes it more solid; an inactive button is fainter. [alpha] is the widget's own fade.
         */
        @JvmStatic
        fun buttonColor(background: Int, accent: Int, active: Boolean, highlighted: Boolean, alpha: Float): Int {
            // Glassy themes keep a usable floor, or the buttons would vanish.
            val baseAlpha = maxOf(background ushr 24, 160)
            val (rgb, share) = when {
                !active -> background to 0.35f
                highlighted -> GuiTheme.lerpColor(background, accent, 0.3f) to 0.8f
                else -> background to 0.55f
            }
            val a = (baseAlpha * share * alpha.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
            return (a shl 24) or (rgb and 0xFFFFFF)
        }

        @JvmField
        val INSTANCE = CustomMainMenuModule()
    }
}
