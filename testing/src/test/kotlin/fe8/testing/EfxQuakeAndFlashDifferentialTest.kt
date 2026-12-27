package fe8.testing

import fe8.game.bm.EfxFlashUnit
import fe8.game.bm.EfxQuake
import gba.core.VerifiesPort
import gbafe.anim.Anim
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `BA-p6b` (`EfxQuake` and `EfxFlashUnit`) directly against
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
    fun matchesQuakeAndFlashAgainstBaCap1() {
        val base = Path.of(
            System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
            "reference/out",
        )
        val atkDir = base.resolve("ram_trace_prologue_attack_gfx")
        val batDir = base.resolve("ram_trace_prologue_battle_gfx")
        val romBytes = Files.readAllBytes(Path.of(System.getenv("FE8_ASSETS")!!, "baserom.gba"))
        val rom = ByteBuffer.wrap(romBytes).order(ByteOrder.LITTLE_ENDIAN)

        // Read vector tables from baserom.gba:
        // - gUnknown_080DA4BA (NewEfxQuake kind 0: 17 s16 values / 8 pairs + INT16_MAX)
        // - gEfxQuakeVecs2 (NewEfxHitQuake kind 3: 37 s16 values / 18 pairs + INT16_MAX)
        val quakeVec0 = ShortArray(17) { i -> rom.getShort(0x0DA4BA + i * 2) }
        val hitVec3 = ShortArray(37) { i -> rom.getShort(0x0DA570 + i * 2) }
        assertEquals(0x7FFF, quakeVec0[16].toInt())
        assertEquals(0x7FFF, hitVec3[36].toInt())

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
        var quakeLookupKind = -1
        var hitLookupKind = -1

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

                override fun setFrontAnimPosition(side: Int, x: Int, y: Int) {}
                override fun setGaugeOffset(x: Int, y: Int) {
                    gaugeOffX = x
                    gaugeOffY = y
                }

                override fun setDispUpPosition(x: Int, y: Int) {
                    dispOffX = x
                    dispOffY = y
                }

                override fun quakeVec(kind: Int): ShortArray {
                    quakeLookupKind = kind
                    return quakeVec0
                }

                override fun hitQuakeVec(kind: Int): ShortArray {
                    hitLookupKind = kind
                    return hitVec3
                }

                override fun frontAnim(side: Int): Anim = if (side == 0) animL else animR
            },
        )

        // 1. Verify NewEfxQuake / efxQuake_Loop against battle_gfx f14732..f14740.
        val batQ2 = ByteBuffer.wrap(Files.readAllBytes(batDir.resolve("quake2.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val batIo = ByteBuffer.wrap(Files.readAllBytes(batDir.resolve("displayio.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val batProcs = ByteBuffer.wrap(Files.readAllBytes(batDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        // Confirm ProcScr_efxQuake (0x085B989C) is active on f14731..f14740 and gone f14741.
        assertTrue(hasProc(batProcs, 14731, 0x085B989C))
        assertTrue(hasProc(batProcs, 14740, 0x085B989C))
        assertFalse(hasProc(batProcs, 14741, 0x085B989C))

        val qProc = quake.newEfxQuake(0)
        assertNotNull(qProc)
        assertEquals(0, quakeLookupKind)
        assertEquals(1, quake.quakeExist)
        assertEquals(0, qProc!!.quakeUi)

        // f14733 is a 1-frame overrun repeat in battle_gfx, so step through active frames:
        for (f in listOf(14732, 14734, 14735, 14736, 14737, 14738, 14739, 14740)) {
            assertFalse(quake.quakeLoop(qProc), "f$f should not end efxQuake")
            val capX = batQ2.getShort((f - 1) * 4).toInt()
            val capY = batQ2.getShort((f - 1) * 4 + 2).toInt()
            val latchFrame = if (f == 14732) 14734 else f + 1
            val capBg2X = batIo.getShort((latchFrame - 1) * 0x60 + 0x18).toInt() and 0x1FF
            val capBg2Y = batIo.getShort((latchFrame - 1) * 0x60 + 0x1A).toInt() and 0x1FF
            assertEquals(capX, bg2X, "efxQuake q2.x at f$f")
            assertEquals(capY, bg2Y, "efxQuake q2.y at f$f")
            assertEquals(capBg2X, bg2X and 0x1FF, "efxQuake BG2HOFS at f$latchFrame")
            assertEquals(capBg2Y, bg2Y and 0x1FF, "efxQuake BG2VOFS at f$latchFrame")
        }
        assertTrue(quake.quakeLoop(qProc))
        assertEquals(0, quake.quakeExist)
        assertEquals(0, bg2X)
        assertEquals(0, bg2Y)

        // 2. Verify NewEfxHitQuake / efxHitQuake_Loop across ALL of attack_gfx f1578..f1596.
        val atkQ2 = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("quake2.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val atkIo = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("displayio.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val atkProcs = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val overruns = BattleAnimStepGating.mainOverrunFrames()

        val hitProc = quake.newEfxHitQuake(animL, animR, 3)
        assertNotNull(hitProc)
        assertEquals(3, hitLookupKind)
        assertEquals(1, quake.hitQuakeExist)
        assertEquals(1, hitProc!!.quakeUi)

        for (f in 1578..1596) {
            if (f in overruns) continue
            assertFalse(quake.hitQuakeLoop(hitProc), "f$f should not end EfxHitQuake")
            val capX = atkQ2.getShort((f - 1) * 4).toInt()
            val capY = atkQ2.getShort((f - 1) * 4 + 2).toInt()
            val capBg0X = atkIo.getShort(f * 0x60 + 0x10).toInt() and 0x1FF
            val capBg0Y = atkIo.getShort(f * 0x60 + 0x12).toInt() and 0x1FF
            val capBg2X = atkIo.getShort(f * 0x60 + 0x18).toInt() and 0x1FF
            val capBg2Y = atkIo.getShort(f * 0x60 + 0x1A).toInt() and 0x1FF
            assertEquals(capX, bg2X, "EfxHitQuake q2.x at f$f")
            assertEquals(capY, bg2Y, "EfxHitQuake q2.y at f$f")
            assertEquals(capBg2X, bg2X and 0x1FF, "EfxHitQuake BG2HOFS at f${f + 1}")
            assertEquals(capBg2Y, bg2Y and 0x1FF, "EfxHitQuake BG2VOFS at f${f + 1}")
            assertEquals(capBg0X, bg0X and 0x1FF, "EfxHitQuake BG0HOFS at f${f + 1}")
            assertEquals(capBg0Y, bg0Y and 0x1FF, "EfxHitQuake BG0VOFS at f${f + 1}")
            assertEquals(-bg0X, gaugeOffX, "EfxHitQuake gaugeOffX at f$f")
            assertEquals(-bg0Y, dispOffY, "EfxHitQuake dispOffY at f$f")
        }
        assertTrue(quake.hitQuakeLoop(hitProc))
        assertEquals(0, quake.hitQuakeExist)
        assertEquals(0, bg0X)
        assertEquals(0, bg0Y)
        assertEquals(0, gaugeOffX)
        assertEquals(0, dispOffY)

        // 3. Verify EfxFlashUnit & NewEfxFlashHPBar directly against attack_gfx f1576..f1587.
        val atkPal = Files.readAllBytes(atkDir.resolve("pal.watch.bin"))
        val palLOff = 0x2E0 // OBPAL_EFX_UNIT_L = 7
        val origPalL = atkPal.copyOfRange(
            (1576 - 1) * 0x400 + palLOff,
            (1576 - 1) * 0x400 + palLOff + 0x20,
        )
        val flashPalRom = romBytes.copyOfRange(0x802D24, 0x802D24 + 0x20)
        val capturedFlashPal = atkPal.copyOfRange(
            (1578 - 1) * 0x400 + palLOff,
            (1578 - 1) * 0x400 + palLOff + 0x20,
        )
        val capturedRestorePal = atkPal.copyOfRange(
            (1587 - 1) * 0x400 + palLOff,
            (1587 - 1) * 0x400 + palLOff + 0x20,
        )
        assertArrayEquals(flashPalRom, capturedFlashPal)
        assertArrayEquals(origPalL, capturedRestorePal)

        var simPalL = origPalL.copyOf()
        var palSyncs = 0
        val flash = EfxFlashUnit(
            object : EfxFlashUnit.Env {
                override fun animPosition(anim: Anim): Int = if (anim === animL) 0 else 1
                override fun copyFlashUnitPalette(pos: Int) {
                    assertEquals(0, pos)
                    simPalL = flashPalRom.copyOf()
                }

                override fun restoreUnitPalette(pos: Int) {
                    assertEquals(0, pos)
                    simPalL = origPalL.copyOf()
                }

                override fun enablePaletteSync() {
                    palSyncs++
                }
            },
        )

        // Read captured ProcScr_efxFlashUnit fields at f1577 (timer=1, term=0, term2=8, unk29=0).
        val fuSlot = findProcSlot(atkProcs, 1577, 0x085B99E4)
        val fuOff = (1577 - 1) * 0x1B00 + fuSlot * 0x6C
        val capTerm = atkProcs.getShort(fuOff + 0x2E).toInt() and 0xFFFF
        val capTerm2 = atkProcs.getShort(fuOff + 0x30).toInt() and 0xFFFF
        val capUnk29 = atkProcs.get(fuOff + 0x29).toInt() and 0xFF
        assertEquals(0, capTerm)
        assertEquals(8, capTerm2)
        assertEquals(0, capUnk29)

        val fProc = flash.newEfxFlashUnit(animL, capTerm, capTerm2, capUnk29)
        assertEquals(capTerm, fProc.terminator)
        assertEquals(capTerm2, fProc.terminator2)
        assertEquals(capUnk29, fProc.unk29)
        for (tick in 1..capTerm2) {
            val done = flash.flashUnitMain(fProc)
            assertArrayEquals(capturedFlashPal, simPalL, "flash palette mismatch at tick $tick")
            assertEquals(tick == capTerm2, done)
        }
        assertTrue(flash.flashUnitRestorePal(fProc))
        assertArrayEquals(capturedRestorePal, simPalL)
        assertEquals(capTerm2 + 1, palSyncs)

        // Read captured ProcScr_efxFlashHPBar (0x085B9994) at f1577: immediate break to Main1.
        val fhSlot = findProcSlot(atkProcs, 1577, 0x085B9994)
        val fhOff = (1577 - 1) * 0x1B00 + fhSlot * 0x6C
        val fhCur = atkProcs.getInt(fhOff + 0x04)
        val fhTerm = atkProcs.getShort(fhOff + 0x2E).toInt() and 0xFFFF
        val fhTerm2 = atkProcs.getShort(fhOff + 0x30).toInt() and 0xFFFF
        assertEquals(0x085B99B4, fhCur) // EfxFlashHPBarMain1
        assertEquals(0, fhTerm)
        val hpProc = flash.newEfxFlashHpBar(animL, fhTerm, fhTerm2)
        assertTrue(hpProc.brokeImmediately)
    }

    private fun hasProc(procs: ByteBuffer, frame: Int, scriptAddr: Int): Boolean =
        findProcSlotOrNull(procs, frame, scriptAddr) != null

    private fun findProcSlot(procs: ByteBuffer, frame: Int, scriptAddr: Int): Int =
        findProcSlotOrNull(procs, frame, scriptAddr)
            ?: error("proc 0x${scriptAddr.toString(16)} not active at f$frame")

    private fun findProcSlotOrNull(procs: ByteBuffer, frame: Int, scriptAddr: Int): Int? {
        val base = (frame - 1) * 0x1B00
        for (i in 0 until 64) {
            if (procs.getInt(base + i * 0x6C) == scriptAddr) return i
        }
        return null
    }
}
