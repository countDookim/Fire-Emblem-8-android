package fe8.testing

import gba.testkit.ReferenceData
import gba.testkit.WatchTrace
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * Inventory (not a port claim, IS-0) of `ram_trace_prologue_statscreen` (`IS-cap1`, Prologue
 * turn-1 suspend resume): map idle `L` cycling (`f1250..1324`), player `R` stat screen on Eirika
 * (`f1325..1354`), page slides 0 -> 1 -> 2 -> 1 -> 0 (`f1355..1474`), unit slides Eirika <-> Seth
 * (`f1475..1564`), help-proc pause spans (`f1565..1780` on Page 0, `f1825..1960` on Page 1; help
 * internals left to IS-2i), `B` return to map (`f1995..2006`), cursor navigation to enemy
 * Soldier 1 `(8,6)` (`f2025..2084`), enemy `R` stat screen + Page 0 -> 1 (`f2085..2144`), and
 * `B` return to map (`f2145..2175`).
 *
 * Proc rows are built with [EnemyPhaseInventoryTest.rows] from the `procs` watch (`f1245..2175`).
 */
class StatScreenInventoryTest {
    private val inventory = EnemyPhaseInventoryTest()
    private val ref = ReferenceData.fromEnvironment()

    private fun openRun(): ReferenceData.Run {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val run = ref.run(RUN)
        assumeTrue(run.hasWatch("procs"), "$RUN has no procs watch")
        return run
    }

    private val names: Map<Int, String> by lazy {
        ProcArrayDump.romNames().also { assumeTrue(it.isNotEmpty(), "decomp nm file not present") }
    }

    private fun dump(procs: WatchTrace, step: Int) = ProcArrayDump.ofWatch(procs, step, names)

    @Test
    @Timeout(300)
    fun `stat screen and map idle proc lifetimes match the procs watch f1245 to f2175`() {
        assertEquals(
            STATSCREEN_PROC_ROWS.sorted(),
            inventory.rows(RUN, FIRST_STEP, LAST_STEP).sorted(),
            "$RUN f$FIRST_STEP..f$LAST_STEP",
        )

        val run = openRun()
        val procs = run.watch("procs")

        // Help-proc pause spans on gProcScr_StatScreen (IS-2i covers HelpBox internals).
        for (step in 1565..1775) {
            val ss = dump(procs, step).find("gProcScr_StatScreen")!!
            assertEquals(11, ss.scrCur, "ss scrCur pause 1 f$step")
            assertEquals(1, ss.u8(PROC_LOCK_CNT), "ss lockCnt pause 1 f$step")
        }
        assertEquals(0, dump(procs, 1776).find("gProcScr_StatScreen")!!.u8(PROC_LOCK_CNT))
        assertEquals(15, dump(procs, 1777).find("gProcScr_StatScreen")!!.scrCur)
        assertEquals(16, dump(procs, 1779).find("gProcScr_StatScreen")!!.scrCur)

        for (step in 1825..1955) {
            val ss = dump(procs, step).find("gProcScr_StatScreen")!!
            assertEquals(11, ss.scrCur, "ss scrCur pause 2 f$step")
            assertEquals(1, ss.u8(PROC_LOCK_CNT), "ss lockCnt pause 2 f$step")
        }
        assertEquals(0, dump(procs, 1956).find("gProcScr_StatScreen")!!.u8(PROC_LOCK_CNT))
        assertEquals(15, dump(procs, 1957).find("gProcScr_StatScreen")!!.scrCur)
        assertEquals(16, dump(procs, 1959).find("gProcScr_StatScreen")!!.scrCur)
    }

    @Test
    @Timeout(300)
    fun `key inputs across f1245 to f2175 match the scripted stat screen sequence`() {
        val run = openRun()
        val observed = (FIRST_STEP..LAST_STEP).mapNotNull { step ->
            val key = run.inputs[step - 1]
            if (key != 0) step to key else null
        }
        assertEquals(EXPECTED_KEY_INPUTS, observed)
    }

