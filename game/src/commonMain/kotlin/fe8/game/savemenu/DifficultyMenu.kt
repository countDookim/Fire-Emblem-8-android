package fe8.game.savemenu

import fe8.game.RomView
import fe8.game.bm.PlaySt
import fe8.game.ui.UiFrame
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcArgFunc
import gbafe.proc.ProcBoolFunc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.callArg
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.label
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.setEndCb
import gbafe.proc.ProcScripts.sleep
import gbafe.proc.ProcScripts.whileTrue
import gbafe.proc.ProcScripts.yield
import gbafe.render.ArchivedPaletteFade
import gbafe.render.BgHardware
import gbafe.render.BgTilemap
import gbafe.render.SpriteLayers
import gbafe.text.MsgStrings
import gbafe.text.Text
import gbafe.text.TextSystem

/**
 * Per-proc state of `gProcScr_DrawDifficultyMenuSprites` (`struct DifficultyMenuSpritesProc` in
 * `include/savemenu.h`) written by the difficulty screen's init/key handler and updated every
 * frame by [DifficultyMenuSprites].
 */
public class DifficultyMenuSpritesState {
    /**
     * `flags_0` (+0x29 bit 0): pending-glide flag set by [DifficultyMenu.startDifficultyCursorMove]
     * and cleared when [DifficultyMenuSprites.drawDifficultyMenuCursorMaybe] starts the glide.
     */
    public var flags0: Boolean = false

    /**
     * `flags_1` (+0x29 bit 1): active-glide flag set while the cursor interpolates between rows;
     * blocks confirm/cancel input in [DifficultyMenu.difficultySelectLoopKeyHandler].
     */
    public var flags1: Boolean = false

    /**
     * `unk_2a` (+0x2A, `u8`): sprite animation frame counter incremented mod 256 each frame;
     * drives the cursor vertical bob and active-row highlight palette cycle.
     */
    public var unk2a: Int = 0

    /** `current_selection` (+0x2B, `u8`): highlighted difficulty option (`0..2`). */
    public var currentSelection: Int = 0

    /**
     * `unk_2c` (+0x2C, `s16`): current cursor X coordinate, seeded from
     * `gUnknown_08A209FC[selection].a` and updated during cursor glides.
     */
    public var unk2c: Int = 0

    /**
     * `unk_2e` (+0x2E, `s16`): current cursor base Y coordinate before adding the bobbing offset,
     * seeded from `gUnknown_08A209FC[selection].b` and updated during cursor glides.
     */
    public var unk2e: Int = 0

    /** `unk_30` (+0x30, `u16`): glide start X coordinate, set by [DifficultyMenu.startDifficultyCursorMove]. */
    public var unk30: Int = 0

    /** `unk_32` (+0x32, `u16`): glide start Y coordinate, set by [DifficultyMenu.startDifficultyCursorMove]. */
    public var unk32: Int = 0

    /** `unk_34` (+0x34, `u16`): glide target X coordinate, set by [DifficultyMenu.startDifficultyCursorMove]. */
    public var unk34: Int = 0

    /** `unk_36` (+0x36, `u16`): glide target Y coordinate, set by [DifficultyMenu.startDifficultyCursorMove]. */
    public var unk36: Int = 0

    /** `unk_38` (+0x38, `s16`): signed horizontal glide delta (`unk_34 - unk_30`). */
    public var unk38: Int = 0

    /** `unk_3a` (+0x3A, `s16`): signed vertical glide delta (`unk_36 - unk_32`). */
    public var unk3a: Int = 0

    /** `unk_3c` (+0x3C, `s16`): cursor glide step counter (`0..4` over the 4-frame interpolation). */
    public var unk3c: Int = 0
}

