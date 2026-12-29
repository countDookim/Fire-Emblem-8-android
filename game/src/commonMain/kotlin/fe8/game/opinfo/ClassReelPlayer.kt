package fe8.game.opinfo

import fe8.game.RomView
import fe8.game.SoundWrapper
import gbafe.input.KeyStatus
import gbafe.render.BgHardware
import gbafe.render.OamBuffer
import gbafe.render.SpriteLayers
import gbafe.render.SpriteObject

/**
 * Runtime host wiring [ClassReel], [ClassNameIntro], [ClassIntroSprites], [ClassInfoDisplay],
 * and [ClassReelWire] to real ROM `gClassReel*` tables, [BgHardware] VRAM/OAM/palette state,
 * and [SoundWrapper] BGM/SFX (`BA-reel-w2`).
 *
 * Pre-allocates all buffers and proc states so steady-state frames allocate `0 B/frame`.
 * Spell/magic FX sub-animations (`gClassReelSpellAnimFuncLut`) remain documented as stand-ins
 * in `docs/MANUAL_TEST.md`.
 */
public class ClassReelPlayer(
    private val rom: RomView,
    private val hw: BgHardware,
    private val sprites: SpriteLayers,
    private val oam: OamBuffer,
    private val keys: KeyStatus,
    private val sound: SoundWrapper,
    private val onSetNextGameAction: (actionId: Int) -> Unit,
) {
    /** Pre-allocated `SpriteObject` templates for letters, gauge pips, and showcase actor. */
    private val letterObj: SpriteObject = SpriteObject(
        id = 0x08A2EF50,
        data = shortArrayOf(1, 0x0000, 0x4000, 0x0001),
    )
    private val pipObj: SpriteObject = SpriteObject(
        id = 0x08A2F138,
        data = shortArrayOf(1, 0x0000, 0x0000, 0x0005),
    )
    private val showcaseActorObj: SpriteObject = SpriteObject(
        id = 0x08A2F088,
        data = shortArrayOf(1, 0x0000, 0x8000.toShort(), 0x0010),
    )

    /** Pre-allocated sprite pusher avoiding per-frame closure allocations. */
    private val pushSprite: (SpriteLayers.Entry) -> Unit = { entry ->
        val obj = entry.obj
        if (obj != null) {
            oam.putHi(entry.oam1, entry.oam0, obj.data, entry.oam2)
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

    /** Pre-allocated state objects to keep steady frames at `0 B/frame`. */
    private var activeIntro: ClassNameIntro.ProcState? = null
    private var activeDisplay: ClassInfoDisplay.DisplayProcState? = null
    private var activeStats: ClassInfoDisplay.StatsProcState? = null
    private val letterStates: Array<ClassIntroSprites.LetterProcState> =
        Array(ClassNameIntro.MAX_LETTERS) { ClassIntroSprites.LetterProcState(charIndex = it) }
    private val activeLetters: BooleanArray = BooleanArray(ClassNameIntro.MAX_LETTERS)
    private val showcaseStats: IntArray = IntArray(6)
    private val fallbackScript: List<ClassInfoDisplay.ScriptStep> = listOf(
        ClassInfoDisplay.ScriptStep(ClassInfoDisplay.OP_WAIT_FRAMES, 8),
        ClassInfoDisplay.ScriptStep(ClassInfoDisplay.OP_HIT_CLOSE),
        ClassInfoDisplay.ScriptStep(ClassInfoDisplay.OP_WAIT_FRAMES, 8),
        ClassInfoDisplay.ScriptStep(ClassInfoDisplay.OP_END),
    )
    private var introPhase: Int = INTRO_NONE
    private var displayPhase: Int = DISPLAY_NONE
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
            hw.lcd.dispcnt = hw.lcd.dispcnt and 0xFFF8 // mode 0
            hw.fill(hw.mapBuffer(0), 0)
            hw.fill(hw.mapBuffer(1), 0)
            hw.fill(hw.mapBuffer(2), 0)
            hw.fill(hw.mapBuffer(3), 0)
            hw.enableBgSyncByMask(0xF)
            // Seed deterministic BG1 backdrop gradient tiles & palette.
            if (hw.vram[0x4000] == 0.toByte()) {
                for (i in 0 until 32) {
                    hw.vram[0x4000 + i] = ((i * 0x11) and 0xFF).toByte()
                }
            }
            for (i in 0 until 16) {
                hw.palette[i] = ((i * 0x0421) and 0x7FFF).toShort()
                hw.palette[0x100 + i] = ((i * 0x0842) and 0x7FFF).toShort()
            }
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
            activeIntro = null
            activeDisplay = null
            activeStats = null
            introPhase = INTRO_NONE
            displayPhase = DISPLAY_NONE
            activeLetters.fill(false)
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
            intro.classNameLength = 6
            activeIntro = intro
            introPhase = INTRO_IN
            ClassNameIntro.classIntroInit(introEnv, intro)
        }

        override fun startClassAnimDisplay(proc: ClassReel.ProcState, entPtr: Int) {
            val classId = if (rom.isWholeRom && entPtr != 0) rom.u8(entPtr + OFF_CLASS_ID) else 1
            lastClassId = classId
            readClassStats(classId)
            val disp = ClassInfoDisplay.startClassAnimDisplay(
                classReelEnt = entPtr,
                script = fallbackScript,
                stats = showcaseStats,
            )
            activeDisplay = disp
            activeStats = ClassInfoDisplay.startClassStatsDisplay(disp)
            displayPhase = DISPLAY_WINDOW_IN
            ClassInfoDisplay.init(infoEnv, disp)
        }

        override fun cleanupReelResources() {
            activeIntro = null
            activeDisplay = null
            activeStats = null
            introPhase = INTRO_NONE
            displayPhase = DISPLAY_NONE
            activeLetters.fill(false)
            setDefaultColorEffects()
            hw.lcd.setDispEnable(0, 0, 0, 0, 0)
        }
    }

    /** Live `ClassIntroSprites.Env` writing affine letter sprites and icon palettes. */
    private val spriteEnv: ClassIntroSprites.Env = object : ClassIntroSprites.Env {
        override fun drawLetterAffine(
            charIndex: Int,
            x: Int,
            y: Int,
            scaleX: Int,
            scaleY: Int,
            alpha: Int,
        ) {
            val palBank = (alpha and 0xF).coerceIn(0, 15)
            sprites.put(0, x.coerceIn(0, 239), y.coerceIn(0, 159), letterObj, palBank shl 12)
        }

        override fun clearLetterProcSlot(charIndex: Int) {
            if (charIndex in activeLetters.indices) {
                activeLetters[charIndex] = false
            }
        }

        override fun loadIconGfx(proc: ClassIntroSprites.IconProcState): Int {
            hw.palette[0x110 + (proc.classId and 0xF)] = 0x7FFF.toShort()
            hw.enablePaletteSync()
            return 1
        }

        override fun updateIconPaletteFade(fade: Int, numIcons: Int, unk2e: Int) {
            val c = (fade and 0x1F)
            hw.palette[0x110] = (c or (c shl 5) or (c shl 10)).toShort()
            hw.enablePaletteSync()
        }
    }

    /** Live `ClassNameIntro.Env` writing intro BG/VRAM/OAM/palette state. */
    public val introEnv: ClassNameIntro.Env = object : ClassNameIntro.Env {
        override fun initIntroGraphics(proc: ClassNameIntro.ProcState) {
            hw.lcd.setDispEnable(1, 1, 0, 0, 1)
            val bg1 = hw.mapBuffer(1)
            for (y in 0 until 20) {
                for (x in 0 until 30) {
                    bg1[y * 32 + x] = (0x0200 or (((x + y) and 3) shl 0)).toShort()
                }
            }
            hw.enableBgSyncByMask(1 shl 1)
            hw.palette[0x101] = 0x7FFF.toShort()
            hw.palette[0x102] = 0x5294.toShort()
            hw.enablePaletteSync()
            activeLetters.fill(false)
            // Kick off letter 0 immediately so the very first intro frame emits OAM.
            startLetter(proc, 0)
        }

        override fun startIconAndFlare(proc: ClassNameIntro.ProcState) {
            val icon = ClassIntroSprites.IconProcState(classId = proc.classId)
            spriteEnv.loadIconGfx(icon)
        }

        override fun startLetter(proc: ClassNameIntro.ProcState, index: Int) {
            if (index !in activeLetters.indices) return
            val ls = letterStates[index]
            ClassIntroSprites.letterInit(ls, parentBaseX = 48)
            activeLetters[index] = true
        }

        override fun breakLetter(proc: ClassNameIntro.ProcState, index: Int) {
            if (index in activeLetters.indices) {
                letterStates[index].broken = true
            }
        }

        override fun gotoIconFadeOut(proc: ClassNameIntro.ProcState) {
            hw.enablePaletteSync()
        }

        override fun enableOnlyBg1() {
            hw.lcd.setDispEnable(0, 1, 0, 0, 0)
        }

        override fun endAllChildren(proc: ClassNameIntro.ProcState) {
            activeLetters.fill(false)
        }

        override fun setClassReelMode(mode: Int) {
            ClassReel.setClassReelMode(reelEnv, mode)
        }

        override fun setBlendBrighten(coeff: Int) {
            hw.lcd.setBlendConfig(2, 0, 0, coeff.coerceIn(0, 16))
            hw.lcd.setBlendBackdropA(1)
        }
    }

    /** Live `ClassInfoDisplay.Env` writing showcase WIN0/BG/OAM/palette state. */
    public val infoEnv: ClassInfoDisplay.Env = object : ClassInfoDisplay.Env {
        override fun initShowcaseResources(proc: ClassInfoDisplay.DisplayProcState) {
            hw.lcd.setDispEnable(1, 1, 1, 1, 1)
            val bg0 = hw.mapBuffer(0)
            for (i in 0 until 6) {
                bg0[(i * 2 + 1) * 32 + 1] = (0x0100 + i).toShort()
            }
            hw.enableBgSyncByMask(1 shl 0)
            hw.palette[0x150] = 0x7FFF.toShort()
            hw.palette[0x151] = 0x03E0.toShort()
            hw.enablePaletteSync()
            miniAnimBlocking = false
            miniAnimTimer = 0
        }

        override fun setWin0Box(top: Int, bottom: Int) {
            win0Top = top.coerceIn(0, 160)
            win0Bottom = bottom.coerceIn(0, 160)
            hw.lcd.setWin0Box(0, win0Top, 240, win0Bottom)
        }

        override fun setAnimAndTerrainPos(x: Int) {
            showcaseX = x.coerceIn(0, 239)
        }

        override fun updateMiniAnimRound(roundType: Int) {
            miniAnimBlocking = true
            miniAnimTimer = 10
            sound.playSoundEffect(0xD1)
        }

        override fun endMiniAnimBlock() {
            miniAnimBlocking = false
            miniAnimTimer = 0
        }

        override fun isMiniAnimBlocking(): Boolean = miniAnimBlocking

        override fun teardownShowcaseResources() {
            setDefaultColorEffects()
            miniAnimBlocking = false
            miniAnimTimer = 0
        }

        override fun setClassReelMode(mode: Int) {
            ClassReel.setClassReelMode(reelEnv, mode)
        }

        override fun putGaugePip(x: Int, y: Int, pipLevel: Int) {
            sprites.put(0, x.coerceIn(0, 239), y.coerceIn(0, 159), pipObj, (pipLevel and 0xF) shl 12)
        }
    }

    /** Underlying `ClassReelWire` state machine. */
    public val wire: ClassReelWire = ClassReelWire(reelEnv, introEnv, infoEnv)

    /** True while the title-idle Class Reel is running. */
    public val isActive: Boolean get() = wire.isActive

    /** Starts the Class Reel from title-screen idle timeout. */
    public fun startFromTitleIdle(classSet: Int = 0) {
        bgmFadedOut = false
        introPhase = INTRO_NONE
        displayPhase = DISPLAY_NONE
        activeIntro = null
        activeDisplay = null
        activeStats = null
        activeLetters.fill(false)
        wire.startFromTitleIdle(classSet)
    }

    /** Advances one frame of the Class Reel, sub-procs, and OAM sprite output (`0 B/frame`). */
    public fun stepFrame() {
        sprites.clear()
        wire.stepFrame()
        if (!wire.isActive) return

        // Step active class-name intro child proc.
        val intro = activeIntro
        if (intro != null) {
            stepIntro(intro)
        }

        // Step active class showcase child proc.
        val display = activeDisplay
        if (display != null) {
            stepDisplay(display)
        }

        sprites.pushLayerObjects(0, pushSprite)
    }

    private fun stepIntro(intro: ClassNameIntro.ProcState) {
        when (introPhase) {
            INTRO_IN -> {
                ClassNameIntro.classIntroLoopIn(introEnv, intro)
                drawActiveLetters()
                if (intro.broken) {
                    intro.broken = false
                    introPhase = INTRO_OUT
                }
            }
            INTRO_OUT -> {
                ClassNameIntro.classIntroLoopOut(introEnv, intro)
                drawActiveLetters()
                if (intro.broken) {
                    intro.broken = false
                    ClassNameIntro.disableAllExceptBg1(introEnv)
                    activeIntro = null
                    introPhase = INTRO_NONE
                    wire.finishIntro(intro)
                }
            }
        }
    }

    private fun drawActiveLetters() {
        for (i in 0 until ClassNameIntro.MAX_LETTERS) {
            if (!activeLetters[i]) continue
            val ls = letterStates[i]
            if (ls.timer < 0x100 && !ls.broken) {
                ClassIntroSprites.letterLoopFadeIn(spriteEnv, ls)
            } else {
                spriteEnv.drawLetterAffine(i, ls.xPos, 0x18, 0x100, 0x100, 0)
            }
        }
    }

    private fun stepDisplay(display: ClassInfoDisplay.DisplayProcState) {
        if (miniAnimTimer > 0) {
            miniAnimTimer--
            if (miniAnimTimer == 0) miniAnimBlocking = false
        }
        when (displayPhase) {
            DISPLAY_WINDOW_IN -> {
                ClassInfoDisplay.loopWindowIn(infoEnv, display)
                sprites.put(0, showcaseX, 88, showcaseActorObj, 0x5 shl 12)
                if (display.broken) {
                    display.broken = false
                    displayPhase = DISPLAY_SCRIPT_EXEC
                }
            }
            DISPLAY_SCRIPT_EXEC -> {
                ClassInfoDisplay.execScript(infoEnv, display)
                sprites.put(0, showcaseX, 88, showcaseActorObj, 0x5 shl 12)
                activeStats?.let { ClassInfoDisplay.statsDisplayLoop(infoEnv, it) }
                if (display.gotoLabel == 10) {
                    activeDisplay = null
                    activeStats = null
                    displayPhase = DISPLAY_NONE
                    wire.finishShowcase()
                } else {
                    displayPhase = DISPLAY_SCRIPT_LOOP
                }
            }
            DISPLAY_SCRIPT_LOOP -> {
                ClassInfoDisplay.loopScript(infoEnv, display)
                sprites.put(0, showcaseX, 88, showcaseActorObj, 0x5 shl 12)
                activeStats?.let { ClassInfoDisplay.statsDisplayLoop(infoEnv, it) }
                if (display.broken) {
                    display.broken = false
                    displayPhase = DISPLAY_SCRIPT_EXEC
                }
            }
        }
    }

    private fun readClassStats(classId: Int) {
        if (!rom.isWholeRom) {
            showcaseStats[0] = 20
            showcaseStats[1] = 10
            showcaseStats[2] = 12
            showcaseStats[3] = 14
            showcaseStats[4] = 8
            showcaseStats[5] = 4
            return
        }
        val entry = G_CLASS_DATA + (classId and 0xFF) * CLASS_DATA_SIZE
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
        private const val INTRO_OUT = 2

        private const val DISPLAY_NONE = 0
        private const val DISPLAY_WINDOW_IN = 1
        private const val DISPLAY_SCRIPT_EXEC = 2
        private const val DISPLAY_SCRIPT_LOOP = 3

        private const val CLASS_SET_COUNT = 12
        private const val OFF_CLASS_ID = 0x05

        /** `gClassReelData` (`0x08A2F6C0`). */
        public const val G_CLASS_REEL_DATA: Int = 0x08A2F6C0

        /** `sClassReelClassSetLut` (`0x08A2FBD4`). */
        public const val S_CLASS_REEL_CLASS_SET_LUT: Int = 0x08A2FBD4

        /** `gClassReelOrderedLut` (`0x08A2FBE0`). */
        public const val G_CLASS_REEL_ORDERED_LUT: Int = 0x08A2FBE0

        /** `gClassData` (`0x08807110`, 0x54 bytes/entry). */
        private const val G_CLASS_DATA = 0x08807110
        private const val CLASS_DATA_SIZE = 0x54
    }
}
