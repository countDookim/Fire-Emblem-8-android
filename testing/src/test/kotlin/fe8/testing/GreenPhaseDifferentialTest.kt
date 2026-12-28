package fe8.testing

import fe8.game.RomView
import fe8.game.bm.GreenPhase
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitTable
import gba.core.VerifiesPort
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-green-p1` against `ram_trace_ch2_green_phase`.
 */
class GreenPhaseDifferentialTest {
    private val assetsRoot: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))
    private val runDir: Path = assetsRoot.resolve("reference/out/ram_trace_ch2_green_phase")
    private val rom: RomView by lazy {
        RomView(listOf(0x08000000 to Files.readAllBytes(assetsRoot.resolve("baserom.gba"))))
    }

    private fun readLeU16(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xFF) or ((buf[off + 1].toInt() and 0xFF) shl 8)

    @Test
    @VerifiesPort(
        "CountGreenUnits",
        "AreUnitsAllied",
        "SwitchPhases",
        "BmMain_ChangePhase",
        "BuildAiUnitList",
    )
    fun greenPhaseCycleAlliesAndAiListMatchCapturedEwram() {
        val ewramStart = Files.readAllBytes(runDir.resolve("r01213.ewram.bin"))
        val gPlayWatch = Files.readAllBytes(runDir.resolve("gplayst.watch.bin"))
        val aiWatch = Files.readAllBytes(runDir.resolve("aistate.watch.bin"))
        val units = UnitTable(rom)
        units.loadFrom(ewramStart)

        val playSt = PlaySt().apply {
            chapterTurnNumber = readLeU16(gPlayWatch, 0x10)
            faction = gPlayWatch[0x0F].toInt() and 0xFF
        }
        assertEquals(1, playSt.chapterTurnNumber)
        assertEquals(GreenPhase.FACTION_BLUE, playSt.faction)

        val gp = GreenPhase(units, playSt)
        val log = mutableListOf<String>()
        gp.hooks.clearActiveFactionGrayedStates = { log += "clearGray" }
        gp.hooks.refreshUnitSprites = { log += "sprites" }
        gp.hooks.runPhaseSwitchEvents = { log += "events"; false }
        gp.hooks.getUnitAiPriority = { it + 100 }

        // Chapter 2 Turn 1 starts with 2 green units (0x41, 0x42).
        assertEquals(2, gp.countGreenUnits())
        assertTrue(gp.areUnitsAllied(0x01, 0x41))
        assertFalse(gp.areUnitsAllied(0x41, 0x81))

        assertEquals(0, gp.phaseIntroBannerIndex(GreenPhase.FACTION_BLUE))
        assertEquals(1, gp.phaseIntroBannerIndex(GreenPhase.FACTION_RED))
        assertEquals(2, gp.phaseIntroBannerIndex(GreenPhase.FACTION_GREEN))

        // BLUE -> RED (matches gplayst.watch.bin sample 24).
        assertTrue(gp.changePhase())
        assertEquals(listOf("clearGray", "sprites", "events"), log)
        assertEquals(gPlayWatch[24 * 0x4C + 0x0F].toInt() and 0xFF, playSt.faction)

        // RED -> GREEN (matches gplayst.watch.bin sample 414).
        gp.switchPhases()
        assertEquals(gPlayWatch[414 * 0x4C + 0x0F].toInt() and 0xFF, playSt.faction)

        // BuildAiUnitList matches captured gAiState.units at turn-2 start (sample 1012).
        val aiList = IntArray(8)
        val aiPrios = IntArray(8)
        assertEquals(2, gp.buildAiUnitList(aiList, aiPrios))
        assertEquals(aiWatch[1012 * 0x98 + 0].toInt() and 0xFF, aiList[0])
        assertEquals(aiWatch[1012 * 0x98 + 1].toInt() and 0xFF, aiList[1])
        assertEquals(0x41 + 100, aiPrios[0])
        assertEquals(0x42 + 100, aiPrios[1])

        // Sleep status skips unit in BuildAiUnitList.
        units.bytes[units.unitOffset(0x41) + 0x30] = GreenPhase.UNIT_STATUS_SLEEP.toByte()
        assertEquals(1, gp.buildAiUnitList(aiList))
        assertEquals(0x42, aiList[0])

        // GREEN -> BLUE (turn 1 -> 2, matches gplayst.watch.bin sample 1012).
        gp.switchPhases()
        assertEquals(gPlayWatch[1012 * 0x4C + 0x0F].toInt() and 0xFF, playSt.faction)
        assertEquals(readLeU16(gPlayWatch, 1012 * 0x4C + 0x10), playSt.chapterTurnNumber)
    }
}
