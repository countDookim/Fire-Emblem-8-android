package fe8.testing

import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Inventory (not a port claim, IS-2i) of the stat-screen help boxes in
 * `ram_trace_prologue_statscreen` (`IS-cap1`):
 * - Window A (`f1565..1781`): Page 0 help navigation on Seth (`gHelpInfo_Ss0Pow` -> `Char` ->
 *   `Class` -> `Res` -> `Status` -> `Affinity` -> `Def`, closed with `B` at `f1775`).
 * - Window B (`f1825..1961`): Page 1 item help navigation on Seth (`ITEM_SWORD_STEEL` ->
 *   `ITEM_LANCE_SILVER` -> `ITEM_VULNERARY`, closed with `B` at `f1955`).
 * - Missing contexts check: enumerates help contexts and branches not exercised by `IS-cap1`
 *   (staff boxes, `Page 2` ranks/supports, `HbRedirect_*` skip arms, `StartItemHelpBox` /
 *   `HbPopulate_AutoItem`, item-list/forecast `IS-help-cap`).
 */
class HelpBoxInventoryTest {
    private val inventory = EnemyPhaseInventoryTest()
    private val ref = ReferenceData.fromEnvironment()

    private fun statScreenRun(): ReferenceData.Run {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val run = ref.run(RUN)
        assumeTrue(run.hasWatch("procs"), "$RUN has no procs watch")
        assumeTrue(run.hasWatch("helpbox"), "$RUN has no helpbox watch")
        assumeTrue(run.hasWatch("statscreen"), "$RUN has no statscreen watch")
        return run
    }

    private fun symbolNames(): Map<Int, String> =
        ProcArrayDump.romNames().also { assumeTrue(it.isNotEmpty(), "decomp nm file not present") }

