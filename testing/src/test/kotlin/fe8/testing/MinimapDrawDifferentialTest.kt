package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BmMap
import fe8.game.bm.BmSt
import fe8.game.bm.ChapterData
import fe8.game.minimap.MinimapScreen
import fe8.game.minimap.MinimapState
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.proc.ProcEngine
import gbafe.render.BgHardware
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-9b` (`GetMinimapTerrainCellAt`, `GetMinimapObjectCellAt`,
 * `DrawMinimapInternal`, `ApplyMinimapGraphics`, `Minimap_Init`, `Minimap_InitProcVars`,
 * `StartMinimapPlayerPhase`) against `ram_trace_prologue_minimap` and `ram_trace_ch6_minimap`.
 */
class MinimapDrawDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private data class Fixture(
        val rom: RomView,
        val map: BmMap,
        val hardware: BgHardware,
        val engine: ProcEngine,
        val screen: MinimapScreen,
        val state: MinimapState,
        val entryEwram: ByteArray,
        val exitEwram: ByteArray,
        val exitPal: ByteArray,
        val sfxPlayed: MutableList<Int>,
    )

    private fun loadFixture(run: String, chapterId: Int): Fixture {
        assumeTrue(ref.available && romFile.isFile, "ROM / mGBA reference data not present")
        val rom = RomView.ofRom(romFile.readBytes())
        val map = BmMap(rom, ChapterData(rom), BmSt())
        map.initChapterMap(chapterId)
        val runData = ref.run(run)
        val entryEwram = runData.region("call_DrawMinimapInternal_1_entry", "ewram")
        val exitEwram = runData.region("call_DrawMinimapInternal_1_exit", "ewram")
        val exitPal = runData.region("call_DrawMinimapInternal_1_exit", "pal")
        seedMapPool(entryEwram, BM_MAP_TERRAIN_PTR, map.sizeX, map.sizeY, map.terrain)
        seedMapPool(entryEwram, BM_MAP_UNIT_PTR, map.sizeX, map.sizeY, map.unit)

        val hardware = BgHardware()
        val engine = ProcEngine()
        val state = MinimapState()
        val sfxPlayed = mutableListOf<Int>()
        val screen = MinimapScreen(engine, rom, hardware, map, state = state)
        screen.hooks.playSoundEffect = { sfxPlayed += it }
        return Fixture(rom, map, hardware, engine, screen, state, entryEwram, exitEwram, exitPal, sfxPlayed)
    }

    private fun seedMapPool(
        ewram: ByteArray,
        ptrAddr: Int,
        sizeX: Int,
        sizeY: Int,
        pool: BmMap.Pool,
    ) {
        val rowPtrTable = u32(ewram, ptrAddr - EWRAM_BASE)
        for (y in 0 until sizeY) {
            val rowAddr = u32(ewram, rowPtrTable - EWRAM_BASE + y * 4)
            val rowOff = rowAddr - EWRAM_BASE
            for (x in 0 until sizeX) {
                pool[y, x] = ewram[rowOff + x].toInt() and 0xFF
            }
        }
    }

    private fun u16(bytes: ByteArray, off: Int): Int =
        (bytes[off].toInt() and 0xFF) or ((bytes[off + 1].toInt() and 0xFF) shl 8)

    private fun u32(bytes: ByteArray, off: Int): Int =
        (bytes[off].toInt() and 0xFF) or
            ((bytes[off + 1].toInt() and 0xFF) shl 8) or
            ((bytes[off + 2].toInt() and 0xFF) shl 16) or
            ((bytes[off + 3].toInt() and 0xFF) shl 24)

    @Test
    @VerifiesPort("GetMinimapTerrainCellAt")
    fun `getMinimapTerrainCellAt matches tile index times 0x20`() {
        val f = loadFixture("ram_trace_prologue_minimap", chapterId = 0)
        val expected = f.screen.terrain.tileAt(3, 4) * 0x20
        assertEquals(expected, f.screen.getMinimapTerrainCellAt(3, 4))
    }

    @Test
    @VerifiesPort("GetMinimapObjectCellAt")
    fun `getMinimapObjectCellAt returns 0 for empty tile and faction cell offsets for units`() {
        val f = loadFixture("ram_trace_ch6_minimap", chapterId = 7)
        f.map.unit[0, 0] = 0
        f.map.unit[0, 1] = 0x01 // blue
        f.map.unit[0, 2] = 0x41 // green
        f.map.unit[0, 3] = 0x81 // red
        assertEquals(0, f.screen.getMinimapObjectCellAt(0, 0))
        assertEquals(0x1D * 0x20, f.screen.getMinimapObjectCellAt(1, 0))
        assertEquals(0x1F * 0x20, f.screen.getMinimapObjectCellAt(2, 0))
        assertEquals(0x1E * 0x20, f.screen.getMinimapObjectCellAt(3, 0))
    }

    @Test
    @VerifiesPort("ApplyMinimapGraphics")
    fun `applyMinimapGraphics matches gGenericBuffer and BG palettes 3 and 4`() {
        val f = loadFixture("ram_trace_prologue_minimap", chapterId = 0)
        f.screen.applyMinimapGraphics(-1)
        val gbufOff = GENERIC_BUFFER_ADDR - EWRAM_BASE
        for (i in 0 until 0xE00) {
            assertEquals(
                f.exitEwram[gbufOff + i],
                f.state.genericBuffer[i],
                "gGenericBuffer[$i] mismatch",
            )
        }
        val palBufOff = PAL_BUFFER_ADDR - EWRAM_BASE
        for (i in 0 until 32) {
            val idx = 3 * 16 + i
            assertEquals(
                u16(f.exitEwram, palBufOff + idx * 2).toShort(),
                f.hardware.palette[idx],
                "BG pal entry $idx mismatch",
            )
        }
    }

    @Test
    @VerifiesPort("DrawMinimapInternal")
    fun `drawMinimapInternal matches BG0 and BG1 tilemaps for prologue and ch6`() {
        for ((run, ch) in listOf("ram_trace_prologue_minimap" to 0, "ram_trace_ch6_minimap" to 7)) {
            val f = loadFixture(run, ch)
            f.screen.applyMinimapGraphics(-1)
            f.screen.drawMinimapInternal(0, -1)

            val bg0Off = BG0_TM_ADDR - EWRAM_BASE
            val bg1Off = BG1_TM_ADDR - EWRAM_BASE
            val bg0 = f.hardware.mapBuffer(0)
            val bg1 = f.hardware.mapBuffer(1)
            val blocksX = (f.map.sizeX + 1) / 2
            val blocksY = (f.map.sizeY + 1) / 2
            for (by in 0 until blocksY) {
                for (bx in 0 until blocksX) {
                    val idx = by * 32 + bx
                    assertEquals(
                        u16(f.exitEwram, bg1Off + idx * 2).toShort(),
                        bg1[idx],
                        "$run BG1[$bx,$by]",
                    )
                    assertEquals(
                        u16(f.exitEwram, bg0Off + idx * 2).toShort(),
                        bg0[idx],
                        "$run BG0[$bx,$by]",
                    )
                }
            }
        }
    }

    @Test
    @VerifiesPort("Minimap_InitProcVars")
    fun `initProcVars sets cameraMoved 0 and region radii to size times 2`() {
        val f = loadFixture("ram_trace_ch6_minimap", chapterId = 7)
        val proc = f.engine.start(f.screen.script, 3)
        f.state.cameraMoved = 1
        f.screen.initProcVars(proc)
        assertEquals(0, f.state.cameraMoved)
        assertEquals(f.map.sizeX * 2, f.state.xRegionRadius)
        assertEquals(f.map.sizeY * 2, f.state.yRegionRadius)
    }

    @Test
    @VerifiesPort("Minimap_Init")
    fun `init plays open SFX, loads graphics, draws minimap, and syncs BG0 and BG1`() {
        val f = loadFixture("ram_trace_prologue_minimap", chapterId = 0)
        val proc = f.engine.start(f.screen.script, 3)
        f.screen.init(proc)
        assertEquals(listOf(MinimapScreen.SONG_MINIMAP_OPEN), f.sfxPlayed)
        assertEquals(3, f.hardware.modifiedBgs and 3)
        assertTrue(f.hardware.mapBuffer(1)[0] != 0.toShort())
    }

    @Test
    @VerifiesPort("StartMinimapPlayerPhase")
    fun `startMinimapPlayerPhase resets proc vars and starts script on tree 3`() {
        val f = loadFixture("ram_trace_prologue_minimap", chapterId = 0)
        f.state.cameraMoved = 1
        val proc = f.screen.startMinimapPlayerPhase()
        assertEquals(0, f.state.cameraMoved)
        assertEquals(3, proc.rootIndex)
    }

    private companion object {
        const val EWRAM_BASE = 0x02000000
        const val GENERIC_BUFFER_ADDR = 0x02020188
        const val PAL_BUFFER_ADDR = 0x020228A8
        const val BG0_TM_ADDR = 0x02022CA8
        const val BG1_TM_ADDR = 0x020234A8
        const val BM_MAP_UNIT_PTR = 0x0202E4D8
        const val BM_MAP_TERRAIN_PTR = 0x0202E4DC
    }
}