    @Test
    @Timeout(300)
    fun `map L unit cycling, cursor navigation, and R entry match gBmSt and PlayerPhase`() {
        val run = openRun()
        val procs = run.watch("procs")
        val bmSt = run.watch("gbmst")

        // Idle at (5,5) -> LEFT f1250 to Eirika (4,5) -> L f1275 to Seth (4,4) -> L f1300 Eirika.
        assertEquals(5 to 5, cursorAt(bmSt, 1249))
        assertEquals(80 to 80, cursorDispAt(bmSt, 1249))
        assertEquals(4 to 5, cursorAt(bmSt, 1250))
        assertEquals(64 to 80, cursorDispAt(bmSt, 1250))
        assertEquals(4 to 4, cursorAt(bmSt, 1275))
        assertEquals(64 to 64, cursorDispAt(bmSt, 1275))
        assertEquals(4 to 5, cursorAt(bmSt, 1300))
        assertEquals(64 to 80, cursorDispAt(bmSt, 1300))
        assertEquals(0, bmSt.u8(1324, BM_GFX_SEMAPHORE))

        val pp1324 = dump(procs, 1324).find("gProcScr_PlayerPhase")!!
        assertEquals(16, pp1324.scrCur)
        assertEquals(0, pp1324.u8(PROC_LOCK_CNT))

        // R at f1325 on Eirika (4,5): BMapDispSuspend increments gameGfxSemaphore, PlayerPhase
        // locks.
        val pp1325 = dump(procs, 1325).find("gProcScr_PlayerPhase")!!
        assertEquals(41, pp1325.scrCur)
        assertEquals(1, pp1325.u8(PROC_LOCK_CNT))
        assertEquals(1, bmSt.u8(1325, BM_GFX_SEMAPHORE))

        // Return from Seth stat screen at f1998: ADJUSTSFROMXI moves cursor from (4,5) to (4,4).
        assertEquals(4 to 5, cursorAt(bmSt, 1998))
        assertEquals(0, bmSt.u8(1998, BM_GFX_SEMAPHORE))
        assertEquals(43, dump(procs, 1999).find("gProcScr_PlayerPhase")!!.scrCur)
        assertEquals(45, dump(procs, 2004).find("gProcScr_PlayerPhase")!!.scrCur)
        assertNotNull(dump(procs, 2004).find("gProcScr_ADJUSTSFROMXI"))
        assertEquals(4 to 4, cursorAt(bmSt, 2004))
        assertEquals(16, dump(procs, 2006).find("gProcScr_PlayerPhase")!!.scrCur)

        // RIGHT x4 + DOWN x2 from (4,4) to enemy Soldier 1 (8,6).
        val navSteps = listOf(
            2025 to (5 to 4),
            2033 to (6 to 4),
            2041 to (7 to 4),
            2049 to (8 to 4),
            2057 to (8 to 5),
            2065 to (8 to 6),
        )
        for ((step, pos) in navSteps) {
            assertEquals(pos, cursorAt(bmSt, step), "cursor at f$step")
        }

        // Enemy R at f2085 and B close at f2145..2156 back to map at (8,6).
        assertEquals(41, dump(procs, 2085).find("gProcScr_PlayerPhase")!!.scrCur)
        assertEquals(1, dump(procs, 2085).find("gProcScr_PlayerPhase")!!.u8(PROC_LOCK_CNT))
        assertEquals(1, bmSt.u8(2085, BM_GFX_SEMAPHORE))
        assertEquals(0, bmSt.u8(2148, BM_GFX_SEMAPHORE))
        assertEquals(43, dump(procs, 2149).find("gProcScr_PlayerPhase")!!.scrCur)
        assertNotNull(dump(procs, 2154).find("gProcScr_ADJUSTSFROMXI"))
        assertEquals(8 to 6, cursorAt(bmSt, 2154))
        assertEquals(16, dump(procs, 2156).find("gProcScr_PlayerPhase")!!.scrCur)
    }

