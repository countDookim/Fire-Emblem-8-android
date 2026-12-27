package fe8.game.bm

/**
 * Screen setup, terrain FX descriptor initialization, and gauge palette/sprite helpers
 * (`src/banim-ekrdispup.c`, `src/banim-ekrgauge.c`).
 */
public class EkrScreenFx(
    private val env: Env,
) {
    /** External hardware, VRAM, palette, text, and child-proc hooks for [EkrScreenFx]. */
    public interface Env {
        /** `GetBattleAnimArenaFlag() == true`. */
        public val isArenaBattle: Boolean

        /** `gEkrDistanceType`. */
        public val distanceType: Int

        /** `gBanimFloorfx[side]`. */
        public fun banimFloorFx(side: Int): Int

        /** `gEkrSnowWeather`. */
        public val snowWeather: Int

        /** `gLCDControlBuffer.dispcnt.mode = mode; obj1dMap = obj1d;`. */
        public fun setDispMode(mode: Int, obj1d: Int)

        /** `SetDispEnable(bg0, bg1, bg2, bg3, obj)`. */
        public fun setDispEnable(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int)

        /** `BG_SetPosition(bg, x, y)`. */
        public fun setBgPosition(bg: Int, x: Int, y: Int)

        /** `SetBackgroundTileDataOffset(bg, offset)`. */
        public fun setBgTileOffset(bg: Int, offset: Int)

        /** `SetBackgroundMapDataOffset(bg, offset)`. */
        public fun setBgMapOffset(bg: Int, offset: Int)

        /** Sets priority for BG0..BG3. */
        public fun setBgPriority(bg: Int, priority: Int)

        /** Clears `gBG0TilemapBuffer..gBG2TilemapBuffer`. */
        public fun clearBgTilemaps012()

        /** Clears `gBG2TilemapBuffer` only (arena path). */
        public fun clearBgTilemap2() {}

        /** `NewEkrTerrainfx(desc)`. */
        public fun startTerrainFx(
            terrainL: Int,
            palL: Int,
            chrL: Int,
            terrainR: Int,
            palR: Int,
            chrR: Int,
            distance: Int,
            bgIndex: Int,
            snowWeather: Int,
        )

        /** Loads text palettes, name/weapon box VRAM, and draws unit HUD text. */
        public fun loadHudTextAndGfx()

        /** `EnablePaletteSync()`. */
        public fun enablePaletteSync()

        /** `BG_EnableSyncByMask(mask)`. */
        public fun enableBgSyncMask(mask: Int)

        /** `SetDefaultColorEffects()`. */
        public fun setDefaultColorEffects()
    }

    /**
     * Configures LCD registers, BG0..3 VRAM/priority offsets, clears BG0..2 tilemaps, starts
     * terrain FX, prepares HUD text/GFX, and enables sync masks.
     *
     * Ported from src/banim-ekrdispup.c: EfxClearScreenFx
     */
    public fun efxClearScreenFx() {
        env.setDispMode(0, 0)
        env.setDispEnable(1, 1, 1, 1, 1)
        env.setBgPosition(0, 0, 0)
        env.setBgPosition(1, 0, 0)
        env.setBgPosition(2, 0, 0)

        env.setBgTileOffset(0, 0)
        env.setBgTileOffset(1, 0)
        env.setBgTileOffset(2, 0)
        env.setBgTileOffset(3, 0x8000)

        env.setBgMapOffset(0, 0x6000)
        env.setBgMapOffset(1, 0x6800)
        env.setBgMapOffset(2, 0x7000)
        env.setBgMapOffset(3, 0x7800)

        for (bg in 0..3) env.setBgPriority(bg, bg)

        env.clearBgTilemaps012()
        if (!env.isArenaBattle) {
            sub8051E00()
        } else {
            env.clearBgTilemap2()
        }
        efxPrepareScreenFx()
        env.enablePaletteSync()
        env.enableBgSyncMask(0x01)
        env.enableBgSyncMask(0x02)
        env.enableBgSyncMask(0x04)
        env.setDefaultColorEffects()
    }

    /**
     * Builds `gEkrTerrainfxDesc` and starts `ProcScr_ekrTerrainfx`.
     *
     * Ported from src/banim-ekrdispup.c: sub_8051E00
     */
    public fun sub8051E00() {
        env.startTerrainFx(
            terrainL = env.banimFloorFx(0),
            palL = 4,
            chrL = 640,
            terrainR = env.banimFloorFx(1),
            palR = 5,
            chrR = 640,
            distance = env.distanceType,
            bgIndex = 2,
            snowWeather = env.snowWeather,
        )
    }

    /**
     * Loads HUD text palettes, name/weapon frame graphics, and unit HUD text.
     *
     * Transcribed from src/banim-ekrdispup.c: EfxPrepareScreenFx (not verified: delegates HUD
     * bitmap/text draws to Env; no per-tile text diff in BA-cap1)
     */
    public fun efxPrepareScreenFx() {
        env.loadHudTextAndGfx()
    }

    /** Pure palette-table and OAM-table selection helpers for [EkrScreenFx]. */
    public companion object {
        /**
         * Copies 11 16-color palette rows indexed by [src] (`0xFF` -> `0xF`) from [paletteTable]
         * into [dst], and clears row `0xC`.
         *
         * Transcribed from src/banim-ekrgauge.c: sub_8050E40 (not verified: palette copy
         * inputs not traced directly in BA-cap1)
         */
        public fun sub8050E40(
            src: ShortArray,
            paletteTable: ShortArray,
            dst: ShortArray,
        ) {
            for (i in 0 until 11) {
                val raw = src[i].toInt() and 0xFFFF
                val palIdx = if (raw == 0xFF) 0x0F else raw
                paletteTable.copyInto(
                    destination = dst,
                    destinationOffset = i * 0x10,
                    startIndex = palIdx * 0x10,
                    endIndex = (palIdx + 1) * 0x10,
                )
            }
            dst.fill(0, fromIndex = 0xC * 0x10, toIndex = 0xD * 0x10)
        }

        /**
         * Selects the `gUnknown_085B955C..085B95D4` HP-gauge OAM table address from sign [a]
         * and variant [b] (`0`, `1`, or `>= 2`).
         *
         * Transcribed from src/banim-ekrgauge.c: sub_8051238 (not verified: table pointer
         * selection not directly diffed in BA-cap1)
         */
        public fun sub8051238(a: Int, b: Int): Int = if (a > 0) {
            when (b) {
                0 -> 0x085B955C
                1 -> 0x085B9574
                else -> 0x085B958C
            }
        } else {
            when (b) {
                0 -> 0x085B95A4
                1 -> 0x085B95BC
                else -> 0x085B95D4
            }
        }
    }
}
