package fe8.testing

import fe8.game.bm.EkrLevelUpMain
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
 * Differential verification for `BA-level-p3` (`EkrLevelUpMain`: `EkrLvup_DrawPreLevelValue`,
 * `EkrLvup_PutWindowOnScreen`, `EkrLvup_PrepareApGfx`, `EkrLvup_DrawNewLevel`,
 * `EkrLvup_DrawUpdatedStatus`, `EkrLvup_InitCounterForMainAnim`, `EkrLvup_MainAnime`,
 * `EkrLvup_SetHBlank`) against `ram_trace_prologue_levelup_anim` (`BA-level-cap`).
 */
class EkrLevelUpMainDifferentialTest {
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

    private class FakeEnv(
        override var preLevel: Int,
        override val postLevel: Int,
        val base: IntArray,
        val post: IntArray,
    ) : EkrLevelUpMain.Env {
        val events = mutableListOf<String>()
        var lastScroll = -1 to -1
        var lastFaceY = -1
        var lastFade = -1
        val drawnStats = mutableListOf<Pair<Int, Int>>()
        var drawnLevel: Triple<Int, Int, Int>? = null
        val statAps = mutableListOf<Pair<Int, Int>>()
        var rightMaxHpGauge = -1

        override fun baseStatus(index: Int): Int = base[index]
        override fun setBaseStatus(index: Int, value: Int) { base[index] = value }
        override fun postStatus(index: Int): Int = post[index]
        override fun drawLevelValue(value: Int, tileX: Int, tileY: Int) {
            drawnLevel = Triple(value, tileX, tileY)
        }
        override fun drawStatValue(index: Int, value: Int) { drawnStats.add(index to value) }
        override fun setScrollPositions(pos1: Int, pos2: Int) { lastScroll = pos1 to pos2 }
        override fun setFaceYPos(yPos: Int) { lastFaceY = yPos }
        override fun applyWindowFadePalette(ref: Int) { lastFade = ref }
        override fun newEkrLvupApfx(oamBase: Int, palBank: Int) {
            events.add("apfx:$oamBase,$palBank")
        }
        override fun clearStatApFlags() { events.add("clearFlags") }
        override fun drawStatupAp(
            oamBase: Int,
            palBank: Int,
            x: Int,
            y: Int,
            index: Int,
            diff: Int,
        ) {
            statAps.add(index to diff)
        }
        override fun playLvupSfx(songId: Int, volume: Int, x: Int) {
            events.add("sfx:${songId.toString(16)}")
        }
        override fun updateRightMaxHpGauge(maxHp: Int) { rightMaxHpGauge = maxHp }
        override fun endEachLvupApfx() { events.add("endApfx") }
        override fun setPrimaryHBlankHandler() { events.add("hblank") }
    }

