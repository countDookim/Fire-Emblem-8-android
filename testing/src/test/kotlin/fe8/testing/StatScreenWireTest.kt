package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import gba.core.sram.SaveStorage
import gba.testkit.AllocationMeter
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * End-to-end `IS-1` wiring test through real [Fe8Boot] from `prologue.sav`
 * (`ram_trace_prologue_resume` / `ram_trace_prologue_statscreen`):
 * 1. Map `L` cycling (`Eirika <-> Seth`), `R` Stat Screen open on Eirika, `RIGHT`/`LEFT` page
 *    slides (`0 -> 1 -> 2 -> 1 -> 0`), `DOWN`/`UP`/`DOWN` unit slides (`Eirika <-> Seth`),
 *    `B` close + `ADJUSTFROMXI` cursor restoration `(4,5) -> (4,4)`, move to enemy Soldier 1
 *    `(8,6)`, `R` open, Page `0 -> 1`, `B` close, matching `IS-cap1` checkpoints `f1350`,
 *    `f1380`, `f1410`, `f1481`, `f1500`, `f1511`, `f1530`, `f2110`, `f2140` (`BG0`/`BG2`
 *    tilemaps, portrait/class-card/stat-bar/text VRAM, `gStatScreen`, LCD `BG0VOFS`/`BG2VOFS`),
 *    plus verifying `R` inside Stat Screen opens help and `B` resumes idle before a second `B` closes.
 * 2. `@Tag("serial")` steady-state `0 B/frame` allocation check while idling on the Stat Screen.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class StatScreenWireTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val romFile = File(assets, "baserom.gba")
    private var cachedRomBytes: ByteArray? = null

    @AfterAll
    fun release() {
        cachedRomBytes = null
    }

    private fun romBytes(): ByteArray =
        cachedRomBytes ?: romFile.readBytes().also { cachedRomBytes = it }

    private class Image(private val image: ByteArray) : SaveStorage {
        override fun load(dest: ByteArray): Boolean {
            image.copyInto(dest)
            return true
        }

        override fun store(src: ByteArray) {}
    }

    private fun assumeInputs() {
        assumeTrue(ref.available && romFile.isFile, "reference data / ROM not present")
    }

    private fun hasProc(boot: Fe8Boot, name: String): Boolean =
        boot.engine.procs.any { it.script?.name == name }

    private inner class Rig(
        private val inputs: IntArray,
        private val withPack: Boolean = true,
    ) {
        private val pulse = arrayOf<Any>(0, 1)
        private val boxedInputs = Array<Any>(inputs.size) { inputs[it] }
        var frame = 0
            private set
        var idleAt = -1
            private set
        val boot: Fe8Boot

        init {
            val keyFn = @Suppress("UNCHECKED_CAST") ({
                if (idleAt < 0) {
                    pulse[if (frame % 20 in 5..8) 1 else 0]
                } else {
                    val f = frame - idleAt + IDLE_FRAME
                    if (f in boxedInputs.indices) boxedInputs[f] else boxedInputs[0]
                }
            } as () -> Int)
            boot = Fe8Boot(
                RomView.ofRom(romBytes()),
                keyFn,
                RngService(),
                saveStorage = Image(ref.run("ram_trace_prologue_resume").sram("s01001")),
            )
            boot.gpuFrame
            var guard = 0
            while (boot.engine.find(boot.playerPhaseScript)?.scrCur != IDLE_POSITION) {
                check(guard++ < 10_000) { "did not reach PlayerPhase idle" }
                boot.frame()
                frame++
            }
            idleAt = frame
        }

        val captureFrame: Int get() = frame - idleAt + IDLE_FRAME

        fun step() {
            boot.frame()
            if (withPack) boot.pack()
            frame++
        }

        fun runTo(targetCaptureFrame: Int, onStep: () -> Unit = {}) {
            var guard = 0
            while (captureFrame < targetCaptureFrame) {
                check(guard++ < 10_000) { "runTo($targetCaptureFrame) exceeded guard at f$captureFrame" }
                step()
                onStep()
            }
        }
    }

    @Test
    fun `stat screen wired through Fe8Boot matches IS-cap1 checkpoints and returns to map`() {
        assumeInputs()
        val run = ref.run(RUN)
        val inputs = run.inputs.copyOf()
        // Clear IS-2 help-box input windows (f1565..1776 and f1825..1956) and the Page 0<->1
        // bounces around them (f1795, f1975) so Seth stays on Page 0 until B close at f1995.
        for (i in 1564 until 1994) {
            inputs[i] = 0
        }

        val rig = Rig(inputs, withPack = true)
        val boot = rig.boot
        val ss = checkNotNull(boot.statScreen) { "Fe8Boot.statScreen missing" }
        val state = ss.state
        val hw = boot.ui.env.hardware

        var sawEirikaMidSlide = false
        var sawSethMidSlide = false

        // Map idle -> L cycle Eirika <-> Seth -> R opens Eirika Stat Screen at f1325 ->
        // f1350 settled Page 0.
        rig.runTo(1350) {
            val f = rig.captureFrame
            if (f == 1276) {
                assertEquals(4 to 4, boot.loop.bmSt.playerCursorX to boot.loop.bmSt.playerCursorY, "f1276 L cycled to Seth")
            } else if (f == 1301) {
                assertEquals(4 to 5, boot.loop.bmSt.playerCursorX to boot.loop.bmSt.playerCursorY, "f1301 L cycled back to Eirika")
            }
        }
        assertCheckpoint(run, boot, "f01350", expectedUnit = UNIT_EIRIKA, expectedPage = 0, isPortrait = true, statBars = 8)
        assertTrue(hasProc(boot, "gProcScr_SSGlowyBlendCtrl"), "f1350 glow proc active")
        assertTrue(hasProc(boot, "gProcScr_SSPageNameCtrl"), "f1350 page name proc active")
        assertTrue(hasProc(boot, "gProcScr_SSPageNumCtrl"), "f1350 page num proc active")
        assertTrue(hasProc(boot, "gProcScr_SSBgOffsetCtrl"), "f1350 bg offset proc active")
        assertTrue(hasProc(boot, "ProcScr_GreenTextColor"), "f1350 green text proc active")
        assertNotNull(state.mu, "f1350 UI MU active")

        // f1355 RIGHT -> Page 1 settled at f1380.
        rig.runTo(1380)
        assertCheckpoint(run, boot, "f01380", expectedUnit = UNIT_EIRIKA, expectedPage = 1, isPortrait = true, statBars = 0)

        // f1385 RIGHT -> Page 2 settled at f1410.
        rig.runTo(1410)
        assertCheckpoint(run, boot, "f01410", expectedUnit = UNIT_EIRIKA, expectedPage = 2, isPortrait = true, statBars = 4)

        // f1415 LEFT -> Page 1, f1445 LEFT -> Page 0.
        rig.runTo(1440)
        assertEquals(1, state.page, "f1440 Eirika Page 1")
        rig.runTo(1470)
        assertEquals(0, state.page, "f1470 Eirika Page 0")

        // f1475 DOWN -> Unit slide Eirika -> Seth (capture peak BG0VOFS/BG2VOFS == 60 at UnitSlide_SetNewUnit, settled at f1500).
        rig.runTo(1500) {
            if (state.unit == UNIT_SETH && hw.lcd.bgVofs[0] == 60) {
                sawEirikaMidSlide = true
                assertEquals(60, hw.lcd.bgVofs[0], "Eirika->Seth mid-slide BG0VOFS")
                assertEquals(60, hw.lcd.bgVofs[2], "Eirika->Seth mid-slide BG2VOFS")
                val iw1481 = run.region("f01481", "iwram")
                assertEquals(
                    u16(iw1481, G_LCD_CONTROL + LCD_BG0VOFS - GbaMem.IWRAM),
                    hw.lcd.bgVofs[0],
                    "f01481 BG0VOFS",
                )
                assertEquals(
                    u16(iw1481, G_LCD_CONTROL + LCD_BG2VOFS - GbaMem.IWRAM),
                    hw.lcd.bgVofs[2],
                    "f01481 BG2VOFS",
                )
            }
        }
        assertTrue(sawEirikaMidSlide, "observed Eirika -> Seth peak BG0VOFS/BG2VOFS == 60 mid-slide")
        assertCheckpoint(run, boot, "f01500", expectedUnit = UNIT_SETH, expectedPage = 0, isPortrait = true, statBars = 8)

        // f1505 UP -> Unit slide Seth -> Eirika (capture peak BG0VOFS/BG2VOFS == 196 at UnitSlide_SetNewUnit, settled at f1530).
        rig.runTo(1530) {
            if (state.unit == UNIT_EIRIKA && hw.lcd.bgVofs[0] == 196) {
                sawSethMidSlide = true
                assertEquals(196, hw.lcd.bgVofs[0], "Seth->Eirika mid-slide BG0VOFS")
                assertEquals(196, hw.lcd.bgVofs[2], "Seth->Eirika mid-slide BG2VOFS")
                val iw1511 = run.region("f01511", "iwram")
                assertEquals(
                    u16(iw1511, G_LCD_CONTROL + LCD_BG0VOFS - GbaMem.IWRAM),
                    hw.lcd.bgVofs[0],
                    "f01511 BG0VOFS",
                )
                assertEquals(
                    u16(iw1511, G_LCD_CONTROL + LCD_BG2VOFS - GbaMem.IWRAM),
                    hw.lcd.bgVofs[2],
                    "f01511 BG2VOFS",
                )
            }
        }
        assertTrue(sawSethMidSlide, "observed Seth -> Eirika peak BG0VOFS/BG2VOFS == 196 mid-slide")
        assertCheckpoint(run, boot, "f01530", expectedUnit = UNIT_EIRIKA, expectedPage = 0, isPortrait = true, statBars = 8)

        // f1535 DOWN -> Unit slide Eirika -> Seth, settled by f1560.
        rig.runTo(1560)
        assertEquals(UNIT_SETH, state.unit, "f1560 Seth active")
        assertEquals(0, state.page, "f1560 Seth Page 0")
        assertFalse(state.inTransition, "f1560 settled")

        // f1995 B closes Stat Screen on Seth Page 0; StatScreen + UI MU end before PlayerPhase hover restarts map MU.
        rig.runTo(2001)
        assertNull(boot.engine.find(ss.script), "StatScreen closed after f1995 B")
        assertNull(boot.engine.find(boot.mu.script), "StatScreen UI MU ended on close")
        assertFalse(hasProc(boot, "gProcScr_SSGlowyBlendCtrl"), "GlowyBlendCtrl ended on close")
        assertEquals(UNIT_SETH, ss.state.getLastStatScreenUid(), "last StatScreen uid == Seth")
        assertEquals(0, boot.control.playSt.chapterStateBits and 3, "persisted page == 0")
        assertNull(hw.hblank.primary, "VCount/HBlank primary cleared on close")

        // ADJUSTFROMXI restores cursor to Seth (4, 4) and PlayerPhase resumes idle.
        rig.runTo(2010)
        assertEquals(IDLE_POSITION, boot.engine.find(boot.playerPhaseScript)?.scrCur, "returned to PlayerPhase idle")
        assertEquals(4 to 4, boot.loop.bmSt.playerCursorX to boot.loop.bmSt.playerCursorY, "ADJUSTFROMXI snapped to Seth (4,4)")
        assertEquals(0x1F00, hw.lcd.dispcnt and 0x1F00, "map layers restored on return")

        // Move to Soldier 1 (8, 6), press R at f2085 -> f2110 settled Soldier 1 Page 0.
        rig.runTo(2110)
        assertCheckpoint(run, boot, "f02110", expectedUnit = UNIT_SOLDIER1, expectedPage = 0, isPortrait = false, statBars = 8)

        // f2115 RIGHT -> Page 1 settled at f2140.
        rig.runTo(2140)
        assertCheckpoint(run, boot, "f02140", expectedUnit = UNIT_SOLDIER1, expectedPage = 1, isPortrait = false, statBars = 0)

        // f2145 B closes Soldier 1 Stat Screen -> cursor stays on (8, 6), persisted page == 1.
        rig.runTo(2165)
        assertNull(boot.engine.find(ss.script), "Soldier 1 StatScreen closed")
        assertEquals(IDLE_POSITION, boot.engine.find(boot.playerPhaseScript)?.scrCur, "returned to PlayerPhase idle")
        assertEquals(8 to 6, boot.loop.bmSt.playerCursorX to boot.loop.bmSt.playerCursorY, "cursor stays on Soldier 1 (8,6)")
        assertEquals(UNIT_SOLDIER1, ss.state.getLastStatScreenUid(), "last StatScreen uid == Soldier 1")
        assertEquals(1, boot.control.playSt.chapterStateBits and 3, "persisted page == 1")
    }

    @Test
    fun `stat screen R press opens help box and B resumes idle before second B closes`() {
        assumeInputs()
        val inputs = IntArray(1420)
        inputs[1249] = KEY_LEFT
        inputs[1324] = KEY_R
        inputs[1360] = KEY_R // R inside StatScreen opens help box
        inputs[1380] = KEY_B // First B closes help box and resumes StatScreen idle
        inputs[1400] = KEY_B // Second B closes StatScreen

        val rig = Rig(inputs, withPack = false)
        val boot = rig.boot
        val ss = checkNotNull(boot.statScreen) { "Fe8Boot.statScreen missing" }
        val ssHelp = checkNotNull(boot.statScreenHelp) { "Fe8Boot.statScreenHelp missing" }
        rig.runTo(1355)
        assertEquals(16, boot.engine.find(ss.script)?.scrCur, "StatScreen at OnIdle before R")

        rig.runTo(1370)
        val ssProc = boot.engine.find(ss.script)
        assertNotNull(ssProc, "StatScreen remains open during R help")
        assertEquals(1, ssProc!!.lockCnt, "StatScreen locked while HelpBoxMoveCtrl is active")
        assertEquals(ssHelp.helpInfoSs0Pow, ss.state.help, "R opens Page 0 initial help node")
        assertNotNull(boot.engine.find(boot.helpBox!!.script), "gProcScr_HelpBox active")

        rig.runTo(1395)
        assertNotNull(boot.engine.find(ss.script), "StatScreen remains open after first B")
        assertEquals(0, ssProc.lockCnt, "StatScreen unlocked after help closes")
        assertEquals(16, ssProc.scrCur, "StatScreen resumed OnIdle after help closes")
        assertEquals(ssHelp.helpInfoSs0Pow, ss.state.help, "state.help preserved by ResumeFromHelp")

        rig.runTo(1415)
        assertNull(boot.engine.find(ss.script), "StatScreen closed on second B")
    }

    @Test
    @Tag("serial")
    fun `stat screen steady-state idle allocates zero bytes per frame`() {
        assumeTrue(AllocationMeter.supported && ref.available && romFile.isFile)
        val first = statScreenIdleBytes()
        val second = statScreenIdleBytes()
        var best = 0
        var current = 0
        for (i in first.indices) {
            current = if (minOf(first[i], second[i]) == 0L) current + 1 else 0
            best = maxOf(best, current)
        }
        assertTrue(best >= 45, "longest zero-allocation run in StatScreen idle: $best of ${first.size} frames")
    }

    private fun statScreenIdleBytes(): LongArray {
        val inputs = IntArray(1500)
        inputs[1249] = KEY_LEFT
        inputs[1324] = KEY_R
        val rig = Rig(inputs, withPack = true)
        val boot = rig.boot
        val ss = checkNotNull(boot.statScreen) { "Fe8Boot.statScreen missing" }
        rig.runTo(1355)
        check(boot.engine.find(ss.script)?.scrCur == 16 && !ss.state.inTransition) {
            "StatScreen not settled in OnIdle"
        }
        repeat(20) { rig.step() }
        val bytes = LongArray(60)
        for (i in bytes.indices) {
            val before = AllocationMeter.current()
            rig.step()
            bytes[i] = AllocationMeter.current() - before
        }
        return bytes
    }

    private fun assertCheckpoint(
        run: ReferenceData.Run,
        boot: Fe8Boot,
        dumpName: String,
        expectedUnit: Int,
        expectedPage: Int,
        isPortrait: Boolean,
        statBars: Int,
    ) {
        val ss = checkNotNull(boot.statScreen) { "Fe8Boot.statScreen missing" }
        val state = ss.state
        val hw = boot.ui.env.hardware
        assertEquals(expectedUnit, state.unit, "$dumpName gStatScreen.unit")
        assertEquals(expectedPage, state.page, "$dumpName gStatScreen.page")
        assertFalse(state.inTransition, "$dumpName !inTransition")

        val ew = run.region(dumpName, "ewram")
        val vr = run.region(dumpName, "vram")

        for (bg in listOf(0, 2)) {
            val tmOff = BG0_TILEMAP - GbaMem.EWRAM + bg * 0x800
            val actual = hw.mapBuffer(bg).map { it.toInt() and 0xFFFF }
            val expected = (0 until 0x400).map { u16(ew, tmOff + it * 2) }
            assertEquals(expected, actual, "$dumpName BG$bg tilemap")
        }

        val faceVramBytes = if (isPortrait) 0x1000 else 10 * 9 * 0x20
        val faceVramStart = FACE_CHR * 0x20
        assertArrayEquals(
            vr.copyOfRange(faceVramStart, faceVramStart + faceVramBytes),
            hw.vram.copyOfRange(faceVramStart, faceVramStart + faceVramBytes),
            "$dumpName portrait/class-card VRAM",
        )

        if (statBars > 0) {
            val barVramStart = STAT_BAR_BASE_TILE * 0x20
            val barVramBytes = statBars * 6 * 0x20
            assertArrayEquals(
                vr.copyOfRange(barVramStart, barVramStart + barVramBytes),
                hw.vram.copyOfRange(barVramStart, barVramStart + barVramBytes),
                "$dumpName stat bar VRAM",
            )
        }

        val expectedChr = u16(ew, G_DEFAULT_FONT + 0x12 - GbaMem.EWRAM)
        assertEquals(expectedChr, boot.talkScene.text.activeFont.chrCounter, "$dumpName font chrCounter")
        val textVramStart = 0x80 * 0x20
        val textVramEnd = expectedChr * 0x20
        assertArrayEquals(
            vr.copyOfRange(textVramStart, textVramEnd),
            hw.vram.copyOfRange(textVramStart, textVramEnd),
            "$dumpName text VRAM",
        )
    }

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"
        const val IDLE_FRAME = 1172
        const val IDLE_POSITION = 16

        const val UNIT_SETH = 0x01
        const val UNIT_EIRIKA = 0x02
        const val UNIT_SOLDIER1 = 0x82

        const val KEY_B = 0x0002
        const val KEY_LEFT = 0x0020
        const val KEY_R = 0x0100

        const val FACE_CHR = 0x4E0
        const val STAT_BAR_BASE_TILE = 0x401

        const val BG0_TILEMAP = 0x02022CA8
        const val G_DEFAULT_FONT = 0x02028E58
        const val G_LCD_CONTROL = 0x03003080
        const val LCD_BG0VOFS = 0x1E
        const val LCD_BG2VOFS = 0x26

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
    }
}
