package fe8.testing

import fe8.game.bm.EkrBattleMainLoop
import fe8.game.bm.MeleeBattleAnimationDispatcher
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
 * End-to-end wire test for `BA-w` (`MeleeBattleAnimationDispatcher`) covering `PLAY_ANIMCONF_*`
 * dispatch (ON, OFF fallback, UNIQUE_BG), level-up trigger from `ram_trace_prologue_levelup_anim`,
 * and `@Tag("serial")` steady-state `0 B/frame` allocation check.
 */
class MeleeBattleAnimationWireTest {
    private val assetsDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
    )

    private class FakeLoopEnv : EkrBattleMainLoop.Env {
        override val isArenaBattle: Boolean = false
        override val isHensei: Boolean = false
        override val debugMode: Int = 0
        override val gameLock: Int = 0
        var startedCount = 0
        var endingStartedCount = 0
        var vblankCount = 0

        override fun banimInitPosReal(): Int = 1
        override fun startBattleDeamonProc() { startedCount++ }
        override fun endBattleDeamonProc() {}
        override fun startEkrBattleStarting() {}
        override fun startEkrBattleEnding() { endingStartedCount++ }
        override fun startEkrBattleProc() {}
        override fun endEkrBattleProc() {}
        override fun animClearAll() {}
        override fun setMainUpdateRoutine(routine: EkrBattleMainLoop.MainUpdate) {}
        override fun clearPrimaryHBlankHandler() {}
        override fun clearEkrEfxStatus() {}
        override fun playMainBgm() {}
        override fun lockGame() {}
        override fun unlockGame() {}
        override fun updateKeyStatus() {}
        override fun clearSprites() {}
        override fun unregisterEfxSoundSeExist() {}
        override fun runProcTree(tree: Int) {}
        override fun pushSpriteLayerObjects(layer: Int) {}
        override fun animUpdateAll() {}
        override fun execBattleAisCommands() {}
        override fun waitVBlank() { vblankCount++ }
    }

    @Test
    fun dispatchesOnOffUniqueBgAndLevelUpAgainstCaptures() {
        val env = FakeLoopEnv()
        val mainLoop = EkrBattleMainLoop(env)
        var mapFallbackCalls = 0
        val uniqueBgs = mutableListOf<Int>()
        var levelUpCalls = 0

        val dispatcher = MeleeBattleAnimationDispatcher(
            mainLoop = mainLoop,
            onMapFallback = { mapFallbackCalls++ },
            onUniqueBgRequested = { uniqueBgs.add(it) },
            onLevelUpStarted = { levelUpCalls++ },
        )

        // PLAY_ANIMCONF_OFF dispatches to map fallback.
        dispatcher.beginBattle(MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_OFF)
        assertEquals(MeleeBattleAnimationDispatcher.Mode.MAP_FALLBACK, dispatcher.mode)
        assertEquals(1, mapFallbackCalls)
        assertEquals(0, env.startedCount)
        assertFalse(dispatcher.maybeStartLevelUp(87, 80))
        dispatcher.endBattle()

        // PLAY_ANIMCONF_SOLO_ANIM falls back when soloEnabled is false, full-screen when true.
        dispatcher.beginBattle(
            MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_SOLO_ANIM,
            soloEnabled = false,
        )
        assertEquals(MeleeBattleAnimationDispatcher.Mode.MAP_FALLBACK, dispatcher.mode)
        assertEquals(2, mapFallbackCalls)
        dispatcher.endBattle()

        dispatcher.beginBattle(
            MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_SOLO_ANIM,
            banimBg = 3,
            soloEnabled = true,
            soloUniqueBg = true,
        )
        assertEquals(MeleeBattleAnimationDispatcher.Mode.FULL_SCREEN, dispatcher.mode)
        assertTrue(dispatcher.usingUniqueBg)
        assertEquals(listOf(2), uniqueBgs)
        uniqueBgs.clear()
        dispatcher.endBattle()
        env.startedCount = 0
        env.endingStartedCount = 0

        // PLAY_ANIMCONF_ON_UNIQUE_BG reads gBanimBG=3 from BA-cap4 capture and passes index 2.
        val bgPath = "reference/out/ram_trace_banim_left_exp_and_bg/banimbg.watch.bin"
        val bgWatch = ByteBuffer.wrap(Files.readAllBytes(assetsDir.resolve(bgPath)))
            .order(ByteOrder.LITTLE_ENDIAN)
        val capturedBg = bgWatch.getShort(1678 * 2).toInt()
        assertEquals(3, capturedBg)

        dispatcher.beginBattle(
            MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_ON_UNIQUE_BG,
            banimBg = capturedBg,
        )
        assertEquals(MeleeBattleAnimationDispatcher.Mode.FULL_SCREEN, dispatcher.mode)
        assertTrue(dispatcher.usingUniqueBg)
        assertEquals(listOf(capturedBg - 1), uniqueBgs)
        assertEquals(1, env.startedCount)

        // Level-up trigger uses captured Eirika exp (87 + 80 = 167 >= 100).
        val calls = Files.readAllLines(
            assetsDir.resolve("reference/out/ram_trace_prologue_levelup_anim/calls.txt"),
        )
        val fanCall = calls.first { it.startsWith("call_NewEkrLvlupFan_1_entry ") }.split(" ")
        val gain = fanCall[3].toInt(16)
        val total = fanCall[4].toInt(16)
        assertFalse(dispatcher.maybeStartLevelUp(0, 32))
        assertTrue(dispatcher.maybeStartLevelUp(total - gain, gain))
        assertEquals(1, levelUpCalls)

        dispatcher.stepFrame()
        assertEquals(1, env.vblankCount)
        dispatcher.endBattle()
        assertEquals(MeleeBattleAnimationDispatcher.Mode.IDLE, dispatcher.mode)
        assertEquals(1, env.endingStartedCount)
    }

    @Test
    @Tag("serial")
    fun steadyBattleFrameAllocatesZeroBytes() {
        val env = FakeLoopEnv()
        val mainLoop = EkrBattleMainLoop(env)
        val dispatcher = MeleeBattleAnimationDispatcher(
            mainLoop = mainLoop,
            onMapFallback = {},
            onUniqueBgRequested = {},
            onLevelUpStarted = {},
        )
        dispatcher.beginBattle(MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_ON)
        repeat(4) { dispatcher.stepFrame() }

        val before = AllocationMeter.current()
        repeat(20) { dispatcher.stepFrame() }
        val after = AllocationMeter.current()
        assertEquals(0L, after - before, "Steady battle frame allocated ${after - before} B")
    }
}
