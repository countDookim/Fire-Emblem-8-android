package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.GameControl
import fe8.game.RomView
import fe8.game.bm.BmSt
import fe8.game.bm.ChapterData
import fe8.game.bm.ChapterTitle
import fe8.game.bm.PlaySt
import fe8.game.flags.Fe8EventFlags
import fe8.game.mapanim.ApProcs
import fe8.game.save.BmSaveLib
import fe8.game.save.NewGameRam
import fe8.game.savemenu.SaveMenuAssembly
import fe8.game.savemenu.SaveMenuNewGame
import fe8.game.savemenu.SaveMenuPostChapter
import fe8.game.savemenu.SaveMenuScreen
import fe8.game.savemenu.SaveMenuState
import fe8.game.text.Fe8Text
import fe8.game.ui.HelpBox
import fe8.game.ui.HelpBoxState
import fe8.game.ui.HelpPromptSprite
import fe8.game.worldmap.GmData
import fe8.game.worldmap.WmPathData
import fe8.game.worldmap.WorldMapApHost
import fe8.game.worldmap.WorldMapPath
import gba.core.VerifiesPort
import gba.core.sram.CartSram
import gba.core.sram.SaveStorage
import gba.testkit.ReferenceData
import gbafe.core.rng.LcgRng
import gbafe.core.rng.RngService
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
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
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * `PC-11l` differential and live-[Fe8Boot] tests against `PC-11cap2a`:
 * - `ram_trace_title_empty_wrap` (empty SRAM: `mopt = 0x30`, `nopt = 2`, `unk_44 = 0xF0`,
 *   `sus_slot_cur = 0xFF`, `UP`/`DOWN` wrap on main list, `B` exit `GAME_ACTION_5`, `START`
 *   reopen, Easy New Game -> slot select `DOWN`/`UP` wrap -> `B` `SaveMenuScrollBackToMain`),
 * - `ram_trace_title_slot_nav` (`complete100.sav`, slots 0 & 1 valid / slot 2 empty: `mopt =
 *   0x3E` wrap `0 <-> 4`, Restart slot select skipping empty slot 2, `R` on slots 1 & 0
 *   `LoadSaveMenuInfo` + `StartItemHelpBox` + `DrawHelpBoxSaveMenuLabels`/`Stats` + `B`/`R` close,
 *   `B` `EndHelpPromptSprite` + `SaveMenuScrollBackToMain`, Copy Data source pick + dest jump +
 *   single-empty-dest `false` return + `R` on empty slot `0x6C` + `B` cancel + `B` back to main).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(600)
class TitleMenuNavigationDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val romFile = File(assets, "baserom.gba")
    private var cachedRomBytes: ByteArray? = null

    @AfterAll
    fun releaseCachedRom() {
        cachedRomBytes = null
    }

    private fun romBytes(): ByteArray =
        cachedRomBytes ?: romFile.readBytes().also { cachedRomBytes = it }

    private fun available() = ref.available && romFile.isFile &&
        ProcArrayDump.romNames().isNotEmpty()

    private inner class AssembledMenuRig(
        val run: ReferenceData.Run,
        initialSram: ByteArray? = null,
    ) {
        val names = ProcArrayDump.romNames()
        val rom = RomView.ofRom(romBytes())
        val engine = ProcEngine()
        val keys = KeyStatus()
        val hardware = BgHardware()
        val oam = OamBuffer()
        val layers = SpriteLayers()
        val sram = CartSram().also { s -> initialSram?.let { s.copyIn(it) } }
        val lib = BmSaveLib(sram).also { it.boot() }
        val playSt = PlaySt()
        val bmSt = BmSt()
        val gmData = GmData(ByteArray(0x8000), RngService())
        val messages = MsgStrings(
            romBytes(),
            MsgHuffman(
                romBytes(),
                0x0815A72C - 0x08000000,
                u32(romBytes(), 0x0815D488 - 0x08000000) and 0x01FFFFFF,
            ),
            0x0815D48C - 0x08000000,
        )
        private val textHost = object : TextHost {
            override fun language(): Int = 1
            override fun applyTextPalette(talk: Boolean, palid: Int) {
                hardware.enablePaletteSync()
            }

            override fun readVram32(addr: Int): Int {
                var v = 0
                for (k in 0..3) {
                    v = v or ((hardware.vram[addr - VRAM_BASE + k].toInt() and 0xFF) shl (8 * k))
                }
                return v
            }

            override fun writeVram32(addr: Int, value: Int) {
                for (k in 0..3) hardware.vram[addr - VRAM_BASE + k] = (value shr (8 * k)).toByte()
            }

            override fun clearVram(dest: Int, byteCount: Int) {
                hardware.vram.fill(0, dest - VRAM_BASE, dest - VRAM_BASE + byteCount)
            }
        }
        val textSystem = TextSystem(romBytes(), textHost, Fe8Text.CONFIG)
        var nextAction = -1
        val sounds = ArrayList<Int>()
        var frameCount = 0
        val deps = SaveMenuAssembly.Deps(
            engine = engine,
            hardware = hardware,
            rom = rom,
            oam = oam,
            layers = layers,
            scroll = BgVerticalScroll(),
            apProcs = ApProcs(
                engine,
                SpriteAnimPlayer({ rom.u16(it) }, layers, WorldMapApHost(rom, hardware, oam)),
            ),
            playSt = playSt,
            bmSt = bmSt,
            gmData = gmData,
            saveLib = lib,
            archivedFade = ArchivedPaletteFade(PaletteFade(hardware, engine), hardware, engine),
            chapterTitle = ChapterTitle(
                rom, hardware, ChapterData(rom),
                getPlayChapterId = { -1 },
                getNextUnclearedNode = {
                    WorldMapPath(gmData, WmPathData(rom)).getNextUnclearedNode()
                },
            ),
            text = textSystem,
            messages = messages,
            lcg = LcgRng(),
            loadObjUiGfx = {},
            clock = { frameCount },
            setNextGameActionId = { nextAction = it },
            writeGameSave = {},
            newKeys = { keys.newKeys },
            playSoundEffect = { sounds += it },
        )
        val result = SaveMenuAssembly.assemble(deps)
        val wiring = SaveMenuAssembly.wireNewGame(
            result, deps, NewGameRam(playSt, Fe8EventFlags.create(), ByteArray(200)), keys,
        )
        val parent = engine.start(
            gbafe.proc.ProcScript("gProc_GameControl", listOf(gbafe.proc.ProcScripts.block())) { Any() },
            3,
        )
        lateinit var menuProc: Proc
        val state: SaveMenuState get() = menuProc.state as SaveMenuState
        val watch = run.watch("procs")

        init {
            textSystem.resetText()
            menuProc = wiring.start.startSaveMenu(parent)!!
        }

        fun step(mask: Int = 0) {
            keys.newKeys = mask
            keys.repeatedKeys = mask
            layers.clear()
            oam.syncHi()
            oam.hiPut = 0
            for (tree in PROC_TREE_ORDER) engine.run(engine.root(tree))
            layers.pushLayerObjects(0) { entry ->
                oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
            }
            keys.newKeys = 0
            keys.repeatedKeys = 0
            frameCount++
        }

        fun runUntil(maxSteps: Int = 60, pred: () -> Boolean) {
            var n = 0
            while (!pred() && n++ < maxSteps) step(0)
            assertTrue(pred(), "condition reached within $maxSteps frames")
        }

        fun capRow(stepNum: Int, procName: String = "ProcScr_SaveMenu") =
            ProcArrayDump.ofWatch(watch, stepNum, names).find(procName)

        fun assertSaveMenuMatches(capStep: Int, label: String) {
            val want = capRow(capStep)!!
            assertEquals(want.scrCur, menuProc.scrCur, "$label scrCur f$capStep")
            assertEquals(want.u8(0x29), state.scrollCnt, "$label scroll_cnt f$capStep")
            assertEquals(want.u8(0x2B), state.mainSelect, "$label main_select f$capStep")
            assertEquals(want.u8(0x2C), state.susSlot, "$label sus_slot f$capStep")
            assertEquals(want.u8(0x2D), state.cursorSlot, "$label cursor_slot f$capStep")
            assertEquals(want.u8(0x2E), state.jumpLabel, "$label jump_label f$capStep")
            assertEquals(want.u8(0x2F), state.menuXOffset, "$label unk_2f f$capStep")
            assertEquals(want.u8(0x30), state.mainOptions, "$label main_options f$capStep")
            assertEquals(want.u8(0x31), state.mainOptionCount, "$label unk_31 f$capStep")
            assertEquals(want.u8(0x36), state.cursorConfig, "$label cursor_config f$capStep")
            assertEquals(want.u8(0x3F), state.susSlotCur, "$label sus_slot_cur f$capStep")
            assertEquals(want.u8(0x40), state.ctrlTimer, "$label ctrl_timer f$capStep")
            assertEquals(want.u16(0x42), state.mainSelBitfile, "$label main_sel_bitfile f$capStep")
            assertEquals(want.u16(0x44), state.bookmarkAngleScale, "$label unk_44 f$capStep")
        }
    }

    @Test
    @VerifiesPort(
        "SaveMenuInitSaveSlotData", "SameMenu_CtrlLoop", "PostSaveMenuHandler",
        "SaveMenu_SaveSlotSelectLoop", "SaveMenuTryMoveSaveSlotCursor", "SaveMenuModifySaveSlot",
        "SaveMenuScrollBackToMain",
    )
    fun `empty SRAM main-list wrap, B exit, slot-select wrap and back-to-main match ram_trace_title_empty_wrap`() {
        assumeTrue(available(), "reference data / ROM / decomp nm file")
        val run = ref.run(EMPTY_WRAP_RUN)
        assumeTrue(run.hasWatch("procs"), "$EMPTY_WRAP_RUN procs watch not present")
        val rig = AssembledMenuRig(run)

        // Reach PL_MAIN_LOOP (settled at capture f949).
        rig.runUntil { rig.state.jumpLabel == SaveMenuNewGame.PL_MAIN_LOOP && rig.menuProc.scrCur == 15 }
        rig.assertSaveMenuMatches(949, "empty SRAM settled")
        assertEquals(listOf(0xFF, 0xFF, 0xFF), rig.state.slots.chapterIdx.toList())
        assertEquals(0x30, rig.state.mainOptions)
        assertEquals(2, rig.state.mainOptionCount)
        assertEquals(0xF0, rig.state.bookmarkAngleScale)
        assertEquals(0xFF, rig.state.susSlotCur)

        // Main-list wrap: UP (0->1), DOWN (1->0), DOWN (0->1), UP (1->0).
        rig.step(DPAD_UP)
        rig.assertSaveMenuMatches(975, "main UP wrap 0->1")
        rig.step(DPAD_DOWN)
        rig.assertSaveMenuMatches(995, "main DOWN wrap 1->0")
        rig.step(DPAD_DOWN)
        rig.assertSaveMenuMatches(1015, "main DOWN 0->1")
        rig.step(DPAD_UP)
        rig.assertSaveMenuMatches(1031, "main UP 1->0")

        // B exit: sets MAIN_MENU_OPTION_EXIT (0x100), fades out, PostSaveMenuHandler -> nextAction 5.
        rig.step(B_BUTTON)
        rig.assertSaveMenuMatches(1047, "main B exit")
        rig.runUntil { rig.engine.find(rig.wiring.saveMenu.script) == null }
        assertEquals(GameControl.GAME_ACTION_5, rig.nextAction, "GAME_ACTION_5 on B exit")

        // Re-open menu, choose New Game -> Easy difficulty -> slot select.
        rig.menuProc = rig.wiring.start.startSaveMenu(rig.parent)!!
        rig.runUntil { rig.state.jumpLabel == SaveMenuNewGame.PL_MAIN_LOOP && rig.menuProc.scrCur == 15 }
        rig.assertSaveMenuMatches(1214, "reopened menu settled")
        rig.step(A_BUTTON) // New Game -> difficulty select
        rig.runUntil { rig.engine.find(rig.wiring.difficulty.script) != null }
        rig.runUntil { rig.wiring.difficulty.script.let { s -> (rig.engine.find(s)?.scrCur ?: 0) >= 10 } }
        rig.step(A_BUTTON) // Easy difficulty
        rig.runUntil { rig.state.jumpLabel == SaveMenuNewGame.PL_SAVE_SLOT_SEL && rig.menuProc.scrCur == 32 }
        rig.assertSaveMenuMatches(1338, "slot select settled")

        // Slot-select D-pad wrap: DOWN (0->1->2->0), UP (0->2).
        rig.step(DPAD_DOWN)
        rig.assertSaveMenuMatches(1342, "slot DOWN 0->1")
        rig.step(DPAD_DOWN)
        rig.assertSaveMenuMatches(1358, "slot DOWN 1->2")
        rig.step(DPAD_DOWN)
        rig.assertSaveMenuMatches(1374, "slot DOWN wrap 2->0")
        rig.step(DPAD_UP)
        rig.assertSaveMenuMatches(1390, "slot UP wrap 0->2")

        // B back to main: SaveMenuScrollBackToMain frames 1..14, then PL_MAIN_LOOP + VRAM 0x200 reload.
        rig.step(B_BUTTON)
        rig.assertSaveMenuMatches(1406, "slot B goto PL_BACK_TO_MAIN")
        for (k in 1..14) {
            rig.step(0)
            rig.assertSaveMenuMatches(1406 + k, "scroll back frame $k")
        }
        rig.step(0)
        rig.assertSaveMenuMatches(1422, "returned to PL_MAIN_LOOP")
        val f1440Vram = run.region("f01440", "vram")
        val choiceOff = OBJ_VRAM + SaveMenuScreen.OBJCHR_SAVEMENU_MAINCHOICE_STR * 0x20
        val choiceLen = rig.rom.decompressInto(SaveMenuScreen.IMG_GAME_MAIN_MENU_OBJS, ByteArray(0x4000), 0)
        assertArrayEquals(
            f1440Vram.copyOfRange(choiceOff, choiceOff + choiceLen),
            rig.hardware.vram.copyOfRange(choiceOff, choiceOff + choiceLen),
            "Img_GameMainMenuObjs reloaded at scroll back frame 14",
        )
    }

    @Test
    @VerifiesPort(
        "SameMenu_CtrlLoop", "SaveMenu_SaveSlotSelectLoop", "ExecSaveMenuMiscOption",
        "SaveMenuTryMoveSaveSlotCursor", "SaveMenuModifySaveSlot", "LoadSaveMenuInfo",
        "SaveMenuWaitHelpBoxAnim", "StartItemHelpBox", "StartHelpBoxExt",
        "HelpBox_OnOpen", "HelpBox_OnClose", "DrawHelpBoxSaveMenuLabels",
        "DrawHelpBoxSaveMenuStats", "EndHelpPromptSprite", "SaveMenuScrollBackToMain",
    )
    fun `occupied slots nav, R save-info help box, Copy cursor jump and B back match ram_trace_title_slot_nav`() {
        assumeTrue(available(), "reference data / ROM / decomp nm file")
        val run = ref.run(SLOT_NAV_RUN)
        assumeTrue(run.hasWatch("procs") && run.hasSram, "$SLOT_NAV_RUN lacks watch or SRAM")
        val rig = AssembledMenuRig(run, run.sram("s00960"))
        val rtextWatch = run.watch("rtext")

        fun assertRText(capStep: Int) {
            val bytes = rtextWatch.step(capStep)
            assertEquals(bytes[0].toInt() and 0xFF, rig.result.menu.rTextData.pid, "rText.pid f$capStep")
            assertEquals(bytes[1].toInt(), rig.result.menu.rTextData.level, "rText.level f$capStep")
            assertEquals(bytes[2].toInt(), rig.result.menu.rTextData.nodeId, "rText.nodeId f$capStep")
        }

        // Settled at PL_MAIN_LOOP (mopt=0x3E, nopt=5).
        rig.runUntil { rig.state.jumpLabel == SaveMenuNewGame.PL_MAIN_LOOP && rig.menuProc.scrCur == 15 }
        rig.assertSaveMenuMatches(957, "main loop settled")
        assertEquals(listOf(87, 87, 0xFF), rig.state.slots.chapterIdx.toList())
        assertEquals(0x3E, rig.state.mainOptions)
        assertEquals(5, rig.state.mainOptionCount)

        // Main-list wrap: UP (0->4), DOWN (4->0).
        rig.step(DPAD_UP)
        rig.assertSaveMenuMatches(965, "main UP wrap 0->4")
        rig.step(DPAD_DOWN)
        rig.assertSaveMenuMatches(981, "main DOWN wrap 4->0")

        // A on Restart -> scroll 14 frames -> PL_SAVE_SLOT_SEL + HelpPromptSprite.
        rig.step(A_BUTTON)
        rig.step(0) // SaveMenuScrollSlot frame 1 (capture f997..998 lagged on readLastGameSaveId)
        rig.assertSaveMenuMatches(999, "Restart scroll frame 1")
        for (k in 2..14) {
            rig.step(0)
            rig.assertSaveMenuMatches(998 + k, "Restart scroll frame $k")
        }
        rig.step(0) // SaveMenuSlotSelDrawSprite
        rig.step(0) // enter SaveSlotSelectLoop
        rig.assertSaveMenuMatches(1014, "Restart slot select")
        assertNotNull(rig.engine.procs.firstOrNull { p -> p.script?.name == "gProcScr_HelpPromptSpr" })

        // Restart slot select UP/DOWN skipping empty slot 2 (1->0->1->0->1).
        rig.step(DPAD_DOWN)
        rig.assertSaveMenuMatches(1033, "Restart DOWN 1->0")
        rig.step(DPAD_DOWN)
        rig.assertSaveMenuMatches(1048, "Restart DOWN 0->1")
        rig.step(DPAD_UP)
        rig.assertSaveMenuMatches(1063, "Restart UP 1->0")
        rig.step(DPAD_UP)
        rig.assertSaveMenuMatches(1077, "Restart UP 0->1")

        // R on occupied slot 1 -> LoadSaveMenuInfo(1) == 2 -> StartItemHelpBox(0x50, 0x4C, 0xFFFE).
        rig.sounds.clear()
        rig.step(R_BUTTON)
        assertRText(1095)
        rig.assertSaveMenuMatches(1095, "R open slot 1")
        fun helpBoxProc(): Proc? = rig.engine.procs.firstOrNull { it.script?.name == "gProcScr_HelpBox" }
        fun promptProc(): Proc? = rig.engine.procs.firstOrNull { it.script?.name == "gProcScr_HelpPromptSpr" }
        fun assertHelpBox(capStep: Int) {
            val want = rig.capRow(capStep, "gProcScr_HelpBox")!!
            val got = helpBoxProc()!!
            assertEquals(want.scrCur, got.scrCur, "HB scrCur f$capStep")
            val s = got.state as HelpBoxState
            assertEquals(
                listOf(0x38, 0x3A, 0x3C, 0x3E, 0x40, 0x42, 0x44, 0x46, 0x48, 0x4A, 0x4C, 0x4E, 0x52)
                    .map { want.u16(it) },
                listOf(
                    s.xBoxInit, s.yBoxInit, s.xBoxFinal, s.yBoxFinal, s.wBoxInit, s.hBoxInit,
                    s.wBoxFinal, s.hBoxFinal, s.timer, s.timerMax, s.msgId, s.item,
                    if (s.noHelpSprite) 1 else 0,
                ).map { it and 0xFFFF },
                "HB fields f$capStep",
            )
            if (want.scrCur > 1) {
                assertEquals(
                    listOf(0x30, 0x32, 0x34, 0x36).map { want.u16(it) },
                    listOf(s.xBox, s.yBox, s.wBox, s.hBox).map { it and 0xFFFF },
                    "HB rect f$capStep",
                )
            }
            val wantPrompt = rig.capRow(capStep, "gProcScr_HelpPromptSpr")!!
            assertEquals(wantPrompt.u8(0x28), promptProc()!!.lockCnt, "prompt lockCnt f$capStep")
        }

        // Capture f1096 lagged; f1097..1109 expand and draw header labels + stats.
        assertHelpBox(1095)
        rig.sounds.clear()
        rig.step(0)
        assertTrue(SONG_70 in rig.sounds, "SONG_70 on HelpBox open")
        assertHelpBox(1097)
        for (capStep in 1098..1104) {
            rig.step(0)
            assertHelpBox(capStep)
        }
        // f1105 lagged in capture; f1106..1109 finish expansion to t=12/12.
        for (capStep in 1106..1109) {
            rig.step(0)
            assertHelpBox(capStep)
        }
        // Settle until f1128 snapshot and verify OBJ VRAM box + save-info text strips!
        repeat(19) { rig.step(0) }
        val f1128Vram = run.region("f01128", "vram")
        val stripBase = OBJ_VRAM + HelpBox.OBJCHR_SAVEMENU_SLOTSEL_HELPBOX * HelpBox.TILE_SIZE_4BPP
        for (strip in 0 until 3) {
            for (half in 0..1) {
                val at = stripBase + strip * 0x800 + half * 0x400
                for (k in 0 until 0x360) {
                    assertEquals(
                        f1128Vram[at + k].toInt() and 0xFF,
                        rig.hardware.vram[at + k].toInt() and 0xFF,
                        "save-info strip $strip half $half +$k f1128",
                    )
                }
            }
        }
        // Verify hardware OAM matches f1128 help box + HELP tab!
        val f1128Oam = run.region("f01128", "oam")
        fun isBoxOrTab(a2: Int) =
            (a2 and 0x3FF) in 0x200..0x2BF && ((a2 and 0xF000) == 0x9000 || (a2 and 0xF000) == 0x0000)
        val wantOam = (0 until OamBuffer.OBJ_COUNT).map {
            listOf(u16(f1128Oam, it * 8), u16(f1128Oam, it * 8 + 2), u16(f1128Oam, it * 8 + 4))
        }.filter { isBoxOrTab(it[2]) }
        val gotOam = (0 until rig.oam.hiPut / 4).map {
            listOf(
                rig.oam.buffer[it * 4].toInt() and 0xFFFF,
                rig.oam.buffer[it * 4 + 1].toInt() and 0xFFFF,
                rig.oam.buffer[it * 4 + 2].toInt() and 0xFFFF,
            )
        }.filter { isBoxOrTab(it[2]) }
        assertEquals(wantOam, gotOam, "hardware OAM save-info HelpBox at f1128")

        // B closes HelpBox at f1132 -> SONG_71, shrinks over f1132..1136, ends at f1137, ct=0 at f1138.
        rig.sounds.clear()
        rig.step(B_BUTTON)
        assertTrue(SONG_71 in rig.sounds, "SONG_71 on B close")
        rig.assertSaveMenuMatches(1132, "B close HelpBox f1132")
        assertHelpBox(1132)
        for (capStep in 1133..1136) {
            rig.step(0)
            rig.assertSaveMenuMatches(capStep, "B close shrink f$capStep")
            assertHelpBox(capStep)
        }
        rig.step(0)
        rig.assertSaveMenuMatches(1137, "HelpBox ended f1137")
        assertNull(helpBoxProc(), "HelpBox proc ended at f1137")
        assertEquals(0, promptProc()!!.lockCnt, "prompt unlocked at f1137")
        rig.step(0)
        rig.assertSaveMenuMatches(1138, "ctrl_timer=0 at f1138")

        // DOWN to slot 0, R on slot 0 (y = 0x2C -> yBoxFinal = 68), R close!
        rig.step(DPAD_DOWN)
        rig.assertSaveMenuMatches(1152, "DOWN to slot 0")
        rig.step(R_BUTTON)
        assertRText(1170)
        rig.assertSaveMenuMatches(1170, "R open slot 0")
        assertHelpBox(1170)
        rig.step(0)
        assertHelpBox(1172)
        for (capStep in 1173..1179) {
            rig.step(0)
            assertHelpBox(capStep)
        }
        for (capStep in 1181..1184) {
            rig.step(0)
            assertHelpBox(capStep)
        }
        rig.sounds.clear()
        rig.step(R_BUTTON) // R closes open HelpBox!
        assertTrue(SONG_71 in rig.sounds, "SONG_71 on R close")
        rig.assertSaveMenuMatches(1207, "R close HelpBox f1207")
        assertHelpBox(1207)
        for (capStep in 1208..1211) {
            rig.step(0)
            assertHelpBox(capStep)
        }
        rig.step(0)
        assertNull(helpBoxProc(), "HelpBox ended at f1212")
        rig.step(0)
        rig.assertSaveMenuMatches(1213, "ctrl_timer=0 at f1213")

        // B -> SaveMenu_EndHelpPromptSprite + SaveMenuScrollBackToMain -> PL_MAIN_LOOP.
        rig.step(B_BUTTON)
        rig.assertSaveMenuMatches(1227, "B goto PL_BACK_TO_MAIN")
        for (k in 1..14) {
            rig.step(0)
            rig.assertSaveMenuMatches(1227 + k, "back to main frame $k")
            assertNull(promptProc(), "HelpPromptSprite ended at frame $k")
        }
        rig.step(0)
        rig.assertSaveMenuMatches(1243, "back at PL_MAIN_LOOP")

        // Copy Data flow: DOWN (0->1), A (Copy), scroll to slot select, DOWN (1->0),
        // A (pick source slot 0 -> cursorSlot=0, susSlot=2), DOWN (stays 2), R on empty slot 2 (0x6C),
        // B (cancel dest -> cursorSlot=0xFF, susSlot=0), B (back to main).
        rig.step(DPAD_DOWN)
        rig.assertSaveMenuMatches(1257, "main DOWN to Copy")
        rig.step(A_BUTTON)
        rig.step(0) // scroll frame 1
        rig.assertSaveMenuMatches(1274, "Copy scroll frame 1")
        for (k in 2..14) {
            rig.step(0)
            rig.assertSaveMenuMatches(1273 + k, "Copy scroll frame $k")
        }
        rig.step(0)
        rig.step(0)
        rig.assertSaveMenuMatches(1289, "Copy slot select")
        rig.step(DPAD_DOWN)
        rig.assertSaveMenuMatches(1297, "Copy source DOWN 1->0")
        rig.step(A_BUTTON) // pick source slot 0 -> cursorSlot=0, susSlot jumps to empty slot 2!
        rig.assertSaveMenuMatches(1312, "Copy source picked cursor=0 sus=2")
        rig.step(DPAD_DOWN) // single empty dest: stays 2
        rig.assertSaveMenuMatches(1333, "Copy dest DOWN single empty")
        rig.sounds.clear()
        rig.step(R_BUTTON) // R on empty slot 2 -> LoadSaveMenuInfo(2) == 0 -> SONG_6C!
        rig.assertSaveMenuMatches(1347, "R on empty slot 2")
        assertTrue(0x6C in rig.sounds, "SONG_6C on empty slot R press")
        assertNull(helpBoxProc(), "no HelpBox opened on empty slot")
        rig.step(B_BUTTON) // cancel destination -> cursorSlot=0xFF, susSlot=0
        rig.assertSaveMenuMatches(1362, "B cancel Copy dest")
        rig.step(B_BUTTON) // back to main
        rig.assertSaveMenuMatches(1377, "B goto PL_BACK_TO_MAIN from Copy")
        for (k in 1..14) {
            rig.step(0)
            rig.assertSaveMenuMatches(1377 + k, "Copy back to main frame $k")
            assertNull(promptProc(), "HelpPromptSprite ended from Copy frame $k")
        }
        rig.step(0)
        rig.assertSaveMenuMatches(1393, "returned to PL_MAIN_LOOP from Copy")
    }

    @Test
    fun `live Fe8Boot realTitleMenu navigates empty wrap, B exit, START reopen, and slot nav with R info`() {
        assumeTrue(available(), "reference data / ROM / decomp nm file")

        // 1) Empty SRAM run: wrap, B exit -> TitleScreen resumes -> START reopens -> Easy slot wrap -> B back.
        val emptyRun = ref.run(EMPTY_WRAP_RUN)
        val emptyKeys = KeyFeed()
        val emptyBoot = Fe8Boot(
            RomView.ofRom(romBytes()),
            emptyKeys.source,
            RngService(),
            realTitleMenu = true,
        )
        fun live(boot: Fe8Boot) = boot.engine.procs.mapNotNull { it.script?.name }
        fun menuProc(boot: Fe8Boot) =
            boot.engine.procs.first { it.script?.name == "ProcScr_SaveMenu" }
        fun menuState(boot: Fe8Boot) = menuProc(boot).state as SaveMenuState
        fun nextAction(boot: Fe8Boot) =
            (boot.engine.find(boot.control.script)?.state as GameControl.State).nextAction

        var frame = 0
        while (frame < 1500 && "ProcScr_SaveMenu" !in live(emptyBoot)) {
            val mask = if (frame < emptyRun.inputs.size) emptyRun.inputs[frame] else 0
            emptyKeys.step(emptyBoot, mask)
            frame++
        }
        assertTrue("ProcScr_SaveMenu" in live(emptyBoot), "SaveMenu started from boot: ${live(emptyBoot)}")
        repeat(40) { emptyKeys.step(emptyBoot, 0) }
        assertEquals(0x30, menuState(emptyBoot).mainOptions)
        assertEquals(2, menuState(emptyBoot).mainOptionCount)
        assertEquals(0xF0, menuState(emptyBoot).bookmarkAngleScale)
        assertEquals(0xFF, menuState(emptyBoot).susSlotCur)

        emptyKeys.step(emptyBoot, DPAD_UP)
        assertEquals(1, menuState(emptyBoot).mainSelect)
        emptyKeys.step(emptyBoot, DPAD_DOWN)
        assertEquals(0, menuState(emptyBoot).mainSelect)
        emptyKeys.step(emptyBoot, B_BUTTON)
        var exitGuard = 0
        while (exitGuard++ < 60 && "ProcScr_SaveMenu" in live(emptyBoot)) {
            emptyKeys.step(emptyBoot, 0)
        }
        emptyKeys.step(emptyBoot, 0)
        assertEquals(GameControl.GAME_ACTION_5, nextAction(emptyBoot))
        assertTrue("ProcScr_SaveMenu" !in live(emptyBoot), "SaveMenu ended on B")
        assertTrue("gProcScr_TitleScreen" in live(emptyBoot), "TitleScreen resumed after B")

        // Reopen with START (wait for TitleScreen to settle past fade-in before pressing START).
        repeat(30) { emptyKeys.step(emptyBoot, 0) }
        var guard = 0
        while (guard++ < 300 && "ProcScr_SaveMenu" !in live(emptyBoot)) {
            emptyKeys.step(emptyBoot, if (guard % 5 == 1) START_BUTTON else 0)
        }
        assertTrue("ProcScr_SaveMenu" in live(emptyBoot), "START reopens SaveMenu")
        guard = 0
        while (guard++ < 80 && menuProc(emptyBoot).scrCur != 15) emptyKeys.step(emptyBoot, 0)
        emptyKeys.step(emptyBoot, A_BUTTON) // New Game
        guard = 0
        while (guard++ < 80 && "ProcScr_NewGameDifficultySelect" !in live(emptyBoot)) {
            emptyKeys.step(emptyBoot, 0)
        }
        assertTrue("ProcScr_NewGameDifficultySelect" in live(emptyBoot))
        guard = 0
        while (guard++ < 40 && (emptyBoot.engine.procs.first {
                it.script?.name == "ProcScr_NewGameDifficultySelect"
            }.scrCur < 10)) {
            emptyKeys.step(emptyBoot, 0)
        }
        emptyKeys.step(emptyBoot, A_BUTTON) // Easy
        guard = 0
        while (guard++ < 100 && menuProc(emptyBoot).scrCur != 32) emptyKeys.step(emptyBoot, 0)
        assertEquals(SaveMenuNewGame.PL_SAVE_SLOT_SEL, menuState(emptyBoot).jumpLabel)
        emptyKeys.step(emptyBoot, DPAD_DOWN)
        assertEquals(1, menuState(emptyBoot).susSlot)
        emptyKeys.step(emptyBoot, 0)
        emptyKeys.step(emptyBoot, DPAD_DOWN)
        assertEquals(2, menuState(emptyBoot).susSlot)
        emptyKeys.step(emptyBoot, 0)
        emptyKeys.step(emptyBoot, DPAD_DOWN)
        assertEquals(0, menuState(emptyBoot).susSlot)
        emptyKeys.step(emptyBoot, 0)
        emptyKeys.step(emptyBoot, DPAD_UP)
        assertEquals(2, menuState(emptyBoot).susSlot)
        emptyKeys.step(emptyBoot, 0)
        emptyKeys.step(emptyBoot, B_BUTTON)
        repeat(20) { emptyKeys.step(emptyBoot, 0) }
        assertEquals(SaveMenuNewGame.PL_MAIN_LOOP, menuState(emptyBoot).jumpLabel)

        // 2) Occupied slots run (complete100.sav): R save-info HelpBox + Copy cursor jump + B back.
        val navRun = ref.run(SLOT_NAV_RUN)
        val navSram = navRun.sram("s00960")
        val navStorage = object : SaveStorage {
            override fun load(dest: ByteArray): Boolean {
                navSram.copyInto(dest)
                return true
            }

            override fun store(src: ByteArray) {}
        }
        val navKeys = KeyFeed()
        val navBoot = Fe8Boot(
            RomView.ofRom(romBytes()),
            navKeys.source,
            RngService(),
            saveStorage = navStorage,
            realTitleMenu = true,
        )
        frame = 0
        while (frame < 1500 && "ProcScr_SaveMenu" !in live(navBoot)) {
            val mask = if (frame < navRun.inputs.size) navRun.inputs[frame] else 0
            navKeys.step(navBoot, mask)
            frame++
        }
        assertTrue("ProcScr_SaveMenu" in live(navBoot), "nav SaveMenu started from boot: ${live(navBoot)}")
        repeat(40) { navKeys.step(navBoot, 0) }
        assertEquals(0x3E, menuState(navBoot).mainOptions)
        assertEquals(5, menuState(navBoot).mainOptionCount)
        navKeys.step(navBoot, DPAD_UP)
        assertEquals(4, menuState(navBoot).mainSelect)
        navKeys.step(navBoot, DPAD_DOWN)
        assertEquals(0, menuState(navBoot).mainSelect)
        navKeys.step(navBoot, A_BUTTON) // Restart
        repeat(20) { navKeys.step(navBoot, 0) }
        assertEquals(1, menuState(navBoot).susSlot)
        navKeys.step(navBoot, DPAD_DOWN) // skips empty slot 2 -> 0
        assertEquals(0, menuState(navBoot).susSlot)
        navKeys.step(navBoot, R_BUTTON)
        repeat(20) { navKeys.step(navBoot, 0) }
        assertTrue("gProcScr_HelpBox" in live(navBoot), "R opens HelpBox in Fe8Boot")
        val hb = navBoot.engine.procs.first { it.script?.name == "gProcScr_HelpBox" }.state as HelpBoxState
        assertEquals(HelpBox.SAVE_INFO_ITEM, hb.item)
        assertEquals(48, hb.xBox)
        assertEquals(68, hb.yBox)
        assertEquals(128, hb.wBox)
        assertEquals(16, hb.hBox)
        navKeys.step(navBoot, B_BUTTON)
        repeat(10) { navKeys.step(navBoot, 0) }
        assertFalse("gProcScr_HelpBox" in live(navBoot), "B closes HelpBox in Fe8Boot")
        navKeys.step(navBoot, 0)
        navKeys.step(navBoot, B_BUTTON)
        repeat(20) { navKeys.step(navBoot, 0) }
        assertFalse("gProcScr_HelpPromptSpr" in live(navBoot), "HelpPromptSprite ended on B")
        assertEquals(SaveMenuNewGame.PL_MAIN_LOOP, menuState(navBoot).jumpLabel)

        navKeys.step(navBoot, DPAD_DOWN) // Copy Data
        navKeys.step(navBoot, A_BUTTON)
        repeat(20) { navKeys.step(navBoot, 0) }
        navKeys.step(navBoot, DPAD_DOWN) // slot 0
        navKeys.step(navBoot, A_BUTTON) // pick source 0 -> susSlot jumps to 2
        assertEquals(0, menuState(navBoot).cursorSlot)
        assertEquals(2, menuState(navBoot).susSlot)
        navKeys.step(navBoot, DPAD_DOWN) // single empty dest -> stays 2
        assertEquals(2, menuState(navBoot).susSlot)
        navKeys.step(navBoot, R_BUTTON) // empty slot -> no HelpBox
        assertFalse("gProcScr_HelpBox" in live(navBoot))
        navKeys.step(navBoot, B_BUTTON) // cancel dest
        assertEquals(0xFF, menuState(navBoot).cursorSlot)
        assertEquals(0, menuState(navBoot).susSlot)
        navKeys.step(navBoot, 0)
        navKeys.step(navBoot, B_BUTTON)
        repeat(20) { navKeys.step(navBoot, 0) }
        assertEquals(SaveMenuNewGame.PL_MAIN_LOOP, menuState(navBoot).jumpLabel)
    }

    private class KeyFeed {
        private var current: Any = 0
        private val boxes = HashMap<Int, Any>()
        val source: () -> Int = { current as Int }

        fun step(boot: Fe8Boot, mask: Int) {
            current = boxes.getOrPut(mask) { mask }
            boot.frame()
        }
    }

    private companion object {
        const val EMPTY_WRAP_RUN = "ram_trace_title_empty_wrap"
        const val SLOT_NAV_RUN = "ram_trace_title_slot_nav"
        const val VRAM_BASE = 0x06000000
        const val OBJ_VRAM = 0x10000
        const val A_BUTTON = 1 shl 0
        const val B_BUTTON = 1 shl 1
        const val START_BUTTON = 1 shl 3
        const val DPAD_UP = 1 shl 6
        const val DPAD_DOWN = 1 shl 7
        const val R_BUTTON = 1 shl 8
        const val SONG_70 = 0x70
        const val SONG_71 = 0x71
        val PROC_TREE_ORDER = intArrayOf(1, 2, 3, 5, 4, 0)

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
        fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)
    }
}
