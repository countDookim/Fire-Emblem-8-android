package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.BmSt
import fe8.game.bm.UnitTable
import fe8.game.event.EventConst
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
import gba.testkit.GbaMem
import gba.testkit.RamSymbols
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.proc.ProcEngine
import gbafe.render.BgHardware
import gbafe.render.OamBuffer
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * `PC-10s` differential verification of `EventShinningCursorAdvance`, `ShinningEventCursor`
 * (`src/eventscr2.c`), and `EfxPalWhiteInOut` (`src/banim-efxutils.c`) against
 * `ram_trace_easy_cursor_flash` (`f26246..26307`) and `ram_trace_newgame_easy` (`f26247..26307`).
 *
 * Frame alignment: mGBA dumps are taken at the end of frame `t` (after `OnMain` updates `gOam` and
 * `gPaletteBuffer`, before frame `t + 1`'s `OnVBlank` copies them to hardware OAM and palette RAM).
 * Therefore step `t` (`26247..26306`) produces `proc.timer` at `f{t}` and hardware OAM /
 * `PAL_OBJ(2)` at `f{t + 1}`.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(180)
class EventShinningCursorDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val sym = RamSymbols.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private var cachedRom: RomView? = null
    private var cachedFlashRun: ReferenceData.Run? = null
    private var cachedEasyRun: ReferenceData.Run? = null

    @AfterAll
    fun releaseResources() {
        cachedRom = null
        cachedFlashRun = null
        cachedEasyRun = null
    }

    private fun ensureReady(): Triple<RomView, ReferenceData.Run, ReferenceData.Run> {
        assumeTrue(ref.available && romFile.isFile, "reference data or ROM not present")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file not present")
        val flashRun = cachedFlashRun ?: ref.run(FLASH_RUN).also { cachedFlashRun = it }
        val easyRun = cachedEasyRun ?: ref.run(EASY_RUN).also { cachedEasyRun = it }
        assumeTrue(
            flashRun.dumps.containsKey("f$SEED_STEP") &&
                flashRun.dumps.containsKey("f${LAST + 1}") &&
                easyRun.hasWatch("procs"),
            "cursor flash reference dumps not present",
        )
        val rom = cachedRom ?: RomView.ofRom(romFile.readBytes()).also { cachedRom = it }
        return Triple(rom, flashRun, easyRun)
    }

    @Test
    @VerifiesPort("EventShinningCursorAdvance", "ShinningEventCursor", "EfxPalWhiteInOut")
    fun `flashing cursor OAM, PAL_OBJ 2, palette sync, and timer match f26246 to f26307`() {
        val (rom, flashRun, easyRun) = ensureReady()
        val names = ProcArrayDump.romNames()
        val procsWatch = easyRun.watch("procs")

        val seedEwram = flashRun.region("f$SEED_STEP", "ewram")
        val bm = BmSt().apply { decode(seedEwram, sym["gBmSt"].address - GbaMem.EWRAM) }
        val units = UnitTable(rom).also { it.loadFrom(seedEwram) }
        val hardware = BgHardware()
        val palOffset = sym["gPaletteBuffer"].address - GbaMem.EWRAM
        for (i in 0 until BgHardware.PALETTE_COLORS) {
            hardware.palette[i] = u16(seedEwram, palOffset + i * 2).toShort()
        }
        hardware.flushBackgrounds()
        val bankBefore = hardware.palette.copyOfRange(0x110, 0x120)
        val bankAfter = hardware.palette.copyOfRange(0x130, 0x140)

        val oam = OamBuffer().apply { syncHi() }
        val shinningCursor = EventShinningCursor(rom, bm, hardware, oam)
        val engine = ProcEngine()
        var plainDraws = 0
        val cursorScript = createProcScrEventDisplayCursor(
            putMapCursor = { _, _, _ -> plainDraws++ },
            eventShinningCursorAdvance = { x, y, counter ->
                shinningCursor.advance(x, y, counter)
            },
        )
        val hooks = object : EventCursorCameraHooks {
            override fun unitPosition(pid: Int): Int {
                val id = (1..0x3F).first { units.isValid(it) && units.charId(it) == pid }
                return (units.xPos(id) shl 16) or (units.yPos(id) and 0xFFFF)
            }

            override fun startDisplayCursor(x: Int, y: Int, subcmd: Int) {
                val s = engine.start(cursorScript, 3).state as MapCursorProc
                s.x = x
                s.y = y
                s.subcmd = subcmd
                s.timer = 0
            }

            override fun endDisplayCursor() {
                engine.endEach(cursorScript)
            }
        }
        // EvtDisplayFlashingCursorAtUnit(CHARACTER_EIRIKA) then EVSUBCMD_CURE.
        val words = shortArrayOf(0x3B25.toShort(), CHARACTER_EIRIKA.toShort(), 0x3B22.toShort(), 0)
        val mem = ScriptMemory { words[(it ushr 1) and 3].toInt() and 0xFFFF }
        val cam = EventCursorCamera(EventState(), mem, bm, hooks)

        assertNull(
            ProcArrayDump.ofWatch(procsWatch, SEED_STEP, names).find(PROC_CURSOR),
            "no cursor proc at f$SEED_STEP",
        )
        val evProc = EventEngineProc().apply { pEventCurrent = 0; evStateBits = 0 }
        assertEquals(EVC_ADVANCE_CONTINUE, cam.event3bDisplayCursor.run(evProc))
        val cursorProc = engine.find(cursorScript)!!
        val cursorState = cursorProc.state as MapCursorProc

        for (step in FIRST..LAST) {
            hardware.modifiedPalette = false
            engine.run(engine.root(3))
            assertTrue(hardware.modifiedPalette, "paletteSyncRequested set at f$step")

            val procRow = ProcArrayDump.ofWatch(procsWatch, step, names).find(PROC_CURSOR)
                ?: error("no cursor proc at f$step")
            assertEquals(procRow.u16(0x6A), cursorState.timer, "timer at f$step")

            // Frame step+1 VBlank syncs step's OAM and palette into hardware.
            oam.syncHi()
            val nextDump = "f%05d".format(step + 1)
            val hwOam = flashRun.region(nextDump, "oam")
            val cursorSlots = (0 until OamBuffer.OBJ_COUNT).filter {
                u16(hwOam, it * 8 + 4) == EventShinningCursor.CURSOR_OAM2
            }
            assertEquals(listOf(0, 1, 2, 3), cursorSlots, "cursor slots in $nextDump.oam.bin")
            for (slot in cursorSlots) {
                for (attr in 0..2) {
                    assertEquals(
                        u16(hwOam, slot * 8 + attr * 2),
                        oam.oam[slot * 4 + attr].toInt() and 0xFFFF,
                        "$nextDump OAM[$slot] attr$attr",
                    )
                }
            }

            val hwPal = flashRun.region(nextDump, "pal")
            val obj2Offset = EventShinningCursor.PAL_OBJ_2_OFFSET
            for (colorIdx in 0 until EventShinningCursor.PALETTE_COLOR_COUNT) {
                assertEquals(
                    u16(hwPal, (obj2Offset + colorIdx) * 2),
                    hardware.palette[obj2Offset + colorIdx].toInt() and 0xFFFF,
                    "$nextDump PAL_OBJ(2)[$colorIdx]",
                )
            }
            for (colorIdx in 0 until EventShinningCursor.PALETTE_COLOR_COUNT) {
                assertEquals(
                    bankBefore[colorIdx],
                    hardware.palette[0x110 + colorIdx],
                    "$nextDump PAL_OBJ(1)[$colorIdx] untouched",
                )
                assertEquals(
                    bankAfter[colorIdx],
                    hardware.palette[0x130 + colorIdx],
                    "$nextDump PAL_OBJ(3)[$colorIdx] untouched",
                )
            }
        }

        assertEquals(0, plainDraws, "flashing branch never invokes PutMapCursor")
        assertNull(
            ProcArrayDump.ofWatch(procsWatch, LAST + 1, names).find(PROC_CURSOR),
            "cursor proc ended at f${LAST + 1}",
        )
        evProc.pEventCurrent = 4
        assertEquals(EVC_ADVANCE_YIELD, cam.event3bDisplayCursor.run(evProc))
        assertEquals(0, engine.count(cursorScript))
    }

    @Test
    fun `Fe8Boot wires EventShinningCursor for Event3B subcmd 5`() {
        val (rom, flashRun, easyRun) = ensureReady()
        val names = ProcArrayDump.romNames()
        val procsWatch = easyRun.watch("procs")
        val seedEwram = flashRun.region("f$SEED_STEP", "ewram")

        val boot = Fe8Boot(rom, { 0 }, RngService())
        boot.engine.init()
        boot.units.loadFrom(seedEwram)
        boot.loop.bmSt.decode(seedEwram, sym["gBmSt"].address - GbaMem.EWRAM)
        val hardware = boot.ui.env.hardware
        val palOffset = sym["gPaletteBuffer"].address - GbaMem.EWRAM
        for (i in 0 until BgHardware.PALETTE_COLORS) {
            hardware.palette[i] = u16(seedEwram, palOffset + i * 2).toShort()
        }
        hardware.flushBackgrounds()
        boot.loop.oam.syncHi()

        // Start EventScr_Prologue_TutEirikaAttack at EvtDisplayFlashingCursorAtUnit
        // (CHARACTER_EIRIKA), followed in ROM by STAL(60) and EVSUBCMD_CURE.
        boot.eventEngine.create(TUT_EIRIKA_FLASH_CURSOR_ADDR, EventConst.EV_EXEC_QUIET)
        var cursorState: MapCursorProc? = null

        for (step in FIRST..LAST) {
            boot.frame()
            if (step == FIRST) {
                val cursorProc = boot.engine.procs.firstOrNull { it.script?.name == PROC_CURSOR }
                assertNotNull(cursorProc, "Fe8Boot started ProcScr_EventDisplayCursor at f$FIRST")
                cursorState = cursorProc!!.state as MapCursorProc
            }
            val procRow = ProcArrayDump.ofWatch(procsWatch, step, names).find(PROC_CURSOR)
                ?: error("no cursor proc at f$step")
            assertEquals(procRow.u16(0x6A), cursorState!!.timer, "Fe8Boot timer at f$step")
            assertTrue(hardware.modifiedPalette, "Fe8Boot paletteSyncRequested at f$step")

            val nextDump = "f%05d".format(step + 1)
            val hwPal = flashRun.region(nextDump, "pal")
            val obj2Offset = EventShinningCursor.PAL_OBJ_2_OFFSET
            for (colorIdx in 0 until EventShinningCursor.PALETTE_COLOR_COUNT) {
                assertEquals(
                    u16(hwPal, (obj2Offset + colorIdx) * 2),
                    hardware.palette[obj2Offset + colorIdx].toInt() and 0xFFFF,
                    "Fe8Boot $nextDump PAL_OBJ(2)[$colorIdx]",
                )
            }

            // VBlank of step>FIRST already flushed step-1's buffers into HW OAM & palette RAM.
            if (step > FIRST) {
                val curDump = "f%05d".format(step)
                val hwOam = flashRun.region(curDump, "oam")
                for (slot in 0 until 4) {
                    for (attr in 0..2) {
                        assertEquals(
                            u16(hwOam, slot * 8 + attr * 2),
                            boot.loop.oam.oam[slot * 4 + attr].toInt() and 0xFFFF,
                            "Fe8Boot $curDump HW OAM[$slot] attr$attr",
                        )
                    }
                }
                val curPal = flashRun.region(curDump, "pal")
                for (colorIdx in 0 until EventShinningCursor.PALETTE_COLOR_COUNT) {
                    assertEquals(
                        u16(curPal, (obj2Offset + colorIdx) * 2),
                        hardware.paletteRam[obj2Offset + colorIdx].toInt() and 0xFFFF,
                        "Fe8Boot $curDump paletteRam PAL_OBJ(2)[$colorIdx]",
                    )
                }
            }
        }

        // Next frame VBlank syncs LAST's OAM/palette and STAL(60) expires into EVSUBCMD_CURE.
        boot.frame()
        val endDump = "f%05d".format(LAST + 1)
        val endOam = flashRun.region(endDump, "oam")
        for (slot in 0 until 4) {
            for (attr in 0..2) {
                assertEquals(
                    u16(endOam, slot * 8 + attr * 2),
                    boot.loop.oam.oam[slot * 4 + attr].toInt() and 0xFFFF,
                    "Fe8Boot $endDump HW OAM[$slot] attr$attr",
                )
            }
        }
        assertNull(
            boot.engine.procs.firstOrNull { it.script?.name == PROC_CURSOR },
            "Fe8Boot EVSUBCMD_CURE ended ProcScr_EventDisplayCursor",
        )
    }

    private fun u16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private companion object {
        const val FLASH_RUN = "ram_trace_easy_cursor_flash"
        const val EASY_RUN = "ram_trace_newgame_easy"
        const val PROC_CURSOR = "ProcScr_EventDisplayCursor"
        const val SEED_STEP = 26246
        const val FIRST = 26247
        const val LAST = 26306
        const val CHARACTER_EIRIKA = 1
        const val TUT_EIRIKA_FLASH_CURSOR_ADDR = 0x089EF688
    }
}
