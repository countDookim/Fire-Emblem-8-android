package fe8.game.bm

/**
 * Scanline scroll buffers and HBlank handler for the battle-animation level-up panel from
 * `src/banim-efxlvup.c`: `NewEfxPartsofScroll`, `EfxUpdatePartsofScroll`, `EfxPartsofScrollMain`,
 * `NewEfxPartsofScroll2`, `EfxPartsofScroll2Main`, `NewEfxleveluphb`, `EfxleveluphbMain`, and
 * `EkrLvupHBlank`.
 */
public class EfxLevelUpScroll {
    /** Number of visible scanlines (`0xA0` = 160). */
    public val lineCount: Int = 160

    /** `gEkrBg2ScrollFlip`. */
    public var bg2ScrollFlip: Int = 0

    /** `gEkrBg1ScrollFlip`. */
    public var bg1ScrollFlip: Int = 0

    /** `gEfxBgSemaphore`. */
    public var bgSemaphore: Int = 0

    /** `gEkrLvupScrollPos1`. */
    public var scrollPos1: Int = 0

    /** `gEkrLvupScrollPos2`. */
    public var scrollPos2: Int = 0

    /** `gpBg2ScrollOffsetTable1[160]`. */
    public val bg2Table1: ShortArray = ShortArray(160)

    /** `gpBg2ScrollOffsetTable2[160]`. */
    public val bg2Table2: ShortArray = ShortArray(160)

    /** `gpBg1ScrollOffsetList1[160]`. */
    public val bg1List1: ShortArray = ShortArray(160)

    /** `gpBg1ScrollOffsetList2[160]`. */
    public val bg1List2: ShortArray = ShortArray(160)

    /** Active start buffer for BG2 (`gpBg2ScrollOffsetStart`). */
    public var bg2Start: ShortArray = bg2Table1

    /** Active start buffer for BG1 (`gpBg1ScrollOffsetStart`). */
    public var bg1Start: ShortArray = bg1List1

    /** Current cursor index inside `bg2Start` (`gpBg2ScrollOffset`). */
    public var bg2Cursor: Int = 0

    /** Current cursor index inside `bg1Start` (`gpBg1ScrollOffset`). */
    public var bg1Cursor: Int = 0

    /** Last value written to `REG_BG2HOFS` by [ekrLvupHBlank]. */
    public var lastBg2Hofs: Int = 0

    /** Last value written to `REG_BG1HOFS` by [ekrLvupHBlank]. */
    public var lastBg1Hofs: Int = 0

    /** Simple proc state (`timer`, `step`) shared by scroll and HBlank procs. */
    public class ProcState(
        /** `proc->timer`. */
        public var timer: Int = 0,
        /** `proc->step`. */
        public var step: Int = 0,
    )

    /**
     * Ported from src/banim-efxlvup.c: NewEfxPartsofScroll
     *
     * Starts `ProcScr_EfxPartsofScroll` with zeroed timer and step.
     */
    public fun newEfxPartsofScroll(): ProcState = ProcState(timer = 0, step = 0)

    /**
     * Ported from src/banim-efxlvup.c: EfxUpdatePartsofScroll
     *
     * Populates the inactive BG2 and BG1 scanline offset tables with `0` for lines `0..0x27`,
     * [scrollPos1] for lines `0x28..0x47`, and [scrollPos2] for lines `0x48..0x9F`.
     */
    public fun efxUpdatePartsofScroll() {
        val buf1 = if (bg1ScrollFlip == 0) bg2Table2 else bg2Table1
        val buf2 = if (bg1ScrollFlip == 0) bg1List2 else bg1List1
        val p1 = scrollPos1.toShort()
        val p2 = scrollPos2.toShort()

        for (i in 0 until lineCount) {
            val v: Short = when {
                i < 0x28 -> 0
                i <= 0x47 -> p1
                else -> p2
            }
            buf1[i] = v
            buf2[i] = v
        }
    }