    @Test
    fun `window A page 0 help procs, calls, gHelpBoxSt, nodes, and display dumps match IS-cap1`() {
        val run = statScreenRun()
        val names = symbolNames()

        assertEquals(
            WINDOW_A_ROWS.sorted(),
            inventory.rows(RUN, 1565, 1781).sorted(),
            "$RUN f1565..f1781",
        )

        val callsFile = File(ref.root, "$RUN/calls.txt")
        assumeTrue(callsFile.isFile, "$RUN has no calls.txt")
        val calls = callsFile.readLines().map { it.trim().split(Regex("\\s+")) }
        val startHelp1 = calls.first { it[0] == "call_StartStatScreenHelp_1_entry" }
        val startMove1 = calls.first { it[0] == "call_StartMovingHelpBox_1_entry" }
        assertEquals(1565, startHelp1[1].toInt())
        assertEquals(0, startHelp1[3].toInt(16)) // STATSCREEN_PAGE_0
        assertEquals(1565, startMove1[1].toInt())
        assertEquals(ADDR_HELP_SS0_POW, startMove1[3].toLong(16).toInt())
        assertEquals(startHelp1[4], startMove1[4]) // parent gProcScr_StatScreen

        // LoadHelpBoxGfx(NULL, -1) and gStatScreen.help assignment run in StartStatScreenHelp.
        val ssHelp1EntryEw = run.region("call_StartStatScreenHelp_1_entry", "ewram")
        val mvHelp1EntryEw = run.region("call_StartMovingHelpBox_1_entry", "ewram")
        assertEquals(0, u32(ssHelp1EntryEw, ADDR_G_HELP_BOX_ST - EWRAM))
        assertEquals(0, u32(ssHelp1EntryEw, ADDR_G_STAT_SCREEN + SS_HELP - EWRAM))
        assertEquals(DEFAULT_HELP_VRAM, u32(mvHelp1EntryEw, ADDR_G_HELP_BOX_ST - EWRAM))
        assertEquals(DEFAULT_OAM2_BASE, u16(mvHelp1EntryEw, ADDR_G_HELP_BOX_ST + 0x30 - EWRAM))
        assertEquals(ADDR_HELP_SS0_POW, u32(mvHelp1EntryEw, ADDR_G_STAT_SCREEN + SS_HELP - EWRAM))

        val procs = run.watch("procs")
        val helpbox = run.watch("helpbox")
        val statscreen = run.watch("statscreen")
        val keys = run.watch("keys")
        val pal = run.watch("pal")
        val oam = run.watch("oam")

        val expectedInputs = mapOf(
            1565 to KEY_R,
            1595 to KEY_LEFT,
            1625 to KEY_DOWN,
            1655 to KEY_RIGHT,
            1685 to KEY_RIGHT,
            1715 to KEY_UP,
            1745 to KEY_LEFT,
            1775 to KEY_B,
        )
        for (step in 1565..1781) {
            val expectedKey = expectedInputs[step] ?: 0
            assertEquals(expectedKey, run.inputs[step - 1], "input f$step")
            if (expectedKey != 0) {
                assertEquals(expectedKey, keys.u16(step, KEYS_NEW), "newKeys f$step")
            }
            val dump = ProcArrayDump.ofWatch(procs, step, names)
            assertNull(dump.find("gProcScr_HelpPromptSpr"), "no HelpPromptSpr at f$step")
        }

        // Before R at f1565: gStatScreen.help is null, gHelpBoxSt is zero.
        assertEquals(0, statscreen.u32(1564, SS_HELP))
        assertEquals(0, helpbox.u32(1564, 0))
        assertEquals(
            0,
            ProcArrayDump.ofWatch(procs, 1564, names).find("gProcScr_StatScreen")!!.u8(0x28),
        )

        // Seven traversed Page 0 nodes: Pow -> Char -> Class -> Res -> Status -> Affinity -> Def.
        val expectedNodes = listOf(
            WindowANode(1566, 1595, ADDR_HELP_SS0_POW, 102, 24, 32, 16, 65, 48, 160, 32, 0x546),
            WindowANode(1596, 1625, ADDR_HELP_CHAR, 65, 48, 160, 32, 8, 104, 144, 32, 0x26F),
            WindowANode(1626, 1655, ADDR_HELP_CLASS, 8, 104, 144, 32, 8, 64, 144, 32, 0x30E),
            WindowANode(1656, 1685, ADDR_HELP_SS0_RES, 8, 64, 144, 32, 68, 64, 144, 32, 0x54C),
            WindowANode(1686, 1715, ADDR_HELP_SS0_STATUS, 68, 64, 144, 32, 142, 64, 80, 32, 0x552),
            WindowANode(
                1716, 1745, ADDR_HELP_SS0_AFFINITY, 142, 64, 80, 32, 88, 112, 144, 32, 0x551,
            ),
            WindowANode(1746, 1775, ADDR_HELP_SS0_DEF, 88, 112, 144, 32, 73, 112, 112, 32, 0x54B),
        )
        for (node in expectedNodes) {
            val openDump = ProcArrayDump.ofWatch(procs, node.openStep, names)
            val hb = openDump.find("gProcScr_HelpBox")!!
            val mv = openDump.find("gProcScr_HelpBoxMoveCtrl")!!
            val intro = openDump.find("ProcScr_HelpBoxIntro")!!
            assertEquals(3, hb.scrCur, "hb scrCur f${node.openStep}")
            assertEquals(4, mv.scrCur, "mv scrCur f${node.openStep}")
            assertEquals(node.infoAddr, hb.u32(HB_INFO), "hb info f${node.openStep}")
            assertEquals(node.infoAddr, mv.u32(HB_INFO), "mv info f${node.openStep}")
            assertEquals(
                listOf(
                    node.xInit, node.yInit, node.xFinal, node.yFinal,
                    node.wInit, node.hInit, node.wFinal, node.hFinal,
                ),
                (0x38..0x46 step 2).map { hb.s16(it) },
                "hb rect f${node.openStep}",
            )
            assertEquals(1, hb.u16(HB_TIMER), "hb timer f${node.openStep}")
            assertEquals(12, hb.u16(HB_TIMER_MAX), "hb timerMax f${node.openStep}")
            assertEquals(node.msgId, hb.u16(HB_MSG_ID), "hb msgId f${node.openStep}")
            assertEquals(0, hb.u16(HB_ITEM), "hb item f${node.openStep}")
            assertEquals(0, hb.u8(HB_NO_HELP_SPRITE), "noHelpSprite f${node.openStep}")
            assertEquals(node.msgId, intro.u32(0x5C), "intro msg f${node.openStep}")
            assertEquals(0, intro.u32(0x58), "intro item f${node.openStep}")

            // Scroll starts 8 frames after open (6 sleep + 2 repeat breaks) at speed=1, chars=1.
            val scrollStart = node.openStep + 8
            val scrollDump = ProcArrayDump.ofWatch(procs, scrollStart, names)
            val scroll = scrollDump.find("gProcScr_HelpBoxTextScroll")!!
            assertEquals(0, scroll.u16(0x5C), "scroll pretextLines f$scrollStart")
            assertEquals(1, scroll.u16(0x60), "scroll speed f$scrollStart")
            assertEquals(1, scroll.u16(0x62), "scroll charsPerStep f$scrollStart")

            val endDump = ProcArrayDump.ofWatch(procs, node.lastStep, names)
            val endHb = endDump.find("gProcScr_HelpBox")!!
            assertEquals(12, endHb.u16(HB_TIMER), "settled timer f${node.lastStep}")
            assertEquals(
                listOf(node.xFinal, node.yFinal, node.wFinal, node.hFinal),
                (0x30..0x36 step 2).map { endHb.s16(it) },
                "settled box f${node.lastStep}",
            )
        }

        // B close at f1775 -> CloseHelpBox at f1776, StatScreen_ResumeFromHelp at f1777.
        assertEquals(
            0,
            ProcArrayDump.ofWatch(procs, 1776, names).find("gProcScr_StatScreen")!!.u8(0x28),
        )
        val hbClose = ProcArrayDump.ofWatch(procs, 1776, names).find("gProcScr_HelpBox")!!
        assertEquals(6, hbClose.scrCur)
        assertEquals(9, hbClose.s16(HB_TIMER))
        assertEquals(
            listOf(102, 88, 32, 16),
            listOf(0x38, 0x3A, 0x40, 0x42).map { hbClose.s16(it) },
        )
        assertEquals(ADDR_HELP_SS0_DEF, statscreen.u32(1777, SS_HELP))
        val ew1781 = run.region("r01781", "ewram")
        assertEquals(ADDR_HELP_SS0_DEF, u32(ew1781, ADDR_S_LAST_HBI - EWRAM))
        assertNull(ProcArrayDump.ofWatch(procs, 1781, names).find("gProcScr_HelpBox"))

        // Display dumps: gHelpBoxSt, Pal_HelpBox in bank 0x15, OAM box+hand, and VRAM frame/text.
        assertEquals(DEFAULT_HELP_VRAM, helpbox.u32(1590, 0))
        assertEquals(0x15, helpbox.u16(1590, 0x14))
        assertEquals(DEFAULT_OAM2_BASE, helpbox.u16(1590, 0x30))
        val palBankBefore = pal.step(1564).copyOfRange(0x15 * 32, 0x16 * 32)
        val palBankAfter = pal.step(1590).copyOfRange(0x15 * 32, 0x16 * 32)
        assertTrue(palBankBefore.all { it.toInt() == 0 })
        assertFalse(palBankAfter.all { it.toInt() == 0 })

        for (fnum in listOf(1590, 1620, 1650, 1680, 1710, 1740, 1770)) {
            assertTrue(countOamBoxObjs(oam.step(fnum)) > 0, "OAM box objs f$fnum")
            assertTrue(hasOamUiHand(oam.step(fnum)), "OAM UiHand f$fnum")
            val vram = run.region("f%05d".format(fnum), "vram")
            assertTrue(hasNonZeroRange(vram, 0x13360, 0xA0), "frame tiles f$fnum")
            assertTrue(hasNonZeroRange(vram, 0x13000, 0x360), "strip0 tiles f$fnum")
        }
    }

