package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BMapMain
import fe8.game.bm.BattleGenerate
import fe8.game.bm.BmBattle
import fe8.game.bm.BmSt
import fe8.game.bm.CamMove
import fe8.game.bm.ChapterData
import fe8.game.bm.PlaySt
import fe8.game.bm.ResetCursorPosition
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.event.EventConst.EVC_ADVANCE_YIELD
import fe8.game.event.EventConst.EV_EXEC_CUTSCENE
import fe8.game.event.EventEngine
import fe8.game.event.EventEngineHooks
import fe8.game.event.EventEngineProc
import fe8.game.event.EventHandler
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
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * `PC-10o` against `ram_trace_newgame_easy`, frames `f21460..22213`: the turn-2 start event and
 * the phase flips around it.
 *
 * - The phase flips: `SwitchPhases` through `BmMain_ChangePhase` from the `gplayst` watch of the
 *   frame before (`f21459 -> f21460`: faction 0x80 to 0x40, turn 1; `f21477 -> f21478`: faction
 *   0x40 to 0, turn 1 to 2); `gPlaySt` faction and turn are compared with the capture at every
 *   frame of the window (they change at no other frame).
 * - The dispatch: `RunPhaseSwitchEvents` finds no entry after the green flip and finds the
 *   `TURN` entry of `EventScr_Prologue_Turn2` after the blue flip (`StartEventFromInfo`: exec type
 *   `EV_EXEC_CUTSCENE`); the engine's first frame executes `SVAL(slot 2)`,
 *   `CALL(EventScr_CallOnTutorialMode)` (`CHECK_TUTORIAL` stores 1 in slot C on Easy, so the
 *   gated `CALL` into `EventScr_Prologue_TutMessageTurn2` is taken) and stops at the first
 *   command of the tutorial script; start, current pc, exec type and slots 2 and C are compared
 *   with the engine proc of `f21478`.
 * - The flags: `ENUF(0x66)` and `ENUT(0xDC)` of the tutorial script (raw bits 0x01 cleared and
 *   0x77 set) at `f22076`, flags compared at every frame around it; the capture's flags are
 *   checked to change at no other frame of the window.
 * - The script's `StartBattle .. FIGHT_SCRIPT` block only stores the hit list
 *   (`Event3F_ScriptBattle`) and no `ProcScr_ScriptBattleDeamon` exists in the window.
 *
 * Event flag raw bits: permanent flag n is bit n - 101, chapter flag n is bit 0x100 + n - 1.
 */
