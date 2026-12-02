package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.AiBattleSimulation
import fe8.game.bm.AiDecision
import fe8.game.bm.AiIntStep
import fe8.game.bm.AiProcStep
import fe8.game.bm.AiState
import fe8.game.bm.AiStep
import fe8.game.bm.BMapMain
import fe8.game.bm.BattleGenerate
import fe8.game.bm.BattleMapNodes
import fe8.game.bm.BattleStats
import fe8.game.bm.BattleUnit
import fe8.game.bm.BmBattle
import fe8.game.bm.BmMap
import fe8.game.bm.BmSt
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
import fe8.game.event.EventConst.EVC_ADVANCE_CONTINUE
import fe8.game.event.EventConst.EVC_ADVANCE_YIELD
import fe8.game.event.EventEngine
import fe8.game.event.EventEngineHooks
import fe8.game.event.EventEngineProc
import fe8.game.event.EventInfoHooks
import fe8.game.event.EventInfos
import fe8.game.event.EventScrCore
import fe8.game.event.EventScriptBattle
import fe8.game.event.EventScriptBattleHost
import fe8.game.event.EventState
import fe8.game.event.ScriptMemory
import fe8.game.flags.Fe8EventFlags
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.core.flags.EventFlags
import gbafe.core.mechanics.Mechanics
import gbafe.core.rng.RngService
import gbafe.input.KeyStatus
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.repeat
import gbafe.render.BgHardware
import gbafe.render.OamBuffer
import gbafe.render.SpriteLayers
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * `PC-10w` against `ram_trace_easy_ep2_ai` (`PC-10cap5`, `f24866..26315`):
 *
 * - **Test 1 — EP2 `gAiState` & `gAiDecision` per-frame differential (`f24867..25147`):**
 *   verifies `aistate` and `aidecision` invariance across `f24867..25121` (`ONeillAttack` and
 *   `PhaseIntro`), then seeds `BMapMain` / `CpPhase` / `CpOrder` / `CpDecide` / `UnitTable` /
 *   `BmMap` from `f25121` (with `r25045` fallback for static EWRAM tables) and steps through
 *   `f25122..25147` comparing every frame's full 144-byte `gAiState` and 12-byte `gAiDecision`
 *   (and each decoded field) against `aistate.watch.bin` and `aidecision.watch.bin`, while
 *   asserting zero `AiComputeCombatScore` calls (`calls.txt` + port hook).
 *   On `f25122`, the GBA VBlank fires inside `CpDecide_Main` during `AiFillDangerMap` (before
 *   `AiClearDecision` and `unitIt++`), and `f25123` completes `CpDecide_Main`; the synchronous
 *   port matches `f25122` at the `refreshUnitSprites` hook inside `CpDecide_Main` and `f25123` at
 *   the end of that frame. During the green `BmMain_SuspendBeforePhase` transition
 *   (`f25130..25138`), `WriteSuspendSave` spans three GBA frames (`f25130..25132`) while
 *   `gAiState` and `gAiDecision` remain invariant across `f25130..25138`.
 * - **Test 2 — `calls.txt` + `Event19_Checks`, `Event3F_ScriptBattle`, `SetScriptedBattle`,
 *   `bhits` differential:** parses `calls.txt`, asserts the exact recorded call list (including
 *   0 `aicombatscore` calls), drives `EventEngine` + `EventScrCore` for all three
 *   `Event19_Checks` `CHECK_TUTORIAL` calls (`f25039`, `f25148`, `f26179`) checking slot
 *   `0xC == 1` against the exit dumps and `evglobals.watch.bin`, and drives `EventScriptBattle`
 *   at `f25176` (`FIGHT` -> `StartEventBattle` -> `bhits.watch.bin` and `scriptedBattleHits == 0`)
 *   and `f26308` (`FIGHT_SCRIPT` -> `SetScriptedBattle` -> `actiondata.watch.bin` and
 *   `call_SetScriptedBattle_1_exit`).
 */
