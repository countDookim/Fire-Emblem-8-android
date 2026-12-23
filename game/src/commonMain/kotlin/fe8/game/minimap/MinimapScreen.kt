package fe8.game.minimap

import fe8.game.RomView
import fe8.game.bm.BmMap
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.sleep
import gbafe.render.BgHardware

/**
 * Minimap screen drawing and proc lifecycle (`IS-9b`, `src/minimap.c`).
 *
 * Ports `GetMinimapTerrainCellAt`, `GetMinimapObjectCellAt`, `DrawMinimapInternal`,
 * `ApplyMinimapGraphics`, `Minimap_Init`, `Minimap_InitProcVars`, and `StartMinimapPlayerPhase`.
 */
public class MinimapScreen(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val hardware: BgHardware,
    private val map: BmMap,
    /** Terrain tile index mapper (`IS-9a`). */
    public val terrain: MinimapTerrain = MinimapTerrain(map),
    /** Runtime state and preallocated scratch buffers. */
    public val state: MinimapState = MinimapState(),
    /** External lifecycle, sound, and animation hooks (`IS-9c..e`). */
    public val hooks: Hooks = Hooks(),
) {
    /** External callbacks wired by `PlayerPhaseWiring` / `Fe8Boot` and `IS-9c..e`. */
    public class Hooks {
        /** `LockGame()`. */
        public var lockGame: () -> Unit = {}

        /** `UnlockGame()`. */
        public var unlockGame: () -> Unit = {}

        /** `ClearBg0Bg1()`. */
        public var clearBg0Bg1: () -> Unit = {}

        /** `LoadUiFrameGraphics()`. */
        public var loadUiFrameGraphics: () -> Unit = {}

        /** `ResetText()`. */
        public var resetText: () -> Unit = {}

        /** `LoadObjUIGfx()`. */
        public var loadObjUiGfx: () -> Unit = {}

        /** `PlaySoundEffect(songId)`. */
        public var playSoundEffect: (songId: Int) -> Unit = {}

        /** `Minimap_AdjustDisplay(proc)` (`IS-9d`). */
        public var adjustDisplay: (proc: Proc) -> Unit = {}

        /** `Minimap_InitOpenAnim(proc)` (`IS-9c`). */
        public var initOpenAnim: (proc: Proc) -> Unit = {}

        /** `Minimap_OpenAnim(proc)` (`IS-9c`). */
        public var openAnim: (proc: Proc) -> Unit = {}

        /** `InitMinimapFlashPalette()` (`IS-9e`). */
        public var initFlashPalette: () -> Unit = {}

        /** `Minimap_Main(proc)` (`IS-9d`). */
        public var main: (proc: Proc) -> Unit = {}

        /** `Minimap_InitCloseAnim(proc)` (`IS-9c`). */
        public var initCloseAnim: (proc: Proc) -> Unit = {}

        /** `Minimap_CloseAnim(proc)` (`IS-9c`). */
        public var closeAnim: (proc: Proc) -> Unit = {}

        /** `Minimap_AdjustCursorOnClose(proc)` (`IS-9d`). */
        public var adjustCursorOnClose: (proc: Proc) -> Unit = {}
    }

    /** `gProcScr_Minimap` (`src/minimap.c`). */
    public val script: ProcScript = ProcScript(
        "ProcScr_Minimap",
        listOf(
            call { hooks.lockGame() },
            sleep(0),
            call { hooks.clearBg0Bg1() },
            sleep(0),
            call { proc -> init(proc) },
            call { proc -> hooks.adjustDisplay(proc) },
            call { proc -> hooks.initOpenAnim(proc) },
            repeat { proc -> hooks.openAnim(proc) },
            call { hooks.initFlashPalette() },
            repeat { proc -> hooks.main(proc) },
            call { proc -> hooks.initCloseAnim(proc) },
            repeat { proc -> hooks.closeAnim(proc) },
            call { proc -> hooks.adjustCursorOnClose(proc) },
            call { hooks.clearBg0Bg1() },
            sleep(0),
            call { hooks.loadUiFrameGraphics() },
            call { hooks.resetText() },
            call { hooks.loadObjUiGfx() },
            call { hooks.unlockGame() },
            end(),
        ),
    )

    private fun unitAt(x: Int, y: Int): Int {
        if (y < 0 || y >= map.sizeY || x < 0 || x >= map.sizeX) return 0
        return map.unit[y, x] and 0xFF
    }

    /**
     * Returns the byte offset inside [MinimapState.genericBuffer] for the terrain cell at
     * `([x], [y])`.
     *
     * Ported from src/minimap.c: GetMinimapTerrainCellAt
     */
    public fun getMinimapTerrainCellAt(x: Int, y: Int): Int = terrain.tileAt(x, y) * CELL_BYTES

    /**
     * Returns the byte offset inside [MinimapState.genericBuffer] for the unit dot cell at
     * `([x], [y])`, or `0` if the tile has no unit.
     *
     * Ported from src/minimap.c: GetMinimapObjectCellAt
     */
    public fun getMinimapObjectCellAt(x: Int, y: Int): Int {
        val unitId = unitAt(x, y)
        if (unitId == 0) return 0
        val faction = (unitId ushr 6) and 0x3
        val iconOffset = when (faction) {
            FACTION_BLUE -> 0x1D
            FACTION_GREEN -> 0x1F
            FACTION_RED -> 0x1E
            else -> 0
        }
        return iconOffset * CELL_BYTES
    }

    /**
     * Decompresses `gGfx_MinimapTiles` into [MinimapState.genericBuffer] and loads
     * `gPal_MinimapTiles` and `gPal_08A1FFD0` into BG palettes `[palId]` and `[palId] + 1`.
     *
     * Ported from src/minimap.c: ApplyMinimapGraphics
     */
    public fun applyMinimapGraphics(palId: Int = -1) {
        val resolvedPal = if (palId < 0) DEFAULT_PAL_ID else palId
        rom.decompressInto(GFX_MINIMAP_TILES, state.genericBuffer, 0)
        loadBgPalette(PAL_MINIMAP_TILES, resolvedPal)
        loadBgPalette(PAL_MINIMAP_OBJECTS, resolvedPal + 1)
    }

    private fun loadBgPalette(romAddr: Int, palBank: Int) {
        val dstBase = palBank * 16
        for (i in 0 until 16) {
            hardware.palette[dstBase + i] = rom.u16(romAddr + i * 2).toShort()
        }
        hardware.enablePaletteSync()
    }

    /**
     * Assembles 2x2 minimap terrain tiles into `BG_VRAM` and populates `BG1` (terrain) and
     * `BG0` (unit dots) tilemaps.
     *
     * Ported from src/minimap.c: DrawMinimapInternal
     */
    public fun drawMinimapInternal(vramByteOffset: Int = 0, palId: Int = -1) {
        var vramOff = if (vramByteOffset == 0) DEFAULT_VRAM_OFFSET else vramByteOffset
        var chr = (vramOff ushr 5) and 0x3FF
        val resolvedPal = if (palId < 0) DEFAULT_PAL_ID else palId
        val bg0 = hardware.mapBuffer(0)
        val bg1 = hardware.mapBuffer(1)

        var iy = 0
        while (iy < map.sizeY) {
            var ix = 0
            while (ix < map.sizeX) {
                writeQuarterTileBlock(
                    vramOff,
                    getMinimapTerrainCellAt(ix, iy),
                    getMinimapTerrainCellAt(ix + 1, iy),
                    getMinimapTerrainCellAt(ix, iy + 1),
                    getMinimapTerrainCellAt(ix + 1, iy + 1),
                )
                vramOff += TILE_BYTES

                val tmIdx = (iy / 2) * 32 + (ix / 2)
                bg1[tmIdx] = tileRef(chr, resolvedPal)
                chr++

                if (unitAt(ix, iy) != 0 ||
                    unitAt(ix + 1, iy) != 0 ||
                    unitAt(ix, iy + 1) != 0 ||
                    unitAt(ix + 1, iy + 1) != 0
                ) {
                    writeQuarterTileBlock(
                        vramOff,
                        getMinimapObjectCellAt(ix, iy),
                        getMinimapObjectCellAt(ix + 1, iy),
                        getMinimapObjectCellAt(ix, iy + 1),
                        getMinimapObjectCellAt(ix + 1, iy + 1),
                    )
                    vramOff += TILE_BYTES
                    bg0[tmIdx] = tileRef(chr, resolvedPal + 1)
                    chr++
                }
                ix += 2
            }
            iy += 2
        }
    }

    private fun writeQuarterTileBlock(
        vramByteOffset: Int,
        topLeftOff: Int,
        topRightOff: Int,
        botLeftOff: Int,
        botRightOff: Int,
    ) {
        val buf = state.genericBuffer
        val vram = hardware.vram
        var dst = vramByteOffset
        for (row in 0 until 4) {
            val a = topLeftOff + row * 4
            val b = topRightOff + row * 4
            vram[dst++] = buf[a]
            vram[dst++] = buf[a + 1]
            vram[dst++] = buf[b]
            vram[dst++] = buf[b + 1]
        }
        for (row in 0 until 4) {
            val a = botLeftOff + row * 4
            val b = botRightOff + row * 4
            vram[dst++] = buf[a]
            vram[dst++] = buf[a + 1]
            vram[dst++] = buf[b]
            vram[dst++] = buf[b + 1]
        }
    }

    private fun tileRef(chr: Int, pal: Int): Short =
        ((chr and 0x3FF) or ((pal and 0xF) shl 12)).toShort()

    /**
     * Initializes minimap proc radius variables from `gBmMapSize`.
     *
     * Ported from src/minimap.c: Minimap_InitProcVars
     */
    public fun initProcVars(@Suppress("UNUSED_PARAMETER") proc: Proc) {
        state.cameraMoved = 0
        state.xRegionRadius = map.sizeX * 2
        state.yRegionRadius = map.sizeY * 2
    }

    /**
     * Plays open SFX, initializes proc vars, loads minimap graphics, draws tiles, and enables
     * BG0/BG1 sync.
     *
     * Ported from src/minimap.c: Minimap_Init
     */
    public fun init(proc: Proc) {
        hooks.playSoundEffect(SONG_MINIMAP_OPEN)
        initProcVars(proc)
        applyMinimapGraphics(-1)
        drawMinimapInternal(0, -1)
        hardware.enableBgSyncByMask(3)
    }

    /**
     * Starts `gProcScr_Minimap` on `PROC_TREE_3`.
     *
     * Ported from src/minimap.c: StartMinimapPlayerPhase
     */
    public fun startMinimapPlayerPhase(): Proc {
        state.resetProcVars()
        return engine.start(script, PROC_TREE_3)
    }

    /** ROM addresses and constants from `src/minimap.c`. */
    public companion object {
        /** `gGfx_MinimapTiles` ROM address. */
        public const val GFX_MINIMAP_TILES: Int = 0x08A1FBD8

        /** `gPal_MinimapTiles` ROM address. */
        public const val PAL_MINIMAP_TILES: Int = 0x08A1FFB0

        /** `gPal_08A1FFD0` ROM address (unit dot palette). */
        public const val PAL_MINIMAP_OBJECTS: Int = 0x08A1FFD0

        /** `SONG_78` played when opening the minimap. */
        public const val SONG_MINIMAP_OPEN: Int = 0x78

        /** `SONG_79` played when closing the minimap. */
        public const val SONG_MINIMAP_CLOSE: Int = 0x79

        /** Default BG palette bank for minimap terrain (`palId = 3`, objects at `4`). */
        public const val DEFAULT_PAL_ID: Int = 3

        /** Default `BG_VRAM` offset (`+0x20`, `chr = 1`). */
        public const val DEFAULT_VRAM_OFFSET: Int = 0x20

        private const val CELL_BYTES = 0x20
        private const val TILE_BYTES = 0x20
        private const val FACTION_BLUE = 0
        private const val FACTION_GREEN = 1
        private const val FACTION_RED = 2
        private const val PROC_TREE_3 = 3
    }
}
