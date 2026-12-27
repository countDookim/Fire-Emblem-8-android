package fe8.testing

import fe8.game.bm.EkrMainMini
import fe8.game.bm.EkrTerrainFx
import gba.core.VerifiesPort
import gbafe.anim.Anim
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `BA-reel-p2` (`EkrTerrainFx`) against `ram_trace_title_idle_reel`.
 */
class EkrTerrainFxDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_title_idle_reel",
    )

    private fun hasProc(frame: Int, addr: Int): Boolean {
        val ew = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("f%05d.ewram.bin".format(frame))))
            .order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 64) {
            if (ew.getInt(0x24E68 + i * 0x6C) == addr) return true
        }
        return false
    }

    private class FakeEnv : EkrTerrainFx.Env {
        var nextRoundApplied = 0
        var chienChrCount = 0
        var startedProcs = 0
        var endedProcs = 0
        val copied = mutableListOf<Triple<Int, Int, Int>>()

        override fun applyNextRoundFrame(desc: EkrMainMini.Desc, anim: Anim) {
            nextRoundApplied++
            anim.pImgSheet = 0x08C0B2FC
        }
        override fun registerChienChr(anim: Anim) { chienChrCount++ }
        override fun startTerrainProcs(desc: EkrTerrainFx.TerrainDesc) { startedProcs++ }
        override fun endTerrainProcs(desc: EkrTerrainFx.TerrainDesc) { endedProcs++ }
        override fun copyBgTm(dstOffset: Int, width: Int, height: Int) {
            copied.add(Triple(dstOffset, width, height))
        }
    }

    private fun readMiniDesc(frame: Int): ByteBuffer {
        val ew = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("f%05d.ewram.bin".format(frame))))
            .order(ByteOrder.LITTLE_ENDIAN)
        return ew
    }

    private fun readProcInt(frame: Int, addr: Int, off: Int): Int? {
        val ew = readMiniDesc(frame)
        for (i in 0 until 64) {
            val base = 0x24E68 + i * 0x6C
            if (ew.getInt(base) == addr) return ew.getInt(base + off)
        }
        return null
    }

    @Test
    @VerifiesPort(
        "EkrMainMini_C01_Blocking",
        "EkrMainMini_C0D_ExecNextRoundAfterAttack",
        "EkrMainMini_CheckBlocking",
        "EkrMainMini_EndBlock",
        "NewEkrTerrainfx",
        "EndEkrTerrainfx",
    )
    fun matchesBlockingRoundLoopAndTerrainFx() {
        // Confirm Class Reel runs ekrsubAnimeEmulator alongside EkrUnitMainMini and
        // sprite-backed terrain (bg_index == -1 -> terrain procs active).
        assertTrue(hasProc(1860, 0x08758A30)) // ProcScr_ekrsubAnimeEmulator
        assertTrue(hasProc(1860, 0x085B9DC4)) // ProcScr_EkrUnitMainMini
        assertEquals(0x00700002, readProcInt(1860, 0x085B9DC4, 0x2C))
        assertEquals(0x00880006, readProcInt(9720, 0x085B9DC4, 0x2C))
        assertFalse(hasProc(9780, 0x085B9DC4))

        val env = FakeEnv()
        val a1 = Anim().apply { state2 = 0; pScrCurrent = 0x100 }
        val a2 = Anim().apply { state2 = 1 shl 8 }
        val desc = EkrMainMini.Desc(anim1 = a1, anim2 = a2)

        // 1. C01 blocking, checkBlocking, endBlock
        EkrTerrainFx.c01Blocking(a1)
        assertTrue(EkrTerrainFx.checkBlocking(desc))
        assertEquals(0x100, a1.pScrCurrent)

        EkrTerrainFx.endBlock(desc)
        assertTrue((a1.state3 and EkrTerrainFx.ANIM_BIT3_HIT_EFFECT_APPLIED) != 0)
        assertTrue((a2.state3 and EkrTerrainFx.ANIM_BIT3_HIT_EFFECT_APPLIED) != 0)

        EkrTerrainFx.c01Blocking(a1)
        assertFalse(EkrTerrainFx.checkBlocking(desc))
        assertEquals(0x104, a1.pScrCurrent)

        // 2. C0D next round (layer 0 executes; layer 1 skips)
        EkrTerrainFx.c0dExecNextRound(env, desc, a2)
        assertEquals(0, env.nextRoundApplied)
        EkrTerrainFx.c0dExecNextRound(env, desc, a1)
        assertEquals(1, env.nextRoundApplied)
        assertEquals(1, env.chienChrCount)
        assertEquals(0x08C0B2FC, desc.imgSheet)

        // 3. NewEkrTerrainfx / EndEkrTerrainfx (sprite-backed)
        val tDesc = EkrTerrainFx.TerrainDesc(distance = EkrTerrainFx.EKR_DISTANCE_CLOSE, bgIndex = -1)
        EkrTerrainFx.newEkrTerrainFx(env, tDesc)
        assertEquals(1, env.startedProcs)
        assertTrue(tDesc.proc1Active && tDesc.proc2Active)
        EkrTerrainFx.endEkrTerrainFx(env, tDesc)
        assertEquals(1, env.endedProcs)
        assertFalse(tDesc.proc1Active || tDesc.proc2Active)

        // 4. PutTiles & BanimCopyBgTM (Transcribed; BG2 path unexercised in Class Reel).
        EkrTerrainFx.putTiles(env, tDesc)
        assertEquals(listOf(Triple(33, 15, 5), Triple(48, 15, 5)), env.copied)

        env.copied.clear()
        EkrTerrainFx.banimCopyBgTm(env, EkrTerrainFx.EKR_DISTANCE_FAR, 0)
        EkrTerrainFx.banimCopyBgTm(env, EkrTerrainFx.EKR_DISTANCE_CLOSE, 1)
        assertEquals(
            listOf(Triple(0x35A + 29, 15, 5), Triple(0x35A + 48, 15, 5)),
            env.copied,
        )
    }
}
