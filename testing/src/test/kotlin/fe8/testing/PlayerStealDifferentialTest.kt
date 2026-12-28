package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.StealMenu
import fe8.game.bm.UnitTable
import gba.core.VerifiesPort
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-steal-p1` / `C14-steal-p2` (`StealMenu.kt`) against
 * `ram_trace_ch8_steal`.
 */
class PlayerStealDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch8_steal",
    )

    @Test
    @VerifiesPort(
        "MakeTargetListForSteal",
        "StealCommandEffect",
        "ActionSteal",
    )
    fun matchesCapturedCh8ColmStealDoorKey() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        for (name in listOf(
            "call_MakeTargetListForSteal_3_entry",
            "call_StealCommandEffect_1_entry",
            "call_StealCommandEffect_1_exit",
            "call_ActionSteal_1_entry",
            "call_ActionSteal_1_exit",
        )) {
            assertTrue(calls.any { it.startsWith("$name ") }, "Missing $name in calls.txt")
        }

        val afterUnits = UnitTable(RomView(emptyList()))
        afterUnits.loadFrom(Files.readAllBytes(runDir.resolve("after_steal.ewram.bin")))

        val units = UnitTable(RomView(emptyList()))
        units.loadFrom(Files.readAllBytes(runDir.resolve("steal_menu.ewram.bin")))
        val active = ActiveUnit().apply {
            unitId = 8 // Colm (BLUE[7])
            action.subjectIndex = 8
            action.targetIndex = 0x8A // RED[9] (0x80 + 10)
        }
        val steal = StealMenu(units, active)

        val log = mutableListOf<String>()
        val targets = mutableListOf<Int>()
        steal.hooks.getItemType = { item -> if ((item and 0xFF) == 0x6A) StealMenu.ITYPE_ITEM else 1 }
        steal.hooks.clearRangeMap = { log += "clrRange" }
        steal.hooks.forEachAdjacentUnit = { _, _, cb ->
            cb(0x8A) // RED[9] holding 0x16A (stealable)
            cb(1) // ally (skipped)
        }
        steal.hooks.addTarget = { _, _, uid, _ -> targets += uid }
        steal.hooks.clearBg0Bg1 = { log += "clrBg01" }
        steal.hooks.startStealTargetSelection = { log += "startSel" }
        steal.hooks.getUnitItemCount = { 2 }
        steal.hooks.unitRemoveItem = { uid, slot -> log += "rm:$uid,$slot" }
        steal.hooks.unitAddItem = { uid, item -> log += "add:$uid,${item.toString(16)}" }
        steal.hooks.battleInitItemEffect = { uid, slot -> log += "init:$uid,$slot" }
        steal.hooks.applyStealMiscAction = { tid, item -> log += "misc:$tid,${item.toString(16)}" }
        steal.hooks.endAllMus = { log += "endMu" }
        steal.hooks.beginMapAnimForSteal = { log += "anim" }

        assertEquals(0x07, steal.stealCommandEffect(StealMenu.MENU_ENABLED))
        assertEquals(listOf(0x8A), targets)

        val stolenItem = units.item(0x8A, 1)
        assertEquals(afterUnits.item(8, 2), stolenItem)
        assertEquals(0, afterUnits.item(0x8A, 1))
        active.action.itemSlotIndex = 1
        active.action.unitActionType = StealMenu.UNIT_ACTION_STEAL

        assertEquals(StealMenu.US_DROP_ITEM, units.state(0x8A) and StealMenu.US_DROP_ITEM)
        assertEquals(0, steal.actionSteal())
        assertEquals(
            afterUnits.state(0x8A) and StealMenu.US_DROP_ITEM,
            units.state(0x8A) and StealMenu.US_DROP_ITEM,
        )
        assertEquals(
            listOf(
                "clrBg01",
                "clrRange",
                "startSel",
                "rm:138,1",
                "add:8,16a",
                "init:8,-1",
                "misc:138,16a",
                "endMu",
                "anim",
            ),
            log,
        )
    }
}
