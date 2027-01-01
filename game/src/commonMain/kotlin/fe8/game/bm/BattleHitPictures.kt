package fe8.game.bm

import fe8.game.RomView
import gbafe.anim.Anim
import gbafe.render.BgHardware
import gbafe.render.OamBuffer

/**
 * The pictures a blow puts on the full-screen battle screen: the white flash, the impact or
 * critical picture on BG1 (with their piercing variants) and the MISS or NO DAMAGE letters.
 *
 * [BattleSkillPictures] draws the pictures that come before a blow with the same tilemap and
 * colour-effect steps.
 *
 * Spec: `src/banim-efxhit.c`, `src/banim-efxflashbg.c`, `src/banim-ekrutils.c`,
 * `src/banim-efxutils.c`.
 *
 * @param hits the timing of the impact picture.
 * @param hpBar holds `gEfxBgSemaphore`, which the HP bar and death procs wait on.
 * @param startEffect adds a proc of `PROC_TREE_3`, which returns true when it ends.
 * @param startFlashProc starts the `PROC_TREE_VSYNC` proc that calls [flashVBlank].
 */
internal class BattleHitPictures(
    private val rom: RomView,
    private val hw: BgHardware,
    private val oam: OamBuffer,
    private val hits: () -> EfxHitEffects,
    private val hpBar: EfxHpBar,
    private val roundFlag: (Anim) -> Int,
    private val otherSide: (Anim) -> Anim,
    private val distanceType: () -> Int,
    private val startEffect: (() -> Boolean) -> Unit,
    private val startFlashProc: () -> Unit,
) : EfxCriticalAndRoundChecks.Env {
    /** The assets of one impact picture: tiles, palette and the table of its ten tilemaps. */
    private class Impact(val image: Int, val palette: Int, val maps: Int)

    /** The assets of one critical picture and the ticks each of its 16 palettes lasts. */
    private class Critical(
        val image: Int,
        val palette: Int,
        val closeMap: Int,
        val farMap: Int,
        val frames: ShortArray,
    )

    private val tsa = ByteArray(TSA_BYTES)
    private val letters = ShortArray(4)
    private val drawLetters = EkrMissRound.SpriteDraw { pointer, x, y, base, _ ->
        MeleeBattleAnimPlayer.putAnimSprites(
            oam, rom.wholeRomBytes(), pointer - RomView.ROM_BASE, x, y, base, letters,
        )
    }
    private var impact = IMPACT
    private var critical = CRITICAL

    private var flashTicks = 0
    private var flashing = false

    /** Drops a flash that is still up, as the start of a battle does. */
    fun reset() {
        flashTicks = 0
        flashing = false
    }

    /** `NewEfxNormalEffect` of the attacker [anim]: the flash, then the impact picture. */
    fun startNormalEffect(anim: Anim) {
        clearBg1Position()
        val proc = EfxHitEffects.ProcEfx(anim)
        startEffect { hits().efxNormalEffectMain(proc) }
    }

    /** `NewEfxNormalEffectBG` on the struck fighter [anim]. */
    fun startImpact(anim: Anim) {
        impact = if (isPierced(anim)) PIERCE_IMPACT else IMPACT
        val proc = hits().newEfxNormalEffectBg(anim)
        placeAside(anim)
        startEffect { hits().efxNormalEffectBgMain(proc) }
    }

    /** In a ranged fight, moves BG1 so its picture stands on [anim]'s fighter. */
    fun placeAside(anim: Anim) {
        if (distanceType() == BanimInit.EKR_DISTANCE_CLOSE) return
        hw.lcd.setBgPosition(1, if (position(anim) == 0) ASIDE_LEFT else ASIDE_RIGHT, 0)
    }

    /** `NewEfxPierceCritical` on the struck fighter [anim]. */
    fun startCritical(anim: Anim) {
        val proc = EfxCriticalAndRoundChecks.newEfxPierceCritical(this, anim) ?: return
        runCritical(proc)
    }

    /** `NewEfxFlashBgWhite(anim, 4)`: every colour is white from the next VBlank on. */
    fun startFlash() {
        flashTicks = 0
        if (flashing) return
        flashing = true
        startFlashProc()
    }

    /**
     * `EfxFlashBgMain` and `EfxFlashRestorePalSync`, run by the VBlank before the display sync.
     * Returns true when the proc ends and the palette buffer is shown again.
     */
    fun flashVBlank(): Boolean {
        if (flashing && flashTicks < FLASH_FRAMES) {
            hw.paletteRam.fill(WHITE)
            hw.modifiedPalette = false
            flashTicks++
            return false
        }
        flashing = false
        hw.enablePaletteSync()
        return true
    }

    /** `NewEfxDamageMojiEffect`: the MISS ([hitted] 1) or NO DAMAGE letters over [anim]. */
    fun startDamageLetters(anim: Anim, hitted: Int) {
        val proc = hits().newEfxDamageMojiEffect(anim, hitted)
        startEffect { hits().efxDamageMojiEffectMain(proc) }
    }

    /** The tiles of both sets of letters into OBJ VRAM. */
    fun loadLetters() {
        rom.decompressInto(IMG_NO_DAMAGE_MISS, hw.vram, LETTERS_VRAM)
    }

    /** `NewEfxDamageMojiEffectOBJ` with its `ekrsubAnimeEmulator`. */
    fun startLetterAnim(anim: Anim, hitted: Int) {
        val script = if (hitted == 0) SCRIPT_NO_DAMAGE else SCRIPT_MISS
        val words = IntArray(SCRIPT_WORDS) { rom.u32(script + 4 * it) }
        val oam2Base = if (position(anim) == 0) LETTERS_OAM2_LEFT else LETTERS_OAM2_RIGHT
        val sprite = EkrMissRound.newEkrsubAnimeEmulator(
            anim.xPosition, anim.yPosition - LETTERS_HEIGHT, words, HOLD_LAST, oam2Base, 0,
        )
        var timer = 0
        startEffect {
            sprite.x2 = anim.xPosition - sprite.x1
            if (++timer > LETTERS_FRAMES) {
                true
            } else {
                EkrMissRound.ekrsubAnimeEmulatorMain(sprite, drawLetters)
            }
        }
    }

    /** `SpellFx_WriteBgMap` of the impact picture's tilemap [index]. */
    fun writeImpactMap(anim: Anim, index: Int) = writeBgMap(anim, rom.u32(impact.maps + 4 * index))

    /** `SpellFx_RegisterBgGfx` and `SpellFx_RegisterBgPal` of the impact picture. */
    fun loadImpact() {
        registerBg(impact.image, impact.palette)
        setSomeColorEffect()
    }

    /** `SpellFx_ClearBG1`. */
    fun clearBg1() {
        hw.fill(hw.mapBuffer(1), 0)
        hw.enableBgSyncByMask(BG1_SYNC)
    }

    /** `SetDefaultColorEffects_`. */
    fun setDefaultColorEffects() {
        hw.lcd.setBlendConfig(0, 0x10, 0, 0)
    }

    override fun animAnotherSide(anim: Anim): Anim = otherSide(anim)

    override fun roundFlagByAnim(anim: Anim): Int = roundFlag(anim)

    override fun clearBg1Position() {
        hw.lcd.setBgPosition(1, 0, 0)
    }

    override fun startPierceCriticalEffect(anim: Anim) {
        clearBg1Position()
        runCritical(EfxCriticalAndRoundChecks.EffectProcState(anim))
    }

    override fun registerCriticalBgGfx(size: Int) {
        rom.decompressInto(critical.image, hw.vram, SPELL_VRAM)
    }

    override fun registerCriticalBgPal(size: Int) = copyBgPalette(critical.palette)

    override fun writeCriticalBgMap(anim: Anim) {
        val close = distanceType() == BanimInit.EKR_DISTANCE_CLOSE
        writeBgMap(anim, if (close) critical.closeMap else critical.farMap)
    }

    override fun setSomeColorEffect() {
        hw.lcd.setBlendConfig(1, 0x10, 0x10, 0)
        hw.lcd.setBlendTargetA(0, 1, 0, 0, 0)
        hw.lcd.setBlendTargetB(0, 0, 1, 1, 1)
        hw.lcd.setWinEnable(1, 0, 0)
        hw.lcd.setWin0Box(0, 0, 0xF0, 0xA0)
        hw.lcd.setWin0Layers(1, 1, 1, 1, 1)
        hw.lcd.setWOutLayers(1, 0, 1, 1, 1)
        hw.lcd.setWincntBit(WIN0_BLEND_BIT, true)
        hw.lcd.setWincntBit(WOUT_BLEND_BIT, false)
        hw.lcd.setBlendBackdropB(1)
    }

    /** `NewEfxCriricalEffectBG` and `NewEfxCriricalEffectBGCOL`, or the piercing pair. */
    override fun onStartCriticalBgAndCol(anim: Anim) {
        val background = EfxCriticalAndRoundChecks.newEfxCriricalEffectBg(this, anim)
        startEffect {
            val done = ++background.timer == CRITICAL_FRAMES
            if (done) {
                clearBg1()
                setDefaultColorEffects()
            }
            done
        }
        val colors = EfxCriticalAndRoundChecks.newEfxCriricalEffectBgCol(anim)
        val assets = critical
        startEffect {
            if (colors.timer > 0) {
                colors.timer--
                false
            } else if (colors.frame == assets.frames.size) {
                true
            } else {
                copyBgPalette(assets.palette + colors.frame * PALETTE_BYTES)
                colors.timer = assets.frames[colors.frame++] - 1
                false
            }
        }
    }

    /** `efxCriricalEffect`, or `efxPierceCriticalEffect`, which runs on the same ticks. */
    private fun runCritical(proc: EfxCriticalAndRoundChecks.EffectProcState) {
        critical = if (isPierced(proc.anim)) PIERCE_CRITICAL else CRITICAL
        startEffect {
            EfxCriticalAndRoundChecks.efxCriricalEffectMain(this, proc)
            proc.broken
        }
    }

    /** True when the blow [anim] takes is a piercing one. */
    private fun isPierced(anim: Anim): Boolean =
        roundFlag(otherSide(anim)) and EfxCriticalAndRoundChecks.ANIM_ROUND_PIERCE != 0

    /** `SpellFx_RegisterBgGfx` and `SpellFx_RegisterBgPal`: the tiles and colours of BG1. */
    fun registerBg(image: Int, palette: Int) {
        copyBgPalette(palette)
        rom.decompressInto(image, hw.vram, SPELL_VRAM)
    }

    /** The 16 colours at [address] into BG palette 1. */
    private fun copyBgPalette(address: Int) {
        val first = SPELL_PALETTE * 16
        for (i in 0 until 16) hw.palette[first + i] = rom.u16(address + i * 2).toShort()
        hw.enablePaletteSync()
    }

    /** `SpellFx_WriteBgMap`: the 30x20 tilemap at [address] into BG1, mirrored on the left. */
    fun writeBgMap(anim: Anim, address: Int) {
        rom.decompressInto(address, tsa, 0)
        val mirrored = position(anim) == 0
        val map = hw.mapBuffer(1)
        for (row in 0 until SCREEN_ROWS) {
            for (column in 0 until SCREEN_COLUMNS) {
                val at = (row * SCREEN_COLUMNS + column) * 2
                val entry = (tsa[at].toInt() and 0xFF) or ((tsa[at + 1].toInt() and 0xFF) shl 8)
                val tile = entry + (SPELL_PALETTE shl 12) + SPELL_CHR
                val target = row * 32 + if (mirrored) SCREEN_COLUMNS - 1 - column else column
                map[target] = (if (mirrored) tile xor HFLIP else tile).toShort()
            }
        }
        hw.enableBgSyncByMask(BG1_SYNC)
    }

    private fun position(anim: Anim): Int = if (anim.state2 and POS_RIGHT == 0) 0 else 1

    private companion object {
        const val POS_RIGHT = 1 shl 9
        const val WHITE: Short = 0x7FFF
        const val FLASH_FRAMES = 4

        /** `OBJPAL_BANIM_SPELL_BG`, `VRAMOFF_BANIM_SPELL_BG` and its first tile. */
        const val SPELL_PALETTE = 1
        const val SPELL_VRAM = 0x2000
        const val SPELL_CHR = 0x100
        const val PALETTE_BYTES = 0x20
        const val TSA_BYTES = 0x800
        const val SCREEN_COLUMNS = 30
        const val SCREEN_ROWS = 20
        const val HFLIP = 1 shl 10
        const val BG1_SYNC = 1 shl 1
        /** BG1's offset when a ranged fight's picture is on the left or the right fighter. */
        const val ASIDE_LEFT = 0x18
        const val ASIDE_RIGHT = 0xE8

        const val WIN0_BLEND_BIT = 5
        const val WOUT_BLEND_BIT = 21
        const val CRITICAL_FRAMES = 0x11

        const val IMG_NO_DAMAGE_MISS = 0x085BA0B8
        const val LETTERS_VRAM = 0x12000
        const val SCRIPT_NO_DAMAGE = 0x085C81A4
        const val SCRIPT_MISS = 0x085C8218
        const val SCRIPT_WORDS = 29
        const val HOLD_LAST = 2
        const val LETTERS_FRAMES = 0x32
        const val LETTERS_HEIGHT = 0x28
        const val LETTERS_OAM2_LEFT = 0x6100
        const val LETTERS_OAM2_RIGHT = 0x5100

        val IMPACT = Impact(0x085E8D88, 0x085E9150, 0x085D8DF4)
        val PIERCE_IMPACT = Impact(0x085D0FD0, 0x085D1470, 0x085D8E9C)

        val CRITICAL = Critical(
            0x085E7028, 0x085E8108, 0x085E8308, 0x085E87A8,
            ShortArray(16) { 1 },
        )
        val PIERCE_CRITICAL = Critical(
            0x085CFB70, 0x085D0820, 0x085D0A20, 0x085D0CE0,
            shortArrayOf(2, 1, 1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 4, 4),
        )
    }
}