/** Per-proc state of `ProcScr_NewGameDifficultySelect` (`struct DifficultyMenuProc` in `include/savemenu.h`). */
public class DifficultyMenuState {
    /**
     * `unk_2c` (+0x2C, `int`): frame counter cleared on init and confirm/cancel; in the decomp it
     * is only incremented by the unused window-wipe helpers `sub_80AC1BC`/`sub_80AC22C`.
     */
    public var unk2c: Int = 0

    /** `current_selection` (+0x30, `u8`): selected difficulty index (`0..2`, descriptions `MSG_149..MSG_14B`). */
    public var currentSelection: Int = 0

    /** `sprites_proc` (+0x34): child `gProcScr_DrawDifficultyMenuSprites` proc started by `StartDrawDifficultyMenuSprites`. */
    public var spritesProc: Proc? = null

    /** `unk_38[5]` (+0x38, `struct Text[5]`): the five 14-tile lines of the difficulty description. */
    public val texts: Array<Text> = Array(TEXT_LINES) { Text() }

    /** Layout constants of the difficulty description text. */
    public companion object {
        /** Number of description text lines (`unk_38[5]`). */
        public const val TEXT_LINES: Int = 5
    }
}

/**
 * The new-game difficulty select screen (`src/difficultymenu.c`): runs
 * `ProcScr_NewGameDifficultySelect` as a blocking child of the save menu, setting up the
 * background panel, description text, and option sprites, handling D-pad Up/Down navigation and
 * A/Start/B confirm or cancel input, and writing the chosen difficulty back via [hooks].
 */
