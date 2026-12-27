package fe8.game.bm

/**
 * Green (`FACTION_GREEN = 0x40`) NPC phase helpers (`src/bmunit.c`, `src/bm.c`,
 * `src/phasechangefx.c`, `src/cp_order.c`, `C14-green-p1`).
 */
public class GreenPhase(
    private val units: UnitTable,
    private val playSt: PlaySt,
) {
    /**
     * Ported from src/bmunit.c: CountGreenUnits
     *
     * Counts living green NPC units (`FACTION_GREEN + 1 .. FACTION_GREEN + 0x14`).
     */
    public fun countGreenUnits(): Int {
        var count = 0
        for (i in 1 until 0x15) {
            val id = FACTION_GREEN + i
            if (!units.isValid(id)) continue
            if ((units.state(id) and (US_DEAD or US_NOT_DEPLOYED)) != 0) continue
            count++
        }
        return count
    }

    /**
     * Ported from src/bmunit.c: AreUnitsAllied
     *
     * In FE8, `FACTION_BLUE (0x00)` and `FACTION_GREEN (0x40)` are mutually allied (`(a xor b) & 0x80 == 0`);
     * `FACTION_RED (0x80)` is hostile to both.
     */
    public fun areUnitsAllied(leftId: Int, rightId: Int): Boolean {
        val a = leftId and 0x80
        val b = rightId and 0x80
        return a == b
    }

    /**
     * Partially ported from src/bm.c: BmMain_ChangePhase
     * (unexercised: turn-increment cleanup hooks stay outside this helper).
     */
    public fun changePhase() {
        when (playSt.faction) {
            FACTION_BLUE -> {
                playSt.faction = FACTION_RED
            }
            FACTION_RED -> {
                playSt.faction = FACTION_GREEN
            }
            FACTION_GREEN -> {
                playSt.faction = FACTION_BLUE
                if (playSt.chapterTurnNumber < 999) {
                    playSt.chapterTurnNumber++
                }
            }
            else -> playSt.faction = FACTION_BLUE
        }
    }

    /**
     * Ported from src/phasechangefx.c: PhaseIntro_InitGraphics
     *
     * Returns the phase-banner palette/graphic index (`0` blue, `1` red, `2` green).
     */
    public fun phaseIntroBannerIndex(faction: Int): Int = when (faction) {
        FACTION_BLUE -> 0
        FACTION_RED -> 1
        FACTION_GREEN -> 2
        else -> 0
    }

    /**
     * Ported from src/cp_order.c: BuildAiUnitList
     *
     * Collects active unit IDs belonging to [playSt.faction] into [outIds] and returns the count.
     */
    public fun buildAiUnitList(outIds: IntArray): Int {
        var count = 0
        val maxSlots = when (playSt.faction) {
            FACTION_BLUE -> 0x3E
            FACTION_GREEN -> 0x14
            else -> 0x32
        }
        for (i in 1..maxSlots) {
            val id = playSt.faction + i
            if (!units.isValid(id)) continue
            if ((units.state(id) and (US_DEAD or US_UNSELECTABLE or US_NOT_DEPLOYED or US_RESCUED)) != 0) {
                continue
            }
            if (count < outIds.size) {
                outIds[count] = id
            }
            count++
        }
        return count
    }

    /** Constants for `GreenPhase`. */
    public companion object {
        /** `FACTION_BLUE`. */
        public const val FACTION_BLUE: Int = 0x00

        /** `FACTION_GREEN`. */
        public const val FACTION_GREEN: Int = 0x40

        /** `FACTION_RED`. */
        public const val FACTION_RED: Int = 0x80

        private const val US_UNSELECTABLE: Int = 0x02
        private const val US_DEAD: Int = 0x04
        private const val US_NOT_DEPLOYED: Int = 0x08
        private const val US_RESCUED: Int = 0x20
    }
}
