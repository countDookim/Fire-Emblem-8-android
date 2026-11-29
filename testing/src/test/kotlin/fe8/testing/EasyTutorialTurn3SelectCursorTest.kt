package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BmSt
import fe8.game.bm.UnitTable
import fe8.game.event.EventConst.EVC_ADVANCE_CONTINUE
import fe8.game.event.EventConst.EVC_ADVANCE_YIELD
import fe8.game.event.EventCursorCamera
import fe8.game.event.EventCursorCameraHooks
import fe8.game.event.EventEngineProc
import fe8.game.event.EventShinningCursor
import fe8.game.event.EventState
import fe8.game.event.MapCursorProc
import fe8.game.event.ScriptMemory
import fe8.game.event.createProcScrEventDisplayCursor
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.proc.ProcEngine
import gbafe.render.BgHardware
import gbafe.render.OamBuffer
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * `PC-10r` against `ram_trace_newgame_easy`: the `EvtDisplayFlashingCursorAtUnit` (Eirika) of
 * `TutEirikaAttack`, `f26247..26306`, and its `EVSUBCMD_CURE` end at `f26307`.
 *
 * The command (`Event3B_DisplayCursor` subcommand 5) starts `ProcScr_EventDisplayCursor` at the
 * unit's tile from the capture's unit table (checked against the proc row at `f26247`: tile and
 * `subcmd` 5). Per frame, `EventDisplayCursor_Loop` drives [EventShinningCursor.advance] (never
 * the plain `PutMapCursor`), and the proc's `timer` field equals the capture's (1 at `f26247`,
 * wrapping from 31 to 0 at `f26278`, 28 at `f26306`); the proc is gone at `f26307`.
 */
@Timeout(300)
class EasyTutorialTurn3SelectCursorTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    @Test
    @VerifiesPort("Event3B_DisplayCursor", "EventDisplayCursor_Loop")
    fun `flashing cursor at Eirika matches the procs watch f26247 to f26307`() {
        assumeTrue(ref.available && romFile.isFile, "reference data or ROM not present")
        val run = ref.run(RUN)
        assumeTrue(run.hasWatch("procs") && run.dumps.containsKey("r$UNITS_DUMP"), "no $RUN data")
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val watch = run.watch("procs")
        fun cursorRow(step: Int) =
            ProcArrayDump.ofWatch(watch, step, names).find("ProcScr_EventDisplayCursor")

        val rom = RomView.ofRom(romFile.readBytes())
        val units = UnitTable(rom).also { it.loadFrom(run.region("r$UNITS_DUMP", "ewram")) }
        val bmSt = BmSt()
        val hardware = BgHardware()
        val oam = OamBuffer()
        val shinningCursor = EventShinningCursor(rom, bmSt, hardware, oam)
        val engine = ProcEngine()
        var plainDraws = 0
        var advances = 0
        val script = createProcScrEventDisplayCursor(
            putMapCursor = { _, _, _ -> plainDraws++ },
            eventShinningCursorAdvance = { x, y, counter ->
                advances++
                oam.syncHi()
                shinningCursor.advance(x, y, counter)
            },
        )
        var ended = 0
        val hooks = object : EventCursorCameraHooks {
            override fun unitPosition(pid: Int): Int {
                val id = (1..0x3F).first { units.isValid(it) && units.charId(it) == pid }
                return (units.xPos(id) shl 16) or (units.yPos(id) and 0xFFFF)
            }

            override fun startDisplayCursor(x: Int, y: Int, subcmd: Int) {
                val s = engine.start(script, 3).state as MapCursorProc
                s.x = x
                s.y = y
                s.subcmd = subcmd
                s.timer = 0
            }

            override fun endDisplayCursor() {
                ended++
                engine.endEach(script)
            }
        }
        // EvtDisplayFlashingCursorAtUnit(CHARACTER_EIRIKA) then EVSUBCMD_CURE.
        val words = shortArrayOf(0x3B25.toShort(), CHARACTER_EIRIKA.toShort(), 0x3B22.toShort(), 0)
        val mem = ScriptMemory { words[(it ushr 1) and 3].toInt() and 0xFFFF }
        val cam = EventCursorCamera(EventState(), mem, bmSt, hooks)

        assertNull(cursorRow(FIRST - 1), "no cursor proc before the command")
        val first = cursorRow(FIRST)!!
        val p = EventEngineProc().apply { pEventCurrent = 0; evStateBits = 0 }
        assertEquals(EVC_ADVANCE_CONTINUE, cam.event3bDisplayCursor.run(p))
        val s = engine.find(script)!!.state as MapCursorProc
        assertEquals(first.u16(0x64).toShort().toInt(), s.x, "x")
        assertEquals(first.u16(0x66).toShort().toInt(), s.y, "y")
        assertEquals(first.u16(0x68), s.subcmd, "subcmd (EVSUBCMD_CURSOR_FLASHING_UNIT)")
        for (step in FIRST..LAST) {
            val row = cursorRow(step) ?: error("no cursor proc at f$step")
            engine.run(engine.root(3))
            assertEquals(1, engine.count(script), "one cursor proc at f$step")
            assertEquals(row.u16(0x6A), s.timer, "timer at f$step")
            assertEquals(row.u16(0x64).toShort().toInt(), s.x, "x at f$step")
            assertEquals(row.u16(0x66).toShort().toInt(), s.y, "y at f$step")
        }
        assertEquals(0, plainDraws, "the flashing branch never draws the plain cursor")
        assertEquals(LAST - FIRST + 1, advances, "flashing advance runs every frame")
        // The window ends with EVSUBCMD_CURE: the proc is removed and the command yields.
        assertNull(cursorRow(LAST + 1), "cursor proc gone at f${LAST + 1}")
        p.pEventCurrent = 4
        assertEquals(EVC_ADVANCE_YIELD, cam.event3bDisplayCursor.run(p))
        assertEquals(1, ended, "EVSUBCMD_CURE ends the cursor procs")
        assertEquals(0, engine.count(script))
    }

    private companion object {
        const val RUN = "ram_trace_newgame_easy"
        const val FIRST = 26247
        const val LAST = 26306
        const val UNITS_DUMP = 26250
        const val CHARACTER_EIRIKA = 1
    }
}