    @Test
    fun `window B page 1 item help, weapon labels and stats, and B exit match IS-cap1`() {
        val run = statScreenRun()
        val names = symbolNames()

        assertEquals(
            WINDOW_B_ROWS.sorted(),
            inventory.rows(RUN, 1825, 1961).sorted(),
            "$RUN f1825..f1961",
        )

        val callsFile = File(ref.root, "$RUN/calls.txt")
        assumeTrue(callsFile.isFile, "$RUN has no calls.txt")
        val calls = callsFile.readLines().map { it.trim().split(Regex("\\s+")) }
        val startHelp2 = calls.first { it[0] == "call_StartStatScreenHelp_2_entry" }
        val startMove2 = calls.first { it[0] == "call_StartMovingHelpBox_2_entry" }
        assertEquals(1825, startHelp2[1].toInt())
        assertEquals(1, startHelp2[3].toInt(16)) // STATSCREEN_PAGE_1
        assertEquals(1825, startMove2[1].toInt())
        assertEquals(ADDR_HELP_SS1_ITEM0, startMove2[3].toLong(16).toInt())

        // Seth's Page 1 inventory: ITEM_SWORD_STEEL (0x1E03), ITEM_LANCE_SILVER (0x1417),
        // ITEM_VULNERARY (0x036C), empty slots 3..4 (HbRedirect_SSItem does not skip slots 0..2).
        val statscreen = run.watch("statscreen")
        val ew1825 = run.region("r01825", "ewram")
        val unitAddr = statscreen.u32(1825, SS_UNIT)
        val items = (0 until 5).map { i -> u16(ew1825, unitAddr - EWRAM + UNIT_ITEMS + i * 2) }
        assertEquals(listOf(0x1E03, 0x1417, 0x036C, 0, 0), items)

        val procs = run.watch("procs")
        val helpbox = run.watch("helpbox")
        val keys = run.watch("keys")
        val oam = run.watch("oam")

        val expectedInputs = mapOf(
            1825 to KEY_R,
            1855 to KEY_DOWN,
            1885 to KEY_DOWN,
            1955 to KEY_B,
        )
        for (step in 1825..1961) {
            val expectedKey = expectedInputs[step] ?: 0
            assertEquals(expectedKey, run.inputs[step - 1], "input f$step")
            if (expectedKey != 0) {
                assertEquals(expectedKey, keys.u16(step, KEYS_NEW), "newKeys f$step")
            }
        }

        // Item 0: ITEM_SWORD_STEEL (weapon, HB_EXTINFO_WEAPON -> pretextLines = 2).
        // Item 1: ITEM_LANCE_SILVER (weapon, HB_EXTINFO_WEAPON -> pretextLines = 2).
        // Item 2: ITEM_VULNERARY (consumable, HB_EXTINFO_NONE -> pretextLines = 0).
        val expectedItems = listOf(
            WindowBItem(1826, 1855, 1836, ADDR_HELP_SS1_ITEM0, 0x1E03, 0x406, 70, 48, 144, 32, 2),
            WindowBItem(1856, 1885, 1866, ADDR_HELP_SS1_ITEM1, 0x1417, 0x41C, 70, 64, 144, 32, 2),
            WindowBItem(1886, 1955, 1947, ADDR_HELP_SS1_ITEM2, 0x036C, 0x494, 72, 80, 128, 32, 0),
        )
        for (itemStep in expectedItems) {
            val openDump = ProcArrayDump.ofWatch(procs, itemStep.openStep, names)
            val hb = openDump.find("gProcScr_HelpBox")!!
            val intro = openDump.find("ProcScr_HelpBoxIntro")!!
            assertEquals(itemStep.infoAddr, hb.u32(HB_INFO), "hb info f${itemStep.openStep}")
            assertEquals(itemStep.itemWord, hb.u16(HB_ITEM), "hb item f${itemStep.openStep}")
            assertEquals(itemStep.msgId, hb.u16(HB_MSG_ID), "hb msg f${itemStep.openStep}")
            assertEquals(
                listOf(itemStep.xFinal, itemStep.yFinal, itemStep.wFinal, itemStep.hFinal),
                listOf(0x3C, 0x3E, 0x44, 0x46).map { hb.s16(it) },
                "hb final rect f${itemStep.openStep}",
            )
            assertEquals(itemStep.itemWord, intro.u32(0x58), "intro item f${itemStep.openStep}")
            assertEquals(itemStep.msgId, intro.u32(0x5C), "intro msg f${itemStep.openStep}")

            // HelpBoxSetupstringLines runs at openStep + 6, HelpBoxDrawstring at openStep + 7,
            // HelpBoxIntroDrawTexts starts scroll at openStep + 8.
            val setupStep = itemStep.openStep + 6
            val drawStep = itemStep.openStep + 7
            val scrollStep = itemStep.openStep + 8
            val setupDump = ProcArrayDump.ofWatch(procs, setupStep, names)
            val introSetup = setupDump.find("ProcScr_HelpBoxIntro")!!
            assertEquals(itemStep.pretextLines, introSetup.u16(0x64), "pretextLines f$setupStep")
            assertNotEquals(
                1,
                introSetup.u16(0x64),
                "DrawHelpBoxStaffLabels did not run f$setupStep",
            )

            if (itemStep.pretextLines == 2) {
                // DrawHelpBoxWeaponLabels writes color 8; DrawHelpBoxWeaponStats writes color 7.
                assertEquals(
                    8,
                    helpbox.u8(setupStep, HBST_TEXT0 + TEXT_COLOR),
                    "weapon label color0 f$setupStep",
                )
                assertEquals(
                    8,
                    helpbox.u8(setupStep, HBST_TEXT1 + TEXT_COLOR),
                    "weapon label color1 f$setupStep",
                )
                assertEquals(
                    7,
                    helpbox.u8(drawStep, HBST_TEXT0 + TEXT_COLOR),
                    "weapon stat color0 f$drawStep",
                )
                assertEquals(
                    7,
                    helpbox.u8(drawStep, HBST_TEXT1 + TEXT_COLOR),
                    "weapon stat color1 f$drawStep",
                )
                assertEquals(
                    113,
                    helpbox.u8(drawStep, HBST_TEXT0 + TEXT_X),
                    "weapon stat x0 f$drawStep",
                )
                assertEquals(
                    136,
                    helpbox.u8(drawStep, HBST_TEXT1 + TEXT_X),
                    "weapon stat x1 f$drawStep",
                )
            }

            val scrollDump = ProcArrayDump.ofWatch(procs, scrollStep, names)
            val scroll = scrollDump.find("gProcScr_HelpBoxTextScroll")!!
            assertEquals(
                itemStep.pretextLines,
                scroll.u16(0x5C),
                "scroll pretextLines f$scrollStep",
            )
            val activeDump = ProcArrayDump.ofWatch(procs, itemStep.scrollLastStep, names)
            assertNotNull(
                activeDump.find("gProcScr_HelpBoxTextScroll"),
                "scroll active f${itemStep.scrollLastStep}",
            )
            val endedDump = ProcArrayDump.ofWatch(procs, itemStep.scrollLastStep + 1, names)
            assertNull(
                endedDump.find("gProcScr_HelpBoxTextScroll"),
                "scroll ended f${itemStep.scrollLastStep + 1}",
            )
            val endDump = ProcArrayDump.ofWatch(procs, itemStep.lastStep, names)
            val endHb = endDump.find("gProcScr_HelpBox")!!
            assertEquals(12, endHb.u16(HB_TIMER), "settled timer f${itemStep.lastStep}")
            assertEquals(
                listOf(itemStep.xFinal, itemStep.yFinal, itemStep.wFinal, itemStep.hFinal),
                (0x30..0x36 step 2).map { endHb.s16(it) },
                "settled box f${itemStep.lastStep}",
            )
        }

        // B close at f1955 -> CloseHelpBox at f1956, ResumeFromHelp at f1957, LEFT at f1975.
        val hbClose = ProcArrayDump.ofWatch(procs, 1956, names).find("gProcScr_HelpBox")!!
        assertEquals(6, hbClose.scrCur)
        assertEquals(
            listOf(104, 56, 32, 16),
            listOf(0x38, 0x3A, 0x40, 0x42).map { hbClose.s16(it) },
        )
        assertEquals(ADDR_HELP_SS1_ITEM2, statscreen.u32(1957, SS_HELP))
        val ew1961 = run.region("r01961", "ewram")
        assertEquals(ADDR_HELP_SS1_ITEM2, u32(ew1961, ADDR_S_LAST_HBI - EWRAM))
        assertNull(ProcArrayDump.ofWatch(procs, 1961, names).find("gProcScr_HelpBox"))
        assertEquals(0, statscreen.u32(1975, SS_HELP))

        for (fnum in listOf(1850, 1880, 1950)) {
            assertTrue(countOamBoxObjs(oam.step(fnum)) > 0, "OAM box objs f$fnum")
            assertTrue(hasOamUiHand(oam.step(fnum)), "OAM UiHand f$fnum")
            val vram = run.region("f%05d".format(fnum), "vram")
            assertTrue(hasNonZeroRange(vram, 0x13000, 0x360), "strip0 tiles f$fnum")
            assertTrue(hasNonZeroRange(vram, 0x13800, 0x360), "strip1 tiles f$fnum")
            assertTrue(hasNonZeroRange(vram, 0x14000, 0x360), "strip2 tiles f$fnum")
        }
    }

