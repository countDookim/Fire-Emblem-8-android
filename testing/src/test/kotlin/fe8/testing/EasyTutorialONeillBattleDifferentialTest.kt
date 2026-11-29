package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BattleGenerate
import fe8.game.bm.BattleStats
import fe8.game.bm.BattleUnit
import fe8.game.bm.BmBattle
import fe8.game.bm.BmMap
import fe8.game.bm.BmSt
import fe8.game.bm.CamMove
import fe8.game.bm.ChapterData
import fe8.game.bm.EntityBmMaps
import fe8.game.bm.Mu
import fe8.game.bm.MuCtrl
import fe8.game.bm.MuCtrlHooks
import fe8.game.bm.MuHooks
import fe8.game.bm.MuProc
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.event.EventConst.EVC_ADVANCE_YIELD
import fe8.game.event.EventConst.EVC_STOP_YIELD
import fe8.game.event.EventConst.EV_EXEC_CUTSCENE
import fe8.game.event.EventConst.EV_EXEC_QUIET
import fe8.game.event.EventConst.EV_STATE_0002
import fe8.game.event.EventConst.EV_STATE_ABORT
import fe8.game.event.EventConst.EV_STATE_NOSKIP
import fe8.game.event.EventEngine
import fe8.game.event.EventEngineHooks
import fe8.game.event.EventEngineProc
import fe8.game.event.EventHandler
import fe8.game.event.EventInfoHooks
import fe8.game.event.EventInfos
import fe8.game.event.EventMoveUnit
import fe8.game.event.EventMoveUnitHost
import fe8.game.event.EventScrCore
import fe8.game.event.EventScriptBattle
import fe8.game.event.EventScriptBattleHost
import fe8.game.event.EventState
import fe8.game.event.EventText
import fe8.game.event.EventTextHost
import fe8.game.event.EventUnitState
import fe8.game.event.EventUnitStateHooks
import fe8.game.event.ScriptMemory
import fe8.game.flags.Fe8EventFlags
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.core.mechanics.Mechanics
import gbafe.core.rng.RngService
import gbafe.input.KeyStatus
import gbafe.proc.ProcBoolFunc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.whileTrue
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * PC-10j: O'Neill vs Seth scripted battle in `ram_trace_newgame_easy` (`f25148..25750`), covering
 * `EventScr_Prologue_Turn3` -> `EventScr_Prologue_OneillSethBattle`:
 *
 * - Move (`f25148..25175`): nothing writes `gActionData.scriptedBattleHits` before `f25176`
 *   (`actiondata` watch `+0x18` stays `0`); O'Neill (`red[0]`, id `0x81`) walks `(10,8) -> (9,6)`
 *   under `Event2F_MoveUnit` / `MuCtrl` / `Mu`, clearing `US_HIDDEN` at `f25174`, and `Event30_ENUN`
 *   advances `pEventCurrent` to `StartBattle` (`0x089EF61C`) at `f25175`.
 * - Scripted battle + deamon (`f25176..25731`): `StartBattle`, `NormalDamage(0, 0)`,
 *   `MissedAttack(1, 0)`, `EndAttack`, and `FIGHT(0x68, 0x02, 0, 0)` (`Event3F_ScriptBattle`
 *   subcommand `0`) run at `f25176`: `GenerateScriptBattleHitFormEventQueue` fills `script_hits`,
 *   `ProcScr_ScriptBattleDeamon` blocks `ProcScr_StdEventEngine` (mark -> `PROC_MARK_EVENT_ANIM`),
 *   and `BattleGenerate` / `BattleUnwindScripted` / `BattleGenerateHitScriptedDamage` produce exact
 *   `gBattleActor`, `gBattleTarget`, `gBattleStats`, `gBattleHitArray` (`2` damage, then `ATTR_MISS`
 *   retaliation), `gBattleHitIterator`, cleared `scriptedBattleHits`, and unchanged RNG vs `r25176`.
 *   Across `f25177..25731`, `ScriptBattleDeamon` checks `gBmSt.lock`, runs
 *   `EventBattleReloadBmStatus` at `f25729` (Seth HP `13 -> 11`), pauses through the `bm0 == 0`
 *   mid-pass completion at `f25730`, and ends at `f25731` (unlocking the event proc at mark `6`).
 * - Battle quote (`f25222..25311`): `CallBattleQuoteEventsIfAny(0x68, 0x02)` matches the `pidB == 0`
 *   entry for `CHARACTER_ONEILL` in `gBattleTalkList`, sets `EVFLAG_BATTLE_QUOTES` (flag `1`,
 *   `flags` watch byte `0x20` bit `0`, raw bit `0x100`) and slot `2 = 0x0916`, and calls
 *   `EventEngine_CreateBattle(EventScr_DisplayBattleQuote)` on tree `3`. Stepping
 *   `ProcScr_BattleEventEngine` with `EventEngine` / `EventScrCore` / `EventText` matches
 *   `BattleEventEngineExists`, `pEventCurrent`, `evStateBits`, `scrCur`, and `lockCnt` per frame
 *   from `f25223` until teardown at `f25311`.
 *
 * Not exercised: `StartEventBattle` item/staff overrides and `scripted == 0`, `CallEvent` queue
 * execution (`callQueue` is empty), and the post-battle `FlashCursor` / `Text(0x915)` tail
 * (`f25748..26310`).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(180)
class EasyTutorialONeillBattleDifferentialTest {
    private var shared: Rig? = null
    private var loaded = false

    @AfterAll
    fun releaseRig() {
        shared = null
        loaded = false
    }

    private fun rig(): Rig {
        if (!loaded) {
            shared = loadRig()
            loaded = true
        }
        val r = shared
        assumeTrue(r != null, "reference data, nm file, or ROM not present")
        return r!!
    }

