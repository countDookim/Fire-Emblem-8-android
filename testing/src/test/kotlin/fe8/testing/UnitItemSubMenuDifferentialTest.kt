package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.ItemInfo
import fe8.game.bm.UnitItemMenu
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.ui.Menu
import gba.core.VerifiesPort
import gbafe.core.rng.RngService
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-item-p2` against `ram_trace_ch1_item_use`.
 */
class UnitItemSubMenuDifferentialTest {
    private val assetsRoot: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))
    private val runDir: Path = assetsRoot.resolve("reference/out/ram_trace_ch1_item_use")
    private val rom: RomView by lazy {
        RomView(listOf(0x08000000 to Files.readAllBytes(assetsRoot.resolve("baserom.gba"))))
    }

    private fun setupFranz(): Triple<UnitTable, ActiveUnit, UnitItemMenu> {
        val franzBytes = Files.readAllBytes(runDir.resolve("franz.watch.bin")).copyOfRange(0, 0x48)
        val units = UnitTable(rom)
        System.arraycopy(franzBytes, 0, units.bytes, units.unitOffset(3), 0x48)
        val active = ActiveUnit().apply { unitId = 3 }
        val items = ItemInfo(rom)
        val loader = UnitLoader(units, rom, { 0 }, RngService(), { false })
        return Triple(units, active, UnitItemMenu(units, active, items, loader, chapterIndex = 1))
    }

    @Test
    @VerifiesPort(
        "ItemSubMenu_IsUseAvailable",
        "ItemSubMenu_IsEquipAvailable",
        "ItemSubMenu_IsDiscardAvailable",
    )
    fun availabilityMatchesFranzInventory() {
        val (_, active, menu) = setupFranz()
        menu.hooks.canUnitUseWeapon = { _, _ -> true }
        menu.hooks.canUnitUseItem = { _, item -> (item and 0xFF) == 0x6C }

        // Slot 0: ITEM_LANCE_IRON (0x2B14) -> Equip enabled, Use hidden, Discard enabled.
        active.action.itemSlotIndex = 0
        assertEquals(Menu.MENU_NOTSHOWN, menu.itemSubMenuIsUseAvailable())
        assertEquals(Menu.MENU_ENABLED, menu.itemSubMenuIsEquipAvailable())
        assertEquals(Menu.MENU_ENABLED, menu.itemSubMenuIsDiscardAvailable())

        // Slot 2: ITEM_VULNERARY (0x036C) -> Use enabled, Equip hidden, Discard enabled.
        active.action.itemSlotIndex = 2
        assertEquals(Menu.MENU_ENABLED, menu.itemSubMenuIsUseAvailable())
        assertEquals(Menu.MENU_NOTSHOWN, menu.itemSubMenuIsEquipAvailable())
        assertEquals(Menu.MENU_ENABLED, menu.itemSubMenuIsDiscardAvailable())
    }

    @Test
    @VerifiesPort(
        "ItemSubMenu_EquipItem",
        "ItemSubMenu_UseItem",
    )
    fun equipUseAndDiscardMatchCapturedReturnValuesAndItemSlotOrder() {
        val (units, active, menu) = setupFranz()
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        val equipRet = calls.first { it.startsWith("call_ItemSubMenu_EquipItem_1_exit ") }
            .split(" ")[3].toInt(16)
        val useRet = calls.first { it.startsWith("call_ItemSubMenu_UseItem_1_exit ") }
            .split(" ")[3].toInt(16)

        val log = mutableListOf<String>()
        menu.hooks.reopenItemSelectMenu = { log += "reopen:$it"; 0x01 }
        menu.hooks.clearBg0Bg1 = { log += "clearBg" }
        menu.hooks.doItemUse = { u, item -> log += "use:$u:${item.toString(16)}" }
        menu.hooks.playSfx = { log += "sfx:${it.toString(16)}" }
        menu.hooks.setTextFontDefault = { log += "fontDefault" }
        menu.hooks.resetTextFont = { log += "resetFont" }
        menu.hooks.endAllMenus = { log += "endMenus" }
        menu.hooks.menuFrozenHelpBox = { _, msg -> log += "help:${msg.toString(16)}" }
        menu.hooks.startMenuAt = { def, x, y, w, h, p ->
            log += "confirm:${def.toString(16)}@$x,$y,${w}x$h,p=$p"; 12
        }
        menu.hooks.unitRemoveItem = { u, s -> log += "remove:$u,$s" }
        menu.hooks.fillBg0Zero = { log += "fillBg0" }
        menu.hooks.afterDiscardItem = { log += "afterDiscard:$it" }
        menu.hooks.setMenuItemCurrent = { p, idx -> log += "cur:$p=$idx" }
        menu.hooks.copyToBg0Rect = { _, off, w, h -> log += "restoreBg0:$off,$w,$h" }
        menu.hooks.copyToBg1Rect = { _, off, w, h -> log += "restoreBg1:$off,$w,$h" }
        menu.hooks.enableBg0Bg1Sync = { log += "sync01" }

        // Equip slot 1 (ITEM_SWORD_IRON 0x2E01) -> moves to slot 0, shifts ITEM_LANCE_IRON to slot 1.
        active.action.itemSlotIndex = 1
        assertEquals(equipRet, menu.itemSubMenuEquipItem(10, Menu.MENU_ENABLED))
        assertEquals(0x2E01, units.item(3, 0))
        assertEquals(0x2B14, units.item(3, 1))
        assertEquals(0x08, menu.itemSubMenuEquipItem(10, Menu.MENU_DISABLED))
        assertTrue(log.contains("help:84d"))

        // Use slot 2 (ITEM_VULNERARY 0x036C) -> returns 0x21.
        active.action.itemSlotIndex = 2
        assertEquals(useRet, menu.itemSubMenuUseItem(10, Menu.MENU_ENABLED))
        assertEquals(0x21, useRet)
        assertTrue(log.contains("use:3:36c"))
        assertTrue(log.contains("sfx:6a"))
        assertTrue(log.contains("endMenus"))

        // Discard confirm + Yes/No.
        assertEquals(0x44, menu.itemSubMenuDiscardItem(10, Menu.MENU_ENABLED, 11, 6))
        assertTrue(log.contains("confirm:859d13c@14,6,5x0,p=10"))
        assertTrue(log.contains("cur:12=1"))
        assertEquals(0x01, menu.menuCommandSelectYes(12))
        assertTrue(log.contains("remove:3,2"))
        assertTrue(log.contains("fillBg0"))
        assertTrue(log.contains("afterDiscard:12"))
        assertEquals(0x0B, menu.menuCommandSelectNo())
        assertFalse(menu.subMenuFontActive)
        assertTrue(log.contains("restoreBg0:43,9,19"))
        assertTrue(log.contains("restoreBg1:43,9,19"))
        assertTrue(log.contains("sync01"))
    }
}
