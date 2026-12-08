package fe8.game.statscreen

import fe8.game.bm.UnitTable
import gbafe.core.math.Interpolate
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.yield
import gbafe.render.BgHardware
import gbafe.render.LcdControl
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
 * Stat screen transition effects (`src/statscreen.c`): page slide ([pageSlideScript],
 * [startPageSlide], [pageSlideOnLoop], [pageSlideOnEnd]) and unit slide ([unitSlideScript],
 * [findNextUnit], [startUnitSlide], [unitSlideInitFadeOut], [unitSlideFadeOutLoop],
 * [unitSlideSetNewUnit], [unitSlideInitFadeIn], [unitSlideFadeInLoop], [clearSlide]).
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
    /** Unit table used by [findNextUnit]; optional when only page slides are exercised. */
    private val units: UnitTable? = null,
    /** LCD control override; defaults to [BgHardware.lcd] when `null`. */
    private val lcd: LcdControl? = null,
) {
    private val lcdControl: LcdControl get() = lcd ?: hardware.lcd

    /** Callbacks into stat-screen rendering, audio, and MU subsystems. */
    public class Hooks {
        /** `DisplayPage(pageId)`: draws the requested page into `tmScratchA` and `tmScratchC`. */
        public var displayPage: (pageId: Int) -> Unit = {}

        /** `PlaySoundEffect(songId)`: plays transition sound effects (`SONG_6F`, `SONG_C8`). */
        public var playSoundEffect: (songId: Int) -> Unit = {}

        /** `SetMuScreenPosition(mu, x, y)`: positions the stat-screen MU sprite in pixels. */
        public var setMuScreenPosition: (mu: Any?, x: Int, y: Int) -> Unit = { _, _, _ -> }

        /** `StatScreen_Display(proc)`: refreshes left panel, portrait, MU, and active page. */
        public var statScreenDisplay: (proc: Proc?) -> Unit = {}

        /** `Proc_Find(gProcScr_StatScreen)`: locates the active stat-screen proc, if any. */
        public var findStatScreenProc: () -> Proc? = { null }

        /** `EndGlowBlendCtrl(proc)`: ends `gProcScr_SSGlowyBlendCtrl` before unit fade-out. */
        public var endGlowBlendCtrl: (proc: Proc) -> Unit = {}

        /** `StartGlowBlendCtrl()`: starts `gProcScr_SSGlowyBlendCtrl` after unit fade-in. */
        public var startGlowBlendCtrl: () -> Unit = {}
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
     * Unit slide transition proc script (`gProcScr_SSUnitSlide` at `0x08A00864` in
     * `src/statscreen.c`): yields one frame, ends glow blend, fades out old unit, switches to
     * new unit, fades in new unit, yields, restarts glow blend, and runs [clearSlide].
     *
     * Transcribed from src/statscreen.c: gProcScr_SSUnitSlide (not verified: script command order
     * checked against the procs watch in StatScreenUnitSlideDifferentialTest, which cannot tag a
     * script)
     */
    public val unitSlideScript: ProcScript = ProcScript(
        "gProcScr_SSUnitSlide",
        listOf(
            yield(),
            call(ProcFunc { hooks.endGlowBlendCtrl(it) }),
            call(ProcFunc { unitSlideInitFadeOut(it) }),
            repeat(ProcFunc { unitSlideFadeOutLoop(it) }),
            call(ProcFunc { unitSlideSetNewUnit(it) }),
            call(ProcFunc { unitSlideInitFadeIn(it) }),
            repeat(ProcFunc { unitSlideFadeInLoop(it) }),
            yield(),
            call(ProcFunc { hooks.startGlowBlendCtrl() }),
            call(ProcFunc { clearSlide(it) }),
            end(),
        ),
        newState = { StatScreenEffectState() },
    )

    /**
     * Finds the next valid unit in [unitId]'s faction when cycling in [direction] (`+1` or `-1`),
     * skipping units excluded by `sStatScreenInfo.config` (`STATSCREEN_CONFIG_*`) or
     * `UNIT_IS_GORGON_EGG`.
     *
     * Partially ported from src/statscreen.c: FindNextUnit (verified: Blue forward Eirika to Seth
     * and backward Seth to Eirika against `IS-cap1`; unverified: Red/Green factions and
     * non-valid/config-skip/gorgon-egg branches are unexercised in `IS-cap1`)
     */
    public fun findNextUnit(unitId: Int, direction: Int): Int {
        val table = requireNotNull(units) { "UnitTable is required for findNextUnit" }
        val faction = unitId and FACTION_MASK
        var slot = unitId and SLOT_MASK
        val config = state.info.config
        val blockedStateMask = blockedStateMask(config)
        val blockSupply = config and StatScreenState.CONFIG_NONSUPPLY != 0

        for (step in 0 until FACTION_SLOT_COUNT) {
            slot = (slot + direction) and SLOT_MASK
            val candidate = faction + slot
            if (!table.isValid(candidate)) continue
            if (table.state(candidate) and blockedStateMask != 0) continue
            if (blockSupply && table.cAttributes(candidate) and CA_SUPPLY != 0) continue
            val cls = table.classId(candidate)
            if (cls == CLASS_GORGONEGG || cls == CLASS_GORGONEGG2) continue
            return candidate
        }
        return unitId
    }

    /**
     * Starts [unitSlideScript] blocking [parent] for target [unitId] and [direction] (`+1` or
     * `-1`), and plays `SONG_C8`.
     *
     * Ported from src/statscreen.c: StartUnitSlide
     */
    public fun startUnitSlide(unitId: Int, direction: Int, parent: Proc) {
        val proc = engine.startBlocking(unitSlideScript, parent) ?: return
        val eff = proc.state as StatScreenEffectState

        eff.newItem = unitId
        eff.direction = direction

        hooks.playSoundEffect(SONG_C8)
    }

    /**
     * Initializes the unit-slide fade-out phase: sets `inTransition = true`, `timer = 4`, BG
     * priorities `(1, 3, 2, 0)`, blend targets `A=BG3` / `B=BG0|BG1|BG2|OBJ` with backdrop B off,
     * and vertical displacement endpoints `0 -> -60` (forward) or `0 -> +60` (backward).
     *
     * Ported from src/statscreen.c: UnitSlide_InitFadeOut
     */
    public fun unitSlideInitFadeOut(proc: Proc) {
        val eff = proc.state as StatScreenEffectState
        state.inTransition = true
        eff.timer = 4
        setupUnitSlideBlend()
        lcdControl.setBlendBackdropB(0)
        eff.yDispInit = 0
        eff.yDispFinal = if (eff.direction > 0) -UNIT_SLIDE_DISP else UNIT_SLIDE_DISP
    }

    /**
     * Advances one frame of the unit-slide fade-out: updates alpha blend `(timer, 0x10 - timer)`,
     * positions the MU sprite at `(80, 138 + yDispOff)`, interpolates `yDispOff` with cubic easing,
     * steps `timer` by 3, and breaks when `timer > 0x10`.
     *
     * Ported from src/statscreen.c: UnitSlide_FadeOutLoop
     */
    public fun unitSlideFadeOutLoop(proc: Proc) {
        val eff = proc.state as StatScreenEffectState
        lcdControl.setBlendConfig(BLEND_EFFECT_ALPHA, eff.timer, BLEND_MAX - eff.timer, 0)
        hooks.setMuScreenPosition(state.mu, MU_SCREEN_X, MU_SCREEN_Y + state.yDispOff)
        state.yDispOff = Interpolate.interpolate(
            Interpolate.CUBIC,
            eff.yDispInit,
            eff.yDispFinal,
            eff.timer,
            BLEND_MAX,
        )
        eff.timer += UNIT_SLIDE_TIMER_STEP
        if (eff.timer > BLEND_MAX) {
            engine.breakProc(proc)
        }
    }

    /**
     * Switches `gStatScreen.unit` to `eff.newItem`, invokes [Hooks.statScreenDisplay] on
     * [Hooks.findStatScreenProc], and breaks [proc].
     *
     * Ported from src/statscreen.c: UnitSlide_SetNewUnit
     */
    public fun unitSlideSetNewUnit(proc: Proc) {
        val eff = proc.state as StatScreenEffectState
        state.unit = eff.newItem
        hooks.statScreenDisplay(hooks.findStatScreenProc())
        engine.breakProc(proc)
    }

    /**
     * Initializes the unit-slide fade-in phase: sets `timer = 1`, BG priorities `(1, 3, 2, 0)`,
     * blend targets `A=BG3` / `B=BG0|BG1|BG2|OBJ`, and vertical displacement endpoints
     * `+60 -> 0` (forward) or `-60 -> 0` (backward).
     *
     * Ported from src/statscreen.c: UnitSlide_InitFadeIn
     */
    public fun unitSlideInitFadeIn(proc: Proc) {
        val eff = proc.state as StatScreenEffectState
        eff.timer = 1
        setupUnitSlideBlend()
        eff.yDispInit = if (eff.direction > 0) UNIT_SLIDE_DISP else -UNIT_SLIDE_DISP
        eff.yDispFinal = 0
    }

    /**
     * Advances one frame of the unit-slide fade-in: updates alpha blend `(0x10 - timer, timer)`,
     * positions the MU sprite at `(80, 138 + yDispOff)`, interpolates `yDispOff` with reverse
     * cubic easing, steps `timer` by 3, and breaks when `timer >= 0x10`.
     *
     * Ported from src/statscreen.c: UnitSlide_FadeInLoop
     */
    public fun unitSlideFadeInLoop(proc: Proc) {
        val eff = proc.state as StatScreenEffectState
        lcdControl.setBlendConfig(BLEND_EFFECT_ALPHA, BLEND_MAX - eff.timer, eff.timer, 0)
        hooks.setMuScreenPosition(state.mu, MU_SCREEN_X, MU_SCREEN_Y + state.yDispOff)
        state.yDispOff = Interpolate.interpolate(
            Interpolate.RCUBIC,
            eff.yDispInit,
            eff.yDispFinal,
            eff.timer,
            BLEND_MAX,
        )
        eff.timer += UNIT_SLIDE_TIMER_STEP
        if (eff.timer >= BLEND_MAX) {
            engine.breakProc(proc)
        }
    }

    /**
     * Restores neutral MU position `(80, 138)` if `state.mu != null`, sets stat-screen BG
     * priorities `(1, 3, 2, 3)`, clears color blend (`SetDefaultColorEffects`), and sets
     * `state.inTransition = false`.
     *
     * Ported from src/statscreen.c: ClearSlide
     */
    public fun clearSlide(proc: Proc? = null) {
        if (state.mu != null) {
            hooks.setMuScreenPosition(state.mu, MU_SCREEN_X, MU_SCREEN_Y)
        }
        setBgPriorities(1, 3, 2, 3)
        lcdControl.setBlendConfig(BLEND_EFFECT_NONE, BLEND_MAX, 0, 0)
        state.inTransition = false
    }

    private fun setupUnitSlideBlend() {
        setBgPriorities(1, 3, 2, 0)
        lcdControl.setBlendTargetA(0, 0, 0, 1, 0)
        lcdControl.setBlendTargetB(1, 1, 1, 0, 1)
    }

    private fun setBgPriorities(p0: Int, p1: Int, p2: Int, p3: Int) {
        val ctrl = lcdControl
        ctrl.bgCnt[0] = (ctrl.bgCnt[0] and 3.inv()) or p0
        ctrl.bgCnt[1] = (ctrl.bgCnt[1] and 3.inv()) or p1
        ctrl.bgCnt[2] = (ctrl.bgCnt[2] and 3.inv()) or p2
        ctrl.bgCnt[3] = (ctrl.bgCnt[3] and 3.inv()) or p3
    }

    private fun blockedStateMask(config: Int): Int {
        var mask = 0
        for (i in UNIT_STATE_FILTERS.indices step 2) {
            if (config and UNIT_STATE_FILTERS[i] != 0) {
                mask = mask or UNIT_STATE_FILTERS[i + 1]
            }
        }
        return mask
    }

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

    /** Hardware, key, sound, and LUT constants for stat screen page and unit slide effects. */
    public companion object {
        /** `SONG_6F` (`include/constants/songs.h`): stat screen page slide sound effect. */
        public const val SONG_6F: Int = 0x6F

        /** `SONG_C8` (`include/constants/songs.h`): stat screen unit slide sound effect. */
        public const val SONG_C8: Int = 0xC8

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

        private const val BLEND_EFFECT_NONE = 0
        private const val BLEND_EFFECT_ALPHA = 1
        private const val BLEND_MAX = 0x10
        private const val MU_SCREEN_X = 80
        private const val MU_SCREEN_Y = 138
        private const val UNIT_SLIDE_DISP = 60
        private const val UNIT_SLIDE_TIMER_STEP = 3

        private const val FACTION_MASK = 0xC0
        private const val SLOT_MASK = 0x3F
        private const val FACTION_SLOT_COUNT = 64

        private const val US_DEAD = 1 shl 2
        private const val US_NOT_DEPLOYED = 1 shl 3
        private const val US_UNDER_A_ROOF = 1 shl 7
        private const val US_BIT9 = 1 shl 9
        private const val US_BIT16 = 1 shl 16
        private const val CA_SUPPLY = 1 shl 9
        private const val CLASS_GORGONEGG2 = 0x34
        private const val CLASS_GORGONEGG = 0x62

        private val UNIT_STATE_FILTERS = intArrayOf(
            StatScreenState.CONFIG_NONDEAD, US_DEAD,
            StatScreenState.CONFIG_NONBENCHED, US_NOT_DEPLOYED,
            StatScreenState.CONFIG_NONUNK9, US_BIT9,
            StatScreenState.CONFIG_NONROOFED, US_UNDER_A_ROOF,
            StatScreenState.CONFIG_NONUNK16, US_BIT16,
        )

        private val PAGE_SLIDE_OFFSET_LUT = intArrayOf(
            -4, -7, -10, -12, -14,
            INT8_MAX,
            13, 9, 7, 5, 3, 2, 1, 0,
            INT8_MIN,
        )
    }
}