    private fun loadRig(): Rig? {
        val ref = ReferenceData.fromEnvironment()
        val assets = File(
            System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        )
        val romFile = File(assets, "baserom.gba")
        val names = ProcArrayDump.romNames()
        if (!ref.available || !romFile.isFile || names.isEmpty()) return null
        val run = ref.run(RUN)
        if (!run.hasWatch("procs") || !run.hasWatch("blue") || !run.hasWatch("red") ||
            !run.hasWatch("actiondata") || !run.hasWatch("evglobals") || !run.hasWatch("flags") ||
            !run.hasWatch("gbmst") || !run.hasWatch("gplayst") || !run.hasWatch("rng")
        ) {
            return null
        }
        return Rig(romFile.readBytes(), run, names)
    }

    @Test
    @VerifiesPort("Event2F_MoveUnit", "Event30_ENUN")
    fun `ONeill moves from 10 8 to 9 6 at f25174 and scriptedBattleHits stays null before f25176`() {
        rig().verifyMoveWindow()
    }

    @Test
    @VerifiesPort(
        "Event3F_ScriptBattle",
        "GenerateScriptBattleHitFormEventQueue",
        "ScriptBattleDeamon",
        "EventBattleReloadBmStatus",
        "BattleGenerate",
        "BattleUnwindScripted",
        "BattleGenerateHitScriptedDamage",
        "BattleUpdateBattleStats",
        "BattleGenerateHitEffects",
        "EvtBattleGenerateReal",
        "EvtBattleGenerateRealInternal",
    )
    fun `FIGHT with MissedAttack runs Event3F_ScriptBattle BattleUnwindScripted and ScriptBattleDeamon f25176 to f25731`() {
        rig().verifyFightAndDeamonWindow()
    }

    @Test
    @VerifiesPort(
        "EventEngine_CreateBattle",
        "BattleEventEngineExists",
        "CallBattleQuoteEventInBattle",
        "CallBattleQuoteEventsIfAny",
        "GetBattleQuoteEntry",
        "GetEventTriggerState",
    )
    fun `pre-battle quote at f25223 starts BattleEventEngine sets flag and ends at f25311`() {
        rig().verifyBattleQuoteWindow()
    }

