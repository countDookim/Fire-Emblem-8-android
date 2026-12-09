package fe8.testing

import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gba.testkit.WatchTrace
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Inventory (not a port claim, IS-help-inv) of the item-list and battle-forecast help contexts in
 * `ram_trace_prologue_help_contexts` (`IS-help-cap`):
 * - Context A1 (`f1405..1600`, `gWeaponSelectMenuDef`): `R` (`f1410`, `MenuAutoHelpBoxSelect` ->
 *   `Menu_AutoHelpBox_OnInit` -> `ConvoyMenu_HelpBox` -> `StartItemHelpBox` on `ITEM_SWORD_STEEL`),
 *   `DOWN` (`f1455`, `Menu_AutoHelpBox_OnLoop` -> `HasMenuChangedItem` -> `ConvoyMenu_HelpBox`
 *   retarget to `ITEM_LANCE_SILVER`), `B` close (`f1505`, preserving slot 1, `gProcCmd_MenuItemPanel`,
 *   and `gProcScr_E_FACE`), `R` reopen (`f1530` on `ITEM_LANCE_SILVER`), and `B` close (`f1575`)
 *   before returning to `gUnitActionMenuDef` at `f1600`.
 * - Context A2 (`f1655..1850`, `gItemSelectMenuDef`): `R` (`f1660`, `ITEM_SWORD_STEEL`), `DOWN`
 *   (`f1705`, `ITEM_LANCE_SILVER`), `DOWN` (`f1745`, `ITEM_VULNERARY` with `HB_EXTINFO_NONE` /
 *   `pretextLines = 0`), and `B` close (`f1825`, preserving slot 2) before `f1850`.
 * - Context B1 (`f1920..2650`, `gProcScr_TargetSelection` + `gProcScr_BKSEL` Turn 1 left side,
 *   `sHbOrigin = (0, 0)`): `R` (`f1925`, `StartBattleForecastHelpBox` -> `StartMovingHelpBoxExt`),
 *   D-pad traversal across all 6 `gHelpInfo_Mbp*` nodes (`MbpHp` -> `WTriEffA` -> `MbpHp` ->
 *   `MbpMt` -> `MbpHit` -> `MbpCrt` -> `WTriEffB`), `B` close (`f2515`/`f2516`), `R` reopen (`f2540`),
 *   and `B` close (`f2627`/`f2628`).
 * - Context B2 (`f3395..3710`, `gProcScr_TargetSelection` + `gProcScr_BKSEL` Turn 2 right side,
 *   `sHbOrigin = (20, 0)`): `R` (`f3400`, `StartBattleForecastHelpBox` -> `StartMovingHelpBoxExt`
 *   with `x = 20` right-clamping `xBoxFinal = 72` and shifting `UiHand` +160 px), `UP` to
 *   `WTriEffA` (`f3487`/`f3488`), `B` close (`f3570`/`f3571`), `R` reopen (`f3595`), and `B` close
 *   (`f3682`/`f3683`).
 */
class HelpContextInventoryTest {
    private val inventory = EnemyPhaseInventoryTest()
    private val ref = ReferenceData.fromEnvironment()

    private fun helpContextsRun(): ReferenceData.Run {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val run = ref.run(RUN)
        assumeTrue(run.hasWatch("procs"), "$RUN has no procs watch")
        assumeTrue(run.hasWatch("helpbox"), "$RUN has no helpbox watch")
        assumeTrue(run.hasWatch("hborigin"), "$RUN has no hborigin watch")
        assumeTrue(run.hasWatch("keys"), "$RUN has no keys watch")
        return run
    }

    private fun symbolNames(): Map<Int, String> =
        ProcArrayDump.romNames().also { assumeTrue(it.isNotEmpty(), "decomp nm file not present") }

    private fun readCalls(): List<List<String>> {
        val callsFile = File(ref.root, "$RUN/calls.txt")
        assumeTrue(callsFile.isFile, "$RUN has no calls.txt")
        return callsFile.readLines().filter { it.isNotBlank() }.map { it.trim().split(Regex("\\s+")) }
    }

    @Test
    fun `context A1 weapon select menu auto help, retarget, close, reopen, and preservation match`() {
        val run = helpContextsRun()
        val names = symbolNames()
        val calls = readCalls()

        assertEquals(
            WINDOW_A1_ROWS.sorted(),
            inventory.rows(RUN, 1405, 1600).sorted(),
            "$RUN f1405..f1600",
        )

        val autoSel1 = calls.first { it[0] == "call_MenuAutoHelpBoxSelect_1_entry" }
        val convoy1 = calls.first { it[0] == "call_ConvoyMenu_HelpBox_1_entry" }
        val startItem1 = calls.first { it[0] == "call_StartItemHelpBox_1_entry" }
        val convoy2 = calls.first { it[0] == "call_ConvoyMenu_HelpBox_2_entry" }
        val startItem2 = calls.first { it[0] == "call_StartItemHelpBox_2_entry" }
        val close1 = calls.first { it[0] == "call_CloseHelpBox_1_entry" }
        val autoSel2 = calls.first { it[0] == "call_MenuAutoHelpBoxSelect_2_entry" }
        val convoy3 = calls.first { it[0] == "call_ConvoyMenu_HelpBox_3_entry" }
        val startItem3 = calls.first { it[0] == "call_StartItemHelpBox_3_entry" }
        val close2 = calls.first { it[0] == "call_CloseHelpBox_2_entry" }

        assertEquals(1410, autoSel1[1].toInt())
        assertEquals(1411, convoy1[1].toInt())
        assertEquals(1411, startItem1[1].toInt())
        assertEquals(16 to 16, startItem1[3].toInt(16) to startItem1[4].toInt(16))
        assertEquals(1455, convoy2[1].toInt())
        assertEquals(1455, startItem2[1].toInt())
        assertEquals(16 to 32, startItem2[3].toInt(16) to startItem2[4].toInt(16))
        assertEquals(1505, close1[1].toInt())
        assertEquals(1530, autoSel2[1].toInt())
        assertEquals(1531, convoy3[1].toInt())
        assertEquals(1531, startItem3[1].toInt())
        assertEquals(16 to 32, startItem3[3].toInt(16) to startItem3[4].toInt(16))
        assertEquals(1575, close2[1].toInt())

        val procs = run.watch("procs")
        val helpbox = run.watch("helpbox")
        val hborigin = run.watch("hborigin")
        val keys = run.watch("keys")
        val oam = run.watch("oam")
        val pal = run.watch("pal")

        checkMenuContext(
            run = run,
            procs = procs,
            helpbox = helpbox,
            hborigin = hborigin,
            keys = keys,
            names = names,
            firstStep = 1405,
            lastActiveStep = 1599,
            expectedDefAddr = ADDR_WEAPON_SELECT_MENU_DEF,
            expectedCount = 2,
            expectedInputs = mapOf(
                1410 to KEY_R,
                1455 to KEY_DOWN,
                1505 to KEY_B,
                1530 to KEY_R,
                1575 to KEY_B,
                1600 to KEY_B,
            ),
            nodes = listOf(
                MenuHelpNode(1411, 1454, 1422, 16, 16, 8, 40, 144, 32, ITEM_SWORD_STEEL, 0x0406, 2, 0),
                MenuHelpNode(1455, 1504, 1466, 16, 32, 8, 56, 144, 32, ITEM_LANCE_SILVER, 0x041C, 2, 1),
                MenuHelpNode(1531, 1574, 1542, 16, 32, 8, 56, 144, 32, ITEM_LANCE_SILVER, 0x041C, 2, 1),
            ),
            closeSteps = listOf(1505 to 1509, 1575 to 1579),
        )

        // Slot 1 preserved across B close at f1505..1529, R reopen at f1530..1574, and B close at
        // f1575..1599; menu exits back to gUnitActionMenuDef at f1600.
        for (step in listOf(1505, 1510, 1529, 1530, 1575, 1599)) {
            val menu = ProcArrayDump.ofWatch(procs, step, names).find("sProc_Menu")!!
            assertEquals(1, menu.u8(MENU_ITEM_CUR), "preserved cur slot 1 f$step")
            assertEquals(0, menu.u8(PROC_LOCK_CNT), "menu never locks f$step")
        }
        val um1600 = ProcArrayDump.ofWatch(procs, 1600, names).find("sProc_Menu")!!
        assertEquals(ADDR_UNIT_ACTION_MENU_DEF, um1600.u32(MENU_DEF))

        // Pal_HelpBox loaded into bank 0x15 on first R (f1411); OAM box/hand + VRAM tiles active.
        assertTrue(pal.step(1405).copyOfRange(0x15 * 32, 0x16 * 32).all { it.toInt() == 0 })
        assertFalse(pal.step(1445).copyOfRange(0x15 * 32, 0x16 * 32).all { it.toInt() == 0 })
        for (fnum in listOf(1445, 1495, 1565)) {
            assertTrue(countOamBoxObjs(oam.step(fnum)) > 0, "OAM box objs f$fnum")
            assertTrue(hasOamUiHand(oam.step(fnum)), "OAM UiHand f$fnum")
            val vram = run.region("f%05d".format(fnum), "vram")
            assertTrue(hasNonZeroRange(vram, 0x13360, 0xA0), "frame tiles f$fnum")
            assertTrue(hasNonZeroRange(vram, 0x13000, 0x360), "strip0 tiles f$fnum")
        }
        for (fnum in listOf(1405, 1525, 1595)) {
            assertEquals(0, countOamBoxObjs(oam.step(fnum)), "no OAM box objs when closed f$fnum")
            assertTrue(hasOamUiHand(oam.step(fnum)), "menu OAM UiHand kept f$fnum")
        }
    }

