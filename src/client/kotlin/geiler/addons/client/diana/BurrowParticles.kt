package geiler.addons.client.diana

import kotlin.math.roundToInt

/**
 * Griffin burrow particle signatures (facts from SBO `ParticleTypes` and SkyHanni `GriffinBurrowParticleFinder`): the
 * particle type, count, speed and spread tell the burrow's kind. Spreads compare at 2 decimals.
 */
object BurrowParticles {
    enum class Kind(val label: String) {
        START("Start"),
        MOB("Mob"),
        TREASURE("Treasure"),

        /** Enchant over every burrow: proves a burrow is there before its kind is known. */
        FOOTPRINT("Burrow"),

        /** Crit 1 spread half a block around a burrow: only adds to a burrow already found. */
        FOOTSTEP("Burrow");

        val typed: Boolean get() = this == START || this == MOB || this == TREASURE
    }

    /** The burrow particle kind, or null; [type] is the particle type's registry path (`crit`, `enchant`, ...). */
    @JvmStatic
    fun classify(type: String, count: Int, speed: Float, dx: Float, dy: Float, dz: Float): Kind? {
        val x = hundredths(dx)
        val y = hundredths(dy)
        val z = hundredths(dz)
        return when (type) {
            "enchanted_hit" -> if (count == 4 && speed == 0.01f && x == 50 && y == 10 && z == 50) Kind.START else null
            "crit" -> when {
                count == 3 && speed == 0.01f && x == 50 && y == 10 && z == 50 -> Kind.MOB
                count == 1 && speed == 0f && x == 5 && y == 0 && z == 5 -> Kind.FOOTSTEP
                else -> null
            }
            "dripping_lava" -> if (count == 2 && speed == 0.01f && x == 35 && y == 10 && z == 35) Kind.TREASURE else null
            "enchant" -> if (count == 5 && speed == 0.05f && x == 50 && y == 40 && z == 50) Kind.FOOTPRINT else null
            else -> null
        }
    }

    private fun hundredths(value: Float): Int = (value * 100f).roundToInt()
}
