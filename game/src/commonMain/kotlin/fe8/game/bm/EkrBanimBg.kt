package fe8.game.bm

/**
 * Unique battle background loader and entry/exit map fade helpers from
 * `src/banim-ekrbattlestarting.c`, `src/banim-ekrpopup.c`, and `src/banim-efxutils.c`:
 * `ekrBaStart_8055FE8`, `ekrBaStart_8056024`, `ekrBaStart_8056078`, `PutBanimBG`,
 * `PutBanimBgIMG`, `PutBanimBgTSA`, `PutBanimBgPAL`, and `EfxChapterMapFadeOUT`.
 */
public object EkrBanimBg {
    /** ROM address of `gBattleBGDataTable` (3 pointers per background index). */
    public const val BATTLE_BG_DATA_TABLE_ADDR: Int = 0x0875A794

    /** The number of battle backgrounds in `gBattleBGDataTable`. */
    public const val BATTLE_BG_COUNT: Int = 0x45

    /** `BG_VRAM + 0x8000` destination for battle background image tiles. */
    public const val BG_IMG_DST_ADDR: Int = 0x06008000

    /** `BG_VRAM + BG_VRAM_SIZE - 0x20` destination for the cleared trailing tile. */
    public const val BG_CLEAR_TILE_ADDR: Int = 0x0600FFE0

    /** `gBG3TilemapBuffer` destination address. */
    public const val BG3_TILEMAP_ADDR: Int = 0x020244A8

    /** `PAL_BG(0x6)` palette destination index. */
    public const val BG_PAL_START_ROW: Int = 0x6

    /** `BG3_SYNC_BIT`. */
    public const val BG3_SYNC_BIT: Int = 1 shl 3

    /** State for the final three callbacks of `ProcScr_ekrBattleStarting`. */
    public class StartingProcState(
        /** `proc->timer`. */
        public var timer: Int = 0,
        /** True once `Proc_Break(proc)` has been called. */
        public var broken: Boolean = false,
    )

    /** Platform hooks for `EkrBanimBg`. */
    public interface Env {
        /** `gBanimBG`. */
        public fun banimBg(): Int

        /** `gEkrSnowWeather`. */
        public fun snowWeather(): Int = 0

        /** Writes `gUnknown_0201FAD8` (`0x6` normal, `0xA` snow). */
        public fun setUnk201Fad8(value: Int)

        /** Reads `gBattleBGDataTable[index * 3 + offset]`. */
        public fun battleBgDataPtr(index: Int, offset: Int): Int

        /** `LZ77UnCompVram(src, dst)`. */
        public fun lz77UnCompVram(src: Int, dst: Int)

        /** `LZ77UnCompWram(src, dst)`. */
        public fun lz77UnCompWram(src: Int, dst: Int)

        /** `CpuFastFill16(value, dst, size)`. */
        public fun cpuFastFill16(value: Int, dst: Int, size: Int)

        /** `EfxTmCpyBG(gEkrTsaBuffer, gBG3TilemapBuffer, w, h, pal, baseTile)`. */
        public fun efxTmCpyBg(width: Int, height: Int, pal: Int, baseTile: Int)

        /** `LZ77UnCompWram(src, PAL_BG(0x6))`. */
        public fun lz77UnCompPalBg6(src: Int)

        /** `PAL_BG_COLOR(0, 0) = color`. */
        public fun setPalBg0Color0(color: Int)

        /** `BG_EnableSyncByMask(mask)`. */
        public fun enableBgSync(mask: Int)

        /** `UnpackChapterMapPalette()`. */
        public fun unpackChapterMapPalette()

        /** `EfxPalBlackInOut(gPaletteBuffer, startPal, count, ref)`. */
        public fun efxPalBlackInOut(startPal: Int, count: Int, ref: Int)

        /** `EnablePaletteSync()`. */
        public fun enablePaletteSync()
    }

    /** Linear interpolation matching `Interpolate(INTERPOLATE_LINEAR, a, b, cur, max)`. */
    public fun interpolateLinear(a: Int, b: Int, cur: Int, max: Int): Int =
        a + ((b - a) * cur) / max

