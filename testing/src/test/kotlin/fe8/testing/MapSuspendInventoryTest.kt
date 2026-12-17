package fe8.testing

import gba.testkit.ReferenceData
import gba.testkit.WatchTrace
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * Inventory (not a port claim, IS-4i) of the map menu Suspend command in
 * `ram_trace_prologue_suspend` (`IS-suspend-cap`, `prologue.sav`, `2450f`):
 * - Cancel window (`f1245..1488`): `A` (`f1250`, `gMapMenuDef` opens with 6 items), `UP` x2
 *   (`f1270`, `f1280` -> slot 4), `A` (`f1295`, `MapMenu_SuspendCommand` -> `sub_80B5D3C` ->
 *   `CallSuspendPromptEvent` -> `EventScr_SuspendPrompt`), `StartTalkChoice` (`f1414`),
 *   `TalkChoice_OnIdle` (`RIGHT` `f1435`, `LEFT` `f1450`, `B` `f1465` -> `sTalkChoiceResult = 0`),
 *   `IfNoSelectedGoto(0x0)` -> `REMA` (`f1470..1481`), `EVBIT_T(7)` (`f1485`), `ENDA` (`f1486`),
 *   restoring map idle (`f1487..1488`) with SRAM untouched.
 * - Confirm window (`f1515..2450`): reopen `gMapMenuDef` (`f1515`), `UP` x2 (`f1535`, `f1545`),
 *   `A` (`f1560`), `StartTalkChoice` (`f1679`), `TalkChoice_OnIdle` (`RIGHT` `f1700`, `LEFT`
 *   `f1715`, `A` `f1730` -> `sTalkChoiceResult = 1`), `WriteSuspendPlayerIdle` ->
 *   `WriteSuspendSave(3)` (`f1735..1738`), `EvtTextShow2(0x8ff)` (`f1739`) + `A` dismiss (`f2010`),
 *   `MUSCMID(0x7fff)` (`f2014`), `FADI(4)` (`f2017..2080`), `MNTS(0)` ->
 *   `SetNextGameActionId(0)` (`f2082`), `REMA` (`f2082`), `EVBIT_T(7)` (`f2096`),
 *   `EndBMapMain` (`f2097`), `GameControl_PostChapterSwitch` -> `gProcScr_TitleScreen`
 *   (`f2099..2367`), `START` (`f2350`) -> `ProcScr_SaveMenu` (`f2369..2450`,
 *   `MAIN_MENU_OPTION_RESUME`, `sus_slot_cur = 0`).
 *
 * Proc rows are built with [EnemyPhaseInventoryTest.rows] from the `procs` watch.
 */
class MapSuspendInventoryTest {
    private val inventory = EnemyPhaseInventoryTest()
    private val ref = ReferenceData.fromEnvironment()

    private fun openRun(): ReferenceData.Run {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val run = ref.run(RUN)
        assumeTrue(run.hasWatch("procs"), "$RUN has no procs watch")
        assumeTrue(run.hasWatch("keys"), "$RUN has no keys watch")
        assumeTrue(run.hasWatch("talkstate"), "$RUN has no talkstate watch")
        assumeTrue(run.hasWatch("talkchoice"), "$RUN has no talkchoice watch")
        assumeTrue(run.hasWatch("actiondata"), "$RUN has no actiondata watch")
        assumeTrue(run.hasWatch("gbmst"), "$RUN has no gbmst watch")
        assumeTrue(run.hasWatch("oam"), "$RUN has no oam watch")
        assumeTrue(run.hasWatch("displayio"), "$RUN has no displayio watch")
        return run
    }

    private val names: Map<Int, String> by lazy {
        ProcArrayDump.romNames().also { assumeTrue(it.isNotEmpty(), "decomp nm file not present") }
    }

    private fun dump(procs: WatchTrace, step: Int) = ProcArrayDump.ofWatch(procs, step, names)

    private fun readCalls(): List<List<String>> {
        val callsFile = File(ref.root, "$RUN/calls.txt")
        assumeTrue(callsFile.isFile, "$RUN has no calls.txt")
        return callsFile.readLines().filter { it.isNotBlank() }.map { it.trim().split(Regex("\\s+")) }
    }