    @Test
    @Timeout(300)
    fun `stat screen open, pages, unit slides, child procs, and close match watches`() {
        val run = openRun()
        val procs = run.watch("procs")
        val ss = run.watch("statscreen")
        val playSt = run.watch("gplayst")

        // Eirika open (f1325..1335): StartStatScreen sets unit = Blue[1], Display sets pageAmt = 3.
        assertEquals(0, ss.u32(1324, SS_UNIT))
        assertEquals(ADDR_UNIT_EIRIKA, ss.u32(1325, SS_UNIT))
        assertEquals(0, ss.u8(1325, SS_PAGE_AMT))
        assertEquals(3, ss.u8(1331, SS_PAGE_AMT))
        assertEquals(0, ss.u8(1331, SS_PAGE))
        assertNotEquals(0, ss.u32(1332, SS_MU))
        assertEquals(15, dump(procs, 1333).find("gProcScr_StatScreen")!!.scrCur)
        assertEquals(16, dump(procs, 1335).find("gProcScr_StatScreen")!!.scrCur)

        // Child procs start at f1333 and GlowBlendCtrl sweeps 0..64..0.
        assertEquals(1, dump(procs, 1333).find("gProcScr_SSGlowyBlendCtrl")!!.u16(GLOW_TIMER))
        assertEquals(64, dump(procs, 1396).find("gProcScr_SSGlowyBlendCtrl")!!.u16(GLOW_TIMER))
        assertEquals(1, dump(procs, 1396).find("gProcScr_SSGlowyBlendCtrl")!!.u16(GLOW_DIR))
        assertEquals(0, dump(procs, 1461).find("gProcScr_SSGlowyBlendCtrl")!!.u16(GLOW_TIMER))
        assertEquals(0, dump(procs, 1461).find("gProcScr_SSGlowyBlendCtrl")!!.u16(GLOW_DIR))

        // Page transitions on Eirika: RIGHT 0->1 (f1355..1367), RIGHT 1->2 (f1385..1397),
        // LEFT 2->1 (f1415..1427), LEFT 1->0 (f1445..1458).
        val eirikaSlides = listOf(
            Triple(1355, 1367, 1 to KEY_RIGHT),
            Triple(1385, 1397, 2 to KEY_RIGHT),
            Triple(1415, 1427, 1 to KEY_LEFT),
            Triple(1445, 1458, 0 to KEY_LEFT),
        )
        for ((first, last, pageAndKey) in eirikaSlides) {
            val (targetPage, key) = pageAndKey
            assertEquals(targetPage, ss.u8(first, SS_PAGE), "page f$first")
            assertEquals(1, ss.u8(first, SS_IN_TRANSITION), "inTrans f$first")
            val slide = dump(procs, first).find("gProcScr_SSPageSlide")!!
            assertEquals(targetPage, slide.u16(EFF_NEW_ITEM), "newItem f$first")
            assertEquals(key, slide.u16(EFF_KEY), "key f$first")
            assertNotNull(dump(procs, last).find("gProcScr_SSPageSlide"), "active f$last")
            assertNull(dump(procs, last + 1).find("gProcScr_SSPageSlide"), "ended f${last + 1}")
            assertEquals(0, ss.u8(last + 1, SS_IN_TRANSITION), "settled f${last + 1}")
        }

        // PageNameCtrl & PageNumCtrl reaction on RIGHT f1355..1368 and LEFT f1415..1428.
        val pn1355 = dump(procs, 1355).find("gProcScr_SSPageNameCtrl")!!
        assertEquals(0, pn1355.u8(PN_PAGE_NUM))
        assertEquals(5, pn1355.u16(PN_Y_SCALE))
        assertEquals(1, dump(procs, 1367).find("gProcScr_SSPageNameCtrl")!!.u8(PN_PAGE_NUM))
        assertEquals(7, dump(procs, 1368).find("gProcScr_SSPageNameCtrl")!!.u16(PN_Y_SCALE))
        val num1355 = dump(procs, 1355).find("gProcScr_SSPageNumCtrl")!!
        assertEquals(222, num1355.u16(PNUM_X_RIGHT))
        assertEquals(30, num1355.u16(PNUM_SPD_RIGHT))
        val num1415 = dump(procs, 1415).find("gProcScr_SSPageNumCtrl")!!
        assertEquals(98, num1415.u16(PNUM_X_LEFT))
        assertEquals(30, num1415.u16(PNUM_SPD_LEFT))

        // Unit slide DOWN f1475..1487 (Eirika -> Seth) and UP f1505..1517 (Seth -> Eirika).
        assertNull(dump(procs, 1475).find("gProcScr_SSGlowyBlendCtrl"))
        assertEquals(1, dump(procs, 1475).find("gProcScr_SSUnitSlide")!!.u32(EFF_DIRECTION))
        assertEquals(
            listOf(0, -5, -14, -32, -60, -60, -60, 49, 25, 10, 3, 0, 0, 0),
            (1475..1488).map { s16(ss, it, SS_Y_DISP_OFF) },
        )
        assertEquals(ADDR_UNIT_SETH, ss.u32(1480, SS_UNIT))
        assertEquals(0, ss.u8(1488, SS_IN_TRANSITION))
        assertNotNull(dump(procs, 1488).find("gProcScr_SSGlowyBlendCtrl"))

        assertEquals(-1, dump(procs, 1505).find("gProcScr_SSUnitSlide")!!.u32(EFF_DIRECTION))
        assertEquals(
            listOf(0, 5, 14, 32, 60, 60, 60, -49, -25, -10, -3, 0, 0, 0),
            (1505..1518).map { s16(ss, it, SS_Y_DISP_OFF) },
        )
        assertEquals(ADDR_UNIT_EIRIKA, ss.u32(1510, SS_UNIT))
        assertEquals(0, ss.u8(1518, SS_IN_TRANSITION))

        // Second DOWN slide (f1535..1547) returns to Seth before help boxes and Page 1 -> 0 -> B.
        assertEquals(ADDR_UNIT_SETH, ss.u32(1540, SS_UNIT))
        assertEquals(0, ss.u8(1548, SS_IN_TRANSITION))
        assertEquals(1, ss.u8(1809, SS_PAGE))
        assertEquals(0, ss.u8(1989, SS_PAGE))

        // Close Seth stat screen on Page 0 (f1995..1997): chapterStateBits & 3 == 0, unitId = 1.
        assertEquals(18, dump(procs, 1996).find("gProcScr_StatScreen")!!.scrCur)
        assertNull(dump(procs, 1998).find("gProcScr_StatScreen"))
        assertEquals(0, playSt.u8(1998, PLAYST_CHAPTER_STATE_BITS))
        assertEquals(1, sStatScreenUid(run.region("r01998", "ewram")))

        // Enemy Soldier 1 (8,6): R f2085 (Page 0) -> RIGHT f2115 (Page 1) -> B f2145 (no UP/DOWN).
        assertEquals(ADDR_UNIT_SOLDIER1, ss.u32(2085, SS_UNIT))
        assertEquals(0, ss.u8(2094, SS_PAGE))
        assertEquals(3, ss.u8(2094, SS_PAGE_AMT))
        assertEquals(1, ss.u8(2115, SS_PAGE))
        assertEquals(1, ss.u8(2115, SS_IN_TRANSITION))
        assertEquals(0, ss.u8(2128, SS_IN_TRANSITION))
        assertEquals(18, dump(procs, 2146).find("gProcScr_StatScreen")!!.scrCur)
        assertNull(dump(procs, 2148).find("gProcScr_StatScreen"))
        assertEquals(1, playSt.u8(2148, PLAYST_CHAPTER_STATE_BITS))
        assertEquals(0x82, sStatScreenUid(run.region("r02148", "ewram")))
    }

