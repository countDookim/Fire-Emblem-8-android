package fe8.game.bm

/**
 * Battle-animation level-up scroll-in, stat-by-stat increment loop, and HBlank setup functions
 * from `src/banim-ekrlvup.c`: `EkrLvup_DrawPreLevelValue`, `EkrLvup_PutWindowOnScreen`,
 * `EkrLvup_PrepareApGfx`, `EkrLvup_DrawNewLevel`, `EkrLvup_DrawUpdatedStatus`,
 * `EkrLvup_InitCounterForMainAnim`, `EkrLvup_MainAnime`, and `EkrLvup_SetHBlank`.
 */
public object EkrLevelUpMain {
    /** `EKR_LVUP_UI_BASE` (`0x18` = 24). */
    public const val EKR_LVUP_UI_BASE: Int = 0x18

    /** `EKRLVUP_STAT_HP`. */
    public const val EKRLVUP_STAT_HP: Int = 0

    /** `EKRLVUP_STAT_MAX`. */
    public const val EKRLVUP_STAT_MAX: Int = 8

    /** `SONG_2CD` level-increment SFX ID. */
    public const val SONG_LEVEL_TICK: Int = 0x2CD

    /** `SONG_76` stat-gain SFX ID. */
    public const val SONG_STAT_UP: Int = 0x76

    /** `sEfxLvupPartsPos[8]` tilemap offsets inside `gBG2TilemapBuffer`. */
    public val PARTS_POS: IntArray = intArrayOf(
        0x142, 0x182, 0x1C2, 0x202,
        0x14A, 0x18A, 0x1CA, 0x20A,
    )

    /** Mutable state for the main animation callbacks of `ProcScr_EkrLevelup`. */
    public class ProcState(
        /** `proc->is_promotion`. */
        public var isPromotion: Boolean = false,
        /** `proc->timer`. */
        public var timer: Int = 0,
        /** `proc->index`. */
        public var index: Int = 0,
        /** `proc->unk_44`. */
        public var unk44: Int = 0,
        /** `proc->unk_48`. */
        public var unk48: Int = 0,
        /** `proc->unk_4C`. */
        public var unk4C: Int = 0,
        /** `proc->unk_50`. */
        public var unk50: Int = 0,
        /** True once the current callback calls `Proc_Break(proc)`. */
        public var broken: Boolean = false,
    )

    /** Platform hooks for `EkrLevelUpMain`. */
    public interface Env {
        /** `gEkrLvupPreLevel`. */
        public var preLevel: Int

        /** `gEkrLvupPostLevel`. */
        public val postLevel: Int

        /** `gEkrLvupBaseStatus[index]`. */
        public fun baseStatus(index: Int): Int

        /** Sets `gEkrLvupBaseStatus[index]`. */
        public fun setBaseStatus(index: Int, value: Int)

        /** `gEkrLvupPostStatus[index]`. */
        public fun postStatus(index: Int): Int

        /** Clears/draws `gEkrLvupPreLevel` at BG2 tile `(13, 7)`. */
        public fun drawLevelValue(value: Int, tileX: Int, tileY: Int)

        /** Clears/draws `gEkrLvupBaseStatus[index]` at BG2 offset `3 + sEfxLvupPartsPos[index]`. */
        public fun drawStatValue(index: Int, value: Int)

        /** Updates `gEkrLvupScrollPos1` and `gEkrLvupScrollPos2`. */
        public fun setScrollPositions(pos1: Int, pos2: Int)

        /** Updates `gFaces[0]->yPos`. */
        public fun setFaceYPos(yPos: Int)

        /** Copies `gEfxPal -> PAL_BG(0)`, runs `EfxPalBlackInOut` on `(2,4)` and `(0x13,0xC)`. */
        public fun applyWindowFadePalette(ref: Int)

        /** `NewEkrLvupApfx(0xA0, 1)`. */
        public fun newEkrLvupApfx(oamBase: Int, palBank: Int)

        /** Clears `gUnknown_020200B8[0..7]`. */
        public fun clearStatApFlags()

        /** `BanimDrawStatupAp(oamBase, palBank, x, y, index, diff)`. */
        public fun drawStatupAp(
            oamBase: Int,
            palBank: Int,
            x: Int,
            y: Int,
            index: Int,
            diff: Int,
        )

        /** `EfxPlaySE(songId, vol)` + `M4aPlayWithPostionCtrl(songId, x, flag)`. */
        public fun playLvupSfx(songId: Int, volume: Int, x: Int)

        /** Updates `gBanimMaxHP[1] = maxHp` and `gEkrGaugeHpBak[1] = -1`. */
        public fun updateRightMaxHpGauge(maxHp: Int)

        /** `EkrLvupApfxEndEach()`. */
        public fun endEachLvupApfx()

        /** `SetPrimaryHBlankHandler(EkrLvupHBlank)`. */
        public fun setPrimaryHBlankHandler()

        /** Replaces `gpProcEfxPartsofScroll` (promotion path). */
        public fun restartPartsofScroll() {}
    }

    private fun clamp(value: Int, min: Int, max: Int): Int =
        when {
            value < min -> min
            value > max -> max
            else -> value
        }

    private fun lerp(a: Int, b: Int, cur: Int, max: Int): Int = a + ((b - a) * cur) / max

    /**
     * Ported from src/banim-ekrlvup.c: EkrLvup_DrawPreLevelValue
     *
     * Draws `gEkrLvupPreLevel` right-aligned at BG2 tile `(13, 7)`.
     */
    public fun ekrLvupDrawPreLevelValue(env: Env) {
        env.drawLevelValue(env.preLevel, 13, 7)
    }

