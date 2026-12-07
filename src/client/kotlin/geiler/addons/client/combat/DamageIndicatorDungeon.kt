package geiler.addons.client.combat

import geiler.addons.client.combat.DamageIndicatorRules.BossType
import geiler.addons.client.combat.DamageIndicatorRules.Kind

/**
 * Damage Indicator dungeon bosses F1 to F6, after SkyHanni's `MobFinder` (LGPL-2.1, behavior only): boss chat lines open
 * a window in which matching mobs become bosses, with the spawn delays SkyHanni measured. Times are the caller's
 * millisecond clock. One instance per world.
 */
class DamageIndicatorDungeon {
    class Result(val type: BossType, val delayedStartMillis: Long? = null, val ignoreBlocks: Boolean = false, val finalBoss: Boolean = false)

    /** What the finder knows about one dungeon mob. */
    class Mob(
        val id: Int,
        val kind: Kind,
        val name: String,
        val entityName: String,
        val x: Double,
        val y: Double,
        val z: Double,
        val health: Long,
        val invisible: Boolean,
        val isLivid: Boolean,
        val isF3Guardian: Boolean,
    )

    private var bonzo1 = false
    private var bonzo1At = 0L
    private var bonzo2 = false
    private var bonzo2At = 0L
    private var summons = false
    private var summonsAt = 0L
    private val summonsDiedOnce = HashSet<Int>()
    private var scarfPhase = false
    private var scarfAt = 0L
    var guardianShield = false
        private set
    private var guardianShieldAt = 0L
    private var professor = false
    private var professorAt = 0L
    private var professorPrepare = false
    private var professorPrepareAt = 0L
    private var professorGuardian = false
    private var professorGuardianId: Int? = null
    private var giants = false
    private var giantsAt = 0L
    private val giantDelay = HashMap<Int, Pair<Long, BossType>>()
    private var sadan = false
    private var sadanAt = 0L

    /** Set when the Guardian shield phase ends so the module drops the F3 guardian indicators. */
    var removeGuardians = false

    fun handleChat(message: String, now: Long) {
        when (message) {
            "[BOSS] Bonzo: Gratz for making it this far, but I'm basically unbeatable." -> { bonzo1 = true; bonzo1At = now + 11_250 }
            "[BOSS] Bonzo: Oh noes, you got me.. what ever will I do?!" -> bonzo1 = false
            "[BOSS] Bonzo: Oh I'm dead!" -> { bonzo2 = true; bonzo2At = now + 4_200 }
            "[BOSS] Bonzo: Alright, maybe I'm just weak after all.." -> bonzo2 = false
            "[BOSS] Scarf: ARISE, MY CREATIONS!" -> { summons = true; summonsAt = now + 3_500 }
            "[BOSS] Scarf: Those toys are not strong enough I see." -> summons = false
            "[BOSS] Scarf: Don't get too excited though." -> { scarfPhase = true; scarfAt = now + 6_300 }
            "[BOSS] Scarf: Whatever..." -> scarfPhase = false
            "[BOSS] The Professor: I was burdened with terrible news recently..." -> { guardianShield = true; guardianShieldAt = now + 15_400 }
            "[BOSS] The Professor: Oh? You found my Guardians' one weakness?" -> {
                guardianShield = false
                removeGuardians = true
                professor = true
                professorAt = now + 10_300
            }
            "[BOSS] The Professor: I see. You have forced me to use my ultimate technique." -> {
                professor = false
                professorPrepare = true
                professorPrepareAt = now + 10_500
            }
            "[BOSS] The Professor: The process is irreversible, but I'll be stronger than a Wither now!" -> professorGuardian = true
            "[BOSS] The Professor: What?! My Guardian power is unbeatable!" -> professorGuardian = false
            "[BOSS] Sadan: ENOUGH!" -> { giants = true; giantsAt = now + 2_800 }
            "[BOSS] Sadan: You did it. I understand now, you have earned my respect." -> {
                giants = false
                sadan = true
                sadanAt = now + 11_500
            }
            "[BOSS] Sadan: NOOOOOOOOO!!! THIS IS IMPOSSIBLE!!" -> sadan = false
        }
    }

    /** The first guardian entity added after the Professor turns into one. */
    fun onGuardianAdded(id: Int) {
        if (professorGuardian && professorGuardianId == null) {
            professorGuardianId = id
            professorPrepare = false
        }
    }

