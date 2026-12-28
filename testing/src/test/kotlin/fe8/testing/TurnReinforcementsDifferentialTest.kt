package fe8.testing

import fe8.game.RomView
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import gba.core.VerifiesPort
import gbafe.core.rng.RngService
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-reinforce-p1` (`GenUnitDefinitionFinalPosition`) against
 * `ram_trace_ch2_reinforce`.
 */
class TurnReinforcementsDifferentialTest {
    private val assets: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))
    private val runDir: Path = assets.resolve("reference/out/ram_trace_ch2_reinforce")

    @Test
    @VerifiesPort("GenUnitDefinitionFinalPosition")
    fun matchesCapturedCh2ReinforcementRedaFinalPositions() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        for (name in listOf(
            "call_RunPhaseSwitchEvents_6_entry",
            "call_Event2C_LoadUnits_1_entry",
            "call_LoadUnit_800F704_1_entry",
            "call_LoadUnit_1_entry",
            "call_GenUnitDefinitionFinalPosition_1_entry",
            "call_GenUnitDefinitionFinalPosition_2_entry",
        )) {
            assertTrue(calls.any { it.startsWith("$name ") }, "Missing $name in calls.txt")
        }

        val romBytes = Files.readAllBytes(assets.resolve("baserom.gba"))
        val rom = RomView.ofRom(romBytes)
        val t3 = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("turn3_reinf.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        // Two Ch. 2 Turn 3 reinforcement Brigands spawned at (1,9) and (0,9) from REDA pointers.
        val expected = listOf(
            Triple(0x088B42B4, t3.get(0x2D124 + 0x10).toInt() and 0xFF, t3.get(0x2D124 + 0x11).toInt() and 0xFF),
            Triple(0x088B42BC, t3.get(0x2D16C + 0x10).toInt() and 0xFF, t3.get(0x2D16C + 0x11).toInt() and 0xFF),
        )
        assertEquals(1, expected[0].second)
        assertEquals(9, expected[0].third)
        assertEquals(0, expected[1].second)
        assertEquals(9, expected[1].third)

        val table = UnitTable(rom)
        val loader = UnitLoader(table, rom, { 0 }, RngService()) { false }
        val off = table.unitOffset(1)
        for ((redaPtr, ex, ey) in expected) {
            val def = UnitLoader.UnitDef(
                charIndex = 0x8E,
                classIndex = 0x41,
                leaderCharIndex = 0,
                autolevel = false,
                allegiance = 2,
                level = 2,
                x = 0,
                y = 1,
                genMonster = false,
                itemDrop = false,
                sumFlag = false,
                redaCount = 1,
                redas = redaPtr,
                items = intArrayOf(0x1F, 0, 0, 0),
                ai = intArrayOf(0, 4, 9, 0),
            )
            loader.genUnitDefinitionFinalPosition(def, off)
            assertEquals(ex, table.bytes[off + 0x10].toInt() and 0xFF)
            assertEquals(ey, table.bytes[off + 0x11].toInt() and 0xFF)
        }
    }
}
