package fe8.testing

import fe8.game.worldmap.GmData
import fe8.game.worldmap.GmapAutoMuProc
import fe8.game.worldmap.WorldMapAutoMu
import gba.core.VerifiesPort
import gbafe.core.rng.RngService
import gbafe.proc.ProcEngine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-wmintro-p2` (`StartGmapAutoMu_Type0`) against `ram_trace_ch3_scout`.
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
}