    @Test
    @Timeout(300)
    fun `display buffers, BWL early exit, PidStats, and BattleActor stats match EWRAM dumps`() {
        val run = openRun()

        // DisplayBwl exits early on first playthrough (Eirika/Seth) and non-blue (Soldier 1):
        // gUiTmScratchA row 14 stays zeroed on all three units' Page 0.
        for (dumpName in listOf("r01335", "r01488", "r02094")) {
            val ewram = run.region(dumpName, "ewram")
            val row14 = (0 until 18).map { col ->
                u16(ewram, ADDR_SCRATCH_A - EWRAM_BASE + (14 * 32 + col) * 2)
            }
            assertTrue(row14.all { it == 0 }, "DisplayBwl row 14 zero in $dumpName")
        }

        // DisplayPage2 on Eirika (r01398): physical weapon ranks drawn, support list empty.
        val ew1398 = run.region("r01398", "ewram")
        val rankTiles = (1..4).sumOf { row ->
            (0 until 18).count { col ->
                u16(ew1398, ADDR_SCRATCH_A - EWRAM_BASE + (row * 32 + col) * 2) != 0
            }
        }
        val supportTiles = (6..15).sumOf { row ->
            (0 until 18).count { col ->
                u16(ew1398, ADDR_SCRATCH_A - EWRAM_BASE + (row * 32 + col) * 2) != 0
            }
        }
        assertTrue(rankTiles > 0, "Page 2 weapon rank tiles drawn")
        assertEquals(0, supportTiles, "Page 2 support list empty at 0 support level")

        // PidStatsAddStatViewAmt increments Eirika once at StartStatScreen f1325.
        val pidBefore = u32(run.region("r01244", "ewram"), ADDR_PID_STATS - EWRAM_BASE + 4)
        val pidAfterOpen = u32(run.region("f01325", "ewram"), ADDR_PID_STATS - EWRAM_BASE + 4)
        val pidAfterEnd = u32(run.region("r02094", "ewram"), ADDR_PID_STATS - EWRAM_BASE + 4)
        assertEquals(0, pidBefore)
        assertEquals(1, pidAfterOpen)
        assertEquals(1, pidAfterEnd)

        // BattleGenerateUiStats in DisplayLeftPanel populates gBattleActor UI battle stats.
        assertEquals(listOf(11, 113, 23, 14), battleActorUiStats(run.region("r01335", "ewram")))
        assertEquals(listOf(22, 107, 37, 6), battleActorUiStats(run.region("r01488", "ewram")))
        assertEquals(listOf(13, 77, 2, 0), battleActorUiStats(run.region("r02094", "ewram")))
    }