    @Test
    fun `missing help contexts and unexercised branches in IS-cap1 are documented`() {
        val run = statScreenRun()
        val names = symbolNames()
        val procs = run.watch("procs")
        val statscreen = run.watch("statscreen")

        // 1. No StartStatScreenHelp on Page 2 or on Enemy Soldier 1 (f2085..2147).
        for (step in 2085..2147) {
            val dump = ProcArrayDump.ofWatch(procs, step, names)
            assertNull(dump.find("gProcScr_HelpBoxMoveCtrl"), "no enemy help move ctrl f$step")
            assertNull(dump.find("gProcScr_HelpBox"), "no enemy help box f$step")
        }
        assertEquals(0, statscreen.u32(2085, SS_HELP))

        // 2. Page 2 (gHelpInfo_Ss2Rank0 / HbPopulate_SSWExp / HbRedirect_SSSupports) never opened.
        // 3. Re-opening help on the same page with gStatScreen.help != NULL never exercised.
        // 4. Staff help (HB_EXTINFO_STAFF / DrawHelpBoxStaffLabels), IA_LOCK_3, and weapon
        //    GetStringTextLen > 8 (+0x20 height) never exercised (Seth carries ITEM_SWORD_STEEL,
        //    ITEM_LANCE_SILVER, and ITEM_VULNERARY).
        // 5. HbRedirect_SSItem empty-slot skip, TryRelocateHbRight Ss1CharName empty-items[0]
        //    guard, and null-adj D-pad presses never exercised.
        // 6. HbPopulate_SSPower magic branch, HbPopulate_SSStatus non-normal statuses, and
        //    HbPopulate_SSCharacter zero-descTextId fallback never exercised.
        // 7. StartHelpBox, StartItemHelpBox (HbPopulate_AutoItem), EndHelpBox,
        //    StartMovingHelpBoxExt (non-zero sHbOrigin), and item-list/forecast callers belong
        //    to IS-help-cap (not in IS-cap1).
        val calls = File(ref.root, "$RUN/calls.txt").readLines()
        assertEquals(
            2,
            calls.count { it.startsWith("call_StartStatScreenHelp_") && it.contains("_entry ") },
            "only 2 StartStatScreenHelp calls in IS-cap1",
        )
        assertEquals(
            2,
            calls.count { it.startsWith("call_StartMovingHelpBox_") && it.contains("_entry ") },
            "only 2 StartMovingHelpBox calls in IS-cap1",
        )
    }