    @Test
    fun `context A2 item select menu auto help, vulnerary HB_EXTINFO_NONE, and preservation match`() {
        val run = helpContextsRun()
        val names = symbolNames()
        val calls = readCalls()

        assertEquals(
            WINDOW_A2_ROWS.sorted(),
            inventory.rows(RUN, 1655, 1850).sorted(),
            "$RUN f1655..f1850",
        )

        val autoSel3 = calls.first { it[0] == "call_MenuAutoHelpBoxSelect_3_entry" }
        val convoy4 = calls.first { it[0] == "call_ConvoyMenu_HelpBox_4_entry" }
        val startItem4 = calls.first { it[0] == "call_StartItemHelpBox_4_entry" }
        val convoy5 = calls.first { it[0] == "call_ConvoyMenu_HelpBox_5_entry" }
        val startItem5 = calls.first { it[0] == "call_StartItemHelpBox_5_entry" }
        val convoy6 = calls.first { it[0] == "call_ConvoyMenu_HelpBox_6_entry" }
        val startItem6 = calls.first { it[0] == "call_StartItemHelpBox_6_entry" }
        val close3 = calls.first { it[0] == "call_CloseHelpBox_3_entry" }

        assertEquals(1660, autoSel3[1].toInt())
        assertEquals(1661, convoy4[1].toInt())
        assertEquals(1661, startItem4[1].toInt())
        assertEquals(16 to 16, startItem4[3].toInt(16) to startItem4[4].toInt(16))
        assertEquals(1705, convoy5[1].toInt())
        assertEquals(1705, startItem5[1].toInt())
        assertEquals(16 to 32, startItem5[3].toInt(16) to startItem5[4].toInt(16))
        assertEquals(1745, convoy6[1].toInt())
        assertEquals(1745, startItem6[1].toInt())
        assertEquals(16 to 48, startItem6[3].toInt(16) to startItem6[4].toInt(16))
        assertEquals(1825, close3[1].toInt())

        val procs = run.watch("procs")
        val helpbox = run.watch("helpbox")
        val hborigin = run.watch("hborigin")
        val keys = run.watch("keys")
        val oam = run.watch("oam")

        checkMenuContext(
            run = run,
            procs = procs,
            helpbox = helpbox,
            hborigin = hborigin,
            keys = keys,
            names = names,
            firstStep = 1655,
            lastActiveStep = 1849,
            expectedDefAddr = ADDR_ITEM_SELECT_MENU_DEF,
            expectedCount = 3,
            expectedInputs = mapOf(
                1660 to KEY_R,
                1705 to KEY_DOWN,
                1745 to KEY_DOWN,
                1825 to KEY_B,
                1850 to KEY_B,
            ),
            nodes = listOf(
                MenuHelpNode(1661, 1704, 1672, 16, 16, 8, 40, 144, 32, ITEM_SWORD_STEEL, 0x0406, 2, 0),
                MenuHelpNode(1705, 1744, 1716, 16, 32, 8, 56, 144, 32, ITEM_LANCE_SILVER, 0x041C, 2, 1),
                MenuHelpNode(1745, 1824, 1807, 16, 48, 8, 72, 128, 32, ITEM_VULNERARY, 0x0494, 0, 2),
            ),
            closeSteps = listOf(1825 to 1829),
        )

        // Slot 2 (ITEM_VULNERARY) preserved after B close at f1825..1849 before exit to UM at f1850.
        for (step in listOf(1825, 1830, 1849)) {
            val menu = ProcArrayDump.ofWatch(procs, step, names).find("sProc_Menu")!!
            assertEquals(2, menu.u8(MENU_ITEM_CUR), "preserved cur slot 2 f$step")
        }
        val um1850 = ProcArrayDump.ofWatch(procs, 1850, names).find("sProc_Menu")!!
        assertEquals(ADDR_UNIT_ACTION_MENU_DEF, um1850.u32(MENU_DEF))

        for (fnum in listOf(1695, 1735, 1815)) {
            assertTrue(countOamBoxObjs(oam.step(fnum)) > 0, "OAM box objs f$fnum")
            assertTrue(hasOamUiHand(oam.step(fnum)), "OAM UiHand f$fnum")
        }
        assertEquals(0, countOamBoxObjs(oam.step(1845)), "no OAM box objs when closed f1845")
    }

