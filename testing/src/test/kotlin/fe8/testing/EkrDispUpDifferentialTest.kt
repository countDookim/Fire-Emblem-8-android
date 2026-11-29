package fe8.testing

import fe8.game.RomView
import fe8.game.bm.EkrDispUP
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.core.math.Interpolate
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout
import java.io.File

/**
 * Differential verification of [EkrDispUP] (`gProc_ekrDispUP` / `src/banim-ekrdispup.c`)
 * against `ram_trace_prologue_attack` (`f1479..f2009`, BA-p9c).
 *
 * `NewEkrDispUP` starts `gProc_ekrDispUP` on `PROC_TREE_5` at `f1480`; `ProcScr_ekrNamewinAppear`
 * (`TREE_3`) drives `EkrDispUP_SetPositionUnsync`, `UnsyncEkrDispUP`, `SyncEkrDispUP`, and
 * `EndEkrDispUP` (`f2001`), while `efxHitQuake` (`TREE_3`) drives `EkrDispUP_SetPositionSync`
 * across the 24 quake steps (`+-3`). `TREE_3` runs before `TREE_5` in both `MainUpdate_8055C68`
 * and `InBattleMainRoutine`; VBlank spillover / documented no-run steps (`f1480..1481`,
 * `f1483..1484`, `f1582`, `f1752`, `f1789`, `f1994..1995`, `f1997`) are skipped for `TREE_5`.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(120)
class EkrDispUpDifferentialTest {
    private var steps: Map<Int, Step>? = null
    private var rom: RomView? = null

    @AfterAll
    fun release() {
        steps = null
        rom = null
    }

    private fun u8(e: ByteArray, a: Int): Int = e[a - EWRAM].toInt() and 0xFF
    private fun u16(e: ByteArray, a: Int): Int = u8(e, a) or (u8(e, a + 1) shl 8)
    private fun s16(e: ByteArray, a: Int): Int = u16(e, a).toShort().toInt()
    private fun u32(e: ByteArray, a: Int): Int = u16(e, a) or (u16(e, a + 2) shl 16)

    private fun readDispUpProc(proc: ProcArrayDump.Proc, funcs: Map<Int, String>): DispUpState {
        val fn = proc.u32(0x0C)
        return DispUpState(
            cb = if (fn == 0) null else funcs[fn],
            cursor = proc.scrCur,
            sync = proc.u8(0x29),
            asnyc = proc.u8(0x2A),
            xU16 = proc.u16(0x32),
            yU16 = proc.u16(0x3A),
            unk4C = proc.u32(0x4C),
            unk50 = proc.u32(0x50),
        )
    }

    private fun readDispUpRaw(
        ewram: ByteArray,
        addr: Int,
        funcs: Map<Int, String>,
    ): DispUpState {
        val fn = u32(ewram, addr + 0x0C)
        val scr = u32(ewram, addr)
        return DispUpState(
            cb = if (fn == 0) null else funcs[fn],
            cursor = if (scr == 0) 0 else (u32(ewram, addr + 4) - scr) / 8,
            sync = u8(ewram, addr + 0x29),
            asnyc = u8(ewram, addr + 0x2A),
            xU16 = u16(ewram, addr + 0x32),
            yU16 = u16(ewram, addr + 0x3A),
            unk4C = u32(ewram, addr + 0x4C),
            unk50 = u32(ewram, addr + 0x50),
        )
    }

    private fun loadRom(): RomView? {
        rom?.let { return it }
        val assetsDir = System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets"
        val romFile = File(assetsDir, "baserom.gba")
        if (!romFile.isFile) return null
        return RomView.ofRom(romFile.readBytes()).also { rom = it }
    }

    private fun load(): Map<Int, Step> {
        steps?.let { return it }
        val ref = ReferenceData.fromEnvironment()
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val names = ProcArrayDump.romNames()
        val nm = ProcArrayDump.nmFile()
        assumeTrue(names.isNotEmpty() && nm != null, "decomp nm file not present")
        val funcs = HashMap<Int, String>()
        nm!!.forEachLine { line ->
            val p = line.split(" ")
            if (p.size >= 4 && p[2] == "T") funcs[p[0].toLong(16).toInt() or 1] = p[3]
        }

        val capture = ref.run(RUN)
        val byStep = capture.dumps.entries.associate { it.value to it.key }
        val f1480Ewram = capture.region(byStep.getValue(1480), "ewram")
        val dispUpSlotAddr = u32(f1480Ewram, GP_PROC_EKR_DISP_UP)

        val out = HashMap<Int, Step>(LAST_STEP - FIRST_STEP + 1)
        for (n in FIRST_STEP..LAST_STEP) {
            val e = capture.region(byStep.getValue(n), "ewram")
            val all = ProcArrayDump.ofEwram(e, names)
            val dp = all.find("gProc_ekrDispUP")
            val nw = all.find("ProcScr_ekrNamewinAppear")
            val bg0Tiles = IntArray(BG0_WIDTH * BG0_HEIGHT) { idx ->
                val row = idx / BG0_WIDTH
                val col = idx % BG0_WIDTH
                u16(e, BG0_TILEMAP + (row * BG0_STRIDE + col) * 2)
            }
            out[n] = Step(
                gpDispUp = u32(e, GP_PROC_EKR_DISP_UP),
                dispUp = dp?.let { readDispUpProc(it, funcs) },
                namewin = nw?.let {
                    val fn = it.u32(0x0C)
                    NamewinState(
                        cb = if (fn == 0) null else funcs[fn],
                        timer = it.u16(0x2C).toShort().toInt(),
                        terminator = it.u16(0x2E).toShort().toInt(),
                        type = it.u32(0x44),
                        ymaxName = it.u32(0x48),
                    )
                },
                distanceType = s16(e, DISTANCE_TYPE),
                quakeX = s16(e, BG0_QUAKE),
                quakeY = s16(e, BG0_QUAKE + 2),
                quake2X = s16(e, BG2_QUAKE),
                quake2Y = s16(e, BG2_QUAKE + 2),
                bg0PanelTiles = bg0Tiles,
                reusedSlot = if (n == 1479 || n == 2001) {
                    readDispUpRaw(e, dispUpSlotAddr, funcs)
                } else {
                    null
                },
            )
        }
        steps = out
        return out
    }

    private fun assertMatches(stepNum: Int, expected: DispUpState, actual: EkrDispUP) {
        assertEquals(true, actual.active, "f$stepNum active")
        assertNotNull(actual.gpProcEkrDispUP, "f$stepNum gpProcEkrDispUP")
        assertEquals(expected.cursor, actual.cursor, "f$stepNum cursor")
        val actualCb = if (actual.callback == EkrDispUP.Callback.MAIN) "ekrDispUPMain" else null
        assertEquals(expected.cb, actualCb, "f$stepNum cb")
        assertEquals(expected.sync, actual.sync, "f$stepNum sync")
        assertEquals(expected.asnyc, actual.asnyc, "f$stepNum asnyc")
        assertEquals(expected.xU16, actual.x, "f$stepNum x")
        assertEquals(expected.yU16, actual.y, "f$stepNum y")
        assertEquals(expected.unk4C, actual.unk4C, "f$stepNum unk4C")
        assertEquals(expected.unk50, actual.unk50, "f$stepNum unk50")
    }

    @Test
    @VerifiesPort(
        "NewEkrDispUP",
        "EndEkrDispUP",
        "EkrDispUpClear4C50",
        "EkrDispUP_SetPositionUnsync",
        "SyncEkrDispUP",
        "UnsyncEkrDispUP",
        "UnAsyncEkrDispUP",
    )
    fun `dispup lifecycle, position slides, sync transitions and end against prologue attack`() {
        val s = load()
        val f1479 = s.getValue(1479)
        assertNull(f1479.dispUp, "f1479 gProc_ekrDispUP absent")
        assertEquals(0, f1479.gpDispUp, "f1479 gpProcEkrDispUP")

        val dispUp = EkrDispUP()
        assertNull(dispUp.gpProcEkrDispUP, "pre-start gpProcEkrDispUP")
        assertEquals(false, dispUp.active, "pre-start active")
        assertEquals(0, dispUp.cursor, "pre-start cursor")
        assertNull(dispUp.callback, "pre-start callback")

        // Seed stale slot garbage (including f1479's y = 2137) to verify NewEkrDispUP clears all.
        val stale = f1479.reusedSlot!!
        dispUp.sync = 1
        dispUp.asnyc = 1
        dispUp.x = 0x1234
        dispUp.y = stale.yU16
        dispUp.unk4C = 1
        dispUp.unk50 = 1

        dispUp.newEkrDispUp()
        val f1480 = s.getValue(1480)
        assertSame(dispUp, dispUp.gpProcEkrDispUP, "f1480 gpProcEkrDispUP")
        assertMatches(1480, f1480.dispUp!!, dispUp)

        // Slide-in: NewEkrNamewinAppear(0, 0xB, 0) sets (0, -49) and unsyncs; EkrNamewinAppearMain
        // interpolates -49 -> 0 across f1486..1496.
        val f1482 = s.getValue(1482)
        val nwStart = f1482.namewin!!
        assertEquals(0, nwStart.type)
        dispUp.setPositionUnsync(0, nwStart.ymaxName)
        dispUp.unsyncEkrDispUp()
        assertMatches(1482, f1482.dispUp!!, dispUp)
        val slideInY = ArrayList<Int>()
        slideInY += dispUp.y.toShort().toInt()
        for (n in 1483..1496) {
            val prevNw = s.getValue(n - 1).namewin!!
            val post = s.getValue(n)
            val nw = post.namewin!!
            if (nw.cb == "EkrNamewinAppearMain" && nw.timer > prevNw.timer) {
                val iy = Interpolate.interpolate(
                    Interpolate.SQUARE,
                    nw.ymaxName,
                    0,
                    nw.timer,
                    nw.terminator,
                )
                dispUp.setPositionUnsync(0, iy)
            }
            assertMatches(n, post.dispUp!!, dispUp)
            slideInY += dispUp.y.toShort().toInt()
        }
        assertEquals(
            listOf(-49, -49, -49, -49, -49, -48, -46, -43, -39, -35, -30, -24, -17, -9, 0),
            slideInY,
            "f1482..1496 slide-in y",
        )

        // f1497: EkrNamewinAppearMain finishes and calls SyncEkrDispUP (0 -> 1).
        val f1497 = s.getValue(1497)
        assertNull(f1497.namewin!!.cb)
        dispUp.syncEkrDispUp()
        assertMatches(1497, f1497.dispUp!!, dispUp)

        // f1989: ekrBattle_PostDragonStatusEffect starts NewEkrNamewinAppear(2, 7, 0).
        // Check both UnsyncEkrDispUP and EkrDispUP_SetPositionUnsync clear sync 1 -> 0.
        val f1988 = s.getValue(1988)
        val f1989 = s.getValue(1989)
        assertMatches(1988, f1988.dispUp!!, dispUp)
        dispUp.unsyncEkrDispUp()
        assertEquals(f1989.dispUp!!.sync, dispUp.sync, "f1989 unsyncEkrDispUp sync")
        dispUp.sync = f1988.dispUp.sync
        dispUp.setPositionUnsync(0, 0)
        assertEquals(f1989.dispUp.sync, dispUp.sync, "f1989 setPositionUnsync sync")
        dispUp.unsyncEkrDispUp()
        assertMatches(1989, f1989.dispUp, dispUp)

        // f1990..2000: slide-out Interpolate(RSQUARE, 0, -49, t, 7).
        for (n in 1990..2000) {
            val prevNw = s.getValue(n - 1).namewin!!
            val post = s.getValue(n)
            val nw = post.namewin!!
            if (nw.cb == "EkrNamewinAppearMain" && nw.timer > prevNw.timer) {
                val iy = Interpolate.interpolate(
                    Interpolate.RSQUARE,
                    0,
                    nw.ymaxName,
                    nw.timer,
                    nw.terminator,
                )
                dispUp.setPositionUnsync(0, iy)
            }
            assertMatches(n, post.dispUp!!, dispUp)
        }

        // f2001: EkrNamewinAppearMain (type == 2) calls SyncEkrDispUP() then EndEkrDispUP().
        // EndEkrDispUP calls Proc_End(gpProcEkrDispUP) without clearing gpProcEkrDispUP.
        val f2000 = s.getValue(2000)
        val f2001 = s.getValue(2001)
        assertNotNull(f2000.dispUp, "f2000 gProc_ekrDispUP present")
        assertNull(f2001.dispUp, "f2001 gProc_ekrDispUP gone")
        assertNull(f2001.namewin!!.cb)
        dispUp.syncEkrDispUp()
        dispUp.endEkrDispUp()
        assertEquals(false, dispUp.active, "f2001 active")
        assertNull(dispUp.callback, "f2001 callback")
        assertEquals(2, dispUp.cursor, "f2001 cursor stays 2")
        assertSame(dispUp, dispUp.gpProcEkrDispUP, "f2001 gpProcEkrDispUP stays stale")
        assertEquals(f1480.gpDispUp, f2001.gpDispUp, "f2001 dump gpProcEkrDispUP stays stale")
        assertEquals(f2001.reusedSlot!!.sync, dispUp.sync, "f2001 sync")
        assertEquals(f2001.reusedSlot.yU16, dispUp.y, "f2001 y")

        for (n in 2002..LAST_STEP) {
            val post = s.getValue(n)
            assertNull(post.dispUp, "f$n gProc_ekrDispUP stays gone")
            assertEquals(f2001.gpDispUp, post.gpDispUp, "f$n gpProcEkrDispUP stays stale")
        }
    }

    @Test
    @VerifiesPort("EkrDispUP_SetPositionSync", "ekrDispUPMain")
    fun `ekrDispUPMain and setPositionSync across prologue attack f1480 to f2001`() {
        val s = load()
        val romView = loadRom()
        var curEnv = s.getValue(1479)
        val stepCalls = ArrayList<String>()
        val stepLeftArgs = ArrayList<List<Int>>()
        val stepRightArgs = ArrayList<List<Int>>()
        val bg0Sim = IntArray(BG0_WIDTH * BG0_HEIGHT) { BG0_CHR_BASE }

        val env = object : EkrDispUP.Env {
            override val distanceType: Int get() = curEnv.distanceType
        }

        val hooks = object : EkrDispUP.Hooks {
            override fun fillBgRect(tileOffset: Int, width: Int, height: Int, pal: Int, chr: Int) {
                stepCalls += "fillBgRect($tileOffset,$width,$height,$pal,$chr)"
                assertEquals(0, tileOffset, "fillBgRect tileOffset")
                assertEquals(BG0_WIDTH, width, "fillBgRect width")
                assertEquals(BG0_HEIGHT, height, "fillBgRect height")
                assertEquals(0, pal, "fillBgRect pal")
                assertEquals(BG0_CHR_BASE, chr, "fillBgRect chr")
                val fill = ((pal and 0xF) shl 12) or (chr and 0x3FF)
                for (r in 0 until height) {
                    for (c in 0 until width) {
                        bg0Sim[r * BG0_WIDTH + c] = fill
                    }
                }
            }

            override fun copyBgPanelLeft(iy: Int, ix1: Int, height: Int, mapIdx: Int) {
                stepCalls += "copyBgPanelLeft($iy,$ix1,$height,$mapIdx)"
                stepLeftArgs += listOf(iy, ix1, height, mapIdx)
                copyRomPanel(romView, bg0Sim, ROM_PANEL_LEFT, mapIdx, iy, ix1, height, pal = 2)
            }

            override fun copyBgPanelRight(iy: Int, ix2: Int, height: Int, mapIdx: Int) {
                stepCalls += "copyBgPanelRight($iy,$ix2,$height,$mapIdx)"
                stepRightArgs += listOf(iy, ix2, height, mapIdx)
                copyRomPanel(romView, bg0Sim, ROM_PANEL_RIGHT, mapIdx, iy, ix2, height, pal = 3)
            }

            override fun enableBg0Sync() {
                stepCalls += "enableBg0Sync"
            }
        }

        val dispUp = EkrDispUP(env, hooks)
        val bg0RedrawSteps = ArrayList<Int>()
        val panelCopySteps = ArrayList<Int>()
        val quakeSteps = ArrayList<Pair<Int, Int>>()

        for (n in 1480..2001) {
            val step = s.getValue(n)
            val prev = s.getValue(n - 1)
            stepCalls.clear()
            stepLeftArgs.clear()
            stepRightArgs.clear()

            var mainRan = false
            when (n) {
                1480 -> dispUp.newEkrDispUp()
                1481 -> Unit // InitBattleScreen VBlank spillover before TREE_5 runs.
                1482 -> {
                    dispUp.setPositionUnsync(0, step.namewin!!.ymaxName)
                    dispUp.unsyncEkrDispUp()
                    curEnv = step
                    dispUp.ekrDispUPMain()
                    mainRan = true
                }
                in 1483..1496 -> {
                    val nw = step.namewin!!
                    if (nw.cb == "EkrNamewinAppearMain" && nw.timer > prev.namewin!!.timer) {
                        val iy = Interpolate.interpolate(
                            Interpolate.SQUARE,
                            nw.ymaxName,
                            0,
                            nw.timer,
                            nw.terminator,
                        )
                        dispUp.setPositionUnsync(0, iy)
                    }
                    if (n !in ENTRY_NO_RUN) {
                        curEnv = step
                        dispUp.ekrDispUPMain()
                        mainRan = true
                    }
                }
                1497 -> {
                    dispUp.syncEkrDispUp()
                    curEnv = step
                    dispUp.ekrDispUPMain()
                    mainRan = true
                }
                in 1498..1988 -> {
                    if (n !in MAIN_NO_RUN) {
                        if (step.quake2X != prev.quake2X || step.quake2Y != prev.quake2Y) {
                            dispUp.setPositionSync(
                                -(step.quake2X + step.quakeX),
                                -(step.quake2Y + step.quakeY),
                            )
                            if (dispUp.x != 0 || dispUp.y != 0) {
                                val qx = dispUp.x.toShort().toInt()
                                val qy = dispUp.y.toShort().toInt()
                                quakeSteps += qx to qy
                            }
                        }
                        curEnv = step
                        dispUp.ekrDispUPMain()
                        mainRan = true
                    }
                }
                1989 -> {
                    dispUp.setPositionUnsync(0, 0)
                    dispUp.unsyncEkrDispUp()
                    curEnv = step
                    dispUp.ekrDispUPMain()
                    mainRan = true
                }
                in 1990..2000 -> {
                    val nw = step.namewin!!
                    if (nw.cb == "EkrNamewinAppearMain" && nw.timer > prev.namewin!!.timer) {
                        val iy = Interpolate.interpolate(
                            Interpolate.RSQUARE,
                            0,
                            nw.ymaxName,
                            nw.timer,
                            nw.terminator,
                        )
                        dispUp.setPositionUnsync(0, iy)
                    }
                    if (n !in ENDING_NO_RUN) {
                        curEnv = step
                        dispUp.ekrDispUPMain()
                        mainRan = true
                    }
                }
                2001 -> {
                    dispUp.syncEkrDispUp()
                    dispUp.endEkrDispUp()
                }
            }

            if (n < 2001) {
                assertMatches(n, step.dispUp!!, dispUp)
            } else {
                assertEquals(false, dispUp.active, "f2001 ended")
                assertNull(step.dispUp, "f2001 dump ended")
            }

            if (mainRan) {
                if (dispUp.sync == 0) {
                    bg0RedrawSteps += n
                    val val0 = dispUp.y.toShort().toInt() shr 3
                    val expectedIy = maxOf(0, val0 shl 5)
                    val expectedHeight = minOf(6, val0 + 7)
                    val expectedMapIdx = 30 * (6 - expectedHeight)
                    val expectedIx1 = if (step.distanceType in 0..2) 0 else 15
                    val expectedIx2 = 15

                    if (expectedHeight > 0) {
                        panelCopySteps += n
                        val expectedHooks = listOf(
                            "fillBgRect",
                            "copyBgPanelLeft",
                            "copyBgPanelRight",
                            "enableBg0Sync",
                        )
                        assertEquals(
                            expectedHooks,
                            stepCalls.map { it.substringBefore('(') },
                            "f$n hook order",
                        )
                        assertEquals(
                            listOf(listOf(expectedIy, expectedIx1, expectedHeight, expectedMapIdx)),
                            stepLeftArgs,
                            "f$n left args",
                        )
                        assertEquals(
                            listOf(listOf(expectedIy, expectedIx2, expectedHeight, expectedMapIdx)),
                            stepRightArgs,
                            "f$n right args",
                        )
                    } else {
                        assertEquals(
                            listOf("fillBgRect", "enableBg0Sync"),
                            stepCalls.map { it.substringBefore('(') },
                            "f$n height==0 hook order",
                        )
                    }

                    // Verify visible non-0x80 row mask matches the EWRAM dump even without ROM.
                    val expectedActiveRows = (0 until BG0_HEIGHT).map { row ->
                        row < expectedHeight
                    }
                    val actualActiveRows = (0 until BG0_HEIGHT).map { row ->
                        val off = row * BG0_WIDTH
                        (0 until BG0_WIDTH).any { col ->
                            step.bg0PanelTiles[off + col] != BG0_CHR_BASE
                        }
                    }
                    assertEquals(expectedActiveRows, actualActiveRows, "f$n BG0 active rows")

                    if (romView != null) {
                        assertEquals(
                            step.bg0PanelTiles.toList(),
                            bg0Sim.toList(),
                            "f$n exact BG0 30x7 tiles",
                        )
                    }
                } else {
                    assertTrue(stepCalls.isEmpty(), "f$n sync!=0 must not emit BG0 hooks")
                }
            }
        }

        // BG0 redraw hooks fire ONLY when sync == 0 (entry f1482, f1485..1496; exit f1989..1993,
        // f1996, f1998..2000), never during f1497..1988.
        assertEquals(
            listOf(1482) + (1485..1496) + (1989..1993) + listOf(1996) + (1998..2000),
            bg0RedrawSteps,
            "BG0 redraw steps",
        )
        assertEquals(
            (1487..1496) + (1989..1993) + listOf(1996, 1998, 1999),
            panelCopySteps,
            "panel copy steps (height > 0)",
        )
        assertEquals(24, quakeSteps.size, "24 quake steps")
        assertEquals(
            listOf(
                -3, 3, -3, 3, -3, 3, -3, 3,
                -3, 3, -3, 3, -3, 3, -3, 3,
                -3, 3, -3, 3, -3, 3, -3, 3,
            ),
            quakeSteps.map { it.second },
            "quake y sequence",
        )
        assertTrue(quakeSteps.all { it.first == it.second }, "quake x == y")
    }

    private fun copyRomPanel(
        romView: RomView?,
        dst: IntArray,
        srcRomAddr: Int,
        mapIdx: Int,
        iy: Int,
        ix: Int,
        height: Int,
        pal: Int,
    ) {
        if (romView == null) return
        val startRow = iy ushr 5
        for (r in 0 until height) {
            for (c in 0 until PANEL_WIDTH) {
                val raw = romView.u16(srcRomAddr + mapIdx + (r * PANEL_WIDTH + c) * 2)
                val tileref = ((pal shl 12) or (raw and 0xFFF)) + BG0_CHR_BASE
                dst[(startRow + r) * BG0_WIDTH + ix + c] = tileref
            }
        }
    }

    private class DispUpState(
        val cb: String?,
        val cursor: Int,
        val sync: Int,
        val asnyc: Int,
        val xU16: Int,
        val yU16: Int,
        val unk4C: Int,
        val unk50: Int,
    )

    private class NamewinState(
        val cb: String?,
        val timer: Int,
        val terminator: Int,
        val type: Int,
        val ymaxName: Int,
    )

    private class Step(
        val gpDispUp: Int,
        val dispUp: DispUpState?,
        val namewin: NamewinState?,
        val distanceType: Int,
        val quakeX: Int,
        val quakeY: Int,
        val quake2X: Int,
        val quake2Y: Int,
        val bg0PanelTiles: IntArray,
        val reusedSlot: DispUpState?,
    )

    private companion object {
        const val RUN = "ram_trace_prologue_attack"
        const val FIRST_STEP = 1479
        const val LAST_STEP = 2009
        const val EWRAM = 0x02000000
        const val BG0_QUAKE = 0x02000038
        const val GP_PROC_EKR_DISP_UP = 0x0200006C
        const val BG2_QUAKE = 0x02017760
        const val BG0_TILEMAP = 0x02022CA8
        const val DISTANCE_TYPE = 0x0203E120

        const val ROM_PANEL_LEFT = 0x0880210C
        const val ROM_PANEL_RIGHT = 0x088021C0
        const val BG0_STRIDE = 32
        const val BG0_WIDTH = 30
        const val BG0_HEIGHT = 7
        const val PANEL_WIDTH = 15
        const val BG0_CHR_BASE = 0x80

        val ENTRY_NO_RUN = setOf(1483, 1484)
        val MAIN_NO_RUN = setOf(1582, 1752, 1789)
        val ENDING_NO_RUN = setOf(1994, 1995, 1997)
    }
}
