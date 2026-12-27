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

    @Test
    @VerifiesPort(
        "CountGreenUnits",
        "AreUnitsAllied",
        "BmMain_ChangePhase",
        "PhaseIntro_InitGraphics",
        "BuildAiUnitList",
    )
    fun greenPhaseCycleAlliesAndBannerMatchCapture() {
        val ewram = Files.readAllBytes(runDir.resolve("r01213.ewram.bin"))
        val units = UnitTable(rom)
        units.loadFrom(ewram)
        val playSt = PlaySt().apply {
            chapterTurnNumber = 1
            faction = GreenPhase.FACTION_BLUE
        }
        val gp = GreenPhase(units, playSt)

        // Chapter 2 Turn 1 starts with 2 green units (Ross + Garcia).
        assertEquals(2, gp.countGreenUnits())
        assertTrue(gp.areUnitsAllied(0x01, 0x41))
        assertFalse(gp.areUnitsAllied(0x41, 0x81))

        assertEquals(0, gp.phaseIntroBannerIndex(GreenPhase.FACTION_BLUE))
        assertEquals(1, gp.phaseIntroBannerIndex(GreenPhase.FACTION_RED))
        assertEquals(2, gp.phaseIntroBannerIndex(GreenPhase.FACTION_GREEN))

        gp.changePhase() // BLUE -> RED
        assertEquals(GreenPhase.FACTION_RED, playSt.faction)
        gp.changePhase() // RED -> GREEN
        assertEquals(GreenPhase.FACTION_GREEN, playSt.faction)

        val aiList = IntArray(8)
        assertEquals(2, gp.buildAiUnitList(aiList))
        assertEquals(0x41, aiList[0])
        assertEquals(0x42, aiList[1])

        gp.changePhase() // GREEN -> BLUE (turn 1 -> 2)
        assertEquals(GreenPhase.FACTION_BLUE, playSt.faction)
        assertEquals(2, playSt.chapterTurnNumber)
    }
}