    @Test
    fun `context B1 Turn 1 forecast help left side origin (0,0) traverses all 6 Mbp nodes`() {
        val run = helpContextsRun()
        val names = symbolNames()
        val calls = readCalls()

        assertEquals(
            WINDOW_B1_ROWS.sorted(),
            inventory.rows(RUN, 1920, 2650).sorted(),
            "$RUN f1920..f2650",
        )

        val startBf1 = calls.first { it[0] == "call_StartBattleForecastHelpBox_1_entry" }
        val startMv1 = calls.first { it[0] == "call_StartMovingHelpBoxExt_1_entry" }
        val popA1 = calls.first { it[0] == "call_HbPopulate_BkselWTriEffA_1_entry" }
        val popB1 = calls.first { it[0] == "call_HbPopulate_BkselWTriEffB_1_entry" }
        val close4 = calls.first { it[0] == "call_CloseHelpBox_4_entry" }
        val startBf2 = calls.first { it[0] == "call_StartBattleForecastHelpBox_2_entry" }
        val startMv2 = calls.first { it[0] == "call_StartMovingHelpBoxExt_2_entry" }
        val close5 = calls.first { it[0] == "call_CloseHelpBox_5_entry" }

        assertEquals(1925, startBf1[1].toInt())
        assertEquals(1925, startMv1[1].toInt())
        assertEquals(ADDR_HELP_MBP_HP, startMv1[3].toLong(16).toInt())
        assertEquals(startBf1[3], startMv1[4]) // parent gProcScr_TargetSelection
        assertEquals(2011, popA1[1].toInt())
        assertEquals(2431, popB1[1].toInt())
        assertEquals(2516, close4[1].toInt())
        assertEquals(2540, startBf2[1].toInt())
        assertEquals(2540, startMv2[1].toInt())
        assertEquals(ADDR_HELP_MBP_HP, startMv2[3].toLong(16).toInt())
        assertEquals(2628, close5[1].toInt())

        val procs = run.watch("procs")
        val helpbox = run.watch("helpbox")
        val hborigin = run.watch("hborigin")
        val keys = run.watch("keys")
        val bactor = run.watch("bactor")
        val btarget = run.watch("btarget")
        val oam = run.watch("oam")

        val expectedInputs = mapOf(
            1925 to KEY_R,
            2010 to KEY_UP,
            2095 to KEY_DOWN,
            2180 to KEY_DOWN,
            2260 to KEY_DOWN,
            2345 to KEY_DOWN,
            2430 to KEY_DOWN,
            2515 to KEY_B,
            2540 to KEY_R,
            2627 to KEY_B,
        )
        for (step in 1920..2650) {
            val expectedKey = expectedInputs[step] ?: 0
            assertEquals(expectedKey, run.inputs[step - 1], "input f$step")
            if (expectedKey != 0) {
                assertEquals(expectedKey, keys.u16(step, KEYS_NEW), "newKeys f$step")
            }
            assertEquals(0, hborigin.s16(step, 0), "sHbOrigin.x f$step")
            assertEquals(0, hborigin.s16(step, 2), "sHbOrigin.y f$step")
            val dump = ProcArrayDump.ofWatch(procs, step, names)
            assertNull(dump.find("gProcScr_HelpPromptSpr"), "no HelpPromptSpr at f$step")
            val ts = dump.find("gProcScr_TargetSelection")!!
            assertEquals(ADDR_SELECT_TARGET_LIST, ts.u32(TS_CURRENT_TARGET), "ts target f$step")
            assertEquals(TS_FLAGS_EXPECTED, ts.u32(TS_FLAGS), "ts flags f$step")
            val expectedLock = if (step in 1925..2515 || step in 2540..2627) 1 else 0
            assertEquals(expectedLock, ts.u8(PROC_LOCK_CNT), "ts lockCnt f$step")

            val bk = dump.find("gProcScr_BKSEL")!!
            assertEquals(0, bk.s8(BK_X), "BKSEL x f$step")
            assertEquals(0, bk.s8(BK_Y), "BKSEL y f$step")
            assertEquals(1, bk.s8(BK_FRAME_KIND), "BKSEL frameKind f$step")
            assertEquals(1, bk.s8(BK_READY), "BKSEL ready f$step")
            assertEquals(0, bk.s8(BK_NEED_UPDATE), "BKSEL needContentUpdate f$step")
            assertEquals(-1, bk.s8(BK_SIDE), "BKSEL side f$step")
            assertEquals(0, bk.s8(BK_SLIDE_OFFSET), "BKSEL slideOffset f$step")
            assertEquals(2, bk.s8(BK_HIT_COUNT_A), "BKSEL hitCountA f$step")
            assertEquals(1, bk.s8(BK_HIT_COUNT_B), "BKSEL hitCountB f$step")
            assertEquals(0, bk.s8(BK_EFF_A), "BKSEL effA f$step")
            assertEquals(0, bk.s8(BK_EFF_B), "BKSEL effB f$step")
        }

        // gBattleActor (uid 0x01, ITEM_SWORD_STEEL, wtHit=+15) and gBattleTarget (uid 0x82, ITEM_AXE_IRON, wtHit=-15)
        // drive HbPopulate_BkselWTriEffA (0x056D) and HbPopulate_BkselWTriEffB (0x056F).
        for (step in listOf(1925, 2011, 2431, 2540)) {
            assertEquals(0x01, bactor.u8(step, 0x0B), "actor uid f$step")
            assertEquals(ITEM_SWORD_STEEL, bactor.u16(step, 0x4A), "actor weapon f$step")
            assertEquals(15, bactor.s8(step, 0x53), "actor wtHit f$step")
            assertEquals(0x82, btarget.u8(step, 0x0B), "target uid f$step")
            assertEquals(ITEM_AXE_IRON, btarget.u16(step, 0x4A), "target weapon f$step")
            assertEquals(-15, btarget.s8(step, 0x53), "target wtHit f$step")
        }

        val b1Nodes = listOf(
            ForecastHelpNode(1926, 2010, 2001, ADDR_HELP_MBP_HP, 28, 24, 8, 48, 160, 32, 0x0544),
            ForecastHelpNode(2011, 2095, 2083, ADDR_HELP_MBP_WTRI_EFF_A, 8, 8, 8, 32, 160, 32, 0x056D),
            ForecastHelpNode(2096, 2180, 2171, ADDR_HELP_MBP_HP, 28, 24, 8, 48, 160, 32, 0x0544),
            ForecastHelpNode(2181, 2260, 2248, ADDR_HELP_MBP_MT, 28, 40, 8, 64, 144, 32, 0x0571),
            ForecastHelpNode(2261, 2345, 2336, ADDR_HELP_MBP_HIT, 28, 56, 8, 80, 160, 32, 0x055D),
            ForecastHelpNode(2346, 2430, 2424, ADDR_HELP_MBP_CRT, 28, 72, 8, 96, 160, 32, 0x055F),
            ForecastHelpNode(2431, 2515, 2501, ADDR_HELP_MBP_WTRI_EFF_B, 56, 88, 19, 112, 160, 32, 0x056F),
            ForecastHelpNode(2541, 2627, 2616, ADDR_HELP_MBP_HP, 28, 24, 8, 48, 160, 32, 0x0544),
        )
        checkForecastNodes(procs, helpbox, names, b1Nodes)

        // Close shrink starts at f2516 (WTriEffB) and f2628 (MbpHp); settled OAM/UiHand at left.
        assertEquals(listOf(56, 88, 32, 16), hbInitRect(procs, names, 2516))
        assertEquals(listOf(28, 24, 32, 16), hbInitRect(procs, names, 2628))
        for (fnum in listOf(2005, 2090, 2175, 2255, 2340, 2427, 2508, 2622)) {
            assertTrue(countOamBoxObjs(oam.step(fnum)) > 0, "OAM box objs f$fnum")
            assertTrue(hasOamUiHand(oam.step(fnum)), "OAM UiHand f$fnum")
        }
        assertEquals(-3, uiHandX(oam.step(2090)), "B1 WTriEffA UiHand x near 0")
        assertEquals(45, uiHandX(oam.step(2508)), "B1 WTriEffB UiHand x")
    }

