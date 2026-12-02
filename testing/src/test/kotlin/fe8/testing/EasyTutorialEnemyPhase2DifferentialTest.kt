package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.AiIntStep
import fe8.game.bm.AiProcStep
import fe8.game.bm.AiStep
import fe8.game.bm.BMapMain
import fe8.game.bm.BattleMapNodes
import fe8.game.bm.BmMap
import fe8.game.bm.BmSt
import fe8.game.bm.CamMove
import fe8.game.bm.ChapterData
import fe8.game.bm.CpPhase
import fe8.game.bm.EntityBmMaps
import fe8.game.bm.MapTraps
import fe8.game.bm.PhaseIntro
import fe8.game.bm.PhaseStartEnd
import fe8.game.bm.PhaseTargets
import fe8.game.bm.PlaySt
import fe8.game.bm.ResetCursorPosition
import fe8.game.bm.SelectTargets
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.event.EventEngine
import fe8.game.event.EventEngineHooks
import fe8.game.event.EventEngineProc
import fe8.game.event.EventInfoHooks
import fe8.game.event.EventInfos
import fe8.game.event.EventScrCore
import fe8.game.event.EventState
import fe8.game.event.ScriptMemory
import fe8.game.flags.Fe8EventFlags
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.core.flags.EventFlags
import gbafe.core.rng.RngService
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.render.BgHardware
import gbafe.render.OamBuffer
import gbafe.render.SpriteLayers
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * `PC-10q` against `ram_trace_newgame_easy`, frames `f25045..25148`: Easy Enemy Phase 2 with no
 * AI action, followed by the empty Green phase, `UpdateTraps`, and the transition to Player Phase
 * turn 3 (`f25148`).
 *
 * - `ResetCursorPosition` (`f25045 -> f25046`): `GetEnemyStartCursorPosition` moves the cursor
 *   from `(9, 5)` to O'Neill (`0x81`, `CA_BOSS`) at `(10, 8)`.
 * - `ProcScr_PhaseIntro` (`f25046..25115`): enemy banner (`IMG_ENEMY` / `PAL_ENEMY` in VRAM/pal
 *   and BG0/BG1 tilemaps, `altBlend*`, LCD registers, child proc timers across `r25050..r25110`).
 * - Red `CpPhase` / `CpOrder` / `CpDecide` (`f25122..25125`): O'Neill (`0x81`, `ai1=6, ai2=3`)
 *   starts with `ai_a_pc=1, ai_b_pc=1`, runs `AI_CMD_GOTO(0)` -> `AI_CMD_NOP` / `AI_CMD_NOP_0E`
 *   back to `pc=1`, sets `US_HAS_MOVED_AI`, holds with NO `CpPerform` spawned (`gAiDecision`
 *   cleared, zero RNG draws, zero movement, zero HP changes).
 * - Red `BerserkCpPhase` (`f25127..25128`): runs and ends with no berserk units.
 * - Faction `0x80 -> 0x40` at `f25130`: `ClearActiveFactionGrayedStates` clears `US_HAS_MOVED_AI`
 *   on O'Neill without calling `PidStatsSubFavval08`, `RunPhaseSwitchEvents` starts nothing,
 *   `ResetCursorPosition` and `PhaseIntro_EndIfNoUnits` end immediately on the empty green faction.
 * - Empty green `CpPhase` (`f25139..25141`): `BuildAiUnitList` returns 0, `aiState.units` and
 *   `unitIt` remain untouched (`[0x81, 0, 0x83, ...]`, `unitIt = 1`), no `CpDecide` starts.
 * - Green `BerserkCpPhase` (`f25143..25144`): runs and ends with no berserk units.
 * - `UpdateTraps` (`f25146..25147`): `TrapDamageDisplay_Check` reads leftover target `0x82` into
 *   `gActionData.subjectIndex` and ends immediately.
 * - Turn `2 -> 3` (`f25148`): `BmMain_ChangePhase` switches `0x40 -> 0x00`, increments turn `2 -> 3`,
 *   and dispatches `0x089EF254` (`EV_EXEC_CUTSCENE`).
 * - Zero unit movement, zero HP changes, and zero flag changes across `f25046..25147`.
 */
