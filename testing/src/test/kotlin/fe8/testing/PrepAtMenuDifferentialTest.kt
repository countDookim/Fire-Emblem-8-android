package fe8.testing

import fe8.game.prep.PrepAtMenu
import fe8.game.prep.PrepAtMenuHooks
import fe8.game.prep.PrepAtMenuState
import fe8.game.prep.PrepMenuProc
import fe8.game.prep.PrepRoster
import fe8.game.prep.PrepUnitAccess
import gba.core.VerifiesPort
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `PW-prep-menu-p4` against `ram_trace_prep_main_menu`
 * (`f01707`, `f01797`, `f02081`, `f02173`).
 */
class PrepAtMenuDifferentialTest {
    private val assetsDir: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))
    private val runDir: Path = assetsDir.resolve("reference/out/ram_trace_prep_main_menu")

    @VerifiesPort(
        "StartPrepAtMenu",
        "PrepAtMenu_OnInit",
        "AtMenu_Reinitialize",
        "AtMenu_CtrlLoop",
        "AtMenu_StartSubmenu",
        "AtMenu_OnSubmenuEnd",
        "AtMenuSetUnitStateAndEndFlag",
        "InitPrepScreenMainMenu",
    )
    @Test
    fun matchesAtMenuLifecycleAndSubmenuDispatchAgainstCapture() {
        val rom = ByteBuffer.wrap(Files.readAllBytes(assetsDir.resolve("baserom.gba")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val beforeRam = Files.readAllBytes(runDir.resolve("f01707.ewram.bin"))
        val afterRam = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("f01797.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        var startedUnitScreen = 0
        var startedSaveScreen = 0
        var bgmRestored = 0
        var lastLabel = -1
        var descEnded = 0
        val hooks = object : PrepAtMenuHooks {
            override fun getChapterAllyUnitCount(): Int = 10
            override fun addSupportMenuItem(menu: PrepMenuProc, state: PrepAtMenuState) {
                menu.setPrepScreenMenuItem(
                    PrepAtMenu.PREP_MAINMENU_SUPPORT,
                    { state.state = 4 },
                    PrepAtMenu.COLOR_GRAY,
                    PrepAtMenu.MSG_SUPPORT,
                    0,
                )
            }
            override fun startPrepUnitScreen() {
                startedUnitScreen++
            }
            override fun startPrepSaveScreen() {
                startedSaveScreen++
            }
            override fun startBgmVolumeChange(from: Int, to: Int, duration: Int) {
                bgmRestored++
            }
            override fun countSupportSubmenuItems(mask: Int): Int = 3
            override fun resolveSupportSubmenuItem(handPos: Int, mask: Int): Int = handPos
            override fun onGotoLabel(label: Int) {
                lastLabel = label
            }
            override fun onEndDescHandler() {
                descEnded++
            }
        }

        val roster = PrepRoster()
        val menu = PrepMenuProc()
        val atMenu = PrepAtMenu(roster, menu, hooks)

        // StartPrepAtMenu + PrepAtMenu_OnInit.
        atMenu.startPrepAtMenu()
        assertTrue(atMenu.state.active)
        atMenu.prepAtMenuOnInit()
        assertEquals(10, atMenu.state.maxCounter)
        assertEquals(0, roster.prepGetLatestCharId())
        assertFalse(atMenu.state.endPrep)

        // AtMenu_Reinitialize -> builds gPrepUnitList (13), auto-caps to 10, InitPrepScreenMainMenu (5 items at 1,6).
        val units = EwramUnitAccess(beforeRam, rom)
        atMenu.atMenuReinitialize(units)
        assertEquals(afterRam.getInt(0x0121CC + 0x100), roster.prepGetUnitAmount())
        assertEquals(13, atMenu.state.unitCount)
        assertEquals(10, atMenu.state.curCounter)
        assertEquals(10, atMenu.state.maxCounter)
        assertEquals(5, menu.maxIndex)
        assertEquals(1, menu.xPos)
        assertEquals(6, menu.yPos)

        // AtMenu_CtrlLoop: DOWN moves handPos 0 -> 1, A selects Support item & jumps to label 8.
        atMenu.atMenuCtrlLoop(PrepMenuProc.DPAD_DOWN, PrepMenuProc.DPAD_DOWN)
        assertEquals(1, atMenu.state.handPos)
        atMenu.atMenuCtrlLoop(PrepMenuProc.A_BUTTON, 0)
        assertEquals(4, atMenu.state.state)
        assertEquals(8, lastLabel)

        // AtMenu_StartSubmenu / AtMenu_OnSubmenuEnd for PrepUnitSelect (state=1) and Save (state=3).
        atMenu.state.state = 1
        atMenu.atMenuStartSubmenu()
        assertEquals(1, descEnded)
        assertEquals(1, startedUnitScreen)
        atMenu.atMenuOnSubmenuEnd()
        assertEquals(9, lastLabel)
        assertEquals(0, atMenu.state.state)

        atMenu.state.state = 3
        atMenu.atMenuStartSubmenu()
        assertEquals(1, startedSaveScreen)
        atMenu.atMenuOnSubmenuEnd()
        assertEquals(1, bgmRestored)
        assertEquals(7, lastLabel)

        // AtMenuSetUnitStateAndEndFlag clears US_BIT25 and sets endPrep = true.
        units.setState(1, units.state(1) or PrepAtMenu.US_BIT25)
        atMenu.atMenuSetUnitStateAndEndFlag(units)
        assertEquals(0, units.state(1) and PrepAtMenu.US_BIT25)
        assertTrue(atMenu.state.endPrep)
    }

    private class EwramUnitAccess(
        ewram: ByteArray,
        private val rom: ByteBuffer,
    ) : PrepUnitAccess {
        private val buf = ByteBuffer.wrap(ewram.copyOf()).order(ByteOrder.LITTLE_ENDIAN)

        private fun off(unitId: Int): Int = 0x02BE4C + (unitId - 1) * 0x48

        override fun isValid(unitId: Int): Boolean =
            unitId in 1..62 && buf.getInt(off(unitId)) != 0

        override fun state(unitId: Int): Int = buf.getInt(off(unitId) + 0x0C)

        override fun setState(unitId: Int, value: Int) {
            buf.putInt(off(unitId) + 0x0C, value)
        }

        override fun charId(unitId: Int): Int {
            val pChar = buf.getInt(off(unitId)) - 0x08000000
            return rom.get(pChar + 4).toInt() and 0xFF
        }

        override fun attributes(unitId: Int): Int {
            val pChar = buf.getInt(off(unitId)) - 0x08000000
            val pClass = buf.getInt(off(unitId) + 4) - 0x08000000
            return rom.getInt(pChar + 0x28) or rom.getInt(pClass + 0x28)
        }
    }
}
