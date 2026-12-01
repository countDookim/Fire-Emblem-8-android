package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BmSt
import fe8.game.bm.ChapterData
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.ChapterTitle
import fe8.game.bm.PlaySt
import fe8.game.flags.Fe8EventFlags
import fe8.game.save.BmSaveLib
import fe8.game.save.NewGameRam
import fe8.game.savemenu.SaveDrawLifecycle
import fe8.game.savemenu.SaveMenuNewGame
import fe8.game.savemenu.SaveMenuPostChapter
import fe8.game.savemenu.SaveMenuScreen
import fe8.game.savemenu.SaveMenuState
import fe8.game.savemenu.SaveSlotData
import fe8.game.text.Fe8Text
import fe8.game.worldmap.GmData
import gba.core.VerifiesPort
import gba.core.sram.CartSram
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.mark
import gbafe.proc.ProcScripts.repeat
import gbafe.render.ArchivedPaletteFade
import gbafe.render.BgHardware
import gbafe.render.LcdControl
import gbafe.render.OamBuffer
import gbafe.render.PaletteFade
import gbafe.text.Font
import gbafe.text.Text
import gbafe.text.TextHost
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * `PC-9d` against `ram_trace_newgame`: `ProcScr_SaveMenu` from the `Proc_Goto` into the difficulty
 * select (f964) through the return to the slot select (f1116), with the difficulty select child
 * replaced by a stand-in that sets the choice at f1060 and ends at f1088 as in the capture;
 * `SaveMenuWriteNewGame` on the pre-write state at f1129; `SaveMenu_NewGame` at f1173.
 */
class NewGameSaveMenuDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private class Rig(val run: ReferenceData.Run, val sram: CartSram = CartSram()) {
        val engine = ProcEngine()
        val hardware = BgHardware()
        val playSt = PlaySt()
        val fade = ArchivedPaletteFade(PaletteFade(hardware, engine), hardware, engine)
        val lib = BmSaveLib(sram)
        val flags = Fe8EventFlags.create()
        val convoy = ByteArray(200)
        val ram = NewGameRam(playSt, flags, convoy)
        val bridge = SaveMenuNewGame(engine, hardware, lib, ram, fade)
        val postChapter = SaveMenuPostChapter(
            engine,
            hardware,
            playSt,
            BmSt(),
            GmData(ByteArray(0x8000), RngService()),
            lib,
            fade,
        ).also { it.hooks.saveMenuProcScript = bridge.script }
        var frame = 0
        val bgm = ArrayList<List<Int>>()

        init {
            bridge.hooks.startBgmVolumeChange = { a, b, c, d -> bgm += listOf(a, b, c, d) }
        }

