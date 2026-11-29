package fe8.game.bm

import fe8.game.RomView
import gbafe.core.math.Interpolate

/**
 * `ProcScr_EkrBaseKaiten` (`src/banim-ekrbattleintro.c`): `NewEkrBaseKaiten` and
 * `EkrBaseKaitenMain`. Animates the rotating battle base sprite from the map battle centre toward
 * screen `(0x78, 0x68)` on entry (`type == 0`) or back (`type != 0`).
 *
 * The proc is modelled by its script cursor ([cursor], `PROC_NAME` being 1 so `EkrBaseKaitenMain`
 * is cursor 2), current repeat callback ([callback], null after `Proc_Break`), [ended] once
 * `PROC_END` runs, `ProcEkrBaseKaiten` fields, and [animX]/[animY].
 *
 * @property rom ROM containing `Imgs_085B9B84`, `AnimScrs_085B9BC4`, `AnimScrs_085B9C24`, and
 *   `gUnknown_085B9C84`.
 * @property env globals read by [start].
 * @property hooks blend, VRAM/palette, and anim side effects.
 */
public class EkrBaseKaiten(
    private val rom: RomView,
    private val env: Env,
    private val hooks: Hooks = object : Hooks {},
) {
    /** Globals read by [start]. */
    public interface Env {
        /** `gEkrBmLocation[4]` (s16): x, y of the left unit, then of the right unit, in tiles. */
        public val bmLocation: IntArray

        /** `gEkrDistanceType` (s16). */
        public val distanceType: Int get() = EKR_DISTANCE_CLOSE
    }

    /** Effects whose results live in LCD blend registers, VRAM, palettes, or `sAnimPool`. */
    public interface Hooks {
        /** `SetBlendConfig(effect, a, b, y)`. */
        public fun setBlendConfig(effect: Int, a: Int, b: Int, y: Int) {}

        /** `SetBlendTargetA(bg0, bg1, bg2, bg3, obj)`. */
        public fun setBlendTargetA(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int) {}

        /** `SetBlendTargetB(bg0, bg1, bg2, bg3, obj)`. */
        public fun setBlendTargetB(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int) {}

        /** `gLCDControlBuffer.bldcnt.target2_bd_on = on`. */
        public fun setBlendTarget2Backdrop(on: Int) {}

        /** `LZ77UnCompVram(src, dst)`. */
        public fun lz77UnCompVram(src: Int, dst: Int) {}

        /** `CpuFastCopy(src, PAL_OBJ(palBank), words)`. */
        public fun cpuFastCopyPalette(src: Int, palBank: Int, words: Int) {}

        /** `EnablePaletteSync()`. */
        public fun enablePaletteSync() {}

        /**
         * `AnimCreate(script, displayPriority)` with `oam2Base`, `oamBase |= oamBaseFlag`, and
         * initial position `(x, y)`.
         */
        public fun animCreate(
            script: Int,
            displayPriority: Int,
            oam2Base: Int,
            oamBaseFlag: Int,
            x: Int,
            y: Int,
        ) {}

        /** Updates `proc->anim->xPosition` and `proc->anim->yPosition`. */
        public fun setAnimPosition(x: Int, y: Int) {}

        /** `AnimDelete(proc->anim)`. */
        public fun animDelete() {}
    }

    /** Repeat callbacks of `ProcScr_EkrBaseKaiten`; [cursor] is after reading it. */
    public enum class Callback(internal val cursor: Int) {
        /** `EkrBaseKaitenMain`. */
        MAIN(2),
    }

    /** `ProcEkrBaseKaiten.type` (+0x44). */
    public var type: Int = 0

    /** `ProcEkrBaseKaiten.unk29` (+0x29). */
    public var unk29: Int = 0

    /** `ProcEkrBaseKaiten.timer` (+0x2C, s16). */
    public var timer: Int = 0

    /** `ProcEkrBaseKaiten.terminator` (+0x2E, s16). */
    public var terminator: Int = 0

    /** `ProcEkrBaseKaiten.x1` (+0x32, s16). */
    public var x1: Int = 0

    /** `ProcEkrBaseKaiten.x2` (+0x34, s16). */
    public var x2: Int = 0

    /** `ProcEkrBaseKaiten.unk36` (+0x36, s16). */
    public var unk36: Int = 0

    /** `ProcEkrBaseKaiten.y1` (+0x3A, s16). */
    public var y1: Int = 0

    /** `ProcEkrBaseKaiten.y2` (+0x3C, s16). */
    public var y2: Int = 0

    /** `ProcEkrBaseKaiten.unk3E` (+0x3E, s16). */
    public var unk3E: Int = 0

    /** `ProcEkrBaseKaiten.unk60` (+0x60): ROM address of the angle table row. */
    public var unk60: Int = 0

    /** `proc->anim->xPosition` (s16). */
    public var animX: Int = 0

    /** `proc->anim->yPosition` (s16). */
    public var animY: Int = 0

    /** `proc_scrCur` in commands (`PROC_NAME` is 1); stays on the command that broke. */
    public var cursor: Int = 0
        private set

    /** `proc_repeatFunc`; null after `Proc_Break` or before [start]. */
    public var callback: Callback? = null
        private set

    /** True once `PROC_END` has run: the proc is gone. */
    public var ended: Boolean = false
        private set

    /**
     * Partially ported from src/banim-ekrbattleintro.c: NewEkrBaseKaiten (verified:
     * `EKR_DISTANCE_CLOSE`, `type == 0`, and `bmLocation`-derived `mode` 4 and 6 in both windows;
     * not verified: `FAR`, `FARFAR`, `MONOCOMBAT`, `PROMOTION`, `type != 0`, and `mode` 0, 1, 2,
     * 3, 5, 7)
     *
     * Configures blending, selects the directional base-rotation graphics and script from
     * `gEkrBmLocation`, decompresses to `OBJ_VRAM0`, and creates the anim and proc state for
     * `EKR_DISTANCE_CLOSE` / `EKR_DISTANCE_PROMOTION`. Other distances fail loudly.
     */
    public fun start(identifier: Int) {
        type = identifier
        unk29 = 0
        timer = 0
        terminator = 0
        x1 = 0
        x2 = 0
        unk36 = 0
        y1 = 0
        y2 = 0
        unk3E = 0
        unk60 = 0
        animX = 0
        animY = 0
        ended = false

        hooks.setBlendConfig(0, 10, 6, 0)
        hooks.setBlendTargetA(0, 0, 0, 0, 0)
        hooks.setBlendTargetB(0, 0, 1, 1, 0)
        hooks.setBlendTarget2Backdrop(1)

        val loc = env.bmLocation
        val mode = when {
            loc[0] == loc[2] -> if (loc[1] >= loc[3]) 6 else 2
            loc[1] == loc[3] -> if (loc[0] < loc[2]) 0 else 4
            loc[0] < loc[2] -> if (loc[1] >= loc[3]) 7 else 1
            loc[1] >= loc[3] -> 5
            else -> 3
        }

        if (env.distanceType != EKR_DISTANCE_CLOSE && env.distanceType != EKR_DISTANCE_PROMOTION) {
            TODO("NewEkrBaseKaiten: distanceType ${env.distanceType} is not ported")
        }

        val imgSrc = rom.u32(IMGS_CLOSE + mode * 4)
        hooks.lz77UnCompVram(imgSrc, OBJ_VRAM0)
        hooks.cpuFastCopyPalette(PAL_080DC85C, PAL_OBJ_4, 4)
        hooks.enablePaletteSync()

        terminator = TERMINATOR
        x1 = ((loc[0] + loc[2]) * 8 + 8).toShort().toInt()
        y1 = ((loc[1] + loc[3]) * 8 + 8).toShort().toInt()
        x2 = TARGET_X
        y2 = TARGET_Y

        val scrsAddr = if (type == 0) ANIM_SCRS_CLOSE_IN else ANIM_SCRS_CLOSE_OUT
        val animScript = rom.u32(scrsAddr + mode * 4)
        animX = if (type == 0) x1 else x2
        animY = if (type == 0) y1 else y2
        unk60 = rom.u32(UNK60_CLOSE + mode * 4)

        cursor = Callback.MAIN.cursor
        callback = Callback.MAIN
        hooks.animCreate(animScript, ANIM_PRIORITY, ANIM_OAM2_BASE, ANIM_OAM_BASE_FLAG, animX, animY)
    }

    /** One proc run of `ProcScr_EkrBaseKaiten`. */
    public fun runStep() {
        check(!ended) { "proc ended" }
        if (callback == null) {
            ended = true
            return
        }
        main()
    }

    /**
     * Partially ported from src/banim-ekrbattleintro.c: EkrBaseKaitenMain (verified:
     * `timer >= terminator` `AnimDelete` / `Proc_Break` and `type == 0` interpolation in both
     * windows; not verified: `type != 0` reverse interpolation)
     */
    private fun main() {
        if (timer >= terminator) {
            hooks.animDelete()
            callback = null
            return
        }
        val fromX = if (type == 0) x1 else x2
        val toX = if (type == 0) x2 else x1
        val fromY = if (type == 0) y1 else y2
        val toY = if (type == 0) y2 else y1
        animX = Interpolate.interpolate(Interpolate.LINEAR, fromX, toX, timer, terminator)
            .toShort().toInt()
        animY = Interpolate.interpolate(Interpolate.LINEAR, fromY, toY, timer, terminator)
            .toShort().toInt()
        hooks.setAnimPosition(animX, animY)
        timer++
    }

    /** Constants and ROM table addresses from `src/banim-ekrbattleintro.c` and `ekrbattle.h`. */
    public companion object {
        /** `EKR_DISTANCE_CLOSE`. */
        public const val EKR_DISTANCE_CLOSE: Int = 0

        /** `EKR_DISTANCE_PROMOTION`. */
        public const val EKR_DISTANCE_PROMOTION: Int = 4

        /** `OBJ_VRAM0`. */
        public const val OBJ_VRAM0: Int = 0x06010000

        /** `PAL_OBJ(4)` bank index. */
        public const val PAL_OBJ_4: Int = 4

        /** `Pal_080DC85C` ROM address. */
        public const val PAL_080DC85C: Int = 0x080DC85C

        private const val IMGS_CLOSE = 0x085B9B84
        private const val ANIM_SCRS_CLOSE_IN = 0x085B9BC4
        private const val ANIM_SCRS_CLOSE_OUT = 0x085B9C24
        private const val UNK60_CLOSE = 0x085B9C84
        private const val TERMINATOR = 0xB
        private const val TARGET_X = 0x78
        private const val TARGET_Y = 0x68
        private const val ANIM_PRIORITY = 0x64
        private const val ANIM_OAM2_BASE = 0x4800
        private const val ANIM_OAM_BASE_FLAG = 0x400
    }
}