    @Test
    @VerifiesPort(
        "EkrLvup_DrawPreLevelValue",
        "EkrLvup_PutWindowOnScreen",
        "EkrLvup_PrepareApGfx",
        "EkrLvup_DrawNewLevel",
        "EkrLvup_DrawUpdatedStatus",
        "EkrLvup_InitCounterForMainAnim",
        "EkrLvup_MainAnime",
        "EkrLvup_SetHBlank",
    )
    fun matchesLevelUpMainLoopAndStatIncrementsAgainstCapture() {
        val procs = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val unit1 = Files.readAllBytes(runDir.resolve("unit1.watch.bin"))
        val preBase = 10000 * 0x48
        val postBase = 10500 * 0x48

        val before = intArrayOf(
            unit1[preBase + 0x12].toInt() and 0xFF, // HP
            unit1[preBase + 0x14].toInt() and 0xFF, // POW
            unit1[preBase + 0x15].toInt() and 0xFF, // SKL
            unit1[preBase + 0x18].toInt() and 0xFF, // LCK
            unit1[preBase + 0x16].toInt() and 0xFF, // SPD
            unit1[preBase + 0x17].toInt() and 0xFF, // DEF
            unit1[preBase + 0x19].toInt() and 0xFF, // RES
            0,
        )
        val after = intArrayOf(
            unit1[postBase + 0x12].toInt() and 0xFF,
            unit1[postBase + 0x14].toInt() and 0xFF,
            unit1[postBase + 0x15].toInt() and 0xFF,
            unit1[postBase + 0x18].toInt() and 0xFF,
            unit1[postBase + 0x16].toInt() and 0xFF,
            unit1[postBase + 0x17].toInt() and 0xFF,
            unit1[postBase + 0x19].toInt() and 0xFF,
            0,
        )
        val preLv = unit1[preBase + 8].toInt() and 0xFF
        val postLv = unit1[postBase + 8].toInt() and 0xFF
        val env = FakeEnv(preLv, postLv, before.copyOf(), after.copyOf())
        val proc = EkrLevelUpMain.ProcState(unk44 = 0, unk48 = 0, unk4C = -2, unk50 = -4)

        // 1. EkrLvup_DrawPreLevelValue
        EkrLevelUpMain.ekrLvupDrawPreLevelValue(env)
        assertEquals(Triple(preLv, 13, 7), env.drawnLevel)

        // 2. EkrLvup_PutWindowOnScreen runs 0x15 frames reaching scroll (0, 0) and faceY 0x18.
        for (tick in 0..0x14) {
            EkrLevelUpMain.ekrLvupPutWindowOnScreen(env, proc)
            if (tick < 0x14) assertFalse(proc.broken)
        }
        assertTrue(proc.broken)
        assertEquals(0 to 0, env.lastScroll)
        assertEquals(0x18, env.lastFaceY)
        assertEquals(8, env.lastFade)

        // 3. EkrLvup_PrepareApGfx matches ProcScr_EkrLvupApfx active at f10194.
        assertTrue(hasProc(procs, 10194, 0x08759564))
        proc.broken = false
        EkrLevelUpMain.ekrLvupPrepareApGfx(env, proc)
        assertTrue(proc.broken)
        assertEquals(listOf("apfx:160,1", "clearFlags"), env.events)

        // 4. EkrLvup_DrawNewLevel updates preLevel -> postLevel and plays SONG_2CD.
        proc.broken = false
        env.events.clear()
        EkrLevelUpMain.ekrLvupDrawNewLevel(env, proc)
        assertTrue(proc.broken)
        assertEquals(postLv, env.preLevel)
        assertEquals(Triple(postLv, 13, 7), env.drawnLevel)
        assertEquals(listOf("sfx:2cd"), env.events)
        assertEquals(listOf(0 to 0), env.statAps)

        // 5. EkrLvup_InitCounterForMainAnim resets & breaks on tick 1.
        proc.broken = false
        EkrLevelUpMain.ekrLvupInitCounterForMainAnim(proc)
        assertTrue(proc.broken)
        assertEquals(0, proc.timer)
        assertEquals(0, proc.index)

        // 6. EkrLvup_MainAnime increments every stat that changed (matching f10000 -> f10500).
        proc.broken = false
        env.statAps.clear()
        val expectedStatDeltas = (0 until 8)
            .filter { after[it] != before[it] }
            .map { (it + 1) to (after[it] - before[it]) }
        var steps = 0
        while (!proc.broken && steps < 400) {
            EkrLevelUpMain.ekrLvupMainAnime(env, proc)
            steps++
        }
        assertTrue(proc.broken)
        assertEquals(EkrLevelUpMain.EKRLVUP_STAT_MAX, proc.index)
        assertEquals(expectedStatDeltas, env.statAps)
        assertEquals(after[0], env.rightMaxHpGauge)
        assertEquals(after.toList(), env.base.toList())
        assertEquals(expectedStatDeltas.size, env.drawnStats.size)

        // 7. EkrLvup_DrawUpdatedStatus draws the updated HP stat value directly.
        env.drawnStats.clear()
        EkrLevelUpMain.ekrLvupDrawUpdatedStatus(env, 0)
        assertEquals(listOf(0 to after[0]), env.drawnStats)

        // 8. EkrLvup_SetHBlank waits 0x6E ticks then ends APfx and sets HBlank.
        proc.broken = false
        env.events.clear()
        for (tick in 0..0x6D) {
            EkrLevelUpMain.ekrLvupSetHBlank(env, proc)
            if (tick < 0x6D) assertFalse(proc.broken)
        }
        assertTrue(proc.broken)
        assertEquals(listOf("endApfx", "hblank"), env.events)
    }
}
