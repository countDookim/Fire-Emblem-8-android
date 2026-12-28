package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.DoorAndChestKey
import fe8.game.bm.UnitTable
import gba.core.VerifiesPort
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-key-p1` (`DoorAndChestKey.kt`) against `ram_trace_ch8_key`.
 */
class DoorAndChestKeyDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch8_key",
    )

    @Test
    @VerifiesPort("DoorCommandEffect", "ExecKeyItem")
    fun matchesCapturedCh8DoorCommandAndKeyExecution() {
        val units = UnitTable(RomView(emptyList()))
        units.loadFrom(Files.readAllBytes(runDir.resolve("colm_at_door.ewram.bin")))
        val active = ActiveUnit().apply { unitId = 8 } // Colm at (20,8) below Door (20,7)
        val key = DoorAndChestKey(units, active)

        val log = mutableListOf<String>()
        key.hooks.getUnitKeyItemSlotForTerrain = { _, terrain ->
            if (terrain == DoorAndChestKey.TERRAIN_DOOR) 1 else -1
        }
        key.hooks.unitUpdateUsedItem = { uid, slot -> log += "use:$uid,$slot" }
        key.hooks.startAvailableDoorTileEvent = { x, y -> log += "door:$x,$y" }
        key.hooks.startAvailableChestTileEvent = { x, y -> log += "chest:$x,$y" }
        key.hooks.playSoundEffect = { log += "sfx:$it" }
        key.hooks.setTargetStatusOut = { log += "statusOut:$it" }

        assertEquals(0x17, key.doorCommandEffect())
        assertEquals(DoorAndChestKey.UNIT_ACTION_DOOR, active.action.unitActionType)
        assertEquals(8, active.action.subjectIndex)
        assertEquals(1, active.action.itemSlotIndex)

        key.execKeyItem()
        assertEquals(
            listOf(
                "use:8,1",
                "door:19,8",
                "door:21,8",
                "door:20,7",
                "door:20,9",
                "chest:20,8",
                "sfx:${DoorAndChestKey.SONG_B1}",
                "statusOut:-1",
            ),
            log,
        )
    }
}
