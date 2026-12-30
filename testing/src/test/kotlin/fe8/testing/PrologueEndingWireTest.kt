package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.GameControl
import fe8.game.RomView
import fe8.game.bm.BmSt
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.event.EventConst
import fe8.game.flags.Fe8EventFlags
import fe8.game.save.BmGameSave
import fe8.game.save.BmSaveLib
import fe8.game.save.Fe8SramLayout as L
import fe8.game.save.GameSaveRam
import fe8.game.savemenu.PostSaveMenu
import fe8.game.savemenu.SaveMenuState
import gba.core.VerifiesPort
import gba.core.sram.CartSram
import gba.core.sram.SaveStorage
import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.core.time.GameClock
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * PC-3a WIRE: the real game loop ([Fe8Boot], whole ROM) from the Prologue's ending event to the
 * post-chapter save menu proc. The boot resumes the Prologue suspend save of
 * `ram_trace_prologue_resume`; once the player phase is idle the ending event is started the way
 * `RunPotentialWaitEvents` does (`EventEngine_Create`, `EV_EXEC_CUTSCENE`; the winning kill of
 * `ram_trace_prologue_end` is not replayed, so the state before the event is the resume save's,
 * not `f4893`) and skipped with Start. Its tail runs `MNC2`, which sets `EV_STATE_CHANGEGM`;
 * `EventEngine_OnEnd` then ends the Mus and `BMapMain`, and `GameControl` runs
 * `GameControl_PostChapterSwitch`, `GameControl_ChapterSwitch` and
 * `GameControl_CallPostChapterSaveMenu` as in `f9440..9444` of `ram_trace_prologue_end`.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(600)
class PrologueEndingWireTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private var cachedRom: RomView? = null

    @AfterAll
    fun release() {
        cachedRom = null
    }

    private fun romView(): RomView =
        cachedRom ?: RomView.ofRom(File(assets, "baserom.gba").readBytes()).also { cachedRom = it }

    private fun bootAtIdle(f: Frames): Fe8Boot {
        val save = ref.run("ram_trace_prologue_resume").sram("s01001")
        val storage = object : SaveStorage {
            override fun load(dest: ByteArray): Boolean {
                save.copyInto(dest)
                return true
            }

            override fun store(src: ByteArray) {}
        }
        val pulse = arrayOf<Any>(0, 1)
        val boot = Fe8Boot(
            romView(),
            @Suppress("UNCHECKED_CAST")
            ({
                if (f.manual) f.keys else pulse[if (f.frame % 20 in 5..8) 1 else 0]
            } as () -> Int),
            RngService(),
            saveStorage = storage,
        )
        while (f.frame < 3000 && boot.engine.find(boot.playerPhaseScript)?.scrCur != 16) {
            boot.frame()
            f.frame++
        }
        assertEquals(16, boot.engine.find(boot.playerPhaseScript)?.scrCur, "idle player phase")
        f.manual = true
        return boot
    }

    /** The capture's `GameControl` proc at [step]: script cursor and lock count. */
    private fun captured(run: ReferenceData.Run, step: Int): Gc {
        val gc = checkNotNull(ProcArrayDump.ofWatch(run.watch("procs"), step).find(GAME_CONTROL))
        return Gc(gc.scrCur, gc.u8(0x28))
    }

    @Test
    fun `the ending event reaches the post chapter save menu through the real game loop`() {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        val romNames = ProcArrayDump.romNames()
        assumeTrue(romNames.isNotEmpty(), "decomp nm file")
        val ending = romNames.entries.first { it.value == "EventScr_Prologue_EndingScene" }.key
        val run = ref.run("ram_trace_prologue_end")
        val capGc = ProcArrayDump.ofWatch(run.watch("procs"), 9441).find(GAME_CONTROL)!!
        val f = Frames()
        val boot = bootAtIdle(f)

        fun live() = boot.engine.procs.mapNotNull { it.script?.name }
        val gc = boot.engine.procs.first { it.script === boot.control.script }
        assertTrue("gProc_BMapMain" in live() && "gProcScr_PlayerPhase" in live())
        assertEquals(captured(run, 9440).lock, gc.lockCnt, "BMapMain holds the lock")

        boot.eventEngine.callEvent(ending, EventConst.EV_EXEC_CUTSCENE)
        var frames = 0
        // Start (skip) every 8 frames until BMapMain is gone.
        while (frames < 2000 && "gProc_BMapMain" in live()) {
            f.keys = if (frames % 8 in 2..3) START else 0
            boot.frame()
            f.frame++
            frames++
        }
        f.keys = 0
        assertTrue("gProc_BMapMain" !in live(), "BMapMain ended (EndBMapMain) within 2000 frames")
        // f9441: the teardown frame; Mu, PlayerPhase, the event engine and the DISP procs are gone.
        for (gone in listOf(
            "ProcScr_Mu", "gProcScr_PlayerPhase", "ProcScr_StdEventEngine", "gProc_MapTask",
            "sProc_BMVSync",
        )) {
            assertTrue(gone !in live(), "$gone ended with BMapMain")
        }
        assertEquals(captured(run, 9441).lock, gc.lockCnt, "f9441 lock released")
        assertEquals(captured(run, 9441).cursor, gc.scrCur, "f9441 cursor")
        val state = gc.state as GameControl.State
        assertEquals(capGc.u8(0x29), state.nextAction, "nextAction")
        assertEquals(capGc.u8(0x2A), state.nextChapter, "nextChapter")

        // f9442..f9444: PostChapterSwitch, ChapterSwitch (RN state, chapter) and the save menu.
        for (step in 9442..9444) {
            boot.frame()
            f.frame++
            val want = captured(run, step)
            assertEquals(want.cursor, gc.scrCur, "f$step cursor")
            assertEquals(want.lock, gc.lockCnt, "f$step lock")
        }
        assertEquals(state.nextChapter, boot.control.playSt.chapterIndex, "chapter switched")
        assertEquals(
            listOf(0, 1, 2).map { boot.rng.primary.word(it) },
            boot.control.gmMonsterRnState.toList(),
            "gGmMonsterRnState is the RN state ChapterSwitch stored",
        )
        assertEquals(SAVE_MENU, gc.child?.script?.name, "the save menu is GameControl's child")
        assertNull(boot.engine.find(boot.playerPhaseScript), "no player phase")
    }

    /** Ends the idle-phase windows the real flow has already closed when the ending starts. */
    private fun closeIdleWindows(boot: Fe8Boot) {
        for (stray in STRAY_PROCS) {
            boot.engine.procs.filter { it.script?.name == stray }.forEach { boot.engine.end(it) }
        }
    }

    private fun reachMenu(boot: Fe8Boot, f: Frames, ending: Int, gc: gbafe.proc.Proc) {
        closeIdleWindows(boot)
        boot.eventEngine.callEvent(ending, EventConst.EV_EXEC_CUTSCENE)
        var n = 0
        while (n < 2000 && gc.child?.script?.name != SAVE_MENU) {
            f.keys = if (n % 8 in 2..3) START else 0
            boot.frame()
            f.frame++
            n++
        }
        assertEquals(SAVE_MENU, gc.child?.script?.name, "save menu reached")
    }

    private fun u16(b: ByteArray, o: Int) =
        (b[o].toInt() and 255) or ((b[o + 1].toInt() and 255) shl 8)

    private fun layers(boot: Fe8Boot, run: ReferenceData.Run, d: String): Layers {
        val hw = boot.ui.env.hardware
        val io = run.region(d, "io")
        val vr = run.region(d, "vram")
        val pal = run.region(d, "pal")
        val oamCap = run.region(d, "oam")
        val oam = boot.loop.oam.oam
        val rows = (0..3).map { bg ->
            val base = ((u16(io, 8 + 2 * bg) shr 8) and 31) * 0x800
            (0 until 0x400).filter {
                u16(vr, base + it * 2) !=
                    ((hw.vram[base + it * 2].toInt() and 255) or
                        ((hw.vram[base + it * 2 + 1].toInt() and 255) shl 8))
            }.map { it / 32 }.distinct()
        }
        return Layers(
            dispcnt = u16(io, 0) == hw.lcd.dispcnt and 0xFFFF,
            bgcnt = (0..3).all { u16(io, 8 + 2 * it) == hw.lcd.bgCnt[it] and 0xFFFF },
            tilemapRows = rows,
            palette = (0 until 512).filter {
                hw.palette[it].toInt() and 0xFFFF != u16(pal, it * 2)
            },
            oam = (0 until 128).filter { i ->
                (0..3).any { oam[i * 4 + it].toInt() and 0xFFFF != u16(oamCap, (i * 4 + it) * 2) }
            },
        )
    }

    private fun sramCopy(boot: Fe8Boot) =
        ByteArray(L.SRAM_SIZE).also { boot.sram.copyOut(it) }

    /**
     * Plays the capture's inputs through the save menu until it ends. The capture's
     * `SaveMenu_InitScreen` spans 14 frames of VBlank lag (savedraw starts f9459, BmFadeIN f9461)
     * that the port does not have; the boot's frame is aligned to the capture's by the start of
     * `BmFadeIN` (`shift`, 15) and [onFrame] gets the capture frame equivalent after each frame.
     * The capture's A presses are input indexes 9599 and 9799, which the game sees one step later.
     */
    private fun playMenu(
        boot: Fe8Boot,
        f: Frames,
        run: ReferenceData.Run,
        gc: gbafe.proc.Proc,
        step: () -> Unit = { boot.frame() },
        onFrame: (Int) -> Unit = {},
    ): MenuRun {
        var n = 0
        var shift = Int.MIN_VALUE
        while (n < 700) {
            n++
            f.keys = if (shift == Int.MIN_VALUE) 0 else run.inputs[9444 + n + shift - 1]
            step()
            f.frame++
            if (shift == Int.MIN_VALUE &&
                boot.engine.procs.any { it.script?.name == "ProcScr_BmFadeIN" }
            ) {
                shift = FADE_IN_CAPTURE_FRAME - (9444 + n)
            }
            if (shift == Int.MIN_VALUE) continue
            val cap = 9444 + n + shift
            onFrame(cap)
            if (gc.child?.script?.name != SAVE_MENU) return MenuRun(shift, cap)
        }
        return MenuRun(shift, -1)
    }

    private fun start(): Triple<Fe8Boot, Frames, gbafe.proc.Proc> {
        val ending = ProcArrayDump.romNames().entries
            .first { it.value == "EventScr_Prologue_EndingScene" }.key
        val f = Frames()
        val boot = bootAtIdle(f)
        val gc = boot.engine.procs.first { it.script === boot.control.script }
        reachMenu(boot, f, ending, gc)
        return Triple(boot, f, gc)
    }

    private fun available() = ref.available && File(assets, "baserom.gba").isFile &&
        ProcArrayDump.romNames().isNotEmpty()

    @Test
    fun `the save menu replay matches the capture`() {
        assumeTrue(available(), "reference data / ROM / decomp nm file")
        val run = ref.run("ram_trace_prologue_end")
        val (boot, f, gc) = start()
        fun live() = boot.engine.procs.mapNotNull { it.script?.name }
        var sramWrite = -1
        var fadeOutFrames = 0
        var prev = sramCopy(boot)
        val seen = HashMap<Int, Layers>()
        val result = playMenu(boot, f, run, gc) { cap ->
            val cur = sramCopy(boot)
            if (sramWrite < 0 && !cur.contentEquals(prev)) sramWrite = cap
            prev = cur
            if ("ProcScr_BmFadeOUT" in live()) fadeOutFrames++
            if (cap in CHECK_FRAMES) seen[cap] = layers(boot, run, "f%05d".format(cap))
        }
        // The slot 0 write lands at the capture's first SRAM change (s09800), the fade-out takes
        // the capture's 16 frames (BmFadeOUT f9845..f9860).
        assertEquals(FADE_IN_CAPTURE_FRAME - 9446, result.shift, "alignment shift")
        assertEquals(9800, sramWrite, "SRAM write frame")
        assertEquals(16, fadeOutFrames, "BmFadeOUT frames")
        // The boot ends the menu before the capture's f9862: the capture's 3-frame SRAM write and
        // its slot flip run slower than the port's (not modelled).
        assertTrue(result.menuEnd in 9840..9862, "menu ended at equivalent f${result.menuEnd}")

        // Display: BG0..3 tilemaps, BGCNT and DISPCNT equal at every checked frame before the
        // write result is shown (f9802 is 2 steps into the capture's write lag).
        for ((c, l) in seen) {
            assertTrue(l.dispcnt && l.bgcnt, "f$c DISPCNT/BGCNT")
            // Palette: BG bank 3 colours 1..4 and 13..15 are the talk bubble palette of the ending
            // dialogue, which the Start skip never loads; 273 and 417 are the animated cursor
            // colours (a frame apart).
            assertTrue(
                l.palette.all { it in STALE_PALETTE }, "f$c palette differs at ${l.palette}",
            )
        }
        for (c in intArrayOf(9494, 9500, 9600, 9700, 9799, 9800)) {
            assertEquals(listOf<List<Int>>(emptyList(), emptyList(), emptyList(), emptyList()),
                seen[c]!!.tilemapRows, "f$c BG0..3 tilemaps")
        }
        assertEquals(listOf(17, 18), seen[9802]!!.tilemapRows[1], "f9802 BG1 rows (write lag)")
        // OAM: the slot boxes, banner and cursor objects (indexes 0..45) are equal while the
        // slot select idles; later indexes are the play time and gold digits, whose values differ
        // with the state. The hand cursor (index 0) moves after the confirm.
        for (c in intArrayOf(9494, 9500, 9600)) {
            assertTrue(seen[c]!!.oam.none { it < 46 }, "f$c OAM 0..45 differs ${seen[c]!!.oam}")
        }
        for (c in intArrayOf(9700, 9799, 9800)) {
            assertTrue(seen[c]!!.oam.none { it in 1..49 }, "f$c OAM 1..49 differs")
        }

        // SRAM: slot 0 verifies, is the last save and the global header equals s09802.
        val capSram = run.sram("s09802")
        val got = sramCopy(boot)
        assertTrue(boot.saveLib.isSaveValid(0), "slot 0 block checksum")
        assertEquals(0, boot.saveLib.readLastGameSaveId(), "last game save id")
        val header = (0 until L.HEADER_SIZE).filter { got[it] != capSram[it] }
        assertEquals(emptyList<Int>(), header, "global header vs s09802")
        // Block infos: slot 0's differ only in checksum32 (state), the suspend infos 3 and 4 only
        // in their uninitialised residue bytes (see PostChapterSaveMenuWireTest); the rest equal.
        for (i in 0 until L.BLOCK_INFO_COUNT) {
            val o = L.blockInfoOffset(i)
            val diff = (0 until L.BLOCK_INFO_SIZE).filter { got[o + it] != capSram[o + it] }
            val allowed = when (i) {
                0 -> listOf(12, 13, 14, 15)
                3, 4 -> listOf(0, 2, 3, 7, 12, 13, 14, 15)
                else -> emptyList()
            }
            assertEquals(allowed, diff, "block info $i vs s09802")
        }
        val game = (0 until L.GAME_SIZE).filter {
            got[L.GAME0_OFFSET + it] != capSram[L.GAME0_OFFSET + it]
        }
        // The game block holds state of the two plays that differ (resume save plus the skipped
        // ending vs the capture): the PlaySt (time, rankings, RN state, flags: 0..0x8F),
        // gGmMonsterRnState (0x778..0x77F), the unit and supply area around 0x84B..0x87F, three
        // bytes at 0xCAC and the chapter-stat / wmStuff tail (0xD6F..0xDAF).
        val masks = listOf(0..0x8F, 0x778..0x77F, 0x84B..0x87F, 0xCAC..0xCAE, 0xD6F..0xDAF)
        assertEquals(
            emptyList<Int>(), game.filter { d -> masks.none { d in it } },
            "game block bytes outside the masks differ from s09802",
        )

        // After the menu: GameControl takes label 6 (EXEC_BM_EXT, save_menu_type 2) to
        // StartBattleMap and waits holding the BMapMain lock at cursor 54 as at f9870 of the
        // capture; Chapter 1's ChapterIntro starts.
        repeat(120) {
            f.keys = 0
            boot.frame()
            f.frame++
        }
        assertEquals(54, gc.scrCur, "GameControl cursor after the menu")
        assertEquals(1, gc.lockCnt, "GameControl lock held by BMapMain")
        assertTrue("gProc_BMapMain" in live() && "gProcScr_ChapterIntro" in live(), "${live()}")
    }

    @Test
    @Tag("serial")
    fun `the save menu replay allocation per frame stays bounded`() {
        assumeTrue(AllocationMeter.supported && available(), "allocation meter / reference data")
        val run = ref.run("ram_trace_prologue_end")
        // Two passes, the minimum per frame (see PlayerPhaseAllocationTest): every steady frame
        // across slot select, confirm sub-box, and fade-out allocates 0 bytes per frame. Only
        // three one-time events allocate inside those spans: f9503 and f9513 (56 B each when the
        // suspend bookmark AP caches its remaining two sprite frames in WorldMapApHost.objectAt)
        // and f9836 (32 B for ArchivedPaletteFade.State when ProcScr_BmFadeOUT starts).
        val first = menuBytes(run)
        val second = menuBytes(run)
        for (window in ALLOC_WINDOWS) {
            val from = window.first
            val to = window.last
            val worst = window.maxOf { minOf(first[it], second[it]) }
            assertTrue(worst <= ALLOC_LIMIT, "f$from..f$to: up to $worst bytes in one frame")
        }
        for ((frame, limit) in ONE_TIME_ALLOC_FRAMES) {
            val used = minOf(first[frame], second[frame])
            assertTrue(used <= limit, "f$frame one-time allocation: $used bytes (limit $limit)")
        }
    }

    /** Bytes allocated by each frame of the menu replay, indexed by capture frame equivalent. */
    private fun menuBytes(run: ReferenceData.Run): LongArray {
        val (boot, f, gc) = start()
        boot.gpuFrame // the GPU pack path
        val bytes = LongArray(10000)
        var used = 0L
        playMenu(
            boot, f, run, gc,
            step = {
                val before = AllocationMeter.current()
                boot.frame()
                boot.pack()
                used = AllocationMeter.current() - before
            },
            onFrame = { cap -> bytes[cap] = used },
        )
        return bytes
    }

    @Test
    fun `loading slot 0 restores the saved chapter 1 state`() {
        assumeTrue(available(), "reference data / ROM / decomp nm file")
        val run = ref.run("ram_trace_prologue_end")
        val rom = romView()
        val (boot, f, gc) = start()
        playMenu(boot, f, run, gc)

        assertTrue(boot.saveLib.isSaveValid(0), "slot 0 block checksum")
        assertEquals(0, boot.saveLib.readLastGameSaveId(), "last game save id")
        val savedSram = sramCopy(boot)
        val savedPlaySt = ByteArray(PlaySt.SIZE).also { boot.control.playSt.encode(it, 0) }
        val savedUnitsBytes = boot.units.bytes.copyOf()
        val savedFlags = Fe8EventFlags.getPermanentFlagBits(boot.flags)
        val savedPidStats = boot.saveLib.pidStatsData.copyOf()
        val savedChapterStats = boot.saveLib.chapterStatsData.copyOf()
        val savedBonusFlags = boot.saveLib.bonusContentClaimFlags

        // 1. Clean BmGameSave.readGameSave(0) via PostSaveMenu into sentinel-seeded state, matching
        // TitleMenuLoadDifferentialTest.
        val loadedSram = CartSram().also { it.copyIn(savedSram) }
        val loadedLib = BmSaveLib(loadedSram).also { it.sramInit() }
        val loadedPlaySt = PlaySt().also { it.decode(ByteArray(PlaySt.SIZE) { 0x5A }, 0) }
        val loadedBmSt = BmSt()
        val loadedUnits = UnitTable(rom).also { it.bytes.fill(0x5A) }
        val loadedFlags = Fe8EventFlags.create().also {
            it.copyIn(ByteArray(it.size) { 0x5A })
        }
        val loadedClock = GameClock().also { it.set(12345L) }
        val loadedConvoy = ByteArray(200) { 0x5A }
        val loadedLoader = UnitLoader(loadedUnits, rom, { 0 }, RngService(), { false })
        val loadedRam = GameSaveRam(
            loadedPlaySt, loadedBmSt, loadedUnits, loadedFlags, loadedClock, loadedConvoy,
        )
        var nextAction = 0
        PostSaveMenu(
            loadedPlaySt, loadedLib, { nextAction = it },
            PostSaveMenu.Effects(
                readGameSave = {
                    BmGameSave(loadedLib, loadedLoader, rom).readGameSave(loadedRam, it)
                },
            ),
        ).postSaveMenuHandler(
            PostSaveMenu.Selection(
                mainSelBitfile = PostSaveMenu.MAIN_MENU_OPTION_RESTART,
                susSlot = 0,
            ),
        )

        assertEquals(1, nextAction, "PostSaveMenu nextAction for slot 0 restart")
        assertFalse(loadedLib.isSaveValid(L.SAVE_ID_SUSPEND), "suspend save invalidated on load")
        assertEquals(0, loadedLib.readLastGameSaveId(), "last game save id after load")

        // Loaded PlaySt matches pre-save boot.control.playSt byte-for-byte.
        val gotPlaySt = ByteArray(PlaySt.SIZE).also { loadedPlaySt.encode(it, 0) }
        assertArrayEquals(savedPlaySt, gotPlaySt, "loaded PlaySt vs pre-save boot")
        assertEquals(1, loadedPlaySt.chapterIndex, "chapterIndex == 1")
        assertEquals(1, loadedPlaySt.chapterModeIndex, "chapterModeIndex == 1")
        assertEquals(0, loadedPlaySt.chapterStateBits, "chapterStateBits == 0")
        assertEquals(0, loadedPlaySt.partyGoldAmount, "partyGoldAmount == 0")
        assertEquals(2, loadedPlaySt.saveMenuType, "saveMenuType == 2")
        assertEquals(0, loadedPlaySt.gameSaveSlot, "gameSaveSlot == 0")
        assertEquals(boot.control.playSt.unk2C04, loadedPlaySt.unk2C04, "unk2C04")
        assertEquals(boot.control.playSt.totalGold, loadedPlaySt.totalGold, "totalGold")
        assertEquals(
            loadedPlaySt.timeSaved.toLong() and 0xFFFFFFFFL,
            loadedClock.get(),
            "clock restored from timeSaved",
        )

        // Loaded PlaySt shared fields match s09802 and r10298 (outside documented masks where
        // timeSaved / Prologue rankings differ because boot resumed s01001 without EVFLAG_WIN).
        val capSram = run.sram("s09802")
        val capSavedPlaySt = PlaySt().also { it.decode(capSram, L.GAME0_OFFSET) }
        val capR10298PlaySt = PlaySt().also {
            it.decode(run.watch("gplayst").step(CH1_ENGINE_FRAME), 0)
        }
        fun sharedPlaySt(p: PlaySt) = listOf(
            p.chapterIndex, p.chapterModeIndex, p.chapterStateBits, p.partyGoldAmount,
            p.gameSaveSlot, p.saveMenuType, p.controller,
        )
        assertEquals(sharedPlaySt(capSavedPlaySt), sharedPlaySt(loadedPlaySt), "PlaySt vs s09802")
        assertEquals(sharedPlaySt(capR10298PlaySt), sharedPlaySt(loadedPlaySt), "PlaySt vs r10298")

        // Loaded blue units match pre-save boot.units across every saved unit field and slot.
        val savedUnits = UnitTable(rom).also { savedUnitsBytes.copyInto(it.bytes) }
        val savedLoader = UnitLoader(savedUnits, rom, { 0 }, RngService(), { false })
        val blueRoster = (1 until 0x40).filter { savedUnits.isValid(it) }
        assertEquals(listOf(1, 2), blueRoster, "blue roster")
        assertEquals(
            blueRoster,
            (1 until 0x40).filter { loadedUnits.isValid(it) },
            "loaded blue roster",
        )
        for (id in 3..UNIT_SAVE_AMOUNT_BLUE) {
            assertFalse(loadedUnits.isValid(id), "unit slot $id cleared")
        }
        assertTrue(loadedUnits.bytes.none { it == 0x5A.toByte() }, "unit sentinels cleared")
        for (id in blueRoster) {
            assertEquals(
                unitSnapshot(savedUnits, savedLoader, id),
                unitSnapshot(loadedUnits, loadedLoader, id),
                "unit $id fields vs pre-save boot",
            )
            assertEquals(0x09, loadedUnits.state(id), "unit $id US_HIDDEN | US_NOT_DEPLOYED")
        }

        // Loaded blue units vs s09802 (via BmGameSave) and r10298: same roster, characters,
        // classes, and chapter-cleanup state flags (accounting for Prologue battle exp/items).
        val capSavedSram = CartSram().also { it.copyIn(capSram) }
        val capSavedLib = BmSaveLib(capSavedSram).also { it.sramInit() }
        val capSavedUnits = UnitTable(rom)
        val capSavedLoader = UnitLoader(capSavedUnits, rom, { 0 }, RngService(), { false })
        BmGameSave(capSavedLib, capSavedLoader, rom).readGameSave(
            GameSaveRam(
                PlaySt(), BmSt(), capSavedUnits, Fe8EventFlags.create(), GameClock(),
            ),
            0,
        )
        val ew10298 = run.region("r$CH1_ENGINE_FRAME", "ewram")
        val capR10298Units = UnitTable(rom).also { it.loadFrom(ew10298) }
        assertEquals(
            blueRoster,
            (1 until 0x40).filter { capSavedUnits.isValid(it) },
            "blue roster vs s09802",
        )
        assertEquals(
            blueRoster,
            (1 until 0x40).filter { capR10298Units.isValid(it) },
            "blue roster vs r10298",
        )
        assertEquals(
            blueRoster.map { capSavedUnits.charId(it) }.toSet(),
            blueRoster.map { loadedUnits.charId(it) }.toSet(),
            "blue charIds vs s09802",
        )
        assertEquals(
            blueRoster.map { capR10298Units.classId(it) }.toSet(),
            blueRoster.map { loadedUnits.classId(it) }.toSet(),
            "blue classIds vs r10298",
        )
        for (id in blueRoster) {
            assertEquals(
                capSavedUnits.state(id),
                loadedUnits.state(id),
                "unit $id state vs s09802",
            )
            assertEquals(
                capR10298Units.state(id),
                loadedUnits.state(id) and US_NOT_DEPLOYED.inv(),
                "unit $id state vs r10298 (before StartBattleMap clears US_NOT_DEPLOYED)",
            )
        }

        // Loaded permanent event flags match pre-save boot.flags byte-for-byte, and match s09802 /
        // r10298 outside byte 3 (0xD6F in the documented masks: flag set after s01001).
        val iw10298 = run.region("r$CH1_ENGINE_FRAME", "iwram")
        for (i in 0 until Fe8EventFlags.PERMANENT_SAVE_BYTES) {
            val gotFlag = loadedFlags.byteAt(i)
            assertEquals(savedFlags[i].toInt() and 0xFF, gotFlag, "perm flag $i vs saved")
            if (i != 3) {
                assertEquals(
                    capSram[L.GAME0_OFFSET + GAME_PERMANENT_FLAGS + i].toInt() and 0xFF,
                    gotFlag,
                    "perm flag $i vs s09802",
                )
                assertEquals(
                    iw10298[GFLAGS - IWRAM + i].toInt() and 0xFF,
                    gotFlag,
                    "perm flag $i vs r10298",
                )
            }
        }
        assertArrayEquals(ByteArray(200), loadedConvoy, "convoy matches empty pre-save")
        assertArrayEquals(savedPidStats, loadedLib.pidStatsData, "pidStats restored")
        assertArrayEquals(savedChapterStats, loadedLib.chapterStatsData, "chapterStats restored")
        assertEquals(savedBonusFlags, loadedLib.bonusContentClaimFlags, "bonus flags restored")

        // 2. Clean Fe8Boot (realTitleMenu = true) restarts slot 0 via the title save menu, invokes
        // BmGameSave.readGameSave(0), enters StartBattleMap, and starts Chapter 1.
        val reloadStorage = object : SaveStorage {
            override fun load(dest: ByteArray): Boolean {
                savedSram.copyInto(dest)
                return true
            }

            override fun store(src: ByteArray) {}
        }
        val rf = Frames().apply { manual = true }
        val reloaded = Fe8Boot(
            rom,
            { rf.keys },
            RngService(),
            saveStorage = reloadStorage,
            realTitleMenu = true,
        )
        var guard = 0
        while (guard++ < 2500) {
            val menu = reloaded.engine.procs.firstOrNull { it.script?.name == "ProcScr_SaveMenu" }
            val fadeIn = reloaded.engine.procs.any { it.script?.name == "ProcScr_BmFadeIN" }
            if (
                menu != null &&
                !fadeIn &&
                (menu.state as SaveMenuState).jumpLabel == 2 &&
                menu.idleCb != null
            ) {
                break
            }
            rf.keys = if (guard % 8 in 2..3) A_KEY else 0
            reloaded.frame()
        }
        val titleMenu = reloaded.engine.procs.firstOrNull { it.script?.name == "ProcScr_SaveMenu" }
        assertTrue(titleMenu != null, "fresh boot reached title save menu")
        val menuState = titleMenu!!.state as SaveMenuState
        assertEquals(
            PostSaveMenu.MAIN_MENU_OPTION_RESTART,
            menuState.mainSelBitfile,
            "Restart is default when suspend save was invalidated",
        )
        fun pressKeyUntil(key: Int, maxFrames: Int, done: () -> Boolean) {
            rf.keys = key
            reloaded.frame()
            rf.keys = 0
            var wait = 0
            while (wait++ < maxFrames && !done()) {
                reloaded.frame()
            }
        }
        pressKeyUntil(A_KEY, 60) {
            menuState.jumpLabel == 5 && titleMenu.idleCb != null
        }
        assertEquals(
            5,
            menuState.jumpLabel,
            "Restart moved to slot select (cursor=${menuState.cursorConfig})",
        )
        assertEquals(0xFF, menuState.susSlotCur, "No suspend slot exists, so Restart skips confirm")
        val reloadGc = reloaded.engine.find(reloaded.control.script)!!
        pressKeyUntil(A_KEY, 180) {
            (reloadGc.state as GameControl.State).nextAction == 1
        }
        assertEquals(
            1,
            (reloadGc.state as GameControl.State).nextAction,
            "fresh Fe8Boot title menu ran ReadGameSave(0)",
        )
        val reloadedPostLoadPlaySt = ByteArray(PlaySt.SIZE).also {
            reloaded.control.playSt.encode(it, 0)
        }
        assertArrayEquals(
            savedPlaySt,
            reloadedPostLoadPlaySt,
            "reloaded PlaySt right after ReadGameSave(0) vs pre-save",
        )
        val reloadedLoader = UnitLoader(reloaded.units, rom, { 0 }, RngService(), { false })
        for (id in blueRoster) {
            assertEquals(
                unitSnapshot(loadedUnits, loadedLoader, id),
                unitSnapshot(reloaded.units, reloadedLoader, id),
                "reloaded unit $id right after ReadGameSave(0)",
            )
        }
        for (i in 0 until Fe8EventFlags.PERMANENT_SAVE_BYTES) {
            assertEquals(
                savedFlags[i].toInt() and 0xFF,
                reloaded.flags.byteAt(i),
                "reloaded perm flag $i right after ReadGameSave(0)",
            )
        }

        var ch1Guard = 0
        while (ch1Guard++ < 1200 && reloaded.eventEngine.findStd() == null) {
            rf.keys = if (ch1Guard % 8 in 2..3) A_KEY else 0
            reloaded.frame()
        }
        assertTrue(reloaded.eventEngine.findStd() != null, "reloaded Chapter 1 event started")
        assertEquals(1, reloaded.control.playSt.chapterIndex, "reloaded chapterIndex == 1")
        assertEquals(
            sharedPlaySt(capR10298PlaySt),
            sharedPlaySt(reloaded.control.playSt),
            "reloaded PlaySt vs r10298",
        )
        for (id in blueRoster) {
            assertEquals(
                capR10298Units.state(id),
                reloaded.units.state(id),
                "reloaded unit $id state vs r10298",
            )
        }
        val chapSize = Fe8EventFlags.getChapterFlagBitsSize()
        val reloadedChapterFlags = ByteArray(chapSize).also { reloaded.flags.copyOutChapter(it) }
        assertTrue(reloadedChapterFlags.all { it.toInt() == 0 }, "reloaded chapter flags clear")
        for (i in 0 until Fe8EventFlags.PERMANENT_SAVE_BYTES) {
            assertEquals(
                iw10298[GFLAGS - IWRAM + i].toInt() and 0xFF,
                reloaded.flags.byteAt(i),
                "reloaded Chapter 1 perm flag $i vs r10298",
            )
        }
    }

    private fun unitSnapshot(units: UnitTable, loader: UnitLoader, id: Int): List<Int> {
        val o = units.unitOffset(id)
        val b = units.bytes
        return buildList {
            add(units.charId(id))
            add(units.classId(id))
            add(b[o + 0x08].toInt() and 0xFF) // level
            add(b[o + 0x09].toInt()) // exp
            add(units.state(id))
            add(units.xPos(id))
            add(units.yPos(id))
            add(b[o + 0x12].toInt() and 0xFF) // maxHp raw
            add(loader.getUnitMaxHp(o))
            add(units.currentHp(id))
            for (statOff in intArrayOf(0x14, 0x15, 0x16, 0x17, 0x18, 0x19, 0x1A, 0x1D)) {
                add(b[o + statOff].toInt())
            }
            for (slot in 0 until UnitTable.UNIT_ITEM_COUNT) add(units.item(id, slot))
            for (r in 0 until 8) add(b[o + 0x28 + r].toInt() and 0xFF)
            for (s in 0 until 7) add(b[o + 0x32 + s].toInt() and 0xFF)
        }
    }

    private fun shortName(n: String) = n.removePrefix("gProcScr_").removePrefix("ProcScr_")

    private val transientProcs = setOf("Mu", "MuCtrl", "MuStepSe")

    /**
     * PC-5: after the save menu `GameControl` takes label 6 (`GameCtrl_CheckNewGameAndBranch`,
     * `save_menu_type` 2) to `StartBattleMap` and the Chapter 1 intro, which the capture's A at
     * input 10199 skips, then the Chapter 1 beginning event starts at f10298. The capture's intro
     * lags 3 frames at its start and 5 by its end (the boot has no VBlank lag), so proc
     * lifetimes are compared relative to the start of `ChapterIntro` within 5 frames and the
     * display is compared at the capture frame 3 frames ahead of the boot's.
     */
    @Test
    @VerifiesPort("GameCtrl_CheckNewGameAndBranch")
    fun `the chapter 1 start matches the capture`() {
        assumeTrue(available(), "reference data / ROM / decomp nm file")
        val run = ref.run("ram_trace_prologue_end")
        val (boot, f, gc) = start()
        playMenu(boot, f, run, gc)

        // Capture: first and last step of each proc, relative to the start of ChapterIntro.
        val nm = ProcArrayDump.romNames()
        val capLife = HashMap<String, IntArray>()
        for (step in 9863..CH1_ENGINE_FRAME) {
            for (p in ProcArrayDump.ofWatch(run.watch("procs"), step, nm).live) {
                val name = shortName(p.name ?: continue)
                if (name in transientProcs) continue
                val life = capLife.getOrPut(name) { intArrayOf(step, step) }
                life[1] = step
            }
        }
        val capIntro = capLife.getValue("ChapterIntro")[0]

        val bootLife = HashMap<String, IntArray>()
        val cursors = HashSet<Int>()
        val layerFrames = setOf(9900, 10000, 10100, 10200)
        val seen = HashMap<Int, Layers>()
        var shift = Int.MIN_VALUE
        var n = 0
        var engineAt = -1
        while (n < 1200 && engineAt < 0) {
            n++
            f.keys = if (shift == Int.MIN_VALUE) 0 else run.inputs[n + shift - 1]
            boot.frame()
            f.frame++
            cursors += gc.scrCur
            val names = boot.engine.procs.mapNotNull { it.script?.name }.map(::shortName)
            if (shift == Int.MIN_VALUE && "ChapterIntro" in names) shift = capIntro - n
            for (name in names) {
                if (name in transientProcs) continue
                bootLife.getOrPut(name) { intArrayOf(n, n) }[1] = n
            }
            if (shift == Int.MIN_VALUE) continue
            val cap = n + shift + INTRO_LAG
            if (cap in layerFrames) seen[cap] = layers(boot, run, "f%05d".format(cap))
            if ("StdEventEngine" in names) engineAt = n
        }
        assertTrue(engineAt > 0, "Chapter 1 beginning event engine started")

        // No world map: label 6 (EXEC_BM_EXT) was taken, cursors 52 and 54 as in the capture.
        assertTrue(52 in cursors && 54 in cursors, "GameControl cursors $cursors")
        assertTrue(bootLife.keys.none { "WorldMap" in it }, "no world map proc ${bootLife.keys}")
        assertEquals(1, gc.lockCnt, "BMapMain holds GameControl")

        // Proc tree: the same procs, each starting and ending within 5 frames of the capture
        // (relative to ChapterIntro; the capture is the one with the lag).
        assertEquals(capLife.keys.sorted(), bootLife.keys.sorted(), "procs of f9863..f10298")
        val bootIntro = bootLife.getValue("ChapterIntro")[0]
        for ((name, cap) in capLife) {
            val mine = bootLife.getValue(name)
            for (k in 0..1) {
                // GameControl lives before the window (the capture's window starts at f9863).
                if (name == "GameControl" && k == 0) continue
                val diff = (cap[k] - capIntro) - (mine[k] - bootIntro)
                assertTrue(diff in 0..5, "$name ${if (k == 0) "start" else "end"} differs by $diff")
            }
        }

        // The intro's picture: tilemaps, BGCNT, DISPCNT and the whole palette equal.
        assertEquals(layerFrames, seen.keys, "intro frames compared")
        for ((c, l) in seen) {
            assertTrue(l.dispcnt && l.bgcnt, "f$c DISPCNT/BGCNT")
            assertEquals(listOf<List<Int>>(emptyList(), emptyList(), emptyList(), emptyList()),
                l.tilemapRows, "f$c tilemaps")
            assertEquals(emptyList<Int>(), l.palette, "f$c palette")
        }

        // f10298: the beginning event engine (script, exec type, chapter, cursor 5).
        val d = ProcArrayDump.ofWatch(run.watch("procs"), CH1_ENGINE_FRAME, nm)
        val capEngine = checkNotNull(d.find("ProcScr_StdEventEngine"))
        val engine = checkNotNull(boot.eventEngine.findStd())
        val state = engine.state as fe8.game.event.EventEngineProc
        assertEquals(capEngine.scrCur, engine.scrCur, "engine cursor")
        assertEquals(capEngine.u32(0x30), state.pEventStart, "pEventStart")
        assertEquals(capEngine.u32(0x38), state.pEventCurrent, "pEventCurrent")
        assertEquals(capEngine.u16(0x3C), state.evStateBits, "evStateBits")
        assertEquals(capEngine.u8(0x41), state.execType, "execType")
        assertEquals(capEngine.u8(0x43), state.chapterIndex, "engine chapterIndex")
        assertEquals(EventConst.EV_EXEC_CUTSCENE, state.execType)

        // gPlaySt (StartBattleMap: faction green, turn 0, fog, weather, tutorial and bits).
        val want = fe8.game.bm.PlaySt().also { it.decode(run.watch("gplayst").step(CH1_ENGINE_FRAME), 0) }
        val got = boot.control.playSt
        fun fields(p: fe8.game.bm.PlaySt) = listOf(
            p.chapterIndex, p.chapterTurnNumber, p.faction, p.chapterStateBits,
            p.chapterVisionRange, p.chapterWeatherId, p.unk48, p.unk4A1, p.tutorialCounter,
            p.tutorialExecType, p.chapterTotalSupportGain, p.saveMenuType,
        )
        assertEquals(fields(want), fields(got), "gPlaySt")

        // Cleared gChapterFlagBits and the units' state (US_NOT_DEPLOYED cleared, US_HIDDEN set).
        val iw = run.region("r$CH1_ENGINE_FRAME", "iwram")
        val ew = run.region("r$CH1_ENGINE_FRAME", "ewram")
        val capFlags = fe8.game.flags.Fe8EventFlags.create()
        capFlags.copyIn(iw.copyOfRange(GFLAGS - IWRAM, GFLAGS - IWRAM + capFlags.size))
        val size = fe8.game.flags.Fe8EventFlags.getChapterFlagBitsSize()
        val capChapter = ByteArray(size).also { capFlags.copyOutChapter(it) }
        val bootChapter = ByteArray(size).also { boot.flags.copyOutChapter(it) }
        assertTrue(capChapter.all { it.toInt() == 0 }, "capture chapter flags clear")
        assertTrue(capChapter.contentEquals(bootChapter), "chapter flags")
        val capUnits = fe8.game.bm.UnitTable(RomView.ofRom(ByteArray(0))).also { it.loadFrom(ew) }
        val blue = (1 until 0x40).filter { capUnits.isValid(it) }
        assertTrue(blue.isNotEmpty() && blue.all { boot.units.isValid(it) }, "blue units $blue")
        for (id in blue) {
            assertEquals(capUnits.state(id), boot.units.state(id), "unit $id state")
        }
    }

    /** Key/frame counter shared with the boot key-input lambda. */
    private class Frames {
        var frame = 0
        var keys = 0
        var manual = false
    }

    /** Captured `GameControl` proc cursor and lock count. */
    private class Gc(val cursor: Int, val lock: Int)

    /** Per-layer differences of the boot's display state from the capture dump [d]. */
    private class Layers(
        val dispcnt: Boolean,
        val bgcnt: Boolean,
        val tilemapRows: List<List<Int>>,
        val palette: List<Int>,
        val oam: List<Int>,
    )

    /** Alignment shift and capture-equivalent end frame returned by [playMenu]. */
    private class MenuRun(val shift: Int, val menuEnd: Int)

    private companion object {
        const val GAME_CONTROL = 0x085916D4
        const val A_KEY = 0x01
        const val START = 0x08
        const val DPAD_LEFT = 0x20
        const val US_NOT_DEPLOYED = 1 shl 3
        const val UNIT_SAVE_AMOUNT_BLUE = 51
        const val GAME_PERMANENT_FLAGS = 0xD6C
        const val CH1_ENGINE_FRAME = 10298
        const val INTRO_LAG = 3
        const val GFLAGS = 0x03005250
        const val IWRAM = 0x03000000
        const val FADE_IN_CAPTURE_FRAME = 9461
        val STALE_PALETTE = setOf(49, 50, 51, 52, 61, 62, 63, 273, 417)
        const val SAVE_MENU = "gProcScr_SaveMenuPostChapter"
        val ALLOC_WINDOWS = listOf(
            9494..9502, 9504..9512, 9514..9598, 9601..9798, 9815..9835, 9837..9840,
        )
        const val ALLOC_LIMIT = 0L
        val ONE_TIME_ALLOC_FRAMES = mapOf(9503 to 56L, 9513 to 56L, 9836 to 32L)
        val CHECK_FRAMES = setOf(9494, 9500, 9600, 9700, 9799, 9800, 9802)
        val STRAY_PROCS = listOf(
            "gProcScr_TerrainDisplay", "gProcScr_GoalDisplay", "gProcScr_UnitDisplay_MinimugBox",
            "ProcScr_GreenTextColor",
        )
    }
}
