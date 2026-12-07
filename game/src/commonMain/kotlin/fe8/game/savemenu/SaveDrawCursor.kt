package fe8.game.savemenu

import fe8.game.RomView
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.name
import gbafe.proc.ProcScripts.repeat
import gbafe.render.SpriteLayers
import gbafe.render.SpriteObject

/**
 * Parent `SaveDrawProc` (`ProcScr_savedraw` in `src/savedraw.c`) view needed by [SaveDrawCursor].
 *
 * `SaveDrawCursor_Loop` reads byte `+0x29` of its parent proc (written in the decomp via a cast
 * to `SaveMenuProc::scroll_cnt`, which aliases `SaveDrawProc.unk_29`), and `sub_80AB4F4` /
 * `sub_80AB514` read the child cursor proc handle from `SaveDrawProc.unk_34` (`+0x34`).
 */
public interface SaveDrawParent {
    /**
     * `SaveDrawProc.unk_29` (+0x29 in the decomp): non-zero while save drawing and cursor updates
     * run.
     */
    public val cursorDrawActive: Int

    /** `SaveDrawProc.unk_34` (+0x34 in the decomp): child `gProcScr_SaveDrawCursor` proc. */
    public val drawCursorProc: Proc?
}

/**
 * Per-proc state of `gProcScr_SaveDrawCursor`: fields of `struct SaveDrawCursorProc` past
 * `PROC_HEADER` (`include/savemenu.h`).
 */
public class SaveDrawCursorProc {
    /**
     * `unk_2a` (+0x2A, `u16` in the decomp): animation frame counter incremented each active loop
     * step; `(bobFrame >> 3) & 7` indexes the vertical bobbing lookup table.
     */
    public var bobFrame: Int = 0

    /**
     * `sus_slot` (+0x2C, `u8` in the decomp — a decomp misnomer, not a save slot): frames elapsed
     * since the cursor last drew (`0..4`); resets to `0` while [cursorEnabled] draws and disables
     * half-step interpolation once it reaches `4`.
     */
    public var settleFrames: Int = 0

    /**
     * `unk_2e` (+0x2E, `s16` in the decomp): target horizontal cursor coordinate (`x - 2` in
     * [SaveDrawCursor.setTarget]).
     */
    public var targetX: Int = 0

    /**
     * `main_options` (+0x30, `s16` in the decomp — a decomp misnomer): previous frame's target X
     * coordinate used for half-step horizontal interpolation.
     */
    public var prevX: Int = 0

    /**
     * `unk_32` (+0x32, `s16` in the decomp): target vertical cursor coordinate (`y - 12` in
     * [SaveDrawCursor.setTarget]).
     */
    public var targetY: Int = 0

    /**
     * `unk_34` (+0x34, `s16` in the decomp): previous frame's target Y coordinate used for
     * half-step vertical interpolation.
     */
    public var prevY: Int = 0

    /**
     * `cursor_en` (+0x36, `u8` in the decomp): non-zero when [SaveDrawCursor.setTarget] queued
     * drawing this frame.
     */
    public var cursorEnabled: Int = 0

    /**
     * `unk_37` (+0x37, `u8` in the decomp): screen Y coordinate for the secondary static
     * copy-source slot cursor set by [SaveDrawCursor.setStaticCursor].
     */
    public var staticCursorY: Int = 0

    /**
     * `unk_38` (+0x38, `u8` in the decomp): non-zero while the secondary static copy-source
     * cursor is enabled.
     */
    public var staticCursorEnabled: Int = 0

    /**
     * `unk_39` (+0x39, `u8` in the decomp): one-frame hold flag cleared by
     * [SaveDrawCursor.setStaticCursor] and set to `1` at the end of
     * [SaveDrawCursor.saveDrawCursorLoop]; when non-zero, clears [staticCursorEnabled] after
     * drawing. Untouched by [SaveDrawCursor.saveDrawCursorInit].
     */
    public var clearStaticCursor: Int = 0

    /**
     * `unk_3a` (+0x3A, `u8` in the decomp): cursor mode (`0` for dual horizontal bracket cursors
     * on the main or extras lists; non-zero for the single left-edge save-slot cursor at `x = 4`).
     */
    public var cursorMode: Int = 0
}

/**
 * Save menu and save slot cursor drawing proc (`src/savedraw.c`, `gProcScr_SaveDrawCursor`),
 * started as a child of `ProcScr_savedraw` via [startSaveDrawCursor] and fed target coordinates
 * each frame by [setTarget] (`sub_80AB4F4`) and [setStaticCursor] (`sub_80AB514`).
 *
 * @param engine proc scheduler running `gProcScr_SaveDrawCursor`
 * @param layers sprite layer lists receiving the cursor sprite on layer 4
 * @param cursorSprite `Sprite_08A20570` (`32x32`, tile `0x5C`, priority `1`)
 */
