package fe8.game.bm

import gbafe.anim.Anim

/**
 * Normal hit effects, BG impact animation, and damage-moji (`MISS`) effect procs
 * (`src/banim-ekrutils.c`, `src/banim-efxhit.c`).
 *
 * Ports the close-range, non-pierce, non-crit, non-poison, non-devil path exercised in `BA-cap1`
 * (`ram_trace_prologue_attack_gfx` and `ram_trace_prologue_battle_gfx`).
 */
public class EfxHitEffects(
    private val env: Env,
) {
    /** External battle state, palette, BG, and child-proc hooks for hit effects. */
    public interface Env {
        /** `GetAnimPosition(anim)` (`0` = left, `1` = right). */
        public fun animPosition(anim: Anim): Int

        /** `GetUnitEfxDebuff`: the status the side of [anim] flashes for, 0 for none. */
        public fun unitEfxDebuff(anim: Anim): Int = 0

        /** `SetUnitEfxDebuff`. */
        public fun setUnitEfxDebuff(anim: Anim, debuff: Int) {}

        /** `GetAnimAnotherSide(anim)`. */
        public fun anotherSide(anim: Anim): Anim

        /** `gAnims[index]` (`0` = L front, `1` = L back, `2` = R front, `3` = R back). */
        public fun animAt(index: Int): Anim

        /** `GetRoundFlagByAnim(anim)`. */
        public fun roundFlag(anim: Anim): Int

        /** `CheckRoundCrit(anim) == 1`. */
        public fun isRoundCrit(anim: Anim): Boolean

        /** `gEfxHpLutOff[side]`. */
        public fun hpLutOff(side: Int): Int

        /** `GetEfxHp(index)`. */
        public fun efxHp(index: Int): Int

        /** `gEkrDistanceType`. */
        public val distanceType: Int

        /** `NewEfxHpBar(anim)`. */
        public fun startHpBar(anim: Anim)

        /** `NewEfxHitQuake(animTarget, animAttacker, kind)`. */
        public fun startHitQuake(animTarget: Anim, animAttacker: Anim, kind: Int)

        /** `NewEfxFlashHPBar(anim, dura1, dura2)`. */
        public fun startFlashHpBar(anim: Anim, duration1: Int, duration2: Int)

        /** `NewEfxFlashUnit(anim, dura1, dura2, colorKind)`. */
        public fun startFlashUnit(anim: Anim, duration1: Int, duration2: Int, colorKind: Int)

        /** `NewEfxAvoid(anim)`. */
        public fun startAvoid(anim: Anim)

        /** `NewEfxNoDamage(anim, ...)`: a landed blow that takes no HP. */
        public fun startNoDamage(anim: Anim) {}

        /** `NewEfxHpBarResire(anim)`: the bar of a blow that drains HP. */
        public fun startHpBarResire(anim: Anim) {}

        /** `NewEfxNoDamage(anim, ..., 1)`: a draining blow that takes no HP. */
        public fun startNoDamageDrain(anim: Anim) {}

        /** `SpellFx_ClearBG1Position()`. */
        public fun clearBg1Position()

        /** `NewEfxFlashBgWhite(anim, duration)`. */
        public fun startFlashBgWhite(anim: Anim, duration: Int)

        /** `NewEfxNormalEffectBG(anim)` spawned by `efxNormalEffectMain` at tick 4. */
        public fun startNormalEffectBg(anim: Anim)

        /** `NewEfxDamageMojiEffectOBJ(anim, hitted)` spawned by `efxDamageMojiEffectMain`. */
        public fun startDamageMojiObj(anim: Anim, hitted: Int)

        /** `LZ77UnCompVram(Img_NODAMGEMIS, OBJ_VRAM0 + 0x2000)`. */
        public fun loadNoDamageMissGfx()

        /** Register BG pal, BG gfx, and color effects for `NewEfxNormalEffectBG`. */
        public fun initNormalEffectBgGfx()

        /** `SpellFx_WriteBgMap(anim, tsaL[index], tsaR[index])`. */
        public fun writeBgMap(anim: Anim, frameIndex: Int)

        /** `SpellFx_ClearBG1()`. */
        public fun clearBg1()

        /** `SetDefaultColorEffects_()`. */
        public fun setDefaultColorEffects()

        /** `EfxAdvanceFrameLut(timer, frame, lut)`. */
        public fun advanceFrameLut(proc: ProcEfxBg): Int
    }

    /** `struct ProcEfx` fields used by `efxNormalEffect` and `efxDamageMojiEffect`. */
    public class ProcEfx(
        /** `anim` (+0x5C). */
        public val anim: Anim,
        /** `hitted` (+0x29): non-zero on hit, `0` on miss. */
        public val hitted: Int = 0,
    ) {
        /** `timer` (+0x2C, s16). */
        public var timer: Int = 0
    }

    /** `struct ProcEfxBG` fields used by `efxNormalEffectBG`. */
    public class ProcEfxBg(
        /** `anim` (+0x5C). */
        public val anim: Anim,
        /** `frame_config`: `(tsaIndex, duration)` pairs terminated by `-1`. */
        public val frameConfig: ShortArray,
    ) {
        /** `timer` (+0x2C, s16). */
        public var timer: Int = 0

        /** `frame` (+0x2E, s16). */
        public var frame: Int = 0
    }

    /** `gEfxBgSemaphore`. */
    public var bgSemaphore: Int = 0
        private set

    /**
     * Ported from src/banim-ekrutils.c: StartBattleAnimHitEffectsDefault
     *
     * Delegates to [startBattleAnimHitEffects] with default quake kinds `(3, 4)`.
     */
    public fun startBattleAnimHitEffectsDefault(anim: Anim, type: Int) {
        startBattleAnimHitEffects(anim, type, DEFAULT_HIT_QUAKE, DEFAULT_CRIT_QUAKE)
    }

    /**
     * Partially ported from src/banim-ekrutils.c: StartBattleAnimHitEffects
     * (unexercised against a capture: the poison, devil, critical-hit and no-damage arms).
     */
    public fun startBattleAnimHitEffects(
        anim: Anim,
        type: Int,
        normalQuakeKind: Int,
        critQuakeKind: Int,
    ) {
        val left = env.animPosition(anim) == POS_LEFT
        val animAttacker = env.animAt(if (left) 2 else 0)
        val animTarget = env.animAt(if (left) 0 else 2)
        when (type) {
            EKR_HITTED -> {
                poisonIfFlagged(animAttacker)
                poisonIfFlagged(animTarget)
                // A devil axe turns the blow on its owner.
                val devil = (env.roundFlag(animAttacker) or env.roundFlag(animTarget)) and
                    ANIM_ROUND_DEVIL != 0
                val struck = if (devil) animAttacker else animTarget
                val striker = if (devil) animTarget else animAttacker
                val side = env.animPosition(struck)
                val off = env.hpLutOff(side)
                val hpBefore = env.efxHp(off * 2 + side)
                val hpAfter = env.efxHp((off + 1) * 2 + side)
                if (hpBefore != hpAfter) {
                    env.startHpBar(struck)
                    val kind = if (env.isRoundCrit(striker)) critQuakeKind else normalQuakeKind
                    env.startHitQuake(struck, striker, kind)
                    env.startFlashHpBar(struck, 0, FLASH_HP_DURATION)
                    env.startFlashUnit(struck, 0, FLASH_UNIT_DURATION, 0)
                } else {
                    env.startNoDamage(struck)
                }
            }

            EKR_MISS -> env.startAvoid(animTarget)
        }
    }

    /** A poisoning round leaves a fighter without a status poisoned. */
    private fun poisonIfFlagged(anim: Anim) {
        if (env.roundFlag(anim) and ANIM_ROUND_POISON != 0 &&
            env.unitEfxDebuff(anim) == UNIT_STATUS_NONE
        ) {
            env.setUnitEfxDebuff(anim, UNIT_STATUS_POISON)
        }
    }

    /**
     * Ported from src/banim-ekrutils.c: StartBattleAnimResireHitEffects
     *
     * The effects of a blow that drains HP, on the side of [anim]: the struck fighter's bar,
     * shake and flashes, with the drainer's bar running up after it.
     */
    public fun startBattleAnimResireHitEffects(anim: Anim, type: Int) {
        val left = env.animPosition(anim) == POS_LEFT
        val animAttacker = env.animAt(if (left) 2 else 0)
        val animTarget = env.animAt(if (left) 0 else 2)
        when (type) {
            EKR_HITTED -> {
                val side = env.animPosition(animTarget)
                val off = env.hpLutOff(side)
                if (env.efxHp(off * 2 + side) != env.efxHp((off + 1) * 2 + side)) {
                    env.startHpBarResire(animTarget)
                    val crit = env.isRoundCrit(animAttacker)
                    val kind = if (crit) DEFAULT_CRIT_QUAKE else DEFAULT_HIT_QUAKE
                    env.startHitQuake(animTarget, animAttacker, kind)
                    env.startFlashHpBar(animTarget, 0, FLASH_HP_DURATION)
                    env.startFlashUnit(animTarget, 0, FLASH_UNIT_DURATION, 0)
                } else {
                    env.startNoDamageDrain(animTarget)
                }
            }

            EKR_MISS -> env.startAvoid(animTarget)
        }
    }

    /**
     * Partially ported from src/banim-efxhit.c: NewEfxNormalEffect
     * (unexercised: `ANIM_ROUND_PIERCE` arm).
     */
    public fun newEfxNormalEffect(anim: Anim): ProcEfx? {
        env.clearBg1Position()
        if ((env.roundFlag(anim) and ANIM_ROUND_PIERCE) != 0) return null
        return ProcEfx(anim)
    }

    /**
     * Ported from src/banim-efxhit.c: efxNormalEffectMain
     *
     * At tick `1` triggers `NewEfxFlashBgWhite(anim, 4)`; at tick `4` triggers
     * `NewEfxNormalEffectBG(otherSide)`; at tick `0x18` returns `true` (`Proc_Break`).
     */
    public fun efxNormalEffectMain(proc: ProcEfx): Boolean {
        val other = env.anotherSide(proc.anim)
        proc.timer = (proc.timer + 1).toShort().toInt()
        return when (proc.timer) {
            NORMAL_FLASH_TICK -> {
                env.startFlashBgWhite(proc.anim, NORMAL_FLASH_DURATION)
                false
            }

            NORMAL_BG_TICK -> {
                env.startNormalEffectBg(other)
                false
            }

            NORMAL_END_TICK -> true
            else -> false
        }
    }

    /**
     * Partially ported from src/banim-efxhit.c: NewEfxNormalEffectBG
     * (unexercised: `gEkrDistanceType != EKR_DISTANCE_CLOSE` BG1 scroll offset arm).
     */
    public fun newEfxNormalEffectBg(anim: Anim): ProcEfxBg {
        bgSemaphore++
        env.initNormalEffectBgGfx()
        return ProcEfxBg(anim, NORMAL_BG_FRAMES)
    }

    /**
     * Ported from src/banim-efxhit.c: efxNormalEffectBGMain
     *
     * Advances the BG frame LUT, writing the tilemap for non-negative indices and clearing BG1,
     * decrementing `gEfxBgSemaphore`, and restoring default color effects on `-1`.
     */
    public fun efxNormalEffectBgMain(proc: ProcEfxBg): Boolean {
        val ret = env.advanceFrameLut(proc)
        if (ret >= 0) {
            env.writeBgMap(proc.anim, ret)
            return false
        }
        if (ret == -1) {
            env.clearBg1()
            bgSemaphore--
            env.setDefaultColorEffects()
            return true
        }
        return false
    }

    /**
     * Ported from src/banim-efxhit.c: NewEfxDamageMojiEffect
     */
    public fun newEfxDamageMojiEffect(anim: Anim, hitted: Int): ProcEfx {
        env.loadNoDamageMissGfx()
        return ProcEfx(anim, hitted)
    }

    /**
     * Ported from src/banim-efxhit.c: efxDamageMojiEffectMain
     *
     * Spawns `NewEfxDamageMojiEffectOBJ` at tick `1` and returns `true` (`Proc_Break`) at `0xA`.
     */
    public fun efxDamageMojiEffectMain(proc: ProcEfx): Boolean {
        proc.timer = (proc.timer + 1).toShort().toInt()
        if (proc.timer == 1) {
            env.startDamageMojiObj(proc.anim, proc.hitted)
            return false
        }
        return proc.timer == MOJI_END_TICK
    }

    private companion object {
        const val POS_LEFT: Int = 0
        const val EKR_HITTED: Int = 0
        const val EKR_MISS: Int = 1
        const val DEFAULT_HIT_QUAKE: Int = 3
        const val DEFAULT_CRIT_QUAKE: Int = 4
        const val FLASH_HP_DURATION: Int = 5
        const val FLASH_UNIT_DURATION: Int = 8
        const val ANIM_ROUND_PIERCE: Int = 0x0200
        const val ANIM_ROUND_POISON: Int = 0x2000
        const val UNIT_STATUS_NONE: Int = 0
        const val UNIT_STATUS_POISON: Int = 1
        const val ANIM_ROUND_DEVIL: Int = 0x8000
        const val NORMAL_FLASH_TICK: Int = 1
        const val NORMAL_FLASH_DURATION: Int = 4
        const val NORMAL_BG_TICK: Int = 4
        const val NORMAL_END_TICK: Int = 0x18
        const val MOJI_END_TICK: Int = 0xA
        val NORMAL_BG_FRAMES: ShortArray = shortArrayOf(
            0, 2, 1, 2, 2, 2, 3, 2, 4, 2, 5, 2, 6, 1, 7, 1, 8, 1, 9, 1, -1,
        )
    }
}