    /** Ends the guardian shield phase once every guardian is at zero health. */
    fun guardiansDead() {
        guardianShield = false
    }

    /** [floor] is 1 to 6 (master or not); anything else finds nothing. */
    fun find(floor: Int, mob: Mob, now: Long): Result? = when (floor) {
        1 -> when {
            bonzo1 && mob.name == "Bonzo" -> Result(BossType.DUNGEON_F1_BONZO_FIRST, bonzo1At)
            bonzo2 && mob.name == "Bonzo" -> Result(BossType.DUNGEON_F1_BONZO_SECOND, bonzo2At, finalBoss = true)
            else -> null
        }
        2 -> f2(mob)
        3 -> when {
            mob.kind == Kind.GUARDIAN && guardianShield && mob.isF3Guardian ->
                Result(BossType.DUNGEON_F3_GUARDIAN, guardianShieldAt, ignoreBlocks = true)
            professor && mob.name == "The Professor" ->
                Result(BossType.DUNGEON_F3_PROFESSOR_1, professorAt, ignoreBlocks = now - professorAt > 1000)
            professorPrepare && mob.name == "The Professor" ->
                Result(BossType.DUNGEON_F3_PROFESSOR_2, professorPrepareAt, ignoreBlocks = true)
            mob.kind == Kind.GUARDIAN && professorGuardian && mob.id == professorGuardianId ->
                Result(BossType.DUNGEON_F3_PROFESSOR_2, finalBoss = true)
            else -> null
        }
        4 -> if (mob.kind == Kind.GHAST) Result(BossType.DUNGEON_F4_THORN, ignoreBlocks = true, finalBoss = true) else null
        5 -> if (mob.isLivid) Result(BossType.DUNGEON_F5, ignoreBlocks = true, finalBoss = true) else null
        6 -> f6(mob, now)
        else -> null
    }

    private fun f2(mob: Mob): Result? {
        if (mob.kind != Kind.PLAYER) return null
        if (mob.entityName == "Summon ") {
            if (summons && mob.id !in summonsDiedOnce) {
                if (mob.health != 0L) return Result(BossType.DUNGEON_F2_SUMMON, summonsAt)
                summonsDiedOnce.add(mob.id)
            }
            if (scarfPhase) return Result(BossType.DUNGEON_F2_SUMMON, scarfAt)
        }
        if (scarfPhase && mob.entityName == "Scarf ") return Result(BossType.DUNGEON_F2_SCARF, scarfAt, finalBoss = true)
        return null
    }

    private fun f6(mob: Mob, now: Long): Result? {
        if (mob.kind != Kind.GIANT || mob.invisible) return null
        if (giants && mob.y > 68) {
            val (extra, type) = giantDelay.getOrPut(mob.id) { giantSlot(mob.x, mob.z) }
            return Result(type, giantsAt + extra + 5_000, ignoreBlocks = now - giantsAt > extra)
        }
        if (sadan) return Result(BossType.DUNGEON_F6_SADAN, sadanAt, ignoreBlocks = true, finalBoss = true)
        return null
    }

    companion object {
        /** Which F6 giant stands in which corner around (-8, 56), and its extra 0.9 s step of spawn delay. */
        @JvmStatic
        fun giantSlot(x: Double, z: Double): Pair<Long, BossType> {
            val (pos, type) = when {
                x > -8 && z > 56 -> 2 to BossType.DUNGEON_F6_GIANT_3
                x > -8 && z < 56 -> 3 to BossType.DUNGEON_F6_GIANT_4
                x < -8 && z < 56 -> 0 to BossType.DUNGEON_F6_GIANT_1
                x < -8 && z > 56 -> 1 to BossType.DUNGEON_F6_GIANT_2
                else -> 0 to BossType.DUNGEON_F6_GIANT_1
            }
            return 900L * pos to type
        }

        /** F3 guardian maxima (floor and master, with Derpy doubling, and the M3 reinforced guardian). */
        @JvmStatic
        fun isF3GuardianMax(max: Long): Boolean = max in setOf(
            1_000_000L, 1_200_000L, 120_000_000L, 240_000_000L, 140_000_000L, 280_000_000L,
        )
    }
}