public class SaveDrawCursor(
    private val engine: ProcEngine,
    private val layers: SpriteLayers,
    private val cursorSprite: SpriteObject = DEFAULT_CURSOR_SPRITE,
) {
    /**
     * Creates a [SaveDrawCursor] loading `Sprite_08A20570` from [rom].
     *
     * @param engine proc scheduler running `gProcScr_SaveDrawCursor`
     * @param layers sprite layer lists receiving the cursor sprite on layer 4
     * @param rom ROM view holding `Sprite_08A20570` at [SPRITE_CURSOR_ADDRESS]
     */
    public constructor(
        engine: ProcEngine,
        layers: SpriteLayers,
        rom: RomView,
    ) : this(engine, layers, rom.objN(SPRITE_CURSOR_ADDRESS))

    /**
     * `gProcScr_SaveDrawCursor` (proc name `"savedrawcursor"`): calls [saveDrawCursorInit], then
     * repeats [saveDrawCursorLoop] each frame.
     *
     * Transcribed from src/savedraw.c: gProcScr_SaveDrawCursor (not verified: script order
     * checked against the procs watch in SaveDrawCursorDifferentialTest, which cannot tag a
     * script)
     */
    public val script: ProcScript = ProcScript(
        "gProcScr_SaveDrawCursor",
        listOf(
            name("savedrawcursor"),
            call(ProcFunc { saveDrawCursorInit(it.state as SaveDrawCursorProc) }),
            repeat(ProcFunc { saveDrawCursorLoop(it) }),
            end(),
        ),
    ) { SaveDrawCursorProc() }

    /**
     * Starts `gProcScr_SaveDrawCursor` as a child of [parent] (`ProcScr_savedraw`).
     *
     * Ported from src/savedraw.c: StartSaveDrawCursor
     */
    public fun startSaveDrawCursor(parent: Proc): Proc = engine.start(script, parent)

    /**
     * Resets the cursor proc fields except [SaveDrawCursorProc.clearStaticCursor] (`unk_39`),
     * matching `SaveDrawCursor_Init`.
     *
     * Transcribed from src/savedraw.c: SaveDrawCursor_Init (not verified: PC-cap1 observes only
     * the clearing of bobFrame, settleFrames, prevX, prevY and staticCursorEnabled;
     * cursorEnabled, targetX, targetY and cursorMode are overwritten by sub_80AB4F4 before the
     * first dump, and staticCursorY is already zero)
     */
    public fun saveDrawCursorInit(proc: SaveDrawCursorProc) {
        proc.cursorEnabled = 0
        proc.bobFrame = 0
        proc.targetX = 0
        proc.prevX = 0
        proc.targetY = 0
        proc.prevY = 0
        proc.staticCursorY = 0
        proc.staticCursorEnabled = 0
        proc.cursorMode = 0
        proc.settleFrames = 0
    }

    /**
     * Per-frame cursor animation and sprite submission on sprite layer 4.
     *
     * Checks byte `+0x29` of the parent `SaveDrawProc` ([SaveDrawParent.cursorDrawActive]),
     * advances the bobbing counter [SaveDrawCursorProc.bobFrame], interpolates halfway from the
     * previous position while [SaveDrawCursorProc.settleFrames] is below `4`, and puts
     * [cursorSprite] on sprite layer 4 with `oam2 = 0x3000` (`OAM2_PAL(3)`).
     *
     * Partially ported from src/savedraw.c: SaveDrawCursor_Loop. Verified (`PC-11g`, title
     * menu_items, continue and resume runs, sprites and the cursor proc fields per frame): the
     * `unk_3a == 0` bracket pair with the vertical half-step glide, the `unk_3a == 1` slot cursor,
     * and the idle frames with `cursor_en == 0` (`sus_slot` counting up to its limit).
     * Unverified: the horizontal half-step glide (the x target never moves in a window with
     * `sus_slot < 4`), the early return for a zero byte `+0x29` of the parent and the `unk_38`
     * static copy cursor with its `unk_39` reset (no run draws either).
     */
    public fun saveDrawCursorLoop(proc: Proc) {
        val parent = checkNotNull(proc.parent) { "SaveDrawCursor requires a SaveDrawProc parent" }
        val parentState = parent.state as SaveDrawParent
        if (parentState.cursorDrawActive.toByte().toInt() == 0) return

        val state = proc.state as SaveDrawCursorProc
        state.bobFrame = (state.bobFrame + 1) and UINT16_MASK

        if (state.settleFrames < SETTLE_FRAMES) {
            state.settleFrames = (state.settleFrames + 1) and BYTE_MASK
        }

        if (state.cursorEnabled != 0) {
            var cursorY = state.targetY.toShort().toInt()
            var cursorX = state.targetX.toShort().toInt()

            // Smooth half the remaining distance each frame during the first 4 settle frames.
            if (state.settleFrames < SETTLE_FRAMES) {
                cursorY = ((state.targetY - state.prevY) / 2 + state.prevY).toShort().toInt()
                cursorX = ((state.targetX - state.prevX) / 2 + state.prevX).toShort().toInt()
            }

            val rightBracketX = if (state.cursorMode == 0) {
                (cursorX + MAIN_CURSOR_RIGHT_OFFSET) and UINT16_MASK
            } else {
                (cursorX + ALT_CURSOR_RIGHT_OFFSET) and UINT16_MASK
            }

            state.prevY = state.targetY.toShort().toInt()
            state.prevX = state.targetX.toShort().toInt()

            val bobY = Y_OFFSET_LUT[(state.bobFrame shr BOB_FRAME_SHIFT) and BOB_LUT_MASK]
            if (state.cursorMode == 0) {
                layers.putExt(
                    CURSOR_SPRITE_LAYER,
                    cursorX and OAM1_X_MASK,
                    (cursorY + bobY) and OAM0_Y_MASK,
                    cursorSprite,
                    CURSOR_OAM2,
                )
                cursorX = rightBracketX.toShort().toInt()
                layers.putExt(
                    CURSOR_SPRITE_LAYER,
                    (cursorX and OAM1_X_MASK) or OAM1_HFLIP,
                    (cursorY + bobY) and OAM0_Y_MASK,
                    cursorSprite,
                    CURSOR_OAM2,
                )
            } else {
                layers.putExt(
                    CURSOR_SPRITE_LAYER,
                    SLOT_CURSOR_X,
                    (cursorY + bobY) and OAM0_Y_MASK,
                    cursorSprite,
                    CURSOR_OAM2,
                )
            }

            state.settleFrames = 0
        } else if (state.settleFrames == SETTLE_FRAMES) {
            state.cursorEnabled = 0
        }

        if (state.staticCursorEnabled != 0) {
            layers.putExt(
                CURSOR_SPRITE_LAYER,
                STATIC_COPY_CURSOR_X,
                state.staticCursorY and OAM0_Y_MASK,
                cursorSprite,
                CURSOR_OAM2,
            )
        }

        if (state.clearStaticCursor != 0) {
            state.staticCursorEnabled = 0
        }

        state.cursorEnabled = 0
        state.clearStaticCursor = 1
    }

    /**
     * Updates the cursor target coordinates and enables drawing for the current frame
     * (`sub_80AB4F4` in the decomp).
     *
     * Writes `targetY = y - 12` (`unk_32`), `targetX = x - 2` (`unk_2e`), `cursorEnabled = 1`
     * (`cursor_en`), and `cursorMode = mode` (`unk_3a`) on the child cursor proc referenced by
     * [saveDrawProc]. In `PC-cap1` only the slot-0 call `(1, 12, 32)` is exercised.
     *
     * Ported from src/savedraw.c: sub_80AB4F4
     */
    public fun setTarget(mode: Int, x: Int, y: Int, saveDrawProc: Proc) {
        val cursorProc = checkNotNull((saveDrawProc.state as SaveDrawParent).drawCursorProc) {
            "SaveDrawProc has no drawCursorProc"
        }
        val state = cursorProc.state as SaveDrawCursorProc
        state.targetY = (y.toShort().toInt() - CURSOR_Y_OFFSET).toShort().toInt()
        state.targetX = (x.toShort().toInt() - CURSOR_X_OFFSET).toShort().toInt()
        state.cursorEnabled = 1
        state.cursorMode = mode and BYTE_MASK
    }

    /**
     * Queues the secondary static copy-source slot cursor (`sub_80AB514` in the decomp): sets
     * `staticCursorY = y` (`unk_37`), `staticCursorEnabled = 1` (`unk_38`), `cursorMode = mode`
     * (`unk_3a`), and clears `clearStaticCursor` (`unk_39`) on the child cursor proc of
     * [saveDrawProc].
     *
     * Transcribed from src/savedraw.c: sub_80AB514 (not verified: no capture runs it; the
     * title menu calls it for the Copy / Erase slot select)
     */
    public fun setStaticCursor(mode: Int, y: Int, saveDrawProc: Proc) {
        val cursorProc = checkNotNull((saveDrawProc.state as SaveDrawParent).drawCursorProc) {
            "SaveDrawProc has no drawCursorProc"
        }
        val state = cursorProc.state as SaveDrawCursorProc
        state.staticCursorY = y and BYTE_MASK
        state.staticCursorEnabled = 1
        state.cursorMode = mode and BYTE_MASK
        state.clearStaticCursor = 0
    }

    /** ROM addresses and OAM/animation constants for [SaveDrawCursor]. */
    public companion object {
        /** ROM address of `Sprite_08A20570` (`src/savedraw.c`). */
        public const val SPRITE_CURSOR_ADDRESS: Int = 0x08A20570

        /** Sprite layer used by `PutSpriteExt(4, ...)` in `SaveDrawCursor_Loop`. */
        public const val CURSOR_SPRITE_LAYER: Int = 4

        /** `OAM2_PAL(3)` passed as `oam2` in `SaveDrawCursor_Loop` (OBJ palette bank 3). */
        public const val CURSOR_OAM2: Int = 0x3000

        /** Fixed screen X for the left-edge save-slot cursor (`unk_3a != 0`). */
        private const val SLOT_CURSOR_X = 4

        /** Fixed screen X for the secondary static cursor (`unk_38 != 0`). */
        private const val STATIC_COPY_CURSOR_X = 6

        /** Glide interpolation limit (`sus_slot < 4`). */
        private const val SETTLE_FRAMES = 4

        /** Horizontal offset subtracted from target `x` when setting `unk_2e` in `sub_80AB4F4`. */
        private const val CURSOR_X_OFFSET = 2

        /** Vertical offset subtracted from target `y` when setting `unk_32` in `sub_80AB4F4`. */
        private const val CURSOR_Y_OFFSET = 12

        /** Right-hand bracket X delta when `unk_3a == 0` (main/extras list). */
        private const val MAIN_CURSOR_RIGHT_OFFSET = 0x9C

        /** Right-hand bracket X delta when `unk_3a != 0`. */
        private const val ALT_CURSOR_RIGHT_OFFSET = 0xB0

        /** Frame-counter right shift (`>> 3`): each bobbing step lasts 8 frames. */
        private const val BOB_FRAME_SHIFT = 3

        /** Index mask (`& 7`) wrapping into the 8-entry [Y_OFFSET_LUT]. */
        private const val BOB_LUT_MASK = 7

        /** Low-byte mask (`u8`) for byte fields (`sus_slot`, `unk_37`, `unk_3a`). */
        private const val BYTE_MASK = 0xFF

        /** 16-bit wrap mask (`u16`) for `unk_2a` and OAM X arithmetic. */
        private const val UINT16_MASK = 0xFFFF

        /** `OAM0_SHAPE_32x32` (`include/ctc.h`). */
        private const val OAM0_SHAPE_32X32 = 0x0000

        /** `OAM1_SIZE_32x32` (`include/ctc.h`). */
        private const val OAM1_SIZE_32X32 = 0x8000

        /** `OAM1_X` 9-bit mask (`include/ctc.h`). */
        private const val OAM1_X_MASK = 0x01FF

        /** `OAM1_HFLIP` horizontal flip bit (`include/ctc.h`). */
        private const val OAM1_HFLIP = 0x1000

        /** `OAM0_Y` 8-bit mask (`include/ctc.h`). */
        private const val OAM0_Y_MASK = 0x00FF

        /** Base OBJ tile index `0x5C` for `Sprite_08A20570` (`OAM2_CHR(0x5C)`). */
        private const val SPRITE_CURSOR_CHR = 0x005C

        /** BG priority 1 attribute (`OAM2_LAYER(1)`, bit 10 of OAM2). */
        private const val OAM2_LAYER_1 = 1 shl 10

        /** `OAM2_CHR(0x5C) + OAM2_LAYER(1)` (`src/savedraw.c: Sprite_08A20570`). */
        private const val SPRITE_CURSOR_OAM2 = SPRITE_CURSOR_CHR or OAM2_LAYER_1

        /** Vertical bobbing offsets (`yOffsetLut` in `SaveDrawCursor_Loop`, 8 frames each). */
        private val Y_OFFSET_LUT = intArrayOf(0, 1, 2, 3, 3, 2, 1, 0)

        /**
         * `Sprite_08A20570` (`src/savedraw.c`): one 32x32 object at tile `0x5C`, priority `1`.
         */
        public val DEFAULT_CURSOR_SPRITE: SpriteObject = SpriteObject(
            SPRITE_CURSOR_ADDRESS,
            shortArrayOf(
                1,
                OAM0_SHAPE_32X32.toShort(),
                OAM1_SIZE_32X32.toShort(),
                SPRITE_CURSOR_OAM2.toShort(),
            ),
        )
    }
}
