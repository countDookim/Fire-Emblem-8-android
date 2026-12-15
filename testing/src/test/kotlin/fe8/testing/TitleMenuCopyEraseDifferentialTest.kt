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
import fe8.game.save.Fe8SramLayout as L
import fe8.game.save.NewGameRam
import fe8.game.savemenu.SaveMenuAssembly
import fe8.game.savemenu.SaveMenuNewGame
import fe8.game.savemenu.SaveMenuScreen
import fe8.game.savemenu.SaveMenuState
import fe8.game.text.Fe8Text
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
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * `PC-11m` differential and live-[Fe8Boot] tests against `PC-11cap2b`:
 * - `ram_trace_title_copy_erase` (slots 0 & 1 valid, slot 2 empty: `MAIN_MENU_OPTION_COPY` slot
 *   0 -> 2, `SaveMenuWaitSlotBoxScrolling` frame 8/0x20/0x30 back-to-main when `COPY` drops out
 *   of `main_options`, `MAIN_MENU_OPTION_ERASE` open/cancel/LEFT/RIGHT/LEFT/confirm on slot 2,
 *   `InvalidateGameSave(2)` without suspend, and `SaveMenuModifySaveSlot(2, true, 1)` -> 0),
 * - `ram_trace_title_erase_suspend` (slot 0 valid + suspend in slot 0: `MAIN_MENU_OPTION_COPY`
 *   slot 0 -> 1 restoring `cursor_slot` at frame `0x20`, `MAIN_MENU_OPTION_ERASE` slot 0 running
 *   nested `InvalidateSuspendSave(3)` and `unk_44 = 0xF0` bookmark spin-off, and erasing last
 *   valid slot 1 -> `mopt = 0x30` + frame `0x30` back-to-main),
 * - live [Fe8Boot] (`realTitleMenu = true`) Copy & Erase persistence across reboots on
 *   [MemoryStorage] (including erasing a non-matching slot while keeping suspend, then erasing
 *   the matching slot and verifying `MAIN_MENU_OPTION_NEW_GAME` + Extras only).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(600)
class TitleMenuCopyEraseDifferentialTest {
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

    private class MemoryStorage(initial: ByteArray? = null) : SaveStorage {
        val bytes = ByteArray(L.SRAM_SIZE)
        var hasData = initial != null
        var flushes = 0

        init {
            initial?.copyInto(bytes)
        }

        override fun load(dest: ByteArray): Boolean {
            if (!hasData) return false
            bytes.copyInto(dest)
            return true
        }

        override fun store(src: ByteArray) {
            src.copyInto(bytes)
            hasData = true
            flushes++
        }
    }

