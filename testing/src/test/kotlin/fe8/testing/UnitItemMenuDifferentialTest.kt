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
 * Differential test for `C14-item-p1` against `ram_trace_ch1_item_use`.
 */
class UnitItemMenuDifferentialTest {
    private val assetsRoot: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))
    private val runDir: Path = assetsRoot.resolve("reference/out/ram_trace_ch1_item_use")
    private val rom: RomView by lazy {
        val bytes = Files.readAllBytes(assetsRoot.resolve("baserom.gba"))
        RomView(listOf(0x08000000 to bytes))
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
    @VerifiesPort("ItemCommandEffect")
    fun itemCommandEffectMatchesCapturedReturnValueAndUiSetup() {
        val (_, _, menu) = setupFranz()
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        val exitLine = calls.first { it.startsWith("call_ItemCommandEffect_1_exit ") }
        val expectedRet = exitLine.split(" ")[3].toInt(16)

        val log = mutableListOf<String>()
        menu.hooks.resetIconGraphics = { log += "resetIcons" }
        menu.hooks.loadIconPalettes = { log += "loadPal:$it" }
        menu.hooks.resetTextFont = { log += "resetFont" }
        menu.hooks.startOrphanMenu = { log += "menu:${it.toString(16)}"; 42 }
        menu.hooks.startFace = { slot, fid, x, y, disp -> log += "face:$slot,$fid,$x,$y,$disp" }
        menu.hooks.setFaceBlinkControlById = { slot, c -> log += "blink:$slot,$c" }
        menu.hooks.forceMenuItemPanel = { id, u, x, y -> log += "panel:$id,$u,$x,$y" }

        assertEquals(0, menu.itemCommandEffect(Menu.MENU_DISABLED))
        assertTrue(log.isEmpty())

        assertEquals(expectedRet, menu.itemCommandEffect(Menu.MENU_ENABLED))
        assertEquals(0x17, expectedRet)
        assertTrue(log.contains("resetIcons"))
        assertTrue(log.contains("loadPal:4"))
        assertTrue(log.contains("resetFont"))
        assertTrue(log.contains("menu:859d184"))
        assertTrue(log.any { it.startsWith("face:0,") && it.endsWith(",176,12,2") })
        assertTrue(log.contains("blink:0,5"))
        assertTrue(log.contains("panel:42,3,15,11"))
    }

    @Test
    @VerifiesPort(
        "ItemSelectMenu_TextDraw",
        "ItemSelectMenu_Usability",
        "ItemSelectMenu_Effect",
        "Menu_SwitchIn",
        "Menu_SwitchOut_DoNothing",
        "sub_80234AC",
        "ItemSubMenuEnd",
    )
    fun itemSelectMenuDrawUsabilityEffectSwitchAndSubMenuLifecycle() {
        val (_, active, menu) = setupFranz()
        val events = mutableListOf<String>()
        menu.hooks.weaponSelectMenuDraw = { item, x, y -> events += "wdraw:${item.toString(16)}@$x,$y" }
        menu.hooks.weaponSelectMenuIsAvailable = { events += "wavail:$it"; Menu.MENU_ENABLED }
        menu.hooks.canUnitUseItem = { _, item -> (item and 0xFF) == 0x6C }
        menu.hooks.drawItemMenuLine = { item, usable, x, y -> events += "idraw:${item.toString(16)}:$usable@$x,$y" }
        menu.hooks.enableBg0Sync = { events += "bg0sync" }
        menu.hooks.updateMenuItemPanel = { events += "panelUpdate:$it" }
        menu.hooks.initSubMenuTextFont = { off, tile, pal -> events += "font:$off,$tile,$pal" }
        menu.hooks.copyBg0RectTo = { off, _, w, h -> events += "copyBg0:$off,$w,$h" }
        menu.hooks.copyBg1RectTo = { off, _, w, h -> events += "copyBg1:$off,$w,$h" }
        menu.hooks.startMenuAt = { def, x, y, w, h, p ->
            events += "subMenu:${def.toString(16)}@$x,$y,${w}x$h,p=$p"; 9
        }
        menu.hooks.setTextFontDefault = { events += "fontDefault" }

        // Franz slots: 0=ITEM_LANCE_IRON (0x2B14), 1=ITEM_SWORD_IRON (0x2E01), 2=ITEM_VULNERARY (0x036C), 4=empty.
        assertEquals(Menu.MENU_DISABLED, menu.itemSelectMenuUsability(0))
        assertTrue(events.contains("wavail:0"))
        assertEquals(Menu.MENU_ENABLED, menu.itemSelectMenuUsability(2))
        assertEquals(Menu.MENU_NOTSHOWN, menu.itemSelectMenuUsability(4))

        assertEquals(0, menu.itemSelectMenuTextDraw(0, 2, 3))
        assertTrue(events.contains("wdraw:2b14@2,3"))
        assertEquals(0, menu.itemSelectMenuTextDraw(2, 2, 7))
        assertTrue(events.contains("idraw:36c:true@2,7"))
        assertTrue(events.contains("bg0sync"))

        assertEquals(0, menu.menuSwitchIn(2))
        assertTrue(events.contains("panelUpdate:2"))
        assertEquals(0, menu.menuSwitchOutDoNothing())

        assertEquals(0x04, menu.itemSelectMenuEffect(2, 2, 7, 42))
        assertEquals(2, active.action.itemSlotIndex)
        assertTrue(menu.subMenuFontActive)
        assertTrue(events.contains("font:16384,512,0"))
        assertTrue(events.contains("copyBg0:43,9,19"))
        assertTrue(events.contains("copyBg1:43,9,19"))
        assertTrue(events.contains("subMenu:859d118@11,6,7x0,p=42"))

        menu.itemSubMenuEnd()
        assertFalse(menu.subMenuFontActive)
        assertTrue(events.contains("fontDefault"))
    }
}