public class DifficultyMenu(
    /** The proc scheduler running the screen. */
    private val engine: ProcEngine,
    /** Display hardware (tilemaps, palette, VRAM, LCD). */
    private val hardware: BgHardware,
    /** Whole-ROM view supplying graphics, palettes, cursor targets, and description text IDs. */
    private val rom: RomView,
    /** Persistent play state (`gPlaySt`, supplying the window frame colour). */
    private val playSt: PlaySt,
    /** Text renderer for the description lines. */
    private val text: TextSystem,
    /** Message string table (`GetStringFromIndex`). */
    private val messages: MsgStrings,
    /** Archived palette fade (`NewFadeIn`, `NewFadeOut`, `FadeInExists`, `FadeOutExists`). */
    private val fade: ArchivedPaletteFade,
    /** Callbacks connecting the sprite child, sound effects, and parent save-menu selection write. */
    public val hooks: Hooks = Hooks(),
    /** Key status (`gKeyStatusPtr`) read by [difficultySelectLoopKeyHandler]. */
    private val keys: KeyStatus = KeyStatus(),
    /** Sprite layers passed to the default [DifficultyMenuSprites] child. */
    private val layers: SpriteLayers = SpriteLayers(),
) {
    /** External callbacks wired by the save menu assembly or tests. */
    public class Hooks(
        /**
         * `DifficultySelect_Loop_KeyHandler` (`src/difficultymenu.c`), the `PROC_REPEAT` at label 0.
         * When null, [script] runs [difficultySelectLoopKeyHandler]; callers or tests may override it.
         */
        public var keyHandler: ProcFunc? = null,
        /**
         * `StartDrawDifficultyMenuSprites(parent)` (`src/difficultymenu.c`): starts the sprite
         * child whose [Proc.state] must be a [DifficultyMenuSpritesState]. When null,
         * [initDifficultySelectScreen] starts the built-in [DifficultyMenuSprites] child.
         */
        public var startSprites: ((Proc) -> Proc?)? = null,
        /** `PlaySoundEffect(songId)` called on cursor moves, confirms, and cancels. */
        public var playSoundEffect: (songId: Int) -> Unit = {},
        /**
         * `SaveMenu_SetDifficultyChoice(difficulty, unk3d)` (`src/savemenu.c`): records the chosen
         * difficulty (`0..2`, or `3` on cancel) and `unk_3d` on the parent `SaveMenuProc`.
         */
        public var setDifficultyChoice: (difficulty: Int, unk3d: Int) -> Unit = { _, _ -> },
    )

    private val defaultSprites: DifficultyMenuSprites by lazy {
        DifficultyMenuSprites(engine, hardware, layers, rom)
    }

    /** Wires [sprites] (`StartDrawDifficultyMenuSprites`) into [Hooks.startSprites]. */
    public fun wireSprites(sprites: DifficultyMenuSprites) {
        hooks.startSprites = { parent -> sprites.startDrawDifficultyMenuSprites(parent) }
    }

    /**
     * `ProcScr_NewGameDifficultySelect` (`src/difficultymenu.c`). Command indices match the ROM
     * script (labels count as commands; the script has no `PROC_NAME`).
     */
    public val script: ProcScript = ProcScript(
        "ProcScr_NewGameDifficultySelect",
        listOf(
            setEndCb(ProcFunc { difficultySelectOnEnd(it) }),
            call(ProcFunc { disableAllGfx() }),
            yield(),
            call(ProcFunc { difficultySelectInit(it) }),
            sleep(1),
            call(ProcFunc { enableAllGfx() }),
            callArg(ProcArgFunc { speed, proc -> fade.newFadeIn(speed, proc); true }, FADE_SPEED),
            whileTrue(ProcBoolFunc { fade.exists() }),
            label(LABEL_LOOP),
            repeat(ProcFunc { proc ->
                val handler = hooks.keyHandler
                if (handler != null) handler.invoke(proc) else difficultySelectLoopKeyHandler(proc)
            }),
            label(LABEL_CONFIRM),
            // Hold briefly after confirm before fading back to the save-slot select screen.
            sleep(CONFIRM_DELAY_FRAMES),
            label(LABEL_CANCEL),
            callArg(ProcArgFunc { speed, proc -> fade.newFadeOut(speed, proc); true }, FADE_SPEED),
            whileTrue(ProcBoolFunc { fade.fadeOutExists() }),
            call(ProcFunc { }), // nullsub_64 in src/difficultymenu.c
            end(),
        ),
        newState = { DifficultyMenuState() },
    )

    /**
     * Starts [script] as a blocking child of [parent], the save menu proc.
     *
     * Ported from src/difficultymenu.c: NewNewGameDifficultySelect
     */
    public fun newNewGameDifficultySelect(parent: Proc): Proc? =
        engine.startBlocking(script, parent)

    /**
     * Ends the difficulty screen and resumes the parent save menu's slot/background draw proc
     * (`savedraw->unk_29 = 1`).
     *
     * Ported from src/difficultymenu.c: DifficultySelect_OnEnd
     */
    public fun difficultySelectOnEnd(proc: Proc) {
        saveDrawOf(proc).drawActive = 1
    }

    /**
     * Resets the proc selection/counter and initializes the difficulty select screen graphics.
     *
     * Ported from src/difficultymenu.c: DifficultySelect_Init
     */
    public fun difficultySelectInit(proc: Proc) {
        val state = proc.state as DifficultyMenuState
        state.currentSelection = 0
        state.unk2c = 0
        initDifficultySelectScreen(proc)
    }

    /**
     * Loads the window frame, text strips, palettes, OBJ tiles and BG1 panel, clears the BG0/BG1
     * tilemaps, pauses the parent `savedraw` proc (`unk_29 = 0`), draws the description of
     * selection 0, starts the sprite child and seeds its cursor position.
     *
     * Partially ported from src/difficultymenu.c: InitDifficultySelectScreen (verified at step
     * 985 and f1020 of `ram_trace_newgame`, `f1005`/`f1365` of `ram_trace_difficulty_nav`, and
     * `f1020` of `ram_trace_difficulty_hard`: BG tilemaps, VRAM, palettes, `unk_29`, `unk_2c`,
     * sprite child launch and seeded sprite fields; not verified: the `windowColor` palette
     * choice, as captures have one colour, and the `Pal_SaveScreenSprits` load, which
     * `Pal_DifficultyMenuObjs` overwrites in full)
     */
    public fun initDifficultySelectScreen(proc: Proc) {
        val state = proc.state as DifficultyMenuState

        text.resetTextFont()
        UiFrame.loadUiFrameGraphics(hardware, rom, playSt.windowColor)
        text.resetText()

        for (i in 0 until DifficultyMenuState.TEXT_LINES) {
            text.initText(state.texts[i], TEXT_TILE_WIDTH)
        }

        applyPalettes(SaveMenuScreen.PAL_SAVE_MENU_BG, BG_PAL_SAVE_MENU_START_BANK, BG_PAL_SAVE_MENU_BANK_COUNT)
        applyPalettes(SaveMenuScreen.PAL_MAIN_MENU_BG_FOG, SaveMenuScreen.BGPAL_SAVEMENU_BGFOG, 1)
        applyPalettes(SaveMenuScreen.PAL_SAVE_SCREEN_SPRITES, OBJ_PAL_SAVE_SCREEN_START_BANK, OBJ_PAL_SAVE_SCREEN_BANK_COUNT)
        applyPalettes(SaveMenuScreen.PAL_08A295B4, BG_PAL_08A295B4_BANK, 1)

        rom.decompressInto(IMG_DIFFICULTY_MENU_OBJS, hardware.vram, OBJ_TILES_OFFSET)
        // Overwrites OBJ banks 1..10 (including the Pal_SaveScreenSprits range loaded above).
        applyPalettes(PAL_DIFFICULTY_MENU_OBJS, OBJ_PAL_DIFFICULTY_OBJS_START_BANK, OBJ_PAL_DIFFICULTY_OBJS_BANK_COUNT)

        hardware.enablePaletteSync()

        // Pause the parent save menu's background/slot sprite drawer while the difficulty screen is open.
        saveDrawOf(proc).drawActive = 0

        hardware.fill(hardware.mapBuffer(BG0), 0)
        hardware.fill(hardware.mapBuffer(BG1), 0)

        val panelTsaBuffer = ByteArray(GENERIC_PANEL_BYTES)
        rom.decompressInto(TSA_DIFFICULTY_PANEL, panelTsaBuffer, 0)
        BgTilemap.applyTsa(hardware.mapBuffer(BG1), BG1_PANEL_OFFSET, panelTsaBuffer, 0, BG1_PANEL_TILE_BASE)

        drawDifficultyModeText(state)
        putDifficultyModeText(state)

        hardware.enableBgSyncByMask(BG0_SYNC_BIT or BG1_SYNC_BIT)

        state.spritesProc =
            hooks.startSprites?.invoke(proc) ?: defaultSprites.startDrawDifficultyMenuSprites(proc)
        state.currentSelection = 0
        (state.spritesProc?.state as? DifficultyMenuSpritesState)?.let { sprites ->
            sprites.currentSelection = 0
            sprites.unk2c = cursorTargetX(0)
            sprites.unk2e = cursorTargetY(0)
        }
    }

    /**
     * Handles D-pad Up/Down selection changes (`repeatedKeys`), waits while the cursor glides
     * (`flags1`), and confirms (`A`/`Start` -> `LABEL_CONFIRM`) or cancels (`B` -> `LABEL_CANCEL`)
     * on `newKeys` (noting `state.unk2c = 0` writes over already-zero `unk2c`, as window
     * animations are not part of the script).
     *
     * Ported from src/difficultymenu.c: DifficultySelect_Loop_KeyHandler
     */
    public fun difficultySelectLoopKeyHandler(proc: Proc) {
        val state = proc.state as DifficultyMenuState
        var hasChanged = false

        if (keys.repeatedKeys and DPAD_UP != 0) {
            state.currentSelection =
                if (state.currentSelection == 0) MAX_SELECTION else state.currentSelection - 1
            hasChanged = true
        } else if (keys.repeatedKeys and DPAD_DOWN != 0) {
            state.currentSelection =
                if (state.currentSelection == MAX_SELECTION) 0 else state.currentSelection + 1
            hasChanged = true
        }

        val sprites = state.spritesProc?.state as? DifficultyMenuSpritesState
        if (hasChanged) {
            hooks.playSoundEffect(SONG_SE_SYS_CURSOR_UD1)
            if (sprites != null) {
                sprites.currentSelection = state.currentSelection
                startDifficultyCursorMove(
                    sprites,
                    cursorTargetX(state.currentSelection),
                    cursorTargetY(state.currentSelection),
                )
            }
            drawDifficultyModeText(state)
            putDifficultyModeText(state)
            return
        }

        // Ignore confirm/cancel while the cursor is still gliding to the newly selected row.
        if (sprites?.flags1 == true) return

        if (keys.newKeys and (A_BUTTON or KeyStatus.START_BUTTON) != 0) {
            state.unk2c = 0
            hooks.playSoundEffect(SONG_SE_SYS_WINDOW_SELECT1)
            when (state.currentSelection) {
                0, 1, MAX_SELECTION -> hooks.setDifficultyChoice(state.currentSelection, 0)
            }
            engine.goto(proc, LABEL_CONFIRM)
        }

        if (keys.newKeys and B_BUTTON != 0) {
            state.unk2c = 0
            hooks.playSoundEffect(SONG_SE_SYS_WINDOW_CANSEL1)
            hooks.setDifficultyChoice(DIFFICULTY_CANCEL, 0)
            engine.goto(proc, LABEL_CANCEL)
        }
    }

    /**
     * Begins a cursor glide on [sprites] from its current `(unk_2c, unk_2e)` position to `(x, y)`.
     *
     * Ported from src/difficultymenu.c: sub_80AC680
     */
    public fun startDifficultyCursorMove(sprites: DifficultyMenuSpritesState, x: Int, y: Int) {
        // Mask to u16 to match unk_30..unk_36 in struct DifficultyMenuSpritesProc.
        sprites.unk30 = sprites.unk2c and U16_MASK
        sprites.unk32 = sprites.unk2e and U16_MASK
        sprites.unk34 = x and U16_MASK
        sprites.unk36 = y and U16_MASK
        sprites.flags0 = true
    }

    /**
     * Draws the description text of the current difficulty selection (`MSG_149..MSG_14B`) into
     * the five text lines (advancing to the next line on `[NL]`).
     *
     * Ported from src/difficultymenu.c: DrawDifficultyModeText
     */
    public fun drawDifficultyModeText(state: DifficultyMenuState) {
        for (i in 0 until DifficultyMenuState.TEXT_LINES) text.clearText(state.texts[i])

        val textId = rom.u16(TEXT_IDS_DIFFICULTY_DESCRIPTION + 2 * state.currentSelection)
        val description = messages.getStringFromIndex(textId)
        var line = 0
        var charIndex = 0
        while (true) {
            val charByte = description[charIndex].toInt() and CHAR_BYTE_MASK
            if (charByte == TEXT_CODE_END) return
            if (charByte == TEXT_CODE_NEWLINE) {
                line++
                charIndex++
                continue
            }
            charIndex = text.drawCharacter(state.texts[line], description, charIndex)
        }
    }

    /**
     * Clears the description box on BG0 and puts the five text strips on it.
     *
     * Partially ported from src/difficultymenu.c: sub_80AC034 (verified: the five `PutText` calls
     * across selections `0, 1, 2` and `BG0_SYNC_BIT`; not verified: the box clear, since BG0 is
     * already `0` outside the columns overwritten by `PutText` across all captures)
     */
    public fun putDifficultyModeText(state: DifficultyMenuState) {
        val bg0 = hardware.mapBuffer(BG0)
        // TileMap_FillRect counts both sizes inclusively: 15 columns by 11 rows.
        for (row in 0..BOX_HEIGHT) {
            for (col in 0..BOX_WIDTH) bg0[(BOX_Y + row) * BgTilemap.ROW + BOX_X + col] = 0
        }
        for (i in 0 until DifficultyMenuState.TEXT_LINES) {
            text.putText(state.texts[i], bg0, (TEXT_Y + i * TEXT_LINE_ROW_STEP) * BgTilemap.ROW + TEXT_X)
        }
        hardware.enableBgSyncByMask(BG0_SYNC_BIT)
    }

    /** Reads the signed cursor X target (`gUnknown_08A209FC[selection].a`) from ROM. */
    private fun cursorTargetX(selection: Int): Int =
        cursorTarget(selection, CURSOR_FIELD_X)

    /** Reads the signed cursor Y target (`gUnknown_08A209FC[selection].b`) from ROM. */
    private fun cursorTargetY(selection: Int): Int =
        cursorTarget(selection, CURSOR_FIELD_Y)

    /**
     * Reads `gUnknown_08A209FC[selection]` field [field] (`0 = a`, `1 = b`): `s8` values stored
     * 4 bytes apart per entry in the ROM image.
     */
    private fun cursorTarget(selection: Int, field: Int): Int =
        rom.u8(CURSOR_TARGETS + selection * CURSOR_TARGET_STRIDE + field).toByte().toInt()

    /** Returns the parent save menu's `SaveDrawProc` state (`((struct SaveMenuProc *)(proc->proc_parent))->savedraw`). */
    private fun saveDrawOf(proc: Proc): SaveDrawProc {
        val menu = proc.parent!!.state as SaveMenuState
        return menu.savedraw!!.state as SaveDrawProc
    }

    /** Turns off BG0..BG3 and OBJ layers (`DisableAllGfx` in `include/hardware.h`) before screen setup. */
    private fun disableAllGfx() = hardware.lcd.setDispEnable(0, 0, 0, 0, 0)

    /** Turns on BG0..BG3 and OBJ layers (`EnableAllGfx` in `include/hardware.h`) before fade-in. */
    // Not verified: the fade-in enables the layers again before any compared step.
    private fun enableAllGfx() = hardware.lcd.setDispEnable(1, 1, 1, 1, 1)

    /** Copies [bankCount] 16-colour palettes from [romAddr] into `gPaletteBuffer` at [bankId] and enables sync. */
    private fun applyPalettes(romAddr: Int, bankId: Int, bankCount: Int) {
        for (i in 0 until bankCount * PALETTE_BANK_COLORS) {
            hardware.palette[bankId * PALETTE_BANK_COLORS + i] = rom.u16(romAddr + 2 * i).toShort()
        }
        hardware.enablePaletteSync()
    }

    /** ROM addresses and layout constants of `src/difficultymenu.c`. */
    public companion object {
        /** `PL_` label 0 of `ProcScr_NewGameDifficultySelect`: the key-handling loop. */
        public const val LABEL_LOOP: Int = 0

        /** Label 1: a difficulty was confirmed (10-frame pause, then fade out). */
        public const val LABEL_CONFIRM: Int = 1

        /** Label 2: cancelled with B (fade out immediately). */
        public const val LABEL_CANCEL: Int = 2

        /** `Img_DifficultyMenuObjs` (`data/data_A21658.s`). */
        public const val IMG_DIFFICULTY_MENU_OBJS: Int = 0x08A28A0C

        /** `Pal_DifficultyMenuObjs` (`data/data_A21658.s`). */
        public const val PAL_DIFFICULTY_MENU_OBJS: Int = 0x08A29418

        /** `gUnknown_08A29558` (`data/data_A21658.s`): compressed BG1 description panel TSA. */
        public const val TSA_DIFFICULTY_PANEL: Int = 0x08A29558

        /** `gUnknown_08A209FC`: three `{s8 a, s8 b}` cursor targets (4 bytes apart). */
        public const val CURSOR_TARGETS: Int = 0x08A209FC

        /** `gTextIds_DifficultyDescription`: three `u16` message IDs (`MSG_149..MSG_14B`, `include/constants/msg.h`). */
        public const val TEXT_IDS_DIFFICULTY_DESCRIPTION: Int = 0x08A20A08

        /** `A_BUTTON` (`include/gba/io_reg.h`). */
        private const val A_BUTTON = 1 shl 0

        /** `B_BUTTON` (`include/gba/io_reg.h`). */
        private const val B_BUTTON = 1 shl 1

        /** `DPAD_UP` (`include/gba/io_reg.h`). */
        private const val DPAD_UP = 1 shl 6

        /** `DPAD_DOWN` (`include/gba/io_reg.h`). */
        private const val DPAD_DOWN = 1 shl 7

        /** `SONG_SE_SYS_CURSOR_UD1` (`include/constants/songs.h`): vertical cursor move SFX. */
        private const val SONG_SE_SYS_CURSOR_UD1 = 0x66

        /** `SONG_SE_SYS_WINDOW_SELECT1` (`include/constants/songs.h`): confirm SFX. */
        private const val SONG_SE_SYS_WINDOW_SELECT1 = 0x6A

        /** `SONG_SE_SYS_WINDOW_CANSEL1` (`include/constants/songs.h`): cancel SFX. */
        private const val SONG_SE_SYS_WINDOW_CANSEL1 = 0x6B

        private const val MAX_SELECTION = 2
        private const val DIFFICULTY_CANCEL = 3
        private const val FADE_SPEED = 8
        private const val CONFIRM_DELAY_FRAMES = 10
        private const val U16_MASK = 0xFFFF
        private const val CHAR_BYTE_MASK = 0xFF
        private const val TEXT_CODE_END = 0x00 // [X]
        private const val TEXT_CODE_NEWLINE = 0x01 // [NL]

        private const val CURSOR_TARGET_STRIDE = 4
        private const val CURSOR_FIELD_X = 0
        private const val CURSOR_FIELD_Y = 1

        /** `OBJ_VRAM0 (0x10000) + OBJCHR_SAVEMENU_SPRITES (0x40) * 0x20` (`0x06010800` in `src/difficultymenu.c`). */
        private const val OBJ_TILES_OFFSET = 0x10800
        private const val GENERIC_PANEL_BYTES = 0x2000
        private const val BG0 = 0
        private const val BG1 = 1
        private const val BG1_PANEL_OFFSET = 0xD1
        private const val BG1_PANEL_TILE_BASE = 0x1000 // BG palette bank 1 (1 shl 12)
        private const val TEXT_TILE_WIDTH = 14
        private const val TEXT_LINE_ROW_STEP = 2
        private const val PALETTE_BANK_COLORS = 16
        private const val BG_PAL_SAVE_MENU_START_BANK = 8
        private const val BG_PAL_SAVE_MENU_BANK_COUNT = 8
        private const val OBJ_PAL_SAVE_SCREEN_START_BANK = 18 // OBJPAL_SAVEMENU_SPRITES + 0x10
        private const val OBJ_PAL_SAVE_SCREEN_BANK_COUNT = 8
        private const val BG_PAL_08A295B4_BANK = 2
        private const val OBJ_PAL_DIFFICULTY_OBJS_START_BANK = 17 // OBJ palette bank 1 (0x10 + 1)
        private const val OBJ_PAL_DIFFICULTY_OBJS_BANK_COUNT = 10

        /** `BG0_SYNC_BIT` (`include/hardware.h`). */
        private const val BG0_SYNC_BIT = 1

        /** `BG1_SYNC_BIT` (`include/hardware.h`). */
        private const val BG1_SYNC_BIT = 2
        private const val BOX_X = 7
        private const val BOX_Y = 7
        private const val BOX_WIDTH = 14
        private const val BOX_HEIGHT = 10
        private const val TEXT_X = 18
        private const val TEXT_Y = 7
    }
}
