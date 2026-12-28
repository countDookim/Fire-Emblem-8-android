package fe8.game.bm

/**
 * Green (`FACTION_GREEN = 0x40`) NPC phase helpers (`src/bmunit.c`, `src/bmphase.c`, `src/bm.c`,
 * `src/phasechangefx.c`, `src/cp_order.c`, `C14-green-p1`).
 */
public class GreenPhase(
    private val units: UnitTable,
    private val playSt: PlaySt,
) {
    /** Hooks for phase-change and AI-priority callbacks outside `GreenPhase`. */
    public class Hooks {
        /** `ClearActiveFactionGrayedStates()`. */
        public var clearActiveFactionGrayedStates: () -> Unit = {}

        /** `RefreshUnitSprites()`. */
        public var refreshUnitSprites: () -> Unit = {}

        /** `RunPhaseSwitchEvents()`. */
        public var runPhaseSwitchEvents: () -> Boolean = { false }

        /** `GetUnitAiPriority(unitId)`. */
        public var getUnitAiPriority: (unitId: Int) -> Int = { 0 }
    }

    /** Replaceable hooks for subsystems outside this file. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/bmunit.c: CountGreenUnits
     *
     * Counts living green NPC units (`0x41 .. 0x7F`), skipping only `US_DEAD`.
     */
    public fun countGreenUnits(): Int {
        var count = 0
        for (i in 0x41 until 0x80) {
            if (!units.isValid(i)) continue
            if ((units.state(i) and US_DEAD) != 0) continue
            count++
        }
        return count
    }

    /**
     * Ported from src/bmphase.c: AreUnitsAllied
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
     * Ported from src/bmphase.c: SwitchPhases
     *
     * Rotates `gPlaySt.faction` (`BLUE -> RED -> GREEN -> BLUE`) and increments `chapterTurnNumber`
     * when wrapping from `FACTION_GREEN` back to `FACTION_BLUE`.
     */
    public fun switchPhases() {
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
     * Ported from src/bm.c: BmMain_ChangePhase
     *
     * Calls `ClearActiveFactionGrayedStates`, `RefreshUnitSprites`, `SwitchPhases`, and returns
     * `!RunPhaseSwitchEvents()`.
     */
    public fun changePhase(): Boolean {
        hooks.clearActiveFactionGrayedStates()
        hooks.refreshUnitSprites()
        switchPhases()
        return !hooks.runPhaseSwitchEvents()
    }

    /**
     * Transcribed from src/phasechangefx.c: PhaseIntro_InitGraphics
     * (not verified: returns banner index only; graphics decompression and palette setup not ported).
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
     * Collects active unit IDs belonging to [playSt.faction] into [outIds] (and optional
     * priorities from [Hooks.getUnitAiPriority] into [outPriorities]) and returns the count.
     */
    public fun buildAiUnitList(outIds: IntArray, outPriorities: IntArray? = null): Int {
        var count = 0
        val maxSlots = when (playSt.faction ushr 6) {
            0 -> 62
            1 -> 20
            else -> 50
        }
        for (i in 0 until maxSlots) {
            val id = playSt.faction + i + 1
            if (!units.isValid(id)) continue
            val statusIndex = units.bytes[units.unitOffset(id) + OFF_STATUS].toInt() and 0x0F
            if (statusIndex == UNIT_STATUS_SLEEP) continue
            if (statusIndex == UNIT_STATUS_BERSERK) continue
            if ((units.state(id) and (US_HIDDEN or US_UNSELECTABLE or US_DEAD or US_RESCUED or US_HAS_MOVED_AI)) != 0) {
                continue
            }
            if (count < outIds.size) {
                outIds[count] = id
            }
            val prio = hooks.getUnitAiPriority(id)
            if (outPriorities != null && count < outPriorities.size) {
                outPriorities[count] = prio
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

        /** `UNIT_STATUS_SLEEP`. */
        public const val UNIT_STATUS_SLEEP: Int = 2

        /** `UNIT_STATUS_BERSERK`. */
        public const val UNIT_STATUS_BERSERK: Int = 4

        private const val US_HIDDEN: Int = 0x01
        private const val US_UNSELECTABLE: Int = 0x02
        private const val US_DEAD: Int = 0x04
        private const val US_RESCUED: Int = 0x20
        private const val US_HAS_MOVED_AI: Int = 0x0400

        private const val OFF_STATUS: Int = 0x30
    }
}
