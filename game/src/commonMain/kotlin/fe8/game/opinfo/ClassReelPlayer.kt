package fe8.game.opinfo

import fe8.game.RomView
import fe8.game.SoundWrapper
import gbafe.core.math.Interpolate
import gbafe.input.KeyStatus
import gbafe.render.BgAffin
import gbafe.render.BgHardware
import gbafe.render.BgTilemap
import gbafe.render.OamBuffer
import gbafe.render.SpriteLayers
import gbafe.render.SpriteObject

/**
 * Runtime host wiring [ClassReel], [ClassNameIntro], [ClassIntroSprites], [ClassInfoDisplay],
 * and [ClassReelWire] to real ROM `gClassReel*` tables, [BgHardware] VRAM/OAM/palette state,
 * and [SoundWrapper] BGM/SFX (`BA-reel-w2`, `BUG-dev1b`).
 *
 * Mirrors `src/opinfo.c` display setup:
 * - Class-name intro runs in **mode 1** with affine BG2 (`Tsa_ClassReel_LensFlare` via
 *   [BgTilemap.applyByteTsa]), bottom-row-first BG0/BG1 TSA ([BgTilemap.applyTsa]), 2D-mapped
 *   OBJ letter glyphs (`gUnknown_08A2F2C0` via `Copy2dChr`) drawn with affine scaling and palette
 *   fades (`sub_80B2A14`), weapon-rank icon sprites (`sSpriteLut_08A2F1D0`), lens flare sweep, and
 *   burst bubbles.
 * - Class showcase runs in **mode 0** with `Img_ClassReel_InfoBg` (BG3), `Img_ClassReel_UiBox`
 *   (BG2), stat labels/values (BG0), `WIN0` vertical wipe-in, `Img_ClassReel_ClassNameLetters` +
 *   `sSpriteLut_GaugePips` (layer 13), and `gClassDisplayFontData` class-name banner sprites
 *   (layer 4).
 *
 * Pre-allocates all buffers and proc states so steady-state frames allocate `0 B/frame`.
 * Showcase unit/terrain mini-anims (`EkrUnitMainMini`/`EkrTerrainfx`) and class description text
 * are wired directly from ROM tables (`BUG-dev1c`); spell FX remain documented in
 * `docs/MANUAL_TEST.md`.
 */
