package fe8.game.bm

import fe8.game.RomView
import gbafe.anim.Anim
import gbafe.anim.AnimPool
import gbafe.render.BgHardware

/**
 * What a level-up on the full-screen battle screen plays before its panel opens: the map darkens,
 * the letters fly in over the fighter, and three pictures and a colour cycle run on BG1.
 * [EkrLevelUpInit.ekrLvupOnPrepare] keeps the timing.
 *
 * Spec: `src/banim-efxlvup.c` (`NewEfxLvupOBJ2`, `NewEfxLvupBG2`, `NewEfxLvupBGCOL`,
 * `NewEfxlvupbg`), `src/banim-efxflashobj.c` (`NewEfxSpellCast`).
 *
 * @param pictures draws tilemaps on BG1 and sets the colour effects.
 * @param startEffect adds a proc of `PROC_TREE_3`, which returns true when it ends.
 * @param startFlash adds a proc of `PROC_TREE_4`.
 */
internal class BattleLevelUpFanfare(
    private val rom: RomView,
    private val hw: BgHardware,
    private val pool: AnimPool,
    private val pictures: BattleHitPictures,
    private val startEffect: (() -> Boolean) -> Unit,
    private val startFlash: (() -> Boolean) -> Unit,
) {
    /** `gPal_Banim`: the colours of the map before it darkened. */
    private val mapColors = ShortArray(MAP_COLORS)
    private var castEnding = false

    /** `NewEfxSpellCast`: the map darkens by half until [endSpellCast]. */
    fun startSpellCast() {
        hw.palette.copyInto(mapColors, 0, MAP_FIRST, MAP_FIRST + MAP_COLORS)
        castEnding = false
        var part = 0
        var timer = 0
        startFlash {
            val level = when (part) {
                0 -> CAST_DARK * timer / CAST_FRAMES
                1 -> CAST_DARK
                else -> CAST_DARK - CAST_DARK * timer / CAST_FRAMES
            }
            mapColors.copyInto(hw.palette, MAP_FIRST)
            EfxUtils.efxPalBlackInOut(hw.palette, MAP_LINE, MAP_LINES, level)
            when (part) {
                0 -> {
                    hw.enablePaletteSync()
                    if (++timer == CAST_FRAMES + 1) part = 1
                    false
                }
                1 -> {
                    if (castEnding) {
                        part = 2
                        timer = 0
                    }
                    false
                }
                else -> {
                    hw.enablePaletteSync()
                    val done = ++timer == CAST_FRAMES + 1
                    if (done) mapColors.copyInto(hw.palette, MAP_FIRST)
                    done
                }
            }
        }
    }

    /** `RegisterEfxSpellCastEnd`: the map comes back. */
    fun endSpellCast() {
        castEnding = true
    }

    /** `NewEfxLvupOBJ2` over the fighter [anim]: the letters, at [x], [y]. */
    fun startLetters(x: Int, y: Int) {
        val letters = checkNotNull(pool.create(SCRIPT_LETTERS, LETTERS_PRIORITY)) {
            "AnimCreate: pool full"
        }
        letters.oam2Base = LETTERS_OAM2
        letters.xPosition = x
        letters.yPosition = y
        letters.pSpriteData = 0
        rom.decompressInto(IMG_LETTERS, hw.vram, LETTERS_VRAM)
        copyColors(PAL_BG2, LETTERS_PALETTE)
        var timer = 0
        startEffect {
            // `PROC_SLEEP`, then the end callback deletes the anim.
            val done = ++timer > LETTERS_FRAMES
            if (done) pool.delete(letters)
            done
        }
    }

    /** `NewEfxLvupBG2` on the side of [anim]: six pictures, the last one held. */
    fun startBurst(anim: Anim) {
        pictures.registerBg(IMG_BG2, PAL_BG2)
        val frames = FrameSteps(FRAMES_BG2)
        startEffect {
            val value = frames.advance()
            if (value >= 0) pictures.writeBgMap(anim, rom.u32(MAPS_BG2 + value * 4))
            value == END
        }
    }

    /** `NewEfxLvupBGCOL`: BG1's colours cycle, then settle through the four rows of BG2's. */
    fun startColorCycle() {
        var frames = FrameSteps(FRAMES_COLOR_CYCLE)
        var timer = 0
        var cycling = true
        startEffect {
            val value = frames.advance()
            if (cycling) {
                if (value >= 0) cycleColors(value)
                if (++timer > CYCLE_LAST) {
                    cycling = false
                    frames = FrameSteps(FRAMES_COLOR_SETTLE)
                }
                false
            } else {
                if (value >= 0) copyColors(PAL_BG2 + value * PALETTE_BYTES, BG1_PALETTE)
                value == END
            }
        }
    }

    /** `NewEfxlvupbg` on the side of [anim]: eleven pictures, blended over the screen. */
    fun startShine(anim: Anim) {
        copyColors(PAL_SHINE, BG1_PALETTE)
        pictures.setSomeColorEffect()
        val frames = FrameSteps(FRAMES_SHINE)
        startEffect {
            val value = frames.advance()
            if (value >= 0) {
                pictures.writeBgMap(anim, rom.u32(MAPS_SHINE + value * 4))
                rom.decompressInto(rom.u32(IMGS_SHINE + value * 4), hw.vram, SPELL_VRAM)
            } else if (value == END) {
                pictures.clearBg1()
                pictures.setDefaultColorEffects()
            }
            value == END
        }
    }

    /** `sub_805588C`: eight colours of the cycle from [first] on into BG palette 1. */
    private fun cycleColors(first: Int) {
        for (i in 0 until CYCLE_SHOWN) {
            val from = (first + i) % CYCLE_COLORS
            hw.palette[BG1_PALETTE * 16 + 1 + i] = rom.u16(PAL_CYCLE + from * 2).toShort()
        }
        hw.enablePaletteSync()
    }

    private fun copyColors(address: Int, row: Int) {
        for (i in 0 until 16) hw.palette[row * 16 + i] = rom.u16(address + i * 2).toShort()
        hw.enablePaletteSync()
    }

    /** `EfxAdvanceFrameLut` over the ROM's pairs of value and frames at [table], ending in -1. */
    private inner class FrameSteps(private val table: Int) {
        private var next = 0
        private var timer = 0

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

    private companion object {
        const val WAIT = -7
        const val END = -1

        /** BG palette rows 6 to 15, which hold the map's colours. */
        const val MAP_LINE = 6
        const val MAP_LINES = 10
        const val MAP_FIRST = MAP_LINE * 16
        const val MAP_COLORS = MAP_LINES * 16
        const val CAST_FRAMES = 4
        const val CAST_DARK = 8

        const val LETTERS_PRIORITY = 0x78

        /** OBJ palette bank 2, layer 2, and the tiles from `VRAMOFF_BANIM_SPELL_OBJ`. */
        const val LETTERS_OAM2 = (2 shl 12) or (2 shl 10) or 0x40
        const val LETTERS_VRAM = 0x10800
        const val LETTERS_PALETTE = 16 + 2
        const val LETTERS_FRAMES = 0x18
        const val SCRIPT_LETTERS = 0x085C71E4
        const val IMG_LETTERS = 0x085C6730

        const val BG1_PALETTE = 1
        const val PALETTE_BYTES = 0x20
        const val SPELL_VRAM = 0x2000

        /** `Img_EfxLvupBG2`, `TsaLut_EfxLvupBG2` and `Pal_EfxLvupBG2`. */
        const val IMG_BG2 = 0x085C5994
        const val MAPS_BG2 = 0x0875950C
        const val PAL_BG2 = 0x085C6054
        const val FRAMES_BG2 = 0x080E1664

        const val PAL_CYCLE = 0x085C60D4
        const val CYCLE_COLORS = 15
        const val CYCLE_SHOWN = 8
        const val CYCLE_LAST = 0x19
        const val FRAMES_COLOR_CYCLE = 0x080E169A
        const val FRAMES_COLOR_SETTLE = 0x080E16DC

        /** `TsaLut_EfxLvupBG`, `ImgLut_EfxLvupBG` and `Pal_EfxLvupBG`. */
        const val MAPS_SHINE = 0x0875949C
        const val IMGS_SHINE = 0x087594C8
        const val PAL_SHINE = 0x085C48AC
        const val FRAMES_SHINE = 0x080E162A
    }
}
