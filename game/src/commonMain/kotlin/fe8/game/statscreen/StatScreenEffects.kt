package fe8.game.statscreen

import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.repeat
import gbafe.render.BgHardware
import kotlin.math.abs

/**
 * Proc state for stat screen transition and blend effects (`struct StatScreenEffectProc`
 * in `include/statscreen.h`), shared across `gProcScr_SSPageSlide` (`IS-1f`),
 * `gProcScr_SSUnitSlide` (`IS-1g`), and `gProcScr_SSGlowyBlendCtrl` (`IS-1i`).
 */
public class StatScreenEffectState {
    /** `timer` (s16, +0x4C): current step index or frame counter. */
    public var timer: Int = 0

    /** `newItem` (s16, +0x4A): target page index or unit deployment ID. */
    public var newItem: Int = 0

    /** `key` (u16, +0x52): triggering D-pad key mask (`DPAD_LEFT` or `DPAD_RIGHT`). */
    public var key: Int = 0

    /** `direction` (s32, +0x38): vertical unit slide direction (`-1` or `+1`). */
    public var direction: Int = 0

    /** `yDispInit` (s32, +0x3C): starting vertical display offset for unit slide. */
    public var yDispInit: Int = 0

    /** `yDispFinal` (s32, +0x40): target vertical display offset for unit slide. */
    public var yDispFinal: Int = 0

    /** `blendDirection` (s16, +0x4E): glow blend sweep direction (`0` or `1`). */
    public var blendDirection: Int = 0
}

/**
 * Stat screen transition effects (`src/statscreen.c`): page slide script ([pageSlideScript]),
 * launcher ([startPageSlide]), per-frame slide loop ([pageSlideOnLoop]), and cleanup
 * ([pageSlideOnEnd]).
 *
 * Allocates no heap memory per frame; reuses [StatScreenState.tmScratchA],
 * [StatScreenState.tmScratchC], and [BgHardware.mapBuffer] slots 0 and 2.
 */
