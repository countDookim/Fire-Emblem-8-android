package fe8.game.bm

/**
 * Post-battle popup controller (`src/banim-ekrpopup.c`): `NewEkrPopup`, `CheckEkrPopupEnded`,
 * `DeleteAnimsOnPopup` and the timing of `ProcScr_ekrPopup`. The popups of a fight are shown one
 * after another: the weapon rank gains of the left and right fighter, then their broken weapons.
 *
 * Only the no-popup arm is in a published capture (`ram_trace_prologue_attack_gfx`,
 * `f1982..f1985`). The promotion popups (`ProcScr_ekrPopup2`) are not ported.
 */
public class EkrPopup(
    private val env: Env,
) {
    /** External battle state queried and updated by `EkrPopup`. */
    public interface Env {
        /** `gEkrDistanceType`. */
        public val distanceType: Int

        /** `gBanimFactionPal[pos]` (`0` = blue/player, `1` = red/enemy, `2` = green/NPC). */
        public fun factionPal(pos: Int): Int

        /** `HasBattleUnitGainedWeaponLevel(unit)` for `pos` (`0` = left, `1` = right). */
        public fun hasGainedWeaponLevel(pos: Int): Boolean

        /** `DidBattleUnitBreakWeapon(unit)` for `pos` (`0` = left, `1` = right). */
        public fun didBreakWeapon(pos: Int): Boolean

        /** `gpEkrBattleUnit[pos]->weaponBefore`. */
        public fun weaponBefore(pos: Int): Int

        /** `Sound_SetSEVolume(volume)`. */
        public fun setSeVolume(volume: Int)

        /** Called when `DeleteAnimsOnPopup` ends a live `ProcScr_ekrPopup`. */
        public fun onEndPopupProc(proc: ProcEkrPopup) {}

        /** `DrawBattlePopup` of [item] and its sound (default: nothing). */
        public fun showPopup(kind: Kind, item: Int) {}

        /** `AnimDelete` of the popup's icon and `SpellFx_ClearBG1` (default: nothing). */
        public fun removePopup() {}
    }

    /** What a popup announces. */
    public enum class Kind {
        /** The fighter has reached the next rank with its type of weapon. */
        RANK_UP,

        /** The fighter's weapon has broken. */
        WEAPON_BROKE,
    }

    /** `struct ProcEkrPopup` fields initialized by [newEkrPopup]. */
    public class ProcEkrPopup {
        /** `timer` (+0x2C, s16). */
        public var timer: Int = 0

        /** `lbuff` (+0x4C): left weapon-rank-up item ID or promotion rank index. */
        public var lbuff: Int = 0

        /** `ldebuf` (+0x50): left weapon-broke item ID or second promotion rank index. */
        public var ldebuf: Int = 0

        /** `rbuf` (+0x54): right weapon-rank-up item ID. */
        public var rbuf: Int = 0

        /** `rdebuf` (+0x58): right weapon-broke item ID. */
        public var rdebuf: Int = 0

        /** The popup the script is on, 0 to 3, in the order they are shown. */
        internal var slot: Int = 0

        /** The script's command: the first wait, a draw, a hold or the end. */
        internal var step: Step = Step.WAIT

        internal fun clear() {
            timer = 0
            lbuff = 0
            ldebuf = 0
            rbuf = 0
            rdebuf = 0
            slot = 0
            step = Step.WAIT
        }
    }

    /** The commands of `ProcScr_ekrPopup`, each taking at least one run. */
    internal enum class Step { WAIT, DRAW, HOLD, MARK_END, DONE }

    /** `gpProcEkrPopup`: live popup proc, or `null` when none is active. */
    public var activeProc: ProcEkrPopup? = null
        private set

    /** The proc [newEkrPopup] starts, reused: every fight asks, and most earn no popup. */
    private val pooled = ProcEkrPopup()

    /** `gEkrPopupEnded`: `true` once the popup check or display has finished. */
    public var popupEnded: Boolean = false
        private set

    /**
     * Ported from src/banim-ekrpopup.c: CheckEkrPopupEnded
     *
     * Returns `gEkrPopupEnded == true`.
     */
    public fun checkEkrPopupEnded(): Boolean = popupEnded

    /**
     * Ported from src/banim-ekrpopup.c: DeleteAnimsOnPopup
     *
     * Ends [activeProc] if non-null and clears `gpProcEkrPopup`.
     */
    public fun deleteAnimsOnPopup() {
        val proc = activeProc ?: return
        env.onEndPopupProc(proc)
        activeProc = null
    }

    /**
     * Partially ported from src/banim-ekrpopup.c: NewEkrPopup
     * (unexercised: `gEkrDistanceType == 4` promotion arm).
     *
     * Evaluates left/right blue units for weapon-level gain and weapon break; when none trigger,
     * immediately marks `gEkrPopupEnded = true` and calls [deleteAnimsOnPopup].
     */
    public fun newEkrPopup() {
        if (env.distanceType == DISTANCE_PROMOTION) {
            error("unexercised: EkrPopup promotion arm (distanceType == 4)")
        }
        val proc = pooled
        proc.clear()
        activeProc = proc
        popupEnded = false

        if (env.factionPal(POS_LEFT) == FACTION_ID_BLUE) {
            if (env.hasGainedWeaponLevel(POS_LEFT)) proc.lbuff = env.weaponBefore(POS_LEFT)
            if (env.didBreakWeapon(POS_LEFT)) proc.ldebuf = env.weaponBefore(POS_LEFT)
        }
        if (env.factionPal(POS_RIGHT) == FACTION_ID_BLUE) {
            if (env.hasGainedWeaponLevel(POS_RIGHT)) proc.rbuf = env.weaponBefore(POS_RIGHT)
            if (env.didBreakWeapon(POS_RIGHT)) proc.rdebuf = env.weaponBefore(POS_RIGHT)
        }

        if (proc.lbuff + proc.ldebuf + proc.rbuf + proc.rdebuf == 0) {
            popupEnded = true
            deleteAnimsOnPopup()
        } else {
            env.setSeVolume(SE_VOLUME_DUCKED)
        }
    }

    /**
     * One run of [activeProc]'s `ProcScr_ekrPopup`: 17 runs of wait, then for each of the four
     * popups a run that draws it and runs that hold it, then the end, 17 runs later only after
     * the right fighter's broken weapon. Does not allocate.
     *
     * Spec: `src/banim-ekrpopup.c` (`BattlePopup_Wait16Frames` to `ekrPopup_MarkEnd`).
     */
    public fun run() {
        val proc = activeProc ?: return
        when (proc.step) {
            Step.WAIT -> if (++proc.timer > WAIT_RUNS) proc.step = Step.DRAW
            Step.DRAW -> {
                val item = item(proc)
                if (item != 0) {
                    val broke = proc.slot >= FIRST_BROKE_SLOT
                    env.showPopup(if (broke) Kind.WEAPON_BROKE else Kind.RANK_UP, item)
                    proc.timer = 0
                }
                proc.step = Step.HOLD
            }
            Step.HOLD -> if (item(proc) == 0) {
                nextPopup(proc)
            } else if (++proc.timer >
                if (proc.slot >= FIRST_BROKE_SLOT) BROKE_HOLD else RANK_UP_HOLD
            ) {
                if (proc.slot == LAST_SLOT) proc.timer = 0
                env.removePopup()
                nextPopup(proc)
            }
            Step.MARK_END -> if (++proc.timer > END_RUNS) {
                popupEnded = true
                env.setSeVolume(SE_VOLUME_FULL)
                proc.step = Step.DONE
            }
            Step.DONE -> Unit
        }
    }

    /** The item of the popup [proc] is on, 0 for none. */
    private fun item(proc: ProcEkrPopup): Int = when (proc.slot) {
        0 -> proc.lbuff
        1 -> proc.rbuf
        2 -> proc.ldebuf
        else -> proc.rdebuf
    }

    private fun nextPopup(proc: ProcEkrPopup) {
        if (proc.slot == LAST_SLOT) {
            proc.step = Step.MARK_END
        } else {
            proc.slot++
            proc.step = Step.DRAW
        }
    }

    private companion object {
        const val DISTANCE_PROMOTION: Int = 4
        const val POS_LEFT: Int = 0
        const val POS_RIGHT: Int = 1
        const val FACTION_ID_BLUE: Int = 0
        const val SE_VOLUME_DUCKED: Int = 0x80
        const val SE_VOLUME_FULL: Int = 0x100

        /** Slots 0 and 1 are the rank popups, 2 and 3 the broken weapons. */
        const val FIRST_BROKE_SLOT: Int = 2
        const val LAST_SLOT: Int = 3

        const val WAIT_RUNS: Int = 16
        const val RANK_UP_HOLD: Int = 0x60
        const val BROKE_HOLD: Int = 0x6C
        const val END_RUNS: Int = 0x10
    }
}
