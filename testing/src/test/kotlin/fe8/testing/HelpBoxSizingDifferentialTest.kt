package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ItemInfo
import fe8.game.bm.PlaySt
import fe8.game.text.Fe8Text
import fe8.game.ui.HelpBox
import fe8.game.ui.HelpBoxInfo
import fe8.game.ui.HelpBoxState
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.MsgSpecialPrefix
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gba.testkit.WatchTrace
import gbafe.core.math.Interpolate
import gbafe.proc.ProcEngine
import gbafe.render.BgHardware
import gbafe.render.OamBuffer
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * Differential verification of `IS-2a` against `ram_trace_prologue_statscreen` (`IS-cap1`)
 * Window A (`f1566..1780`, 7 Page 0 nodes) and Window B (`f1826..1960`, 3 Page 1 items:
 * `ITEM_SWORD_STEEL`, `ITEM_LANCE_SILVER`, `ITEM_VULNERARY`), plus `SAVE_INFO_ITEM` in
 * `ram_trace_title_slot_nav` (`PC-11cap2a`).
 *
 * Verifies:
 * - `ApplyHelpBoxContentSize` (`wBoxFinal`, `hBoxFinal`) using `HelpBox`'s default
 *   `hooks.stringTextLen` under `TEXT_GLYPHS_SYSTEM`,
 * - `ApplyHelpBoxPosition` (`xBoxFinal`, `yBoxFinal`, including left clamp `0 + 8`, right clamp
 *   `DISPLAY_WIDTH - xSpan + 8`, and Y-above flip `anchorY - ySpan + 8`),
 * - `SetHelpBoxInitPosition` (`xBoxInit`, `yBoxInit` on initial open and on `HelpBox_OnClose`),
 * - `UpdateHelpBoxDisplay` per-frame interpolated `(xBox, yBox, wBox, hBox)` and layer-0 / hardware
 *   OAM box sprites across opening `RCUBIC`, multi-size retargeted opening, and closing `LINEAR`.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class HelpBoxSizingDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private var rom: RomView? = null

    @AfterAll
    fun releaseReferenceData() {
        rom = null
    }

    private data class Rig(
        val engine: ProcEngine,
        val layers: SpriteLayers,
        val oam: OamBuffer,
        val box: HelpBox,
    )

    private fun newRig(view: RomView): Rig {
        val romBytes = view.wholeRomBytes()
        val engine = ProcEngine()
        val hardware = BgHardware()
        val layers = SpriteLayers()
        val oam = OamBuffer()
        val textSystem = TextSystem(romBytes, TextVram(), Fe8Text.CONFIG)
        textSystem.resetText()
        val messages = MsgStrings(
            romBytes,
            MsgHuffman(
                romBytes,
                0x0815A72C - 0x08000000,
                u32(romBytes, 0x0815D488 - 0x08000000) and 0x01FFFFFF,
            ),
            0x0815D48C - 0x08000000,
        )
        val prompt = HelpPromptSprite(engine, layers, hardware, view)
        val playSt = PlaySt().apply { textSpeed = 1 }
        val specialPrefix = MsgSpecialPrefix(view, messages, playSt) { 0 }
        val box = HelpBox(
            engine, layers, hardware, view, textSystem, prompt, messages,
            textSpeed = { playSt.textSpeed },
        )
        // Leave hooks.itemInfoKind, hooks.getItemDescId, and hooks.stringTextLen on HelpBox's
        // built-in defaults to verify out-of-the-box sizing without HelpBoxExtInfo wiring.
        box.hooks.stringInsertSpecialPrefix = specialPrefix::stringInsertSpecialPrefixByCtrl
        return Rig(engine, layers, oam, box)
    }

    @Test
    @VerifiesPort(
        "ApplyHelpBoxContentSize",
        "ApplyHelpBoxPosition",
        "SetHelpBoxInitPosition",
        "UpdateHelpBoxDisplay",
    )
    fun `sizing, clamping, init position, and interpolated display OAM match IS-cap1`() {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val romFile = File(
            System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
            "baserom.gba",
        )
        assumeTrue(romFile.isFile, "ROM not present")
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val run = ref.run(RUN)
        assumeTrue(run.hasWatch("procs"), "$RUN has no procs watch")
        assumeTrue(run.hasWatch("oam"), "$RUN has no oam watch")
        assumeTrue(run.hasWatch("statscreen"), "$RUN has no statscreen watch")
        val slotNavRun = ref.run(SLOT_NAV_RUN)
        assumeTrue(slotNavRun.hasWatch("procs"), "$SLOT_NAV_RUN has no procs watch")

        val view = rom ?: RomView.ofRom(romFile.readBytes()).also { rom = it }
        val itemInfo = ItemInfo(view)
        val procs = run.watch("procs")
        val oamWatch = run.watch("oam")
        val statscreen = run.watch("statscreen")

        // Verify direct calls to SetHelpBoxInitPosition, ApplyHelpBoxContentSize,
        // ApplyHelpBoxPosition, and UpdateHelpBoxDisplay against IS-cap1 & slot_nav captures.
        val (_, _, _, directBox) = newRig(view)
        assertEquals(0, directBox.originX)
        assertEquals(0, directBox.originY)

        // Initial position: gHelpInfo_Ss0Pow at (102, 24) on f1566.
        val powRow = ProcArrayDump.ofWatch(procs, 1566, names).find(BOX)!!
        val powState = HelpBoxState().apply {
            msgId = 0x546
            wBoxInit = 32
            hBoxInit = 16
            timerMax = 12
        }
        directBox.setHelpBoxInitPosition(powState, 102, 24)
        assertEquals(powRow.u16(0x38), powState.xBoxInit, "SetHelpBoxInitPosition x f1566")
        assertEquals(powRow.u16(0x3A), powState.yBoxInit, "SetHelpBoxInitPosition y f1566")
        val (powW, powH) = directBox.getStringTextBox(powState.msgId)
        directBox.applyHelpBoxContentSize(powState, powW, powH)
        directBox.applyHelpBoxPosition(powState, 102, 24)
        assertEquals(powRow.u16(0x44), powState.wBoxFinal, "pow wBoxFinal f1566")
        assertEquals(powRow.u16(0x46), powState.hBoxFinal, "pow hBoxFinal f1566")
        assertEquals(powRow.u16(0x3C), powState.xBoxFinal, "pow xBoxFinal f1566")
        assertEquals(powRow.u16(0x3E), powState.yBoxFinal, "pow yBoxFinal f1566")
        val powRowMid = ProcArrayDump.ofWatch(procs, 1568, names).find(BOX)!!
        powState.timer = 2
        directBox.loadHelpBoxGfx(0, -1)
        directBox.updateHelpBoxDisplay(powState, Interpolate.RCUBIC)
        assertEquals(
            listOf(0x30, 0x32, 0x34, 0x36).map { powRowMid.u16(it) },
            listOf(powState.xBox, powState.yBox, powState.wBox, powState.hBox),
            "UpdateHelpBoxDisplay RCUBIC t=2 f1568",
        )

        // Left clamp: gHelpInfo_Char at (24, 80), msg 0x26F -> xFinal = 0 + 8 = 8.
        val charRow = ProcArrayDump.ofWatch(procs, 1596, names).find(BOX)!!
        val charState = HelpBoxState().apply { msgId = 0x26F }
        val (charW, charH) = directBox.getStringTextBox(charState.msgId)
        directBox.applyHelpBoxContentSize(charState, charW, charH)
        directBox.applyHelpBoxPosition(charState, 24, 80)
        assertEquals(8, charState.xBoxFinal, "left clamp xBoxFinal")
        assertEquals(charRow.u16(0x3C), charState.xBoxFinal, "left clamp matches f1596")
        assertEquals(charRow.u16(0x3E), charState.yBoxFinal, "left clamp y matches f1596")
        assertEquals(charRow.u16(0x44), charState.wBoxFinal, "left clamp w matches f1596")
        assertEquals(charRow.u16(0x46), charState.hBoxFinal, "left clamp h matches f1596")

        // Y-above flip + left clamp: gHelpInfo_Class at (6, 104), msg 0x30E.
        val classRow = ProcArrayDump.ofWatch(procs, 1626, names).find(BOX)!!
        val classState = HelpBoxState().apply { msgId = 0x30E }
        val (classW, classH) = directBox.getStringTextBox(classState.msgId)
        directBox.applyHelpBoxContentSize(classState, classW, classH)
        directBox.applyHelpBoxPosition(classState, 6, 104)
        assertEquals(104 - (classState.hBoxFinal + 0x10) + 8, classState.yBoxFinal, "Y-above flip")
        assertEquals(classRow.u16(0x3C), classState.xBoxFinal, "flip+left x matches f1626")
        assertEquals(classRow.u16(0x3E), classState.yBoxFinal, "flip+left y matches f1626")

        // Right clamp: gHelpInfo_Ss0Affinity at (166, 88), msg 0x551 -> xFinal = 240 - span + 8.
        val affRow = ProcArrayDump.ofWatch(procs, 1716, names).find(BOX)!!
        val affState = HelpBoxState().apply { msgId = 0x551 }
        val (affW, affH) = directBox.getStringTextBox(affState.msgId)
        directBox.applyHelpBoxContentSize(affState, affW, affH)
        directBox.applyHelpBoxPosition(affState, 166, 88)
        assertEquals(240 - (affState.wBoxFinal + 0x10) + 8, affState.xBoxFinal, "right clamp")
        assertEquals(affRow.u16(0x3C), affState.xBoxFinal, "right clamp x matches f1716")
        assertEquals(affRow.u16(0x3E), affState.yBoxFinal, "right clamp y matches f1716")

        // SAVE_INFO_ITEM content size against ram_trace_title_slot_nav f1095.
        val slotBox1095 = ProcArrayDump.ofWatch(slotNavRun.watch("procs"), 1095, names).find(BOX)!!
        val saveState = HelpBoxState().apply { item = HelpBox.SAVE_INFO_ITEM; msgId = 0 }
        val (saveW, saveH) = directBox.getStringTextBox(saveState.msgId)
        directBox.applyHelpBoxContentSize(saveState, saveW, saveH)
        assertEquals(0x80, saveState.wBoxFinal, "SAVE_INFO_ITEM wBoxFinal")
        assertEquals(slotBox1095.u16(0x44), saveState.wBoxFinal, "SAVE_INFO_ITEM w slot_nav")
        assertEquals(slotBox1095.u16(0x46), saveState.hBoxFinal, "SAVE_INFO_ITEM h slot_nav")

        // Window A (f1565..1781): Page 0 7-node open, multi-size retarget, and close.
        val rigA = newRig(view)
        val windowANodes = mapOf(
            1566 to HelpBoxInfo(102, 24, 0x546),
            1596 to HelpBoxInfo(24, 80, 0x26F),
            1626 to HelpBoxInfo(6, 104, 0x30E),
            1656 to HelpBoxInfo(102, 104, 0x54C),
            1686 to HelpBoxInfo(166, 104, 0x552),
            1716 to HelpBoxInfo(166, 88, 0x551),
            1746 to HelpBoxInfo(102, 88, 0x54B),
        )
        verifyWindow(
            run = run,
            rig = rigA,
            procs = procs,
            oamWatch = oamWatch,
            names = names,
            first = 1565,
            close = 1776,
            last = 1781,
            infosByStep = windowANodes,
        )

        // Window B (f1825..1961): Page 1 3-item open, multi-size retarget, and close.
        val ew1825 = run.region("r01825", "ewram")
        val unitAddr = statscreen.u32(1825, SS_UNIT)
        val item0 = u16(ew1825, unitAddr - EWRAM + UNIT_ITEMS)
        val item1 = u16(ew1825, unitAddr - EWRAM + UNIT_ITEMS + 2)
        val item2 = u16(ew1825, unitAddr - EWRAM + UNIT_ITEMS + 4)
        assertEquals(ITEM_SWORD_STEEL_WORD, item0)
        assertEquals(ITEM_LANCE_SILVER_WORD, item1)
        assertEquals(ITEM_VULNERARY_WORD, item2)

        // Direct ApplyHelpBoxContentSize checks on Window B items using default stringTextLen.
        val item0Row = ProcArrayDump.ofWatch(procs, 1826, names).find(BOX)!!
        val item0State = HelpBoxState().apply {
            item = item0
            msgId = itemInfo.getItemDescId(item0)
        }
        val (i0W, i0H) = directBox.getStringTextBox(item0State.msgId)
        directBox.applyHelpBoxContentSize(item0State, i0W, i0H)
        assertEquals(0x90, item0State.wBoxFinal, "ITEM_SWORD_STEEL min width 0x90")
        assertEquals(item0Row.u16(0x44), item0State.wBoxFinal, "ITEM_SWORD_STEEL w matches f1826")
        assertEquals(item0Row.u16(0x46), item0State.hBoxFinal, "ITEM_SWORD_STEEL h matches f1826")

        val item2Row = ProcArrayDump.ofWatch(procs, 1886, names).find(BOX)!!
        val item2State = HelpBoxState().apply {
            item = item2
            msgId = itemInfo.getItemDescId(item2)
        }
        val (i2W, i2H) = directBox.getStringTextBox(item2State.msgId)
        directBox.applyHelpBoxContentSize(item2State, i2W, i2H)
        assertEquals(item2Row.u16(0x44), item2State.wBoxFinal, "ITEM_VULNERARY w matches f1886")
        assertEquals(item2Row.u16(0x46), item2State.hBoxFinal, "ITEM_VULNERARY h matches f1886")

        val rigB = newRig(view)
        val windowBNodes = mapOf(
            1826 to HelpBoxInfo(104, 24, item0) { s ->
                s.item = item0
                s.msgId = itemInfo.getItemDescId(item0)
            },
            1856 to HelpBoxInfo(104, 40, item1) { s ->
                s.item = item1
                s.msgId = itemInfo.getItemDescId(item1)
            },
            1886 to HelpBoxInfo(104, 56, item2) { s ->
                s.item = item2
                s.msgId = itemInfo.getItemDescId(item2)
            },
        )
        verifyWindow(
            run = run,
            rig = rigB,
            procs = procs,
            oamWatch = oamWatch,
            names = names,
            first = 1825,
            close = 1956,
            last = 1961,
            infosByStep = windowBNodes,
        )
    }

    private fun verifyWindow(
        run: ReferenceData.Run,
        rig: Rig,
        procs: WatchTrace,
        oamWatch: WatchTrace,
        names: Map<Int, String>,
        first: Int,
        close: Int,
        last: Int,
        infosByStep: Map<Int, HelpBoxInfo>,
    ) {
        var sawAnimationFrame = false
        var sawCloseFrame = false
        for (step in first..last) {
            if (step == first) {
                rig.box.loadHelpBoxGfx(0, -1)
            }
            infosByStep[step]?.let { info ->
                rig.box.startHelpBoxExt(info, noHelpSprite = false)
            }
            if (step == close) {
                rig.box.closeHelpBox()
            }
            if (step > first) {
                rig.layers.clear()
                rig.oam.syncHi()
                rig.oam.hiPut = 0
                rig.engine.run(rig.engine.root(3))
                rig.layers.pushLayerObjects(0) { entry ->
                    rig.oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
                }
            }

            val row = ProcArrayDump.ofWatch(procs, step, names).find(BOX)
            val proc = rig.engine.find(rig.box.script)
            if (row == null) {
                assertNull(proc, "gProcScr_HelpBox ended f$step")
                assertTrue(ownOamBoxEntries(rig.oam).isEmpty(), "no own OAM box objs f$step")
                if (step < last) {
                    assertTrue(
                        captureOamBoxEntries(oamWatch.step(step + 1)).isEmpty(),
                        "no capture OAM f${step + 1}",
                    )
                }
                continue
            }
            assertNotNull(proc, "gProcScr_HelpBox active f$step")
            val s = proc!!.state as HelpBoxState

            // Init, final, and current interpolated geometry.
            assertEquals(
                listOf(0x38, 0x3A, 0x3C, 0x3E, 0x40, 0x42, 0x44, 0x46, 0x48, 0x4A)
                    .map { row.u16(it) },
                listOf(
                    s.xBoxInit, s.yBoxInit, s.xBoxFinal, s.yBoxFinal,
                    s.wBoxInit, s.hBoxInit, s.wBoxFinal, s.hBoxFinal,
                    s.timer, s.timerMax,
                ).map { it and 0xFFFF },
                "hb geometry f$step",
            )
            if (row.scrCur > 1) {
                assertEquals(
                    listOf(0x30, 0x32, 0x34, 0x36).map { row.u16(it) },
                    listOf(s.xBox, s.yBox, s.wBox, s.hBox).map { it and 0xFFFF },
                    "hb interpolated rect f$step",
                )
                if (row.scrCur == 3) sawAnimationFrame = true
                if (row.scrCur == 6) sawCloseFrame = true
            }

            // Hardware OAM box sprites (body/edges pal 5 chr 0x180..0x1FF, HELP tab pal 0 chr 0x1FB)
            // compared against oam.watch.bin at step + 1 (after VBlank SyncHiOam) when scrCur > 1.
            val ownOam = ownOamBoxEntries(rig.oam)
            if (row.scrCur > 1) {
                assertTrue(ownOam.isNotEmpty(), "own box OAM present f$step")
                assertEquals(
                    captureOamBoxEntries(oamWatch.step(step + 1)),
                    ownOam,
                    "hardware OAM box sprites f$step",
                )
            } else {
                assertTrue(ownOam.isEmpty(), "no box OAM before first UpdateHelpBoxDisplay f$step")
            }

            // Layer-0 sSpritePool entries at EWRAM/IWRAM snapshot steps.
            val dumpName = listOf("r%05d", "f%05d").map { it.format(step) }
                .firstOrNull { run.dumps.containsKey(it) }
            if (dumpName != null) {
                val ew = run.region(dumpName, "ewram")
                val iw = run.region(dumpName, "iwram")
                assertEquals(
                    capturePool(ew, iw),
                    ownPool(rig.layers),
                    "layer 0 sSpritePool box sprites $dumpName",
                )
            }
        }
        assertTrue(sawAnimationFrame, "exercised open/retarget HelpBox_OnLoop frames")
        assertTrue(sawCloseFrame, "exercised close HelpBox_WaitClose frames")
    }

    private fun isBoxOrTabAttr2(a2: Int): Boolean {
        val chr = a2 and 0x3FF
        val pal = (a2 ushr 12) and 0xF
        return (pal == 5 && chr in 0x180..0x1FF) || (pal == 0 && chr == 0x1FB)
    }

    private fun captureOamBoxEntries(oamBuf: ByteArray): List<List<Int>> =
        (0 until OamBuffer.OBJ_COUNT).mapNotNull { i ->
            val a0 = u16(oamBuf, i * 8)
            val a1 = u16(oamBuf, i * 8 + 2)
            val a2 = u16(oamBuf, i * 8 + 4)
            if ((a0 and 0x0300) != 0x0200 && isBoxOrTabAttr2(a2)) listOf(a0, a1, a2) else null
        }

    private fun ownOamBoxEntries(oam: OamBuffer): List<List<Int>> =
        (0 until oam.hiPut / 4).mapNotNull { i ->
            val a0 = oam.buffer[i * 4].toInt() and 0xFFFF
            val a1 = oam.buffer[i * 4 + 1].toInt() and 0xFFFF
            val a2 = oam.buffer[i * 4 + 2].toInt() and 0xFFFF
            if ((a0 and 0x0300) != 0x0200 && isBoxOrTabAttr2(a2)) listOf(a0, a1, a2) else null
        }

    private fun capturePool(ewram: ByteArray, iwram: ByteArray): List<List<Int>> {
        val allocIt = GbaMem.u32(iwram, GbaMem.IWRAM, ADDR_G_SPRITE_ALLOC_IT)
        var addr = u32(ewram, ADDR_S_SPRITE_LAYERS - GbaMem.EWRAM)
        val out = ArrayList<List<Int>>()
        while (addr in ADDR_S_SPRITE_POOL until allocIt) {
            val base = addr - GbaMem.EWRAM
            val oam2 = u16(ewram, base + 8)
            if (isBoxOrTabAttr2(oam2)) {
                out += listOf(
                    s16(ewram, base + 4), s16(ewram, base + 6), oam2,
                    u32(ewram, base + 0x0C),
                )
            }
            addr = u32(ewram, base)
        }
        return out
    }

    private fun ownPool(layers: SpriteLayers): List<List<Int>> {
        val out = ArrayList<List<Int>>()
        var e = layers.layers[0].next
        while (e != null && e in layers.pool) {
            if (isBoxOrTabAttr2(e.oam2)) out += listOf(e.oam1, e.oam0, e.oam2, e.obj!!.id)
            e = e.next
        }
        return out
    }

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"
        const val SLOT_NAV_RUN = "ram_trace_title_slot_nav"
        const val BOX = "gProcScr_HelpBox"

        const val EWRAM = GbaMem.EWRAM
        const val SS_UNIT = 0x0C
        const val UNIT_ITEMS = 0x1E
        const val ADDR_S_SPRITE_POOL = 0x02029D8C
        const val ADDR_S_SPRITE_LAYERS = 0x0202A58C
        const val ADDR_G_SPRITE_ALLOC_IT = 0x03004970

        const val ITEM_SWORD_STEEL_WORD = 0x1E03
        const val ITEM_LANCE_SILVER_WORD = 0x1417
        const val ITEM_VULNERARY_WORD = 0x036C

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
        fun s16(b: ByteArray, o: Int): Int = u16(b, o).toShort().toInt()
        fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)
    }
}
