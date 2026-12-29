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
import org.junit.jupiter.api.Assertions.assertNotNull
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
        val preStartRam = Files.readAllBytes(runDir.resolve("f02081.ewram.bin"))
        val postStartRam = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("f02173.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        var startedUnitScreen = 0
        var lastLabel = -1
        var descEnded = 0
        var clearedTilemaps = 0
        var blinkedStart = 0
        var blinkedB = 0
        var lastSfx = 0
        val hooks = object : PrepAtMenuHooks {
            override fun getChapterAllyUnitCount(): Int = 10
            override fun addSupportMenuItem(menu: PrepMenuProc, state: PrepAtMenuState) {
                menu.setPrepScreenMenuItem(
                    PrepAtMenu.PREP_MAINMENU_SUPPORT,
                    {
                        state.state = 4
                        lastLabel = 0xA
                    },
                    PrepAtMenu.COLOR_GRAY,
                    PrepAtMenu.MSG_SUPPORT,
                    0,
                )
            }
            override fun startPrepUnitScreen() {
                startedUnitScreen++
            }
            override fun clearPrepMenuTilemaps() {
                clearedTilemaps++
            }
            override fun blinkButtonStart() {
                blinkedStart++
            }
            override fun blinkButtonB() {
                blinkedB++
            }
            override fun playSoundEffect(songId: Int) {
                lastSfx = songId
            }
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
        assertEquals(1, clearedTilemaps)
        assertNotNull(menu.onPressB)
        assertNotNull(menu.onPressStart)

        // Verify InitPrepScreenMainMenu exact command callbacks against src/prepscreen.c:167-235.
        menu.cmds[0]!!.effect!!.invoke() // PREP_MAINMENU_UNIT -> state=1, gotoLabel(0xA)
        assertEquals(1, atMenu.state.state)
        assertEquals(0xA, lastLabel)

        menu.cmds[1]!!.effect!!.invoke() // Items -> state=2, gotoLabel(0xA)
        assertEquals(2, atMenu.state.state)
        assertEquals(0xA, lastLabel)

        atMenu.state.state = 0
        menu.cmds[3]!!.effect!!.invoke() // CheckMap -> gotoLabel(0x5), does NOT touch state
        assertEquals(0, atMenu.state.state)
        assertEquals(0x5, lastLabel)

        menu.cmds[4]!!.effect!!.invoke() // Save -> sfx, state=3, gotoLabel(0x8)
        assertEquals(PrepMenuProc.SONG_SELECT, lastSfx)
        assertEquals(3, atMenu.state.state)
        assertEquals(0x8, lastLabel)

        assertTrue(menu.onPressB!!.invoke())
        assertEquals(1, blinkedB)
        assertEquals(0x5, lastLabel)

        assertTrue(menu.onPressStart!!.invoke())
        assertEquals(1, blinkedStart)
        assertEquals(0xB, lastLabel)

        // AtMenu_StartSubmenu / AtMenu_OnSubmenuEnd for PrepUnitSelect (state=1, exercised in capture).
        atMenu.state.state = 1
        atMenu.atMenuStartSubmenu()
        assertEquals(1, descEnded)
        assertEquals(1, startedUnitScreen)
        atMenu.atMenuOnSubmenuEnd()
        assertEquals(9, lastLabel)
        assertEquals(0, atMenu.state.state)

        // Verify AtMenuSetUnitStateAndEndFlag against real pre-START (f02081) -> post-START (f02173) EWRAM.
        val startUnits = EwramUnitAccess(preStartRam, rom)
        atMenu.atMenuSetUnitStateAndEndFlag(startUnits)
        assertTrue(atMenu.state.endPrep)
        for (i in 1..17) {
            val expectedBit25 = postStartRam.getInt(0x02BE4C + (i - 1) * 0x48 + 0x0C) and PrepAtMenu.US_BIT25
            assertEquals(expectedBit25, startUnits.state(i) and PrepAtMenu.US_BIT25, "Unit $i US_BIT25 mismatch")
            assertEquals(0, startUnits.state(i) and PrepAtMenu.US_BIT25)
        }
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
