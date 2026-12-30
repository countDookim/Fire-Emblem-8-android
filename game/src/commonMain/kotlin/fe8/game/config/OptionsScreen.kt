package fe8.game.config

import fe8.game.RomView
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.PlaySt
import fe8.game.ui.UiFrame
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcBoolFunc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.label
import gbafe.proc.ProcScripts.name
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.sleep
import gbafe.proc.ProcScripts.whileTrue
import gbafe.proc.ProcScripts.yield
import gbafe.render.BgHardware
import gbafe.render.BgTilemap
import gbafe.text.MsgStrings
import gbafe.text.TextSystem

/**
 * Options screen display initialization and row rendering (`IS-7a`, `src/uiconfig.c`):
 * [configInit] (`Config_Init`), [drawGameOptionIcon] (`DrawGameOptionIcon`),
 * [drawGameOptionHelpText] (`DrawGameOptionHelpText`), [drawGameOptionText]
 * (`DrawGameOptionText`), [drawOptionValueTexts] (`DrawOptionValueTexts`), and
 * [putGameOptionRow] (`PutGameOptionRow`).
 *
 * Sibling `IS-7b..d` behaviors (sprites, scrollbar, mural, input/option handlers, and exit)
 * are wired through [hooks].
 */
public class OptionsScreen(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val hardware: BgHardware,
    private val playSt: PlaySt,
    private val chapterMapGfx: ChapterMapGfx,
    private val text: TextSystem,
    private val messages: MsgStrings,
    /** Shared `gConfigUiState` instance. */
    public val uiState: ConfigUiState = ConfigUiState(),
    /** External and `IS-7b..d` callback hooks. */
    public val hooks: Hooks = Hooks(),
) {
    /** Callbacks into external subsystems and `IS-7b..d` routines. */
    public class Hooks {
        /** `GetGameOption(index)` (`IS-7c`): returns current setting value for `optionIdx`. */
        public var getGameOption: (index: Int) -> Int = { _ -> 0 }

        /** `StartMenuScrollBarExt(proc, x, y, vramOff, pal)` (`IS-7b`). */
        public var startMenuScrollBarExt: (
            parent: Proc,
            x: Int,
            y: Int,
            vramOff: Int,
            pal: Int,
        ) -> Proc? = { _, _, _, _, _ -> null }

        /** `StartMuralBackgroundExt(parent, palERows, palFRows, 0)` (`IS-7b`). */
        public var startMuralBackgroundExt: (
            parent: Proc,
            palERows: Int,
            palFRows: Int,
        ) -> Proc? = { _, _, _ -> null }

        /** `gProcScr_DrawConfigUiSprites` (`IS-7b`). */
        public var drawSpritesScript: () -> ProcScript = { EMPTY_CHILD_SCRIPT }

        /** `Config_Loop_KeyHandler(proc)` (`IS-7c`). */
        public var loopKeyHandler: (proc: Proc) -> Unit = {}

        /** `Config_HandleExit(proc)` (`IS-7c`). */
        public var handleExit: (proc: Proc) -> Boolean = { true }

        /** `EndMenuScrollBar()` (`IS-7b`). */
        public var endMenuScrollBar: () -> Unit = {}

        /** `EndMuralBackground()` (`IS-7b`). */
        public var endMuralBackground: () -> Unit = {}

        /** `PlaySoundEffect(songId)` for cursor/cancel/option change SFX. */
        public var playSoundEffect: (songId: Int) -> Unit = {}

        /** `UnpackUiFrameBuffered(-1)` (`IS-7d`): called when window color changes. */
        public var onWindowColorChanged: () -> Unit = {}

        /** `MusicOptionChangeHandler(proc)` (unexercised in `IS-options-cap`). */
        public var onMusicChanged: (proc: Proc) -> Unit = {}

        /** `LockGame()` called on entry to `ProcScr_Config_Field`. */
        public var lockGame: () -> Unit = {}

        /** `UnlockGame()` called on exit from `ProcScr_Config_Field`. */
        public var unlockGame: () -> Unit = {}

        /** `BMapDispSuspend()` called before `Config_Init`. */
        public var bMapDispSuspend: () -> Unit = {}

        /** `BMapDispResume()` called after `Config_HandleExit`. */
        public var bMapDispResume: () -> Unit = {}

        /** `RefreshBMapGraphics()` called after `BMapDispResume`. */
        public var refreshBMapGraphics: () -> Unit = {}

        /** `EndHelpBox()` called before `Config_HandleExit`. */
        public var endHelpBox: () -> Unit = {}

        /** `NewFadeOut(speed, parent)` called on `ProcScr_Config_Field` entry. */
        public var newFadeOut: (speed: Int, parent: Proc) -> Unit = { _, _ -> }

        /** `FadeOutExists()` polled after `NewFadeOut`. */
        public var fadeOutExists: () -> Boolean = { false }

        /** `NewFadeIn(speed, parent)` called after `Config_Init`. */
        public var newFadeIn: (speed: Int, parent: Proc) -> Unit = { _, _ -> }

        /** `FadeInExists()` polled after `NewFadeIn`. */
        public var fadeInExists: () -> Boolean = { false }

        /** `StartFastFadeToBlack()` called on `ProcScr_Config_Field` exit. */
        public var startFastFadeToBlack: () -> Unit = {}

        /** `StartFastFadeFromBlack()` called after `RefreshBMapGraphics`. */
        public var startFastFadeFromBlack: () -> Unit = {}

        /** `WaitForFade(proc)` called after fast fade starts. Null breaks immediately. */
        public var waitForFade: ((proc: Proc) -> Unit)? = null

        /** `KeyStatus` for `Config_Loop_KeyHandler` and `GenericOptionChangeHandler`. */
        public var keys: KeyStatus? = null
    }

    /**
     * Child proc script `gProcScr_RedrawConfigHelpText` (`0x08A2EC88`).
     *
     * Transcribed from src/uiconfig.c: gProcScr_RedrawConfigHelpText (not verified: data tables
     * are not in `decomp_functions.tsv`).
     */
    public val redrawHelpTextScript: ProcScript = ProcScript(
        "gProcScr_RedrawConfigHelpText",
        listOf(
            name("E_CfExplReWrite"),
            sleep(1),
            call(ProcFunc { drawGameOptionHelpText() }),
            end(),
        ),
    )

    /** Pre-allocated buffer for decompressed `Tsa_ConfigUiFrame` (`gGenericBuffer + 0x80`). */
    private val frameTsaBuf = ByteArray(FRAME_TSA_BUF_SIZE)

    private val initFunc = ProcFunc { configInit(it) }
    private val loopFunc = ProcFunc { hooks.loopKeyHandler(it) }
    private val waitFadeFunc = ProcFunc { hooks.waitForFade?.invoke(it) ?: engine.breakProc(it) }
    private val exitFunc = ProcFunc {
        hooks.endHelpBox()
        if (!hooks.handleExit(it)) {
            engine.goto(it, LABEL_LOOP)
        }
    }

    /**
     * Field options screen proc script (`ProcScr_Config_Field` at `0x08A2ECE0`).
     *
     * Transcribed from src/uiconfig.c: ProcScr_Config_Field (not verified: data tables are not
     * in `decomp_functions.tsv`; `Config_Init` and `PutGameOptionRow` are verified in
     * `OptionsDisplayDifferentialTest`).
     */
    public val fieldScript: ProcScript = ProcScript(
        "ProcScr_Config_Field",
        listOf(
            name("E_config"),
            call(ProcFunc {
                hooks.lockGame()
                hooks.newFadeOut(FIELD_FADE_SPEED, it)
            }),
            whileTrue(ProcBoolFunc { hooks.fadeOutExists() }),
            call(ProcFunc { hooks.bMapDispSuspend() }),
            label(LABEL_LOOP),
            yield(),
            call(initFunc),
            call(ProcFunc { hooks.newFadeIn(FIELD_FADE_SPEED, it) }),
            whileTrue(ProcBoolFunc { hooks.fadeInExists() }),
            repeat(loopFunc),
            call(ProcFunc { hooks.startFastFadeToBlack() }),
            repeat(waitFadeFunc),
            call(exitFunc),
            call(ProcFunc {
                hooks.bMapDispResume()
                hooks.refreshBMapGraphics()
                hooks.startFastFadeFromBlack()
            }),
            repeat(waitFadeFunc),
            call(ProcFunc { hooks.unlockGame() }),
            end(),
        ),
        newState = { ConfigProcState() },
    )

    /**
     * Initializes `ProcScr_Config_Field`: configures BG0..3, resets `gConfigUiState`, loads
     * UI frame/system palettes, sets WIN0/blend registers, decompresses sprite/icon graphics and
     * `Tsa_ConfigUiFrame`, draws initial help text and rows `0..5`, and spawns child scrollbar,
     * mural, and sprite procs.
     *
     * Ported from src/uiconfig.c: Config_Init
     */
    public fun configInit(proc: Proc) {
        val st = procState(proc)

        hardware.setupBackgrounds(BG_CONFIG)

        uiState.unk32 = 0
        uiState.maxOption = OPTION_COUNT
        uiState.selectedOptionIdx = 0
        uiState.headOptionIdx = 0
        uiState.bg1YOffset = 0

        st.moving = ConfigProcState.MOVE_NONE
        st.loadSoloAnimScreen = false

        uiState.source = uiState.source and ConfigUiState.SOURCE_FROM_PREP.inv()
        uiState.source = uiState.source and ConfigUiState.SOURCE_FROM_WM.inv()

        text.resetText()

        chapterMapGfx.applySystemObjectsPalettes()
        UiFrame.loadUiFrameGraphics(hardware, rom, playSt.windowColor)

        hardware.lcd.setDispEnable(1, 1, 1, 1, 1)

        hardware.lcd.bgHofs[0] = 0
        hardware.lcd.bgVofs[0] = 0
        hardware.lcd.bgHofs[1] = 0
        hardware.lcd.bgVofs[1] = uiState.bg1YOffset
        hardware.lcd.bgHofs[2] = 0
        hardware.lcd.bgVofs[2] = 0
        hardware.lcd.bgHofs[3] = 0
        hardware.lcd.bgVofs[3] = 0

        hardware.lcd.setWinEnable(1, 0, 0)
        hardware.lcd.setWin0Box(0, WIN0_TOP, DISPLAY_WIDTH, WIN0_BOTTOM)
        hardware.lcd.setWin0Layers(1, 1, 1, 1, 1)
        hardware.lcd.setWOutLayers(1, 0, 1, 1, 1)

        hardware.lcd.setBlendConfig(1, BLEND_EVA, BLEND_EVB, 0)
        hardware.lcd.setBlendTargetA(0, 0, 1, 0, 0)
        hardware.lcd.setBlendTargetB(0, 0, 0, 1, 0)

        hardware.fill(hardware.mapBuffer(0), 0)
        hardware.fill(hardware.mapBuffer(1), 0)
        hardware.fill(hardware.mapBuffer(2), 0)
        hardware.fill(hardware.mapBuffer(3), 0)

        applyPalette(PAL_CONFIG_UI_SPRITES, 4)
        applyPalette(PAL_CONFIG_UI_SPRITES, 18)

        rom.decompressInto(IMG_CONFIG_UI_SPRITES, hardware.vram, VRAM_CONFIG_UI_SPRITES_OFF)
        rom.decompressInto(IMG_CONFIG_UI_ICONS, hardware.vram, VRAM_CONFIG_UI_ICONS_OFF)

        rom.decompressInto(TSA_CONFIG_UI_FRAME, frameTsaBuf, 0)
        BgTilemap.applyTsa(hardware.mapBuffer(2), 0, frameTsaBuf, 0, TILEREF_BG2_FRAME)

        text.resetTextFont()

        text.initText(uiState.optionHelpText, HELP_TEXT_TILE_WIDTH)
        drawGameOptionHelpText()

        hooks.startMenuScrollBarExt(proc, SCROLL_BAR_X, SCROLL_BAR_Y, SCROLL_BAR_VRAM_OFF, 1)

        text.initText(uiState.optionTexts[6], OPTION_TEXT_TILE_WIDTH)
        text.initText(uiState.valueTexts[6], VALUE_TEXT_TILE_WIDTH)

        for (i in 0 until VISIBLE_ROWS) {
            val y = i * 2 + ROW_Y_BASE
            drawGameOptionIcon(i, ROW_Y_BASE)
            text.initText(uiState.optionTexts[i], OPTION_TEXT_TILE_WIDTH)
            text.initText(uiState.valueTexts[i], VALUE_TEXT_TILE_WIDTH)
            drawGameOptionText(i, i, y)
            drawOptionValueTexts(i, i, y)
        }

        hooks.startMuralBackgroundExt(proc, MURAL_PAL_E_ROWS, MURAL_PAL_F_ROWS)
        engine.start(hooks.drawSpritesScript(), proc)

        hardware.enableBgSyncByMask(BG_SYNC_ALL)
    }

    /**
     * Draws the 2x2 tile icon for option [selectedIdx] onto BG1 at row `(selectedIdx * 2 + yBase)
     * & 0x1F`, columns `2..3`.
     *
     * Ported from src/uiconfig.c: DrawGameOptionIcon
     */
    public fun drawGameOptionIcon(selectedIdx: Int, yBase: Int) {
        val y = 0x20 * ((selectedIdx * 2 + yBase) and 0x1F)
        val optionIdx = optionIdAt(selectedIdx)
        val icon = optionIcon(optionIdx)
        val chr = 0x200 + (icon and 0x1F) + ((icon shl 1) and 0xFFC0)
        val tile = chr or (ICON_PAL_BANK shl 12)

        val bg1 = hardware.mapBuffer(1)
        bg1[y + 2] = tile.toShort()
        bg1[y + 3] = (tile + 1).toShort()
        bg1[y + 0x22] = (tile + 0x20).toShort()
        bg1[y + 0x23] = (tile + 0x21).toShort()
    }

    /**
     * Clears and redraws the selected option value's help description on BG0 at `(4, 18)`.
     *
     * Ported from src/uiconfig.c: DrawGameOptionHelpText
     */
    public fun drawGameOptionHelpText() {
        val optionIdx = optionIdAt(uiState.selectedOptionIdx)
        val value = hooks.getGameOption(optionIdx)
        val helpTextId = selectorHelpTextId(optionIdx, value)

        text.clearText(uiState.optionHelpText)
        val str = messages.getStringFromIndex(helpTextId)
        text.putDrawText(
            uiState.optionHelpText,
            hardware.mapBuffer(0),
            HELP_TM_OFFSET,
            TEXT_COLOR_WHITE,
            0,
            str,
        )
    }

    /**
     * Clears and redraws the label text of option [selectedIdx] into `optionTexts[textIdx]` on
     * BG1 at `(4, y)`.
     *
     * Ported from src/uiconfig.c: DrawGameOptionText
     */
    public fun drawGameOptionText(selectedIdx: Int, textIdx: Int, y: Int) {
        val optionIdx = optionIdAt(selectedIdx)
        val handle = uiState.optionTexts[textIdx]
        text.clearText(handle)
        val str = messages.getStringFromIndex(optionMsgId(optionIdx))
        text.putDrawText(
            handle,
            hardware.mapBuffer(1),
            y * 0x20 + 4,
            TEXT_COLOR_WHITE,
            0,
            str,
        )
    }

    /**
     * Clears and redraws the selector value strings (`0..3`, stopping at `MSG_000`) of option
     * [selectedIdx] into `valueTexts[textIdx]` on BG1 at `(x, y)`, coloring the active value blue
     * and inactive values gray.
     *
     * Ported from src/uiconfig.c: DrawOptionValueTexts
     */
    public fun drawOptionValueTexts(selectedIdx: Int, textIdx: Int, y: Int) {
        val optionIdx = optionIdAt(selectedIdx)
        val x = selectorXPos(optionIdx, 0) / 8
        val handle = uiState.valueTexts[textIdx]
        val activeValue = hooks.getGameOption(optionIdx)

        text.clearText(handle)
        for (i in 0 until MAX_SELECTORS) {
            val msgId = selectorOptionTextId(optionIdx, i)
            if (msgId == 0) break
            val color = if (i == activeValue) TEXT_COLOR_BLUE else TEXT_COLOR_GRAY
            text.textInsertDrawString(
                handle,
                selectorXPos(optionIdx, i) - VALUE_X_BASE,
                color,
                messages.getStringFromIndex(msgId),
            )
        }
        text.putText(handle, hardware.mapBuffer(1), y * 0x20 + x)
    }

    /**
     * Clears the destination BG1 row and corresponding BG0 strip, then redraws option
     * [selectedIdx]'s icon, label, and values into ring slot `selectedIdx % 7`, scheduling BG0/BG1
     * sync.
     *
     * Ported from src/uiconfig.c: PutGameOptionRow
     */
    public fun putGameOptionRow(selectedIdx: Int, bg0RowOffset: Int) {
        val y = (selectedIdx * 2 + ROW_Y_BASE) and 0x1F
        val yTmp = 0x20 * y
        val bg1 = hardware.mapBuffer(1)
        val bg0 = hardware.mapBuffer(0)

        for (i in 0..26) {
            bg1[yTmp + 0x02 + i] = 0
            bg1[yTmp + 0x22 + i] = 0
        }

        val textIdx = selectedIdx % ConfigUiState.TEXT_RING_SIZE
        drawGameOptionIcon(selectedIdx, ROW_Y_BASE)
        drawGameOptionText(selectedIdx, textIdx, y)
        drawOptionValueTexts(selectedIdx, textIdx, y)

        for (i in 0..26) {
            bg0[bg0RowOffset + 0x62 + i] = 0
        }

        hardware.enableBgSyncByMask(BG_SYNC_0_1)
    }

    /**
     * Returns the currently selected UI row index (`gConfigUiState->selectedOptionIdx`).
     *
     * Ported from src/uiconfig.c: GetSelectedGameOption
     */
    public fun getSelectedGameOption(): Int = uiState.selectedOptionIdx

    /**
     * Returns the current value of the currently selected option.
     *
     * Ported from src/uiconfig.c: GetSelectedOptionValue
     */
    public fun getSelectedOptionValue(): Int =
        getGameOption(optionIdAt(uiState.selectedOptionIdx))

    /**
     * Reads option [index] from [playSt].
     *
     * Ported from src/uiconfig.c: GetGameOption
     */
    public fun getGameOption(index: Int): Int = when (index) {
        GAME_OPTION_ANIMATION -> when (playSt.animationType) {
            PLAY_ANIMCONF_ON -> 0
            PLAY_ANIMCONF_ON_UNIQUE_BG -> 1
            PLAY_ANIMCONF_OFF -> 2
            PLAY_ANIMCONF_SOLO_ANIM -> 3
            else -> playSt.disableTerrainDisplay
        }
        GAME_OPTION_TERRAIN -> playSt.disableTerrainDisplay
        GAME_OPTION_UNIT -> playSt.unitDisplayType
        GAME_OPTION_AUTOCURSOR -> playSt.autoCursor
        GAME_OPTION_TEXT_SPEED -> playSt.textSpeed
        GAME_OPTION_GAME_SPEED -> playSt.gameSpeed
        GAME_OPTION_MUSIC -> playSt.disableBgm
        GAME_OPTION_SOUND_EFFECTS -> playSt.disableSoundEffects
        GAME_OPTION_WINDOW_COLOR -> playSt.windowColor
        GAME_OPTION_COMBAT -> playSt.battleForecastType
        GAME_OPTION_SUBTITLE_HELP -> playSt.noSubtitleHelp
        GAME_OPTION_AUTOEND_TURNS -> playSt.disableAutoEndTurns
        GAME_OPTION_UNIT_COLOR -> playSt.unitColor
        GAME_OPTION_OBJECTIVE -> playSt.disableGoalDisplay
        GAME_OPTION_CONTROLLER -> playSt.controller
        GAME_OPTION_RANK_DISPLAY -> playSt.rankDisplay
        else -> 0
    }

    /**
     * Writes [newValue] to option [index] on [playSt].
     *
     * Ported from src/uiconfig.c: SetGameOption
     */
    public fun setGameOption(index: Int, newValue: Int) {
        when (index) {
            GAME_OPTION_ANIMATION -> when (newValue) {
                0 -> playSt.animationType = PLAY_ANIMCONF_ON
                1 -> playSt.animationType = PLAY_ANIMCONF_ON_UNIQUE_BG
                2 -> playSt.animationType = PLAY_ANIMCONF_OFF
                3 -> playSt.animationType = PLAY_ANIMCONF_SOLO_ANIM
                else -> playSt.disableTerrainDisplay = newValue
            }
            GAME_OPTION_TERRAIN -> playSt.disableTerrainDisplay = newValue
            GAME_OPTION_UNIT -> playSt.unitDisplayType = newValue
            GAME_OPTION_AUTOCURSOR -> playSt.autoCursor = newValue
            GAME_OPTION_TEXT_SPEED -> playSt.textSpeed = newValue
            GAME_OPTION_GAME_SPEED -> playSt.gameSpeed = newValue
            GAME_OPTION_MUSIC -> playSt.disableBgm = newValue
            GAME_OPTION_SOUND_EFFECTS -> playSt.disableSoundEffects = newValue
            GAME_OPTION_WINDOW_COLOR -> playSt.windowColor = newValue
            GAME_OPTION_COMBAT -> playSt.battleForecastType = newValue
            GAME_OPTION_SUBTITLE_HELP -> playSt.noSubtitleHelp = newValue
            GAME_OPTION_AUTOEND_TURNS -> playSt.disableAutoEndTurns = newValue
            GAME_OPTION_UNIT_COLOR -> playSt.unitColor = newValue
            GAME_OPTION_OBJECTIVE -> playSt.disableGoalDisplay = newValue
            GAME_OPTION_CONTROLLER -> playSt.controller = newValue
            GAME_OPTION_RANK_DISPLAY -> playSt.rankDisplay = newValue
        }
    }

    /**
     * Handles `DPAD_LEFT`/`DPAD_RIGHT` option value changes, redraws the active value text and
     * help description, schedules BG0/BG1 sync, and plays `SONG_SE_SYS_CURSOR_LR1`.
     *
     * Ported from src/uiconfig.c: GenericOptionChangeHandler
     */
    public fun genericOptionChangeHandler(proc: Proc): Boolean {
        val keyStatus = hooks.keys ?: return false
        val rep = keyStatus.repeatedKeys
        if ((rep and (DPAD_LEFT or DPAD_RIGHT)) == 0) return false

        val selectedIdx = uiState.selectedOptionIdx
        val optionIdx = optionIdAt(selectedIdx)
        var selectedValue = getSelectedOptionValue()
        var valueChanged = false

        if ((rep and DPAD_LEFT) != 0) {
            if (selectedValue != 0) {
                selectedValue--
                setGameOption(optionIdx, selectedValue)
                valueChanged = true
            }
        } else {
            if (selectedValue < 3 && selectorOptionTextId(optionIdx, selectedValue + 1) != 0) {
                selectedValue++
                setGameOption(optionIdx, selectedValue)
                valueChanged = true
            }
        }

        if (valueChanged) {
            engine.start(redrawHelpTextScript, proc)
            drawOptionValueTexts(selectedIdx, selectedIdx % ConfigUiState.TEXT_RING_SIZE, selectedIdx * 2 + ROW_Y_BASE)
            hardware.enableBgSyncByMask(BG_SYNC_0_1)
            hooks.playSoundEffect(SONG_SE_SYS_CURSOR_LR1)
        }
        return valueChanged
    }

    /**
     * Per-frame key handler for `ProcScr_Config_Field`: handles `B` exit, `UP`/`DOWN` navigation
     * with 3-frame vertical BG1 scroll animations (`CONFIG_MOVE_UP`/`CONFIG_MOVE_DOWN`), and
     * `LEFT`/`RIGHT` option value dispatch.
     *
     * Partially ported from src/uiconfig.c: Config_Loop_KeyHandler
     *
     * Verified: `B` exit, `UP`/`DOWN` cursor & 3-frame `CONFIG_MOVE_DOWN` scroll (`bg1YOffset`
     * `0 -> 112`), and `LEFT`/`RIGHT` option value dispatch.
     * Unexercised: `A` launching solo anim screen (`loadSoloAnimScreen`) and `FROMPREP` guard.
     */
    public fun configLoopKeyHandler(proc: Proc) {
        val st = procState(proc)
        val keyStatus = hooks.keys ?: return
        var valueChanged = false

        when (st.moving) {
            ConfigProcState.MOVE_NONE -> {
                val newKeys = keyStatus.newKeys
                val rep = keyStatus.repeatedKeys
                if ((newKeys and B_BUTTON) != 0) {
                    hooks.playSoundEffect(SONG_SE_SYS_WINDOW_CANSEL1)
                    engine.breakProc(proc)
                } else if ((rep and (DPAD_UP or DPAD_DOWN)) != 0) {
                    if ((rep and DPAD_UP) != 0) {
                        if (uiState.selectedOptionIdx != 0) {
                            uiState.selectedOptionIdx--
                            if (uiState.selectedOptionIdx - uiState.headOptionIdx < 1 &&
                                uiState.headOptionIdx != 0
                            ) {
                                uiState.headOptionIdx--
                                putGameOptionRow(uiState.selectedOptionIdx - 1, 0)
                                uiState.bg1YOffset = (uiState.bg1YOffset - 4) and 0xFFFF
                                st.moving = ConfigProcState.MOVE_UP
                            }
                            valueChanged = true
                        }
                    } else {
                        if (uiState.selectedOptionIdx < uiState.maxOption - 1) {
                            uiState.selectedOptionIdx++
                            if (uiState.selectedOptionIdx - uiState.headOptionIdx > 4 &&
                                uiState.selectedOptionIdx < uiState.maxOption - 1
                            ) {
                                uiState.headOptionIdx++
                                putGameOptionRow(uiState.selectedOptionIdx + 1, BG0_SCROLL_CLEAR_OFF)
                                uiState.bg1YOffset = (uiState.bg1YOffset + 4) and 0xFFFF
                                st.moving = ConfigProcState.MOVE_DOWN
                            }
                            valueChanged = true
                        }
                    }

                    if (valueChanged) {
                        engine.start(redrawHelpTextScript, proc)
                        hardware.enableBgSyncByMask(BG_SYNC_0_1)
                        hooks.playSoundEffect(SONG_SE_SYS_CURSOR_UD1)
                    } else if ((newKeys and (DPAD_LEFT or DPAD_RIGHT)) != 0) {
                        dispatchOptionChange(proc)
                    }
                } else if ((newKeys and (DPAD_LEFT or DPAD_RIGHT)) != 0) {
                    dispatchOptionChange(proc)
                }
            }
            ConfigProcState.MOVE_UP,
            ConfigProcState.MOVE_UP + 1,
            ConfigProcState.MOVE_UP + 2,
            -> {
                uiState.bg1YOffset = (uiState.bg1YOffset - 4) and 0xFFFF
                st.moving = if (st.moving == ConfigProcState.MOVE_UP + 2) {
                    ConfigProcState.MOVE_NONE
                } else {
                    st.moving + 1
                }
            }
            ConfigProcState.MOVE_DOWN,
            ConfigProcState.MOVE_DOWN + 1,
            ConfigProcState.MOVE_DOWN + 2,
            -> {
                uiState.bg1YOffset = (uiState.bg1YOffset + 4) and 0xFFFF
                st.moving = if (st.moving == ConfigProcState.MOVE_DOWN + 2) {
                    ConfigProcState.MOVE_NONE
                } else {
                    st.moving + 1
                }
            }
        }

        hardware.lcd.bgHofs[1] = 0
        hardware.lcd.bgVofs[1] = uiState.bg1YOffset
    }

    /**
     * Ends child scrollbar, mural, sprite, and help-redraw procs on options screen exit.
     *
     * Partially ported from src/uiconfig.c: Config_HandleExit
     *
     * Verified: normal `B` exit returning `true`.
     * Unexercised: `loadSoloAnimScreen == true` launching `StartUnitListScreenForSoloAnim`.
     */
    public fun configHandleExit(proc: Proc): Boolean {
        hooks.endMenuScrollBar()
        hooks.endMuralBackground()
        engine.endEach(hooks.drawSpritesScript())
        engine.endEach(redrawHelpTextScript)
        // Clear Options-specific display state so map resume never flashes stray layers/windows.
        hardware.lcd.setWinEnable(0, 0, 0)
        hardware.lcd.setBlendConfig(0, 0x10, 0, 0)
        hardware.lcd.bgHofs[0] = 0
        hardware.lcd.bgVofs[0] = 0
        hardware.lcd.bgHofs[1] = 0
        hardware.lcd.bgVofs[1] = 0
        hardware.lcd.bgHofs[2] = 0
        hardware.lcd.bgVofs[2] = 0
        hardware.lcd.bgHofs[3] = 0
        hardware.lcd.bgVofs[3] = 0
        hardware.fill(hardware.mapBuffer(0), 0)
        hardware.fill(hardware.mapBuffer(1), 0)
        hardware.fill(hardware.mapBuffer(2), 0)
        hardware.fill(hardware.mapBuffer(3), 0)
        hardware.enableBgSyncByMask(0xF)
        return true
    }

    /**
     * Handles `GAME_OPTION_WINDOW_COLOR` changes via [genericOptionChangeHandler], refreshing the
     * active window frame graphics/palette (`UnpackUiFrameBuffered(-1)`) when changed.
     *
     * Ported from src/uiconfig.c: WindowColorOptionChangeHandler
     */
    public fun windowColorOptionChangeHandler(proc: Proc): Boolean {
        if (genericOptionChangeHandler(proc)) {
            hooks.onWindowColorChanged()
        }
        return false
    }

    /** Wires [getGameOption], [configLoopKeyHandler], and [configHandleExit] onto [hooks]. */
    public fun wireSelfCallbacks() {
        hooks.getGameOption = ::getGameOption
        hooks.loopKeyHandler = ::configLoopKeyHandler
        hooks.handleExit = ::configHandleExit
        hooks.onWindowColorChanged = {
            UiFrame.unpackUiFrameBuffered(hardware, rom, playSt.windowColor, -1)
        }
    }

    private fun dispatchOptionChange(proc: Proc) {
        val optionIdx = optionIdAt(uiState.selectedOptionIdx)
        when (optionIdx) {
            GAME_OPTION_WINDOW_COLOR -> windowColorOptionChangeHandler(proc)
            GAME_OPTION_MUSIC -> {
                if (genericOptionChangeHandler(proc)) {
                    hooks.onMusicChanged(proc)
                }
            }
            else -> genericOptionChangeHandler(proc)
        }
    }

    /** Reads `gGameOptionsUiOrder[selectedIdx]`. */
    public fun optionIdAt(selectedIdx: Int): Int = rom.u8(GAME_OPTIONS_UI_ORDER + selectedIdx)

    /** Reads `gGameOptions[optionIdx].msgId`. */
    public fun optionMsgId(optionIdx: Int): Int = rom.u16(GAME_OPTIONS + optionIdx * OPTION_SIZE)

    /** Reads `gGameOptions[optionIdx].icon`. */
    public fun optionIcon(optionIdx: Int): Int =
        rom.u8(GAME_OPTIONS + optionIdx * OPTION_SIZE + 0x24)

    /** Reads `gGameOptions[optionIdx].selectors[selIdx].helpTextId`. */
    public fun selectorHelpTextId(optionIdx: Int, selIdx: Int): Int =
        rom.u16(GAME_OPTIONS + optionIdx * OPTION_SIZE + 0x04 + selIdx * SELECTOR_SIZE)

    /** Reads `gGameOptions[optionIdx].selectors[selIdx].optionTextId`. */
    public fun selectorOptionTextId(optionIdx: Int, selIdx: Int): Int =
        rom.u16(GAME_OPTIONS + optionIdx * OPTION_SIZE + 0x06 + selIdx * SELECTOR_SIZE)

    /** Reads `gGameOptions[optionIdx].selectors[selIdx].xPos`. */
    public fun selectorXPos(optionIdx: Int, selIdx: Int): Int =
        rom.u8(GAME_OPTIONS + optionIdx * OPTION_SIZE + 0x08 + selIdx * SELECTOR_SIZE)

    /** Reads `gGameOptions[optionIdx].func` ROM pointer. */
    public fun optionFuncPtr(optionIdx: Int): Int =
        rom.u32(GAME_OPTIONS + optionIdx * OPTION_SIZE + 0x28)

    private fun procState(proc: Proc): ConfigProcState =
        (proc.state as? ConfigProcState) ?: ConfigProcState()

    private fun applyPalette(romAddr: Int, bank: Int) {
        val base = bank * 16
        for (i in 0 until 16) {
            hardware.palette[base + i] = rom.u16(romAddr + i * 2).toShort()
        }
        hardware.enablePaletteSync()
    }

    /** ROM addresses, layout metrics, and palette constants for `src/uiconfig.c`. */
    public companion object {
        /** ROM address of `gGameOptionsUiOrder` (13 bytes). */
        public const val GAME_OPTIONS_UI_ORDER: Int = 0x08A2E978

        /** ROM address of `gGameOptions` (`struct GameOption[17]`, stride `0x2C`). */
        public const val GAME_OPTIONS: Int = 0x08A2E99C

        /** ROM address of `Pal_ConfigUiSprites`. */
        public const val PAL_CONFIG_UI_SPRITES: Int = 0x08A07A98

        /** ROM address of `Img_ConfigUiSprites`. */
        public const val IMG_CONFIG_UI_SPRITES: Int = 0x08A0733C

        /** ROM address of `Img_ConfigUiIcons`. */
        public const val IMG_CONFIG_UI_ICONS: Int = 0x08A0754C

        /** ROM address of `Tsa_ConfigUiFrame`. */
        public const val TSA_CONFIG_UI_FRAME: Int = 0x08A079B4

        /** Number of visible rows in the options viewport. */
        public const val VISIBLE_ROWS: Int = 6

        /** Total number of options in `gGameOptionsUiOrder`. */
        public const val OPTION_COUNT: Int = 13

        /** `GAME_OPTION_ANIMATION` (0). */
        public const val GAME_OPTION_ANIMATION: Int = 0

        /** `GAME_OPTION_TERRAIN` (1). */
        public const val GAME_OPTION_TERRAIN: Int = 1

        /** `GAME_OPTION_UNIT` (2). */
        public const val GAME_OPTION_UNIT: Int = 2

        /** `GAME_OPTION_AUTOCURSOR` (3). */
        public const val GAME_OPTION_AUTOCURSOR: Int = 3

        /** `GAME_OPTION_TEXT_SPEED` (4). */
        public const val GAME_OPTION_TEXT_SPEED: Int = 4

        /** `GAME_OPTION_GAME_SPEED` (5). */
        public const val GAME_OPTION_GAME_SPEED: Int = 5

        /** `GAME_OPTION_MUSIC` (6). */
        public const val GAME_OPTION_MUSIC: Int = 6

        /** `GAME_OPTION_SOUND_EFFECTS` (7). */
        public const val GAME_OPTION_SOUND_EFFECTS: Int = 7

        /** `GAME_OPTION_WINDOW_COLOR` (8). */
        public const val GAME_OPTION_WINDOW_COLOR: Int = 8

        /** `GAME_OPTION_COMBAT` (10). */
        public const val GAME_OPTION_COMBAT: Int = 10

        /** `GAME_OPTION_SUBTITLE_HELP` (11). */
        public const val GAME_OPTION_SUBTITLE_HELP: Int = 11

        /** `GAME_OPTION_AUTOEND_TURNS` (12). */
        public const val GAME_OPTION_AUTOEND_TURNS: Int = 12

        /** `GAME_OPTION_UNIT_COLOR` (13). */
        public const val GAME_OPTION_UNIT_COLOR: Int = 13

        /** `GAME_OPTION_OBJECTIVE` (14). */
        public const val GAME_OPTION_OBJECTIVE: Int = 14

        /** `GAME_OPTION_CONTROLLER` (15). */
        public const val GAME_OPTION_CONTROLLER: Int = 15

        /** `GAME_OPTION_RANK_DISPLAY` (16). */
        public const val GAME_OPTION_RANK_DISPLAY: Int = 16

        private const val PLAY_ANIMCONF_ON = 0
        private const val PLAY_ANIMCONF_OFF = 1
        private const val PLAY_ANIMCONF_SOLO_ANIM = 2
        private const val PLAY_ANIMCONF_ON_UNIQUE_BG = 3

        private const val B_BUTTON = 0x0002
        private const val DPAD_RIGHT = 0x0010
        private const val DPAD_LEFT = 0x0020
        private const val DPAD_UP = 0x0040
        private const val DPAD_DOWN = 0x0080
        private const val BG0_SCROLL_CLEAR_OFF = 320

        private const val SONG_SE_SYS_CURSOR_LR1 = 0x66
        private const val SONG_SE_SYS_CURSOR_UD1 = 0x67
        private const val SONG_SE_SYS_WINDOW_CANSEL1 = 0x6B

        private const val OPTION_SIZE = 0x2C
        private const val SELECTOR_SIZE = 0x08
        private const val MAX_SELECTORS = 4

        private const val DISPLAY_WIDTH = 240
        private const val WIN0_TOP = 40
        private const val WIN0_BOTTOM = 136
        private const val BLEND_EVA = 14
        private const val BLEND_EVB = 4

        private const val VRAM_CONFIG_UI_SPRITES_OFF = 0x10000 + 0xC0 * 32
        private const val VRAM_CONFIG_UI_ICONS_OFF = 0x200 * 32
        private const val FRAME_TSA_BUF_SIZE = 0x600
        private const val TILEREF_BG2_FRAME = 1 shl 12

        private const val SCROLL_BAR_X = 224
        private const val SCROLL_BAR_Y = 47
        private const val SCROLL_BAR_VRAM_OFF = 0x390 * 32

        private const val MURAL_PAL_E_ROWS = 18
        private const val MURAL_PAL_F_ROWS = 2
        private const val FIELD_FADE_SPEED = 16

        private const val ROW_Y_BASE = 5
        private const val ICON_PAL_BANK = 4
        private const val HELP_TM_OFFSET = 18 * 0x20 + 4
        private const val HELP_TEXT_TILE_WIDTH = 22
        private const val OPTION_TEXT_TILE_WIDTH = 9
        private const val VALUE_TEXT_TILE_WIDTH = 14
        private const val VALUE_X_BASE = 112

        private const val TEXT_COLOR_WHITE = 0
        private const val TEXT_COLOR_GRAY = 1
        private const val TEXT_COLOR_BLUE = 2

        private const val BG_SYNC_0_1 = 0x03
        private const val BG_SYNC_ALL = 0x0F
        private const val LABEL_LOOP = 0

        private val BG_CONFIG = intArrayOf(
            0x0000, 0x6000, 0,
            0x0000, 0x6800, 0,
            0x0000, 0x7000, 0,
            0x8000, 0x7800, 0,
        )

        private val EMPTY_CHILD_SCRIPT = ProcScript("EmptyChild", listOf(end()))
    }
}
