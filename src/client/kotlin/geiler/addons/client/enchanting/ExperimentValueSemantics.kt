package geiler.addons.client.enchanting

/** Value semantics shared by Kotlin replacements for normalized Java records. */
internal object ExperimentValueSemantics {
    /** Java String.trim(): removes only characters at or below U+0020; null becomes null. */
    fun trimOrNull(value: String?): String? = value?.trim { it <= ' ' }

    /** [trimOrNull], with a blank result mapped to null. */
    fun trimToNull(value: String?): String? = trimOrNull(value)?.ifEmpty { null }
}
