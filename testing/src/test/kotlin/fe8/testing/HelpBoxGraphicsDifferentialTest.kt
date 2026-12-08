package fe8.testing

import fe8.game.RomView
import fe8.game.text.Fe8Text
import fe8.game.ui.HelpBox
import fe8.game.ui.HelpPromptSprite
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gba.testkit.WatchTrace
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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * Differential verification of `IS-2e` (`PC-11e` reuse) against `ram_trace_prologue_statscreen`
 * (`IS-cap1`) across Window A (`f1565..1780`) and Window B (`f1825..1960`):
 *
 * - `LoadHelpBoxGfx(vram = 0, palId = -1)` default arms (`0x06013000`, palette bank `5` -> `0x15`,
 *   `oam2Base = 0x5180`), `Pal_HelpBox` in bank `0x15` (`ewram` `gPaletteBuffer`, `pal.watch.bin`,
 *   `f*.pal.bin`), and all 5 decompressed `gGfx_HelpTextBox*` blocks in OBJ VRAM
 *   (`0x13360, 0x13760, 0x13B60, 0x13F60, 0x14360`) across `f01590..f01950`.
 * - `DisplayHelpBoxObj(xBox, yBox, wBox, hBox, noHelpSprite = false)` across all 350 active frames
 *   of Window A (`f1566..1780`) and Window B (`f1826..1960`): multi-size interpolation, narrow
 *   16 px right columns (`(w + 7) & 0x10 != 0`), partial-width edges/corners (`(w & 0xF) != 0`),
 *   `"HELP"` header tab sprite (`oam2 = 0x01FB` at `(x, y - 0xB)`), `oam.watch.bin`,
 *   `f*.oam.bin`, and layer-0 `sSpritePool` snapshots including `r01574` and `r01834`.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class HelpBoxGraphicsDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private var rom: RomView? = null

    @AfterAll
    fun releaseReferenceData() {
        rom = null
    }

    private data class Rig(
        val engine: ProcEngine,
        val hardware: BgHardware,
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
        val box = HelpBox(engine, layers, hardware, view, textSystem, prompt, messages)
        return Rig(engine, hardware, layers, oam, box)
    }

    private fun loadRom(): RomView {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val romFile = File(
            System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
            "baserom.gba",
        )
        assumeTrue(romFile.isFile, "ROM not present")
        return rom ?: RomView.ofRom(romFile.readBytes()).also { rom = it }
    }

    @Test
    @VerifiesPort("LoadHelpBoxGfx")
    fun `loadHelpBoxGfx default arms match IS-cap1 VRAM, palette bank 0x15, and oam2Base`() {
        val view = loadRom()
        val run = ref.run(RUN)
        assumeTrue(run.hasWatch("helpbox"), "$RUN has no helpbox watch")
        assumeTrue(run.hasWatch("pal"), "$RUN has no pal watch")
        for (fnum in VRAM_SNAPSHOTS) {
            assumeTrue(run.dumps.containsKey("f%05d".format(fnum)), "$RUN f$fnum not present")
        }

        val helpboxWatch = run.watch("helpbox")
        val palWatch = run.watch("pal")

        // Before Window A starts at f1565: gHelpBoxSt is zero and palette bank 0x15 is clear.
        assertEquals(0, helpboxWatch.u32(1564, HBST_FONT_VRAM))
        assertEquals(0, helpboxWatch.u16(1564, HBST_OAM2_BASE))
        val prePal = palWatch.step(1564)
        assertTrue(
            (0 until 16).all { i -> u16(prePal, (DEFAULT_PAL_BANK * 16 + i) * 2) == 0 },
            "palette bank 0x15 clear before f1565",
        )

        // Exercise default arms (vram = 0, palId = -1) for both Window A and Window B.
        val (_, hwA, _, _, boxA) = newRig(view)
        boxA.loadHelpBoxGfx(vram = 0, palId = -1)
        val (_, hwB, _, _, boxB) = newRig(view)
        boxB.loadHelpBoxGfx(vram = 0, palId = -1)

        assertEquals(DEFAULT_OAM2_BASE, boxA.oam2Base, "Window A oam2Base")
        assertEquals(DEFAULT_OAM2_BASE, boxB.oam2Base, "Window B oam2Base")

        // gHelpBoxSt font VRAM, palette bank, and oam2_base match across Window A and Window B.
        for (step in (1565..1780) + (1825..1960)) {
            assertEquals(DEFAULT_VRAM, helpboxWatch.u32(step, HBST_FONT_VRAM), "vram f$step")
            assertEquals(DEFAULT_PAL_BANK, helpboxWatch.u16(step, HBST_FONT_PAL), "palId f$step")
            assertEquals(DEFAULT_OAM2_BASE, helpboxWatch.u16(step, HBST_OAM2_BASE), "oam2 f$step")
        }
        val exitTags = listOf("call_StartStatScreenHelp_1_exit", "call_StartStatScreenHelp_2_exit")
        for (callTag in exitTags) {
            val ew = run.region(callTag, "ewram")
            assertEquals(
                DEFAULT_VRAM,
                u32(ew, ADDR_G_HELP_BOX_ST + HBST_FONT_VRAM - EWRAM),
                "$callTag vram",
            )
            assertEquals(
                DEFAULT_OAM2_BASE,
                u16(ew, ADDR_G_HELP_BOX_ST + HBST_OAM2_BASE - EWRAM),
                "$callTag oam2",
            )
        }

        // Palette bank 0x15 matches gPaletteBuffer (r01565 / r01825 / exit), pal watch, and f*.pal.
        val expectedPal = (0 until 16).map { i ->
            hwA.palette[DEFAULT_PAL_BANK * 16 + i].toInt() and 0xFFFF
        }
        val ownPalB = (0 until 16).map { i ->
            hwB.palette[DEFAULT_PAL_BANK * 16 + i].toInt() and 0xFFFF
        }
        assertEquals(expectedPal, ownPalB, "Window A and B hardware.palette bank 0x15")
        assertFalse(expectedPal.all { it == 0 }, "Pal_HelpBox is non-zero")

        for (ewTag in listOf("call_StartStatScreenHelp_1_exit", "r01565", "r01825")) {
            val ew = run.region(ewTag, "ewram")
            val cap = (0 until 16).map { i ->
                u16(ew, ADDR_G_PALETTE + (DEFAULT_PAL_BANK * 16 + i) * 2 - EWRAM)
            }
            assertEquals(expectedPal, cap, "gPaletteBuffer bank 0x15 at $ewTag")
        }
        for (step in (1566..1780) + (1825..1960)) {
            val palBuf = palWatch.step(step)
            val cap = (0 until 16).map { i -> u16(palBuf, (DEFAULT_PAL_BANK * 16 + i) * 2) }
            assertEquals(expectedPal, cap, "pal.watch bank 0x15 f$step")
        }
        for (fnum in VRAM_SNAPSHOTS) {
            val palSnap = run.region("f%05d".format(fnum), "pal")
            val cap = (0 until 16).map { i -> u16(palSnap, (DEFAULT_PAL_BANK * 16 + i) * 2) }
            assertEquals(expectedPal, cap, "f$fnum.pal bank 0x15")
        }

        // All 5 decompressed gGfx_HelpTextBox* blocks match captured OBJ VRAM byte-for-byte.
        val scratch = ByteArray(0x2000)
        val blockLengths = GFX_BLOCKS.map { gfx -> view.decompressInto(gfx, scratch, 0) }
        assertTrue(blockLengths.all { it > 0 }, "all 5 gGfx_HelpTextBox* blocks non-empty")

        val preVram = run.region("f01560", "vram")
        val preMatchesAll = GFX_OFFSETS.indices.all { i ->
            val at = DEFAULT_VRAM_OFFSET + GFX_OFFSETS[i]
            (0 until blockLengths[i]).all { k -> preVram[at + k] == hwA.vram[at + k] }
        }
        assertFalse(preMatchesAll, "f01560 OBJ VRAM does not yet hold all help box tiles")

        for (fnum in VRAM_SNAPSHOTS) {
            val vram = run.region("f%05d".format(fnum), "vram")
            val hw = if (fnum < 1800) hwA else hwB
            for (i in GFX_OFFSETS.indices) {
                val at = DEFAULT_VRAM_OFFSET + GFX_OFFSETS[i]
                for (k in 0 until blockLengths[i]) {
                    assertEquals(
                        vram[at + k].toInt() and 0xFF,
                        hw.vram[at + k].toInt() and 0xFF,
                        "OBJ VRAM block $i byte $k f$fnum",
                    )
                }
            }
        }
    }

    @Test
    @VerifiesPort("DisplayHelpBoxObj")
    fun `displayHelpBoxObj multi-size, narrow, partial-width, and tab OAM match IS-cap1`() {
        val view = loadRom()
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val run = ref.run(RUN)
        assumeTrue(run.hasWatch("procs"), "$RUN has no procs watch")
        assumeTrue(run.hasWatch("oam"), "$RUN has no oam watch")

        val procs = run.watch("procs")
        val oamWatch = run.watch("oam")
        val (_, _, layers, oam, box) = newRig(view)
        box.loadHelpBoxGfx(vram = 0, palId = -1)

        var narrowOnlyCount = 0
        var partialOnlyCount = 0
        var bothCount = 0
        var neitherCount = 0
        val distinctSizes = HashSet<Pair<Int, Int>>()
        val oamByStep = HashMap<Int, List<List<Int>>>()

        for (step in (1566..1780) + (1826..1960)) {
            val row = ProcArrayDump.ofWatch(procs, step, names).find(BOX)
            assertNotNull(row, "gProcScr_HelpBox active f$step")
            assertTrue(row!!.scrCur > 1, "gProcScr_HelpBox rendering f$step")
            assertEquals(0, row.u8(HB_NO_HELP_SPRITE), "noHelpSprite == false f$step")

            val x = row.s16(HB_X)
            val y = row.s16(HB_Y)
            val w = row.s16(HB_W)
            val h = row.s16(HB_H)
            distinctSizes += (w to h)

            val isNarrow = ((w + 7) and 0x10) != 0
            val isPartial = (w and 0xF) != 0
            when {
                isNarrow && isPartial -> bothCount++
                isNarrow -> narrowOnlyCount++
                isPartial -> partialOnlyCount++
                else -> neitherCount++
            }

            layers.clear()
            oam.syncHi()
            oam.hiPut = 0
            box.displayHelpBoxObj(x, y, w, h, noHelpSprite = false)
            layers.pushLayerObjects(0) { entry ->
                oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
            }

            // Verify "HELP" header tab sprite on layer 0 at (x, y - 0xB) with oam2 = 0x01FB.
            val layerEntries = collectLayerEntries(layers)
            val tabEntries = layerEntries.filter { it.oam2 == HELP_TAB_OAM2 }
            assertEquals(1, tabEntries.size, "single HELP tab sprite on layer 0 f$step")
            val tab = tabEntries.single()
            assertEquals(HelpBox.G_OBJECT_32X16, tab.objId, "HELP tab uses gObject_32x16 f$step")
            assertEquals(x and 0x1FF, tab.oam1 and 0x1FF, "HELP tab X f$step")
            assertEquals((y - 0xB) and 0xFF, tab.oam0 and 0xFF, "HELP tab Y - 0xB f$step")

            // Compare emitted hardware OAM with oam.watch.bin at step + 1 (post-VBlank SyncHiOam).
            val ownOam = ownOamBoxEntries(oam)
            oamByStep[step] = ownOam
            assertEquals(
                captureOamBoxEntries(oamWatch.step(step + 1)),
                ownOam,
                "hardware OAM f$step (w=$w, h=$h, narrow=$isNarrow, partial=$isPartial)",
            )

            // Verify layer-0 sSpritePool at EWRAM/IWRAM snapshots (incl. r01574 and r01834).
            val dumpName = listOf("r%05d", "f%05d").map { it.format(step) }
                .firstOrNull { run.dumps.containsKey(it) }
            if (dumpName != null) {
                val ew = run.region(dumpName, "ewram")
                val iw = run.region(dumpName, "iwram")
                assertEquals(
                    capturePool(ew, iw),
                    ownPool(layers),
                    "layer 0 sSpritePool $dumpName (w=$w, h=$h)",
                )
            }
        }

        // Verify full *.oam.bin snapshots (f*.oam.bin holds the OAM synced from step - 1).
        for (fnum in VRAM_SNAPSHOTS) {
            val snapOam = run.region("f%05d".format(fnum), "oam")
            assertEquals(
                captureOamBoxEntries(snapOam),
                oamByStep[fnum - 1],
                "full f$fnum.oam.bin matches step ${fnum - 1}",
            )
        }

        // Confirm multi-size and all four narrow/partial combinations were exercised.
        assertTrue(
            distinctSizes.size >= 40,
            "expected >= 40 distinct (w, h), got ${distinctSizes.size}",
        )
        assertTrue(narrowOnlyCount > 0, "narrow-column-only frames exercised")
        assertTrue(partialOnlyCount > 0, "partial-width-only frames exercised (e.g. r01574)")
        assertTrue(
            bothCount > 0,
            "both narrow-column and partial-width frames exercised (e.g. r01834)",
        )
        assertTrue(neitherCount > 0, "aligned frames exercised (e.g. f01590)")
    }

    private data class LayerEntry(val oam1: Int, val oam0: Int, val oam2: Int, val objId: Int)

    private fun collectLayerEntries(layers: SpriteLayers): List<LayerEntry> {
        val out = ArrayList<LayerEntry>()
        var e = layers.layers[0].next
        while (e != null && e in layers.pool) {
            if (isBoxOrTabAttr2(e.oam2)) {
                out += LayerEntry(e.oam1, e.oam0, e.oam2, e.obj!!.id)
            }
            e = e.next
        }
        return out
    }

    private fun ownPool(layers: SpriteLayers): List<List<Int>> =
        collectLayerEntries(layers).map { listOf(it.oam1, it.oam0, it.oam2, it.objId) }

    private fun capturePool(ewram: ByteArray, iwram: ByteArray): List<List<Int>> {
        val allocIt = GbaMem.u32(iwram, GbaMem.IWRAM, ADDR_G_SPRITE_ALLOC_IT)
        var addr = u32(ewram, ADDR_S_SPRITE_LAYERS - EWRAM)
        val out = ArrayList<List<Int>>()
        while (addr in ADDR_S_SPRITE_POOL until allocIt) {
            val base = addr - EWRAM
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

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"
        const val BOX = "gProcScr_HelpBox"
        const val EWRAM = GbaMem.EWRAM

        const val DEFAULT_VRAM = 0x06013000
        const val DEFAULT_VRAM_OFFSET = 0x13000
        const val DEFAULT_PAL_BANK = 0x15
        const val DEFAULT_OAM2_BASE = 0x5180
        const val HELP_TAB_OAM2 = 0x01FB

        const val ADDR_G_PALETTE = 0x020228A8
        const val ADDR_G_HELP_BOX_ST = 0x0203E794
        const val ADDR_S_SPRITE_POOL = 0x02029D8C
        const val ADDR_S_SPRITE_LAYERS = 0x0202A58C
        const val ADDR_G_SPRITE_ALLOC_IT = 0x03004970

        const val HBST_FONT_VRAM = 0x00
        const val HBST_FONT_PAL = 0x14
        const val HBST_OAM2_BASE = 0x30

        const val HB_X = 0x30
        const val HB_Y = 0x32
        const val HB_W = 0x34
        const val HB_H = 0x36
        const val HB_NO_HELP_SPRITE = 0x52

        val VRAM_SNAPSHOTS = listOf(1590, 1620, 1650, 1680, 1710, 1740, 1770, 1850, 1880, 1950)
        val GFX_BLOCKS = intArrayOf(0x08A0285C, 0x08A02884, 0x08A028AC, 0x08A02914, 0x08A02980)
        val GFX_OFFSETS = intArrayOf(0x360, 0x760, 0xB60, 0xF60, 0x1360)

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
        fun s16(b: ByteArray, o: Int): Int = u16(b, o).toShort().toInt()
        fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)
        fun ProcArrayDump.Proc.s16(field: Int): Int = u16(field).toShort().toInt()
    }
}
