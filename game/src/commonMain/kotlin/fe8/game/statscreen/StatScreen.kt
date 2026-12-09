package fe8.game.statscreen

import fe8.game.RomView
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitTable
import fe8.game.save.PidStats
import fe8.game.scene.PortraitData
import fe8.game.ui.HelpBoxInfo
import fe8.game.ui.ItemIcon
import fe8.game.ui.UiFrame
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.endEach
import gbafe.proc.ProcScripts.goto
import gbafe.proc.ProcScripts.label
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.sleep
import gbafe.proc.ProcScripts.startChild
import gbafe.render.BgHardware
import gbafe.render.BgTilemap
import gbafe.render.LcdControl

/**
 * Stat screen lifecycle, display coordinator, and input handler (`src/statscreen.c`):
 * [startStatScreen], [blackenScreen], [initDisplay], [registerBlankTile], [displayPage], [display],
 * [onIdle], [onClose], [resumeFromHelp], [wireCoreCallbacks], and the main [script]
 * (`gProcScr_StatScreen`).
 *
 * External subsystem and sibling stat-screen collaborators (`sub_80156D4`, `UnpackUiBarPalette`,
 * `ClearSlide`, `DisplayLeftPanel`, `DisplayPage0..2`, `PutFace80x72`, `StartUiMu`, slides, and
 * help-box navigation) are connected through [Hooks].
 */
