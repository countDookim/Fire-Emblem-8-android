package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BattleMapNodes
import fe8.game.bm.BmMap
import fe8.game.bm.BmSt
import fe8.game.bm.CamMove
import fe8.game.bm.ChapterData
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.ChapterTitle
import fe8.game.bm.PlaySt
import fe8.game.bm.PlayerInterface
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitSpriteHandles
import fe8.game.bm.UnitSprites
import fe8.game.bm.UnitSpritesOam
import fe8.game.bm.UnitTable
import fe8.game.chapterstatus.ChapterStatusProcState
import fe8.game.chapterstatus.ChapterStatusScreen
import fe8.game.chapterstatus.ChapterStatusSprites
import fe8.game.chapterstatus.ChapterStatusText
import fe8.game.text.Fe8Text
import fe8.game.ui.GreenText
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.MuralBackground
import fe8.game.worldmap.GmData
import fe8.game.worldmap.WmNodeData
import fe8.game.worldmap.WmPathData
import fe8.game.worldmap.WorldMapPath
import gba.core.VerifiesPort
import gba.testkit.RamSymbols
import gba.testkit.ReferenceData
import gbafe.core.flags.FlagStore
import gbafe.core.rng.RngService
import gbafe.core.time.GameClock
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.render.BgHardware
import gbafe.render.OamBuffer
import gbafe.render.ScreenFade
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextHost
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-6d` ([ChapterStatusSprites], [TextSystem.formatTime],
 * [TextSystem.putTime]) against `ram_trace_prologue_status` (`f1282..1345` and `f1887..1930`):
 * - `StatusScreenSpriteDraw_Init`: `call_StatusScreenSpriteDraw_Init_1` (`f1282`) and `_2`
 *   (`f1887`), OBJ VRAM (`0x06010000`, `0x06016800`, `0x06017000`), OBJ palettes (`0x10..0x11`,
 *   `0x13`, `0x14`, `0x17`), and `unk_64 = 0`.
 * - `StatusScreenSpriteDraw_Loop`: 35 OAM entries (`Sprite_ChapterStatus_*`, unit text
 *   `0x3C0..0x3D8`, `PutUnitSprite` Eirika/O'Neill), `SyncUnitSpriteSheet` OBJ VRAM
 *   `0x06011000..0x06013000`, and `PutTime` `BG0` tiles `(21..27, 16..17)`.
 * - `UpdateStatusFactionSelectorGlow`: `pal[0x17E]` (`PAL_OBJ_COLOR(7, 14)`) glow curve and
 *   `unitIndex` toggle reset.
 * - `FormatTime` & `PutTime`: `hours:minutes:seconds` math, colon blink (`0xC8 <-> 0x00`), and
 *   `BG0` tiles.
 */
class ChapterStatusSpritesDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val sym = RamSymbols.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private fun assumeInputs() {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        assumeTrue(romFile.isFile, "ROM not present (run tools/setup.sh)")
    }

    @Test
    @VerifiesPort("StatusScreenSpriteDraw_Init")
    fun `statusScreenSpriteDrawInit loads OBJ VRAM, palettes, chapter title, and clears unk64`() {
        assumeInputs()
        val romBytes = romFile.readBytes()
        verifySpriteInitCase(romBytes, idx = 1, settledFullFrame = 1305)
        verifySpriteInitCase(romBytes, idx = 2, settledFullFrame = 1910)
    }

    private fun verifySpriteInitCase(romBytes: ByteArray, idx: Int, settledFullFrame: Int) {
        val h = Harness(ref.run(RUN), sym, romBytes)
        val ewEntry = h.run.region("call_StatusScreenSpriteDraw_Init_${idx}_entry", "ewram")
        val iwEntry = h.run.region("call_StatusScreenSpriteDraw_Init_${idx}_entry", "iwram")
        val ewExit = h.run.region("call_StatusScreenSpriteDraw_Init_${idx}_exit", "ewram")
        val vrSettled = h.run.region("f%05d".format(settledFullFrame), "vram")

        h.seedFrom(ewEntry, iwEntry)

        // Pre-dirty target OBJ VRAM, OBJ palettes, and unk64 to confirm Init writes all of them.
        h.hardware.vram.fill(0x5A.toByte(), 0x10000, 0x10800)
        h.hardware.vram.fill(0x5A.toByte(), 0x16800, 0x17800)
        for (bank in listOf(0x10, 0x11, 0x13, 0x14, 0x17)) {
            h.hardware.palette.fill(0x1234.toShort(), bank * 16, (bank + 1) * 16)
        }
        h.hardware.modifiedPalette = false

        val parentProc = h.engine.start(h.chapterStatus.script, 3)
        val childProc = h.engine.start(h.chapterStatusSprites.script, parentProc)
        val childState = childProc.state as ChapterStatusProcState
        childState.unk64 = 0x4321

        h.chapterStatusSprites.init(childProc)

        assertEquals(0, childState.unk64, "init $idx unk_64 cleared")
        assertTrue(h.hardware.modifiedPalette, "init $idx palette sync enabled")
        assertEquals(0x380, h.chapterTitle.chrStr, "init $idx chapterTitle chrStr")

        for (bank in listOf(0x10, 0x11, 0x13, 0x14, 0x17)) {
            for (c in 0 until 16) {
                val palIdx = bank * 16 + c
                assertEquals(
                    u16(ewExit, PALETTE_BUFFER - EWRAM + palIdx * 2),
                    h.hardware.palette[palIdx].toInt() and 0xFFFF,
                    "init $idx palette[$palIdx] (bank 0x${bank.toString(16)})",
                )
            }
        }

        // LoadObjUIGfx copies 4 rows of 0x12 tiles to OBJ VRAM 0x10000 (stride 0x400).
        for (row in 0 until 4) {
            val start = 0x10000 + row * 0x400
            val end = start + 0x12 * 0x20
            assertArrayEquals(
                vrSettled.copyOfRange(start, end),
                h.hardware.vram.copyOfRange(start, end),
                "init $idx LoadObjUIGfx row $row",
            )
        }

        // Img_StatusScreenLabelSprites (0x680 bytes) at OBJ_CHR_ADDR(0x340) (0x16800..0x16E80).
        assertArrayEquals(
            vrSettled.copyOfRange(0x16800, 0x16E80),
            h.hardware.vram.copyOfRange(0x16800, 0x16E80),
            "init $idx label sprites OBJ 0x340..0x373",
        )

        // PutChapterTitleGfx(0xB80, ...) at OBJ_CHR_ADDR(0x380) (0x17000..0x17800).
        assertArrayEquals(
            vrSettled.copyOfRange(0x17000, 0x17800),
            h.hardware.vram.copyOfRange(0x17000, 0x17800),
            "init $idx chapter title OBJ 0x380..0x3BF",
        )
    }

    @Test
    @VerifiesPort("StatusScreenSpriteDraw_Loop")
    fun `statusScreenSpriteDrawLoop matches OAM, unit sprites, and BG0 PutTime across toggles`() {
        assumeInputs()
        val romBytes = romFile.readBytes()
        verifySpriteLoopWindow(
            romBytes = romBytes,
            idx = 1,
            initEntryFrame = 1277,
            priorFullFrame = 1265,
            endFrame = 1345,
            toggleFrames = mapOf(1310 to 1, 1330 to 0),
            checkFullFrames = listOf(1305, 1325, 1345),
        )
        verifySpriteLoopWindow(
            romBytes = romBytes,
            idx = 2,
            initEntryFrame = 1882,
            priorFullFrame = 1850,
            endFrame = 1930,
            toggleFrames = mapOf(1915 to 1),
            checkFullFrames = listOf(1910, 1930),
        )
    }

    private fun verifySpriteLoopWindow(
        romBytes: ByteArray,
        idx: Int,
        initEntryFrame: Int,
        priorFullFrame: Int,
        endFrame: Int,
        toggleFrames: Map<Int, Int>,
        checkFullFrames: List<Int>,
    ) {
        val h = Harness(ref.run(RUN), sym, romBytes)
        val ewInitEntry = h.run.region("call_ChapterStatus_Init_${idx}_entry", "ewram")
        val iwInitEntry = h.run.region("call_ChapterStatus_Init_${idx}_entry", "iwram")
        val vrPrior = h.run.region("f%05d".format(priorFullFrame), "vram")

        h.seedFrom(ewInitEntry, iwInitEntry, vrPrior)

        // Start gProcScr_ChapterStatusScreen at ChapterStatus_Init (scrCur = 4) and run Init,
        // DrawText, and ShowAllLayers on initExitFrame (f1281 / f1886).
        val statusProc = h.engine.start(h.chapterStatus.script, 3)
        val statusState = statusProc.state as ChapterStatusProcState
        h.chapterStatus.init(statusProc)
        h.chapterStatus.hooks.drawText(statusProc)
        h.chapterStatus.showAllLayers()

        val spriteProc = h.engine.find(h.chapterStatusSprites.script)
        assertNotNull(spriteProc, "window $idx started ProcScr_StatusScreenSpriteDraw")
        // Keep gProcScr_ChapterStatusScreen idle at label 0 (loopKeyHandler is IS-6c, no-op here).
        h.engine.goto(statusProc, 0)

        // Advance gameClock across the Init frames (initEntryFrame+1 .. initEntryFrame+4) to match f1281/f1886.
        repeat(4) { h.gameClock.increment() }

        for (f in (initEntryFrame + 5)..endFrame) {
            h.gameClock.increment()
            h.sprites.clear()
            h.oam.clear(0, OamBuffer.OBJ_COUNT)
            h.oam.hiPut = 0

            val newUnitIndex = toggleFrames[f]
            if (newUnitIndex != null) {
                statusState.unitIndex = newUnitIndex
                h.chapterStatusText.drawChapterStatusTextForUnit(statusState.units[newUnitIndex])
            }

            h.engine.run(h.engine.root(3))
            h.sprites.pushLayerObjects(0) { entry ->
                h.oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
            }
            val pushedHalfwords = h.oam.hiPut
            h.oam.syncHi()

            if (f in checkFullFrames) {
                val stem = "f%05d".format(f)
                val ewRef = h.run.region(stem, "ewram")
                val oamRef = h.run.region(stem, "oam")
                val vrRef = h.run.region(stem, "vram")

                assertEquals(35 * 4, pushedHalfwords, "$stem OAM entry count")
                for (objIdx in 0 until 35) {
                    for (hwIdx in 0..2) {
                        assertEquals(
                            u16(oamRef, objIdx * 8 + hwIdx * 2),
                            h.oam.oam[objIdx * 4 + hwIdx].toInt() and 0xFFFF,
                            "$stem OAM[$objIdx] hw $hwIdx",
                        )
                    }
                }
                // Next OAM slot is offscreen (cleared).
                assertEquals(OamBuffer.OFFSCREEN_Y, h.oam.oam[35 * 4].toInt() and 0xFFFF, "$stem OAM[35] y")

                // SyncUnitSpriteSheet VRAM (0x06011000..0x06013000) matches reference.
                assertArrayEquals(
                    vrRef.copyOfRange(0x11000, 0x13000),
                    h.hardware.vram.copyOfRange(0x11000, 0x13000),
                    "$stem unit sprite VRAM 0x11000..0x13000",
                )

                // BG0 PutTime tiles (19..27, 16..17).
                assertPutTimeTilesMatch(h, ewRef, stem)
            }
        }
    }

    @Test
    @VerifiesPort("UpdateStatusFactionSelectorGlow")
    fun `updateStatusFactionSelectorGlow matches pal 0x17E curve and toggle reset`() {
        assumeInputs()
        val romBytes = romFile.readBytes()

        // 1) Standalone cycle and toggle reset verification.
        val unitHarness = Harness(ref.run(RUN), sym, romBytes)
        val unitProc = unitHarness.engine.start(unitHarness.chapterStatus.script, 3)
        val unitState = unitProc.state as ChapterStatusProcState
        unitState.unitIndex = 0
        unitState.unitIndexPrev = 0
        unitState.timer = 0
        unitHarness.hardware.modifiedPalette = false

        unitHarness.chapterStatusSprites.updateStatusFactionSelectorGlow(unitProc)
        assertTrue(unitHarness.hardware.modifiedPalette)
        assertEquals(0x7FFF, unitHarness.hardware.palette[PAL_SELECTOR_GLOW].toInt() and 0xFFFF)
        assertEquals(1, unitState.timer)

        for (step in 1..28) {
            unitHarness.chapterStatusSprites.updateStatusFactionSelectorGlow(unitProc)
        }
        assertEquals(29, unitState.timer)
        // Transition with unitIndex change: color uses old timer (29 -> mod=14 -> 0x0C63), timer resets to 0.
        unitState.unitIndex = 1
        unitHarness.chapterStatusSprites.updateStatusFactionSelectorGlow(unitProc)
        assertEquals(0, unitState.timer)
        assertEquals(1, unitState.unitIndexPrev)
        assertEquals(0x0C63, unitHarness.hardware.palette[PAL_SELECTOR_GLOW].toInt() and 0xFFFF)

        // Next call uses timer=0 -> 0x7FFF.
        unitHarness.chapterStatusSprites.updateStatusFactionSelectorGlow(unitProc)
        assertEquals(1, unitState.timer)
        assertEquals(0x7FFF, unitHarness.hardware.palette[PAL_SELECTOR_GLOW].toInt() and 0xFFFF)

        // 2) Differential verification over ram_trace_prologue_status Entry 1 (f1282..1345) & Entry 2 (f1887..1930).
        verifyGlowTrace(
            romBytes = romBytes,
            idx = 1,
            initExitFrame = 1281,
            endFrame = 1345,
            toggleFrames = mapOf(1310 to 1, 1330 to 0),
            sampleFrames = listOf(1282, 1285, 1305, 1310, 1311, 1325, 1330, 1331, 1345),
        )
        verifyGlowTrace(
            romBytes = romBytes,
            idx = 2,
            initExitFrame = 1886,
            endFrame = 1930,
            toggleFrames = mapOf(1915 to 1),
            sampleFrames = listOf(1887, 1910, 1915, 1916, 1930),
        )
    }

    private fun verifyGlowTrace(
        romBytes: ByteArray,
        idx: Int,
        initExitFrame: Int,
        endFrame: Int,
        toggleFrames: Map<Int, Int>,
        sampleFrames: List<Int>,
    ) {
        val h = Harness(ref.run(RUN), sym, romBytes)
        val ewInitExit = h.run.region("call_StatusScreenSpriteDraw_Init_${idx}_exit", "ewram")
        val iwInitExit = h.run.region("call_StatusScreenSpriteDraw_Init_${idx}_exit", "iwram")
        h.seedFrom(ewInitExit, iwInitExit)

        val proc = h.engine.start(h.chapterStatus.script, 3)
        val state = proc.state as ChapterStatusProcState
        state.unitIndex = 0
        state.unitIndexPrev = 0
        state.timer = 0

        val palWatch = h.run.watch("pal")
        val procAddr = procAddressFromCalls(h.run, "call_ChapterStatus_Init_${idx}_entry")
        val procOff = procAddr - EWRAM

        for (f in (initExitFrame + 1)..endFrame) {
            toggleFrames[f]?.let { state.unitIndex = it }
            h.chapterStatusSprites.updateStatusFactionSelectorGlow(proc)

            if (f in sampleFrames) {
                val ewRef = regionEwram(h.run, f)
                val expectedColor = u16(ewRef, PALETTE_BUFFER - EWRAM + PAL_SELECTOR_GLOW * 2)
                assertEquals(
                    expectedColor,
                    h.hardware.palette[PAL_SELECTOR_GLOW].toInt() and 0xFFFF,
                    "glow $idx f$f gPaletteBuffer[0x17E]",
                )
                assertEquals(u8(ewRef, procOff + CS_TIMER), state.timer, "glow $idx f$f timer")
                assertEquals(
                    u8(ewRef, procOff + CS_UNIT_INDEX_PREV),
                    state.unitIndexPrev,
                    "glow $idx f$f unitIndexPrev",
                )
                // PAL RAM reflects the previous frame's synced gPaletteBuffer or current on next VBlank.
                assertEquals(
                    expectedColor,
                    palWatch.u16(f + 1, PAL_SELECTOR_GLOW * 2),
                    "glow $idx f$f -> pal[${f + 1}][0x17E]",
                )
            }
        }
    }

    @Test
    @VerifiesPort("FormatTime", "PutTime")
    fun `formatTime and putTime match reference BG0 tiles, blink phases, and VRAM`() {
        assumeInputs()
        val romBytes = romFile.readBytes()
        val h = Harness(ref.run(RUN), sym, romBytes)

        // Direct FormatTime checks (60 fps -> hours, minutes, seconds, 30-frame colon blink).
        val hms = IntArray(3)
        assertFalse(h.text.formatTime(2174, hms), "f1305 clock 2174 hs=false")
        assertArrayEquals(intArrayOf(0, 0, 36), hms)

        assertTrue(h.text.formatTime(2194, hms), "f1325 clock 2194 hs=true")
        assertArrayEquals(intArrayOf(0, 0, 36), hms)

        assertFalse(h.text.formatTime(3600, hms), "1 minute")
        assertArrayEquals(intArrayOf(0, 1, 0), hms)

        assertFalse(h.text.formatTime(216000, hms), "1 hour")
        assertArrayEquals(intArrayOf(1, 0, 0), hms)

        assertTrue(h.text.formatTime(215999999, hms), "max game clock 999:59:59")
        assertArrayEquals(intArrayOf(999, 59, 59), hms)

        // Differential PutTime checks at f1305 (colon on), f1325 (colon off), f1345 (colon on),
        // f1910 (colon on), f1930 (colon off).
        for (frame in listOf(1305, 1325, 1345, 1910, 1930)) {
            val stem = "f%05d".format(frame)
            val ew = h.run.region(stem, "ewram")
            val iw = h.run.region(stem, "iwram")
            val vr = h.run.region(stem, "vram")
            h.seedFrom(ew, iw, vr)

            val bg0 = h.hardware.mapBuffer(0)
            // Pre-dirty the PutTime area (19..27, 16..17) so PutTime must rewrite every tile.
            for (y in 16..17) {
                for (x in 19..27) {
                    bg0[y * 32 + x] = 0x5555.toShort()
                }
            }
            // Also clear special char cache & pre-dirty VRAM above chrCounter to test glyph drawing.
            h.text.initTextFont(null, TextSystem.VRAM_DEFAULT, TextSystem.CHR_DEFAULT, TextSystem.PAL_DEFAULT)
            h.text.activeFont.chrCounter = u16(ew, DEFAULT_FONT - EWRAM + 0x12)
            h.text.loadSpecialCharList(ew, SPECIAL_CHAR_LIST - EWRAM)

            h.text.putTime(
                bg0,
                16 * 32 + 19,
                TextSystem.COLOR_SYSTEM_BLUE,
                h.gameClock.get().toInt(),
                false,
            )

            // Note: cells 19..20 are left untouched by PutTime when hours < 10 (0 in reference).
            for (y in 16..17) {
                for (x in 21..27) {
                    val off = y * 32 + x
                    assertEquals(
                        u16(ew, BG0_BUFFER - EWRAM + off * 2),
                        bg0[off].toInt() and 0xFFFF,
                        "$stem PutTime BG0($x, $y)",
                    )
                }
            }
        }
    }

    private fun assertPutTimeTilesMatch(h: Harness, ew: ByteArray, label: String) {
        val bg0 = h.hardware.mapBuffer(0)
        for (y in 16..17) {
            for (x in 19..27) {
                val off = y * 32 + x
                assertEquals(
                    u16(ew, BG0_BUFFER - EWRAM + off * 2),
                    bg0[off].toInt() and 0xFFFF,
                    "$label PutTime BG0($x, $y)",
                )
            }
        }
    }

    private fun regionEwram(run: ReferenceData.Run, frame: Int): ByteArray =
        run.region(dumpKey(run, frame), "ewram")

    private fun dumpKey(run: ReferenceData.Run, frame: Int): String {
        val full = "f%05d".format(frame)
        if (full in run.dumps) return full
        val ram = "r%05d".format(frame)
        if (ram in run.dumps) return ram
        error("no dump for frame $frame in $RUN")
    }

    private fun procAddressFromCalls(run: ReferenceData.Run, tag: String): Int {
        val callsFile = File(ref.root, "$RUN/calls.txt")
        val row = callsFile.readLines()
            .map { it.trim().split(Regex("\\s+")) }
            .first { it[0] == tag }
        return row[3].toInt(16)
    }

    private class Harness(
        val run: ReferenceData.Run,
        private val sym: RamSymbols,
        romBytes: ByteArray,
    ) {
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine()
        val hardware = BgHardware()
        val oam = OamBuffer()
        val sprites = SpriteLayers()
        val playSt = PlaySt()
        val bmSt = BmSt()
        val rng = RngService()
        val iwramBuf = ByteArray(0x8000)
        val gmData = GmData(iwramBuf, rng)
        val units = UnitTable(rom)
        val unitLoader = UnitLoader(units, rom, { 0 }, rng, { false })
        val chapterData = ChapterData(rom)
        val wmNodeData = WmNodeData(rom)
        val wmPath = WorldMapPath(gmData, WmPathData(rom))
        val map = BmMap(rom, chapterData, bmSt)
        val fade = ScreenFade(engine, hardware.lcd)
        val gameClock = GameClock()
        val unitSprites = UnitSprites(rom, hardware, bmSt).also {
            it.clockSource = gameClock
        }
        val handles = UnitSpriteHandles(rom, unitSprites, units)
        val flags = object : FlagStore {
            override fun checkFlag(id: Int): Boolean = false
            override fun setFlag(id: Int) = Unit
            override fun clearFlag(id: Int) = Unit
        }
        val unitSpritesOam = UnitSpritesOam(
            rom = rom,
            units = units,
            handles = handles,
            bmSt = bmSt,
            playSt = playSt,
            chapters = chapterData,
            flags = flags,
            oam = oam,
            unitSprites = unitSprites,
            spriteLayers = sprites,
        ).also {
            it.clockSource = gameClock
        }
        val chapterMapGfx = ChapterMapGfx(rom, chapterData, hardware, playSt)
        val chapterTitle = ChapterTitle(
            rom = rom,
            hardware = hardware,
            chapterData = chapterData,
            getPlayChapterId = { chapter ->
                (0 until WM_NODE_COUNT).firstOrNull { node ->
                    wmNodeData.chapterId(node, playSt.chapterModeIndex) == chapter
                } ?: -1
            },
            getNextUnclearedNode = { wmPath.getNextUnclearedNode() },
        )
        val helpPromptSprite = HelpPromptSprite(engine, sprites, hardware, rom)
        val muralBackground = MuralBackground(engine, rom, hardware)

        private val textHost = object : TextHost {
            override fun language(): Int = 1

            override fun applyTextPalette(talk: Boolean, palid: Int) {
                val palAddr = PAL_TEXT + if (talk) 0x20 else 0
                val base = palid * 16
                for (i in 0 until 16) {
                    hardware.palette[base + i] = rom.u16(palAddr + 2 * i).toShort()
                }
                hardware.palette[base] = 0
                hardware.enablePaletteSync()
            }

            override fun readVram32(addr: Int): Int {
                val offset = addr - VRAM_BASE
                return (hardware.vram[offset].toInt() and 0xFF) or
                    ((hardware.vram[offset + 1].toInt() and 0xFF) shl 8) or
                    ((hardware.vram[offset + 2].toInt() and 0xFF) shl 16) or
                    ((hardware.vram[offset + 3].toInt() and 0xFF) shl 24)
            }

            override fun writeVram32(addr: Int, value: Int) {
                val offset = addr - VRAM_BASE
                for (k in 0..3) {
                    hardware.vram[offset + k] = (value shr (8 * k)).toByte()
                }
            }

            override fun clearVram(dest: Int, byteCount: Int) {
                hardware.vram.fill(0, dest - VRAM_BASE, dest - VRAM_BASE + byteCount)
            }
        }

        val text = TextSystem(romBytes, textHost, Fe8Text.CONFIG)
        val messages: MsgStrings
        val playerInterface: PlayerInterface
        val chapterStatus: ChapterStatusScreen
        val chapterStatusText: ChapterStatusText
        val chapterStatusSprites: ChapterStatusSprites

        init {
            val root = u32(romBytes, 0x0815D488 - ROM_BASE) - ROM_BASE
            messages = MsgStrings(
                romBytes,
                MsgHuffman(romBytes, 0x0815A72C - ROM_BASE, root),
                0x0815D48C - ROM_BASE,
            )
            playerInterface = PlayerInterface(
                engine = engine,
                bm = bmSt,
                playSt = playSt,
                units = units,
                rom = rom,
                hw = hardware,
                oam = oam,
                text = text,
                messages = messages,
                camMoveScript = CamMove(engine, bmSt).script,
                greenText = GreenText(engine, rom, hardware) { gameClock.get().toInt() },
            )
            chapterStatus = ChapterStatusScreen(
                engine = engine,
                rom = rom,
                hardware = hardware,
                playSt = playSt,
                units = units,
                text = text,
                fade = fade,
                helpPromptSprite = helpPromptSprite,
                unitSprites = unitSprites,
                battleMapNodes = NoNodes,
            )
            chapterStatusText = ChapterStatusText(
                rom = rom,
                hardware = hardware,
                playSt = playSt,
                units = units,
                unitLoader = unitLoader,
                chapterData = chapterData,
                text = text,
                messages = messages,
                unitSprites = unitSprites,
                battleMapNodes = NoNodes,
                statusScreenSt = chapterStatus.statusScreenSt,
                setupFont = chapterStatus::setupFont,
                putFaceChibi = playerInterface::putFaceChibi,
            )
            chapterStatusSprites = ChapterStatusSprites(
                rom = rom,
                hardware = hardware,
                sprites = sprites,
                playSt = playSt,
                text = text,
                chapterMapGfx = chapterMapGfx,
                chapterTitle = chapterTitle,
                unitSprites = unitSprites,
                unitSpritesOam = unitSpritesOam,
                gameClock = gameClock,
            )
            chapterStatus.hooks.drawText = chapterStatusText::drawText
            chapterStatus.hooks.startMuralBackground = { parent, vramOffset, pal ->
                muralBackground.startMuralBackground(parent, vramOffset, pal)
            }
            chapterStatus.hooks.statusScreenSpriteDrawScript = { chapterStatusSprites.script }
        }

        fun seedFrom(ewram: ByteArray, iwram: ByteArray, vram: ByteArray? = null) {
            playSt.decode(ewram, PLAY_ST - EWRAM)
            bmSt.decode(ewram, BM_ST - EWRAM)
            iwram.copyInto(iwramBuf)
            map.initChapterMap(playSt.chapterIndex)
            units.loadFrom(ewram)
            for (bg in 0..3) {
                val at = BG0_BUFFER - EWRAM + bg * 0x800
                val buf = hardware.mapBuffer(bg)
                for (i in buf.indices) {
                    buf[i] = u16(ewram, at + 2 * i).toShort()
                }
            }
            for (i in 0 until 0x200) {
                hardware.palette[i] = u16(ewram, PALETTE_BUFFER - EWRAM + 2 * i).toShort()
            }
            hardware.lcd.readFrom(iwram, LCD_BUFFER - IWRAM)
            gameClock.set(u32(iwram, CLOCK - IWRAM).toLong() and 0xFFFFFFFFL)
            if (vram != null) {
                vram.copyInto(hardware.vram)
            }
            text.initTextFont(null, TextSystem.VRAM_DEFAULT, TextSystem.CHR_DEFAULT, TextSystem.PAL_DEFAULT)
            text.activeFont.chrCounter = u16(ewram, DEFAULT_FONT - EWRAM + 0x12)
            text.loadSpecialCharList(ewram, SPECIAL_CHAR_LIST - EWRAM)
            val slotBase = sym["gUnitSpriteSlots"].address - EWRAM
            ewram.copyInto(unitSprites.slots, 0, slotBase, slotBase + unitSprites.slots.size)
            val gfxBase = sym["gSMSGfxBuffer"].address - EWRAM
            ewram.copyInto(unitSprites.gfxBuffer, 0, gfxBase, gfxBase + unitSprites.gfxBuffer.size)
            unitSprites.gfx16Counter = u8(ewram, sym["gSMS16xGfxIndexCounter"].address - EWRAM)
            unitSprites.gfx32Counter = u8(ewram, sym["gSMS32xGfxIndexCounter"].address - EWRAM)
            unitSprites.syncFlag = u8(ewram, sym["gSMSSyncFlag"].address - EWRAM)
        }
    }

    private object NoNodes : BattleMapNodes {
        override fun chapterId(node: Int): Int = error("story chapter reads no node")
        override fun isCleared(node: Int): Boolean = error("story chapter reads no node")
        override fun encounters(node: Int): Int = error("story chapter reads no node")
        override fun placementFlag(node: Int): Int = error("story chapter reads no node")
    }

    private companion object {
        const val RUN = "ram_trace_prologue_status"
        const val EWRAM = 0x02000000
        const val IWRAM = 0x03000000
        const val VRAM_BASE = 0x06000000
        const val ROM_BASE = 0x08000000

        const val PALETTE_BUFFER = 0x020228A8
        const val BG0_BUFFER = 0x02022CA8
        const val DEFAULT_FONT = 0x02028E58
        const val SPECIAL_CHAR_LIST = 0x02028E78
        const val BM_ST = 0x0202BCB0
        const val PLAY_ST = 0x0202BCF0
        const val LCD_BUFFER = 0x03003080
        const val CLOCK = 0x03000014

        const val PAL_TEXT = 0x0859EF00
        const val WM_NODE_COUNT = 29

        const val CS_UNIT_INDEX_PREV = 0x2F
        const val CS_TIMER = 0x40
        const val PAL_SELECTOR_GLOW = 0x17E

        fun u8(b: ByteArray, o: Int) = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int) = u8(b, o) or (u8(b, o + 1) shl 8)
        fun u32(b: ByteArray, o: Int) = u16(b, o) or (u16(b, o + 2) shl 16)
    }
}