    private data class WindowANode(
        val openStep: Int,
        val lastStep: Int,
        val infoAddr: Int,
        val xInit: Int,
        val yInit: Int,
        val wInit: Int,
        val hInit: Int,
        val xFinal: Int,
        val yFinal: Int,
        val wFinal: Int,
        val hFinal: Int,
        val msgId: Int,
    )

    private data class WindowBItem(
        val openStep: Int,
        val lastStep: Int,
        val scrollLastStep: Int,
        val infoAddr: Int,
        val itemWord: Int,
        val msgId: Int,
        val xFinal: Int,
        val yFinal: Int,
        val wFinal: Int,
        val hFinal: Int,
        val pretextLines: Int,
    )

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"
        const val EWRAM = GbaMem.EWRAM

        const val KEY_B = 0x0002
        const val KEY_RIGHT = 0x0010
        const val KEY_LEFT = 0x0020
        const val KEY_UP = 0x0040
        const val KEY_DOWN = 0x0080
        const val KEY_R = 0x0100

        const val KEYS_NEW = 0x04

        const val ADDR_G_STAT_SCREEN = 0x02003BFC
        const val ADDR_S_LAST_HBI = 0x0203E784
        const val ADDR_G_HELP_BOX_ST = 0x0203E794

        const val SS_UNIT = 0x0C
        const val SS_HELP = 0x14
        const val UNIT_ITEMS = 0x1E

