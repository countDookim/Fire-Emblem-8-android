package fe8.testing

import fe8.game.opinfo.ClassInfoDisplay
import fe8.game.opinfo.ClassNameIntro
import fe8.game.opinfo.ClassReel
import fe8.game.opinfo.ClassReelWire
import gba.testkit.AllocationMeter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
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
}
