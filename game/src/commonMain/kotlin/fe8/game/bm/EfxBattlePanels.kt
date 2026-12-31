package fe8.game.bm

import fe8.game.RomView
import gbafe.anim.Anim

/**
 * Control state, lifecycle, and palette/icon effect hooks for `ProcScr_efxWeaponIcon`
 * (`src/banim-efxflashobj.c`: `NewEfxWeaponIcon`, `sub_8054F10`, `sub_8054F78`,
 * `EndProcEfxWeaponIcon`), `ProcScr_efxHPBarColorChange` (`src/banim-efxflashunit.c`:
 * `NewEfxHpBarColorChange`, `EfxHPBarColorChangeMain`, `EndEfxHPBarColorChange`), and
 * `EfxAdvanceFrameLut` (`src/banim-ekrutils.c`).
 *
 * All frame LUT entries (`gFrameLut_EfxWeaponIcon`, `gFrameLut_EfxHPBarColorChange1`,
 * `gFrameLut_EfxHPBarColorChange2`) are read dynamically as signed 16-bit halfwords from [rom].
 * Unused disable/enable setters (`DisableEfxWeaponIcon`, `EnableEfxWeaponIcon`,
 * `DisableEfxHpBarColorChange`, `EnableEfxHpBarColorChange`) are omitted until a capture exercises
 * them.
 *
 * @property rom ROM image providing `gFrameLut_Efx*` tables.
 * @property env globals read by [newEfxHpBarColorChange] and [efxHpBarColorChangeMain].
 * @property hooks palette, icon, split-color, and sync side effects.
 */