        const val DEFAULT_HELP_VRAM = 0x06013000
        const val DEFAULT_OAM2_BASE = 0x5180

        const val HB_INFO = 0x2C
        const val HB_TIMER = 0x48
        const val HB_TIMER_MAX = 0x4A
        const val HB_MSG_ID = 0x4C
        const val HB_ITEM = 0x4E
        const val HB_NO_HELP_SPRITE = 0x52

        const val HBST_TEXT0 = 0x18
        const val HBST_TEXT1 = 0x20
        const val TEXT_X = 0x02
        const val TEXT_COLOR = 0x03

        const val ADDR_HELP_CHAR = 0x08A00B38
        const val ADDR_HELP_CLASS = 0x08A00B54
        const val ADDR_HELP_SS0_POW = 0x08A00BC4
        const val ADDR_HELP_SS0_DEF = 0x08A00C34
        const val ADDR_HELP_SS0_RES = 0x08A00C50
        const val ADDR_HELP_SS0_AFFINITY = 0x08A00CDC
        const val ADDR_HELP_SS0_STATUS = 0x08A00CF8
        const val ADDR_HELP_SS1_ITEM0 = 0x08A00DA0
        const val ADDR_HELP_SS1_ITEM1 = 0x08A00DBC
        const val ADDR_HELP_SS1_ITEM2 = 0x08A00DD8

