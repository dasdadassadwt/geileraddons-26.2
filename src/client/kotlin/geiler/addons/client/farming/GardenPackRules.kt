package geiler.addons.client.farming

import geiler.addons.client.tree.ChatText

/** Garden keybind rules, after SkyHanni's custom keybinds: they apply on the Garden while a farming tool is held, off the barn and greenhouse. */
object GardenKeybindRules {
    private val CONTROLS = setOf("key.attack", "key.use", "key.left", "key.right", "key.forward", "key.back", "key.jump", "key.sneak")
    @JvmStatic
    fun isExcludedPlot(plotName: String?): Boolean =
        plotName != null && (plotName.equals("The Barn", true) || plotName.contains("greenhouse", true))

    /** The barn is grid plot 0, known from the position at once; the sidebar plot name updates up to a second late. */
    @JvmStatic
    fun isExcluded(plotName: String?, gridPlotId: Int?): Boolean = gridPlotId == BARN_PLOT_ID || isExcludedPlot(plotName)

    private const val BARN_PLOT_ID = 0

    /** A click is a rise from released to held. */
    @JvmStatic
    fun edge(wasHeld: Boolean, isHeld: Boolean): Boolean = !wasHeld && isHeld

    @JvmStatic
    fun isControl(mappingName: String): Boolean = mappingName in CONTROLS
}

/** The Greenhouse `Crop Diagnostics` menu, after SkyHanni's growth cycle timer and harvestable highlight. */
object GreenhouseRules {
    const val GREEN = 0x8055FF55.toInt()
    const val YELLOW = 0x80FFFF55.toInt()
    const val RED = 0x80FF5555.toInt()
    const val TIMER_SLOT = 20
    const val WATER_SLOT = 21
    const val STATUS_SLOT = 24

    private val NEXT_STAGE = Regex("Next Stage: ((?:[0-9]{1,2}[hms] ?)+)")
    private val PART = Regex("([0-9]{1,2})([hms])")

    @JvmStatic
    fun isDiagnosticsTitle(title: String): Boolean = title.trim() == "Crop Diagnostics"

    /** Seconds until the next growth stage from the timer item's lore, or null. */
    @JvmStatic
    fun nextStageSeconds(lore: List<String>): Long? {
        for (raw in lore) {
            val match = NEXT_STAGE.find(ChatText.stripSection(raw).trim()) ?: continue
            return PART.findAll(match.groupValues[1]).sumOf {
                it.groupValues[1].toLong() * when (it.groupValues[2]) { "h" -> 3600L; "m" -> 60L; else -> 1L }
            }
        }
        return null
    }

    /** The status beacon's colour: green when harvestable, yellow when it lists drops or rewards, otherwise red. */
    @JvmStatic
    fun harvestColor(lore: List<String>): Int {
        var color = RED
        for (raw in lore) {
            val line = ChatText.stripSection(raw).trim()
            if (line == "Status: Harvestable") color = GREEN
            else if (line.startsWith("Drops: ") || line.startsWith("Rewards: ")) color = YELLOW
        }
        return color
    }

    @JvmStatic
    fun waterOk(lore: List<String>): Boolean =
        lore.any { val line = ChatText.stripSection(it).trim(); line == "This crop has enough water to" || line == "This crop doesn't need water!" }

    /** `§a1h 40m`, colored by the time left (SkyHanni's `timerColor`: red under a minute, gold under 3, yellow under 10). */
    @JvmStatic
    fun timerText(secondsLeft: Long): String {
        if (secondsLeft <= 0) return "§cOVERDUE"
        val hours = secondsLeft / 3600
        val minutes = secondsLeft % 3600 / 60
        val seconds = secondsLeft % 60
        val color = when {
            secondsLeft <= 60 -> "§c"
            secondsLeft <= 180 -> "§6"
            secondsLeft <= 600 -> "§e"
            else -> "§a"
        }
        return color + when {
            hours > 0 -> "${hours}h ${minutes}m"
            minutes > 0 -> "${minutes}m ${seconds}s"
            else -> "${seconds}s"
        }
    }

    /** Phantomleaf hide-and-seek, after SkyHanni's `PhantomleafSolver`: chat lines start and stop it. */
    const val PHANTOM_START = "Phantomleaf: Poof! Try and find me!"
    const val PHANTOM_FOUND = "Phantomleaf: You found me!"
    const val PHANTOM_FAIL = "Phantomleaf: That's not me! Better luck next time!"
    const val PHANTOM_SOUND = "minecraft:block.note_block.basedrum"
    const val PHANTOM_Y = 74
    private const val VOLUME_SCALE = 30

    /** The basedrum hint plays at a pitch of 0.61 to 0.62. */
    @JvmStatic
    fun isPhantomHint(soundId: String, pitch: Float): Boolean = soundId == PHANTOM_SOUND && pitch in 0.61f..0.62f

    /**
     * Blocks whose center lies exactly (within 0.001) at the distance the hint volume gives (`1 - distance / 30`) from the
     * player at [x], [z]. Each result is `[blockX, blockZ]`; the hiding spot is at y [PHANTOM_Y].
     */
    @JvmStatic
    fun phantomCandidates(x: Double, z: Double, volume: Float): List<IntArray> {
        val radius = VOLUME_SCALE * (1.0 - volume)
        val baseX = Math.floor(x).toInt()
        val baseZ = Math.floor(z).toInt()
        val out = ArrayList<IntArray>()
        for (dx in -VOLUME_SCALE - 1..VOLUME_SCALE + 1) for (dz in -VOLUME_SCALE - 1..VOLUME_SCALE + 1) {
            val d = Math.hypot(baseX + dx + 0.5 - x, baseZ + dz + 0.5 - z)
            if (Math.abs(d - radius) < 0.001) out.add(intArrayOf(baseX + dx, baseZ + dz))
        }
        return out
    }
}

/** The Bazaar search a shopping list click starts, after SkyHanni's `searchForBazaarItem`: `/bz <name>`, with the amount put on the clipboard. */
object GardenBazaarRules {
    @JvmStatic
    fun command(itemName: String): String = "bz ${itemName.trim()}"

    /** The list row under the mouse, or -1: rows are `lineHeight + 1` tall, all scaled, starting at [top]. */
    @JvmStatic
    fun lineAt(mouseX: Double, mouseY: Double, left: Int, top: Int, width: Int, lineHeight: Int, scale: Float, lineCount: Int): Int {
        val row = (lineHeight + 1) * scale
        if (mouseX < left || mouseX >= left + width * scale || mouseY < top || row <= 0f) return -1
        val index = ((mouseY - top) / row).toInt()
        return if (index in 0 until lineCount) index else -1
    }
}
