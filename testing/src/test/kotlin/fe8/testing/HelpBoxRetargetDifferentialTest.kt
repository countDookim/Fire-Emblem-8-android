package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ItemInfo
import fe8.game.bm.PlaySt
import fe8.game.text.Fe8Text
import fe8.game.ui.HelpBox
import fe8.game.ui.HelpBoxExtInfo
import fe8.game.ui.HelpBoxInfo
import fe8.game.ui.HelpBoxState
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.MsgSpecialPrefix
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gba.testkit.WatchTrace
import gbafe.proc.ProcEngine
import gbafe.render.BgHardware
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextSystem
import java.io.File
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

/**
 * Differential verification of `IS-2b` against `ram_trace_prologue_statscreen` (`IS-cap1`)
 * Window A (`f1565..1780`, 7 Page 0 nodes) and Window B (`f1825..1960`, 3 Page 1 items), plus
 * `SAVE_INFO_ITEM` in `ram_trace_title_slot_nav`.
 *
 * Verifies:
 * - `StartHelpBoxExt` initial open (`proc == null`), in-place retargeting (`proc != null` copying
 *   `(xBox, yBox, wBox, hBox)` into `(xBoxInit, yBoxInit, wBoxInit, hBoxInit)`), and `sLastHbi`
 *   updates across every node in Windows A and B,
 * - `GetLastHelpBoxInfo` matching `sLastHbi` and `gStatScreen.help` (`StatScreen_ResumeFromHelp`)
 *   at `f1777..1781` and `f1957..1961`,
 * - `GetHelpBoxItemInfoKind` for `ITEM_SWORD_STEEL` (`HB_EXTINFO_WEAPON`), `ITEM_LANCE_SILVER`
 *   (`HB_EXTINFO_WEAPON`), `ITEM_VULNERARY` (`HB_EXTINFO_NONE`), and `SAVE_INFO_ITEM`
 *   (`HB_EXTINFO_SAVEINFO`).
 *
 * `StartHelpBox`, `EndHelpBox`, the non-save arm of `HbPopulate_AutoItem`, and the `IA_LOCK_3` /
 * `IA_STAFF` arms of `GetHelpBoxItemInfoKind` are not exercised in `IS-cap1`.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class HelpBoxRetargetDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private var rom: RomView? = null

    @AfterAll
    fun releaseReferenceData() {
        rom = null
    }

    private data class Rig(val engine: ProcEngine, val layers: SpriteLayers, val box: HelpBox)

    private fun newRig(view: RomView): Rig {
        val romBytes = view.wholeRomBytes()
        val engine = ProcEngine()
        val hardware = BgHardware()
        val layers = SpriteLayers()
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
        box.hooks.stringInsertSpecialPrefix = specialPrefix::stringInsertSpecialPrefixByCtrl
        HelpBoxExtInfo(ItemInfo(view), messages, textSystem).wireExtInfo(box)
        return Rig(engine, layers, box)
    }

    @Test
    @VerifiesPort(
        "StartHelpBoxExt",
        "GetLastHelpBoxInfo",
        "GetHelpBoxItemInfoKind",
    )
    fun `page 0 and page 1 retargeting, sLastHbi, and itemInfoKind match IS-cap1`() {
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
        assumeTrue(run.hasWatch("statscreen"), "$RUN has no statscreen watch")
        val slotNavRun = ref.run(SLOT_NAV_RUN)
        assumeTrue(slotNavRun.hasWatch("procs"), "$SLOT_NAV_RUN has no procs watch")

        val view = rom ?: RomView.ofRom(romFile.readBytes()).also { rom = it }
        val itemInfo = ItemInfo(view)
        val procs = run.watch("procs")
        val statscreen = run.watch("statscreen")

        // Window A (f1565..1781): Page 0 7-node retargeting + GetLastHelpBoxInfo on B close.
        val (engineA, layersA, boxA) = newRig(view)
        val ew1565 = run.region("r01565", "ewram")
        assertEquals(0, u32(ew1565, ADDR_S_LAST_HBI - EWRAM), "initial sLastHbi at f1565")
        assertEquals(0, statscreen.u32(1564, SS_HELP), "initial gStatScreen.help at f1564")
        assertNull(boxA.getLastHelpBoxInfo(), "initial getLastHelpBoxInfo is null")

        val windowANodes = listOf(
            1566 to HelpBoxInfo(102, 24, 0x546),
            1596 to HelpBoxInfo(24, 80, 0x26F),
            1626 to HelpBoxInfo(6, 104, 0x30E),
            1656 to HelpBoxInfo(102, 104, 0x54C),
            1686 to HelpBoxInfo(166, 104, 0x552),
            1716 to HelpBoxInfo(166, 88, 0x551),
            1746 to HelpBoxInfo(102, 88, 0x54B),
        ).toMap()

        verifyWindow(
            engine = engineA,
            layers = layersA,
            box = boxA,
            procs = procs,
            names = names,
            first = 1565,
            close = 1776,
            last = 1781,
            infosByStep = windowANodes,
            retargetSteps = setOf(1596, 1626, 1656, 1686, 1716, 1746),
        )

        val defInfo = windowANodes.getValue(1746)
        for (step in 1777..1780) {
            assertEquals(ADDR_HELP_SS0_DEF, statscreen.u32(step, SS_HELP), "SS_HELP f$step")
            assertSame(defInfo, boxA.getLastHelpBoxInfo(), "getLastHelpBoxInfo f$step")
        }
        val ew1781 = run.region("r01781", "ewram")
        assertEquals(ADDR_HELP_SS0_DEF, u32(ew1781, ADDR_S_LAST_HBI - EWRAM), "sLastHbi r01781")
        assertSame(defInfo, boxA.getLastHelpBoxInfo(), "getLastHelpBoxInfo after close A")

        // Window B (f1825..1961): Page 1 3-item retargeting + GetHelpBoxItemInfoKind + sLastHbi.
        val ew1825 = run.region("r01825", "ewram")
        val unitAddr = statscreen.u32(1825, SS_UNIT)
        val item0 = u16(ew1825, unitAddr - EWRAM + UNIT_ITEMS)
        val item1 = u16(ew1825, unitAddr - EWRAM + UNIT_ITEMS + 2)
        val item2 = u16(ew1825, unitAddr - EWRAM + UNIT_ITEMS + 4)
        assertEquals(ITEM_SWORD_STEEL_WORD, item0)
        assertEquals(ITEM_LANCE_SILVER_WORD, item1)
        assertEquals(ITEM_VULNERARY_WORD, item2)

        val (engineB, layersB, boxB) = newRig(view)
        assertNull(boxB.getLastHelpBoxInfo(), "initial getLastHelpBoxInfo before window B")

        // Verify GetHelpBoxItemInfoKind against captured pretextLines and SAVE_INFO_ITEM box width.
        val intro1832 = ProcArrayDump.ofWatch(procs, 1832, names).find(INTRO)!!
        val intro1862 = ProcArrayDump.ofWatch(procs, 1862, names).find(INTRO)!!
        val intro1892 = ProcArrayDump.ofWatch(procs, 1892, names).find(INTRO)!!
        assertEquals(2, intro1832.u16(0x64), "ITEM_SWORD_STEEL pretextLines")
        assertEquals(2, intro1862.u16(0x64), "ITEM_LANCE_SILVER pretextLines")
        assertEquals(0, intro1892.u16(0x64), "ITEM_VULNERARY pretextLines")
        assertEquals(HelpBox.HB_EXTINFO_WEAPON, boxB.getHelpBoxItemInfoKind(item0))
        assertEquals(HelpBox.HB_EXTINFO_WEAPON, boxB.getHelpBoxItemInfoKind(item1))
        assertEquals(HelpBox.HB_EXTINFO_NONE, boxB.getHelpBoxItemInfoKind(item2))

        val slotProcs = slotNavRun.watch("procs")
        val slotIntro1103 = ProcArrayDump.ofWatch(slotProcs, 1103, names).find(INTRO)!!
        val slotBox1095 = ProcArrayDump.ofWatch(slotProcs, 1095, names).find(BOX)!!
        assertEquals(1, slotIntro1103.u16(0x64), "SAVE_INFO_ITEM pretextLines in slot_nav")
        assertEquals(0x80, slotBox1095.u16(0x44), "SAVE_INFO_ITEM wBoxFinal in slot_nav")
        assertEquals(
            HelpBox.HB_EXTINFO_SAVEINFO,
            boxB.getHelpBoxItemInfoKind(HelpBox.SAVE_INFO_ITEM),
        )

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
            engine = engineB,
            layers = layersB,
            box = boxB,
            procs = procs,
            names = names,
            first = 1825,
            close = 1956,
            last = 1961,
            infosByStep = windowBNodes,
            retargetSteps = setOf(1856, 1886),
        )

        val item2Info = windowBNodes.getValue(1886)
        for (step in 1957..1960) {
            assertEquals(ADDR_HELP_SS1_ITEM2, statscreen.u32(step, SS_HELP), "SS_HELP f$step")
            assertSame(item2Info, boxB.getLastHelpBoxInfo(), "getLastHelpBoxInfo f$step")
        }
        val ew1961 = run.region("r01961", "ewram")
        assertEquals(ADDR_HELP_SS1_ITEM2, u32(ew1961, ADDR_S_LAST_HBI - EWRAM), "sLastHbi r01961")
        assertSame(item2Info, boxB.getLastHelpBoxInfo(), "getLastHelpBoxInfo after close B")
    }

    private fun verifyWindow(
        engine: ProcEngine,
        layers: SpriteLayers,
        box: HelpBox,
        procs: WatchTrace,
        names: Map<Int, String>,
        first: Int,
        close: Int,
        last: Int,
        infosByStep: Map<Int, HelpBoxInfo>,
        retargetSteps: Set<Int>,
    ) {
        var currentInfo: HelpBoxInfo? = null
        var prevRect: List<Int>? = null
        for (step in first..last) {
            if (step == first) {
                box.loadHelpBoxGfx(0, -1)
            }
            infosByStep[step]?.let { info ->
                val wasRunning = engine.find(box.script)
                if (step in retargetSteps) {
                    assertNotNull(wasRunning, "existing proc on retarget at f$step")
                } else {
                    assertNull(wasRunning, "fresh proc on initial open at f$step")
                }
                val proc = box.startHelpBoxExt(info, noHelpSprite = false)
                currentInfo = info
                if (step in retargetSteps) {
                    val s = proc.state as HelpBoxState
                    assertEquals(
                        prevRect,
                        listOf(s.xBoxInit, s.yBoxInit, s.wBoxInit, s.hBoxInit),
                        "retarget init rect from current xBox..hBox f$step",
                    )
                }
            }
            if (step == close) {
                box.closeHelpBox()
            }
            if (step > first) {
                layers.clear()
                engine.run(engine.root(3))
            }

            if (currentInfo != null) {
                assertSame(currentInfo, box.getLastHelpBoxInfo(), "sLastHbi f$step")
            }

            val row = ProcArrayDump.ofWatch(procs, step, names).find(BOX)
            val proc = engine.find(box.script)
            if (row == null) {
                assertNull(proc, "gProcScr_HelpBox ended f$step")
                continue
            }
            assertNotNull(proc, "gProcScr_HelpBox active f$step")
            assertEquals(row.scrCur, proc!!.scrCur, "hb scrCur f$step")
            val s = proc.state as HelpBoxState
            assertSame(currentInfo, s.info, "hb info f$step")
            assertEquals(
                listOf(0x38, 0x3A, 0x3C, 0x3E, 0x40, 0x42, 0x44, 0x46, 0x48, 0x4A, 0x4C, 0x4E, 0x52)
                    .map { row.u16(it) },
                listOf(
                    s.xBoxInit, s.yBoxInit, s.xBoxFinal, s.yBoxFinal, s.wBoxInit, s.hBoxInit,
                    s.wBoxFinal, s.hBoxFinal, s.timer, s.timerMax, s.msgId, s.item,
                    if (s.noHelpSprite) 1 else 0,
                ).map { it and 0xFFFF },
                "hb fields f$step",
            )
            if (row.scrCur > 1) {
                assertEquals(
                    listOf(0x30, 0x32, 0x34, 0x36).map { row.u16(it) },
                    listOf(s.xBox, s.yBox, s.wBox, s.hBox).map { it and 0xFFFF },
                    "hb rect f$step",
                )
            }
            prevRect = listOf(s.xBox, s.yBox, s.wBox, s.hBox)
            assertTrue(s.timerMax > 0, "timerMax positive f$step")
        }
    }

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"
        const val SLOT_NAV_RUN = "ram_trace_title_slot_nav"
        const val BOX = "gProcScr_HelpBox"
        const val INTRO = "ProcScr_HelpBoxIntro"

        const val EWRAM = GbaMem.EWRAM
        const val ADDR_S_LAST_HBI = 0x0203E784
        const val SS_UNIT = 0x0C
        const val SS_HELP = 0x14
        const val UNIT_ITEMS = 0x1E

        const val ADDR_HELP_SS0_DEF = 0x08A00C34
        const val ADDR_HELP_SS1_ITEM2 = 0x08A00DD8

        const val ITEM_SWORD_STEEL_WORD = 0x1E03
        const val ITEM_LANCE_SILVER_WORD = 0x1417
        const val ITEM_VULNERARY_WORD = 0x036C

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
        fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)
    }
}
