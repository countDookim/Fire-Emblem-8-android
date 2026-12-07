package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ItemInfo
import fe8.game.bm.PlaySt
import fe8.game.text.Fe8Text
import fe8.game.ui.HelpBox
import fe8.game.ui.HelpBoxExtInfo
import fe8.game.ui.HelpBoxInfo
import fe8.game.ui.HelpBoxIntroState
import fe8.game.ui.HelpBoxScrollState
import fe8.game.ui.HelpBoxState
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.MsgSpecialPrefix
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gbafe.proc.ProcEngine
import gbafe.render.BgHardware
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * Differential verification of `IS-2g` against `ram_trace_prologue_statscreen` (`IS-cap1`)
 * Window B (`f1825..1961`): Seth's Page 1 inventory help boxes (`ITEM_SWORD_STEEL` ->
 * `ITEM_LANCE_SILVER` -> `ITEM_VULNERARY`).
 *
 * Verifies:
 * - `GetItemDescId`, `GetWeaponTypeDisplayString`, `GetItemDisplayRankString`,
 *   `GetItemDisplayRangeString` in [ItemInfo],
 * - `DrawHelpBoxWeaponLabels` and `DrawHelpBoxWeaponStats` in [HelpBoxExtInfo] wired via
 *   [HelpBoxExtInfo.wireExtInfo],
 * - `gHelpBoxSt` (`font`, `text[0..2]`, `oam2_base`) per frame `f1825..1961` against
 *   `helpbox.watch.bin` and `r01834` / `r01864` / `r01894` / `f01850` / `f01880` / `f01950`,
 * - OBJ VRAM text strips (`0x13000`, `0x13800`, `0x14000`, both halves) at `f01850`
 *   (`ITEM_SWORD_STEEL`), `f01880` (`ITEM_LANCE_SILVER`), and `f01950` (`ITEM_VULNERARY`).
 *
 * `DrawHelpBoxStaffLabels` (`HB_EXTINFO_STAFF`) is not exercised in `IS-cap1` and has no
 * `@VerifiesPort` tag.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class HelpBoxWeaponFieldsDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private var rom: RomView? = null

    @AfterAll
    fun releaseReferenceData() {
        rom = null
    }

    @Test
    @VerifiesPort(
        "GetItemDescId",
        "GetWeaponTypeDisplayString",
        "GetItemDisplayRankString",
        "GetItemDisplayRangeString",
        "DrawHelpBoxWeaponLabels",
        "DrawHelpBoxWeaponStats",
    )
    fun `page 1 weapon and item help fields match ram_trace_prologue_statscreen window B`() {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val romFile = File(
            System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
            "baserom.gba",
        )
        assumeTrue(romFile.isFile, "ROM not present")
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val run = ref.run(RUN)
        assumeTrue(run.hasWatch("helpbox"), "$RUN has no helpbox watch")
        assumeTrue(run.dumps.containsKey("f01850"), "$RUN f01850 not present")
        assumeTrue(run.dumps.containsKey("f01880"), "$RUN f01880 not present")
        assumeTrue(run.dumps.containsKey("f01950"), "$RUN f01950 not present")

        val view = rom ?: RomView.ofRom(romFile.readBytes()).also { rom = it }
        val romBytes = view.wholeRomBytes()
        val itemInfo = ItemInfo(view)
        val messages = MsgStrings(
            romBytes,
            MsgHuffman(
                romBytes,
                0x0815A72C - 0x08000000,
                u32(romBytes, 0x0815D488 - 0x08000000) and 0x01FFFFFF,
            ),
            0x0815D48C - 0x08000000,
        )

        // Read gStatScreen.unit inventory items at f1825.
        val statscreen = run.watch("statscreen")
        val ew1825 = run.region("r01825", "ewram")
        val unitAddr = statscreen.u32(1825, SS_UNIT)
        val item0 = u16(ew1825, unitAddr - EWRAM + UNIT_ITEMS)
        val item1 = u16(ew1825, unitAddr - EWRAM + UNIT_ITEMS + 2)
        val item2 = u16(ew1825, unitAddr - EWRAM + UNIT_ITEMS + 4)
        assertEquals(ITEM_SWORD_STEEL_WORD, item0)
        assertEquals(ITEM_LANCE_SILVER_WORD, item1)
        assertEquals(ITEM_VULNERARY_WORD, item2)

        // Verify GetItemDescId against captured gProcScr_HelpBox msgId values.
        val procs = run.watch("procs")
        val helpboxWatch = run.watch("helpbox")
        val itemOpenSteps = listOf(1826 to item0, 1856 to item1, 1886 to item2)
        for ((openStep, item) in itemOpenSteps) {
            val hbRow = ProcArrayDump.ofWatch(procs, openStep, names).find(BOX)!!
            assertEquals(
                hbRow.u16(0x4C),
                itemInfo.getItemDescId(item),
                "GetItemDescId item=0x${item.toString(16)} f$openStep",
            )
        }

        // Verify display string helpers return the expected ROM message bytes.
        assertCStringEquals(
            readMsgCopy(messages, MSG_WTYPE_SWORD),
            itemInfo.getWeaponTypeDisplayString(itemInfo.getItemType(item0), messages),
        )
        assertCStringEquals(
            readMsgCopy(messages, MSG_WTYPE_LANCE),
            itemInfo.getWeaponTypeDisplayString(itemInfo.getItemType(item1), messages),
        )
        assertCStringEquals(
            readMsgCopy(messages, MSG_RANK_D),
            itemInfo.getItemDisplayRankString(item0, messages),
        )
        assertCStringEquals(
            readMsgCopy(messages, MSG_RANK_A),
            itemInfo.getItemDisplayRankString(item1, messages),
        )
        assertCStringEquals(
            readMsgCopy(messages, MSG_RANGE_1),
            itemInfo.getItemDisplayRangeString(item0, messages),
        )
        assertCStringEquals(
            readMsgCopy(messages, MSG_RANGE_1),
            itemInfo.getItemDisplayRangeString(item1, messages),
        )

        // Replay Window B (f1825..1961) through HelpBox + HelpBoxExtInfo.wireExtInfo(box).
        val engine = ProcEngine()
        val hardware = BgHardware()
        val layers = SpriteLayers()
        val vram = TextVram()
        val textSystem = TextSystem(romBytes, vram, Fe8Text.CONFIG)
        textSystem.resetText()
        val prompt = HelpPromptSprite(engine, layers, hardware, view)
        val playSt = PlaySt().apply { textSpeed = 1 }
        val specialPrefix = MsgSpecialPrefix(view, messages, playSt) { 0 }
        val box = HelpBox(
            engine, layers, hardware, view, textSystem, prompt, messages,
            textSpeed = { playSt.textSpeed },
        )
        val extInfo = HelpBoxExtInfo(itemInfo, messages, textSystem)
        extInfo.wireExtInfo(box)
        box.hooks.itemInfoKind = { item ->
            if ((itemInfo.getItemAttributes(item) and IA_WEAPON) != 0) {
                HelpBox.HB_EXTINFO_WEAPON
            } else {
                HelpBox.HB_EXTINFO_NONE
            }
        }
        box.hooks.stringTextLen = { msgId ->
            textSystem.getStringTextLen(messages.getStringFromIndex(msgId))
        }
        box.hooks.stringInsertSpecialPrefix = specialPrefix::stringInsertSpecialPrefixByCtrl

        // Check DrawHelpBoxWeaponLabels direct return value (2 pretext lines).
        assertEquals(2, extInfo.drawHelpBoxWeaponLabels(box.texts, item0))

        // Populate descriptors matching gHelpInfo_Ss1Item0..2 via ItemInfo.getItemDescId.
        val infosByStep = mapOf(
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

        val ownFont = ByteArray(0x18)
        val ownStrip = ByteArray(8)
        for (step in FIRST..LAST) {
            if (step == FIRST) {
                box.loadHelpBoxGfx(0, -1)
            }
            infosByStep[step]?.let { info ->
                box.startHelpBoxExt(info, noHelpSprite = false)
            }
            if (step == CLOSE) {
                box.closeHelpBox()
            }
            if (step > FIRST) {
                layers.clear()
                engine.run(engine.root(3))
            }

            // Compare gHelpBoxSt.text[0..2] and oam2Base against helpbox.watch.bin every frame.
            assertEquals(
                helpboxWatch.u16(step, 0x30),
                box.oam2Base,
                "gHelpBoxSt.oam2_base f$step",
            )
            for ((i, strip) in box.texts.withIndex()) {
                strip.serialize(ownStrip, 0)
                val at = 0x18 + i * 8
                assertEquals(
                    (0 until 8).map { helpboxWatch.u8(step, at + it) },
                    (0 until 8).map { ownStrip[it].toInt() and 0xFF },
                    "gHelpBoxSt.text[$i] f$step",
                )
            }
            if (step >= 1832) {
                box.font.serialize(ownFont, 0)
                assertEquals(
                    (0 until 0x18).map { helpboxWatch.u8(step, it) },
                    (0 until 0x18).map { ownFont[it].toInt() and 0xFF },
                    "gHelpBoxSt.font f$step",
                )
            }

            // Compare ProcScr_HelpBoxIntro, gProcScr_HelpBoxTextScroll, and gProcScr_HelpBox.
            val dump = ProcArrayDump.ofWatch(procs, step, names)
            val hbRow = dump.find(BOX)
            val hbProc = engine.find(box.script)
            if (hbRow == null) {
                assertNull(hbProc, "gProcScr_HelpBox ended f$step")
            } else {
                assertNotNull(hbProc, "gProcScr_HelpBox active f$step")
                val s = hbProc!!.state as HelpBoxState
                assertEquals(hbRow.u16(0x4E), s.item, "hb item f$step")
                assertEquals(hbRow.u16(0x4C), s.msgId, "hb msgId f$step")
                assertEquals(
                    listOf(0x3C, 0x3E, 0x44, 0x46).map { hbRow.u16(it) },
                    listOf(s.xBoxFinal, s.yBoxFinal, s.wBoxFinal, s.hBoxFinal)
                        .map { it and 0xFFFF },
                    "hb final rect f$step",
                )
            }

            val introRow = dump.find(INTRO)
            val introProc = engine.find(box.introScript)
            if (introRow == null) {
                assertNull(introProc, "ProcScr_HelpBoxIntro ended f$step")
            } else {
                assertNotNull(introProc, "ProcScr_HelpBoxIntro active f$step")
                val s = introProc!!.state as HelpBoxIntroState
                assertEquals(introRow.u32(0x58), s.item, "intro item f$step")
                assertEquals(introRow.u32(0x5C), s.msg, "intro msg f$step")
                if (step in listOf(1832, 1833, 1862, 1863, 1892, 1893)) {
                    assertEquals(introRow.u16(0x64), s.pretextLines, "intro pretextLines f$step")
                }
            }

            val scrollRow = dump.find(SCROLL)
            val scrollProc = engine.find(box.textScrollScript)
            if (scrollRow == null) {
                assertNull(scrollProc, "gProcScr_HelpBoxTextScroll ended f$step")
            } else {
                assertNotNull(scrollProc, "gProcScr_HelpBoxTextScroll active f$step")
                val s = scrollProc!!.state as HelpBoxScrollState
                assertEquals(scrollRow.u16(0x5C), s.pretextLines, "scroll pretextLines f$step")
                assertEquals(scrollRow.u16(0x60), s.speed, "scroll speed f$step")
                assertEquals(scrollRow.u16(0x62), s.charsPerStep, "scroll charsPerStep f$step")
            }

            // Compare EWRAM gHelpBoxSt at key checkpoint dumps.
            val dumpName = listOf("r%05d", "f%05d").map { it.format(step) }
                .firstOrNull { run.dumps.containsKey(it) }
            if (dumpName != null && step >= 1832) {
                val ew = run.region(dumpName, "ewram")
                box.font.serialize(ownFont, 0)
                assertEquals(
                    (0 until 0x18).map { u8(ew, G_HELP_BOX_ST - EWRAM + it) },
                    (0 until 0x18).map { ownFont[it].toInt() and 0xFF },
                    "ewram gHelpBoxSt.font $dumpName",
                )
                for ((i, strip) in box.texts.withIndex()) {
                    strip.serialize(ownStrip, 0)
                    val at = G_HELP_BOX_ST - EWRAM + 0x18 + i * 8
                    assertEquals(
                        (0 until 8).map { u8(ew, at + it) },
                        (0 until 8).map { ownStrip[it].toInt() and 0xFF },
                        "ewram gHelpBoxSt.text[$i] $dumpName",
                    )
                }
            }

            // Compare OBJ VRAM text strips bit-for-bit at settled weapon & item checkpoints.
            if (step == 1850 || step == 1880 || step == 1950) {
                val vramDump = run.region("f%05d".format(step), "vram")
                checkStrips(vramDump, vram.vram, step)
            }
        }
    }

    private fun checkStrips(capture: ByteArray, own: ByteArray, step: Int) {
        var nonBgPixels = 0
        for (strip in 0 until 3) {
            for (half in 0..1) {
                val at = DEFAULT_STRIP_VRAM_OFFSET + strip * 0x800 + half * 0x400
                for (k in 0 until STRIP_ROW_BYTES) {
                    val c = capture[at + k].toInt() and 0xFF
                    assertEquals(
                        c,
                        own[at + k].toInt() and 0xFF,
                        "strip $strip half $half +$k f$step",
                    )
                    if (c != 0x44) nonBgPixels++
                }
            }
        }
        assertTrue(nonBgPixels > 100, "rendered glyph pixels present in strips f$step")
    }

    private fun readMsgCopy(messages: MsgStrings, msgId: Int): ByteArray {
        val buf = messages.getStringFromIndex(msgId)
        var end = 0
        while (buf[end].toInt() != 0) end++
        return buf.copyOf(end + 1)
    }

    private fun assertCStringEquals(expected: ByteArray, actualShared: ByteArray) {
        var end = 0
        while (actualShared[end].toInt() != 0) end++
        assertArrayEquals(expected, actualShared.copyOf(end + 1))
    }

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"
        const val BOX = "gProcScr_HelpBox"
        const val INTRO = "ProcScr_HelpBoxIntro"
        const val SCROLL = "gProcScr_HelpBoxTextScroll"

        const val FIRST = 1825
        const val CLOSE = 1956
        const val LAST = 1961

        const val EWRAM = GbaMem.EWRAM
        const val G_HELP_BOX_ST = 0x0203E794
        const val SS_UNIT = 0x0C
        const val UNIT_ITEMS = 0x1E
        const val IA_WEAPON = 1 shl 0

        const val ITEM_SWORD_STEEL_WORD = 0x1E03
        const val ITEM_LANCE_SILVER_WORD = 0x1417
        const val ITEM_VULNERARY_WORD = 0x036C

        const val MSG_WTYPE_SWORD = 0x505
        const val MSG_WTYPE_LANCE = 0x506
        const val MSG_RANGE_1 = 0x523
        const val MSG_RANK_D = 0x52E
        const val MSG_RANK_A = 0x531

        const val DEFAULT_STRIP_VRAM_OFFSET = 0x13000
        const val STRIP_ROW_BYTES = 0x360

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
        fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)
    }
}
