package geiler.addons.client.module.impl

import geiler.addons.client.chat.OutgoingChat
import geiler.addons.client.dungeon.helpers.DungeonQuizChatStyler
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.profit.DropLists
import net.minecraft.network.chat.Component
import java.util.concurrent.ThreadLocalRandom

/**
 * Sphinx Solver: the Sphinx (a Diana mob) asks a question with three choices `   A) <text>`. The answers come from
 * SkyHanni-REPO's `events/Diana` `sphinx_questions` (via [DropLists]); the right choice is highlighted, and a click
 * anywhere in open chat or Auto Answer runs `/sphinxanswer <0-2>` (A is 0, SBO's numbering). Behavior ported from SBO's
 * `sphinx` package (Apache-2.0). Chat, clicks and the tick all run on the client thread.
 */
class SphinxSolverModule private constructor(private val spec: ModuleSettingsSpec.Spec) : Module(
    "Sphinx Solver",
    "Highlights the right answer to the Sphinx's question and answers it with a click anywhere in chat or automatically.",
    Category.EVENTS,
    false,
    *spec.settings.toTypedArray(),
) {
    val clickAnywhere = spec.toggle("clickAnywhere")
    val autoAnswer = spec.toggle("autoAnswer")
    val minDelay = spec.slider("minDelay")
    val maxDelay = spec.slider("maxDelay")

    private val diagnostics = moduleDiagnostics(Category.EVENTS, 8, 100L, 240)
    private var answer: String? = null
    private var askedAt = 0L
    private var afterHeader = false

    /** The right choice of the open question (0 = A), or -1. */
    var choice = -1
        private set
    private var dueAt = 0L

    init {
        group(*spec.groups.toTypedArray())
    }

    override fun onEnable() {
        clear("enable")
        diagnostics.enable("clickAnywhere=${clickAnywhere.value()} autoAnswer=${autoAnswer.value()} delay=${minDelay.intValue()}-${maxDelay.intValue()}")
    }

    override fun onDisable() {
        clear("disable")
        diagnostics.disable()
    }

    override fun onWorldChanged() = clear("world")

    fun tick() {
        if (!isEnabled()) return
        DropLists.get(LIST)
        diagnostics.advance()
        diagnostics.status { "choice=$choice auto=${autoAnswer.value()} dueAt=$dueAt list=${DropLists.get(LIST) != null} suppressedEvents=$it" }
        val now = System.currentTimeMillis()
        if (answer != null && now - askedAt > EXPIRE_MS) clear("expired")
        if (dueAt != 0L && now >= dueAt) send("auto")
    }

    /** Received chat, trimmed and without formatting. */
    fun onChatMessage(content: String) {
        if (!isEnabled()) return
        val questions = DropLists.get(LIST)?.getAsJsonObject("sphinx_questions") ?: return
        read(content, { questions.get(it)?.takeIf { e -> e.isJsonPrimitive }?.asString }, System.currentTimeMillis())
    }

    /** Reads every line of [content]: a known question opens it, the matching choice line sets [choice]. */
    fun read(content: String, questions: (String) -> String?, nowMs: Long) {
        for (raw in content.split('\n')) {
            val line = raw.trim()
            if (line == HEADER) {
                afterHeader = true
                continue
            }
            if (line.startsWith(ANSWERED_RIGHT) || line.startsWith(ANSWERED_WRONG)) {
                clear(line)
                continue
            }
            val known = questions(line)
            if (known != null) {
                clear("question")
                answer = known
                askedAt = nowMs
                diagnostics.event("QUESTION answer=$known")
            } else if (afterHeader && line.isNotEmpty()) {
                diagnostics.event("UNKNOWN_QUESTION text=$line")
            }
            afterHeader = false
            val expected = answer ?: continue
            val index = choiceIndex(line, expected)
            if (index < 0) continue
            choice = index
            diagnostics.event("CHOICE index=$index")
            if (autoAnswer.value()) {
                val low = minOf(minDelay.intValue(), maxDelay.intValue()).toLong()
                val high = maxOf(minDelay.intValue(), maxDelay.intValue()).toLong()
                dueAt = nowMs + ThreadLocalRandom.current().nextLong(low, high + 1)
            }
        }
    }

    /** When the auto answer is due (epoch ms), or 0. */
    fun dueAt(): Long = dueAt

    /** `ChatComponent.addMessage`: the right choice line in green, every other line unchanged. */
    fun style(component: Component): Component {
        if (!isEnabled() || choice < 0) return component
        return DungeonQuizChatStyler.apply(component, "${LETTERS[choice]})", answer, RIGHT_COLOR) ?: component
    }

    /** A mouse click while chat is open; true when it answered the question (the click is then used up). */
    fun onChatClick(button: Int): Boolean {
        if (!isEnabled() || !clickAnywhere.value() || button != 0 || choice < 0) return false
        send("click")
        return true
    }

    private fun send(via: String) {
        val index = choice
        clear("answered")
        if (index < 0) return
        OutgoingChat.send("/sphinxanswer $index")
        diagnostics.event("ANSWER index=$index via=$via")
    }

    private fun clear(why: String) {
        if (answer != null || choice >= 0) diagnostics.event("CLEAR reason=$why")
        answer = null
        choice = -1
        dueAt = 0L
        afterHeader = false
    }

    companion object {
        private const val LIST = "events/Diana"
        private const val HEADER = "Question"
        private const val ANSWERED_RIGHT = "Right answer!"
        private const val ANSWERED_WRONG = "Wrong answer!"
        private const val EXPIRE_MS = 60_000L
        private const val RIGHT_COLOR = 0x55FF55
        private const val LETTERS = "ABC"
        private val CHOICE = Regex("^([ABC])\\) (.+)$")

        @JvmField
        val INSTANCE = SphinxSolverModule(ModuleSettingsSpec.of("Sphinx Solver"))

        /** The choice (A = 0) when [line] (trimmed) is `X) <answer>`, case ignored; else -1. */
        @JvmStatic
        fun choiceIndex(line: String, answer: String): Int {
            val match = CHOICE.matchEntire(line) ?: return -1
            return if (match.groupValues[2].trim().equals(answer.trim(), ignoreCase = true)) LETTERS.indexOf(match.groupValues[1]) else -1
        }
    }
}
