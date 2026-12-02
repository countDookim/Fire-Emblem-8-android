package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.AttackRange
import fe8.game.bm.BmMap
import fe8.game.bm.BmMapRender
import fe8.game.bm.BmSt
import fe8.game.bm.CamMove
import fe8.game.bm.ChapterData
import fe8.game.bm.EntityBmMaps
import fe8.game.bm.ItemInfo
import fe8.game.bm.MoveLimitView
import fe8.game.bm.MovementMap
import fe8.game.bm.Mu
import fe8.game.bm.MuHooks
import fe8.game.bm.MuProc
import fe8.game.bm.MuUnit
import fe8.game.bm.PathArrow
import fe8.game.bm.PlaySt
import fe8.game.bm.PlayerPhase
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.event.EventConst.EVC_ADVANCE_YIELD
import fe8.game.event.EventConst.EVC_ERROR
import fe8.game.event.EventConst.EV_EXEC_CUTSCENE
import fe8.game.event.EventCursorCamera
import fe8.game.event.EventCursorCameraHooks
import fe8.game.event.EventEngine
import fe8.game.event.EventEngineHooks
import fe8.game.event.EventEngineProc
import fe8.game.event.EventHandler
import fe8.game.event.EventInfoHooks
import fe8.game.event.EventInfos
import fe8.game.event.EventMenuOverride
import fe8.game.event.EventScrCore
import fe8.game.event.EventScrHooks
import fe8.game.event.EventShinningCursor
import fe8.game.event.EventState
import fe8.game.event.EventText
import fe8.game.event.EventTextTalkHost
import fe8.game.event.EventUnitState
import fe8.game.event.EventUnitStateHooks
import fe8.game.event.MapCursorProc
import fe8.game.event.ScriptMemory
import fe8.game.event.createProcScrEventDisplayCursor
import fe8.game.flags.Fe8EventFlags
import fe8.game.scene.IntConsumer
import fe8.game.scene.IntSupplier
import fe8.game.scene.TalkScene
import fe8.game.ui.BoxDialogue
import fe8.game.ui.MenuOverrides
import fe8.game.ui.UiFrame
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.RamSymbols
import gba.testkit.ReferenceData
import gbafe.core.rng.LcgRng
import gbafe.core.rng.RngService
import gbafe.input.KeyStatus
import gbafe.proc.ProcBoolFunc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.render.BgHardware
import gbafe.render.OamBuffer
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * `PC-10v` against `ram_trace_easy_wrong_unit_select` (`PC-10cap3`): differential verification
 * of wrong-unit selection (Seth instead of Eirika) and recovery via [PlayerPhase.clearActiveUnit]
 * (`ClearActiveUnit`) and [EventUnitState.event38ChangeActiveUnit] (`Event38_ChangeActiveUnit`,
 * opcode `0x38`) across Turn 1 (`Tutorial0`), Turn 2 (`Tutorial4`), and Turn 3 (`TutorialA`),
 * direct `call_ClearActiveUnit_1/2/3_entry/exit` snapshot tests, and live [Fe8Boot] `0x38` wiring.
 *
 * Frame stepping uses `gbmst.u8(step - 1, 0) != 0` (`gBmSt.main_loop_ended`) to skip VBlank
 * overrun frames and `gbmst.u8(step, 0) == 0` to identify mid-call overrun snapshots.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class EasyTutorialWrongUnitSelectDifferentialTest {
    private var shared: Cached? = null
    private var loaded = false

    /** Releases cached trace and ROM buffers after all tests in this class complete. */
    @AfterAll
    fun release() {
        shared = null
        loaded = false
    }

    private fun cached(): Cached {
        if (!loaded) {
            val ref = ReferenceData.fromEnvironment()
            val romFile = File(
                System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
                "baserom.gba",
            )
            val names = ProcArrayDump.romNames()
            if (ref.available && romFile.isFile && names.isNotEmpty()) {
                val run = ref.run(RUN)
                val trace = EventTrace.prologue(ref, RUN)
                if (trace != null && run.hasWatch("keys") && run.hasWatch("gbmst")) {
                    shared = Cached(run, romFile.readBytes(), names, trace)
                }
            }
            loaded = true
        }
        val c = shared
        assumeTrue(c != null, "mGBA reference data, ROM, or nm file not present")
        return c!!
    }

    @Test
    @VerifiesPort(
        "ClearActiveUnit",
        "Event38_ChangeActiveUnit",
        "Event2E_CheckAt",
        "GetUnitStructFromEventParameter",
    )
    fun `Turn 1 Tutorial0 ONSELECT rejects Seth f18535 to f18705 and recovers cleanly on Eirika`() {
        val sim = WrongUnitSim(cached(), dumpTag = "r18532", seedStep = 18535)
        sim.runRange(18536..18722)

        assertEquals(4 to 4, sim.cursorAt[18580], "UP after LEFT x5 lands on Seth (4,4)")
        assertEquals(1, sim.sethStateAt[18595], "A f18595 selects Seth (US_HIDDEN)")
        assertEquals(1, sim.activeUnitAt[18595], "active = Seth (1) at f18595")
        assertEquals(0x089EF2B0, sim.eventStartAt[18596], "Tutorial0 started at f18596")
        assertEquals(2, sim.event2eSlotCAt[18597], "Event2E_CheckAt stores Seth PID 2 in slot C at f18597")
        assertEquals(0x80058, sim.slotCAt[18597], "SDEQUEUE(0xC) pops 0x80058 on fail branch at f18597")
        assertTrue(sim.displayCursorAt[18597] == true, "CURSOR_FLASHING_CHAR(-3) starts at f18597")

        // f18605: Event38_ChangeActiveUnit -> ClearActiveUnit snaps to Eirika (9,5).
        assertEquals(12, sim.ppScrCurAt[18605], "ClearActiveUnit jumps PlayerPhase to label 9")
        assertEquals(0, sim.sethStateAt[18605], "ClearActiveUnit restores Seth US_HIDDEN=0")
        assertEquals(2, sim.activeUnitAt[18605], "ClearActiveUnit sets active = Eirika (2)")
        assertEquals(0, sim.eirikaStateAt[18605], "ClearActiveUnit clears US_HIDDEN on Eirika")
        assertEquals(9 to 5, sim.cursorAt[18605], "ClearActiveUnit snaps cursor to (9,5)")
        assertEquals(0x91A, sim.slot2At[18605], "opens hint box 0x91A at f18605")
        assertTrue(sim.boxOpenAt[18605] == true, "BoxDialogue open at f18605")
        assertTrue(sim.boxOpenAt[18640] == true && sim.boxOpenAt[18655] == true, "A dismisses box")

        // Re-queue ONSELECT tut=(2, 1), return PlayerPhase idle, select Eirika cleanly.
        assertEquals(2 to 1, sim.tutAt[18681], "Tutorial0 re-queued tut=(2,1) at f18681")
        assertEquals(16, sim.ppScrCurAt[18687], "PlayerPhase back at MainIdle at f18687")
        assertEquals(1, sim.eirikaStateAt[18700], "A f18700 selects Eirika")
        assertEquals(2, sim.activeUnitAt[18700], "active = Eirika at f18700")
        assertTrue(sim.moveLimitViewAt[18702] == true, "MoveLimitView opens on success branch f18702")
        assertEquals(0x91B, sim.slot2At[18721], "success box 0x91B opened after STAL(18) at f18721")
    }

    @Test
    @VerifiesPort("ClearActiveUnit", "Event38_ChangeActiveUnit", "GetUnitStructFromEventParameter")
    fun `Turn 2 Tutorial4 ONSELECT rejects Seth f22199 to f22340 and masks UP before Eirika select`() {
        val sim = WrongUnitSim(cached(), dumpTag = "r22196", seedStep = 22199)
        sim.runRange(22200..22360)

        assertEquals(4 to 4, sim.cursorAt[22205], "UP f22205 lands on Seth (4,4)")
        assertEquals(1, sim.sethStateAt[22220], "A f22220 selects Seth")
        assertEquals(2, sim.event2eSlotCAt[22222], "Event2E_CheckAt returns Seth PID 2 at f22222")
        assertEquals(0x80058, sim.slotCAt[22222], "SDEQUEUE(0xC) pops 0x80058 at f22222")
        assertEquals(12, sim.ppScrCurAt[22230], "ClearActiveUnit jumps PlayerPhase to label 9")
        assertEquals(0, sim.sethStateAt[22230], "ClearActiveUnit restores Seth US_HIDDEN=0")
        assertEquals(2, sim.activeUnitAt[22230], "active = Eirika (2) at f22230")
        assertEquals(4 to 5, sim.cursorAt[22230], "cursor snapped (4,4)->(4,5) at f22230")
        assertEquals(0x91F, sim.slot2At[22230], "hint box 0x91F opened at f22230")

        assertEquals(2 to 5, sim.tutAt[22311], "Tutorial4 re-queued tut=(2,5) at f22311")
        assertEquals(0x03FE, sim.ignoreMaskAt[22312], "IGNORE_KEYS sets 0x03FE at f22312")
        assertEquals(16, sim.ppScrCurAt[22317], "PlayerPhase back at MainIdle at f22317")
        assertEquals(0, sim.heldKeysAt[22322], "UP f22322 masked by 0x03FE")
        assertEquals(4 to 5, sim.cursorAt[22322], "cursor stays (4,5) on masked UP f22322")
        assertEquals(1, sim.eirikaStateAt[22335], "A f22335 passes 0x03FE mask and selects Eirika")
        assertEquals(0x0000, sim.ignoreMaskAt[22336], "Tutorial4 clears ignore mask at f22336")
        assertTrue(sim.moveLimitViewAt[22337] == true, "MoveLimitView opens at f22337")
        assertEquals(0x91E, sim.slot2At[22356], "success box 0x91E opened after STAL(18) at f22356")
    }

    @Test
    @VerifiesPort("ClearActiveUnit", "Event38_ChangeActiveUnit")
    fun `Turn 3 TutorialA ONSELECT rejects Seth f26501 to f26760 and queues TutorialB on recovery`() {
        val sim = WrongUnitSim(cached(), dumpTag = "r26497", seedStep = 26501)
        sim.runRange(26502..26760)

        assertEquals(9 to 5, sim.cursorAt[26540], "RIGHT x5 lands on Seth (9,5) at f26540")
        assertEquals(1, sim.sethStateAt[26555], "A f26555 selects Seth")
        assertEquals(12, sim.ppScrCurAt[26565], "ClearActiveUnit jumps PlayerPhase to label 9")
        assertEquals(0, sim.sethStateAt[26565], "ClearActiveUnit restores Seth US_HIDDEN=0")
        assertEquals(2, sim.activeUnitAt[26565], "active = Eirika (2) at f26565")
        assertEquals(4 to 5, sim.cursorAt[26565], "cursor snapped (9,5)->(4,5) at f26565")
        assertEquals(0x924, sim.slot2At[26565], "hint box 0x924 opened at f26565")

        assertEquals(2 to 11, sim.tutAt[26646], "TutorialA re-queued tut=(2,11) at f26646")
        assertEquals(16, sim.ppScrCurAt[26653], "PlayerPhase back at MainIdle by f26653")
        assertEquals(1, sim.eirikaStateAt[26665], "A f26665 selects Eirika")
        assertTrue(sim.moveLimitViewAt[26667] == true, "MoveLimitView opens at f26667")
        assertEquals(0x925, sim.slot2At[26686], "success box 0x925 opened by f26686")
        assertEquals(3 to 12, sim.tutAt[26755], "TutorialB queued tut=(3,12) at f26755")
        assertTrue(sim.moveLimitViewAt[26760] == true, "MoveLimitView stays open at f26760")
        assertEquals(22, sim.ppScrCurAt[26760], "PlayerPhase at selectEventsScript wait f26760")
    }

    @Test
    @VerifiesPort("ClearActiveUnit", "Event38_ChangeActiveUnit", "GetUnitStructFromEventParameter")
    fun `ClearActiveUnit matches call_ClearActiveUnit_1 2 3 entry to exit snapshots and edge cases`() {
        val c = cached()
        val run = c.run
        val rom = RomView.ofRom(c.romBytes)
        val sym = RamSymbols.fromEnvironment()
        val bmStAddr = sym["gBmSt"].address
        val playStAddr = sym["gPlaySt"].address
        val activeUnitAddr = sym["gActiveUnit"].address
        val activeUnitIdAddr = sym["gActiveUnitId"].address
        val activeOriginAddr = sym["gActiveUnitMoveOrigin"].address
        val actionDataAddr = sym["gActionData"].address
        val bmMapUnitAddr = sym["gBmMapUnit"].address
        val bmMapTerrainAddr = sym["gBmMapTerrain"].address

        for (callIdx in 1..3) {
            val entryEw = run.region("call_ClearActiveUnit_${callIdx}_entry", "ewram")
            val entryIw = run.region("call_ClearActiveUnit_${callIdx}_entry", "iwram")
            val exitEw = run.region("call_ClearActiveUnit_${callIdx}_exit", "ewram")
            val exitIw = run.region("call_ClearActiveUnit_${callIdx}_exit", "iwram")

            val procs = ProcEngine().also { it.init() }
            val bm = BmSt().also { it.decode(entryEw, bmStAddr - GbaMem.EWRAM) }
            val playSt = PlaySt().also { it.decode(entryEw, playStAddr - GbaMem.EWRAM) }
            val chapters = ChapterData(rom)
            val map = BmMap(rom, chapters, bm).also { it.initChapterMap(playSt.chapterIndex) }
            val units = UnitTable(rom).also { it.loadFrom(entryEw) }
            readPool(entryEw, entryIw, bmMapTerrainAddr, map, map.terrain)
            readPool(entryEw, entryIw, bmMapUnitAddr, map, map.unit)

            val active = ActiveUnit()
            val entryPtr = readWord(entryEw, entryIw, activeUnitAddr)
            active.unit = (entryPtr - UnitTable.BLUE_ADDRESS) / UnitTable.UNIT_SIZE + 1
            active.unitId = readByte(entryEw, entryIw, activeUnitIdAddr)
            active.moveOriginX = readHalf(entryEw, entryIw, activeOriginAddr)
            active.moveOriginY = readHalf(entryEw, entryIw, activeOriginAddr + 2)
            active.action.subjectIndex = readByte(entryEw, entryIw, actionDataAddr + 0x0C)
            active.action.unitActionType = readByte(entryEw, entryIw, actionDataAddr + 0x11)

            var endMusCalls = 0
            var hideRangeCalls = 0
            var refreshSpriteCalls = 0
            var resetBattleScratchCalls = 0
            val phase = PlayerPhase(
                procs, bm, playSt, map, units, CamMove(procs, bm),
                EntityBmMaps(map, units, playSt), BmMapRender(bm, map, BgHardware()),
                KeyStatus(), { false }, active = active,
            )
            phase.hooks.endAllMus = ProcFunc { endMusCalls++ }
            phase.hooks.hideMoveRangeGraphics = ProcFunc { hideRangeCalls++ }
            phase.hooks.refreshUnitSprites = ProcFunc { refreshSpriteCalls++ }
            phase.hooks.resetBattleScratch = { resetBattleScratchCalls++ }

            val ppProc = procs.start(phase.script, 2)
            val entryPp = ProcArrayDump.ofEwram(entryEw, c.procNames).find("gProcScr_PlayerPhase")!!
            ppProc.scrCur = entryPp.scrCur

            // Exercise BM_FLAG_3 clearing too (C ClearActiveUnit clears BM_FLAG_3).
            bm.gameStateBits = bm.gameStateBits or PlayerPhase.BM_FLAG_3

            // Invoke via Event38_ChangeActiveUnit with CHAR_EVT_SLOT2 (-3) -> Eirika (charId 1).
            val state = EventState().apply { slots[2] = 1 }
            val words = shortArrayOf(0x3820.toShort(), (-3).toShort())
            val mem = ScriptMemory { a -> words[(a ushr 1) and 1].toInt() and 0xFFFF }
            val loader = UnitLoader(units, rom, { 0 }, RngService(), { false })
            val unitState = EventUnitState(
                state, mem, units, loader,
                object : EventUnitStateHooks {
                    override fun activeUnit(): Int = active.unit
                    override fun clearActiveUnit(unitId: Int) = phase.clearActiveUnit(unitId)
                    override fun setActiveUnit(unitId: Int) { active.unit = unitId }
                },
            )
            val evProc = EventEngineProc().apply { pEventCurrent = 0 }
            assertEquals(0, unitState.event38ChangeActiveUnit.run(evProc), "call $callIdx EVC_ADVANCE_CONTINUE")

            val exitPp = ProcArrayDump.ofEwram(exitEw, c.procNames).find("gProcScr_PlayerPhase")!!
            assertEquals(exitPp.scrCur, ppProc.scrCur, "call $callIdx PlayerPhase scrCur == 12")
            assertEquals(1, endMusCalls, "call $callIdx EndAllMus once")
            assertEquals(1, hideRangeCalls, "call $callIdx HideMoveRangeGraphics once")
            assertEquals(2, refreshSpriteCalls, "call $callIdx RefreshUnitSprites twice")
            assertEquals(1, resetBattleScratchCalls, "call $callIdx UnitBeginAction resetBattleScratch")

            val wantBm = BmSt().also { it.decode(exitEw, bmStAddr - GbaMem.EWRAM) }
            assertEquals(wantBm.gameStateBits, bm.gameStateBits, "call $callIdx BM_FLAG_3 cleared")
            assertEquals(wantBm.playerCursorX, bm.playerCursorX, "call $callIdx playerCursorX")
            assertEquals(wantBm.playerCursorY, bm.playerCursorY, "call $callIdx playerCursorY")
            assertEquals(wantBm.cursorTargetX, bm.cursorTargetX, "call $callIdx cursorTargetX")
            assertEquals(wantBm.cursorTargetY, bm.cursorTargetY, "call $callIdx cursorTargetY")
            assertEquals(wantBm.playerCursorDisplayX, bm.playerCursorDisplayX, "call $callIdx dispX")
            assertEquals(wantBm.playerCursorDisplayY, bm.playerCursorDisplayY, "call $callIdx dispY")

            val exitPtr = readWord(exitEw, exitIw, activeUnitAddr)
            val exitActive = (exitPtr - UnitTable.BLUE_ADDRESS) / UnitTable.UNIT_SIZE + 1
            assertEquals(exitActive, active.unit, "call $callIdx active.unit")
            assertEquals(readByte(exitEw, exitIw, activeUnitIdAddr), active.unitId, "call $callIdx active.unitId")
            assertEquals(readHalf(exitEw, exitIw, activeOriginAddr), active.moveOriginX, "call $callIdx moveOriginX")
            assertEquals(readHalf(exitEw, exitIw, activeOriginAddr + 2), active.moveOriginY, "call $callIdx moveOriginY")
            assertEquals(readByte(exitEw, exitIw, actionDataAddr + 0x0C), active.action.subjectIndex, "call $callIdx subjectIndex")
            assertEquals(readByte(exitEw, exitIw, actionDataAddr + 0x11), active.action.unitActionType, "call $callIdx actionType")

            // Unit bytes for Seth (1) and Eirika (2) match exit EWRAM (skipping pMapSpriteHandle).
            val exitUnits = UnitTable(rom).also { it.loadFrom(exitEw) }
            for (u in intArrayOf(1, 2)) {
                val off = units.unitOffset(u)
                for (k in 0 until UnitTable.UNIT_SIZE) {
                    if (k in 0x3C..0x3F) continue
                    assertEquals(exitUnits.bytes[off + k], units.bytes[off + k], "call $callIdx unit $u +0x${k.toString(16)}")
                }
            }
            // gBmMapUnit matches exit EWRAM.
            val wantMap = BmMap(rom, chapters, wantBm).also { it.initChapterMap(playSt.chapterIndex) }
            readPool(exitEw, exitIw, bmMapUnitAddr, wantMap, wantMap.unit)
            for (y in 0 until map.sizeY) {
                for (x in 0 until map.sizeX) {
                    assertEquals(wantMap.unit[y, x], map.unit[y, x], "call $callIdx map.unit[$y,$x]")
                }
            }

            // Missing unit returns EVC_ERROR from Event38_ChangeActiveUnit.
            state.slots[2] = 0xFE
            assertEquals(EVC_ERROR, unitState.event38ChangeActiveUnit.run(evProc), "missing unit returns EVC_ERROR")

            // Missing PlayerPhase proc causes clearActiveUnit to return early without touching active.unit,
            // while Event38_ChangeActiveUnit still calls setActiveUnit(unit).
            procs.end(ppProc)
            val prevActive = active.unit
            phase.clearActiveUnit(1)
            assertEquals(prevActive, active.unit, "clearActiveUnit early return when no PlayerPhase proc")

            state.slots[2] = 0x02 // Seth
            assertEquals(0, unitState.event38ChangeActiveUnit.run(evProc), "Event38 continues without PlayerPhase proc")
            assertEquals(1, active.unit, "Event38_ChangeActiveUnit calls setActiveUnit even if ClearActiveUnit returns early")
        }
    }

    @Test
    @VerifiesPort("ClearActiveUnit", "Event38_ChangeActiveUnit")
    fun `live Fe8Boot wires 0x38 Event38_ChangeActiveUnit to ClearActiveUnit end to end`() {
        val c = cached()
        val run = c.run
        val rom = RomView.ofRom(c.romBytes)
        val sym = RamSymbols.fromEnvironment()
        val ew580 = run.region("r18580", "ewram")
        val iw580 = run.region("r18580", "iwram")

        var nextKey = 0
        val boot = Fe8Boot(rom, { nextKey }, RngService())
        // Touch bmapMain so battleMap + PlayerPhaseWiring initialize.
        boot.bmapMain

        boot.engine.init()
        boot.control.playSt.decode(ew580, sym["gPlaySt"].address - GbaMem.EWRAM)
        boot.loop.bmSt.decode(ew580, sym["gBmSt"].address - GbaMem.EWRAM)
        boot.battleMap.hooks.readGameSaveCoreGfx()
        boot.units.loadFrom(ew580)
        boot.battleBmMap.initChapterMap(boot.control.playSt.chapterIndex)
        readPool(ew580, iw580, sym["gBmMapTerrain"].address, boot.battleBmMap, boot.battleBmMap.terrain)
        readPool(ew580, iw580, sym["gBmMapUnit"].address, boot.battleBmMap, boot.battleBmMap.unit)
        readPool(ew580, iw580, sym["gBmMapMovement"].address, boot.battleBmMap, boot.battleBmMap.movement)
        boot.flags.copyIn(iw580, sym["gPermanentFlagBits"].address - GbaMem.IWRAM)

        val pp = boot.engine.start(boot.playerPhaseScript, 2)
        boot.engine.goto(pp, 9)
        boot.frame()
        assertEquals(16, pp.scrCur, "boot PlayerPhase at MainIdle on Seth (4,4)")
        assertEquals(4, boot.loop.bmSt.playerCursorX)
        assertEquals(4, boot.loop.bmSt.playerCursorY)
        // Finish the 4-frame cursor display glide from UP at r18580 so A is not masked mid-tile.
        repeat(4) { boot.frame() }

        // Press A on Seth (unit 1 at (4,4)); Tutorial0 runs EventScr_Tutorial_Exec0.
        nextKey = 1
        boot.frame()
        nextKey = 0
        assertEquals(1, boot.units.state(1) and 1, "Seth US_HIDDEN set on select")

        // Advance until Event38_ChangeActiveUnit executes (STAL 8 expires) and BoxDialogue opens.
        var guard = 0
        while (guard++ < 30 && boot.engine.procs.none { it.script?.name == "gProcScr_BoxDialogue" }) {
            boot.frame()
        }
        assertTrue(boot.engine.procs.any { it.script?.name == "gProcScr_BoxDialogue" }, "hint BoxDialogue opened")
        assertEquals(12, pp.scrCur, "Fe8Boot 0x38 jumped PlayerPhase to label 9")
        assertFalse(boot.mu.muExists(), "Fe8Boot 0x38 ended Seth MU")
        assertEquals(0, boot.units.state(1) and 1, "Fe8Boot 0x38 cleared Seth US_HIDDEN")
        assertEquals(1, boot.battleBmMap.unit[4, 4], "Seth restored on gBmMapUnit(4,4)")
        assertEquals(0, boot.units.state(2) and 1, "Eirika US_HIDDEN cleared")
        assertEquals(2, boot.battleBmMap.unit[5, 9], "Eirika visible on gBmMapUnit(9,5)")
        assertEquals(9, boot.loop.bmSt.playerCursorX, "Fe8Boot 0x38 snapped cursor X to Eirika (9)")
        assertEquals(5, boot.loop.bmSt.playerCursorY, "Fe8Boot 0x38 snapped cursor Y to Eirika (5)")

        // Dismiss hint box with A; PlayerPhase returns to MainIdle and A selects Eirika cleanly.
        guard = 0
        while (guard++ < 200 && boot.eventEngine.eventEngineExists()) {
            val wait = boot.engine.procs.firstOrNull { it.script?.name == "gProcScr_TalkWaitForInput" }
            nextKey = if (wait != null && wait.sleepTime == 0 && wait.scrCur < 3) 1 else 0
            boot.frame()
        }
        nextKey = 0
        repeat(3) { boot.frame() }
        assertEquals(16, pp.scrCur, "Fe8Boot PlayerPhase returned to MainIdle")
        assertEquals(2 to 1, boot.control.playSt.tutorialExecType to boot.control.playSt.tutorialCounter, "Tutorial0 re-queued")

        nextKey = 1
        boot.frame()
        nextKey = 0
        assertEquals(1, boot.units.state(2) and 1, "recovery A selects Eirika (US_HIDDEN)")
        guard = 0
        while (guard++ < 30 && boot.engine.procs.none { it.script?.name == "gProcScr_BoxDialogue" }) {
            boot.frame()
        }
        assertTrue(boot.engine.procs.any { it.script?.name == "gProcScr_BoxDialogue" }, "recovery success box 0x91B opens")
        assertEquals(0x91B, boot.eventEngine.state.slots[2], "recovery opens Tutorial0 success box 0x91B")
        assertEquals(22, pp.scrCur, "recovery stays in label 1 selectEventsScript without 0x38 reset")
    }

    private class Cached(
        val run: ReferenceData.Run,
        val romBytes: ByteArray,
        val procNames: Map<Int, String>,
        val trace: EventTrace,
    )

    private inner class WrongUnitSim(
        private val c: Cached,
        dumpTag: String,
        seedStep: Int,
    ) {
        val run = c.run
        val romBytes = c.romBytes
        val rom = RomView.ofRom(romBytes)
        val gbmst = run.watch("gbmst")
        val gplayst = run.watch("gplayst")
        val keysWatch = run.watch("keys")
        val ignWatch = run.watch("ignkeys")
        val procsWatch = run.watch("procs")
        val actionWatch = run.watch("actiondata")
        val activeWatch = run.watch("active")
        val blueWatch = run.watch("blue")
        val evGlobalsWatch = run.watch("evglobals")
        val flagsWatch = run.watch("flags")
        val inputs = run.inputs
        val sym = RamSymbols.fromEnvironment()

        val engine = ProcEngine().also { it.init() }
        val hw = BgHardware()
        val oam = OamBuffer()
        val keys = KeyStatus()
        val sprites = SpriteLayers()
        var clock = 0

        val chapters = ChapterData(rom)
        val bm = BmSt()
        val playSt = PlaySt()
        val map = BmMap(rom, chapters, bm)
        val units = UnitTable(rom)
        val active = ActiveUnit()
        val itemInfo = ItemInfo(rom)
        val loader = UnitLoader(units, rom, { 0 }, RngService(), { false })
        val entityMaps = EntityBmMaps(map, units, playSt)
        val moves = MovementMap(rom, map, units, playSt)
        val arrow = PathArrow(map, units, moves, active, bm)
        val camMove = CamMove(engine, bm)
        val range = AttackRange(map, units, itemInfo, entityMaps, loader)
        val view = MoveLimitView(engine, bm, map, hw, rom, BmMapRender(bm, map, hw)).also {
            it.gameClock = IntSupplier { clock }
        }
        val messages = buildMessages(romBytes)
        val scene = TalkScene(
            rom, romBytes, hw, engine, sprites, keys, { clock }, messages,
            IntConsumer {}, { playSt.textSpeed }, {}, LcgRng(),
        ).also { it.text.resetText() }
        val box = BoxDialogue(
            engine, scene.text, messages, newKeys = { keys.newKeys }, view = rom, layers = sprites,
        ).also { b ->
            b.hooks.decompress = scene::decompressToVram
            b.hooks.applyPalette = scene::applyPalette
            b.hooks.clearAllTalkFlags = scene.talk::clearAllTalkFlags
            b.hooks.startTalkWaitForInput = { p, x, y -> scene.talk.startTalkWaitForInput(p, x, y) }
            b.hooks.textDisplaySpeed = scene::textDisplaySpeed
            b.hooks.gameClock = { clock }
        }
        val flags = Fe8EventFlags.create()
        val eventState = EventState()
        val mem = ScriptMemory { a -> u16(romBytes, a - ROM_BASE) }
        val textHost = EventTextTalkHost(
            engine, scene.talk, scene.bubble, scene.face, scene, scene,
            readTextSpeed = { playSt.textSpeed },
            writeTextSpeed = { playSt.textSpeed = it },
            stringFromIndex = scene::stringFromIndex,
            boxDialogue = box,
        )
        val eventText = EventText(eventState, mem, textHost)
        val events: EventEngine
        val infos: EventInfos
        val phase: PlayerPhase
        val mu: Mu
        val ppProc: gbafe.proc.Proc
        val menuOverrides = MenuOverrides()

        val cursorAt = HashMap<Int, Pair<Int, Int>>()
        val sethStateAt = HashMap<Int, Int>()
        val eirikaStateAt = HashMap<Int, Int>()
        val activeUnitAt = HashMap<Int, Int>()
        val eventStartAt = HashMap<Int, Int>()
        val slot2At = HashMap<Int, Int>()
        val slotCAt = HashMap<Int, Int>()
        val event2eSlotCAt = HashMap<Int, Int>()
        val ppScrCurAt = HashMap<Int, Int>()
        val displayCursorAt = HashMap<Int, Boolean>()
        val boxOpenAt = HashMap<Int, Boolean>()
        val moveLimitViewAt = HashMap<Int, Boolean>()
        val tutAt = HashMap<Int, Pair<Int, Int>>()
        val ignoreMaskAt = HashMap<Int, Int>()
        val heldKeysAt = HashMap<Int, Int>()

        init {
            val ewDump = run.region(dumpTag, "ewram")
            val iwDump = run.region(dumpTag, "iwram")
            bm.decode(gbmst.step(seedStep), 0)
            playSt.decode(gplayst.step(seedStep), 0)
            map.initChapterMap(playSt.chapterIndex)
            units.loadFrom(ewDump)
            blueWatch.step(seedStep).copyInto(units.bytes, 0)
            readPool(ewDump, iwDump, sym["gBmMapTerrain"].address, map, map.terrain)
            readPool(ewDump, iwDump, sym["gBmMapUnit"].address, map, map.unit)
            readPool(ewDump, iwDump, sym["gBmMapMovement"].address, map, map.movement)
            readPool(ewDump, iwDump, sym["gBmMapRange"].address, map, map.range)
            flags.copyIn(flagsWatch.step(seedStep), 0)
            eventState.load(evGlobalsWatch.step(seedStep), 0)
            keys.readFrom(keysWatch.step(seedStep), 0)
            keys.ignoreMask = readHalf(ewDump, iwDump, sym["gKeyStatusIgnoredSt"].address)
            // Seed ignore mask from watch in case dumpStep != seedStep.
            val ignSlice = ignWatch.step(seedStep)
            keys.ignoreMask = (ignSlice[0].toInt() and 0xFF) or ((ignSlice[1].toInt() and 0xFF) shl 8)
            clock = seedStep

            val actSlice = activeWatch.step(seedStep)
            val activePtr = u32(actSlice, 0)
            active.unit = if (activePtr == 0) 0 else {
                val off = activePtr - UnitTable.BLUE_ADDRESS
                if (off in 0 until UnitTable.TOTAL_SIZE) (off / UnitTable.UNIT_SIZE + 1) else 0
            }
            active.unitId = readByte(ewDump, iwDump, sym["gActiveUnitId"].address)
            active.moveOriginX = readHalf(ewDump, iwDump, sym["gActiveUnitMoveOrigin"].address)
            active.moveOriginY = readHalf(ewDump, iwDump, sym["gActiveUnitMoveOrigin"].address + 2)
            val actData = actionWatch.step(seedStep)
            active.action.subjectIndex = actData[0x0C].toInt() and 0xFF
            active.action.targetIndex = actData[0x0D].toInt() and 0xFF
            active.action.xMove = actData[0x0E].toInt() and 0xFF
            active.action.yMove = actData[0x0F].toInt() and 0xFF
            active.action.moveCount = actData[0x10].toInt() and 0xFF
            active.action.unitActionType = actData[0x11].toInt() and 0xFF

            events = EventEngine(
                engine, eventState, mem,
                object : EventEngineHooks {
                    override fun startPressed(): Boolean = keys.newKeys and KeyStatus.START_BUTTON != 0
                    override fun blendY(): Int = hw.lcd.blendY
                    override fun chapterIndex(): Int = playSt.chapterIndex
                    override fun lockGame() { bm.lock = (bm.lock + 1) and 0xFF }
                    override fun resumeGameplay() { if (bm.lock > 0) bm.lock-- }
                    override fun resetTextFont() {
                        scene.text.setTextFont(null)
                        scene.text.initSystemTextFont()
                        UiFrame.loadUiFrameGraphics(hw, rom, playSt.windowColor)
                    }
                    override fun endEventTalk() {
                        textHost.endTalk()
                        textHost.endCgText()
                        textHost.endBoxDialogue()
                    }
                    override fun eventEndCleanup(proc: EventEngineProc) {
                        eventText.endTextFaces(proc)
                    }
                },
            )

            mu = Mu(engine, bm, playSt, keys, camMove.script, ClassHooks(romBytes))
            lateinit var phaseRef: PlayerPhase
            val unitState = EventUnitState(
                eventState, mem, units, loader,
                object : EventUnitStateHooks {
                    override fun activeUnit(): Int = phaseRef.active.unit
                    override fun unitAt(x: Int, y: Int): Int = map.unit[y, x]
                    override fun clearActiveUnit(unitId: Int) = phaseRef.clearActiveUnit(unitId)
                    override fun setActiveUnit(unitId: Int) { phaseRef.active.unit = unitId }
                },
            )
            val shinningCursor = EventShinningCursor(rom, bm, hw, oam)
            val cursorScript = createProcScrEventDisplayCursor(
                putMapCursor = { _, _, _ -> },
                eventShinningCursorAdvance = { x, y, counter -> shinningCursor.advance(x, y, counter) },
            )
            val cursorCam = EventCursorCamera(
                eventState, mem, bm,
                object : EventCursorCameraHooks {
                    override fun unitPosition(pid: Int): Int {
                        val id = unitState.getUnitStructFromEventParameter(pid)
                        if (id < 0) return -1
                        return (units.xPos(id) shl 16) or (units.yPos(id) and 0xFFFF)
                    }

                    override fun startDisplayCursor(
                        proc: EventEngineProc,
                        x: Int,
                        y: Int,
                        subcmd: Int,
                    ) {
                        val parent = proc.proc
                        val cp = if (parent != null) {
                            engine.start(cursorScript, parent)
                        } else {
                            engine.start(cursorScript, 3)
                        }
                        val s = cp.state as MapCursorProc
                        s.x = x
                        s.y = y
                        s.subcmd = subcmd
                        s.timer = 0
                    }

                    override fun endDisplayCursor() {
                        engine.endEach(cursorScript)
                    }

                    override fun ensureCameraOntoPosition(proc: EventEngineProc, x: Int, y: Int) {
                        camMove.ensureCameraOntoPosition(proc.proc, x, y)
                    }
                },
            )
            val core = EventScrCore(
                eventState, mem, flags = flags, rng = RngService(), playSt = playSt, keys = keys,
                hooks = object : EventScrHooks {
                    override fun tutorialEvent(chapterIndex: Int, index: Int): Int {
                        val group = chapters.getChapterEventDataPointer(chapterIndex)
                        val list = rom.u32(group + TUTORIAL_EVENTS_OFFSET)
                        return if (list == 0) 0 else rom.u32(list + 4 * index)
                    }
                    override fun countRedUnits(): Int = units.countRedUnits()
                    override fun countGreenUnits(): Int = units.countGreenUnits()
                },
            )
            core.registerAll(events)
            eventText.registerOn(events)
            unitState.registerOn(events)
            val base2e = events.lo[0x2E]
            events.register(0x2E, EventHandler { proc ->
                base2e.run(proc).also { event2eSlotCAt[clock] = eventState.slots[0xC] }
            })
            cursorCam.registerOn(events)
            EventMenuOverride(mem) { menuOverrides }.registerOn(events)

            infos = EventInfos(mem, flags, playSt).also { inf ->
                inf.hooks = object : EventInfoHooks {
                    override fun callEvent(script: Int, execType: Int) =
                        events.callEvent(script, execType)
                    override fun chapterEventGroup(chapter: Int): Int =
                        chapters.getChapterEventDataPointer(chapter)
                    override fun areAnyEnemyUnitDead(): Boolean = units.areAnyEnemyUnitAlive()
                    override fun countAvailableBlueUnits(): Int = units.countAvailableBlueUnits()
                }
            }

            phaseRef = PlayerPhase(
                engine, bm, playSt, map, units, camMove,
                entityMaps, BmMapRender(bm, map, hw), keys,
                { events.eventEngineExists() },
                active = active,
                movementMap = moves,
                pathArrow = arrow,
            )
            phase = phaseRef
            val h = phase.hooks
            h.unitSelectEnabled = true
            h.tryCallSelectEvents = ProcFunc { infos.tryCallSelectEvents() }
            h.startDestSelectedEvent = { infos.startDestSelectedEvent() }
            h.startAfterUnitMovedEvent = { infos.startAfterUnitMovedEvent() }
            h.startTutorialEvent = ProcFunc { infos.startPlayerPhaseStartTutorialEvent() }
            h.displayMoveRangeGraphics = { f -> view.displayMoveRangeGraphics(f) }
            h.hideMoveRangeGraphics = ProcFunc { view.hideMoveRangeGraphics() }
            h.generateAttackRange = { unit ->
                map.bmMapFill(map.other, 0)
                map.bmMapFill(map.range, 0)
                range.generateUnitCompleteAttackRange(unit)
                PlayerPhase.LIMITVIEW_RED or PlayerPhase.LIMITVIEW_BLUE
            }
            h.pathArrowDispInit = { mode -> arrow.init(mode) }
            h.muExists = ProcBoolFunc { mu.muExists() }
            h.muExistsActive = { mu.muExistsActive() }
            h.setAutoMuMoveScript = { script -> mu.setAutoMuMoveScript(script) }
            h.endAllMus = ProcFunc { mu.endAllMus() }
            h.startMu = { unit ->
                mu.startMu(
                    MuUnit(
                        address = UnitTable.BLUE_ADDRESS + units.unitOffset(unit),
                        xPos = units.xPos(unit),
                        yPos = units.yPos(unit),
                        classId = units.classId(unit),
                        state = units.state(unit),
                        spritePalette = 0,
                    ),
                )
            }
            h.setAutoMuDefaultFacing = ProcFunc {
                (engine.find(mu.script)?.state as? MuProc)?.let { mu.setMuDefaultFacing(it) }
            }

            events.register(0x31, EventHandler {
                view.hideMoveRangeGraphics()
                phase.displayUnitEffectRange(active.unit)
                EVC_ADVANCE_YIELD
            })

            ppProc = engine.start(phase.script, 2)
            engine.goto(ppProc, 9)
            engine.run(engine.root(2))
            entityMaps.refreshEntityBmMaps()
        }

        fun runRange(steps: IntRange) {
            val actualKeys = ByteArray(KeyStatus.STRUCT_SIZE)
            val wantBm = BmSt()
            val wantPs = PlaySt()
            for (step in steps) {
                if (gbmst.u8(step - 1, 0) != 0) {
                    keys.update(inputs[step - 1])
                    clock = step
                    sprites.clear()
                    if (bm.lock == 0) engine.run(engine.root(2))
                    engine.run(engine.root(3))
                    engine.run(engine.root(5))
                }

                keys.writeTo(actualKeys)
                assertEquals(
                    keysWatch.step(step).toList(),
                    actualKeys.toList(),
                    "sKeyStatusBuffer at f$step",
                )
                val ignSlice = ignWatch.step(step)
                val wantMask = (ignSlice[0].toInt() and 0xFF) or ((ignSlice[1].toInt() and 0xFF) shl 8)
                assertEquals(wantMask, keys.ignoreMask, "gKeyStatusIgnoredSt at f$step")

                val capProcs = ProcArrayDump.ofWatch(procsWatch, step, c.procNames)
                val overrun = gbmst.u8(step, 0) == 0

                val capEv = capProcs.find("ProcScr_StdEventEngine")
                val myEv = events.findStd()
                if (!overrun) {
                    assertEquals(capEv != null, myEv != null, "StdEventEngine at f$step")
                }
                if (capEv != null && myEv != null && !overrun) {
                    val es = myEv.state as EventEngineProc
                    assertEquals(capEv.u32(0x30), es.pEventStart, "pEventStart at f$step")
                    assertEquals(capEv.u32(0x38), es.pEventCurrent, "pEventCurrent at f$step")
                    assertEquals(capEv.u16(0x3C), es.evStateBits, "evStateBits at f$step")
                }

                val capBox = capProcs.find("gProcScr_BoxDialogue")
                val myBox = engine.find(box.script)
                assertEquals(capBox != null, myBox != null, "BoxDialogue at f$step")
                if (capBox != null && myBox != null) {
                    assertEquals(capBox.scrCur, myBox.scrCur, "BoxDialogue scrCur at f$step")
                }

                val capWait = capProcs.find("gProcScr_TalkWaitForInput")
                val myWait = engine.find(scene.talk.waitForInputScript)
                if (!overrun) {
                    assertEquals(capWait != null, myWait != null, "TalkWaitForInput at f$step")
                    if (capWait != null && myWait != null) {
                        assertEquals(capWait.scrCur, myWait.scrCur, "TalkWaitForInput scrCur at f$step")
                    }
                }

                val capView = capProcs.find("sProcScr_MoveLimitView")
                val myView = engine.find(view.viewScript)
                assertEquals(capView != null, myView != null, "MoveLimitView at f$step")

                val capDispCur = capProcs.find("ProcScr_EventDisplayCursor")
                val myDispCur = engine.procs.any { it.script?.name == "ProcScr_EventDisplayCursor" }
                if (!overrun) {
                    assertEquals(capDispCur != null, myDispCur, "EventDisplayCursor at f$step")
                }

                val capSelEv = capProcs.find("gProcScr_0859ACE8")
                val mySelEv = engine.find(phase.selectEventsScript)
                if (!overrun) {
                    assertEquals(capSelEv != null, mySelEv != null, "gProcScr_0859ACE8 at f$step")
                }

                val capPp = capProcs.find("gProcScr_PlayerPhase")!!
                assertEquals(capPp.scrCur, ppProc.scrCur, "PlayerPhase scrCur at f$step")

                wantBm.decode(gbmst.step(step), 0)
                if (!overrun) {
                    assertEquals(wantBm.lock, bm.lock, "gBmSt.lock at f$step")
                    assertEquals(wantBm.gameStateBits, bm.gameStateBits, "gameStateBits at f$step")
                    assertEquals(wantBm.playerCursorX, bm.playerCursorX, "cursorX at f$step")
                    assertEquals(wantBm.playerCursorY, bm.playerCursorY, "cursorY at f$step")
                    assertEquals(wantBm.cursorTargetX, bm.cursorTargetX, "cursorTargetX at f$step")
                    assertEquals(wantBm.cursorTargetY, bm.cursorTargetY, "cursorTargetY at f$step")
                    assertEquals(wantBm.playerCursorDisplayX, bm.playerCursorDisplayX, "cursorDispX at f$step")
                    assertEquals(wantBm.playerCursorDisplayY, bm.playerCursorDisplayY, "cursorDispY at f$step")
                }

                wantPs.decode(gplayst.step(step), 0)
                if (!overrun) {
                    assertEquals(wantPs.tutorialCounter, playSt.tutorialCounter, "tutorialCounter at f$step")
                    assertEquals(wantPs.tutorialExecType, playSt.tutorialExecType, "tutorialExecType at f$step")
                }

                val wantBlue = blueWatch.step(step)
                val wantSethState = u32(wantBlue, 0x0C)
                val wantEirikaState = u32(wantBlue, 0x48 + 0x0C)
                if (!overrun) {
                    assertEquals(wantSethState, units.state(1), "Seth state at f$step")
                    assertEquals(wantEirikaState, units.state(2), "Eirika state at f$step")
                    val wantActPtr = u32(activeWatch.step(step), 0)
                    val wantActId = if (wantActPtr in UnitTable.BLUE_ADDRESS until UnitTable.BLUE_ADDRESS + UnitTable.TOTAL_SIZE) {
                        (wantActPtr - UnitTable.BLUE_ADDRESS) / UnitTable.UNIT_SIZE + 1
                    } else {
                        0
                    }
                    // Outside a player unit selection (e.g. start of Turn 2/3 after EP enemy active),
                    // compare whenever gActiveUnit points into blue units.
                    if (wantActId in 1..2 && active.unit != 0) {
                        assertEquals(wantActId, active.unit, "gActiveUnit at f$step")
                    }
                }

                // Compare event slots 2 and C against evglobals watch.
                val evSlice = evGlobalsWatch.step(step)
                if (!overrun) {
                    assertEquals(u32(evSlice, 0x80 + 4 * 2), eventState.slots[2], "slot 2 at f$step")
                    assertEquals(u32(evSlice, 0x80 + 4 * 0xC), eventState.slots[0xC], "slot C at f$step")
                }

                cursorAt[step] = bm.playerCursorX to bm.playerCursorY
                sethStateAt[step] = units.state(1)
                eirikaStateAt[step] = units.state(2)
                activeUnitAt[step] = active.unit
                (myEv?.state as? EventEngineProc)?.let { eventStartAt[step] = it.pEventStart }
                slot2At[step] = eventState.slots[2]
                slotCAt[step] = eventState.slots[0xC]
                ppScrCurAt[step] = ppProc.scrCur
                displayCursorAt[step] = myDispCur
                boxOpenAt[step] = myBox != null
                moveLimitViewAt[step] = myView != null
                tutAt[step] = playSt.tutorialExecType to playSt.tutorialCounter
                ignoreMaskAt[step] = keys.ignoreMask
                heldKeysAt[step] = keys.heldKeys
            }
        }
    }

    private class ClassHooks(private val rom: ByteArray) : MuHooks {
        private fun classByte(jid: Int, o: Int): Int =
            rom[GCLASS_DATA - ROM_BASE + (jid - 1) * CLASS_SIZE + o].toInt() and 0xFF

        override fun classAttributes(jid: Int): Int = classByte(jid, 0x28) or
            (classByte(jid, 0x29) shl 8) or (classByte(jid, 0x2A) shl 16) or
            (classByte(jid, 0x2B) shl 24)

        override fun classSlowWalking(jid: Int): Int = classByte(jid, 0x07)

        private companion object {
            const val GCLASS_DATA = 0x08807164
            const val CLASS_SIZE = 0x54
        }
    }

    private fun buildMessages(romBytes: ByteArray): MsgStrings = MsgStrings(
        romBytes,
        MsgHuffman(
            romBytes,
            0x0815A72C - ROM_BASE,
            u32(romBytes, 0x0815D488 - ROM_BASE) and 0x01FFFFFF,
        ),
        0x0815D48C - ROM_BASE,
    )

    private fun readByte(ew: ByteArray, iw: ByteArray, addr: Int): Int =
        if (addr >= GbaMem.IWRAM) {
            iw[addr - GbaMem.IWRAM].toInt() and 0xFF
        } else {
            ew[addr - GbaMem.EWRAM].toInt() and 0xFF
        }

    private fun readHalf(ew: ByteArray, iw: ByteArray, addr: Int): Int =
        readByte(ew, iw, addr) or (readByte(ew, iw, addr + 1) shl 8)

    private fun readWord(ew: ByteArray, iw: ByteArray, addr: Int): Int =
        readHalf(ew, iw, addr) or (readHalf(ew, iw, addr + 2) shl 16)

    private fun readPool(
        ewram: ByteArray,
        iwram: ByteArray,
        handle: Int,
        map: BmMap,
        pool: BmMap.Pool,
    ) {
        val ptr = readWord(ewram, iwram, handle)
        for (y in -2 until map.sizeY + 2) {
            val row = readWord(ewram, iwram, ptr + 4 * y)
            for (x in 0 until map.sizeX + 2) {
                pool[y, x] = readByte(ewram, iwram, row + x)
            }
        }
    }

    private fun u16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, o: Int): Int =
        (0..3).fold(0) { acc, i -> acc or ((b[o + i].toInt() and 0xFF) shl (8 * i)) }

    private companion object {
        const val RUN = "ram_trace_easy_wrong_unit_select"
        const val ROM_BASE = 0x08000000
        const val TUTORIAL_EVENTS_OFFSET = 0x1C
    }
}
