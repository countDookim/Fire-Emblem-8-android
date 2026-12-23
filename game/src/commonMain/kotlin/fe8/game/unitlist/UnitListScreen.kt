package fe8.game.unitlist

import fe8.game.RomView
import fe8.game.bm.BmBattle
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitSprites
import fe8.game.bm.UnitTable
import fe8.game.statscreen.StatScreenState
import fe8.game.ui.GreenText
import fe8.game.ui.HelpBox
import fe8.game.ui.ItemIcon
import fe8.game.ui.UiFrame
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.goto
import gbafe.proc.ProcScripts.label
import gbafe.proc.ProcScripts.mark
import gbafe.proc.ProcScripts.name
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.sleep
import gbafe.render.BgHardware
import gbafe.render.BgTilemap
import gbafe.render.ScreenFade
import gbafe.text.MsgStrings
import gbafe.text.TextSystem

/**
 * Unit list screen entry, roster scan, and display initialization (`IS-5a`, `src/unitlistscreen.c`
 * and `src/prep_utils.c`): [startUnitListScreenField], [unitListInit], [setBlendEffects],
 * [sub8090B48], [sub8090D00], [sub8090D80], [sub8097FDC], and [fieldScript]
 * (`ProcScr_UnitListScreen_Field`).
 *
 * Sibling `IS-5b..e` callbacks (`SortUnitList`, `UnitList_PutRow`, `sub_8090238`, `sub_8092298`,
 * `CanUnitSupportNow`, `StartMuralBackground`, `ProcScr_bmview`, input/slide/StatScreen/exit
 * handlers) are wired through [hooks].
 */
