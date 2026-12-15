package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BmSt
import fe8.game.bm.ChapterData
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.ChapterTitle
import fe8.game.bm.PlaySt
import fe8.game.flags.Fe8EventFlags
import fe8.game.mapanim.ApProcs
import fe8.game.save.BmSaveLib
import fe8.game.save.Fe8SramLayout
import fe8.game.save.NewGameRam
import fe8.game.savemenu.PostSaveMenu
import fe8.game.savemenu.SaveDrawProc
import fe8.game.savemenu.SaveMenuAssembly
import fe8.game.savemenu.SaveMenuNewGame
import fe8.game.savemenu.SaveMenuState
import fe8.game.text.Fe8Text
import fe8.game.worldmap.GmData
import fe8.game.worldmap.WorldMapApHost
import gba.core.sram.CartSram
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.input.KeyStatus
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.render.ArchivedPaletteFade
import gbafe.render.BgHardware
import gbafe.render.BgVerticalScroll
import gbafe.render.OamBuffer
import gbafe.render.PaletteFade
import gbafe.render.SpriteAnimPlayer
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextHost
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * PC-9 WIRE: [SaveMenuAssembly.wireNewGame] connects the real `DifficultyMenu` (+ sprites), the
 * select loop's `SaveMenu_NewGame` / `SaveMenuWriteNewGame` hooks and `WriteNewGameSave` in
 * `ProcScr_SaveMenu`. Against `ram_trace_newgame`: the real `inputs.bin` keys (`Down` f1030, `A`
 * f1060) drive the difficulty select from the `Proc_Goto` at f964 to the slot select, the choice
 * is difficulty 1 as in the capture; the select loop's own `A` at the capture's write frame
 * reaches `WriteNewGameSave` for slot 0 (SRAM equals the capture) and the `SaveMenu_NewGame` hook
 * jumps to the new game exit label. B cancel of the difficulty select is not in the capture.
 */
