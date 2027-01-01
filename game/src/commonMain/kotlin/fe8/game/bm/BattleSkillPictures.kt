package fe8.game.bm

import fe8.game.RomView
import gbafe.anim.Anim
import gbafe.render.BgHardware

/**
 * The pictures behind the fighters that come before a blow on the full-screen battle screen: a
 * mage's casting circle and the backgrounds of the Sure Shot, Pierce and Great Shield skills, both
 * of which hold the fighters still while they play.
 *
 * In a ranged fight the pictures are moved aside to their fighter, and the Great Shield pans the
 * view to its user and back.
 *
 * Spec: `src/banim-efxmisc.c` (`NewEfxMagfcast`), `src/banim-efxskill.c`.
 *
 * @param pictures draws tilemaps on BG1 and sets the colour effects.
 * @param hpBar holds `gEfxBgSemaphore`, which the HP bar and death procs wait on.
 * @param anims `gAnims[0..3]`.
 * @param banimIdx `gBanimIdx[2]`.
 * @param setDebuff `SetUnitEfxDebuff`.
 * @param playSound `PlaySFX` of a song at a screen column.
 * @param startEffect adds a proc of `PROC_TREE_3`, which returns true when it ends.
 * @param panFrom pans the view of a ranged fight away from a fighter's side.
 * @param panFrames `EfxGetCamMovDuration`: how long that takes, 0 for an adjacent fight.
 */