    @Test
    @Timeout(300)
    fun `display dump timestamps, hardware registers, and calls txt match IS-cap1`() {
        val run = openRun()
        val fullFrames = run.dumps.entries
            .filter { it.key.startsWith("f") }
            .map { it.value }
        assertEquals(EXPECTED_FULL_DUMP_FRAMES, fullFrames)

        for (frame in EXPECTED_FULL_DUMP_FRAMES) {
            val stem = "f%05d".format(frame)
            for (ext in listOf("vram.bin", "pal.bin", "oam.bin", "frame.rgb")) {
                assertTrue(File(ref.root, "$RUN/$stem.$ext").isFile, "missing $stem.$ext")
            }
        }
        val ramFrames = run.dumps.entries
            .filter { it.key.startsWith("r") }
            .map { it.value }
        assertEquals(69, ramFrames.size)

        // Portrait palette (BG palette 2) differs between named (Eirika) and generic (Soldier 1).
        val palEirika = run.region("f01350", "pal")
        val palSoldier = run.region("f02110", "pal")
        assertNotEquals(
            palEirika.slice(2 * 32 until 3 * 32),
            palSoldier.slice(2 * 32 until 3 * 32),
        )

        // Window 0 and BG layer setup during settled StatScreen vs UnitSlide vs map return.
        val io1350 = run.region("f01350", "io")
        assertEquals(0x3F00, u16(io1350, 0x00)) // DISPCNT: BG0..3 + OBJ + WIN0
        assertEquals(0x6062, u16(io1350, 0x40)) // WIN0H (96..98)
        assertEquals(0x00A0, u16(io1350, 0x44)) // WIN0V (0..160)
        assertEquals(0x2038, u16(io1350, 0x48)) // WININ
        assertEquals(0x203F, u16(io1350, 0x4A)) // WINOUT
        assertEquals(0x0862, u16(io1350, 0x50)) // BLDCNT (GlowBlendCtrl)

        val io1481 = run.region("f01481", "io")
        assertEquals(0x3D00, u16(io1481, 0x00)) // BG1 disabled during UnitSlide
        assertEquals(0x1768, u16(io1481, 0x50)) // UnitSlide blend targets

        // Affine matrix 8 in OAM is identity on idle (256, 256) and scaled on PageNameCtrl slide.
        assertEquals(256 to 256, affine8PaPd(run.region("f01350", "oam")))
        assertEquals(256 to 1560, affine8PaPd(run.region("f01361", "oam")))
        assertEquals(256 to 1560, affine8PaPd(run.region("f01391", "oam")))

        val callsFile = File(ref.root, "$RUN/calls.txt")
        assumeTrue(callsFile.isFile, "$RUN has no calls.txt")
        val lines = callsFile.readLines().filter { it.isNotBlank() }
        assertEquals(210, lines.size)

        val counts = lines
            .map { it.split(" ")[0] }
            .filter { it.endsWith("_entry") }
            .groupingBy { tag ->
                val parts = tag.removePrefix("call_").removeSuffix("_entry").split("_")
                parts.dropLast(1).joinToString("_")
            }
            .eachCount()
        assertEquals(
            mapOf(
                "StartStatScreen" to 2,
                "StatScreen_Display" to 5,
                "PageSlide_OnLoop" to 91,
                "UnitSlide_InitFadeOut" to 3,
                "StartStatScreenHelp" to 2,
                "StartMovingHelpBox" to 2,
            ),
            counts,
        )
        assertArrayEquals(
            listOf(1325, 2085).toIntArray(),
            entryFrames(lines, "StartStatScreen").toIntArray(),
        )
        assertArrayEquals(
            listOf(1331, 1480, 1510, 1540, 2091).toIntArray(),
            entryFrames(lines, "StatScreen_Display").toIntArray(),
        )
        assertArrayEquals(
            listOf(1475, 1505, 1535).toIntArray(),
            entryFrames(lines, "UnitSlide_InitFadeOut").toIntArray(),
        )
        assertArrayEquals(
            listOf(1565, 1825).toIntArray(),
            entryFrames(lines, "StartStatScreenHelp").toIntArray(),
        )
    }

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"
        const val FIRST_STEP = 1245
        const val LAST_STEP = 2175