@Timeout(300)
class NewGameSaveMenuWireTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    @Test
    fun `assembled new game path runs the difficulty select and writes slot 0 as the capture`() {
        assumeTrue(ref.available && romFile.isFile, "mGBA reference data / ROM not present")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file not present")
        val run = ref.run(RUN)
        assumeTrue(run.dumps.containsKey("r00963") && run.hasSram, "$RUN not present")
        val names = ProcArrayDump.romNames()
        val romBytes = romFile.readBytes()
        val rom = RomView.ofRom(romBytes)
        val engine = gbafe.proc.ProcEngine()
        val hw = BgHardware()
        val oam = OamBuffer()
        val layers = SpriteLayers()
        val rng = RngService()
        val host = object : TextHost {
            override fun language(): Int = 1

            override fun applyTextPalette(talk: Boolean, palid: Int) {
                val palAddr = PAL_TEXT + if (talk) 0x20 else 0
                val base = palid * 16
                for (i in 0 until 16) {
                    hw.palette[base + i] = rom.u16(palAddr + 2 * i).toShort()
                }
                hw.palette[base] = 0
                hw.enablePaletteSync()
            }

            override fun readVram32(addr: Int): Int {
                val offset = addr - VRAM_BASE
                return (hw.vram[offset].toInt() and 0xFF) or
                    ((hw.vram[offset + 1].toInt() and 0xFF) shl 8) or
                    ((hw.vram[offset + 2].toInt() and 0xFF) shl 16) or
                    ((hw.vram[offset + 3].toInt() and 0xFF) shl 24)
            }

            override fun writeVram32(addr: Int, value: Int) {
                val offset = addr - VRAM_BASE
                for (k in 0..3) {
                    hw.vram[offset + k] = (value shr (8 * k)).toByte()
                }
            }

            override fun clearVram(dest: Int, byteCount: Int) {
                val offset = dest - VRAM_BASE
                hw.vram.fill(0, offset, offset + byteCount)
            }
        }
        val sram = CartSram().also { it.copyIn(run.sram("s01128")) }
        val saveLib = BmSaveLib(sram).also { it.sramInit() }
        val keys = KeyStatus()
        val sounds = ArrayList<Int>()
        val bgm = ArrayList<List<Int>>()
        var flushes = 0
        val playSt = PlaySt()
        val ew = run.region("r01129", "ewram")
        playSt.decode(ew, GPLAYST - EWRAM)
        val flags = Fe8EventFlags.create()
        flags.copyIn(run.region("r01129", "iwram"), GFLAGS - IWRAM)
        val convoy = ew.copyOfRange(GCONVOY - EWRAM, GCONVOY - EWRAM + 200)
        val chapterData = ChapterData(rom)
        val chapterMapGfx = ChapterMapGfx(rom, chapterData, hw, playSt)
        val huffmanRoot = u32(romBytes, 0x0815D488 - 0x08000000) and 0x01FFFFFF
        val deps = SaveMenuAssembly.Deps(
            engine = engine,
            hardware = hw,
            rom = rom,
            oam = oam,
            layers = layers,
            scroll = BgVerticalScroll(),
            apProcs = ApProcs(
                engine,
                SpriteAnimPlayer({ rom.u16(it) }, layers, WorldMapApHost(rom, hw, oam)),
            ),
            playSt = playSt,
            bmSt = BmSt(),
            gmData = GmData(ByteArray(0x8000), rng),
            saveLib = saveLib,
            archivedFade = ArchivedPaletteFade(PaletteFade(hw, engine), hw, engine),
            chapterTitle = ChapterTitle(
                rom, hw, chapterData,
                getPlayChapterId = { error("not run") },
                getNextUnclearedNode = { error("not run") },
            ),
            text = TextSystem(romBytes, host, Fe8Text.CONFIG),
            messages = MsgStrings(
                romBytes,
                MsgHuffman(romBytes, 0x0815A72C - 0x08000000, huffmanRoot),
                0x0815D48C - 0x08000000,
            ),
            lcg = rng.lcg,
            loadObjUiGfx = chapterMapGfx::loadObjUiGfx,
            clock = { 0 },
            setNextGameActionId = {},
            writeGameSave = { error("WriteGameSave is not part of the new game path") },
            newKeys = { keys.newKeys },
            playSoundEffect = { sounds += it },
        )
        val built = SaveMenuAssembly.assemble(deps)
        val wired = SaveMenuAssembly.wireNewGame(
            built, deps, NewGameRam(playSt, flags, convoy), keys,
            startBgmVolumeChange = { a, b, c, d -> bgm += listOf(a, b, c, d) },
            afterWrite = { flushes++ },
        )
        assertTrue(built.menu.hooks.saveMenuProcScript === wired.saveMenu.script)
        assertTrue(wired.saveMenu.hooks.saveSlotSelectLoop === built.menu.hooks.saveSlotSelectLoop)

        // ProcScr_SaveMenu from the Proc_Goto at f964 (cursor of the main loop).
        run.region("f00962", "vram").copyInto(hw.vram)
        hw.lcd.readFrom(run.region("r00963", "iwram"), GLCD_CONTROL - IWRAM)
        for (bg in 0..3) hw.setMapDataOffset(bg, 0x6000 + bg * 0x800)
        val ew963 = run.region("r00963", "ewram")
        for (bg in 2..3) {
            val tmOff = BG0_TILEMAP - EWRAM + bg * 0x800
            val buf = hw.mapBuffer(bg)
            for (i in buf.indices) buf[i] = u16(ew963, tmOff + i * 2).toShort()
        }
        var frame = 0
        val menu = engine.start(wired.saveMenu.script, 3)
        val state = menu.state as SaveMenuState
        val start = ProcArrayDump.ofEwram(ew963, names).find("ProcScr_SaveMenu")!!
        state.difficulty = start.u8(0x2A)
        state.jumpLabel = start.u8(0x2E)
        state.menuXOffset = start.u8(0x2F)
        state.unk3d = start.u8(0x3D)
        state.scrollCnt = start.u8(0x29)
        for (i in 0 until 4) built.slotData.saveMenuInitSaveSlotData(i, state.slots)
        state.savedraw = engine.start(
            ProcScript("ProcScr_savedraw", listOf(block())) { SaveDrawProc() }, menu,
        )
        engine.goto(menu, SaveMenuNewGame.PL_MAIN_LOOP)
        wired.saveMenu.hooks.funcs["SameMenu_CtrlLoop"] = ProcFunc { p ->
            if (frame == 964) engine.goto(p, SaveMenuNewGame.PL_DIFFICULTY_SEL)
        }
        // The slot select is not driven here (its own screen is PC-4's); stop at its label.
        wired.saveMenu.hooks.saveSlotSelectLoop = ProcFunc { frameInSlotSelect = frame }
        while (frame < 1120 && frameInSlotSelect < 0) {
            frame++
            keys.update(run.inputs[frame - 1])
            layers.clear() // the per-frame sprite reset
            engine.run(engine.root(3))
            engine.run(engine.root(4))
            hw.flushBackgrounds()
        }
        assertTrue(frameInSlotSelect in 1100..1120, "slot select reached at f$frameInSlotSelect")
        assertTrue(hw.palette.any { it.toInt() != 0 }, "save menu palette non-blank")
        assertEquals(0x1F00, hw.lcd.dispcnt and 0x1F00, "all BG and OBJ layers enabled")
        assertArrayEquals(
            run.region("f01100", "vram"),
            hw.vram,
            "full 96 KiB VRAM matches f01100 after DifficultyMenu + reload",
        )
        val cap = ProcArrayDump.ofEwram(run.region("r01129", "ewram"), names)
            .find("ProcScr_SaveMenu")!!
        assertEquals(cap.u8(0x2A), state.difficulty, "difficulty chosen as the capture")
        assertEquals(1, state.difficulty)
        assertEquals(listOf(0x66, 0x6A), sounds, "cursor and confirm sounds as the capture")
        assertEquals(SaveMenuNewGame.PL_SAVE_SLOT_SEL, state.jumpLabel)

        // The select loop's write hook is the real SaveMenuWriteNewGame + WriteNewGameSave.
        state.susSlot = cap.u8(0x2C)
        built.selectLoop.hooks.writeNewGame(menu)
        assertEquals(1, flushes)
        val got = ByteArray(Fe8SramLayout.SRAM_SIZE).also { sram.copyOut(it) }
        val want = run.sram("s01132")
        val a = Fe8SramLayout.GAME0_OFFSET
        assertArrayEquals(
            want.copyOfRange(a, a + COMPARE), got.copyOfRange(a, a + COMPARE), "slot 0 game block",
        )
        // SaveMenu_NewGame hook: the jump to PL_SAVEMENU_NEW_GAME (capture f1174).
        built.selectLoop.hooks.newGame(menu)
        assertEquals(listOf(listOf(0xC0, 0, 0x10, 0)), bgm)
        val atLabel = ProcArrayDump.ofEwram(run.region("r01174", "ewram"), names)
            .find("ProcScr_SaveMenu")!!.scrCur
        assertEquals(atLabel, menu.scrCur, "cursor at the new game label")
    }

    @Test
    fun `assembled new game path navigates main menu, cancels and confirms suspend overwrite`() {
        assumeTrue(ref.available && romFile.isFile, "mGBA reference data / ROM not present")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file not present")
        val run = ref.run(RUN_OVERWRITE)
        assumeTrue(run.dumps.containsKey("r00960") && run.hasSram, "$RUN_OVERWRITE not present")
        val names = ProcArrayDump.romNames()
        val romBytes = romFile.readBytes()
        val rom = RomView.ofRom(romBytes)
        val engine = gbafe.proc.ProcEngine()
        val hw = BgHardware()
        val oam = OamBuffer()
        val layers = SpriteLayers()
        val rng = RngService()
        val host = object : TextHost {
            override fun language(): Int = 1

            override fun applyTextPalette(talk: Boolean, palid: Int) {
                val palAddr = PAL_TEXT + if (talk) 0x20 else 0
                val base = palid * 16
                for (i in 0 until 16) {
                    hw.palette[base + i] = rom.u16(palAddr + 2 * i).toShort()
                }
                hw.palette[base] = 0
                hw.enablePaletteSync()
            }

            override fun readVram32(addr: Int): Int {
                val offset = addr - VRAM_BASE
                return (hw.vram[offset].toInt() and 0xFF) or
                    ((hw.vram[offset + 1].toInt() and 0xFF) shl 8) or
                    ((hw.vram[offset + 2].toInt() and 0xFF) shl 16) or
                    ((hw.vram[offset + 3].toInt() and 0xFF) shl 24)
            }

            override fun writeVram32(addr: Int, value: Int) {
                val offset = addr - VRAM_BASE
                for (k in 0..3) hw.vram[offset + k] = (value shr (8 * k)).toByte()
            }

            override fun clearVram(dest: Int, byteCount: Int) {
                val offset = dest - VRAM_BASE
                hw.vram.fill(0, offset, offset + byteCount)
            }
        }
        val sram = CartSram().also { it.copyIn(run.sram("s01139")) }
        val saveLib = BmSaveLib(sram).also { it.sramInit() }
        val keys = KeyStatus()
        val sounds = ArrayList<Int>()
        var flushes = 0
        val playSt = PlaySt()
        val ew960 = run.region("r00960", "ewram")
        playSt.decode(ew960, GPLAYST - EWRAM)
        val flags = Fe8EventFlags.create().also {
            it.copyIn(run.region("r00960", "iwram"), GFLAGS - IWRAM)
        }
        val convoy = ew960.copyOfRange(GCONVOY - EWRAM, GCONVOY - EWRAM + 200)
        val chapterData = ChapterData(rom)
        val chapterMapGfx = ChapterMapGfx(rom, chapterData, hw, playSt)
        val huffmanRoot = u32(romBytes, 0x0815D488 - 0x08000000) and 0x01FFFFFF
        val deps = SaveMenuAssembly.Deps(
            engine = engine,
            hardware = hw,
            rom = rom,
            oam = oam,
            layers = layers,
            scroll = BgVerticalScroll(),
            apProcs = ApProcs(
                engine,
                SpriteAnimPlayer({ rom.u16(it) }, layers, WorldMapApHost(rom, hw, oam)),
            ),
            playSt = playSt,
            bmSt = BmSt(),
            gmData = GmData(ByteArray(0x8000), rng),
            saveLib = saveLib,
            archivedFade = ArchivedPaletteFade(PaletteFade(hw, engine), hw, engine),
            chapterTitle = ChapterTitle(
                rom, hw, chapterData,
                getPlayChapterId = { error("not run") },
                getNextUnclearedNode = { error("not run") },
            ),
            text = TextSystem(romBytes, host, Fe8Text.CONFIG),
            messages = MsgStrings(
                romBytes,
                MsgHuffman(romBytes, 0x0815A72C - 0x08000000, huffmanRoot),
                0x0815D48C - 0x08000000,
            ),
            lcg = rng.lcg,
            loadObjUiGfx = chapterMapGfx::loadObjUiGfx,
            clock = { 0 },
            setNextGameActionId = {},
            writeGameSave = { error("WriteGameSave is not part of the new game path") },
            newKeys = { keys.newKeys },
            playSoundEffect = { sounds += it },
        )
        val built = SaveMenuAssembly.assemble(deps)
        val wired = SaveMenuAssembly.wireNewGame(
            built, deps, NewGameRam(playSt, flags, convoy), keys,
            afterWrite = { flushes++ },
        )
        hw.lcd.readFrom(run.region("r00960", "iwram"), GLCD_CONTROL - IWRAM)
        for (bg in 0..3) hw.setMapDataOffset(bg, 0x6000 + bg * 0x800)

        val menu = engine.start(wired.saveMenu.script, 3)!!
        val state = menu.state as SaveMenuState
        val start = ProcArrayDump.ofEwram(ew960, names).find("ProcScr_SaveMenu")!!
        state.difficulty = start.u8(0x2A)
        state.mainSelect = start.u8(0x2B)
        state.susSlot = start.u8(0x2C)
        state.cursorSlot = start.u8(0x2D)
        state.jumpLabel = start.u8(0x2E)
        state.menuXOffset = start.u8(0x2F)
        state.mainOptions = start.u8(0x30)
        state.mainOptionCount = start.u8(0x31)
        state.susSlotCur = start.u8(0x3F)
        state.mainSelBitfile = start.u16(0x42)
        for (i in 0 until 4) built.slotData.saveMenuInitSaveSlotData(i, state.slots)
        state.savedraw = engine.start(
            ProcScript("ProcScr_savedraw", listOf(block())) { SaveDrawProc() }, menu,
        )
        engine.goto(menu, SaveMenuNewGame.PL_MAIN_LOOP)

        fun stepWithKeys(keyMask: Int) {
            keys.update(keyMask)
            layers.clear()
            engine.run(engine.root(3))
            engine.run(engine.root(4))
            hw.flushBackgrounds()
        }

        // Main menu DOWN x4 (f970..1000) + A on New Game (f1015) -> Easy A (f1070) -> slot select.
        for (step in 961..1127) {
            stepWithKeys(run.inputs[step - 1])
            if (step == 1000) assertEquals(4, state.mainSelect, "mainSelect after DOWN x4")
            if (step == 1015) {
                assertEquals(PostSaveMenu.MAIN_MENU_OPTION_NEW_GAME, state.mainSelBitfile)
                assertEquals(1, state.susSlot, "SaveMenuModifySaveSlot skipped occupied slot 0 to slot 1")
            }
            if (menu.scrCur == 32) break
        }
        assertEquals(32, menu.scrCur, "reached SaveMenu_SaveSlotSelectLoop")
        assertEquals(0, state.difficulty, "Easy difficulty selected")

        // Open suspend-overwrite prompt (A at f1140) -> real HelpBox active.
        stepWithKeys(run.inputs[1140 - 1])
        assertEquals(2, state.cursorConfig)
        assertTrue(state.hbEn)
        var helpBoxActive = false
        engine.forAll(ProcFunc { if (it.script?.name == "gProcScr_HelpBox") helpBoxActive = true })
        assertTrue(helpBoxActive, "HelpBox proc active")
        for (i in 0 until 10) stepWithKeys(0)

        // Cancel overwrite (A at f1180) -> SRAM unchanged, HelpBox closed.
        stepWithKeys(run.inputs[1180 - 1])
        assertEquals(0, state.cursorConfig)
        assertEquals(false, state.hbEn)
        assertEquals(0, flushes)
        val afterCancel = ByteArray(Fe8SramLayout.SRAM_SIZE).also { sram.copyOut(it) }
        assertArrayEquals(run.sram("s01185"), afterCancel, "SRAM unchanged after cancel")
        for (i in 0 until 10) stepWithKeys(0)

        // Reopen (A at f1200) -> LEFT (f1240) -> Confirm overwrite (A at f1260).
        stepWithKeys(run.inputs[1200 - 1])
        assertEquals(2, state.cursorConfig)
        stepWithKeys(run.inputs[1240 - 1])
        assertEquals(1, state.cursorConfig)
        stepWithKeys(run.inputs[1260 - 1])
        assertEquals(0, state.cursorConfig)
        assertEquals(false, state.hbEn)
        assertEquals(1, flushes)

        val afterConfirm = ByteArray(Fe8SramLayout.SRAM_SIZE).also { sram.copyOut(it) }
        val want = run.sram("s01264")
        assertTrue(!saveLib.isValidSuspendSave(3), "suspend save invalidated on overwrite")
        assertTrue(saveLib.isSaveValid(1), "slot 1 valid after overwrite")
        assertArrayEquals(
            want.copyOfRange(0x60, 0x80),
            afterConfirm.copyOfRange(0x60, 0x80),
            "header + slot 0 + slot 1 info before checksum32",
        )
        assertArrayEquals(
            want.copyOfRange(0x84, 0xA0),
            afterConfirm.copyOfRange(0x84, 0xA0),
            "slot 2 descriptor + invalidated suspend 0 descriptor",
        )
        assertArrayEquals(
            want.copyOfRange(0xA4, 0xB0),
            afterConfirm.copyOfRange(0xA4, 0xB0),
            "invalidated suspend 1 descriptor",
        )
        assertArrayEquals(
            want.copyOfRange(Fe8SramLayout.GAME1_OFFSET, Fe8SramLayout.GAME1_OFFSET + 0x84B),
            afterConfirm.copyOfRange(Fe8SramLayout.GAME1_OFFSET, Fe8SramLayout.GAME1_OFFSET + 0x84B),
            "slot 1 game block written (before C supply padding byte 0x84B)",
        )
        assertArrayEquals(
            want.copyOfRange(Fe8SramLayout.GAME1_OFFSET + 0x84C, Fe8SramLayout.GAME1_OFFSET + Fe8SramLayout.GAME_SIZE),
            afterConfirm.copyOfRange(Fe8SramLayout.GAME1_OFFSET + 0x84C, Fe8SramLayout.GAME1_OFFSET + Fe8SramLayout.GAME_SIZE),
            "slot 1 game block written (after C supply padding byte 0x84B)",
        )

        // Slot flip runs SaveMenuWaitSlotBoxScrolling -> PL_NEW_GAME -> exit.
        for (i in 0 until 50) {
            if (menu.script == null || menu.scrCur >= 82) break
            stepWithKeys(0)
        }
        assertTrue(menu.script == null || menu.scrCur >= 82, "reached PL_NEW_GAME / exit")
    }

    private var frameInSlotSelect = -1

    private companion object {
        const val RUN = "ram_trace_newgame"
        const val RUN_OVERWRITE = "ram_trace_difficulty_overwrite"
        const val EWRAM = 0x02000000
        const val IWRAM = 0x03000000
        const val VRAM_BASE = 0x06000000
        const val PAL_TEXT = 0x0859EF00
        const val BG0_TILEMAP = 0x02022CA8
        const val GPLAYST = 0x0202BCF0
        const val GCONVOY = 0x0203A81C
        const val GFLAGS = 0x03005250
        const val GLCD_CONTROL = 0x03003080
        const val COMPARE = 0x400

        fun u16(b: ByteArray, o: Int): Int =
            (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

        fun u32(b: ByteArray, o: Int): Int =
            (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
                ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)
    }
}
