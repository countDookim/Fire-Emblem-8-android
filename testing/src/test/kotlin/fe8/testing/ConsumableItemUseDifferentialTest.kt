package fe8.testing

import fe8.data.GameDatabase
import fe8.data.loader.RomGameDatabaseLoader
import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.ItemInfo
import fe8.game.bm.ItemUse
import fe8.game.bm.UnitTable
import gba.core.VerifiesPort
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-item-p3` against `ram_trace_ch1_item_use`.
 */
class ConsumableItemUseDifferentialTest {
    private val assetsRoot: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))
    private val runDir: Path = assetsRoot.resolve("reference/out/ram_trace_ch1_item_use")
    private val rom: RomView by lazy {
        RomView(listOf(0x08000000 to Files.readAllBytes(assetsRoot.resolve("baserom.gba"))))
    }
    private val db: GameDatabase by lazy { RomGameDatabaseLoader.load(rom.wholeRomBytes()) }

    private fun setupFranz(): Triple<UnitTable, ActiveUnit, ItemUse> {
        val franzBytes = Files.readAllBytes(runDir.resolve("franz.watch.bin")).copyOfRange(0, 0x48)
        val units = UnitTable(rom)
        System.arraycopy(franzBytes, 0, units.bytes, units.unitOffset(3), 0x48)
        val active = ActiveUnit().apply {
            unitId = 3
            action.subjectIndex = 3
            action.itemSlotIndex = 2
            action.targetIndex = 3
        }
        return Triple(units, active, ItemUse(units, active, ItemInfo(rom), db))
    }

    @Test
    @VerifiesPort(
        "CanUnitUseItem",
        "CanUnitUseHealItem",
        "DoItemUse",
        "SetItemUseAction",
    )
    fun usabilityAndDispatchMatchFranzVulneraryWindow() {
        val (units, active, itemUse) = setupFranz()
        val log = mutableListOf<String>()
        itemUse.hooks.clearBg0Bg1 = { log += "clearBg" }
        itemUse.hooks.endFaceById = { log += "endFace:$it" }

        // Damaged Franz (15/20 HP) can use ITEM_VULNERARY (0x036C), not ITEM_LANCE_IRON (0x2B14).
        assertTrue(itemUse.canUnitUseHealItem(3))
        assertTrue(itemUse.canUnitUseItem(3, 0x036C))
        assertFalse(itemUse.canUnitUseItem(3, 0x2B14))

        // At full HP (20/20), CanUnitUseHealItem returns false.
        units.bytes[units.unitOffset(3) + 0x13] = 20
        assertFalse(itemUse.canUnitUseHealItem(3))
        units.bytes[units.unitOffset(3) + 0x13] = 15

        itemUse.doItemUse(3, 0x036C)
        assertEquals(0x1A, active.action.unitActionType)
        assertTrue(log.contains("clearBg"))
        assertTrue(log.contains("endFace:0"))
    }

    @Test
    @VerifiesPort(
        "ActionStaffDoorChestUseItem",
        "ExecVulneraryItem",
        "AfterItemUse_SetTargetStatus",
        "MapAnimCallSpellAssocVulenrary",
    )
    fun execVulneraryClampsHpAndMatchesCapturedEndState() {
        val (units, active, itemUse) = setupFranz()
        val franzAll = Files.readAllBytes(runDir.resolve("franz.watch.bin"))
        val endHp = franzAll[franzAll.size - 0x48 + 0x13].toInt() and 0xFF
        val log = mutableListOf<String>()
        itemUse.hooks.battleInitItemEffect = { u, s -> log += "init:$u,$s" }
        itemUse.hooks.battleApplyItemEffect = { log += "apply" }
        itemUse.hooks.beginBattleAnimations = { log += "anim" }
        itemUse.hooks.setUnitStatus = { u, st -> log += "status:$u,$st" }
        itemUse.hooks.newMapAnimEffectAnimator = { u, sh, pal, sfx ->
            log += "fx:$u:${sh.toString(16)}:${pal.toString(16)}:${sfx.toString(16)}"
        }

        itemUse.actionStaffDoorChestUseItem()
        assertEquals(0, itemUse.actorHasItemEffectTarget)
        assertEquals(endHp, units.currentHp(3))
        assertEquals(20, endHp)
        assertEquals(-5, itemUse.lastHpChange)
        assertEquals(0x6C, itemUse.actorWeaponBefore)
        assertEquals(listOf("init:3,2", "apply", "anim"), log)

        itemUse.targetStatusOut = 2
        itemUse.afterItemUseSetTargetStatus()
        assertEquals(-1, itemUse.targetStatusOut)
        assertTrue(log.contains("status:3,2"))

        itemUse.mapAnimCallSpellAssocVulenrary(3)
        assertTrue(log.contains("fx:3:89af950:89aff78:89"))
    }
}
