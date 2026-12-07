package fe8.game.ui

import fe8.game.RomView
import gbafe.core.math.Interpolate
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.goto
import gbafe.proc.ProcScripts.label
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.sleep
import gbafe.render.SpriteLayers
import gbafe.text.Font
import gbafe.text.MsgStrings
import gbafe.text.Text
import gbafe.text.TextSystem

/**
 * Per-proc state of `gUnknown_08A01800` (`struct HelpBox8A01800Proc` in `include/helpbox.h`):
 * holds the box text grid dimensions and message ID during the 6-frame open delay before
 * starting `ProcScr_BoxDialogueDrawTextExt`.
 */
public class BoxDialogueTextDelayState {
    /** `unk_2c` in the decomp: text width in 8-pixel tile columns (`width / 8`). */
    public var textColumns: Int = 0

    /** `unk_30` in the decomp: text line count clamped to `0..5` (`height / 16`). */
    public var textRows: Int = 0

    /** `unk_5c` in the decomp: message ID displayed inside the box. */
    public var msgId: Int = 0
}

/**
 * Per-proc state of `ProcScr_BoxDialogueDrawTextExt` (`struct ProcBoxDialogueDrawTextExt` in
 * `include/helpbox.h`); offsets verified from `ram_trace_newgame_easy` (`str` +0x2C, `unk_30`
 * +0x30, `texts` +0x34, `current_line` +0x48, `unk_4a`/`4c`/`4e` +0x4A..0x4E, `unk_50`/`51`
 * +0x50..0x51, `x_offset` +0x52, `unk_54`..`57` +0x54..0x57, `timer` +0x58, `unk_59` +0x59).
 */
public class BoxDialogueTextState {
    /** `str` in the decomp: message byte buffer (indexed by [strPos]). */
    public var str: ByteArray = ByteArray(0)

    /** Byte offset of the current `str` read cursor inside [str]. */
    public var strPos: Int = 0

    /** `unk_30` in the decomp: sprite [Font] used to render the dialogue lines. */
    public var font: Font? = null

    /** `texts` in the decomp: sprite [Text] strips for up to 5 visible lines. */
    public var texts: List<Text> = emptyList()

    /** `current_line` in the decomp: zero-based active strip index (`0..textRows - 1`). */
    public var currentLine: Int = 0

    /** `unk_4a` in the decomp: frames remaining until the next character or pause ends. */
    public var charDelayFrames: Int = 0

    /**
     * `unk_4c` in the decomp: frames between printed characters (`GetTextDisplaySpeed()`, or `0`
     * for instant print).
     */
    public var framesPerChar: Int = 0

    /**
     * `unk_4e` in the decomp: maximum characters drawn per step (`1` when timed, `0x80` when
     * instant).
     */
    public var charsPerStep: Int = 0

    /**
     * `unk_50` in the decomp: outer top-left X coordinate (`xBox - 8`, truncated to `u8`), stored
     * by `sub_808B09C` and not read elsewhere.
     */
    public var boxOriginX: Int = 0

    /**
     * `unk_51` in the decomp: outer top-left Y coordinate (`yBox - 8`, truncated to `u8`), stored
     * by `sub_808B09C` and not read elsewhere.
     */
    public var boxOriginY: Int = 0

    /**
     * `x_offset` in the decomp: pixel width of the current line up to its first `[A]` or `[X]`
     * plus 2, used to place the blocking wait-for-input prompt sprite.
     */
    public var xOffset: Int = 0

    /**
     * `unk_54` in the decomp: text width in 8-pixel tile columns (and temporarily stores the
     * previous box width in pixels during a 2-frame page resize).
     */
    public var textColumns: Int = 0

    /**
     * `unk_55` in the decomp: visible text line count (and temporarily stores the previous box
     * height in pixels during a 2-frame page resize).
     */
    public var textRows: Int = 0

    /**
     * `unk_56` in the decomp: target inner box width in pixels for the next page during a
     * 2-frame page resize.
     */
    public var nextPageWidth: Int = 0

    /**
     * `unk_57` in the decomp: target inner box height in pixels for the next page during a
     * 2-frame page resize.
     */
    public var nextPageHeight: Int = 0

    /** `timer` (+0x58) in the decomp: frame counter for 16-frame scroll and 2-frame resize. */
    public var timer: Int = 0

    /** `unk_59` in the decomp: `1` while `[ToggleRed]` (`0x80 0x21`) is toggled on, else `0`. */
    public var isRedTextActive: Int = 0
}

/**
 * Per-proc state of `gProcScr_BoxDialogue` (`struct ProcBoxDialogue` in `include/helpbox.h`:
 * `x` +0x2C, `y` +0x30, `msg` +0x34, `unk_38` +0x38, `unk_3c` +0x3C, `pad_idx` +0x40, verified by
 * `ram_trace_newgame_easy` f18230).
 */
public class BoxDialogueState {
    /** `x` in the decomp: initial box screen X position in pixels. */
    public var x: Int = 0

    /** `y` in the decomp: initial box screen Y position in pixels. */
    public var y: Int = 0

    /** `msg` in the decomp: message ID shown in the box. */
    public var msg: Int = 0

    /**
     * `unk_38` in the decomp: set to `1` by [BoxDialogue.startBoxDialogue] (`sub_808AA04`); when
     * non-zero, `sub_808B904` prints at the player's text speed rather than instantly (`0x80`
     * chars/step).
     */
    public var useTextSpeed: Int = 0

    /** `pad_idx` in the decomp: OBJ palette bank index (`0xFF` for the default bank 5). */
    public var palIdx: Int = 0

    /**
     * `unk_3c` in the decomp: OBJ VRAM destination address for box graphics (`0` for the default
     * `0x06013000`).
     */
    public var vramDst: Int = 0
}

/**
 * The floating dialogue/tutorial box system (`src/helpbox.c`, `PC-11b2`): [startBoxDialogue]
 * (`sub_808AA04`) starts `gProcScr_BoxDialogue` and [getBoxDialogueSize] measures the inner box
 * dimensions from the message control codes and talk font glyphs.
 *
 * Graphics, palette, sound, wait-for-input, Yes/No choice, special-prefix expansion, and
 * portrait talk-bit hooks are wired by `Fe8Boot`. The box frame ([drawBoxDialogueFrame]), sizing
 * ([drawBoxDialogueText]), [mergeScript], teardown ([closeBoxDialogue]), and text interpreter
 * (`ProcScr_BoxDialogueDrawTextExt`) are ported.
 *
 * @param engine proc scheduler running the box procs
 * @param textSystem text system whose active font measures and renders glyphs
 * @param messages message table read for the box text
 * @param newKeys `gKeyStatusPtr->newKeys`
 * @param view ROM view holding the `gObject_*` sprite shapes of the box frame
 * @param layers sprite layer lists receiving the box frame (OAM layer 2)
 */
