package fe8.testing

import fe8.game.bm.EkrBattleMainLoop
import gba.core.VerifiesPort
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `BA-p9e` (`EkrBattleMainLoop`) against `ram_trace_prologue_attack_gfx`
 * (`f1463..f2038`, `BA-cap1`).
 */
class EkrMainLoopDifferentialTest {
    private val atkDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_prologue_attack_gfx",
    )

    private fun readProcPresent(procs: ByteBuffer, frame: Int, addr: Int): Boolean {
        val base = (frame - 1) * 0x1B00
        for (i in 0 until 64) {
            if (procs.getInt(base + i * 0x6C) == addr) return true
        }
        return false
    }

    @Test
    @VerifiesPort(
        "BeginAnimsOnBattleAnimations",
        "MainUpdate_8055C68",
        "NewEkrBattle",
        "InBattleMainRoutine",
        "MainUpdateEkrBattle",
        "EkrMainEndExec",
        "EndEkrBattleDeamon",
        "ekrBattleDeamon_Destructor",
    )
    fun matchesAttackGfxMainLoopLifecycleAndProcOrder() {
        val procs = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val f1463 = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("f01463.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val f1496 = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("f01496.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val f1995 = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("f01995.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val f2028 = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("f02028.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        // Capture facts from procs.watch.bin & ewram dumps.
        val deamonAddr = 0x085B9358 // gProc_ekrBattleDeamon
        val startAddr = 0x085B9AD4 // ProcScr_ekrBattleStarting
        val battleAddr = 0x085B9378 // gProc_ekrBattle
        val endAddr = 0x085B9B1C // ProcScr_ekrBattleEnding

        val deamonActiveAt1463 = readProcPresent(procs, 1463, deamonAddr)
        val deamonActiveAt1464 = readProcPresent(procs, 1464, deamonAddr)
        val startActiveAt1464 = readProcPresent(procs, 1464, startAddr)
        val battleActiveAt1496 = readProcPresent(procs, 1496, battleAddr)
        val battleActiveAt1989 = readProcPresent(procs, 1989, battleAddr)
        val endActiveAt1989 = readProcPresent(procs, 1989, endAddr)
        val endActiveAt1995 = readProcPresent(procs, 1995, endAddr)
        val deamonActiveAt2026 = readProcPresent(procs, 2026, deamonAddr)
        val deamonActiveAt2028 = readProcPresent(procs, 2028, deamonAddr)

        assertFalse(deamonActiveAt1463)
        assertTrue(deamonActiveAt1464 && startActiveAt1464)
        assertFalse(battleActiveAt1989)
        assertTrue(endActiveAt1989 && deamonActiveAt2026)

        val log = mutableListOf<String>()
        var lock = 0
        var activeMain: EkrBattleMainLoop.MainUpdate? = null
        val loop = EkrBattleMainLoop(
            object : EkrBattleMainLoop.Env {
                override val isArenaBattle: Boolean = false
                override val isHensei: Boolean = false
                override val debugMode: Int = 0
                override val gameLock: Int get() = lock
                override fun banimInitPosReal(): Int = f1496.getInt(0x1773C)
                override fun startBattleDeamonProc() { log += "startDeamon" }
                override fun endBattleDeamonProc() { log += "endDeamon" }
                override fun startEkrBattleStarting() { log += "startStarting" }
                override fun startEkrBattleEnding() { log += "startEnding" }
                override fun startEkrBattleProc() { log += "startBattle" }
                override fun endEkrBattleProc() { log += "endBattle" }
                override fun animClearAll() { log += "animClearAll" }
                override fun setMainUpdateRoutine(routine: EkrBattleMainLoop.MainUpdate) {
                    activeMain = routine
                    log += "main:$routine"
                }
                override fun clearPrimaryHBlankHandler() { log += "clearHBlank" }
                override fun clearEkrEfxStatus() { log += "clearEfxStatus" }
                override fun playMainBgm() { log += "playMainBgm" }
                override fun lockGame() {
                    lock++
                    log += "lock"
                }
                override fun unlockGame() {
                    lock--
                    log += "unlock"
                }
                override fun updateKeyStatus() { log += "keys" }
                override fun clearSprites() { log += "clearSprites" }
                override fun unregisterEfxSoundSeExist() { log += "unregSe" }
                override fun runProcTree(tree: Int) { log += "tree:$tree" }
                override fun pushSpriteLayerObjects(layer: Int) { log += "push:$layer" }
                override fun animUpdateAll() { log += "animUpdateAll" }
                override fun execBattleAisCommands() { log += "ais" }
                override fun waitVBlank() { log += "vblank" }
            },
        )

        // Entry (f1464): daemon + starting + MainUpdate_8055C68.
        assertFalse(f1463.getInt(0x1773C) < 0)
        loop.beginAnimsOnBattleAnimations()
        assertEquals(deamonActiveAt1464, loop.battleDeamonActive)
        assertEquals(startActiveAt1464, "startStarting" in log)
        assertEquals(EkrBattleMainLoop.MainUpdate.ENTRY_OR_ENDING, activeMain)
        assertEquals(f1496.getInt(0x1773C), loop.initPosReal)
        assertEquals(1, lock)

        log.clear()
        loop.mainUpdate8055C68()
        assertEquals(
            listOf(
                "keys", "clearSprites", "tree:1", "tree:3", "tree:5",
                "push:0", "tree:4", "animUpdateAll", "ais", "push:13", "vblank",
            ),
            log,
        )

        // Battle start (f1496): NewEkrBattle installs InBattleMainRoutine & plays BGM.
        log.clear()
        loop.newEkrBattle()
        assertEquals(battleActiveAt1496, "startBattle" in log)
        assertEquals(EkrBattleMainLoop.MainUpdate.IN_BATTLE, activeMain)
        assertTrue("playMainBgm" in log)

        // Active frame (with gameLock == 1, tree 2 is skipped; tree 1 runs after push:0;
        // tree 4 runs after ais; debugUnk2 clears and debugTimer increments).
        log.clear()
        loop.debugUnk2 = 1
        loop.inBattleMainRoutine()
        assertEquals(
            listOf(
                "keys", "clearSprites", "unregSe", "tree:3", "tree:5",
                "push:0", "tree:1", "animUpdateAll", "ais", "tree:4", "push:13", "vblank",
            ),
            log,
        )
        assertEquals(0, loop.debugUnk2)
        assertEquals(1, loop.debugTimer)

        // When both anims are done, debugTimer does not increment.
        loop.banimDoneFlag[0] = 1
        loop.banimDoneFlag[1] = 1
        loop.inBattleMainRoutine()
        assertEquals(1, loop.debugTimer)

        // Battle end (f1995): gEkrBattleEndFlag == 1 transitions to ProcScr_ekrBattleEnding.
        log.clear()
        loop.battleEndFlag = f1995.getInt(0x17724).takeIf { it != 0 } ?: 1
        loop.inBattleMainRoutine()
        assertEquals(endActiveAt1995, "startEnding" in log)
        assertEquals(EkrBattleMainLoop.MainUpdate.ENTRY_OR_ENDING, activeMain)
        assertTrue("endBattle" in log)

        // Teardown (f2028): EndEkrBattleDeamon + destructor unlocks game.
        log.clear()
        loop.endEkrBattleDeamon()
        assertEquals(listOf("endDeamon"), log)
        loop.ekrBattleDeamonDestructor()
        assertEquals(deamonActiveAt2028, loop.battleDeamonActive)
        assertEquals(0, lock)
        assertEquals(1, f2028.getInt(0x200A8))
    }
}
