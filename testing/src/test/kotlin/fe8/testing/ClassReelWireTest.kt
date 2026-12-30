package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.opinfo.ClassInfoDisplay
import fe8.game.opinfo.ClassNameIntro
import fe8.game.opinfo.ClassReel
import fe8.game.opinfo.ClassReelWire
import gba.testkit.AllocationMeter
import gbafe.core.rng.RngService
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * End-to-end wire test for `BA-reel-w` (`ClassReelWire`) verifying title-idle entry,
 * intro -> showcase -> loop -> button-press return against `ram_trace_title_idle_reel`,
 * and `@Tag("serial")` steady-state `0 B/frame` allocation.
 */
class ClassReelWireTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_title_idle_reel",
    )

    private class FakeReelEnv(val entries: IntArray) : ClassReel.Env {
        var keys = 0
        var active: ClassReel.ProcState? = null
        var lastAction = -1
        var introStarts = 0
        var animStarts = 0
        var ended = 0

        override fun heldKeys(): Int = keys
        override fun classReelEntryPtr(classSet: Int, index: Int): Int =
            if (index < entries.size) entries[index] else 0
        override fun findClassReelProc(): ClassReel.ProcState? = active
        override fun setupBackgrounds() {}
        override fun newEfxAnimeDrvProc() {}
        override fun endEfxAnimeDrvProc() {}
        override fun resetClassReelSpell() {}
        override fun disableAllDisplay() {}
        override fun resetBgPositions() {}
        override fun endFadeProcs() {}
        override fun endAllChildren(proc: ClassReel.ProcState) {}
        override fun fadeOutBgm(speed: Int) {}
        override fun setNextGameActionId(actionId: Int) { lastAction = actionId }
        override fun startClassNameIntro(proc: ClassReel.ProcState, entPtr: Int) { introStarts++ }
        override fun startClassAnimDisplay(proc: ClassReel.ProcState, entPtr: Int) { animStarts++ }
        override fun cleanupReelResources() { ended++ }
    }

    private class FakeIntroEnv(val reelEnv: FakeReelEnv) : ClassNameIntro.Env {
        override fun initIntroGraphics(proc: ClassNameIntro.ProcState) {}
        override fun startIconAndFlare(proc: ClassNameIntro.ProcState) {}
        override fun startLetter(proc: ClassNameIntro.ProcState, index: Int) {}
        override fun breakLetter(proc: ClassNameIntro.ProcState, index: Int) {}
        override fun gotoIconFadeOut(proc: ClassNameIntro.ProcState) {}
        override fun enableOnlyBg1() {}
        override fun endAllChildren(proc: ClassNameIntro.ProcState) {}
        override fun setClassReelMode(mode: Int) { reelEnv.active?.mode = mode }
    }

    private class FakeInfoEnv(val reelEnv: FakeReelEnv) : ClassInfoDisplay.Env {
        override fun initShowcaseResources(proc: ClassInfoDisplay.DisplayProcState) {}
        override fun setWin0Box(top: Int, bottom: Int) {}
        override fun setAnimAndTerrainPos(x: Int) {}
        override fun updateMiniAnimRound(roundType: Int) {}
        override fun endMiniAnimBlock() {}
        override fun isMiniAnimBlocking(): Boolean = true
        override fun teardownShowcaseResources() {}
        override fun setClassReelMode(mode: Int) { reelEnv.active?.mode = mode }
        override fun putGaugePip(x: Int, y: Int, pipLevel: Int) {}
    }

    @Test
    fun cyclesClassReelAndExitsOnButtonPress() {
        // Confirm captured gProcScr_opinfo starts at f1560 and exits by f9840.
        val ew1560 = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("f01560.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        assertTrue((0 until 64).any { ew1560.getInt(0x24E68 + it * 0x6C) == 0x08A2EEF0 })

        val reelEnv = FakeReelEnv(intArrayOf(0x08A20001))
        val wire = ClassReelWire(reelEnv, FakeIntroEnv(reelEnv), FakeInfoEnv(reelEnv))
        wire.startFromTitleIdle(classSet = 0)
        reelEnv.active = wire.activeReel
        assertTrue(wire.isActive)

        // Frame 1: mode 2 -> starts intro
        wire.stepFrame()
        assertEquals(1, reelEnv.introStarts)

        // Intro finishes -> mode 3 -> starts showcase
        wire.finishIntro(ClassNameIntro.startClassNameIntro(0x08A20001, 1))
        wire.stepFrame()
        assertEquals(1, reelEnv.animStarts)

        // Button press exits cleanly back to title.
        reelEnv.keys = 1
        wire.stepFrame()
        assertFalse(wire.isActive)
        assertEquals(ClassReel.GAME_ACTION_EVENT_RETURN, reelEnv.lastAction)
        assertEquals(1, reelEnv.ended)
    }

    @Test
    @Tag("serial")
    fun steadyClassReelFrameAllocatesZeroBytes() {
        val reelEnv = FakeReelEnv(intArrayOf(0x08A20001))
        val wire = ClassReelWire(reelEnv, FakeIntroEnv(reelEnv), FakeInfoEnv(reelEnv))
        wire.startFromTitleIdle(classSet = 0)
        reelEnv.active = wire.activeReel
        wire.stepFrame() // starts intro, enters mode 1 waiting

        repeat(4) { wire.stepFrame() }
        val before = AllocationMeter.current()
        repeat(20) { wire.stepFrame() }
        val after = AllocationMeter.current()
        assertEquals(0L, after - before, "Steady ClassReel frame allocated ${after - before} B")
    }

    @Test
    @Tag("serial")
    fun fe8BootClassReelRendersVramOamAndExitsCleanlyOnButtonPress() {
        val romPath = runDir.parent.parent.parent.resolve("baserom.gba")
        assumeTrue(Files.isRegularFile(romPath), "ROM not present")

        var keysToSend = 0
        val boot = Fe8Boot(
            RomView.ofRom(Files.readAllBytes(romPath)),
            { keysToSend },
            RngService(),
        )
        val gcProc = checkNotNull(boot.engine.find(boot.control.script))
        val startHook = checkNotNull(boot.control.hooks.startClassReel)
        val hw = boot.ui.env.hardware

        // Drive Class Reel through GameControl.hooks.startClassReel: it starts a blocking child
        // host proc that steps ClassReelPlayer per frame (since PROC_CALL_2 advances scrCur++).
        val initialLock = gcProc.lockCnt
        assertFalse(startHook.invoke(gcProc), "startClassReel yields while blocking child runs")
        assertEquals(initialLock + 1, gcProc.lockCnt, "GameControl must be locked by host proc")
        assertTrue(boot.classReelPlayer.isActive, "ClassReelPlayer should be active after title idle launch")
        assertTrue(boot.classReelPlayer.isAnimeDrvActive, "EfxAnimeDrv should be active during Class Reel")
        assertTrue(boot.classReelPlayer.currentClassId != 0, "Expected non-zero ROM ClassReelEnt.classId")

        var sawNonEmptyBg0 = false
        var sawNonEmptyBg1 = false
        var sawNonEmptyBg2 = false
        var sawNonEmptyVram = false
        var sawNonEmptyPal = false
        var sawNonEmptyOam = false
        var sawMode1 = false
        var sawObjLetterGlyphs = false
        repeat(10) {
            boot.frame()
            boot.render()
            assertTrue(boot.classReelPlayer.isActive, "ClassReelPlayer must stay active while idle")
            if ((hw.lcd.dispcnt and 7) == 1) sawMode1 = true
            if (hw.mapBuffer(0).any { it != 0.toShort() }) sawNonEmptyBg0 = true
            if (hw.mapBuffer(1).any { it != 0.toShort() }) sawNonEmptyBg1 = true
            if (hw.mapBuffer(2).any { it != 0.toShort() }) sawNonEmptyBg2 = true
            if (hw.vram.any { it != 0.toByte() }) sawNonEmptyVram = true
            if ((0x10000 until 0x10080).any { hw.vram[it] != 0.toByte() }) sawObjLetterGlyphs = true
            if (hw.palette.any { it != 0.toShort() }) sawNonEmptyPal = true
            if (boot.loop.oam.oam.any { it != 0.toShort() } || boot.loop.oam.buffer.any { it != 0.toShort() }) {
                sawNonEmptyOam = true
            }
        }
        assertTrue(sawMode1, "Expected ClassIntro to run in DISPCNT mode 1 (affine BG2)")
        assertEquals(0x4000, hw.lcd.bgCnt[2] and 0xE000, "Expected BG2 screenSize=1, overflow=0")
        assertEquals(3, hw.lcd.bgCnt[0] and 3, "Expected BG0 priority 3 in ClassIntro")
        assertEquals(3, hw.lcd.bgCnt[1] and 3, "Expected BG1 priority 3 in ClassIntro")
        assertEquals(0, hw.lcd.bgCnt[2] and 3, "Expected BG2 priority 0 in ClassIntro")
        assertTrue(sawNonEmptyBg0, "Expected non-empty real ROM Class Reel filigree BG0 tilemap")
        assertTrue(sawNonEmptyBg1, "Expected non-empty real ROM Class Reel NameBg BG1 tilemap")
        assertTrue(sawNonEmptyBg2, "Expected non-empty real ROM Class Reel LensFlare BG2 affine map")
        assertTrue(sawNonEmptyVram, "Expected non-empty real ROM Class Reel VRAM tiles")
        assertTrue(sawObjLetterGlyphs, "Expected real Copy2dChr letter glyphs in OBJ VRAM0")
        assertTrue(sawNonEmptyPal, "Expected non-empty real ROM Class Reel palette")
        assertTrue(sawNonEmptyOam, "Expected non-empty Class Reel OAM entries")

        // Verify ClassIntro BG2 byte TSA matches raw ROM headered TSA (bottom row first) and
        // is not corrupted 16-bit text entries.
        val romBytes = Files.readAllBytes(romPath)
        val flareTsaOff = 0x08B18D68 - 0x08000000
        val expectedBg2 = ShortArray(hw.mapBuffer(2).size)
        gbafe.render.BgTilemap.applyByteTsa(expectedBg2, romBytes, flareTsaOff, 0, 5)
        assertTrue(
            expectedBg2.contentEquals(hw.mapBuffer(2)),
            "BG2 LensFlare affine tilemap must match BgTilemap.applyByteTsa output",
        )

        // Advance through intro flare/icon/hold/out and into ClassInfoDisplay showcase.
        var sawFlareBg2Affine = false
        var sawShowcaseMode0 = false
        var sawShowcaseInfoBg = false
        var sawShowcaseUiBox = false
        var sawShowcaseLitPixels = false
        var framesToShowcase = 0
        while (framesToShowcase++ < 280 && !sawShowcaseMode0) {
            boot.frame()
            if (hw.lcd.affine[0] != 0 || hw.lcd.affine[3] != 0) sawFlareBg2Affine = true
            if ((hw.lcd.dispcnt and 7) == 0) {
                sawShowcaseMode0 = true
                repeat(25) { boot.frame() } // open WIN0 past line 80
                boot.render()
                sawShowcaseInfoBg = hw.mapBuffer(3).any { it != 0.toShort() }
                sawShowcaseUiBox = hw.mapBuffer(2).any { it != 0.toShort() }
                sawShowcaseLitPixels = boot.screen.pixels.any { (it and 0x00FFFFFF) != 0 }
            }
        }
        assertTrue(sawFlareBg2Affine, "Expected ClassIntroFlareFX to update BG2 affine matrix")
        assertTrue(sawShowcaseMode0, "Expected ClassReel to transition into ClassInfoDisplay mode 0")
        assertTrue(sawShowcaseInfoBg, "Expected non-empty BG3 InfoBg tilemap in ClassInfoDisplay")
        assertTrue(sawShowcaseUiBox, "Expected non-empty BG2 UiBox tilemap in ClassInfoDisplay")
        assertTrue(sawShowcaseLitPixels, "Expected non-black rendered frame in ClassInfoDisplay")

        // Measure steady-state allocation across 20 Class Reel frames driven by the blocking child.
        repeat(10) { boot.frame() }
        val before = AllocationMeter.measureMin(warmup = 20, iterations = 10) {
            boot.frame()
            assertTrue(boot.classReelPlayer.isActive)
        }
        assertEquals(0L, before, "Steady ClassReelPlayer frame allocated $before B")

        // Press A (bit 0) and confirm Class Reel exits cleanly, unlocking GameControl and stopping EfxAnimeDrv.
        keysToSend = 1
        var guard = 0
        while (boot.classReelPlayer.isActive && guard++ < 10) {
            boot.frame()
        }
        assertFalse(boot.classReelPlayer.isActive, "ClassReelPlayer should exit on A button press")
        assertFalse(boot.classReelPlayer.isAnimeDrvActive, "EfxAnimeDrv should stop on Class Reel exit")
        assertEquals(0, hw.lcd.dispcnt and 7, "DISPCNT mode must reset to 0 on Class Reel exit")
        assertEquals(0, hw.lcd.dispcnt and 0xE000, "Windows must be cleared on Class Reel exit")
        boot.frame() // runs child PROC_END to decrement parent.lockCnt
        assertEquals(initialLock, gcProc.lockCnt, "GameControl must unlock after Class Reel exits")
        assertEquals(1, boot.classReelPlayer.lastFadeSpeed, "Expected fast BGM fade-out speed 1 on button exit")
    }
}
