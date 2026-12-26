package geiler.addons.client.enchanting

/** Short card captions for the Superpairs board, where a full item name never fits. Free of Minecraft types. */
object SuperpairsLabels {
    // "33k Enchanting Exp" -> "33k": the amount is all the card needs.
    private val EXP_AMOUNT = Regex("""^\+?(\d[\d.,]*\s?[kKmMbB]?)\s+(?:Enchanting\s+)?(?:Exp|XP|Experience)\b.*$""")
    private val WHOLE_NAMES = mapOf(
        "enchanted golden apple" to "Ench Apple",
        "instant find" to "Inst Find",
    )
    // Applied word by word; an empty value drops the word ("Titanic Experience Bottle" -> "Titanic XP").
    private val WORDS = mapOf(
        "experience" to "XP",
        "bottle" to "",
        "enchanted" to "Ench",
        "enchanting" to "Ench",
        "ultimate" to "Ult",
        "instant" to "Inst",
        "golden" to "Gold",
    )

    @JvmStatic
    fun isExpAmount(name: String): Boolean = EXP_AMOUNT.matches(name.trim())

    /** [fits] says whether a caption is narrow enough; the result is cut without an ellipsis if nothing shorter fits. */
    @JvmStatic
    fun shorten(name: String, fits: (String) -> Boolean): String {
        val plain = name.trim()
        if (plain.isEmpty()) return ""
        EXP_AMOUNT.matchEntire(plain)?.let { return it.groupValues[1].trim() }
        WHOLE_NAMES[plain.lowercase(java.util.Locale.ROOT)]?.let { return it }
        if (fits(plain)) return plain
        val words = plain.split(Regex("\\s+")).mapNotNull { word ->
            val replacement = WORDS[word.lowercase(java.util.Locale.ROOT)] ?: word
            replacement.ifEmpty { null }
        }
        var result = words.joinToString(" ")
        while (result.length > 1 && !fits(result)) result = result.dropLast(1).trimEnd()
        return result
    }
}
