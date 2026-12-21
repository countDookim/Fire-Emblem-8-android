package fe8.game.chapterstatus

import fe8.game.RomView
import fe8.game.bm.BattleMapNodes
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitSprites
import fe8.game.bm.UnitTable
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.UiFrame
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.label
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.yield
import gbafe.render.BgHardware
import gbafe.render.BgTilemap
import gbafe.render.ScreenFade
import gbafe.text.TextSystem

/**
 * Chapter status screen entry, initialization, font setup, layer display, and unit/boss counts
 * (`src/uichapterstatus.c`): [startChapterStatusScreen], [init], [setupFont], [showAllLayers],
 * [getEnemyBossUnit], [countEnemyBossUnits], [countUnitsByFaction], and [script]
 * (`gProcScr_ChapterStatusScreen`).
 *
 * Sibling `IS-6b..d` and `IS-5e` callbacks (`ChapterStatus_DrawText`,
 * `ChapterStatus_LoopKeyHandler`, `ChapterStatus_OnEnd`, `ChapterStatus_FocusLeaderUnit`,
 * `sub_8013F58`, `StartMuralBackground`, `EndMuralBackground`, `ProcScr_StatusScreenSpriteDraw`)
 * plus external map-loop hooks (`LockGame`, `UnlockGame`, `BMapDispSuspend`, `BMapDispResume`,
 * `RefreshBMapGraphics`, `GetGlobalCompletionCount`) are wired through [Hooks].
 */