@Timeout(300)
class EasyTutorialEp2AiAndScriptedBattleDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    @Test
    @VerifiesPort(
        "AiPhaseInit", "AiPhaseBerserkInit", "AiPhaseCleanup",
        "CpOrderMain", "CpOrderFunc_BeginDecide", "CpOrderFunc_End",
        "BuildAiUnitList", "CpOrderBerserkInit",
        "CpDecide_Main", "AiClearDecision", "AiDecideMain",
        "AiInitDangerMap", "AiUpdateNoMoveFlag",
        "DecideScriptA", "DecideScriptB",
        "AiTryExecScriptA", "AiTryExecScriptB",
        "AiScriptCmd_03_Goto", "AiScriptCmd_06_DoNothing", "AiScriptCmd_0E_DoNothing",
    )
    fun `EP2 gAiState and gAiDecision match f24867 to f25147 with zero AiComputeCombatScore calls`() {
        val r = rig()
        // Verify aistate and aidecision invariance across f24867..25121 (and f24866).
        val baseAi = r.aistateWatch.step(24867)
        val baseDec = r.aidecisionWatch.step(24867)
        assertArrayEquals(baseAi, r.aistateWatch.step(24866), "aistate f24866 matches f24867")
        assertArrayEquals(baseDec, r.aidecisionWatch.step(24866), "aidecision f24866 matches f24867")
        for (f in 24867..25121) {
            assertArrayEquals(baseAi, r.aistateWatch.step(f), "aistate invariant f$f")
            assertArrayEquals(baseDec, r.aidecisionWatch.step(f), "aidecision invariant f$f")
        }

        val calls = r.parseCalls()
        assertTrue(
            calls.none { it.label.contains("aicombatscore") },
            "calls.txt has 0 AiComputeCombatScore calls",
        )

        val sim = r.seedEp2(25121)
        sim.assertAiMatches(25121, "seeded f25121")

        // Frame f25122 (mid-CpDecide_Main at refreshUnitSprites) & f25123 (end of CpDecide).
        var checkedMidDecide = false
        sim.cp.decide.hooks.refreshUnitSprites = AiStep {
            if (!checkedMidDecide) {
                checkedMidDecide = true
                sim.assertAiMatches(25122, "f25122 mid-CpDecide_Main")
            }
        }
        sim.step()
        assertTrue(checkedMidDecide, "CpDecide_Main reached refreshUnitSprites on f25122")
        assertNull(sim.engine.find(sim.cp.decide.script), "f25123 CpDecide ended")
        assertEquals(0x400, sim.units.state(0x81) and 0x400, "O'Neill US_HAS_MOVED_AI set")
        assertEquals(1, sim.units.aiAPc(0x81), "O'Neill ai_a_pc == 1")
        assertEquals(1, sim.units.aiBPc(0x81), "O'Neill ai_b_pc == 1")
        sim.assertAiMatches(25123, "f25123 end-CpDecide")

        // f25124: CpOrderMain (orderState 1 -> 2).
        sim.step()
        assertNotNull(sim.engine.find(sim.cp.orderScript), "f25124 CpOrder still live")
        sim.assertAiMatches(25124, "f25124 red CpOrderMain")

        // f25125: CpOrder ends.
        sim.step()
        assertNull(sim.engine.find(sim.cp.orderScript), "f25125 CpOrder ended")
        assertNotNull(sim.engine.find(sim.cp.phaseScript), "f25125 CpPhase still live")
        sim.assertAiMatches(25125, "f25125 red CpOrder ended")

        // f25126: CpPhase runs AiPhaseCleanup (flags -> 0) and ends.
        sim.step()
        assertNull(sim.engine.find(sim.cp.phaseScript), "f25126 red CpPhase ended")
        sim.assertAiMatches(25126, "f25126 red CpPhase ended")

        // f25127..25129: red BerserkCpPhase.
        sim.step()
        assertNotNull(sim.engine.find(sim.cp.berserkPhaseScript), "f25127 red BerserkCpPhase live")
        sim.assertAiMatches(25127, "f25127 red BerserkCpPhase started")

        sim.step()
        assertNull(sim.engine.find(sim.cp.berserkOrderScript), "f25128 red BerserkCpOrder ended")
        assertNotNull(sim.engine.find(sim.cp.berserkPhaseScript), "f25128 red BerserkCpPhase live")
        sim.assertAiMatches(25128, "f25128 red BerserkCpOrder ended")

        sim.step()
        assertNull(sim.engine.find(sim.cp.berserkPhaseScript), "f25129 red BerserkCpPhase ended")
        sim.assertAiMatches(25129, "f25129 red BerserkCpPhase ended")

        // f25130..25138: red -> green phase switch, WriteSuspendSave (3 GBA frames f25130..25132),
        // empty green PhaseIntro skipped, display procs, until green CpPhase starts at f25139.
        sim.step()
        assertEquals(0x40, sim.playSt.faction, "f25130 switched to green faction")
        assertEquals(0, sim.units.state(0x81), "O'Neill US_HAS_MOVED_AI cleared on phase switch")
        for (f in 25130..25138) {
            sim.assertAiMatches(f, "f$f green switch / pre-CpPhase")
        }
        var guard = 0
        while (true) {
            sim.step()
            if (sim.engine.find(sim.cp.phaseScript) != null) break
            assertTrue(++guard < 10, "green CpPhase starts within 10 frames")
            for (f in 25131..25138) {
                sim.assertAiMatches(f, "f$f green display transition")
            }
        }

        // f25139..25142: green CpPhase (empty green faction).
        assertNotNull(sim.engine.find(sim.cp.phaseScript), "f25139 green CpPhase live")
        assertNotNull(sim.engine.find(sim.cp.orderScript), "f25139 green CpOrder live")
        sim.assertAiMatches(25139, "f25139 green CpPhase started")

        sim.step()
        sim.assertAiMatches(25140, "f25140 green CpOrderMain")

        sim.step()
        assertNull(sim.engine.find(sim.cp.orderScript), "f25141 green CpOrder ended")
        sim.assertAiMatches(25141, "f25141 green CpOrder ended")

        sim.step()
        assertNull(sim.engine.find(sim.cp.phaseScript), "f25142 green CpPhase ended")
        sim.assertAiMatches(25142, "f25142 green CpPhase ended")

        // f25143..25145: green BerserkCpPhase.
        sim.step()
        assertNotNull(sim.engine.find(sim.cp.berserkPhaseScript), "f25143 green BerserkCpPhase live")
        sim.assertAiMatches(25143, "f25143 green BerserkCpPhase started")

        sim.step()
        assertNull(sim.engine.find(sim.cp.berserkOrderScript), "f25144 green BerserkCpOrder ended")
        sim.assertAiMatches(25144, "f25144 green BerserkCpOrder ended")

        sim.step()
        assertNull(sim.engine.find(sim.cp.berserkPhaseScript), "f25145 green BerserkCpPhase ended")
        sim.assertAiMatches(25145, "f25145 green BerserkCpPhase ended")

        // f25146..25147: UpdateTraps.
        sim.step()
        assertNotNull(sim.engine.find(sim.traps.updateTrapsScript), "f25146 UpdateTraps live")
        sim.assertAiMatches(25146, "f25146 UpdateTraps started")

        sim.step()
        assertNull(sim.engine.find(sim.traps.updateTrapsScript), "f25147 UpdateTraps ended")
        sim.assertAiMatches(25147, "f25147 UpdateTraps ended")

        // f25148: Turn 3 transition.
        sim.step()
        assertEquals(0x00, sim.playSt.faction, "f25148 player faction")
        assertEquals(3, sim.playSt.chapterTurnNumber, "f25148 turn 3")
        sim.assertAiMatches(25148, "f25148 Turn 3 transition")

        assertEquals(0, sim.computeCombatScoreCalls, "0 AiComputeCombatScore port hook calls")
        assertEquals(0, sim.performCalls, "0 CpPerform calls")
        assertEquals(0, sim.suspendCallsInDecide, "0 CpDecide_Suspend calls")
    }

    @Test
    @VerifiesPort(
        "Event19_Checks", "Event3F_ScriptBattle", "SetScriptedBattle",
        "GenerateScriptBattleHitFormEventQueue", "EvtBattleGenerateReal", "BattleUnwindScripted",
    )
    fun `calls txt Event19_Checks Event3F_ScriptBattle SetScriptedBattle and bhits match capture`() {
        val r = rig()

        // 1. Verify exact recorded calls in calls.txt.
        val calls = r.parseCalls()
        val expected = listOf(
            CallEntry("call_Event19_Checks_1_entry", 25039, 0x0800E070, 0x020257B0),
            CallEntry("call_Event19_Checks_1_exit", 25039, 0x0800CEF4, 0x00000000),
            CallEntry("call_Event19_Checks_2_entry", 25148, 0x0800E070, 0x02025084),
            CallEntry("call_Event19_Checks_2_exit", 25148, 0x0800CEF4, 0x00000000),
            CallEntry("call_Event3F_ScriptBattle_1_entry", 25176, 0x08010A58, 0x02025084),
            CallEntry("call_Event3F_ScriptBattle_1_exit", 25177, 0x0800CEF4, 0x00000002),
            CallEntry("call_Event19_Checks_3_entry", 26179, 0x0800E070, 0x02025084),
            CallEntry("call_Event19_Checks_3_exit", 26179, 0x0800CEF4, 0x00000000),
            CallEntry("call_Event3F_ScriptBattle_2_entry", 26308, 0x08010A58, 0x02025084),
            CallEntry("call_SetScriptedBattle_1_entry", 26308, 0x0802CEBC, 0x0203A974),
            CallEntry("call_SetScriptedBattle_1_exit", 26308, 0x08010B32, 0x0203A974),
            CallEntry("call_Event3F_ScriptBattle_2_exit", 26308, 0x0800CEF4, 0x00000000),
        )
        assertEquals(expected, calls, "recorded calls in calls.txt")

        // 2. Drive EventEngine + EventScrCore for all three Event19_Checks (CHECK_TUTORIAL) calls.
        r.verifyEvent19CheckCall(callIndex = 1, step = 25039, procAddr = 0x020257B0)
        r.verifyEvent19CheckCall(callIndex = 2, step = 25148, procAddr = 0x02025084)
        r.verifyEvent19CheckCall(callIndex = 3, step = 26179, procAddr = 0x02025084)

        // 3. Drive EventScriptBattle at f25176 (FIGHT -> StartEventBattle, populating bhits,
        // leaving gActionData.scriptedBattleHits == 0).
        r.verifyScriptBattleCall1(step = 25176, procAddr = 0x02025084)

        // 4. Drive EventScriptBattle at f26308 (FIGHT_SCRIPT -> SetScriptedBattle, populating
        // script_hits queue & pointer).
        r.verifyScriptBattleCall2(step = 26308, procAddr = 0x02025084)
    }

    private fun rig(): Rig {
        assumeTrue(ref.available && romFile.isFile, "reference data or ROM not present")
        assumeTrue(File(ref.root, RUN).isDirectory, "run $RUN not present")
        return Rig(romFile.readBytes(), ref.run(RUN))
    }

    private data class CallEntry(val label: String, val step: Int, val pc: Int, val r0: Int)

    private class SeededEp2(
        private val run: ReferenceData.Run,
        val engine: ProcEngine,
        val bm: BmSt,
        val playSt: PlaySt,
        val units: UnitTable,
        val flags: EventFlags,
        val rng: RngService,
        val active: ActiveUnit,
        val cp: CpPhase,
        val traps: MapTraps,
        val main: BMapMain,
        private val lock: () -> Int,
    ) {
        var performCalls = 0
        var suspendCallsInDecide = 0
        var computeCombatScoreCalls = 0

        fun step() {
            for (t in 0 until 8) if (t != 2 || lock() == 0) engine.run(engine.root(t))
        }

        fun assertAiMatches(frame: Int, context: String) {
            val wantAi = run.watch("aistate").step(frame)
            val gotAi = encodeAiState(cp.aiState)
            assertArrayEquals(wantAi, gotAi, "$context full gAiState (144 bytes) vs f$frame")

            val s = cp.aiState
            for (i in 0 until AiState.UNITS_SIZE) {
                assertEquals(wantAi[i], s.units[i], "$context aiState.units[$i] f$frame")
            }
            assertEquals(u32(wantAi, 0x74) - AI_STATE, s.unitIt, "$context unitIt f$frame")
            assertEquals(wantAi[0x78].toInt() and 0xFF, s.orderState, "$context orderState f$frame")
            assertEquals(wantAi[0x79].toInt() and 0xFF, s.decideState, "$context decideState f$frame")
            assertEquals(wantAi[0x7A] != 0.toByte(), s.dangerMapFilled, "$context dangerMapFilled f$frame")
            assertEquals(wantAi[0x7B].toInt() and 0xFF, s.flags, "$context flags f$frame")
            assertEquals(wantAi[0x7C].toInt() and 0xFF, s.unk7C, "$context unk7C f$frame")
            assertEquals(wantAi[0x7D].toInt() and 0xFF, s.combatWeightTableId, "$context combatWeight f$frame")
            assertEquals(wantAi[0x7E].toInt() and 0xFF, s.unk7E, "$context unk7E f$frame")
            assertEquals(u32(wantAi, 0x80), s.specialItemFlags, "$context specialItemFlags f$frame")
            assertEquals(wantAi[0x84].toInt() and 0xFF, s.unk84, "$context unk84 f$frame")
            assertEquals(wantAi[0x85].toInt() and 0xFF, s.bestBlueMov, "$context bestBlueMov f$frame")
            for (i in 0 until 8) {
                assertEquals(wantAi[0x86 + i], s.cmdResult[i], "$context cmdResult[$i] f$frame")
            }

            val wantDec = run.watch("aidecision").step(frame)
            val gotDec = encodeAiDecision(cp.decide.decision)
            assertArrayEquals(wantDec, gotDec, "$context full gAiDecision (12 bytes) vs f$frame")

            val d = cp.decide.decision
            assertEquals(wantDec[0].toInt() and 0xFF, d.actionId, "$context actionId f$frame")
            assertEquals(wantDec[1].toInt() and 0xFF, d.unitId, "$context unitId f$frame")
            assertEquals(wantDec[2].toInt() and 0xFF, d.xMove, "$context xMove f$frame")
            assertEquals(wantDec[3].toInt() and 0xFF, d.yMove, "$context yMove f$frame")
            assertEquals(wantDec[4].toInt() and 0xFF, d.unk04, "$context unk04 f$frame")
            assertEquals(wantDec[5].toInt() and 0xFF, d.unk05, "$context unk05 f$frame")
            assertEquals(wantDec[6].toInt() and 0xFF, d.targetId, "$context targetId f$frame")
            assertEquals(wantDec[7].toInt() and 0xFF, d.itemSlot, "$context itemSlot f$frame")
            assertEquals(wantDec[8].toInt() and 0xFF, d.xTarget, "$context xTarget f$frame")
            assertEquals(wantDec[9].toInt() and 0xFF, d.yTarget, "$context yTarget f$frame")
            assertEquals(wantDec[10] != 0.toByte(), d.actionPerformed, "$context actionPerformed f$frame")
        }
    }

    private class Rig(romBytes: ByteArray, val run: ReferenceData.Run) {
        val rom = RomView.ofRom(romBytes)
        val mem = ScriptMemory { a ->
            val o = a - 0x08000000
            (romBytes[o].toInt() and 0xFF) or ((romBytes[o + 1].toInt() and 0xFF) shl 8)
        }
        val aistateWatch = run.watch("aistate")
        val aidecisionWatch = run.watch("aidecision")
        val gplayst = run.watch("gplayst")
        val gbmst = run.watch("gbmst")
        val flagsWatch = run.watch("flags")
        val rngWatch = run.watch("rng")
        val blueWatch = run.watch("blue")
        val redWatch = run.watch("red")
        val actionWatch = run.watch("actiondata")
        val evGlobalsWatch = run.watch("evglobals")
        val bHitsWatch = run.watch("bhits")

        fun parseCalls(): List<CallEntry> {
            val file = File(refRoot(), "$RUN/calls.txt")
            assertTrue(file.isFile, "$RUN/calls.txt missing")
            return file.readLines().filter { it.isNotBlank() }.map { line ->
                val parts = line.trim().split(Regex("\\s+"))
                CallEntry(
                    label = parts[0],
                    step = parts[1].toInt(),
                    pc = parts[2].toLong(16).toInt(),
                    r0 = parts[3].toLong(16).toInt(),
                )
            }
        }

        private fun refRoot(): File = ReferenceData.fromEnvironment().root

        fun seedEp2(seedFrame: Int): SeededEp2 {
            val engine = ProcEngine()
            val ewStatic = run.region("r25045", "ewram")
            val bm = BmSt().also { it.decode(gbmst.step(seedFrame), 0) }
            val playSt = PlaySt().also { it.decode(gplayst.step(seedFrame), 0) }
            val units = UnitTable(rom).also {
                it.loadFrom(ewStatic)
                blueWatch.step(seedFrame).copyInto(it.bytes, 0)
                redWatch.step(seedFrame).copyInto(it.bytes, 62 * UnitTable.UNIT_SIZE)
            }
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
            val active = ActiveUnit().also {
                it.action.subjectIndex = actionWatch.u8(seedFrame, 0x0C)
                it.action.suspendPointType = actionWatch.u8(seedFrame, 0x16)
            }
            val battle = BmBattle(rom, units, loader, playSt, bm) { y, x -> map.terrain[y, x] }
            val gen = BattleGenerate(battle, rom, loader, playSt, rng, Mechanics()).also {
                it.bmMap = map
                it.unitTable = units
            }

            val camMove = fe8.game.bm.CamMove(engine, bm)
            val reset = ResetCursorPosition(engine, bm, playSt, units, camMove, NoNodes)
            val intro = PhaseIntro(
                engine, bm, playSt, units, rom, BgHardware(), OamBuffer(), SpriteLayers(),
            )
            val cp = CpPhase(engine, rom, playSt, units, loader, map, entityMaps, active, rng)
            decodeAiState(aistateWatch.step(seedFrame), cp.aiState)
            decodeAiDecision(aidecisionWatch.step(seedFrame), cp.decide.decision)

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

            var lock = 0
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

            val seeded = SeededEp2(
                run, engine, bm, playSt, units, flags, rng, active, cp, traps, main,
            ) { lock }

            cp.battle?.battleUnits = battle
            cp.battle?.hooks?.battleGenerateSimulation = AiBattleSimulation { a, t, x, y, slot ->
                gen.battleGenerateSimulation(
                    units.bytes, units.unitOffset(a), units.unitOffset(t), x, y, slot,
                )
            }
            cp.battle?.hooks?.onComputeCombatScore = AiStep { seeded.computeCombatScoreCalls++ }
            cp.decide.hooks.startCpPerform = AiProcStep { seeded.performCalls++ }
            cp.decide.hooks.writeSuspendSave = AiIntStep { seeded.suspendCallsInDecide++ }

            val mainProc = engine.start(main.script, 2)
            engine.goto(mainProc, 5)
            return seeded
        }

        fun verifyEvent19CheckCall(callIndex: Int, step: Int, procAddr: Int) {
            val enEw = run.region("call_Event19_Checks_${callIndex}_entry", "ewram")
            val exIw = run.region("call_Event19_Checks_${callIndex}_exit", "iwram")
            val enIw = run.region("call_Event19_Checks_${callIndex}_entry", "iwram")

            val playSt = PlaySt().also { it.decode(enEw, GPLAYST - EWRAM) }
            val state = EventState().also { it.load(enIw, EVGLOBALS - IWRAM) }
            val procs = ProcEngine()
            val events = EventEngine(procs, state, mem, object : EventEngineHooks {})
            val core = EventScrCore(
                state, mem, flags = Fe8EventFlags.create(), rng = RngService(),
                playSt = playSt, keys = KeyStatus(),
            )
            core.registerAll(events)

            // Drive through EventEngine so command 0x19 is dispatched via registered handlers,
            // stopping right after the Event19_Checks step to compare slot C against the exit dump.
            var checksExecuted = 0
            val real19 = core.event19Checks
            events.register(0x19) { proc ->
                checksExecuted++
                real19.run(proc)
            }
            // Intercept the next opcode (0x0C branch) so we inspect the exact exit state of 0x19.
            events.register(0x0C) { fe8.game.event.EventConst.EVC_STOP_YIELD }

            val pStart = u32(enEw, procAddr - EWRAM + 0x30)
            val pCur = u32(enEw, procAddr - EWRAM + 0x38)
            val evStateBits = u16(enEw, procAddr - EWRAM + 0x3C)
            val execType = enEw[procAddr - EWRAM + 0x3B].toInt() and 0xFF
            val chIdx = enEw[procAddr - EWRAM + 0x3E].toInt() and 0xFF
            events.callEvent(pStart, execType)
            val evProc = events.findStd()?.state as EventEngineProc
            evProc.pEventCurrent = pCur
            evProc.evStateBits = evStateBits
            evProc.chapterIndex = chIdx

            procs.run(procs.root(3))

            assertEquals(1, checksExecuted, "Event19_Checks dispatched once (call $callIndex, f$step)")
            assertEquals(pCur + 4, evProc.pEventCurrent, "pc advanced past CHECK_TUTORIAL (call $callIndex)")
            assertEquals(1, state.slots[0xC], "slot C == 1 after CHECK_TUTORIAL (call $callIndex, f$step)")
            assertEquals(
                u32(exIw, EVGLOBALS - IWRAM + 0x80 + 4 * 0xC),
                state.slots[0xC],
                "slot C matches call_Event19_Checks_${callIndex}_exit",
            )
            assertEquals(
                u32(evGlobalsWatch.step(step), 0x80 + 4 * 0xC),
                state.slots[0xC],
                "slot C matches evglobals watch at f$step",
            )
        }

        fun verifyScriptBattleCall1(step: Int, procAddr: Int) {
            val enEw = run.region("call_Event3F_ScriptBattle_1_entry", "ewram")
            val exEw = run.region("call_Event3F_ScriptBattle_1_exit", "ewram")
            val enIw = run.region("call_Event3F_ScriptBattle_1_entry", "iwram")

            val table = UnitTable(rom).also { it.loadFrom(enEw) }
            val playSt = PlaySt().also { it.decode(enEw, GPLAYST - EWRAM) }
            val bmSt = BmSt().also { it.decode(enEw, GBMST - EWRAM) }
            val rows = u32(enEw, GBMMAPTERRAIN - EWRAM) - EWRAM
            val terrainAt = { y: Int, x: Int ->
                enEw[u32(enEw, rows + 4 * y) - EWRAM + x].toInt() and 0xFF
            }
            val rng = RngService().also {
                it.primary.load(u16(enIw, 0), u16(enIw, 2), u16(enIw, 4))
            }
            val loader = UnitLoader(table, rom, { 0 }, rng, { false })
            val battle = BmBattle(rom, table, loader, playSt, bmSt, terrainAt).also {
                enEw.copyInto(it.actor.bytes, 0, GACTOR - EWRAM, GACTOR - EWRAM + BattleUnit.SIZE)
                enEw.copyInto(it.target.bytes, 0, GTARGET - EWRAM, GTARGET - EWRAM + BattleUnit.SIZE)
                it.stats.decode(enEw, GBATTLESTATS - EWRAM)
            }
            val gen = BattleGenerate(battle, rom, loader, playSt, rng, Mechanics()).also {
                for (i in 0 until BattleGenerate.BATTLE_HIT_MAX) {
                    it.hitArray[i] = u32(enEw, GHITARRAY - EWRAM + 4 * i)
                }
            }
            val state = EventState().also { it.load(enIw, EVGLOBALS - IWRAM) }
            val host = object : EventScriptBattleHost {
                override fun getUnitStructFromEventParameter(pid: Int): Int =
                    table.getUnitFromCharId(pid)

                override fun gameLock(): Int = 0
            }
            val procs = ProcEngine()
            val parent = procs.start(ProcScript("parent", listOf(repeat { }, end())), 0)
            val handler = EventScriptBattle(procs, state, mem, table, gen, host)
            val proc = EventEngineProc().also {
                it.proc = parent
                it.pEventStart = u32(enEw, procAddr - EWRAM + 0x30)
                it.pEventCurrent = u32(enEw, procAddr - EWRAM + 0x38)
                it.evStateBits = u16(enEw, procAddr - EWRAM + 0x3C)
            }

            val rc = handler.event3FScriptBattle.run(proc)
            assertEquals(EVC_ADVANCE_YIELD, rc, "Event3F_ScriptBattle call 1 yields (r0=2)")
            assertNull(gen.scriptedBattleHits, "gActionData.scriptedBattleHits cleared (0)")
            assertEquals(0, actionWatch.u32(step, 0x18), "actiondata watch scriptedBattleHits == 0 at f$step")
            assertEquals(0, u32(exEw, GACTIONDATA - EWRAM + 0x18), "exit dump scriptedBattleHits == 0")

            // Exact hit array: 0x02080000 (BE bytes 00000802), 0x00400002 (02004000), 0x00800000 (00008000).
            assertEquals(0x02080000, gen.hitArray[0], "bhits[0] O'Neill 2 dmg")
            assertEquals(0x00400002, gen.hitArray[1], "bhits[1] Seth missed retaliation")
            assertEquals(0x00800000, gen.hitArray[2], "bhits[2] END")
            for (i in 0 until BattleGenerate.BATTLE_HIT_MAX) {
                assertEquals(bHitsWatch.u32(step, 4 * i), gen.hitArray[i], "bhits[$i] vs watch f$step")
                assertEquals(
                    u32(exEw, GHITARRAY - EWRAM + 4 * i),
                    gen.hitArray[i],
                    "bhits[$i] vs exit dump",
                )
            }

            assertArrayEquals(
                exEw.copyOfRange(GACTOR - EWRAM, GACTOR - EWRAM + BattleUnit.SIZE),
                battle.actor.bytes,
                "gBattleActor vs exit dump",
            )
            assertArrayEquals(
                exEw.copyOfRange(GTARGET - EWRAM, GTARGET - EWRAM + BattleUnit.SIZE),
                battle.target.bytes,
                "gBattleTarget vs exit dump",
            )
            val gotStats = ByteArray(BattleStats.SIZE).also { battle.stats.encode(it, 0) }
            assertArrayEquals(
                exEw.copyOfRange(GBATTLESTATS - EWRAM, GBATTLESTATS - EWRAM + BattleStats.SIZE),
                gotStats,
                "gBattleStats vs exit dump",
            )
        }

        fun verifyScriptBattleCall2(step: Int, procAddr: Int) {
            val enEw = run.region("call_Event3F_ScriptBattle_2_entry", "ewram")
            val exSetEw = run.region("call_SetScriptedBattle_1_exit", "ewram")
            val exEvtEw = run.region("call_Event3F_ScriptBattle_2_exit", "ewram")
            val enIw = run.region("call_Event3F_ScriptBattle_2_entry", "iwram")

            val table = UnitTable(rom).also { it.loadFrom(enEw) }
            val playSt = PlaySt().also { it.decode(enEw, GPLAYST - EWRAM) }
            val bmSt = BmSt().also { it.decode(enEw, GBMST - EWRAM) }
            val rng = RngService()
            val loader = UnitLoader(table, rom, { 0 }, rng, { false })
            val battle = BmBattle(rom, table, loader, playSt, bmSt) { _, _ -> 0 }
            val gen = BattleGenerate(battle, rom, loader, playSt, rng, Mechanics())
            val state = EventState().also { it.load(enIw, EVGLOBALS - IWRAM) }
            val host = object : EventScriptBattleHost {
                override fun getUnitStructFromEventParameter(pid: Int): Int =
                    error("FIGHT_SCRIPT does not look up units")

                override fun gameLock(): Int = 0
            }
            val handler = EventScriptBattle(ProcEngine(), state, mem, table, gen, host)
            val proc = EventEngineProc().also {
                it.pEventStart = u32(enEw, procAddr - EWRAM + 0x30)
                it.pEventCurrent = u32(enEw, procAddr - EWRAM + 0x38)
                it.evStateBits = u16(enEw, procAddr - EWRAM + 0x3C)
            }

            assertNull(gen.scriptedBattleHits, "scriptedBattleHits starts null")
            val rc = handler.event3FScriptBattle.run(proc)
            assertEquals(EVC_ADVANCE_CONTINUE, rc, "FIGHT_SCRIPT returns EVC_ADVANCE_CONTINUE (0)")
            val hits = checkNotNull(gen.scriptedBattleHits) { "scriptedBattleHits set by SetScriptedBattle" }
            assertSame(gen.scriptHits, hits, "stored pointer is script_hits")
            assertEquals(SCRIPT_HITS_ADDR, actionWatch.u32(step, 0x18), "watch scriptedBattleHits ptr")
            assertEquals(
                SCRIPT_HITS_ADDR,
                u32(exSetEw, GACTIONDATA - EWRAM + 0x18),
                "call_SetScriptedBattle_1_exit ptr",
            )
            assertEquals(
                SCRIPT_HITS_ADDR,
                u32(exEvtEw, GACTIONDATA - EWRAM + 0x18),
                "call_Event3F_ScriptBattle_2_exit ptr",
            )

            for (i in 0..3) {
                assertEquals(
                    actionWatch.u32(step, 0x1C + 4 * i),
                    hits[i],
                    "scriptedBattleHits[$i] vs actiondata watch f$step",
                )
                assertEquals(
                    u32(exSetEw, GACTIONDATA - EWRAM + 0x1C + 4 * i),
                    hits[i],
                    "scriptedBattleHits[$i] vs call_SetScriptedBattle_1_exit",
                )
            }
        }
    }

    private object NoNodes : BattleMapNodes {
        override fun chapterId(node: Int) = -1
        override fun isCleared(node: Int) = false
        override fun encounters(node: Int) = 0
        override fun placementFlag(node: Int) = 0
    }

    private companion object {
        const val RUN = "ram_trace_easy_ep2_ai"
        const val EWRAM = 0x02000000
        const val IWRAM = 0x03000000
        const val EVGLOBALS = 0x03000438
        const val GPLAYST = 0x0202BCF0
        const val GBMST = 0x0202BCB0
        const val GBMMAPTERRAIN = 0x0202E4DC
        const val GBATTLESTATS = 0x0203A4D4
        const val GACTOR = 0x0203A4EC
        const val GTARGET = 0x0203A56C
        const val GHITARRAY = 0x0203A5EC
        const val GACTIONDATA = 0x0203A958
        const val SCRIPT_HITS_ADDR = 0x0203A974
        const val AI_STATE = 0x0203AA04
        const val AI_STATE_SIZE = 144
        const val AI_DECISION_SIZE = 12

        fun u16(b: ByteArray, at: Int): Int =
            (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

        fun u32(b: ByteArray, at: Int): Int = u16(b, at) or (u16(b, at + 2) shl 16)

        fun put32(b: ByteArray, at: Int, v: Int) {
            b[at] = v.toByte()
            b[at + 1] = (v ushr 8).toByte()
            b[at + 2] = (v ushr 16).toByte()
            b[at + 3] = (v ushr 24).toByte()
        }

        fun decodeAiState(b: ByteArray, s: AiState) {
            b.copyInto(s.units, 0, 0, AiState.UNITS_SIZE)
            s.unitIt = u32(b, 0x74) - AI_STATE
            s.orderState = b[0x78].toInt() and 0xFF
            s.decideState = b[0x79].toInt() and 0xFF
            s.dangerMapFilled = b[0x7A] != 0.toByte()
            s.flags = b[0x7B].toInt() and 0xFF
            s.unk7C = b[0x7C].toInt() and 0xFF
            s.combatWeightTableId = b[0x7D].toInt() and 0xFF
            s.unk7E = b[0x7E].toInt() and 0xFF
            s.specialItemFlags = u32(b, 0x80)
            s.unk84 = b[0x84].toInt() and 0xFF
            s.bestBlueMov = b[0x85].toInt() and 0xFF
            for (i in 0 until 8) s.cmdResult[i] = b[0x86 + i]
        }

        fun encodeAiState(s: AiState): ByteArray = ByteArray(AI_STATE_SIZE).also { b ->
            s.units.copyInto(b, 0, 0, AiState.UNITS_SIZE)
            put32(b, 0x74, AI_STATE + s.unitIt)
            b[0x78] = s.orderState.toByte()
            b[0x79] = s.decideState.toByte()
            b[0x7A] = if (s.dangerMapFilled) 1 else 0
            b[0x7B] = s.flags.toByte()
            b[0x7C] = s.unk7C.toByte()
            b[0x7D] = s.combatWeightTableId.toByte()
            b[0x7E] = s.unk7E.toByte()
            put32(b, 0x80, s.specialItemFlags)
            b[0x84] = s.unk84.toByte()
            b[0x85] = s.bestBlueMov.toByte()
            for (i in 0 until 8) b[0x86 + i] = s.cmdResult[i]
        }

        fun decodeAiDecision(b: ByteArray, d: AiDecision) {
            d.actionId = b[0].toInt() and 0xFF
            d.unitId = b[1].toInt() and 0xFF
            d.xMove = b[2].toInt() and 0xFF
            d.yMove = b[3].toInt() and 0xFF
            d.unk04 = b[4].toInt() and 0xFF
            d.unk05 = b[5].toInt() and 0xFF
            d.targetId = b[6].toInt() and 0xFF
            d.itemSlot = b[7].toInt() and 0xFF
            d.xTarget = b[8].toInt() and 0xFF
            d.yTarget = b[9].toInt() and 0xFF
            d.actionPerformed = b[10] != 0.toByte()
        }

        fun encodeAiDecision(d: AiDecision): ByteArray = ByteArray(AI_DECISION_SIZE).also { b ->
            b[0] = d.actionId.toByte()
            b[1] = d.unitId.toByte()
            b[2] = d.xMove.toByte()
            b[3] = d.yMove.toByte()
            b[4] = d.unk04.toByte()
            b[5] = d.unk05.toByte()
            b[6] = d.targetId.toByte()
            b[7] = d.itemSlot.toByte()
            b[8] = d.xTarget.toByte()
            b[9] = d.yTarget.toByte()
            b[10] = if (d.actionPerformed) 1 else 0
        }
    }
}
