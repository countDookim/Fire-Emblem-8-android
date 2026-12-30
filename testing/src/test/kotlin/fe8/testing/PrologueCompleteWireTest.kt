package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.GameControl
import fe8.game.RomView
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitTable
import fe8.game.event.EventConst
import fe8.game.event.EventEngineProc
import fe8.game.save.Fe8SramLayout
import fe8.game.savemenu.PostSaveMenu
import fe8.game.savemenu.SaveMenuNewGame
import fe8.game.savemenu.SaveMenuState
import gba.core.sram.SaveStorage
import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.proc.Proc
import java.io.File
import java.util.TreeMap
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * `PC-w` WIRE: end-to-end verification of Normal Prologue through [Fe8Boot] (`realTitleMenu`,
 * whole ROM, persistent in-memory [SaveStorage]):
 * 1. Title menu `Resume Chapter` -> Prologue Turn 1..3 (Seth kills O'Neill) ->
 *    `EventScr_Prologue_EndingScene` -> `gProcScr_SaveMenuPostChapter` (save slot 1) ->
 *    Chapter 1 `gProcScr_ChapterIntro` -> Chapter 1 opening event -> Chapter 1 Turn 1 idle
 *    `PlayerPhase`, followed by a fresh reboot picking `Restart Chapter` on slot 1.
 * 2. Title menu `MAIN_MENU_OPTION_RESUME` -> game-over (`EVFLAG_GAMEOVER`) -> `ProcScr_GameOverScreen`
 *    RGB/HBlank verification -> return to `gProcScr_TitleScreen` + `SONG_MAIN_THEME` and reopen
 *    `ProcScr_SaveMenu` on `START`, plus the 1500-frame idle timeout path (`counter2` 1500 -> -1).
 * 3. Two-pass [AllocationMeter] checks (0 B/frame) during steady idle on Prologue `PlayerPhase`,
 *    `gProcScr_SaveMenuPostChapter`, and `ProcScr_GameOverScreen` + fog scroll.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(600)
class PrologueCompleteWireTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val romFile = File(assets, "baserom.gba")
    private var cachedRomBytes: ByteArray? = null

    /** Releases cached ROM bytes after all tests in this class complete. */
    @AfterAll
    fun release() {
        cachedRomBytes = null
    }

    private fun romBytes(): ByteArray =
        cachedRomBytes ?: romFile.readBytes().also { cachedRomBytes = it }

    private fun available(): Boolean =
        ref.available && romFile.isFile && ProcArrayDump.romNames().isNotEmpty()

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

    private class KeyFeeder {
        var current: Any = ZERO_KEY
    }

    private fun bootRealTitle(storage: SaveStorage, feeder: KeyFeeder): Fe8Boot {
        val source: () -> Any = { feeder.current }
        @Suppress("UNCHECKED_CAST")
        return Fe8Boot(
            RomView.ofRom(romBytes()),
            source as () -> Int,
            RngService(),
            saveStorage = storage,
            realTitleMenu = true,
        )
    }

    private fun saveMenu(boot: Fe8Boot): Proc? =
        boot.engine.procs.firstOrNull { it.script?.name == "ProcScr_SaveMenu" }

    private fun liveNames(boot: Fe8Boot): List<String> =
        boot.engine.procs.mapNotNull { it.script?.name }

    private fun hasProc(boot: Fe8Boot, name: String): Boolean =
        boot.engine.procs.any { it.script?.name == name }

    private fun waitForTitleSaveMenu(boot: Fe8Boot, feeder: KeyFeeder): Proc {
        var guard = 0
        while (guard++ < 2500) {
            val menu = saveMenu(boot)
            val fadeIn = hasProc(boot, "ProcScr_BmFadeIN")
            if (menu != null && !fadeIn &&
                (menu.state as SaveMenuState).jumpLabel == SaveMenuNewGame.PL_MAIN_LOOP &&
                menu.idleCb != null
            ) {
                feeder.current = ZERO_KEY
                return menu
            }
            feeder.current = if (menu == null && guard % 8 in 2..3) BOXED_A else ZERO_KEY
            boot.frame()
        }
        error("ProcScr_SaveMenu did not settle within 2500 frames: ${liveNames(boot)}")
    }

    private fun resumeFromTitleMenu(boot: Fe8Boot, feeder: KeyFeeder) {
        val menu = waitForTitleSaveMenu(boot, feeder)
        val ms = menu.state as SaveMenuState
        assertEquals(
            PostSaveMenu.MAIN_MENU_OPTION_RESUME,
            ms.mainSelBitfile,
            "Resume Chapter is default when suspend save is valid",
        )
        // A -> scroll to slot select
        feeder.current = BOXED_A
        boot.frame()
        feeder.current = ZERO_KEY
        var guard = 0
        while (guard++ < 120 &&
            !(ms.jumpLabel == SaveMenuNewGame.PL_SAVE_SLOT_SEL && menu.idleCb != null)
        ) {
            boot.frame()
        }
        assertEquals(
            SaveMenuNewGame.PL_SAVE_SLOT_SEL,
            ms.jumpLabel,
            "Resume entered slot select",
        )
        // A -> ReadSuspendSave (GAME_ACTION_4)
        feeder.current = BOXED_A
        boot.frame()
        feeder.current = ZERO_KEY
        val gc = boot.engine.find(boot.control.script)!!
        guard = 0
        while (guard++ < 180 && (gc.state as GameControl.State).nextAction != 4) {
            boot.frame()
        }
        assertEquals(4, (gc.state as GameControl.State).nextAction, "nextAction == 4 (Resume)")
        // Wait for PlayerPhase main idle (scrCur == 16)
        guard = 0
        while (guard++ < 400 && boot.engine.find(boot.playerPhaseScript)?.scrCur != 16) {
            boot.frame()
        }
        assertEquals(
            16,
            boot.engine.find(boot.playerPhaseScript)?.scrCur,
            "resumed into Prologue Turn 1 PlayerPhase idle: ${liveNames(boot)}",
        )
    }

    private fun sramCopy(boot: Fe8Boot): ByteArray =
        ByteArray(Fe8SramLayout.SRAM_SIZE).also { boot.sram.copyOut(it) }

    private fun u16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)

    @Test
    fun `normal prologue win to post-chapter save, chapter 1 turn 1, and reboot reload`() {
        assumeTrue(available(), "reference data / ROM / nm file")
        val names = ProcArrayDump.romNames()
        val run = ref.run(RUN_END)
        val procs = run.watch("procs")
        val flagsWatch = run.watch("flags")
        val playStWatch = run.watch("gplayst")
        val resumeSram = ref.run(RUN_RESUME).sram("s01001")
        val storage = MemoryStorage(resumeSram)
        val feeder = KeyFeeder()
        val boot = bootRealTitle(storage, feeder)

        val stubs = TreeMap<Int, Int>()
        boot.onEventStub = { code -> stubs.merge(code, 1, Int::plus) }

        resumeFromTitleMenu(boot, feeder)
        assertEquals(0, boot.control.playSt.chapterIndex, "Prologue chapterIndex 0")
        assertEquals(1, boot.control.playSt.chapterTurnNumber, "Prologue turn 1")

        // Phase 1: Replay ram_trace_prologue_end from Prologue Turn 1 idle through Turn 3 boss kill
        // and EventScr_Prologue_EndingScene until gProcScr_SaveMenuPostChapter starts.
        val idleFrame = (1100 until 1525).first {
            ProcArrayDump.ofWatch(procs, it, names).find("gProcScr_PlayerPhase")?.scrCur == 16
        }
        val inputs = Array<Any>(run.inputs.size) { run.inputs[it] }

        var prevEvStart = 0
        var sawOneEnemyLeft = false
        var sawBossEvent = false
        var sawChai = false
        var bossWalkedTo96 = false
        var sawTurn3Idle = false
        var endingStartedAt = -1
        var prevAi = listOf(-1, -1, -1, -1)

        val gc = boot.engine.find(boot.control.script)!!
        var replayStep = 0
        while (replayStep < 9500) {
            val capStep = idleFrame + replayStep
            feeder.current = if (capStep < inputs.size) inputs[capStep] else ZERO_KEY
            boot.frame()
            replayStep++

            val ps = boot.control.playSt
            val evState = boot.eventEngine.findStd()?.state as? EventEngineProc
            val evStart = evState?.pEventStart ?: 0
            if (evStart != prevEvStart) {
                if (evStart == EVENT_ONE_ENEMY_LEFT &&
                    evState?.execType == EventConst.EV_EXEC_CUTSCENE
                ) {
                    sawOneEnemyLeft = true
                }
                if (evStart == EVENT_ONEILL_ATTACK) sawBossEvent = true
                if (evStart == EVENT_PROLOGUE_ENDING && endingStartedAt < 0) {
                    endingStartedAt = capStep
                }
                prevEvStart = evStart
            }
            val ai = listOf(
                boot.units.ai1(BOSS_ID), boot.units.aiAPc(BOSS_ID),
                boot.units.ai2(BOSS_ID), boot.units.aiBPc(BOSS_ID),
            )
            if (prevAi == listOf(6, 1, 3, 1) && ai == listOf(0, 0, 0, 0)) sawChai = true
            prevAi = ai
            if (boot.units.xPos(BOSS_ID) == 9 && boot.units.yPos(BOSS_ID) == 6) {
                bossWalkedTo96 = true
            }
            if (ps.chapterIndex == 0 && ps.chapterTurnNumber == 3 && ps.faction == 0 &&
                boot.engine.find(boot.playerPhaseScript)?.scrCur == 16
            ) {
                sawTurn3Idle = true
            }
            if (gc.child?.script?.name == SAVE_MENU_POST) break
        }

        assertTrue(sawOneEnemyLeft, "EventScr_Prologue_OneEnemyLeft ran")
        assertTrue(sawBossEvent, "EventScr_Prologue_ONeillAttack ran")
        assertTrue(sawChai, "CHAI updated boss AI")
        assertTrue(bossWalkedTo96, "boss walked to (9, 6)")
        assertTrue(sawTurn3Idle, "Prologue Turn 3 idle reached")
        assertTrue(endingStartedAt > 4800, "Prologue ending started at $endingStartedAt")
        assertFalse(boot.units.isValid(BOSS_ID), "O'Neill defeated")
        assertEquals(
            SAVE_MENU_POST,
            gc.child?.script?.name,
            "gProcScr_SaveMenuPostChapter started: ${liveNames(boot)}",
        )

        // Phase 2: Post-chapter save menu -> save to slot 1 (index 0) -> flush SRAM.
        val flushesBefore = storage.flushes
        var menuSteps = 0
        var menuShift = Int.MIN_VALUE
        var sramWriteAt = -1
        var prevSram = sramCopy(boot)
        while (menuSteps < 700) {
            menuSteps++
            feeder.current = if (menuShift == Int.MIN_VALUE) {
                ZERO_KEY
            } else {
                inputs[9444 + menuSteps + menuShift - 1]
            }
            boot.frame()
            if (menuShift == Int.MIN_VALUE && hasProc(boot, "ProcScr_BmFadeIN")) {
                menuShift = FADE_IN_POST_CAPTURE_FRAME - (9444 + menuSteps)
            }
            if (menuShift == Int.MIN_VALUE) continue
            val cap = 9444 + menuSteps + menuShift
            val cur = sramCopy(boot)
            if (sramWriteAt < 0 && !cur.contentEquals(prevSram)) sramWriteAt = cap
            prevSram = cur
            if (gc.child?.script?.name != SAVE_MENU_POST) break
        }
        assertTrue(gc.child?.script?.name != SAVE_MENU_POST, "post-chapter save menu ended")
        assertEquals(9800, sramWriteAt, "SRAM write landed at capture f9800")
        assertEquals(flushesBefore + 1, storage.flushes, "SaveStorage flushed once")
        assertTrue(boot.saveLib.isSaveValid(0), "slot 0 (UI slot 1) valid")
        assertEquals(0, boot.saveLib.readLastGameSaveId(), "last game save id == 0")
        assertFalse(boot.saveLib.isValidSuspendSave(3), "suspend save invalidated on save")

        val capSram = run.sram("s09802")
        assertArrayEquals(
            capSram.copyOfRange(0, Fe8SramLayout.HEADER_SIZE),
            storage.bytes.copyOfRange(0, Fe8SramLayout.HEADER_SIZE),
            "flushed SRAM global header matches s09802",
        )
        for (i in 0 until Fe8SramLayout.BLOCK_INFO_COUNT) {
            val o = Fe8SramLayout.blockInfoOffset(i)
            val diff = (0 until Fe8SramLayout.BLOCK_INFO_SIZE).filter {
                storage.bytes[o + it] != capSram[o + it]
            }
            val allowed = when (i) {
                0 -> setOf(12, 13, 14, 15) // checksum32
                3, 4 -> setOf(0, 2, 3, 7, 12, 13, 14, 15) // invalidated suspend descriptors
                else -> emptySet()
            }
            assertTrue(
                diff.all { it in allowed },
                "flushed SRAM block info $i diff=$diff vs s09802",
            )
        }
        val g0 = Fe8SramLayout.GAME0_OFFSET
        val gameDiff = (0 until Fe8SramLayout.GAME_SIZE).filter {
            storage.bytes[g0 + it] != capSram[g0 + it]
        }
        val allowedGameMasks = listOf(
            0..0x8F, 0x778..0x77F, 0x84B..0x87F, 0xCAC..0xCAE, 0xD6F..0xDAF,
        )
        assertEquals(
            emptyList<Int>(),
            gameDiff.filter { d -> allowedGameMasks.none { d in it } },
            "flushed slot 0 game block bytes outside masks differ vs s09802",
        )

        // Phase 3: Chapter 1 gProcScr_ChapterIntro (verify DISPCNT, BGCNT, tilemaps, palette) ->
        // Chapter 1 opening event -> Chapter 1 Turn 1 idle PlayerPhase.
        var capIntro = -1
        for (step in 9863..CH1_ENGINE_FRAME) {
            if (ProcArrayDump.ofWatch(procs, step, names).live
                .any { it.name?.endsWith("ChapterIntro") == true }
            ) {
                capIntro = step
                break
            }
        }
        assertTrue(capIntro > 0, "capture ChapterIntro step")

        val introCheckFrames = setOf(9900, 10000, 10100, 10200)
        val checkedIntroFrames = HashSet<Int>()
        var ch1Offset = Int.MIN_VALUE
        var engineAt = -1
        var n = 0
        while (n < 1200 && engineAt < 0) {
            n++
            feeder.current = if (ch1Offset == Int.MIN_VALUE) ZERO_KEY else inputs[n + ch1Offset - 1]
            boot.frame()
            if (ch1Offset == Int.MIN_VALUE && hasProc(boot, "gProcScr_ChapterIntro")) {
                ch1Offset = capIntro - n
            }
            if (ch1Offset == Int.MIN_VALUE) continue
            val cap = n + ch1Offset + INTRO_LAG
            if (cap in introCheckFrames) {
                assertDisplayMatchesCapture(
                    boot, run, "f%05d".format(cap),
                    fadeTolerance = if (cap == 10100 || cap == 10200) 1 else 0,
                )
                checkedIntroFrames += cap
            }
            if (hasProc(boot, "ProcScr_StdEventEngine")) engineAt = n
        }
        assertTrue(engineAt > 0, "Chapter 1 beginning event started")
        assertEquals(introCheckFrames, checkedIntroFrames, "all ChapterIntro frames checked")
        ch1Offset = CH1_ENGINE_FRAME - engineAt

        var idleAt = -1
        var m = engineAt
        while (idleAt < 0 && m + ch1Offset < LAST_CH1_INPUT) {
            m++
            feeder.current = inputs[m + ch1Offset - 1]
            boot.frame()
            val phase = boot.engine.find(boot.playerPhaseScript)
            if (boot.eventEngine.findStd() == null && phase?.scrCur == 16) idleAt = m
        }
        assertTrue(idleAt > 0, "Chapter 1 Turn 1 PlayerPhase idle reached")
        feeder.current = ZERO_KEY
        repeat(30) { boot.frame() }

        assertEquals(emptyMap<Int, Int>(), stubs.toMap(), "no event stubs ran")
        val ch1Diffs = compareChapter1Idle(boot, run, flagsWatch, playStWatch)
        assertEquals(emptyList<String>(), ch1Diffs, "Chapter 1 Turn 1 idle vs r25510")

        boot.render()
        assertTrue(
            boot.screen.pixels.any { (it and 0xFFFFFF) != 0 },
            "Chapter 1 Turn 1 rendered RGB pixels are non-blank",
        )

        // Phase 4: Boot a second Fe8Boot(realTitleMenu = true) from the saved SaveStorage, pick
        // Restart Chapter on slot 1 (index 0), and confirm Chapter 1 starts cleanly.
        val feeder2 = KeyFeeder()
        val reloaded = bootRealTitle(storage, feeder2)
        val menu2 = waitForTitleSaveMenu(reloaded, feeder2)
        val ms2 = menu2.state as SaveMenuState
        assertTrue(reloaded.saveLib.isSaveValid(0), "slot 0 valid on reboot")
        assertEquals(
            PostSaveMenu.MAIN_MENU_OPTION_RESUME,
            ms2.mainSelBitfile,
            "Resume Chapter is index 0 because Chapter 1 Turn 1 auto-suspended",
        )
        // DOWN -> Restart Chapter (index 1)
        feeder2.current = BOXED_DOWN
        reloaded.frame()
        feeder2.current = ZERO_KEY
        repeat(6) { reloaded.frame() }
        assertEquals(1, ms2.mainSelect, "DOWN moved cursor to Restart Chapter")

        // A -> scroll to slot select
        feeder2.current = BOXED_A
        reloaded.frame()
        feeder2.current = ZERO_KEY
        var guard = 0
        while (guard++ < 120 &&
            !(ms2.jumpLabel == SaveMenuNewGame.PL_SAVE_SLOT_SEL && menu2.idleCb != null)
        ) {
            reloaded.frame()
        }
        assertEquals(SaveMenuNewGame.PL_SAVE_SLOT_SEL, ms2.jumpLabel, "Restart slot select")
        assertEquals(0, ms2.susSlot, "slot 0 (UI slot 1) selected")

        // A -> open MSG_882 overwrite-suspend confirm box (cursorConfig = 2, Cancel)
        feeder2.current = BOXED_A
        reloaded.frame()
        feeder2.current = ZERO_KEY
        guard = 0
        while (guard++ < 60 && ms2.cursorConfig != 2) {
            reloaded.frame()
        }
        assertEquals(2, ms2.cursorConfig, "Restart confirm box opened on Cancel")
        repeat(6) { reloaded.frame() }

        // LEFT -> focus Yes (cursorConfig = 1), then A -> ReadGameSave(0)
        feeder2.current = BOXED_LEFT
        reloaded.frame()
        feeder2.current = ZERO_KEY
        repeat(6) { reloaded.frame() }
        assertEquals(1, ms2.cursorConfig, "LEFT focused Yes on confirm box")

        feeder2.current = BOXED_A
        reloaded.frame()
        feeder2.current = ZERO_KEY
        val gc2 = reloaded.engine.find(reloaded.control.script)!!
        guard = 0
        while (guard++ < 180 && (gc2.state as GameControl.State).nextAction != 1) {
            reloaded.frame()
        }
        assertEquals(1, (gc2.state as GameControl.State).nextAction, "ReadGameSave(0) ran")

        guard = 0
        while (guard++ < 1200 && reloaded.eventEngine.findStd() == null) {
            feeder2.current = if (guard % 8 in 2..3) BOXED_A else ZERO_KEY
            reloaded.frame()
        }
        assertNotNull(reloaded.eventEngine.findStd(), "reloaded Chapter 1 event started")
        assertEquals(1, reloaded.control.playSt.chapterIndex, "reloaded chapterIndex == 1")
        assertTrue(hasProc(reloaded, "gProc_BMapMain"), "Chapter 1 map active on reload")
        reloaded.render()
        assertTrue(
            reloaded.screen.pixels.any { (it and 0xFFFFFF) != 0 },
            "reloaded Chapter 1 rendered frame non-blank",
        )
    }

    private fun assertDisplayMatchesCapture(
        boot: Fe8Boot,
        run: ReferenceData.Run,
        dump: String,
        fadeTolerance: Int = 0,
    ) {
        val hw = boot.ui.env.hardware
        val io = run.region(dump, "io")
        val vr = run.region(dump, "vram")
        val pal = run.region(dump, "pal")
        assertEquals(u16(io, 0), hw.lcd.dispcnt and 0xFFFF, "$dump DISPCNT")
        for (bg in 0..3) {
            assertEquals(u16(io, 8 + 2 * bg), hw.lcd.bgCnt[bg] and 0xFFFF, "$dump BG${bg}CNT")
            val base = ((u16(io, 8 + 2 * bg) shr 8) and 31) * 0x800
            for (t in 0 until 0x400) {
                val want = u16(vr, base + t * 2)
                val got = u16(hw.vram, base + t * 2)
                assertEquals(want, got, "$dump BG$bg tilemap[$t]")
            }
        }
        for (c in 0 until 512) {
            val want = u16(pal, c * 2)
            val got = hw.palette[c].toInt() and 0xFFFF
            if (fadeTolerance == 0) {
                assertEquals(want, got, "$dump palette[$c]")
            } else {
                val bank = c / 16
                val allowedBank = bank in 4..5 || bank in 14..15 || bank == 18
                if (!allowedBank) {
                    assertEquals(want, got, "$dump palette[$c]")
                } else {
                    val maxCh = maxOf(
                        kotlin.math.abs((want and 31) - (got and 31)),
                        kotlin.math.abs(((want shr 5) and 31) - ((got shr 5) and 31)),
                        kotlin.math.abs(((want shr 10) and 31) - ((got shr 10) and 31)),
                    )
                    assertTrue(
                        maxCh <= fadeTolerance,
                        "$dump palette[$c] channel diff $maxCh > $fadeTolerance",
                    )
                }
            }
        }
    }

    private fun compareChapter1Idle(
        boot: Fe8Boot,
        run: ReferenceData.Run,
        flagsWatch: gba.testkit.WatchTrace,
        playStWatch: gba.testkit.WatchTrace,
    ): List<String> {
        val d = ArrayList<String>()
        val ew = run.region("f$FINAL_CH1", "ewram")
        val want = UnitTable(RomView.ofRom(ByteArray(0))).also { it.loadFrom(ew) }
        for (id in 1..0xBF) {
            if (id == 0x40) continue
            if (want.isValid(id) != boot.units.isValid(id)) {
                d += "unit 0x${id.toString(16)} valid got ${boot.units.isValid(id)} " +
                    "want ${want.isValid(id)}"
                continue
            }
            if (!want.isValid(id)) continue
            val o = want.unitOffset(id)
            for (i in 0 until UnitTable.UNIT_SIZE) {
                if (i in 0x3C..0x3F) continue
                val w = want.bytes[o + i].toInt() and 0xFF
                val g = boot.units.bytes[o + i].toInt() and 0xFF
                if (w != g) {
                    d += "unit 0x${id.toString(16)}+0x${i.toString(16)} " +
                        "got %02X want %02X".format(g, w)
                }
            }
        }
        val map = boot.battleBmMap
        for ((name, ptrAddr, pool) in listOf(
            Triple("gBmMapUnit", ADDR_MAP_UNIT, map.unit),
            Triple("gBmMapOther", ADDR_MAP_OTHER, map.other),
        )) {
            val ptr = u32(ew, ptrAddr - EWRAM)
            for (y in 0 until map.sizeY) {
                val row = u32(ew, ptr + 4 * y - EWRAM) - EWRAM
                for (x in 0 until map.sizeX) {
                    val w = ew[row + x].toInt() and 0xFF
                    if (w != pool[y, x]) d += "$name($x,$y) got ${pool[y, x]} want $w"
                }
            }
        }
        val capFlags = flagsWatch.step(FINAL_CH1)
        val gotFlags = ByteArray(capFlags.size)
        boot.flags.copyOut(gotFlags)
        for (i in gotFlags.indices) {
            if (gotFlags[i] != capFlags[i]) {
                d += "flag byte $i got %02X want %02X".format(gotFlags[i], capFlags[i])
            }
        }
        val wantPs = PlaySt().also { it.decode(playStWatch.step(FINAL_CH1), 0) }
        val gotPs = boot.control.playSt
        fun fields(p: PlaySt) = listOf(
            p.chapterIndex, p.chapterTurnNumber, p.faction, p.chapterStateBits,
            p.chapterVisionRange, p.chapterWeatherId, p.tutorialCounter, p.tutorialExecType,
        )
        if (fields(wantPs) != fields(gotPs)) {
            d += "gPlaySt ${fields(gotPs)} want ${fields(wantPs)}"
        }
        return d
    }

    private class GameOverSetup(
        val boot: Fe8Boot,
        val feeder: KeyFeeder,
        val run: ReferenceData.Run,
        val inputs: Array<Any>,
        val startFrame: Int,
    )

    private fun bootToGameOverStart(): GameOverSetup {
        val run = ref.run(RUN_GAMEOVER)
        val trace = run.watch("procs")
        val names = ProcArrayDump.romNames()
        val idleFrame = (1100 until 1525).first {
            ProcArrayDump.ofWatch(trace, it, names).find("gProcScr_PlayerPhase")?.scrCur == 16
        }
        val capEdges = ArrayList<Int>()
        var wasIdle = false
        for (st in idleFrame..2900) {
            val idle = ProcArrayDump.ofWatch(trace, st, names)
                .find("gProcScr_PlayerPhase")?.scrCur == 16
            if (idle && !wasIdle) capEdges.add(st)
            wasIdle = idle
        }
        check(capEdges.size >= 3) { "capture idle edges: $capEdges" }

        val inputs = Array<Any>(run.inputs.size) { run.inputs[it] }
        val storage = MemoryStorage(ref.run(RUN_RESUME).sram("s01001"))
        val feeder = KeyFeeder()
        val boot = bootRealTitle(storage, feeder)

        resumeFromTitleMenu(boot, feeder)
        // Edge 0: Turn 1 idle already reached inside resumeFromTitleMenu.
        var edge = 1
        var shift = capEdges[0]
        var frame = 0
        var portIdle = true
        var started = -1
        while (frame < GAMEOVER_START_LIMIT && started < 0) {
            val idx = frame + shift
            feeder.current = if (idx in inputs.indices) inputs[idx] else ZERO_KEY
            boot.frame()
            frame++
            val idle = boot.engine.find(boot.playerPhaseScript)?.scrCur == 16
            if (idle && !portIdle) {
                if (edge < 3) shift = capEdges[edge] - frame
                if (edge == 2) boot.flags.setFlag(EVFLAG_GAMEOVER)
                edge++
            }
            portIdle = idle
            if (hasProc(boot, "ProcScr_BmGameOver")) started = frame
        }
        check(started > 0) {
            "ProcScr_BmGameOver did not start within $GAMEOVER_START_LIMIT frames"
        }
        return GameOverSetup(boot, feeder, run, inputs, started)
    }

    private fun far(a: Int, b: Int): Boolean {
        for (shift in intArrayOf(0, 8, 16)) {
            val d = ((a shr shift) and 255) - ((b shr shift) and 255)
            if (d > CHANNEL_TOLERANCE || d < -CHANNEL_TOLERANCE) return true
        }
        return false
    }

    @Test
    fun `normal prologue game over dismiss and timeout return to title and reopen menu`() {
        assumeTrue(available(), "reference data / ROM / nm file")

        // Part A: A-button dismiss -> RGB/HBlank match -> return to title + main theme -> START
        // reopens ProcScr_SaveMenu cleanly.
        val aSetup = bootToGameOverStart()
        val boot = aSetup.boot
        val run = aSetup.run
        boot.clock.set(run.watch("clock").u32(GAME_OVER_STEP, 0).toLong() and 0xFFFFFFFFL)

        var sawGameOverScreen = false
        var sawRandomScroll = false
        var rgbCompared = 0
        var maxDiff = 0
        var returnedToTitleAt = -1
        var mainThemeAt = -1

        for (k in 1..GAMEOVER_AFTER_START) {
            val idx = GAME_OVER_STEP + k - 1
            aSetup.feeder.current =
                if (idx in aSetup.inputs.indices) aSetup.inputs[idx] else ZERO_KEY
            boot.frame()
            val step = GAME_OVER_STEP + k
            if (hasProc(boot, "ProcScr_GameOverScreen")) sawGameOverScreen = true
            if (hasProc(boot, "ProcScr_GameOverScreen_RandomScroll")) sawRandomScroll = true
            if (hasProc(boot, "gProcScr_TitleScreen") && returnedToTitleAt < 0) {
                returnedToTitleAt = step
            }
            if (returnedToTitleAt >= 0 && boot.control.sound.songId == SONG_MAIN_THEME &&
                mainThemeAt < 0
            ) {
                mainThemeAt = step
            }
            if (step in 5960..6290) {
                boot.render()
                val key = "f%05d".format(step + 1)
                if (run.dumps.containsKey(key)) {
                    val rgb = run.frameRgb(key)
                    var diff = 0
                    for (p in 0 until 240 * 160) {
                        val got = boot.screen.pixels[(p / 240) * boot.screen.width + p % 240]
                        val want = ((rgb[p * 3].toInt() and 255) shl 16) or
                            ((rgb[p * 3 + 1].toInt() and 255) shl 8) or
                            (rgb[p * 3 + 2].toInt() and 255)
                        if (far(got, want)) diff++
                    }
                    maxDiff = maxOf(maxDiff, diff)
                    assertTrue(
                        diff <= MAX_GAMEOVER_FRAME_DIFF,
                        "f$step GameOver RGB diff=$diff (limit $MAX_GAMEOVER_FRAME_DIFF)",
                    )
                    rgbCompared++
                }
            }
        }
        assertTrue(sawGameOverScreen, "ProcScr_GameOverScreen ran")
        assertTrue(sawRandomScroll, "ProcScr_GameOverScreen_RandomScroll ran")
        assertTrue(rgbCompared > 80, "compared $rgbCompared GameOver frames (maxDiff=$maxDiff)")
        assertFalse(hasProc(boot, "ProcScr_GameOverScreen"), "GameOverScreen ended")
        assertFalse(hasProc(boot, "ProcScr_GameOverScreen_RandomScroll"), "RandomScroll ended")
        assertTrue(returnedToTitleAt > 0, "returned to gProcScr_TitleScreen at $returnedToTitleAt")
        assertEquals(GAME_OVER_STEP + 464, mainThemeAt, "SONG_MAIN_THEME started at f6297")

        // Press START on gProcScr_TitleScreen and verify ProcScr_SaveMenu re-opens cleanly.
        aSetup.feeder.current = ZERO_KEY
        repeat(20) { boot.frame() }
        aSetup.feeder.current = BOXED_START
        repeat(3) { boot.frame() }
        aSetup.feeder.current = ZERO_KEY
        var guard = 0
        while (guard++ < 300) {
            val m = saveMenu(boot)
            val fadeIn = hasProc(boot, "ProcScr_BmFadeIN")
            if (m != null && !fadeIn &&
                (m.state as SaveMenuState).jumpLabel == SaveMenuNewGame.PL_MAIN_LOOP &&
                m.idleCb != null
            ) {
                break
            }
            boot.frame()
        }
        val reopened = saveMenu(boot)
        assertNotNull(reopened, "ProcScr_SaveMenu reopened after START on TitleScreen")
        val ms = reopened!!.state as SaveMenuState
        assertEquals(SaveMenuNewGame.PL_MAIN_LOOP, ms.jumpLabel, "reopened SaveMenu at main loop")
        assertEquals(
            PostSaveMenu.MAIN_MENU_OPTION_RESUME,
            ms.mainSelBitfile,
            "reopened SaveMenu keeps Resume option",
        )
        boot.render()
        assertTrue(
            boot.screen.pixels.any { (it and 0xFFFFFF) != 0 },
            "reopened SaveMenu screen non-blank",
        )

        // Part B: Idle timeout (no keys pressed during game-over) -> counter2 1499 -> -1 -> title.
        val bSetup = bootToGameOverStart()
        val bBoot = bSetup.boot
        bSetup.feeder.current = ZERO_KEY
        var seen1499 = false
        var seen0 = false
        var seenNeg1 = false
        var screenStart = -1
        var screenEnd = -1
        var sawTitleB = false
        var sawMainThemeB = false

        for (k in 1..GAMEOVER_TIMEOUT_WINDOW) {
            bBoot.frame()
            val screenProc = bBoot.engine.procs.firstOrNull {
                it.script?.name == "ProcScr_GameOverScreen"
            }
            if (screenProc != null) {
                if (screenStart < 0) screenStart = k
                val st = screenProc.state as fe8.game.bm.GameOverScreen.State
                if (st.counter2 == 1499) seen1499 = true
                if (st.counter2 == 0) seen0 = true
                if (st.counter2 == -1) seenNeg1 = true
            } else if (screenStart >= 0 && screenEnd < 0) {
                screenEnd = k
            }
            if (hasProc(bBoot, "gProcScr_TitleScreen")) sawTitleB = true
            if (sawTitleB && bBoot.control.sound.songId == SONG_MAIN_THEME) {
                sawMainThemeB = true
                break
            }
        }
        assertTrue(seen1499, "timeout path entered idle with counter2 = 1499")
        assertTrue(seen0, "timeout path decremented counter2 to 0")
        assertTrue(seenNeg1, "timeout path hit counter2 == -1")
        assertTrue(screenEnd > screenStart, "GameOverScreen ended after timeout")
        assertFalse(hasProc(bBoot, "ProcScr_GameOverScreen"), "GameOverScreen gone")
        assertFalse(hasProc(bBoot, "ProcScr_GameOverScreen_RandomScroll"), "RandomScroll gone")
        assertTrue(sawTitleB, "timeout returned to gProcScr_TitleScreen")
        assertTrue(sawMainThemeB, "timeout started SONG_MAIN_THEME (0x43)")
    }

    @Test
    @Tag("serial")
    fun `steady idle on prologue map, post-chapter save menu, and game over allocates 0 B`() {
        assumeTrue(AllocationMeter.supported && available(), "allocation meter / reference data")

        val map1 = measurePrologueMapIdle()
        val map2 = measurePrologueMapIdle()
        val mapWorst = map1.indices.maxOf { minOf(map1[it], map2[it]) }
        assertEquals(0L, mapWorst, "Prologue PlayerPhase idle worst min-pass alloc = $mapWorst B")

        val save1 = measurePostChapterSaveMenuIdle()
        val save2 = measurePostChapterSaveMenuIdle()
        val saveWorst = save1.indices.maxOf { minOf(save1[it], save2[it]) }
        assertEquals(0L, saveWorst, "SaveMenuPostChapter idle worst min-pass alloc = $saveWorst B")

        val go1 = measureGameOverIdle()
        val go2 = measureGameOverIdle()
        val goWorst = go1.indices.maxOf { minOf(go1[it], go2[it]) }
        assertEquals(0L, goWorst, "GameOverScreen idle+fog worst min-pass alloc = $goWorst B")
    }

    private fun measurePrologueMapIdle(): LongArray {
        val storage = MemoryStorage(ref.run(RUN_RESUME).sram("s01001"))
        val feeder = KeyFeeder()
        val boot = bootRealTitle(storage, feeder)
        boot.gpuFrame
        resumeFromTitleMenu(boot, feeder)
        feeder.current = ZERO_KEY
        repeat(10) {
            boot.frame()
            boot.pack()
        }
        val bytes = LongArray(ALLOC_WINDOW)
        for (i in bytes.indices) {
            val before = AllocationMeter.current()
            boot.frame()
            boot.pack()
            bytes[i] = AllocationMeter.current() - before
        }
        return bytes
    }

    private fun measurePostChapterSaveMenuIdle(): LongArray {
        val run = ref.run(RUN_END)
        val procs = run.watch("procs")
        val names = ProcArrayDump.romNames()
        val idleFrame = (1100 until 1525).first {
            ProcArrayDump.ofWatch(procs, it, names).find("gProcScr_PlayerPhase")?.scrCur == 16
        }
        val inputs = Array<Any>(run.inputs.size) { run.inputs[it] }
        val storage = MemoryStorage(ref.run(RUN_RESUME).sram("s01001"))
        val feeder = KeyFeeder()
        val boot = bootRealTitle(storage, feeder)
        boot.gpuFrame
        resumeFromTitleMenu(boot, feeder)

        val gc = boot.engine.find(boot.control.script)!!
        var replayStep = 0
        while (replayStep < 9500 && gc.child?.script?.name != SAVE_MENU_POST) {
            val capStep = idleFrame + replayStep
            feeder.current = if (capStep < inputs.size) inputs[capStep] else ZERO_KEY
            boot.frame()
            replayStep++
        }
        check(gc.child?.script?.name == SAVE_MENU_POST) { "did not reach SaveMenuPostChapter" }

        // Align with BmFadeIN (f9461) and pass the two one-time AP cache frames (f9503, f9513).
        var menuSteps = 0
        var shift = Int.MIN_VALUE
        while (menuSteps < 200) {
            menuSteps++
            feeder.current = if (shift == Int.MIN_VALUE) {
                ZERO_KEY
            } else {
                inputs[9444 + menuSteps + shift - 1]
            }
            boot.frame()
            boot.pack()
            if (shift == Int.MIN_VALUE && hasProc(boot, "ProcScr_BmFadeIN")) {
                shift = FADE_IN_POST_CAPTURE_FRAME - (9444 + menuSteps)
            }
            if (shift != Int.MIN_VALUE && 9444 + menuSteps + shift >= 9520) break
        }
        feeder.current = ZERO_KEY
        val bytes = LongArray(75)
        for (i in bytes.indices) {
            val before = AllocationMeter.current()
            boot.frame()
            boot.pack()
            bytes[i] = AllocationMeter.current() - before
        }
        return bytes
    }

    private fun measureGameOverIdle(): LongArray {
        val setup = bootToGameOverStart()
        val boot = setup.boot
        boot.gpuFrame
        boot.clock.set(setup.run.watch("clock").u32(GAME_OVER_STEP, 0).toLong() and 0xFFFFFFFFL)
        for (k in 1..295) {
            val idx = GAME_OVER_STEP + k - 1
            setup.feeder.current = if (idx in setup.inputs.indices) setup.inputs[idx] else ZERO_KEY
            boot.frame()
            boot.pack()
        }
        setup.feeder.current = ZERO_KEY
        val bytes = LongArray(ALLOC_WINDOW)
        for (i in bytes.indices) {
            val before = AllocationMeter.current()
            boot.frame()
            boot.pack()
            bytes[i] = AllocationMeter.current() - before
        }
        return bytes
    }

    private companion object {
        const val RUN_RESUME = "ram_trace_prologue_resume"
        const val RUN_END = "ram_trace_prologue_end"
        const val RUN_GAMEOVER = "ram_trace_prologue_gameover"
        const val BOSS_ID = 0x81
        const val EVENT_ONE_ENEMY_LEFT = 0x089EF0D8
        const val EVENT_ONEILL_ATTACK = 0x089EF12C
        const val EVENT_PROLOGUE_ENDING = 0x089EF164
        const val SAVE_MENU_POST = "gProcScr_SaveMenuPostChapter"
        const val FADE_IN_POST_CAPTURE_FRAME = 9461
        const val CH1_ENGINE_FRAME = 10298
        const val INTRO_LAG = 3
        const val LAST_CH1_INPUT = 25580
        const val FINAL_CH1 = 25510
        const val EWRAM = 0x02000000
        const val ADDR_MAP_UNIT = 0x0202E4D8
        const val ADDR_MAP_OTHER = 0x0202E4F0
        const val GAME_OVER_STEP = 5833
        const val GAMEOVER_START_LIMIT = 4000
        const val GAMEOVER_AFTER_START = 480
        const val GAMEOVER_TIMEOUT_WINDOW = 2200
        const val EVFLAG_GAMEOVER = 0x65
        const val SONG_MAIN_THEME = 0x43
        const val CHANNEL_TOLERANCE = 24
        const val MAX_GAMEOVER_FRAME_DIFF = 100
        const val ALLOC_WINDOW = 90
        val ZERO_KEY: Any = 0
        val BOXED_A: Any = 0x01
        val BOXED_START: Any = 0x08
        val BOXED_LEFT: Any = 0x20
        val BOXED_DOWN: Any = 0x80
    }
}