    /**
     * Ported from src/banim-efxlvup.c: EfxPartsofScrollMain
     *
     * Refreshes the back scanline offset tables each frame.
     */
    public fun efxPartsofScrollMain() {
        efxUpdatePartsofScroll()
    }

    /**
     * Transcribed from src/banim-efxlvup.c: NewEfxPartsofScroll2
     * (not verified: promotion-only proc, unexercised in `ram_trace_prologue_levelup_anim`).
     */
    public fun newEfxPartsofScroll2(): ProcState = ProcState(timer = 0, step = 0)

    /**
     * Transcribed from src/banim-efxlvup.c: EfxPartsofScroll2Main
     * (not verified: promotion-only proc, unexercised in `ram_trace_prologue_levelup_anim`).
     */
    public fun efxPartsofScroll2Main() {
        val buf1 = if (bg1ScrollFlip == 0) bg2Table2 else bg2Table1
        val buf2 = if (bg1ScrollFlip == 0) bg1List2 else bg1List1

        for (i in 0 until lineCount) {
            val v: Short = if (i in 0x28..0x47) {
                var val2 = (SCROLL2_TABLE[i - 0x28] * scrollPos1) shr 0xC
                if (i + val2 < 0x2F || i + val2 >= 0x52) {
                    val2 = -0x20
                }
                val2.toShort()
            } else {
                0
            }
            buf1[i] = v
            buf2[i] = v
        }
    }

    /**
     * Ported from src/banim-efxlvup.c: NewEfxleveluphb
     *
     * Increments `gEfxBgSemaphore`, clears all four 160-entry scroll tables, resets flip flags
     * and active buffer pointers, and returns the `ProcScr_Efxleveluphb` state.
     */
    public fun newEfxLevelupHb(): ProcState {
        bgSemaphore++
        bg2Table1.fill(0)
        bg2Table2.fill(0)
        bg1List1.fill(0)
        bg1List2.fill(0)
        bg2ScrollFlip = 0
        bg1ScrollFlip = 0
        bg2Start = bg2Table1
        bg1Start = bg1List1
        bg2Cursor = 0
        bg1Cursor = 0
        return ProcState(timer = 0, step = 0)
    }

    /**
     * Ported from src/banim-efxlvup.c: EfxleveluphbMain
     *
     * Swaps front/back scroll buffers when `mainLoopEnded == true`, then resets cursors to 0.
     */
    public fun efxLevelupHbMain(mainLoopEnded: Boolean) {
        if (mainLoopEnded) {
            if (bg2ScrollFlip == 1) {
                bg2ScrollFlip = 0
                bg2Start = bg2Table1
            } else {
                bg2ScrollFlip = 1
                bg2Start = bg2Table2
            }
            if (bg1ScrollFlip == 1) {
                bg1ScrollFlip = 0
                bg1Start = bg1List1
            } else {
                bg1ScrollFlip = 1
                bg1Start = bg1List2
            }
        }
        bg2Cursor = 0
        bg1Cursor = 0
    }

    /**
     * Ported from src/banim-efxlvup.c: EkrLvupHBlank
     *
     * Writes the next BG2/BG1 horizontal scroll offset unless inside VBlank.
     */
    public fun ekrLvupHBlank(inVBlank: Boolean) {
        if (inVBlank) return
        lastBg2Hofs = bg2Start[bg2Cursor++].toInt() and 0xFFFF
        lastBg1Hofs = bg1Start[bg1Cursor++].toInt() and 0xFFFF
    }

    /** Static lookup tables for `src/banim-efxlvup.c`. */
    public companion object {
        /** `gUnknown_0875941C` (32 signed 16-bit entries). */
        public val SCROLL2_TABLE: IntArray = intArrayOf(
            -0x100, -0xEE, -0xDD, -0xCC, -0xBB, -0xAA, -0x99, -0x88,
            -0x77, -0x66, -0x55, -0x44, -0x33, -0x22, -0x22, -0x11,
            0x11, 0x22, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77,
            0x88, 0x99, 0xAA, 0xBB, 0xCC, 0xDD, 0xEE, 0x100,
        )
    }
}
