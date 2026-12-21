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
 * Inventory (not a port claim, IS-5i) of `ProcScr_UnitListScreen_Field` in
 * `ram_trace_prologue_unit_list` (`IS-unit-cap`, `prologue.sav`, `1675f`):
 * - Entry (`f1248..1290`): `A` (`f1250`, `gMapMenuDef` opens with 6 items), `A` (`f1265`,
 *   `MapMenu_UnitCommand` -> `StartUnitListScreenField` -> `ProcScr_UnitListScreen_Field` ->
 *   `ProcScr_FadeToBlack` `f1265..1269` -> `UnitList_Init` `f1272..1275` ->
 *   `SortUnitList(1, 0)` `f1273` -> `ProcScr_FadeFromBlack` `f1278..1282` -> `UNITLIST_PAGE_1`
 *   settled `f1290`, `gSortedUnits` = `[Eirika, Seth]`).
 * - Page switching (`f1320..1425`): `RIGHT` `f1320` Page `1 -> 2`, `RIGHT` `f1360` Page `2 -> 3`,
 *   `LEFT` `f1400` Page `3 -> 2`, calling `UnitList_StartPageChange` at `f1321`/`f1361`/`f1401`
 *   with slide-out (`sub_8091D54`) and slide-in (`sub_8091F10`) frame windows over
 *   `gUnknown_0200D7E0` (`unitlisttm`) and `gUnknown_0200F15C` (`unitlistcnt`).
 * - Header cursor & two-direction sort (`f1440..1495`): `UP` `f1440` (`unk_29 = 3`), `RIGHT`
 *   `f1455` (`unk_2d = 0 -> 1`, `UNITLIST_SORTKEY_7`), `A` `f1470` `SortUnitList(7, 0)` flipping
 *   `gSortedUnits` to `[Seth, Eirika]`, `A` `f1485` `SortUnitList(7, 1)` flipping back to
 *   `[Eirika, Seth]` while preserving `unk_29 = 3`, `unk_2d = 1`, `unk_30 = 0`.
 * - StatScreen `R`/`B` round-trip (`f1500..1605`): `DOWN` `f1500` (`unk_29 = 0`), `DOWN` `f1515`
 *   (row 1 Seth), `R` `f1530` -> `UnitList_StartStatScreen` `f1531` -> `gProcScr_StatScreen`
 *   settled `f1555`, `B` `f1580` -> `UnitList_ResetFromStatScreen` `f1584..1586` (`SortUnitList(7, 1)`)
 *   -> `UnitList_ResetDispFromStatScreen` `f1591` -> settled `f1605` preserving Page 2 & row 1.
 * - Map return (`f1630..1675`): `B` `f1630` -> `ProcScr_FadeToBlack` `f1631..1635` ->
 *   `UnitList_OnEnd` `f1638` writing `gPlaySt.unk19 = 0x20` & `lastUnitSortType = 0x87` ->
 *   `BMapDispResume` + `ProcScr_FadeFromBlack` `f1643..1648` -> `gProcScr_ADJUSTSFROMXI` `f1652`
 *   -> `gProcScr_PlayerPhase` idle at `(5, 5)` settled `f1675`.
 * - Child sprite proc (`ProcScr_bmview`) OAM/VRAM/palette lifecycle and all 26 `calls.txt` records.
 */
