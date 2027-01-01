package fe8.testing

import fe8.domain.map.VanillaSelectionPolicy
import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.BmMap
import fe8.game.bm.BmMapRender
import fe8.game.bm.BmSt
import fe8.game.bm.CamMove
import fe8.game.bm.ChapterData
import fe8.game.bm.EntityBmMaps
import fe8.game.bm.PlaySt
import fe8.game.bm.PlayerPhase
import fe8.game.bm.ResetCursorPosition
import fe8.game.bm.UnitTable
import gba.core.VerifiesPort
import gba.core.sram.SaveStorage
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.sleep
import gbafe.render.BgHardware
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Differential verification of the M6-F map-idle L/R key branches and stat-screen return
 * (`IS-3`) against `ram_trace_prologue_statscreen` (`IS-cap1`):
 *
 * - `f1249..1324`: `LEFT` to Eirika `(4,5)` and `L` cycling Eirika `(4,5)` <-> Seth `(4,4)`
 *   (`TrySwitchViewedUnit`, `TrySetCursorOn`, `PlayerPhase_MainIdle`, cursor/camera, `SONG_CANCEL`,
 *   and `UnitHover` MU handoff).
 * - `f1325` and `f2085`: `R` on Eirika `(4,5)` and enemy Soldier 1 `(8,6)`
 *   (`PlayerPhase_MainIdle` R branch, `CanShowUnitStatScreen`, `SetStatScreenConfig`,
 *   `StartStatScreen` dispatch, and `Proc_Goto(proc, 5)`).
 * - `f1998..2006` and `f2148..2156`: return from Seth (`uid = 1`) and Soldier 1 (`uid = 0x82`)
 *   stat screens (`PlayerPhase_ReReadGameSaveGfx`, `gProcScr_ADJUSTSFROMXI`,
 *   `ADJUSTFROMXI_MoveCameraOnSomeUnit`, and `PlayerPhaseWiring` wiring).
 */
class PlayerPhaseStatScreenEntryDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val romFile = File(assets, "baserom.gba")

    @Test
    @VerifiesPort("TrySwitchViewedUnit", "TrySetCursorOn")
    fun `map idle L cycling Eirika and Seth matches gBmSt, procs, and SFX f1249 to f1324`() {
        val run = openRun()
        val rom = RomView.ofRom(romFile.readBytes())
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")

        val keysTrace = run.watch("keys")
        val bmTrace = run.watch("gbmst")
        val playTrace = run.watch("gplayst")
        val procsTrace = run.watch("procs")

        val seedEw = run.region("f01248", "ewram")
        val seedIw = run.region("f01248", "iwram")
        val playSt = PlaySt().also { it.decode(seedEw, PLAY_ST - EWRAM) }
        val bm = BmSt().also { it.decode(seedEw, BM_ST - EWRAM) }
        val map = BmMap(rom, ChapterData(rom), bm).also { it.initChapterMap(playSt.chapterIndex) }
        val units = UnitTable(rom).also { it.loadFrom(seedEw) }
        readMapPool(seedEw, seedIw, GBM_MAP_TERRAIN, map) { y, x, v -> map.terrain[y, x] = v }
        readMapPool(seedEw, seedIw, GBM_MAP_UNIT, map) { y, x, v -> map.unit[y, x] = v }

        val engine = ProcEngine()
        val keys = KeyStatus().also { it.readFrom(keysTrace.step(1248)) }
        val phase = PlayerPhase(
            engine, bm, playSt, map, units, CamMove(engine, bm),
            EntityBmMaps(map, units, playSt), BmMapRender(bm, map, BgHardware()),
            keys, { false },
        )
        val hoverTimer = GbaMem.u32(seedEw, GbaMem.EWRAM, HOVER_TIMER)
        phase.hover.restingFrames = hoverTimer

        val sounds = ArrayList<Pair<Int, Int>>()
        val muEvents = ArrayList<String>()
        var frame = 1248
        phase.hooks.unitSelectEnabled = true
        phase.hooks.playSoundEffect = PlayerPhase.SoundEffect { song -> sounds += frame to song }
        phase.hooks.cursorSound = PlayerPhase.SoundEffect { song -> sounds += frame to song }
        phase.hooks.startMu = { id -> muEvents += "f$frame startMu $id" }
        phase.hooks.hideUnitSprite = { id -> muEvents += "f$frame hide $id" }
        phase.hooks.endAllMus = ProcFunc { muEvents += "f$frame endAllMus" }
        phase.hooks.showUnitSprite = { id -> muEvents += "f$frame show $id" }

        val proc = engine.start(phase.script, 2)
        engine.goto(proc, 9)
        engine.run(engine.root(2))
        // Sync hover timer to f1248 after the initial label-9 ResetUnitSpriteHover call.
        phase.hover.restingFrames = hoverTimer
        sounds.clear()
        muEvents.clear()

        for (f in 1249..1324) {
            frame = f
            keys.readFrom(keysTrace.step(f))
            engine.run(engine.root(2))

            val wantProc = ProcArrayDump.ofWatch(procsTrace, f, names)
                .find("gProcScr_PlayerPhase")!!
            assertEquals(wantProc.scrCur, proc.scrCur, "f$f PlayerPhase scrCur")
            assertEquals(wantProc.u8(0x28), proc.lockCnt, "f$f PlayerPhase lockCnt")
            assertEquals(wantProc.u32(0x0C) != 0, proc.idleCb != null, "f$f PlayerPhase idleCb")

            assertBmStMatches(bmTrace.step(f), bm, "f$f")
            val wantPlay = PlaySt().also { it.decode(playTrace.step(f), 0) }
            assertEquals(wantPlay.xCursor, playSt.xCursor, "f$f gPlaySt.xCursor")
            assertEquals(wantPlay.yCursor, playSt.yCursor, "f$f gPlaySt.yCursor")
        }

        assertEquals(4 to 5, bm.playerCursorX to bm.playerCursorY)
        assertEquals(
            listOf(
                1250 to PlayerPhase.SONG_65,
                1275 to PlayerPhase.SONG_CANCEL,
                1300 to PlayerPhase.SONG_CANCEL,
            ),
            sounds,
            "L cycling and move sounds",
        )
        assertEquals(
            listOf(
                "f1255 startMu 2",
                "f1255 hide 2",
                "f1275 endAllMus",
                "f1275 show 2",
                "f1280 startMu 1",
                "f1280 hide 1",
                "f1300 endAllMus",
                "f1300 show 1",
                "f1305 startMu 2",
                "f1305 hide 2",
            ),
            muEvents,
            "hover MU transitions across L cycling",
        )
    }

    @Test
    @VerifiesPort("PlayerPhase_MainIdle", "CanShowUnitStatScreen")
    fun `map idle R on Eirika f1325 and Soldier 1 f2085 opens stat screen`() {
        verifyREntry(seedDump = "f01320", first = 1321, rFrame = 1325, expectedUid = 2)
        verifyREntry(seedDump = "f02080", first = 2081, rFrame = 2085, expectedUid = 0x82)
    }

    @Test
    @VerifiesPort("PlayerPhase_ReReadGameSaveGfx", "ADJUSTFROMXI_MoveCameraOnSomeUnit")
    fun `return from StatScreen runs ReReadGameSaveGfx and ADJUSTFROMXI for Seth and Soldier 1`() {
        val rom = RomView.ofRom(romFile.readBytes())
        verifyAdjustsFromXiScriptMatchesRom()

        // Seth return (uid = 1, cursor restores from (4,5) to (4,4)).
        verifyReturnWindow(
            rom = rom,
            resumeDump = "r01998",
            adjustFrame = 2004,
            endFrame = 2005,
            idleFrame = 2006,
            expectedCursor = 4 to 4,
            expectedUid = 1,
        )

        // Soldier 1 return (uid = 0x82, cursor stays at (8,6)).
        verifyReturnWindow(
            rom = rom,
            resumeDump = "r02148",
            adjustFrame = 2154,
            endFrame = 2155,
            idleFrame = 2156,
            expectedCursor = 8 to 6,
            expectedUid = 0x82,
        )
    }

    @Test
    fun `Fe8Boot PlayerPhaseWiring wires ReReadGameSaveGfx and ADJUSTFROMXI cleanly`() {
        assumeTrue(romFile.isFile, "ROM not present (run tools/setup.sh)")
        val run = openRun()
        var frame = 0
        val pulse = arrayOf(0, 1)
        val boot = Fe8Boot(
            RomView.ofRom(romFile.readBytes()),
            { pulse[if (frame % 20 in 5..8) 1 else 0] },
            RngService(),
            saveStorage = Image(ref.run("ram_trace_prologue_resume").sram("s01001")),
        )
        // Reach PlayerPhase idle.
        while (frame < 1200) {
            boot.frame()
            frame++
            if (boot.engine.find(boot.playerPhaseScript)?.scrCur == 16) break
        }
        val pp = boot.engine.find(boot.playerPhaseScript)!!
        assertEquals(16, pp.scrCur, "boot reached PlayerPhase_MainIdle")
        val phase = Fe8Boot::class.java.getDeclaredField("playerPhaseOrNull")
            .also { it.isAccessible = true }
            .get(boot) as PlayerPhase

        // Dirty blend and DISPCNT to verify PlayerPhase_ReReadGameSaveGfx restores them.
        val hw = boot.ui.env.hardware
        hw.lcd.setBlendConfig(2, 4, 8, 12)
        hw.lcd.dispcnt = 0x0080

        val eirika = boot.units.getUnitFromCharId(1)
        assertTrue(
            VanillaSelectionPolicy.canShowStats(checkNotNull(phase.mapUnit(eirika))),
            "Eirika can show stat screen",
        )
        phase.hooks.getLastStatScreenUid = { eirika }
        boot.loop.bmSt.playerCursorX = 0
        boot.loop.bmSt.playerCursorY = 0

        phase.playerPhaseReReadGameSaveGfx(pp)
        assertEquals(0x1F00, hw.lcd.dispcnt and 0x1F00, "DISPCNT BG0..3 + OBJ restored")
        assertEquals(0, (hw.lcd.bldcnt shr 6) and 3, "SetDefaultColorEffects cleared blend")
        assertEquals(0x10, hw.lcd.blendCoeffA, "SetDefaultColorEffects set EVA=0x10")

        boot.engine.startBlocking(phase.hooks.adjustsFromXiScript, pp)
        assertEquals(
            boot.units.xPos(eirika) to boot.units.yPos(eirika),
            boot.loop.bmSt.playerCursorX to boot.loop.bmSt.playerCursorY,
            "wired ADJUSTFROMXI restored cursor onto Eirika",
        )
    }

    private fun verifyREntry(seedDump: String, first: Int, rFrame: Int, expectedUid: Int) {
        val run = openRun()
        val rom = RomView.ofRom(romFile.readBytes())
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")

        val keysTrace = run.watch("keys")
        val bmTrace = run.watch("gbmst")
        val procsTrace = run.watch("procs")

        val seedEw = run.region(seedDump, "ewram")
        val seedIw = run.region(seedDump, "iwram")
        val playSt = PlaySt().also { it.decode(seedEw, PLAY_ST - EWRAM) }
        val bm = BmSt().also { it.decode(seedEw, BM_ST - EWRAM) }
        val map = BmMap(rom, ChapterData(rom), bm).also { it.initChapterMap(playSt.chapterIndex) }
        val units = UnitTable(rom).also { it.loadFrom(seedEw) }
        readMapPool(seedEw, seedIw, GBM_MAP_TERRAIN, map) { y, x, v -> map.terrain[y, x] = v }
        readMapPool(seedEw, seedIw, GBM_MAP_UNIT, map) { y, x, v -> map.unit[y, x] = v }

        val engine = ProcEngine()
        val keys = KeyStatus().also { it.readFrom(keysTrace.step(first - 1)) }
        val phase = PlayerPhase(
            engine, bm, playSt, map, units, CamMove(engine, bm),
            EntityBmMaps(map, units, playSt), BmMapRender(bm, map, BgHardware()),
            keys, { false },
        )

        val events = ArrayList<String>()
        val dummyStatScreen = ProcScript("gProcScr_StatScreen", listOf(sleep(2), end()))
        var frame = first - 1
        phase.hooks.unitSelectEnabled = true
        phase.hooks.endAllMus = ProcFunc { events += "f$frame endAllMus" }
        phase.hooks.endSideWindows = ProcFunc { events += "f$frame endSideWindows" }
        phase.hooks.setStatScreenConfig = { cfg ->
            events += "f$frame setConfig 0x${cfg.toString(16)}"
        }
        phase.hooks.startStatScreen = { unit, p ->
            events += "f$frame startStatScreen 0x${unit.toString(16)}"
            engine.startBlocking(dummyStatScreen, p)
        }

        val proc = engine.start(phase.script, 2)
        engine.goto(proc, 9)
        engine.run(engine.root(2))
        events.clear()

        for (f in first..rFrame) {
            frame = f
            keys.readFrom(keysTrace.step(f))
            engine.run(engine.root(2))
        }

        val wantProc = ProcArrayDump.ofWatch(procsTrace, rFrame, names)
            .find("gProcScr_PlayerPhase")!!
        assertEquals(wantProc.scrCur, proc.scrCur, "f$rFrame PlayerPhase scrCur == label 5")
        assertEquals(wantProc.u8(0x28), proc.lockCnt, "f$rFrame PlayerPhase lockCnt")
        assertEquals(wantProc.u32(0x0C) != 0, proc.idleCb != null, "f$rFrame PlayerPhase idleCb")
        assertBmStMatches(bmTrace.step(rFrame), bm, "f$rFrame")

        val ewR = run.region(if (rFrame == 1325) "f01325" else "r02085", "ewram")
        val wantConfig = u16(ewR, ADDR_STATSCREEN_INFO - EWRAM + 2)
        assertEquals(0x1F, wantConfig, "f$rFrame sStatScreenInfo.config")
        assertEquals(
            listOf(
                "f$rFrame endAllMus",
                "f$rFrame endSideWindows",
                "f$rFrame setConfig 0x${wantConfig.toString(16)}",
                "f$rFrame startStatScreen 0x${expectedUid.toString(16)}",
            ),
            events,
            "f$rFrame R entry sequence",
        )
    }

    private fun verifyReturnWindow(
        rom: RomView,
        resumeDump: String,
        adjustFrame: Int,
        endFrame: Int,
        idleFrame: Int,
        expectedCursor: Pair<Int, Int>,
        expectedUid: Int,
    ) {
        val run = openRun()
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")

        val bmTrace = run.watch("gbmst")
        val procsTrace = run.watch("procs")

        val resumeEw = run.region(resumeDump, "ewram")
        val playSt = PlaySt().also { it.decode(resumeEw, PLAY_ST - EWRAM) }
        val bm = BmSt().also { it.decode(resumeEw, BM_ST - EWRAM) }
        val map = BmMap(rom, ChapterData(rom), bm).also { it.initChapterMap(playSt.chapterIndex) }
        val units = UnitTable(rom).also { it.loadFrom(resumeEw) }

        val lastUidFromEwram = resumeEw[ADDR_STATSCREEN_INFO - EWRAM + 1].toInt() and 0xFF
        assertEquals(expectedUid, lastUidFromEwram, "$resumeDump sStatScreenInfo.unitId")

        val engine = ProcEngine()
        val camMove = CamMove(engine, bm)
        val reset = ResetCursorPosition(engine, bm, playSt, units, camMove)
        val phase = PlayerPhase(
            engine, bm, playSt, map, units, camMove,
            EntityBmMaps(map, units, playSt), BmMapRender(bm, map, BgHardware()),
            KeyStatus(), { false },
        )

        val log = ArrayList<String>()
        phase.hooks.getLastStatScreenUid = { lastUidFromEwram }
        reset.getLastStatScreenUid = { phase.hooks.getLastStatScreenUid() }
        phase.hooks.adjustsFromXiScript = reset.adjustsFromXiScript
        phase.hooks.refreshBMapGraphics = ProcFunc { log += "refreshBMapGraphics" }
        phase.hooks.setDefaultColorEffects = { log += "setDefaultColorEffects" }
        phase.hooks.startSideWindows = ProcFunc { log += "startSideWindows" }

        val proc = engine.start(phase.script, 2)
        engine.goto(proc, 5)

        // Frame 1 (adjustFrame): label 5 runs PlayerPhase_ReReadGameSaveGfx, label 10 starts
        // blocking child gProcScr_ADJUSTSFROMXI which runs ADJUSTFROMXI_MoveCameraOnSomeUnit.
        engine.run(engine.root(2))
        val wantAdj = ProcArrayDump.ofWatch(procsTrace, adjustFrame, names)
        val wantPpAdj = wantAdj.find("gProcScr_PlayerPhase")!!
        val wantAdjProc = wantAdj.find("gProcScr_ADJUSTSFROMXI")!!
        val gotAdjProc = engine.find(reset.adjustsFromXiScript)
        assertNotNull(gotAdjProc, "f$adjustFrame gProcScr_ADJUSTSFROMXI live")
        assertEquals(wantAdjProc.scrCur, gotAdjProc!!.scrCur, "f$adjustFrame ADJUSTSFROMXI scrCur")
        assertEquals(wantPpAdj.scrCur, proc.scrCur, "f$adjustFrame PlayerPhase scrCur")
        assertEquals(wantPpAdj.u8(0x28), proc.lockCnt, "f$adjustFrame PlayerPhase lockCnt")
        assertBmStMatches(bmTrace.step(adjustFrame), bm, "f$adjustFrame")
        assertEquals(expectedCursor, bm.playerCursorX to bm.playerCursorY, "f$adjustFrame cursor")
        assertEquals(
            listOf("refreshBMapGraphics", "setDefaultColorEffects"),
            log,
            "f$adjustFrame PlayerPhase_ReReadGameSaveGfx calls",
        )

        // Frame 2 (endFrame): gProcScr_ADJUSTSFROMXI runs PROC_END and unlocks PlayerPhase.
        engine.run(engine.root(2))
        val wantPpEnd = ProcArrayDump.ofWatch(procsTrace, endFrame, names)
            .find("gProcScr_PlayerPhase")!!
        assertNull(engine.find(reset.adjustsFromXiScript), "f$endFrame ADJUSTSFROMXI ended")
        assertEquals(wantPpEnd.scrCur, proc.scrCur, "f$endFrame PlayerPhase scrCur")
        assertEquals(wantPpEnd.u8(0x28), proc.lockCnt, "f$endFrame PlayerPhase lockCnt")

        // Frame 3 (idleFrame): goto(9) starts side windows and reaches PlayerPhase_MainIdle.
        engine.run(engine.root(2))
        val wantPpIdle = ProcArrayDump.ofWatch(procsTrace, idleFrame, names)
            .find("gProcScr_PlayerPhase")!!
        assertEquals(wantPpIdle.scrCur, proc.scrCur, "f$idleFrame PlayerPhase scrCur")
        assertEquals(wantPpIdle.u8(0x28), proc.lockCnt, "f$idleFrame PlayerPhase lockCnt")
        assertEquals(wantPpIdle.u32(0x0C) != 0, proc.idleCb != null, "f$idleFrame idleCb")
        assertBmStMatches(bmTrace.step(idleFrame), bm, "f$idleFrame")
        assertTrue(log.contains("startSideWindows"), "f$idleFrame startSideWindows")
    }

    private fun verifyAdjustsFromXiScriptMatchesRom() {
        assumeTrue(romFile.isFile, "ROM not present")
        val rom = romFile.readBytes()
        val reset = ResetCursorPosition(
            ProcEngine(), BmSt(), PlaySt(), UnitTable(RomView.ofRom(rom)),
            CamMove(ProcEngine(), BmSt()),
        )
        val cmds = reset.adjustsFromXiScript.cmds
        val base = ADDR_ADJUSTSFROMXI - 0x08000000
        assertEquals(4, cmds.size, "gProcScr_ADJUSTSFROMXI command count")
        for (i in cmds.indices) {
            val opcode = u16(rom, base + i * 8)
            assertEquals(opcode, cmds[i].opcode, "ADJUSTSFROMXI opcode at $i")
            if (opcode == 0x0E) {
                assertEquals(u16(rom, base + i * 8 + 2), cmds[i].imm, "ADJUSTSFROMXI sleep")
            }
        }
    }

    private fun openRun(): ReferenceData.Run {
        assumeTrue(ref.available && romFile.isFile, "ROM / mGBA reference data not present")
        return ref.run(RUN)
    }

    private fun assertBmStMatches(expected: ByteArray, bm: BmSt, at: String) {
        val actual = ByteArray(BmSt.SIZE).also { bm.encode(it, 0) }
        for (k in listOf(4) + (0x0A until BmSt.SIZE)) {
            assertEquals(expected[k], actual[k], "$at gBmSt+0x${k.toString(16)}")
        }
    }

    private fun readMapPool(
        ewram: ByteArray,
        @Suppress("UNUSED_PARAMETER") iwram: ByteArray,
        handleAddr: Int,
        map: BmMap,
        write: (y: Int, x: Int, value: Int) -> Unit,
    ) {
        val rowPtrTable = readPointer(ewram, handleAddr)
        val rowMinus2 = readPointer(ewram, rowPtrTable - 2 * 4)
        for (y in -2 until map.sizeY + 2) {
            for (x in 0 until map.sizeX + 2) {
                val addr = rowMinus2 + (y + 2) * (map.sizeX + 2) + x
                write(y, x, ewram[addr - EWRAM].toInt() and 0xFF)
            }
        }
    }

    private fun readPointer(bytes: ByteArray, addr: Int): Int {
        val base = if (addr >= IWRAM) addr - IWRAM else addr - EWRAM
        return u32(bytes, base)
    }

    private fun u16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun u32(bytes: ByteArray, offset: Int): Int =
        u16(bytes, offset) or (u16(bytes, offset + 2) shl 16)

    private class Image(private val image: ByteArray) : SaveStorage {
        override fun load(dest: ByteArray): Boolean {
            image.copyInto(dest)
            return true
        }

        override fun store(src: ByteArray) {}
    }

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"
        const val EWRAM = 0x02000000

        /** `gMapSpriteSwitchHoverTimer`. */
        const val HOVER_TIMER = 0x0203A4D0
        const val IWRAM = 0x03000000
        const val BM_ST = 0x0202BCB0
        const val PLAY_ST = 0x0202BCF0
        const val ADDR_STATSCREEN_INFO = 0x0203E764
        const val ADDR_ADJUSTSFROMXI = 0x0859AE18
        const val GBM_MAP_UNIT = 0x0202E4D8
        const val GBM_MAP_TERRAIN = 0x0202E4DC
    }
}
