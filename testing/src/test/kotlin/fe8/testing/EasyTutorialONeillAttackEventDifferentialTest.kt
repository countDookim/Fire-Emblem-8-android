package fe8.testing

import fe8.game.RomView
import fe8.game.bm.PlaySt
import fe8.game.event.EventConst.EVC_ADVANCE_YIELD
import fe8.game.event.EventEngine
import fe8.game.event.EventEngineHooks
import fe8.game.event.EventEngineProc
import fe8.game.event.EventHandler
import fe8.game.event.EventScrCore
import fe8.game.event.EventState
import fe8.game.event.ScriptMemory
import fe8.game.flags.Fe8EventFlags
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.core.flags.EventFlags
import gbafe.core.rng.RngService
import gbafe.input.KeyStatus
import gbafe.proc.ProcEngine
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * `PC-10p` against `ram_trace_newgame_easy`, frames `f24870..25045`: the `TURN` event
 * `EventScr_Prologue_ONeillAttack` (`MUSC`, `Text`, `CHECK_TUTORIAL`, `BNE`, `NoFade`, `ENDA`).
 *
 * The decomp script has no `StartBattle .. FIGHT_SCRIPT`, `DISABLEOPTIONS` or `ENUT` command (the
 * row's tail guess came from `EirikaAttacked`); on Easy `CHECK_TUTORIAL` stores 1 in slot C, so
 * `BNE` skips `CHAI`.
 *
 * - The text: the engine stays parked at the `TEXTEND` after `TEXTSHOW` while `gProcScr_Talk`
 *   (`f24869..25023`) and its sub procs run (`TalkBubbleOpen` f24885, `TalkWaitForInput` f24902
 *   and f24991, `TalkShiftClear` f24937 and f24961). The talk procs are the Normal Prologue talk
 *   tests' subject and are only inventoried here; the port tail is seeded after them.
 * - The tail: seeded at `f25038` (faces gone, parked at `CHECK_TUTORIAL`), the engine runs
 *   `CHECK_TUTORIAL`, `BNE`, `LABEL`, `NoFade` and `ENDA` in one frame (`f25039`), then the end
 *   script until the engine proc ends; pc, exec type, state bits, slots 1 and C and the flags are
 *   compared with every capture frame.
 * - No flag changes, no `ProcScr_ScriptBattleDeamon`, and `gActionData.scriptedBattleHits` keeps
 *   its value in the window.
 */
@Timeout(300)
class EasyTutorialONeillAttackEventDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    @Test
    fun `the engine runs the ONeillAttack script parked behind the talk and spawns no battle`() {
        val r = rig()
        for (f in FIRST..LAST) {
            val d = r.procs(f)
            val e = d.find("ProcScr_StdEventEngine")
            if (f < ENGINE_END) {
                assertNotNull(e, "engine f$f")
                assertEquals(SCRIPT, e!!.u32(EV_START), "script f$f")
            } else {
                assertNull(e, "engine f$f")
            }
            assertNull(d.find("ProcScr_ScriptBattleDeamon"), "ScriptBattleDeamon f$f")
            assertEquals(f in 24869..25023, d.find("gProcScr_Talk") != null, "Talk f$f")
            assertEquals(
                f == RESET_CURSOR, d.find("gProcScr_ResetCursorPosition") != null, "reset f$f",
            )
            for ((name, frames) in SUBPROCS) {
                assertEquals(f in frames, d.find(name) != null, "$name f$f")
            }
        }
        // Parked on the TEXTEND behind TEXTSHOW for the whole talk.
        for (f in 24869..25024) {
            assertEquals(TEXTEND, checkNotNull(r.eventProc(f)).u32(EV_CURRENT), "pc f$f")
        }
        val flags = r.flags(FIRST)
        val ptr = r.actionData.u32(FIRST, POINTER_AT)
        for (f in FIRST..LAST) {
            assertArrayEquals(flags, r.flags(f), "flags f$f")
            assertEquals(ptr, r.actionData.u32(f, POINTER_AT), "scriptedBattleHits f$f")
        }
    }

    @Test
    @VerifiesPort("Event19_Checks", "Event0C_Branch", "Event01_End", "EventEngine_OnUpdate")
    fun `CHECK_TUTORIAL BNE NoFade ENDA run in one frame at f25039 and the engine ends`() {
        val r = rig()
        val s = r.seedEngine(SEED)
        assertEquals(CHECK_TUTORIAL_CMD, s.proc.pEventCurrent, "parked at CHECK_TUTORIAL")
        for (f in SEED + 1..LAST) {
            val cap = r.eventProc(f)
            s.step()
            val port = s.events.findStd()?.state as? EventEngineProc
            if (f == OVERRUN) {
                // Inferred: the capture samples f25041 inside the frame that ends the engine
                // (as f25421 of Chapter1BeginningTailDifferentialTest); the engine is gone at
                // f25042, the port ends it in this step.
                assertNotNull(cap, "capture engine still listed f$f")
                assertNull(port, "port engine ended f$f")
                assertEquals(0, s.lock(), "game lock released f$f")
                continue
            }
            assertEquals(cap == null, port == null, "engine present f$f")
            if (cap != null && port != null) {
                assertEquals(cap.u32(EV_CURRENT), port.pEventCurrent, "pc f$f")
                assertEquals(cap.u8(EV_EXEC_TYPE), port.execType, "exec type f$f")
                assertEquals(cap.u16(EV_STATE_BITS), port.evStateBits, "state bits f$f")
                val g = r.evglobals(f)
                assertEquals(u32(g, 0x80 + 4 * 0xC), s.state.slots[0xC], "slot C f$f")
                assertEquals(u32(g, 0x80 + 4 * 1), s.state.slots[1], "slot 1 f$f")
            }
            assertArrayEquals(r.flags(f), s.flags.copyOutBytes(), "event flags f$f")
        }
        assertEquals(1, s.state.slots[0xC], "CHECK_TUTORIAL (Easy) stores 1 in slot C")
    }

    private fun rig(): Rig {
        assumeTrue(ref.available && romFile.isFile, "reference data or ROM not present")
        assumeTrue(File(ref.root, RUN).isDirectory, "run $RUN not present")
        return Rig(romFile.readBytes(), ref.run(RUN))
    }

    private class Seeded(
        val flags: EventFlags,
        val state: EventState,
        val events: EventEngine,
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

        fun flags(f: Int): ByteArray = flagsWatch.step(f)

        fun evglobals(f: Int): ByteArray = evGlobalsWatch.step(f)

        fun procs(f: Int): ProcArrayDump = ProcArrayDump.ofWatch(procsWatch, f, names)

        fun eventProc(f: Int): ProcArrayDump.Proc? = procs(f).find("ProcScr_StdEventEngine")

        /** The capture's event engine proc of frame [f], parked as captured. */
        fun seedEngine(f: Int): Seeded {
            val procs = ProcEngine()
            val playSt = PlaySt().also { it.decode(gplayst.step(f), 0) }
            val flags = Fe8EventFlags.create().also { it.copyIn(flagsWatch.step(f)) }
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
            // Commands outside this window (text, cursor, battle) yield one frame; the ported
            // core commands overwrite their codes.
            for (code in 0..0xFF) engine.register(code, EventHandler { EVC_ADVANCE_YIELD })
            EventScrCore(
                state, mem, flags = flags, rng = RngService(), playSt = playSt,
                keys = KeyStatus(),
            ).registerAll(engine)
            val s = Seeded(flags, state, engine, procs) { lock }
            val dump = checkNotNull(eventProc(f)) { "no StdEventEngine at f$f" }
            val proc = engine.create(dump.u32(EV_START), dump.u8(EV_EXEC_TYPE))
            proc.pEventIdk = dump.u32(EV_IDK)
            proc.pEventCurrent = dump.u32(EV_CURRENT)
            proc.evStateBits = dump.u16(EV_STATE_BITS)
            proc.evStallTimer = dump.u16(EV_STALL_TIMER)
            proc.proc!!.scrCur = 4 // repeat(onUpdateFn)
            s.proc = proc
            return s
        }
    }

    private fun EventFlags.copyOutBytes(): ByteArray =
        ByteArray(FLAG_BYTES).also { copyOut(it) }.copyOf(FLAG_WATCH_BYTES)

    private fun u32(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or ((b[off + 3].toInt() and 0xFF) shl 24)

    private companion object {
        const val RUN = "ram_trace_newgame_easy"
        const val FIRST = 24870
        const val LAST = 25045
        const val SEED = 25038
        const val ENGINE_END = 25042
        const val OVERRUN = 25041
        const val RESET_CURSOR = 25045
        const val SCRIPT = 0x089EF12C
        const val TEXTEND = 0x089EF138
        const val CHECK_TUTORIAL_CMD = 0x089EF140
        const val FLAG_BYTES = 0x80
        const val FLAG_WATCH_BYTES = 48
        const val EV_START = 0x30
        const val EV_IDK = 0x34
        const val EV_CURRENT = 0x38
        const val EV_STATE_BITS = 0x3C
        const val EV_STALL_TIMER = 0x3E
        const val EV_EXEC_TYPE = 0x41
        const val POINTER_AT = 0x18
        val SUBPROCS: Map<String, Set<Int>> = mapOf(
            "gProcScr_TalkBubbleOpen" to (24885..24896).toSet(),
            "gProcScr_TalkShiftClear" to ((24937..24953) + (24961..24977)).toSet(),
            "gProcScr_TalkWaitForInput" to ((24902..24931) + (24991..25021)).toSet(),
            "gProcScr_E_FACE" to (24875..25034).toSet(),
        )
    }
}
