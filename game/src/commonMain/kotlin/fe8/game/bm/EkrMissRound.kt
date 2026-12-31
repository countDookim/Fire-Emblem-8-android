package fe8.game.bm

import gbafe.anim.Anim

/**
 * Scripted miss-round helpers, `ProcScr_EfxAvoid`, `ProcScr_ekrsubAnimeEmulator`, and
 * `ProcScr_ScriptBattleDeamon` completion (`src/banim-ekrmain.c`, `src/banim-efxhpbar.c`,
 * `src/banim-efxutils.c`, `src/eventscr.c`).
 */
public object EkrMissRound {
    /** `ANIM_BIT2_POS_RIGHT`. */
    public const val ANIM_BIT2_POS_RIGHT: Int = 0x0200

    /** `ANIM_ROUND_TAKING_MISS_CLOSE`. */
    public const val ANIM_ROUND_TAKING_MISS_CLOSE: Int = 0x08

    /** `ANIM_ROUND_TAKING_MISS_FAR`. */
    public const val ANIM_ROUND_TAKING_MISS_FAR: Int = 0x09

    /** `SONG_D7` (miss/dodge SFX). */
    public const val SONG_D7: Int = 0xD7

    /** `PROC_MARK_EVENT`. */
    public const val PROC_MARK_EVENT: Int = 0x01

    /**
     * `GetAnimPosition`: returns `0` (`EKR_POS_L`) or `1` (`EKR_POS_R`).
     *
     * Ported from src/banim-ekrmain.c: GetAnimPosition
     */
    public fun getAnimPosition(anim: Anim): Int =
        if ((anim.state2 and ANIM_BIT2_POS_RIGHT) == 0) 0 else 1

    /**
     * `GetAnimAnotherSide`: returns `gAnims[(1 ^ GetAnimPosition(anim)) * 2]`.
     *
     * Ported from src/banim-ekrmain.c: GetAnimAnotherSide
     */
    public fun getAnimAnotherSide(anim: Anim, gAnims: Array<Anim?>): Anim? =
        gAnims[(1 xor getAnimPosition(anim)) * 2]

    /**
     * `CheckRoundMiss`: returns `true` for close/far taking-miss round types.
     *
     * Ported from src/banim-ekrmain.c: CheckRoundMiss
     */
    public fun checkRoundMiss(type: Int): Boolean =
        type.toShort().toInt() == ANIM_ROUND_TAKING_MISS_CLOSE ||
            type.toShort().toInt() == ANIM_ROUND_TAKING_MISS_FAR

    /** `struct ProcEfxHpBar` state for `ProcScr_EfxAvoid`. */
    public class ProcEfxAvoid(
        /** `anim_this`. */
        public val animThis: Anim,
        /** `anim_main_this`. */
        public val animMainThis: Anim?,
        /** `anim_main_other`. */
        public val animMainOther: Anim?,
    ) {
        /** `timer` (+0x2C). */
        public var timer: Int = 0

        /** `death` (+0x29). */
        public var death: Boolean = false
    }

    /** External hooks for [newEfxAvoid]. */
    public interface AvoidEnv {
        /** `gEkrHpBarCount`. */
        public var hpBarCount: Int

        /** `gAnims[0..3]`. */
        public val gAnims: Array<Anim?>

        /** `NewEfxDamageMojiEffect(animMainThis, hitted)`. */
        public fun startDamageMojiEffect(anim: Anim?, hitted: Int)

        /** `EfxPlaySE(songId, volume)` + `M4aPlayWithPostionCtrl(songId, x, 1)`. */
        public fun playSeAt(songId: Int, volume: Int, x: Int)
    }

    /**
     * Starts `ProcScr_EfxAvoid`, spawns `MISS` damage moji, and plays `SONG_D7`.
     *
     * Ported from src/banim-efxhpbar.c: NewEfxAvoid
     */
    public fun newEfxAvoid(anim: Anim, env: AvoidEnv): ProcEfxAvoid? {
        if (env.hpBarCount != 0) return null
        env.hpBarCount = 1
        val pos = getAnimPosition(anim)
        val mainThis = if (pos == 0) env.gAnims[0] else env.gAnims[2]
        val mainOther = if (pos == 0) env.gAnims[2] else env.gAnims[0]
        env.startDamageMojiEffect(mainThis, 1)
        env.playSeAt(SONG_D7, 0x100, anim.xPosition)
        return ProcEfxAvoid(anim, mainThis, mainOther)
    }

    /**
     * Advances `ProcScr_EfxAvoid`; breaks after 30 frames (`0x1E`).
     *
     * Ported from src/banim-efxhpbar.c: EfxAvoidMain
     */
    public fun efxAvoidMain(proc: ProcEfxAvoid): Boolean {
        proc.timer += 1
        return proc.timer == 0x1E
    }