public class ChapterStatusScreen(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val hardware: BgHardware,
    private val playSt: PlaySt,
    private val units: UnitTable,
    private val text: TextSystem,
    private val fade: ScreenFade,
    private val helpPromptSprite: HelpPromptSprite,
    private val unitSprites: UnitSprites,
    private val battleMapNodes: BattleMapNodes,
    /** Pre-allocated `gStatusScreenSt` and `gChapterStatusText[2]`. */
    public val statusScreenSt: ChapterStatusFontState = ChapterStatusFontState(),
    /** External and sibling callbacks; defaults are no-ops unless noted. */
    public val hooks: Hooks = Hooks(),
) {
    /** Callbacks for sibling `IS-6b..d` / `IS-5e` modules and battle-map loop integration. */
    public class Hooks {
        /** `LockGame()` (`src/bm.c`). */
        public var lockGame: () -> Unit = {}

        /** `UnlockGame()` (`src/bm.c`). */
        public var unlockGame: () -> Unit = {}

        /** `BMapDispSuspend()` (`src/bmio.c`). */
        public var bMapDispSuspend: () -> Unit = {}

        /** `BMapDispResume()` (`src/bmio.c`). */
        public var bMapDispResume: () -> Unit = {}

        /** `RefreshBMapGraphics()` (`src/bmio.c`). */
        public var refreshBMapGraphics: () -> Unit = {}

        /** `GetGlobalCompletionCount()` (`src/bmsave-bwl.c`). */
        public var getGlobalCompletionCount: () -> Int = { 0 }

        /** `StartMuralBackground(parent, vram, pal)` (`src/mural_background.c`, `IS-5e`). */
        public var startMuralBackground: (parent: Proc, vramOffset: Int, pal: Int) -> Unit =
            { _, _, _ -> }

        /** `EndMuralBackground()` (`src/mural_background.c`, `IS-6c`). */
        public var endMuralBackground: (proc: Proc) -> Unit = {}

        /** `ChapterStatus_DrawText(proc)` (`IS-6b`). */
        public var drawText: (proc: Proc) -> Unit = {}

        /** `ChapterStatus_LoopKeyHandler(proc)` (`IS-6c`). */
        public var loopKeyHandler: (proc: Proc) -> Unit = {}

        /** `ChapterStatus_OnEnd(proc)` (`IS-6c`). */
        public var onEnd: (proc: Proc) -> Unit = {}

        /** `ChapterStatus_FocusLeaderUnit(proc)` (`IS-6c`). */
        public var focusLeaderUnit: (proc: Proc) -> Unit = {}

        /** `sub_8013F58(proc)` (`src/bmlib.c`, `IS-6c`). */
        public var sub8013F58: (proc: Proc) -> Unit = {}

        /** `ProcScr_StatusScreenSpriteDraw` child proc script (`IS-6d`). */
        public var statusScreenSpriteDrawScript: () -> ProcScript = { EMPTY_CHILD_SCRIPT }
    }

    /** `gGenericBuffer` (0x2000 bytes): reusable scratch buffer for TSA decompression. */
    private val genericBuffer = ByteArray(GENERIC_BUFFER_SIZE)

    /**
     * Main chapter status proc script (`gProcScr_ChapterStatusScreen` at `0x08A01B54`).
     *
     * Transcribed from src/uichapterstatus.c: gProcScr_ChapterStatusScreen (not verified: entry
     * portion through `ChapterStatus_ShowAllLayers` and `ChapterStatus_LoopKeyHandler` is
     * exercised by `IS-6a`; exit portion waits on `IS-6c`)
     */
    public val script: ProcScript = ProcScript(
        "gProcScr_ChapterStatusScreen",
        listOf(
            call(ProcFunc { hooks.lockGame() }),
            call(ProcFunc { fade.startFastFadeToBlack() }),
            repeat(ProcFunc { fade.waitForFade(it) }),
            call(ProcFunc { hooks.bMapDispSuspend() }),
            call(ProcFunc { init(it) }),
            call(ProcFunc { hooks.drawText(it) }),
            call(ProcFunc { showAllLayers() }),
            label(0),
            repeat(ProcFunc { hooks.loopKeyHandler(it) }),
            label(1),
            call(ProcFunc { hooks.sub8013F58(it) }),
            yield(),
            call(ProcFunc { hooks.endMuralBackground(it) }),
            call(ProcFunc { hooks.onEnd(it) }),
            call(ProcFunc { hooks.bMapDispResume() }),
            call(ProcFunc { hooks.refreshBMapGraphics() }),
            call(ProcFunc { fade.startFadeFromBlack(FAST_FADE_SPEED) }),
            repeat(ProcFunc { fade.waitForFade(it) }),
            call(ProcFunc { hooks.focusLeaderUnit(it) }),
            yield(),
            call(ProcFunc { hooks.unlockGame() }),
            end(),
        ),
        newState = { ChapterStatusProcState() },
    )

    /**
     * Starts `gProcScr_ChapterStatusScreen` with `unk3f = 0` on `PROC_TREE_3` when [parent] is
     * null, or blocking [parent] otherwise.
     *
     * Partially ported from src/uichapterstatus.c: StartChapterStatusScreen (verified: `parent ==
     * null` arm starting on `PROC_TREE_3` with `unk3f = 0`; unverified: `parent != null` blocking
     * arm)
     */
    public fun startChapterStatusScreen(parent: Proc? = null) {
        val proc = if (parent != null) {
            engine.startBlocking(script, parent)!!
        } else {
            engine.start(script, PROC_TREE_3)
        }
        (proc.state as ChapterStatusProcState).unk3f = 0
    }

    /**
     * Returns the deployment ID of the enemy boss unit (`0` if none): checks chapter-specific boss
     * characters first (`CHAPTER_E_13`/`E_15`/`I_15`/`E_20`/`I_20`), then scans red units
     * (`FACTION_RED + 1 until FACTION_PURPLE`) for `CA_BOSS`.
     *
     * Partially ported from src/uichapterstatus.c: GetEnemyBossUnit (verified: Prologue `CA_BOSS`
     * scan returning O'Neill `0x81`; unverified: `CHAPTER_E_13`/`E_15`/`I_15`/`E_20`/`I_20`
     * special-case arms and no-boss `0` return)
     */
    public fun getEnemyBossUnit(): Int {
        val specialId = when (playSt.chapterIndex) {
            CHAPTER_E_13 -> units.getUnitFromCharId(CHARACTER_AIAS)
            CHAPTER_E_15 -> units.getUnitFromCharId(CHARACTER_VALTER)
            CHAPTER_I_15 -> units.getUnitFromCharId(CHARACTER_CAELLACH)
            CHAPTER_E_20, CHAPTER_I_20 -> units.getUnitFromCharId(CHARACTER_MORVA)
            else -> -1
        }
        if (specialId > 0) {
            return specialId
        }

        for (i in FACTION_RED + 1 until FACTION_PURPLE) {
            if (!units.isValid(i)) {
                continue
            }
            if ((units.cAttributes(i) and CA_BOSS) == 0) {
                continue
            }
            return i
        }

        return 0
    }

    /**
     * Returns the number of valid red units (`FACTION_RED + 1 until FACTION_PURPLE`) carrying the
     * `CA_BOSS` attribute.
     *
     * Ported from src/uichapterstatus.c: CountEnemyBossUnits
     */
    public fun countEnemyBossUnits(): Int {
        var count = 0

        for (i in FACTION_RED + 1 until FACTION_PURPLE) {
            if (!units.isValid(i)) {
                continue
            }
            if ((units.cAttributes(i) and CA_BOSS) == 0) {
                continue
            }
            count++
        }

        return count
    }

    /**
     * Returns the number of valid units in [faction] (`faction + 1 until faction + 0x40`) that do
     * not have `US_UNAVAILABLE` set.
     *
     * Partially ported from src/uichapterstatus.c: CountUnitsByFaction (verified: `FACTION_BLUE` ->
     * 2 and `FACTION_RED` -> 3 in Prologue; unverified: `US_UNAVAILABLE` skip arm)
     */
    public fun countUnitsByFaction(faction: Int): Int {
        var count = 0

        for (i in faction + 1 until faction + 0x40) {
            if (!units.isValid(i)) {
                continue
            }
            if ((units.state(i) and UnitTable.US_UNAVAILABLE) != 0) {
                continue
            }
            count++
        }

        return count
    }

    /**
     * Initializes BG hardware, palettes, UI frame/TSA/sprite graphics, faction counts, leader and
     * boss units, unit sprites, WIN0 clipping, mural background, help prompt sprite, and the
     * child sprite-draw proc, then hides all display layers until [showAllLayers].
     *
     * Partially ported from src/uichapterstatus.c: ChapterStatus_Init (verified: Prologue entry
     * with `restoreStateOnExit = false` and `countEnemyBossUnits() != 0`; unverified:
     * `US_UNSELECTABLE` `restoreStateOnExit = true` arm and `countEnemyBossUnits() == 0` arm)
     */
    public fun init(proc: Proc) {
        val state = proc.state as ChapterStatusProcState

        hardware.setupBackgrounds(null)

        setBgPriority(0, 0)
        setBgPriority(1, 1)
        setBgPriority(2, 2)
        setBgPriority(3, 3)

        setBgPriority(0, 0)
        setBgPriority(1, 1)
        setBgPriority(2, 2)
        setBgPriority(3, 2)

        text.resetText()
        UiFrame.loadUiFrameGraphics(hardware, rom, playSt.windowColor)

        state.unk3c = 0
        state.helpTextActive = false
        state.focusUnitOnExit = false

        hardware.lcd.setBgPosition(0, BG0_HOFS, BG0_VOFS)
        hardware.lcd.setBgPosition(1, BG1_HOFS, BG1_VOFS)
        hardware.lcd.setBgPosition(2, BG2_HOFS, BG2_VOFS)
        hardware.lcd.setBgPosition(3, BG3_HOFS, BG3_VOFS)

        UiFrame.clearBg0Bg1(hardware)

        applyPalettes(UI_FRAME_PALETTE_A, BG_FRAME_PAL_BANK, BG_FRAME_PAL_COUNT)
        rom.decompressInto(IMG_08A2E5EC, hardware.vram, BG_TILES_CHR * TILE_SIZE_4BPP)

        rom.decompressInto(TSA_CHAPTER_STATUS_UI, genericBuffer, 0)
        BgTilemap.applyTsa(hardware.mapBuffer(2), 0, genericBuffer, 0, TILEREF_BG2_TSA)

        rom.decompressInto(
            IMG_PLAY_STATUS_SPRITES,
            hardware.vram,
            OBJ_VRAM0 + OBJ_PLAY_STATUS_CHR * TILE_SIZE_4BPP,
        )
        applyPalettes(PAL_PLAY_STATUS_SPRITES, OBJ_PLAY_STATUS_PAL_BANK, OBJ_PLAY_STATUS_PAL_COUNT)

        rom.decompressInto(
            IMG_CHAPTER_STATUS_SELECTOR,
            hardware.vram,
            OBJ_VRAM0 + OBJ_SELECTOR_CHR * TILE_SIZE_4BPP,
        )

        hardware.lcd.setBlendConfig(0, DEFAULT_EVA, 0, 0)

        hardware.enableBgSyncByMask(BG_ALL_SYNC_MASK)

        state.unk2d = 0
        state.unitIndex = 0
        state.timer = 0

        val leaderId = units.getUnitFromCharId(units.getPlayerLeaderPid(playSt, battleMapNodes))
        state.units[0] = if (leaderId > 0) leaderId else 0

        state.numAllyUnits = countUnitsByFaction(FACTION_BLUE)

        state.timesCompleted = hooks.getGlobalCompletionCount()

        val leader = state.units[0]
        if (leader > 0 && (units.state(leader) and UnitTable.US_UNSELECTABLE) != 0) {
            units.setState(
                leader,
                units.state(leader) and UnitTable.US_UNSELECTABLE.inv(),
            )
            state.restoreStateOnExit = true
        } else {
            state.restoreStateOnExit = false
        }

        if (countEnemyBossUnits() != 0) {
            state.units[1] = getEnemyBossUnit()
        } else {
            state.units[1] = 0
        }

        state.numEnemyUnits = countUnitsByFaction(FACTION_RED)

        unitSprites.applyUnitSpritePalettes()

        for (i in 0 until 2) {
            val unitId = state.units[i]
            if (unitId == 0) {
                continue
            }
            unitSprites.useUnitSprite(units.getUnitSMSId(unitId))
        }

        unitSprites.forceSyncUnitSpriteSheet()

        hardware.lcd.setWinEnable(1, 0, 0)
        hardware.lcd.setWin0Box(0, WIN0_TOP, DISPLAY_WIDTH, WIN0_BOTTOM)
        hardware.lcd.setWin0Layers(1, 1, 1, 1, 1)
        hardware.lcd.setWOutLayers(1, 0, 1, 1, 1)

        hooks.startMuralBackground(proc, 0, MURAL_PAL_BANK)

        applyPalettes(PAL_COMM_GAME_BG_IN_SHOP, MURAL_PAL_BANK, MURAL_PAL_COUNT)

        helpPromptSprite.startHelpPromptSprite(HELP_PROMPT_X, HELP_PROMPT_Y, HELP_PROMPT_PAL, proc)

        engine.start(hooks.statusScreenSpriteDrawScript(), proc)

        hardware.lcd.setDispEnable(0, 0, 0, 0, 0)
    }

    /**
     * Enables all four background layers and OBJ in `DISPCNT`.
     *
     * Ported from src/uichapterstatus.c: ChapterStatus_ShowAllLayers
     */
    public fun showAllLayers() {
        hardware.lcd.setDispEnable(1, 1, 1, 1, 1)
    }

    /**
     * Loads `Pal_Text` into OBJ palette bank 10 (`0x1A`), configures `gStatusScreenSt.font` at
     * `OBJ_CHR_ADDR(0x3C0)` with system glyphs, initializes `gStatusScreenSt.th`, and restores the
     * default text font.
     *
     * Ported from src/uichapterstatus.c: ChapterStatus_SetupFont
     */
    public fun setupFont() {
        applyPalettes(PAL_TEXT, OBJ_FONT_PAL_BANK, 1)

        text.initSpriteTextFont(statusScreenSt.font, OBJ_FONT_VRAM_ADDR, OBJ_FONT_PAL_BANK)

        text.setTextFont(statusScreenSt.font)
        text.setTextFontGlyphs(TextSystem.GLYPHS_SYSTEM)

        text.initSpriteText(statusScreenSt.th)

        text.setTextFont(null)
    }

    private fun setBgPriority(bg: Int, priority: Int) {
        hardware.lcd.bgCnt[bg] = (hardware.lcd.bgCnt[bg] and 3.inv()) or (priority and 3)
    }

    private fun applyPalettes(romAddr: Int, bankId: Int, bankCount: Int) {
        val dstStart = bankId * PALETTE_BANK_COLORS
        val count = bankCount * PALETTE_BANK_COLORS
        for (i in 0 until count) {
            hardware.palette[dstStart + i] = rom.u16(romAddr + 2 * i).toShort()
        }
        hardware.enablePaletteSync()
    }

    /** ROM addresses, constants, and faction IDs for chapter status entry and counts. */
    public companion object {
        /** `FACTION_BLUE` (`include/bmunit.h`). */
        public const val FACTION_BLUE: Int = 0x00

        /** `FACTION_RED` (`include/bmunit.h`). */
        public const val FACTION_RED: Int = 0x80

        /** `FACTION_PURPLE` (`include/bmunit.h`). */
        public const val FACTION_PURPLE: Int = 0xC0

        /** ROM address of `gUiFramePaletteA`. */
        public const val UI_FRAME_PALETTE_A: Int = 0x085B6BB4

        /** ROM address of `Pal_Text`. */
        public const val PAL_TEXT: Int = 0x0859EF00

        /** ROM address of `Img_PlayStatusSprites`. */
        public const val IMG_PLAY_STATUS_SPRITES: Int = 0x08A2D32C

        /** ROM address of `Pal_PlayStatusSprites`. */
        public const val PAL_PLAY_STATUS_SPRITES: Int = 0x08A2E1B8

        /** ROM address of `Img_ChapterStatusSelectorSprite`. */
        public const val IMG_CHAPTER_STATUS_SELECTOR: Int = 0x08A2E1F8

        /** ROM address of `Tsa_ChapterStatusUi`. */
        public const val TSA_CHAPTER_STATUS_UI: Int = 0x08A2E4C4

        /** ROM address of `Img_08A2E5EC`. */
        public const val IMG_08A2E5EC: Int = 0x08A2E5EC

        /** ROM address of `Pal_CommGameBgScreenInShop`. */
        public const val PAL_COMM_GAME_BG_IN_SHOP: Int = 0x08B1754C

        private val EMPTY_CHILD_SCRIPT = ProcScript("EmptyChild", listOf(end()))

        private const val PROC_TREE_3 = 3
        private const val GENERIC_BUFFER_SIZE = 0x2000
        private const val TILE_SIZE_4BPP = 0x20
        private const val PALETTE_BANK_COLORS = 16
        private const val FAST_FADE_SPEED = 0x40
        private const val DISPLAY_WIDTH = 240
        private const val OBJ_VRAM0 = 0x10000
        private const val VRAM_BASE = 0x06000000

        private const val BG_FRAME_PAL_BANK = 2
        private const val BG_FRAME_PAL_COUNT = 3
        private const val BG_TILES_CHR = 0x2C0
        private const val TILEREF_BG2_TSA = 1 shl 12
        private const val OBJ_PLAY_STATUS_CHR = 0x180
        private const val OBJ_PLAY_STATUS_PAL_BANK = 0x18
        private const val OBJ_PLAY_STATUS_PAL_COUNT = 2
        private const val OBJ_SELECTOR_CHR = 0x198
        private const val DEFAULT_EVA = 0x10
        private const val BG_ALL_SYNC_MASK = 0xF

        private const val BG0_HOFS = -2
        private const val BG0_VOFS = -4
        private const val BG1_HOFS = 0
        private const val BG1_VOFS = -2
        private const val BG2_HOFS = 0
        private const val BG2_VOFS = -36
        private const val BG3_HOFS = 0
        private const val BG3_VOFS = 0

        private const val WIN0_TOP = 40
        private const val WIN0_BOTTOM = 72
        private const val MURAL_PAL_BANK = 14
        private const val MURAL_PAL_COUNT = 2
        private const val HELP_PROMPT_X = 200
        private const val HELP_PROMPT_Y = 18
        private const val HELP_PROMPT_PAL = 2

        private const val OBJ_FONT_PAL_BANK = 0x1A
        private const val OBJ_FONT_CHR = 0x3C0
        private const val OBJ_FONT_VRAM_ADDR = VRAM_BASE + OBJ_VRAM0 + OBJ_FONT_CHR * TILE_SIZE_4BPP

        private const val CA_BOSS = 1 shl 15

        private const val CHAPTER_E_13 = 0x0D
        private const val CHAPTER_E_15 = 0x0F
        private const val CHAPTER_I_15 = 0x1C
        private const val CHAPTER_E_20 = 0x14
        private const val CHAPTER_I_20 = 0x21

        private const val CHARACTER_MORVA = 0x41
        private const val CHARACTER_VALTER = 0x43
        private const val CHARACTER_AIAS = 0x51
        private const val CHARACTER_CAELLACH = 0x53
    }
}