        fun u8(buf: ByteArray, off: Int): Int = buf[off].toInt() and 0xFF
        fun u16(buf: ByteArray, off: Int): Int = u8(buf, off) or (u8(buf, off + 1) shl 8)
        fun u32(buf: ByteArray, off: Int): Int = u16(buf, off) or (u16(buf, off + 2) shl 16)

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

        fun hasOamUiHand(oam: ByteArray): Boolean {
            for (i in 0 until 128) {
                val a0 = u16(oam, i * 8)
                if ((a0 and 0x0300) == 0x0200) continue
                val a1 = u16(oam, i * 8 + 2)
                val a2 = u16(oam, i * 8 + 4)
                if (a2 == 0 && (a1 and 0xC000) == 0x4000) return true
            }
            return false
        }

        fun hasNonZeroRange(buf: ByteArray, offset: Int, length: Int): Boolean =
            (offset until offset + length).any { buf[it].toInt() != 0 }

        val WINDOW_A_ROWS = listOf(
            "gProcScr_GameControl <- tree 3 1565-1781",
            "sProc_BMVSync <- tree 0 1565-1781",
            "gProc_BMapMain <- tree 2 1565-1781",
            "gProc_MapTask <- tree 4 1565-1781",
            "gProcScr_PlayerPhase <- gProc_BMapMain 1565-1781",
            "ProcScr_GreenTextColor <- gProcScr_StatScreen 1565-1781",
            "gProcScr_StatScreen <- gProcScr_PlayerPhase 1565-1781",
            "ProcScr_Mu <- tree 5 1565-1781",
            "gProcScr_SSGlowyBlendCtrl <- tree 3 1565-1781",
            "gProcScr_SSPageNameCtrl <- gProcScr_StatScreen 1565-1781",
            "gProcScr_SSPageNumCtrl <- gProcScr_StatScreen 1565-1781",
            "gProcScr_SSBgOffsetCtrl <- gProcScr_StatScreen 1565-1781",
            "gProcScr_HelpBoxMoveCtrl <- gProcScr_StatScreen 1565-1775",
            "gProcScr_HelpBox <- tree 3 1566-1780",
            "ProcScr_HelpBoxIntro <- tree 3 1566-1573",
            "gProcScr_HelpBoxTextScroll <- tree 3 1574-1595",
            "ProcScr_HelpBoxIntro <- tree 3 1596-1603",
            "gProcScr_HelpBoxTextScroll <- tree 3 1604-1625",
            "ProcScr_HelpBoxIntro <- tree 3 1626-1633",
            "gProcScr_HelpBoxTextScroll <- tree 3 1634-1655",
            "ProcScr_HelpBoxIntro <- tree 3 1656-1663",
            "gProcScr_HelpBoxTextScroll <- tree 3 1664-1685",
            "ProcScr_HelpBoxIntro <- tree 3 1686-1693",
            "gProcScr_HelpBoxTextScroll <- tree 3 1694-1715",
            "ProcScr_HelpBoxIntro <- tree 3 1716-1723",
            "gProcScr_HelpBoxTextScroll <- tree 3 1724-1745",
            "ProcScr_HelpBoxIntro <- tree 3 1746-1753",
            "gProcScr_HelpBoxTextScroll <- tree 3 1754-1775",
        )