    /**
     * Ported from src/banim-ekrlvup.c: EkrLvup_PutWindowOnScreen
     *
     * Slides the level-up box and portrait face in while fading BG rows `2..5` and `19..30`
     * over `0x15` frames (`timer` `0..0x14`).
     */
    public fun ekrLvupPutWindowOnScreen(env: Env, proc: ProcState) {
        val a = clamp(proc.unk44++, 0, 8)
        val b = clamp(proc.unk48++, 0, 8)
        val c = clamp(proc.unk4C++, 0, 8)
        val d = clamp(proc.unk50++, 0, 8)

        val pos = lerp(-EKR_LVUP_UI_BASE, 0, a, 8)
        val pal = lerp(0, 8, b, 8)

        env.setScrollPositions(
            lerp(0x90, 0, c, 8),
            lerp(0x90, 0, d, 8),
        )
        env.setFaceYPos(EKR_LVUP_UI_BASE - pos)
        env.applyWindowFadePalette(pal)

        if (++proc.timer > 0x14) {
            proc.timer = 0
            proc.broken = true
        }
    }

    /**
     * Ported from src/banim-ekrlvup.c: EkrLvup_PrepareApGfx
     *
     * Spawns `ProcScr_EkrLvupApfx` (`0xA0`, bank `1`) and clears `gUnknown_020200B8[0..7]`.
     */
    public fun ekrLvupPrepareApGfx(env: Env, proc: ProcState) {
        env.newEkrLvupApfx(0xA0, 1)
        env.clearStatApFlags()
        proc.broken = true
    }

    /**
     * Partially ported from src/banim-ekrlvup.c: EkrLvup_DrawNewLevel
     * (unexercised: `is_promotion == true` arm).
     *
     * Draws the level-up AP at `(0x84, 0x3C)`, updates `gEkrLvupPreLevel = gEkrLvupPostLevel`,
     * redraws the level value, and plays `SONG_2CD`.
     */
    public fun ekrLvupDrawNewLevel(env: Env, proc: ProcState) {
        if (!proc.isPromotion) {
            proc.timer = 0
            env.drawStatupAp(0xA0, 1, 0x84, 0x3C, 0, 0)
            env.preLevel = env.postLevel
            ekrLvupDrawPreLevelValue(env)
            env.playLvupSfx(SONG_LEVEL_TICK, 0x100, 0x38)
            proc.broken = true
        } else {
            env.restartPartsofScroll()
            proc.timer = 0
            proc.index = 0
            proc.broken = true
        }
    }

    /**
     * Ported from src/banim-ekrlvup.c: EkrLvup_DrawUpdatedStatus
     *
     * Redraws the stat value at `index` from `gEkrLvupBaseStatus[index]`.
     */
    public fun ekrLvupDrawUpdatedStatus(env: Env, index: Int) {
        env.drawStatValue(index, env.baseStatus(index))
    }

    /**
     * Partially ported from src/banim-ekrlvup.c: EkrLvup_InitCounterForMainAnim
     * (unexercised: `is_promotion == true` arm).
     *
     * Matches the original C quirk (`if (++proc->timer < 0x1E)` immediately resets and breaks).
     */
    public fun ekrLvupInitCounterForMainAnim(proc: ProcState) {
        if (proc.isPromotion) {
            proc.broken = true
            return
        }
        if (++proc.timer < 0x1E) {
            proc.timer = 0
            proc.index = 0
            proc.broken = true
        }
    }

    /**
     * Ported from src/banim-ekrlvup.c: EkrLvup_MainAnime
     *
     * Every `0x14` ticks, advances `proc.index` to the next stat with a non-zero delta,
     * updates the stat display, plays `SONG_76`, spawns its stat-up AP, and syncs HP gauge
     * when `index == EKRLVUP_STAT_HP`. Breaks once `proc.index == EKRLVUP_STAT_MAX`.
     */
    public fun ekrLvupMainAnime(env: Env, proc: ProcState) {
        if (++proc.timer == 0x14) {
            proc.timer = 0
            while (proc.index != EKRLVUP_STAT_MAX) {
                val idx = proc.index
                val base = env.baseStatus(idx)
                val diff = env.postStatus(idx) - base
                if (diff != 0) {
                    env.setBaseStatus(idx, env.postStatus(idx))
                    ekrLvupDrawUpdatedStatus(env, idx)
                    env.playLvupSfx(SONG_STAT_UP, 0x100, 0x38)
                    val pos = PARTS_POS[idx]
                    env.drawStatupAp(
                        0xA0,
                        1,
                        0x35 + (pos and 0x1F) * 8,
                        6 + (pos and 0x7E0) / 4,
                        idx + 1,
                        diff,
                    )
                    if (idx == EKRLVUP_STAT_HP) {
                        env.updateRightMaxHpGauge(env.baseStatus(idx))
                    }
                    proc.timer = 0
                    break
                }
                proc.index++
            }
        }
        if (proc.index == EKRLVUP_STAT_MAX) {
            proc.timer = 0
            proc.broken = true
        }
    }

    /**
     * Ported from src/banim-ekrlvup.c: EkrLvup_SetHBlank
     *
     * Waits until `++proc.timer > 0x6D`, then ends all stat-up APfx procs and installs
     * `EkrLvupHBlank`.
     */
    public fun ekrLvupSetHBlank(env: Env, proc: ProcState) {
        if (++proc.timer > 0x6D) {
            proc.timer = 0
            env.endEachLvupApfx()
            env.setPrimaryHBlankHandler()
            proc.broken = true
        }
    }
}