public class StatScreenEffects(
    private val engine: ProcEngine,
    private val hardware: BgHardware,
    private val state: StatScreenState,
    /** External subsystem callbacks (`DisplayPage`, `PlaySoundEffect`); defaults are no-ops. */
    public val hooks: Hooks = Hooks(),
) {
    /** Callbacks into stat-screen page rendering and audio subsystems. */
    public class Hooks {
        /** `DisplayPage(pageId)`: draws the requested page into `tmScratchA` and `tmScratchC`. */
        public var displayPage: (pageId: Int) -> Unit = {}

        /** `PlaySoundEffect(songId)`: plays transition sound effects (`SONG_6F`). */
        public var playSoundEffect: (songId: Int) -> Unit = {}
    }

    /**
     * Page slide transition proc script (`gProcScr_SSPageSlide` at `0x08A0082C` in
     * `src/statscreen.c`): repeats [pageSlideOnLoop], calls [pageSlideOnEnd], and ends.
     *
     * Transcribed from src/statscreen.c: gProcScr_SSPageSlide (not verified: script order
     * checked against the procs watch in StatScreenPageSlideDifferentialTest, which cannot tag
     * a script)
     */
    public val pageSlideScript: ProcScript = ProcScript(
        "gProcScr_SSPageSlide",
        listOf(
            repeat(ProcFunc { pageSlideOnLoop(it) }),
            call(ProcFunc { pageSlideOnEnd(it) }),
            end(),
        ),
        newState = { StatScreenEffectState() },
    )

    /**
     * Plays `SONG_6F`, starts [pageSlideScript] blocking [parent], initializes the effect proc's
     * `timer`, `newItem`, and `key`, and updates [state] (`pageSlideKey`, `help = null`,
     * `inTransition = true`). Returns immediately if a page slide proc is already active.
     *
     * Partially ported from src/statscreen.c: StartPageSlide (verified: `SONG_6F`, blocking child
     * proc, `timer`/`newItem`/`key`, `pageSlideKey`, `help`, and `inTransition` across all 7 slide
     * windows in `ram_trace_prologue_statscreen`; unverified: `Proc_Find(gProcScr_SSPageSlide)`
     * re-entry guard is unexercised in `IS-cap1`)
     */
    public fun startPageSlide(key: Int, newPage: Int, parent: Proc) {
        if (engine.find(pageSlideScript) != null) {
            return
        }

        hooks.playSoundEffect(SONG_6F)

        val proc = engine.startBlocking(pageSlideScript, parent) ?: return
        val eff = proc.state as StatScreenEffectState
        val maskedKey = key and 0xFFFF

        eff.timer = 0
        eff.newItem = newPage
        eff.key = maskedKey

        state.pageSlideKey = maskedKey
        state.help = null
        state.inTransition = true
    }

    /**
     * Advances one frame of the page slide transition: clears the BG0 and BG2 page area, calls
     * [Hooks.displayPage] when the LUT reaches `INT8_MAX`, shifts the visible slice from
     * `tmScratchA`/`tmScratchC` into BG0/BG2 (negated on `DPAD_LEFT`), enables BG0/BG1/BG2 sync,
     * and breaks the proc loop when the next LUT entry is `INT8_MIN`.
     *
     * Ported from src/statscreen.c: PageSlide_OnLoop
     */
    public fun pageSlideOnLoop(proc: Proc) {
        val eff = proc.state as StatScreenEffectState
        val bg0 = hardware.mapBuffer(0)
        val bg2 = hardware.mapBuffer(2)
        val pageArea = tilemapIndex(PAGE_RECT_X, PAGE_RECT_Y)

        fillRect(bg0, pageArea, PAGE_RECT_W, PAGE_RECT_H, 0)
        fillRect(bg2, pageArea, PAGE_RECT_W, PAGE_RECT_H, 0)

        var off = PAGE_SLIDE_OFFSET_LUT[eff.timer]
        if (off == INT8_MAX) {
            hooks.displayPage(eff.newItem)
            eff.timer++
            off = PAGE_SLIDE_OFFSET_LUT[eff.timer]
        }

        if (eff.key and DPAD_LEFT != 0) {
            off = -off
        }

        val len = PAGE_RECT_W - abs(off)
        val dstOff: Int
        val srcOff: Int
        if (off < 0) {
            dstOff = 0
            srcOff = -off
        } else {
            dstOff = off
            srcOff = 0
        }

        copyRect(state.tmScratchA, srcOff, bg0, pageArea + dstOff, len, PAGE_RECT_H)
        copyRect(state.tmScratchC, srcOff, bg2, pageArea + dstOff, len, PAGE_RECT_H)

        hardware.enableBgSyncByMask(BG0_SYNC_BIT or BG1_SYNC_BIT or BG2_SYNC_BIT)

        eff.timer++
        if (PAGE_SLIDE_OFFSET_LUT[eff.timer] == INT8_MIN) {
            engine.breakProc(proc)
        }
    }

    /**
     * Clears `gStatScreen.inTransition` (`false`) when [pageSlideScript] finishes looping.
     *
     * Ported from src/statscreen.c: PageSlide_OnEnd
     */
    public fun pageSlideOnEnd(proc: Proc) {
        state.inTransition = false
    }

    private fun tilemapIndex(x: Int, y: Int): Int = (y shl 5) + x

    private fun fillRect(tm: ShortArray, at: Int, w: Int, h: Int, value: Int) {
        // TmFillRect (asm/arm.s) counts both sizes inclusively (w + 1 columns, h + 1 rows).
        val shortVal = value.toShort()
        for (row in 0..h) {
            val start = at + row * TM_STRIDE
            tm.fill(shortVal, start, start + w + 1)
        }
    }

    private fun copyRect(src: ShortArray, from: Int, dst: ShortArray, to: Int, w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        for (row in 0 until h) {
            val srcStart = from + row * TM_STRIDE
            src.copyInto(dst, to + row * TM_STRIDE, srcStart, srcStart + w)
        }
    }

    /** Hardware, key, sound, and LUT constants for stat screen page slide effects. */
    public companion object {
        /** `SONG_6F` (`include/constants/songs.h`): stat screen page slide sound effect. */
        public const val SONG_6F: Int = 0x6F

        /** `DPAD_RIGHT` (`include/gba/io_reg.h`). */
        public const val DPAD_RIGHT: Int = 0x0010

        /** `DPAD_LEFT` (`include/gba/io_reg.h`). */
        public const val DPAD_LEFT: Int = 0x0020

        /** `BG0_SYNC_BIT`. */
        public const val BG0_SYNC_BIT: Int = 1 shl 0

        /** `BG1_SYNC_BIT`. */
        public const val BG1_SYNC_BIT: Int = 1 shl 1

        /** `BG2_SYNC_BIT`. */
        public const val BG2_SYNC_BIT: Int = 1 shl 2

        private const val TM_STRIDE = 32
        private const val PAGE_RECT_X = 12
        private const val PAGE_RECT_Y = 2
        private const val PAGE_RECT_W = 18
        private const val PAGE_RECT_H = 18
        private const val INT8_MAX = 127
        private const val INT8_MIN = -128

        private val PAGE_SLIDE_OFFSET_LUT = intArrayOf(
            -4, -7, -10, -12, -14,
            INT8_MAX,
            13, 9, 7, 5, 3, 2, 1, 0,
            INT8_MIN,
        )
    }
}
