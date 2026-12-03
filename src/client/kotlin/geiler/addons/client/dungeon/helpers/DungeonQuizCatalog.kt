package geiler.addons.client.dungeon.helpers

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import geiler.addons.client.utility.JavaStringSemantics
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.ArrayList
import java.util.HashMap
import java.util.HashSet

/** Java-callable boundary for the bounded Quiz catalog loader. */
object DungeonQuizCatalog {
        private val bundledCatalog: CatalogResult = DungeonQuizCatalog.loadBundled()

    @JvmStatic
    fun bundled(): CatalogResult = bundledCatalog

    @ConsistentCopyVisibility
    data class Match private constructor(
        private val sourceQuestionValue: String?,
        private val answersValue: List<String>,
    ) {
        fun sourceQuestion(): String? = sourceQuestionValue
        fun answers(): List<String> = answersValue

        companion object {
            @JvmStatic
            fun of(
                sourceQuestion: String?,
                answers: List<String>?,
            ): Match = Match(
                sourceQuestion,
                if (answers == null) java.util.List.of() else java.util.List.copyOf(answers),
            )
        }
    }

    @ConsistentCopyVisibility
    data class CatalogResult private constructor(
        private val availableValue: Boolean,
        private val entriesValue: Map<String, List<String>>,
        private val sourceQuestionsValue: Map<String, String>,
        private val conflictingKeysValue: Int,
        private val reasonValue: String,
    ) {
        fun available(): Boolean = availableValue
        fun entries(): Map<String, List<String>> = entriesValue
        fun sourceQuestions(): Map<String, String> = sourceQuestionsValue
        fun conflictingKeys(): Int = conflictingKeysValue
        fun reason(): String = reasonValue
        fun match(question: String?): Match? = DungeonQuizCatalog.match(this, question)

        companion object {
            @JvmStatic
            fun of(
                available: Boolean,
                entries: Map<String, List<String>>?,
                sourceQuestions: Map<String, String>?,
                conflictingKeys: Int,
                reason: String?,
            ): CatalogResult = CatalogResult(
                available,
                if (entries == null) java.util.Map.of() else java.util.Map.copyOf(entries),
                if (sourceQuestions == null) java.util.Map.of() else java.util.Map.copyOf(sourceQuestions),
                conflictingKeys,
                reason ?: "",
            )
        }
    }

    private const val RESOURCE = "/data/dungeon-quiz-answers.json"
    private const val MAX_BYTES = 16 * 1024
    private const val MAX_ENTRIES = 64
    private const val MAX_ANSWERS_PER_ENTRY = 12

    fun loadBundled(): DungeonQuizCatalog.CatalogResult {
        try {
            val input = DungeonQuizCatalog::class.java.getResourceAsStream(RESOURCE)
                ?: return unavailable("licensed Quiz answer catalog is missing")
            input.use {
                val bytes = it.readNBytes(MAX_BYTES + 1)
                if (bytes.isEmpty() || bytes.size > MAX_BYTES)
                    return unavailable("Quiz answer catalog is empty or exceeds its size limit")
                return parse(String(bytes, StandardCharsets.UTF_8))
            }
        } catch (error: IOException) {
            return unavailable(error.message ?: error.javaClass.simpleName)
        } catch (error: RuntimeException) {
            return unavailable(error.message ?: error.javaClass.simpleName)
        }
    }

    @JvmStatic
    fun parse(json: String?): DungeonQuizCatalog.CatalogResult {
        if (json == null || json.all { Character.isWhitespace(it) } || json.length > MAX_BYTES)
            return unavailable("Quiz answer catalog is empty or exceeds its size limit")
        try {
            val rootElement = JsonParser.parseString(json)
            if (!rootElement.isJsonObject) return unavailable("Quiz answer catalog root is not an object")
            val root = rootElement.asJsonObject
            if (root.size() == 0 || root.size() > MAX_ENTRIES)
                return unavailable("Quiz answer entry count is outside its supported range")
            val entries = HashMap<String, List<String>>()
            val sourceQuestions = HashMap<String, String>()
            val conflicts = HashSet<String>()
            for (entry in root.entrySet()) {
                val question = JavaStringSemantics.stripOrNull(entry.key) ?: ""
                val normalized = DungeonQuizRules.normalize(question)
                val value = entry.value
                if (question.isEmpty() || question.length > 180 || normalized.isEmpty() ||
                    value == null || !value.isJsonArray
                ) return unavailable("Quiz answer catalog contains an invalid question")
                val answerArray: JsonArray = value.asJsonArray
                if (answerArray.size() == 0 || answerArray.size() > MAX_ANSWERS_PER_ENTRY)
                    return unavailable("Quiz answer catalog contains an invalid answer list")
                val answers = ArrayList<String>(answerArray.size())
                for (answerElement: JsonElement in answerArray) {
                    if (!answerElement.isJsonPrimitive || !answerElement.asJsonPrimitive.isString)
                        return unavailable("Quiz answer catalog contains a non-text answer")
                    val answer = JavaStringSemantics.strip(answerElement.asString)
                    if (answer.isEmpty() || answer.length > 120)
                        return unavailable("Quiz answer catalog contains an invalid answer")
                    if (!answers.contains(answer)) answers.add(answer)
                }
                val immutableAnswers = java.util.List.copyOf(answers)
                val previous = entries.putIfAbsent(normalized, immutableAnswers)
                if (previous != null && previous != immutableAnswers) conflicts.add(normalized)
                sourceQuestions.putIfAbsent(normalized, question)
            }
            for (conflict in conflicts) entries.remove(conflict)
            return DungeonQuizCatalog.CatalogResult.of(true, entries, sourceQuestions, conflicts.size, "")
        } catch (error: RuntimeException) {
            return unavailable(error.message ?: error.javaClass.simpleName)
        }
    }

    fun match(catalog: DungeonQuizCatalog.CatalogResult, question: String?): DungeonQuizCatalog.Match? {
        if (!catalog.available() || question == null) return null
        val normalized = DungeonQuizRules.normalize(question)
        var bestKey: String? = null
        for (key in catalog.entries().keys) {
            if (!normalized.contains(key)) continue
            val previousKey = bestKey
            if (previousKey == null || key.length > previousKey.length) {
                bestKey = key
            } else if (key.length == previousKey.length && catalog.entries()[key] != catalog.entries()[previousKey]) {
                return null
            }
        }
        val selected = bestKey ?: return null
        return DungeonQuizCatalog.Match.of(
            catalog.sourceQuestions().getOrDefault(selected, selected),
            catalog.entries()[selected],
        )
    }

    private fun unavailable(reason: String): DungeonQuizCatalog.CatalogResult =
        DungeonQuizCatalog.CatalogResult.of(false, java.util.Map.of(), java.util.Map.of(), 0, reason)

}
