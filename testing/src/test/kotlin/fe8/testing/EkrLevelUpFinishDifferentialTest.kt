package fe8.testing

import fe8.game.bm.EkrLevelUpFinish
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
 * Differential verification for `BA-level-p5` (`EkrLevelUpFinish`: `NewEkrLvupApfx`,
 * `EkrLvupApfxMain`, `EkrLvupApfxEndEach`, `BanimDrawStatupAp`, `EkrLvup_PutWindowOffScreen`,
 * `EkrLvup_ResetScreen`, `EkrLvup_OnEnd`, `EndEkrLevelUp`) against
 * `ram_trace_prologue_levelup_anim` (`BA-level-cap`).
 */
class EkrLevelUpFinishDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_prologue_levelup_anim",
    )

    private fun hasProc(procs: ByteBuffer, frame: Int, addr: Int): Boolean {
        val base = frame * 0x1B00
        for (i in 0 until 64) {
            if (procs.getInt(base + i * 0x6C) == addr) return true
        }
        return false
    }

    private class FakeEnv : EkrLevelUpFinish.Env {
        override var apfxUnexist: Boolean = true
        val events = mutableListOf<String>()
        val palBanks = mutableListOf<Int>()
        val cycleOffsets = mutableListOf<Int>()
        var lastScroll = -1 to -1
        var lastFaceY = -1
        var lastFade = -1
        var bgPriorities: List<Int>? = null
        var statupArgs: List<Int>? = null
        var eobjArgs: Pair<Int, Int>? = null
        var endedLevelUp = 0

        override fun decompressApfxImg(chr: Int) { events.add("img:$chr") }
        override fun applyApfxPalette(bank: Int) { palBanks.add(bank) }
        override fun copyApfxCyclePalette(pal: Int, colorOffset: Int) {
            cycleOffsets.add(colorOffset)
        }
        override fun endEachApfxProc() { events.add("endEach") }
        override fun startStatupEmulator(x: Int, y: Int, scriptId: Int, type: Int, oam2Base: Int) {
            statupArgs = listOf(x, y, scriptId, type, oam2Base)
        }
        override fun startEobjLvupProc(index: Int, gain: Int) { eobjArgs = index to gain }
        override fun setScrollPositions(pos1: Int, pos2: Int) { lastScroll = pos1 to pos2 }
        override fun setFaceYPos(yPos: Int) { lastFaceY = yPos }
        override fun applyWindowFadePalette(ref: Int) { lastFade = ref }
        override fun endTerrainFx() { events.add("endTerrain") }
        override fun setBgMapDataOffset(bg: Int, offset: Int) {
            events.add("bgOff:$bg,${offset.toString(16)}")
        }
        override fun setBgScreenSize(bg: Int, size: Int) { events.add("bgSize:$bg,$size") }
        override fun restartTerrainFxForBattle() { events.add("restartTerrain") }
        override fun clearAndSyncBg1() { events.add("clearBg1") }
        override fun ekrGaugeSetup44(mode: Int) { events.add("gauge:$mode") }
        override fun setBgPriorities(bg0: Int, bg1: Int, bg2: Int, bg3: Int) {
            bgPriorities = listOf(bg0, bg1, bg2, bg3)
        }
        override fun endFace0() { events.add("endFace0") }
        override fun endScrollAndHBlankProcs() { events.add("endScrollHb") }
        override fun enableBattleHudEffects() { events.add("enableHud") }
        override fun endLevelUpProc() { endedLevelUp++ }
    }

    @Test
    @VerifiesPort(
        "NewEkrLvupApfx",
        "EkrLvupApfxMain",
        "EkrLvupApfxEndEach",
        "BanimDrawStatupAp",
        "EkrLvup_PutWindowOffScreen",
        "EkrLvup_ResetScreen",
        "EkrLvup_OnEnd",
        "EndEkrLevelUp",
    )
    fun matchesLevelUpApfxAndTeardownAgainstCapture() {
        val procs = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))

        // Verify captured lifetimes of APfx, eobjLvup, EkrLevelup, and OnEnd tracecall.
        assertTrue(hasProc(procs, 10194, 0x08759564)) // ProcScr_EkrLvupApfx
        assertTrue(hasProc(procs, 10428, 0x08759564))
        assertFalse(hasProc(procs, 10429, 0x08759564))
        assertTrue(hasProc(procs, 10239, 0x0875957C)) // ProcScr_eobjLvup
        assertTrue(hasProc(procs, 10429, 0x0875957C))
        assertTrue(hasProc(procs, 10442, 0x0875932C)) // ProcScr_EkrLevelup
        assertFalse(hasProc(procs, 10443, 0x0875932C))
        assertTrue(calls.any { it.startsWith("call_EkrLvup_OnEnd_1_entry 10443 ") })

        val env = FakeEnv()

        // 1. NewEkrLvupApfx
        val apfx = EkrLevelUpFinish.newEkrLvupApfx(env, 0xA0, 1)
        assertFalse(env.apfxUnexist)
        assertEquals(listOf(0x11, 0x12), env.palBanks)
        assertEquals(listOf("img:160"), env.events)

        // 2. EkrLvupApfxMain cycles every 4th tick across 0..15.
        for (tick in 1..64) {
            EkrLevelUpFinish.ekrLvupApfxMain(env, apfx)
        }
        assertEquals(16, env.cycleOffsets.size)
        assertEquals(1, env.cycleOffsets.first())
        assertEquals(0, env.cycleOffsets.last())

        // 3. EkrLvupApfxEndEach
        EkrLevelUpFinish.ekrLvupApfxEndEach(env)
        assertTrue(env.apfxUnexist)
        assertTrue(env.events.contains("endEach"))

        // 4. BanimDrawStatupAp (index=0 skips eobjLvup; index=1 spawns eobjLvup).
        EkrLevelUpFinish.banimDrawStatupAp(env, 0xA0, 1, 0x84, 0x3C, 0, 0)
        assertEquals(listOf(0x72, 0x38, 1, 0, (1 shl 12) or 0x4A0), env.statupArgs)
        assertEquals(null, env.eobjArgs)
        EkrLevelUpFinish.banimDrawStatupAp(env, 0xA0, 1, 0x45, 0x56, 1, 1)
        assertEquals(1 to 1, env.eobjArgs)

        // 5. EkrLvup_PutWindowOffScreen runs 9 ticks to scroll=0x90, faceY=0x30, fade=0.
        val mainAnim = Anim().apply { oam2Base = 0x9B00 }
        val coreAnim = Anim().apply { oam2Base = 0x7A00 }
        val proc = EkrLevelUpFinish.LevelUpProcState(aisMain = mainAnim, aisCore = coreAnim)
        for (tick in 0..8) {
            EkrLevelUpFinish.ekrLvupPutWindowOffScreen(env, proc)
            if (tick == 0) assertEquals(8, env.lastFade)
            if (tick < 8) assertFalse(proc.broken)
        }
        assertTrue(proc.broken)
        assertEquals(0x90 to 0x90, env.lastScroll)
        assertEquals(0x30, env.lastFaceY)
        assertEquals(0, env.lastFade)

        // 6. EkrLvup_ResetScreen restores layer 2, BG priorities, BG2 offset 0x7000, gauge 0.
        proc.broken = false
        env.events.clear()
        EkrLevelUpFinish.ekrLvupResetScreen(env, proc)
        assertTrue(proc.broken)
        assertEquals(
            EkrLevelUpFinish.OAM2_LAYER_2,
            mainAnim.oam2Base and EkrLevelUpFinish.OAM2_LAYER_MASK,
        )
        assertEquals(
            EkrLevelUpFinish.OAM2_LAYER_2,
            coreAnim.oam2Base and EkrLevelUpFinish.OAM2_LAYER_MASK,
        )
        assertEquals(listOf(0, 1, 2, 3), env.bgPriorities)
        assertTrue(env.events.contains("bgOff:2,7000"))
        assertTrue(env.events.contains("endFace0"))
        assertTrue(env.events.contains("restartTerrain"))

        // 7. EkrLvup_OnEnd & EndEkrLevelUp
        env.events.clear()
        EkrLevelUpFinish.ekrLvupOnEnd(env, proc)
        assertTrue(proc.finished)
        assertEquals(listOf("endScrollHb", "enableHud"), env.events)

        EkrLevelUpFinish.endEkrLevelUp(env)
        assertEquals(1, env.endedLevelUp)
    }
}