    @Test
    @Timeout(300)
    fun `cancel and confirm proc lifetimes match the procs watch`() {
        assertEquals(
            CANCEL_WINDOW_ROWS.sorted(),
            inventory.rows(RUN, 1245, 1488).sorted(),
            "$RUN f1245..f1488",
        )
        assertEquals(
            CONFIRM_WINDOW_ROWS.sorted(),
            inventory.rows(RUN, 1515, 2450).sorted(),
            "$RUN f1515..f2450",
        )
    }

    @Test
    @Timeout(300)
    fun `calls log matches all 24 entry and exit records across cancel and confirm`() {
        val run = openRun()
        val calls = readCalls()
        assertEquals(24, calls.size)

        val actualSummary = calls.map { "${it[0].removePrefix("call_")} ${it[1]}" }
        assertEquals(EXPECTED_CALLS, actualSummary)

        // Verify key register arguments and returns:
        // MapMenu_SuspendCommand returns MENU_ACT_SKIPCURSOR|END|SND6A|CLEAR = 0x17
        val suspendExit1 = calls.first { it[0] == "call_MapMenu_SuspendCommand_1_exit" }
        val suspendExit2 = calls.first { it[0] == "call_MapMenu_SuspendCommand_2_exit" }
        assertEquals(0x17, suspendExit1[3].toInt(16))
        assertEquals(0x17, suspendExit2[3].toInt(16))

        // StartTalkChoice receives gYesNoTalkChoice (0x08591490) and &sTalkText[1] (0x030000D8)
        for (tag in listOf("call_StartTalkChoice_1_entry", "call_StartTalkChoice_2_entry")) {
            val row = calls.first { it[0] == tag }
            assertEquals(ADDR_G_YES_NO_TALK_CHOICE, row[3].toInt(16))
            assertEquals(ADDR_S_TALK_TEXT_1, row[4].toInt(16))
        }

        // WriteSuspendPlayerIdle -> WriteSuspendSave(SAVE_ID_SUSPEND = 3, &gActionData)
        val writeSaveEntry = calls.first { it[0] == "call_WriteSuspendSave_1_entry" }
        assertEquals(3, writeSaveEntry[3].toInt(16))
        assertEquals(ADDR_G_ACTION_DATA, writeSaveEntry[4].toInt(16))

        // SetNextGameActionId(GAME_ACTION_EVENT_RETURN = 0) at MNTS(0) (f2082) and Title START (f2350)
        for (tag in listOf("call_SetNextGameActionId_1_entry", "call_SetNextGameActionId_2_entry")) {
            val row = calls.first { it[0] == tag }
            assertEquals(0, row[3].toInt(16))
        }

        // GameControl_PostChapterSwitch(gProcScr_GameControl = 0x02024E68) at f2099
        val postSwitch = calls.first { it[0] == "call_GameControl_PostChapterSwitch_1_entry" }
        assertEquals(ProcArrayDump.ARRAY_ADDRESS, postSwitch[3].toInt(16))

        // Inputs match expected frame boundaries.
        val observedInputs = (1245..2450).mapNotNull { step ->
            val key = run.inputs[step - 1]
            if (key != 0) step to key else null
        }
        assertEquals(EXPECTED_INPUTS, observedInputs)
    }