    private class Rig(
        romBytes: ByteArray,
        private val run: ReferenceData.Run,
        private val names: Map<Int, String>,
    ) {
        private val rom = RomView.ofRom(romBytes)
        private val chapters = ChapterData(rom)
        private val mem = ScriptMemory { a ->
            val o = a - ROM_BASE
            (romBytes[o].toInt() and 0xFF) or ((romBytes[o + 1].toInt() and 0xFF) shl 8)
        }
        private val procsWatch = run.watch("procs")
        private val blueWatch = run.watch("blue")
        private val redWatch = run.watch("red")
        private val actionDataWatch = run.watch("actiondata")
        private val evGlobalsWatch = run.watch("evglobals")
        private val flagsWatch = run.watch("flags")
        private val bmStWatch = run.watch("gbmst")
        private val playStWatch = run.watch("gplayst")
        private val rngWatch = run.watch("rng")
        private val bActorWatch = run.watch("bactor")
        private val bTargetWatch = run.watch("btarget")
        private val bStatsWatch = run.watch("bstats")
        private val bHitsWatch = run.watch("bhits")

        fun verifyMoveWindow() {
            for (s in MOVE_FIRST..MOVE_LAST) {
                assertEquals(
                    0,
                    actionDataWatch.u32(s, ACTION_SCRIPTED_PTR),
                    "gActionData.scriptedBattleHits stays null before FIGHT at f$s",
                )
            }

            val ewBefore = run.region("r25147", "ewram")
            val procs = ProcEngine().also { it.init() }
            val state = EventState().also { it.load(evGlobalsWatch.step(MOVE_SEED), 0) }
            val flags = Fe8EventFlags.create().also { it.copyIn(flagsWatch.step(MOVE_SEED)) }
            val keys = KeyStatus()
            val bmSt = BmSt().also { it.decode(bmStWatch.step(MOVE_SEED), 0) }
            val playSt = PlaySt().also { it.decode(playStWatch.step(MOVE_SEED), 0) }
            val rng = RngService().also {
                it.primary.load(
                    rngWatch.u16(MOVE_SEED, 0),
                    rngWatch.u16(MOVE_SEED, 2),
                    rngWatch.u16(MOVE_SEED, 4),
                )
            }
            val table = UnitTable(rom).also { it.loadFrom(ewBefore) }
            val map = BmMap(rom, chapters, bmSt).also { it.initChapterMap(playSt.chapterIndex) }
            copyMapLayer(ewBefore, ADDR_MAP_UNIT, map, map.unit)
            copyMapLayer(ewBefore, ADDR_MAP_OTHER, map, map.other)
            val entityMaps = EntityBmMaps(map, table, playSt).also {
                it.traps = EntityBmMaps.Traps.NONE
            }
            val camMove = CamMove(procs, bmSt)
            val mu = Mu(
                procs, bmSt, playSt, keys, camMove.script,
                object : MuHooks {
                    override fun classAttributes(jid: Int): Int =
                        rom.u32(CLASS_DATA + (jid - 1) * CLASS_DATA_SIZE + 0x28)

                    override fun classSlowWalking(jid: Int): Int =
                        rom.u8(CLASS_DATA + (jid - 1) * CLASS_DATA_SIZE + 0x07)
                },
                rom,
            ).also { it.initMus() }
            val loader = UnitLoader(
                table, rom, { 0 }, rng, { false },
            ).apply {
                bmMap = map
                weatherId = { playSt.chapterWeatherId }
            }
            val muCtrl = MuCtrl(
                procs, mu, table, map, loader, rng, keys,
                object : MuCtrlHooks {
                    override fun refreshEntityBmMaps() = entityMaps.refreshEntityBmMaps()
                },
            )
            var lock = bmStWatch.u8(MOVE_SEED, 1)
            val engine = EventEngine(
                procs, state, mem,
                object : EventEngineHooks {
                    override fun blendY(): Int = 0
                    override fun chapterIndex(): Int = playSt.chapterIndex
                    override fun lockGame() {
                        lock++
                    }
                },
            )
            for (code in 0..0xFF) engine.register(code, EventHandler { EVC_STOP_YIELD })
            EventScrCore(state, mem, flags = flags, rng = rng, playSt = playSt, keys = keys)
                .registerAll(engine)
            val unitState = EventUnitState(
                state, mem, table, loader,
                object : EventUnitStateHooks {
                    override fun unitAt(x: Int, y: Int): Int = map.unit[y, x]
                    override fun refreshMapAndSprites() = entityMaps.refreshEntityBmMaps()
                },
            )
            val moveUnit = EventMoveUnit(
                state, mem, table, map, mu, muCtrl,
                { pid -> unitState.getUnitStructFromEventParameter(pid) },
                object : EventMoveUnitHost {
                    override fun camMoveExists(): Boolean = procs.find(camMove.script) != null
                    override fun ensureCameraOntoPosition(
                        proc: EventEngineProc,
                        x: Int,
                        y: Int,
                    ): Boolean = camMove.ensureCameraOntoPosition(proc.proc, x, y)

                    override fun refreshEntityBmMaps() = entityMaps.refreshEntityBmMaps()
                },
            )
            moveUnit.registerOn(engine)

            assertEquals(10, table.xPos(ONEILL_ID), "O'Neill starts at x=10")
            assertEquals(8, table.yPos(ONEILL_ID), "O'Neill starts at y=8")
            val evProc = engine.create(TURN3_SCRIPT, EV_EXEC_CUTSCENE)
            assertEquals(1, lock, "cutscene turn-3 event locks game")

            var arrived = false
            for (step in MOVE_FIRST..MOVE_LAST) {
                if (bmStWatch.u8(step, 0) == 0) continue
                keys.updateWith(run.inputs[step - 1])
                procs.run(procs.root(3))
                procs.run(procs.root(5))

                val dump = ProcArrayDump.ofWatch(procsWatch, step, names)
                val wantMcs = dump.findAll(PROC_SCR_MUCTRL)
                val wantMus = dump.findAll(PROC_SCR_MU)
                val gotMcs = procs.procs.filter { it.script === muCtrl.script }
                val gotMus = procs.procs.filter { it.script === mu.script }
                assertEquals(wantMcs.size, gotMcs.size, "MuCtrl count f$step")
                assertEquals(wantMus.size, gotMus.size, "Mu count f$step")
                if (wantMus.isNotEmpty() && gotMus.isNotEmpty()) {
                    val wm = wantMus.single()
                    val gm = gotMus.single().state as MuProc
                    assertEquals(wm.u8(MU_STATE), gm.state, "Mu state f$step")
                    assertEquals(wm.u8(MU_FACING).toByte().toInt(), gm.facing, "Mu facing f$step")
                    assertEquals(wm.u16(MU_MOVE_CLK), gm.moveClockQ4, "Mu clk f$step")
                    assertEquals(wm.u16(MU_XQ4).toShort().toInt(), gm.xQ4, "Mu xQ4 f$step")
                    assertEquals(wm.u16(MU_YQ4).toShort().toInt(), gm.yQ4, "Mu yQ4 f$step")
                }

                val red = redWatch.step(step)
                assertEquals(red[UNIT_X].toInt(), table.xPos(ONEILL_ID), "O'Neill x f$step")
                assertEquals(red[UNIT_Y].toInt(), table.yPos(ONEILL_ID), "O'Neill y f$step")
                assertEquals(
                    u32(red, UNIT_STATE) and US_HIDDEN,
                    table.state(ONEILL_ID) and US_HIDDEN,
                    "O'Neill US_HIDDEN f$step",
                )
                val dumpEv = dump.find("ProcScr_StdEventEngine")!!
                assertEquals(dumpEv.u32(EV_CURRENT), evProc.pEventCurrent, "pEventCurrent f$step")
                if (step == MOVE_ARRIVE) {
                    assertEquals(9, table.xPos(ONEILL_ID), "O'Neill arrives x=9 at f25174")
                    assertEquals(6, table.yPos(ONEILL_ID), "O'Neill arrives y=6 at f25174")
                    assertEquals(0, table.state(ONEILL_ID) and US_HIDDEN, "US_HIDDEN cleared f25174")
                    arrived = true
                }
            }
            assertTrue(arrived, "reached arrival step f$MOVE_ARRIVE")
            assertEquals(START_BATTLE_PC, evProc.pEventCurrent, "ENUN advances to StartBattle f25175")
            assertEquals(0, map.unit[8, 10], "old O'Neill tile empty on gBmMapUnit")
            assertEquals(ONEILL_ID, map.unit[6, 9], "new O'Neill tile marked on gBmMapUnit")
            assertEquals(0, procs.procs.count { it.script === muCtrl.script }, "MuCtrl ended")
            assertEquals(0, procs.procs.count { it.script === mu.script }, "Mu ended")
        }

        fun verifyFightAndDeamonWindow() {
            val before = run.region("r$FIGHT_BEFORE", "ewram")
            val beforeIw = run.region("r$FIGHT_BEFORE", "iwram")
            val after = run.region("r$FIGHT_STEP", "ewram")

            val table = UnitTable(rom).also { it.loadFrom(before) }
            val playSt = PlaySt().also { it.decode(before, GPLAYST - EWRAM) }
            val bmSt = BmSt().also { it.decode(before, GBMST - EWRAM) }
            val terrainRows = u32(before, GBMMAPTERRAIN - EWRAM) - EWRAM
            val terrainAt = { y: Int, x: Int ->
                before[u32(before, terrainRows + 4 * y) - EWRAM + x].toInt() and 0xFF
            }
            val rng = RngService().also {
                it.primary.load(u16(beforeIw, 0), u16(beforeIw, 2), u16(beforeIw, 4))
            }
            val loader = UnitLoader(table, rom, { 0 }, rng, { false })
            val battle = BmBattle(rom, table, loader, playSt, bmSt, terrainAt)
            val gen = BattleGenerate(battle, rom, loader, playSt, rng, Mechanics())

            val prevHits = bHitsWatch.step(FIGHT_BEFORE)
            val prevScripts = actionDataWatch.step(FIGHT_BEFORE)
            for (i in 0 until BattleGenerate.BATTLE_HIT_MAX) {
                gen.hitArray[i] = u32(prevHits, 4 * i)
                gen.scriptHits[i] = u32(prevScripts, ACTION_SCRIPT_HITS + 4 * i)
            }
            before.copyInto(battle.actor.bytes, 0, GACTOR - EWRAM, GACTOR - EWRAM + BattleUnit.SIZE)
            before.copyInto(battle.target.bytes, 0, GTARGET - EWRAM, GTARGET - EWRAM + BattleUnit.SIZE)
            battle.stats.decode(before, GBATTLESTATS - EWRAM)

            val procs = ProcEngine().also { it.init() }
            val state = EventState().also { it.load(evGlobalsWatch.step(FIGHT_BEFORE), 0) }
            val flags = Fe8EventFlags.create().also { it.copyIn(flagsWatch.step(FIGHT_BEFORE)) }
            val keys = KeyStatus()

            var frame = FIGHT_BEFORE
            var lockVal = bmStWatch.u8(FIGHT_BEFORE, 1)
            var animationStarted = false
            var scriptedArg = false
            var useMapAnimsArg = true
            var aiRefreshes = 0
            var entityRefreshes = 0
            var spriteRefreshes = 0
            val host = object : EventScriptBattleHost {
                override fun getUnitStructFromEventParameter(pid: Int): Int =
                    table.getUnitFromCharId(pid)

                override fun gameLock(): Int = lockVal

                override fun startScriptBattleAnim(scripted: Boolean, useMapAnims: Boolean) {
                    animationStarted = true
                    scriptedArg = scripted
                    useMapAnimsArg = useMapAnims
                    // BeginAnimsOnBattleAnimations increments gBmSt.lock (1 -> 2) at f25176.
                    lockVal = bmStWatch.u8(FIGHT_STEP, 1)
                }

                override fun aiRefreshMap() {
                    aiRefreshes++
                }

                override fun refreshEntityBmMaps() {
                    entityRefreshes++
                }

                override fun refreshUnitSprites() {
                    spriteRefreshes++
                }
            }

            val engine = EventEngine(procs, state, mem)
            for (code in 0..0xFF) engine.register(code, EventHandler { EVC_STOP_YIELD })
            EventScrCore(state, mem, flags = flags, rng = rng, playSt = playSt, keys = keys)
                .registerAll(engine)
            val scriptBattle = EventScriptBattle(procs, state, mem, table, gen, host)
            scriptBattle.registerOn(engine)

            val dumpBefore = ProcArrayDump.ofWatch(procsWatch, FIGHT_BEFORE, names)
                .find("ProcScr_StdEventEngine")!!
            val evProc = engine.create(dumpBefore.u32(EV_START), dumpBefore.u8(EV_EXEC_TYPE))
            evProc.pEventIdk = dumpBefore.u32(EV_IDK)
            evProc.pEventCurrent = dumpBefore.u32(EV_CURRENT)
            evProc.evStateBits = dumpBefore.u16(EV_STATE_BITS)
            evProc.evStallTimer = dumpBefore.u16(EV_STALL_TIMER)
            val parent = evProc.proc!!
            parent.scrCur = 4 // repeat(onUpdateFn)
            assertEquals(START_BATTLE_PC, evProc.pEventCurrent, "parked at StartBattle")
            assertNull(gen.scriptedBattleHits, "scriptedBattleHits null before FIGHT")

            // f25176: StartBattle, NormalDamage(0,0), MissedAttack(1,0), EndAttack, FIGHT(0x68, 0x02, 0, 0).
            // gameLock() reads the pre-command lock at f25175 (1).
            procs.run(procs.root(3))
            assertTrue(animationStarted, "StartScriptBattleAnim called")
            assertTrue(scriptedArg, "scripted battle waits for animation")
            assertFalse(useMapAnimsArg, "FIGHT uses full animation, not map anim")
            assertEquals(PROC_MARK_EVENT_ANIM, parent.mark, "event proc mark while fighting")
            assertEquals(1, parent.lockCnt, "deamon blocks parent event proc")
            assertNotNull(procs.find(scriptBattle.deamonScript), "ScriptBattleDeamon started")
            assertEquals(3, state.slots[0xD], "slot 0xD counts 2 hits + EndAttack")
            assertEquals(FLASH_CURSOR_PC, evProc.pEventCurrent, "FIGHT yields to FlashCursor")
            assertEquals(
                ProcArrayDump.ofWatch(procsWatch, FIGHT_STEP + 1, names)
                    .find("ProcScr_StdEventEngine")!!.u32(EV_CURRENT),
                evProc.pEventCurrent,
                "post-FIGHT pc matches f25177",
            )

            // Verify generated script_hits words against actiondata watch at f25176.
            val afterActionWatch = actionDataWatch.step(FIGHT_STEP)
            for (i in 0..2) {
                assertEquals(
                    "%08X".format(u32(afterActionWatch, ACTION_SCRIPT_HITS + 4 * i)),
                    "%08X".format(gen.scriptHits[i]),
                    "script_hits[$i]",
                )
            }

            // Compare full battle units, gBattleStats, gBattleHitArray, iterator, cleared ptr, RNG.
            assertBytesMatch("gBattleActor", after, GACTOR - EWRAM, battle.actor.bytes, BattleUnit.SIZE)
            assertBytesMatch("gBattleTarget", after, GTARGET - EWRAM, battle.target.bytes, BattleUnit.SIZE)
            assertEquals(
                hex(bActorWatch.step(FIGHT_STEP), BattleUnit.SIZE),
                hex(battle.actor.bytes, BattleUnit.SIZE),
                "bactor watch",
            )
            assertEquals(
                hex(bTargetWatch.step(FIGHT_STEP), BattleUnit.SIZE),
                hex(battle.target.bytes, BattleUnit.SIZE),
                "btarget watch",
            )
            val encodedStats = ByteArray(BattleStats.SIZE).also { battle.stats.encode(it, 0) }
            assertEquals(
                hex(after.copyOfRange(GBATTLESTATS - EWRAM, GBATTLESTATS - EWRAM + BattleStats.SIZE), BattleStats.SIZE),
                hex(encodedStats, BattleStats.SIZE),
                "gBattleStats dump",
            )
            assertEquals(
                hex(bStatsWatch.step(FIGHT_STEP), BattleStats.SIZE),
                hex(encodedStats, BattleStats.SIZE),
                "bstats watch",
            )
            val hitsWatchStep = bHitsWatch.step(FIGHT_STEP)
            for (i in 0 until BattleGenerate.BATTLE_HIT_MAX) {
                assertEquals(
                    "%08X".format(u32(after, GHITARRAY - EWRAM + 4 * i)),
                    "%08X".format(gen.hitArray[i]),
                    "gBattleHitArray[$i] dump",
                )
                assertEquals(
                    "%08X".format(u32(hitsWatchStep, 4 * i)),
                    "%08X".format(gen.hitArray[i]),
                    "gBattleHitArray[$i] watch",
                )
            }
            assertEquals(0x02080000, gen.hitArray[0], "hit 0: O'Neill deals 2 damage")
            assertEquals(0x00400002, gen.hitArray[1], "hit 1: Seth MissedAttack retaliation")
            assertEquals(0x00800000, gen.hitArray[2], "hit 2: INFO_END")
            assertEquals(
                u32(after, GHITARRAY - EWRAM + 4 * BattleGenerate.BATTLE_HIT_MAX),
                GHITARRAY + 4 * gen.hitIterator,
                "gBattleHitIterator",
            )
            assertEquals(2, gen.hitIterator, "iterator stopped at END hit")
            assertNull(gen.scriptedBattleHits, "scriptedBattleHits cleared after unwind")
            assertEquals(0, u32(after, GACTIONDATA - EWRAM + ACTION_SCRIPTED_PTR), "dump ptr cleared")
            for (w in 0 until 3) {
                assertEquals(rngWatch.u16(FIGHT_STEP, 2 * w), rng.primary.word(w), "rng word $w")
            }
            assertEquals(11, battle.target.bytes[UNIT_CUR_HP].toInt() and 0xFF, "battle target HP")
            assertEquals(13, table.bytes[SETH_OFFSET + UNIT_CUR_HP].toInt() and 0xFF, "Seth map HP before reload")

            // Step ScriptBattleDeamon frame-by-frame f25177..25731.
            // Because StdEventEngine/ScriptBattleDeamon run at the start of tree 3 before
            // ekrBattleEnding / NewBMXFADE, the deamon sees gBmSt.lock left at the end of f - 1.
            // Frame f25729 has bm0 == 0 (VBlank after Deamon+BMXFADE), so f25730 completes that
            // pass without calling Proc_Run; f25731 runs PROC_END on the deamon.
            var reloadFrame = -1
            for (f in FIGHT_STEP + 1..DEAMON_END) {
                frame = f - 1
                lockVal = bmStWatch.u8(frame, 1)
                if (bmStWatch.u8(f - 1, 0) != 0) {
                    procs.run(procs.root(3))
                }
                assertEquals(
                    blueWatch.u8(f, UNIT_CUR_HP),
                    table.bytes[SETH_OFFSET + UNIT_CUR_HP].toInt() and 0xFF,
                    "Seth HP f$f",
                )
                assertEquals(
                    redWatch.u8(f, UNIT_CUR_HP),
                    table.bytes[ONEILL_OFFSET + UNIT_CUR_HP].toInt() and 0xFF,
                    "O'Neill HP f$f",
                )
                if (reloadFrame < 0 &&
                    (table.bytes[SETH_OFFSET + UNIT_CUR_HP].toInt() and 0xFF) == 11
                ) {
                    reloadFrame = f
                }
                val wantDeamon = ProcArrayDump.ofWatch(procsWatch, f, names)
                    .find("ProcScr_ScriptBattleDeamon") != null
                val gotDeamon = procs.find(scriptBattle.deamonScript) != null
                assertEquals(wantDeamon, gotDeamon, "deamon exists f$f")
                val wantMark = if (f < RELOAD_FRAME) PROC_MARK_EVENT_ANIM else EventEngine.PROC_MARK_EVENT
                assertEquals(wantMark, parent.mark, "event proc mark f$f")
            }
            assertEquals(RELOAD_FRAME, reloadFrame, "EventBattleReloadBmStatus frame")
            assertEquals(1, aiRefreshes, "AiRefreshMap called once")
            assertEquals(1, entityRefreshes, "RefreshEntityBmMaps called once")
            assertEquals(1, spriteRefreshes, "RefreshUnitSprites called once")
            assertEquals(0, parent.lockCnt, "event proc unblocked after deamon PROC_END f25731")
            assertEquals(EventEngine.PROC_MARK_EVENT, parent.mark, "event proc mark restored")
            assertNull(procs.find(scriptBattle.deamonScript), "deamon ended by f25731")
            assertEquals(11, table.bytes[SETH_OFFSET + UNIT_CUR_HP].toInt() and 0xFF, "Seth HP 11")
            assertEquals(23, table.bytes[ONEILL_OFFSET + UNIT_CUR_HP].toInt() and 0xFF, "O'Neill HP 23")
            assertEquals(
                0,
                u32(table.bytes, SETH_OFFSET + UNIT_STATE) and US_UNSELECTABLE,
                "Seth US_UNSELECTABLE cleared",
            )
            assertEquals(
                0,
                u32(table.bytes, ONEILL_OFFSET + UNIT_STATE) and US_UNSELECTABLE,
                "O'Neill US_UNSELECTABLE cleared",
            )
        }

        fun verifyBattleQuoteWindow() {
            val procs = ProcEngine().also { it.init() }
            val state = EventState().also { it.load(evGlobalsWatch.step(QUOTE_BEFORE), 0) }
            val flags = Fe8EventFlags.create().also { it.copyIn(flagsWatch.step(QUOTE_BEFORE)) }
            val playSt = PlaySt().also { it.decode(playStWatch.step(QUOTE_BEFORE), 0) }
            val rng = RngService()
            val keys = KeyStatus()

            var resetFontCalls = 0
            var endTalkCalls = 0
            var cleanupCalls = 0
            val engine = EventEngine(
                procs, state, mem,
                object : EventEngineHooks {
                    override fun resetTextFont() {
                        resetFontCalls++
                    }

                    override fun endEventTalk() {
                        endTalkCalls++
                    }

                    override fun eventEndCleanup(proc: EventEngineProc) {
                        cleanupCalls++
                    }
                },
            )
            for (code in 0..0xFF) engine.register(code, EventHandler { EVC_STOP_YIELD })
            EventScrCore(state, mem, flags = flags, rng = rng, playSt = playSt, keys = keys)
                .registerAll(engine)

            var step = QUOTE_BEFORE
            var initTalkCalls = 0
            var startedMsg = 0
            var talkNoskipSet = false
            var blendCalls = 0
            var fadeFacesCalls = 0
            val faceWaitScript = ProcScript(
                "gUnknown_08591DE8_wait",
                listOf(
                    whileTrue(
                        ProcBoolFunc {
                            ProcArrayDump.ofWatch(procsWatch, step, names)
                                .find("gUnknown_08591DE8") != null
                        },
                    ),
                    end(),
                ),
            )
            EventText(
                state, mem,
                object : EventTextHost {
                    override fun endTalk() {}
                    override fun endCgText() {}
                    override fun endBoxDialogue() {}
                    override fun changeUnitSpritePalette(id: Int) {}
                    override fun disableMapDisp(proc: EventEngineProc): Int = EVC_ADVANCE_YIELD
                    override fun refreshBMapGraphics() {}
                    override fun clearTalkTilemaps() {}
                    override fun enableMapDisp(proc: EventEngineProc): Int = EVC_ADVANCE_YIELD
                    override fun clearTalkBubble() {}
                    override fun resetAllFaces() {}
                    override fun faceExists(): Boolean = true
                    override fun fadeOutFacesAndWait(proc: EventEngineProc) {
                        fadeFacesCalls++
                        procs.startBlocking(faceWaitScript, proc.proc!!)
                    }

                    override fun resumeTalk() {}
                    override fun isTalkRunning(): Boolean =
                        startedMsg != 0 && (
                            step == QUOTE_START + 1 ||
                                ProcArrayDump.ofWatch(procsWatch, step - 1, names)
                                    .find("gProcScr_Talk") != null
                            )

                    override fun cgTextExists(): Boolean = false
                    override fun boxDialogueExists(): Boolean = false
                    override fun talkChoiceResult(): Int = 0
                    override fun setBlendAlpha(a: Int, b: Int) {
                        blendCalls++
                    }

                    override var textSpeed: Int = 0
                    override fun initTalk(chr: Int, lines: Int, unpackBubble: Boolean) {
                        initTalkCalls++
                    }

                    override fun startTalkMsg(x: Int, y: Int, msg: Int) {
                        startedMsg = msg
                    }

                    override fun setTalkFlag(flag: Int) {
                        if (flag == TALK_FLAG_NOSKIP) talkNoskipSet = true
                    }

                    override fun startCgText(msg: Int, flags: Int) {}
                    override fun boxDialogueSize(msg: Int): Pair<Int, Int> = 0 to 0
                    override fun startBoxDialogue(x: Int, y: Int, msg: Int, flags: Int) {}
                },
            ).registerOn(engine)

            val infos = EventInfos(mem, flags, playSt).also {
                it.hooks = object : EventInfoHooks {
                    override fun callBattleQuoteEventInBattle(msg: Int) =
                        engine.callBattleQuoteEventInBattle(msg)

                    override fun createBattle(event: Int) {
                        engine.createBattle(event)
                    }
                    override fun unitActionType(): Int = ACTION_COMBAT
                    override fun getBattleMapKind(): Int = 0
                }
            }

            // Before f25223: BattleEventEngine does not exist and EVFLAG_BATTLE_QUOTES (watch bit 0x100) is clear.
            assertFalse(engine.battleEventEngineExists(), "BattleEventEngine absent f25222")
            assertFalse(infos.getEventTriggerState(FLAG_BATTLE_QUOTES), "flag 1 clear f25222")
            assertEquals(0, flagsWatch.u8(QUOTE_BEFORE, 0x20) and 1, "watch bit 0x100 clear f25222")

            // f25223: ekrBattle_HandlePreEventMaybe calls CallBattleQuoteEventsIfAny(PID_ONEILL, PID_SETH).
            step = QUOTE_START
            infos.callBattleQuoteEventsIfAny(PID_ONEILL, PID_SETH)

            assertTrue(engine.battleEventEngineExists(), "BattleEventEngineExists true f25223")
            assertTrue(infos.getEventTriggerState(FLAG_BATTLE_QUOTES), "flag 1 set f25223")
            val flagBytes = ByteArray(FLAG_WATCH_BYTES).also { flags.copyOut(it) }
            assertArrayEquals(flagsWatch.step(QUOTE_START), flagBytes, "flags watch f25223")
            assertEquals(1, flagBytes[0x20].toInt() and 1, "watch bit 0x100 set f25223")
            assertEquals(QUOTE_MSG, state.slots[2], "slot 2 holds quote msg 0x0916")

            val battleProc = checkNotNull(procs.find(engine.battleScript)) { "battleScript proc" }
            val battleState = battleProc.state as EventEngineProc
            assertEquals(EventEngine.PROC_TREE_3, battleProc.rootIndex, "PROC_TREE_3")
            assertNull(battleProc.parent, "root proc has null parent")
            assertEquals(EventEngine.PROC_MARK_EVENT, battleProc.mark, "PROC_MARK_EVENT")
            assertEquals(3, battleProc.scrCur, "yielded at scrCur 3")
            assertNull(battleState.callback, "pCallback null")
            assertEquals(EVENT_SCR_DISPLAY_BATTLE_QUOTE, battleState.pEventStart, "pEventStart")
            assertEquals(EVENT_SCR_DISPLAY_BATTLE_QUOTE, battleState.pEventIdk, "pEventIdk")
            assertEquals(EVENT_SCR_DISPLAY_BATTLE_QUOTE, battleState.pEventCurrent, "pEventCurrent")
            assertEquals(EV_STATE_ABORT, battleState.evStateBits, "evStateBits = EV_STATE_ABORT")
            assertEquals(0, battleState.evStallTimer, "evStallTimer")
            assertEquals(-1, battleState.overwrittenTextSpeed, "overwrittenTextSpeed")
            assertEquals(EV_EXEC_QUIET, battleState.execType, "execType = EV_EXEC_QUIET")
            assertEquals(0, battleState.activeTextType, "activeTextType")
            assertEquals(0, battleState.chapterIndex, "chapterIndex keeps reset 0")
            assertEquals(0, battleState.mapSpritePalIdOverride, "mapSpritePalIdOverride")
            assertEquals(0, battleState.pUnitLoadData, "pUnitLoadData")
            assertEquals(0, battleState.unitLoadCount, "unitLoadCount")
            assertEquals(0, battleState.chance, "chance")

            val dumpStart = ProcArrayDump.ofWatch(procsWatch, QUOTE_START, names)
                .find("ProcScr_BattleEventEngine")!!
            assertEquals(dumpStart.scrCur, battleProc.scrCur, "captured scrCur f25223")
            assertEquals(dumpStart.u8(0x26), battleProc.mark, "captured mark f25223")
            assertEquals(dumpStart.u32(EV_START), battleState.pEventStart, "captured pEventStart f25223")
            assertEquals(dumpStart.u32(EV_IDK), battleState.pEventIdk, "captured pEventIdk f25223")
            assertEquals(dumpStart.u32(EV_CURRENT), battleState.pEventCurrent, "captured pEventCurrent f25223")
            assertEquals(dumpStart.u16(EV_STATE_BITS), battleState.evStateBits, "captured evStateBits f25223")
            assertEquals(dumpStart.u16(EV_STALL_TIMER), battleState.evStallTimer, "captured evStallTimer f25223")
            assertEquals(dumpStart.u8(0x40).toByte().toInt(), battleState.overwrittenTextSpeed, "captured textSpeed f25223")
            assertEquals(dumpStart.u8(EV_EXEC_TYPE), battleState.execType, "captured execType f25223")
            assertEquals(dumpStart.u8(0x42), battleState.activeTextType, "captured activeTextType f25223")
            assertEquals(dumpStart.u8(0x43), battleState.chapterIndex, "captured chapterIndex f25223")

            // Step f25224..25311: EVBIT_MODIFY(3) -> TEXTSHOW(-1) -> TEXTEND -> REMA -> ENDA -> end.
            for (f in QUOTE_START + 1..QUOTE_END) {
                step = f
                procs.run(procs.root(3))
                val cap = ProcArrayDump.ofWatch(procsWatch, f, names)
                    .find("ProcScr_BattleEventEngine")
                assertEquals(
                    cap != null,
                    engine.battleEventEngineExists(),
                    "BattleEventEngineExists matches capture at f$f",
                )
                if (cap != null) {
                    assertEquals(cap.scrCur, battleProc.scrCur, "scrCur f$f")
                    assertEquals(cap.u8(0x28), battleProc.lockCnt, "lockCnt f$f")
                    assertEquals(cap.u32(EV_CURRENT), battleState.pEventCurrent, "pEventCurrent f$f")
                    assertEquals(cap.u16(EV_STATE_BITS), battleState.evStateBits, "evStateBits f$f")
                }
            }

            assertFalse(engine.battleEventEngineExists(), "BattleEventEngine ended at f25311")
            assertEquals(1, initTalkCalls, "initTalk called once")
            assertEquals(QUOTE_MSG, startedMsg, "TEXTSHOW(-1) started slot 2 message 0x0916")
            assertFalse(
                talkNoskipSet,
                "EVBIT_MODIFY(3) sets EV_STATE_NOSKIP without EV_STATE_0020",
            )
            assertEquals(
                EV_STATE_ABORT or EV_STATE_0002 or EV_STATE_NOSKIP,
                battleState.evStateBits,
                "final evStateBits",
            )
            assertTrue(blendCalls > 0, "TEXTEND waited while talk ran")
            assertEquals(1, fadeFacesCalls, "REMA faded out faces")
            assertEquals(1, resetFontCalls, "EventEngine_OnEnd called resetTextFont")
            assertEquals(0, endTalkCalls, "EV_EXEC_QUIET skips endEventTalk")
            assertEquals(0, cleanupCalls, "EV_EXEC_QUIET skips eventEndCleanup")
            assertEquals(0, state.slots[0xC], "slot 0xC cleared after talk")
            assertTrue(state.callQueue.all { it == 0 }, "callQueue stays empty")
        }

        private fun copyMapLayer(ew: ByteArray, ptrAddr: Int, map: BmMap, pool: BmMap.Pool) {
            val ptr = u32(ew, ptrAddr - EWRAM)
            for (y in 0 until map.sizeY) {
                val rowOff = u32(ew, ptr + 4 * y - EWRAM) - EWRAM
                for (x in 0 until map.sizeX) pool[y, x] = ew[rowOff + x].toInt() and 0xFF
            }
        }

        private fun assertBytesMatch(
            label: String,
            dump: ByteArray,
            dumpOff: Int,
            actual: ByteArray,
            size: Int,
        ) {
            val diffs = ArrayList<String>()
            for (i in 0 until size) {
                val want = dump[dumpOff + i]
                if (actual[i] != want) {
                    diffs += "+0x%02X: port %02X dump %02X".format(
                        i,
                        actual[i].toInt() and 0xFF,
                        want.toInt() and 0xFF,
                    )
                }
            }
            assertTrue(diffs.isEmpty(), "$label:\n" + diffs.joinToString("\n"))
        }

        private fun u16(b: ByteArray, o: Int): Int =
            (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

        private fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)

        private fun hex(b: ByteArray, n: Int): String =
            (0 until n).joinToString("") { "%02X".format(b[it]) }
    }