class UnitListInventoryTest {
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
        return callsFile.readLines().filter { it.isNotBlank() }.map { it.trim().split(Regex("\\s+")) }
    }

    @Test
    @Timeout(300)
    fun `proc lifetimes across f1245 to f1675 match the procs watch`() {
        assertEquals(
            UNITLIST_PROC_ROWS.sorted(),
            inventory.rows(RUN, FIRST_STEP, LAST_STEP).sorted(),
            "$RUN f$FIRST_STEP..f$LAST_STEP",
        )
    }

    @Test
    @Timeout(300)
    fun `calls log, key inputs, dumps, and overrun steps match IS-unit-cap`() {
        val run = openRun()
        val calls = readCalls()
        assertEquals(26, calls.size)

        val actualSummary = calls.map { "${it[0].removePrefix("call_")} ${it[1]}" }
        assertEquals(EXPECTED_CALLS, actualSummary)

        // MapMenu_UnitCommand returns MENU_ACT_SKIPCURSOR|END|SND6A|CLEAR = 0x17.
        val mapCmdExit = calls.first { it[0] == "call_MapMenu_UnitCommand_1_exit" }
        assertEquals(0x17, mapCmdExit[3].toInt(16))

        // SortUnitList(key, order) entry args & boolean return value (1 = list reordered).
        val expectedSorts = listOf(
            "call_SortUnitList_1" to (1 to 0),
            "call_SortUnitList_2" to (7 to 0),
            "call_SortUnitList_3" to (7 to 1),
            "call_SortUnitList_4" to (7 to 1),
        )
        for ((prefix, keyOrder) in expectedSorts) {
            val entry = calls.first { it[0] == "${prefix}_entry" }
            val exit = calls.first { it[0] == "${prefix}_exit" }
            assertEquals(keyOrder.first, entry[3].toInt(16), "$prefix key")
            assertEquals(keyOrder.second, entry[4].toInt(16), "$prefix order")
            assertEquals(1, exit[3].toInt(16), "$prefix return")
        }

        // Inputs match scripted single-frame holds across f1245..1675.
        val observedInputs = (FIRST_STEP..LAST_STEP).mapNotNull { step ->
            val key = run.inputs[step - 1]
            if (key != 0) step to key else null
        }
        assertEquals(EXPECTED_INPUTS, observedInputs)

        // Full and compact dumps match manifest.txt.
        val fullFrames = run.dumps.entries.filter { it.key.startsWith("f") }.map { it.value }
        val ramFrames = run.dumps.entries.filter { it.key.startsWith("r") }.map { it.value }
        assertEquals(EXPECTED_FULL_DUMP_FRAMES, fullFrames)
        assertEquals(47, ramFrames.size)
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
    fun `entry, page switching, header sort, StatScreen round-trip, and map return match watches`() {
        val run = openRun()
        val procs = run.watch("procs")
        val sortedBuf = run.watch("sortedbuf")
        val sortedPtrs = run.watch("sortedptrs")
        val unitListTm = run.watch("unitlisttm")
        val unitListCnt = run.watch("unitlistcnt")
        val playSt = run.watch("gplayst")
        val bmSt = run.watch("gbmst")
        val displayIo = run.watch("displayio")
        val statScreen = run.watch("statscreen")

        // 1) Map menu & entry (f1248..1290): A opens gMapMenuDef (6 items); A triggers UnitList.
        assertEquals(16, dump(procs, 1248).find("gProcScr_PlayerPhase")!!.scrCur)
        val menu1250 = dump(procs, 1250).find("sProc_Menu")!!
        assertEquals(ADDR_G_MAP_MENU_DEF, menu1250.u32(MENU_DEF))
        assertEquals(6, menu1250.u8(MENU_COUNT))
        assertEquals(0, menu1250.u8(MENU_ITEM_CUR))
        assertEquals(43, dump(procs, 1265).find("gProcScr_PlayerPhase")!!.scrCur)

        // FadeToBlack f1265..1269 -> BMapDispSuspend (sema 0 -> 1) -> UnitList_Init f1272..1275.
        assertNotNull(dump(procs, 1265).find("ProcScr_FadeToBlack"))
        assertEquals(0x10, displayIo.u16(1270, IO_BLDY))
        assertEquals(0, bmSt.u8(1271, BM_GFX_SEMAPHORE))
        assertEquals(1, bmSt.u8(1272, BM_GFX_SEMAPHORE))
        assertEquals(1, unitListCnt.u8(1272, 0))
        assertEquals(2, unitListCnt.u8(1273, 0))

        // SortUnitList(1, 0) at f1273 orders gSortedUnits as [Eirika (buf+1), Seth (buf+0)].
        assertEquals(listOf(ADDR_UNIT_SETH, ADDR_UNIT_EIRIKA), sortedBufUnits(sortedBuf, 1273))
        assertEquals(listOf(22, 107, 37, 0), sortedBufStats(sortedBuf, 1273, 0))
        assertEquals(listOf(11, 113, 23, 0), sortedBufStats(sortedBuf, 1273, 1))
        assertEquals(listOf(ADDR_BUF_1, ADDR_BUF_0), sortedPtrPair(sortedPtrs, 1273))

        // Proc pointers: pSpriteProc at +0x40 (bmview), pMuralProc at +0x44 (SlidingWallBg).
        val ul1275 = dump(procs, 1275).find("ProcScr_UnitListScreen_Field")!!
        val bmview1275 = dump(procs, 1275).find("ProcScr_bmview")!!
        assertEquals(bmview1275.address, ul1275.u32(UL_SPRITE_PROC))
        assertEquals(0, ul1275.u32(UL_MURAL_PROC))
        assertEquals(0xFF, unitListCnt.u8(1275, 4))

        val ul1278 = dump(procs, 1278).find("ProcScr_UnitListScreen_Field")!!
        val mural1278 = dump(procs, 1278).find("ProcScr_SlidingWallBg")!!
        assertEquals(mural1278.address, ul1278.u32(UL_MURAL_PROC))
        assertNotNull(dump(procs, 1278).find("ProcScr_FadeFromBlack"))

        // Settled Page 1 at f1290: displayio, window0, blend, BG3HOFS, proc fields, BG0/BG2.
        val ul1290 = dump(procs, 1290).find("ProcScr_UnitListScreen_Field")!!
        assertEquals(12, ul1290.scrCur)
        assertEquals(0, ul1290.u8(UL_MODE))
        assertEquals(1, ul1290.u8(UL_PAGE))
        assertEquals(6, ul1290.u8(UL_MAX_PAGES))
        assertEquals(2, ul1290.u8(UL_DEPLOYED_CNT))
        assertEquals(1, ul1290.u8(UL_SORT_KEY))
        assertEquals(0, ul1290.u8(UL_SORT_DIR))
        assertEquals(0x3F00, displayIo.u16(1290, IO_DISPCNT))
        assertEquals(200, displayIo.u16(1290, IO_BG0VOFS))
        assertEquals(3, displayIo.u16(1290, IO_BG3HOFS))
        assertEquals((16 shl 8) or 224, displayIo.u16(1290, IO_WIN0H))
        assertEquals((58 shl 8) or 152, displayIo.u16(1290, IO_WIN0V))
        assertEquals(0x203F, displayIo.u16(1290, IO_WININ))
        assertEquals(0x203E, displayIo.u16(1290, IO_WINOUT))
        assertEquals(0x0862, displayIo.u16(1290, IO_BLDCNT))
        assertEquals(0x030E, displayIo.u16(1290, IO_BLDALPHA))

        // 2) Page switching: RIGHT 1->2 (f1320..1335), RIGHT 2->3 (f1360..1375), LEFT 3->2 (f1400..1415).
        val pageTransitions = listOf(
            Triple(1320, 1 to 2, listOf(5, 9, 13, 16, 19, 20) to listOf(5, 9, 12, 14, 16, 18, 19, 20)),
            Triple(1360, 2 to 3, listOf(5, 9, 13, 16, 19, 20) to listOf(5, 9, 12, 14, 16, 18, 19, 20)),
            Triple(1400, 3 to 2, listOf(5, 9, 13, 16, 19, 20) to listOf(5, 9, 12, 14, 16, 18, 19, 20)),
        )
        for ((keyStep, pages, slideCurves) in pageTransitions) {
            val (fromPage, toPage) = pages
            val (outCurve, inCurve) = slideCurves
            val atKey = dump(procs, keyStep).find("ProcScr_UnitListScreen_Field")!!
            assertEquals(22, atKey.scrCur, "goto page change f$keyStep")
            assertEquals(toPage, atKey.u8(UL_PAGE_TARGET), "pageTarget f$keyStep")
            assertEquals(fromPage, atKey.u8(UL_PAGE), "page pre-slide f$keyStep")

            val actualOut = (1..6).map { off ->
                dump(procs, keyStep + off).find("ProcScr_UnitListScreen_Field")!!.u8(UL_SLIDE_PROGRESS)
            }
            assertEquals(outCurve, actualOut, "slide-out progress f$keyStep")
            val atOutEnd = dump(procs, keyStep + 6).find("ProcScr_UnitListScreen_Field")!!
            assertEquals(toPage, atOutEnd.u8(UL_PAGE), "page switched f${keyStep + 6}")
            assertEquals(fromPage, atOutEnd.u8(UL_PREV_PAGE), "prevPage f${keyStep + 6}")
            assertEquals(0, dump(procs, keyStep + 7).find("ProcScr_UnitListScreen_Field")!!.u8(UL_SLIDE_PROGRESS))

            val actualIn = (8..15).map { off ->
                dump(procs, keyStep + off).find("ProcScr_UnitListScreen_Field")!!.u8(UL_SLIDE_PROGRESS)
            }
            assertEquals(inCurve, actualIn, "slide-in progress f$keyStep")
            assertEquals(12, dump(procs, keyStep + 16).find("ProcScr_UnitListScreen_Field")!!.scrCur)
        }

        // unitlisttm (gUnknown_0200D7E0) populated on slide-start/in; unitlistcnt tracks Page 3 weapon icons.
        assertEquals(0, nonZeroHalfwords(unitListTm.step(1320)))
        assertTrue(nonZeroHalfwords(unitListTm.step(1321)) > 0)
        assertTrue(nonZeroHalfwords(unitListTm.step(1367)) > 0)
        assertEquals(listOf(0x08, 0x02, 0xFF), (0..2).map { unitListCnt.u32(1367, 4 + it * 4) })
        assertEquals(listOf(0xFF, 0xFF, 0xFF), (0..2).map { unitListCnt.u32(1406, 4 + it * 4) })

        // Page 3 BG0 draws equipped weapon icons (0x42FC, 0x42F8) in columns 8..9.
        val ew1385 = run.region("f01385", "ewram")
        assertEquals(0x42FC, u16(ew1385, ADDR_G_BG0_TILEMAP - EWRAM_BASE + 8 * 2))
        assertEquals(0x42F8, u16(ew1385, ADDR_G_BG0_TILEMAP - EWRAM_BASE + (2 * 32 + 8) * 2))

        // 3) Column header cursor & two-direction Str sort flip (f1440..1495).
        assertEquals(3, dump(procs, 1440).find("ProcScr_UnitListScreen_Field")!!.u8(UL_STATE))
        val ul1455 = dump(procs, 1455).find("ProcScr_UnitListScreen_Field")!!
        assertEquals(3, ul1455.u8(UL_STATE))
        assertEquals(1, ul1455.u8(UL_COL_CURSOR))

        // A at f1470: SortUnitList(7, 0) flips gSortedUnits to [Seth, Eirika].
        val ul1470 = dump(procs, 1470).find("ProcScr_UnitListScreen_Field")!!
        assertEquals(1, ul1470.u8(UL_HAS_SORTED))
        assertEquals(7, ul1470.u8(UL_SORT_KEY))
        assertEquals(0, ul1470.u8(UL_SORT_DIR_TMP))
        assertEquals(0, ul1470.u8(UL_SORT_DIR))
        assertEquals(1, ul1470.u8(UL_SORT_COL))
        assertEquals(listOf(ADDR_BUF_0, ADDR_BUF_1), sortedPtrPair(sortedPtrs, 1470))

        // A at f1485: SortUnitList(7, 1) flips gSortedUnits back to [Eirika, Seth]; header selection kept.
        val ul1485 = dump(procs, 1485).find("ProcScr_UnitListScreen_Field")!!
        assertEquals(3, ul1485.u8(UL_STATE))
        assertEquals(1, ul1485.u8(UL_COL_CURSOR))
        assertEquals(0, ul1485.u8(UL_UNIT_INDEX))
        assertEquals(7, ul1485.u8(UL_SORT_KEY))
        assertEquals(1, ul1485.u8(UL_SORT_DIR_TMP))
        assertEquals(1, ul1485.u8(UL_SORT_DIR))
        assertEquals(listOf(ADDR_BUF_1, ADDR_BUF_0), sortedPtrPair(sortedPtrs, 1485))

        // 4) StatScreen R/B round-trip (f1500..1605).
        assertEquals(0, dump(procs, 1500).find("ProcScr_UnitListScreen_Field")!!.u8(UL_STATE))
        val ul1515 = dump(procs, 1515).find("ProcScr_UnitListScreen_Field")!!
        assertEquals(1, ul1515.u8(UL_ROW_CURSOR))
        assertEquals(1, ul1515.u8(UL_UNIT_INDEX))

        // R at f1530 -> UnitList_StartStatScreen at f1531.
        assertEquals(27, dump(procs, 1530).find("ProcScr_UnitListScreen_Field")!!.scrCur)
        val ul1531 = dump(procs, 1531).find("ProcScr_UnitListScreen_Field")!!
        assertEquals(30, ul1531.scrCur)
        assertEquals(1, ul1531.u8(PROC_LOCK_CNT))
        assertEquals(4, ul1531.u8(UL_STATE))
        assertEquals(2, bmSt.u8(1531, BM_GFX_SEMAPHORE))
        assertEquals(0x87, playSt.u8(1531, PLAYST_LAST_UNIT_SORT_TYPE))
        assertNull(dump(procs, 1531).find("ProcScr_bmview"))
        assertNull(dump(procs, 1531).find("ProcScr_SlidingWallBg"))
        assertEquals(ADDR_UNIT_SETH, statScreen.u32(1531, SS_UNIT))
        assertEquals(3, statScreen.u8(1555, SS_PAGE_AMT))
        assertNotEquals(0, statScreen.u32(1555, SS_MU))

        // B at f1580 -> UnitList_ResetFromStatScreen f1584..1586 -> UnitList_ResetDispFromStatScreen f1591.
        assertEquals(1, sStatScreenUid(run.region("r01583", "ewram")))
        assertEquals(1, bmSt.u8(1583, BM_GFX_SEMAPHORE))
        val ul1584 = dump(procs, 1584).find("ProcScr_UnitListScreen_Field")!!
        assertEquals(31, ul1584.scrCur)
        assertEquals(listOf(ADDR_BUF_1, ADDR_BUF_0), sortedPtrPair(sortedPtrs, 1584))
        assertEquals(0x2000, displayIo.u16(1584, IO_DISPCNT))

        val ul1586 = dump(procs, 1586).find("ProcScr_UnitListScreen_Field")!!
        assertEquals(0, ul1586.u8(UL_STATE))
        assertEquals(2, ul1586.u8(UL_PAGE))
        assertEquals(1, ul1586.u8(UL_ROW_CURSOR))
        assertEquals(1, ul1586.u8(UL_UNIT_INDEX))
        assertEquals(0, ul1586.u16(UL_Y_SCROLL_OFF))
        assertNotNull(dump(procs, 1586).find("ProcScr_bmview"))
        assertNotNull(dump(procs, 1586).find("ProcScr_menu_scroll"))
        assertNotNull(dump(procs, 1589).find("ProcScr_SlidingWallBg"))
        assertEquals(0x3F00, displayIo.u16(1591, IO_DISPCNT))
        assertEquals(200, displayIo.u16(1591, IO_BG0VOFS))
        assertEquals(12, dump(procs, 1605).find("ProcScr_UnitListScreen_Field")!!.scrCur)

        // 5) Map return (f1630..1675): B -> FadeToBlack -> UnitList_OnEnd -> BMapDispResume -> idle (5,5).
        assertNotNull(dump(procs, 1631).find("ProcScr_FadeToBlack"))
        val ul1638 = dump(procs, 1638).find("ProcScr_UnitListScreen_Field")!!
        assertEquals(17, ul1638.scrCur)
        assertEquals(0, sStatScreenUid(run.region("r01638", "ewram")))
        assertEquals(0x20, playSt.u8(1638, PLAYST_UNK19))
        assertEquals(0x87, playSt.u8(1638, PLAYST_LAST_UNIT_SORT_TYPE))
        assertEquals(0, bmSt.u8(1638, BM_GFX_SEMAPHORE))
        assertNull(dump(procs, 1638).find("ProcScr_bmview"))
        assertNull(dump(procs, 1638).find("ProcScr_SlidingWallBg"))

        assertNotNull(dump(procs, 1643).find("ProcScr_FadeFromBlack"))
        assertNull(dump(procs, 1651).find("ProcScr_UnitListScreen_Field"))
        assertNotNull(dump(procs, 1652).find("gProcScr_ADJUSTSFROMXI"))
        assertEquals(16, dump(procs, 1654).find("gProcScr_PlayerPhase")!!.scrCur)
        assertEquals(5 to 5, cursorAt(bmSt, 1675))
        assertEquals(0x1F00, displayIo.u16(1675, IO_DISPCNT))
        assertNotNull(dump(procs, 1675).find("gProcScr_GoalDisplay"))
        assertNotNull(dump(procs, 1675).find("gProcScr_TerrainDisplay"))
        assertNotNull(dump(procs, 1675).find("gProcScr_UnitDisplay_MinimugBox"))
    }

    @Test
    @Timeout(300)
    fun `child sprite proc OAM, palette glow, and scrollbar state match traces`() {
        val run = openRun()
        val procs = run.watch("procs")
        val oam = run.watch("oam")
        val pal = run.watch("pal")

        // gPaletteBuffer[0x19E] is populated from gUnknown_02013460 by UnitListScreenSprites_Main.
        val ew1290 = run.region("f01290", "ewram")
        val expectedGlow = (0 until 16).map { i ->
            u16(ew1290, ADDR_G_UNKNOWN_02013460 - EWRAM_BASE + i * 2)
        }
        assertEquals(0x618C, expectedGlow[0])
        assertEquals(expectedGlow[1], pal.u16(1283, 0x19E * 2))
        assertEquals(expectedGlow[2], pal.u16(1290, 0x19E * 2))

        // Page 1 settled (f1290): Eirika (16x16 chr=0x15E) & Seth (16x32 chr=0x080) at x=8,
        // sort arrow chr=0x2DF at (226, 8) vf=0, row bar chr=0x24B/0x24C at y=64, banner chr=0x2C0/0x2C4,
        // right spinning arrow at x=225 (left arrow hidden on Page 1).
        val objs1290 = activeOam(oam, 1290)
        assertTrue(objs1290.any { it.x == 8 && it.y == 56 && it.chr == 0x15E && it.pal == 12 })
        assertTrue(objs1290.any { it.x == 8 && it.y == 56 && it.chr == 0x080 && it.pal == 12 })
        assertTrue(objs1290.any { it.x == 226 && it.y == 8 && it.chr == 0x2DF && it.vf == 0 })
        assertTrue(objs1290.any { it.x == 4 && it.y == 64 && it.chr == 0x24B && it.pal == 9 })
        assertTrue(objs1290.any { it.x == 32 && it.y == 8 && it.chr == 0x2C0 && it.pal == 9 })
        assertTrue(objs1290.any { it.x == 225 && it.y == 40 && it.hf == 1 })
        assertTrue(objs1290.none { it.x == 7 && it.y == 40 && it.hf == 0 })

        // RIGHT f1320 bounces right arrow to x=231 (bmview +0x40), LEFT f1400 bounces left arrow to x=1 (bmview +0x3E).
        assertEquals(231, dump(procs, 1320).find("ProcScr_bmview")!!.s16(BMV_ARROW_RIGHT_X))
        assertEquals(1, dump(procs, 1400).find("ProcScr_bmview")!!.s16(BMV_ARROW_LEFT_X))

        // Page 2 settled (f1345): both left (x=7) and right (x=225) spinning arrows & Page 2 banner (0x2CA).
        val objs1345 = activeOam(oam, 1345)
        assertTrue(objs1345.any { it.x == 7 && it.y == 40 && it.hf == 0 })
        assertTrue(objs1345.any { it.x == 225 && it.y == 40 && it.hf == 1 })
        assertTrue(objs1345.any { it.x == 24 && it.y == 8 && it.chr == 0x2CA && it.pal == 9 })

        // Header cursor mode (f1465): row bar hidden, UiHand (chr=0x000) shown at (50, 42).
        val objs1465 = activeOam(oam, 1465)
        assertTrue(objs1465.any { it.x == 50 && it.y == 42 && it.chr == 0x000 && it.pal == 0 })
        assertTrue(objs1465.none { it.chr == 0x24B })

        // Str descending sort (f1480): Seth moved to row 0 (y=40), Eirika moved to row 1 (y=72).
        val objs1480 = activeOam(oam, 1480)
        assertTrue(objs1480.any { it.x == 8 && it.y == 40 && it.chr == 0x080 && it.pal == 12 })
        assertTrue(objs1480.any { it.x == 8 && it.y == 72 && it.chr == 0x15E && it.pal == 12 })

        // Str ascending + row 1 Seth (f1525): sort arrow V-flipped (vf=1) and row bar at y=80.
        val objs1525 = activeOam(oam, 1525)
        assertTrue(objs1525.any { it.x == 226 && it.vf == 1 && it.chr == 0x2DF })
        assertTrue(objs1525.any { it.x == 4 && it.y == 80 && it.chr == 0x24B && it.pal == 9 })

        // ProcScr_menu_scroll holds totalRows=2 <= visibleRows=6, so it emits no OAM bars.
        val sb1290 = dump(procs, 1290).find("ProcScr_menu_scroll")!!
        assertEquals(224, sb1290.u16(SB_X_BASE))
        assertEquals(64, sb1290.u8(SB_Y_BASE))
        assertEquals(10, sb1290.u8(SB_NUM_SEGMENTS))
        assertEquals(2, sb1290.u16(SB_TOTAL_ROWS))
        assertEquals(6, sb1290.u8(SB_VISIBLE_ROWS))
    }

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

    private fun sortedBufUnits(buf: WatchTrace, step: Int): List<Int> =
        listOf(buf.u32(step, 0), buf.u32(step, 12))

    private fun sortedBufStats(buf: WatchTrace, step: Int, entry: Int): List<Int> {
        val base = entry * 12
        return listOf(
            buf.s16(step, base + 4),
            buf.s16(step, base + 6),
            buf.s16(step, base + 8),
            buf.u8(step, base + 10),
        )
    }

    private fun sortedPtrPair(ptrs: WatchTrace, step: Int): List<Int> =
        listOf(ptrs.u32(step, 0), ptrs.u32(step, 4))

    private fun nonZeroHalfwords(bytes: ByteArray): Int =
        (0 until bytes.size / 2).count { i -> u16(bytes, i * 2) != 0 }

    private fun cursorAt(bmSt: WatchTrace, step: Int): Pair<Int, Int> =
        bmSt.s16(step, BM_CURSOR_X) to bmSt.s16(step, BM_CURSOR_Y)

    private fun sStatScreenUid(ewram: ByteArray): Int =
        ewram[ADDR_STATSCREEN_INFO - EWRAM_BASE + 1].toInt() and 0xFF

    private fun u16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun WatchTrace.s16(step: Int, offset: Int): Int = u16(step, offset).toShort().toInt()
    private fun ProcArrayDump.Proc.s16(offset: Int): Int = u16(offset).toShort().toInt()

    private companion object {
        const val RUN = "ram_trace_prologue_unit_list"
        const val FIRST_STEP = 1245
        const val LAST_STEP = 1675

        const val EWRAM_BASE = 0x02000000
        const val ADDR_G_UNKNOWN_02013460 = 0x02013460
        const val ADDR_G_BG0_TILEMAP = 0x02022CA8
        const val ADDR_UNIT_SETH = 0x0202BE4C
        const val ADDR_UNIT_EIRIKA = 0x0202BE94
        const val ADDR_BUF_0 = 0x0200D3E0
        const val ADDR_BUF_1 = 0x0200D3EC
        const val ADDR_STATSCREEN_INFO = 0x0203E764
        const val ADDR_G_MAP_MENU_DEF = 0x0859D214

        const val PROC_LOCK_CNT = 0x28

        const val MENU_DEF = 0x30
        const val MENU_COUNT = 0x60
        const val MENU_ITEM_CUR = 0x61

        const val UL_STATE = 0x29
        const val UL_HAS_SORTED = 0x2A
        const val UL_ROW_CURSOR = 0x2C
        const val UL_COL_CURSOR = 0x2D
        const val UL_MAX_PAGES = 0x2E
        const val UL_PAGE = 0x2F
        const val UL_UNIT_INDEX = 0x30
        const val UL_SORT_KEY = 0x32
        const val UL_SORT_DIR_TMP = 0x33
        const val UL_SORT_DIR = 0x34
        const val UL_SORT_COL = 0x35
        const val UL_PAGE_TARGET = 0x36
        const val UL_PREV_PAGE = 0x37
        const val UL_SLIDE_PROGRESS = 0x38
        const val UL_MODE = 0x39
        const val UL_DEPLOYED_CNT = 0x3B
        const val UL_Y_SCROLL_OFF = 0x3E
        const val UL_SPRITE_PROC = 0x40
        const val UL_MURAL_PROC = 0x44

        const val BMV_ARROW_LEFT_X = 0x3E
        const val BMV_ARROW_RIGHT_X = 0x40

        const val SB_X_BASE = 0x2A
        const val SB_Y_BASE = 0x2C
        const val SB_NUM_SEGMENTS = 0x2D
        const val SB_TOTAL_ROWS = 0x32
        const val SB_VISIBLE_ROWS = 0x34

        const val SS_PAGE_AMT = 0x01
        const val SS_UNIT = 0x0C
        const val SS_MU = 0x10

        const val BM_GFX_SEMAPHORE = 0x02
        const val BM_CURSOR_X = 0x14
        const val BM_CURSOR_Y = 0x16

        const val PLAYST_UNK19 = 0x19
        const val PLAYST_LAST_UNIT_SORT_TYPE = 0x1A

        const val IO_DISPCNT = 0x00
        const val IO_BG0VOFS = 0x12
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
            "sortedbuf",
            "sortedptrs",
            "unitlisttm",
            "unitlistcnt",
            "statscreen",
        )

        val EXPECTED_INPUTS = listOf(
            1250 to 0x0001, // A: open gMapMenuDef
            1265 to 0x0001, // A: MapMenu_UnitCommand
            1320 to 0x0010, // RIGHT: Page 1 -> 2
            1360 to 0x0010, // RIGHT: Page 2 -> 3
            1400 to 0x0020, // LEFT: Page 3 -> 2
            1440 to 0x0040, // UP: header cursor mode (unk_29 = 3)
            1455 to 0x0010, // RIGHT: header col 0 -> 1 (Str, SORTKEY_7)
            1470 to 0x0001, // A: SortUnitList(7, 0) -> [Seth, Eirika]
            1485 to 0x0001, // A: SortUnitList(7, 1) -> [Eirika, Seth]
            1500 to 0x0080, // DOWN: back to row 0 (Eirika)
            1515 to 0x0080, // DOWN: row 1 (Seth)
            1530 to 0x0100, // R: UnitList_StartStatScreen on Seth
            1580 to 0x0002, // B: close StatScreen -> UnitList_ResetFromStatScreen
            1630 to 0x0002, // B: close UnitList -> map idle (5, 5)
        )

        val EXPECTED_CALLS = listOf(
            "MapMenu_UnitCommand_1_entry 1265",
            "StartUnitListScreenField_1_entry 1265",
            "StartUnitListScreenField_1_exit 1265",
            "MapMenu_UnitCommand_1_exit 1265",
            "UnitList_Init_1_entry 1272",
            "SortUnitList_1_entry 1273",
            "SortUnitList_1_exit 1273",
            "UnitList_Init_1_exit 1275",
            "UnitList_StartPageChange_1_entry 1321",
            "UnitList_StartPageChange_1_exit 1321",
            "UnitList_StartPageChange_2_entry 1361",
            "UnitList_StartPageChange_2_exit 1361",
            "UnitList_StartPageChange_3_entry 1401",
            "UnitList_StartPageChange_3_exit 1401",
            "SortUnitList_2_entry 1470",
            "SortUnitList_2_exit 1470",
            "SortUnitList_3_entry 1485",
            "SortUnitList_3_exit 1485",
            "UnitList_StartStatScreen_1_entry 1531",
            "UnitList_StartStatScreen_1_exit 1531",
            "UnitList_ResetFromStatScreen_1_entry 1584",
            "SortUnitList_4_entry 1584",
            "SortUnitList_4_exit 1584",
            "UnitList_ResetFromStatScreen_1_exit 1586",
            "UnitList_OnEnd_1_entry 1638",
            "UnitList_OnEnd_1_exit 1638",
        )

        val EXPECTED_FULL_DUMP_FRAMES = listOf(
            1248, 1255, 1290, 1324, 1330, 1345, 1385, 1410,
            1425, 1465, 1480, 1495, 1525, 1555, 1605, 1675,
        )

        val EXPECTED_OVERRUN_STEPS = listOf(
            1272, 1273, 1274, 1275, 1276, 1277,
            1326, 1366, 1406,
            1533, 1534, 1535, 1536, 1537, 1538,
            1584, 1585, 1586, 1587, 1588,
            1638, 1639, 1640, 1641, 1642, 1643,
        )

        val UNITLIST_PROC_ROWS = listOf(
            "ProcScr_GreenTextColor <- gProcScr_GoalDisplay 1245-1249",
            "gProcScr_GoalDisplay <- tree 3 1245-1249",
            "gProcScr_TerrainDisplay <- tree 3 1245-1249",
            "gProcScr_UnitDisplay_MinimugBox <- tree 3 1245-1249",
            "gProcScr_GameControl <- tree 3 1245-1675",
            "gProcScr_PlayerPhase <- gProc_BMapMain 1245-1675",
            "gProc_BMapMain <- tree 2 1245-1675",
            "gProc_MapTask <- tree 4 1245-1675",
            "sProc_BMVSync <- tree 0 1245-1675",
            "ProcScr_GreenTextColor <- sProc_Menu 1250-1264",
            "sProc_Menu <- tree 3 1250-1264",
            "sProc_MenuItem <- sProc_Menu 1250-1264",
            "sProc_MenuItem <- sProc_Menu 1250-1264",
            "sProc_MenuItem <- sProc_Menu 1250-1264",
            "sProc_MenuItem <- sProc_Menu 1250-1264",
            "sProc_MenuItem <- sProc_Menu 1250-1264",
            "sProc_MenuItem <- sProc_Menu 1250-1264",
            "ProcScr_FadeToBlack <- tree 3 1265-1269",
            "ProcScr_UnitListScreen_Field <- tree 3 1265-1650",
            "ProcScr_GreenTextColor <- ProcScr_UnitListScreen_Field 1272-1530",
            "ProcScr_bmview <- ProcScr_UnitListScreen_Field 1275-1530",
            "ProcScr_menu_scroll <- ProcScr_bmview 1275-1530",
            "ProcScr_FadeFromBlack <- tree 3 1278-1282",
            "ProcScr_SlidingWallBg <- tree 0 1278-1530",
            "gProcScr_StatScreen <- ProcScr_UnitListScreen_Field 1531-1582",
            "ProcScr_GreenTextColor <- gProcScr_StatScreen 1537-1582",
            "ProcScr_Mu <- tree 5 1537-1582",
            "gProcScr_SSBgOffsetCtrl <- gProcScr_StatScreen 1539-1582",
            "gProcScr_SSGlowyBlendCtrl <- gProcScr_StatScreen 1539-1582",
            "gProcScr_SSPageNameCtrl <- gProcScr_StatScreen 1539-1582",
            "gProcScr_SSPageNumCtrl <- gProcScr_StatScreen 1539-1582",
            "ProcScr_GreenTextColor <- ProcScr_UnitListScreen_Field 1584-1637",
            "ProcScr_bmview <- ProcScr_UnitListScreen_Field 1586-1637",
            "ProcScr_menu_scroll <- ProcScr_bmview 1586-1637",
            "ProcScr_SlidingWallBg <- tree 0 1589-1637",
            "ProcScr_FadeToBlack <- tree 3 1631-1635",
            "ProcScr_FadeFromBlack <- tree 3 1643-1648",
            "gProcScr_ADJUSTSFROMXI <- gProcScr_PlayerPhase 1652-1652",
            "ProcScr_GreenTextColor <- gProcScr_GoalDisplay 1654-1675",
            "gProcScr_GoalDisplay <- tree 3 1654-1675",
            "gProcScr_TerrainDisplay <- tree 3 1654-1675",
            "gProcScr_UnitDisplay_MinimugBox <- tree 3 1654-1675",
        )
    }
}
