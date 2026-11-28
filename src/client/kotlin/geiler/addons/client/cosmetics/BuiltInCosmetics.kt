package geiler.addons.client.cosmetics

/**
 * Cosmetics given to specific players in the mod itself. They act like hosted pieces: shown while Show Hosted
 * Cosmetics is on, a hosted profile for the same player replaces them, and that player can override or switch off
 * each slot. Keys are lower-case player names.
 */
object BuiltInCosmetics {
    /** Ich_liebe_Pizza1: Pizza on a Stick with the owner's hat size and offsets (config of 2026-11-28), full speed. */
    private val PIZZA = CosmeticPiece(CosmeticStyle.PIZZA_ROD, 0xFF4EFD, 0xFC94FF, 0.93878204f, 0f, 0f, 1f)

    @JvmField
    val LOADOUTS: Map<String, CosmeticLoadout> = mapOf("ich_liebe_pizza1" to CosmeticLoadout.of(listOf(PIZZA)))
}