        const val EWRAM_BASE = 0x02000000
        const val ADDR_SCRATCH_A = 0x02003D2C
        const val ADDR_UNIT_SETH = 0x0202BE4C
        const val ADDR_UNIT_EIRIKA = 0x0202BE94
        const val ADDR_UNIT_SOLDIER1 = 0x0202D004
        const val ADDR_STATSCREEN_INFO = 0x0203E764
        const val ADDR_PID_STATS = 0x0203E894
        const val ADDR_BATTLE_ACTOR = 0x0203A4EC

        const val KEY_B = 0x0002
        const val KEY_RIGHT = 0x0010
        const val KEY_LEFT = 0x0020
        const val KEY_UP = 0x0040
        const val KEY_DOWN = 0x0080
        const val KEY_R = 0x0100
        const val KEY_L = 0x0200

        const val PROC_LOCK_CNT = 0x28

        const val SS_PAGE = 0x00
        const val SS_PAGE_AMT = 0x01
        const val SS_Y_DISP_OFF = 0x06
        const val SS_IN_TRANSITION = 0x08
        const val SS_UNIT = 0x0C
        const val SS_MU = 0x10

        const val EFF_DIRECTION = 0x38
        const val EFF_NEW_ITEM = 0x4A
        const val EFF_KEY = 0x52
        const val GLOW_TIMER = 0x4C
        const val GLOW_DIR = 0x4E

        const val PNUM_X_LEFT = 0x2A
        const val PNUM_X_RIGHT = 0x2C
        const val PNUM_SPD_LEFT = 0x32
        const val PNUM_SPD_RIGHT = 0x34
        const val PN_PAGE_NUM = 0x36
        const val PN_Y_SCALE = 0x38

        const val BM_GFX_SEMAPHORE = 0x02
        const val BM_CURSOR_X = 0x14
        const val BM_CURSOR_Y = 0x16
        const val BM_CURSOR_DISP_X = 0x1C
        const val BM_CURSOR_DISP_Y = 0x1E
        const val PLAYST_CHAPTER_STATE_BITS = 0x14

