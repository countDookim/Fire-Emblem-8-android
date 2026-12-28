package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.HealStaff
import fe8.game.bm.UnitTable
import gba.core.VerifiesPort
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-heal-p1` against `ram_trace_ch2_heal_staff`.
 */
class HealStaffDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch2_heal_staff",
    )

    private fun loadUnitTable(fileName: String): UnitTable {
        val ewram = Files.readAllBytes(runDir.resolve(fileName))
        val units = UnitTable(RomView(emptyList()))
        units.loadFrom(ewram)
        return units
    }

    @Test
    @VerifiesPort(
        "StaffCommandUsability",
        "StaffCommandEffect",
        "GetUnitItemHealAmount",
        "ExecStandardHeal",
    )
    fun matchesHealStaffCapture() {
        val units = loadUnitTable("before_heal.ewram.bin")
        val afterRef = loadUnitTable("after_heal.ewram.bin")
        val active = ActiveUnit()
        active.unitId = 6 // Moulder (BLUE[5])
        active.action.subjectIndex = 6
        active.action.targetIndex = 7 // Ross (BLUE[6])
        active.action.itemSlotIndex = 0
        val heal = HealStaff(units, active)

        val log = mutableListOf<String>()
        heal.hooks.getItemType = { item -> if ((item and 0xFF) == HealStaff.ITEM_STAFF_HEAL) 4 else 0 }
        heal.hooks.getItemAttributes = { item ->
            if ((item and 0xFF) == HealStaff.ITEM_STAFF_HEAL) HealStaff.IA_STAFF else 0
        }
        heal.hooks.canUnitUseItem = { _, item -> (item and 0xFF) == HealStaff.ITEM_STAFF_HEAL }
        heal.hooks.isUnitMagicSealed = { false }
        heal.hooks.getUnitPower = { 4 } // Moulder base mag = 4 -> 10 + 4 = 14 (0x0E)
        heal.hooks.resetIconGraphics = { log += "resetIcons" }
        heal.hooks.loadIconPalettes = { log += "loadPal:$it" }
        heal.hooks.startStaffItemSelectMenu = { log += "staffMenu" }
        heal.hooks.getUnitPortraitId = { 0x16 }
        heal.hooks.startFace = { s, p, x, y, d -> log += "face:$s,$p,$x,$y,$d" }
        heal.hooks.setFaceBlinkControlById = { s, c -> log += "blink:$s,$c" }
        heal.hooks.forceMenuItemPanel = { u, x, y -> log += "panel:$u,$x,$y" }
        heal.hooks.battleInitItemEffect = { u, s -> log += "init:$u,$s" }
        heal.hooks.battleInitItemEffectTarget = { t -> log += "initT:$t" }
        heal.hooks.battleApplyItemEffect = { log += "apply" }
        heal.hooks.beginBattleAnimations = { log += "anim" }

        assertEquals(1, heal.staffCommandUsability())
        assertEquals(0x17, heal.staffCommandEffect(1))
        assertEquals(0x0E, heal.getUnitItemHealAmount(6, units.item(6, 0)))
        assertEquals(-10, heal.execStandardHeal()) // 5 -> 15 HP (clamped at max HP 15)
        assertEquals(afterRef.currentHp(7), units.currentHp(7))
        assertEquals(
            listOf(
                "resetIcons", "loadPal:4", "staffMenu", "face:0,22,176,12,2",
                "blink:0,5", "panel:6,15,11",
                "init:6,0", "initT:7", "apply", "anim",
            ),
            log,
        )
    }

    @Test
    @VerifiesPort(
        "TryAddUnitToHealTargetList",
        "MakeTargetListForAdjacentHeal",
        "ActionStaffDoorChestUseItem",
    )
    fun matchesAdjacentHealTargetListAndStaffDispatch() {
        val units = loadUnitTable("before_heal.ewram.bin")
        val afterRef = loadUnitTable("after_heal.ewram.bin")
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        assertEquals(6, calls.count { it.startsWith("call_MakeTargetListForAdjacentHeal_") && "_entry " in it })
        assertEquals(1, calls.count { it.startsWith("call_ActionStaffDoorChestUseItem_") && "_entry " in it })

        val active = ActiveUnit()
        active.unitId = 6 // Moulder
        active.action.subjectIndex = 6
        active.action.targetIndex = 7 // Ross
        active.action.itemSlotIndex = 0
        val heal = HealStaff(units, active)

        var rangeCleared = false
        var actorCleared = false
        val addedTargets = mutableListOf<Int>()
        heal.hooks.clearRangeMap = { rangeCleared = true }
        heal.hooks.forEachAdjacentUnit = { _, _, cb ->
            cb(7) // wounded ally Ross
            cb(1) // full-HP ally (must be skipped)
            cb(0x81) // enemy (must be skipped)
        }
        heal.hooks.addTarget = { _, _, uid, _ -> addedTargets += uid }
        heal.hooks.clearActorItemEffectTarget = { actorCleared = true }
        heal.hooks.getItemAttributes = { item ->
            if ((item and 0xFF) == HealStaff.ITEM_STAFF_HEAL) HealStaff.IA_STAFF else 0
        }
        heal.hooks.getUnitPower = { 4 }

        heal.makeTargetListForAdjacentHeal(6)
        assertEquals(true, rangeCleared)
        assertEquals(listOf(7), addedTargets)

        assertEquals(true, heal.actionStaffDoorChestUseItem())
        assertEquals(true, actorCleared)
        assertEquals(afterRef.currentHp(7), units.currentHp(7))
    }
}