public class BoxDialogue(
    private val engine: ProcEngine,
    private val textSystem: TextSystem,
    private val messages: MsgStrings,
    private val newKeys: () -> Int = { 0 },
    private val view: RomView? = null,
    private val layers: SpriteLayers = SpriteLayers(),
) {
    /** External engine/hardware callees of the box procs (no-ops until wired by the host). */
    public class Hooks {
        /** `Decompress(src, dst)` of box tiles: ROM address, OBJ VRAM address. */
        public var decompress: (Int, Int) -> Unit = { _, _ -> }

        /**
         * `ApplyPalette(src, palId)`: ROM address of 16 colors, palette bank (`0x10..0x1F` OBJ).
         */
        public var applyPalette: (Int, Int) -> Unit = { _, _ -> }

        /** `ClearAllTalkFlags()`. */
        public var clearAllTalkFlags: () -> Unit = {}

        /** `PlaySoundEffect(SONG_2E6)`: yellow tutorial box opening sound. */
        public var playOpenSound: () -> Unit = {}

        /** `StringInsertSpecialPrefixByCtrl()`: expands special control-code prefixes. */
        public var stringInsertSpecialPrefix: (message: ByteArray) -> ByteArray = { it.copyOf() }

        /** `PlaySoundEffect(songId)`: `SONG_2E5` (yellow) or `SONG_6E` (help) per character. */
        public var playSound: (songId: Int) -> Unit = {}

        /** `GetTextDisplaySpeed()`: frames per printed character for the current option. */
        public var textDisplaySpeed: () -> Int = { 0 }

        /** `GetGameClock()`: frame counter, used to play blip SFX every other frame at speed 1. */
        public var gameClock: () -> Int = { 0 }

        /**
         * `StartTalkWaitForInput(proc, x, y)`: starts the blocking press-a-key arrow child of
         * [proc] at pixel `(x, y)`; see `Talk.startTalkWaitForInput`.
         */
        public var startTalkWaitForInput: (proc: Proc, x: Int, y: Int) -> Unit = { _, _, _ -> }

        /** `SetFaceDisplayBitsById(0, ...)` toggling `FACE_DISP_TALK_1` (`0x10`) for [set]. */
        public var setFaceTalkBit: (set: Boolean) -> Unit = {}

        /** `PlaySoundEffect(SONG_2E7)`: yellow tutorial box closing sound. */
        public var playCloseSound: () -> Unit = {}

        /**
         * `StartYesNoChoice(gUnknown_08A016D8, text, x, y, color, defaultChoice, parent)`:
         * renders the Yes/No option strings onto [text] and starts the blocking
         * `gProcScr_YesNoChoice` child of [parent].
         */
        public var startYesNoChoice: (
            text: Text,
            x: Int,
            y: Int,
            color: Int,
            defaultChoice: Int,
            parent: Proc,
        ) -> Unit = { _, _, _, _, _, _ -> }

        /** Observer of every [drawBoxDialogueFrame] call: x, y, width, height (tests). */
        public var frameDrawn: ((Int, Int, Int, Int) -> Unit)? = null
    }

    /** Callbacks wired by `Fe8Boot` or differential tests. */
    public val hooks: Hooks = Hooks()

    /**
     * `gBoxDialogueConf.unk_42` in the decomp: 16-bit config flags (see `CONFIG_*` constants;
     * when `CONFIG_CG_TEXT` is set, the high byte holds the strip count).
     */
    private var config: Int = 0

    /** `gBoxDialogueConf.font`: sprite text font shared by all lines of the box. */
    public val font: Font = Font()

    /** `gBoxDialogueConf.texts`: up to 5 sprite text strips (3 for help box, 5 for yellow box). */
    public val texts: List<Text> = List(TEXT_COUNT) { Text() }

    /**
     * `gBoxDialogueConf.unk_40` in the decomp: base OAM2 attribute (OBJ VRAM tile number in bits
     * 0..9 and OBJ palette bank in bits 12..15).
     */
    public var oam2Base: Int = 0
        private set

    /**
     * Updates the dialogue box config flags (`gBoxDialogueConf.unk_42`, masked to 16 bits).
     *
     * Ported from src/helpbox.c: SetDialogueBoxConfig
     */
    public fun setDialogueBoxConfig(value: Int) {
        config = value and 0xFFFF
    }

    /**
     * Returns the current dialogue box config flags (`gBoxDialogueConf.unk_42`).
     *
     * Ported from src/helpbox.c: GetDialogueBoxConfig
     */
    public fun getDialogueBoxConfig(): Int = config

    /** `ProcScr_TalkBoxIdle`: companion blocking proc ended when the closing animation finishes. */
    public val talkBoxIdleScript: ProcScript = ProcScript(
        "ProcScr_TalkBoxIdle",
        listOf(block(), end()),
    )

    /**
     * `gProcScr_BoxDialogue`: initializes box graphics, polls B/START to close, and plays the
     * close sound on teardown.
     *
     * Ported from src/helpbox.c: gProcScr_BoxDialogue (the script position of every frame from
     * f18230 to the end at f18384 is verified, `BoxDialogueMergeDifferentialTest`; the jump to
     * label 2 on B or START is not run there)
     */
    public val script: ProcScript = ProcScript(
        "gProcScr_BoxDialogue",
        listOf(
            sleep(0),
            call(ProcFunc { onBoxDialogueStart(it) }),
            label(0),
            repeat(ProcFunc { waitForCloseInput(it) }),
            label(1),
            block(),
            label(3),
            sleep(6),
            label(2),
            call(ProcFunc { onBoxDialogueClose() }),
            sleep(10),
            end(),
        ),
        newState = { BoxDialogueState() },
    )

    /**
     * `ProcScr_BoxDialogueDrawTextExt`: interprets and renders the box message character by
     * character, handling pauses, page breaks, scrolling, and page resizes.
     *
     * Ported from src/helpbox.c: ProcScr_BoxDialogueDrawTextExt (the script position of every
     * frame f18238..f18385 is verified, `BoxDialogueMergeDifferentialTest`: the labels 0, 4 and
     * 2; the labels 1, 5 and 6 are not run)
     */
    public val drawTextExtScript: ProcScript = ProcScript(
        "ProcScr_BoxDialogueDrawTextExt",
        listOf(
            sleep(0),
            call(ProcFunc { initTextInterpreter(it) }),
            label(0),
            repeat(ProcFunc { boxDialogueInterpreterMain(it) }),
            goto(2),
            label(1),
            repeat(ProcFunc { resumeAfterTalkLock(it) }),
            label(4),
            repeat(ProcFunc { scrollBoxTextStep(it) }),
            goto(0),
            label(5),
            repeat(ProcFunc { scrollBoxTextStep(it) }),
            call(ProcFunc { advanceScrollLine(it) }),
            goto(0),
            label(6),
            repeat(ProcFunc { interpolatePageResize(it) }),
            goto(0),
            label(2),
            call(ProcFunc { onTextInterpreterDone(it) }),
            end(),
        ),
        newState = { BoxDialogueTextState() },
    )

    /**
     * `gUnknown_08A01800` in the decomp: waits 6 frames while the box opens, then starts the text
     * proc via [startTextProc] (`sub_808B928`).
     *
     * Ported from src/helpbox.c: gUnknown_08A01800
     */
    public val textDelayScript: ProcScript = ProcScript(
        "gUnknown_08A01800",
        listOf(
            sleep(6),
            call(ProcFunc { startTextProc(it) }),
            end(),
        ),
        newState = { BoxDialogueTextDelayState() },
    )

    /**
     * `ProcScr_MergeBoxDialogue`: grows the box frame until [closeBoxDialogue] (`sub_808A9F0`)
     * breaks it, then shrinks it again and ends `ProcScr_TalkBoxIdle`.
     *
     * Ported from src/helpbox.c: ProcScr_MergeBoxDialogue (verified by the script position of
     * every frame f18231..f18378)
     */
    public val mergeScript: ProcScript = ProcScript(
        "ProcScr_MergeBoxDialogue",
        listOf(
            repeat(ProcFunc { mergeBoxDialogue1(it) }),
            call(ProcFunc { mergeBoxDialogue2(it) }),
            repeat(ProcFunc { mergeBoxDialogue3(it) }),
            end(),
        ),
        newState = { HelpBoxState() },
    )

    /**
     * Computes the box frame's interpolated width and height using [method] at the proc's current
     * timer, updates `xBox`/`yBox`, and draws the frame sprites (`sub_808A8E4` in the decomp).
     *
     * Ported from src/helpbox.c: sub_808A8E4
     */
    public fun drawInterpolatedBoxFrame(proc: Proc, method: Int) {
        val state = proc.state as HelpBoxState
        val boxX = state.xBoxFinal
        val boxY = state.yBoxFinal
        val width = Interpolate.interpolate(
            method,
            state.wBoxInit,
            state.wBoxFinal,
            state.timer,
            state.timerMax,
        )
        val height = Interpolate.interpolate(
            method,
            state.hBoxInit,
            state.hBoxFinal,
            state.timer,
            state.timerMax,
        )
        state.xBox = boxX
        state.yBox = boxY
        drawBoxDialogueFrame(boxX, boxY, width, height)
    }

    /**
     * Opening step of `ProcScr_MergeBoxDialogue`: draws the growing box with reverse-cubic
     * easing (`INTERPOLATE_RCUBIC`) and advances `timer` up to `timerMax`.
     *
     * Ported from src/helpbox.c: MergeBoxDialogue1
     */
    public fun mergeBoxDialogue1(proc: Proc) {
        val state = proc.state as HelpBoxState
        drawInterpolatedBoxFrame(proc, Interpolate.RCUBIC)
        if (state.timer < state.timerMax) state.timer++
    }

    /**
     * Transition step when closing `ProcScr_MergeBoxDialogue`: resets initial dimensions to 32x16
     * and sets the closing duration to one-third of `timerMax`.
     *
     * Ported from src/helpbox.c: MergeBoxDialogue2
     */
    public fun mergeBoxDialogue2(proc: Proc) {
        val state = proc.state as HelpBoxState
        state.resetHelpBoxInitSize()
        state.timerMax /= 3
        state.timer = state.timerMax
    }

    /**
     * Closing step of `ProcScr_MergeBoxDialogue`: draws the shrinking box linearly; once `timer`
     * drops below 0, breaks the merge proc and ends `ProcScr_TalkBoxIdle`.
     *
     * Ported from src/helpbox.c: MergeBoxDialogue3
     */
    public fun mergeBoxDialogue3(proc: Proc) {
        val state = proc.state as HelpBoxState
        drawInterpolatedBoxFrame(proc, Interpolate.LINEAR)
        state.timer--
        if (state.timer < 0) {
            engine.breakProc(proc)
            engine.endEach(talkBoxIdleScript)
        }
    }

    /**
     * Clears the box text strips, ends the text procs, and breaks `ProcScr_MergeBoxDialogue` into
     * its closing animation (`sub_808A9F0` in the decomp).
     *
     * Ported from src/helpbox.c: sub_808A9F0
     */
    public fun closeBoxDialogue() {
        clearBoxTextAndStopProcs()
        engine.breakEach(mergeScript)
    }

    /**
     * Clears the box text strips (in `CONFIG_CG_TEXT` mode, `config ushr 8` strips with fill 0;
     * otherwise 3 help strips or 5 yellow strips with color-4 fill) and ends the text procs
     * (`sub_808BAA4` in the decomp).
     *
     * Partially ported from src/helpbox.c: sub_808BAA4 (verified for config 0x110 through the
     * strips 0, 1 and 4 of the `f18550` VRAM dump; the strips 2 and 3 are overwritten there, and
     * the config bit 0 arm is not run)
     */
    public fun clearBoxTextAndStopProcs() {
        textSystem.setTextFont(font)
        if (getDialogueBoxConfig() and CONFIG_CG_TEXT == 0) {
            for (i in 0 until STANDARD_STRIP_COUNT) {
                textSystem.spriteTextDrawBackground(texts[i])
            }
            if (hasFiveTextStrips()) {
                textSystem.spriteTextDrawBackground(texts[3])
                textSystem.spriteTextDrawBackground(texts[4])
            }
        } else {
            val stripCount = getDialogueBoxConfig() ushr 8 and 0xFF
            for (i in 0 until stripCount) {
                textSystem.spriteTextDrawBackgroundExt(texts[i], 0)
            }
        }
        engine.endEach(drawTextExtScript)
        engine.endEach(textDelayScript)
        textSystem.setTextFont(null)
    }

    /**
     * Immediately ends every active box-dialogue proc (`sub_808BB74` in the decomp), called by
     * `EventEngine_OnEnd` and event teardown opcodes.
     *
     * Ported from src/helpbox.c: sub_808BB74 (verified at `f18661` of
     * `ram_trace_easy_forced_inputs` via `Event1D_WaitForLockTalk` during START skip: all five
     * box procs end)
     */
    public fun endAllBoxDialogues() {
        engine.endEach(script)
        engine.endEach(talkBoxIdleScript)
        engine.endEach(mergeScript)
        engine.endEach(drawTextExtScript)
        engine.endEach(textDelayScript)
    }

    /**
     * Start callback of `gProcScr_BoxDialogue`: loads box graphics/palette and kicks off text
     * layout and opening animation (`sub_808A848` in the decomp).
     *
     * Partially ported from src/helpbox.c: sub_808A848 (the `pad_idx != 0xFF` arm is not exercised)
     */
    public fun onBoxDialogueStart(proc: Proc) {
        val state = proc.state as BoxDialogueState
        if (state.palIdx == DEFAULT_PAL_SENTINEL) {
            initBoxDialogue(0, -1)
        } else {
            initBoxDialogue(state.vramDst, state.palIdx)
        }
        drawBoxDialogueText(state.x, state.y, state.msg)
    }

    /**
     * Decompresses the help or yellow box frame graphics at [vramDst] (`0` selects default
     * `0x06013000`), applies the palette at [palIdx] (negative selects bank 5), allocates sprite
     * text strips, computes [oam2Base], and plays `SONG_2E6` for yellow tutorial boxes.
     *
     * Partially ported from src/helpbox.c: InitBoxDialogue (the config 0x110 / 0x10 yellow box
     * path is verified: font, strips, `unk_40`, yellow box graphics destinations and palette; the
     * help box graphics, the open sound, config bits 0x20 and 1 (the `Pal_Text` arm) are not)
     */
    public fun initBoxDialogue(vramDst: Int, palIdx: Int) {
        val dst = if (vramDst == 0) DEFAULT_VRAM else vramDst
        // OBJ palettes sit at banks 0x10..0x1F in ApplyPalette; negative selects bank 5.
        val objPalBank = (if (palIdx < 0) DEFAULT_PAL_BANK else palIdx).and(0xF) + OBJ_PAL_OFFSET
        val isYellow = getDialogueBoxConfig() and CONFIG_YELLOW_BOX != 0
        if (isYellow) {
            hooks.decompress(G_GFX_YELLOW_TEXT_BOX, dst + 0x360)
            hooks.decompress(G_GFX_YELLOW_TEXT_BOX2, dst + 0x760)
            hooks.decompress(G_GFX_YELLOW_TEXT_BOX3, dst + 0xB60)
            hooks.decompress(G_GFX_YELLOW_TEXT_BOX4, dst + 0xF80)
            hooks.decompress(G_GFX_YELLOW_TEXT_BOX5, dst + 0x1380)
        } else {
            hooks.decompress(G_GFX_HELP_TEXT_BOX, dst + 0x360)
            hooks.decompress(G_GFX_HELP_TEXT_BOX2, dst + 0x760)
            hooks.decompress(G_GFX_HELP_TEXT_BOX3, dst + 0xB60)
            hooks.decompress(G_GFX_HELP_TEXT_BOX4, dst + 0xF60)
            hooks.decompress(G_GFX_HELP_TEXT_BOX5, dst + 0x1360)
        }
        hooks.clearAllTalkFlags()
        if (getDialogueBoxConfig() and CONFIG_CG_TEXT == 0) {
            textSystem.initSpriteTextFont(font, dst, objPalBank)
            for (i in 0 until STANDARD_STRIP_COUNT) textSystem.initSpriteText(texts[i])
            if (hasFiveTextStrips()) {
                textSystem.initSpriteText(texts[3])
                textSystem.initSpriteText(texts[4])
            }
            textSystem.setTextFont(null)
            hooks.applyPalette(
                if (isYellow) G_PAL_YELLOW_TEXT_BOX else G_PAL_HELP_TEXT_BOX,
                objPalBank,
            )
        } else {
            textSystem.initSpriteTextFont(font, dst, objPalBank)
            val stripCount = getDialogueBoxConfig() ushr 8 and 0xFF
            for (i in 0 until stripCount) {
                textSystem.initSpriteText(texts[i])
            }
            textSystem.setTextFont(null)
            hooks.applyPalette(PAL_TEXT, objPalBank)
        }
        // `(dst shl 17) ushr 22` extracts the 10-bit OBJ tile index (relative to 0x06010000);
        // `(objPalBank and 0xF) * 0x1000` sets OAM2 bits 12..15.
        oam2Base = (((dst shl 17) ushr 22) + (objPalBank and 0xF) * 0x1000) and 0xFFFF
        if (isYellow) hooks.playOpenSound()
    }

    /**
     * Repeat callback of `gProcScr_BoxDialogue`: jumps to label 2 to close the box when B or
     * START is pressed, unless [CONFIG_KEEP_OPEN] (`0x02`) or [CONFIG_LOCK_CLOSE_INPUT] (`0x80`)
     * is set (`sub_808A87C` in the decomp).
     *
     * Partially ported from src/helpbox.c: sub_808A87C (the not-pressed wait, R ignored at
     * `f18246`/`f18550`, B close at `f18328`, and START close at `f18660` are verified; the
     * config 0x82 early return is not exercised)
     */
    public fun waitForCloseInput(proc: Proc) {
        if (getDialogueBoxConfig() and (CONFIG_KEEP_OPEN or CONFIG_LOCK_CLOSE_INPUT) != 0) return
        if (newKeys() and (KEY_B or KEY_START) != 0) engine.goto(proc, 2)
    }

    /**
     * Label 2 close handler of `gProcScr_BoxDialogue`: plays the yellow box close SFX if
     * [CONFIG_YELLOW_BOX] (`0x10`) is set, restores `TEXT_GLYPHS_SYSTEM`, and begins shrinking the
     * frame (`sub_808A8AC` in the decomp).
     *
     * Ported from src/helpbox.c: sub_808A8AC (verified at f18373 of `ram_trace_newgame_easy`: the
     * close sound once for config 0x110 and `sub_808A9F0` running; the glyph set is not compared)
     */
    public fun onBoxDialogueClose() {
        if (getDialogueBoxConfig() and CONFIG_YELLOW_BOX != 0) hooks.playCloseSound()
        textSystem.setTextFontGlyphs(TextSystem.GLYPHS_SYSTEM)
        closeBoxDialogue()
    }

    /**
     * Ends any existing `gProcScr_BoxDialogue`, resets the box config to `0`, starts
     * `gProcScr_BoxDialogue` (blocking [parent] if non-null, else on `PROC_TREE_3`) at
     * `([x], [y])` for [msgId], and starts `ProcScr_TalkBoxIdle` (`sub_808AA04` in the decomp).
     *
     * Ported from src/helpbox.c: sub_808AA04
     */
    public fun startBoxDialogue(x: Int, y: Int, msgId: Int, parent: Proc? = null): Proc {
        engine.endEach(script)
        setDialogueBoxConfig(0)
        val proc = if (parent == null) {
            engine.start(script, TREE)
        } else {
            engine.startBlocking(script, parent)!!
        }
        val state = proc.state as BoxDialogueState
        state.x = x
        state.y = y
        state.msg = msgId
        state.palIdx = DEFAULT_PAL_SENTINEL
        state.useTextSpeed = 1
        engine.start(talkBoxIdleScript, 0)
        return proc
    }

    private val rom: RomView get() = view ?: error("BoxDialogue needs a RomView to draw")
    private val gObject32x16 by lazy { rom.objN(HelpBox.G_OBJECT_32X16) }
    private val gObject16x16 by lazy { rom.objN(HelpBox.G_OBJECT_16X16) }
    private val gObject8x16 by lazy { rom.objN(HelpBox.G_OBJECT_8X16) }
    private val gObject16x8 by lazy { rom.objN(HelpBox.G_OBJECT_16X8) }
    private val gObject8x8 by lazy { rom.objN(HelpBox.G_OBJECT_8X8) }

    /**
     * Starts `ProcScr_MergeBoxDialogue` for message [msg] at `([x], [y])`: measures the message
     * under talk glyphs, sets final dimensions and clamped/centered position, clears old text,
     * and schedules text drawing 6 frames later.
     *
     * Partially ported from src/helpbox.c: DrawBoxDialogueText (verified for config 0x110 and
     * 0x190 by the merge proc fields of `BoxDialogueMergeDifferentialTest` and
     * `BoxDialogueRemainingDifferentialTest`; the config bit 0 arm is not exercised)
     */
    public fun drawBoxDialogueText(x: Int, y: Int, msg: Int) {
        engine.endEach(mergeScript)
        val proc = engine.start(mergeScript, TREE)
        val state = proc.state as HelpBoxState
        state.xBoxInit = x
        state.yBoxInit = y
        state.resetHelpBoxInitSize()
        state.info = null
        state.timer = 0
        state.timerMax = if (getDialogueBoxConfig() and CONFIG_CG_TEXT != 0) 0 else OPEN_ANIM_FRAMES
        state.item = 0
        state.msgId = msg
        textSystem.setTextFontGlyphs(TextSystem.GLYPHS_TALK)
        val str = hooks.stringInsertSpecialPrefix(messages.getStringFromIndex(msg))
        val (wInner, hInner) = getBoxDialogueSize(str, 0)
        textSystem.setTextFontGlyphs(TextSystem.GLYPHS_SYSTEM)
        setBoxDialogueSize(state, wInner, hInner)
        var boxX = x
        var boxY = y
        if (getDialogueBoxConfig() and CONFIG_CENTER_BOX != 0) {
            boxX += (CENTER_BOUNDS_WIDTH - state.wBoxFinal) / 2
            boxY += (CENTER_BOUNDS_HEIGHT - state.hBoxFinal) / 2
        }
        placeBoxDialogue(state, boxX, boxY)
        clearBoxTextAndStopProcs()
        scheduleBoxDialogueText(state.msgId, wInner, hInner)
    }

    /**
     * Sets the merge proc's final inner box size: [width] rounded down to an 8-pixel multiple
     * (`& 0xF8`) and [height].
     *
     * Ported from src/helpbox.c: SetBoxDialogueSize (verified through the box size of the merge
     * proc)
     */
    public fun setBoxDialogueSize(state: HelpBoxState, width: Int, height: Int) {
        state.wBoxFinal = width and 0xF8
        state.hBoxFinal = height
    }

    /**
     * Sets the final box position from `([x], [y])`, clamping to the 240x160 GBA screen unless
     * [CONFIG_NO_SCREEN_CLAMP] (`0x40`) is set, and adding the 8px border offset in bordered mode
     * (`sub_808A7B0` in the decomp).
     *
     * Partially ported from src/helpbox.c: sub_808A7B0 (verified for config 0x110, the width
     * clamp and the config bit 0 and 6 arms are not exercised)
     */
    public fun placeBoxDialogue(state: HelpBoxState, x: Int, y: Int) {
        val ySpan = state.hBoxFinal + 0x10
        if (state.wBoxFinal >= MAX_BOX_WIDTH) state.wBoxFinal = MAX_BOX_WIDTH
        val xSpan = state.wBoxFinal + 0x10
        if (getDialogueBoxConfig() and CONFIG_CG_TEXT == 0) {
            state.xBoxFinal = x
            state.yBoxFinal = y + 8
            if (getDialogueBoxConfig() and CONFIG_NO_SCREEN_CLAMP == 0) {
                if (state.xBoxFinal + xSpan > DISPLAY_WIDTH) {
                    state.xBoxFinal = DISPLAY_WIDTH - xSpan
                }
                if (state.yBoxFinal + ySpan > DISPLAY_HEIGHT) {
                    state.yBoxFinal = DISPLAY_HEIGHT - 8 - ySpan
                }
            }
            state.xBoxFinal += 8
            return
        }
        state.xBoxFinal = x
        state.yBoxFinal = y
    }

    /**
     * Starts `gUnknown_08A01800` ([textDelayScript]) to launch text printing 6 frames later,
     * storing [msgId], tile columns (`widthPx / 8`), and line count (`heightPx / 16` clamped to
     * `0..5`) (`sub_808BA60` in the decomp).
     *
     * Partially ported from src/helpbox.c: sub_808BA60 (verified for a size of two lines; the
     * clamps to 0 and 5 lines are not exercised)
     */
    public fun scheduleBoxDialogueText(msgId: Int, widthPx: Int, heightPx: Int) {
        val proc = engine.start(textDelayScript, TREE)
        val state = proc.state as BoxDialogueTextDelayState
        state.msgId = msgId
        state.textColumns = widthPx / 8
        state.textRows = (heightPx / 16).coerceIn(0, MAX_TEXT_ROWS)
    }

    /**
     * Emits OAM sprites on layer 2 for the box frame of inner size [width] x [height] at
     * `([x], [y])`: the tiled interior, top/bottom edges, left/right sides, and four 8x8 corners
     * (or only 32x16 interior tiles when [CONFIG_CG_TEXT] is set) (`sub_808ACFC` in the decomp).
     *
     * Partially ported from src/helpbox.c: sub_808ACFC (verified for config 0x110 by the layer 2
     * sprites of every 10th frame from f18240 to f18370; the config bit 0 arm and the
     * not-yellow side sprites are not exercised)
     */
    public fun drawBoxDialogueFrame(x: Int, y: Int, width: Int, height: Int) {
        hooks.frameDrawn?.invoke(x, y, width, height)
        // Row index where the yellow box uses the special right-border tile 0x7E.
        val yellowRightMarkerRow = height shr 5
        val clampedWidth = width.coerceIn(MIN_BOX_WIDTH, MAX_BOX_WIDTH)
        val clampedHeight = height.coerceIn(MIN_BOX_HEIGHT, MAX_BOX_HEIGHT)
        val base = oam2Base
        fun rowY(row: Int): Int = minOf(0x10 * (row + 1), clampedHeight) - 0x10
        if (getDialogueBoxConfig() and CONFIG_CG_TEXT == 0) {
            val spriteHeight = (clampedHeight + 0xF) / 0x10
            val spriteWidth = (clampedWidth + 7) / 8 + 1
            var col = 0
            while (col < spriteWidth - 4) {
                for (row in spriteHeight downTo 0) {
                    val oam2 = base + col + row * TILE_ROW_STRIDE
                    layers.put(BOX_SPRITE_LAYER, x + 8 * col, y + rowY(row), gObject32x16, oam2)
                }
                col += 4
            }
            while (col < spriteWidth) {
                for (row in spriteHeight downTo 0) {
                    val obj = if (col < spriteWidth - 2) gObject16x16 else gObject8x16
                    val oam2 = base + col + row * TILE_ROW_STRIDE
                    layers.put(BOX_SPRITE_LAYER, x + 8 * col, y + rowY(row), obj, oam2)
                }
                if (col < spriteWidth - 2) col += 1
                col += 1
            }
            col = 0
            while (col < spriteWidth) {
                val xOffset = 8 * col
                if (col < spriteWidth - 2) {
                    // Periodic border detail tiles at columns `(col + 6) % 10 == 0` / `% 8 == 0`.
                    val top = base + TILE_TOP_EDGE + (if ((col + 6) % 10 == 0) 2 else 0)
                    val bottom = base + TILE_BOTTOM_EDGE + (if ((col + 6) % 8 == 0) 2 else 0)
                    layers.put(BOX_SPRITE_LAYER, x + xOffset, y - 8, gObject16x8, top)
                    layers.put(
                        BOX_SPRITE_LAYER,
                        x + xOffset,
                        y + clampedHeight,
                        gObject16x8,
                        bottom,
                    )
                    col += 1
                } else {
                    layers.put(
                        BOX_SPRITE_LAYER,
                        x + xOffset,
                        y - 8,
                        gObject8x8,
                        base + TILE_TOP_EDGE,
                    )
                    layers.put(
                        BOX_SPRITE_LAYER,
                        x + xOffset,
                        y + clampedHeight,
                        gObject8x8,
                        base + TILE_BOTTOM_EDGE,
                    )
                }
                col += 1
            }
            val rightEdgeX = x + 8 * col
            val isYellow = getDialogueBoxConfig() and CONFIG_YELLOW_BOX != 0
            for (row in spriteHeight downTo 0) {
                val yOffset = rowY(row)
                val leftTile = if (isYellow && row and 1 != 0) {
                    TILE_YELLOW_LEFT_ALT
                } else {
                    TILE_LEFT_EDGE
                }
                val rightTile = if (isYellow && row == yellowRightMarkerRow) {
                    TILE_YELLOW_RIGHT_ALT
                } else {
                    TILE_RIGHT_EDGE
                }
                layers.put(BOX_SPRITE_LAYER, x - 8, y + yOffset, gObject8x16, base + leftTile)
                layers.put(BOX_SPRITE_LAYER, rightEdgeX, y + yOffset, gObject8x16, base + rightTile)
            }
            layers.put(BOX_SPRITE_LAYER, x - 8, y - 8, gObject8x8, base + TILE_CORNER_TL)
            layers.put(BOX_SPRITE_LAYER, rightEdgeX, y - 8, gObject8x8, base + TILE_CORNER_TR)
            layers.put(
                BOX_SPRITE_LAYER,
                x - 8,
                y + clampedHeight,
                gObject8x8,
                base + TILE_CORNER_BL,
            )
            layers.put(
                BOX_SPRITE_LAYER,
                rightEdgeX,
                y + clampedHeight,
                gObject8x8,
                base + TILE_CORNER_BR,
            )
        } else {
            val spriteWidth = (clampedWidth + 0x1F) / 0x20
            val spriteHeight = getDialogueBoxConfig() / 0x100 - 1
            for (col in spriteWidth - 1 downTo 0) {
                for (row in spriteHeight downTo 0) {
                    val oam2 = base + 4 * col + row * TILE_ROW_STRIDE
                    layers.put(BOX_SPRITE_LAYER, x + 0x20 * col, y + 0x10 * row, gObject32x16, oam2)
                }
            }
        }
    }

    /**
     * Measures message [msg]: returns the `(width, height)` in pixels of its text box by scanning
     * control codes and glyph widths under the active font.
     *
     * Partially ported from src/helpbox.c: GetBoxDialogueSize (the box size of the tutorial
     * message is verified through `DrawBoxDialogueText`: glyph widths, [NL], the `0x80` skip and
     * the terminator; the `0x02`, `0x03`, `0x18`, `0x19` and `0x04..0x07` paths are not)
     */
    public fun getBoxDialogueSize(msg: Int): Pair<Int, Int> =
        getBoxDialogueSize(messages.getStringFromIndex(msg), 0)

    /** Measures the box `(width, height)` in pixels of [str] starting at byte offset [start]. */
    public fun getBoxDialogueSize(str: ByteArray, start: Int): Pair<Int, Int> {
        val charWidth = IntArray(1)
        var lineWidth = 0
        var pageHeight = 16
        var maxWidth = 0
        var maxHeight = 0
        var i = start
        loop@ while (true) {
            when (str[i].toInt() and 0xFF) {
                CHFE_L_NORMAL_PRINT, CHFE_L_FAST_PRINT, CHFE_L_CLOSE_SPEECH_FAST, CHFE_L_X -> {
                    if (maxWidth < lineWidth) maxWidth = lineWidth
                    if (maxHeight < pageHeight) maxHeight = pageHeight
                    break@loop
                }
                EXT_CTRL_PREFIX -> i += 2
                CHFE_L_NL -> {
                    pageHeight += 16
                    if (maxWidth < lineWidth) maxWidth = lineWidth
                    lineWidth = 0
                    i++
                }
                CHFE_L_YES, CHFE_L_NO -> {
                    lineWidth = 0
                    i++
                }
                CHFE_L_PAUSE8, CHFE_L_PAUSE16, CHFE_L_PAUSE32, CHFE_L_PAUSE64 -> i++
                CHFE_L_2NL -> {
                    i++
                    if (maxHeight < pageHeight) maxHeight = pageHeight
                    pageHeight = 0
                    if (maxWidth < lineWidth) maxWidth = lineWidth
                    lineWidth = 0
                }
                CHFE_L_A -> {
                    i++
                    if (maxHeight < pageHeight) maxHeight = pageHeight
                    pageHeight = 0
                    // Reserve 8px for the trailing press-A prompt arrow.
                    if (maxWidth < lineWidth + 8) maxWidth = lineWidth + 8
                    lineWidth = 0
                }
                else -> {
                    i = textSystem.getCharTextLen(str, i, charWidth)
                    lineWidth += charWidth[0]
                }
            }
        }
        return Pair(maxWidth, maxHeight)
    }

    /**
     * Returns true if no `gProcScr_BoxDialogue` proc exists or if
     * [BoxDialogueState.useTextSpeed] (`unk_38`) is non-zero (meaning text prints at the player's
     * speed rather than 0x80 chars/step) (`sub_808B904` in the decomp).
     *
     * Ported from src/helpbox.c: sub_808B904 (returns true where C returns 1)
     */
    public fun shouldUseTextSpeed(): Boolean {
        val proc = engine.find(script) ?: return true
        return (proc.state as BoxDialogueState).useTextSpeed != 0
    }

    /**
     * Callback of `gUnknown_08A01800` ([textDelayScript]): configures strip text colors, starts
     * `ProcScr_BoxDialogueDrawTextExt`, expands special prefixes on the message, and sets the
     * typewriter speed (`sub_808B928` in the decomp).
     *
     * Partially ported from src/helpbox.c: sub_808B928 (the config 0x110 and 0x190 arms; the
     * config bit 0 arm colours are not exercised)
     */
    public fun startTextProc(proc: Proc) {
        val delayState = proc.state as BoxDialogueTextDelayState
        textSystem.setTextFont(font)
        textSystem.setTextFontGlyphs(TextSystem.GLYPHS_SYSTEM)
        textSystem.setTextFontGlyphs(TextSystem.GLYPHS_TALK)
        if (getDialogueBoxConfig() and CONFIG_CG_TEXT == 0) {
            for (i in 0 until STANDARD_STRIP_COUNT) {
                textSystem.setColor(texts[i], TEXT_COLOR_BOX_DEFAULT)
            }
            if (hasFiveTextStrips()) {
                textSystem.setColor(texts[3], TEXT_COLOR_BOX_DEFAULT)
                textSystem.setColor(texts[4], TEXT_COLOR_BOX_DEFAULT)
            }
        } else {
            val stripCount = getDialogueBoxConfig() ushr 8 and 0xFF
            for (i in 0 until stripCount) {
                textSystem.setColor(texts[i], TEXT_COLOR_SYSTEM_WHITE)
            }
        }
        textSystem.setTextFont(null)
        engine.endEach(drawTextExtScript)
        val textProc = engine.start(drawTextExtScript, TREE)
        val textState = textProc.state as BoxDialogueTextState
        textState.font = font
        textState.texts = texts
        textState.currentLine = 0
        val rawMsg = messages.getStringFromIndex(delayState.msgId)
        textState.str = hooks.stringInsertSpecialPrefix(rawMsg)
        textState.strPos = 0
        textState.textColumns = delayState.textColumns
        textState.textRows = delayState.textRows
        if (shouldUseTextSpeed()) {
            textState.framesPerChar = hooks.textDisplaySpeed()
            textState.charsPerStep = if (textState.framesPerChar != 0) 1 else INSTANT_CHAR_BUDGET
        } else {
            textState.framesPerChar = 0
            textState.charsPerStep = INSTANT_CHAR_BUDGET
        }
        textState.charDelayFrames = 0
    }

    /**
     * Initialization callback of `ProcScr_BoxDialogueDrawTextExt`: records the outer box position
     * (`xBox - 8`, `yBox - 8`) and measures the first line's pixel width for `[A]` prompt
     * placement (`sub_808B09C` in the decomp).
     *
     * Partially ported from src/helpbox.c: sub_808B09C (the capture runs it once; `unk_50` and
     * `unk_51` are only stored)
     */
    public fun initTextInterpreter(proc: Proc) {
        val textState = proc.state as BoxDialogueTextState
        val merge = engine.find(mergeScript)!!.state as HelpBoxState
        textState.isRedTextActive = 0
        textState.boxOriginX = (merge.xBox - 8) and 0xFF
        textState.boxOriginY = (merge.yBox - 8) and 0xFF
        textState.xOffset = dialogBoxGetGlyphLen(textState.str, textState.strPos)
    }

    /**
     * Returns the pixel width of the line at [start] of [str] up to its first `[A]` or `[X]`,
     * plus 2 (resetting to 0 when `[NL]`, `[Yes]`, or `[No]` precedes it).
     *
     * Partially ported from src/helpbox.c: DialogBoxGetGlyphLen (the `[A]` and `[X]` result and
     * the glyph widths are verified through `x_offset` of the capture; the `[Yes]`, `[No]` and
     * `[NL]` reset to 0 is not run)
     */
    public fun dialogBoxGetGlyphLen(str: ByteArray, start: Int): Int {
        val charWidth = IntArray(1)
        var widthPx = 0
        var i = start
        textSystem.setTextFontGlyphs(TextSystem.GLYPHS_TALK)
        while (true) {
            when (str[i].toInt() and 0xFF) {
                CHFE_L_2NL,
                CHFE_L_PAUSE8,
                CHFE_L_PAUSE16,
                CHFE_L_PAUSE32,
                CHFE_L_PAUSE64,
                CHFE_L_NORMAL_PRINT,
                CHFE_L_FAST_PRINT,
                CHFE_L_CLOSE_SPEECH_FAST,
                -> i++
                CHFE_L_NL, CHFE_L_YES, CHFE_L_NO -> {
                    i++
                    widthPx = 0
                }
                EXT_CTRL_PREFIX -> i += 2
                CHFE_L_X, CHFE_L_A -> return widthPx + 2
                else -> {
                    i = textSystem.getCharTextLen(str, i, charWidth)
                    widthPx += charWidth[0]
                }
            }
        }
    }

    /**
     * Clears the mouth-movement bit (`FACE_DISP_TALK_1`, `0x10`) of face slot 0 when
     * [CONFIG_FACE_TALK] (`0x04`) is set (`sub_808B0D4` in the decomp).
     *
     * Transcribed from src/helpbox.c: sub_808B0D4 (not verified: the config bit 2 arm is not run)
     */
    public fun stopFaceTalking() {
        if (getDialogueBoxConfig() and CONFIG_FACE_TALK != 0) hooks.setFaceTalkBit(false)
    }

    /**
     * Sets the mouth-movement bit (`FACE_DISP_TALK_1`, `0x10`) of face slot 0 when
     * [CONFIG_FACE_TALK] (`0x04`) is set (`sub_808B0F8` in the decomp).
     *
     * Transcribed from src/helpbox.c: sub_808B0F8 (not verified: the config bit 2 arm is not run)
     */
    public fun startFaceTalking() {
        if (getDialogueBoxConfig() and CONFIG_FACE_TALK != 0) hooks.setFaceTalkBit(true)
    }

    /**
     * Clears the box text strips with color-4 fill and resets `timer` and `currentLine` to 0 for
     * the next page (`sub_808B11C` in the decomp).
     *
     * Transcribed from src/helpbox.c: sub_808B11C (not verified: only reached by `[NL2]` and the
     * page codes, which the captured message does not contain)
     */
    public fun clearBoxTextAndResetCursor(proc: Proc) {
        val textState = proc.state as BoxDialogueTextState
        for (i in 0 until STANDARD_STRIP_COUNT) {
            textSystem.spriteTextDrawBackground(texts[i])
        }
        if (hasFiveTextStrips()) {
            textSystem.spriteTextDrawBackground(texts[3])
            textSystem.spriteTextDrawBackground(texts[4])
        }
        textState.timer = 0
        textState.currentLine = 0
    }

    /**
     * Main interpreter loop of `ProcScr_BoxDialogueDrawTextExt`: draws up to
     * [BoxDialogueTextState.charsPerStep] characters per call (or `0x80` when A, B, or D-pad is
     * pressed and [CONFIG_NO_FAST_FORWARD] is clear), processing dialogue control codes.
     *
     * Partially ported from src/helpbox.c: BoxDialogueInterpreter_Main (the arms run by the
     * captures: the draw, `[NL]`, `[A]`, `[X]` with the config bit 1 clear, `[ToggleRed]`, and
     * `[No]`; `[Yes]` is transcribed without a capture run, and `[LoadOverworldFaces]`,
     * `[ToggleColorInvert]`, `[NormalPrint]`, `[FastPrint]`, `[CloseSpeechFast]`, `[NL2]`, and
     * pause arms are transcribed without a capture run)
     */
    public fun boxDialogueInterpreterMain(proc: Proc) {
        val textState = proc.state as BoxDialogueTextState
        var charBudget = textState.charsPerStep
        val fastForwardPressed = newKeys() and (KEY_A or KEY_B or KEY_DPAD) != 0
        if (fastForwardPressed && getDialogueBoxConfig() and CONFIG_NO_FAST_FORWARD == 0) {
            charBudget = INSTANT_CHAR_BUDGET
        } else {
            textState.charDelayFrames--
            if (textState.charDelayFrames > 0) return
            textState.charDelayFrames = textState.framesPerChar
        }
        startFaceTalking()
        textSystem.setTextFont(textState.font)
        var drawnCount = 0
        loop@ while (drawnCount < charBudget) {
            val code = textState.str[textState.strPos].toInt() and 0xFF
            when (code) {
                EXT_CTRL_PREFIX -> {
                    textState.strPos++
                    val extCode = textState.str[textState.strPos].toInt() and 0xFF
                    if (extCode == EXT_TOGGLE_RED) {
                        textState.isRedTextActive = (textState.isRedTextActive + 1) and 1
                        textState.strPos++
                        continue@loop
                    } else if (extCode == EXT_LOAD_OVERWORLD_FACES) {
                        stopFaceTalking()
                        engine.goto(engine.find(script)!!, 1)
                        engine.goto(proc, 1)
                        engine.endEach(talkBoxIdleScript)
                        textState.strPos++
                        break@loop
                    } else if (extCode == EXT_TOGGLE_COLOR_INVERT) {
                        textState.strPos++
                        break@loop
                    }
                    if (beginPageResize(proc, textState)) break@loop
                }
                CHFE_L_NORMAL_PRINT, CHFE_L_FAST_PRINT, CHFE_L_CLOSE_SPEECH_FAST -> {
                    if (beginPageResize(proc, textState)) break@loop
                }
                CHFE_L_X -> {
                    stopFaceTalking()
                    if (getDialogueBoxConfig() and CONFIG_KEEP_OPEN == 0) {
                        engine.breakProc(proc)
                    } else {
                        engine.goto(engine.find(script)!!, 1)
                        engine.goto(proc, 1)
                        engine.endEach(talkBoxIdleScript)
                    }
                    break@loop
                }
                CHFE_L_NL -> {
                    stopFaceTalking()
                    textState.strPos++
                    if (textState.textRows == textState.currentLine + 1) {
                        textState.timer = 0
                        engine.goto(proc, 4)
                        break@loop
                    }
                    textState.currentLine++
                    drawnCount++
                    continue@loop
                }
                CHFE_L_PAUSE8, CHFE_L_PAUSE16, CHFE_L_PAUSE32, CHFE_L_PAUSE64 -> {
                    stopFaceTalking()
                    textState.strPos++
                    // Pause duration is 8, 16, 32, or 64 frames for codes 0x04..0x07.
                    textState.charDelayFrames = 8 shl (code - CHFE_L_PAUSE8)
                    break@loop
                }
                CHFE_L_2NL -> {
                    stopFaceTalking()
                    textState.strPos++
                    if ((textState.str[textState.strPos].toInt() and 0xFF) == CHFE_L_NL) {
                        textState.strPos++
                    }
                    if ((textState.str[textState.strPos].toInt() and 0xFF) == CHFE_L_X) {
                        if (getDialogueBoxConfig() and CONFIG_KEEP_OPEN == 0) {
                            engine.breakProc(proc)
                        } else {
                            engine.goto(engine.find(script)!!, 1)
                            engine.goto(proc, 1)
                            engine.endEach(talkBoxIdleScript)
                        }
                    } else if (getDialogueBoxConfig() and CONFIG_YELLOW_BOX != 0) {
                        clearBoxTextAndResetCursor(proc)
                    } else if ((textState.str[textState.strPos].toInt() and 0xFF) != CHFE_L_X) {
                        textState.timer = 0
                        engine.goto(proc, 5)
                    }
                    break@loop
                }
                CHFE_L_YES, CHFE_L_NO -> {
                    stopFaceTalking()
                    val merge = engine.find(mergeScript)!!.state as HelpBoxState
                    val defaultChoice = if (code == CHFE_L_YES) 1 else 2
                    hooks.startYesNoChoice(
                        textState.texts[textState.currentLine],
                        merge.xBoxFinal,
                        merge.yBoxFinal + textState.currentLine * 16,
                        TEXT_COLOR_BOX_DEFAULT,
                        defaultChoice,
                        proc,
                    )
                    textState.strPos++
                    break@loop
                }
                CHFE_L_A -> {
                    stopFaceTalking()
                    textState.strPos++
                    val merge = engine.find(mergeScript)!!.state as HelpBoxState
                    hooks.startTalkWaitForInput(
                        proc,
                        merge.xBoxFinal + textState.xOffset,
                        merge.yBoxFinal + textState.currentLine * 16 + 8,
                    )
                    textState.xOffset = dialogBoxGetGlyphLen(textState.str, textState.strPos)
                    break@loop
                }
                else -> {
                    val text = textState.texts[textState.currentLine]
                    if (getDialogueBoxConfig() and CONFIG_CG_TEXT != 0) {
                        textSystem.setColor(text, TEXT_COLOR_SYSTEM_GRAY)
                    } else {
                        val color = if (textState.isRedTextActive != 0) {
                            TEXT_COLOR_BOX_RED
                        } else {
                            TEXT_COLOR_BOX_DEFAULT
                        }
                        textSystem.setColor(text, color)
                    }
                    textState.strPos = textSystem.drawCharacter(
                        text,
                        textState.str,
                        textState.strPos,
                    )
                    // At speed 1 (slow), blip SFX plays only on odd frames of gGameClock.
                    if (hooks.textDisplaySpeed() != 1 || hooks.gameClock() and 1 != 0) {
                        val isYellow = getDialogueBoxConfig() and CONFIG_YELLOW_BOX != 0
                        val song = if (isYellow) SONG_2E5 else SONG_6E
                        hooks.playSound(song)
                    }
                }
            }
            drawnCount++
        }
        textSystem.setTextFont(null)
    }

    /**
     * Shared page-resize tail for `[NormalPrint]`, `[FastPrint]`, `[CloseSpeechFast]`, and
     * unhandled `0x80` extended codes in [boxDialogueInterpreterMain]: skips the control code (and
     * an optional following `[NL]`), clears text strips, measures the next page, and jumps to
     * label 6 to interpolate the box size. Always returns `true` so the caller exits its loop.
     */
    private fun beginPageResize(proc: Proc, textState: BoxDialogueTextState): Boolean {
        val merge = engine.find(mergeScript)
        stopFaceTalking()
        textState.strPos++
        if ((textState.str[textState.strPos].toInt() and 0xFF) == CHFE_L_NL) {
            textState.strPos++
        }
        if (merge != null) {
            val mergeState = merge.state as HelpBoxState
            clearBoxTextAndResetCursor(proc)
            val (nextWidth, nextHeight) = getBoxDialogueSize(textState.str, textState.strPos)
            textState.nextPageWidth = nextWidth and 0xFF
            textState.nextPageHeight = nextHeight and 0xFF
            textState.textColumns = mergeState.wBoxFinal and 0xFF
            textState.textRows = mergeState.hBoxFinal and 0xFF
            textState.timer = 0
            engine.goto(proc, 6)
        }
        return true
    }

    /**
     * Label 1 handler of `ProcScr_BoxDialogueDrawTextExt`: returns `gProcScr_BoxDialogue` and the
     * text proc to label 0 once `ProcScr_TalkBoxIdle` exists (`sub_808B788` in the decomp).
     *
     * Transcribed from src/helpbox.c: sub_808B788 (not verified: the `[LoadOverworldFaces]` and
     * config bit 1 `[X]` paths are not run by the capture)
     */
    public fun resumeAfterTalkLock(proc: Proc) {
        if (engine.find(talkBoxIdleScript) != null) {
            engine.goto(engine.find(script)!!, 0)
            engine.goto(proc, 0)
        }
    }

    /**
     * Label 4 / label 5 step of `ProcScr_BoxDialogueDrawTextExt`: shifts the sprite text strips
     * up by 1 scanline per frame; after 16 frames, resets the active line cursor and breaks
     * (`sub_808B7B8` in the decomp).
     *
     * Ported from src/helpbox.c: sub_808B7B8 (the timer, break, script position, and scrolled
     * OBJ VRAM tiles are verified across `f18301..f18316`)
     */
    public fun scrollBoxTextStep(proc: Proc) {
        val textState = proc.state as BoxDialogueTextState
        scrollBoxTextRowsUp(textState.textColumns + 1, textState.textRows)
        textState.timer++
        if (textState.timer == TEXT_SCROLL_FRAMES) {
            textSystem.setCursor(texts[textState.currentLine], 0)
            engine.breakProc(proc)
        }
    }

    /**
     * Shifts OBJ VRAM words up by 1 scanline across [tileColumns] tiles and [lineCount] 16px-tall
     * text lines (`lineCount * 2` 8px tile rows), filling the exposed bottom scanline with
     * [BOX_BG_FILL_WORD] (or `0` in [CONFIG_CG_TEXT] mode) or pulling from the tile row below
     * (`sub_808A530` in the decomp).
     *
     * Partially ported from src/helpbox.c: sub_808A530 (the `CONFIG_CG_TEXT == 0` yellow-box
     * fill path is verified bit-for-bit across `ram_trace_boxdialogue_scroll` `f18301..f18316`;
     * the `CONFIG_CG_TEXT != 0` zero-fill arm is not exercised)
     */
    public fun scrollBoxTextRowsUp(tileColumns: Int, lineCount: Int) {
        val totalTileRows = lineCount * 2
        var rowBasePtr =
            ((oam2Base and 0x3FF) + texts[0].chrPosition) * TILE_SIZE_BYTES + OBJ_VRAM0
        for (rowIdx in 0 until totalTileRows) {
            var wordPtr = rowBasePtr
            for (col in 0 until tileColumns) {
                for (scanline in 0..6) {
                    textSystem.writeVramWord(wordPtr, textSystem.readVramWord(wordPtr + 4))
                    wordPtr += 4
                }
                if (rowIdx == totalTileRows - 1) {
                    val fill = if (getDialogueBoxConfig() and CONFIG_CG_TEXT == 0) {
                        BOX_BG_FILL_WORD
                    } else {
                        0
                    }
                    textSystem.writeVramWord(wordPtr, fill)
                } else {
                    // Tile `(col + 0x20)` is the tile directly below in 2D OBJ VRAM (32 tiles/row).
                    textSystem.writeVramWord(
                        wordPtr,
                        textSystem.readVramWord(rowBasePtr + ((col + 0x20) shl 3) * 4),
                    )
                }
                wordPtr += 4
            }
            // Advance by one 8px tile row (32 tiles * 32 bytes = 0x400 bytes).
            rowBasePtr += 0x400
        }
    }

    /**
     * Label 5 post-scroll callback of `ProcScr_BoxDialogueDrawTextExt`: decrements `currentLine`
     * and loops back to label 5 until back at line 0 (`sub_808B804` in the decomp).
     *
     * Transcribed from src/helpbox.c: sub_808B804 (not verified: label 5 is not run)
     */
    public fun advanceScrollLine(proc: Proc) {
        val textState = proc.state as BoxDialogueTextState
        if (textState.currentLine == 0) engine.breakProc(proc) else engine.goto(proc, 5)
        if (textState.currentLine != 0) textState.currentLine--
        textState.timer = 0
    }

    /**
     * Label 2 finish callback of `ProcScr_BoxDialogueDrawTextExt`: sends `gProcScr_BoxDialogue`
     * to label 3 (6-frame delay before closing), breaks the text proc, and restores system glyphs
     * (`sub_808B844` in the decomp).
     *
     * Ported from src/helpbox.c: sub_808B844 (verified: the box proc reaches label 3 at f18367)
     */
    public fun onTextInterpreterDone(proc: Proc) {
        engine.goto(engine.find(script)!!, 3)
        engine.breakProc(proc)
        textSystem.setTextFont(null)
        textSystem.setTextFontGlyphs(TextSystem.GLYPHS_SYSTEM)
    }

    /**
     * Label 6 step of `ProcScr_BoxDialogueDrawTextExt`: linearly interpolates the box size from
     * `(textColumns, textRows)` (temporarily holding pixels) to `(nextPageWidth, nextPageHeight)`
     * over 2 frames, then converts the target size to tile columns and rows (`sub_808B870` in the
     * decomp).
     *
     * Transcribed from src/helpbox.c: sub_808B870 (not verified: label 6 is not run)
     */
    public fun interpolatePageResize(proc: Proc) {
        val textState = proc.state as BoxDialogueTextState
        val merge = engine.find(mergeScript)
        textState.timer++
        if (merge != null) {
            val interpWidth =
                (textState.textColumns * (2 - textState.timer) +
                    textState.timer * textState.nextPageWidth) / 2
            val interpHeight =
                (textState.textRows * (2 - textState.timer) +
                    textState.timer * textState.nextPageHeight) / 2
            setBoxDialogueSize(merge.state as HelpBoxState, interpWidth, interpHeight)
        }
        if (textState.timer == 2) {
            textState.textColumns = textState.nextPageWidth / 8
            textState.textRows = minOf(textState.nextPageHeight / 16, MAX_TEXT_ROWS)
            engine.breakProc(proc)
        }
    }

    private fun hasFiveTextStrips(): Boolean =
        getDialogueBoxConfig() and CONFIG_YELLOW_BOX != 0 &&
            getDialogueBoxConfig() and CONFIG_YELLOW_THREE_LINES == 0

    private companion object {
        /** `A_BUTTON`, `B_BUTTON`, `START_BUTTON`, and `DPAD_ANY` (`include/hardware.h`). */
        const val KEY_A = 0x0001
        const val KEY_B = 0x0002
        const val KEY_START = 0x0008
        const val KEY_DPAD = 0x00F0

        /** `SONG_2E5` (yellow tutorial box) and `SONG_6E` (help box) character blip SFX IDs. */
        const val SONG_2E5 = 0x2E5
        const val SONG_6E = 0x6E

        /** `PROC_TREE_3`. */
        const val TREE = 3

        /** OAM sprite layer 2 used by the box frame (`PutSprite(2, ...)`). */
        const val BOX_SPRITE_LAYER = 2

        /** `gBoxDialogueConf.texts` array length (3 standard strips + 2 extra for yellow box). */
        const val TEXT_COUNT = 5
        const val STANDARD_STRIP_COUNT = 3
        const val MAX_TEXT_ROWS = 5

        /** Default OBJ VRAM destination (`0x06013000`) and base (`OBJ_VRAM0`) in 4bpp bytes. */
        const val DEFAULT_VRAM = 0x06013000
        const val OBJ_VRAM0 = 0x06010000
        const val TILE_SIZE_BYTES = 0x20
        const val TILE_ROW_STRIDE = 0x40

        /** Default palette sentinel (`(u8)-1`), default bank 5, and OBJ palette offset `0x10`. */
        const val DEFAULT_PAL_SENTINEL = 0xFF
        const val DEFAULT_PAL_BANK = 5
        const val OBJ_PAL_OFFSET = 0x10

        /** `gBoxDialogueConf.unk_42` config bit flags (`src/helpbox.c`, `src/eventscr.c`). */
        const val CONFIG_CG_TEXT = 0x01
        const val CONFIG_KEEP_OPEN = 0x02
        const val CONFIG_FACE_TALK = 0x04
        const val CONFIG_NO_FAST_FORWARD = 0x08
        const val CONFIG_YELLOW_BOX = 0x10
        const val CONFIG_YELLOW_THREE_LINES = 0x20
        const val CONFIG_NO_SCREEN_CLAMP = 0x40
        const val CONFIG_LOCK_CLOSE_INPUT = 0x80
        const val CONFIG_CENTER_BOX = 0x100

        /** Text color LUT indices (`include/fontgrp.h`, `src/fontgrp.c`). */
        const val TEXT_COLOR_SYSTEM_WHITE = 0 // TEXT_COLOR_0123
        const val TEXT_COLOR_SYSTEM_GRAY = 1 // TEXT_COLOR_0456
        const val TEXT_COLOR_BOX_DEFAULT = 6 // TEXT_COLOR_4DEF
        const val TEXT_COLOR_BOX_RED = 10 // Red text LUT entry toggled by [ToggleRed]

        /** `CHFE_L_*` text control codes (`include/scene.h`) and `0x80` extended prefixes. */
        const val CHFE_L_X = 0x00
        const val CHFE_L_NL = 0x01
        const val CHFE_L_2NL = 0x02
        const val CHFE_L_A = 0x03
        const val CHFE_L_PAUSE8 = 0x04
        const val CHFE_L_PAUSE16 = 0x05
        const val CHFE_L_PAUSE32 = 0x06
        const val CHFE_L_PAUSE64 = 0x07
        const val CHFE_L_NORMAL_PRINT = 0x12
        const val CHFE_L_FAST_PRINT = 0x13
        const val CHFE_L_CLOSE_SPEECH_FAST = 0x14
        const val CHFE_L_YES = 0x18
        const val CHFE_L_NO = 0x19
        const val EXT_CTRL_PREFIX = 0x80
        const val EXT_LOAD_OVERWORLD_FACES = 0x04
        const val EXT_TOGGLE_RED = 0x21
        const val EXT_TOGGLE_COLOR_INVERT = 0x25

        /** Screen and box frame dimension bounds in pixels (`src/helpbox.c`). */
        const val DISPLAY_WIDTH = 0xF0
        const val DISPLAY_HEIGHT = 0xA0
        const val CENTER_BOUNDS_WIDTH = 0xD8
        const val CENTER_BOUNDS_HEIGHT = 0x90
        const val MIN_BOX_WIDTH = 0x20
        const val MAX_BOX_WIDTH = 0xC0
        const val MIN_BOX_HEIGHT = 0x10
        const val MAX_BOX_HEIGHT = 0x50
        const val OPEN_ANIM_FRAMES = 12
        const val INSTANT_CHAR_BUDGET = 0x80
        const val TEXT_SCROLL_FRAMES = 16

        /** 8 4bpp pixels of palette color index 4 (matches `SpriteText_DrawBackground`). */
        const val BOX_BG_FILL_WORD = 0x44444444

        /** Tile offsets within the decompressed box frame sheet relative to [oam2Base]. */
        const val TILE_TOP_EDGE = 0x1B
        const val TILE_RIGHT_EDGE = 0x1F
        const val TILE_BOTTOM_EDGE = 0x3B
        const val TILE_CORNER_TL = 0x5B
        const val TILE_CORNER_TR = 0x5C
        const val TILE_CORNER_BL = 0x5D
        const val TILE_CORNER_BR = 0x5E
        const val TILE_LEFT_EDGE = 0x5F
        const val TILE_YELLOW_RIGHT_ALT = 0x7E
        const val TILE_YELLOW_LEFT_ALT = 0x7F

        /** ROM addresses (FE8U) of the box graphics (`gGfx_*`) and palettes (`gPal_*`). */
        const val G_GFX_YELLOW_TEXT_BOX = 0x08A029A8
        const val G_GFX_YELLOW_TEXT_BOX2 = 0x08A02A1C
        const val G_GFX_YELLOW_TEXT_BOX3 = 0x08A02A94
        const val G_GFX_YELLOW_TEXT_BOX4 = 0x08A02B3C
        const val G_GFX_YELLOW_TEXT_BOX5 = 0x08A02BAC
        const val G_GFX_HELP_TEXT_BOX = 0x08A0285C
        const val G_GFX_HELP_TEXT_BOX2 = 0x08A02884
        const val G_GFX_HELP_TEXT_BOX3 = 0x08A028AC
        const val G_GFX_HELP_TEXT_BOX4 = 0x08A02914
        const val G_GFX_HELP_TEXT_BOX5 = 0x08A02980
        const val G_PAL_YELLOW_TEXT_BOX = 0x0859EF80
        const val G_PAL_HELP_TEXT_BOX = 0x0859EF60
        const val PAL_TEXT = 0x0859EF00
    }
}
