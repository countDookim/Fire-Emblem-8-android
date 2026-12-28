package fe8.testing

import fe8.game.RomView
import fe8.game.worldmap.GmData
import fe8.game.worldmap.GmNodeLinks
import fe8.game.worldmap.GmRouteProc
import fe8.game.worldmap.WmPathData
import fe8.game.worldmap.WorldMapPath
import fe8.game.worldmap.WorldMapRoute
import gba.core.VerifiesPort
import gbafe.core.rng.RngService
import gbafe.proc.ProcEngine
import gbafe.render.BgHardware
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-wmintro-p1` (`AddGmPath`, `AddAndDrawGmPath`,
 * `MapRoute_BeginRouteTransition`, `MapRoute_StartTransition`) against `ram_trace_ch3_scout`.
 */
class WorldMapIntroPathDifferentialTest {
    private val assetsRoot: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))
    private val runDir: Path = assetsRoot.resolve("reference/out/ram_trace_ch3_scout")
    private val rom: RomView by lazy {
        RomView(listOf(0x08000000 to Files.readAllBytes(assetsRoot.resolve("baserom.gba"))))
    }

    @Test
    @VerifiesPort(
        "AddGmPath",
        "AddAndDrawGmPath",
        "MapRoute_BeginRouteTransition",
        "MapRoute_StartTransition",
    )
    fun matchesCapturedCh3WorldMapPathUnlockAndRouteTransition() {
        val entryIwram = Files.readAllBytes(runDir.resolve("call_AddAndDrawGmPath_1_entry.iwram.bin"))
        val exitIwram = Files.readAllBytes(runDir.resolve("call_AddAndDrawGmPath_1_exit.iwram.bin"))
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))

        val addDrawArgs = calls.first { it.startsWith("call_AddAndDrawGmPath_1_entry ") }.split(' ')
        val pathId = addDrawArgs[3].toInt(16)
        val unk = addDrawArgs[4].toInt(16)
        assertEquals(2, pathId)
        assertEquals(0x1E, unk)

        val gmEntry = GmData(entryIwram.copyOf(), RngService())
        val gmExit = GmData(exitIwram, RngService())
        val lenBefore = gmEntry.openPathsLength
        assertEquals(lenBefore + 1, gmExit.openPathsLength)
        assertEquals(pathId, gmExit.openPath(lenBefore))

        val links = GmNodeLinks()
        val wmPath = WorldMapPath(gmEntry, WmPathData(rom))
        val routeState = GmRouteProc().apply {
            bgA = 2
            bgB = 1
        }
        val playedSongs = mutableListOf<Int>()
        val hw = BgHardware()
        val wmRoute = WorldMapRoute(ProcEngine(), hw, rom, gmEntry) { playedSongs += it }

        var gotoLabel = -1
        wmPath.addAndDrawGmPath(pathId, unk, links) { dur ->
            wmRoute.mapRouteBeginRouteTransition(routeState, dur) { gotoLabel = it }
        }

        // gGMData.openPaths matches captured exit IWRAM byte-for-byte on length & added slot.
        assertEquals(gmExit.openPathsLength, gmEntry.openPathsLength)
        assertEquals(gmExit.openPath(lenBefore), gmEntry.openPath(lenBefore))

        // Verify MapRoute_BeginRouteTransition against captured GmRouteProc exit EWRAM.
        val routeExitEwram = ByteBuffer.wrap(
            Files.readAllBytes(runDir.resolve("call_MapRoute_BeginRouteTransition_1_exit.ewram.bin")),
        ).order(ByteOrder.LITTLE_ENDIAN)
        val routeAddr = 0x250F0
        assertEquals(routeExitEwram.get(routeAddr + 0x32).toInt() and 0xFF, routeState.unk32 and 0xFF)
        assertEquals(routeExitEwram.getShort(routeAddr + 0x3C).toInt(), routeState.unk3c)
        assertEquals(routeExitEwram.getShort(routeAddr + 0x3E).toInt(), routeState.unk3e)
        assertEquals(1, gotoLabel)

        // Check unk < 2 fast path on MapRoute_BeginRouteTransition.
        val fastState = GmRouteProc().apply { unk32 = 1 }
        var fastGoto = -1
        wmRoute.mapRouteBeginRouteTransition(fastState, 1) { fastGoto = it }
        assertEquals(3, fastState.flags)
        assertEquals(0, fastState.unk32 and 1)
        assertEquals(-1, fastGoto)

        // Check AddGmPath full-list return (true).
        gmEntry.openPathsLength = 0x20
        assertTrue(wmPath.addGmPath(pathId, links))

        // Check MapRoute_StartTransition clears bgB, sets BG sync bit, plays SONG_310 (0x310).
        hw.mapBuffer(routeState.bgB).fill(0x55)
        assertFalse(wmRoute.mapRouteStartTransition(routeState))
        assertTrue(hw.mapBuffer(routeState.bgB).all { v -> v.toInt() == 0 })
        assertTrue((hw.modifiedBgs and (1 shl routeState.bgB)) != 0)
        assertEquals(listOf(0x310), playedSongs)
    }
}