    /** `struct ProcEkrSubAnimeEmulator` fields. */
    public class ProcSubAnimeEmulator(
        /** `x1`. */
        public val x1: Int,
        /** `y1`. */
        public val y1: Int,
        /** `anim_scr`. */
        public val animScr: IntArray,
        /** `type`: `0` = once, `1` = loop, `2` = hold last. */
        public val type: Int,
        /** `oam2Base`. */
        public val oam2Base: Int,
        /** `oamBase`. */
        public val oamBase: Int,
    ) {
        /** `timer`. */
        public var timer: Int = 0

        /** `scr_cur`. */
        public var scrCur: Int = 0

        /** `valid` (`0` = visible). */
        public var valid: Int = 0

        /** `x2`. */
        public var x2: Int = 0

        /** `y2`. */
        public var y2: Int = 0

        /** `sprite` pointer word (`0` = none). */
        public var sprite: Int = 0
    }

    /**
     * Creates a `ProcEkrSubAnimeEmulator` initialized identically to `NewEkrsubAnimeEmulator`.
     *
     * Ported from src/banim-efxutils.c: NewEkrsubAnimeEmulator
     */
    public fun newEkrsubAnimeEmulator(
        x: Int,
        y: Int,
        animScr: IntArray,
        type: Int,
        oam2Base: Int,
        oamBase: Int,
    ): ProcSubAnimeEmulator = ProcSubAnimeEmulator(x, y, animScr, type, oam2Base, oamBase)

    /**
     * The display callback of [ekrsubAnimeEmulatorMain]. Its parameters are primitives, so the
     * call made on every frame allocates nothing.
     */
    public fun interface SpriteDraw {
        /** Draws the sprite list at ROM address [sprite] at [x], [y]. */
        public fun draw(sprite: Int, x: Int, y: Int, oam2Base: Int, oamBase: Int)
    }

    private val drawNothing = SpriteDraw { _, _, _, _, _ -> }

    /**
     * Steps `ProcEkrSubAnimeEmulator`; returns `true` when `type == 0` breaks on STOP.
     *
     * Ported from src/banim-efxutils.c: EkrsubAnimeEmulatorMain
     */
    public fun ekrsubAnimeEmulatorMain(
        proc: ProcSubAnimeEmulator,
        onDisplay: SpriteDraw = drawNothing,
    ): Boolean {
        if (proc.timer == 0) {
            val inst = proc.animScr[proc.scrCur]
            val isNotForceSprite = (inst and ANFMT_NOT_FORCESPRITE) != 0
            val insType = (inst ushr 24) and 0x3F
            if (isNotForceSprite && insType == ANIM_INS_TYPE_STOP) {
                when (proc.type) {
                    0 -> return true
                    1 -> {
                        proc.timer = 1
                        proc.scrCur = 0
                    }
                    2 -> {
                        proc.timer = 1
                        proc.scrCur -= 1
                    }
                }
            } else if (isNotForceSprite && insType == ANIM_INS_TYPE_WAIT) {
                proc.timer = inst and 0xFFFF
                proc.scrCur += 1
            } else {
                proc.sprite = inst and FORCE_SPRITE_ADDR_MASK
                proc.timer = ((inst ushr 26) and 0x1C) + (inst and 3)
                proc.scrCur += 1
            }
        }
        proc.timer -= 1
        if (proc.valid == 0 && proc.sprite != 0) {
            onDisplay.draw(
                proc.sprite,
                proc.x1 + proc.x2,
                proc.y1 + proc.y2,
                proc.oam2Base,
                proc.oamBase,
            )
        }
        return false
    }

    /** `ANFMT_NOT_FORCESPRITE` (`include/anime.h`). */
    public const val ANFMT_NOT_FORCESPRITE: Int = 0x80000000.toInt()

    /** `ANIM_INS_TYPE_STOP` (`include/anime.h`). */
    public const val ANIM_INS_TYPE_STOP: Int = 0

    /** `ANIM_INS_TYPE_WAIT` (`include/anime.h`). */
    public const val ANIM_INS_TYPE_WAIT: Int = 4

    /** Mask for `ANINS_FORCESPRITE_GET_ADDRESS` (`~0xF0000003`). */
    public const val FORCE_SPRITE_ADDR_MASK: Int = 0xF0000003.toInt().inv()

    /** External hooks for [scriptBattleDeamon]. */
    public interface ScriptBattleEnv {
        /** `GetGameLock()`. */
        public val gameLock: Int

        /** `EventBattleReloadBmStatus()`. */
        public fun reloadBmStatus()

        /** `Proc_SetMark(evtproc, PROC_MARK_EVENT)`. */
        public fun setEvtProcMark(mark: Int)
    }

    /**
     * Completes `ProcScr_ScriptBattleDeamon` once `GetGameLock()` returns to [savedLock].
     *
     * Ported from src/eventscr.c: ScriptBattleDeamon
     */
    public fun scriptBattleDeamon(savedLock: Int, env: ScriptBattleEnv): Boolean {
        if (savedLock == env.gameLock) {
            env.reloadBmStatus()
            env.setEvtProcMark(PROC_MARK_EVENT)
            return true
        }
        return false
    }
}