    @Test
    @Timeout(300)
    fun `cancel window menu, EventScr_SuspendPrompt, StartTalkChoice, and map idle restore match`() {
        val run = openRun()
        val procs = run.watch("procs")
        val talkState = run.watch("talkstate")
        val talkChoice = run.watch("talkchoice")
        val oam = run.watch("oam")
        val displayIo = run.watch("displayio")

        // gMapMenuDef opens at f1250 with 6 items; UP x2 (f1270, f1280) selects slot 4.
        assertNull(dump(procs, 1249).find("sProc_Menu"))
        val m1250 = dump(procs, 1250).find("sProc_Menu")!!
        assertEquals(ADDR_G_MAP_MENU_DEF, m1250.u32(MENU_DEF))
        assertEquals(6, m1250.u8(MENU_COUNT))
        assertEquals(0, m1250.u8(MENU_ITEM_CUR))
        assertEquals(5, dump(procs, 1270).find("sProc_Menu")!!.u8(MENU_ITEM_CUR))
        assertEquals(4, dump(procs, 1280).find("sProc_Menu")!!.u8(MENU_ITEM_CUR))
        assertNull(dump(procs, 1295).find("sProc_Menu"))

        // EventScr_SuspendPrompt starts at f1295: EVBIT_MODIFY(4) sets 0x0030 | 0x0002 = 0x0032.
        val ev1295 = dump(procs, 1295).find("ProcScr_StdEventEngine")!!
        assertEquals(ADDR_EVENT_SCR_SUSPEND_PROMPT, ev1295.u32(EV_P_START))
        assertEquals(1, ev1295.u8(EV_EXEC_TYPE))
        val ev1296 = dump(procs, 1296).find("ProcScr_StdEventEngine")!!
        assertEquals(0x0032, ev1296.u16(EV_STATE_BITS))
        assertEquals(0, ev1296.u8(EV_ACTIVE_TEXT_TYPE))

        // StartTalkChoice at f1414 writes BG0 row 6..7 and advances sTalkText[1].x from 0 to 67.
        val ewEntry = run.region("call_StartTalkChoice_1_entry", "ewram")
        val ewExit = run.region("call_StartTalkChoice_1_exit", "ewram")
        val iwEntry = run.region("call_StartTalkChoice_1_entry", "iwram")
        val iwExit = run.region("call_StartTalkChoice_1_exit", "iwram")
        assertEquals(0, iwEntry.u8(ADDR_S_TALK_TEXT_1 - IWRAM + 2))
        assertEquals(67, iwExit.u8(ADDR_S_TALK_TEXT_1 - IWRAM + 2))
        val bg0Row6Off = ADDR_G_BG0_TILEMAP - EWRAM + 6 * 64
        for (col in 4..31) {
            assertEquals(0, ewEntry.u16(bg0Row6Off + col * 2), "BG0 row6 pre col $col")
            assertTrue(ewExit.u16(bg0Row6Off + col * 2) != 0, "BG0 row6 post col $col")
        }
        assertEquals(1, iwExit.u8(ADDR_G_BG0_SYNC_PENDING - IWRAM))

        // TalkState xText=4, yText=4, lineActive=1, actW=18 at f1414.
        assertEquals(4, talkState.u8(1414, TS_X_TEXT))
        assertEquals(4, talkState.u8(1414, TS_Y_TEXT))
        assertEquals(1, talkState.u8(1414, TS_LINE_ACTIVE))
        assertEquals(18, talkState.u8(1414, TS_ACTIVE_WIDTH))

        // gProcScr_TalkChoice sleeps 8 frames (f1414..1421), then TalkChoice_OnIdle (f1422..1465).
        val tc1414 = dump(procs, 1414).find("gProcScr_TalkChoice")!!
        assertEquals(1, tc1414.u16(TC_SELECTED_CHOICE))
        assertEquals(48, tc1414.s16(TC_X_DISP))
        assertEquals(48, tc1414.s16(TC_Y_DISP))
        assertEquals(ADDR_G_YES_NO_TALK_CHOICE, tc1414.u32(TC_CHOICES))
        assertEquals(7, tc1414.s16(PROC_SLEEP))
        assertEquals(0, dump(procs, 1421).find("gProcScr_TalkChoice")!!.s16(PROC_SLEEP))
        assertEquals(0, talkChoice.s32(1422, 0))

        // UiHand in OAM slot 0: choice 1 (x=34..31, y=50), RIGHT f1435 glides to choice 2 (x=72),
        // LEFT f1450 glides back to choice 1 (x=31).
        assertEquals(34 to 50, oamSlotXY(oam, 1423, 0))
        assertEquals(2, dump(procs, 1435).find("gProcScr_TalkChoice")!!.u16(TC_SELECTED_CHOICE))
        assertEquals(50 to 50, oamSlotXY(oam, 1436, 0))
        assertEquals(72 to 50, oamSlotXY(oam, 1448, 0))
        assertEquals(1, dump(procs, 1450).find("gProcScr_TalkChoice")!!.u16(TC_SELECTED_CHOICE))
        assertEquals(52 to 50, oamSlotXY(oam, 1451, 0))
        assertEquals(31 to 50, oamSlotXY(oam, 1464, 0))

        // B at f1465 sets sTalkChoiceResult = 0 and ends TalkChoice; IfNoSelectedGoto jumps to REMA
        // (f1470..1481 with gUnknown_08591DE8 fading out E_FACE), EVBIT_T(7) (0x00B2) at f1485,
        // ENDA at f1486, map idle windows restored at f1487.
        assertEquals(0, talkChoice.s32(1465, 0))
        assertNull(dump(procs, 1466).find("gProcScr_TalkChoice"))
        val ev1470 = dump(procs, 1470).find("ProcScr_StdEventEngine")!!
        assertEquals(ADDR_EVENT_SCR_SUSPEND_PROMPT + 0x44, ev1470.u32(EV_P_CUR))
        assertEquals(1, ev1470.u8(PROC_LOCK_CNT))
        assertNotNull(dump(procs, 1470).find("gUnknown_08591DE8"))
        val ev1485 = dump(procs, 1485).find("ProcScr_StdEventEngine")!!
        assertEquals(0x00B2, ev1485.u16(EV_STATE_BITS))
        assertNull(dump(procs, 1486).find("ProcScr_StdEventEngine"))
        assertNotNull(dump(procs, 1487).find("gProcScr_GoalDisplay"))
        assertNotNull(dump(procs, 1487).find("gProcScr_TerrainDisplay"))
        assertNotNull(dump(procs, 1487).find("gProcScr_UnitDisplay_MinimugBox"))

        // Display state: DISPCNT=0x3F00 & BLDALPHA=0x0110 during talk -> restored to 0x1F00 & 0x030D.
        assertEquals(0x3F00, displayIo.u16(1414, 0))
        assertEquals(0x0110, displayIo.u16(1414, 0x52))
        assertEquals(0x1F00, displayIo.u16(1488, 0))
        assertEquals(0x030D, displayIo.u16(1488, 0x52))
    }

