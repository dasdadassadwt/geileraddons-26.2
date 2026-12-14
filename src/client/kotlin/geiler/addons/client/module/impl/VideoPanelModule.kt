package geiler.addons.client.module.impl

import com.mojang.blaze3d.platform.NativeImage
import geiler.addons.GeilerAddons
import geiler.addons.client.gui.GuiTheme
import geiler.addons.client.hud.HudElement
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.utility.ChatNotice
import geiler.addons.client.utility.LocalPaths
import geiler.addons.client.video.FfmpegStream
import geiler.addons.client.video.VideoPanelRules
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.texture.DynamicTexture
import org.lwjgl.system.MemoryUtil
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

/** A movable HUD panel that plays a video file from this PC, muted and looped, through the player's own ffmpeg. */
class VideoPanelModule private constructor(private val spec: ModuleSettingsSpec.Spec, actions: List<ModuleAction>) : Module(
    "Video Panel",
    "Plays a video file on your HUD, muted and looped. Needs ffmpeg installed.",
    Category.VISUAL,
    false,
    *(spec.settings + actions).toTypedArray(),
), HudElement {
    private val panelWidth = spec.slider("panelWidth")
    private val quality = spec.choice("quality")
    private val background = spec.toggle("background")

    private val diagnostics = moduleDiagnostics(Category.VISUAL, 8, 100L, 300)
    private var stream: FfmpegStream? = null
    private var playing: String? = null
    private var texture: DynamicTexture? = null
    private var problem: String? = null
    private var uploads = 0L

    /** Width / height of the playing video; the panel and its frames take this shape so no bars show. */
    private var aspect = VideoPanelRules.DEFAULT_ASPECT
    private var probe: CompletableFuture<Double?>? = null
    private var probeFfmpeg = ""
    private var probeVideo = ""

    init {
        group(*spec.groups.toTypedArray(), SettingGroup("Files", null, false, actions, emptyList()))
    }

    override fun onEnable() {
        diagnostics.enable("width=${panelWidth.value().toInt()} quality=${quality.value()} background=${background.value()} videoChosen=${LocalPaths.get(VIDEO) != null}")
    }

    override fun onDisable() {
        stop()
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        if (Minecraft.getInstance().level == null) {
            if (playing != null) stop()
            return
        }
        val video = LocalPaths.get(VIDEO)
        val ffmpeg = LocalPaths.get(FFMPEG) ?: "ffmpeg"
        val wanted = "$ffmpeg\n$video\n${quality.value()}"
        // A failed start keeps its key, so it is only retried once something changes.
        if (wanted != playing) {
            stop()
            playing = wanted
            start(ffmpeg, video)
        }
        val probing = probe
        if (probing != null && probing.isDone) {
            probe = null
            aspect = probing.getNow(null) ?: VideoPanelRules.DEFAULT_ASPECT
            diagnostics.event("ASPECT ${"%.3f".format(java.util.Locale.ROOT, aspect)}")
            launch(probeFfmpeg, probeVideo)
        }
        val running = stream
        if (running != null && !running.alive && problem == null) {
            problem = "§cffmpeg stopped. Check the video file."
            diagnostics.event("EXITED frames=${running.frames} error=${running.error}")
        }
        diagnostics.status {
            "playing=${stream?.alive == true} frames=${stream?.frames ?: 0} uploads=$uploads problem=${problem != null} suppressedEvents=$it"
        }
    }

    private fun start(ffmpeg: String, video: String?) {
        if (video == null || !Files.isRegularFile(Path.of(video))) {
            problem = "§eChoose a video file in Video Panel settings."
            diagnostics.event("NO_VIDEO chosen=${video != null}")
            return
        }
        probeFfmpeg = ffmpeg
        probeVideo = video
        probe = CompletableFuture.supplyAsync { VideoPanelRules.probeAspect(ffmpeg, video) }
    }

    /** Starts ffmpeg once the video's shape is known. */
    private fun launch(ffmpeg: String, video: String) {
        val size = VideoPanelRules.fit(VideoPanelRules.size(quality.value()), aspect)
        try {
            stream = FfmpegStream(ffmpeg, video, size)
            diagnostics.event("START ${size.width}x${size.height}")
        } catch (_: IOException) {
            problem = "§cffmpeg not found. Install it or choose the program in Video Panel settings."
            ChatNotice.send("Video Panel could not start ffmpeg. Install it or choose the program in its settings.")
            diagnostics.event("FFMPEG_MISSING custom=${LocalPaths.get(FFMPEG) != null}")
        }
    }

    private fun stop() {
        stream?.close()
        stream = null
        playing = null
        problem = null
        probe = null
        aspect = VideoPanelRules.DEFAULT_ASPECT
        if (texture != null) {
            Minecraft.getInstance().textureManager.release(TEXTURE)
            texture = null
        }
    }

    private fun upload() {
        val running = stream ?: return
        val frame = running.take() ?: return
        val target = texture ?: DynamicTexture({ "GeilerAddons video panel" }, NativeImage(running.size.width, running.size.height, false))
            .also {
                Minecraft.getInstance().textureManager.register(TEXTURE, it)
                texture = it
            }
        val image = target.pixels ?: return
        MemoryUtil.memByteBuffer(image.pointer, frame.size).put(frame)
        target.upload()
        running.recycle(frame)
        uploads++
    }

    /** The chosen width and its 16:9 height bound the panel; the video's shape fills as much of that as it can. */
    private fun boxWidth(): Int = VideoPanelRules.fitWidth(panelWidth.value().toInt(), panelWidth.value().toInt() * 9 / 16, aspect)

    private fun boxHeight(): Int = VideoPanelRules.fitHeight(panelWidth.value().toInt(), panelWidth.value().toInt() * 9 / 16, aspect)

    override fun id(): String = "video_panel"

    override fun displayName(): String = "Video Panel"

    override fun visible(): Boolean = isEnabled() && playing != null

    override fun width(font: Font?): Int = boxWidth()

    override fun height(font: Font?): Int = boxHeight()

    override fun render(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) {
        upload()
        val running = stream
        if (texture != null && running != null && problem == null) {
            val scale = boxWidth() / running.size.width.toFloat()
            graphics.pose().pushMatrix()
            graphics.pose().translate(x.toFloat(), y.toFloat())
            graphics.pose().scale(scale, scale)
            graphics.blit(
                RenderPipelines.GUI_TEXTURED, TEXTURE, 0, 0, 0f, 0f, running.size.width, running.size.height,
                running.size.width, running.size.height, -1,
            )
            graphics.pose().popMatrix()
        } else {
            message(graphics, font, x, y, problem ?: "§7Starting video...")
        }
    }

    override fun renderPreview(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) =
        if (visible()) render(graphics, font, x, y) else message(graphics, font, x, y, "§7Video Panel")

    private fun message(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int, text: String) {
        if (background.value()) GuiTheme.roundedRect(graphics, x, y, boxWidth(), boxHeight(), 3, GuiTheme.PANEL_TOP)
        var row = y + 4
        for (line in font.split(net.minecraft.network.chat.Component.literal(text), boxWidth() - 8)) {
            graphics.text(font, line, x + 4, row, -1)
            row += font.lineHeight + 1
        }
    }

    companion object {
        private const val VIDEO = "video-panel.video"
        private const val FFMPEG = "video-panel.ffmpeg"
        private val TEXTURE = GeilerAddons.id("video_panel")

        private fun actions(): List<ModuleAction> = listOf(
            ModuleAction("Choose Video File", "Pick the video this panel plays.") {
                LocalPaths.choose(VIDEO, "Select Video") { ChatNotice.send("Video Panel: ${Path.of(it).fileName} chosen.") }
            },
            ModuleAction("Choose ffmpeg Program", "Only needed when ffmpeg is not on your PATH.") {
                LocalPaths.choose(FFMPEG, "Select ffmpeg") { ChatNotice.send("Video Panel: ffmpeg program set.") }
            },
            ModuleAction("Use ffmpeg From PATH", "Forget the chosen ffmpeg program.") { LocalPaths.set(FFMPEG, null) },
        )

        @JvmField
        val INSTANCE = VideoPanelModule(ModuleSettingsSpec.of("Video Panel"), actions())
    }
}