        fun ewram(step: Int) = run.region("r%05d".format(step), "ewram")
        fun iwram(step: Int) = run.region("r%05d".format(step), "iwram")
    }

    private fun rig(): Rig {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val run = ref.run(RUN)
        assumeTrue(run.dumps.containsKey("r00963"), "$RUN not present")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file not present")
        return Rig(run)
    }

    private fun capSaveMenu(r: Rig, step: Int, names: Map<Int, String>) =
        ProcArrayDump.ofEwram(r.ewram(step), names).find("ProcScr_SaveMenu")

    @Test
    @VerifiesPort(
        "SaveMenu_ResetLcdFormDifficulty",
        "SaveMenu_PostDifficultHandler",
        "SaveMenu_SetDifficultyChoice",
    )
    fun `save menu script runs the difficulty select and returns to the slot select`() {
        val r = rig()
        val names = ProcArrayDump.romNames()
        r.hardware.lcd.readFrom(r.iwram(963), GLCD_CONTROL - IWRAM)
        val menu = r.engine.start(r.bridge.script, 3)
        r.engine.goto(menu, SaveMenuNewGame.PL_MAIN_LOOP)
        r.bridge.hooks.funcs["SameMenu_CtrlLoop"] = ProcFunc { p ->
            if (r.frame == 964) r.engine.goto(p, SaveMenuNewGame.PL_DIFFICULTY_SEL)
        }
        val child = ProcScript(
            "NewGameDifficultySelect stand-in",
            listOf(
                repeat(ProcFunc { p ->
                    if (r.frame == 1060) r.postChapter.saveMenuSetDifficultyChoice(1, 0)
                    if (r.frame >= STAND_IN_END) r.engine.breakProc(p)
                }),
                end(),
            ),
        )
        r.bridge.hooks.newNewGameDifficultySelect = ProcFunc { r.engine.startBlocking(child, it) }

        val state = menu.state as SaveMenuState
        val start = capSaveMenu(r, 963, names)!!
        state.difficulty = start.u8(0x2A)
        state.jumpLabel = start.u8(0x2E)
        state.unk2f = start.u8(0x2F)
        state.unk3d = start.u8(0x3D)
        state.scrollCnt = start.u8(0x29)
        // The capture's SaveMenu_ReloadScreenFormDifficulty (decompression of the whole menu
        // graphics) spans f1089..f1097 (cursor already past it, jump_label not yet written, as the
        // call lags over several video frames); the port runs it in one frame, so port frame n
        // from f1089 on corresponds to capture frame n + LAG.
        for (step in 964..1105) {
            r.frame = step
            r.engine.run(r.engine.root(3))
            r.engine.run(r.engine.root(4))
            val capStep = if (step >= 1089) step + RELOAD_LAG else step
            if (step == 1089) {
                for (lagged in 1089..1097) {
                    val c = capSaveMenu(r, lagged, names)!!
                    assertEquals(24, c.scrCur, "cursor during the reload call at f$lagged")
                    assertEquals(SaveMenuNewGame.PL_MAIN_LOOP, c.u8(0x2E), "jump_label at f$lagged")
                }
            }
            if (!r.run.dumps.containsKey("r%05d".format(capStep))) continue // f1020, f1100
            val cap = capSaveMenu(r, capStep, names)!!
            assertEquals(cap.scrCur, menu.scrCur, "script cursor at f$capStep")
            assertEquals(cap.u8(0x2A), state.difficulty, "difficulty at f$capStep")
            assertEquals(cap.u8(0x3D), state.unk3d, "unk_3d at f$capStep")
            assertEquals(cap.u8(0x2E), state.jumpLabel, "jump_label at f$capStep")
            assertEquals(cap.u8(0x2F), state.unk2f, "unk_2f at f$capStep")
            assertEquals(cap.u8(0x29), state.scrollCnt, "scroll_cnt at f$capStep")
            if (step == 965 || step == 1089) {
                // SaveMenu_ResetLcdFormDifficulty: window enables off, WIN0 on all layers.
                val want = LcdControl().also { it.readFrom(r.iwram(capStep), GLCD_CONTROL - IWRAM) }
                assertEquals(
                    want.dispcnt and WIN_ENABLE_MASK,
                    r.hardware.lcd.dispcnt and WIN_ENABLE_MASK,
                    "window enables at f$capStep",
                )
                assertEquals(want.wincnt, r.hardware.lcd.wincnt, "wincnt at f$capStep")
            }
        }
        // The slot select is entered (cursor 31, jump_label 5) one frame after f1115 in the
        // capture; the port's fade-in ends at f1115 (after the 9-frame reload lag), one early.
        assertEquals(26, capSaveMenu(r, 1115, names)!!.scrCur)
        assertEquals(31, capSaveMenu(r, 1116, names)!!.scrCur)
        r.frame = 1106
        r.engine.run(r.engine.root(3))
        assertEquals(31, menu.scrCur, "slot select cursor after the fade-in")
        assertEquals(SaveMenuNewGame.PL_SAVE_SLOT_SEL, state.jumpLabel)
    }

    @Test
    @VerifiesPort("SaveMenuWriteNewGame")
    fun `write new game of difficulty 1 writes slot 0 as the reference`() {
        val r = rig()
        val names = ProcArrayDump.romNames()
        r.sram.copyIn(r.run.sram("s01128"))
        r.lib.sramInit()
        val before = r.ewram(1129)
        r.playSt.decode(before, GPLAYST - EWRAM)
        r.flags.copyIn(r.run.region("r01129", "iwram"), GFLAGS - IWRAM)
        before.copyInto(r.convoy, 0, GCONVOY - EWRAM, GCONVOY - EWRAM + 200)

        val menu = r.engine.start(r.bridge.script, 3)
        val state = menu.state as SaveMenuState
        val cap = capSaveMenu(r, 1129, names)!!
        state.difficulty = cap.u8(0x2A)
        state.susSlot = cap.u8(0x2C)
        assertEquals(1, state.difficulty)
        r.bridge.saveMenuWriteNewGame(menu)

        // The same write through the reference-verified WriteNewGameSave(0, 0, 1, 1).
        val direct = Rig(r.run)
        direct.sram.copyIn(r.run.sram("s01128"))
        direct.lib.sramInit()
        direct.playSt.decode(before, GPLAYST - EWRAM)
        direct.flags.copyIn(r.run.region("r01129", "iwram"), GFLAGS - IWRAM)
        before.copyInto(direct.convoy, 0, GCONVOY - EWRAM, GCONVOY - EWRAM + 200)
        direct.lib.writeNewGameSave(direct.ram, 0, false, 1, 1)
        assertArrayEquals(
            ByteArray(SRAM_SIZE).also { direct.sram.copyOut(it) },
            ByteArray(SRAM_SIZE).also { r.sram.copyOut(it) },
            "sram image",
        )
        // And the capture: gPlaySt after the write (f1132) and the slot's block bytes.
        val after = r.ewram(1132)
        val gotPlaySt = ByteArray(PlaySt.SIZE).also { r.playSt.encode(it, 0) }
        assertArrayEquals(
            after.copyOfRange(GPLAYST - EWRAM, GPLAYST - EWRAM + PlaySt.SIZE), gotPlaySt, "gPlaySt",
        )
        val want = r.run.sram("s01132")
        val got = ByteArray(SRAM_SIZE).also { r.sram.copyOut(it) }
        assertArrayEquals(
            want.copyOfRange(GAME0_START, GAME0_START + GAME0_COMPARE),
            got.copyOfRange(GAME0_START, GAME0_START + GAME0_COMPARE),
            "slot 0 first bytes of the game block",
        )
    }

    @Test
    @VerifiesPort("SaveMenu_NewGame")
    fun `new game jumps to the new game exit as the reference at f1174`() {
        val r = rig()
        val names = ProcArrayDump.romNames()
        val menu = r.engine.start(r.bridge.script, 3)
        r.engine.goto(menu, SaveMenuNewGame.PL_SLOT_SELECTED)
        r.bridge.saveMenuNewGame(menu)
        assertEquals(listOf(listOf(0xC0, 0, 0x10, 0)), r.bgm)
        // The capture's cursor 82 is the command after label PL_SAVEMENU_NEW_GAME at f1174.
        val atLabel = capSaveMenu(r, 1174, names)!!.scrCur
        assertEquals(atLabel, menu.scrCur, "cursor at the new game label")
    }

    @Test
    @VerifiesPort("SaveMenu_ReloadScreenFormDifficulty")
    fun `reload screen from difficulty restores graphics, palettes, tilemaps and unblocks savedraw`() {
        assumeTrue(romFile.isFile, "baserom.gba not present")
        val r = rig()
        val names = ProcArrayDump.romNames()
        val romBytes = romFile.readBytes()
        val rom = RomView.ofRom(romBytes)
        val oam = OamBuffer()
        val chapterData = ChapterData(rom)
        val chapterTitle = ChapterTitle(
            rom,
            r.hardware,
            chapterData,
            getPlayChapterId = { error("not run") },
            getNextUnclearedNode = { error("not run") },
        )
        val slotData = SaveSlotData(r.lib, chapterTitle, r.hardware, rom)
        val chapterMapGfx = ChapterMapGfx(rom, chapterData, r.hardware, r.playSt)
        val textHost = object : TextHost {
            override fun language(): Int = 1

            override fun applyTextPalette(talk: Boolean, palid: Int) {
                val palAddr = PAL_TEXT + if (talk) 0x20 else 0
                val base = palid * 16
                for (i in 0 until 16) {
                    r.hardware.palette[base + i] = rom.u16(palAddr + 2 * i).toShort()
                }
                r.hardware.palette[base] = 0
                r.hardware.enablePaletteSync()
            }

            override fun readVram32(addr: Int): Int {
                val offset = addr - VRAM_BASE
                return (r.hardware.vram[offset].toInt() and 0xFF) or
                    ((r.hardware.vram[offset + 1].toInt() and 0xFF) shl 8) or
                    ((r.hardware.vram[offset + 2].toInt() and 0xFF) shl 16) or
                    ((r.hardware.vram[offset + 3].toInt() and 0xFF) shl 24)
            }

            override fun writeVram32(addr: Int, value: Int) {
                val offset = addr - VRAM_BASE
                for (k in 0..3) {
                    r.hardware.vram[offset + k] = (value shr (8 * k)).toByte()
                }
            }

            override fun clearVram(dest: Int, byteCount: Int) {
                val offset = dest - VRAM_BASE
                r.hardware.vram.fill(0, offset, offset + byteCount)
            }
        }
        val text = TextSystem(romBytes, textHost, Fe8Text.CONFIG)
        val screen = SaveMenuScreen(
            rom,
            r.hardware,
            oam,
            r.playSt,
            text,
            chapterTitle,
            slotData,
            startSaveDraw = { null },
            loadObjUiGfx = chapterMapGfx::loadObjUiGfx,
        )
        r.bridge.hooks.reloadScreenGraphics = ProcFunc { screen.reloadScreenGraphics(it) }

        val ew1088 = r.ewram(1088)
        val iw1088 = r.iwram(1088)
        val vr1020 = r.run.region("f01020", "vram")
        text.resetText()
        vr1020.copyInto(r.hardware.vram)
        for (c in 0 until 512) {
            r.hardware.palette[c] = u16(ew1088, GPALETTE_BUFFER - EWRAM + c * 2).toShort()
        }
        for (bg in 0..3) {
            val tmOff = BG0_TILEMAP - EWRAM + bg * 0x800
            val buf = r.hardware.mapBuffer(bg)
            for (i in buf.indices) {
                buf[i] = u16(ew1088, tmOff + i * 2).toShort()
            }
            r.hardware.setMapDataOffset(bg, 0x6000 + bg * 0x800)
        }
        r.hardware.lcd.readFrom(iw1088, GLCD_CONTROL - IWRAM)
        r.playSt.decode(ew1088, GPLAYST - EWRAM)
        r.sram.copyIn(r.run.sram("s01128"))
        r.lib.sramInit()

        val menu = r.engine.start(r.bridge.script, 3)
        val state = menu.state as SaveMenuState
        val cap1088 = capSaveMenu(r, 1088, names)!!
        state.difficulty = cap1088.u8(0x2A)
        state.susSlot = cap1088.u8(0x2C)
        state.jumpLabel = cap1088.u8(0x2E)
        state.unk2f = cap1088.u8(0x2F)
        for (i in 0 until 4) slotData.saveMenuInitSaveSlotData(i, state.slots)
        assertEquals((0 until 3).map { cap1088.u8(0x37 + it) }, state.slots.chapterIdx.toList())

        val blockedSaveDraw = r.engine.start(
            ProcScript("blockedSaveDraw", listOf(mark(SaveDrawLifecycle.PROC_MARK_SAVEDRAW), block())),
            3,
        )
        val blockedMarkD = r.engine.start(
            ProcScript("blockedMarkD", listOf(mark(PROC_MARK_D), block())),
            3,
        )
        blockedSaveDraw.lockCnt = 1
        blockedMarkD.lockCnt = 1

        r.bridge.saveMenuReloadScreenFormDifficulty(menu)
        r.hardware.flushBackgrounds()

        assertEquals(0, blockedSaveDraw.lockCnt, "PROC_MARK_SAVEDRAW unblocked")
        assertEquals(0, blockedMarkD.lockCnt, "PROC_MARK_D unblocked")

        val ew1098 = r.ewram(1098)
        val ew1116 = r.ewram(1116)
        val ew1120 = r.ewram(1120)
        val cap1098 = capSaveMenu(r, 1098, names)!!
        val cap1116 = capSaveMenu(r, 1116, names)!!
        assertEquals(cap1098.u8(0x2E), state.jumpLabel, "jump_label at r01098")
        assertEquals(cap1098.u8(0x2F), state.unk2f, "unk_2f at r01098")
        assertEquals(cap1116.u8(0x2E), state.jumpLabel, "jump_label at r01116")
        assertEquals(cap1116.u8(0x2F), state.unk2f, "unk_2f at r01116")

        for (bg in 0..3) {
            val tmOff = BG0_TILEMAP - EWRAM + bg * 0x800
            val actual = r.hardware.mapBuffer(bg).map { it.toInt() and 0xFFFF }
            assertEquals(
                (0 until 0x400).map { u16(ew1098, tmOff + it * 2) },
                actual,
                "BG$bg tilemap at r01098",
            )
            assertEquals(
                (0 until 0x400).map { u16(ew1120, tmOff + it * 2) },
                actual,
                "BG$bg tilemap at r01120",
            )
        }

        // All 512 palette entries match r01098 (before fade-in scales them) and r01116/r01120
        // (outside the two cursor/slot highlight indices cycled by SaveDrawEffects).
        for (c in 0 until 512) {
            assertEquals(
                u16(ew1098, GPALETTE_BUFFER - EWRAM + c * 2),
                r.hardware.palette[c].toInt() and 0xFFFF,
                "gPaletteBuffer[$c] at r01098",
            )
            if (c != PAL_CURSOR_CYCLE_IDX && c != PAL_SLOT_CYCLE_IDX) {
                assertEquals(
                    u16(ew1116, GPALETTE_BUFFER - EWRAM + c * 2),
                    r.hardware.palette[c].toInt() and 0xFFFF,
                    "gPaletteBuffer[$c] at r01116",
                )
            }
        }

        assertSame(screen.subBoxFont, text.activeFont, "gActiveFont")
        val fontBytes = ByteArray(Font.SIZE).also { screen.subBoxFont.serialize(it) }
        assertArrayEquals(
            ew1098.copyOfRange(
                GSAVEMENU_SUBBOX_FONT - EWRAM,
                GSAVEMENU_SUBBOX_FONT - EWRAM + Font.SIZE - 1,
            ),
            fontBytes.copyOfRange(0, Font.SIZE - 1),
            "gSaveMenuSubBoxFont at r01098",
        )
        val textBytes = ByteArray(Text.SIZE).also { screen.subBoxText.serialize(it) }
        assertArrayEquals(
            ew1098.copyOfRange(GSAVEMENU_SUBBOX_TEXT - EWRAM, GSAVEMENU_SUBBOX_TEXT - EWRAM + Text.SIZE),
            textBytes,
            "gSaveMenuSubBoxText at r01098",
        )
        assertEquals(u16(ew1098, GCHAPTER_TITLE_FX_ST - EWRAM), chapterTitle.chrBg, "chr_bg")
        assertEquals(u16(ew1098, GCHAPTER_TITLE_FX_ST - EWRAM + 2), chapterTitle.chrStr, "chr_str")

        // VRAM matches f01100 outside 0x1280..0x2180 (where DifficultyMenu wrote selection-1
        // description tiles at f1030 after the f01020 seed).
        val vr1100 = r.run.region("f01100", "vram")
        assertArrayEquals(
            vr1100.copyOfRange(0, STALE_DESC_VRAM_START),
            r.hardware.vram.copyOfRange(0, STALE_DESC_VRAM_START),
            "VRAM 0x0000..0x1280 at f01100",
        )
        assertArrayEquals(
            vr1100.copyOfRange(STALE_DESC_VRAM_END, vr1100.size),
            r.hardware.vram.copyOfRange(STALE_DESC_VRAM_END, r.hardware.vram.size),
            "VRAM 0x2180..0x18000 at f01100",
        )
    }

    private companion object {
        const val RUN = "ram_trace_newgame"
        const val EWRAM = 0x02000000
        const val IWRAM = 0x03000000
        const val VRAM_BASE = 0x06000000
        const val PAL_TEXT = 0x0859EF00
        const val GSAVEMENU_SUBBOX_FONT = 0x02000920
        const val GSAVEMENU_SUBBOX_TEXT = 0x02000938
        const val GPALETTE_BUFFER = 0x020228A8
        const val BG0_TILEMAP = 0x02022CA8
        const val GPLAYST = 0x0202BCF0
        const val GCONVOY = 0x0203A81C
        const val GCHAPTER_TITLE_FX_ST = 0x0203E78C
        const val GFLAGS = 0x03005250
        const val GLCD_CONTROL = 0x03003080
        const val RELOAD_LAG = 9
        const val PROC_MARK_D = 13
        const val PAL_CURSOR_CYCLE_IDX = 0x111
        const val PAL_SLOT_CYCLE_IDX = 0x1A1
        const val STALE_DESC_VRAM_START = 0x1280
        const val STALE_DESC_VRAM_END = 0x2180

        // The stand-in ends one frame before the real child (f1088) as the parent resumes a frame
        // after the child breaks (the real DifficultyMenu proc ends in its own post-fade step).
        const val STAND_IN_END = 1087
        const val WIN_ENABLE_MASK = 0xE000
        const val SRAM_SIZE = 0x8000
        val GAME0_START = fe8.game.save.Fe8SramLayout.GAME0_OFFSET
        const val GAME0_COMPARE = 0x400

        fun u8(bytes: ByteArray, offset: Int): Int = bytes[offset].toInt() and 0xFF
        fun u16(bytes: ByteArray, offset: Int): Int =
            u8(bytes, offset) or (u8(bytes, offset + 1) shl 8)
    }
}
