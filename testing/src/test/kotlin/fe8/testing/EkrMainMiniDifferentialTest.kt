package fe8.testing

import fe8.game.bm.EkrMainMini
import gba.core.VerifiesPort
import gbafe.anim.Anim
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `BA-reel-p1` (`EkrMainMini`) against `ram_trace_title_idle_reel`.
 */
class EkrMainMiniDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_title_idle_reel",
    )

    private fun hasProc(frame: Int, addr: Int): Boolean = readProcInt(frame, addr, 0) != null

    private fun readProcInt(frame: Int, addr: Int, off: Int): Int? {
        val ew = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("f%05d.ewram.bin".format(frame))))
            .order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 64) {
            val base = 0x24E68 + i * 0x6C
            if (ew.getInt(base) == addr) return ew.getInt(base + off)
        }
        return null
    }

    private class FakeEnv : EkrMainMini.Env {
        val events = mutableListOf<String>()
        var deletedCount = 0
        var chienChrCount = 0
        var c01Count = 0
        var c0dCount = 0

        override fun animClearAll() { events.add("clearAll") }
        override fun startAnimeDrvProc() { events.add("startDrv") }
        override fun endAnimeDrvProc() { events.add("endDrv") }
        override fun startUnitMainMiniProc(desc: EkrMainMini.Desc) { events.add("startMini") }
        override fun endUnitMainMiniProc(desc: EkrMainMini.Desc) { events.add("endMini") }
        override fun createAnimForMini(desc: EkrMainMini.Desc, layer: Int): Anim = Anim()
        override fun deleteAnim(anim: Anim?) { if (anim != null) deletedCount++ }
        override fun loadMiniBanimAssets(desc: EkrMainMini.Desc) { events.add("load:${desc.bid}") }
        override fun registerChienChr(anim: Anim) { chienChrCount++ }
        override fun onCommand01Blocking(desc: EkrMainMini.Desc, anim: Anim) { c01Count++ }
        override fun onCommand0DNextRound(desc: EkrMainMini.Desc, anim: Anim) { c0dCount++ }
    }

    @Test
    @VerifiesPort(
        "NewEkrUnitMainMini",
        "EndEkrMainMini",
        "EkrMainMini_Loop",
        "EkrMainMini_InitAnim",
        "EkrMainMini_UpdateAnim",
        "EkrMainMini_ExecCommands",
        "NewEfxAnimeDrvProc",
        "EndEfxAnimeDrvProc",
    )
    fun matchesClassReelMiniDriverLifecycle() {
        // Confirm ProcScr_EfxAnimeDrv (0x085B9DAC) & ProcScr_EkrUnitMainMini (0x085B9DC4)
        // and read real captured proc fields from f1560/f1860/f9720.
        assertEquals(0x00430000, readProcInt(1560, 0x085B9DAC, 0x48))
        assertEquals(0x0000034F, readProcInt(1560, 0x085B9DAC, 0x4C))
        val cap1860 = readProcInt(1860, 0x085B9DC4, 0x2C)!!
        val cap9720 = readProcInt(9720, 0x085B9DC4, 0x2C)!!
        assertEquals(0x00700002, cap1860)
        assertEquals(0x00880006, cap9720)
        assertFalse(hasProc(9840, 0x085B9DAC))

        val env = FakeEnv()
        EkrMainMini.newEfxAnimeDrvProc(env)
        assertEquals(listOf("startDrv", "clearAll"), env.events)

        val capBid = cap1860 and 0xFFFF
        val capX = (cap1860 ushr 16) and 0xFFFF
        val desc = EkrMainMini.Desc(bid = capBid, x = capX, y = 0x58, oam2Chr = 0x200, oam2Pal = 7)
        EkrMainMini.newEkrUnitMainMini(env, desc)
        assertTrue(desc.procActive)
        assertEquals(1, desc.valid)
        assertNotNull(desc.anim1)
        assertNotNull(desc.anim2)
        val expectedOam2 = (7 shl 12) or 0x200
        assertEquals(expectedOam2, desc.anim1!!.oam2Base)
        assertEquals(capX, desc.anim1!!.xPosition)

        // UpdateAnim shifts position to captured f9720 X (0x88) and updates OAM2
        val newX = (cap9720 ushr 16) and 0xFFFF
        desc.x = newX
        desc.oam2Chr = 0x220
        EkrMainMini.ekrMainMiniUpdateAnim(env, desc)
        assertEquals(newX, desc.anim2!!.xPosition)
        assertEquals((7 shl 12) or 0x220, desc.anim2!!.oam2Base)

        // Loop drains queued commands & registers deferred sheet graphics.
        val a1 = desc.anim1!!
        a1.commandQueue[0] = EkrMainMini.ANIM_CMD_WAIT_01
        a1.commandQueue[1] = EkrMainMini.ANIM_CMD_WAIT_0D
        a1.commandQueueSize = 2
        a1.state3 = EkrMainMini.ANIM_BIT3_COMMAND or EkrMainMini.ANIM_BIT3_FRAME
        a1.pImgSheet = 0x08C4A7D4
        EkrMainMini.ekrMainMiniLoop(env, desc)
        assertEquals(1, env.c01Count)
        assertEquals(1, env.c0dCount)
        assertEquals(1, env.chienChrCount)
        assertEquals(0x08C4A7D4, desc.imgSheet)
        assertEquals(0, a1.commandQueueSize)

        // EndEkrMainMini & EndEfxAnimeDrvProc
        EkrMainMini.endEkrMainMini(env, desc)
        assertNull(desc.anim1)
        assertNull(desc.anim2)
        assertFalse(desc.procActive)
        assertEquals(0, desc.valid)
        assertEquals(2, env.deletedCount)

        EkrMainMini.endEfxAnimeDrvProc(env)
        assertTrue(env.events.contains("endDrv"))
    }
}
