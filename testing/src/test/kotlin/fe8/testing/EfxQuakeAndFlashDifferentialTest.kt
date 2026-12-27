package fe8.testing

import fe8.game.bm.EfxFlashUnit
import fe8.game.bm.EfxQuake
import gba.core.VerifiesPort
import gbafe.anim.Anim
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `BA-p6b` (`EfxQuake` and `EfxFlashUnit`) against
 * `ram_trace_prologue_attack_gfx` and `ram_trace_prologue_battle_gfx` (`BA-cap1`).
 */
class EfxQuakeAndFlashDifferentialTest {
    @VerifiesPort(
        "NewEfxQuake",
        "efxQuake_Loop",
        "NewEfxHitQuake",
        "efxHitQuake_Loop",
        "NewEfxFlashUnit",
        "EfxFlashUnitMain",
        "EfxFlashUnitRestorePal",
        "NewEfxFlashHPBar",
    )
    @Test
    fun matchesHitQuakeVectorsAndUnitFlashLifecycleAgainstBaCap1() {
        val base = Path.of(
            System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
            "reference/out",
        )
        val atkDir = base.resolve("ram_trace_prologue_attack_gfx")
        val q2Watch = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("quake2.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val ioWatch = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("displayio.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val romBytes = Files.readAllBytes(
            Path.of(System.getenv("FE8_ASSETS")!!, "baserom.gba"),
        )
        val rom = ByteBuffer.wrap(romBytes).order(ByteOrder.LITTLE_ENDIAN)

        // Read gEfxQuakeVecs2 (kind 3, 37 s16 values / 18 pairs + INT16_MAX terminator).
        val vec = ShortArray(37) { i -> rom.getShort(0x0DA570 + i * 2) }
        // Confirm terminator.
        assertEquals(0x7FFF, vec[36].toInt())

        val animL = Anim()
        val animR = Anim()
        var bg2X = 0
        var bg2Y = 0
        var bg0X = 0
        var bg0Y = 0
        var gaugeOffX = 0
        var gaugeOffY = 0
        var dispOffX = 0
        var dispOffY = 0
        var lastFrontX0 = 0
        var lastFrontY0 = 0

        val quake = EfxQuake(
            object : EfxQuake.Env {
                override val farAttackExist: Int = 0
                override val distanceType: Int = 0
                override val bgPosition: Int = 0
                override fun xPosReal(side: Int): Int = if (side == 0) 64 else 176
                override fun yPosReal(side: Int): Int = 88
                override val bg0QuakeX: Int = 0
                override val bg0QuakeY: Int = 0
                override fun setBg2QuakeVec(x: Int, y: Int) {
                    bg2X = x
                    bg2Y = y
                }

                override fun setBgPosition(bg: Int, x: Int, y: Int) {
                    if (bg == 0) {
                        bg0X = x
                        bg0Y = y
                    } else if (bg == 2) {
                        bg2X = x
                        bg2Y = y
                    }
                }

                override fun setFrontAnimPosition(side: Int, x: Int, y: Int) {
                    if (side == 0) {
                        lastFrontX0 = x
                        lastFrontY0 = y
                    }
                }

                override fun setGaugeOffset(x: Int, y: Int) {
                    gaugeOffX = x
                    gaugeOffY = y
                }

                override fun setDispUpPosition(x: Int, y: Int) {
                    dispOffX = x
                    dispOffY = y
                }

                override fun quakeVec(kind: Int): ShortArray = vec
                override fun frontAnim(side: Int): Anim = if (side == 0) animL else animR
            },
        )

        // Verify NewEfxQuake / efxQuake_Loop.
        val qProc = quake.newEfxQuake(0)
        assertNotNull(qProc)
        assertEquals(1, quake.quakeExist)
        var qSteps = 0
        while (!quake.quakeLoop(qProc!!)) {
            assertEquals(vec[qSteps * 2].toInt(), bg2X)
            assertEquals(vec[qSteps * 2 + 1].toInt(), bg2Y)
            assertEquals(64 + bg2X, lastFrontX0)
            assertEquals(88 - bg2Y, lastFrontY0)
            qSteps++
        }
        assertEquals(18, qSteps)
        assertEquals(0, quake.quakeExist)
        assertEquals(0, bg2X)
        assertEquals(0, bg2Y)

        // Verify NewEfxHitQuake / efxHitQuake_Loop directly against BA-cap1 quake2 & BG2OFS.
        val hitProc = quake.newEfxHitQuake(animL, animR, 3)
        assertNotNull(hitProc)
        assertEquals(1, quake.hitQuakeExist)
        val capFirstQuakeX = q2Watch.getShort((1578 - 1) * 4).toInt()
        val capFirstQuakeY = q2Watch.getShort((1578 - 1) * 4 + 2).toInt()
        val capFirstBg2X = ioWatch.getShort((1579 - 1) * 0x60 + 0x18).toInt() and 0x1FF
        val capNegBg2X = ioWatch.getShort((1584 - 1) * 0x60 + 0x18).toInt() and 0x1FF

        assertFalse(quake.hitQuakeLoop(hitProc!!))
        assertEquals(capFirstQuakeX, bg2X)
        assertEquals(capFirstQuakeY, bg2Y)
        assertEquals(capFirstBg2X, bg2X and 0x1FF)
        assertEquals(capFirstQuakeX, bg0X)
        assertEquals(-capFirstQuakeX, gaugeOffX)
        assertEquals(-capFirstQuakeY, dispOffY)
        // Step through remaining entries; check negative offset matches f1584 (509 == -3 & 0x1FF).
        var sawNeg = false
        while (!quake.hitQuakeLoop(hitProc)) {
            if ((bg2X and 0x1FF) == capNegBg2X) sawNeg = true
        }
        assertTrue(sawNeg)
        assertEquals(0, quake.hitQuakeExist)
        assertEquals(0, bg0X)
        assertEquals(0, bg0Y)
        assertEquals(0, gaugeOffY)
        assertEquals(0, dispOffX)

        // Verify EfxFlashUnit & NewEfxFlashHPBar.
        var flashedPos = -1
        var restoredPos = -1
        var palSyncs = 0
        val flash = EfxFlashUnit(
            object : EfxFlashUnit.Env {
                override fun animPosition(anim: Anim): Int = if (anim === animL) 0 else 1
                override fun copyFlashUnitPalette(pos: Int) {
                    flashedPos = pos
                }

                override fun restoreUnitPalette(pos: Int) {
                    restoredPos = pos
                }

                override fun enablePaletteSync() {
                    palSyncs++
                }
            },
        )

        val fProc = flash.newEfxFlashUnit(animL, 2, 4, 0)
        assertEquals(2, fProc.terminator)
        assertEquals(4, fProc.terminator2)
        assertEquals(0, fProc.unk29)
        assertFalse(flash.flashUnitMain(fProc))
        assertEquals(-1, flashedPos)
        assertFalse(flash.flashUnitMain(fProc))
        assertEquals(0, flashedPos)
        assertFalse(flash.flashUnitMain(fProc))
        assertTrue(flash.flashUnitMain(fProc))
        assertTrue(flash.flashUnitRestorePal(fProc))
        assertEquals(0, restoredPos)
        assertEquals(4, palSyncs)

        val hpProcZero = flash.newEfxFlashHpBar(animR, 0, 5)
        assertTrue(hpProcZero.brokeImmediately)
        val hpProcWait = flash.newEfxFlashHpBar(animR, 2, 5)
        assertFalse(hpProcWait.brokeImmediately)
    }
}
