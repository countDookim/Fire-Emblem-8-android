package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.HealStaff
import fe8.game.bm.StaffMenu
import fe8.game.bm.UnitTable
import gba.core.VerifiesPort
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-heal-p2` / `C14-heal-p3` (`StaffMenu.kt`) against
 * `ram_trace_ch2_heal_staff_p2`.
 */
class HealStaffTargetAndHelpDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch2_heal_staff_p2",
    )

    @Test
    @VerifiesPort(
        "CanUnitUseStaff",
        "GetUnitStaffReachBits",
        "HealMapSelect_Init",
        "HealMapSelect_SwitchIn",
        "SetStaffUseAction",
        "StaffSelectOnSelect",
        "DoUseHealStaff",
    )
    fun matchesCapturedCh2HealStaffMenuAndActionSetup() {
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        for (name in listOf(
            "call_CanUnitUseStaff_1_entry",
            "call_GetUnitStaffReachBits_1_entry",
            "call_HealMapSelect_Init_1_entry",
            "call_HealMapSelect_SwitchIn_1_entry",
            "call_SetStaffUseAction_1_entry",
            "call_StaffSelectOnSelect_1_entry",
            "call_DoUseHealStaff_1_entry",
        )) {
            assertTrue(calls.any { it.startsWith("$name ") }, "Missing $name in calls.txt")
        }

        val reachExit = calls.first { it.startsWith("call_GetUnitStaffReachBits_1_exit ") }.split(' ')
        // Moulder has Heal staff (range 1) -> REACH_RANGE1 (1).
        assertEquals(StaffMenu.REACH_RANGE1, reachExit[3].toInt(16))

        val units = UnitTable(RomView(emptyList()))
        val healDir = Path.of(
            System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
            "reference/out/ram_trace_ch2_heal_staff",
        )
        units.loadFrom(Files.readAllBytes(healDir.resolve("before_heal.ewram.bin")))
        val active = ActiveUnit().apply { unitId = 6 }
        val staff = StaffMenu(units, active)

        val log = mutableListOf<String>()
        staff.hooks.getItemAttributes = { item ->
            if ((item and 0xFF) == HealStaff.ITEM_STAFF_HEAL) HealStaff.IA_STAFF else 0
        }
        staff.hooks.getItemType = { HealStaff.ITYPE_STAFF }
        staff.hooks.getItemRequiredExp = { 1 }
        staff.hooks.getItemMaxRange = { 1 }
        staff.hooks.startUnitHpInfoWindow = { log += "hpWin" }
        staff.hooks.changeActiveUnitFacing = { x, y -> log += "face:$x,$y" }
        staff.hooks.refreshUnitHpInfoWindow = { log += "refresh:$it" }
        staff.hooks.hideMoveRangeGraphics = { log += "hideRange" }
        staff.hooks.clearAndSyncBg2 = { log += "clrBg2" }
        staff.hooks.fillMovementMapNeg1 = { log += "fillMov" }
        staff.hooks.startHealTargetSelection = { log += "sel:$it" }

        val healItem = units.item(6, 0)
        assertTrue(staff.canUnitUseStaff(6, healItem))
        assertFalse(staff.canUnitUseStaff(6, 0))
        assertEquals(StaffMenu.REACH_RANGE1, staff.getUnitStaffReachBits(6))

        staff.healMapSelectInit()
        staff.healMapSelectSwitchIn(4, 3, 7)
        staff.doUseHealStaff(6) { log += "targets:$it" }
        val act = staff.staffSelectOnSelect(7)
        assertEquals(0x17, act)
        assertEquals(7, active.action.targetIndex)
        assertEquals(StaffMenu.UNIT_ACTION_STAFF, active.action.unitActionType)
        assertEquals(
            listOf(
                "hpWin", "face:4,3", "refresh:7",
                "targets:6", "fillMov", "sel:${StaffMenu.MSG_SELECT_HEAL_TARGET}",
                "hideRange", "clrBg2",
            ),
            log,
        )
    }
}
