package fe8.game.bm

/**
 * Post-battle popup controller (`src/banim-ekrpopup.c`): `NewEkrPopup`, `CheckEkrPopupEnded`,
 * and `DeleteAnimsOnPopup`.
 *
 * Only the non-promotion, no-popup arm is exercised by `ram_trace_prologue_attack_gfx` (`BA-cap1`,
 * `f1982..f1985`). Weapon-break, weapon-rank-up, and promotion popup arms remain unverified until
 * a capture triggers them.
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
    }

    /** `gpProcEkrPopup`: live popup proc, or `null` when none is active. */
    public var activeProc: ProcEkrPopup? = null
        private set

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
     * (unexercised: `gEkrDistanceType == 4` promotion arm and non-zero weapon-break / rank-up
     * popup arm).
     *
     * Evaluates left/right blue units for weapon-level gain and weapon break; when none trigger,
     * immediately marks `gEkrPopupEnded = true` and calls [deleteAnimsOnPopup].
     */
    public fun newEkrPopup() {
        if (env.distanceType == DISTANCE_PROMOTION) {
            error("unexercised: EkrPopup promotion arm (distanceType == 4)")
        }
        val proc = ProcEkrPopup()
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

    private companion object {
        const val DISTANCE_PROMOTION: Int = 4
        const val POS_LEFT: Int = 0
        const val POS_RIGHT: Int = 1
        const val FACTION_ID_BLUE: Int = 0
        const val SE_VOLUME_DUCKED: Int = 0x80
    }
}