    private companion object {
        const val RUN = "ram_trace_newgame_easy"
        const val ROM_BASE = 0x08000000
        const val EWRAM = 0x02000000

        const val MOVE_SEED = 25147
        const val MOVE_FIRST = 25148
        const val MOVE_ARRIVE = 25174
        const val MOVE_LAST = 25175
        const val TURN3_SCRIPT = 0x089EF254
        const val START_BATTLE_PC = 0x089EF61C
        const val FLASH_CURSOR_PC = 0x089EF650

        const val FIGHT_BEFORE = 25175
        const val FIGHT_STEP = 25176
        const val RELOAD_FRAME = 25729
        const val DEAMON_END = 25731

        const val QUOTE_BEFORE = 25222
        const val QUOTE_START = 25223
        const val QUOTE_END = 25311
        const val QUOTE_MSG = 0x0916
        const val FLAG_BATTLE_QUOTES = 1
        const val FLAG_WATCH_BYTES = 0x30
        const val PID_SETH = 2
        const val PID_ONEILL = 0x68
        const val ACTION_COMBAT = 2
        const val TALK_FLAG_NOSKIP = 1 shl 2
        const val EVENT_SCR_DISPLAY_BATTLE_QUOTE = 0x08591F88

        const val ONEILL_ID = 0x81
        const val SETH_OFFSET = 0
        const val ONEILL_OFFSET = 62 * UnitTable.UNIT_SIZE

        const val GPLAYST = 0x0202BCF0
        const val GBMST = 0x0202BCB0
        const val ADDR_MAP_UNIT = 0x0202E4D8
        const val ADDR_MAP_OTHER = 0x0202E4F0
        const val GBMMAPTERRAIN = 0x0202E4DC
        const val GBATTLESTATS = 0x0203A4D4
        const val GACTOR = 0x0203A4EC
        const val GTARGET = 0x0203A56C
        const val GHITARRAY = 0x0203A5EC
        const val GACTIONDATA = 0x0203A958
        const val ACTION_SCRIPTED_PTR = 0x18
        const val ACTION_SCRIPT_HITS = 0x1C

        const val CLASS_DATA = 0x08807164
        const val CLASS_DATA_SIZE = 0x54
        const val PROC_SCR_MU = 0x089A2C48
        const val PROC_SCR_MUCTRL = 0x089A2DB0
        const val PROC_MARK_EVENT_ANIM = 7

        const val EV_START = 0x30
        const val EV_IDK = 0x34
        const val EV_CURRENT = 0x38
        const val EV_STATE_BITS = 0x3C
        const val EV_STALL_TIMER = 0x3E
        const val EV_EXEC_TYPE = 0x41

        const val MU_STATE = 0x3F
        const val MU_FACING = 0x42
        const val MU_MOVE_CLK = 0x48
        const val MU_XQ4 = 0x4C
        const val MU_YQ4 = 0x4E

        const val UNIT_STATE = 0x0C
        const val UNIT_X = 0x10
        const val UNIT_Y = 0x11
        const val UNIT_CUR_HP = 0x13
        const val US_HIDDEN = 1 shl 0
        const val US_UNSELECTABLE = 1 shl 1
    }
}
