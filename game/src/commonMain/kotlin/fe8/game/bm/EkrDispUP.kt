package fe8.game.bm

/**
 * Control state, lifecycle, and BG0 name/weapon panel layout of `gProc_ekrDispUP`
 * (`src/banim-ekrdispup.c`): the upper battle display panel proc (`gpProcEkrDispUP`), covering
 * startup, teardown, sync/position helpers, and [ekrDispUPMain].
 *
 * Unused async/hide setters (`AsyncEkrDispUP`, `EkrDispUpSet4C50`, `EkrDispUpSet4C`,
 * `EkrDispUpSet50`) are omitted until a capture exercises them.
 *
 * @property env globals read by [ekrDispUPMain].
 * @property hooks BG0 fill, panel tilemap copy, and BG0 sync side effects.
 */
public class EkrDispUP(
    private val env: Env = object : Env {},
    private val hooks: Hooks = object : Hooks {},
) {
    /** Globals read by [ekrDispUPMain]. */
    public interface Env {
        /** `gEkrDistanceType` (`EKR_DISTANCE_*`). */
        public val distanceType: Int get() = DISTANCE_CLOSE
    }

    /** Side effects of [ekrDispUPMain] on `gBG0TilemapBuffer` and BG0 sync state. */
    public interface Hooks {
        /**
         * `FillBGRect(gBG0TilemapBuffer + tileOffset, width, height, pal, chr)` during the
         * `asnyc == 0 && sync == 0` BG0 panel redraw (`tileOffset = 0`, `width = 30`,
         * `height = 7`, `pal = 0`, `chr = 0x80`).
         */
        public fun fillBgRect(tileOffset: Int, width: Int, height: Int, pal: Int, chr: Int) {}

        /**
         * Left BG0 panel copy (`EfxTmCpyBG` + `sub_8070D04`, width 15, [height], palette 2,
         * chr `0x80`): copies from `&gUnknown_0880210C[mapIdx]` (ROM `0x0880210C + mapIdx`,
         * byte offset `30 * (6 - height)`) to `&gBG0TilemapBuffer2D[iy][ix1]`.
         */
        public fun copyBgPanelLeft(iy: Int, ix1: Int, height: Int, mapIdx: Int) {}

        /**
         * Right BG0 panel copy (`EfxTmCpyBG` + `sub_8070D04`, width 15, [height], palette 3,
         * chr `0x80`): copies from `&gUnknown_088021C0[mapIdx]` (ROM `0x088021C0 + mapIdx`,
         * byte offset `30 * (6 - height)`) to `&gBG0TilemapBuffer2D[iy][ix2]` (`ix2 = 15`).
         */
        public fun copyBgPanelRight(iy: Int, ix2: Int, height: Int, mapIdx: Int) {}

        /** `BG_EnableSyncByMask(BG0_SYNC_BIT)` (mask `1`). */
        public fun enableBg0Sync() {}
    }

    /** Repeat callbacks of `gProc_ekrDispUP`; [cursor] is `proc_scrCur` after reading it. */
    public enum class Callback(internal val cursor: Int) {
        /** `ekrDispUPMain`. */
        MAIN(2),
    }

    /**
     * Global `gpProcEkrDispUP` proc reference: `null` before [newEkrDispUp], non-null once
     * started, and retained as a stale reference after [endEkrDispUp] (`EndEkrDispUP` calls
     * `Proc_End` without clearing `gpProcEkrDispUP`).
     */
    public var gpProcEkrDispUP: EkrDispUP? = null
        private set

    /** Whether `gProc_ekrDispUP` is currently live (`Proc_Start` .. `EndEkrDispUP`). */
    public var active: Boolean = false
        private set

    /** `proc_scrCur` in commands (`PROC_NAME` is command 1, `PROC_REPEAT` leaves cursor 2). */
    public var cursor: Int = 0
        private set

    /**
     * `proc_repeatFunc`; [Callback.MAIN] while live, `null` before [newEkrDispUp] or after
     * [endEkrDispUp].
     */
    public var callback: Callback? = null
        private set

    /** `ProcEkrDispUP.sync` (u8, offset +0x29; `0` redraws BG0 every frame, `1` skips redraw). */
    public var sync: Int = 0

    /**
     * `ProcEkrDispUP.asnyc` (u8, offset +0x2A; spelling matches decomp `struct ProcEkrDispUP`;
     * `1` skips [ekrDispUPMain]).
     */
    public var asnyc: Int = 0

    /** `ProcEkrDispUP.x` (u16, offset +0x32; unused by [ekrDispUPMain]). */
    public var x: Int = 0

    /** `ProcEkrDispUP.y` (u16, offset +0x3A; sign-extended as `s16` in [ekrDispUPMain]). */
    public var y: Int = 0

    /** `ProcEkrDispUP.unk4C` (u32, offset +0x4C; non-zero hides the left BG0 panel). */
    public var unk4C: Int = 0

    /** `ProcEkrDispUP.unk50` (u32, offset +0x50; non-zero hides the right BG0 panel). */
    public var unk50: Int = 0

    /**
     * Ported from src/banim-ekrdispup.c: NewEkrDispUP
     *
     * Starts `gProc_ekrDispUP` on `PROC_TREE_5`, assigns [gpProcEkrDispUP], resets `(x, y)` and
     * hide flags, clears [asnyc], and clears [sync].
     */
    public fun newEkrDispUp() {
        active = true
        cursor = Callback.MAIN.cursor
        callback = Callback.MAIN
        gpProcEkrDispUP = this
        setPositionUnsync(0, 0)
        clear4C50()
        unAsyncEkrDispUp()
        unsyncEkrDispUp()
    }

    /**
     * Ported from src/banim-ekrdispup.c: EndEkrDispUP
     *
     * Ends `gpProcEkrDispUP` via `Proc_End` (`active = false`, `callback = null`) while leaving
     * [gpProcEkrDispUP] pointing to the ended proc instance.
     */
    public fun endEkrDispUp() {
        val proc = gpProcEkrDispUP ?: return
        proc.active = false
        proc.callback = null
    }

    /**
     * Ported from src/banim-ekrdispup.c: EkrDispUpClear4C50
     *
     * Clears both panel hide flags (`unk4C = 0`, `unk50 = 0`) on `gpProcEkrDispUP`.
     */
    public fun clear4C50() {
        val proc = gpProcEkrDispUP ?: return
        proc.unk4C = 0
        proc.unk50 = 0
    }

    /**
     * Ported from src/banim-ekrdispup.c: EkrDispUP_SetPositionUnsync
     *
     * Stores `u16` [x] and [y] on `gpProcEkrDispUP` and clears `sync` (`0`) so [ekrDispUPMain]
     * redraws BG0 on subsequent frames.
     */
    public fun setPositionUnsync(x: Int, y: Int) {
        val proc = gpProcEkrDispUP ?: return
        proc.x = x and U16_MASK
        proc.y = y and U16_MASK
        proc.sync = 0
    }

    /**
     * Ported from src/banim-ekrdispup.c: EkrDispUP_SetPositionSync
     *
     * Stores `u16` [x] and [y] on `gpProcEkrDispUP` and sets `sync` (`1`) (note: `sync` is
     * already `1` at quake callers in the prologue capture).
     */
    public fun setPositionSync(x: Int, y: Int) {
        val proc = gpProcEkrDispUP ?: return
        proc.x = x and U16_MASK
        proc.y = y and U16_MASK
        proc.sync = 1
    }

    /**
     * Ported from src/banim-ekrdispup.c: SyncEkrDispUP
     *
     * Sets `sync` (`1`) on `gpProcEkrDispUP` so [ekrDispUPMain] stops redrawing BG0.
     */
    public fun syncEkrDispUp() {
        val proc = gpProcEkrDispUP ?: return
        proc.sync = 1
    }

    /**
     * Ported from src/banim-ekrdispup.c: UnsyncEkrDispUP
     *
     * Clears `sync` (`0`) on `gpProcEkrDispUP` so [ekrDispUPMain] resumes BG0 redraws.
     */
    public fun unsyncEkrDispUp() {
        val proc = gpProcEkrDispUP ?: return
        proc.sync = 0
    }

    /**
     * Ported from src/banim-ekrdispup.c: UnAsyncEkrDispUP
     *
     * Clears `asnyc` (`0`) on `gpProcEkrDispUP` so [ekrDispUPMain] is not suppressed.
     */
    public fun unAsyncEkrDispUp() {
        val proc = gpProcEkrDispUP ?: return
        proc.asnyc = 0
    }

    /**
     * Partially ported from src/banim-ekrdispup.c: ekrDispUPMain (verified: `sync == 0` BG0
     * panel redraws across `y` in `-49..0` covering `height` `0..6`, `height <= 0` skip,
     * `height > 6` and `iy < 0` clamps, and `sync != 0` early return in
     * `ram_trace_prologue_attack`; not verified: `asnyc == 1` early return, `y >= 8` (`iy > 0`),
     * `distanceType !in 0..2` (`ix1 = 15`), and `unk4C != 0` / `unk50 != 0` hide arms)
     *
     * Runs one frame of `gProc_ekrDispUP`: skips when [asnyc] is `1` or [sync] is non-zero,
     * otherwise computes the visible row count and source byte offset from signed [y] and emits
     * the BG0 fill, left/right panel copy, and sync calls through [Hooks].
     */
    public fun ekrDispUPMain() {
        if (asnyc == 1) return
        if (sync != 0) return

        val val0 = (y shl 16) shr 19
        val iy = maxOf(0, val0 shl 5)
        val height = minOf(BG0_PANEL_MAX_HEIGHT, val0 + BG0_PANEL_ROW_BIAS)
        val mapIdx = PANEL_BYTE_STRIDE * (BG0_PANEL_MAX_HEIGHT - height)
        val ix1 = if (env.distanceType in DISTANCE_CLOSE..DISTANCE_FARFAR) 0 else BG0_RIGHT_COL
        val ix2 = BG0_RIGHT_COL

        hooks.fillBgRect(0, BG0_DISP_WIDTH, BG0_DISP_HEIGHT, 0, BG0_CHR_BASE)

        if (height > 0) {
            if (unk4C == 0) {
                hooks.copyBgPanelLeft(iy, ix1, height, mapIdx)
            }
            if (unk50 == 0) {
                hooks.copyBgPanelRight(iy, ix2, height, mapIdx)
            }
        }

        hooks.enableBg0Sync()
    }

    private companion object {
        const val U16_MASK = 0xFFFF
        const val DISTANCE_CLOSE = 0
        const val DISTANCE_FARFAR = 2
        const val BG0_DISP_WIDTH = 30
        const val BG0_DISP_HEIGHT = 7
        const val BG0_PANEL_MAX_HEIGHT = 6
        const val BG0_PANEL_ROW_BIAS = 7
        const val PANEL_BYTE_STRIDE = 30
        const val BG0_RIGHT_COL = 15
        const val BG0_CHR_BASE = 0x80
    }
}