    @Test
    @Timeout(300)
    fun `confirm window suspend write, SRAM diff, teardown, title, and save menu match`() {
        val run = openRun()
        val procs = run.watch("procs")
        val talkState = run.watch("talkstate")
        val talkChoice = run.watch("talkchoice")
        val actionData = run.watch("actiondata")
        val bmSt = run.watch("gbmst")
        val oam = run.watch("oam")
        val displayIo = run.watch("displayio")
        val pal = run.watch("pal")

        // Confirm TalkChoice f1679..1730: RIGHT f1700, LEFT f1715, A f1730 -> sTalkChoiceResult = 1.
        assertEquals(1, dump(procs, 1679).find("gProcScr_TalkChoice")!!.u16(TC_SELECTED_CHOICE))
        assertEquals(2, dump(procs, 1700).find("gProcScr_TalkChoice")!!.u16(TC_SELECTED_CHOICE))
        assertEquals(73 to 50, oamSlotXY(oam, 1713, 0))
        assertEquals(1, dump(procs, 1715).find("gProcScr_TalkChoice")!!.u16(TC_SELECTED_CHOICE))
        assertEquals(30 to 50, oamSlotXY(oam, 1729, 0))
        assertEquals(1, talkChoice.s32(1730, 0))
        assertNull(dump(procs, 1731).find("gProcScr_TalkChoice"))

        // WriteSuspendPlayerIdle -> WriteSuspendSave(3) at f1735..1738:
        // gActionData.suspendPointType == SUSPEND_POINT_PLAYERIDLE (0).
        assertEquals(0, actionData.u8(1735, AD_SUSPEND_POINT_TYPE))
        assertEquals(0, actionData.u8(1738, AD_SUSPEND_POINT_TYPE))

        // SRAM checks: Cancel untouched (s01248 == s01488 == s01734); Confirm writes 528 bytes
        // between s01734 and s01739 (header last_suspend_slot 0 -> 1 at 0x63, block 4 checksum
        // 0xb0..0xb3, suspend block 0x204c..0x378d), then untouched through s02450.
        val s1248 = run.sram("s01248")
        val s1488 = run.sram("s01488")
        val s1734 = run.sram("s01734")
        val s1739 = run.sram("s01739")
        val s2125 = run.sram("s02125")
        val s2450 = run.sram("s02450")
        assertArrayEquals(s1248, s1488, "Cancel leaves SRAM identical")
        assertArrayEquals(s1488, s1734, "Pre-confirm leaves SRAM identical")
        assertArrayEquals(s1739, s2125, "Post-suspend leaves SRAM identical")
        assertArrayEquals(s2125, s2450, "Title/SaveMenu leaves SRAM identical")
        val sramDiffs = s1734.indices.filter { s1734[it] != s1739[it] }
        assertEquals(528, sramDiffs.size)
        assertEquals(0, s1734[0x63].toInt() and 0xFF)
        assertEquals(1, s1739[0x63].toInt() and 0xFF)
        assertTrue(sramDiffs.containsAll(listOf(0x63, 0xB0, 0xB1, 0xB2, 0xB3, 0x204C, 0x204D)))

        // EvtTextShow2(0x8ff) at f1739 (active width = 21) -> TalkWaitForInput f1982..2011 (A f2010).
        assertEquals(21, talkState.u8(1739, TS_ACTIVE_WIDTH))
        assertNotNull(dump(procs, 1982).find("gProcScr_TalkWaitForInput"))
        assertNull(dump(procs, 2012).find("gProcScr_TalkWaitForInput"))
        assertNull(dump(procs, 2014).find("gProcScr_Talk"))

        // FADI(4) f2017..2080 sets EV_STATE_FADEDIN (0x0132), BLDY -> 0x10 at f2097, palette blacked.
        val ev2017 = dump(procs, 2017).find("ProcScr_StdEventEngine")!!
        assertEquals(0x0132, ev2017.u16(EV_STATE_BITS))
        assertEquals(1, ev2017.u8(PROC_LOCK_CNT))
        assertNotNull(dump(procs, 2017).find("ProcScr_FadeToBlack"))
        assertEquals(0x0F, displayIo.u16(2080, 0x54))
        assertEquals(0x10, displayIo.u16(2097, 0x54))

        // MNTS(0) at f2082 sets GameControl.nextAction = GAME_ACTION_EVENT_RETURN (0) and
        // EV_STATE_CHANGEGM | EV_STATE_CHANGECH (0x0132 -> 0x0D32); REMA clears E_FACE without
        // gUnknown_08591DE8 because EV_STATE_FADEDIN is set.
        val ev2082 = dump(procs, 2082).find("ProcScr_StdEventEngine")!!
        assertEquals(0x0D32, ev2082.u16(EV_STATE_BITS))
        assertNull(dump(procs, 2082).find("gProcScr_E_FACE"))
        assertNull(dump(procs, 2082).find("gUnknown_08591DE8"))
        assertEquals(0, dump(procs, 2082).find("gProcScr_GameControl")!!.u8(GC_NEXT_ACTION))

        // EVBIT_T(7) at f2096 -> 0x0DB2; EndBMapMain at f2097 ends BMapMain & PlayerPhase and
        // decrements GameControl.lockCnt (1 -> 0).
        assertEquals(0x0DB2, dump(procs, 2096).find("ProcScr_StdEventEngine")!!.u16(EV_STATE_BITS))
        assertEquals(1, dump(procs, 2096).find("gProcScr_GameControl")!!.u8(PROC_LOCK_CNT))
        assertNull(dump(procs, 2097).find("ProcScr_StdEventEngine"))
        assertNull(dump(procs, 2097).find("gProc_BMapMain"))
        assertNull(dump(procs, 2097).find("gProcScr_PlayerPhase"))
        assertEquals(0, dump(procs, 2097).find("gProcScr_GameControl")!!.u8(PROC_LOCK_CNT))

        // GameControl_PostChapterSwitch at f2099 jumps to TitleScreen; START at f2350 transitions
        // to ProcScr_SaveMenu at f2369 with MAIN_MENU_OPTION_RESUME (0x0001) and sus_slot_cur = 0.
        assertNotNull(dump(procs, 2099).find("gProcScr_TitleScreen"))
        assertEquals(1, dump(procs, 2099).find("gProcScr_GameControl")!!.u8(PROC_LOCK_CNT))
        assertNull(dump(procs, 2368).find("gProcScr_TitleScreen"))
        assertEquals(0, dump(procs, 2368).find("gProcScr_GameControl")!!.u8(PROC_LOCK_CNT))

        val sm2384 = dump(procs, 2384).find("ProcScr_SaveMenu")!!
        assertEquals(0x2B, sm2384.u8(SM_MAIN_OPTIONS))
        assertEquals(4, sm2384.u8(SM_MENU_COUNT))
        assertEquals(0x03, sm2384.u8(SM_EXTRA_OPTIONS))
        assertEquals(0, sm2384.u8(SM_SUS_SLOT_CUR))
        assertEquals(0x0100, sm2384.u16(SM_UNK_44))

        val sm2450 = dump(procs, 2450).find("ProcScr_SaveMenu")!!
        assertEquals(2, sm2450.u8(SM_JUMP_LABEL))
        assertEquals(0, sm2450.u8(SM_MAIN_SELECT))
        assertEquals(0x0001, sm2450.u16(SM_MAIN_SEL_BITFILE))
        assertEquals(0, sm2450.u8(SM_SUS_SLOT_CUR))
        assertEquals(0x1F00, displayIo.u16(2450, 0))
        assertEquals(0x0844, displayIo.u16(2450, 0x50))
        assertFalse(pal.step(2450).all { it.toInt() == 0 })

        // Verify gBmSt VBlank overrun steps observed in the trace.
        val actualOverruns = (1245..2450).filter { bmSt.u8(it, 0) == 0 }
        assertEquals(EXPECTED_OVERRUN_STEPS, actualOverruns)
    }