    /**
     * Ported from src/banim-ekrpopup.c: PutBanimBgIMG
     *
     * Decompresses battle background tiles `gBattleBGDataTable[index * 3]` to `BG_VRAM + 0x8000`.
     */
    public fun putBanimBgImg(env: Env, index: Int) {
        env.lz77UnCompVram(env.battleBgDataPtr(index, 0), BG_IMG_DST_ADDR)
    }

    /**
     * Ported from src/banim-ekrpopup.c: PutBanimBgTSA
     *
     * Decompresses battle background TSA `gBattleBGDataTable[index * 3 + 1]` and copies it to BG3.
     */
    public fun putBanimBgTsa(env: Env, index: Int) {
        env.lz77UnCompWram(env.battleBgDataPtr(index, 1), 0)
        env.efxTmCpyBg(0x1E, 0x14, BG_PAL_START_ROW, 0)
    }

    /**
     * Ported from src/banim-ekrpopup.c: PutBanimBgPAL
     *
     * Decompresses battle background palette `gBattleBGDataTable[index * 3 + 2]` into `PAL_BG(6)`.
     */
    public fun putBanimBgPal(env: Env, index: Int) {
        env.lz77UnCompPalBg6(env.battleBgDataPtr(index, 2))
    }

    /**
     * Ported from src/banim-ekrpopup.c: PutBanimBG
     *
     * Loads battle background IMG, clears trailing VRAM tile, loads TSA/PAL, clears BG0[0],
     * and schedules BG3 + palette sync.
     */
    public fun putBanimBg(env: Env, index: Int) {
        putBanimBgImg(env, index)
        env.cpuFastFill16(0, BG_CLEAR_TILE_ADDR, 0x20)
        putBanimBgTsa(env, index)
        putBanimBgPal(env, index)
        env.setPalBg0Color0(0)
        env.enableBgSync(BG3_SYNC_BIT)
        env.enablePaletteSync()
    }

    /**
     * Ported from src/banim-efxutils.c: EfxChapterMapFadeOUT
     *
     * Unpacks chapter map palette, applies `EfxPalBlackInOut` across BG rows `6..15`, and syncs.
     */
    public fun efxChapterMapFadeOut(env: Env, speed: Int) {
        env.unpackChapterMapPalette()
        env.efxPalBlackInOut(BG_PAL_START_ROW, 10, speed)
        env.enablePaletteSync()
    }

    /**
     * Ported from src/banim-ekrbattlestarting.c: ekrBaStart_8055FE8
     *
     * Fades the chapter map out from `4` to `0x10` over 9 ticks (`timer` `0..8`).
     */
    public fun ekrBaStart8055FE8(env: Env, proc: StartingProcState) {
        efxChapterMapFadeOut(env, interpolateLinear(4, 0x10, proc.timer, 8))
        if (++proc.timer == 0x9) {
            proc.timer = 0
            proc.broken = true
        }
    }

    /**
     * Partially ported from src/banim-ekrbattlestarting.c: ekrBaStart_8056024
     * (unexercised: `gEkrSnowWeather != 0` arm).
     *
     * Sets `gUnknown_0201FAD8`, loads `PutBanimBG(gBanimBG - 1)`, blacks out BG rows `6..15`,
     * and breaks.
     */
    public fun ekrBaStart8056024(env: Env, proc: StartingProcState) {
        env.setUnk201Fad8(if (env.snowWeather() == 0) 0x6 else 0xA)
        putBanimBg(env, env.banimBg() - 1)
        env.efxPalBlackInOut(BG_PAL_START_ROW, 10, 0x10)
        proc.broken = true
    }

    /**
     * Ported from src/banim-ekrbattlestarting.c: ekrBaStart_8056078
     *
     * Fades the unique battle background palette in from `0x10` to `0` over 9 ticks.
     */
    public fun ekrBaStart8056078(env: Env, proc: StartingProcState) {
        val value = interpolateLinear(0x10, 0, proc.timer, 8)
        putBanimBgPal(env, env.banimBg() - 1)
        env.efxPalBlackInOut(BG_PAL_START_ROW, 10, value)
        env.enablePaletteSync()
        if (++proc.timer == 0x9) {
            proc.timer = 0
            proc.broken = true
        }
    }
}
