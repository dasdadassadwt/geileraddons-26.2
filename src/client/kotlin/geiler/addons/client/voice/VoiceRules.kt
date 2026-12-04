package geiler.addons.client.voice

import java.util.Locale

/** The pure half of Voice Input: the whisper.cpp command and its output as one line of text. */
object VoiceRules {
    private val LANGUAGE = Regex("[a-z]{2,3}|auto")
    private val MARKER_LINE = Regex("""\[[^\]]*]|\([^)]*\)""")

    fun language(setting: String): String = setting.trim().lowercase(Locale.ROOT).takeIf { LANGUAGE.matches(it) } ?: "auto"

    /** Text only: no timestamps (`-nt`), no progress (`-np`). */
    fun command(program: String, model: String, wav: String, language: String): List<String> =
        listOf(program, "-m", model, "-f", wav, "-l", language, "-nt", "-np")

    /** Joins the lines and drops those that are only a noise marker such as `[BLANK_AUDIO]`. */
    fun text(output: String): String = output.lineSequence().map { it.trim() }
        .filter { it.isNotEmpty() && !MARKER_LINE.matches(it) }.joinToString(" ")
}
