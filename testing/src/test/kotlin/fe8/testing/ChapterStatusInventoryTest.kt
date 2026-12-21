package fe8.testing

import gba.testkit.ReferenceData
import gba.testkit.WatchTrace
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * Inventory (not a port claim, IS-6i) of `gProcScr_ChapterStatusScreen` in
 * `ram_trace_prologue_status` (`IS-status-cap`, `prologue.sav`, `2000f`):
 * - Entry (`f1248..1305`): `A` (`f1250`, `gMapMenuDef` opens with 6 items), `DOWN` (`f1260`,
 *   cursor `0 -> 1`), `A` (`f1270`, `MapMenu_StatusCommand` -> `StartChapterStatusScreen(NULL)` ->
 *   `gProcScr_ChapterStatusScreen` -> `ProcScr_FadeToBlack` `f1270..1274` -> `BMapDispSuspend`
 *   `f1277` -> `ChapterStatus_Init` `f1277..1281` -> `ChapterStatus_DrawText` `f1281..1282` ->
 *   `ChapterStatus_ShowAllLayers` + `StatusScreenSpriteDraw_Init` `f1282` -> Blue Eirika `f1305`).
 * - Objective text, values & display (`f1281..1305`): `SplitObjectiveTextOnNewline` (single-line
 *   `numObjectiveTextLines = 1`), `DrawChapterStatusTextForUnit`, `DrawChapterStatusStatValues`,
 *   `gChapterStatusText[2]` (`chapstattext`), `BG0`/`BG1`/`BG2`/`BG3` tilemaps, palettes, LCD.
 * - Faction toggle & sprites (`f1310..1345`): `RIGHT` `f1310` (`unitIndex 0 -> 1`, Red boss
 *   O'Neill settled `f1325`), `LEFT` `f1330` (`unitIndex 1 -> 0`, Blue Eirika settled `f1345`),
 *   `ProcScr_StatusScreenSpriteDraw`, `UpdateStatusFactionSelectorGlow`, `UpdateUnitSpritePal`,
 *   and OAM sprites.
 * - Help box (`f1350..1810`): `R` `f1350` (`StartChapterStatusHelpBox`, `LoadHelpBoxGfx(0x280, 6)`
 *   + `StartMovingHelpBox(&sHelpInfo_ChapterStatus_AllyUnits)`) traversing all 7
 *   `sHelpInfo_ChapterStatus_*` nodes (`AllyUnits` -> `EnemyUnits` -> `Goal` -> `TurnCount` ->
 *   `Funds` -> `TimePlayed` -> `Leader`), `helpboxst`, and `B` `f1785` close to idle `f1810`.
 * - Exits (`f1815..2000`): `B` `f1815` (`sub_8013F58` `f1816..1823` -> `ChapterStatus_OnEnd`
 *   `f1825`, `focusUnitOnExit = 0` -> `ChapterStatus_FocusLeaderUnit` `f1838` no-op -> map idle
 *   `(5, 5)` `f1850`); reopen `A`/`DOWN`/`A` `f1855..1875` -> `RIGHT` `f1915` -> `A` `f1935`
 *   (`SetLastStatScreenUid(0x81)`, `focusUnitOnExit = 1` -> `ChapterStatus_OnEnd` `f1945` ->
 *   `ChapterStatus_FocusLeaderUnit` `f1957` -> `gProcScr_ADJUSTSFROMXI` -> cursor `(10, 8)`
 *   `f2000`).
 * - All 30 `calls.txt` records.
 */
class ChapterStatusInventoryTest {
    private val inventory = EnemyPhaseInventoryTest()
    private val ref = ReferenceData.fromEnvironment()

    private fun openRun(): ReferenceData.Run {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val run = ref.run(RUN)
        for (watchName in REQUIRED_WATCHES) {
            assumeTrue(run.hasWatch(watchName), "$RUN has no $watchName watch")
        }
        return run
    }

    private val names: Map<Int, String> by lazy {
        ProcArrayDump.romNames().also { assumeTrue(it.isNotEmpty(), "decomp nm file not present") }
    }

    private fun dump(procs: WatchTrace, step: Int) = ProcArrayDump.ofWatch(procs, step, names)

    private fun readCalls(): List<List<String>> {
        val callsFile = File(ref.root, "$RUN/calls.txt")
        assumeTrue(callsFile.isFile, "$RUN has no calls.txt")
        return callsFile
            .readLines()
            .filter { it.isNotBlank() }
            .map { it.trim().split(Regex("\\s+")) }
    }

    @Test
    @Timeout(300)
    fun `proc lifetimes across f1245 to f2000 match the procs watch`() {
        assertEquals(
            STATUS_PROC_ROWS.sorted(),
            inventory.rows(RUN, FIRST_STEP, LAST_STEP).sorted(),
            "$RUN f$FIRST_STEP..f$LAST_STEP",
        )
    }

    @Test
    @Timeout(300)
    fun `calls log, key inputs, dumps, and overrun steps match IS-status-cap`() {
        val run = openRun()
        val calls = readCalls()
        assertEquals(30, calls.size)

        val actualSummary = calls.map { "${it[0].removePrefix("call_")} ${it[1]}" }
        assertEquals(EXPECTED_CALLS, actualSummary)

        // MapMenu_StatusCommand returns MENU_ACT_SKIPCURSOR|END|SND6A|CLEAR = 0x17;
        // StartChapterStatusScreen receives parent = NULL (0).
        for (idx in 1..2) {
            val cmdExit = calls.first { it[0] == "call_MapMenu_StatusCommand_${idx}_exit" }
            assertEquals(0x17, cmdExit[3].toInt(16), "MapMenu_StatusCommand_$idx return")
            val startEntry = calls.first { it[0] == "call_StartChapterStatusScreen_${idx}_entry" }
            assertEquals(0, startEntry[3].toInt(16), "StartChapterStatusScreen_$idx parent")
        }

        // Inputs match scripted single-frame holds across f1245..2000.
        val observedInputs = (FIRST_STEP..LAST_STEP).mapNotNull { step ->
            val key = run.inputs[step - 1]
            if (key != 0) step to key else null
        }
        assertEquals(EXPECTED_INPUTS, observedInputs)

        // Full and compact dumps match manifest.txt.
        val fullFrames = run.dumps.entries.filter { it.key.startsWith("f") }.map { it.value }
        val ramFrames = run.dumps.entries.filter { it.key.startsWith("r") }.map { it.value }
        assertEquals(EXPECTED_FULL_DUMP_FRAMES, fullFrames)
        assertEquals(71, ramFrames.size)
        for (frame in EXPECTED_FULL_DUMP_FRAMES) {
            val stem = "f%05d".format(frame)
            for (ext in listOf("vram.bin", "pal.bin", "oam.bin", "frame.rgb")) {
                assertTrue(File(ref.root, "$RUN/$stem.$ext").isFile, "missing $stem.$ext")
            }
        }

        // gBmSt VBlank overrun steps observed in the trace.
        val bmSt = run.watch("gbmst")
        val actualOverruns = (FIRST_STEP..LAST_STEP).filter { bmSt.u8(it, 0) == 0 }
        assertEquals(EXPECTED_OVERRUN_STEPS, actualOverruns)
    }

    @Test
    @Timeout(300)
    fun `entry, objective text, values, and display match traces`() {
        val run = openRun()
        val procs = run.watch("procs")
        val bmSt = run.watch("gbmst")
        val playSt = run.watch("gplayst")
        val displayIo = run.watch("displayio")
        val chapStatText = run.watch("chapstattext")
        val pal = run.watch("pal")

        // 1) Map menu (f1248..1270): A opens gMapMenuDef (6 items); DOWN moves to Status (index 1);
        // A invokes MapMenu_StatusCommand -> StartChapterStatusScreen(NULL).
        assertEquals(16, dump(procs, 1248).find("gProcScr_PlayerPhase")!!.scrCur)
        val menu1250 = dump(procs, 1250).find("sProc_Menu")!!
        assertEquals(ADDR_G_MAP_MENU_DEF, menu1250.u32(MENU_DEF))
        assertEquals(6, menu1250.u8(MENU_COUNT))
        assertEquals(0, menu1250.u8(MENU_ITEM_CUR))
        assertEquals(1, dump(procs, 1260).find("sProc_Menu")!!.u8(MENU_ITEM_CUR))

        // FadeToBlack f1270..1274 -> BMapDispSuspend (sema 0 -> 1 at f1277) -> ChapterStatus_Init
        // f1277..1281 -> ChapterStatus_DrawText f1281..1282 -> StatusScreenSpriteDraw_Init f1282.
        assertNotNull(dump(procs, 1270).find("ProcScr_FadeToBlack"))
        assertEquals(0x10, displayIo.u16(1275, IO_BLDY))
        assertEquals(0, bmSt.u8(1276, BM_GFX_SEMAPHORE))
        assertEquals(1, bmSt.u8(1277, BM_GFX_SEMAPHORE))
        assertEquals(5, dump(procs, 1277).find("gProcScr_ChapterStatusScreen")!!.scrCur)
        assertEquals(6, dump(procs, 1281).find("gProcScr_ChapterStatusScreen")!!.scrCur)
        assertEquals(9, dump(procs, 1282).find("gProcScr_ChapterStatusScreen")!!.scrCur)
        assertNotNull(dump(procs, 1281).find("ProcScr_SlidingWallBg"))
        assertNotNull(dump(procs, 1281).find("gProcScr_HelpPromptSpr"))
        assertNotNull(dump(procs, 1281).find("ProcScr_StatusScreenSpriteDraw"))

        // ChapterStatusProc fields at f1305: Eirika (0x0202BE94) & O'Neill (0x0202CFBC, uid 0x81).
        val cs1305 = dump(procs, 1305).find("gProcScr_ChapterStatusScreen")!!
        assertEquals(9, cs1305.scrCur)
        assertEquals(0, cs1305.u8(CS_RESTORE_STATE))
        assertEquals(0, cs1305.u8(CS_FOCUS_ON_EXIT))
        assertEquals(0, cs1305.u8(CS_TIMES_COMPLETED))
        assertEquals(1, cs1305.u8(CS_NUM_OBJ_LINES))
        assertEquals(0, cs1305.u8(CS_UNIT_INDEX))
        assertEquals(0, cs1305.u8(CS_UNIT_INDEX_PREV))
        assertEquals(2, cs1305.u8(CS_NUM_ALLY))
        assertEquals(3, cs1305.u8(CS_NUM_ENEMY))
        assertEquals(ADDR_UNIT_EIRIKA, cs1305.u32(CS_UNIT_0))
        assertEquals(ADDR_UNIT_ONEILL, cs1305.u32(CS_UNIT_1))
        assertEquals(0, cs1305.u8(CS_HELP_ACTIVE))
        assertEquals(0, cs1305.u8(CS_FROM_PREP))
        assertEquals(24, cs1305.u8(CS_TIMER))

        // Boss & faction counts in EWRAM at f1305 (Eirika + Seth = 2; O'Neill + 2 Fighters = 3).
        val ew1305 = run.region("f01305", "ewram")
        assertEquals(0x02, unitUid(ew1305, ADDR_UNIT_EIRIKA))
        assertEquals(1, unitLevel(ew1305, ADDR_UNIT_EIRIKA))
        assertEquals(16 to 16, unitHp(ew1305, ADDR_UNIT_EIRIKA))
        assertEquals(0x81, unitUid(ew1305, ADDR_UNIT_ONEILL))
        assertEquals(10 to 8, unitPos(ew1305, ADDR_UNIT_ONEILL))
        assertEquals(4, unitLevel(ew1305, ADDR_UNIT_ONEILL))
        assertEquals(23 to 23, unitHp(ew1305, ADDR_UNIT_ONEILL))
        assertEquals(0, playSt.u8(1305, PLAYST_CHAPTER_IDX))
        assertEquals(1, playSt.u16(1305, PLAYST_TURN_NUM))
        assertEquals(0, playSt.u32(1305, PLAYST_GOLD))

        // 2) gChapterStatusText[2] (chapstattext): single-line objective (x = 75, chr = 0).
        assertEquals(0x0000, chapStatText.u16(1305, 0))
        assertEquals(75, chapStatText.u8(1305, 2))
        assertEquals(12, chapStatText.u8(1305, 4))
        assertEquals(0x000C, chapStatText.u16(1305, 8))
        assertEquals(0, chapStatText.u8(1305, 10))

        // gStatusScreenSt (0x02004BBC): th.x = 184, font.vramDest = 0x06017800.
        assertEquals(184, ew1305[ADDR_G_STATUS_SCREEN_ST - EWRAM_BASE + 2].toInt() and 0xFF)
        assertEquals(0x06017800, u32(ew1305, ADDR_G_STATUS_SCREEN_ST - EWRAM_BASE + 8))

        // Display IO at f1305: DISPCNT = 0x3F00, BG offsets, WIN0 (0..240, 40..72), blend, BG3HOFS.
        assertEquals(0x3F00, displayIo.u16(1305, IO_DISPCNT))
        assertEquals(510, displayIo.u16(1305, IO_BG0HOFS))
        assertEquals(508, displayIo.u16(1305, IO_BG0VOFS))
        assertEquals(0, displayIo.u16(1305, IO_BG1HOFS))
        assertEquals(510, displayIo.u16(1305, IO_BG1VOFS))
        assertEquals(0, displayIo.u16(1305, IO_BG2HOFS))
        assertEquals(476, displayIo.u16(1305, IO_BG2VOFS))
        assertEquals(6, displayIo.u16(1305, IO_BG3HOFS))
        assertEquals(0x00F0, displayIo.u16(1305, IO_WIN0H))
        assertEquals(0x2848, displayIo.u16(1305, IO_WIN0V))
        assertEquals(0x203F, displayIo.u16(1305, IO_WININ))
        assertEquals(0x203D, displayIo.u16(1305, IO_WINOUT))
        assertEquals(0x0844, displayIo.u16(1305, IO_BLDCNT))
        assertEquals(0x030D, displayIo.u16(1305, IO_BLDALPHA))

        // BG0 tiles at f1305: objective (1..12, 11), turn (12, 14), gold (11..12, 16),
        // LV (17..18, 9), HP (17..18, 11), mini-portrait (25..28, 9..12), PutTime (21..27, 16).
        assertEquals(0x0080, bgTile(ew1305, ADDR_G_BG0_TILEMAP, 1, 11))
        assertEquals(0x0096, bgTile(ew1305, ADDR_G_BG0_TILEMAP, 12, 11))
        assertEquals(0x00B4, bgTile(ew1305, ADDR_G_BG0_TILEMAP, 12, 14))
        assertEquals(0x00B6, bgTile(ew1305, ADDR_G_BG0_TILEMAP, 11, 16))
        assertEquals(0x00B8, bgTile(ew1305, ADDR_G_BG0_TILEMAP, 12, 16))
        assertEquals(0x00BA, bgTile(ew1305, ADDR_G_BG0_TILEMAP, 17, 9))
        assertEquals(0x00BC, bgTile(ew1305, ADDR_G_BG0_TILEMAP, 18, 9))
        assertEquals(0x00BE, bgTile(ew1305, ADDR_G_BG0_TILEMAP, 17, 11))
        assertEquals(0x00C0, bgTile(ew1305, ADDR_G_BG0_TILEMAP, 18, 11))
        assertEquals(0x4280, bgTile(ew1305, ADDR_G_BG0_TILEMAP, 25, 9))
        assertEquals(0x428F, bgTile(ew1305, ADDR_G_BG0_TILEMAP, 28, 12))
        assertEquals(0x00C8, bgTile(ew1305, ADDR_G_BG0_TILEMAP, 22, 16))
        assertEquals(0x00C8, bgTile(ew1305, ADDR_G_BG0_TILEMAP, 25, 16))

        // BG1 counts: ally at (4, 5) and enemy at (11, 5); BG2 TSA (pal 1) and BG3 mural (pal 14).
        assertEquals(0x00B0, bgTile(ew1305, ADDR_G_BG1_TILEMAP, 4, 5))
        assertEquals(0x00B2, bgTile(ew1305, ADDR_G_BG1_TILEMAP, 11, 5))
        assertEquals(0x1061, bgTile(ew1305, ADDR_G_BG2_TILEMAP, 0, 0))
        assertEquals(0xE000, bgTile(ew1305, ADDR_G_BG3_TILEMAP, 0, 0))

        // Palettes populated on entry (BG 1, BG 14, OBJ 3/4/8/9/10/12/13).
        assertEquals(0x7FFF, pal.u16(1305, (1 * 16 + 1) * 2))
        assertEquals(0x358D, pal.u16(1305, (14 * 16 + 1) * 2))
        assertEquals(0x7FFE, pal.u16(1305, (19 * 16 + 1) * 2))
        assertEquals(0x7FFF, pal.u16(1305, (20 * 16 + 1) * 2))
        assertEquals(0x677D, pal.u16(1305, (24 * 16 + 1) * 2))
        assertEquals(0x14C7, pal.u16(1305, (25 * 16 + 1) * 2))
        assertEquals(0x7FFF, pal.u16(1305, (26 * 16 + 2) * 2))
    }

    @Test
    @Timeout(300)
    fun `faction toggle, selector glow, unit sprites, and help box match traces`() {
        val run = openRun()
        val procs = run.watch("procs")
        val oam = run.watch("oam")
        val pal = run.watch("pal")
        val helpBoxSt = run.watch("helpboxst")

        // 1) Faction toggle RIGHT f1310 (0 -> 1, f1325) and LEFT f1330 (1 -> 0, f1345).
        val cs1310 = dump(procs, 1310).find("gProcScr_ChapterStatusScreen")!!
        assertEquals(1, cs1310.u8(CS_UNIT_INDEX))
        assertEquals(1, cs1310.u8(CS_UNIT_INDEX_PREV))
        assertEquals(0, cs1310.u8(CS_TIMER))
        assertEquals(0x7FFF, pal.u16(1283, 0x17E * 2))
        assertEquals(0x14A5, pal.u16(1310, 0x17E * 2))
        assertEquals(0x7FFF, pal.u16(1312, 0x17E * 2))
        assertEquals(0x4E73, pal.u16(1325, 0x17E * 2))

        val cs1330 = dump(procs, 1330).find("gProcScr_ChapterStatusScreen")!!
        assertEquals(0, cs1330.u8(CS_UNIT_INDEX))
        assertEquals(0, cs1330.u8(CS_UNIT_INDEX_PREV))
        assertEquals(0, cs1330.u8(CS_TIMER))
        assertEquals(0x7FFF, pal.u16(1332, 0x17E * 2))
        assertEquals(0x4E73, pal.u16(1345, 0x17E * 2))

        // OAM at f1305 (Eirika): HelpPromptSpr, Eirika (16x16 chr=0x15E pal=12), unit text strips
        // (0x3C0..0x3D8 pal=10), labels (0x343..0x35E pal=4), FactionSelector at x=0 (pal=7),
        // ChapterName (0x380..0x394 pal=3), ChapterBanner (0x180..0x190 pal=8), Playtime (pal=9).
        val objs1305 = activeOam(oam, 1305)
        assertTrue(objs1305.any { it.x == 200 && it.y == 18 && it.chr == 0x00B && it.pal == 2 })
        assertTrue(objs1305.any { it.x == 136 && it.y == 61 && it.chr == 0x15E && it.pal == 12 })
        assertTrue(objs1305.any { it.x == 160 && it.y == 60 && it.chr == 0x3C0 && it.pal == 10 })
        assertTrue(objs1305.any { it.x == 180 && it.y == 75 && it.chr == 0x3D0 && it.pal == 10 })
        assertTrue(objs1305.any { it.x == 156 && it.y == 91 && it.chr == 0x3D4 && it.pal == 10 })
        assertTrue(objs1305.any { it.x == 0 && it.y == 44 && it.chr == 0x198 && it.pal == 7 })
        assertTrue(objs1305.any { it.x == 4 && it.y == 11 && it.chr == 0x380 && it.pal == 3 })
        assertTrue(objs1305.any { it.x == 4 && it.y == 3 && it.chr == 0x180 && it.pal == 8 })
        assertTrue(objs1305.any { it.x == 150 && it.y == 124 && it.chr == 0x210 && it.pal == 9 })

        // OAM at f1325 (O'Neill): 16x32 sprite (chr=0x082 pal=13) at (136, 45), selector at x=56.
        val objs1325 = activeOam(oam, 1325)
        assertTrue(objs1325.any { it.x == 136 && it.y == 45 && it.chr == 0x082 && it.pal == 13 })
        assertTrue(objs1325.any { it.x == 56 && it.y == 44 && it.chr == 0x198 && it.pal == 7 })
        assertTrue(objs1325.none { it.x == 0 && it.y == 44 && it.chr == 0x198 })

        // Mini-portrait (BG 0x280..0x28F) and OBJ text strips (0x3C0..0x3DF) differ Eirika vs
        // O'Neill, and PutTime colon tiles at (22, 16) / (25, 16) blink off by f1325.
        val vram1305 = run.region("f01305", "vram")
        val vram1325 = run.region("f01325", "vram")
        assertNotEquals(
            vramSlice(vram1305, 0x5000, 0x200).toList(),
            vramSlice(vram1325, 0x5000, 0x200).toList(),
        )
        assertNotEquals(
            vramSlice(vram1305, 0x17800, 0x400).toList(),
            vramSlice(vram1325, 0x17800, 0x400).toList(),
        )
        val ew1325 = run.region("f01325", "ewram")
        assertEquals(0x0000, bgTile(ew1325, ADDR_G_BG0_TILEMAP, 22, 16))
        assertEquals(0x0000, bgTile(ew1325, ADDR_G_BG0_TILEMAP, 25, 16))

        // 2) Help box (f1350..1810): R -> LoadHelpBoxGfx(0x280, 6) + StartMovingHelpBox(AllyUnits).
        assertEquals(1, dump(procs, 1350).find("gProcScr_ChapterStatusScreen")!!.u8(CS_HELP_ACTIVE))
        assertEquals(0x06015000, helpBoxSt.u32(1350, 0x00))
        assertEquals(0x08004701, helpBoxSt.u32(1350, 0x08))
        assertEquals(0x080046E1, helpBoxSt.u32(1350, 0x0C))
        assertEquals(0x6280, helpBoxSt.u16(1350, 0x30))

        // Traverse all 7 sHelpInfo_ChapterStatus_* nodes.
        val expectedHelpNodes = listOf(
            HelpNodeCheck(1400, ADDR_HELP_ALLY_UNITS, 0x06ED, 7 to 45),
            HelpNodeCheck(1460, ADDR_HELP_ENEMY_UNITS, 0x06EE, 64 to 45),
            HelpNodeCheck(1520, ADDR_HELP_GOAL, 0x06F1, 26 to 69),
            HelpNodeCheck(1615, ADDR_HELP_TURN_COUNT, 0x06F2, 6 to 117),
            HelpNodeCheck(1660, ADDR_HELP_FUNDS, 0x06F3, 2 to 133),
            HelpNodeCheck(1715, ADDR_HELP_TIME_PLAYED, 0x06F0, 140 to 129),
            HelpNodeCheck(1775, ADDR_HELP_LEADER, 0x06EF, 126 to 64),
        )
        for (node in expectedHelpNodes) {
            val moveCtrl = dump(procs, node.step).find("gProcScr_HelpBoxMoveCtrl")!!
            val box = dump(procs, node.step).find("gProcScr_HelpBox")!!
            assertEquals(node.infoAddr, moveCtrl.u32(HB_INFO), "MoveCtrl info f${node.step}")
            assertEquals(node.infoAddr, box.u32(HB_INFO), "HelpBox info f${node.step}")
            assertEquals(node.msgId, box.u16(HB_MSG_ID), "HelpBox msg f${node.step}")
            val objs = activeOam(oam, node.step)
            assertTrue(
                objs.any {
                    it.x == node.hand.first && it.y == node.hand.second &&
                        it.chr == 0 && it.pal == 0
                },
                "UiHand at ${node.hand} f${node.step}",
            )
        }

        // B at f1785 closes HelpBoxMoveCtrl and shrinks HelpBox; idle restored at f1810.
        assertNull(dump(procs, 1786).find("gProcScr_HelpBoxMoveCtrl"))
        assertNotNull(dump(procs, 1786).find("gProcScr_HelpBox"))
        assertNull(dump(procs, 1791).find("gProcScr_HelpBox"))
        assertEquals(0, dump(procs, 1810).find("gProcScr_ChapterStatusScreen")!!.u8(CS_HELP_ACTIVE))
        assertEquals(9, dump(procs, 1810).find("gProcScr_ChapterStatusScreen")!!.scrCur)
    }

    @Test
    @Timeout(300)
    fun `B-cancel exit and A-focus exit onto enemy boss match traces`() {
        val run = openRun()
        val procs = run.watch("procs")
        val bmSt = run.watch("gbmst")
        val displayIo = run.watch("displayio")

        // 1) Exit via B (f1815..1850): focusUnitOnExit = 0 -> FocusLeaderUnit no-op -> (5, 5).
        assertNotNull(dump(procs, 1816).find("ProcScr_FadeCore"))
        assertEquals(0x2000, displayIo.u16(1825, IO_DISPCNT))
        assertEquals(0, bmSt.u8(1825, BM_GFX_SEMAPHORE))
        assertNull(dump(procs, 1825).find("ProcScr_StatusScreenSpriteDraw"))
        assertNull(dump(procs, 1825).find("ProcScr_SlidingWallBg"))
        assertNull(dump(procs, 1825).find("gProcScr_HelpPromptSpr"))
        assertNotNull(dump(procs, 1831).find("ProcScr_FadeFromBlack"))
        val cs1838 = dump(procs, 1838).find("gProcScr_ChapterStatusScreen")!!
        assertEquals(20, cs1838.scrCur)
        assertEquals(0, cs1838.u8(CS_FOCUS_ON_EXIT))
        assertNull(dump(procs, 1838).find("gProcScr_ADJUSTSFROMXI"))
        assertEquals(0, sStatScreenUid(run.region("r01825", "ewram")))
        assertEquals(5 to 5, cursorAt(bmSt, 1850))
        assertEquals(0x1F00, displayIo.u16(1850, IO_DISPCNT))
        assertNotNull(dump(procs, 1850).find("gProcScr_GoalDisplay"))

        // 2) Reopen A/DOWN/A (f1855..1875) -> RIGHT f1915 (unitIndex = 1 O'Neill) -> A f1935.
        val cs1930 = dump(procs, 1930).find("gProcScr_ChapterStatusScreen")!!
        assertEquals(1, cs1930.u8(CS_UNIT_INDEX))
        assertEquals(0, cs1930.u8(CS_FOCUS_ON_EXIT))

        val cs1935 = dump(procs, 1935).find("gProcScr_ChapterStatusScreen")!!
        assertEquals(1, cs1935.u8(CS_FOCUS_ON_EXIT))
        assertEquals(0x81, sStatScreenUid(run.region("r01935", "ewram")))
        assertNotNull(dump(procs, 1936).find("ProcScr_FadeCore"))
        assertEquals(0x2000, displayIo.u16(1945, IO_DISPCNT))
        assertNotNull(dump(procs, 1950).find("ProcScr_FadeFromBlack"))

        // ChapterStatus_FocusLeaderUnit f1957 starts gProcScr_ADJUSTSFROMXI -> cursor (10, 8).
        val cs1957 = dump(procs, 1957).find("gProcScr_ChapterStatusScreen")!!
        assertEquals(20, cs1957.scrCur)
        assertNotNull(dump(procs, 1957).find("gProcScr_ADJUSTSFROMXI"))
        assertEquals(10 to 8, cursorAt(bmSt, 1957))
        assertEquals(10 to 8, cursorAt(bmSt, 2000))
        assertEquals(0x1F00, displayIo.u16(2000, IO_DISPCNT))
        assertNotNull(dump(procs, 2000).find("gProcScr_GoalDisplay"))
    }

    private data class HelpNodeCheck(
        val step: Int,
        val infoAddr: Int,
        val msgId: Int,
        val hand: Pair<Int, Int>,
    )

    private data class OamObj(
        val x: Int,
        val y: Int,
        val hf: Int,
        val vf: Int,
        val chr: Int,
        val pal: Int,
    )

    private fun activeOam(oam: WatchTrace, step: Int): List<OamObj> = buildList {
        for (i in 0 until 128) {
            val a0 = oam.u16(step, i * 8)
            val a1 = oam.u16(step, i * 8 + 2)
            val a2 = oam.u16(step, i * 8 + 4)
            if (((a0 shr 8) and 3) == 2) continue
            if (a0 == 0 && a1 == 0 && a2 == 0) continue
            val rawX = a1 and 0x1FF
            val x = if (rawX >= 256) rawX - 512 else rawX
            val y = a0 and 0xFF
            if (y == 160 && x == 0) continue
            add(
                OamObj(
                    x = x,
                    y = y,
                    hf = (a1 shr 12) and 1,
                    vf = (a1 shr 13) and 1,
                    chr = a2 and 0x3FF,
                    pal = (a2 shr 12) and 0xF,
                ),
            )
        }
    }

    private fun bgTile(ewram: ByteArray, mapAddr: Int, x: Int, y: Int): Int =
        u16(ewram, mapAddr - EWRAM_BASE + (y * 32 + x) * 2)

    private fun unitUid(ewram: ByteArray, unitAddr: Int): Int =
        ewram[unitAddr - EWRAM_BASE + 0x0B].toInt() and 0xFF

    private fun unitLevel(ewram: ByteArray, unitAddr: Int): Int =
        ewram[unitAddr - EWRAM_BASE + 0x08].toInt() and 0xFF

    private fun unitPos(ewram: ByteArray, unitAddr: Int): Pair<Int, Int> {
        val off = unitAddr - EWRAM_BASE
        return ewram[off + 0x10].toInt() to ewram[off + 0x11].toInt()
    }

    private fun unitHp(ewram: ByteArray, unitAddr: Int): Pair<Int, Int> {
        val off = unitAddr - EWRAM_BASE
        return (ewram[off + 0x13].toInt() and 0xFF) to (ewram[off + 0x12].toInt() and 0xFF)
    }

    private fun sStatScreenUid(ewram: ByteArray): Int =
        ewram[ADDR_STATSCREEN_INFO - EWRAM_BASE + 1].toInt() and 0xFF

    private fun cursorAt(bmSt: WatchTrace, step: Int): Pair<Int, Int> =
        bmSt.s16(step, BM_CURSOR_X) to bmSt.s16(step, BM_CURSOR_Y)

    private fun vramSlice(vram: ByteArray, start: Int, len: Int): ByteArray =
        vram.copyOfRange(start, start + len)

    private fun u16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun u32(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun WatchTrace.s16(step: Int, offset: Int): Int = u16(step, offset).toShort().toInt()

    private companion object {
        const val RUN = "ram_trace_prologue_status"
        const val FIRST_STEP = 1245
        const val LAST_STEP = 2000

        const val EWRAM_BASE = 0x02000000
        const val ADDR_G_STATUS_SCREEN_ST = 0x02004BBC
        const val ADDR_G_BG0_TILEMAP = 0x02022CA8
        const val ADDR_G_BG1_TILEMAP = 0x020234A8
        const val ADDR_G_BG2_TILEMAP = 0x02023CA8
        const val ADDR_G_BG3_TILEMAP = 0x020244A8
        const val ADDR_UNIT_EIRIKA = 0x0202BE94
        const val ADDR_UNIT_ONEILL = 0x0202CFBC
        const val ADDR_STATSCREEN_INFO = 0x0203E764
        const val ADDR_G_MAP_MENU_DEF = 0x0859D214

        const val ADDR_HELP_GOAL = 0x08A01CC4
        const val ADDR_HELP_TURN_COUNT = 0x08A01CE0
        const val ADDR_HELP_FUNDS = 0x08A01CFC
        const val ADDR_HELP_ALLY_UNITS = 0x08A01D18
        const val ADDR_HELP_ENEMY_UNITS = 0x08A01D34
        const val ADDR_HELP_LEADER = 0x08A01D50
        const val ADDR_HELP_TIME_PLAYED = 0x08A01D6C

        const val MENU_DEF = 0x30
        const val MENU_COUNT = 0x60
        const val MENU_ITEM_CUR = 0x61

        const val CS_RESTORE_STATE = 0x29
        const val CS_FOCUS_ON_EXIT = 0x2A
        const val CS_TIMES_COMPLETED = 0x2B
        const val CS_NUM_OBJ_LINES = 0x2C
        const val CS_UNIT_INDEX = 0x2E
        const val CS_UNIT_INDEX_PREV = 0x2F
        const val CS_NUM_ALLY = 0x30
        const val CS_NUM_ENEMY = 0x31
        const val CS_UNIT_0 = 0x34
        const val CS_UNIT_1 = 0x38
        const val CS_HELP_ACTIVE = 0x3E
        const val CS_FROM_PREP = 0x3F
        const val CS_TIMER = 0x40

        const val HB_INFO = 0x2C
        const val HB_MSG_ID = 0x4C

        const val BM_GFX_SEMAPHORE = 0x02
        const val BM_CURSOR_X = 0x14
        const val BM_CURSOR_Y = 0x16

        const val PLAYST_GOLD = 0x08
        const val PLAYST_CHAPTER_IDX = 0x0E
        const val PLAYST_TURN_NUM = 0x10

        const val IO_DISPCNT = 0x00
        const val IO_BG0HOFS = 0x10
        const val IO_BG0VOFS = 0x12
        const val IO_BG1HOFS = 0x14
        const val IO_BG1VOFS = 0x16
        const val IO_BG2HOFS = 0x18
        const val IO_BG2VOFS = 0x1A
        const val IO_BG3HOFS = 0x1C
        const val IO_WIN0H = 0x40
        const val IO_WIN0V = 0x44
        const val IO_WININ = 0x48
        const val IO_WINOUT = 0x4A
        const val IO_BLDCNT = 0x50
        const val IO_BLDALPHA = 0x52
        const val IO_BLDY = 0x54

        val REQUIRED_WATCHES = listOf(
            "gplayst",
            "gbmst",
            "procs",
            "oam",
            "pal",
            "displayio",
            "chapstattext",
            "helpboxst",
        )

        val EXPECTED_INPUTS = listOf(
            1250 to 0x0001, // A: open gMapMenuDef
            1260 to 0x0080, // DOWN: highlight Status
            1270 to 0x0001, // A: MapMenu_StatusCommand
            1310 to 0x0010, // RIGHT: Blue Eirika -> Red O'Neill
            1330 to 0x0020, // LEFT: Red O'Neill -> Blue Eirika
            1350 to 0x0100, // R: StartChapterStatusHelpBox -> AllyUnits
            1410 to 0x0010, // RIGHT: EnemyUnits
            1470 to 0x0080, // DOWN: Goal
            1530 to 0x0080, // DOWN: TurnCount
            1620 to 0x0080, // DOWN: Funds
            1670 to 0x0010, // RIGHT: TimePlayed
            1725 to 0x0040, // UP: Leader
            1785 to 0x0002, // B: close help box
            1815 to 0x0002, // B: close Status -> map idle (5, 5)
            1855 to 0x0001, // A: reopen gMapMenuDef
            1865 to 0x0080, // DOWN: highlight Status
            1875 to 0x0001, // A: MapMenu_StatusCommand
            1915 to 0x0010, // RIGHT: Blue -> Red O'Neill
            1935 to 0x0001, // A: close Status & focus on O'Neill (10, 8)
        )

        val EXPECTED_CALLS = listOf(
            "MapMenu_StatusCommand_1_entry 1270",
            "StartChapterStatusScreen_1_entry 1270",
            "StartChapterStatusScreen_1_exit 1270",
            "MapMenu_StatusCommand_1_exit 1270",
            "ChapterStatus_Init_1_entry 1277",
            "ChapterStatus_Init_1_exit 1281",
            "ChapterStatus_DrawText_1_entry 1281",
            "ChapterStatus_DrawText_1_exit 1282",
            "StatusScreenSpriteDraw_Init_1_entry 1282",
            "StatusScreenSpriteDraw_Init_1_exit 1282",
            "StartChapterStatusHelpBox_1_entry 1350",
            "StartChapterStatusHelpBox_1_exit 1350",
            "ChapterStatus_OnEnd_1_entry 1825",
            "ChapterStatus_OnEnd_1_exit 1825",
            "ChapterStatus_FocusLeaderUnit_1_entry 1838",
            "ChapterStatus_FocusLeaderUnit_1_exit 1838",
            "MapMenu_StatusCommand_2_entry 1875",
            "StartChapterStatusScreen_2_entry 1875",
            "StartChapterStatusScreen_2_exit 1875",
            "MapMenu_StatusCommand_2_exit 1875",
            "ChapterStatus_Init_2_entry 1882",
            "ChapterStatus_Init_2_exit 1886",
            "ChapterStatus_DrawText_2_entry 1886",
            "ChapterStatus_DrawText_2_exit 1887",
            "StatusScreenSpriteDraw_Init_2_entry 1887",
            "StatusScreenSpriteDraw_Init_2_exit 1887",
            "ChapterStatus_OnEnd_2_entry 1945",
            "ChapterStatus_OnEnd_2_exit 1945",
            "ChapterStatus_FocusLeaderUnit_2_entry 1957",
            "ChapterStatus_FocusLeaderUnit_2_exit 1957",
        )

        val EXPECTED_FULL_DUMP_FRAMES = listOf(
            1248, 1255, 1265, 1305, 1325, 1345, 1400, 1460, 1520,
            1615, 1660, 1715, 1775, 1810, 1850, 1910, 1930, 2000,
        )

        val EXPECTED_OVERRUN_STEPS = listOf(
            1277, 1278, 1279, 1280, 1281,
            1816, 1825, 1826, 1827, 1828, 1829, 1830,
            1882, 1883, 1884, 1885, 1886,
            1936, 1945, 1946, 1947, 1948, 1949, 1960,
        )

        val STATUS_PROC_ROWS = listOf(
            "ProcScr_GreenTextColor <- gProcScr_GoalDisplay 1245-1249",
            "gProcScr_GameControl <- tree 3 1245-2000",
            "gProcScr_GoalDisplay <- tree 3 1245-1249",
            "gProcScr_PlayerPhase <- gProc_BMapMain 1245-2000",
            "gProcScr_TerrainDisplay <- tree 3 1245-1249",
            "gProcScr_UnitDisplay_MinimugBox <- tree 3 1245-1249",
            "gProc_BMapMain <- tree 2 1245-2000",
            "gProc_MapTask <- tree 4 1245-2000",
            "sProc_BMVSync <- tree 0 1245-2000",
            "ProcScr_GreenTextColor <- sProc_Menu 1250-1269",
            "sProc_Menu <- tree 3 1250-1269",
            "sProc_MenuItem <- sProc_Menu 1250-1269",
            "sProc_MenuItem <- sProc_Menu 1250-1269",
            "sProc_MenuItem <- sProc_Menu 1250-1269",
            "sProc_MenuItem <- sProc_Menu 1250-1269",
            "sProc_MenuItem <- sProc_Menu 1250-1269",
            "sProc_MenuItem <- sProc_Menu 1250-1269",
            "ProcScr_FadeToBlack <- tree 3 1270-1274",
            "gProcScr_ChapterStatusScreen <- tree 3 1270-1838",
            "ProcScr_SlidingWallBg <- gProcScr_ChapterStatusScreen 1281-1824",
            "ProcScr_StatusScreenSpriteDraw <- gProcScr_ChapterStatusScreen 1281-1824",
            "gProcScr_HelpPromptSpr <- gProcScr_ChapterStatusScreen 1281-1824",
            "gProcScr_HelpBoxMoveCtrl <- gProcScr_ChapterStatusScreen 1350-1785",
            "ProcScr_HelpBoxIntro <- tree 3 1351-1359",
            "gProcScr_HelpBox <- tree 3 1351-1790",
            "gProcScr_HelpBoxTextScroll <- tree 3 1360-1384",
            "ProcScr_HelpBoxIntro <- tree 3 1411-1419",
            "gProcScr_HelpBoxTextScroll <- tree 3 1420-1443",
            "ProcScr_HelpBoxIntro <- tree 3 1471-1479",
            "gProcScr_HelpBoxTextScroll <- tree 3 1480-1506",
            "ProcScr_HelpBoxIntro <- tree 3 1531-1539",
            "gProcScr_HelpBoxTextScroll <- tree 3 1540-1601",
            "ProcScr_HelpBoxIntro <- tree 3 1621-1629",
            "gProcScr_HelpBoxTextScroll <- tree 3 1630-1645",
            "ProcScr_HelpBoxIntro <- tree 3 1671-1679",
            "gProcScr_HelpBoxTextScroll <- tree 3 1680-1699",
            "ProcScr_HelpBoxIntro <- tree 3 1726-1734",
            "gProcScr_HelpBoxTextScroll <- tree 3 1735-1763",
            "ProcScr_FadeCore <- gProcScr_ChapterStatusScreen 1816-1823",
            "ProcScr_FadeFromBlack <- tree 3 1831-1835",
            "ProcScr_GreenTextColor <- gProcScr_GoalDisplay 1840-1854",
            "gProcScr_GoalDisplay <- tree 3 1840-1854",
            "gProcScr_TerrainDisplay <- tree 3 1840-1854",
            "gProcScr_UnitDisplay_MinimugBox <- tree 3 1840-1854",
            "ProcScr_GreenTextColor <- sProc_Menu 1855-1874",
            "sProc_Menu <- tree 3 1855-1874",
            "sProc_MenuItem <- sProc_Menu 1855-1874",
            "sProc_MenuItem <- sProc_Menu 1855-1874",
            "sProc_MenuItem <- sProc_Menu 1855-1874",
            "sProc_MenuItem <- sProc_Menu 1855-1874",
            "sProc_MenuItem <- sProc_Menu 1855-1874",
            "sProc_MenuItem <- sProc_Menu 1855-1874",
            "ProcScr_FadeToBlack <- tree 3 1875-1879",
            "gProcScr_ChapterStatusScreen <- tree 3 1875-1958",
            "ProcScr_SlidingWallBg <- gProcScr_ChapterStatusScreen 1886-1944",
            "ProcScr_StatusScreenSpriteDraw <- gProcScr_ChapterStatusScreen 1886-1944",
            "gProcScr_HelpPromptSpr <- gProcScr_ChapterStatusScreen 1886-1944",
            "ProcScr_FadeCore <- gProcScr_ChapterStatusScreen 1936-1943",
            "ProcScr_FadeFromBlack <- tree 3 1950-1954",
            "gProcScr_ADJUSTSFROMXI <- gProcScr_ChapterStatusScreen 1957-1957",
            "ProcScr_GreenTextColor <- gProcScr_GoalDisplay 1960-2000",
            "gProcScr_GoalDisplay <- tree 3 1960-2000",
            "gProcScr_TerrainDisplay <- tree 3 1960-2000",
            "gProcScr_UnitDisplay_MinimugBox <- tree 3 1960-2000",
        )
    }
}