    @Test
    fun `context B2 Turn 2 forecast help right side origin (20,0) shifts init, clamp, and UiHand`() {
        val run = helpContextsRun()
        val names = symbolNames()
        val calls = readCalls()

        assertEquals(
            WINDOW_B2_ROWS.sorted(),
            inventory.rows(RUN, 3395, 3710).sorted(),
            "$RUN f3395..f3710",
        )

        val startBf3 = calls.first { it[0] == "call_StartBattleForecastHelpBox_3_entry" }
        val startMv3 = calls.first { it[0] == "call_StartMovingHelpBoxExt_3_entry" }
        val popA2 = calls.first { it[0] == "call_HbPopulate_BkselWTriEffA_2_entry" }
        val close6 = calls.first { it[0] == "call_CloseHelpBox_6_entry" }
        val startBf4 = calls.first { it[0] == "call_StartBattleForecastHelpBox_4_entry" }
        val startMv4 = calls.first { it[0] == "call_StartMovingHelpBoxExt_4_entry" }
        val close7 = calls.first { it[0] == "call_CloseHelpBox_7_entry" }

        assertEquals(3400, startBf3[1].toInt())
        assertEquals(3400, startMv3[1].toInt())
        assertEquals(ADDR_HELP_MBP_HP, startMv3[3].toLong(16).toInt())
        assertEquals(3488, popA2[1].toInt())
        assertEquals(3571, close6[1].toInt())
        assertEquals(3595, startBf4[1].toInt())
        assertEquals(3595, startMv4[1].toInt())
        assertEquals(ADDR_HELP_MBP_HP, startMv4[3].toLong(16).toInt())
        assertEquals(3683, close7[1].toInt())

        // StartMovingHelpBoxExt sets sHbOrigin = (20, 0) on entry -> exit.
        val mv3EntryEw = run.region("call_StartMovingHelpBoxExt_3_entry", "ewram")
        val mv3ExitEw = run.region("call_StartMovingHelpBoxExt_3_exit", "ewram")
        assertEquals(0, s16(mv3EntryEw, ADDR_S_HB_ORIGIN - EWRAM))
        assertEquals(0, s16(mv3EntryEw, ADDR_S_HB_ORIGIN + 2 - EWRAM))
        assertEquals(20, s16(mv3ExitEw, ADDR_S_HB_ORIGIN - EWRAM))
        assertEquals(0, s16(mv3ExitEw, ADDR_S_HB_ORIGIN + 2 - EWRAM))

        val procs = run.watch("procs")
        val helpbox = run.watch("helpbox")
        val hborigin = run.watch("hborigin")
        val keys = run.watch("keys")
        val oam = run.watch("oam")

        val expectedInputs = mapOf(
            3400 to KEY_R,
            3487 to KEY_UP,
            3570 to KEY_B,
            3595 to KEY_R,
            3682 to KEY_B,
        )
        for (step in 3395..3710) {
            val expectedKey = expectedInputs[step] ?: 0
            assertEquals(expectedKey, run.inputs[step - 1], "input f$step")
            if (expectedKey != 0) {
                assertEquals(expectedKey, keys.u16(step, KEYS_NEW), "newKeys f$step")
            }
            val expectedOriginX = if (step >= 3400) 20 else 0
            assertEquals(expectedOriginX, hborigin.s16(step, 0), "sHbOrigin.x f$step")
            assertEquals(0, hborigin.s16(step, 2), "sHbOrigin.y f$step")

            val dump = ProcArrayDump.ofWatch(procs, step, names)
            assertNull(dump.find("gProcScr_HelpPromptSpr"), "no HelpPromptSpr at f$step")
            val ts = dump.find("gProcScr_TargetSelection")!!
            assertEquals(ADDR_SELECT_TARGET_LIST, ts.u32(TS_CURRENT_TARGET), "ts target f$step")
            assertEquals(TS_FLAGS_EXPECTED, ts.u32(TS_FLAGS), "ts flags f$step")
            val expectedLock = if (step in 3400..3570 || step in 3595..3682) 1 else 0
            assertEquals(expectedLock, ts.u8(PROC_LOCK_CNT), "ts lockCnt f$step")

            val bk = dump.find("gProcScr_BKSEL")!!
            assertEquals(20, bk.s8(BK_X), "BKSEL x f$step")
            assertEquals(0, bk.s8(BK_Y), "BKSEL y f$step")
            assertEquals(1, bk.s8(BK_FRAME_KIND), "BKSEL frameKind f$step")
            assertEquals(1, bk.s8(BK_READY), "BKSEL ready f$step")
            assertEquals(0, bk.s8(BK_NEED_UPDATE), "BKSEL needContentUpdate f$step")
            assertEquals(1, bk.s8(BK_SIDE), "BKSEL side f$step")
            assertEquals(0, bk.s8(BK_SLIDE_OFFSET), "BKSEL slideOffset f$step")
            assertEquals(2, bk.s8(BK_HIT_COUNT_A), "BKSEL hitCountA f$step")
            assertEquals(1, bk.s8(BK_HIT_COUNT_B), "BKSEL hitCountB f$step")
            assertEquals(0, bk.s8(BK_EFF_A), "BKSEL effA f$step")
            assertEquals(0, bk.s8(BK_EFF_B), "BKSEL effB f$step")
        }

        // With sHbOrigin = (20, 0) (+160 px): MbpHp xInit = 28 + 160 = 188, right-clamped xFinal
        // = 72; WTriEffA right-clamped xFinal = 72, yFinal = 32; close shrinks toward (168, 8).
        val b2Nodes = listOf(
            ForecastHelpNode(3401, 3487, 3476, ADDR_HELP_MBP_HP, 188, 24, 72, 48, 160, 32, 0x0544),
            ForecastHelpNode(3488, 3570, 3560, ADDR_HELP_MBP_WTRI_EFF_A, 8, 8, 72, 32, 160, 32, 0x056D),
            ForecastHelpNode(3596, 3682, 3671, ADDR_HELP_MBP_HP, 188, 24, 72, 48, 160, 32, 0x0544),
        )
        checkForecastNodes(procs, helpbox, names, b2Nodes)

        assertEquals(listOf(168, 8, 32, 16), hbInitRect(procs, names, 3571))
        assertEquals(listOf(188, 24, 32, 16), hbInitRect(procs, names, 3683))
        for (fnum in listOf(3482, 3565, 3677)) {
            assertTrue(countOamBoxObjs(oam.step(fnum)) > 0, "OAM box objs f$fnum")
            assertTrue(hasOamUiHand(oam.step(fnum)), "OAM UiHand f$fnum")
        }
        assertEquals(175, uiHandX(oam.step(3482)), "B2 MbpHp UiHand x shifted +160 px")
        assertEquals(158, uiHandX(oam.step(3565)), "B2 WTriEffA UiHand x shifted +160 px")
        assertEquals(174, uiHandX(oam.step(3677)), "B2 reopen MbpHp UiHand x shifted +160 px")
    }