public class UnitListScreen(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val hardware: BgHardware,
    private val playSt: PlaySt,
    private val units: UnitTable,
    private val battle: BmBattle,
    private val unitSprites: UnitSprites,
    private val chapterMapGfx: ChapterMapGfx,
    private val greenText: GreenText,
    private val helpBox: HelpBox,
    private val screenFade: ScreenFade,
    private val text: TextSystem,
    private val messages: MsgStrings,
    /** Mutable unit list proc state, backing buffers, and text handles. */
    public val state: UnitListState = UnitListState(),
    private val drawnIconLookupTable: ByteArray = ByteArray(
        ItemIcon.MAX_ICON_COUNT * ItemIcon.ICON_ENTRY_SIZE,
    ),
    private val iconGfxIdLookupTable: ByteArray = ByteArray(ItemIcon.MAX_ICON_GFX_COUNT),
    /** External and `IS-5b..e` callback hooks. */
    public val hooks: Hooks = Hooks(),
) {
    /** Callbacks into external subsystems and unported `IS-5b..e` routines. */
    public class Hooks {
        /** `LockGame()`: increments game control lock on screen entry. */
        public var lockGame: () -> Unit = {}

        /** `UnlockGame()`: decrements game control lock on screen exit. */
        public var unlockGame: () -> Unit = {}

        /** `BMapDispSuspend()`: suspends battle map display procs (`PROC_MARK_DISP`). */
        public var bMapDispSuspend: () -> Unit = {}

        /** `BMapDispResume()`: resumes battle map display procs (`PROC_MARK_DISP`). */
        public var bMapDispResume: () -> Unit = {}

        /** `RefreshBMapGraphics()`: restores battle map tilemaps and palettes on exit. */
        public var refreshBMapGraphics: () -> Unit = {}

        /** `EndAllMus()`: ends all active map-unit (`MU`) procs on exit. */
        public var endAllMus: () -> Unit = {}

        /** `SetInterrupt_LCDVCountMatch(NULL)`: clears any active VCount match handler. */
        public var clearVCountInterrupt: () -> Unit = {}

        /** `IsUnitInCurrentRoster(unit)` (`src/prepscreen.c`, used in `UNITLIST_MODE_PREPMENU`). */
        public var isUnitInCurrentRoster: (unitId: Int) -> Boolean = {
            error("IsUnitInCurrentRoster is not ported")
        }

        /** `CanUnitSupportNow(unit, num)` (`IS-5e` `SupportReliance.canUnitSupportNow`). */
        public var canUnitSupportNow: (unitId: Int, num: Int) -> Boolean = { _, _ -> false }

        /** `SortUnitList(key, order)` (`IS-5b`): sorts `gSortedUnits` in-place. */
        public var sortUnitList: (key: Int, order: Int) -> Boolean = { _, _ -> false }

        /** `sub_8090238(key)` (`IS-5b`): draws the current sort-key label on BG2 `(21, 1)`. */
        public var drawSortKeyLabel: (key: Int) -> Unit = {}

        /** `UnitList_PutRow(proc, unitNum, tm, page, putName)` (`IS-5b`). */
        public var putRow: (
            proc: Proc,
            unitNum: Int,
            tm: ShortArray,
            page: Int,
            putName: Boolean,
        ) -> Unit = { _, _, _, _, _ -> }

        /** `sub_8092298(maxPages, page, drawHeaders)` (`IS-5b`). */
        public var drawPageHeaders: (maxPages: Int, page: Int, drawHeaders: Boolean) -> Unit =
            { _, _, _ -> }

        /** `sub_8090418(proc, isPrepMenu)` (`IS-5d`): restores cursor/scroll on StatScreen return. */
        public var restoreUnitListCursor: (proc: Proc, isPrepMenu: Boolean) -> Unit = { _, _ -> }

        /** `ProcScr_bmview` (`IS-5d`): child sprite proc script. */
        public var spriteProcScript: () -> ProcScript = { EMPTY_CHILD_SCRIPT }

        /** `StartMuralBackground(parent, vram, pal)` (`IS-5e`): starts `ProcScr_SlidingWallBg`. */
        public var startMuralBackground: (parent: Proc?, vramOffset: Int, pal: Int) -> Proc? =
            { _, _, _ -> null }

        /** `sub_8091AEC(proc)` (`IS-5c`): main idle input loop. */
        public var loopMain: (proc: Proc) -> Unit = {}

        /** `UnitList_OnEnd(proc)` (`IS-5c`): saves sort/page state and cleans up child procs. */
        public var onEnd: (proc: Proc) -> Unit = {}

        /** `UnitList_StartPageChange(proc)` (`IS-5c`): prepares off-screen page transition. */
        public var startPageChange: (proc: Proc) -> Unit = {}

        /** `sub_8091D54(proc)` (`IS-5c`): page slide-out step. */
        public var pageChangeOut: (proc: Proc) -> Unit = {}

        /** `sub_8091F10(proc)` (`IS-5c`): page slide-in step. */
        public var pageChangeIn: (proc: Proc) -> Unit = {}

        /** `UnitList_StartStatScreen(proc)` (`IS-5d`): opens `gProcScr_StatScreen`. */
        public var startStatScreen: (proc: Proc) -> Unit = {}

        /** `UnitList_ResetFromStatScreen(proc)` (`IS-5d`): rebuilds screen after StatScreen. */
        public var resetFromStatScreen: (proc: Proc) -> Unit = {}

        /** `UnitList_ResetDispFromStatScreen()` (`IS-5d`): restores display after StatScreen. */
        public var resetDispFromStatScreen: () -> Unit = {}

        /** `SetStatScreenConfig(config)` (`src/statscreen.c`): sets unit-cycling filter mask. */
        public var setStatScreenConfig: (config: Int) -> Unit = {}

        /** `StartStatScreen(unitId, parent)` (`src/statscreen.c`): starts `gProcScr_StatScreen`. */
        public var openStatScreen: (unitId: Int, parent: Proc) -> Unit = { _, _ -> }

        /** `GetLastStatScreenUid()` (`src/statscreen.c`): returns last viewed unit index. */
        public var getLastStatScreenUid: () -> Int = { 0 }
    }

    /** Pre-allocated buffer for `gUnknown_08A1C8B4` (30x20 raw TSA, 1202 bytes). */
    private val bg1TsaBuf = ByteArray(BG1_TSA_BYTES)
    private var bg1TsaLoaded = false

    /** Pre-allocated buffer for `gImg_UiSpinningArrow_Horizontal` (384 bytes decompressed). */
    private val spinningArrowBuf = ByteArray(SPINNING_ARROW_BYTES)

    /**
     * Transcribed from src/unitlistscreen.c: ProcScr_UnitListScreen_Field (not verified: full
     * loop/page/exit branches wait on IS-5c..d; entry fade/init/blend commands are exercised by
     * UnitListEntryDifferentialTest)
     *
     * Main field unit-list proc script (`0x08A177A0`).
     */
    public val fieldScript: ProcScript = ProcScript(
        "ProcScr_UnitListScreen_Field",
        listOf(
            name("bmenu"),
            mark(PROC_MARK_WMSTUFF),
            call(ProcFunc { hooks.lockGame() }),
            call(ProcFunc { screenFade.startFastFadeToBlack() }),
            repeat(ProcFunc { screenFade.waitForFade(it) }),
            call(ProcFunc { hooks.bMapDispSuspend() }),
            call(ProcFunc { unitListInit(it) }),
            call(ProcFunc { screenFade.startFadeFromBlack(FAST_FADE_SPEED) }),
            repeat(ProcFunc { screenFade.waitForFade(it) }),
            label(1),
            call(ProcFunc { setBlendEffects() }),
            repeat(ProcFunc { hooks.loopMain(it) }),
            call(ProcFunc { screenFade.startFastFadeToBlack() }),
            repeat(ProcFunc { screenFade.waitForFade(it) }),
            call(ProcFunc { hooks.onEnd(it) }),
            call(ProcFunc { hooks.bMapDispResume() }),
            call(ProcFunc { hooks.refreshBMapGraphics() }),
            call(ProcFunc { hooks.endAllMus() }),
            call(ProcFunc { screenFade.startFadeFromBlack(FAST_FADE_SPEED) }),
            repeat(ProcFunc { screenFade.waitForFade(it) }),
            call(ProcFunc { hooks.unlockGame() }),
            goto(4),
            label(2),
            call(ProcFunc { hooks.startPageChange(it) }),
            repeat(ProcFunc { hooks.pageChangeOut(it) }),
            repeat(ProcFunc { hooks.pageChangeIn(it) }),
            goto(1),
            label(3),
            call(ProcFunc { hooks.startStatScreen(it) }),
            sleep(1),
            call(ProcFunc { hooks.resetFromStatScreen(it) }),
            sleep(1),
            call(ProcFunc { hooks.resetDispFromStatScreen() }),
            goto(1),
            label(4),
            end(),
        ),
        newState = { state.apply { resetProcFields() } },
    )

    /**
     * Ported from src/unitlistscreen.c: StartUnitListScreenField
     *
     * Starts [fieldScript] on `PROC_TREE_3` and sets [UnitListState.mode] to
     * [UnitListState.MODE_FIELD].
     */
    public fun startUnitListScreenField() {
        engine.start(fieldScript, PROC_TREE_3)
        state.mode = UnitListState.MODE_FIELD
    }

    /**
     * Partially ported from src/unitlistscreen.c: UnitList_Init
     *
     * Initializes cursor/sort/page fields on [proc] and calls [sub8090D80].
     * Verified: `UNITLIST_MODE_FIELD` (`page = 1`).
     * Unverified: `UNITLIST_MODE_SOLOANIM` (`page = 0`).
     */
    public fun unitListInit(proc: Proc) {
        val st = procState(proc)
        st.listState = 0
        st.unk31 = 1
        st.rowCursor = 0
        st.colCursor = 0
        st.unitIndex = 0
        st.page = if (st.mode == UnitListState.MODE_SOLOANIM) {
            UnitListState.PAGE_SOLOANIM
        } else {
            UnitListState.PAGE_1
        }
        st.pageTarget = st.page
        st.yScrollOff = 0
        st.sortKey = 1
        st.hasSorted = 0
        st.sortDirTmp = 1
        st.sortDir = 0
        st.sortCol = 0

        sub8090D80(proc)
    }

    /**
     * Ported from src/unitlistscreen.c: UnitList_SetBlendEffects
     *
     * Sets alpha blend coefficients `(14, 3)` with BG1 as target A and BG3 as target B.
     */
    public fun setBlendEffects() {
        hardware.lcd.setBlendConfig(BLEND_EFFECT_ALPHA, BLEND_EVA, BLEND_EVB, 0)
        hardware.lcd.setBlendTargetA(0, 1, 0, 0, 0)
        hardware.lcd.setBlendTargetB(0, 0, 0, 1, 0)
    }

    /**
     * Partially ported from src/unitlistscreen.c: sub_8090B48
     *
     * Populates the next slot of `gSortedUnitsBuf` for [unitId] (updating `deployedCount`,
     * `BattleGenerateUiStats` attack/hit/avoid, `CanUnitSupportNow` count, `gSortedUnits`, and
     * `UseUnitSprite`).
     * Verified: deployed blue units (`Eirika`, `Seth`) with `supportCount == 0`.
     * Unverified: `US_NOT_DEPLOYED` units, `CanUnitSupportNow == true`, and `supportCount > 3`
     * page expansion.
     */
    public fun sub8090B48(unitId: Int, proc: Proc) {
        val st = procState(proc)
        if ((units.state(unitId) and US_NOT_DEPLOYED) == 0) {
            st.deployedCount++
        }

        val slot = st.sortedUnitCount
        val ent = st.sortedUnitsBuf[slot]
        ent.unitId = unitId

        battle.battleGenerateUiStats(units.bytes, units.unitOffset(unitId), -1)
        ent.battleAttack = ((battle.actor.battleAttack + 1) and 0xFF) - 1
        ent.battleHitRate = ((battle.actor.battleHitRate + 1) and 0xFF) - 1
        ent.battleAvoidRate = ((battle.actor.battleAvoidRate + 1) and 0xFF) - 1

        val supporterCount = battle.supportReliance.getUnitSupporterCount(unitId)
        var supportCountNow = 0
        for (i in 0 until supporterCount) {
            if (hooks.canUnitSupportNow(unitId, i)) {
                supportCountNow++
            }
        }
        if (supportCountNow > 3) {
            val pages = ((supportCountNow - 1) / 3) + 6
            if (st.maxPages < pages) {
                st.maxPages = pages
            }
        }

        ent.supportCount = supportCountNow
        st.sortedUnits[slot] = ent
        st.sortedUnitCount = slot + 1

        unitSprites.useUnitSprite(units.getUnitSMSId(unitId))
    }

    /**
     * Partially ported from src/unitlistscreen.c: sub_8090D00
     *
     * Scans blue faction units `0x01..0x3F` into `gSortedUnitsBuf` via [sub8090B48].
     * Verified: `UNITLIST_MODE_FIELD` (`US_UNAVAILABLE` filter).
     * Unverified: `UNITLIST_MODE_PREPMENU` (`IsUnitInCurrentRoster` filter).
     */
    public fun sub8090D00(proc: Proc) {
        val st = procState(proc)
        st.sortedUnitCount = 0

        if (st.mode == UnitListState.MODE_PREPMENU) {
            for (id in FACTION_BLUE + 1 until FACTION_BLUE + 0x40) {
                if (!units.isValid(id)) continue
                if (!hooks.isUnitInCurrentRoster(id)) continue
                sub8090B48(id, proc)
            }
        } else {
            for (id in FACTION_BLUE + 1 until FACTION_BLUE + 0x40) {
                if (!units.isValid(id)) continue
                if ((units.state(id) and UnitTable.US_UNAVAILABLE) != 0) continue
                sub8090B48(id, proc)
            }
        }
    }

    /**
     * Partially ported from src/unitlistscreen.c: sub_8090D80
     *
     * Sets up display hardware, graphics, palettes, text handles, roster scan/sort, window 0,
     * BG positions/priorities, child sprite/mural procs, and help-box graphics.
     * Verified: `UNITLIST_MODE_FIELD` initial entry (`gPlaySt.lastUnitSortType == 0`,
     * `gPlaySt.unk19 == 0`, `unk_29 == 0`) and StatScreen return (`unk_29 == 4`,
     * `gPlaySt.lastUnitSortType != 0`).
     * Unverified: `UNITLIST_MODE_PREPMENU`, `page == 0` (`Img_UnitListBanner_Animation`),
     * `gPlaySt.unk19 / 16 != 0` restore (`> 6` clamp), and the C loop overrun `i >= 8` past
     * `gUnknown_0200F15C[8]` (excluded; only valid indices `0..7` are filled).
     */
    public fun sub8090D80(proc: Proc) {
        val st = procState(proc)

        hardware.lcd.setDispEnable(1, 1, 1, 1, 1)
        hooks.clearVCountInterrupt()
        hardware.setupBackgrounds(null, false)
        text.resetText()
        text.resetTextFont()
        ItemIcon.resetIconGraphics(drawnIconLookupTable, iconGfxIdLookupTable)
        unitSprites.applyUnitSpritePalettes()

        hardware.palette.fill(0, PAL_OBJ_11_OFFSET, PAL_OBJ_11_OFFSET + PAL_COLORS_PER_BANK)
        chapterMapGfx.loadObjUiGfx()
        greenText.startGreenText(proc)

        st.deployedCount = 0
        st.maxPages = 6

        sub8090D00(proc)

        if (st.mode != UnitListState.MODE_PREPMENU || st.hasSorted == 1) {
            val savedSort = playSt.lastUnitSortType and 0xFF
            if (savedSort != 0) {
                st.sortDirTmp = (savedSort ushr 7) and 1
                st.sortDir = st.sortDirTmp
                st.sortKey = savedSort and 0x7F
            }

            if (st.listState != UnitListState.STATE_STAT_SCREEN && st.page != 0) {
                val savedPage = (playSt.unk19 and 0xFF) / 16
                if (savedPage != 0) {
                    st.page = if (savedPage > 6) 6 else savedPage
                    st.pageTarget = st.page
                }
            }

            hooks.sortUnitList(st.sortKey, st.sortDir)
        }

        hardware.fill(hardware.mapBuffer(0), 0)
        hardware.fill(hardware.mapBuffer(1), 0)
        hardware.fill(hardware.mapBuffer(2), 0)

        ItemIcon.resetIconGraphics(drawnIconLookupTable, iconGfxIdLookupTable)
        ItemIcon.loadIconPalettes(hardware, rom, ICON_PAL_BANK)
        UiFrame.loadUiFrameGraphics(hardware, rom, playSt.windowColor)

        rom.decompressInto(IMG_08A1CD68, hardware.vram, VRAM_06014800_OFF)
        val bannerImg = if (st.page != 0) IMG_UNIT_LIST_BANNERS else IMG_UNIT_LIST_BANNER_ANIMATION
        rom.decompressInto(bannerImg, hardware.vram, VRAM_06015800_OFF)

        applyPaletteRange(PAL_SYS_BROWN_BOX, OBJ_PAL_BROWN_BOX_BANK, 2)
        sub8097FDC()

        ensureBg1TsaLoaded()
        BgTilemap.applyTsa(hardware.mapBuffer(1), 0, bg1TsaBuf, 0, BG1_TSA_TILE_BASE)

        for (i in 0 until UnitListState.ROW_TEXT_COUNT) {
            text.initText(st.rowNameTexts[i], 5)
            text.initTextDb(st.rowColTexts[i][0], 8)
            text.initText(st.rowColTexts[i][1], 7)
            text.initText(st.rowColTexts[i][2], 5)
        }

        text.initText(st.titleNameText, 4)
        text.initText(st.headerText, 20)
        text.initText(st.sortLabelText, 8)

        hooks.drawSortKeyLabel(st.sortKey)

        if (st.listState == UnitListState.STATE_STAT_SCREEN) {
            hooks.restoreUnitListCursor(proc, false)
            st.listState = UnitListState.STATE_LIST
        } else if (st.mode == UnitListState.MODE_PREPMENU) {
            hooks.restoreUnitListCursor(proc, true)
        }

        st.unk3c = 0
        st.helpActive = 0

        text.clearText(st.titleNameText)
        text.setCursor(st.titleNameText, 4)
        text.setColor(st.titleNameText, 0)
        text.drawString(st.titleNameText, messages.getStringFromIndex(MSG_NAME_LABEL))
        text.putText(st.titleNameText, hardware.mapBuffer(2), NAME_LABEL_TM_INDEX)

        st.weaponIconCache.fill(0xFF)

        val firstRow = st.yScrollOff / 16
        var row = firstRow
        while (row < firstRow + 6 && row < st.sortedUnitCount) {
            hooks.putRow(proc, row, hardware.mapBuffer(0), st.page, true)
            row++
        }

        hooks.drawPageHeaders(st.maxPages, st.page, true)

        hardware.lcd.setWinEnable(1, 0, 0)
        hardware.lcd.setWin0Box(WIN0_LEFT, WIN0_TOP, WIN0_RIGHT, WIN0_BOTTOM)
        hardware.lcd.setWin0Layers(1, 1, 1, 1, 1)
        hardware.lcd.setWOutLayers(0, 1, 1, 1, 1)

        hardware.enableBgSyncByMask(BG_ALL_SYNC_MASK)

        hardware.lcd.setBgPosition(3, 0, 0)
        hardware.lcd.setBgPosition(2, 0, 0)
        hardware.lcd.setBgPosition(1, 0, 0)
        hardware.lcd.setBgPosition(0, 0, (st.yScrollOff - BG0_BASE_Y) and 0xFF)

        setBgPriority(0, 0)
        setBgPriority(1, 2)
        setBgPriority(2, 1)
        setBgPriority(3, 3)

        val arrowBytes = rom.decompressInto(IMG_UI_SPINNING_ARROW_H, spinningArrowBuf, 0)
        val bg1 = hardware.mapBuffer(1)
        for (i in 0 until arrowBytes / 2) {
            val lo = spinningArrowBuf[i * 2].toInt() and 0xFF
            val hi = spinningArrowBuf[i * 2 + 1].toInt() and 0xFF
            bg1[BG1_ARROW_TILE_INDEX + i] = (lo or (hi shl 8)).toShort()
        }
        applyPaletteRange(PAL_SPINNING_ARROW, BG_PAL_ARROW_BANK, 1)

        st.spriteProc = engine.start(hooks.spriteProcScript(), proc)
        st.muralProc = hooks.startMuralBackground(null, 0, MURAL_PAL_BANK)
        helpBox.loadHelpBoxGfx(0, -1)
    }

    /**
     * Partially ported from src/prep_utils.c: sub_8097FDC
     *
     * Copies the 16 row-highlight glow colors from `Pal_08A1D448` for `gPlaySt.config.windowColor`
     * into [UnitListState.rowGlowColors] (`gUnknown_02013460`).
     * Verified: `windowColor == 0`.
     * Unverified: `windowColor` `1..3`.
     */
    public fun sub8097FDC() {
        val base = PAL_08A1D448 + playSt.windowColor * PAL_COLORS_PER_BANK * 2
        for (i in 0 until UnitListState.ROW_GLOW_COLOR_COUNT) {
            state.rowGlowColors[i] = rom.u16(base + i * 2).toShort()
        }
    }

    /**
     * Partially ported from src/unitlistscreen.c: sub_8090418
     *
     * Restores [UnitListState.unitIndex], [UnitListState.rowCursor], and
     * [UnitListState.yScrollOff] from the last viewed stat-screen unit (`GetLastStatScreenUid`).
     * Verified: `isPrepMenu == false` restoring Seth at `unitIndex = 1` (`sortedUnitCount < 7`)
     * with `rowCursor = 1` and `yScrollOff = 0`.
     * Excluded: `isPrepMenu == true` (`PrepGetLatestCharId`), `sortedUnitCount >= 7` scroll
     * path, and middle-row scroll clamping (`1 until sortedUnitCount - 1`).
     * Unverified: `i == 0` early return and no-match exit.
     */
    public fun sub8090418(proc: Proc, isPrepMenu: Boolean) {
        if (isPrepMenu) {
            error("sub_8090418 unk != 0 (PrepGetLatestCharId) is excluded in IS-5d")
        }
        val st = procState(proc)
        val unitId = hooks.getLastStatScreenUid()
        for (i in 0 until st.sortedUnitCount) {
            if (units.index(st.sortedUnits[i].unitId) != unitId) continue
            st.unitIndex = i
            if (i == 0) {
                st.rowCursor = 0
                st.yScrollOff = 0
                return
            }
            if (i == st.sortedUnitCount - 1) {
                if (st.sortedUnitCount < SCROLL_ROW_THRESHOLD) {
                    st.rowCursor = i
                    st.yScrollOff = 0
                    return
                }
                error("sub_8090418 sortedUnitCount >= 7 scroll path is excluded in IS-5d")
            }
            error("sub_8090418 middle-row scroll path is excluded in IS-5d")
        }
    }

    /**
     * Partially ported from src/unitlistscreen.c: UnitList_StartStatScreen
     *
     * Cleans up active MUs, child sprite/mural procs, green text, and windows; configures stat
     * screen cycling for field mode; opens `gProcScr_StatScreen` blocking [proc]; saves
     * `gPlaySt.lastUnitSortType`; and sets [UnitListState.listState] to
     * [UnitListState.STATE_STAT_SCREEN].
     * Excluded: `UNITLIST_MODE_PREPMENU` config branch.
     */
    public fun startStatScreen(proc: Proc) {
        val st = procState(proc)
        hooks.endAllMus()
        engine.end(st.spriteProc)
        engine.end(st.muralProc)
        greenText.endGreenText()

        hardware.lcd.setWinEnable(0, 0, 0)

        if (st.mode == UnitListState.MODE_PREPMENU) {
            error(
                "UnitList_StartStatScreen UNITLIST_MODE_PREPMENU config branch is excluded " +
                    "in IS-5d",
            )
        }
        hooks.setStatScreenConfig(FIELD_STATSCREEN_CONFIG)

        hooks.openStatScreen(st.sortedUnits[st.unitIndex].unitId, proc)
        playSt.lastUnitSortType = ((st.sortDir shl 7) + st.sortKey) and 0xFF
        st.listState = UnitListState.STATE_STAT_SCREEN
    }

    /**
     * Ported from src/unitlistscreen.c: UnitList_ResetFromStatScreen
     *
     * Rebuilds the unit list display via [sub8090D80] and blanks all display layers until
     * [resetDispFromStatScreen] runs on the next frame.
     */
    public fun resetFromStatScreen(proc: Proc) {
        sub8090D80(proc)
        hardware.lcd.setDispEnable(0, 0, 0, 0, 0)
    }

    /**
     * Ported from src/unitlistscreen.c: UnitList_ResetDispFromStatScreen
     *
     * Re-enables BG0..3 and OBJ layers after returning from the stat screen.
     */
    public fun resetDispFromStatScreen() {
        hardware.lcd.setDispEnable(1, 1, 1, 1, 1)
    }

    /**
     * Wires [sub8090418], [startStatScreen], [resetFromStatScreen], and
     * [resetDispFromStatScreen] onto [hooks] for stat-screen round-trip handling.
     */
    public fun wireStatScreenCallbacks() {
        hooks.restoreUnitListCursor = { proc, isPrepMenu -> sub8090418(proc, isPrepMenu) }
        hooks.startStatScreen = { proc -> startStatScreen(proc) }
        hooks.resetFromStatScreen = { proc -> resetFromStatScreen(proc) }
        hooks.resetDispFromStatScreen = { resetDispFromStatScreen() }
    }

    private fun procState(proc: Proc): UnitListState = (proc.state as? UnitListState) ?: state

    private fun applyPaletteRange(romAddr: Int, firstBank: Int, bankCount: Int) {
        val count = bankCount * PAL_COLORS_PER_BANK
        val dstStart = firstBank * PAL_COLORS_PER_BANK
        for (i in 0 until count) {
            hardware.palette[dstStart + i] = rom.u16(romAddr + i * 2).toShort()
        }
        hardware.enablePaletteSync()
    }

    private fun setBgPriority(bg: Int, priority: Int) {
        hardware.lcd.bgCnt[bg] = (hardware.lcd.bgCnt[bg] and 3.inv()) or (priority and 3)
    }

    private fun ensureBg1TsaLoaded() {
        if (bg1TsaLoaded) return
        for (i in bg1TsaBuf.indices) {
            bg1TsaBuf[i] = rom.u8(TSA_BG1_PANEL + i).toByte()
        }
        bg1TsaLoaded = true
    }

    /** ROM addresses, hardware coordinates, and layout constants. */
    public companion object {
        /** `PROC_TREE_3`. */
        private const val PROC_TREE_3 = 3

        /** `PROC_MARK_WMSTUFF` (`include/proc.h`). */
        private const val PROC_MARK_WMSTUFF = 8

        /** `StartFastFadeToBlack` / `StartFastFadeFromBlack` Q4 speed (`0x40`). */
        private const val FAST_FADE_SPEED = 0x40

        /** `FACTION_BLUE`. */
        private const val FACTION_BLUE = 0x00

        /** `US_NOT_DEPLOYED`. */
        private const val US_NOT_DEPLOYED = 1 shl 3

        /** Alpha blend mode (`bldcnt.effect = 1`). */
        private const val BLEND_EFFECT_ALPHA = 1

        /** `UnitList_SetBlendEffects` EVA (`14`). */
        private const val BLEND_EVA = 14

        /** `UnitList_SetBlendEffects` EVB (`3`). */
        private const val BLEND_EVB = 3

        /** BG palette bank for item icons (`LoadIconPalettes(4)`). */
        private const val ICON_PAL_BANK = 4

        /** OBJ palette 11 (`0x1B`) color offset in `gPaletteBuffer`. */
        private const val PAL_OBJ_11_OFFSET = 0x1B0

        /** Colors per 4bpp palette bank. */
        private const val PAL_COLORS_PER_BANK = 16

        /** First palette bank for `Pal_SysBrownBox` (`0x19`). */
        private const val OBJ_PAL_BROWN_BOX_BANK = 0x19

        /** BG palette bank for `Pal_SpinningArrow` (`0xF`). */
        private const val BG_PAL_ARROW_BANK = 0xF

        /** BG palette bank passed to `StartMuralBackground` (`10`). */
        private const val MURAL_PAL_BANK = 10

        /** VRAM offset for `Img_08A1CD68` (`0x06014800 - 0x06000000`). */
        private const val VRAM_06014800_OFF = 0x14800

        /** VRAM offset for `Img_UnitListBanners` / `Img_UnitListBanner_Animation`. */
        private const val VRAM_06015800_OFF = 0x15800

        /** `gUnknown_08A1C8B4` raw 30x20 TSA byte size (`2 + 30 * 20 * 2`). */
        private const val BG1_TSA_BYTES = 1202

        /** `CallARM_FillTileRect` tile base (`0x1000`, palette 1). */
        private const val BG1_TSA_TILE_BASE = 0x1000

        /** Decompressed byte size of `gImg_UiSpinningArrow_Horizontal`. */
        private const val SPINNING_ARROW_BYTES = 0x180

        /** Halfword index of `gBG1TilemapBuffer + 0x280`. */
        private const val BG1_ARROW_TILE_INDEX = 0x280

        /** Tilemap offset of the Name column header `(3, 5)` on BG2. */
        private const val NAME_LABEL_TM_INDEX = 5 * 32 + 3

        /** Message ID `0x4E5` drawn on BG2 `(3, 5)`. */
        private const val MSG_NAME_LABEL = 0x4E5

        /** `SetWin0Box(16, 58, 224, 152)` coordinates. */
        private const val WIN0_LEFT = 16
        private const val WIN0_TOP = 58
        private const val WIN0_RIGHT = 224
        private const val WIN0_BOTTOM = 152

        /** `BG0_SYNC_BIT | BG1_SYNC_BIT | BG2_SYNC_BIT | BG3_SYNC_BIT`. */
        private const val BG_ALL_SYNC_MASK = 0x0F

        /** Vertical offset subtracted from `unk_3e` for `BG_SetPosition(BG_0, ...)`. */
        private const val BG0_BASE_Y = 56

        /** ROM address of `Img_08A1CD68`. */
        private const val IMG_08A1CD68 = 0x08A1CD68

        /** ROM address of `Img_UnitListBanners`. */
        private const val IMG_UNIT_LIST_BANNERS = 0x08A1CDC4

        /** ROM address of `Img_UnitListBanner_Animation`. */
        private const val IMG_UNIT_LIST_BANNER_ANIMATION = 0x08A1D288

        /** ROM address of `Pal_SysBrownBox`. */
        private const val PAL_SYS_BROWN_BOX = 0x08A1B154

        /** ROM address of `gUnknown_08A1C8B4`. */
        private const val TSA_BG1_PANEL = 0x08A1C8B4

        /** ROM address of `gImg_UiSpinningArrow_Horizontal`. */
        private const val IMG_UI_SPINNING_ARROW_H = 0x08A1C7D8

        /** ROM address of `Pal_SpinningArrow`. */
        private const val PAL_SPINNING_ARROW = 0x08A1A084

        /** ROM address of `Pal_08A1D448`. */
        private const val PAL_08A1D448 = 0x08A1D448

        /** Row count threshold below which bottom-row restore uses `yScrollOff = 0`. */
        private const val SCROLL_ROW_THRESHOLD = 7

        /** Field-mode `SetStatScreenConfig` filter mask (`0x1F`). */
        private const val FIELD_STATSCREEN_CONFIG = StatScreenState.CONFIG_NONDEAD or
            StatScreenState.CONFIG_NONBENCHED or
            StatScreenState.CONFIG_NONUNK9 or
            StatScreenState.CONFIG_NONROOFED or
            StatScreenState.CONFIG_NONUNK16

        private val EMPTY_CHILD_SCRIPT = ProcScript("EmptyChild", listOf(end()))
    }
}