    private inner class AssembledMenuRig(
        val run: ReferenceData.Run,
        initialSram: ByteArray,
    ) {
        val names = ProcArrayDump.romNames()
        val rom = RomView.ofRom(romBytes())
        val engine = ProcEngine()
        val keys = KeyStatus()
        val hardware = BgHardware()
        val oam = OamBuffer()
        val layers = SpriteLayers()
        val sram = CartSram().also { it.copyIn(initialSram) }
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
            setNextGameActionId = {},
            writeGameSave = {},
            newKeys = { keys.newKeys },
            playSoundEffect = { sounds += it },
        )
        val result = SaveMenuAssembly.assemble(deps)
        val wiring = SaveMenuAssembly.wireNewGame(
            result, deps, NewGameRam(playSt, Fe8EventFlags.create(), ByteArray(200)), keys,
        )
        val parent = engine.start(
            ProcScript("gProc_GameControl", listOf(block())) { Any() },
            3,
        )
        var menuProc: Proc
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
            assertEquals(
                listOf(want.u8(0x37), want.u8(0x38), want.u8(0x39)),
                state.slots.chapterIdx.toList(),
                "$label chapter_idx f$capStep",
            )
            assertEquals(want.u8(0x3F), state.susSlotCur, "$label sus_slot_cur f$capStep")
            assertEquals(want.u8(0x40), state.ctrlTimer, "$label ctrl_timer f$capStep")
            assertEquals(want.u16(0x42), state.mainSelBitfile, "$label main_sel_bitfile f$capStep")
            assertEquals(want.u16(0x44), state.bookmarkAngleScale, "$label unk_44 f$capStep")
        }

        fun sramBytes(): ByteArray = ByteArray(L.SRAM_SIZE).also { sram.copyOut(it) }

        fun assertSubBoxMatches(frame: String, what: String) {
            val ew = run.region(frame, "ewram")
            val tm = hardware.mapBuffer(1)
            for (row in 17..18) {
                for (col in 7 until 7 + 12) {
                    val i = row * 32 + col
                    assertEquals(
                        u16(ew, BG1_TILEMAP - EWRAM + i * 2),
                        tm[i].toInt() and 0xFFFF,
                        "$what BG1 [$row][$col]",
                    )
                }
            }
            assertArrayEquals(
                run.region(frame, "vram").copyOfRange(SUBBOX_VRAM, SUBBOX_VRAM + SUBBOX_VRAM_SIZE),
                hardware.vram.copyOfRange(SUBBOX_VRAM, SUBBOX_VRAM + SUBBOX_VRAM_SIZE),
                "$what sub-box text VRAM",
            )
        }
    }

    /**
     * Compares [got] SRAM against [want] at a capture checkpoint:
     * - For [validCopiedSlots], every byte of both the block payload and its `SaveBlockInfo`
     *   matches except byte `0x07` (the C struct padding byte, uninitialized stack in capture).
     * - For [invalidatedSlots], `magic16 == 0`, `kind == 0xFF`, `offset == 0`, `size == 0`, and
     *   `checksum32` has `low16 == high16` (1-halfword `Checksum32` of size-0 block); `magic32` and
     *   padding byte `0x07` (uninitialized C stack) are excluded.
     */
    private fun assertSramMatches(
        want: ByteArray,
        got: ByteArray,
        validCopiedSlots: IntArray = intArrayOf(),
        invalidatedSlots: IntArray = intArrayOf(),
        label: String,
    ) {
        val masked = BooleanArray(L.SRAM_SIZE)
        for (slot in validCopiedSlots) {
            masked[L.blockInfoOffset(slot) + L.INFO_KIND + 1] = true
        }
        for (slot in invalidatedSlots) {
            val o = L.blockInfoOffset(slot)
            assertEquals(0, u16(got, o + L.INFO_MAGIC16), "$label slot $slot magic16")
            assertEquals(0xFF, got[o + L.INFO_KIND].toInt() and 0xFF, "$label slot $slot kind")
            assertEquals(0, u16(got, o + L.INFO_OFFSET), "$label slot $slot offset")
            assertEquals(0, u16(got, o + L.INFO_SIZE), "$label slot $slot size")
            val sum32 = u32(got, o + L.INFO_CHECKSUM32)
            assertEquals(
                sum32 and 0xFFFF,
                (sum32 ushr 16) and 0xFFFF,
                "$label slot $slot checksum32 shape",
            )
            for (k in L.INFO_MAGIC32 until L.INFO_MAGIC16) masked[o + k] = true
            masked[o + L.INFO_KIND + 1] = true
            for (k in L.INFO_CHECKSUM32 until L.BLOCK_INFO_SIZE) masked[o + k] = true
        }
        val diffs = got.indices.filter { !masked[it] && got[it] != want[it] }
        assertTrue(
            diffs.isEmpty(),
            "$label SRAM differs at " + diffs.take(20).joinToString { "0x%X".format(it) },
        )
    }

    @Test
    @VerifiesPort(
        "CopyGameSave",
        "InvalidateGameSave",
        "SaveMenu_SaveSlotSelectLoop",
        "ExecSaveMenuMiscOption",
        "SaveMenuDrawSubSelBox",
        "SaveMenuDrawSubSelBoxExt",
        "SaveMenuWaitSlotBoxScrolling",
        "SameMenu_CtrlLoop",
        "SaveMenuTryMoveSaveSlotCursor",
        "SaveMenuModifySaveSlot",
        "SaveMenuInitSaveSlotData",
        "InitSaveMenuChoice",
        "SaveMenuScrollBackToMain",
    )
    fun `copy slot 0 to 2, 0x30 back to main, erase subbox and RIGHT, cancel, confirm match ram_trace_title_copy_erase`() {
        assumeTrue(available(), "reference data / ROM / decomp nm file")
        val run = ref.run(COPY_ERASE_RUN)
        assumeTrue(run.hasWatch("procs") && run.hasSram, "$COPY_ERASE_RUN lacks watch or SRAM")
        val rig = AssembledMenuRig(run, run.sram("s00960"))

        // Settled at PL_MAIN_LOOP (f957): slots 0 & 1 valid, slot 2 empty, mopt = 0x3E, nopt = 5.
        rig.runUntil { rig.state.jumpLabel == SaveMenuNewGame.PL_MAIN_LOOP && rig.menuProc.scrCur == 15 }
        rig.assertSaveMenuMatches(957, "settled main")

        // DOWN -> Copy Data -> A -> scroll 14 frames -> PL_SAVE_SLOT_SEL.
        rig.step(DPAD_DOWN)
        rig.assertSaveMenuMatches(965, "main DOWN to Copy")
        rig.step(A_BUTTON)
        rig.step(0)
        rig.assertSaveMenuMatches(982, "Copy scroll frame 1")
        for (k in 2..14) {
            rig.step(0)
            rig.assertSaveMenuMatches(981 + k, "Copy scroll frame $k")
        }
        rig.step(0)
        rig.step(0)
        rig.assertSaveMenuMatches(997, "Copy slot select")

        // DOWN (slot 1 -> 0) -> A (pick source 0 -> cursorSlot=0, susSlot=2) -> A (CopyGameSave(0, 2)).
        rig.step(DPAD_DOWN)
        rig.assertSaveMenuMatches(1010, "Copy source DOWN 1->0")
        rig.step(A_BUTTON)
        rig.assertSaveMenuMatches(1025, "Copy source picked cursor=0 sus=2")

        rig.step(A_BUTTON)
        rig.assertSaveMenuMatches(1045, "CopyGameSave(0, 2) jumped to PL_SLOT_SELECTED")
        rig.step(0)
        rig.assertSaveMenuMatches(1046, "Copy flip SaveMenuRegisterSlotSelected")
        rig.step(0)
        rig.assertSaveMenuMatches(1047, "Copy flip sleep before repeat")

        // Capture f1055 is scrollCnt=8 before lag; f1059 shows scrollCnt=9 and chapterIdx[2] = 87 after refresh.
        for (k in 1..8) {
            rig.step(0)
            rig.assertSaveMenuMatches(1047 + k, "Copy flip frame $k")
        }
        rig.step(0)
        rig.assertSaveMenuMatches(1059, "Copy flip scrollCnt=8 refreshed slot 2")
        for (k in 10..32) {
            rig.step(0)
            rig.assertSaveMenuMatches(1050 + k, "Copy flip frame $k")
        }
        // Frame 33 is capture f1086 (scrollCnt=33 after InitSaveMenuChoice removed COPY -> mopt=0x2A).
        rig.step(0)
        rig.assertSaveMenuMatches(1086, "Copy flip scrollCnt=0x20 mopt=0x2A")
        for (k in 34..48) {
            rig.step(0)
            rig.assertSaveMenuMatches(1054 + k, "Copy flip frame $k")
        }
        // Frame 49 (scrollCnt == 0x30): COPY no longer in mainOptions -> resets and jumps to PL_BACK_TO_MAIN.
        rig.sounds.clear()
        rig.step(0)
        rig.assertSaveMenuMatches(1103, "Copy flip scrollCnt=0x30 goto PL_BACK_TO_MAIN")
        assertTrue(SONG_CANCEL in rig.sounds, "SONG_SE_SYS_WINDOW_CANSEL1 at scrollCnt=0x30")
        for (k in 1..14) {
            rig.step(0)
            rig.assertSaveMenuMatches(1103 + k, "Copy back to main frame $k")
        }
        rig.step(0)
        rig.assertSaveMenuMatches(1119, "returned to PL_MAIN_LOOP after Copy")

        // Verify SRAM byte-for-byte after CopyGameSave(0, 2) and slot 2 title OBJ VRAM at f01125.
        assertSramMatches(
            run.sram("s01125"),
            rig.sramBytes(),
            validCopiedSlots = intArrayOf(2),
            label = "after CopyGameSave(0, 2) s01125",
        )
        val f1125Vram = run.region("f01125", "vram")
        assertArrayEquals(
            f1125Vram.copyOfRange(TITLE_GFX_2, TITLE_GFX_2 + TITLE_GFX_SLOT_BYTES),
            rig.hardware.vram.copyOfRange(TITLE_GFX_2, TITLE_GFX_2 + TITLE_GFX_SLOT_BYTES),
            "slot 2 title OBJ VRAM after CopyGameSave(0, 2) f01125",
        )

        // DOWN (0 -> 1 = Erase Data) -> A -> scroll 14 frames -> PL_SAVE_SLOT_SEL.
        rig.step(DPAD_DOWN)
        rig.assertSaveMenuMatches(1130, "main DOWN to Erase")
        rig.step(A_BUTTON)
        rig.step(0)
        rig.assertSaveMenuMatches(1147, "Erase scroll frame 1")
        for (k in 2..14) {
            rig.step(0)
            rig.assertSaveMenuMatches(1146 + k, "Erase scroll frame $k")
        }
        rig.step(0)
        rig.step(0)
        rig.assertSaveMenuMatches(1162, "Erase slot select")

        // DOWN (slot 1 -> 2), A (open Erase confirm sub-box), A (Cancel), A (reopen), LEFT, RIGHT, LEFT.
        rig.step(DPAD_DOWN)
        rig.assertSaveMenuMatches(1170, "Erase DOWN 1->2")
        rig.step(A_BUTTON)
        rig.assertSaveMenuMatches(1185, "Erase open confirm sub-box")
        rig.assertSubBoxMatches("f01195", "Erase sub-box open f01195")

        rig.sounds.clear()
        rig.step(A_BUTTON) // Cancel at cursorConfig == 2
        rig.assertSaveMenuMatches(1200, "Erase confirm cancel")
        assertTrue(SONG_CANCEL in rig.sounds, "SONG_SE_SYS_WINDOW_CANSEL1 on Erase cancel")

        rig.step(A_BUTTON) // Reopen
        rig.assertSaveMenuMatches(1215, "Erase reopen confirm sub-box")
        rig.step(DPAD_LEFT)
        rig.assertSaveMenuMatches(1230, "Erase sub-box LEFT 2->1")
        rig.sounds.clear()
        rig.step(DPAD_RIGHT)
        rig.assertSaveMenuMatches(1245, "Erase sub-box RIGHT 1->2")
        assertTrue(SONG_CURSOR_LR in rig.sounds, "SONG_SE_SYS_CURSOR_LR1 on RIGHT")
        rig.step(DPAD_LEFT)
        rig.assertSaveMenuMatches(1260, "Erase sub-box LEFT 2->1 again")
        rig.assertSubBoxMatches("f01270", "Erase sub-box f01270")

        // Confirm Erase on slot 2 -> InvalidateGameSave(2) -> flip -> slot 0 selected.
        rig.sounds.clear()
        rig.step(A_BUTTON)
        rig.assertSaveMenuMatches(1275, "Erase confirm InvalidateGameSave(2)")
        assertTrue(SONG_SELECT in rig.sounds, "SONG_SE_SYS_WINDOW_SELECT1 on Erase confirm")
        rig.step(0)
        rig.assertSaveMenuMatches(1276, "Erase flip SaveMenuRegisterSlotSelected")
        rig.step(0)
        rig.assertSaveMenuMatches(1277, "Erase flip sleep before repeat")

        for (k in 1..8) {
            rig.step(0)
            rig.assertSaveMenuMatches(1277 + k, "Erase flip frame $k")
        }
        rig.step(0)
        rig.assertSaveMenuMatches(1286, "Erase flip scrollCnt=8 cleared chapterIdx[2]")
        for (k in 10..32) {
            rig.step(0)
            rig.assertSaveMenuMatches(1277 + k, "Erase flip frame $k")
        }
        rig.step(0)
        rig.assertSaveMenuMatches(1314, "Erase flip scrollCnt=0x20 modifySaveSlot(2, true, 1) -> 0")
        rig.step(0)
        rig.assertSaveMenuMatches(1315, "Erase flip SaveMenuSlotSelDrawSprite")
        rig.step(0)
        rig.assertSaveMenuMatches(1316, "Erase flip settled at PL_SAVE_SLOT_SEL")

        // Verify SRAM matches s01345 (slot 2 descriptor invalidated, payload & slots 0/1 intact).
        assertSramMatches(
            run.sram("s01345"),
            rig.sramBytes(),
            invalidatedSlots = intArrayOf(2),
            label = "after InvalidateGameSave(2) s01345",
        )
    }

    @Test
    @VerifiesPort(
        "CopyGameSave",
        "InvalidateGameSave",
        "InvalidateSuspendSave",
        "SaveMenu_SaveSlotSelectLoop",
        "ExecSaveMenuMiscOption",
        "SaveMenuWaitSlotBoxScrolling",
        "SameMenu_CtrlLoop",
        "SaveMenuTryMoveSaveSlotCursor",
        "SaveMenuModifySaveSlot",
        "SaveMenuInitSaveSlotData",
        "InitSaveMenuChoice",
        "SaveMenuScrollBackToMain",
    )
    fun `copy slot 0 to 1 with cursorSlot restore, erase slot 0 invalidating suspend, and erase last slot 0x30 back to main match ram_trace_title_erase_suspend`() {
        assumeTrue(available(), "reference data / ROM / decomp nm file")
        val run = ref.run(ERASE_SUSPEND_RUN)
        assumeTrue(run.hasWatch("procs") && run.hasSram, "$ERASE_SUSPEND_RUN lacks watch or SRAM")
        val rig = AssembledMenuRig(run, run.sram("s00960"))

        // Settled at PL_MAIN_LOOP (f958): slot 0 valid + suspend in slot 0, mopt = 0x3F, nopt = 6.
        rig.runUntil { rig.state.jumpLabel == SaveMenuNewGame.PL_MAIN_LOOP && rig.menuProc.scrCur == 15 }
        rig.assertSaveMenuMatches(958, "settled main with suspend")

        // DOWN, DOWN -> Copy Data -> A -> scroll 14 frames -> PL_SAVE_SLOT_SEL.
        rig.step(DPAD_DOWN)
        rig.assertSaveMenuMatches(965, "main DOWN 0->1")
        rig.step(DPAD_DOWN)
        rig.assertSaveMenuMatches(977, "main DOWN 1->2 (Copy)")
        rig.step(A_BUTTON)
        rig.step(0)
        rig.assertSaveMenuMatches(991, "Copy scroll frame 1")
        for (k in 2..14) {
            rig.step(0)
            rig.assertSaveMenuMatches(990 + k, "Copy scroll frame $k")
        }
        rig.step(0)
        rig.step(0)
        rig.assertSaveMenuMatches(1006, "Copy slot select")

        // A (pick source slot 0 -> cursorSlot=0, susSlot=1) -> A (CopyGameSave(0, 1)).
        rig.step(A_BUTTON)
        rig.assertSaveMenuMatches(1015, "Copy source picked cursor=0 sus=1")
        rig.step(A_BUTTON)
        rig.assertSaveMenuMatches(1033, "CopyGameSave(0, 1) jumped to PL_SLOT_SELECTED")
        rig.step(0)
        rig.assertSaveMenuMatches(1035, "Copy flip SaveMenuRegisterSlotSelected")
        rig.step(0)
        rig.assertSaveMenuMatches(1036, "Copy flip sleep before repeat")

        for (k in 1..8) {
            rig.step(0)
            rig.assertSaveMenuMatches(1036 + k, "Copy flip frame $k")
        }
        // Capture f1046..1051 lagged on chapter title DMA; f1052 has scrollCnt=9 with slot 1 refreshed.
        rig.step(0)
        rig.assertSaveMenuMatches(1052, "Copy flip scrollCnt=8 slot 1 refreshed, suspend kept")
        for (k in 10..32) {
            rig.step(0)
            rig.assertSaveMenuMatches(1043 + k, "Copy flip frame $k")
        }
        // Frame 33 is scrollCnt=33 -> cursorSlot (0) restored to susSlot, cursorSlot = 0xFF.
        rig.step(0)
        rig.assertSaveMenuMatches(1081, "Copy flip scrollCnt=0x20 restored cursorSlot=0")
        rig.step(0)
        rig.assertSaveMenuMatches(1082, "Copy flip SaveMenuSlotSelDrawSprite")
        rig.step(0)
        rig.assertSaveMenuMatches(1083, "Copy flip back at PL_SAVE_SLOT_SEL")

        // Verify SRAM after CopyGameSave(0, 1) matches s01090 (slot 1 copied, suspend intact).
        assertSramMatches(
            run.sram("s01090"),
            rig.sramBytes(),
            validCopiedSlots = intArrayOf(1),
            label = "after CopyGameSave(0, 1) s01090",
        )

        // B -> back to main -> DOWN (Copy -> Erase) -> A -> slot select.
        rig.step(B_BUTTON)
        rig.assertSaveMenuMatches(1095, "B goto PL_BACK_TO_MAIN")
        for (k in 1..14) {
            rig.step(0)
            rig.assertSaveMenuMatches(1095 + k, "scroll back frame $k")
        }
        rig.step(0)
        rig.assertSaveMenuMatches(1111, "returned to PL_MAIN_LOOP")

        rig.step(DPAD_DOWN)
        rig.assertSaveMenuMatches(1120, "main DOWN 2->3 (Erase)")
        rig.step(A_BUTTON)
        rig.step(0)
        rig.assertSaveMenuMatches(1137, "Erase scroll frame 1")
        for (k in 2..14) {
            rig.step(0)
            rig.assertSaveMenuMatches(1136 + k, "Erase scroll frame $k")
        }
        rig.step(0)
        rig.step(0)
        rig.assertSaveMenuMatches(1152, "Erase slot select")

        // A -> LEFT -> A on slot 0 (which holds the active suspend save!): InvalidateGameSave(0)
        // triggers nested InvalidateSuspendSave(3).
        rig.step(A_BUTTON)
        rig.assertSaveMenuMatches(1162, "Erase slot 0 open sub-box")
        rig.step(DPAD_LEFT)
        rig.assertSaveMenuMatches(1176, "Erase slot 0 LEFT 2->1")
        rig.step(A_BUTTON)
        rig.assertSaveMenuMatches(1193, "Erase slot 0 InvalidateGameSave(0) + InvalidateSuspendSave(3)")
        rig.step(0)
        rig.assertSaveMenuMatches(1195, "Erase slot 0 flip SaveMenuRegisterSlotSelected")
        rig.step(0)
        rig.assertSaveMenuMatches(1196, "Erase slot 0 flip sleep before repeat")

        // Frames 1..8 (f1197..1204), then frame 9 (f1205) runs scrollCnt=8 (unk44=0xF0) + SaveDrawEffects (0xE0)!
        for (k in 1..8) {
            rig.step(0)
            rig.assertSaveMenuMatches(1196 + k, "Erase slot 0 flip frame $k")
        }
        for (k in 9..32) {
            rig.step(0)
            rig.assertSaveMenuMatches(1196 + k, "Erase slot 0 flip frame $k (bookmark spin-off)")
        }
        rig.step(0)
        rig.assertSaveMenuMatches(1233, "Erase slot 0 flip scrollCnt=0x20 modifySaveSlot(0, true, 1) -> 1")
        rig.step(0)
        rig.assertSaveMenuMatches(1235, "Erase slot 0 flip SaveMenuSlotSelDrawSprite")
        rig.step(0)
        rig.assertSaveMenuMatches(1236, "Erase slot 0 flip settled at PL_SAVE_SLOT_SEL")

        // Verify SRAM matches s01250 (slot 0 AND suspend descriptors 3 & 4 invalidated).
        assertSramMatches(
            run.sram("s01250"),
            rig.sramBytes(),
            invalidatedSlots = intArrayOf(0, L.SAVE_ID_SUSPEND, L.SAVE_ID_SUSPEND_ALT),
            label = "after InvalidateGameSave(0) s01250",
        )

        // A -> LEFT -> A on slot 1 (last valid slot!): InvalidateGameSave(1) -> mopt=0x30 -> scrollCnt=0x30 back to main.
        rig.step(A_BUTTON)
        rig.assertSaveMenuMatches(1255, "Erase slot 1 open sub-box")
        rig.step(DPAD_LEFT)
        rig.assertSaveMenuMatches(1269, "Erase slot 1 LEFT 2->1")
        rig.step(A_BUTTON)
        rig.assertSaveMenuMatches(1283, "Erase slot 1 InvalidateGameSave(1)")
        rig.step(0)
        rig.assertSaveMenuMatches(1284, "Erase slot 1 flip SaveMenuRegisterSlotSelected")
        rig.step(0)
        rig.assertSaveMenuMatches(1285, "Erase slot 1 flip sleep before repeat")

        for (k in 1..32) {
            rig.step(0)
            rig.assertSaveMenuMatches(1285 + k, "Erase slot 1 flip frame $k")
        }
        rig.step(0)
        rig.assertSaveMenuMatches(1318, "Erase slot 1 flip scrollCnt=0x20 mopt=0x30")
        for (k in 34..48) {
            rig.step(0)
            rig.assertSaveMenuMatches(1285 + k, "Erase slot 1 flip frame $k")
        }
        rig.sounds.clear()
        rig.step(0)
        rig.assertSaveMenuMatches(1334, "Erase slot 1 flip scrollCnt=0x30 goto PL_BACK_TO_MAIN")
        assertTrue(SONG_CANCEL in rig.sounds, "SONG_SE_SYS_WINDOW_CANSEL1 at scrollCnt=0x30")
        for (k in 1..14) {
            rig.step(0)
            rig.assertSaveMenuMatches(1334 + k, "Erase slot 1 back to main frame $k")
        }
        rig.step(0)
        rig.assertSaveMenuMatches(1350, "returned to PL_MAIN_LOOP with mopt=0x30")

        // Verify SRAM matches s01380 (slot 1 also invalidated, all game slots empty).
        assertSramMatches(
            run.sram("s01380"),
            rig.sramBytes(),
            invalidatedSlots = intArrayOf(0, 1, L.SAVE_ID_SUSPEND, L.SAVE_ID_SUSPEND_ALT),
            label = "after InvalidateGameSave(1) s01380",
        )
    }

    @Test
    @VerifiesPort(
        "CopyGameSave",
        "InvalidateGameSave",
        "InvalidateSuspendSave",
        "SaveMenu_SaveSlotSelectLoop",
        "ExecSaveMenuMiscOption",
        "SaveMenuWaitSlotBoxScrolling",
    )
    fun `live Fe8Boot Copy and Erase round-trip persists across reboots on MemoryStorage`() {
        assumeTrue(available(), "reference data / ROM / decomp nm file")
        val run = ref.run(ERASE_SUSPEND_RUN)
        assumeTrue(run.hasSram, "$ERASE_SUSPEND_RUN lacks SRAM")
        val storage = MemoryStorage(run.sram("s00960"))

        fun bootToMainMenu(s: MemoryStorage, initialInputs: IntArray): Pair<Fe8Boot, KeyFeed> {
            val feed = KeyFeed()
            val boot = Fe8Boot(
                RomView.ofRom(romBytes()),
                feed.source,
                RngService(),
                saveStorage = s,
                realTitleMenu = true,
            )
            var frame = 0
            while (frame < 1500 && boot.engine.procs.none { it.script?.name == "ProcScr_SaveMenu" }) {
                val mask = if (frame < initialInputs.size) initialInputs[frame] else 0
                feed.step(boot, mask)
                frame++
            }
            var guard = 0
            while (guard++ < 120) {
                val menu = boot.engine.procs.firstOrNull { it.script?.name == "ProcScr_SaveMenu" }
                if (menu != null && (menu.state as SaveMenuState).jumpLabel == SaveMenuNewGame.PL_MAIN_LOOP &&
                    menu.scrCur == 15
                ) {
                    break
                }
                feed.step(boot, 0)
            }
            return boot to feed
        }

        fun menuProc(boot: Fe8Boot) =
            boot.engine.procs.first { it.script?.name == "ProcScr_SaveMenu" }
        fun menuState(boot: Fe8Boot) = menuProc(boot).state as SaveMenuState
        fun press(boot: Fe8Boot, feed: KeyFeed, key: Int) {
            feed.step(boot, key)
            feed.step(boot, 0)
        }

        // Boot 1: Copy slot 0 -> slot 1, verifying afterWrite() flushes to MemoryStorage.
        val (boot1, feed1) = bootToMainMenu(storage, run.inputs)
        val flushesBeforeCopy = storage.flushes
        assertEquals(0x3F, menuState(boot1).mainOptions, "Boot 1 initial mopt = 0x3F")
        press(boot1, feed1, DPAD_DOWN)
        press(boot1, feed1, DPAD_DOWN) // Copy Data
        press(boot1, feed1, A_BUTTON)
        repeat(20) { feed1.step(boot1, 0) }
        assertEquals(SaveMenuNewGame.PL_SAVE_SLOT_SEL, menuState(boot1).jumpLabel)
        press(boot1, feed1, A_BUTTON) // pick source 0 -> susSlot = 1
        assertEquals(0, menuState(boot1).cursorSlot)
        assertEquals(1, menuState(boot1).susSlot)
        press(boot1, feed1, A_BUTTON) // execute CopyGameSave(0, 1)
        assertEquals(flushesBeforeCopy + 1, storage.flushes, "Copy flushed SRAM to storage")
        repeat(45) { feed1.step(boot1, 0) }
        assertEquals(SaveMenuNewGame.PL_SAVE_SLOT_SEL, menuState(boot1).jumpLabel)
        assertEquals(0, menuState(boot1).susSlot, "Copy restored susSlot = 0")
        assertEquals(0xFF, menuState(boot1).cursorSlot)
        assertTrue(boot1.saveLib.isSaveValid(0))
        assertTrue(boot1.saveLib.isSaveValid(1))
        assertTrue(boot1.saveLib.isValidSuspendSave(L.SAVE_ID_SUSPEND))

        // Boot 2 (separate copy of storage): verify both slots valid & Restart Chapter works on slot 1.
        val restartStorage = MemoryStorage(storage.bytes.copyOf())
        val (boot2, feed2) = bootToMainMenu(restartStorage, run.inputs)
        val state2 = menuState(boot2)
        assertEquals(0x3F, state2.mainOptions, "Boot 2 mopt = 0x3F after reboot")
        assertEquals(0, state2.susSlotCur, "Boot 2 suspend preserved")
        assertTrue(state2.slots.chapterIdx[0] != 0xFF, "slot 0 valid on reboot")
        assertTrue(state2.slots.chapterIdx[1] != 0xFF, "copied slot 1 valid on reboot")
        press(boot2, feed2, DPAD_DOWN) // Restart Chapter
        press(boot2, feed2, A_BUTTON)
        repeat(20) { feed2.step(boot2, 0) }
        press(boot2, feed2, DPAD_DOWN) // move to copied slot 1
        assertEquals(1, menuState(boot2).susSlot)
        press(boot2, feed2, A_BUTTON) // open confirm sub-box (suspend present)
        press(boot2, feed2, DPAD_LEFT) // YES
        press(boot2, feed2, A_BUTTON) // launch Restart Chapter on copied slot 1
        var guard = 0
        while (guard++ < 200 && boot2.engine.procs.none { it.script?.name == "gProc_BMapMain" }) {
            feed2.step(boot2, 0)
        }
        val controlState2 =
            boot2.engine.find(boot2.control.script)?.state as GameControl.State
        assertEquals(2, controlState2.nextAction, "Restart Chapter nextAction (slot 1 + 1)")
        assertEquals(1, boot2.control.playSt.chapterIndex, "Restart Chapter loaded slot 1 chapter")
        assertTrue(
            boot2.engine.procs.any { it.script?.name == "gProc_BMapMain" },
            "BMapMain started on copied slot 1",
        )

        // Boot 3 (original storage): Erase slot 1 (non-matching suspend -> suspend kept!), then
        // erase slot 0 (matching suspend -> suspend invalidated, mopt -> 0x30, slide back to main).
        val (boot3, feed3) = bootToMainMenu(storage, run.inputs)
        val flushesBeforeErase = storage.flushes
        press(boot3, feed3, DPAD_DOWN)
        press(boot3, feed3, DPAD_DOWN)
        press(boot3, feed3, DPAD_DOWN) // Erase Data
        press(boot3, feed3, A_BUTTON)
        repeat(20) { feed3.step(boot3, 0) }
        press(boot3, feed3, DPAD_DOWN) // move to slot 1
        assertEquals(1, menuState(boot3).susSlot)
        press(boot3, feed3, A_BUTTON) // open confirm
        press(boot3, feed3, DPAD_LEFT)
        press(boot3, feed3, A_BUTTON) // erase slot 1
        assertEquals(flushesBeforeErase + 1, storage.flushes, "Erase slot 1 flushed SRAM")
        repeat(45) { feed3.step(boot3, 0) }
        assertFalse(boot3.saveLib.isSaveValid(1), "slot 1 erased")
        assertTrue(boot3.saveLib.isSaveValid(0), "slot 0 kept")
        assertTrue(
            boot3.saveLib.isValidSuspendSave(L.SAVE_ID_SUSPEND),
            "suspend on slot 0 kept when slot 1 erased",
        )
        assertEquals(0, menuState(boot3).susSlotCur)

        // Now erase slot 0 (which owns the active suspend save).
        assertEquals(0, menuState(boot3).susSlot)
        press(boot3, feed3, A_BUTTON)
        press(boot3, feed3, DPAD_LEFT)
        press(boot3, feed3, A_BUTTON)
        assertEquals(flushesBeforeErase + 2, storage.flushes, "Erase slot 0 flushed SRAM")
        repeat(75) { feed3.step(boot3, 0) }
        assertEquals(SaveMenuNewGame.PL_MAIN_LOOP, menuState(boot3).jumpLabel, "returned to main after last erase")
        assertEquals(0x30, menuState(boot3).mainOptions, "mopt = 0x30 (New Game + Extras only)")
        assertEquals(0xFF, menuState(boot3).susSlotCur, "suspend bookmark cleared")
        assertFalse(boot3.saveLib.isSaveValid(0), "slot 0 erased")
        assertFalse(boot3.saveLib.isValidSuspendSave(L.SAVE_ID_SUSPEND), "matching suspend invalidated")

        // Boot 4: Reboot on storage and confirm empty-save state persisted.
        val (boot4, _) = bootToMainMenu(storage, run.inputs)
        val state4 = menuState(boot4)
        assertEquals(0x30, state4.mainOptions, "Boot 4 mopt = 0x30 after reboot")
        assertEquals(2, state4.mainOptionCount, "Boot 4 New Game + Extras only")
        assertEquals(0xFF, state4.susSlotCur)
        assertEquals(listOf(0xFF, 0xFF, 0xFF), state4.slots.chapterIdx.toList())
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
        const val COPY_ERASE_RUN = "ram_trace_title_copy_erase"
        const val ERASE_SUSPEND_RUN = "ram_trace_title_erase_suspend"
        const val EWRAM = 0x02000000
        const val VRAM_BASE = 0x06000000
        const val BG1_TILEMAP = 0x020234A8
        const val SUBBOX_VRAM = 0x1000
        const val SUBBOX_VRAM_SIZE = 0x280
        const val TITLE_GFX_0 = 0x16800
        const val TITLE_GFX_SLOT_BYTES = 0x800
        const val TITLE_GFX_2 = TITLE_GFX_0 + 2 * TITLE_GFX_SLOT_BYTES

        const val A_BUTTON = 1 shl 0
        const val B_BUTTON = 1 shl 1
        const val DPAD_RIGHT = 1 shl 4
        const val DPAD_LEFT = 1 shl 5
        const val DPAD_DOWN = 1 shl 7

        const val SONG_CURSOR_LR = 0x67
        const val SONG_SELECT = 0x6A
        const val SONG_CANCEL = 0x6B

        val PROC_TREE_ORDER = intArrayOf(1, 2, 3, 5, 4, 0)

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
        fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)
    }
}