    @Test
    fun `calls inventory, sMutableHbi, sLastHbi, and unexercised IS-help-cap branches are documented`() {
        val run = helpContextsRun()
        val calls = readCalls()

        val entryCounts = calls
            .filter { it[0].endsWith("_entry") }
            .groupingBy { it[0].removePrefix("call_").substringBeforeLast('_').substringBeforeLast('_') }
            .eachCount()
        assertEquals(
            mapOf(
                "MenuAutoHelpBoxSelect" to 3,
                "ConvoyMenu_HelpBox" to 6,
                "StartItemHelpBox" to 6,
                "CloseHelpBox" to 7,
                "StartBattleForecastHelpBox" to 4,
                "StartMovingHelpBoxExt" to 4,
                "HbPopulate_BkselWTriEffA" to 2,
                "HbPopulate_BkselWTriEffB" to 1,
            ),
            entryCounts,
        )
        assertEquals(33, calls.count { it[0].endsWith("_entry") })
        assertEquals(33, calls.count { it[0].endsWith("_exit") })

        // sLastHbi and sMutableHbi progression across A1 -> A2 -> B1 -> B2.
        val ew1410 = run.region("r01410", "ewram")
        assertEquals(0, u32(ew1410, ADDR_S_LAST_HBI - EWRAM))
        for ((snap, expectedXY, expectedItem) in listOf(
            Triple("r01411", 16 to 16, ITEM_SWORD_STEEL),
            Triple("r01455", 16 to 32, ITEM_LANCE_SILVER),
            Triple("r01531", 16 to 32, ITEM_LANCE_SILVER),
            Triple("r01661", 16 to 16, ITEM_SWORD_STEEL),
            Triple("r01705", 16 to 32, ITEM_LANCE_SILVER),
            Triple("r01745", 16 to 48, ITEM_VULNERARY),
        )) {
            val ew = run.region(snap, "ewram")
            assertEquals(ADDR_S_MUTABLE_HBI, u32(ew, ADDR_S_LAST_HBI - EWRAM), "$snap sLastHbi")
            assertEquals(expectedXY.first, u8(ew, ADDR_S_MUTABLE_HBI + 0x10 - EWRAM), "$snap x")
            assertEquals(expectedXY.second, u8(ew, ADDR_S_MUTABLE_HBI + 0x11 - EWRAM), "$snap y")
            assertEquals(expectedItem, u16(ew, ADDR_S_MUTABLE_HBI + 0x12 - EWRAM), "$snap msg")
            assertEquals(ADDR_HB_POPULATE_AUTO_ITEM, u32(ew, ADDR_S_MUTABLE_HBI + 0x18 - EWRAM), "$snap pop")
        }
        assertEquals(ADDR_HELP_MBP_WTRI_EFF_A, u32(run.region("r02011", "ewram"), ADDR_S_LAST_HBI - EWRAM))
        assertEquals(ADDR_HELP_MBP_WTRI_EFF_B, u32(run.region("r02431", "ewram"), ADDR_S_LAST_HBI - EWRAM))
        assertEquals(ADDR_HELP_MBP_HP, u32(run.region("r02628", "ewram"), ADDR_S_LAST_HBI - EWRAM))
        assertEquals(ADDR_HELP_MBP_WTRI_EFF_A, u32(run.region("r03488", "ewram"), ADDR_S_LAST_HBI - EWRAM))
        assertEquals(ADDR_HELP_MBP_HP, u32(run.region("r03683", "ewram"), ADDR_S_LAST_HBI - EWRAM))

        // Unexercised in IS-help-cap:
        // - ItemMenu_HelpBox, ItemMenuHelpBox, BallistaRangeMenuHelpBox, MenuStdHelpBox,
        //   MenuFrozenHelpBox, Menu_FrozenHelpBox_OnLoop, EndAllMenus
        // - ConvoyMenu_HelpBox itemNumber >= 5 (gBmSt.um_tmp_item)
        // - ApplyMenuCursorVScroll itemCount > 9 and GetMenuCursorPosition style != 0
        // - StartBattleForecastHelpBox proc == NULL, needContentUpdate != 0, and frameKind == 2
        //   (gHelpInfo_CbpHp)
        // - GetBkselHelpBoxMsg wt == 0 and isEffective != 0 arms
        // - Menu_AutoHelpBox_OnLoop and HbMoveCtrl_OnIdle R_BUTTON close (all 7 closes use B)
        // - sHbOrigin.y != 0, StartHelpBoxExt noHelpSprite = true, StartHelpBox, EndHelpBox
        assertTrue(true)
    }