        fun u16(bytes: ByteArray, offset: Int): Int =
            (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

        fun s16(bytes: ByteArray, offset: Int): Int = u16(bytes, offset).toShort().toInt()

        fun u32(bytes: ByteArray, offset: Int): Int =
            u16(bytes, offset) or (u16(bytes, offset + 2) shl 16)

        fun s16(trace: WatchTrace, step: Int, offset: Int): Int =
            trace.u16(step, offset).toShort().toInt()

        fun cursorAt(bmSt: WatchTrace, step: Int): Pair<Int, Int> =
            s16(bmSt, step, BM_CURSOR_X) to s16(bmSt, step, BM_CURSOR_Y)

        fun cursorDispAt(bmSt: WatchTrace, step: Int): Pair<Int, Int> =
            s16(bmSt, step, BM_CURSOR_DISP_X) to s16(bmSt, step, BM_CURSOR_DISP_Y)

        fun sStatScreenUid(ewram: ByteArray): Int =
            ewram[ADDR_STATSCREEN_INFO - EWRAM_BASE + 1].toInt() and 0xFF

        fun battleActorUiStats(ewram: ByteArray): List<Int> {
            val base = ADDR_BATTLE_ACTOR - EWRAM_BASE
            return listOf(0x5A, 0x60, 0x62, 0x66).map { s16(ewram, base + it) }
        }

        fun affine8PaPd(oam: ByteArray): Pair<Int, Int> {
            val base = 8 * 32
            return s16(oam, base + 6) to s16(oam, base + 30)
        }

        fun entryFrames(lines: List<String>, fnName: String): List<Int> {
            val prefix = "call_${fnName}_"
            return lines
                .map { it.split(" ") }
                .filter { it[0].startsWith(prefix) && it[0].endsWith("_entry") }
                .map { it[1].toInt() }
        }

        val EXPECTED_KEY_INPUTS = listOf(
            1250 to KEY_LEFT,
            1275 to KEY_L,
            1300 to KEY_L,
            1325 to KEY_R,
            1355 to KEY_RIGHT,
            1385 to KEY_RIGHT,
            1415 to KEY_LEFT,
            1445 to KEY_LEFT,
            1475 to KEY_DOWN,
            1505 to KEY_UP,
            1535 to KEY_DOWN,
            1565 to KEY_R,
            1595 to KEY_LEFT,
            1625 to KEY_DOWN,
            1655 to KEY_RIGHT,
            1685 to KEY_RIGHT,
            1715 to KEY_UP,
            1745 to KEY_LEFT,
            1775 to KEY_B,
            1795 to KEY_RIGHT,
            1825 to KEY_R,
            1855 to KEY_DOWN,
            1885 to KEY_DOWN,
            1955 to KEY_B,
            1975 to KEY_LEFT,
            1995 to KEY_B,
            2025 to KEY_RIGHT,
            2033 to KEY_RIGHT,
            2041 to KEY_RIGHT,
            2049 to KEY_RIGHT,
            2057 to KEY_DOWN,
            2065 to KEY_DOWN,
            2085 to KEY_R,
            2115 to KEY_RIGHT,
            2145 to KEY_B,
        )

        val EXPECTED_FULL_DUMP_FRAMES = listOf(
            1248, 1295, 1320, 1325, 1350, 1361, 1380, 1391, 1410, 1440, 1470,
            1481, 1500, 1511, 1530, 1560, 1590, 1620, 1650, 1680, 1710, 1740,
            1770, 1790, 1820, 1850, 1880, 1950, 2020, 2080, 2110, 2140, 2175,
        )

        val STATSCREEN_PROC_ROWS = listOf(
            "gProcScr_GameControl <- tree 3 1245-2175",
            "sProc_BMVSync <- tree 0 1245-2175",
            "gProc_BMapMain <- tree 2 1245-2175",
            "gProc_MapTask <- tree 4 1245-2175",
            "gProcScr_PlayerPhase <- gProc_BMapMain 1245-2175",
            "ProcScr_GreenTextColor <- gProcScr_GoalDisplay 1245-1324",
            "gProcScr_GoalDisplay <- tree 3 1245-1324",
            "gProcScr_TerrainDisplay <- tree 3 1245-1324",
            "gProcScr_UnitDisplay_MinimugBox <- tree 3 1245-1324",
            "ProcScr_Mu <- tree 5 1255-1274",
            "ProcScr_Mu <- tree 5 1280-1299",
            "ProcScr_Mu <- tree 5 1305-1324",
            "gProcScr_StatScreen <- gProcScr_PlayerPhase 1325-1997",
            "ProcScr_GreenTextColor <- gProcScr_StatScreen 1331-1997",
            "ProcScr_Mu <- tree 5 1331-1997",
            "gProcScr_SSGlowyBlendCtrl <- gProcScr_StatScreen 1333-1474",
            "gProcScr_SSPageNameCtrl <- gProcScr_StatScreen 1333-1997",
            "gProcScr_SSPageNumCtrl <- gProcScr_StatScreen 1333-1997",
            "gProcScr_SSBgOffsetCtrl <- gProcScr_StatScreen 1333-1997",
            "gProcScr_SSPageSlide <- gProcScr_StatScreen 1355-1367",
            "gProcScr_SSPageSlide <- gProcScr_StatScreen 1385-1397",
            "gProcScr_SSPageSlide <- gProcScr_StatScreen 1415-1427",
            "gProcScr_SSPageSlide <- gProcScr_StatScreen 1445-1458",
            "gProcScr_SSUnitSlide <- gProcScr_StatScreen 1475-1487",
            "gProcScr_SSGlowyBlendCtrl <- tree 3 1488-1504",
            "gProcScr_SSUnitSlide <- gProcScr_StatScreen 1505-1517",
            "gProcScr_SSGlowyBlendCtrl <- tree 3 1518-1534",
            "gProcScr_SSUnitSlide <- gProcScr_StatScreen 1535-1547",
            "gProcScr_SSGlowyBlendCtrl <- tree 3 1548-1997",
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
            "gProcScr_SSPageSlide <- gProcScr_StatScreen 1795-1808",
            "gProcScr_HelpBoxMoveCtrl <- gProcScr_StatScreen 1825-1955",
            "gProcScr_HelpBox <- tree 3 1826-1960",
            "ProcScr_HelpBoxIntro <- tree 3 1826-1833",
            "gProcScr_HelpBoxTextScroll <- tree 3 1834-1836",
            "ProcScr_HelpBoxIntro <- tree 3 1856-1863",
            "gProcScr_HelpBoxTextScroll <- tree 3 1864-1866",
            "ProcScr_HelpBoxIntro <- tree 3 1886-1893",
            "gProcScr_HelpBoxTextScroll <- tree 3 1894-1947",
            "gProcScr_SSPageSlide <- gProcScr_StatScreen 1975-1988",
            "gProcScr_ADJUSTSFROMXI <- gProcScr_PlayerPhase 2004-2004",
            "ProcScr_GreenTextColor <- gProcScr_GoalDisplay 2006-2084",
            "gProcScr_UnitDisplay_MinimugBox <- tree 3 2006-2084",
            "gProcScr_GoalDisplay <- tree 3 2006-2084",
            "gProcScr_TerrainDisplay <- tree 3 2006-2084",
            "ProcScr_Mu <- tree 5 2011-2024",
            "gProcScr_StatScreen <- gProcScr_PlayerPhase 2085-2147",
            "ProcScr_GreenTextColor <- gProcScr_StatScreen 2091-2147",
            "ProcScr_Mu <- tree 5 2092-2147",
            "gProcScr_SSPageNameCtrl <- gProcScr_StatScreen 2094-2147",
            "gProcScr_SSPageNumCtrl <- gProcScr_StatScreen 2094-2147",
            "gProcScr_SSBgOffsetCtrl <- gProcScr_StatScreen 2094-2147",
            "gProcScr_SSGlowyBlendCtrl <- gProcScr_StatScreen 2094-2147",
            "gProcScr_SSPageSlide <- gProcScr_StatScreen 2115-2127",
            "gProcScr_ADJUSTSFROMXI <- gProcScr_PlayerPhase 2154-2154",
            "gProcScr_UnitDisplay_MinimugBox <- tree 3 2156-2175",
            "gProcScr_GoalDisplay <- tree 3 2156-2175",
            "gProcScr_TerrainDisplay <- tree 3 2156-2175",
            "ProcScr_GreenTextColor <- gProcScr_GoalDisplay 2156-2175",
        )
    }
}