public class ClassReelPlayer(
    private val rom: RomView,
    private val hw: BgHardware,
    private val sprites: SpriteLayers,
    private val oam: OamBuffer,
    private val keys: KeyStatus,
    private val sound: SoundWrapper,
    private val onSetNextGameAction: (actionId: Int) -> Unit,
    private val getMsgString: (textId: Int) -> ByteArray = { EMPTY_BYTES },
    private val drawShowcaseStats: (stats: IntArray, hasMagicRank: Boolean) -> Unit = { _, _ -> },
    private val drawShowcaseDesc: (textId: Int) -> Unit = { _ -> },
) {
    /** `sSprite_08A2EF48`: 16x32 tall affine double-size letter sprite (`OAM2_LAYER(1)`). */
    private val letterObj: SpriteObject = SpriteObject(
        id = S_SPRITE_LETTER,
        data = shortArrayOf(1, 0x8300.toShort(), 0x8000.toShort(), 0x0400),
    )

    /** `sSpriteLut_GaugePips` (`0x08A2F180`): 1..4 unit pips using tiles `0x13F..0x13C`, layer 2. */
    private val pipObjs: Array<SpriteObject> = Array(4) { idx ->
        SpriteObject(
            id = S_SPRITE_GAUGE_PIP_BASE + idx * 8,
            data = shortArrayOf(1, 0x0000, 0x0000, ((0x13F - idx) or 0x0800).toShort()),
        )
    }

    /** `sSpriteLut_08A2F1D0`: 8 weapon-type 32x32 sprites at `OBJ_CHR_ADDR(0x300)`. */
    private val weaponIconObjs: Array<SpriteObject> = Array(8) { idx ->
        SpriteObject(
            id = S_SPRITE_WEAPON_BASE + idx * 8,
            data = shortArrayOf(1, 0x0000, 0x8000.toShort(), (0x700 + idx * 4).toShort()),
        )
    }

    /** `Sprite_ClassIntroBurstBubble` (`0x08A2F1F0`). */
    private val burstBubbleObj: SpriteObject = SpriteObject(
        id = S_SPRITE_BURST_BUBBLE,
        data = shortArrayOf(1, 0x0000, 0x4000, 0x0780),
    )

    /** Pre-allocated scratch buffers (`0 B/frame`). */
    private val tsaBuf: ByteArray = ByteArray(0x2000)
    private val glyphBuf: ByteArray = ByteArray(0x200)
    private val classNameBytes: ByteArray = ByteArray(32)
    private var classNameLen: Int = 0
    private var introBaseX: Int = 0

    /** Pre-allocated showcase class-name glyph cache (`ClassStatsDisplay_Init`, max 14 chars). */
    private val showcaseGlyphObjs: Array<SpriteObject?> = arrayOfNulls(MAX_SHOWCASE_NAME_CHARS)
    private val showcaseGlyphXBase: IntArray = IntArray(MAX_SHOWCASE_NAME_CHARS)
    private val showcaseGlyphWidth: IntArray = IntArray(MAX_SHOWCASE_NAME_CHARS)
    private val showcaseGlyphYBase: IntArray = IntArray(MAX_SHOWCASE_NAME_CHARS)
    private var showcaseGlyphCount: Int = 0
    private var showcaseNameTotalWidth: Int = 0
    private var showcaseNameSlideX: Int = 100

    /** Pre-allocated state objects to keep steady frames at `0 B/frame`. */
    private var activeIntro: ClassNameIntro.ProcState? = null
    private var activeDisplay: ClassInfoDisplay.DisplayProcState? = null
    private var activeStats: ClassInfoDisplay.StatsProcState? = null
    private val letterStates: Array<ClassIntroSprites.LetterProcState> =
        Array(ClassNameIntro.MAX_LETTERS) { ClassIntroSprites.LetterProcState(charIndex = it) }
    private val activeLetters: BooleanArray = BooleanArray(ClassNameIntro.MAX_LETTERS)
    private val iconState: ClassIntroSprites.IconProcState = ClassIntroSprites.IconProcState(0)
    private var iconActive: Boolean = false
    private var iconPhase: Int = ICON_NONE
    private var flareActive: Boolean = false
    private var flareFrame: Int = 0
    private var flareAngle: Int = 0
    private var burstActive: Boolean = false
    private var burstDelay: Int = 0
    private var burstFrame: Int = 0
    private var burstScaleIdx0: Int = 0
    private var burstScaleIdx1: Int = 0
    private var burstScaleIdx2: Int = 0

    /** Pre-allocated showcase mini battle-anim & terrain buffers. */
    private val miniScrBuf: ByteArray = ByteArray(0x4000)
    private val miniOamBuf: ByteArray = ByteArray(0x6000)
    private val miniPalBuf: ByteArray = ByteArray(0x100)
    private val terrainImgBuf: ByteArray = ByteArray(0x2000)
    private val singleOamBuf: ShortArray = ShortArray(4)
    private val parsedScript: ArrayList<ClassInfoDisplay.ScriptStep> = ArrayList(16)
    private var miniHasBanim: Boolean = false
    private var miniStandSheet: Int = 0
    private var miniStandOam: Int = 0
    private var miniAtkSheet: Int = 0
    private var miniAtkOam: Int = 0
    private var miniFarSheet: Int = 0
    private var miniFarOam: Int = 0
    private var miniLastSheet: Int = 0
    private var miniActiveOam: Int = 0
    private var miniTerrainL: Int = -1
    private var miniTerrainR: Int = -1
    private var lastEntPtr: Int = 0
    private var lastDescTextId: Int = 0

    private val showcaseStats: IntArray = IntArray(6)
    private val fallbackScript: List<ClassInfoDisplay.ScriptStep> = listOf(
        ClassInfoDisplay.ScriptStep(ClassInfoDisplay.OP_WAIT_FRAMES, 120),
        ClassInfoDisplay.ScriptStep(ClassInfoDisplay.OP_END),
    )
    private var introPhase: Int = INTRO_NONE
    private var introHoldTimer: Int = 0
    private var displayPhase: Int = DISPLAY_NONE
    private var displayHoldTimer: Int = 0
    private var miniAnimBlocking: Boolean = false
    private var miniAnimTimer: Int = 0
    private var bgmFadedOut: Boolean = false
    private var efxAnimeDrvActive: Boolean = false
    private var win0Top: Int = 80
    private var win0Bottom: Int = 80
    private var showcaseX: Int = 240
    private var lastClassId: Int = 0
    private var lastSoundFadeSpeed: Int = 0

    /** Current active class ID from ROM `ClassReelEnt.classId`. */
    public val currentClassId: Int get() = lastClassId

    /** True while `EfxAnimeDrv` is active for the Class Reel. */
    public val isAnimeDrvActive: Boolean get() = efxAnimeDrvActive

    /** Last BGM fade speed passed to [SoundWrapper.fadeOutBgm]. */
    public val lastFadeSpeed: Int get() = lastSoundFadeSpeed

    /** Current showcase description message ID from ROM `ClassReelEnt.descTextId`. */
    public val currentDescTextId: Int get() = lastDescTextId

    /** True when the active showcase loaded real ROM `banim_data` frames for `EkrUnitMainMini`. */
    public val hasMiniBanimLoaded: Boolean get() = miniHasBanim

    /** Current horizontal X anchor for the showcase mini battle animation and terrain platforms. */
    public val currentShowcaseX: Int get() = showcaseX

    /** Left terrain platform index for the active showcase (`-1` if none). */
    public val miniTerrainLeft: Int get() = miniTerrainL

    /** Right terrain platform index for the active showcase (`-1` if none). */
    public val miniTerrainRight: Int get() = miniTerrainR

    /** Copies [palCount] 16-color palettes (32 bytes each) from ROM into `hw.palette`. */
    private fun applyRomPalettes(srcAddr: Int, dstBank: Int, palCount: Int = 1) {
        if (!rom.isWholeRom) return
        val dstBase = dstBank * 16
        val colors = palCount * 16
        for (i in 0 until colors) {
            if (dstBase + i < hw.palette.size) {
                hw.palette[dstBase + i] = rom.u16(srcAddr + i * 2).toShort()
            }
        }
    }

    /** `Copy2dChr`: copies [width]x[height] packed 4bpp tiles from [src] to 32-tile-wide VRAM. */
    private fun copy2dChr(src: ByteArray, dstVramOffset: Int, width: Int, height: Int) {
        val rowBytes = width * TILE_BYTES
        for (row in 0 until height) {
            val srcOff = row * rowBytes
            val dstOff = dstVramOffset + row * VRAM_ROW_BYTES
            if (dstOff + rowBytes <= hw.vram.size && srcOff + rowBytes <= src.size) {
                src.copyInto(hw.vram, dstOff, srcOff, srcOff + rowBytes)
            }
        }
    }

    /** Clears blend config back to default off state. */
    private fun setDefaultColorEffects() {
        hw.lcd.setBlendConfig(0, 0, 0, 0)
        hw.lcd.setBlendTargetA(0, 0, 0, 0, 0)
        hw.lcd.setBlendTargetB(0, 0, 0, 0, 0)
        hw.lcd.setBlendBackdropA(0)
        hw.lcd.setBlendBackdropB(0)
    }

    /** Sets BG0..BG3 priorities (`BGxCNT` bits 0..1). */
    private fun setBgPriorities(p0: Int, p1: Int, p2: Int, p3: Int) {
        val bgCnt = hw.lcd.bgCnt
        bgCnt[0] = (bgCnt[0] and 3.inv()) or (p0 and 3)
        bgCnt[1] = (bgCnt[1] and 3.inv()) or (p1 and 3)
        bgCnt[2] = (bgCnt[2] and 3.inv()) or (p2 and 3)
        bgCnt[3] = (bgCnt[3] and 3.inv()) or (p3 and 3)
    }

    /** Sets `DISPCNT` video mode bits 0..2. */
    private fun setDispMode(mode: Int) {
        hw.lcd.dispcnt = (hw.lcd.dispcnt and 7.inv()) or (mode and 7)
    }

    /**
     * Loads the class name (`sub_80B369C`), expanding `"Kn."` to `"Knight"` into [classNameBytes],
     * and returns its length (capped at [MAX_LETTERS_SAFE]).
     */
    private fun loadClassName(classId: Int): Int {
        classNameLen = 0
        if (!rom.isWholeRom || classId < 1) return 0
        val nameTextId = rom.u16(G_CLASS_DATA + (classId - 1) * CLASS_DATA_SIZE)
        val raw = getMsgString(nameTextId)
        var i = 0
        var out = 0
        while (i < raw.size && raw[i] != 0.toByte() && out < classNameBytes.size - 1) {
            // sub_80B369C: replace "Kn." with "Knight"
            if (i + 2 < raw.size &&
                raw[i] == 'K'.code.toByte() &&
                raw[i + 1] == 'n'.code.toByte() &&
                raw[i + 2] == '.'.code.toByte()
            ) {
                for (ch in KNIGHT_BYTES) {
                    if (out < classNameBytes.size - 1) classNameBytes[out++] = ch
                }
                i += 3
            } else {
                classNameBytes[out++] = raw[i++]
            }
        }
        classNameBytes[out] = 0
        classNameLen = out
        return out
    }

    /** Loads a ROM `SpriteObject` (`count`, then `count * 3` halfwords) for `gClassDisplayFontData`. */
    private fun readRomSpriteObject(addr: Int): SpriteObject? {
        if (!rom.isWholeRom || addr < 0x08000000) return null
        val count = rom.u16(addr)
        if (count == 0 || count > 8) return null
        val data = ShortArray(1 + count * 3)
        for (i in data.indices) {
            data[i] = rom.u16(addr + i * 2).toShort()
        }
        return SpriteObject(addr, data)
    }

    /** Pre-loads showcase class-name glyphs (`ClassStatsDisplay_Init`) from `gClassDisplayFontData`. */
    private fun loadShowcaseNameGlyphs(classId: Int) {
        showcaseGlyphCount = 0
        showcaseNameTotalWidth = 0
        if (!rom.isWholeRom || classId < 1) return
        val len = loadClassName(classId)
        val count = minOf(len, MAX_SHOWCASE_NAME_CHARS)
        for (i in 0 until count) {
            val ch = (classNameBytes[i].toInt() and 0xFF).toChar()
            val fontIdx = ClassNameIntro.getClassDisplayFontInfo(ch)
            if (fontIdx >= 0) {
                val entryAddr = G_CLASS_DISPLAY_FONT_DATA + fontIdx * 8
                val spritePtr = rom.u32(entryAddr)
                val xBase = rom.u8(entryAddr + 4).toByte().toInt()
                val width = rom.u8(entryAddr + 5).toByte().toInt()
                val yBase = rom.u8(entryAddr + 6).toByte().toInt()
                showcaseGlyphObjs[i] = readRomSpriteObject(spritePtr)
                showcaseGlyphXBase[i] = xBase
                showcaseGlyphWidth[i] = width
                showcaseGlyphYBase[i] = yBase
                showcaseNameTotalWidth += width - xBase
            } else {
                showcaseGlyphObjs[i] = null
                showcaseGlyphXBase[i] = 0
                showcaseGlyphWidth[i] = 4
                showcaseGlyphYBase[i] = 0
                showcaseNameTotalWidth += 4
            }
        }
        showcaseGlyphCount = count
    }

    /** Live `ClassReel.Env` backed by ROM `gClassReelOrderedLut`, [hw], and [sound]. */
    public val reelEnv: ClassReel.Env = object : ClassReel.Env {
        override fun heldKeys(): Int = keys.heldKeys

        override fun classReelEntryPtr(classSet: Int, index: Int): Int {
            if (!rom.isWholeRom) {
                return if (index == 0) G_CLASS_REEL_DATA else 0
            }
            val safeSet = classSet.coerceIn(0, CLASS_SET_COUNT - 1)
            val baseIdx = rom.u8(S_CLASS_REEL_CLASS_SET_LUT + safeSet)
            val lutAddr = G_CLASS_REEL_ORDERED_LUT + (baseIdx + index) * 4
            return rom.u32(lutAddr)
        }

        override fun findClassReelProc(): ClassReel.ProcState? = wire.activeReel

        override fun setupBackgrounds() {
            // ClassReel_Init: SetupBackgrounds(NULL), mode 0.
            setDispMode(0)
            hw.setupBackgrounds(null)
            setDefaultColorEffects()
            hw.lcd.setWinEnable(0, 0, 0)
            hw.enableBgSyncByMask(0xF)
            hw.enablePaletteSync()
        }

        override fun newEfxAnimeDrvProc() {
            efxAnimeDrvActive = true
        }

        override fun endEfxAnimeDrvProc() {
            efxAnimeDrvActive = false
        }

        override fun resetClassReelSpell() {
            miniAnimBlocking = false
            miniAnimTimer = 0
        }

        override fun disableAllDisplay() {
            hw.lcd.setDispEnable(0, 0, 0, 0, 0)
        }

        override fun resetBgPositions() {
            for (bg in 0..3) {
                hw.lcd.setBgPosition(bg, 0, 0)
            }
        }

        override fun endFadeProcs() {
            setDefaultColorEffects()
        }

        override fun endAllChildren(proc: ClassReel.ProcState) {
            clearSubProcs()
        }

        override fun fadeOutBgm(speed: Int) {
            bgmFadedOut = true
            lastSoundFadeSpeed = speed
            sound.fadeOutBgm(speed)
        }

        override fun setNextGameActionId(actionId: Int) {
            onSetNextGameAction(actionId)
        }

        override fun startClassNameIntro(proc: ClassReel.ProcState, entPtr: Int) {
            val classId = if (rom.isWholeRom && entPtr != 0) rom.u8(entPtr + OFF_CLASS_ID) else 1
            lastClassId = classId
            val intro = ClassNameIntro.startClassNameIntro(entPtr, classId)
            activeIntro = intro
            introPhase = INTRO_IN
            introHoldTimer = 0
            ClassNameIntro.classIntroInit(introEnv, intro)
        }

        override fun startClassAnimDisplay(proc: ClassReel.ProcState, entPtr: Int) {
            val classId = if (rom.isWholeRom && entPtr != 0) rom.u8(entPtr + OFF_CLASS_ID) else 1
            lastClassId = classId
            lastEntPtr = entPtr
            lastDescTextId = if (rom.isWholeRom && entPtr != 0) rom.u32(entPtr) else 0
            readClassStats(classId)
            val script = loadShowcaseScript(entPtr)
            val disp = ClassInfoDisplay.startClassAnimDisplay(
                classReelEnt = entPtr,
                script = script,
                stats = showcaseStats,
            )
            activeDisplay = disp
            activeStats = ClassInfoDisplay.startClassStatsDisplay(disp)
            displayPhase = DISPLAY_WINDOW_IN
            displayHoldTimer = 0
            ClassInfoDisplay.init(infoEnv, disp)
        }

        override fun cleanupReelResources() {
            clearSubProcs()
            setDefaultColorEffects()
            setDispMode(0)
            hw.lcd.setWinEnable(0, 0, 0)
            hw.lcd.setDispEnable(0, 0, 0, 0, 0)
            for (bg in 0..3) {
                hw.lcd.setBgPosition(bg, 0, 0)
            }
            oam.clear(0, OamBuffer.OBJ_COUNT)
        }
    }

    /** Live `ClassIntroSprites.Env` matching `sub_80B2A14` and `ClassIntroIcon_*`. */
    private val spriteEnv: ClassIntroSprites.Env = object : ClassIntroSprites.Env {
        override fun drawLetterAffine(
            charIndex: Int,
            x: Int,
            y: Int,
            scaleX: Int,
            scaleY: Int,
            alpha: Int,
        ) {
            // sub_80B2A14: copy faded palette from OBJ bank 0 (0x100) into bank (charIndex + 1).
            if (charIndex !in 0..13) return
            val palBank = charIndex + 1
            val dstBase = 0x100 + palBank * 16
            val fadeOff = alpha.coerceIn(0, 15)
            for (i in 1 until 16) {
                val srcIdx = 0x100 + minOf(0xF, i + fadeOff)
                if (dstBase + i < hw.palette.size) {
                    hw.palette[dstBase + i] = hw.palette[srcIdx]
                }
            }
            hw.enablePaletteSync()

            if (scaleY <= 8) return
            val clampedX = if (scaleX < 8) 8 else scaleX
            val pa = (0x10000 / clampedX).toShort().toInt()
            val pd = (0x10000 / scaleY).toShort().toInt()
            oam.setObjAffine(charIndex, pa, 0, 0, pd)

            val layerBits = if (fadeOff != 0) 0x0800 else 0x0400
            val oam1 = (x and 0x1FF) or (charIndex shl 9)
            val oam0 = y and 0x1FF
            val oam2 = charIndex * 2 + (palBank shl 12) + layerBits
            sprites.putExt(4, oam1, oam0, letterObj, oam2)
        }

        override fun clearLetterProcSlot(charIndex: Int) {
            if (charIndex in activeLetters.indices) {
                activeLetters[charIndex] = false
            }
        }

        override fun loadIconGfx(proc: ClassIntroSprites.IconProcState): Int {
            // ClassIntroIcon_Init: zero OBJ pal 15 (0x1F0) and BG pal 4 (0x40), collect baseRanks.
            for (i in 0 until 16) {
                hw.palette[0x1F0 + i] = 0
                hw.palette[0x40 + i] = 0
            }
            var mask = 0
            var count = 0
            if (rom.isWholeRom && proc.classId >= 1) {
                val classAddr = G_CLASS_DATA + (proc.classId - 1) * CLASS_DATA_SIZE
                for (i in 0 until 8) {
                    if (rom.u8(classAddr + OFF_BASE_RANKS + i) != 0) {
                        mask = mask or (1 shl i)
                        count++
                    }
                }
            }
            proc.unk2e = mask
            proc.numIcons = count
            hw.enablePaletteSync()
            return count
        }

        override fun updateIconPaletteFade(fade: Int, numIcons: Int, unk2e: Int) {
            // sub_80B30FC: fade weapon palette (OBJ bank 14) into OBJ bank 15 & BG bank 4 (filigree).
            val offset = fade.coerceIn(0, 16)
            for (i in 0 until 16) {
                val colorIdx = if (offset + i < 16) offset + i else 15
                val color = hw.palette[0x1E0 + colorIdx]
                hw.palette[0x1F0 + i] = color
                hw.palette[0x40 + i] = color
            }
            hw.enablePaletteSync()

            var x = ((8 - numIcons) shl 4) - 8
            for (i in 0 until 8) {
                if ((unk2e shr i) and 1 != 0) {
                    sprites.putExt(4, x and 0x1FF, 0x50, weaponIconObjs[i], 0xF shl 12)
                    x += 0x20
                }
            }
        }
    }

    /** Live `ClassNameIntro.Env` matching `src/opinfo.c: ClassIntro_Init` (`f01620`..`f01800`). */
    public val introEnv: ClassNameIntro.Env = object : ClassNameIntro.Env {
        override fun initIntroGraphics(proc: ClassNameIntro.ProcState) {
            // ClassIntro_Init: mode 1 (BG2 affine), BG0/BG1/BG3 prio 3, BG2 prio 0 & screenSize 1.
            hw.setupBackgrounds(INTRO_BG_CONFIG)
            setDispMode(1)
            setBgPriorities(3, 3, 0, 3)
            hw.lcd.bgCnt[2] = (hw.lcd.bgCnt[2] and 0xE000.inv()) or 0x4000
            hw.lcd.setDispEnable(0, 1, 1, 0, 1)
            hw.lcd.setWinEnable(0, 0, 0)
            hw.lcd.setBlendConfig(1, 0, 0x10, 0)
            hw.lcd.setBlendTargetA(0, 0, 1, 0, 0)
            hw.lcd.setBlendTargetB(1, 1, 0, 0, 1)
            hw.fill(hw.mapBuffer(0), 0)

            activeLetters.fill(false)
            iconActive = false
            iconPhase = ICON_NONE
            flareActive = false
            burstActive = false

            if (rom.isWholeRom) {
                applyRomPalettes(PAL_OPINFO_ICON_BASE, 0x10, 1)

                val nameLen = loadClassName(proc.classId)
                proc.classNameLength = minOf(nameLen, ClassNameIntro.MAX_LETTERS)
                var tileDst = 0
                for (i in 0 until proc.classNameLength) {
                    val code = classNameBytes[i].toInt() and 0xFF
                    var glyphPtr = rom.u32(G_CLASS_INTRO_FONT_LUT + code * 4)
                    if (glyphPtr == 0) {
                        glyphPtr = rom.u32(G_CLASS_INTRO_FONT_LUT + 'X'.code * 4)
                    }
                    if (glyphPtr != 0) {
                        rom.decompressInto(glyphPtr, glyphBuf, 0)
                        copy2dChr(glyphBuf, OBJ_VRAM0 + tileDst, 2, 4)
                    }
                    tileDst += 0x40
                }
                introBaseX = ((240 - proc.classNameLength * 12) shr 1) - 8

                applyRomPalettes(PAL_OPINFO_WEAPON_SPRITES, 0x1E, 1)
                applyRomPalettes(PAL_OPINFO_WEAPON_SPRITES, 0x1F, 1)
                rom.decompressInto(IMG_CLASS_REEL_BIG_WEAPON_SPRITES, hw.vram, OBJ_VRAM0 + 0x300 * 0x20)

                // BG0: filigree (bottom-row-first halfword TSA at row 7, palette 4).
                rom.decompressInto(IMG_CLASS_REEL_FILIGREE, hw.vram, 0x0)
                rom.decompressInto(TSA_CLASS_REEL_FILIGREE, tsaBuf, 0)
                BgTilemap.applyTsa(hw.mapBuffer(0), 7 * 32, tsaBuf, 0, 4 shl 12)

                // BG1: class name background banner (bottom-row-first halfword TSA, palette 5).
                rom.decompressInto(IMG_CLASS_REEL_NAME_BG, hw.vram, 0x40 * 0x20)
                rom.decompressInto(TSA_CLASS_REEL_NAME_BG, tsaBuf, 0)
                BgTilemap.applyTsa(hw.mapBuffer(1), 0, tsaBuf, 0, 0x40 or (5 shl 12))
                applyRomPalettes(PAL_CLASS_REEL_NAME_BG, 5, 1)

                // BG2: affine lens flare (8-bit byte TSA, 32 bytes/row = linebits 5).
                rom.decompressInto(IMG_CHAPTER_INTRO_LENS_FLARE, hw.vram, 0x400 * 0x20)
                val flareTsa = rom.blob(TSA_CLASS_REEL_LENS_FLARE)
                BgTilemap.applyByteTsa(hw.mapBuffer(2), flareTsa.data, flareTsa.offset, 0, 5)
                applyRomPalettes(PAL_CHAPTER_INTRO_LENS_FLARE, 0, 3)
            } else {
                proc.classNameLength = 6
                introBaseX = 48
            }

            hw.enableBgSyncByMask(0x7)
            hw.enablePaletteSync()
            startLetter(proc, 0)
        }

        override fun startIconAndFlare(proc: ClassNameIntro.ProcState) {
            iconState.timer = 0
            iconState.numIcons = 0
            iconState.unk2e = 0
            iconState.broken = false
            for (i in 0 until 16) {
                hw.palette[0x1F0 + i] = 0
                hw.palette[0x40 + i] = 0
            }
            loadIconForClass(proc.classId)
            hw.enablePaletteSync()
            iconActive = true
            iconPhase = ICON_FADE_IN

            // ClassIntroFlare_Init: enable BG0 alongside BG1/BG2/OBJ.
            flareActive = true
            flareFrame = 0
            flareAngle = 0
            hw.lcd.setDispEnable(1, 1, 1, 0, 1)

            // ClassIntroBurst_Init follows after 30-frame PROC_SLEEP.
            burstActive = true
            burstDelay = 30
            burstFrame = 0
            burstScaleIdx0 = 0
            burstScaleIdx1 = 0
            burstScaleIdx2 = 0
        }

        override fun startLetter(proc: ClassNameIntro.ProcState, index: Int) {
            if (index !in activeLetters.indices) return
            val ls = letterStates[index]
            ClassIntroSprites.letterInit(ls, parentBaseX = introBaseX)
            ls.broken = false
            activeLetters[index] = true
        }

        override fun breakLetter(proc: ClassNameIntro.ProcState, index: Int) {
            if (index in activeLetters.indices) {
                letterStates[index].broken = true
            }
        }

        override fun gotoIconFadeOut(proc: ClassNameIntro.ProcState) {
            if (iconActive) {
                iconState.timer = 0
                iconPhase = ICON_FADE_OUT
            }
        }

        override fun enableOnlyBg1() {
            hw.lcd.setDispEnable(0, 1, 0, 0, 0)
        }

        override fun endAllChildren(proc: ClassNameIntro.ProcState) {
            activeLetters.fill(false)
            iconActive = false
            iconPhase = ICON_NONE
            flareActive = false
            burstActive = false
        }

        override fun setClassReelMode(mode: Int) {
            ClassReel.setClassReelMode(reelEnv, mode)
        }

        override fun setBlendBrighten(coeff: Int) {
            hw.lcd.setBlendConfig(2, 0, 0, coeff.coerceIn(0, 16))
            hw.lcd.setBlendBackdropA(1)
        }
    }

    /** Populates [iconState] weapon rank mask for [classId] without allocating a new state object. */
    private fun loadIconForClass(classId: Int) {
        var mask = 0
        var count = 0
        if (rom.isWholeRom && classId >= 1) {
            val classAddr = G_CLASS_DATA + (classId - 1) * CLASS_DATA_SIZE
            for (i in 0 until 8) {
                if (rom.u8(classAddr + OFF_BASE_RANKS + i) != 0) {
                    mask = mask or (1 shl i)
                    count++
                }
            }
        }
        iconState.unk2e = mask
        iconState.numIcons = count
    }

    /** Live `ClassInfoDisplay.Env` matching `src/opinfo.c: ClassInfoDisplay_Init` (`f01860`+). */
    public val infoEnv: ClassInfoDisplay.Env = object : ClassInfoDisplay.Env {
        override fun initShowcaseResources(proc: ClassInfoDisplay.DisplayProcState) {
            setDispMode(0)
            hw.setupBackgrounds(null)
            hw.lcd.setDispEnable(0, 0, 0, 0, 0)
            setDefaultColorEffects()
            hw.lcd.setWinEnable(0, 0, 0)
            setBgPriorities(2, 2, 2, 3)
            for (bg in 0..3) {
                hw.lcd.setBgPosition(bg, 0, 0)
            }

            if (rom.isWholeRom) {
                // BG3: class showcase info backdrop (8 palettes at 7..14).
                rom.decompressInto(IMG_CLASS_REEL_INFO_BG, hw.vram, 0x8000)
                applyRomPalettes(PAL_CLASS_REEL_INFO_BG, 7, 8)
                val infoTsa = rom.blob(TSA_CLASS_REEL_INFO_BG)
                BgTilemap.applyTsa(hw.mapBuffer(3), 0, infoTsa.data, infoTsa.offset, 7 shl 12)

                // BG2: UI frame box (palette 6).
                rom.decompressInto(IMG_CLASS_REEL_UI_BOX, hw.vram, 0x0)
                applyRomPalettes(PAL_UI_FRAME_A, 6, 1)
                val uiTsa = rom.blob(TSA_CLASS_REEL_UI_BOX)
                BgTilemap.applyTsa(hw.mapBuffer(2), 0, uiTsa.data, uiTsa.offset, 6 shl 12)

                // OBJ: class-name banner font + gauge pips at tiles 0x13C..0x13F (OBJ pal 4..5).
                rom.decompressInto(IMG_CLASS_REEL_CLASS_NAME_LETTERS, hw.vram, OBJ_VRAM0)
                applyRomPalettes(PAL_CLASS_REEL_CLASS_NAME_LETTERS, 0x14, 2)

                val classId = lastClassId
                val classAddr = if (classId >= 1) G_CLASS_DATA + (classId - 1) * CLASS_DATA_SIZE else 0
                var hasMagic = false
                if (classAddr != 0) {
                    for (rankIdx in 4..7) {
                        if (rom.u8(classAddr + OFF_BASE_RANKS + rankIdx) != 0) {
                            hasMagic = true
                            break
                        }
                    }
                }
                loadShowcaseNameGlyphs(classId)
                drawShowcaseStats(showcaseStats, hasMagic)
                if (lastDescTextId != 0) {
                    drawShowcaseDesc(lastDescTextId)
                }
                if (lastEntPtr != 0) {
                    loadMiniBanimAndTerrain(lastEntPtr)
                }
            }

            showcaseNameSlideX = 100
            hw.enableBgSyncByMask(0xF)
            hw.enablePaletteSync()
            miniAnimBlocking = false
            miniAnimTimer = 0
        }

        override fun setWin0Box(top: Int, bottom: Int) {
            win0Top = top.coerceIn(0, 160)
            win0Bottom = bottom.coerceIn(0, 160)
            hw.lcd.setDispEnable(1, 1, 1, 1, 1)
            hw.lcd.setWinEnable(1, 0, 0)
            hw.lcd.setWin0Layers(1, 1, 1, 1, 1)
            hw.lcd.setWOutLayers(0, 0, 0, 0, 0)
            hw.lcd.setWin0Box(0, win0Top, 240, win0Bottom)
        }

        override fun setAnimAndTerrainPos(x: Int) {
            showcaseX = x.coerceIn(0, 239)
        }

        override fun updateMiniAnimRound(roundType: Int) {
            miniAnimBlocking = true
            miniAnimTimer = 10
            if (miniHasBanim) {
                if (roundType == ClassInfoDisplay.ANIM_ROUND_NONCRIT_FAR) {
                    ensureMiniSheetLoaded(miniFarSheet, miniFarOam)
                } else {
                    ensureMiniSheetLoaded(miniAtkSheet, miniAtkOam)
                }
            }
            sound.playSoundEffect(0xD1)
        }

        override fun endMiniAnimBlock() {
            miniAnimBlocking = false
            miniAnimTimer = 0
            if (miniHasBanim) {
                ensureMiniSheetLoaded(miniStandSheet, miniStandOam)
            }
        }

        override fun isMiniAnimBlocking(): Boolean = miniAnimBlocking

        override fun teardownShowcaseResources() {
            setDefaultColorEffects()
            hw.lcd.setWinEnable(0, 0, 0)
            miniAnimBlocking = false
            miniAnimTimer = 0
        }

        override fun setClassReelMode(mode: Int) {
            ClassReel.setClassReelMode(reelEnv, mode)
        }

        override fun putGaugePip(x: Int, y: Int, pipLevel: Int) {
            val idx = (pipLevel - 1).coerceIn(0, 3)
            sprites.putExt(13, x and 0x1FF, y and 0xFF, pipObjs[idx], 0x4000)
        }
    }

    /** Underlying `ClassReelWire` state machine. */
    public val wire: ClassReelWire = ClassReelWire(reelEnv, introEnv, infoEnv)

    /** True while the title-idle Class Reel is running. */
    public val isActive: Boolean get() = wire.isActive

    /** Starts the Class Reel from title-screen idle timeout. */
    public fun startFromTitleIdle(classSet: Int = 0) {
        bgmFadedOut = false
        clearSubProcs()
        wire.startFromTitleIdle(classSet)
    }

    /** Advances one frame of the Class Reel and sub-procs (`0 B/frame`). */
    public fun stepFrame() {
        wire.stepFrame()
        if (!wire.isActive) return

        val intro = activeIntro
        if (intro != null) {
            stepIntro(intro)
        }

        val display = activeDisplay
        if (display != null) {
            stepDisplay(display)
        }
    }

    private fun clearSubProcs() {
        activeIntro = null
        activeDisplay = null
        activeStats = null
        introPhase = INTRO_NONE
        introHoldTimer = 0
        displayPhase = DISPLAY_NONE
        displayHoldTimer = 0
        miniHasBanim = false
        miniLastSheet = 0
        miniTerrainL = -1
        miniTerrainR = -1
        activeLetters.fill(false)
        iconActive = false
        iconPhase = ICON_NONE
        flareActive = false
        burstActive = false
    }

    private fun stepIntro(intro: ClassNameIntro.ProcState) {
        when (introPhase) {
            INTRO_IN -> {
                ClassNameIntro.classIntroLoopIn(introEnv, intro)
                drawActiveLetters()
                stepIcon()
                stepFlare()
                stepBurst()
                if (intro.broken) {
                    intro.broken = false
                    introPhase = INTRO_HOLD
                    introHoldTimer = 60
                }
            }
            INTRO_HOLD -> {
                drawActiveLetters()
                stepIcon()
                stepFlare()
                stepBurst()
                introHoldTimer--
                if (introHoldTimer <= 0) {
                    introPhase = INTRO_OUT
                }
            }
            INTRO_OUT -> {
                ClassNameIntro.classIntroLoopOut(introEnv, intro)
                drawActiveLetters()
                stepIcon()
                stepFlare()
                stepBurst()
                if (intro.broken) {
                    intro.broken = false
                    ClassNameIntro.disableAllExceptBg1(introEnv)
                    clearSubProcs()
                    wire.finishIntro(intro)
                }
            }
        }
    }

    private fun drawActiveLetters() {
        for (i in 0 until ClassNameIntro.MAX_LETTERS) {
            if (!activeLetters[i]) continue
            val ls = letterStates[i]
            if (!ls.broken) {
                if (ls.timer < 0x100 && ls.xPos >= 0) {
                    ClassIntroSprites.letterLoopFadeIn(spriteEnv, ls)
                    if (ls.broken) {
                        // Entered LoopDisplay phase: mark with timer = 0x100 sentinel.
                        ls.broken = false
                        ls.timer = 0x100
                    }
                } else {
                    spriteEnv.drawLetterAffine(i, ls.xPos, 0x18, 0x100, 0x100, 0)
                }
            } else {
                // LoopFadeOut: reset timer on first fade-out frame if coming from sentinel.
                if (ls.timer == 0x100) ls.timer = 0
                val t = ls.timer
                spriteEnv.drawLetterAffine(i, ls.xPos, 0x18, 0x100 + t, 0x100 - t, t / 16)
                if (t >= 0x100) {
                    activeLetters[i] = false
                } else {
                    ls.timer = t + 8
                }
            }
        }
    }

    private fun stepIcon() {
        if (!iconActive) return
        when (iconPhase) {
            ICON_FADE_IN -> {
                iconState.timer++
                val fade = if (iconState.timer >= 33) {
                    iconPhase = ICON_DISPLAY
                    0
                } else {
                    0x10 - (iconState.timer shr 1)
                }
                spriteEnv.updateIconPaletteFade(fade, iconState.numIcons, iconState.unk2e)
            }
            ICON_DISPLAY -> {
                spriteEnv.updateIconPaletteFade(0, iconState.numIcons, iconState.unk2e)
            }
            ICON_FADE_OUT -> {
                iconState.timer++
                val fade = iconState.timer shr 1
                if (fade >= 17) {
                    hw.lcd.setDispEnable(0, 1, 0, 0, 1)
                    iconActive = false
                    iconPhase = ICON_NONE
                } else {
                    spriteEnv.updateIconPaletteFade(fade, iconState.numIcons, iconState.unk2e)
                }
            }
        }
    }

    private fun stepFlare() {
        if (!flareActive) return
        val frame = flareFrame
        var pulse: Int
        val alpha: Int
        if (frame < 30) {
            pulse = Interpolate.interpolate(Interpolate.RCUBIC, 4, 50, frame, 30)
            alpha = Interpolate.interpolate(Interpolate.RSQUARE, 0, 16, frame, 30)
        } else {
            pulse = Interpolate.interpolate(Interpolate.LINEAR, 50, 100, frame - 30, 30)
            alpha = Interpolate.interpolate(Interpolate.LINEAR, 16, 0, frame - 30, 30)
        }
        if (pulse > 49) pulse = 100 - pulse
        val anchorX = Interpolate.interpolate(Interpolate.LINEAR, 0, 214, frame, 60)
        val anchorY = Interpolate.interpolate(Interpolate.LINEAR, 16, 128, frame, 60)
        val lcd = hw.lcd
        BgAffin.rotScaling(lcd, 2, flareAngle, 0, 0, pulse * 5 + 0x80, pulse * 5 + 0x80)
        BgAffin.scaling(lcd, 2, 0x100, 0x100)
        BgAffin.anchoring(lcd, 2, anchorX, anchorY, 0x50, 0x48)
        flareAngle = (flareAngle - 64).toShort().toInt()
        lcd.setBlendConfig(1, alpha, 0x10, 0)
        flareFrame++
        if (flareFrame > 59) {
            flareActive = false
            hw.lcd.setDispEnable(1, 1, 0, 0, 1)
        }
    }

    private fun stepBurst() {
        if (!burstActive) return
        if (burstDelay > 0) {
            burstDelay--
            return
        }
        if (burstScaleIdx0 < 71) {
            val s = Interpolate.interpolate(Interpolate.RSQUARE, 288, 16, burstScaleIdx0, 70)
            val inv = (0x10000 / maxOf(8, s)).toShort().toInt()
            oam.setObjAffine(21, inv, 0, 0, inv)
            burstScaleIdx0++
        }
        putBurstPair(21, 215, 17)
        if (burstScaleIdx1 < 71) {
            val s = Interpolate.interpolate(Interpolate.LINEAR, 288, 16, burstScaleIdx1, 70)
            val inv = (0x10000 / maxOf(8, s)).toShort().toInt()
            oam.setObjAffine(22, inv, 0, 0, inv)
            burstScaleIdx1++
        }
        putBurstPair(22, 192, 32)
        if (burstScaleIdx2 < 71) {
            val s = Interpolate.interpolate(Interpolate.SQUARE, 288, 16, burstScaleIdx2, 70)
            val inv = (0x10000 / maxOf(8, s)).toShort().toInt()
            oam.setObjAffine(23, inv, 0, 0, inv)
            burstScaleIdx2++
        }
        putBurstPair(23, 169, 47)
        burstFrame++
        if (burstScaleIdx2 > 70) {
            burstActive = false
        }
    }

    private fun putBurstPair(affineId: Int, dstX: Int, dstY: Int) {
        val x = Interpolate.interpolate(Interpolate.RCUBIC, 120, dstX, burstFrame, 70)
        val y = Interpolate.interpolate(Interpolate.RCUBIC, 80, dstY, burstFrame, 70)
        val affineBits = affineId shl 9
        sprites.putExt(4, ((x - 8) and 0x1FF) or affineBits, ((y - 8) and 0x1FF) or 0x100, burstBubbleObj, 0xF shl 12)
        sprites.putExt(
            4,
            ((232 - x) and 0x1FF) or affineBits,
            ((152 - y) and 0x1FF) or 0x100,
            burstBubbleObj,
            0xF shl 12,
        )
    }

    private fun stepDisplay(display: ClassInfoDisplay.DisplayProcState) {
        if (miniAnimTimer > 0) {
            miniAnimTimer--
            if (miniAnimTimer == 0) miniAnimBlocking = false
        }
        when (displayPhase) {
            DISPLAY_WINDOW_IN -> {
                ClassInfoDisplay.loopWindowIn(infoEnv, display)
                drawShowcaseNameAndStats()
                if (display.broken) {
                    display.broken = false
                    displayPhase = DISPLAY_SCRIPT_EXEC
                    // StartParallelWorker(sub_80B3C14, proc): 400-frame timer runs in parallel.
                    displayHoldTimer = 400
                }
            }
            DISPLAY_SCRIPT_EXEC -> {
                ClassInfoDisplay.execScript(infoEnv, display)
                drawShowcaseNameAndStats()
                if (--displayHoldTimer <= 0) {
                    clearSubProcs()
                    wire.finishShowcase()
                } else if (display.gotoLabel == 10) {
                    displayPhase = DISPLAY_HOLD
                } else {
                    displayPhase = DISPLAY_SCRIPT_LOOP
                }
            }
            DISPLAY_SCRIPT_LOOP -> {
                ClassInfoDisplay.loopScript(infoEnv, display)
                drawShowcaseNameAndStats()
                if (--displayHoldTimer <= 0) {
                    clearSubProcs()
                    wire.finishShowcase()
                } else if (display.broken) {
                    display.broken = false
                    displayPhase = DISPLAY_SCRIPT_EXEC
                }
            }
            DISPLAY_HOLD -> {
                drawShowcaseNameAndStats()
                if (--displayHoldTimer <= 0) {
                    clearSubProcs()
                    wire.finishShowcase()
                }
            }
        }
    }

    private fun drawShowcaseNameAndStats() {
        activeStats?.let { ClassInfoDisplay.statsDisplayLoop(infoEnv, it) }
        drawMiniAndTerrain()
        var x = ((120 - showcaseNameTotalWidth) / 2) + showcaseNameSlideX
        for (i in 0 until showcaseGlyphCount) {
            val obj = showcaseGlyphObjs[i]
            val xb = showcaseGlyphXBase[i]
            val w = showcaseGlyphWidth[i]
            val yb = showcaseGlyphYBase[i]
            if (obj != null) {
                sprites.putExt(4, (x - xb - 2) and 0x1FF, (5 - yb) and 0xFF, obj, 0x4000)
                x += w - xb
            } else {
                x += 4
            }
        }
    }

    private fun readU32(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    /**
     * Parses `ClassReelEnt.script` from ROM into [parsedScript], mapping `include/opinfo.h`
     * opcodes (`5=WAIT`, `6=DODGE`, `7=RETURN_ALT`, `8=ROUND_END`) to [ClassInfoDisplay.OP_*].
     */
    private fun loadShowcaseScript(entPtr: Int): List<ClassInfoDisplay.ScriptStep> {
        if (!rom.isWholeRom || entPtr == 0) return fallbackScript
        val scriptPtr = rom.u32(entPtr + OFF_SCRIPT)
        if ((scriptPtr ushr 24) != 0x08) return fallbackScript
        parsedScript.clear()
        for (i in 0 until 16) {
            val word = rom.u16(scriptPtr + i * 2)
            val romOp = word and 0xFF
            val extra = (word ushr 8) and 0xFF
            val op = when (romOp) {
                0 -> ClassInfoDisplay.OP_END
                1 -> ClassInfoDisplay.OP_HIT_CLOSE
                2 -> ClassInfoDisplay.OP_CRIT_CLOSE
                3 -> ClassInfoDisplay.OP_RETURN_TO_STANDING
                4 -> ClassInfoDisplay.OP_HIT_FAR
                5 -> ClassInfoDisplay.OP_WAIT_FRAMES
                6 -> ClassInfoDisplay.OP_DODGE
                7 -> ClassInfoDisplay.OP_RETURN_TO_STANDING_ALT
                8 -> ClassInfoDisplay.OP_ROUND_END
                else -> ClassInfoDisplay.OP_END
            }
            parsedScript.add(ClassInfoDisplay.ScriptStep(op, extra))
            if (op == ClassInfoDisplay.OP_END) break
        }
        return if (parsedScript.isEmpty()) fallbackScript else parsedScript
    }

    /**
     * Loads the showcase unit's `EkrUnitMainMini` animation (`banim_data[bid]`, optional
     * `character_battle_animation_palette_table[paletteId]`) and `EkrTerrainfx` close-distance
     * platform graphics (`battle_terrain_table[terrainL/terrainR]`).
     *
     * Spec: `src/opinfo.c` (`ClassInfoDisplay_Init`), `src/banim-ekrmainmini.c`.
     */
    private fun loadMiniBanimAndTerrain(entPtr: Int) {
        miniHasBanim = false
        miniLastSheet = 0
        miniStandSheet = 0
        miniStandOam = 0
        miniAtkSheet = 0
        miniAtkOam = 0
        miniFarSheet = 0
        miniFarOam = 0
        miniActiveOam = 0
        miniTerrainL = -1
        miniTerrainR = -1

        val paletteId = rom.u8(entPtr + OFF_PALETTE_ID).toByte().toInt()
        val factionPal = rom.u8(entPtr + OFF_FACTION_PAL)
        val banimId = rom.u8(entPtr + OFF_BANIM_ID)
        val terrainL = rom.u8(entPtr + OFF_TERRAIN_L).toByte().toInt()
        val terrainR = rom.u8(entPtr + OFF_TERRAIN_R).toByte().toInt()

        // EkrUnitMainMini: banim_data[bid], pos = 1 (oam_r), chr = 0x180, pal = 2.
        val entry = BANIM_DATA_ADDR + banimId * BANIM_ENTRY_STRIDE
        val modesAddr = rom.u32(entry + 12)
        val scrAddr = rom.u32(entry + 16)
        val oamAddr = rom.u32(entry + 20)
        val palAddr = rom.u32(entry + 28)
        if ((modesAddr ushr 24) == 0x08 && (scrAddr ushr 24) == 0x08 &&
            (oamAddr ushr 24) == 0x08 && (palAddr ushr 24) == 0x08
        ) {
            rom.decompressInto(scrAddr, miniScrBuf, 0)
            rom.decompressInto(oamAddr, miniOamBuf, 0)
            rom.decompressInto(palAddr, miniPalBuf, 0)
            if (paletteId >= 0) {
                val cbapPal = rom.u32(CHAR_PAL_TABLE_ADDR + paletteId * CHAR_PAL_STRIDE + 12)
                if ((cbapPal ushr 24) == 0x08) {
                    rom.decompressInto(cbapPal, miniPalBuf, 0)
                }
            }
            val palSrcOff = (factionPal and 0x3) * 32
            val palDst = 0x100 + MINI_OAM2_PAL * 16
            for (i in 0 until 16) {
                val s = palSrcOff + i * 2
                if (s + 1 < miniPalBuf.size && palDst + i < hw.palette.size) {
                    val lo = miniPalBuf[s].toInt() and 0xFF
                    val hi = miniPalBuf[s + 1].toInt() and 0xFF
                    hw.palette[palDst + i] = (lo or (hi shl 8)).toShort()
                }
            }

            val standModeOff = rom.u32(modesAddr + 9 * 4)
            val atkModeOff = rom.u32(modesAddr)
            val farModeOff = rom.u32(modesAddr + 5 * 4)
            val stand = extractMiniFirstFrame(standModeOff)
            if (stand != null) {
                miniStandSheet = stand.first
                miniStandOam = stand.second
                val atk = extractMiniFirstFrame(atkModeOff) ?: stand
                miniAtkSheet = atk.first
                miniAtkOam = atk.second
                val far = extractMiniFirstFrame(farModeOff) ?: atk
                miniFarSheet = far.first
                miniFarOam = far.second
                miniHasBanim = true
                ensureMiniSheetLoaded(miniStandSheet, miniStandOam)
            }
        }

        // EkrTerrainfx: close-distance OBJ platforms at chr_l=0x380/pal_l=10, chr_r=0x3C0/pal_r=11.
        if (loadTerrainPlatform(terrainL, TERRAIN_CHR_L, TERRAIN_PAL_L)) {
            miniTerrainL = terrainL
        }
        if (loadTerrainPlatform(terrainR, TERRAIN_CHR_R, TERRAIN_PAL_R)) {
            miniTerrainR = terrainR
        }
    }

    private fun loadTerrainPlatform(terrainId: Int, chrBase: Int, palBank: Int): Boolean {
        if (terrainId < 0) return false
        val entry = BATTLE_TERRAIN_TABLE_ADDR + terrainId * TERRAIN_ENTRY_STRIDE
        val tilesetPtr = rom.u32(entry + 12)
        val palPtr = rom.u32(entry + 16)
        if ((tilesetPtr ushr 24) != 0x08 || (palPtr ushr 24) != 0x08) return false
        rom.decompressInto(tilesetPtr, terrainImgBuf, 0)
        val vramOff = OBJ_VRAM0 + chrBase * TILE_BYTES
        if (vramOff + TERRAIN_TILE_BYTES <= hw.vram.size) {
            terrainImgBuf.copyInto(hw.vram, vramOff, 0, TERRAIN_TILE_BYTES)
        }
        applyRomPalettes(palPtr, 0x10 + palBank, 1)
        return true
    }

    private fun extractMiniFirstFrame(startOff: Int): Pair<Int, Int>? {
        var pos = startOff
        for (guard in 0 until 16) {
            if (pos + 4 > miniScrBuf.size) return null
            val w0 = readU32(miniScrBuf, pos)
            when (w0 ushr 24) {
                0x86 -> {
                    if (pos + 12 > miniScrBuf.size) return null
                    val sheet = readU32(miniScrBuf, pos + 4)
                    val oamOff = readU32(miniScrBuf, pos + 8)
                    if ((sheet ushr 24) == 0x08) {
                        return sheet to oamOff
                    }
                    pos += 12
                }
                0x85 -> pos += 4
                0x80 -> return null
                else -> pos += 4
            }
        }
        return null
    }

    private fun ensureMiniSheetLoaded(sheetAddr: Int, oamOff: Int) {
        miniActiveOam = oamOff
        if (sheetAddr == 0 || sheetAddr == miniLastSheet || !rom.isWholeRom) return
        if ((sheetAddr ushr 24) != 0x08) return
        rom.decompressInto(sheetAddr, hw.vram, OBJ_VRAM0 + MINI_OAM2_CHR * TILE_BYTES)
        miniLastSheet = sheetAddr
    }

    private fun drawMiniAndTerrain() {
        if (miniHasBanim) {
            fe8.game.bm.MeleeBattleAnimPlayer.putBanimOam(
                oam = oam,
                oamBytes = miniOamBuf,
                oamOff = miniActiveOam,
                x = showcaseX,
                y = MINI_UNIT_Y,
                chrBase = MINI_OAM2_CHR,
                palBank = MINI_OAM2_PAL,
                scratch = singleOamBuf,
            )
        }
        if (miniTerrainL >= 0) {
            drawTerrainClose(showcaseX - 48, TERRAIN_Y, TERRAIN_CHR_L, TERRAIN_PAL_L, xFlip = true)
        }
        if (miniTerrainR >= 0) {
            drawTerrainClose(showcaseX + 48, TERRAIN_Y, TERRAIN_CHR_R, TERRAIN_PAL_R, xFlip = false)
        }
    }

    /**
     * Emits `AnimSprite_EkrMainMini_L_Close` / `AnimSprite_EkrMainMini_R_Close` platform sprites.
     *
     * Spec: `data/banim-ekrmainminifx.s`.
     */
    private fun drawTerrainClose(
        baseX: Int,
        baseY: Int,
        chrBase: Int,
        palBank: Int,
        xFlip: Boolean,
    ) {
        val table = if (xFlip) TERRAIN_R_CLOSE else TERRAIN_L_CLOSE
        val oam2Base = chrBase or (palBank shl 12) or (3 shl 10)
        var i = 0
        while (i < table.size) {
            val a0 = table[i]
            val a1 = table[i + 1]
            val tile = table[i + 2]
            val ox = table[i + 3]
            val oy = table[i + 4]
            var sx = baseX + ox
            val sy = baseY + oy
            if (sx > 0x100 || sx < -0x40 || sy > 0xA0 || sy < -0x40) sx = 0x180
            singleOamBuf[0] = 1
            singleOamBuf[1] = a0.toShort()
            singleOamBuf[2] = a1.toShort()
            singleOamBuf[3] = tile.toShort()
            oam.putHi(sx and 0x1FF, sy and 0xFF, singleOamBuf, oam2Base)
            i += 5
        }
    }

    private fun readClassStats(classId: Int) {
        if (!rom.isWholeRom || classId < 1) {
            showcaseStats.fill(0)
            return
        }
        val entry = G_CLASS_DATA + (classId - 1) * CLASS_DATA_SIZE
        showcaseStats[0] = rom.u8(entry + 0x0B) // baseHP
        showcaseStats[1] = rom.u8(entry + 0x0C) // basePow
        showcaseStats[2] = rom.u8(entry + 0x0D) // baseSkl
        showcaseStats[3] = rom.u8(entry + 0x0E) // baseSpd
        showcaseStats[4] = rom.u8(entry + 0x0F) // baseDef
        showcaseStats[5] = rom.u8(entry + 0x10) // baseRes
    }

    /** Constants matching `src/opinfo.c` ROM tables and struct offsets. */
    public companion object {
        private const val INTRO_NONE = 0
        private const val INTRO_IN = 1
        private const val INTRO_HOLD = 2
        private const val INTRO_OUT = 3

        private const val ICON_NONE = 0
        private const val ICON_FADE_IN = 1
        private const val ICON_DISPLAY = 2
        private const val ICON_FADE_OUT = 3

        private const val DISPLAY_NONE = 0
        private const val DISPLAY_WINDOW_IN = 1
        private const val DISPLAY_SCRIPT_EXEC = 2
        private const val DISPLAY_SCRIPT_LOOP = 3
        private const val DISPLAY_HOLD = 4

        private const val CLASS_SET_COUNT = 12
        private const val OFF_PALETTE_ID = 0x04
        private const val OFF_CLASS_ID = 0x05
        private const val OFF_FACTION_PAL = 0x06
        private const val OFF_BANIM_ID = 0x07
        private const val OFF_TERRAIN_L = 0x0D
        private const val OFF_TERRAIN_R = 0x0E
        private const val OFF_SCRIPT = 0x10
        private const val OFF_BASE_RANKS = 0x2C
        private const val MAX_SHOWCASE_NAME_CHARS = 14

        private const val OBJ_VRAM0 = 0x10000
        private const val TILE_BYTES = 0x20
        private const val VRAM_ROW_BYTES = 0x400
        private const val TERRAIN_TILE_BYTES = 0x800

        private const val MINI_UNIT_Y = 88
        private const val MINI_OAM2_CHR = 0x180
        private const val MINI_OAM2_PAL = 2
        private const val TERRAIN_Y = 104
        private const val TERRAIN_CHR_L = 0x380
        private const val TERRAIN_CHR_R = 0x3C0
        private const val TERRAIN_PAL_L = 10
        private const val TERRAIN_PAL_R = 11

        private const val BANIM_DATA_ADDR = 0x08C00008
        private const val BANIM_ENTRY_STRIDE = 0x20
        private const val BATTLE_TERRAIN_TABLE_ADDR = 0x08EE0008
        private const val TERRAIN_ENTRY_STRIDE = 0x18
        private const val CHAR_PAL_TABLE_ADDR = 0x08EF8008
        private const val CHAR_PAL_STRIDE = 0x10

        /** `AnimSprite_EkrMainMini_L_Close` (`data/banim-ekrmainminifx.s`): a0, a1, tile, x, y. */
        private val TERRAIN_L_CLOSE = intArrayOf(
            0x4000, 0x8000, 0x0000, -48, 8,
            0x4000, 0x8000, 0x0004, -16, 8,
            0x0000, 0x4000, 0x0008, 16, 8,
            0x8000, 0x0000, 0x000A, 32, 8,
            0x4000, 0x8000, 0x000B, -48, -8,
            0x4000, 0x8000, 0x000F, -16, -8,
            0x0000, 0x4000, 0x0013, 16, -8,
            0x4000, 0x4000, 0x0015, -48, -16,
            0x4000, 0x4000, 0x0019, -16, -16,
        )

        /** `AnimSprite_EkrMainMini_R_Close` (`data/banim-ekrmainminifx.s`): a0, a1, tile, x, y. */
        private val TERRAIN_R_CLOSE = intArrayOf(
            0x4000, 0x9000, 0x0000, 16, 8,
            0x4000, 0x9000, 0x0004, -16, 8,
            0x0000, 0x5000, 0x0008, -32, 8,
            0x8000, 0x1000, 0x000A, -40, 8,
            0x4000, 0x9000, 0x000B, 16, -8,
            0x4000, 0x9000, 0x000F, -16, -8,
            0x0000, 0x5000, 0x0013, -32, -8,
            0x4000, 0x5000, 0x0015, 16, -16,
            0x4000, 0x5000, 0x0019, -16, -16,
        )

        private val EMPTY_BYTES = ByteArray(0)
        private val KNIGHT_BYTES = byteArrayOf(
            'K'.code.toByte(), 'n'.code.toByte(), 'i'.code.toByte(),
            'g'.code.toByte(), 'h'.code.toByte(), 't'.code.toByte(),
        )

        /** `ClassIntro_Init` `bgConfig[12]`. */
        private val INTRO_BG_CONFIG = intArrayOf(
            0x0000, 0x6000, 0,
            0x0000, 0x6800, 0,
            0x8000, 0x7000, 0,
            0x8000, 0x7800, 0,
        )

        /** `sSprite_08A2EF48`. */
        private const val S_SPRITE_LETTER = 0x08A2EF48

        /** `sSprite_08A2F160`..`sSprite_08A2F178`. */
        private const val S_SPRITE_GAUGE_PIP_BASE = 0x08A2F160

        /** `sSprite_08A2F190`..`sSprite_08A2F1C8`. */
        private const val S_SPRITE_WEAPON_BASE = 0x08A2F190

        /** `Sprite_ClassIntroBurstBubble`. */
        private const val S_SPRITE_BURST_BUBBLE = 0x08A2F1F0

        /** `gUnknown_08A2F2C0`: ASCII-indexed LZ77 letter glyph table (`2x4` tiles). */
        public const val G_CLASS_INTRO_FONT_LUT: Int = 0x08A2F2C0

        /** `gClassReelData` (`0x08A2F6C0`). */
        public const val G_CLASS_REEL_DATA: Int = 0x08A2F6C0

        /** `sClassReelClassSetLut` (`0x08A2FBD4`). */
        public const val S_CLASS_REEL_CLASS_SET_LUT: Int = 0x08A2FBD4

        /** `gClassReelOrderedLut` (`0x08A2FBE0`). */
        public const val G_CLASS_REEL_ORDERED_LUT: Int = 0x08A2FBE0

        /** `gClassDisplayFontData` (`0x08A30008`, 8 bytes/entry). */
        public const val G_CLASS_DISPLAY_FONT_DATA: Int = 0x08A30008

        /** `gClassData` (`0x08807164`, 0x54 bytes/entry, 1-indexed via `classId - 1`). */
        public const val G_CLASS_DATA: Int = 0x08807164
        private const val CLASS_DATA_SIZE = 0x54

        /** `gUiFramePaletteA` (`0x085B6BB4`). */
        public const val PAL_UI_FRAME_A: Int = 0x085B6BB4

        /** `Img_ClassReel_BigWeaponSprites` (`0x08A301B0`). */
        public const val IMG_CLASS_REEL_BIG_WEAPON_SPRITES: Int = 0x08A301B0

        /** `gUnknown_08A30780` weapon-sprite palette (`0x08A30780`). */
        public const val PAL_OPINFO_WEAPON_SPRITES: Int = 0x08A30780

        /** `Img_ClassReel_UiBox` (`0x08A30800`). */
        public const val IMG_CLASS_REEL_UI_BOX: Int = 0x08A30800

        /** `Tsa_ClassReel_UiBox` (`0x08A30978`). */
        public const val TSA_CLASS_REEL_UI_BOX: Int = 0x08A30978

        /** `Img_ClassReel_InfoBg` (`0x08A30E2C`). */
        public const val IMG_CLASS_REEL_INFO_BG: Int = 0x08A30E2C

        /** `Tsa_ClassReel_InfoBg` (`0x08A35488`). */
        public const val TSA_CLASS_REEL_INFO_BG: Int = 0x08A35488

        /** `Pal_ClassReel_InfoBg` (`0x08A3593C`). */
        public const val PAL_CLASS_REEL_INFO_BG: Int = 0x08A3593C

        /** `Img_ClassReel_NameBg` (`0x08A35A3C`). */
        public const val IMG_CLASS_REEL_NAME_BG: Int = 0x08A35A3C

        /** `Tsa_ClassReel_NameBg` (`0x08A35FD0`). */
        public const val TSA_CLASS_REEL_NAME_BG: Int = 0x08A35FD0

        /** `Pal_ClassReel_NameBg` (`0x08A360C8`). */
        public const val PAL_CLASS_REEL_NAME_BG: Int = 0x08A360C8

        /** `Img_ClassReelFiligree` (`0x08A360E8`). */
        public const val IMG_CLASS_REEL_FILIGREE: Int = 0x08A360E8

        /** `Tsa_ClassReelFiligree` (`0x08A36284`). */
        public const val TSA_CLASS_REEL_FILIGREE: Int = 0x08A36284

        /** `Img_ClassReel_ClassNameLetters` (`0x08A36338`). */
        public const val IMG_CLASS_REEL_CLASS_NAME_LETTERS: Int = 0x08A36338

        /** `Pal_ClassReel_ClassNameLetters` (`0x08A372C0`). */
        public const val PAL_CLASS_REEL_CLASS_NAME_LETTERS: Int = 0x08A372C0

        /** `gUnknown_08A37300` class-icon palette (`0x08A37300`). */
        public const val PAL_OPINFO_ICON_BASE: Int = 0x08A37300

        /** `Img_ChapterIntro_LensFlare` (`0x08B17B64`). */
        public const val IMG_CHAPTER_INTRO_LENS_FLARE: Int = 0x08B17B64

        /** `Tsa_ClassReel_LensFlare` raw TSA (`0x08B18D68`). */
        public const val TSA_CLASS_REEL_LENS_FLARE: Int = 0x08B18D68

        /** `Pal_ChapterIntro_LensFlare` (`0x08B18ED4`). */
        public const val PAL_CHAPTER_INTRO_LENS_FLARE: Int = 0x08B18ED4
    }
}