internal class BattleSkillPictures(
    private val rom: RomView,
    private val hw: BgHardware,
    private val pictures: BattleHitPictures,
    private val hpBar: EfxHpBar,
    private val anims: Array<Anim?>,
    private val banimIdx: (Int) -> Int,
    private val setDebuff: (Anim, Int) -> Unit,
    private val playSound: (Int, Int) -> Unit,
    private val startEffect: (() -> Boolean) -> Unit,
    private val panFrom: (Anim) -> Unit,
    private val panFrames: () -> Int,
) {
    /** `EfxAdvanceFrameLut` over the ROM's pairs of value and frames at [table], ending in -1. */
    private inner class FrameSteps(private val table: Int, var timer: Int = 0) {
        private var next = 0

        /** The value that starts on this frame, [WAIT] in between or [END] past the last. */
        fun advance(): Int {
            if (timer > 0) {
                timer--
                return WAIT
            }
            val value = rom.u16(table + next * 4).toShort().toInt()
            if (value == END) return END
            timer = rom.u16(table + next * 4 + 2) - 1
            next++
            return value
        }
    }

    /**
     * `NewEfxMagfcast` of the caster [anim], for its normal or [critical] cast. The mages' circle
     * differs from the other casters'. Nothing starts while another picture is up.
     *
     * Returns whether the circle started: the sage's critical sound belongs to it, so a caster
     * whose circle is skipped is silent.
     */
    fun startCasting(anim: Anim, critical: Boolean): Boolean {
        if (hpBar.bgSemaphore != 0) return false
        pictures.clearBg1Position()
        val mage = banimIdx(position(anim)) in MAGE_ANIMATIONS
        val kind = (if (mage) 0 else 2) + (if (critical) 1 else 0)
        hpBar.bgSemaphore++
        pictures.registerBg(CASTING_IMAGE, CASTING_PALETTE)
        pictures.setSomeColorEffect()
        pictures.placeAside(anim)
        val maps = if (mage) MAGE_MAPS else CASTING_MAPS
        val steps = FrameSteps(CASTING_FRAMES[kind])
        startEffect {
            val value = steps.advance()
            if (value >= 0) {
                pictures.writeBgMap(anim, rom.u32(maps + value * 4))
            } else if (value == END) {
                pictures.clearBg1()
                hpBar.bgSemaphore--
                pictures.setDefaultColorEffects()
            }
            value == END
        }
        return true
    }

    /** `NewEfxSkillType01BG` of the attacker [anim]: Sure Shot and Pierce. */
    fun startSkill(anim: Anim) {
        val other = otherSide(anim)
        pictures.setSomeColorEffect()
        pictures.placeAside(anim)
        hold(anim)
        hold(other)
        playSound(SONG_SKILL, anim.xPosition)
        val steps = FrameSteps(SKILL_FRAMES)
        startEffect {
            val value = steps.advance()
            if (value >= 0) {
                showSkill(anim, value)
                pictures.setSomeColorEffect()
            } else if (value == END) {
                pictures.clearBg1()
                pictures.setDefaultColorEffects()
                release(anim)
                release(other)
            }
            value == END
        }
    }

    /**
     * `NewEfxSkillCommonBG` of the attacker [anim] against a Great Shield: the picture stands on
     * the defender's side and leaves it marked with [UNIT_STATUS_SHIELD].
     */
    fun startGreatShield(anim: Anim) {
        val shielder = otherSide(anim)
        pictures.setSomeColorEffect()
        pictures.placeAside(shielder)
        val pan = panFrames() + PAN_TAIL
        // The frame steps share the timer of the wait before them, so they begin late.
        val steps = FrameSteps(SKILL_FRAMES, timer = pan)
        var part = 0
        var timer = 0
        startEffect {
            when (part) {
                0 -> {
                    hold(anim)
                    hold(shielder)
                    part++
                }
                // The view's pan to the shield's user.
                1 -> {
                    if (++timer == 1) panFrom(anim)
                    if (timer == pan) part++
                }
                2 -> {
                    playSound(SONG_SKILL, anim.xPosition)
                    part++
                }
                3 -> {
                    val value = steps.advance()
                    if (value >= 0) {
                        showSkill(shielder, value)
                    } else if (value == END) {
                        setDebuff(shielder, UNIT_STATUS_SHIELD)
                        pictures.clearBg1()
                        pictures.setDefaultColorEffects()
                        timer = 0
                        part++
                    }
                }
                // The pan back.
                4 -> {
                    if (++timer == 1) panFrom(shielder)
                    if (timer == pan) {
                        shielder.state3 = shielder.state3 or BLOCK_END
                        part++
                    }
                }
                else -> {
                    release(anim)
                    release(shielder)
                    part++
                }
            }
            part == GREAT_SHIELD_PARTS
        }
    }

    /** Picture [index] of the skill background, on [anim]'s side. */
    private fun showSkill(anim: Anim, index: Int) {
        pictures.writeBgMap(anim, rom.u32(SKILL_MAPS + index * 4))
        pictures.registerBg(rom.u32(SKILL_IMAGES + index * 4), rom.u32(SKILL_PALETTES + index * 4))
        // The two columns past the screen repeat its first tile.
        val map = hw.mapBuffer(1)
        for (row in 0 until SCREEN_ROWS) {
            map[row * 32 + 30] = map[0]
            map[row * 32 + 31] = map[0]
        }
    }

    /** `EfxSkillSetAnimState`: the fighter of [anim]'s side stands still. */
    private fun hold(anim: Anim) {
        val first = position(anim) * 2
        freeze(anim)
        anims[first]?.let(::freeze)
        anims[first + 1]?.let(::freeze)
    }

    /** `EfxSkillResetAnimState`: it moves again and its waiting command ends. */
    private fun release(anim: Anim) {
        val first = position(anim) * 2
        thaw(anim)
        anims[first]?.let(::thaw)
        anims[first + 1]?.let(::thaw)
    }

    private fun freeze(anim: Anim) {
        anim.state3 = anim.state3 or BLOCKING
        anim.state = anim.state or FROZEN
    }

    private fun thaw(anim: Anim) {
        anim.state3 = anim.state3 or BLOCK_END
        anim.state = anim.state and FROZEN.inv()
    }

    private fun otherSide(anim: Anim): Anim = anims[(1 xor position(anim)) * 2] ?: anim

    private fun position(anim: Anim): Int = if (anim.state2 and POS_RIGHT == 0) 0 else 1

    private companion object {
        const val POS_RIGHT = 1 shl 9
        const val BLOCKING = 1 shl 5
        const val BLOCK_END = 1 shl 6
        const val FROZEN = 1 shl 3
        const val WAIT = -7
        const val END = -1
        const val SCREEN_ROWS = 20
        const val SONG_SKILL = 0x3D1

        /** `UNIT_STATUS_12`. */
        const val UNIT_STATUS_SHIELD = 12

        /** The frames a pan's wait lasts beyond the pan itself. */
        const val PAN_TAIL = 10
        const val GREAT_SHIELD_PARTS = 6

        /** `FrameLut_EfxSkill`, `TsaLut_EfxSkill`, `ImgLut_EfxSkill` and `PalLut_EfxSkill`. */
        const val SKILL_FRAMES = 0x080DF5D6
        const val SKILL_MAPS = 0x085D9330
        const val SKILL_IMAGES = 0x085D9370
        const val SKILL_PALETTES = 0x085D93B0

        /** `gBanimIdx` of the two mages and of the third animation that casts as they do. */
        val MAGE_ANIMATIONS = intArrayOf(0x6A, 0x6B, 0x94)

        /** `Img_EfxMagfcastBG`, its palette and `TsaLut1_EfxMagfcastBG` / `TsaLut2`. */
        const val CASTING_IMAGE = 0x085EE4F8
        const val CASTING_PALETTE = 0x085EF24C
        const val MAGE_MAPS = 0x085D8FC4
        const val CASTING_MAPS = 0x085D8FDC

        /** `FrameConfig_EfxMagFcastBg1`..`4`. */
        val CASTING_FRAMES = intArrayOf(0x080DF386, 0x080DF39C, 0x080DF3A2, 0x080DF3C4)
    }
}
