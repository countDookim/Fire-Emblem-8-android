package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.PLAY_FLAG_HARD
import fe8.game.save.BmSaveLib
import fe8.game.save.Fe8SramLayout
import fe8.game.savemenu.DifficultyMenuSpritesState
import fe8.game.savemenu.DifficultyMenuState
import fe8.game.savemenu.PostSaveMenu
import fe8.game.savemenu.SaveMenuNewGame
import fe8.game.savemenu.SaveMenuState
import gba.core.sram.SaveStorage
import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.proc.Proc
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * `PC-9` WIRE: live [Fe8Boot] (`realTitleMenu = true`, whole ROM, persistent [SaveStorage])
 * driven by the real `inputs.bin` traces of `ram_trace_difficulty_nav`, `ram_trace_newgame`,
 * `ram_trace_difficulty_hard`, and `ram_trace_difficulty_overwrite`, plus steady-frame 0 B/frame
 * [AllocationMeter] checks in difficulty select and post-difficulty slot select.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(600)
class NewGameBootWireTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val romFile = File(assets, "baserom.gba")
    private var cachedRomBytes: ByteArray? = null

    private fun romBytes(): ByteArray =
        cachedRomBytes ?: romFile.readBytes().also { cachedRomBytes = it }

    private fun available() = ref.available && romFile.isFile &&
        ProcArrayDump.romNames().isNotEmpty()

    private class MemoryStorage(initial: ByteArray? = null) : SaveStorage {
        val bytes = ByteArray(Fe8SramLayout.SRAM_SIZE)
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

    private class Session(
        val boot: Fe8Boot,
        val run: ReferenceData.Run,
        val storage: MemoryStorage,
        val fadeInCaptureFrame: Int,
    ) {
        var frame = 0
        var shift = 0
        var aligned = false
        var keys: Any = 0
        val keyBoxes = HashMap<Int, Any>()
    }

    private fun start(
        runName: String,
        fadeInCaptureFrame: Int,
        initialSram: ByteArray? = null,
    ): Session {
        val run = ref.run(runName)
        val storage = MemoryStorage(initialSram)
        lateinit var session: Session
        val source: () -> Any = { session.keys }
        @Suppress("UNCHECKED_CAST")
        val boot = Fe8Boot(
            RomView.ofRom(romBytes()),
            source as () -> Int,
            RngService().apply { seedLikeBoot() },
            saveStorage = storage,
            realTitleMenu = true,
        )
        session = Session(boot, run, storage, fadeInCaptureFrame)
        return session
    }

    private fun step(s: Session, rawOverride: Int? = null) {
        val cap = s.frame + 1 + s.shift
        val raw = rawOverride ?: if (cap - 1 < s.run.inputs.size) s.run.inputs[cap - 1] else 0
        s.keys = s.keyBoxes.getOrPut(raw) { raw }
        s.boot.frame()
        s.frame++
        if (!s.aligned && s.boot.engine.procs.any { it.script?.name == "ProcScr_BmFadeIN" }) {
            s.aligned = true
            s.shift = s.fadeInCaptureFrame - s.frame
        }
    }

    private fun live(boot: Fe8Boot): List<String> =
        boot.engine.procs.mapNotNull { it.script?.name }

    private fun saveMenu(boot: Fe8Boot): Proc? =
        boot.engine.procs.firstOrNull { it.script?.name == "ProcScr_SaveMenu" }

    private fun diffProc(boot: Fe8Boot): Proc? =
        boot.engine.procs.firstOrNull { it.script?.name == "ProcScr_NewGameDifficultySelect" }

    private fun runToCap(s: Session, cap: Int, limit: Int = 6000) {
        var guard = 0
        while (s.frame + s.shift < cap && guard++ < limit) step(s)
        assertEquals(cap, s.frame + s.shift, "reached capture frame $cap")
    }

    private fun sramOf(boot: Fe8Boot): ByteArray =
        ByteArray(Fe8SramLayout.SRAM_SIZE).also { boot.sram.copyOut(it) }

    private fun assertSlot0FullSramMatches(wantSram: ByteArray, gotSram: ByteArray, tag: String) {
        val g0 = Fe8SramLayout.GAME0_OFFSET
        val soundEnd = Fe8SramLayout.SOUND_ROOM_OFFSET + Fe8SramLayout.SOUND_ROOM_SIZE
        val maskedRanges = listOf(
            // Uninit C stack words in SaveBlockInfo[0].checksum32 and SaveBlockInfo[3..4].
            0x70 until 0x74,
            0x94 until 0x98,
            0xA0 until 0xA8,
            0xB0 until 0xB4,
            // Uninit C stack supply padding byte inside slot 0.
            (g0 + SUPPLY_PAD_OFFSET) until (g0 + SUPPLY_PAD_OFFSET + 1),
            // UnlockSoundRoomSong during opanim/title is not wired in Fe8Boot.
            Fe8SramLayout.SOUND_ROOM_OFFSET until soundEnd,
        )
        for (i in wantSram.indices) {
            if (maskedRanges.any { i in it }) continue
            assertEquals(
                wantSram[i],
                gotSram[i],
                "$tag SRAM mismatch at 0x${i.toString(16)}",
            )
        }
    }

    private fun rebootAndReachPrologue(
        storage: MemoryStorage,
        expectedController: Int,
        expectedHard: Boolean,
        tag: String,
    ) {
        var keys = 0
        val boot = Fe8Boot(
            RomView.ofRom(romBytes()),
            { keys },
            RngService().apply { seedLikeBoot() },
            saveStorage = storage,
            realTitleMenu = true,
        )
        var guard = 0
        while (guard++ < 2500) {
            val menu = saveMenu(boot)
            val fadeIn = boot.engine.procs.any { it.script?.name == "ProcScr_BmFadeIN" }
            if (menu != null && !fadeIn && (menu.state as SaveMenuState).jumpLabel == SaveMenuNewGame.PL_MAIN_LOOP &&
                menu.idleCb != null
            ) {
                break
            }
            keys = if (guard % 8 in 2..3) KEY_A else 0
            boot.frame()
        }
        val menu = saveMenu(boot)
        assertNotNull(menu, "$tag reboot reached SaveMenu")
        val ms = menu!!.state as SaveMenuState
        assertEquals(
            PostSaveMenu.MAIN_MENU_OPTION_RESTART,
            ms.mainSelBitfile,
            "$tag reboot defaults to Restart Chapter on persisted slot 0",
        )
        assertEquals(0, ms.susSlot, "$tag reboot points to slot 0")
        assertTrue(boot.saveLib.isSaveValid(0), "$tag slot 0 valid on reboot")
        assertTrue(ms.slots.chapterIdx[0] != 0xFF, "$tag slot 0 chapterIdx loaded")

        // A -> slot select (label 5), then A -> Restart Chapter (slot 0), then A/START -> Prologue.
        keys = KEY_A
        boot.frame()
        keys = 0
        var wait = 0
        while (wait++ < 120 && !(ms.jumpLabel == SaveMenuNewGame.PL_SAVE_SLOT_SEL && menu.idleCb != null)) {
            boot.frame()
        }
        assertEquals(SaveMenuNewGame.PL_SAVE_SLOT_SEL, ms.jumpLabel, "$tag reboot slot select")

        keys = KEY_A
        boot.frame()
        keys = 0
        var ppGuard = 0
        while (ppGuard++ < 24000) {
            keys = if (ppGuard % 20 in 5..8) KEY_A else 0
            boot.frame()
            if (boot.engine.find(boot.playerPhaseScript) != null && !boot.eventEngine.eventEngineExists()) {
                break
            }
        }
        assertNotNull(boot.engine.find(boot.playerPhaseScript), "$tag reached Prologue PlayerPhase")
        assertEquals(0, boot.control.playSt.chapterIndex, "$tag chapterIndex 0")
        assertEquals(expectedController, boot.control.playSt.controller, "$tag controller")
        assertEquals(expectedHard, boot.control.playSt.chapterStateBits and PLAY_FLAG_HARD != 0, "$tag PLAY_FLAG_HARD")
        assertTrue(boot.units.getPhaseAbleUnitCount(0) > 0, "$tag blue units loaded")
    }

    @Test
    fun `Easy nav wraps, blocked A, unk2a wrap, B cancel, re-entry and reboot match ram_trace_difficulty_nav`() {
        assumeTrue(available(), "reference data / ROM / nm file")
        val s = start(RUN_NAV, EMPTY_SRAM_FADE_IN)

        // Advance into DifficultySelect loop (f1003 in capture).
        while (s.frame < 2000) {
            val d = diffProc(s.boot)
            if (d != null && d.scrCur == DIFF_LABEL_LOOP_CUR && !s.boot.engine.procs.any { it.script?.name == "ProcScr_BmFadeIN" }) {
                break
            }
            step(s)
        }
        val d1 = diffProc(s.boot)
        assertNotNull(d1, "DifficultySelect entered loop")
        val d1State = d1!!.state as DifficultyMenuState
        val sp1 = d1State.spritesProc!!.state as DifficultyMenuSpritesState
        assertEquals(0, d1State.currentSelection, "initial selection 0")

        // UP at f1010 -> wrap 0 -> 2; flags1 is active entering f1013 so A at f1013 is blocked
        // before DrawDifficultySprites_Loop finishes the 4-frame glide at the end of f1013.
        runToCap(s, 1010)
        assertEquals(2, d1State.currentSelection, "UP wraps 0 -> 2 at f1010")
        runToCap(s, 1012)
        assertTrue(sp1.flags1, "flags1 active entering f1013")
        runToCap(s, 1013)
        assertNotNull(diffProc(s.boot), "A at f1013 blocked during cursor glide")
        assertEquals(DIFF_LABEL_LOOP_CUR, d1.scrCur, "still in key loop at f1013")
        assertEquals(0, (saveMenu(s.boot)!!.state as SaveMenuState).difficulty, "difficulty unchanged after blocked A")

        // DOWN wraps 2 -> 0 (f1030), 0 -> 1 (f1050), 1 -> 2 (f1070); UP 2 -> 1 (f1090), 1 -> 0 (f1110).
        runToCap(s, 1030)
        assertEquals(0, d1State.currentSelection, "DOWN wraps 2 -> 0 at f1030")
        runToCap(s, 1050)
        assertEquals(1, d1State.currentSelection, "DOWN 0 -> 1 at f1050")
        runToCap(s, 1070)
        assertEquals(2, d1State.currentSelection, "DOWN 1 -> 2 at f1070")
        runToCap(s, 1090)
        assertEquals(1, d1State.currentSelection, "UP 2 -> 1 at f1090")
        runToCap(s, 1110)
        assertEquals(0, d1State.currentSelection, "UP 1 -> 0 at f1110")

        // Track unk_2a wrapping 255 -> 0 before B cancel at f1265.
        var saw255 = false
        var sawWrapTo0 = false
        var prevUnk2a = sp1.unk2a
        while (s.frame + s.shift < 1265) {
            step(s)
            val cur = sp1.unk2a
            if (cur == 255) saw255 = true
            if (prevUnk2a == 255 && cur == 0) sawWrapTo0 = true
            prevUnk2a = cur
        }
        assertTrue(saw255 && sawWrapTo0, "unk_2a wrapped 255 -> 0 (saw255=$saw255 wrap=$sawWrapTo0)")

        // f1265: B cancel sets difficulty = 3 and returns to PL_MAIN_LOOP with non-blank BG/palettes.
        assertEquals(3, (saveMenu(s.boot)!!.state as SaveMenuState).difficulty, "B cancel sets difficulty 3")
        while (s.frame + s.shift < 1318 && diffProc(s.boot) != null) step(s)
        assertTrue(diffProc(s.boot) == null, "DifficultySelect ended after B cancel")
        val menuProc = saveMenu(s.boot)!!
        var loopWait = 0
        while (loopWait++ < 60 && (
                menuProc.idleCb == null ||
                    s.boot.engine.procs.any { it.script?.name == "ProcScr_BmFadeIN" }
                )
        ) {
            step(s)
        }
        val sm = menuProc.state as SaveMenuState
        assertEquals(SaveMenuNewGame.PL_MAIN_LOOP, sm.jumpLabel, "returned to PL_MAIN_LOOP")
        assertNotNull(menuProc.idleCb, "SameMenu_CtrlLoop active after B cancel")
        val hw = s.boot.ui.env.hardware
        assertTrue(hw.palette.any { it.toInt() != 0 }, "palette non-blank after B cancel")
        assertTrue(hw.mapBuffer(3).any { it.toInt() != 0 }, "BG3 tilemap non-blank after B cancel")
        assertEquals(0x1F00, hw.lcd.dispcnt and 0x1F00, "layers enabled after B cancel")
        s.boot.render()
        assertTrue(s.boot.screen.pixels.any { it and 0xFFFFFF != 0 }, "rendered screen non-blank after B cancel")

        // Re-entry A (f1320) -> Easy A (f1370) -> slot 0 write (f1440).
        runToCap(s, 1450)
        assertTrue(s.storage.flushes >= 1, "SRAM flushed on slot 0 write")
        assertEquals(0, sm.difficulty, "Easy difficulty 0")
        assertEquals(0, s.boot.control.playSt.controller, "controller == 0 for Easy")
        assertEquals(0, s.boot.control.playSt.chapterStateBits and PLAY_FLAG_HARD, "PLAY_FLAG_HARD == 0")

        val gotSram = sramOf(s.boot)
        assertSlot0FullSramMatches(s.run.sram("s01443"), gotSram, "nav s01443")
        assertSlot0FullSramMatches(s.run.sram("s01525"), gotSram, "nav s01525")

        rebootAndReachPrologue(s.storage, expectedController = 0, expectedHard = false, tag = "Easy nav")
    }

    @Test
    fun `Normal new game write and reboot persist cleanly matching ram_trace_newgame`() {
        assumeTrue(available(), "reference data / ROM / nm file")
        val s = start(RUN_NORMAL, EMPTY_SRAM_FADE_IN)
        runToCap(s, 1145)
        val sm = saveMenu(s.boot)!!.state as SaveMenuState
        assertEquals(1, sm.difficulty, "Normal difficulty 1")
        assertTrue(s.storage.flushes >= 1, "SRAM flushed")
        assertEquals(1, s.boot.control.playSt.controller, "controller == 1 for Normal")
        assertEquals(0, s.boot.control.playSt.chapterStateBits and PLAY_FLAG_HARD, "PLAY_FLAG_HARD == 0")
        assertSlot0FullSramMatches(s.run.sram("s01132"), sramOf(s.boot), "newgame s01132")

        rebootAndReachPrologue(s.storage, expectedController = 1, expectedHard = false, tag = "Normal")
    }

    @Test
    fun `Hard UP wrap, START confirm, slot 0 write and reboot match ram_trace_difficulty_hard`() {
        assumeTrue(available(), "reference data / ROM / nm file")
        val s = start(RUN_HARD, EMPTY_SRAM_FADE_IN)
        runToCap(s, 1012)
        val d = diffProc(s.boot)!!
        assertEquals(2, (d.state as DifficultyMenuState).currentSelection, "UP wraps 0 -> 2 at f1010")
        runToCap(s, 1026)
        val sm = saveMenu(s.boot)!!.state as SaveMenuState
        assertEquals(2, sm.difficulty, "START confirms Hard (2) at f1025")

        runToCap(s, 1115)
        assertTrue(s.storage.flushes >= 1, "SRAM flushed")
        assertTrue(s.boot.control.playSt.chapterStateBits and PLAY_FLAG_HARD != 0, "PLAY_FLAG_HARD != 0")
        assertEquals(1, s.boot.control.playSt.chapterModeIndex, "chapterModeIndex == 1")
        assertEquals(1, s.boot.control.playSt.controller, "controller == 1")
        assertSlot0FullSramMatches(s.run.sram("s01185"), sramOf(s.boot), "hard s01185")

        rebootAndReachPrologue(s.storage, expectedController = 1, expectedHard = true, tag = "Hard")
    }

    @Test
    fun `suspend overwrite cancel and confirm match ram_trace_difficulty_overwrite`() {
        assumeTrue(available(), "reference data / ROM / nm file")
        val run = ref.run(RUN_OVERWRITE)
        val initialSram = run.sram("s01139")
        val s = start(RUN_OVERWRITE, OVERWRITE_FADE_IN, initialSram = initialSram)

        runToCap(s, 1140)
        val sm = saveMenu(s.boot)!!.state as SaveMenuState
        assertEquals(0, sm.difficulty, "Easy difficulty selected")
        assertEquals(1, sm.susSlot, "slot 1 selected past occupied slot 0")
        assertEquals(2, sm.cursorConfig, "Cancel option focused on overwrite prompt at f1140")
        assertTrue(sm.hbEn, "HelpBox enabled at f1140")
        assertTrue("gProcScr_HelpBox" in live(s.boot), "HelpBox proc live at f1140")

        // A at f1180 cancels overwrite -> SRAM unchanged vs s01139/s01185/s01259.
        runToCap(s, 1185)
        assertEquals(0, sm.cursorConfig, "cursorConfig reset after cancel")
        assertFalse(sm.hbEn, "HelpBox closed after cancel")
        assertEquals(0, s.storage.flushes, "no SRAM flush on cancel")
        val afterCancel = sramOf(s.boot)
        assertArrayEquals(run.sram("s01139"), afterCancel, "SRAM unchanged vs s01139")
        assertArrayEquals(run.sram("s01185"), afterCancel, "SRAM unchanged vs s01185")
        assertArrayEquals(run.sram("s01259"), afterCancel, "SRAM unchanged vs s01259")

        // Reopen (f1200) -> LEFT (f1240) -> Confirm overwrite (f1260).
        runToCap(s, 1200)
        assertEquals(2, sm.cursorConfig, "overwrite prompt reopened at f1200")
        runToCap(s, 1240)
        assertEquals(1, sm.cursorConfig, "LEFT selects Yes at f1240")
        runToCap(s, 1265)
        assertEquals(0, sm.cursorConfig, "prompt closed at f1265")
        assertFalse(sm.hbEn, "HelpBox closed after confirm")
        assertEquals(1, s.storage.flushes, "SRAM flushed once on confirm")

        val afterConfirm = sramOf(s.boot)
        val want = run.sram("s01264")
        assertFalse(s.boot.saveLib.isValidSuspendSave(3), "suspend save invalidated on overwrite")
        assertTrue(s.boot.saveLib.isSaveValid(1), "slot 1 valid after overwrite")
        assertArrayEquals(
            want.copyOfRange(0x60, 0x80),
            afterConfirm.copyOfRange(0x60, 0x80),
            "header + slot 0 + slot 1 info before checksum32",
        )
        assertArrayEquals(
            want.copyOfRange(0x84, 0xA0),
            afterConfirm.copyOfRange(0x84, 0xA0),
            "slot 2 descriptor + invalidated suspend 0 descriptor before checksum32",
        )
        assertArrayEquals(
            want.copyOfRange(0xA4, 0xB0),
            afterConfirm.copyOfRange(0xA4, 0xB0),
            "invalidated suspend 1 descriptor before checksum32",
        )
        assertArrayEquals(
            want.copyOfRange(Fe8SramLayout.GAME1_OFFSET, Fe8SramLayout.GAME1_OFFSET + SUPPLY_PAD_OFFSET),
            afterConfirm.copyOfRange(Fe8SramLayout.GAME1_OFFSET, Fe8SramLayout.GAME1_OFFSET + SUPPLY_PAD_OFFSET),
            "slot 1 game block before uninit C supply padding byte 0x84B",
        )
        assertArrayEquals(
            want.copyOfRange(Fe8SramLayout.GAME1_OFFSET + SUPPLY_PAD_OFFSET + 1, Fe8SramLayout.GAME1_OFFSET + Fe8SramLayout.GAME_SIZE),
            afterConfirm.copyOfRange(Fe8SramLayout.GAME1_OFFSET + SUPPLY_PAD_OFFSET + 1, Fe8SramLayout.GAME1_OFFSET + Fe8SramLayout.GAME_SIZE),
            "slot 1 game block after uninit C supply padding byte 0x84B",
        )
    }

    @Test
    @Tag("serial")
    fun `steady idle in difficulty select and post-difficulty slot select allocate zero bytes per frame`() {
        assumeTrue(AllocationMeter.supported && available(), "allocation meter / reference data")
        val diffBytes1 = measureDifficultyIdle()
        val diffBytes2 = measureDifficultyIdle()
        val diffWorst = diffBytes1.indices.maxOf { minOf(diffBytes1[it], diffBytes2[it]) }
        assertEquals(0L, diffWorst, "difficulty select idle worst min-pass alloc = $diffWorst B")

        val slotBytes1 = measureSlotSelectIdle()
        val slotBytes2 = measureSlotSelectIdle()
        val slotWorst = slotBytes1.indices.maxOf { minOf(slotBytes1[it], slotBytes2[it]) }
        assertEquals(0L, slotWorst, "slot select idle worst min-pass alloc = $slotWorst B")
    }

    private fun measureDifficultyIdle(): LongArray {
        val s = start(RUN_NAV, EMPTY_SRAM_FADE_IN)
        s.boot.gpuFrame
        runToCap(s, 1120)
        // Settle cursor glide + fade before measuring 90 idle frames (bobbing cursor + highlight cycle).
        repeat(10) { step(s, 0) }
        val bytes = LongArray(IDLE_MEASURE_FRAMES)
        for (i in 0 until IDLE_MEASURE_FRAMES) {
            val before = AllocationMeter.current()
            step(s, 0)
            s.boot.pack()
            bytes[i] = AllocationMeter.current() - before
        }
        return bytes
    }

    private fun measureSlotSelectIdle(): LongArray {
        val s = start(RUN_NAV, EMPTY_SRAM_FADE_IN)
        s.boot.gpuFrame
        // Replay through B cancel -> re-entry Easy -> slot select (f1427 in capture), then settle.
        runToCap(s, 1432)
        repeat(5) { step(s, 0) }
        val sm = saveMenu(s.boot)!!.state as SaveMenuState
        assertEquals(SaveMenuNewGame.PL_SAVE_SLOT_SEL, sm.jumpLabel, "in slot select")
        val bytes = LongArray(IDLE_MEASURE_FRAMES)
        for (i in 0 until IDLE_MEASURE_FRAMES) {
            val before = AllocationMeter.current()
            step(s, 0)
            s.boot.pack()
            bytes[i] = AllocationMeter.current() - before
        }
        return bytes
    }

    private companion object {
        const val RUN_NAV = "ram_trace_difficulty_nav"
        const val RUN_NORMAL = "ram_trace_newgame"
        const val RUN_HARD = "ram_trace_difficulty_hard"
        const val RUN_OVERWRITE = "ram_trace_difficulty_overwrite"
        const val EMPTY_SRAM_FADE_IN = 934
        const val OVERWRITE_FADE_IN = 938
        const val DIFF_LABEL_LOOP_CUR = 10
        const val SUPPLY_PAD_OFFSET = 0x84B
        const val IDLE_MEASURE_FRAMES = 90
        const val KEY_A = 1 shl 0
    }
}