        val WINDOW_B_ROWS = listOf(
            "gProcScr_GameControl <- tree 3 1825-1961",
            "sProc_BMVSync <- tree 0 1825-1961",
            "gProc_BMapMain <- tree 2 1825-1961",
            "gProc_MapTask <- tree 4 1825-1961",
            "gProcScr_PlayerPhase <- gProc_BMapMain 1825-1961",
            "ProcScr_GreenTextColor <- gProcScr_StatScreen 1825-1961",
            "gProcScr_StatScreen <- gProcScr_PlayerPhase 1825-1961",
            "ProcScr_Mu <- tree 5 1825-1961",
            "gProcScr_SSGlowyBlendCtrl <- tree 3 1825-1961",
            "gProcScr_SSPageNameCtrl <- gProcScr_StatScreen 1825-1961",
            "gProcScr_SSPageNumCtrl <- gProcScr_StatScreen 1825-1961",
            "gProcScr_SSBgOffsetCtrl <- gProcScr_StatScreen 1825-1961",
            "gProcScr_HelpBoxMoveCtrl <- gProcScr_StatScreen 1825-1955",
            "gProcScr_HelpBox <- tree 3 1826-1960",
            "ProcScr_HelpBoxIntro <- tree 3 1826-1833",
            "gProcScr_HelpBoxTextScroll <- tree 3 1834-1836",
            "ProcScr_HelpBoxIntro <- tree 3 1856-1863",
            "gProcScr_HelpBoxTextScroll <- tree 3 1864-1866",
            "ProcScr_HelpBoxIntro <- tree 3 1886-1893",
            "gProcScr_HelpBoxTextScroll <- tree 3 1894-1947",
        )
    }
}
