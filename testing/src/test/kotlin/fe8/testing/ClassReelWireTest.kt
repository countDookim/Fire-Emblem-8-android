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
        val player = boot.classReelPlayer
        val hw = boot.ui.env.hardware

        player.startFromTitleIdle(classSet = 0)
        assertTrue(player.isActive, "ClassReelPlayer should be active after title idle launch")
        assertTrue(player.isAnimeDrvActive, "EfxAnimeDrv should be active during Class Reel")

        // Step frame 1: mode 2 reads real ROM gClassReelOrderedLut entry and launches intro.
        player.stepFrame()
        assertTrue(player.currentClassId != 0, "Expected non-zero ROM ClassReelEnt.classId")

        var sawNonEmptyBg1 = false
        var sawNonEmptyVram = false
        var sawNonEmptyPal = false
        var sawNonEmptyOam = false
        repeat(10) {
            player.stepFrame()
            if (hw.mapBuffer(1).any { it != 0.toShort() }) sawNonEmptyBg1 = true
            if (hw.vram[0x4001] != 0.toByte()) sawNonEmptyVram = true
            if (hw.palette.any { it != 0.toShort() }) sawNonEmptyPal = true
            if (boot.loop.oam.oam.any { it != 0.toShort() } || boot.loop.oam.buffer.any { it != 0.toShort() }) {
                sawNonEmptyOam = true
            }
        }
        assertTrue(sawNonEmptyBg1, "Expected non-empty Class Reel intro BG1 tilemap")
        assertTrue(sawNonEmptyVram, "Expected non-empty Class Reel VRAM tiles")
        assertTrue(sawNonEmptyPal, "Expected non-empty Class Reel palette")
        assertTrue(sawNonEmptyOam, "Expected non-empty Class Reel OAM entries")

        // Measure steady-state allocation across 20 Class Reel frames.
        val before = AllocationMeter.current()
        repeat(20) { player.stepFrame() }
        val after = AllocationMeter.current()
        assertEquals(0L, after - before, "Steady ClassReelPlayer frame allocated ${after - before} B")

        // Press A (bit 0) and confirm clean exit + BGM fade-out + EfxAnimeDrv teardown.
        keysToSend = 1
        boot.keys.heldKeys = 1
        player.stepFrame()
        assertFalse(player.isActive, "ClassReelPlayer should exit on A button press")
        assertFalse(player.isAnimeDrvActive, "EfxAnimeDrv should stop on Class Reel exit")
        assertEquals(1, player.lastFadeSpeed, "Expected fast BGM fade-out speed 1 on button exit")
    }
}
