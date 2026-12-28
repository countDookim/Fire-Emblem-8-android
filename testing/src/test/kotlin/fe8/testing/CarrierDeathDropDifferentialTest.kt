package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.CarrierDeathDrop
import fe8.game.bm.UnitTable
import gba.core.VerifiesPort
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-deathdrop-p1` (`CarrierDeathDrop.kt`) against
 * `ram_trace_carrier_death_drop`.
 */
class CarrierDeathDropDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_carrier_death_drop",
    )

    @Test
    @VerifiesPort(
        "UnitGetDeathDropLocation",
        "DropRescueOnDeath",
        "DeathDropSpriteAnim_Loop",
        "DeathDropSpriteAnim_ExecAnyTrap",
        "DeathDropSpriteAnim_End",
        "ExecTrapAfterDeathDrop",
    )
    fun matchesCapturedVanessaMoulderDeathDrop() {
        val afterEwBytes = Files.readAllBytes(runDir.resolve("after_death.ewram.bin"))
        val afterEw = ByteBuffer.wrap(afterEwBytes).order(ByteOrder.LITTLE_ENDIAN)
        val dropX = afterEw.get(0x2BFB4 + 0x10).toInt() and 0xFF
        val dropY = afterEw.get(0x2BFB4 + 0x11).toInt() and 0xFF
        assertEquals(9, dropX)
        assertEquals(9, dropY)

        val units = UnitTable(RomView(emptyList()))
        units.loadFrom(afterEwBytes)
        // Reconstruct carrier death moment: Vanessa (id=5) at (9,10), HP=0, rescuing Moulder (id=6).
        val vOff = units.unitOffset(5)
        units.bytes[vOff + 0x0C] = 0x15.toByte() // US_RESCUING | US_DEAD | US_HIDDEN
        units.bytes[vOff + 0x10] = 9
        units.bytes[vOff + 0x11] = 10
        units.bytes[vOff + 0x13] = 0
        units.bytes[vOff + 0x1B] = 6

        val active = ActiveUnit().apply { unitId = 0x81 }
        val dd = CarrierDeathDrop(units, active)
        val unitMap = mutableMapOf<Pair<Int, Int>, Int>()
        var droppedTo = -1 to -1
        var sfx = -1
        var trapMode = -1
        var refreshedMaps = false
        var refreshedSprites = false
        val spriteYs = mutableListOf<Int>()

        dd.hooks.movementAt = { x, y -> if (kotlin.math.abs(x - 9) + kotlin.math.abs(y - 10) == 1) 1 else 0xFF }
        dd.hooks.unitMapAt = { x, y -> unitMap[x to y] ?: 0 }
        dd.hooks.setUnitMapAt = { x, y, v -> unitMap[x to y] = v }
        dd.hooks.unitDrop = { _, x, y -> droppedTo = x to y }
        dd.hooks.playSoundEffect = { sfx = it }
        dd.hooks.putUnitSprite = { _, _, y, _ -> spriteYs += y }
        dd.hooks.execTrap = { _, mode ->
            trapMode = mode
            false
        }
        dd.hooks.refreshEntityBmMaps = { refreshedMaps = true }
        dd.hooks.refreshUnitSprites = { refreshedSprites = true }

        // Ties around (9,10) at distance 1 -> bottom-right to top-left scan selects (9,9).
        val proc = dd.dropRescueOnDeath(5)
        assertNotNull(proc)
        assertEquals(dropX to dropY, droppedTo)
        assertEquals(6, proc!!.unitId)
        assertEquals(CarrierDeathDrop.SONG_AC, sfx)
        assertEquals(CarrierDeathDrop.DEATH_DROP_FRAMES, proc.clockEnd)

        repeat(CarrierDeathDrop.DEATH_DROP_FRAMES - 1) {
            dd.deathDropSpriteAnimLoop(proc)
            assertFalse(proc.broken)
        }
        dd.deathDropSpriteAnimLoop(proc)
        assertTrue(proc.broken)
        assertEquals(CarrierDeathDrop.DEATH_DROP_FRAMES, spriteYs.size)
        // First frame starts at carrier y=160; second frame jumps by ySpeed=-5 -> 154 (160 - 1 - 5).
        assertEquals(160, spriteYs[0])
        assertEquals(154, spriteYs[1])

        dd.deathDropSpriteAnimExecAnyTrap(proc)
        assertEquals(CarrierDeathDrop.TRAP_MODE_DEATH_DROP, trapMode)

        dd.deathDropSpriteAnimEnd()
        assertTrue(refreshedMaps)
        assertTrue(refreshedSprites)
    }
}
