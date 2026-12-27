package fe8.testing

import fe8.game.bm.EfxDeath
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
 * Differential verification for `BA-death-p2` (`src/banim-efxdeath.c`) against
 * `ram_trace_prologue_kill_anim` (`BA-death-cap`).
 */
class EfxDeadDissolveDifferentialTest {
    @VerifiesPort(
        "NewEfxDead",
        "sub_8052FEC",
        "sub_8053080",
        "NewEfxDeadPika",
        "EfxDeadPikaMain",
        "NewEfxDeadAlpha",
        "EfxDeadAlphaMain",
    )
    @Test
    fun matchesDeadBlinkAndAlphaFadeAgainstCapture() {
        val runDir = Path.of(
            System.getenv("FE8_ASSETS")
                ?: error("FE8_ASSETS not set"),
            "reference/out/ram_trace_prologue_kill_anim",
        )
        val io = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("displayio.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val procs = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val anim1 = Anim().apply { xPosition = 64 }
        val anim2 = Anim().apply { xPosition = 64 }

        var hpBarCount = 0
        var deadExist = 0
        var disabledStatus = false
        var sorted = false
        var bldCnt = 0
        var bldAlpha = 0
        var sfxPlayed = 0
        var sfxXPosition = -1
        var pikaProc: EfxDeath.ProcEfxDead? = null
        var alphaProc: EfxDeath.ProcEfxDead? = null
        var defaultEffectsRestored = false

        lateinit var fx: EfxDeath
        fx = EfxDeath(
            object : EfxDeath.Hooks {
                override fun addHpBarCount(delta: Int) {
                    hpBarCount += delta
                }

                override fun setDeadExist(value: Int) {
                    deadExist = value
                }

                override fun disableEfxStatusUnits(anim: Anim) {
                    disabledStatus = (anim === anim1)
                }

                override fun isBackgroundAndSpellIdle(): Boolean = true

                override fun animSort() {
                    sorted = true
                }

                override fun setBlendConfig(effect: Int, coeffA: Int, coeffB: Int, coeffY: Int) {
                    bldCnt = (bldCnt and 0xFF3F) or ((effect and 3) shl 6)
                    bldAlpha = (coeffA and 0x1F) or ((coeffB and 0x1F) shl 8)
                }

                override fun setBlendTargetA(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int) {
                    val bits = (bg0 and 1) or ((bg1 and 1) shl 1) or ((bg2 and 1) shl 2) or
                        ((bg3 and 1) shl 3) or ((obj and 1) shl 4)
                    bldCnt = (bldCnt and 0xFFE0) or bits
                }

                override fun setBlendTargetB(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int) {
                    val bits = (bg0 and 1) or ((bg1 and 1) shl 1) or ((bg2 and 1) shl 2) or
                        ((bg3 and 1) shl 3) or ((obj and 1) shl 4)
                    bldCnt = (bldCnt and 0xE0FF) or (bits shl 8)
                }

                override fun setTarget2BackdropOn(enabled: Boolean) {
                    bldCnt = if (enabled) bldCnt or 0x2000 else bldCnt and 0xDFFF
                }

                override fun setDefaultColorEffects() {
                    defaultEffectsRestored = true
                }

                override fun playDeadSfx(xPosition: Int) {
                    sfxPlayed++
                    sfxXPosition = xPosition
                }

                override fun onStartDeadPika(anim1: Anim, anim2: Anim) {
                    pikaProc = fx.newEfxDeadPika(anim1, anim2)
                }

                override fun onStartDeadAlpha(anim1: Anim, anim2: Anim) {
                    alphaProc = fx.newEfxDeadAlpha(anim1, anim2)
                }
            },
        )

        // NewEfxDead at f1968
        val dead = fx.newEfxDead(anim1, anim2)
        assertEquals(1, hpBarCount)
        assertEquals(1, deadExist)
        assertTrue(disabledStatus)

        // sub_8052FEC starts efxDeadPika at f1969
        assertTrue(fx.deadWaitAndStartPika(dead))
        assertEquals(0x32, dead.terminator)
        assertTrue(pikaProc != null)

        // Verify exact ProcScr_efxDeadPika blink count for BOTH anim1 and anim2.
        val pika = pikaProc!!
        var pikaTicks = 0
        var hiddenTicks1 = 0
        var visibleTicks1 = 0
        var hiddenTicks2 = 0
        var visibleTicks2 = 0
        while (true) {
            val done = fx.deadPikaMain(pika)
            pikaTicks++
            if ((anim1.state and 0x2) != 0) hiddenTicks1++ else visibleTicks1++
            if ((anim2.state and 0x2) != 0) hiddenTicks2++ else visibleTicks2++
            if (done) break
        }
        assertEquals(42, pikaTicks)
        assertEquals(36, hiddenTicks1)
        assertEquals(6, visibleTicks1)
        assertEquals(36, hiddenTicks2)
        assertEquals(6, visibleTicks2)

        // Extract captured BLDCNT/BLDALPHA progression from displayio.watch.bin (f2000..f2063).
        val capturedBldCnt = io.getShort((2000 - 1) * 0x60 + 0x50).toInt() and 0xFFFF
        val capturedAlphaSeq = mutableListOf<Int>()
        for (f in 2000..2063) {
            val v = io.getShort((f - 1) * 0x60 + 0x52).toInt() and 0xFFFF
            if (capturedAlphaSeq.lastOrNull() != v) capturedAlphaSeq.add(v)
        }
        val capturedRestoreAlpha = io.getShort((2064 - 1) * 0x60 + 0x52).toInt() and 0xFFFF

        // sub_8053080 runs 0x32 (50) frames, starting efxDeadAlpha at timer == 0x1E (30).
        var deadTicks = 0
        while (true) {
            val done = fx.deadMain(dead)
            deadTicks++
            if (deadTicks == 0x1E) {
                assertFalse(done)
                assertTrue(alphaProc != null)
                assertEquals(1, sfxPlayed)
                assertEquals(anim1.xPosition, sfxXPosition)
                assertTrue(sorted)
                assertEquals(0xA, anim1.drawLayerPriority)
                assertEquals(0xA, anim2.drawLayerPriority)
                assertEquals(capturedBldCnt, bldCnt)
                assertEquals(capturedAlphaSeq.first(), bldAlpha)
            }
            if (done) break
        }
        assertEquals(0x32, deadTicks)
        assertEquals(0, hpBarCount)
        assertEquals(0, deadExist)

        // Compare distinct BLDALPHA sequence produced by deadAlphaMain directly against capture.
        val alpha = alphaProc!!
        val producedAlphaSeq = mutableListOf<Int>()
        for (tick in 1..61) {
            val done = fx.deadAlphaMain(alpha)
            if (tick <= 60) {
                assertFalse(done)
                assertEquals(0x400, anim1.oamBase and 0x400)
                assertEquals(0x400, anim2.oamBase and 0x400)
                if (producedAlphaSeq.lastOrNull() != bldAlpha) producedAlphaSeq.add(bldAlpha)
            } else {
                assertTrue(done)
                assertEquals(0x2, anim1.state and 0x2)
                assertEquals(0x2, anim2.state and 0x2)
                assertEquals(0, anim1.oamBase and 0x400)
                assertEquals(0, anim2.oamBase and 0x400)
                assertTrue(defaultEffectsRestored)
            }
        }
        assertEquals(capturedAlphaSeq, producedAlphaSeq)
        assertEquals(0x0010, capturedRestoreAlpha)

        // Confirm ProcScr_efxDead ends at f2019 in the capture (52 frames from f1968).
        var lastDeadFrame = -1
        for (f in 1968..2025) {
            val base = (f - 1) * 0x1B00
            for (i in 0 until 64) {
                if (procs.getInt(base + i * 0x6C) == 0x085B975C) {
                    lastDeadFrame = f
                    break
                }
            }
        }
        assertEquals(2019, lastDeadFrame)
    }
}