public class EfxBattlePanels(
    private val rom: RomView,
    private val env: Env = object : Env {},
    private val hooks: Hooks = object : Hooks {},
) {
    /** Globals read by [newEfxHpBarColorChange] and [efxHpBarColorChangeMain]. */
    public interface Env {
        /** `gBanimFactionPal[2]` (`s16`, indexed by `POS_L = 0` and `POS_R = 1`). */
        public val factionPal: IntArray get() = IntArray(2)

        /** `gEkrGaugeHp[2]` (`s16`, indexed by `EKR_POS_L = 0` and `EKR_POS_R = 1`). */
        public val gaugeHp: IntArray get() = IntArray(2)
    }

    /**
     * Split RGB color scratch buffers (`gEfxSplitedColorBufA..F`) filled by
     * [newEfxHpBarColorChange] and decoded by [efxHpBarColorChangeMain].
     */
    public enum class SplitedColorBuf {
        /** `gEfxSplitedColorBufA` (`u8[48]`, left base HP-bar RGB). */
        A,

        /** `gEfxSplitedColorBufB` (`u8[48]`, left target flash HP-bar RGB). */
        B,

        /** `gEfxSplitedColorBufC` (`s16[48]`, left Q8 per-channel step deltas). */
        C,

        /** `gEfxSplitedColorBufD` (`u8[48]`, right base HP-bar RGB). */
        D,

        /** `gEfxSplitedColorBufE` (`u8[48]`, right target flash HP-bar RGB). */
        E,

        /** `gEfxSplitedColorBufF` (`s16[48]`, right Q8 per-channel step deltas). */
        F,
    }

    /**
     * Palette, icon, split-color, and sync side effects of [newEfxWeaponIcon], [sub8054F10],
     * [sub8054F78], [newEfxHpBarColorChange], and [efxHpBarColorChangeMain].
     */
    public interface Hooks {
        /** `ResetIconGraphics_()`. */
        public fun resetIconGraphics() {}

        /** `LoadIconPalette(index, dest)`. */
        public fun loadIconPalette(index: Int, dest: Int) {}

        /**
         * `EfxPalWhiteInOut(PAL_BG(0), line, length, ref)` where [palLineBase] is `0` for
         * `PAL_BG(0)` (`gPaletteBuffer`).
         */
        public fun efxPalWhiteInOut(palLineBase: Int, line: Int, length: Int, ref: Int) {}

        /** `EnablePaletteSync()`. */
        public fun enablePaletteSync() {}

        /**
         * `EfxSplitColor(pal, dst, length)` where [palAddr] is the GBA ROM palette address
         * (`gUnknown_08802B04 + factionPal * 0x10` or `gUnknown_08802BC4 + factionPal * 0x10`
         * in `u16` elements, i.e., `base + factionPal * 0x20` bytes).
         */
        public fun efxSplitColor(palAddr: Int, dst: SplitedColorBuf, length: Int) {}

        /** `sub_8071574(src1, src2, pal, length, ref)`. */
        public fun sub8071574(
            src1: SplitedColorBuf,
            src2: SplitedColorBuf,
            pal: SplitedColorBuf,
            length: Int,
            ref: Int,
        ) {}

        /**
         * `EfxDecodeSplitedPalette(PAL_OBJ(palBank), src1, src2, src3, length, ref, unk)` where
         * [palBank] is `OBPAL_EFXHPBAR_L` (`11`) or `OBPAL_EFXHPBAR_R` (`12`).
         */
        public fun efxDecodeSplitedPalette(
            palBank: Int,
            src1: SplitedColorBuf,
            src2: SplitedColorBuf,
            src3: SplitedColorBuf,
            length: Int,
            ref: Int,
            unk: Int,
        ) {}

        /**
         * `CpuFastCopy(src, PAL_OBJ(palBank), size)` where [srcAddr] is the GBA ROM palette
         * address (`gPalEfxHpBarPurple + proc->unk58 * 0x10` in `u16` elements, i.e.,
         * `ROM_PAL_HP_BAR_PURPLE + proc->unk58 * 0x20` bytes) and [palBank] is
         * `OBPAL_EFXHPBAR_L` (`11`) or `OBPAL_EFXHPBAR_R` (`12`).
         */
        public fun cpuFastCopy(srcAddr: Int, palBank: Int, size: Int) {}
    }

    /** Repeat callbacks of `ProcScr_efxWeaponIcon`; [cursor] is `proc_scrCur` after reading it. */
    public enum class WeaponIconCallback(internal val cursor: Int) {
        /** `sub_8054F10`. */
        MAIN(4),
    }

    /** End callbacks of `ProcScr_efxWeaponIcon` (`PROC_SET_END_CB`). */
    public enum class WeaponIconEndCallback {
        /** `sub_8054F78`. */
        RESTORE,
    }

    /**
     * Repeat callbacks of `ProcScr_efxHPBarColorChange`; [cursor] is `proc_scrCur` after reading
     * it.
     */
    public enum class HpBarColorChangeCallback(internal val cursor: Int) {
        /** `EfxHPBarColorChangeMain`. */
        MAIN(3),
    }

    /** Mutable `(timer, frame)` cursor passed by pointer to [efxAdvanceFrameLut]. */
    public class FrameLutCursor {
        /** `s16` countdown timer before reading the next LUT entry (`*ptime`). */
        public var timer: Int = 0

        /** `s16` current pair index in the LUT (`*pcount`). */
        public var frame: Int = 0
    }

    /**
     * `struct ProcEfxWeaponIcon` (`include/efxbattle.h`).
     *
     * Verified layout offsets: `timer` `+0x2C`, `frame` `+0x44`, `frame_lut` `+0x48`,
     * `unk4C` `+0x4C`, `invalid` `+0x50`, `eff1` `+0x54`, `eff2` `+0x58`.
     */
    public class ProcEfxWeaponIcon {
        /** Whether this proc instance is currently live (`Proc_Start` .. `Proc_End`). */
        public var active: Boolean = false
            internal set

        /** Whether `Proc_End` has completed for this proc instance. */
        public var ended: Boolean = false
            internal set

        /** `proc_scrCur` in commands (`NAME 0`, `MARK 1`, `SET_END_CB 2`, `REPEAT 3` -> `4`). */
        public var cursor: Int = 0
            internal set

        /** `proc_idleCb`; [WeaponIconCallback.MAIN] while live, `null` after `Proc_End`. */
        public var callback: WeaponIconCallback? = null
            internal set

        /**
         * `proc_endCb`; [WeaponIconEndCallback.RESTORE] (`sub_8054F78`) set by
         * `PROC_SET_END_CB`.
         */
        public var endCallback: WeaponIconEndCallback? = null
            internal set

        /** Reusable `(timer, frame)` cursor for [efxAdvanceFrameLut]. */
        public val lutCursor: FrameLutCursor = FrameLutCursor()

        /** `ProcEfxWeaponIcon.timer` (`s16`, offset `+0x2C`). */
        public var timer: Int
            get() = lutCursor.timer
            set(value) {
                lutCursor.timer = value
            }

        /** `ProcEfxWeaponIcon.frame` (`u32`, offset `+0x44`, accessed as `(s16 *)&proc->frame`). */
        public var frame: Int
            get() = lutCursor.frame
            set(value) {
                lutCursor.frame = value
            }

        /** `ProcEfxWeaponIcon.frame_lut` (offset `+0x48`; ROM address `0x080DAD0A`). */
        public var frameLut: Int = 0

        /** `ProcEfxWeaponIcon.unk4C` (`u32`, offset `+0x4C`; flash intensity `0..16`). */
        public var unk4C: Int = 0

        /** `ProcEfxWeaponIcon.invalid` (`u32`, offset `+0x50`; `true` skips `sub_8054F10`). */
        public var invalid: Boolean = false

        /** `ProcEfxWeaponIcon.eff1` (`int`, offset `+0x54`; left weapon effectiveness flag). */
        public var eff1: Int = 0

        /** `ProcEfxWeaponIcon.eff2` (`int`, offset `+0x58`; right weapon effectiveness flag). */
        public var eff2: Int = 0
    }

    /**
     * `struct ProcEfxHpBarColorChange` (`include/efxbattle.h`).
     *
     * Verified layout offsets: `disabled` `+0x29`, `timer1` `+0x2C`, `timer2` `+0x2E`,
     * `frame1` `+0x44`, `frame_lut1` `+0x48`, `frame2` `+0x4C`, `frame_lut2` `+0x50`,
     * `unk54` `+0x54`, `unk58` `+0x58`, `anim` `+0x5C`.
     */
    public class ProcEfxHpBarColorChange {
        /** Whether this proc instance is currently live (`Proc_Start` .. `Proc_End`). */
        public var active: Boolean = false
            internal set

        /** Whether `Proc_End` has completed for this proc instance. */
        public var ended: Boolean = false
            internal set

        /** `proc_scrCur` in commands (`NAME 0`, `MARK 1`, `REPEAT 2` -> `3`). */
        public var cursor: Int = 0
            internal set

        /** `proc_idleCb`; [HpBarColorChangeCallback.MAIN] while live, `null` after `Proc_End`. */
        public var callback: HpBarColorChangeCallback? = null
            internal set

        /** `ProcEfxHpBarColorChange.disabled` (`u8`, offset `+0x29`). */
        public var disabled: Boolean = false

        /** Reusable `(timer1, frame1)` cursor for [efxAdvanceFrameLut]. */
        public val lutCursor1: FrameLutCursor = FrameLutCursor()

        /** Reusable `(timer2, frame2)` cursor for [efxAdvanceFrameLut]. */
        public val lutCursor2: FrameLutCursor = FrameLutCursor()

        /** `ProcEfxHpBarColorChange.timer1` (`s16`, offset `+0x2C`). */
        public var timer1: Int
            get() = lutCursor1.timer
            set(value) {
                lutCursor1.timer = value
            }

        /** `ProcEfxHpBarColorChange.timer2` (`s16`, offset `+0x2E`). */
        public var timer2: Int
            get() = lutCursor2.timer
            set(value) {
                lutCursor2.timer = value
            }

        /** `ProcEfxHpBarColorChange.frame1` (`u32`, offset `+0x44`). */
        public var frame1: Int
            get() = lutCursor1.frame
            set(value) {
                lutCursor1.frame = value
            }

        /** `ProcEfxHpBarColorChange.frame_lut1` (offset `+0x48`; ROM address `0x080DAC58`). */
        public var frameLut1: Int = 0

        /** `ProcEfxHpBarColorChange.frame2` (`u32`, offset `+0x4C`). */
        public var frame2: Int
            get() = lutCursor2.frame
            set(value) {
                lutCursor2.frame = value
            }

        /** `ProcEfxHpBarColorChange.frame_lut2` (offset `+0x50`; ROM address `0x080DAC82`). */
        public var frameLut2: Int = 0

        /**
         * `ProcEfxHpBarColorChange.unk54` (`u32`, offset `+0x54`; normal HP-bar color step
         * `0..5`).
         */
        public var unk54: Int = 0

        /**
         * `ProcEfxHpBarColorChange.unk58` (`u32`, offset `+0x58`; purple HP-bar color step
         * `0..4`).
         */
        public var unk58: Int = 0

        /** `ProcEfxHpBarColorChange.anim` (`struct Anim *`, offset `+0x5C`). */
        public var anim: Anim? = null
    }

    /**
     * Global `gpProcEfxWeaponIcon` proc reference: `null` before [newEfxWeaponIcon] and cleared
     * back to `null` by [endProcEfxWeaponIcon].
     */
    public var gpProcEfxWeaponIcon: ProcEfxWeaponIcon? = null
        private set

    /**
     * Global `gpProcEfxHpBarColorChange` proc reference: `null` before [newEfxHpBarColorChange],
     * and retained as a stale reference after [endEfxHpBarColorChange] (`EndEfxHPBarColorChange`
     * calls `Proc_End` without clearing `gpProcEfxHpBarColorChange`).
     */
    public var gpProcEfxHpBarColorChange: ProcEfxHpBarColorChange? = null
        private set

    /**
     * Ported from src/banim-efxflashobj.c: NewEfxWeaponIcon
     *
     * Starts `ProcScr_efxWeaponIcon` on `PROC_TREE_3` (`cursor = 4`, `sub_8054F10` repeat
     * callback, `sub_8054F78` end callback), initializes `timer`, `frame`, `frame_lut`
     * (`gFrameLut_EfxWeaponIcon`), `unk4C`, `invalid`, and sign-extended `s16` effectiveness
     * flags [effective1] / [effective2], and stores the proc in [gpProcEfxWeaponIcon].
     */
    public fun newEfxWeaponIcon(effective1: Int, effective2: Int): ProcEfxWeaponIcon {
        val proc = ProcEfxWeaponIcon().apply {
            active = true
            ended = false
            cursor = WeaponIconCallback.MAIN.cursor
            callback = WeaponIconCallback.MAIN
            endCallback = WeaponIconEndCallback.RESTORE
            timer = 0
            frame = 0
            frameLut = ROM_LUT_WEAPON_ICON
            unk4C = 0
            invalid = false
            eff1 = effective1.toShort().toInt()
            eff2 = effective2.toShort().toInt()
        }
        gpProcEfxWeaponIcon = proc
        return proc
    }

    /**
     * Ported from src/banim-efxflashobj.c: EndProcEfxWeaponIcon
     *
     * Ends [gpProcEfxWeaponIcon] via `Proc_End` (firing `sub_8054F78`) and clears
     * [gpProcEfxWeaponIcon] to `null`. The `gpProcEfxWeaponIcon == null` arm is never hit in
     * `ram_trace_prologue_attack`.
     */
    public fun endProcEfxWeaponIcon() {
        val proc = gpProcEfxWeaponIcon ?: return
        if (proc.active) {
            if (proc.endCallback == WeaponIconEndCallback.RESTORE) {
                sub8054F78(proc)
            }
            proc.active = false
            proc.callback = null
            proc.ended = true
        }
        gpProcEfxWeaponIcon = null
    }

    /**
     * Partially ported from src/banim-efxflashobj.c: sub_8054F10
     *
     * Verified in `ram_trace_prologue_attack`: `invalid == false`, `eff1 == 0`, and `eff2 == 0`
     * (`resetIconGraphics`, [efxAdvanceFrameLut] updating `unk4C`, and `enablePaletteSync`).
     * `eff1 != 0` and `eff2 != 0` (`loadIconPalette` and `efxPalWhiteInOut`) have no capture:
     * `BattleFighterAnimTest` checks their colours against the decomp's blend table and the ROM's
     * icon palette. Not verified: the `invalid == true` early return.
     */
    public fun sub8054F10(proc: ProcEfxWeaponIcon) {
        if (proc.invalid) return

        hooks.resetIconGraphics()
        val ret = efxAdvanceFrameLut(proc.lutCursor, proc.frameLut)
        if (ret >= 0) {
            proc.unk4C = ret
        }

        if (proc.eff1 != 0) {
            hooks.loadIconPalette(0, ICON_PAL_BANK_LEFT)
            hooks.efxPalWhiteInOut(PAL_BG_0, ICON_PAL_BANK_LEFT, 1, proc.unk4C)
        }

        if (proc.eff2 != 0) {
            hooks.loadIconPalette(0, ICON_PAL_BANK_RIGHT)
            hooks.efxPalWhiteInOut(PAL_BG_0, ICON_PAL_BANK_RIGHT, 1, proc.unk4C)
        }

        hooks.enablePaletteSync()
    }

    /**
     * Partially ported from src/banim-efxflashobj.c: sub_8054F78
     *
     * End callback of `ProcScr_efxWeaponIcon` invoked by [endProcEfxWeaponIcon]. Verified in
     * `ram_trace_prologue_attack`: `eff1 == 0` and `eff2 == 0` (`resetIconGraphics` and
     * `enablePaletteSync`). `eff1 != 0` and `eff2 != 0` (`loadIconPalette`) have no capture:
     * `BattleFighterAnimTest` checks that they put the ROM's icon palette back.
     */
    public fun sub8054F78(proc: ProcEfxWeaponIcon) {
        hooks.resetIconGraphics()

        if (proc.eff1 != 0) {
            hooks.loadIconPalette(0, ICON_PAL_BANK_LEFT)
        }

        if (proc.eff2 != 0) {
            hooks.loadIconPalette(0, ICON_PAL_BANK_RIGHT)
        }

        hooks.enablePaletteSync()
    }

    /**
     * Ported from src/banim-efxflashunit.c: NewEfxHpBarColorChange
     *
     * Starts `ProcScr_efxHPBarColorChange` on `PROC_TREE_3` (`cursor = 3`,
     * `EfxHPBarColorChangeMain` repeat callback), assigns [gpProcEfxHpBarColorChange], resets
     * both LUT cursors (`gFrameLut_EfxHPBarColorChange1` and `gFrameLut_EfxHPBarColorChange2`),
     * `unk54`, `unk58`, and `disabled`, and initializes `gEfxSplitedColorBufA..F` for both sides
     * from `gBanimFactionPal` through [Hooks].
     */
    public fun newEfxHpBarColorChange(anim: Anim?): ProcEfxHpBarColorChange {
        val proc = ProcEfxHpBarColorChange().apply {
            active = true
            ended = false
            cursor = HpBarColorChangeCallback.MAIN.cursor
            callback = HpBarColorChangeCallback.MAIN
            this.anim = anim
            timer1 = 0
            frame1 = 0
            frameLut1 = ROM_LUT_HP_BAR_COLOR_1
            unk54 = 0
            timer2 = 0
            frame2 = 0
            frameLut2 = ROM_LUT_HP_BAR_COLOR_2
            unk58 = 0
            disabled = false
        }
        gpProcEfxHpBarColorChange = proc

        initSideSplitColor(
            env.factionPal[0],
            SplitedColorBuf.A,
            SplitedColorBuf.B,
            SplitedColorBuf.C,
        )
        initSideSplitColor(
            env.factionPal[1],
            SplitedColorBuf.D,
            SplitedColorBuf.E,
            SplitedColorBuf.F,
        )
        return proc
    }

    /**
     * Ported from src/banim-efxflashunit.c: EndEfxHPBarColorChange
     *
     * Ends [gpProcEfxHpBarColorChange] via `Proc_End` (`active = false`, `ended = true`,
     * `callback = null`) while intentionally leaving [gpProcEfxHpBarColorChange] pointing to the
     * ended proc instance.
     */
    public fun endEfxHpBarColorChange() {
        val proc = gpProcEfxHpBarColorChange ?: return
        if (!proc.active) return
        proc.active = false
        proc.callback = null
        proc.ended = true
    }

    /**
     * Partially ported from src/banim-efxflashunit.c: EfxHPBarColorChangeMain
     *
     * Verified in `ram_trace_prologue_attack`: `disabled == false`, `gaugeHp[0] <= 80`, and
     * `gaugeHp[1] <= 80` (advances both LUT cursors via [efxAdvanceFrameLut], decodes split HP
     * bar palettes for `OBPAL_EFXHPBAR_L` and `OBPAL_EFXHPBAR_R`, and calls `enablePaletteSync`).
     * Not verified: `disabled == true` early return, `gaugeHp[0] > 80`, and `gaugeHp[1] > 80`
     * (`cpuFastCopy` of `gPalEfxHpBarPurple`).
     */
    public fun efxHpBarColorChangeMain(proc: ProcEfxHpBarColorChange) {
        if (proc.disabled) return

        val ret1 = efxAdvanceFrameLut(proc.lutCursor1, proc.frameLut1)
        if (ret1 >= 0) {
            proc.unk54 = ret1
        }

        val ret2 = efxAdvanceFrameLut(proc.lutCursor2, proc.frameLut2)
        if (ret2 >= 0) {
            proc.unk58 = ret2
        }

        updateSideHpBarPalette(
            side = 0,
            palBank = OBPAL_EFXHPBAR_L,
            buf1 = SplitedColorBuf.A,
            buf2 = SplitedColorBuf.B,
            buf3 = SplitedColorBuf.C,
            unk54 = proc.unk54,
            unk58 = proc.unk58,
        )
        updateSideHpBarPalette(
            side = 1,
            palBank = OBPAL_EFXHPBAR_R,
            buf1 = SplitedColorBuf.D,
            buf2 = SplitedColorBuf.E,
            buf3 = SplitedColorBuf.F,
            unk54 = proc.unk54,
            unk58 = proc.unk58,
        )

        hooks.enablePaletteSync()
    }

    /**
     * Partially ported from src/banim-ekrutils.c: EfxAdvanceFrameLut
     *
     * Reads `s16` `(value, duration)` pairs dynamically from [rom] starting at [lutAddr]. Verified
     * in `ram_trace_prologue_attack`: `timer == 0` entry fetch (`timer = duration - 1`, `frame++`),
     * `timer > 0` countdown (`timer--`, returning `-7`), and `-2` loop restart (14 weapon-icon,
     * 13 color1, and 5 color2 restarts). Not verified: `-1`, `-3`, `-4`, `-5`, and `-6` sentinel
     * returns.
     */
    public fun efxAdvanceFrameLut(cursor: FrameLutCursor, lutAddr: Int): Int {
        val time = cursor.timer and U16_MASK
        if (time == 0) {
            var count = cursor.frame and U16_MASK
            var uframe = readLutS16(lutAddr, count * 2)
            when (uframe) {
                LUT_END, LUT_SENTINEL_6, LUT_SENTINEL_5, LUT_SENTINEL_4 -> return uframe
                LUT_LOOP_RESTART -> {
                    cursor.frame = 0
                    uframe = readLutS16(lutAddr, 0)
                }
                LUT_HOLD_LAST -> {
                    count = (count - 1) and U16_MASK
                    cursor.frame = count.toShort().toInt()
                    uframe = readLutS16(lutAddr, count * 2)
                }
            }
            val count2 = cursor.frame and U16_MASK
            val duration = readLutS16(lutAddr, count2 * 2 + 1) and U16_MASK
            cursor.frame = (count2 + 1).toShort().toInt()
            cursor.timer = (duration - 1).toShort().toInt()
            return uframe.toShort().toInt()
        }
        cursor.timer = (cursor.timer - 1).toShort().toInt()
        return LUT_WAIT
    }

    private fun initSideSplitColor(
        factionPal: Int,
        bufA: SplitedColorBuf,
        bufB: SplitedColorBuf,
        bufC: SplitedColorBuf,
    ) {
        val palOffsetBytes = factionPal * PAL_BANK_BYTES
        hooks.efxSplitColor(ROM_PAL_HP_BAR_BASE + palOffsetBytes, bufA, HP_BAR_PAL_COLOR_COUNT)
        hooks.efxSplitColor(ROM_PAL_HP_BAR_FLASH + palOffsetBytes, bufB, HP_BAR_PAL_COLOR_COUNT)
        hooks.sub8071574(bufA, bufB, bufC, HP_BAR_PAL_COLOR_COUNT, HP_BAR_COLOR_STEPS)
    }

    private fun updateSideHpBarPalette(
        side: Int,
        palBank: Int,
        buf1: SplitedColorBuf,
        buf2: SplitedColorBuf,
        buf3: SplitedColorBuf,
        unk54: Int,
        unk58: Int,
    ) {
        val hp = env.gaugeHp[side].toShort().toInt()
        if (hp <= HP_PURPLE_THRESHOLD) {
            hooks.efxDecodeSplitedPalette(
                palBank,
                buf1,
                buf2,
                buf3,
                HP_BAR_PAL_COLOR_COUNT,
                unk54,
                HP_BAR_COLOR_STEPS,
            )
        } else {
            hooks.cpuFastCopy(
                ROM_PAL_HP_BAR_PURPLE + unk58 * PAL_BANK_BYTES,
                palBank,
                PAL_BANK_BYTES,
            )
        }
    }

    private fun readLutS16(lutAddr: Int, index: Int): Int =
        rom.u16(lutAddr + index * 2).toShort().toInt()

    /** ROM addresses and battle-panel palette constants. */
    public companion object {
        /** ROM address of `gFrameLut_EfxWeaponIcon` (`src/banim-efxflashobj.c`). */
        public const val ROM_LUT_WEAPON_ICON: Int = 0x080DAD0A

        /** ROM address of `gFrameLut_EfxHPBarColorChange1` (`src/banim-efxflashunit.c`). */
        public const val ROM_LUT_HP_BAR_COLOR_1: Int = 0x080DAC58

        /** ROM address of `gFrameLut_EfxHPBarColorChange2` (`src/banim-efxflashunit.c`). */
        public const val ROM_LUT_HP_BAR_COLOR_2: Int = 0x080DAC82

        /** ROM address of `gUnknown_08802B04` (normal HP bar base palette table). */
        public const val ROM_PAL_HP_BAR_BASE: Int = 0x08802B04

        /** ROM address of `gUnknown_08802BC4` (HP bar color-cycle target palette table). */
        public const val ROM_PAL_HP_BAR_FLASH: Int = 0x08802BC4

        /** ROM address of `gPalEfxHpBarPurple` (HP > 80 purple HP bar palette table). */
        public const val ROM_PAL_HP_BAR_PURPLE: Int = 0x08802C84

        /** `OBPAL_EFXHPBAR_L` (`include/constants/video-banim.h`). */
        public const val OBPAL_EFXHPBAR_L: Int = 11

        /** `OBPAL_EFXHPBAR_R` (`include/constants/video-banim.h`). */
        public const val OBPAL_EFXHPBAR_R: Int = 12

        private const val PAL_BG_0 = 0
        private const val ICON_PAL_BANK_LEFT = 0x1D
        private const val ICON_PAL_BANK_RIGHT = 0x1E
        private const val HP_BAR_PAL_COLOR_COUNT = 0x10
        private const val HP_BAR_COLOR_STEPS = 5
        private const val PAL_BANK_BYTES = 0x20
        private const val HP_PURPLE_THRESHOLD = 80
        private const val U16_MASK = 0xFFFF

        private const val LUT_END = -1
        private const val LUT_LOOP_RESTART = -2
        private const val LUT_HOLD_LAST = -3
        private const val LUT_SENTINEL_4 = -4
        private const val LUT_SENTINEL_5 = -5
        private const val LUT_SENTINEL_6 = -6
        private const val LUT_WAIT = -7
    }
}