    private fun oamSlotXY(oam: WatchTrace, step: Int, slot: Int): Pair<Int, Int> {
        val off = slot * 8
        val attr0 = oam.u16(step, off)
        val attr1 = oam.u16(step, off + 2)
        return (attr1 and 0x1FF) to (attr0 and 0xFF)
    }

    private fun ByteArray.u8(off: Int): Int = this[off].toInt() and 0xFF
    private fun ByteArray.u16(off: Int): Int = u8(off) or (u8(off + 1) shl 8)
    private fun WatchTrace.s16(step: Int, off: Int): Int = u16(step, off).toShort().toInt()
    private fun WatchTrace.s32(step: Int, off: Int): Int = u32(step, off)
    private fun ProcArrayDump.Proc.s16(off: Int): Int = u16(off).toShort().toInt()

    private companion object {
        const val RUN = "ram_trace_prologue_suspend"
        const val EWRAM = 0x02000000
        const val IWRAM = 0x03000000

        const val PROC_SLEEP = 0x24
        const val PROC_LOCK_CNT = 0x28

        const val MENU_DEF = 0x30
        const val MENU_COUNT = 0x60
        const val MENU_ITEM_CUR = 0x61

        const val EV_P_START = 0x30
        const val EV_P_CUR = 0x38
        const val EV_STATE_BITS = 0x3C
        const val EV_EXEC_TYPE = 0x41
        const val EV_ACTIVE_TEXT_TYPE = 0x42

        const val TC_SELECTED_CHOICE = 0x2A
        const val TC_X_DISP = 0x2C
        const val TC_Y_DISP = 0x2E
        const val TC_CHOICES = 0x34

        const val TS_LINE_ACTIVE = 0x09
        const val TS_X_TEXT = 0x0C
        const val TS_Y_TEXT = 0x0D
        const val TS_ACTIVE_WIDTH = 0x0E

        const val AD_SUSPEND_POINT_TYPE = 0x16
        const val GC_NEXT_ACTION = 0x29

        const val SM_MAIN_SELECT = 0x2B
        const val SM_JUMP_LABEL = 0x2E
        const val SM_MAIN_OPTIONS = 0x30
        const val SM_MENU_COUNT = 0x31
        const val SM_EXTRA_OPTIONS = 0x32
        const val SM_SUS_SLOT_CUR = 0x3F
        const val SM_MAIN_SEL_BITFILE = 0x42
        const val SM_UNK_44 = 0x44

        const val ADDR_G_BG0_TILEMAP = 0x02022CA8
        const val ADDR_G_ACTION_DATA = 0x0203A958
        const val ADDR_G_BG0_SYNC_PENDING = 0x0300000D
        const val ADDR_S_TALK_TEXT_1 = 0x030000D8
        const val ADDR_G_YES_NO_TALK_CHOICE = 0x08591490
        const val ADDR_EVENT_SCR_SUSPEND_PROMPT = 0x085920B8
        const val ADDR_G_MAP_MENU_DEF = 0x0859D214

        val EXPECTED_INPUTS = listOf(
            1250 to 0x0001, // A: open gMapMenuDef
            1270 to 0x0040, // UP -> End
            1280 to 0x0040, // UP -> Suspend
            1295 to 0x0001, // A: MapMenu_SuspendCommand
            1435 to 0x0010, // RIGHT -> No
            1450 to 0x0020, // LEFT -> Yes
            1465 to 0x0002, // B: cancel TalkChoice
            1515 to 0x0001, // A: reopen gMapMenuDef
            1535 to 0x0040, // UP -> End
            1545 to 0x0040, // UP -> Suspend
            1560 to 0x0001, // A: MapMenu_SuspendCommand
            1700 to 0x0010, // RIGHT -> No
            1715 to 0x0020, // LEFT -> Yes
            1730 to 0x0001, // A: confirm TalkChoice
            2010 to 0x0001, // A: dismiss EvtTextShow2(0x8ff)
            2350 to 0x0008, // START: Title -> SaveMenu
            2351 to 0x0008,
        )

        val EXPECTED_CALLS = listOf(
            "MapMenu_SuspendCommand_1_entry 1295",
            "CallSuspendPromptEvent_1_entry 1295",
            "CallSuspendPromptEvent_1_exit 1295",
            "MapMenu_SuspendCommand_1_exit 1295",
            "StartTalkChoice_1_entry 1414",
            "StartTalkChoice_1_exit 1414",
            "MapMenu_SuspendCommand_2_entry 1560",
            "CallSuspendPromptEvent_2_entry 1560",
            "CallSuspendPromptEvent_2_exit 1560",
            "MapMenu_SuspendCommand_2_exit 1560",
            "StartTalkChoice_2_entry 1679",
            "StartTalkChoice_2_exit 1679",
            "WriteSuspendPlayerIdle_1_entry 1735",
            "WriteSuspendSave_1_entry 1735",
            "WriteSuspendSave_1_exit 1738",
            "WriteSuspendPlayerIdle_1_exit 1738",
            "SetNextGameActionId_1_entry 2082",
            "SetNextGameActionId_1_exit 2082",
            "EndBMapMain_1_entry 2097",
            "EndBMapMain_1_exit 2097",
            "GameControl_PostChapterSwitch_1_entry 2099",
            "GameControl_PostChapterSwitch_1_exit 2099",
            "SetNextGameActionId_2_entry 2350",
            "SetNextGameActionId_2_exit 2350",
        )

        val EXPECTED_OVERRUN_STEPS = listOf(
            1485, 1735, 1736, 1737,
            2083, 2084, 2085, 2086, 2087, 2088, 2089, 2090, 2091, 2092, 2093,
            2099, 2101, 2106, 2351,
            2370, 2371, 2372, 2373, 2374, 2375, 2376, 2377, 2378, 2379, 2380, 2381,
            2382, 2383, 2384, 2385, 2386, 2387, 2388, 2389, 2390, 2391, 2397,
        )

        val CANCEL_WINDOW_ROWS = listOf(
            "gProcScr_GameControl <- tree 3 1245-1488",
            "sProc_BMVSync <- tree 0 1245-1488",
            "gProc_BMapMain <- tree 2 1245-1488",
            "gProc_MapTask <- tree 4 1245-1488",
            "gProcScr_PlayerPhase <- gProc_BMapMain 1245-1488",
            "ProcScr_GreenTextColor <- gProcScr_GoalDisplay 1245-1249",
            "gProcScr_GoalDisplay <- tree 3 1245-1249",
            "gProcScr_TerrainDisplay <- tree 3 1245-1249",
            "gProcScr_UnitDisplay_MinimugBox <- tree 3 1245-1249",
            "sProc_MenuItem <- sProc_Menu 1250-1294",
            "sProc_MenuItem <- sProc_Menu 1250-1294",
            "sProc_MenuItem <- sProc_Menu 1250-1294",
            "sProc_MenuItem <- sProc_Menu 1250-1294",
            "sProc_MenuItem <- sProc_Menu 1250-1294",
            "sProc_MenuItem <- sProc_Menu 1250-1294",
            "sProc_Menu <- tree 3 1250-1294",
            "ProcScr_GreenTextColor <- sProc_Menu 1250-1294",
            "ProcScr_StdEventEngine <- tree 3 1295-1485",
            "gProcScr_Talk <- tree 3 1297-1467",
            "gProcScr_TalkSkipListener <- tree 3 1299-1467",
            "ProcScr_TemporaryLock <- gProcScr_Talk 1303-1311",
            "ProcScr_PalFade <- gProcScr_E_FACE 1303-1315",
            "gProcScr_FaceBlink <- gProcScr_E_FACE 1303-1478",
            "gProcScr_0859124C <- gProcScr_E_FACE 1303-1478",
            "gProcScr_E_FACE <- tree 5 1303-1478",
            "gProcScr_TalkBubbleOpen <- tree 3 1313-1324",
            "gProcScr_TalkOpen <- gProcScr_Talk 1313-1325",
            "gProcScr_TalkChoice <- gProcScr_Talk 1414-1465",
            "ProcScr_PalFade <- gProcScr_E_FACE 1470-1478",
            "gUnknown_08591DE8 <- ProcScr_StdEventEngine 1470-1481",
            "gProcScr_FaceEndIn8Frames <- tree 3 1470-1478",
            "gProcScr_TerrainDisplay <- tree 3 1487-1488",
            "gProcScr_UnitDisplay_MinimugBox <- tree 3 1487-1488",
            "gProcScr_GoalDisplay <- tree 3 1487-1488",
            "ProcScr_GreenTextColor <- gProcScr_GoalDisplay 1487-1488",
        )

        val CONFIRM_WINDOW_ROWS = listOf(
            "gProcScr_GameControl <- tree 3 1515-2450",
            "sProc_BMVSync <- tree 0 1515-2096",
            "gProc_BMapMain <- tree 2 1515-2096",
            "gProc_MapTask <- tree 4 1515-2087",
            "gProcScr_PlayerPhase <- gProc_BMapMain 1515-2096",
            "ProcScr_GreenTextColor <- sProc_Menu 1515-1559",
            "sProc_MenuItem <- sProc_Menu 1515-1559",
            "sProc_MenuItem <- sProc_Menu 1515-1559",
            "sProc_MenuItem <- sProc_Menu 1515-1559",
            "sProc_MenuItem <- sProc_Menu 1515-1559",
            "sProc_MenuItem <- sProc_Menu 1515-1559",
            "sProc_MenuItem <- sProc_Menu 1515-1559",
            "sProc_Menu <- tree 3 1515-1559",
            "ProcScr_StdEventEngine <- tree 3 1560-2096",
            "gProcScr_Talk <- tree 3 1562-1732",
            "gProcScr_TalkSkipListener <- tree 3 1564-1732",
            "gProcScr_FaceBlink <- gProcScr_E_FACE 1568-2081",
            "ProcScr_TemporaryLock <- gProcScr_Talk 1568-1576",
            "gProcScr_0859124C <- gProcScr_E_FACE 1568-2081",
            "gProcScr_E_FACE <- tree 5 1568-2081",
            "ProcScr_PalFade <- gProcScr_E_FACE 1568-1580",
            "gProcScr_TalkOpen <- gProcScr_Talk 1578-1590",
            "gProcScr_TalkBubbleOpen <- tree 3 1578-1589",
            "gProcScr_TalkChoice <- gProcScr_Talk 1679-1730",
            "gProcScr_Talk <- tree 3 1739-2013",
            "gProcScr_TalkSkipListener <- tree 3 1741-2013",
            "gProcScr_TalkOpen <- gProcScr_Talk 1745-1757",
            "gProcScr_TalkBubbleOpen <- tree 3 1745-1756",
            "gProcScr_TalkWaitForInput <- gProcScr_Talk 1982-2011",
            "ProcScr_FadeToBlack <- ProcScr_StdEventEngine 2017-2080",
            "gProc_MapTask <- tree 4 2088-2096",
            "gProcScr_TitleScreen <- gProcScr_GameControl 2099-2367",
            "gProcScr_DrawTitleSprites <- gProcScr_TitleScreen 2106-2367",
            "ProcScr_FadeCore <- gProcScr_TitleScreen 2106-2121",
            "ProcScr_FadeCore <- gProcScr_TitleScreen 2351-2366",
            "ProcScr_SaveMenu <- gProcScr_GameControl 2369-2450",
            "sMusicProc2Script <- tree 3 2369-2424",
            "ProcScr_ApProc <- tree 3 2384-2450",
            "ProcScr_savedraw <- ProcScr_SaveMenu 2384-2450",
            "gProcScr_SaveDrawCursor <- ProcScr_savedraw 2384-2450",
            "ProcScr_BmFadeIN <- tree 4 2393-2409",
        )
    }
}
