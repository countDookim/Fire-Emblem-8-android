package fe8.testing

import fe8.game.worldmap.GmData
import fe8.game.worldmap.GmScrollManageProc
import fe8.game.worldmap.GmapAutoMuProc
import fe8.game.worldmap.WmNodeData
import fe8.game.worldmap.WorldMapAutoMu
import fe8.game.worldmap.WorldMapMainProc
import fe8.game.worldmap.WorldMapScroll
import fe8.game.RomView
import gba.core.VerifiesPort
import gbafe.core.rng.RngService
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-wmintro-p2` (`StartGmapAutoMu_Type0`, `StartGmScroll`) against
 * `ram_trace_ch3_scout`.
 */
class ChapterWmIntroScrollAndMuDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch3_scout",
    )

    @Test
    @VerifiesPort("StartGmapAutoMu_Type0")
    fun startGmapAutoMuType0MatchesCapturedCh3ProcState() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        val entryArgs = calls.first { it.startsWith("call_StartGmapAutoMu_Type0_1_entry ") }.split(' ')
        val flag = entryArgs[4].toInt(16)
        assertEquals(3, flag)

        val iwBytes = Files.readAllBytes(runDir.resolve("call_StartGmapAutoMu_Type0_1_entry.iwram.bin"))
        val iw = ByteBuffer.wrap(iwBytes).order(ByteOrder.LITTLE_ENDIAN)
        val inputAddr = 0x7D9C
        val input = WorldMapAutoMu.Type0Input(
            unitId = iw.get(inputAddr + 0).toInt(),
            unk01 = iw.get(inputAddr + 1).toInt(),
            srcNode = iw.getShort(inputAddr + 2).toInt(),
            dstNode = iw.getShort(inputAddr + 4).toInt(),
            delay = iw.getShort(inputAddr + 6).toInt(),
            speed = iw.getShort(inputAddr + 8).toInt(),
        )

        val engine = ProcEngine()
        val gmData = GmData(iwBytes, RngService())
        val autoMu = WorldMapAutoMu(engine, gmData)

        val proc = autoMu.startType0(input, flag, parent = null)
        assertNotNull(proc)
        val s = proc!!.state as GmapAutoMuProc
        assertEquals(0, s.kind)
        assertEquals(flag, s.flags)
        assertEquals(input.unitId, s.unitId)
        assertEquals(input.unk01, s.unk38)
        assertEquals(input.srcNode, s.srcA)
        assertEquals(input.dstNode, s.dstA)
        assertEquals(input.delay, s.delay)
        assertEquals(input.speed, s.speed)
    }

    @Test
    @VerifiesPort("StartGmScroll")
    fun startGmScrollMatchesCapturedCh3ProcStateAndCursorDecrement() {
        val entryEw = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("call_StartGmScroll_1_entry.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val exitEw = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("call_StartGmScroll_1_exit.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val procAddr = 0x025888
        val expectedLock = exitEw.getInt(procAddr + 0x30)
        val expectedMoveType = exitEw.getShort(procAddr + 0x34).toInt()
        val expectedXSrc = exitEw.getShort(procAddr + 0x36).toInt()
        val expectedYSrc = exitEw.getShort(procAddr + 0x38).toInt()
        val expectedXDst = exitEw.getShort(procAddr + 0x3A).toInt()
        val expectedYDst = exitEw.getShort(procAddr + 0x3C).toInt()
        val expectedDuration = exitEw.getInt(procAddr + 0x40)
        val expectedDelay = exitEw.getShort(procAddr + 0x48).toInt()
        val entryUnk32 = entryEw.get(0x0251FA).toInt() and 0xFF
        val exitUnk32 = exitEw.get(0x0251FA).toInt() and 0xFF
        assertEquals(0, entryUnk32)
        assertEquals(0xFF, exitUnk32)
        assertEquals(1, expectedMoveType)
        assertEquals(1, expectedLock)
        assertEquals(0x28, expectedYSrc)
        assertEquals(0x48, expectedYDst)
        assertEquals(60 shl 12, expectedDuration)

        val iwBytes = Files.readAllBytes(runDir.resolve("call_StartGmScroll_1_entry.iwram.bin"))
        val rom = RomView.ofRom(
            Files.readAllBytes(
                Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"), "baserom.gba"),
            ),
        )
        val engine = ProcEngine()
        val gmData = GmData(iwBytes, RngService()).apply {
            xCamera = expectedXSrc
            yCamera = expectedYSrc
        }
        val mainProc = engine.start(
            ProcScript("WorldMapMain", listOf(gbafe.proc.ProcScripts.yield())) { WorldMapMainProc() },
            3,
        ).also {
            (it.state as WorldMapMainProc).scrolling.value = exitEw.getInt(0x024F04) or 1
        }
        var cursorUnk32 = entryUnk32
        val scroll = WorldMapScroll(
            engine,
            gmData,
            WmNodeData(rom),
            WorldMapScroll.Hooks(
                mainProc = { mainProc },
                decrementCursorUnk32 = { cursorUnk32 = (cursorUnk32 - 1) and 0xFF },
            ),
        )

        scroll.startGmScroll(
            xStart = -1,
            yStart = -1,
            xEnd = expectedXDst,
            yEnd = expectedYDst,
            speed = expectedDuration ushr 12,
            delay = expectedDelay,
        )

        val manage = engine.find(scroll.scrollManageScript)
        assertNotNull(manage)
        val s = manage!!.state as GmScrollManageProc
        assertEquals(expectedMoveType, s.moveType)
        assertEquals(expectedLock, s.lock)
        assertEquals(expectedXSrc, s.xsrc)
        assertEquals(expectedXDst, s.xdst)
        assertEquals(expectedYSrc, s.ysrc)
        assertEquals(expectedYDst, s.ydst)
        assertEquals(expectedDuration, s.duration)
        assertEquals(expectedDelay, s.delay)
        assertEquals(exitEw.getInt(0x024F04), (mainProc.state as WorldMapMainProc).scrolling.value)
        assertEquals(exitUnk32, cursorUnk32)
    }
}
