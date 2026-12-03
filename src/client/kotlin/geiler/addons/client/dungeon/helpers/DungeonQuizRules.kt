package geiler.addons.client.dungeon.helpers

import geiler.addons.client.utility.JavaStringSemantics
import java.util.Locale
import kotlin.jvm.JvmRecord
import kotlin.jvm.JvmStatic
import kotlin.jvm.JvmSuppressWildcards

/** Java-compatible facade for the pure Kotlin Quiz matching rules. */
@JvmSuppressWildcards
object DungeonQuizRules {
    @JvmRecord
    data class ConfirmedOption(val marker: String?, val answer: String?) {
        override fun toString(): String = "ConfirmedOption[marker=$marker, answer=$answer]"
    }

    private const val ORUO_PREFIX = "[STATUE] Oruo the Omniscient: "

    /** What Oruo says to open the quiz, at two questions left and at the last question (the tracker's stage lines). */
    private val STAGE_BODIES = listOf(
        "I am Oruo the Omniscient. I have lived many lives. I have learned all there is to know.",
        "2 questions left... Then you will have proven your worth to me!",
        "One more question!",
    )

    /** [STAGE_BODIES] as full normalized chat lines, in order. */
    @JvmStatic
    fun stageLines(): List<String> = STAGE_BODIES.map { normalize(ORUO_PREFIX + it) }
    private const val SKYBLOCK_EPOCH_START_SECONDS = 1_560_276_000L
    private const val SKYBLOCK_YEAR_SECONDS = 446_400L

    @JvmStatic
    fun observedQuestion(rawLine: String?, inDungeon: Boolean, inPuzzleRoom: Boolean, conversationActive: Boolean): String? {
        if (!inDungeon || rawLine == null) return null
        val line = JavaStringSemantics.trim(stripFormatting(rawLine))
        if (line.isEmpty()) return null
        val explicitOruo = line.regionMatches(0, ORUO_PREFIX, 0, ORUO_PREFIX.length, ignoreCase = true)
        if (!inPuzzleRoom && !explicitOruo) return null
        val body = if (explicitOruo) {
            JavaStringSemantics.trim(line.substring(ORUO_PREFIX.length))
        } else {
            line
        }
        if (isSkyblockYearQuestion(body)) return body
        val match = DungeonQuizCatalog.bundled().match(body)
        return match?.sourceQuestion()
    }

    fun isQuestionHeader(rawLine: String?): Boolean =
        rawLine != null && normalize(rawLine).matches(QUESTION_HEADER)

    fun visibleLine(rawLine: String?): String = JavaStringSemantics.trim(stripFormatting(rawLine))

    @JvmStatic
    fun acceptedAnswers(question: String?, epochSeconds: Long): List<String> {
        if (isSkyblockYearQuestion(question)) {
            val year = Math.floorDiv(epochSeconds - SKYBLOCK_EPOCH_START_SECONDS, SKYBLOCK_YEAR_SECONDS) + 1L
            return java.util.List.of("Year $year")
        }
        val match = DungeonQuizCatalog.bundled().match(question)
        return match?.answers() ?: java.util.List.of()
    }

    @JvmStatic
    fun parseConfirmedOption(rawLine: String?, acceptedAnswers: List<String?>?): DungeonQuizRules.ConfirmedOption? {
        if (rawLine == null || acceptedAnswers.isNullOrEmpty()) return null
        val line = JavaStringSemantics.trim(stripFormatting(rawLine))
        if (line.length < 2) return null
        val marker = line.substring(0, 1)
        if (marker != "ⓐ" && marker != "ⓑ" && marker != "ⓒ") return null
        val answer = acceptedAnswers.asSequence()
            .filterNotNull()
            .filter { !JavaStringSemantics.isBlank(it) && line.endsWith(it) }
            .maxWithOrNull(compareBy<String> { it.length })
            ?: return null
        return DungeonQuizRules.ConfirmedOption(marker, answer)
    }

    @JvmStatic
    fun isOruoStageMessage(rawLine: String?): Boolean {
        val body = oruoBody(rawLine) ?: return false
        val normalized = normalize(body)
        return STAGE_BODIES.any { normalized == normalize(it) }
    }

    @JvmStatic
    fun isOruoCorrectAnswer(rawLine: String?): Boolean {
        val body = oruoBody(rawLine) ?: return false
        return normalize(body).matches(ORUO_CORRECT)
    }

    @JvmStatic
    fun isOruoFinalAnswer(rawLine: String?): Boolean {
        val body = oruoBody(rawLine) ?: return false
        return normalize(body).matches(ORUO_FINAL)
    }

    @JvmStatic
    fun resolveExactAnswer(question: String?, facts: Map<String, String?>?): String? {
        val key = normalize(question)
        if (key.isEmpty() || facts.isNullOrEmpty()) return null
        var resolved: String? = null
        var matched = false
        for ((factQuestion, rawAnswer) in facts) {
            if (key != normalize(factQuestion)) continue
            val answer = JavaStringSemantics.trimOrNull(rawAnswer).orEmpty()
            if (answer.isEmpty()) continue
            if (matched && resolved != answer) return null
            resolved = answer
            matched = true
        }
        return if (matched) resolved else null
    }

    @JvmStatic
    fun resolveBossStatus(question: String?): String? {
        val match = DungeonQuizCatalog.bundled().match(question)
        return if (match == null || match.answers().size != 1) null else match.answers().get(0)
    }

    @JvmStatic
    fun normalize(value: String?): String = stripFormatting(value ?: "")
        .lowercase(Locale.ROOT)
        .replace(NON_QUIZ_CHAR, " ")
        .replace(WHITESPACE_RUN, " ")
        .let(JavaStringSemantics::trim)

    private fun isSkyblockYearQuestion(question: String?): Boolean =
        normalize(question) == "what skyblock year is it"

    private fun oruoBody(rawLine: String?): String? {
        if (rawLine == null) return null
        val line = JavaStringSemantics.trim(stripFormatting(rawLine))
        return if (line.regionMatches(0, ORUO_PREFIX, 0, ORUO_PREFIX.length, ignoreCase = true)) {
            JavaStringSemantics.trim(line.substring(ORUO_PREFIX.length))
        } else {
            null
        }
    }

    private fun stripFormatting(value: String?): String =
        value?.replace(FORMATTING_CODE, "") ?: ""

}

internal fun DungeonQuizRules.ConfirmedOption.marker(): String? = marker
internal fun DungeonQuizRules.ConfirmedOption.answer(): String? = answer

private val QUESTION_HEADER = Regex("question [0-9]+")
private val ORUO_CORRECT = Regex(".+ answered question [0-9]+ correctly")
private val ORUO_FINAL = Regex(".+ answered the final question correctly")
private val NON_QUIZ_CHAR = Regex("[^a-z0-9 ]")
private val WHITESPACE_RUN = Regex("\\s+")
private val FORMATTING_CODE = Regex("(?i)§[0-9A-FK-OR]")