@Timeout(300)
class EasyTutorialEnemyPhase2DifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    @Test
    fun `capture invariants hold across f25046 to f25148`() {
        val r = rig()
        val baseBlue = r.blueWatch.step(SEED)
        val baseFlags = r.flagsWatch.step(SEED)
        val baseRng = r.rngWatch.step(SEED)
        val baseRed = r.redWatch.step(SEED)

        for (f in FIRST..25147) {
            assertArrayEquals(baseBlue, r.blueWatch.step(f), "blue unchanged f$f")
            assertArrayEquals(baseFlags, r.flagsWatch.step(f), "flags unchanged f$f")
            assertArrayEquals(baseRng, r.rngWatch.step(f), "rng unchanged f$f")
            // Only red[0].state bit 0x400 (US_HAS_MOVED_AI) changes at f25123..25129.
            val red = r.redWatch.step(f)
            assertEquals(10, red[0x10].toInt() and 0xFF, "O'Neill x f$f")
            assertEquals(8, red[0x11].toInt() and 0xFF, "O'Neill y f$f")
            assertEquals(23, red[0x13].toInt() and 0xFF, "O'Neill HP f$f")
            val wantState = if (f in 25123..25129) 0x400 else 0
            assertEquals(wantState, r.redWatch.u32(f, 0x0C), "O'Neill state f$f")
            for (b in 0 until UnitTable.UNIT_SIZE) {
                if (b in 0x0C..0x0F) continue
                assertEquals(baseRed[b], red[b], "O'Neill +0x${b.toString(16)} f$f")
            }
            for (slot in 1 until 50) {
                assertEquals(0, r.redWatch.u32(f, slot * UnitTable.UNIT_SIZE), "empty red[$slot] f$f")
            }
            for (b in UnitTable.UNIT_SIZE until red.size) {
                assertEquals(baseRed[b], red[b], "red byte $b unchanged f$f")
            }
        }
        // Turn 3 starts at f25148 (flags still unchanged at f25147, turn 2 -> 3 at f25148).
        assertEquals(0x80, r.gplayst.u8(25129, PLAYST_FACTION), "f25129 faction")
        assertEquals(0x40, r.gplayst.u8(25130, PLAYST_FACTION), "f25130 faction")
        assertEquals(2, r.gplayst.u16(25147, PLAYST_TURN), "f25147 turn")
        assertEquals(0x00, r.gplayst.u8(25148, PLAYST_FACTION), "f25148 faction")
        assertEquals(3, r.gplayst.u16(25148, PLAYST_TURN), "f25148 turn")
    }

    @Test
    @VerifiesPort(
        "PhaseIntro_InitGraphics", "PhaseIntro_EndIfNoUnits", "GetEnemyStartCursorPosition",
        "ProcFun_ResetCursorPosition", "AiTryExecScriptA", "AiTryExecScriptB",
        "AiScriptCmd_03_Goto", "DecideScriptA", "DecideScriptB", "TrapDamageDisplay_Check",
    )
    fun `direct subsystem port matches Enemy Phase 2 through Turn 3 transition`() {
        val r = rig()
        val s = r.seedDirect(SEED)

        // Frame 1 (capture f25046): ResetCursorPosition moves cursor (9,5) -> (10,8), PhaseIntro starts.
        s.step()
        assertEquals(10, s.bm.playerCursorX, "f25046 cursor X")
        assertEquals(8, s.bm.playerCursorY, "f25046 cursor Y")
        assertNotNull(s.engine.find(s.intro.script), "f25046 PhaseIntro live")
        assertNull(s.engine.find(s.reset.script), "f25046 ResetCursorPosition ended")
        s.compareIntro(25046)

        // Check PhaseIntro VRAM & palettes against f25150 (enemy banner assets remain loaded).
        val vram150 = r.run.region("f25150", "vram")
        val pal150 = r.run.region("f25150", "pal")
        val scratch = ByteArray(0x8000)
        val enemyImgBytes = r.rom.decompressInto(IMG_ENEMY, scratch, 0)
        for (i in 0x140 * 0x20 until 0x140 * 0x20 + enemyImgBytes) {
            assertEquals(vram150[i], s.hw.vram[i], "enemy banner VRAM +0x${i.toString(16)}")
        }
        for (bank in intArrayOf(5, 18)) {
            for (c in 0 until 16) {
                val idx = bank * 16 + c
                assertEquals(
                    u16(pal150, 2 * idx), s.hw.palette[idx].toInt() and 0xFFFF,
                    "enemy banner pal $bank/$c",
                )
            }
        }

        // Frames f25047..25115: PhaseIntro matches 1:1 with the capture.
        for (f in 25047..25115) {
            s.step()
            s.compareIntro(f)
            if (f % 10 == 0) s.compareIntroRegion(f)
        }
        // f25116: PhaseIntro ends; f25117..25121: 4 display inits + blocking ResetCursorPosition.
        for (f in 25116..25121) {
            s.step()
            assertNull(s.engine.find(s.intro.script), "f$f PhaseIntro ended")
        }
        assertEquals(0x80, s.playSt.faction, "still red before CpPhase")

        // f25122 in port: CpPhase starts, CpOrder builds [0x81, 0], CpDecide decides for O'Neill
        // (ai_a_pc 1->0->1, ai_b_pc 1->0->1), sets US_HAS_MOVED_AI, spawns NO CpPerform, and ends.
        s.step()
        assertNotNull(s.engine.find(s.cp.phaseScript), "CpPhase live after start")
        assertNotNull(s.engine.find(s.cp.orderScript), "CpOrder live")
        assertNull(s.engine.find(s.cp.decide.script), "CpDecide ended in 1 pass (no CpPerform)")
        assertEquals(0, s.performCalls, "no CpPerform spawned")
        assertEquals(0, s.suspendCallsInDecide, "no CpDecide_Suspend called")
        assertEquals(0x400, s.units.state(0x81) and 0x400, "O'Neill US_HAS_MOVED_AI set")
        assertEquals(1, s.units.aiAPc(0x81), "O'Neill ai_a_pc returned to 1")
        assertEquals(1, s.units.aiBPc(0x81), "O'Neill ai_b_pc returned to 1")

        // Advance until red CpPhase ends (port frame 25125 -> 1 frame ahead of GBA's f25126).
        while (s.engine.find(s.cp.phaseScript) != null) s.step()
        assertEquals(0, s.cp.aiState.flags, "AiPhaseCleanup cleared flags after red CpPhase")

        // Red BerserkCpPhase: runs and ends without starting CpDecide.
        s.step()
        assertNotNull(s.engine.find(s.cp.berserkPhaseScript), "red BerserkCpPhase live")
        assertEquals(0x04, s.cp.aiState.flags, "AI_FLAG_BERSERKED set")
        assertNull(s.engine.find(s.cp.decide.script), "no CpDecide in red BerserkCpPhase")
        while (s.engine.find(s.cp.berserkPhaseScript) != null) s.step()
        assertEquals(0, s.cp.aiState.flags, "flags cleared after red BerserkCpPhase")

        // Compare gAiState and gAiDecision after red phase with r25130.
        s.compareAiState(25130)

        // Next frame: BmMain_UpdateTraps (red -> true) -> BmMain_ChangePhase (0x80 -> 0x40,
        // clears US_HAS_MOVED_AI on O'Neill without calling PidStatsSubFavval08, no events) ->
        // suspend -> ResetCursorPosition & PhaseIntro end immediately on empty green faction.
        s.step()
        assertEquals(0x40, s.playSt.faction, "faction flipped 0x80 -> 0x40")
        assertEquals(2, s.playSt.chapterTurnNumber, "turn remains 2")
        assertEquals(0, s.units.state(0x81), "O'Neill US_HAS_MOVED_AI cleared")
        assertTrue(s.favourPids.isEmpty(), "no favour calls on red clear")
        assertNull(s.engine.find(s.intro.script), "green PhaseIntro skipped (0 units)")
        assertEquals(10, s.bm.playerCursorX, "cursor stays at (10,8) on empty green")
        assertEquals(8, s.bm.playerCursorY, "cursor stays at (10,8) on empty green")
        assertTrue(s.eventCalls.isEmpty(), "no event started on green flip")

        // 5 display frames -> green CpPhase (empty green faction).
        var guard = 0
        while (s.engine.find(s.cp.phaseScript) == null && guard++ < 15) s.step()
        assertNotNull(s.engine.find(s.cp.phaseScript), "green CpPhase started")
        assertNotNull(s.engine.find(s.cp.orderScript), "green CpOrder started")
        assertNull(s.engine.find(s.cp.decide.script), "no CpDecide for empty green faction")
        assertEquals(1, s.cp.aiState.orderState, "green CpOrder frame 1 orderState")
        s.step()
        s.compareAiState(25140, checkFlags = true)
        while (s.engine.find(s.cp.phaseScript) != null) s.step()
        s.compareAiState(25142, checkFlags = true)

        // Green BerserkCpPhase.
        s.step()
        assertNotNull(s.engine.find(s.cp.berserkPhaseScript), "green BerserkCpPhase started")
        s.compareAiState(25143, checkFlags = true)
        while (s.engine.find(s.cp.berserkPhaseScript) != null) s.step()
        s.compareAiState(25145, checkFlags = true)

        // UpdateTraps (green): runs gProcScr_UpdateTraps, TrapDamageDisplay_Check reads leftover
        // target 0x82 into gActionData.subjectIndex.
        s.step()
        assertNotNull(s.engine.find(s.traps.updateTrapsScript), "UpdateTraps started")
        assertEquals(0x82, s.active.action.subjectIndex, "subjectIndex updated to 0x82")
        while (s.engine.find(s.traps.updateTrapsScript) != null) s.step()

        // Next frame: BmMain_ChangePhase flips 0x40 -> 0x00, turn 2 -> 3, starts Turn 3 event.
        s.step()
        assertEquals(0x00, s.playSt.faction, "faction flipped 0x40 -> 0x00")
        assertEquals(3, s.playSt.chapterTurnNumber, "turn incremented 2 -> 3")
        assertEquals(listOf(TURN3_EVENT to 1), s.eventCalls, "Turn 3 event dispatched")

        // Verify zero unit movement, zero HP changes, zero flag changes, zero RNG draws across run.
        s.assertInvariantsUnchanged(r)
        assertEquals(0, s.performCalls, "total CpPerform calls")
    }

    @Test
    fun `live Fe8Boot wiring runs Enemy Phase 2 through Turn 3 transition without AI action`() {
        val r = rig()
        val boot = Fe8Boot(r.rom, { 0 }, RngService())
        // Force bmapMainParts initialization before resetting boot procs.
        val main = boot.bmapMain
        boot.engine.init()

        // Seed state from f25045 (just before ResetCursorPosition & PhaseIntro on f25046).
        boot.control.playSt.decode(r.gplayst.step(SEED), 0)
        boot.loop.bmSt.decode(r.gbmst.step(SEED), 0)
        boot.flags.copyIn(r.flagsWatch.step(SEED))
        boot.units.bytes.fill(0)
        r.blueWatch.step(SEED).copyInto(boot.units.bytes, 0)
        r.redWatch.step(SEED).copyInto(boot.units.bytes, 62 * UnitTable.UNIT_SIZE)
        boot.rng.primary.load(
            r.rngWatch.u16(SEED, 0), r.rngWatch.u16(SEED, 2), r.rngWatch.u16(SEED, 4),
        )
        boot.battleBmMap.initChapterMap(boot.control.playSt.chapterIndex)
        EntityBmMaps(boot.battleBmMap, boot.units, boot.control.playSt).refreshEntityBmMaps()

        val mainProc = boot.engine.start(main.script, 2)
        boot.engine.goto(mainProc, 9)

        val baseBlue = r.blueWatch.step(SEED)
        val baseFlags = r.flagsWatch.step(SEED)
        val baseRng = IntArray(3) { boot.rng.primary.word(it) }

        var sawPhaseIntro = false
        var sawRedCpPhase = false
        var sawRedBerserk = false
        var sawGreenFaction = false
        var sawGreenCpPhase = false
        var sawGreenBerserk = false
        var sawUpdateTraps = false
        var sawCpPerform = false
        var frames = 0

        var sawGreenClear = false

        while (frames < 150) {
            boot.frame()
            frames++

            if (boot.control.playSt.faction == 0x40 && boot.units.state(0x81) == 0) {
                sawGreenClear = true
            }

            if (boot.engine.procs.any { it.script?.name == "gProcScr_CpPerform" }) {
                sawCpPerform = true
            }
            if (boot.engine.procs.any { it.script?.name == "ProcScr_PhaseIntro" }) {
                sawPhaseIntro = true
            }
            val cpAlive = boot.engine.procs.any { it.script?.name == "gProcScr_CpPhase" }
            val bskAlive = boot.engine.procs.any { it.script?.name == "gProcScr_BerserkCpPhase" }
            if (boot.control.playSt.faction == 0x80) {
                if (cpAlive) sawRedCpPhase = true
                if (bskAlive) sawRedBerserk = true
            } else if (boot.control.playSt.faction == 0x40) {
                sawGreenFaction = true
                if (cpAlive) sawGreenCpPhase = true
                if (bskAlive) sawGreenBerserk = true
            }
            if (boot.engine.procs.any { it.script?.name == "gProcScr_UpdateTraps" }) {
                sawUpdateTraps = true
            }
            if (boot.control.playSt.faction == 0x00 && boot.control.playSt.chapterTurnNumber == 3) {
                break
            }

            // Before Turn 3 transition: zero unit movement, HP changes, flag changes, RNG draws.
            val gotFlags = ByteArray(FLAG_BYTES).also { boot.flags.copyOut(it) }.copyOf(FLAG_WATCH_BYTES)
            assertArrayEquals(baseFlags, gotFlags, "boot flags f+$frames")
            assertArrayEquals(
                baseRng, IntArray(3) { boot.rng.primary.word(it) }, "boot rng f+$frames",
            )
            assertEquals(10, boot.units.xPos(0x81), "O'Neill x f+$frames")
            assertEquals(8, boot.units.yPos(0x81), "O'Neill y f+$frames")
            assertEquals(23, boot.units.currentHp(0x81), "O'Neill hp f+$frames")
            for (b in 0 until baseBlue.size) {
                val off = b % UnitTable.UNIT_SIZE
                if (off == 0x0A || off == 0x46) continue // aiFlags / aiCounter updated by CpUtility
                assertEquals(baseBlue[b], boot.units.bytes[b], "blue+$b f+$frames")
            }
        }

        assertTrue(frames < 150, "reached Turn 3 within 150 frames (got $frames)")
        assertFalse(sawCpPerform, "no CpPerform spawned in live Fe8Boot")
        assertTrue(sawPhaseIntro, "PhaseIntro ran")
        assertTrue(sawRedCpPhase, "red CpPhase ran")
        assertTrue(sawRedBerserk, "red BerserkCpPhase ran")
        assertTrue(sawGreenFaction, "green faction 0x40 visited")
        assertTrue(sawGreenCpPhase, "green CpPhase ran")
        assertTrue(sawGreenBerserk, "green BerserkCpPhase ran")
        assertTrue(sawGreenClear, "O'Neill state cleared on red->green")
        assertTrue(sawUpdateTraps, "UpdateTraps ran")
        assertEquals(0x00, boot.control.playSt.faction, "Turn 3 player faction")
        assertEquals(3, boot.control.playSt.chapterTurnNumber, "Turn 3")
        assertEquals(10, boot.units.xPos(0x81), "O'Neill stayed at (10,8)")
        assertEquals(8, boot.units.yPos(0x81), "O'Neill stayed at (10,8)")
        assertEquals(23, boot.units.currentHp(0x81), "O'Neill HP stayed 23")
        assertEquals(1, boot.units.aiAPc(0x81), "O'Neill ai_a_pc == 1")
        assertEquals(1, boot.units.aiBPc(0x81), "O'Neill ai_b_pc == 1")
        val evProc = boot.eventEngine.findStd()?.state as? EventEngineProc
        assertNotNull(evProc, "Turn 3 event started in live Fe8Boot")
        assertEquals(TURN3_EVENT, evProc!!.pEventStart, "Turn 3 event script")
    }

    private fun rig(): Rig {
        assumeTrue(ref.available && romFile.isFile, "reference data or ROM not present")
        assumeTrue(File(ref.root, RUN).isDirectory, "run $RUN not present")
        return Rig(romFile.readBytes(), ref.run(RUN))
    }

    private class SeededDirect(
        private val run: ReferenceData.Run,
        val engine: ProcEngine,
        val bm: BmSt,
        val playSt: PlaySt,
        val units: UnitTable,
        val flags: EventFlags,
        val rng: RngService,
        val active: ActiveUnit,
        val hw: BgHardware,
        val reset: ResetCursorPosition,
        val intro: PhaseIntro,
        val cp: CpPhase,
        val traps: MapTraps,
        val main: BMapMain,
        val eventCalls: MutableList<Pair<Int, Int>>,
        val favourPids: MutableList<Int>,
        private val lock: () -> Int,
    ) {
        var performCalls = 0
        var suspendCallsInDecide = 0

        fun step() {
            for (t in 0 until 8) if (t != 2 || lock() == 0) engine.run(engine.root(t))
        }

        fun compareIntro(f: Int) {
            val wantBm = BmSt().also { it.decode(run.watch("gbmst").step(f), 0) }
            assertEquals(wantBm.altBlendACa, bm.altBlendACa, "f$f altBlendACa")
            assertEquals(wantBm.altBlendACb, bm.altBlendACb, "f$f altBlendACb")
            assertEquals(wantBm.altBlendBCa, bm.altBlendBCa, "f$f altBlendBCa")
            assertEquals(wantBm.altBlendBCb, bm.altBlendBCb, "f$f altBlendBCb")
            assertEquals(wantBm.playerCursorX, bm.playerCursorX, "f$f cursorX")
            assertEquals(wantBm.playerCursorY, bm.playerCursorY, "f$f cursorY")

            val procs = ProcArrayDump.ofWatch(run.watch("procs"), f, ProcArrayDump.romNames())
            val wantRoot = procs.find(INTRO)
            val gotRoot = engine.find(intro.script)
            assertEquals(wantRoot == null, gotRoot == null, "f$f PhaseIntro live")
            if (wantRoot != null) assertEquals(wantRoot.scrCur, gotRoot!!.scrCur, "f$f PhaseIntro cmd")
            for ((addr, script) in listOf(
                UNK to intro.unkScript, TEXT to intro.textScript,
                SQUARES to intro.squaresScript, BLEND_BOX to intro.blendBoxScript,
            )) {
                val w = procs.find(addr)
                val g = engine.find(script)
                assertEquals(w == null, g == null, "f$f ${script.name} live")
                if (w != null && g != null) {
                    assertEquals(w.scrCur, g.scrCur, "f$f ${script.name} cmd")
                    val st = g.state as PhaseIntro.SubState
                    assertEquals(w.u16(0x4C).toShort().toInt(), st.timer, "f$f ${script.name} timer")
                    if (script == intro.unkScript) {
                        assertEquals(
                            w.u16(0x4E).toShort().toInt(), st.statIndex,
                            "f$f ${script.name} statIndex",
                        )
                    }
                }
            }
        }

        fun compareIntroRegion(f: Int) {
            val tag = "r%05d".format(f)
            val ew = run.region(tag, "ewram")
            val iw = run.region(tag, "iwram")
            for (bg in 0..1) {
                val base = (if (bg == 0) BG0_BUFFER else BG1_BUFFER) - EWRAM
                for (i in 0 until 0x400) {
                    assertEquals(
                        u16(ew, base + 2 * i), hw.mapBuffer(bg)[i].toInt() and 0xFFFF,
                        "f$f BG$bg[$i]",
                    )
                }
            }
            val lcd = LCD_BUFFER - IWRAM
            assertEquals(u16(iw, lcd + 0x1C), hw.lcd.bgHofs[0], "f$f BG0 x offset")
            for (i in 0 until 4) {
                assertEquals(iw[lcd + 0x2C + i].toInt() and 0xFF, hw.lcd.winH[i], "f$f winH[$i]")
                assertEquals(iw[lcd + 0x30 + i].toInt() and 0xFF, hw.lcd.winV[i], "f$f winV[$i]")
            }
            assertEquals(u16(iw, lcd), hw.lcd.dispcnt, "f$f dispcnt")
            assertEquals(
                u16(iw, lcd + 0x34) or (u16(iw, lcd + 0x36) shl 16), hw.lcd.wincnt, "f$f wincnt",
            )
            assertEquals(u16(iw, lcd + 0x3C), hw.lcd.bldcnt, "f$f bldcnt")
            assertEquals(iw[lcd + 0x44].toInt() and 0xFF, hw.lcd.blendCoeffA, "f$f blendCoeffA")
            assertEquals(iw[lcd + 0x45].toInt() and 0xFF, hw.lcd.blendCoeffB, "f$f blendCoeffB")
        }

        fun compareAiState(f: Int, checkFlags: Boolean = false) {
            val ew = run.region("r%05d".format(f), "ewram")
            val aiOff = AI_STATE - EWRAM
            val s = cp.aiState
            for (i in 0..3) {
                assertEquals(
                    ew[aiOff + i].toInt() and 0xFF, s.units[i].toInt() and 0xFF,
                    "r$f aiState.units[$i]",
                )
            }
            val wantIt = u32(ew, aiOff + 0x74) - AI_STATE
            assertEquals(wantIt, s.unitIt, "r$f aiState.unitIt")
            assertEquals(ew[aiOff + 0x78].toInt() and 0xFF, s.orderState, "r$f orderState")
            assertEquals(ew[aiOff + 0x79].toInt() and 0xFF, s.decideState, "r$f decideState")
            assertEquals(ew[aiOff + 0x7A] != 0.toByte(), s.dangerMapFilled, "r$f dangerMapFilled")
            if (checkFlags) {
                assertEquals(ew[aiOff + 0x7B].toInt() and 0xFF, s.flags, "r$f aiState.flags")
            }
            assertEquals(ew[aiOff + 0x7E].toInt() and 0xFF, s.unk7E, "r$f unk7E")
            assertEquals(u32(ew, aiOff + 0x80), s.specialItemFlags, "r$f specialItemFlags")
            assertEquals(ew[aiOff + 0x85].toInt() and 0xFF, s.bestBlueMov, "r$f bestBlueMov")

            val decOff = AI_DECISION - EWRAM
            val d = cp.decide.decision
            val gotDec = intArrayOf(
                d.actionId, d.unitId, d.xMove, d.yMove, d.unk04, d.unk05,
                d.targetId, d.itemSlot, d.xTarget, d.yTarget, if (d.actionPerformed) 1 else 0,
            )
            for (i in gotDec.indices) {
                assertEquals(
                    ew[decOff + i].toInt() and 0xFF, gotDec[i], "r$f gAiDecision[$i]",
                )
            }
        }

        fun assertInvariantsUnchanged(r: Rig) {
            val gotFlags = ByteArray(FLAG_BYTES).also { flags.copyOut(it) }.copyOf(FLAG_WATCH_BYTES)
            assertArrayEquals(r.flagsWatch.step(25147), gotFlags, "flags unchanged")
            for (w in 0 until 3) {
                assertEquals(r.rngWatch.u16(25147, 2 * w), rng.primary.word(w), "rng word $w")
            }
            assertEquals(10, units.xPos(0x81), "O'Neill x")
            assertEquals(8, units.yPos(0x81), "O'Neill y")
            assertEquals(23, units.currentHp(0x81), "O'Neill HP")
            val baseBlue = r.blueWatch.step(SEED)
            for (b in baseBlue.indices) {
                val off = b % UnitTable.UNIT_SIZE
                if (off == 0x0A || off == 0x46) continue
                assertEquals(baseBlue[b], units.bytes[b], "blue+$b unchanged")
            }
        }
    }

    private class Rig(romBytes: ByteArray, val run: ReferenceData.Run) {
        val rom = RomView.ofRom(romBytes)
        val mem = ScriptMemory { a ->
            val o = a - 0x08000000
            (romBytes[o].toInt() and 0xFF) or ((romBytes[o + 1].toInt() and 0xFF) shl 8)
        }
        val gplayst = run.watch("gplayst")
        val gbmst = run.watch("gbmst")
        val flagsWatch = run.watch("flags")
        val rngWatch = run.watch("rng")
        val blueWatch = run.watch("blue")
        val redWatch = run.watch("red")
        val actionWatch = run.watch("actiondata")

        fun seedDirect(seedFrame: Int): SeededDirect {
            val engine = ProcEngine()
            val bm = BmSt().also { it.decode(gbmst.step(seedFrame), 0) }
            val playSt = PlaySt().also { it.decode(gplayst.step(seedFrame), 0) }
            val units = UnitTable(rom)
            blueWatch.step(seedFrame).copyInto(units.bytes, 0)
            redWatch.step(seedFrame).copyInto(units.bytes, 62 * UnitTable.UNIT_SIZE)
            val flags = Fe8EventFlags.create().also { it.copyIn(flagsWatch.step(seedFrame)) }
            val rng = RngService().also {
                it.primary.load(
                    rngWatch.u16(seedFrame, 0),
                    rngWatch.u16(seedFrame, 2),
                    rngWatch.u16(seedFrame, 4),
                )
            }
            val chapters = ChapterData(rom)
            val map = BmMap(rom, chapters, bm).also { it.initChapterMap(playSt.chapterIndex) }
            val entityMaps = EntityBmMaps(map, units, playSt).also { it.refreshEntityBmMaps() }
            val loader = UnitLoader(units, rom, { 0 }, rng, { false }).also { it.bmMap = map }
            val active = ActiveUnit()
            active.action.subjectIndex = actionWatch.u8(seedFrame, 0x0C)
            active.action.suspendPointType = actionWatch.u8(seedFrame, 0x16)

            val hw = BgHardware()
            val ewSeed = run.region("r25040", "ewram")
            for (bg in 0..1) {
                val at = (if (bg == 0) BG0_BUFFER else BG1_BUFFER) - EWRAM
                for (i in 0 until 0x400) hw.mapBuffer(bg)[i] = u16(ewSeed, at + 2 * i).toShort()
            }
            hw.lcd.readFrom(run.region("r25040", "iwram"), LCD_BUFFER - IWRAM)

            val camMove = CamMove(engine, bm)
            val reset = ResetCursorPosition(engine, bm, playSt, units, camMove, NoNodes)
            val intro = PhaseIntro(
                engine, bm, playSt, units, rom, hw, OamBuffer(), SpriteLayers(),
            )
            val cp = CpPhase(engine, rom, playSt, units, loader, map, entityMaps, active, rng)

            // Seed SelectTargets with the stale target 0x82 from r25040 before InitTargets(0,0).
            val targets = SelectTargets().also {
                it.addTarget(5, 5, 0x82, 0)
                it.initTargets(0, 0)
            }
            val traps = MapTraps(
                ByteArray(MapTraps.POOL_SIZE), map, units, playSt, flags, targets,
                engine = engine, action = active.action,
            ).also {
                it.hooks.refreshEntityBmMaps = { entityMaps.refreshEntityBmMaps() }
            }
            val lists = PhaseTargets(
                rom, units, targets, map, traps, rng,
                maxHp = { id -> loader.getUnitMaxHp(units.unitOffset(id)) },
            )
            val startEnd = PhaseStartEnd(engine, units, playSt, targets, lists)
            val favourPids = ArrayList<Int>()
            startEnd.hooks.pidStatsSubFavval08 = PhaseStartEnd.PidAction { favourPids += it }

            var lock = 0
            val eventCalls = ArrayList<Pair<Int, Int>>()
            val events = EventEngine(
                engine, EventState(), mem,
                object : EventEngineHooks {
                    override fun lockGame() { lock++ }
                    override fun resumeGameplay() { lock-- }
                },
            )
            EventScrCore(
                events.state, mem, flags = flags, rng = rng, playSt = playSt, keys = KeyStatus(),
            ).registerAll(events)
            val infos = EventInfos(mem, flags, playSt)
            infos.hooks = object : EventInfoHooks {
                override fun callEvent(script: Int, execType: Int) {
                    eventCalls += script to execType
                    events.callEvent(script, execType)
                }

                override fun chapterEventGroup(chapter: Int): Int =
                    chapters.getChapterEventDataPointer(chapter)
            }

            val main = BMapMain(engine, playSt, units, flags, chapters, rom, reset, camMove)
            main.hooks.phaseIntro = intro.script
            main.hooks.cpPhase = cp.phaseScript
            main.hooks.berserkCpPhase = cp.berserkPhaseScript
            main.hooks.statusDecayDisplay = startEnd.statusDecayDisplay
            main.hooks.terrainHealDisplay = startEnd.terrainHealDisplay
            main.hooks.poisonDamageDisplay = startEnd.poisonDamageDisplay
            main.hooks.gorgonEggHatchDisplay = startEnd.gorgonEggHatchDisplay
            main.hooks.clearActiveFactionGrayedStates = { startEnd.clearActiveFactionGrayedStates() }
            main.hooks.tickActiveFactionTurn = { startEnd.tickActiveFactionTurn() }
            main.hooks.updateTraps = traps.updateTrapsScript
            main.hooks.decayTraps = { traps.decayTraps() }
            main.hooks.runPhaseSwitchEvents = { infos.runPhaseSwitchEvents() }

            val seeded = SeededDirect(
                run, engine, bm, playSt, units, flags, rng, active, hw,
                reset, intro, cp, traps, main, eventCalls, favourPids,
            ) { lock }

            cp.decide.hooks.startCpPerform = AiProcStep { seeded.performCalls++ }
            cp.decide.hooks.writeSuspendSave = AiIntStep { seeded.suspendCallsInDecide++ }

            // Seed gAiState with the stale list from Enemy Phase 1 (r25040) so the green phase's
            // untouched state check matches r25140..r25145.
            val aiOff = AI_STATE - EWRAM
            for (i in 0..3) cp.aiState.units[i] = ewSeed[aiOff + i]
            cp.aiState.unitIt = u32(ewSeed, aiOff + 0x74) - AI_STATE
            cp.aiState.orderState = ewSeed[aiOff + 0x78].toInt() and 0xFF
            cp.aiState.dangerMapFilled = ewSeed[aiOff + 0x7A] != 0.toByte()
            // Also seed stale gAiDecision from r25040 so AiClearDecision clearing it is exercised.
            val decOff = AI_DECISION - EWRAM
            cp.decide.decision.xMove = ewSeed[decOff + 2].toInt() and 0xFF
            cp.decide.decision.yMove = ewSeed[decOff + 3].toInt() and 0xFF

            val mainProc = engine.start(main.script, 2)
            engine.goto(mainProc, 9)
            return seeded
        }
    }

    private object NoNodes : BattleMapNodes {
        override fun chapterId(node: Int) = -1
        override fun isCleared(node: Int) = false
        override fun encounters(node: Int) = 0
        override fun placementFlag(node: Int) = 0
    }

    private companion object {
        const val RUN = "ram_trace_newgame_easy"
        const val SEED = 25045
        const val FIRST = 25046
        const val EWRAM = 0x02000000
        const val IWRAM = 0x03000000
        const val BG0_BUFFER = 0x02022CA8
        const val BG1_BUFFER = 0x020234A8
        const val LCD_BUFFER = 0x03003080
        const val AI_STATE = 0x0203AA04
        const val AI_DECISION = 0x0203AA94
        const val INTRO = 0x0859AF80
        const val UNK = 0x0859AEE8
        const val TEXT = 0x0859AEF8
        const val SQUARES = 0x0859AF40
        const val BLEND_BOX = 0x0859AF60
        const val IMG_ENEMY = 0x0859FA4C
        const val TURN3_EVENT = 0x089EF254
        const val PLAYST_FACTION = 0x0F
        const val PLAYST_TURN = 0x10
        const val FLAG_BYTES = 0x80
        const val FLAG_WATCH_BYTES = 48

        fun u16(b: ByteArray, at: Int): Int =
            (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

        fun u32(b: ByteArray, at: Int): Int = u16(b, at) or (u16(b, at + 2) shl 16)
    }
}