/**
 * `ProcScr_ekrUnitKakudai` (`src/banim-ekrbattleintro.c`): `NewEkrUnitKakudai`,
 * `UnitKakudaiPrepareAnimScript`, `UnitKakudaiMain`, and `UnitKakudaiEndNop`. Zooms the standing
 * unit sprites between their map tile centres and their battle screen positions.
 *
 * The proc is modelled by its script cursor ([cursor], `PROC_NAME` being 1 so
 * `UnitKakudaiPrepareAnimScript` is 2, `UnitKakudaiMain` is 3, `UnitKakudaiEndNop` is 4), current
 * repeat callback ([callback], null after `Proc_Break`), [ended] once `PROC_END` runs, and the
 * `ProcUnitKakudai` fields.
 *
 * @property rom ROM containing `BanimDefaultModeConfig`, `BanimDefaultStandingTypes`,
 *   `BanimTypesPosLeft`, `BanimTypesPosRight`, and `BanimLeftDefaultPos`.
 * @property env globals and animation table lookups read by [start] and `UnitKakudaiPrepareAnimScript`.
 * @property hooks frame, palette, LZ77, DMA, rot-scale, and display side effects.
 */
public class EkrUnitKakudai(
    private val rom: RomView,
    private val env: Env,
    private val hooks: Hooks = object : Hooks {},
) {
    /** Globals and animation data read by `NewEkrUnitKakudai` and `UnitKakudaiPrepareAnimScript`. */
    public interface Env {
        /** `gEkrBmLocation[4]` (s16): x, y of the left unit, then of the right unit, in tiles. */
        public val bmLocation: IntArray

        /** `gEkrDistanceType` (s16). */
        public val distanceType: Int get() = EKR_DISTANCE_CLOSE

        /** `gBanimValid[2]`: whether the left and right battle animations are valid. */
        public val banimValid: BooleanArray get() = booleanArrayOf(true, true)

        /** `GetBanimDragonStatusType()`. */
        public val dragonStatusType: Int get() = EKRDRGON_TYPE_NORMAL

        /** `gEkrInitPosReal`: `POS_L` (0) or `POS_R` (1). */
        public val initPosReal: Int get() = POS_R

        /** `gEkrBattleEndFlag`. */
        public val battleEndFlag: Int get() = 0

        /** Whether `gAnims[slot]` is non-null (`0..3`). */
        public fun hasAnim(slot: Int): Boolean = false

        /** `gpEkrBattleUnitLeft->unit.statusIndex`. */
        public val leftStatusIndex: Int get() = 0

        /** `gpEkrBattleUnitRight->unit.statusIndex`. */
        public val rightStatusIndex: Int get() = 0

        /** `gBattleStats.config`. */
        public val battleStatsConfig: Int get() = 0

        /** `gBanimForceUnitChgDebug[2]` (GBA ROM pointer, 0 for NULL). */
        public val forceUnitChgDebug: IntArray get() = intArrayOf(0, 0)

        /** Base GBA address of `gBanimOaml` (`side == 0`) or `gBanimOamr2` (`side == 1`). */
        public fun oamPoolBase(side: Int): Int = 0

        /** `gpBanimModesLeft[frontMode]` (`side == 0`) or `gpBanimModesRight[frontMode]`. */
        public fun banimModeOffset(side: Int, frontMode: Int): Int = 0

        /** `((struct BanimModeData *)(gBanimScrLeft/Right + modeOffset))->img` ROM address. */
        public fun banimModeImg(side: Int, modeOffset: Int): Int = 0

        /** `((struct BanimModeData *)(gBanimScrLeft/Right + modeOffset))->unk2` OAM byte offset. */
        public fun banimModeOamOffset(side: Int, modeOffset: Int): Int = 0
    }

    /** Side effects of `UnitKakudaiPrepareAnimScript` and `UnitKakudaiMain`. */
    public interface Hooks {
        /** `UpdateBanimFrame()`. */
        public fun updateBanimFrame() {}

        /** `EndEfxStatusUnits(gAnims[animSlot])`. */
        public fun endEfxStatusUnits(animSlot: Int) {}

        /** `DeleteEach6C_efxStatusUnit()`. */
        public fun deleteEachEfxStatusUnit() {}

        /** `EfxPalModifyPetrifyEffect(gPaletteBuffer, line, length)`. */
        public fun efxPalModifyPetrifyEffect(line: Int, length: Int) {}

        /**
         * `LZ77UnCompWram(src, dst)`, where [target] is one of [SHEET_LEFT], [SHEET_RIGHT],
         * [DEBUG_SHEET_LEFT], or [DEBUG_SHEET_RIGHT].
         */
        public fun lz77UnCompWram(target: Int, src: Int) {}

        /** `RegisterDataMove(gBanimLeftImgSheetBuf, OBJ_VRAM1, 0x4000)`. */
        public fun registerDataMove(dstVram: Int, size: Int) {}

        /** `BanimUpdateSpriteRotScale(oamPtr, sprite_data, xScale, yScale, affineSlot)`. */
        public fun banimUpdateSpriteRotScale(
            oamPtr: Int,
            xScale: Int,
            yScale: Int,
            affineSlot: Int,
        ) {}

        /** `AnimDisplay(anim)` with `(x, y, state2, oam2Base, oamBase)`. */
        public fun animDisplay(x: Int, y: Int, state2: Int, oam2Base: Int, oamBase: Int) {}
    }

    /** Repeat callbacks of `ProcScr_ekrUnitKakudai`; [cursor] is after reading it. */
    public enum class Callback(internal val cursor: Int) {
        /** `UnitKakudaiPrepareAnimScript`. */
        PREPARE_ANIM_SCRIPT(2),

        /** `UnitKakudaiMain`. */
        MAIN(3),

        /** `UnitKakudaiEndNop`. */
        END_NOP(4),
    }

    /** `ProcUnitKakudai.type` (+0x44). */
    public var type: Int = 0

    /** `ProcUnitKakudai.timer` (+0x2C, s16). */
    public var timer: Int = 0

    /** `ProcUnitKakudai.terminator` (+0x2E, s16). */
    public var terminator: Int = 0

    /** `ProcUnitKakudai.x1` (+0x32, s16). */
    public var x1: Int = 0

    /** `ProcUnitKakudai.x2` (+0x34, s16). */
    public var x2: Int = 0

    /** `ProcUnitKakudai.left_pos` (+0x36, s16). */
    public var leftPos: Int = 0

    /** `ProcUnitKakudai.right_pos` (+0x38, s16). */
    public var rightPos: Int = 0

    /** `ProcUnitKakudai.y1` (+0x3A, s16). */
    public var y1: Int = 0

    /** `ProcUnitKakudai.y2` (+0x3C, s16). */
    public var y2: Int = 0

    /** `ProcUnitKakudai.valid_l` (+0x4C, u32). */
    public var validL: Int = 0

    /** `ProcUnitKakudai.valid_r` (+0x50, u32). */
    public var validR: Int = 0

    /** `ProcUnitKakudai.pOaml` (+0x54). */
    public var pOaml: Int = 0

    /** `ProcUnitKakudai.pOamr` (+0x58). */
    public var pOamr: Int = 0

    /** `proc_scrCur` in commands (`PROC_NAME` is 1); stays on the command that broke. */
    public var cursor: Int = 0
        private set

    /** `proc_repeatFunc`; null after `Proc_Break` or before [start]. */
    public var callback: Callback? = null
        private set

    /** True once `PROC_END` has run: the proc is gone. */
    public var ended: Boolean = false
        private set

    /**
     * Partially ported from src/banim-ekrbattleintro.c: NewEkrUnitKakudai (verified:
     * `EKR_DISTANCE_CLOSE` with `gBanimValid == [true, true]` and `EKRDRGON_TYPE_NORMAL` in both
     * windows; not verified: `FAR`, `FARFAR`, `MONOCOMBAT`, `PROMOTION`, invalid sides, and
     * non-normal dragon status)
     *
     * Starts `ProcScr_ekrUnitKakudai` at `UnitKakudaiPrepareAnimScript` (cursor 2) and sets
     * [type], [validL], and [validR].
     */
    public fun start(identifier: Int) {
        type = identifier
        validL = 0
        validR = 0
        timer = 0
        terminator = 0
        x1 = 0
        x2 = 0
        leftPos = 0
        rightPos = 0
        y1 = 0
        y2 = 0
        pOaml = 0
        pOamr = 0
        ended = false
        cursor = Callback.PREPARE_ANIM_SCRIPT.cursor
        callback = Callback.PREPARE_ANIM_SCRIPT

        when (env.distanceType) {
            EKR_DISTANCE_CLOSE, EKR_DISTANCE_FAR, EKR_DISTANCE_FARFAR, EKR_DISTANCE_MONOCOMBAT -> {
                if (env.banimValid[POS_L] && env.dragonStatusType == EKRDRGON_TYPE_NORMAL) {
                    validL = 1
                }
                if (env.banimValid[POS_R]) {
                    validR = 1
                }
            }
            EKR_DISTANCE_PROMOTION -> {
                if (identifier == 0) {
                    validL = 0
                    validR = 1
                } else {
                    validL = 1
                    validR = 0
                }
            }
        }
    }

    /**
     * One proc run of `ProcScr_ekrUnitKakudai`: when the previous callback broke, the next repeat
     * command is read first and called in the same step.
     */
    public fun runStep() {
        check(!ended) { "proc ended" }
        if (callback == null) {
            val next = Callback.entries.firstOrNull { it.cursor == cursor + 1 }
            if (next == null) {
                ended = true
                return
            }
            cursor = next.cursor
            callback = next
        }
        when (callback) {
            Callback.PREPARE_ANIM_SCRIPT -> prepareAnimScript()
            Callback.MAIN -> main()
            Callback.END_NOP -> endNop()
            null -> Unit
        }
    }

    /**
     * Partially ported from src/banim-ekrbattleintro.c: UnitKakudaiPrepareAnimScript (verified:
     * `EKR_DISTANCE_CLOSE`, `type == 0`, `gEkrBattleEndFlag == 0` in the attack run, `!= 0` with
     * `gAnims[0]`/`gAnims[2]` absent and `DeleteEach6C_efxStatusUnit` in the battle run,
     * non-petrify/non-refresh, `gBanimValid == [true, true]`, `gBanimForceUnitChgDebug == [0, 0]`,
     * and `gEkrInitPosReal == POS_R`; not verified: non-CLOSE distances, `EndEfxStatusUnits` with
     * non-null `gAnims[2]`/`gAnims[0]`, petrify/REFRESH palettes, invalid sides,
     * `gBanimForceUnitChgDebug != 0`, `gEkrInitPosReal == POS_L`, and non-zero
     * `BanimLeftDefaultPos`)
     */
    private fun prepareAnimScript() {
        val standingType = rom.u8(BANIM_DEFAULT_STANDING_TYPES + env.distanceType)
        val frontMode = rom.u8(BANIM_DEFAULT_MODE_CONFIG + standingType * 4)

        hooks.updateBanimFrame()

        if (env.battleEndFlag != 0) {
            if (env.hasAnim(2)) hooks.endEfxStatusUnits(2)
            if (env.hasAnim(0)) hooks.endEfxStatusUnits(0)
            hooks.deleteEachEfxStatusUnit()
        }
        if (env.rightStatusIndex == UNIT_STATUS_PETRIFY || env.rightStatusIndex == UNIT_STATUS_13) {
            hooks.efxPalModifyPetrifyEffect(0x19, 1)
        }
        if (env.leftStatusIndex == UNIT_STATUS_PETRIFY || env.leftStatusIndex == UNIT_STATUS_13) {
            hooks.efxPalModifyPetrifyEffect(0x17, 1)
        }
        if (type == 0 && (env.battleStatsConfig and BATTLE_CONFIG_REFRESH) != 0) {
            hooks.efxPalModifyPetrifyEffect(0x17, 1)
        }

        if (env.banimValid[POS_L]) {
            val modeOff = env.banimModeOffset(POS_L, frontMode)
            pOaml = env.oamPoolBase(POS_L) + env.banimModeOamOffset(POS_L, modeOff)
            hooks.lz77UnCompWram(SHEET_LEFT, env.banimModeImg(POS_L, modeOff))
        }
        if (env.banimValid[POS_R]) {
            val modeOff = env.banimModeOffset(POS_R, frontMode)
            pOamr = env.oamPoolBase(POS_R) + env.banimModeOamOffset(POS_R, modeOff)
            hooks.lz77UnCompWram(SHEET_RIGHT, env.banimModeImg(POS_R, modeOff))
        }
        if (env.forceUnitChgDebug[POS_L] != 0) {
            hooks.lz77UnCompWram(DEBUG_SHEET_LEFT, env.forceUnitChgDebug[POS_L])
        }
        if (env.forceUnitChgDebug[POS_R] != 0) {
            hooks.lz77UnCompWram(DEBUG_SHEET_RIGHT, env.forceUnitChgDebug[POS_R])
        }

        hooks.registerDataMove(OBJ_VRAM1, SHEET_DMA_SIZE)

        timer = 0
        terminator = TERMINATOR

        val loc = env.bmLocation
        x1 = (loc[0] * 0x10 + 8).toShort().toInt()
        y1 = (loc[1] * 0x10 + 8).toShort().toInt()
        x2 = (loc[2] * 0x10 + 8).toShort().toInt()
        y2 = (loc[3] * 0x10 + 8).toShort().toInt()
        leftPos = rom.u8(BANIM_TYPES_POS_LEFT + env.distanceType).toShort().toInt()
        rightPos = rom.u8(BANIM_TYPES_POS_RIGHT + env.distanceType).toShort().toInt()

        val defaultPos = rom.u16(BANIM_LEFT_DEFAULT_POS + 2 * env.distanceType)
        if (env.initPosReal == POS_L) {
            rightPos = (rightPos + defaultPos).toShort().toInt()
        } else {
            leftPos = (leftPos - defaultPos).toShort().toInt()
        }

        callback = null
    }

    /**
     * Partially ported from src/banim-ekrbattleintro.c: UnitKakudaiMain (verified:
     * `timer >= terminator` `Proc_Break` and `type == 0` zoom `0x250 -> 0x100` with both sides
     * valid in both windows; not verified: `type != 0` and single-side `valid == 0` arms)
     */
    private fun main() {
        if (timer >= terminator) {
            callback = null
            return
        }
        timer++

        val scale = if (type == 0) {
            Interpolate.interpolate(Interpolate.LINEAR, ZOOM_START, ZOOM_END, timer, terminator)
        } else {
            Interpolate.interpolate(Interpolate.LINEAR, ZOOM_END, ZOOM_START, timer, terminator)
        } and 0xFFFF

        if (validL == 1) {
            val fromX = if (type == 0) x1 else leftPos
            val toX = if (type == 0) leftPos else x1
            val fromY = if (type == 0) y1 else TARGET_UNIT_Y
            val toY = if (type == 0) TARGET_UNIT_Y else y1
            displaySideZoom(pOaml, fromX, toX, fromY, toY, scale, 0, OAM2_LEFT)
        }
        if (validR == 1) {
            val fromX = if (type == 0) x2 else rightPos
            val toX = if (type == 0) rightPos else x2
            val fromY = if (type == 0) y2 else TARGET_UNIT_Y
            val toY = if (type == 0) TARGET_UNIT_Y else y2
            displaySideZoom(pOamr, fromX, toX, fromY, toY, scale, 1, OAM2_RIGHT)
        }
    }

    private fun displaySideZoom(
        oamPtr: Int,
        startX: Int,
        endX: Int,
        startY: Int,
        endY: Int,
        scale: Int,
        affineSlot: Int,
        oam2Base: Int,
    ) {
        hooks.banimUpdateSpriteRotScale(oamPtr, scale, scale, affineSlot)
        val x = Interpolate.interpolate(Interpolate.LINEAR, startX, endX, timer, terminator)
            .toShort().toInt()
        val y = Interpolate.interpolate(Interpolate.LINEAR, startY, endY, timer, terminator)
            .toShort().toInt()
        hooks.animDisplay(x, y, ANIM_STATE2_ZOOM, oam2Base, 0)
    }

    /** Ported from src/banim-ekrbattleintro.c: UnitKakudaiEndNop */
    private fun endNop() {
        callback = null
    }

    /** Constants and ROM table addresses from `banim-ekrbattleintro.c`, `ekrbattle.h`, `bmunit.h`. */
    public companion object {
        /** `POS_L`. */
        public const val POS_L: Int = 0

        /** `POS_R`. */
        public const val POS_R: Int = 1

        /** `EKR_DISTANCE_CLOSE`. */
        public const val EKR_DISTANCE_CLOSE: Int = 0

        /** `EKR_DISTANCE_FAR`. */
        public const val EKR_DISTANCE_FAR: Int = 1

        /** `EKR_DISTANCE_FARFAR`. */
        public const val EKR_DISTANCE_FARFAR: Int = 2

        /** `EKR_DISTANCE_MONOCOMBAT`. */
        public const val EKR_DISTANCE_MONOCOMBAT: Int = 3

        /** `EKR_DISTANCE_PROMOTION`. */
        public const val EKR_DISTANCE_PROMOTION: Int = 4

        /** `EKRDRGON_TYPE_NORMAL`. */
        public const val EKRDRGON_TYPE_NORMAL: Int = 0

        /** `OBJ_VRAM1`. */
        public const val OBJ_VRAM1: Int = 0x06014000

        /** Size in bytes of the combined image sheet DMA copy (`0x4000`). */
        public const val SHEET_DMA_SIZE: Int = 0x4000

        /** `LZ77UnCompWram` target id for `gBanimLeftImgSheetBuf`. */
        public const val SHEET_LEFT: Int = 0

        /** `LZ77UnCompWram` target id for `gBanimRightImgSheetBuf`. */
        public const val SHEET_RIGHT: Int = 1

        /** `LZ77UnCompWram` target id for `gEkrKakudaiSomeBufLeft`. */
        public const val DEBUG_SHEET_LEFT: Int = 2

        /** `LZ77UnCompWram` target id for `gEkrKakudaiSomeBufRight`. */
        public const val DEBUG_SHEET_RIGHT: Int = 3

        private const val BANIM_DEFAULT_MODE_CONFIG = 0x080DAEF0
        private const val BANIM_DEFAULT_STANDING_TYPES = 0x080DAF18
        private const val BANIM_TYPES_POS_LEFT = 0x080DAF1D
        private const val BANIM_TYPES_POS_RIGHT = 0x080DAF22
        private const val BANIM_LEFT_DEFAULT_POS = 0x080DAF28

        private const val UNIT_STATUS_PETRIFY = 11
        private const val UNIT_STATUS_13 = 13
        private const val BATTLE_CONFIG_REFRESH = 1 shl 6

        private const val TERMINATOR = 0xB
        private const val ZOOM_START = 0x250
        private const val ZOOM_END = 0x100
        private const val TARGET_UNIT_Y = 0x58
        private const val ANIM_STATE2_ZOOM = 0x400
        private const val OAM2_LEFT = 0x7200
        private const val OAM2_RIGHT = 0x9300
    }
}
