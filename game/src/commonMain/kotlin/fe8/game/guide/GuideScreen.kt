package fe8.game.guide

import fe8.game.RomView
import fe8.game.bm.PlaySt
import fe8.game.ui.UiFrame
import gbafe.core.flags.FlagStore
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.name
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.yield
import gbafe.render.BgHardware
import gbafe.render.BgTilemap
import gbafe.text.MsgStrings
import gbafe.text.TextSystem

/**
 * Guide screen availability, category building, and display initialization (`IS-8a`,
 * `src/bmguide.c`): [isGuideLocked] (`IsGuideLocked`), [bmGuideTextShowGreenOrNormal]
 * (`BmGuideTextShowGreenOrNormal`), [buildTopicCategories] (`sub_80CEAE8`),
 * [buildChapterCategories] (`sub_80CEBA4`), [guideInit] (`Guide_Init`), [guideSetBlend]
 * (`Guide_SetBlend`), and [putGuideBottomBarText] (`PutGuideBottomBarText`).
 */
public class GuideScreen(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val hardware: BgHardware,
    private val playSt: PlaySt,
    private val flags: FlagStore,
    private val text: TextSystem,
    private val messages: MsgStrings,
    /** Shared `gGuideSt` instance. */
    public val state: GuideState = GuideState(),
    /** Callbacks into `IS-8b..d` and shared UI helpers. */
    public val hooks: Hooks = Hooks(),
) {
    /** External and `IS-8b..d` callbacks. */
    public class Hooks {
        /** `StartMuralBackgroundExt(parent, a, b, palOffset)` (`IS-7b`). */
        public var startMuralBackgroundExt: (
            parent: Proc,
            a: Int,
            b: Int,
            palOffset: Int,
        ) -> Proc? = { _, _, _, _ -> null }

        /** `StartMenuScrollBarExt(parent, x, y, chr, pal)` (`IS-7b`). */
        public var startMenuScrollBarExt: (
            parent: Proc,
            x: Int,
            y: Int,
            chr: Int,
            pal: Int,
        ) -> Proc? = { _, _, _, _, _ -> null }

        /** `UpdateMenuScrollBarConfig(...)` (`IS-5f`). */
        public var updateMenuScrollBarConfig: (
            segments: Int,
            currentSegment: Int,
            totalRows: Int,
            visibleRows: Int,
        ) -> Unit = { _, _, _, _ -> }

        /** `UnlockMenuScrollBar()` (`IS-8d`). */
        public var unlockMenuScrollBar: () -> Unit = {}

        /** `gProcScr_Guide_DrawSprites` (`IS-8b`). */
        public var drawSpritesScript: () -> ProcScript = { EMPTY_CHILD_SCRIPT }

        /** `sub_80CE248()` (`IS-8b`): draws category list. */
        public var drawCategories: () -> Unit = {}

        /** `sub_80CE414()` (`IS-8b`): draws initial entry list. */
        public var drawEntries: () -> Unit = {}

        /** `Guide_MainLoop(proc)` (`IS-8d`). */
        public var mainLoop: (proc: Proc) -> Unit = {}

        /** `Guide_OnEnd()` (`IS-8d`). */
        public var onEnd: () -> Unit = {}

        /** `LockGame()` called on Guide entry. */
        public var lockGame: () -> Unit = {}

        /** `UnlockGame()` called on Guide exit. */
        public var unlockGame: () -> Unit = {}

        /** `BMapDispSuspend()` called before `Guide_Init`. */
        public var bMapDispSuspend: () -> Unit = {}

        /** `BMapDispResume()` called after `Guide_OnEnd`. */
        public var bMapDispResume: () -> Unit = {}

        /** `RefreshBMapGraphics()` called after `BMapDispResume`. */
        public var refreshBMapGraphics: () -> Unit = {}

        /** `StartGreenText(proc)` called after `Guide_Init`. */
        public var startGreenText: (proc: Proc) -> Unit = {}

        /** `EndGreenText()` called before `Guide_OnEnd`. */
        public var endGreenText: () -> Unit = {}

        /** `StartFastFadeToBlack()` called on Guide entry and exit. */
        public var startFastFadeToBlack: () -> Unit = {}

        /** `StartFastFadeFromBlack()` called after `StartGreenText` and `RefreshBMapGraphics`. */
        public var startFastFadeFromBlack: () -> Unit = {}

        /** `WaitForFade(proc)` called after each fade start. Null breaks immediately. */
        public var waitForFade: ((proc: Proc) -> Unit)? = null
    }

    private val frameTsaBuf = ByteArray(FRAME_TSA_BUF_SIZE)
    private val localBuf = IntArray(GuideState.MAX_CATEGORIES)

    private val initFunc = ProcFunc { guideInit(it) }
    private val setBlendFunc = ProcFunc { guideSetBlend() }
    private val loopFunc = ProcFunc { hooks.mainLoop(it) }
    private val endFunc = ProcFunc { hooks.onEnd() }
    private val waitFadeFunc = ProcFunc { hooks.waitForFade?.invoke(it) ?: engine.breakProc(it) }

    /**
     * Guide screen proc script (`ProcScr_E_Guide1` at `0x08B12C64`).
     *
     * Transcribed from src/bmguide.c: ProcScr_E_Guide1 (not verified: data tables are not in
     * `decomp_functions.tsv`; `Guide_Init` and `Guide_SetBlend` are verified in
     * `GuideEntryDifferentialTest`).
     */
    public val script: ProcScript = ProcScript(
        "ProcScr_E_Guide1",
        listOf(
            name("guide"),
            call(ProcFunc {
                hooks.lockGame()
                hooks.startFastFadeToBlack()
            }),
            repeat(waitFadeFunc),
            call(ProcFunc { hooks.bMapDispSuspend() }),
            yield(),
            call(initFunc),
            call(ProcFunc {
                hooks.startGreenText(it)
                hooks.startFastFadeFromBlack()
            }),
            repeat(waitFadeFunc),
            call(setBlendFunc),
            repeat(loopFunc),
            call(ProcFunc { hooks.startFastFadeToBlack() }),
            repeat(waitFadeFunc),
            call(ProcFunc { hooks.endGreenText() }),
            call(endFunc),
            yield(),
            call(ProcFunc {
                hooks.bMapDispResume()
                hooks.refreshBMapGraphics()
                hooks.startFastFadeFromBlack()
            }),
            repeat(waitFadeFunc),
            call(ProcFunc { hooks.unlockGame() }),
            end(),
        ),
        newState = { GuideProcState() },
    )

    /**
     * Returns `true` if no entry in `gGuideTable` has its `displayFlag` set.
     *
     * Ported from src/bmguide.c: IsGuideLocked
     */
    public fun isGuideLocked(): Boolean {
        var addr = GUIDE_TABLE
        while (true) {
            if (rom.u8(addr) == SENTINEL_TITLE) {
                return true
            }
            if (flags.checkFlag(rom.u16(addr + 6))) {
                return false
            }
            addr += GUIDE_ENTRY_SIZE
        }
    }

    /**
     * Returns `true` if every unlocked guide entry has also been read (`readFlag` set), or
     * `false` if any unlocked entry is still unread (showing the map menu item in green).
     *
     * Ported from src/bmguide.c: BmGuideTextShowGreenOrNormal
     */
    public fun bmGuideTextShowGreenOrNormal(): Boolean {
        var addr = GUIDE_TABLE
        while (rom.u8(addr) != SENTINEL_TITLE) {
            val displayFlag = rom.u16(addr + 6)
            val readFlag = rom.u16(addr + 8)
            if (flags.checkFlag(displayFlag) && !flags.checkFlag(readFlag)) {
                return false
            }
            addr += GUIDE_ENTRY_SIZE
        }
        return true
    }

    /**
     * Populates [GuideState.topicCategories] and [GuideState.numTopicCategories] from unlocked
     * `gGuideTable` entries.
     *
     * Ported from src/bmguide.c: sub_80CEAE8
     */
    public fun buildTopicCategories() {
        for (i in 0 until GuideState.MAX_CATEGORIES) {
            localBuf[i] = 0
            state.topicCategories[i] = 0
        }

        var addr = GUIDE_TABLE
        while (rom.u8(addr) != SENTINEL_TITLE) {
            val title = rom.u8(addr)
            if (flags.checkFlag(rom.u16(addr + 6))) {
                localBuf[title] = title
            }
            addr += GUIDE_ENTRY_SIZE
        }

        state.numTopicCategories = 0
        for (i in 0 until SENTINEL_TITLE) {
            val v = localBuf[i]
            if (v == 0) continue
            if (state.numTopicCategories == 0) {
                state.topicCategories[0] = v
                state.numTopicCategories++
            } else if (state.topicCategories[0] != v) {
                state.topicCategories[state.numTopicCategories] = v
                state.numTopicCategories++
            }
        }
    }

    /**
     * Populates [GuideState.chapterCategories] and [GuideState.numChapterCategories] from unlocked
     * `gGuideTable` entries.
     *
     * Ported from src/bmguide.c: sub_80CEBA4
     */
    public fun buildChapterCategories() {
        for (i in 0 until GuideState.MAX_CATEGORIES) {
            localBuf[i] = 0xFF
            state.chapterCategories[i] = 0
        }

        var addr = GUIDE_TABLE
        while (rom.u8(addr) != SENTINEL_TITLE) {
            if (flags.checkFlag(rom.u16(addr + 6))) {
                val chapterTitle = rom.u8(addr + 1)
                localBuf[chapterTitle] = chapterTitle
            }
            addr += GUIDE_ENTRY_SIZE
        }

        state.numChapterCategories = 0
        for (i in 0 until SENTINEL_TITLE) {
            val v = localBuf[i]
            if (v == 0xFF) continue
            if (state.numChapterCategories == 0) {
                state.chapterCategories[0] = v
                state.numChapterCategories++
            } else if (state.chapterCategories[0] != v) {
                state.chapterCategories[state.numChapterCategories] = v
                state.numChapterCategories++
            }
        }
    }

    /**
     * Draws the bottom-bar category label on BG0 at `(4, 18)` when sorted by topic.
     *
     * Ported from src/bmguide.c: PutGuideBottomBarText
     */
    public fun putGuideBottomBarText() {
        if (state.sortMode != GuideState.SORT_MODE_TOPIC) {
            return
        }
        text.clearText(state.bottomBarText)
        text.putDrawText(
            state.bottomBarText,
            hardware.mapBuffer(0),
            BOTTOM_BAR_TM_OFFSET,
            TEXT_COLOR_WHITE,
            0,
            messages.getStringFromIndex(MSG_ABOUT),
        )
        val catId = state.topicCategories[state.categoryIdx]
        val catMsgId = rom.u16(TEXT_IDS_CATEGORIES_TOPIC + catId * 2)
        text.drawString(state.bottomBarText, messages.getStringFromIndex(catMsgId))
    }

    /**
     * Initializes `ProcScr_E_Guide1`: resets BG0..3, loads unlocked categories, unpacks Guide
     * palettes/graphics/TSA, draws bottom bar + category/entry lists, and spawns mural, sprite,
     * and scrollbar child procs.
     *
     * Ported from src/bmguide.c: Guide_Init
     */
    public fun guideInit(proc: Proc) {
        hardware.setupBackgrounds(null)

        state.state = GuideState.GUIDE_STATE_0
        state.sortMode = if (flags.checkFlag(FLAG_SORT_MODE)) {
            GuideState.SORT_MODE_CHAPTER
        } else {
            GuideState.SORT_MODE_TOPIC
        }
        state.categoryIdx = 0
        state.entryIdx = 0
        state.categoryScroll = 0
        state.entryScroll = 0

        buildTopicCategories()
        buildChapterCategories()
        UiFrame.loadUiFrameGraphics(hardware, rom, playSt.windowColor)

        hardware.lcd.setDispEnable(1, 1, 1, 1, 1)
        for (bg in 0..3) {
            hardware.lcd.bgHofs[bg] = 0
            hardware.lcd.bgVofs[bg] = 0
        }

        for (bg in 0..3) {
            hardware.fill(hardware.mapBuffer(bg), 0)
        }

        hardware.lcd.setWinEnable(1, 0, 0)
        hardware.lcd.setWin0Box(0, WIN0_TOP, DISPLAY_WIDTH, WIN0_BOTTOM)
        hardware.lcd.setWin0Layers(1, 1, 1, 1, 1)
        hardware.lcd.setWOutLayers(1, 0, 1, 1, 1)

        applyPalette(PAL_GUIDE_SPRITES, 0x12)
        rom.decompressInto(IMG_GUIDE_OBJ_A, hardware.vram, VRAM_GUIDE_OBJ_A_OFF)
        rom.decompressInto(IMG_GUIDE_OBJ_B, hardware.vram, VRAM_GUIDE_OBJ_B_OFF)

        rom.decompressInto(TSA_GUIDE_FRAME, frameTsaBuf, 0)
        BgTilemap.applyTsa(hardware.mapBuffer(2), 0, frameTsaBuf, 0, TILEREF_BG2_FRAME)

        applyPalette(UI_FRAME_PALETTE_A + (playSt.windowColor + 4) * 0x20, 2)

        text.resetTextFont()
        text.initText(state.bottomBarText, BOTTOM_BAR_TILE_WIDTH)
        putGuideBottomBarText()

        text.initText(state.categoryTexts[6], CATEGORY_TEXT_WIDTH)
        text.initText(state.entryTexts[6], ENTRY_TEXT_WIDTH)
        for (i in 0 until VISIBLE_ROWS) {
            text.initText(state.categoryTexts[i], CATEGORY_TEXT_WIDTH)
            text.initText(state.entryTexts[i], ENTRY_TEXT_WIDTH)
        }

        hooks.drawCategories()
        hooks.drawEntries()

        hooks.startMuralBackgroundExt(proc, 18, 2, 0)
        engine.start(hooks.drawSpritesScript(), proc)

        hardware.enableBgSyncByMask(BG_SYNC_ALL)

        hooks.startMenuScrollBarExt(proc, SCROLL_BAR_X, SCROLL_BAR_Y, SCROLL_BAR_VRAM_OFF, 4)
        hooks.updateMenuScrollBarConfig(
            SCROLL_BAR_SEGMENTS,
            state.entryScroll * 16,
            state.numEntries,
            VISIBLE_ROWS,
        )
        hooks.unlockMenuScrollBar()
    }

    /**
     * Configures BG2-over-BG3 alpha blending (`EVA = 15, EVB = 4`).
     *
     * Ported from src/bmguide.c: Guide_SetBlend
     */
    public fun guideSetBlend() {
        hardware.lcd.setBlendConfig(1, BLEND_EVA, BLEND_EVB, 0)
        hardware.lcd.setBlendTargetA(0, 0, 1, 0, 0)
        hardware.lcd.setBlendTargetB(0, 0, 0, 1, 0)
    }

    private fun applyPalette(romAddr: Int, bank: Int) {
        val base = bank * 16
        for (i in 0 until 16) {
            hardware.palette[base + i] = rom.u16(romAddr + i * 2).toShort()
        }
        hardware.enablePaletteSync()
    }

    /** ROM addresses and constants for `src/bmguide.c`. */
    public companion object {
        /** ROM address of `gGuideTable` (`struct GuideEnt[]`, stride `0x0C`). */
        public const val GUIDE_TABLE: Int = 0x08B19E0C

        /** ROM address of `gTextIds_GuideCategoriesTopic`. */
        public const val TEXT_IDS_CATEGORIES_TOPIC: Int = 0x08B12B04

        /** ROM address of `gTextIds_GuideCategoriesChapter`. */
        public const val TEXT_IDS_CATEGORIES_CHAPTER: Int = 0x08B12AE0

        /** ROM address of `Pal_08B17B44`. */
        public const val PAL_GUIDE_SPRITES: Int = 0x08B17B44

        /** ROM address of `Img_08B17864`. */
        public const val IMG_GUIDE_OBJ_A: Int = 0x08B17864

        /** ROM address of `Img_08B177C0`. */
        public const val IMG_GUIDE_OBJ_B: Int = 0x08B177C0

        /** ROM address of `Tsa_08B176CC`. */
        public const val TSA_GUIDE_FRAME: Int = 0x08B176CC

        /** ROM address of `gUiFramePaletteA`. */
        public const val UI_FRAME_PALETTE_A: Int = 0x085B6BB4

        /** Entry stride of `gGuideTable`. */
        public const val GUIDE_ENTRY_SIZE: Int = 0x0C

        /** Sentinel `title` value terminating `gGuideTable`. */
        public const val SENTINEL_TITLE: Int = 12

        /** Event flag selecting chapter sort mode when set. */
        public const val FLAG_SORT_MODE: Int = 0xB3

        private const val MSG_ABOUT = 0x05D4
        private const val TEXT_COLOR_WHITE = 0
        private const val BOTTOM_BAR_TM_OFFSET = 18 * 0x20 + 4
        private const val BOTTOM_BAR_TILE_WIDTH = 22
        private const val CATEGORY_TEXT_WIDTH = 9
        private const val ENTRY_TEXT_WIDTH = 18
        private const val VISIBLE_ROWS = 6

        private const val DISPLAY_WIDTH = 240
        private const val WIN0_TOP = 40
        private const val WIN0_BOTTOM = 136
        private const val BLEND_EVA = 15
        private const val BLEND_EVB = 4

        private const val VRAM_GUIDE_OBJ_A_OFF = 0x11000
        private const val VRAM_GUIDE_OBJ_B_OFF = 0x11800
        private const val FRAME_TSA_BUF_SIZE = 0x600
        private const val TILEREF_BG2_FRAME = 0x1000

        private const val SCROLL_BAR_X = 224
        private const val SCROLL_BAR_Y = 47
        private const val SCROLL_BAR_VRAM_OFF = 0x800
        private const val SCROLL_BAR_SEGMENTS = 10
        private const val BG_SYNC_ALL = 0x0F

        private val EMPTY_CHILD_SCRIPT = ProcScript("EmptyChild", listOf(end()))
    }
}