    private fun checkMenuContext(
        run: ReferenceData.Run,
        procs: WatchTrace,
        helpbox: WatchTrace,
        hborigin: WatchTrace,
        keys: WatchTrace,
        names: Map<Int, String>,
        firstStep: Int,
        lastActiveStep: Int,
        expectedDefAddr: Int,
        expectedCount: Int,
        expectedInputs: Map<Int, Int>,
        nodes: List<MenuHelpNode>,
        closeSteps: List<Pair<Int, Int>>,
    ) {
        for (step in firstStep..lastActiveStep + 1) {
            val expectedKey = expectedInputs[step] ?: 0
            assertEquals(expectedKey, run.inputs[step - 1], "input f$step")
            if (expectedKey != 0) {
                assertEquals(expectedKey, keys.u16(step, KEYS_NEW), "newKeys f$step")
            }
            assertEquals(0, hborigin.s16(step, 0), "sHbOrigin.x f$step")
            assertEquals(0, hborigin.s16(step, 2), "sHbOrigin.y f$step")
            val dump = ProcArrayDump.ofWatch(procs, step, names)
            assertNull(dump.find("gProcScr_HelpPromptSpr"), "no HelpPromptSpr at f$step")
            assertNull(dump.find("gProcScr_HelpBoxMoveCtrl"), "menu auto help uses sProc_MenuAutoHelpBox f$step")
            if (step <= lastActiveStep) {
                val menu = dump.find("sProc_Menu")!!
                assertEquals(expectedDefAddr, menu.u32(MENU_DEF), "menu def f$step")
                assertEquals(expectedCount, menu.u8(MENU_ITEM_COUNT), "menu itemCount f$step")
                assertNotNull(dump.find("gProcCmd_MenuItemPanel"), "MenuItemPanel preserved f$step")
                assertNotNull(dump.find("gProcScr_E_FACE"), "E_FACE preserved f$step")
            }
        }

        // R opens sProc_MenuAutoHelpBox (scrCur 9 -> 11); B returns to sProc_MenuMain (scrCur -3 -> -2).
        for (node in nodes) {
            val openDump = ProcArrayDump.ofWatch(procs, node.openStep, names)
            val menu = openDump.find("sProc_Menu")!!
            assertEquals(11, menu.scrCur, "sProc_MenuAutoHelpBox OnLoop scrCur f${node.openStep}")
            assertEquals(node.menuCur, menu.u8(MENU_ITEM_CUR), "menu itemCurrent f${node.openStep}")

            val hb = openDump.find("gProcScr_HelpBox")!!
            val intro = openDump.find("ProcScr_HelpBoxIntro")!!
            assertEquals(ADDR_S_MUTABLE_HBI, hb.u32(HB_INFO), "hb info f${node.openStep}")
            assertEquals(node.itemWord, hb.u16(HB_ITEM), "hb item f${node.openStep}")
            assertEquals(node.msgId, hb.u16(HB_MSG_ID), "hb msg f${node.openStep}")
            assertEquals(
                listOf(node.xFinal, node.yFinal, node.wFinal, node.hFinal),
                listOf(0x3C, 0x3E, 0x44, 0x46).map { hb.s16(it) },
                "hb final rect f${node.openStep}",
            )
            assertEquals(node.itemWord, intro.u32(0x58), "intro item f${node.openStep}")
            assertEquals(node.msgId, intro.u32(0x5C), "intro msg f${node.openStep}")

            // HelpBoxSetupstringLines runs at openStep + 7, HelpBoxDrawstring at openStep + 8, and
            // gProcScr_HelpBoxTextScroll starts at openStep + 9.
            val setupActual = node.openStep + 7
            val drawActual = node.openStep + 8
            val scrollActual = node.openStep + 9
            val introSetup = ProcArrayDump.ofWatch(procs, setupActual, names).find("ProcScr_HelpBoxIntro")!!
            assertEquals(node.pretextLines, introSetup.u16(0x64), "pretextLines f$setupActual")
            if (node.pretextLines == 2) {
                assertEquals(8, helpbox.u8(setupActual, HBST_TEXT0 + TEXT_COLOR), "label color0 f$setupActual")
                assertEquals(7, helpbox.u8(drawActual, HBST_TEXT0 + TEXT_COLOR), "stat color0 f$drawActual")
            }
            val scroll = ProcArrayDump.ofWatch(procs, scrollActual, names).find("gProcScr_HelpBoxTextScroll")!!
            assertEquals(node.pretextLines, scroll.u16(0x5C), "scroll pretextLines f$scrollActual")
            assertEquals(1, scroll.u16(0x60), "scroll speed f$scrollActual")
            assertEquals(1, scroll.u16(0x62), "scroll charsPerStep f$scrollActual")

            assertNotNull(
                ProcArrayDump.ofWatch(procs, node.scrollLastStep, names).find("gProcScr_HelpBoxTextScroll"),
                "scroll active f${node.scrollLastStep}",
            )
            assertNull(
                ProcArrayDump.ofWatch(procs, node.scrollLastStep + 1, names).find("gProcScr_HelpBoxTextScroll"),
                "scroll ended f${node.scrollLastStep + 1}",
            )

            val endHb = ProcArrayDump.ofWatch(procs, node.lastStep, names).find("gProcScr_HelpBox")!!
            assertEquals(12, endHb.u16(HB_TIMER), "settled timer f${node.lastStep}")
            assertEquals(
                listOf(node.xFinal, node.yFinal, node.wFinal, node.hFinal),
                (0x30..0x36 step 2).map { endHb.s16(it) },
                "settled box f${node.lastStep}",
            )
            assertEquals(DEFAULT_HELP_VRAM, helpbox.u32(node.lastStep, 0))
            assertEquals(0x15, helpbox.u16(node.lastStep, 0x14))
            assertEquals(DEFAULT_OAM2_BASE, helpbox.u16(node.lastStep, 0x30))
        }

        for ((closeStart, closeEnd) in closeSteps) {
            val closeMenu = ProcArrayDump.ofWatch(procs, closeStart, names).find("sProc_Menu")!!
            assertEquals(-3, closeMenu.scrCur, "sProc_Menu returned to Main scrCur f$closeStart")
            val hbClose = ProcArrayDump.ofWatch(procs, closeStart, names).find("gProcScr_HelpBox")!!
            assertEquals(6, hbClose.scrCur, "hb WaitClose f$closeStart")
            assertNull(ProcArrayDump.ofWatch(procs, closeEnd + 1, names).find("gProcScr_HelpBox"))
        }
    }

    private fun checkForecastNodes(
        procs: WatchTrace,
        helpbox: WatchTrace,
        names: Map<Int, String>,
        nodes: List<ForecastHelpNode>,
    ) {
        for (node in nodes) {
            val openDump = ProcArrayDump.ofWatch(procs, node.openStep, names)
            val hb = openDump.find("gProcScr_HelpBox")!!
            val mv = openDump.find("gProcScr_HelpBoxMoveCtrl")!!
            val intro = openDump.find("ProcScr_HelpBoxIntro")!!
            assertEquals(4, mv.scrCur, "mv scrCur f${node.openStep}")
            assertEquals(node.infoAddr, hb.u32(HB_INFO), "hb info f${node.openStep}")
            assertEquals(node.infoAddr, mv.u32(HB_INFO), "mv info f${node.openStep}")
            assertEquals(
                listOf(node.xFinal, node.yFinal, node.wFinal, node.hFinal),
                listOf(0x3C, 0x3E, 0x44, 0x46).map { hb.s16(it) },
                "hb final rect f${node.openStep}",
            )
            if (hb.scrCur == 1) {
                assertEquals(node.xInit, hb.s16(0x38), "hb xInit f${node.openStep}")
                assertEquals(node.yInit, hb.s16(0x3A), "hb yInit f${node.openStep}")
            }
            assertEquals(node.msgId, hb.u16(HB_MSG_ID), "hb msg f${node.openStep}")
            assertEquals(0, hb.u16(HB_ITEM), "hb item f${node.openStep}")
            assertEquals(0, hb.u8(HB_NO_HELP_SPRITE), "noHelpSprite f${node.openStep}")
            assertEquals(node.msgId, intro.u32(0x5C), "intro msg f${node.openStep}")

            val scrollStep = node.openStep + 9
            val scroll = ProcArrayDump.ofWatch(procs, scrollStep, names).find("gProcScr_HelpBoxTextScroll")!!
            assertEquals(0, scroll.u16(0x5C), "scroll pretextLines f$scrollStep")
            assertEquals(1, scroll.u16(0x60), "scroll speed f$scrollStep")
            assertEquals(1, scroll.u16(0x62), "scroll charsPerStep f$scrollStep")

            assertNotNull(
                ProcArrayDump.ofWatch(procs, node.scrollLastStep, names).find("gProcScr_HelpBoxTextScroll"),
                "scroll active f${node.scrollLastStep}",
            )
            assertNull(
                ProcArrayDump.ofWatch(procs, node.scrollLastStep + 1, names).find("gProcScr_HelpBoxTextScroll"),
                "scroll ended f${node.scrollLastStep + 1}",
            )

            val endHb = ProcArrayDump.ofWatch(procs, node.lastStep, names).find("gProcScr_HelpBox")!!
            assertEquals(12, endHb.u16(HB_TIMER), "settled timer f${node.lastStep}")
            assertEquals(
                listOf(node.xFinal, node.yFinal, node.wFinal, node.hFinal),
                (0x30..0x36 step 2).map { endHb.s16(it) },
                "settled box f${node.lastStep}",
            )
            assertEquals(DEFAULT_HELP_VRAM, helpbox.u32(node.lastStep, 0))
            assertEquals(0x15, helpbox.u16(node.lastStep, 0x14))
            assertEquals(DEFAULT_OAM2_BASE, helpbox.u16(node.lastStep, 0x30))
        }
    }