public class StatScreen(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val hardware: BgHardware,
    private val playSt: PlaySt,
    private val units: UnitTable,
    private val pidStats: PidStats,
    /** Mutable stat screen state (`gStatScreen`, `sStatScreenInfo`, `gUiTmScratchA/B/C`). */
    public val state: StatScreenState = StatScreenState(),
    /** External subsystem and stat-screen callback hooks; defaults are no-ops. */
    public val hooks: Hooks = Hooks(),
) {
    /** Callbacks into external subsystems and `IS-1b..k` stat-screen routines. */
    public class Hooks {
        /** `sub_80156D4`: text/legacy-frame/face/icon/OBJ-UI graphics reset. */
        public var sub80156D4: () -> Unit = {}

        /** `ApplyUnitSpritePalettes`: loads map sprite palettes into OBJ banks `0x1B..0x1F`. */
        public var applyUnitSpritePalettes: () -> Unit = {}

        /** `RegisterBlankTile(tile)`: zeroes one 32-byte 4bpp tile at `VRAM + tile * 0x20`. */
        public var registerBlankTile: (tile: Int) -> Unit = {}

        /** `UnpackUiBarPalette(palId)`: loads `sStatBarPaletteLookup[windowColor]` into [palId]. */
        public var unpackUiBarPalette: (palId: Int) -> Unit = {}

        /** `ClearSlide(proc)`: sets stat-screen BG priorities, default blend, and clears slide. */
        public var clearSlide: (proc: Proc) -> Unit = {}

        /** `BMapDispSuspend`: suspends battle map display procs (`PROC_MARK_DISP`). */
        public var bMapDispSuspend: () -> Unit = {}

        /** `BMapDispResume`: resumes battle map display procs (`PROC_MARK_DISP`). */
        public var bMapDispResume: () -> Unit = {}

        /** `EndAllMus`: ends all active map-unit (`MU`) procs. */
        public var endAllMus: () -> Unit = {}

        /** `StartGreenText(proc)`: starts `ProcScr_GreenTextColor` under [proc]. */
        public var startGreenText: (proc: Proc) -> Unit = {}

        /** `EndGreenText`: ends `ProcScr_GreenTextColor`. */
        public var endGreenText: () -> Unit = {}

        /** `StatScreen_Display(proc)`: populates portrait, MU, left panel, and active page. */
        public var display: (proc: Proc) -> Unit = {}

        /** `StatScreen_OnIdle(proc)`: handles D-pad page/unit slides, R help, and B exit. */
        public var onIdle: (proc: Proc) -> Unit = {}

        /** `StatScreen_OnClose()`: persists page bits, saves `unitId`, disables LCD/VCount. */
        public var onClose: () -> Unit = {}

        /** `StatScreen_ResumeFromHelp()`: restores `gStatScreen.help` from `GetLastHelpBoxInfo`. */
        public var resumeFromHelp: () -> Unit = {}

        /** `PlaySoundEffect(songId)`: plays UI select/cancel sound effects. */
        public var playSoundEffect: (songId: Int) -> Unit = {}

        /** `gProcScr_SSGlowyBlendCtrl` child proc script (`IS-1i`). */
        public var glowyBlendCtrlScript: () -> ProcScript = { EMPTY_CHILD_SCRIPT }

        /** `gProcScr_SSPageNameCtrl` child proc script (`IS-1j`). */
        public var pageNameCtrlScript: () -> ProcScript = { EMPTY_CHILD_SCRIPT }

        /** `gProcScr_SSPageNumCtrl` child proc script (`IS-1j`). */
        public var pageNumCtrlScript: () -> ProcScript = { EMPTY_CHILD_SCRIPT }

        /** `gProcScr_SSBgOffsetCtrl` child proc script (`IS-1k`). */
        public var bgOffsetCtrlScript: () -> ProcScript = { EMPTY_CHILD_SCRIPT }

        /** `gKeyStatusPtr->newKeys`: newly pressed button mask for [onIdle]. */
        public var newKeys: () -> Int = { 0 }

        /** `gKeyStatusPtr->repeatedKeys`: auto-repeated button mask for [onIdle]. */
        public var repeatedKeys: () -> Int = { 0 }

        /** `ResetText()`: clears text allocation state before redrawing the stat screen. */
        public var resetText: () -> Unit = {}

        /** `ResetIconGraphics_()`: clears icon slot allocation state before redrawing. */
        public var resetIconGraphics: () -> Unit = {}

        /** `InitTexts()`: initializes all 35 `gStatScreen.text` strips (`IS-1b`). */
        public var initTexts: () -> Unit = {}

        /** `DisplayLeftPanel()`: draws unit name, class, level/exp, HP, and battle stats (`IS-1b`). */
        public var displayLeftPanel: () -> Unit = {}

        /** `DisplayPage0()`: draws Personal Data page into `tmScratchA`/`tmScratchC` (`IS-1c`). */
        public var displayPage0: () -> Unit = {}

        /** `DisplayPage1()`: draws Items & Battle Stats page into `tmScratchA`/`tmScratchC` (`IS-1d`). */
        public var displayPage1: () -> Unit = {}

        /** `DisplayPage2()`: draws Weapon Levels & Supports page into `tmScratchA`/`tmScratchC` (`IS-1e`). */
        public var displayPage2: () -> Unit = {}

        /** `PutFace80x72(proc, tm, at, fid, tileId, palId)`: draws portrait/class card (`IS-1k`). */
        public var putFace80x72: (
            proc: Proc,
            tm: ShortArray,
            at: Int,
            fid: Int,
            tileId: Int,
            palId: Int,
        ) -> Unit = { _, _, _, _, _, _ -> }

        /** `GetUnitPortraitId(unit)`: returns the portrait ID for [unitId]. */
        public var getUnitPortraitId: (unitId: Int) -> Int = { 0 }

        /** `StartUiMu(unit, x, y)`: starts the UI map sprite proc at screen ([x], [y]). */
        public var startUiMu: (unitId: Int, x: Int, y: Int) -> Proc? = { _, _, _ -> null }

        /** `StartPageSlide(key, newPage, parent)`: launches horizontal page slide (`IS-1f`). */
        public var startPageSlide: (key: Int, newPage: Int, parent: Proc) -> Unit = { _, _, _ -> }

        /** `FindNextUnit(unit, direction)`: finds the next valid unit in [direction] (`IS-1g`). */
        public var findNextUnit: (unitId: Int, direction: Int) -> Int = { unitId, _ -> unitId }

        /** `StartUnitSlide(unit, direction, parent)`: launches vertical unit slide (`IS-1g`). */
        public var startUnitSlide: (unitId: Int, direction: Int, parent: Proc) -> Unit =
            { _, _, _ -> }

        /** `StartStatScreenHelp(pageId, proc)`: starts help-box navigation for [pageId] (`IS-2d`). */
        public var startStatScreenHelp: (pageId: Int, parent: Proc) -> Unit = { _, _ -> }

        /** `GetLastHelpBoxInfo()`: returns the most recently focused [HelpBoxInfo] node. */
        public var getLastHelpBoxInfo: () -> HelpBoxInfo? = { null }

        /** `SetInterrupt_LCDVCountMatch(NULL)`: clears any active VCount match handler. */
        public var clearVCountInterrupt: () -> Unit = {}
    }

    /** `gGenericBuffer` (0x2000 bytes): reusable scratch space for TSA decompression. */
    private val genericBuffer = ByteArray(GENERIC_BUFFER_SIZE)

    /**
     * Main stat screen proc script (`gProcScr_StatScreen` at `0x08A009D8`, 24 commands):
     * blackens the screen, suspends map display, initializes stat screen display, launches child
     * controllers, runs idle input, and restores map display on close.
     *
     * Ported from src/statscreen.c: gProcScr_StatScreen
     */
    public val script: ProcScript = ProcScript(
        "gProcScr_StatScreen",
        listOf(
            call(ProcFunc { blackenScreen() }),
            call(ProcFunc { hooks.bMapDispSuspend() }),
            sleep(2),
            call(ProcFunc { initDisplay(it) }),
            call(ProcFunc { hooks.startGreenText(it) }),
            call(ProcFunc { hooks.display(it) }),
            startChild { hooks.glowyBlendCtrlScript() },
            startChild { hooks.pageNameCtrlScript() },
            startChild { hooks.pageNumCtrlScript() },
            startChild { hooks.bgOffsetCtrlScript() },
            goto(1),
            label(0),
            call(ProcFunc { hooks.resumeFromHelp() }),
            label(1),
            sleep(2),
            repeat(ProcFunc { hooks.onIdle(it) }),
            label(10),
            sleep(2),
            endEach { hooks.glowyBlendCtrlScript() },
            call(ProcFunc { hooks.onClose() }),
            call(ProcFunc { hooks.bMapDispResume() }),
            call(ProcFunc { hooks.endAllMus() }),
            call(ProcFunc { hooks.endGreenText() }),
            end(),
        ),
    )

    /**
     * Initializes [state] (`gStatScreen`) for unit [unitId], records the stat-screen view in
     * [pidStats] (`PidStatsAddStatViewAmt`), plays `SONG_SE_SYS_WINDOW_SELECT1`, and starts
     * [script] blocking [parent].
     *
     * Ported from src/statscreen.c: StartStatScreen
     */
    public fun startStatScreen(unitId: Int, parent: Proc) {
        state.xDispOff = 0
        state.yDispOff = 0
        state.page = playSt.chapterStateBits and 3
        state.unit = unitId
        state.help = null
        state.pageSlideKey = 0
        state.inTransition = false

        pidStats.pidStatsAddStatViewAmt(units.charId(unitId))

        hooks.playSoundEffect(SONG_SE_SYS_WINDOW_SELECT1)

        engine.startBlocking(script, parent)
    }

    /**
     * Disables all display layers, sets full-darken color effect (`0x10`) with backdrop A enabled,
     * zeroes backdrop color `gPaletteBuffer[0]`, and enables palette sync.
     *
     * Ported from src/statscreen.c: StatScreen_BlackenScreen
     */
    public fun blackenScreen() {
        hardware.lcd.setDispEnable(0, 0, 0, 0, 0)
        hardware.lcd.setBlendConfig(BLEND_EFFECT_DARKEN, 0, 0, FULL_DARKEN_Y)

        hardware.lcd.setBlendTargetA(0, 0, 0, 0, 0)
        hardware.lcd.setBlendBackdropA(1)
        hardware.lcd.setBlendBackdropB(0)

        hardware.palette[PAL_BACKDROP_OFFSET] = 0
        hardware.enablePaletteSync()
    }

    /**
     * Sets up the stat screen BG configuration (`0..3`), window 0 mask (`96..98`, `0..160`),
     * halo/background/equipment/object graphics and palettes, clears `gStatScreen.mu`, and
     * finishes with [Hooks.clearSlide].
     *
     * Ported from src/statscreen.c: StatScreen_InitDisplay
     */
    public fun initDisplay(proc: Proc) {
        hardware.setupBackgrounds(
            BG_CONFIG,
            playSt.chapterWeatherId == ChapterMapGfx.WEATHER_CLOUDS,
        )

        UiFrame.unpackUiFramePalette(
            hardware,
            rom,
            playSt.windowColor,
            StatScreenState.BGPAL_EQUIPMENT_FRAME_AND_HIGHLIGHT,
        )
        hooks.registerBlankTile(BLANK_TILE_INDEX)

        hardware.fill(hardware.mapBuffer(2), 0)
        hardware.enableBgSyncByMask(BG2_SYNC_BIT)

        hooks.sub80156D4()
        hooks.applyUnitSpritePalettes()

        hardware.lcd.setWinEnable(1, 0, 0)
        hardware.lcd.setWin0Box(WIN0_LEFT, WIN0_TOP, WIN0_RIGHT, WIN0_BOTTOM)

        hardware.lcd.setWin0Layers(0, 0, 0, 1, 1)
        hardware.lcd.setWOutLayers(1, 1, 1, 1, 1)

        hardware.lcd.setWincntBit(LcdControl.WIN0_ENABLE_BLEND, true)
        hardware.lcd.setWincntBit(LcdControl.WIN1_ENABLE_BLEND, true)
        hardware.lcd.setWincntBit(LcdControl.WOUT_ENABLE_BLEND, true)

        // Load and display Halo
        rom.decompressInto(IMG_STATSCREEN_HALO, hardware.vram, HALO_CHR * TILE_SIZE_4BPP)
        applyPalettes(PAL_STATSCREEN_HALO, StatScreenState.BGPAL_HALO, 1)
        rom.decompressInto(TSA_STATSCREEN_HALO, genericBuffer, 0)
        BgTilemap.applyTsa(
            hardware.mapBuffer(1),
            tilemapIndex(HALO_TM_X, HALO_TM_Y),
            genericBuffer,
            0,
            tileRef(HALO_CHR, StatScreenState.BGPAL_HALO),
        )

        // Load and display Background
        rom.decompressInto(IMG_STATSCREEN_BG, hardware.vram, BG_CHR * TILE_SIZE_4BPP)
        applyPalettes(PAL_STATSCREEN_BG, StatScreenState.BGPAL_BACKGROUND, BG_PAL_COUNT)
        rom.decompressInto(TSA_STATSCREEN_BG, genericBuffer, 0)
        BgTilemap.applyTsa(
            hardware.mapBuffer(3),
            0,
            genericBuffer,
            0,
            tileRef(BG_TSA_CHR, StatScreenState.BGPAL_BACKGROUND),
        )

        // Load object and equipment graphics/palettes
        rom.decompressInto(
            IMG_STATSCREEN_OBJS,
            hardware.vram,
            OBJ_VRAM0 + OBJS_CHR * TILE_SIZE_4BPP,
        )
        ItemIcon.loadIconPalettes(hardware, rom, StatScreenState.BGPAL_ITEMICONS)
        hooks.unpackUiBarPalette(StatScreenState.BGPAL_6)
        ItemIcon.loadIconPalette(hardware, rom, 1, OBJPAL_EXTICON_SLOT_3)
        rom.decompressInto(
            IMG_STATSCREEN_08A01F24,
            hardware.vram,
            UNK_08A01F24_CHR * TILE_SIZE_4BPP,
        )
        applyPalettes(
            PAL_STATSCREEN_EQUIPMENT_TEXT,
            StatScreenState.BGPAL_EQUIPMENT_LABEL,
            1,
        )
        ItemIcon.loadIconPalette(hardware, rom, 1, OBJPAL_EXTICON_SLOT_4)
        rom.decompressInto(
            IMG_STATSCREEN_EQUIPMENT_TEXT,
            hardware.vram,
            EQUIPMENT_TEXT_CHR * TILE_SIZE_4BPP,
        )

        state.mu = null

        hooks.clearSlide(proc)
    }

    /**
     * Zeroes one 32-byte 4bpp tile in [hardware] VRAM at tile index [tile].
     *
     * Ported from src/hardware.c: RegisterBlankTile
     */
    public fun registerBlankTile(tile: Int) {
        val offset = tile * TILE_SIZE_4BPP
        hardware.vram.fill(0, offset, offset + TILE_SIZE_4BPP)
    }

    /**
     * Clears `gUiTmScratchA` and `gUiTmScratchC` and renders the requested stat-screen page
     * [pageId] (`0..2`, with fallback `3` mapping to Page 0).
     *
     * Partially ported from src/statscreen.c: DisplayPage (verified: pages 0, 1, and 2 in
     * IS-cap1; unverified: fallback pageId 3)
     */
    public fun displayPage(pageId: Int) {
        state.tmScratchA.fill(0)
        state.tmScratchC.fill(0)
        when (pageId) {
            StatScreenState.PAGE_0 -> hooks.displayPage0()
            StatScreenState.PAGE_1 -> hooks.displayPage1()
            StatScreenState.PAGE_2 -> hooks.displayPage2()
            PAGE_FALLBACK -> hooks.displayPage0()
        }
    }

    /**
     * Draws the active unit's portrait or class card, portrait frame palette, UI map sprite,
     * left panel, and active right-panel page into BG0/BG2 and flags BG0/BG1/BG2 for sync.
     *
     * Partially ported from src/statscreen.c: StatScreen_Display (verified: Eirika, Seth, and
     * Soldier 1 class-card branch in IS-cap1; unverified: US_BIT23 portrait increment)
     */
    public fun display(proc: Proc) {
        var fid = hooks.getUnitPortraitId(state.unit)
        if ((units.state(state.unit) and US_BIT23) != 0) {
            fid++
        }

        state.pageAmt = StatScreenState.PAGE_MAX

        hooks.resetText()
        hooks.resetIconGraphics()
        hooks.initTexts()

        hooks.putFace80x72(
            proc,
            hardware.mapBuffer(2),
            tilemapIndex(FACE_TM_X, FACE_TM_Y),
            fid,
            FACE_CHR,
            StatScreenState.BGPAL_FACE,
        )

        if (rom.u32(PortraitData.of(fid)) != 0) {
            applyPalettes(PAL_08A01EE4, StatScreenState.BGPAL_2, 1)
        } else {
            applyPalettes(PAL_08A01F04, StatScreenState.BGPAL_2, 1)
        }

        hooks.endAllMus()
        state.mu = hooks.startUiMu(state.unit, MU_SCREEN_X, MU_SCREEN_Y)

        hooks.displayLeftPanel()
        displayPage(state.page)

        copyRect(
            state.tmScratchA,
            0,
            hardware.mapBuffer(0),
            tilemapIndex(PAGE_RECT_X, PAGE_RECT_Y),
            PAGE_RECT_W,
            PAGE_RECT_H,
        )
        copyRect(
            state.tmScratchC,
            0,
            hardware.mapBuffer(2),
            tilemapIndex(PAGE_RECT_X, PAGE_RECT_Y),
            PAGE_RECT_W,
            PAGE_RECT_H,
        )

        hardware.enableBgSyncByMask(BG0_SYNC_BIT or BG1_SYNC_BIT or BG2_SYNC_BIT)
    }

    /**
     * Handles idle input on the stat screen (`B` exit, `DPAD_LEFT`/`DPAD_RIGHT` page slides,
     * `DPAD_UP`/`DPAD_DOWN` unit slides, `A` rescue partner jump, and `R` help box).
     *
     * Partially ported from src/statscreen.c: StatScreen_OnIdle (verified: B close,
     * DPAD_LEFT/RIGHT page slides, DPAD_UP/DOWN unit slides, R help in IS-cap1; unverified:
     * A_BUTTON rescue jump)
     */
    public fun onIdle(proc: Proc) {
        val newKeys = hooks.newKeys()
        val repeatedKeys = hooks.repeatedKeys()

        if ((newKeys and B_BUTTON) != 0) {
            hardware.lcd.setDispEnable(1, 0, 1, 1, 1)
            hardware.lcd.setBlendConfig(BLEND_EFFECT_DARKEN, 0, 0, FULL_DARKEN_Y)
            hardware.lcd.setBlendTargetA(0, 0, 0, 0, 0)
            hardware.lcd.setBlendBackdropA(1)

            hardware.palette[PAL_BACKDROP_OFFSET] = 0
            hardware.enablePaletteSync()

            engine.breakProc(proc)
            hooks.playSoundEffect(SONG_SE_SYS_WINDOW_CANSEL1)
        } else if ((repeatedKeys and DPAD_LEFT) != 0) {
            state.page = (state.page + state.pageAmt - 1) % state.pageAmt
            hooks.startPageSlide(DPAD_LEFT, state.page, proc)
            return
        } else if ((repeatedKeys and DPAD_RIGHT) != 0) {
            state.page = (state.page + state.pageAmt + 1) % state.pageAmt
            hooks.startPageSlide(DPAD_RIGHT, state.page, proc)
        } else if ((repeatedKeys and DPAD_UP) != 0) {
            val unit = hooks.findNextUnit(state.unit, -1)
            hooks.startUnitSlide(unit, -1, proc)
        } else if ((repeatedKeys and DPAD_DOWN) != 0) {
            val unit = hooks.findNextUnit(state.unit, +1)
            hooks.startUnitSlide(unit, +1, proc)
        } else if ((repeatedKeys and A_BUTTON) != 0 && units.rescue(state.unit) != 0) {
            val unit = units.rescue(state.unit)
            val dir = if ((units.state(state.unit) and US_RESCUING) != 0) +1 else -1
            hooks.startUnitSlide(unit, dir, proc)
        } else if ((newKeys and R_BUTTON) != 0) {
            engine.goto(proc, 0)
            hooks.startStatScreenHelp(state.page, proc)
        }
    }

    /**
     * Persists the active page bits in `gPlaySt.chapterStateBits`, saves `sStatScreenInfo.unitId`,
     * clears the VCount interrupt handler, and disables all display layers.
     *
     * Ported from src/statscreen.c: StatScreen_OnClose
     */
    public fun onClose() {
        playSt.chapterStateBits = (playSt.chapterStateBits and 3.inv()) or (state.page and 3)
        state.info.unitId = units.index(state.unit) and 0xFF
        hooks.clearVCountInterrupt()
        hardware.lcd.setDispEnable(0, 0, 0, 0, 0)
    }

    /**
     * Restores `gStatScreen.help` from `GetLastHelpBoxInfo` after exiting help-box navigation.
     *
     * Ported from src/statscreen.c: StatScreen_ResumeFromHelp
     */
    public fun resumeFromHelp() {
        state.help = hooks.getLastHelpBoxInfo()
    }

    /**
     * Wires [display], [onIdle], [onClose], [resumeFromHelp], and [registerBlankTile] onto
     * [hooks] so [script] drives the ported core stat-screen callbacks.
     */
    public fun wireCoreCallbacks() {
        hooks.display = { display(it) }
        hooks.onIdle = { onIdle(it) }
        hooks.onClose = { onClose() }
        hooks.resumeFromHelp = { resumeFromHelp() }
        hooks.registerBlankTile = { registerBlankTile(it) }
    }

    private fun copyRect(src: ShortArray, from: Int, dst: ShortArray, to: Int, w: Int, h: Int) {
        for (row in 0 until h) {
            val srcStart = from + row * TM_STRIDE
            src.copyInto(dst, to + row * TM_STRIDE, srcStart, srcStart + w)
        }
    }

    private fun applyPalettes(romAddr: Int, bankId: Int, bankCount: Int) {
        val dstStart = bankId * PALETTE_BANK_COLORS
        val count = bankCount * PALETTE_BANK_COLORS
        for (i in 0 until count) {
            hardware.palette[dstStart + i] = rom.u16(romAddr + 2 * i).toShort()
        }
        hardware.enablePaletteSync()
    }

    /** ROM asset addresses and hardware constants for stat screen initialization. */
    public companion object {
        /** `SONG_SE_SYS_WINDOW_SELECT1` (`include/constants/songs.h`). */
        public const val SONG_SE_SYS_WINDOW_SELECT1: Int = 0x6A

        /** `SONG_SE_SYS_WINDOW_CANSEL1` (`include/constants/songs.h`). */
        public const val SONG_SE_SYS_WINDOW_CANSEL1: Int = 0x6B

        /** ROM address of `gUnknown_08A01EE4` (portrait frame accent palette for named faces). */
        public const val PAL_08A01EE4: Int = 0x08A01EE4

        /** ROM address of `gUnknown_08A01F04` (portrait frame accent palette for class cards). */
        public const val PAL_08A01F04: Int = 0x08A01F04

        /** ROM address of `gUnknown_08A01F24` (compressed stat screen BG2 box tiles). */
        public const val IMG_STATSCREEN_08A01F24: Int = 0x08A01F24

        /** ROM address of `Img_StatscreenEquipmentText`. */
        public const val IMG_STATSCREEN_EQUIPMENT_TEXT: Int = 0x08A020F0

        /** ROM address of `Pal_StatscreenEquipmentText`. */
        public const val PAL_STATSCREEN_EQUIPMENT_TEXT: Int = 0x08A021E4

        /** ROM address of `Img_StatscreenObjs`. */
        public const val IMG_STATSCREEN_OBJS: Int = 0x08A02274

        /** ROM address of `Img_StatscreenBG`. */
        public const val IMG_STATSCREEN_BG: Int = 0x08A03368

        /** ROM address of `Tsa_StatscreenBG`. */
        public const val TSA_STATSCREEN_BG: Int = 0x08A05F10

        /** ROM address of `Pal_StatscreenBG` (4 palettes). */
        public const val PAL_STATSCREEN_BG: Int = 0x08A06460

        /** ROM address of `Img_StatscreenHalo`. */
        public const val IMG_STATSCREEN_HALO: Int = 0x08A064E0

        /** ROM address of `Tsa_StatscreenHalo`. */
        public const val TSA_STATSCREEN_HALO: Int = 0x08A071FC

        /** ROM address of `Pal_StatscreenHalo`. */
        public const val PAL_STATSCREEN_HALO: Int = 0x08A0731C

        private val BG_CONFIG = intArrayOf(
            0x0000, 0x6000, 0,
            0x0000, 0x6800, 0,
            0x8000, 0x7000, 0,
            0x8000, 0x7800, 0,
        )

        private val EMPTY_CHILD_SCRIPT = ProcScript("EmptyChild", listOf(end()))

        private const val GENERIC_BUFFER_SIZE = 0x2000
        private const val TILE_SIZE_4BPP = 0x20
        private const val PALETTE_BANK_COLORS = 16
        private const val PAL_BACKDROP_OFFSET = 0
        private const val BLEND_EFFECT_DARKEN = 3
        private const val FULL_DARKEN_Y = 0x10

        private const val BLANK_TILE_INDEX = 0x400
        private const val BG0_SYNC_BIT = 1 shl 0
        private const val BG1_SYNC_BIT = 1 shl 1
        private const val BG2_SYNC_BIT = 1 shl 2
        private const val TM_STRIDE = 32
        private const val PAGE_FALLBACK = 3
        private const val FACE_TM_X = 1
        private const val FACE_TM_Y = 1
        private const val FACE_CHR = 0x4E0
        private const val MU_SCREEN_X = 80
        private const val MU_SCREEN_Y = 138
        private const val PAGE_RECT_X = 12
        private const val PAGE_RECT_Y = 2
        private const val PAGE_RECT_W = 18
        private const val PAGE_RECT_H = 18
        private const val US_RESCUING = 1 shl 4
        private const val US_BIT23 = 1 shl 23
        private const val A_BUTTON = 0x0001
        private const val B_BUTTON = 0x0002
        private const val DPAD_RIGHT = 0x0010
        private const val DPAD_LEFT = 0x0020
        private const val DPAD_UP = 0x0040
        private const val DPAD_DOWN = 0x0080
        private const val R_BUTTON = 0x0100

        private const val WIN0_LEFT = 96
        private const val WIN0_TOP = 0
        private const val WIN0_RIGHT = 98
        private const val WIN0_BOTTOM = 160

        private const val HALO_CHR = 0x220
        private const val HALO_TM_X = 12
        private const val HALO_TM_Y = 0
        private const val BG_CHR = 0x580
        private const val BG_TSA_CHR = 0x180
        private const val BG_PAL_COUNT = 4
        private const val OBJ_VRAM0 = 0x10000
        private const val OBJS_CHR = 0x240
        private const val OBJPAL_EXTICON_SLOT_3 = 0x13
        private const val OBJPAL_EXTICON_SLOT_4 = 0x14
        private const val UNK_08A01F24_CHR = 0x440
        private const val EQUIPMENT_TEXT_CHR = 0x60

        private fun tilemapIndex(x: Int, y: Int): Int = (y shl 5) + x

        private fun tileRef(chr: Int, pal: Int): Int = (pal shl 12) + chr
    }
}