@Timeout(300)
class EasyTutorialTurn2EventDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    @Test
    @VerifiesPort("SwitchPhases", "BmMain_ChangePhase")
    fun `faction and turn flip f21460 and f21478 and hold every other frame`() {
        val r = rig()
        for (f in FIRST..LAST) {
            val want = when {
                f < 21460 -> 0x80 to 1
                f < 21478 -> 0x40 to 1
                else -> 0 to 2
            }
            assertEquals(want, r.factionTurn(f), "capture faction/turn f$f")
        }
        // The port flips from the frame before: RED -> GREEN, then GREEN -> BLUE and turn + 1.
        for ((from, to) in listOf(21459 to 21460, 21477 to 21478)) {
            val s = r.seed(from)
            assertEquals(r.factionTurn(from), s.playSt.faction to s.playSt.chapterTurnNumber)
            s.main.changePhase()
            assertEquals(
                r.factionTurn(to), s.playSt.faction to s.playSt.chapterTurnNumber, "flip f$to",
            )
        }
    }

    @Test
    @VerifiesPort("RunPhaseSwitchEvents", "StartEventFromInfo")
    fun `the green flip starts no event and the blue flip dispatches the Turn2 script`() {
        val r = rig()
        // f21459 -> f21460: the capture has no event engine proc until f21478.
        for (f in FIRST until 21478) {
            assertNull(r.eventProc(f), "no StdEventEngine f$f")
        }
        val green = r.seed(21459)
        assertTrue(green.main.changePhase(), "no event after the green flip")
        assertTrue(green.calls.isEmpty(), "no event started")

        val s = r.seed(21477)
        assertFalse(s.main.changePhase(), "events started after the blue flip")
        assertEquals(listOf(TURN2_SCRIPT to EV_EXEC_CUTSCENE), s.calls, "events started")
        val cap = checkNotNull(r.eventProc(21478))
        assertEquals(TURN2_SCRIPT, cap.u32(EV_START), "capture engine runs the Turn2 script")
        assertEquals(EV_EXEC_CUTSCENE, cap.u8(EV_EXEC_TYPE), "capture exec type")
        val proc = checkNotNull(s.events.findStd()?.state as? EventEngineProc)
        assertEquals(TURN2_SCRIPT, proc.pEventStart, "start")
        // The engine's first frame: SVAL(slot 2), the gated CALL, the first command of
        // TutMessageTurn2 (which stops the engine until the cursor event ends).
        s.step()
        assertEquals(TUT_MESSAGE_TURN2, s.state.slots[2], "slot 2 = TutMessageTurn2")
        assertEquals(1, s.state.slots[0xC], "CHECK_TUTORIAL (Easy) stores 1 in slot C")
        val g = r.evglobals(21478)
        assertEquals(u32(g, 0x80 + 4 * 2), s.state.slots[2], "capture slot 2")
        assertEquals(u32(g, 0x80 + 4 * 0xC), s.state.slots[0xC], "capture slot C")
        assertEquals(cap.u32(EV_START), proc.pEventStart, "pEventStart")
        assertEquals(cap.u32(EV_CURRENT), proc.pEventCurrent, "pEventCurrent")
        assertEquals(cap.u16(EV_STATE_BITS), proc.evStateBits, "evStateBits")
        // The capture's engine stays parked at the same command for 60+ frames (the cursor event).
        assertEquals(cap.u32(EV_CURRENT), checkNotNull(r.eventProc(21479)).u32(EV_CURRENT))
    }

    @Test
    @VerifiesPort("Event02_EvBitAndIdMod")
    fun `ENUF 0x66 clears flag 0x01 and ENUT 0xDC sets 0x77 at f22076 and nothing else`() {
        val r = rig()
        // The capture: exactly these two raw bits change anywhere in f21460..22213.
        val changes = ArrayList<Triple<Int, Int, Int>>()
        for (f in FIRST + 1..LAST) {
            val a = r.flags(f - 1)
            val b = r.flags(f)
            for (bit in 0 until a.size * 8) {
                val x = flagBit(a, bit)
                val y = flagBit(b, bit)
                if (x != y) changes += Triple(f, bit, y)
            }
        }
        assertEquals(listOf(Triple(22076, 0x01, 0), Triple(22076, 0x77, 1)), changes)

        val seed = 22075
        val s = r.seedEngine(seed)
        assertEquals(1, flagBit(s.flags.copyOutBytes(), 0x01))
        assertEquals(0, flagBit(s.flags.copyOutBytes(), 0x77))
        for (f in seed + 1..seed + 4) {
            s.step()
            assertArrayEquals(r.flags(f), s.flags.copyOutBytes(), "event flags f$f")
            if (f == 22076) {
                assertEquals(0, flagBit(s.flags.copyOutBytes(), 0x01))
                assertEquals(1, flagBit(s.flags.copyOutBytes(), 0x77))
                // Stopped on the next cursor command, as the capture's engine at f22076.
                assertEquals(
                    checkNotNull(r.eventProc(f)).u32(EV_CURRENT), s.proc.pEventCurrent, "pc f$f",
                )
            }
        }
    }

    @Test
    @VerifiesPort("Event3F_ScriptBattle", "GenerateScriptBattleHitFormEventQueue")
    fun `the StartBattle FIGHT_SCRIPT block only stores the hit list and starts no battle proc`() {
        val r = rig()
        for (f in FIRST..LAST) {
            val d = r.procs(f)
            assertNull(d.find("ProcScr_ScriptBattleDeamon"), "ScriptBattleDeamon f$f")
            assertTrue(d.findAll(DEAMON_SCRIPT).isEmpty(), "ScriptBattleDeamon proc f$f")
        }
        var setStep = -1
        for (f in 21478..21745) {
            if (r.actionData.u32(f, POINTER_AT) != 0) {
                setStep = f
                break
            }
        }
        assertTrue(setStep > 0, "scriptedBattleHits set in the window")
        // The pointer stays set (the hits are consumed by the f27634 fight).
        assertEquals(SCRIPT_HITS, r.actionData.u32(setStep, POINTER_AT), "pointer value")
        assertEquals(SCRIPT_HITS, r.actionData.u32(LAST, POINTER_AT), "pointer kept")

        val cmdProc = checkNotNull(r.eventProc(setStep - 1))
        val mem = r.mem
        var cur = cmdProc.u32(EV_CURRENT)
        while (mem.u16(cur) ushr 8 != 0x3F) {
            check(cur - cmdProc.u32(EV_CURRENT) < 0x200) { "no Event3F after the parked pc" }
            cur += 2 * ((mem.u16(cur) ushr 4) and 0xF)
        }
        assertEquals(2, mem.u16(cur) and 0xF, "EVSUBCMD_FIGHT_SCRIPT")
        val state = EventState()
        val g = r.evglobals(setStep)
        for (i in state.slots.indices) state.slots[i] = u32(g, 0x80 + 4 * i)
        for (i in state.slotQueue.indices) state.slotQueue[i] = u32(g, 0xB8 + 4 * i)
        assertTrue(state.slots[0xD] != 0, "the script queued hits")
        val table = UnitTable(r.rom)
        val playSt = PlaySt()
        val rng = RngService()
        val loader = UnitLoader(table, r.rom, { 0 }, rng, { false })
        val battle = BmBattle(r.rom, table, loader, playSt, BmSt(), { _, _ -> 0 })
        val gen = BattleGenerate(battle, r.rom, loader, playSt, rng, Mechanics())
        val host = object : EventScriptBattleHost {
            override fun getUnitStructFromEventParameter(pid: Int): Int = error("not a fight")

            override fun gameLock(): Int = 0
        }
        val handler = EventScriptBattle(ProcEngine(), state, mem, table, gen, host)
        val proc = EventEngineProc().also {
            it.pEventCurrent = cur
            it.evStateBits = cmdProc.u16(EV_STATE_BITS)
        }
        assertEquals(0, handler.event3FScriptBattle.run(proc), "EVC_ADVANCE_CONTINUE")
        val hits = checkNotNull(gen.scriptedBattleHits)
        var n = 0
        while (true) {
            assertEquals(
                "%08X".format(r.actionData.u32(setStep, SCRIPT_HITS_AT + 4 * n)),
                "%08X".format(hits[n]), "script_hits[$n]",
            )
            if ((hits[n] ushr 19) and 0x1F and INFO_END != 0) break
            n++
        }
        assertEquals(3, n, "three hits, the last carrying END")
    }

    private fun rig(): Rig {
        assumeTrue(ref.available && romFile.isFile, "reference data or ROM not present")
        assumeTrue(File(ref.root, RUN).isDirectory, "run $RUN not present")
        return Rig(romFile.readBytes(), ref.run(RUN))
    }

    private class Seeded(
        val playSt: PlaySt,
        val main: BMapMain,
        val flags: EventFlags,
        val state: EventState,
        val events: EventEngine,
        val calls: MutableList<Pair<Int, Int>>,
        val procs: ProcEngine,
        val lock: () -> Int,
    ) {
        lateinit var proc: EventEngineProc

        /** One frame: every proc tree, tree 2 (BMapMain) only while the game is not locked. */
        fun step() {
            for (t in 0 until 8) if (t != 2 || lock() == 0) procs.run(procs.root(t))
        }
    }

    private class Rig(romBytes: ByteArray, private val run: ReferenceData.Run) {
        val rom = RomView.ofRom(romBytes)
        val mem = ScriptMemory { a ->
            val o = a - 0x08000000
            (romBytes[o].toInt() and 0xFF) or ((romBytes[o + 1].toInt() and 0xFF) shl 8)
        }
        private val gplayst = run.watch("gplayst")
        private val flagsWatch = run.watch("flags")
        private val evGlobalsWatch = run.watch("evglobals")
        private val procsWatch = run.watch("procs")
        private val names = ProcArrayDump.romNames()
        val actionData = run.watch("actiondata")

        fun factionTurn(f: Int): Pair<Int, Int> {
            val p = PlaySt().also { it.decode(gplayst.step(f), 0) }
            return p.faction to p.chapterTurnNumber
        }

        fun flags(f: Int): ByteArray = flagsWatch.step(f)

        fun evglobals(f: Int): ByteArray = evGlobalsWatch.step(f)

        fun procs(f: Int): ProcArrayDump = ProcArrayDump.ofWatch(procsWatch, f, names)

        fun eventProc(f: Int): ProcArrayDump.Proc? = procs(f).find("ProcScr_StdEventEngine")

        /** A port at the end of capture frame [f], with the phase machinery of `BMapMain`. */
        fun seed(f: Int): Seeded {
            val procs = ProcEngine()
            val bm = BmSt()
            val playSt = PlaySt().also { it.decode(gplayst.step(f), 0) }
            val units = UnitTable(rom)
            val flags = Fe8EventFlags.create().also { it.copyIn(flagsWatch.step(f)) }
            val camMove = CamMove(procs, bm)
            val reset = ResetCursorPosition(procs, bm, playSt, units, camMove, NoNodes)
            val chapters = ChapterData(rom)
            val main = BMapMain(procs, playSt, units, flags, chapters, rom, reset, camMove)
            val state = EventState()
            state.load(evGlobalsWatch.step(f), 0)
            var lock = 0
            val engine = EventEngine(
                procs, state, mem,
                object : EventEngineHooks {
                    override fun lockGame() {
                        lock++
                    }

                    override fun resumeGameplay() {
                        lock--
                    }
                },
            )
            // Every command the script reaches that is not ported here yields one frame: the
            // cursor and text commands are other rows (PC-10e, PC-10n).
            for (code in 0..0xFF) engine.register(code, EventHandler { EVC_ADVANCE_YIELD })
            EventScrCore(
                state, mem, flags = flags, rng = RngService(), playSt = playSt,
                keys = KeyStatus(),
            ).registerAll(engine)
            val calls = ArrayList<Pair<Int, Int>>()
            val infos = EventInfos(mem, flags, playSt)
            infos.hooks = object : EventInfoHooks {
                override fun callEvent(script: Int, execType: Int) {
                    calls += script to execType
                    engine.callEvent(script, execType)
                }

                override fun chapterEventGroup(chapter: Int) =
                    chapters.getChapterEventDataPointer(chapter)
            }
            main.hooks.runPhaseSwitchEvents = { infos.runPhaseSwitchEvents() }
            return Seeded(playSt, main, flags, state, engine, calls, procs) { lock }
        }

        /** [seed] plus the capture's event engine proc of frame [f], parked as captured. */
        fun seedEngine(f: Int): Seeded {
            val s = seed(f)
            val dump = checkNotNull(eventProc(f)) { "no StdEventEngine at f$f" }
            val proc = s.events.create(dump.u32(EV_START), dump.u8(EV_EXEC_TYPE))
            proc.pEventIdk = dump.u32(EV_IDK)
            proc.pEventCurrent = dump.u32(EV_CURRENT)
            proc.evStateBits = dump.u16(EV_STATE_BITS)
            proc.evStallTimer = dump.u16(EV_STALL_TIMER)
            proc.proc!!.scrCur = 4 // repeat(onUpdateFn)
            s.proc = proc
            return s
        }
    }

    private object NoNodes : fe8.game.bm.BattleMapNodes {
        override fun chapterId(node: Int) = -1
        override fun isCleared(node: Int) = false
        override fun encounters(node: Int) = 0
        override fun placementFlag(node: Int) = 0
    }

    private fun EventFlags.copyOutBytes(): ByteArray =
        ByteArray(FLAG_BYTES).also { copyOut(it) }.copyOf(FLAG_WATCH_BYTES)

    private fun flagBit(bits: ByteArray, raw: Int): Int =
        (bits[raw shr 3].toInt() shr (raw and 7)) and 1

    private fun u32(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or ((b[off + 3].toInt() and 0xFF) shl 24)

    private companion object {
        const val RUN = "ram_trace_newgame_easy"
        const val FIRST = 21460
        const val LAST = 22213
        const val TURN2_SCRIPT = 0x089EF23C
        const val TUT_MESSAGE_TURN2 = 0x089EF3D8
        const val DEAMON_SCRIPT = 0x08591F18
        const val FLAG_BYTES = 0x80
        const val FLAG_WATCH_BYTES = 48
        const val EV_START = 0x30
        const val EV_IDK = 0x34
        const val EV_CURRENT = 0x38
        const val EV_STATE_BITS = 0x3C
        const val EV_STALL_TIMER = 0x3E
        const val EV_EXEC_TYPE = 0x41
        const val POINTER_AT = 0x18
        const val SCRIPT_HITS_AT = 0x1C
        const val SCRIPT_HITS = 0x0203A974
        const val INFO_END = 1 shl 4
    }
}