    private fun hbInitRect(procs: WatchTrace, names: Map<Int, String>, step: Int): List<Int> {
        val hb = ProcArrayDump.ofWatch(procs, step, names).find("gProcScr_HelpBox")!!
        return listOf(0x38, 0x3A, 0x40, 0x42).map { hb.s16(it) }
    }

    private data class MenuHelpNode(
        val openStep: Int,
        val lastStep: Int,
        val scrollLastStep: Int,
        val xInit: Int,
        val yInit: Int,
        val xFinal: Int,
        val yFinal: Int,
        val wFinal: Int,
        val hFinal: Int,
        val itemWord: Int,
        val msgId: Int,
        val pretextLines: Int,
        val menuCur: Int,
    )

    private data class ForecastHelpNode(
        val openStep: Int,
        val lastStep: Int,
        val scrollLastStep: Int,
        val infoAddr: Int,
        val xInit: Int,
        val yInit: Int,
        val xFinal: Int,
        val yFinal: Int,
        val wFinal: Int,
        val hFinal: Int,
        val msgId: Int,
    )

    private companion object {
        const val RUN = "ram_trace_prologue_help_contexts"
        const val EWRAM = GbaMem.EWRAM

        const val KEY_B = 0x0002
        const val KEY_UP = 0x0040
        const val KEY_DOWN = 0x0080
        const val KEY_R = 0x0100
        const val KEYS_NEW = 0x04

        const val ITEM_SWORD_STEEL = 0x1E03
        const val ITEM_LANCE_SILVER = 0x1417
        const val ITEM_AXE_IRON = 0x2D1F
        const val ITEM_VULNERARY = 0x036C

        const val DEFAULT_HELP_VRAM = 0x06013000
        const val DEFAULT_OAM2_BASE = 0x5180

        const val PROC_LOCK_CNT = 0x28

        const val MENU_DEF = 0x30
        const val MENU_ITEM_COUNT = 0x60
        const val MENU_ITEM_CUR = 0x61

        const val TS_CURRENT_TARGET = 0x30
        const val TS_FLAGS = 0x34
        const val TS_FLAGS_EXPECTED = 0x00150001

        const val BK_X = 0x30
        const val BK_Y = 0x31
        const val BK_FRAME_KIND = 0x32
        const val BK_READY = 0x33
        const val BK_NEED_UPDATE = 0x34
        const val BK_SIDE = 0x35
        const val BK_SLIDE_OFFSET = 0x36
        const val BK_HIT_COUNT_A = 0x50
        const val BK_HIT_COUNT_B = 0x51
        const val BK_EFF_A = 0x52
        const val BK_EFF_B = 0x53

        const val HB_INFO = 0x2C
        const val HB_TIMER = 0x48
        const val HB_MSG_ID = 0x4C
        const val HB_ITEM = 0x4E
        const val HB_NO_HELP_SPRITE = 0x52

        const val HBST_TEXT0 = 0x18
        const val TEXT_COLOR = 0x03

        const val ADDR_WEAPON_SELECT_MENU_DEF = 0x0859D1CC
        const val ADDR_ITEM_SELECT_MENU_DEF = 0x0859D184
        const val ADDR_UNIT_ACTION_MENU_DEF = 0x0859D1F0
        const val ADDR_SELECT_TARGET_LIST = 0x0203DDEC

        const val ADDR_S_MUTABLE_HBI = 0x0203E768
        const val ADDR_S_LAST_HBI = 0x0203E784
        const val ADDR_S_HB_ORIGIN = 0x0203E788
        const val ADDR_HB_POPULATE_AUTO_ITEM = 0x08089321

        const val ADDR_HELP_MBP_WTRI_EFF_A = 0x08A00FD0
        const val ADDR_HELP_MBP_HP = 0x08A00FEC
        const val ADDR_HELP_MBP_MT = 0x08A01008
        const val ADDR_HELP_MBP_HIT = 0x08A01024
        const val ADDR_HELP_MBP_CRT = 0x08A01040
        const val ADDR_HELP_MBP_WTRI_EFF_B = 0x08A0105C

        fun u8(buf: ByteArray, off: Int): Int = buf[off].toInt() and 0xFF
        fun u16(buf: ByteArray, off: Int): Int = u8(buf, off) or (u8(buf, off + 1) shl 8)
        fun u32(buf: ByteArray, off: Int): Int = u16(buf, off) or (u16(buf, off + 2) shl 16)
        fun s16(buf: ByteArray, off: Int): Int = u16(buf, off).toShort().toInt()

        fun WatchTrace.s8(step: Int, off: Int): Int = u8(step, off).toByte().toInt()
        fun WatchTrace.s16(step: Int, off: Int): Int = u16(step, off).toShort().toInt()
        fun ProcArrayDump.Proc.s8(field: Int): Int = u8(field).toByte().toInt()
        fun ProcArrayDump.Proc.s16(field: Int): Int = u16(field).toShort().toInt()

        fun countOamBoxObjs(oam: ByteArray): Int {
            var count = 0
            for (i in 0 until 128) {
                val a0 = u16(oam, i * 8)
                if ((a0 and 0x0300) == 0x0200) continue
                val a2 = u16(oam, i * 8 + 4)
                val chr = a2 and 0x3FF
                val pal = (a2 ushr 12) and 0xF
                if (pal == 5 && chr in 0x180..0x1FF) count++
            }
            return count
        }

        fun hasOamUiHand(oam: ByteArray): Boolean = uiHandXOrNull(oam) != null

        fun uiHandX(oam: ByteArray): Int = uiHandXOrNull(oam)!!

        fun uiHandXOrNull(oam: ByteArray): Int? {
            for (i in 0 until 128) {
                val a0 = u16(oam, i * 8)
                if ((a0 and 0x0300) == 0x0200) continue
                val a1 = u16(oam, i * 8 + 2)
                val a2 = u16(oam, i * 8 + 4)
                if (a2 == 0 && (a1 and 0xC000) == 0x4000) {
                    val rawX = a1 and 0x1FF
                    return if (rawX >= 256) rawX - 512 else rawX
                }
            }
            return null
        }

        fun hasNonZeroRange(buf: ByteArray, offset: Int, length: Int): Boolean =
            (offset until offset + length).any { buf[it].toInt() != 0 }

        val WINDOW_A1_ROWS = listOf(
            "ProcScr_GreenTextColor <- sProc_Menu 1405-1599",
            "ProcScr_HelpBoxIntro <- tree 3 1411-1419",
            "ProcScr_HelpBoxIntro <- tree 3 1455-1463",
            "ProcScr_HelpBoxIntro <- tree 3 1531-1539",
            "ProcScr_Mu <- tree 5 1405-1600",
            "gProcCmd_MenuItemPanel <- sProc_Menu 1405-1599",
            "gProcScr_0859124C <- gProcScr_E_FACE 1405-1599",
            "gProcScr_E_FACE <- tree 5 1405-1599",
            "gProcScr_FaceBlink <- gProcScr_E_FACE 1405-1599",
            "gProcScr_GameControl <- tree 3 1405-1600",
            "gProcScr_HelpBox <- tree 3 1411-1509",
            "gProcScr_HelpBox <- tree 3 1531-1579",
            "gProcScr_HelpBoxTextScroll <- tree 3 1420-1422",
            "gProcScr_HelpBoxTextScroll <- tree 3 1464-1466",
            "gProcScr_HelpBoxTextScroll <- tree 3 1540-1542",
            "gProcScr_PlayerPhase <- gProc_BMapMain 1405-1600",
            "gProc_BMapMain <- tree 2 1405-1600",
            "gProc_MapTask <- tree 4 1405-1600",
            "sProcScr_MoveLimitView <- tree 4 1405-1599",
            "sProcScr_MoveLimitViewChange <- sProcScr_MoveLimitView 1455-1460",
            "sProc_BMVSync <- tree 0 1405-1600",
            "sProc_Menu <- tree 3 1405-1599",
            "sProc_Menu <- tree 3 1600-1600",
            "sProc_MenuItem <- sProc_Menu 1405-1599",
            "sProc_MenuItem <- sProc_Menu 1405-1599",
            "sProc_MenuItem <- sProc_Menu 1600-1600",
            "sProc_MenuItem <- sProc_Menu 1600-1600",
            "sProc_MenuItem <- sProc_Menu 1600-1600",
        )

        val WINDOW_A2_ROWS = listOf(
            "ProcScr_GreenTextColor <- sProc_Menu 1655-1849",
            "ProcScr_HelpBoxIntro <- tree 3 1661-1669",
            "ProcScr_HelpBoxIntro <- tree 3 1705-1713",
            "ProcScr_HelpBoxIntro <- tree 3 1745-1753",
            "ProcScr_Mu <- tree 5 1655-1850",
            "gProcCmd_MenuItemPanel <- sProc_Menu 1655-1849",
            "gProcScr_0859124C <- gProcScr_E_FACE 1655-1849",
            "gProcScr_E_FACE <- tree 5 1655-1849",
            "gProcScr_FaceBlink <- gProcScr_E_FACE 1655-1849",
            "gProcScr_GameControl <- tree 3 1655-1850",
            "gProcScr_HelpBox <- tree 3 1661-1829",
            "gProcScr_HelpBoxTextScroll <- tree 3 1670-1672",
            "gProcScr_HelpBoxTextScroll <- tree 3 1714-1716",
            "gProcScr_HelpBoxTextScroll <- tree 3 1754-1807",
            "gProcScr_PlayerPhase <- gProc_BMapMain 1655-1850",
            "gProc_BMapMain <- tree 2 1655-1850",
            "gProc_MapTask <- tree 4 1655-1850",
            "sProc_BMVSync <- tree 0 1655-1850",
            "sProc_Menu <- tree 3 1655-1849",
            "sProc_Menu <- tree 3 1850-1850",
            "sProc_MenuItem <- sProc_Menu 1655-1849",
            "sProc_MenuItem <- sProc_Menu 1655-1849",
            "sProc_MenuItem <- sProc_Menu 1655-1849",
            "sProc_MenuItem <- sProc_Menu 1850-1850",
            "sProc_MenuItem <- sProc_Menu 1850-1850",
            "sProc_MenuItem <- sProc_Menu 1850-1850",
        )

        val WINDOW_B1_ROWS = listOf(
            "ProcScr_HelpBoxIntro <- tree 3 1926-1934",
            "ProcScr_HelpBoxIntro <- tree 3 2011-2019",
            "ProcScr_HelpBoxIntro <- tree 3 2096-2104",
            "ProcScr_HelpBoxIntro <- tree 3 2181-2189",
            "ProcScr_HelpBoxIntro <- tree 3 2261-2269",
            "ProcScr_HelpBoxIntro <- tree 3 2346-2354",
            "ProcScr_HelpBoxIntro <- tree 3 2431-2439",
            "ProcScr_HelpBoxIntro <- tree 3 2541-2549",
            "ProcScr_Mu <- tree 5 1920-2650",
            "gProcScr_BKSEL <- tree 3 1920-2650",
            "gProcScr_GameControl <- tree 3 1920-2650",
            "gProcScr_HelpBox <- tree 3 1926-2520",
            "gProcScr_HelpBox <- tree 3 2541-2632",
            "gProcScr_HelpBoxMoveCtrl <- gProcScr_TargetSelection 1925-2515",
            "gProcScr_HelpBoxMoveCtrl <- gProcScr_TargetSelection 2540-2627",
            "gProcScr_HelpBoxTextScroll <- tree 3 1935-2001",
            "gProcScr_HelpBoxTextScroll <- tree 3 2020-2083",
            "gProcScr_HelpBoxTextScroll <- tree 3 2105-2171",
            "gProcScr_HelpBoxTextScroll <- tree 3 2190-2248",
            "gProcScr_HelpBoxTextScroll <- tree 3 2270-2336",
            "gProcScr_HelpBoxTextScroll <- tree 3 2355-2424",
            "gProcScr_HelpBoxTextScroll <- tree 3 2440-2501",
            "gProcScr_HelpBoxTextScroll <- tree 3 2550-2616",
            "gProcScr_PlayerPhase <- gProc_BMapMain 1920-2650",
            "gProcScr_TargetSelection <- tree 3 1920-2650",
            "gProc_BMapMain <- tree 2 1920-2650",
            "gProc_MapTask <- tree 4 1920-2650",
            "sProcScr_MoveLimitView <- tree 4 1920-2650",
            "sProc_BMVSync <- tree 0 1920-2650",
        )

        val WINDOW_B2_ROWS = listOf(
            "ProcScr_HelpBoxIntro <- tree 3 3401-3409",
            "ProcScr_HelpBoxIntro <- tree 3 3488-3496",
            "ProcScr_HelpBoxIntro <- tree 3 3596-3604",
            "ProcScr_Mu <- tree 5 3395-3710",
            "gProcScr_BKSEL <- tree 3 3395-3710",
            "gProcScr_GameControl <- tree 3 3395-3710",
            "gProcScr_HelpBox <- tree 3 3401-3575",
            "gProcScr_HelpBox <- tree 3 3596-3687",
            "gProcScr_HelpBoxMoveCtrl <- gProcScr_TargetSelection 3400-3570",
            "gProcScr_HelpBoxMoveCtrl <- gProcScr_TargetSelection 3595-3682",
            "gProcScr_HelpBoxTextScroll <- tree 3 3410-3476",
            "gProcScr_HelpBoxTextScroll <- tree 3 3497-3560",
            "gProcScr_HelpBoxTextScroll <- tree 3 3605-3671",
            "gProcScr_PlayerPhase <- gProc_BMapMain 3395-3710",
            "gProcScr_TargetSelection <- tree 3 3395-3710",
            "gProc_BMapMain <- tree 2 3395-3710",
            "gProc_MapTask <- tree 4 3395-3710",
            "sProcScr_MoveLimitView <- tree 4 3395-3710",
            "sProc_BMVSync <- tree 0 3395-3710",
        )
    }
}
