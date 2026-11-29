package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.Fe8Sound
import fe8.game.RomView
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
import fe8.game.bm.PlaySt
import fe8.game.bm.PlayerPhase
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitSpriteHandles
import fe8.game.bm.UnitSprites
import fe8.game.bm.UnitTable
import fe8.game.scene.IntSupplier
import gba.core.VerifiesPort
import gba.core.sram.SaveStorage
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.input.KeyStatus
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.render.BgHardware
import gbafe.render.LcdControl
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout
import java.io.File

/**
 * Differential verification of enemy range display (`PP-enemy`, issue #8) against
 * `ram_trace_prologue_enemy_range` (`f1285..1365`, cursor on Soldier 1 `(8,6)`, `A` at `f1290`,
 * `DisplayActiveUnitEffectRange` at `f1291`, range idle `f1292..1324`, `B` at `f1325`, restored
 * idle `f1326..1365`) and live [Fe8Boot] + `PlayerPhaseWiring` verification.
 *
 * Not exercised by this run (remain unverified): asleep/berserk `PLAYER_SELECT_NOCONTROL`,
 * `BM_FLAG_1` set prior to `DisplayActiveUnitEffectRange`, `US_HAS_MOVED`, magic seal,
 * staff-range / weapon+staff swap, `A` while in enemy range display, `L`/`R` in range display,
 * and fog chapters.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(180)
class EnemyRangeDisplayDifferentialTest {
    private var ref: ReferenceData? = ReferenceData.fromEnvironment()
    private var enemyRun: ReferenceData.Run? = null
    private var resumeRun: ReferenceData.Run? = null
    private var romBytes: ByteArray? = null
    private var names: Map<Int, String>? = null
    private var boot: Fe8Boot? = null

    /** Releases cached captures, ROM bytes, symbol table, and boot state once tests complete. */
    @AfterAll
    fun cleanup() {
        boot = null
        enemyRun = null
        resumeRun = null
        romBytes = null
        names = null
        ref = null
    }

    private fun ensureFixtures(): Triple<ReferenceData.Run, ByteArray, Map<Int, String>> {
        val currentRef = ref ?: error("ReferenceData cleared")
        val assetsDir = System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets"
        val romFile = File(assetsDir, "baserom.gba")
        val loadedNames = names ?: ProcArrayDump.romNames().also { names = it }
        assumeTrue(currentRef.available && romFile.isFile, "ROM / mGBA reference data not present")
        assumeTrue(loadedNames.isNotEmpty(), "decomp nm file not present")
        val loadedRun = enemyRun ?: currentRef.run(RUN_NAME).also { enemyRun = it }
        val loadedRom = romBytes ?: romFile.readBytes().also { romBytes = it }
        return Triple(loadedRun, loadedRom, loadedNames)
    }

    private fun dumpName(run: ReferenceData.Run, f: Int): String {
        val full = "f%05d".format(f)
        return if (run.dumps.containsKey(full)) full else "r%05d".format(f)
    }

    @Test
    @VerifiesPort(
        "DisplayActiveUnitEffectRange",
        "GetPlayerSelectKind",
        "UnitBeginAction",
        "PlayerPhase_RangeDisplayIdle",
    )
    fun `enemy range display on A and cancel on B match ram_trace_prologue_enemy_range f1285 to f1365`() {
        val (run, romData, symNames) = ensureFixtures()
        val rom = RomView.ofRom(romData)
        val procsTrace = run.watch("procs")

        fun ew(f: Int) = run.region(dumpName(run, f), "ewram")
        fun iw(f: Int) = run.region(dumpName(run, f), "iwram")
        fun keyStruct(f: Int) =
            ew(f).copyOfRange(KEY_STATUS - EWRAM, KEY_STATUS - EWRAM + KeyStatus.STRUCT_SIZE)

        val seedEw = ew(SEED_FRAME)
        val seedIw = iw(SEED_FRAME)
        val seedDump = MemDump(seedEw, seedIw)

        val playSt = PlaySt().also { it.decode(seedEw, PLAY_ST - EWRAM) }
        val bm = BmSt().also { it.decode(seedEw, BM_ST - EWRAM) }
        val map = BmMap(rom, ChapterData(rom), bm).also { it.initChapterMap(playSt.chapterIndex) }
        val units = UnitTable(rom).also { it.loadFrom(seedEw) }
        readPool(seedDump, GBM_MAP_TERRAIN, map, map.terrain)
        readPool(seedDump, GBM_MAP_UNIT, map, map.unit)
        readPool(seedDump, GBM_MAP_FOG, map, map.fog)

        val hardware = BgHardware()
        copyTilemap(seedEw, BG2_BUFFER, hardware.mapBuffer(2))
        copyTilemap(seedEw, BG3_BUFFER, hardware.mapBuffer(3))
        for (i in 0 until BgHardware.PALETTE_COLORS) {
            hardware.palette[i] = half(seedEw, PALETTE - EWRAM + 2 * i).toShort()
        }
        hardware.lcd.readFrom(seedIw, LCD_BUFFER - IWRAM)
        run.region(dumpName(run, SEED_FRAME), "vram").copyInto(hardware.vram)
        val io = run.region(dumpName(run, SEED_FRAME), "io").copyOf()

        val engine = ProcEngine()
        val keys = KeyStatus().also { it.readFrom(keyStruct(SEED_FRAME)) }
        val entityMaps = EntityBmMaps(map, units, playSt)
        val render = BmMapRender(bm, map, hardware)
        val moveLimitView = MoveLimitView(engine, bm, map, hardware, rom, render)
        val moves = MovementMap(rom, map, units, playSt)
        val loader = UnitLoader(units, rom, { 0 }, RngService(), { false })
        val attackRange = AttackRange(map, units, ItemInfo(rom), entityMaps, loader)
        val sprites = UnitSprites(rom, hardware, bm).also { it.resetUnitSprites() }
        val handles = UnitSpriteHandles(rom, sprites, units)
        val traps = seedEw.copyOfRange(STRAPS - EWRAM, STRAPS - EWRAM + TRAP_POOL_SIZE)
        handles.refreshUnitSprites({ x, y -> map.unit[y, x] }, traps)

        val phase = PlayerPhase(
            engine,
            bm,
            playSt,
            map,
            units,
            CamMove(engine, bm),
            entityMaps,
            render,
            keys,
            { false },
            movementMap = moves,
        )
        phase.active.unit = unitIdAt(units, seedDump.word(GACTIVEUNIT))
        phase.active.unitId = seedDump.byte(GACTIVEUNIT_ID)
        phase.active.moveOriginX = seedDump.half(GACTIVEUNIT_ORIGIN)
        phase.active.moveOriginY = seedDump.half(GACTIVEUNIT_ORIGIN + 2)
        readActionData(seedDump, phase.active)

        var frame = SEED_FRAME
        val hookLog = ArrayList<String>()
        val sounds = ArrayList<Pair<Int, Int>>()
        val h = phase.hooks
        h.unitSelectEnabled = true
        h.endSideWindows = ProcFunc {
            hookLog += "f$frame endSideWindows"
            hardware.lcd.setBlendConfig(0, 0x10, 0, 0)
        }
        h.startSideWindows = ProcFunc { hookLog += "f$frame startSideWindows" }
        h.endAllMus = ProcFunc { hookLog += "f$frame endAllMus" }
        h.resetBattleScratch = { hookLog += "f$frame resetBattleScratch" }
        h.refreshUnitSprites = ProcFunc {
            hookLog += "f$frame refreshUnitSprites"
            handles.refreshUnitSprites({ x, y -> map.unit[y, x] }, traps)
        }
        h.displayMoveRangeGraphics = { flags ->
            hookLog += "f$frame displayMoveRangeGraphics $flags"
            moveLimitView.displayMoveRangeGraphics(flags)
        }
        h.hideMoveRangeGraphics = ProcFunc {
            hookLog += "f$frame hideMoveRangeGraphics"
            moveLimitView.hideMoveRangeGraphics()
        }
        h.generateAttackRange = { unit ->
            map.bmMapFill(map.other, 0)
            map.bmMapFill(map.range, 0)
            attackRange.generateUnitCompleteAttackRange(unit)
            if (countRange(map) > 0) {
                PlayerPhase.LIMITVIEW_RED or PlayerPhase.LIMITVIEW_BLUE
            } else {
                PlayerPhase.LIMITVIEW_BLUE
            }
        }
        h.playSoundEffect = PlayerPhase.SoundEffect { song ->
            sounds += frame to song
            hookLog += "f$frame playSoundEffect $song"
        }

        val proc = engine.start(phase.script, 2)
        engine.goto(proc, 9)
        engine.run(engine.root(2))
        hookLog.clear()
        sounds.clear()

        val wantLcd = LcdControl()
        var rangeFrames = 0
        var activeDisplayChecked = false
        var cancelChecked = false

        for (f in SEED_FRAME + 1..LAST_FRAME) {
            frame = f
            // VBlank flushes the previous step's LCD buffer before onMain steps trees 2 and 4.
            hardware.lcd.flushTo(io)
            val e = ew(f)
            val i = iw(f)
            val d = MemDump(e, i)
            val at = "$RUN_NAME f$f"

            moveLimitView.gameClock = IntSupplier { d.word(GAME_CLOCK) }
            keys.readFrom(keyStruct(f))
            engine.run(engine.root(2))
            engine.run(engine.root(4))

            val want = ProcArrayDump.ofWatch(procsTrace, f, symNames)

            // PlayerPhase proc state.
            val wantProc = want.find("gProcScr_PlayerPhase")!!
            assertEquals(wantProc.scrCur, proc.scrCur, "$at PlayerPhase scrCur")
            assertEquals(wantProc.u16(0x24).toShort().toInt(), proc.sleepTime, "$at sleepTime")
            assertEquals(wantProc.u8(0x28), proc.lockCnt, "$at lockCnt")
            assertEquals(wantProc.u32(0x0C) != 0, proc.idleCb != null, "$at idleCb present")
            if (f in DISPLAY_FRAME..CANCEL_FRAME - 1) {
                assertTrue(
                    proc.idleCb === phase.rangeDisplayIdleCb,
                    "$at label 11 must install rangeDisplayIdleCb",
                )
            }

            // MoveLimitView and MoveLimitViewChange proc state.
            val wantView = want.find("sProcScr_MoveLimitView")
            val gotView = engine.find(moveLimitView.viewScript)
            assertEquals(wantView != null, gotView != null, "$at MoveLimitView exists")
            if (wantView != null && gotView != null) {
                assertEquals(wantView.scrCur, gotView.scrCur, "$at MoveLimitView scrCur")
                assertEquals(
                    wantView.u16(0x4A),
                    (gotView.state as MoveLimitView.State).flags,
                    "$at MoveLimitView flags",
                )
            }
            val wantChange = want.find("sProcScr_MoveLimitViewChange")
            val gotChange = engine.find(moveLimitView.changeScript)
            assertEquals(wantChange != null, gotChange != null, "$at MoveLimitViewChange exists")
            if (wantChange != null && gotChange != null) {
                assertEquals(wantChange.scrCur, gotChange.scrCur, "$at MoveLimitViewChange scrCur")
                assertEquals(
                    wantChange.u16(0x4C),
                    (gotChange.state as MoveLimitView.State).unk4C,
                    "$at MoveLimitViewChange unk_4C",
                )
            }

            // Active unit, action data, gBmSt, gPlaySt cursor.
            val activeAddr = if (phase.active.unit == 0) 0
            else UnitTable.BLUE_ADDRESS + units.unitOffset(phase.active.unit)
            assertEquals(d.word(GACTIVEUNIT), activeAddr, "$at gActiveUnit")
            assertEquals(d.byte(GACTIVEUNIT_ID), phase.active.unitId, "$at gActiveUnitId")
            assertEquals(d.half(GACTIVEUNIT_ORIGIN), phase.active.moveOriginX, "$at originX")
            assertEquals(d.half(GACTIVEUNIT_ORIGIN + 2), phase.active.moveOriginY, "$at originY")

            val act = phase.active.action
            assertEquals(d.byte(ACTION_DATA + 0x0C), act.subjectIndex, "$at subjectIndex")
            assertEquals(d.byte(ACTION_DATA + 0x0D), act.targetIndex, "$at targetIndex")
            assertEquals(d.byte(ACTION_DATA + 0x0E), act.xMove, "$at xMove")
            assertEquals(d.byte(ACTION_DATA + 0x0F), act.yMove, "$at yMove")
            assertEquals(d.byte(ACTION_DATA + 0x10), act.moveCount, "$at moveCount")
            assertEquals(d.byte(ACTION_DATA + 0x11), act.unitActionType, "$at unitActionType")

            val bmBytes = ByteArray(BmSt.SIZE).also { bm.encode(it, 0) }
            for (k in listOf(4) + (0x0A until BmSt.SIZE)) {
                assertEquals(e[BM_ST - EWRAM + k], bmBytes[k], "$at gBmSt+0x${k.toString(16)}")
            }
            assertEquals(d.byte(PLAY_ST + 0x12), playSt.xCursor, "$at gPlaySt.xCursor")
            assertEquals(d.byte(PLAY_ST + 0x13), playSt.yCursor, "$at gPlaySt.yCursor")

            // Full unit table (including pMapSpriteHandle at 0x3C..0x3F).
            for (k in 0 until UnitTable.TOTAL_SIZE) {
                assertEquals(
                    e[UnitTable.BLUE_ADDRESS - EWRAM + k],
                    units.bytes[k],
                    "$at unit byte 0x${k.toString(16)}",
                )
            }

            // Soldier 1 (0x82) state and gBmMapUnit cell.
            val hidden = f in A_FRAME until CANCEL_FRAME
            assertEquals(
                if (hidden) US_HIDDEN else 0,
                units.state(SOLDIER_1_ID),
                "$at Soldier 1 state",
            )
            assertEquals(
                if (hidden) 0 else SOLDIER_1_ID,
                map.unit[SOLDIER_1_Y, SOLDIER_1_X],
                "$at gBmMapUnit(8,6)",
            )
            val firstUnitRow = d.rowPointer(GBM_MAP_UNIT, -2)
            for (y in -2 until map.sizeY + 2) {
                for (x in 0 until map.sizeX + 2) {
                    assertEquals(
                        d.byte(firstUnitRow + (y + 2) * (map.sizeX + 2) + x),
                        map.unit[y, x],
                        "$at gBmMapUnit($x,$y)",
                    )
                }
            }

            // gSMSHandleArray from cancel onwards (when RefreshUnitSprites rebuilds handles).
            if (f >= CANCEL_FRAME) {
                val usedBytes = handles.handleIt * SMS_HANDLE_SIZE
                assertEquals(
                    d.word(GSMS_HANDLE_IT),
                    SMS_HANDLE_ARRAY + usedBytes,
                    "$at gSMSHandleIt",
                )
                for (k in 0 until usedBytes) {
                    assertEquals(
                        e[SMS_HANDLE_ARRAY - EWRAM + k],
                        handles.handles[k],
                        "$at gSMSHandleArray+0x${k.toString(16)}",
                    )
                }
            }

            // Range maps, BG2/BG3, palettes, LCD, IO, and VRAM while range is displayed.
            if (f in DISPLAY_FRAME until CANCEL_FRAME) {
                assertEquals(BM_FLAG_0, bm.gameStateBits and (BM_FLAG_0 or BM_FLAG_1 or BM_FLAG_3), "$at gameStateBits")
                val firstMoveRow = d.rowPointer(GBM_MAP_MOVEMENT, -2)
                var moveReached = 0
                for (y in -2 until map.sizeY + 2) {
                    for (x in 0 until map.sizeX + 2) {
                        val expected = d.byte(firstMoveRow + (y + 2) * (map.sizeX + 2) + x)
                        assertEquals(expected, map.movement[y, x], "$at movement($x,$y)")
                        if (y in 0 until map.sizeY && x < map.sizeX && expected < 0xFF) moveReached++
                    }
                }
                assertTrue(moveReached > 0, "$at reachable tiles: $moveReached")

                val firstRangeRow = d.rowPointer(GBM_MAP_RANGE, -2)
                var rangeReached = 0
                for (y in -2 until map.sizeY + 2) {
                    for (x in 0 until map.sizeX + 2) {
                        val expected = d.byte(firstRangeRow + (y + 2) * (map.sizeX + 2) + x)
                        assertEquals(expected, map.range[y, x], "$at range($x,$y)")
                        if (y in 0 until map.sizeY && x < map.sizeX && expected != 0) rangeReached++
                    }
                }
                assertTrue(rangeReached > 0, "$at attack range tiles: $rangeReached")

                compareTilemap(e, BG2_BUFFER, hardware.mapBuffer(2), "$at BG2")
                compareTilemap(e, BG3_BUFFER, hardware.mapBuffer(3), "$at BG3")
                for (cIdx in 0x40 until 0x60) {
                    assertEquals(
                        half(e, PALETTE - EWRAM + 2 * cIdx),
                        hardware.palette[cIdx].toInt() and 0xFFFF,
                        "$at palette[0x${cIdx.toString(16)}]",
                    )
                }

                wantLcd.readFrom(i, LCD_BUFFER - IWRAM)
                val lcd = hardware.lcd
                assertEquals(wantLcd.dispcnt and 0xE000, lcd.dispcnt and 0xE000, "$at window enable")
                for (bg in 0..3) {
                    assertEquals(wantLcd.bgCnt[bg] and 3, lcd.bgCnt[bg] and 3, "$at BG$bg priority")
                }
                assertEquals(wantLcd.bgHofs[2], lcd.bgHofs[2], "$at BG2 hofs")
                assertEquals(wantLcd.bgVofs[2], lcd.bgVofs[2], "$at BG2 vofs")
                assertEquals(wantLcd.bldcnt, lcd.bldcnt, "$at LCD BLDCNT")
                assertEquals(wantLcd.blendCoeffA, lcd.blendCoeffA, "$at LCD EVA")
                assertEquals(wantLcd.blendCoeffB, lcd.blendCoeffB, "$at LCD EVB")

                if (f >= DISPLAY_FRAME + 1 && run.dumps.containsKey("f%05d".format(f))) {
                    val dumpIo = run.region("f%05d".format(f), "io")
                    assertEquals(half(dumpIo, IO_BG2CNT), half(io, IO_BG2CNT), "$at IO BG2CNT")
                    assertEquals(half(dumpIo, IO_BLDCNT), half(io, IO_BLDCNT), "$at IO BLDCNT")
                    assertEquals(half(dumpIo, IO_BLDALPHA), half(io, IO_BLDALPHA), "$at IO BLDALPHA")

                    val dumpVram = run.region("f%05d".format(f), "vram")
                    for (k in 0x80 until 0x100) {
                        assertEquals(dumpVram[0x5000 + k], hardware.vram[0x5000 + k], "$at VRAM base 0x${(0x5000 + k).toString(16)}")
                    }
                    if (f >= 1297) {
                        for (k in 0 until 0x80) {
                            assertEquals(dumpVram[0x5000 + k], hardware.vram[0x5000 + k], "$at VRAM open 0x${(0x5000 + k).toString(16)}")
                        }
                    }
                }
                activeDisplayChecked = true
                rangeFrames++
            }

            if (f >= CANCEL_FRAME) {
                assertEquals(0, bm.gameStateBits and (BM_FLAG_0 or BM_FLAG_1 or BM_FLAG_3), "$at gameStateBits cleared")
                assertEquals(0, hardware.mapBuffer(2).count { it.toInt() != 0 }, "$at BG2 cleared")
                cancelChecked = true
            }
        }

        assertTrue(activeDisplayChecked && cancelChecked && rangeFrames == 34, "rangeFrames=$rangeFrames")

        // Verify sound effects against the capture's m4a SE1 player songHeader in IWRAM.
        assertEquals(
            listOf(DISPLAY_FRAME to PlayerPhase.SONG_68, CANCEL_FRAME to PlayerPhase.SONG_CANCEL),
            sounds,
            "sound effects played at f$DISPLAY_FRAME and f$CANCEL_FRAME",
        )
        assertEquals(
            rom.u32(Fe8Sound.SONG_TABLE + PlayerPhase.SONG_68 * 8),
            word(iw(DISPLAY_FRAME), SE1_PLAYER_ADDR - IWRAM),
            "capture SE1 songHeader at f$DISPLAY_FRAME matches SONG_68",
        )
        assertEquals(
            rom.u32(Fe8Sound.SONG_TABLE + PlayerPhase.SONG_CANCEL * 8),
            word(iw(CANCEL_FRAME), SE1_PLAYER_ADDR - IWRAM),
            "capture SE1 songHeader at f$CANCEL_FRAME matches SONG_CANCEL",
        )

        val expectedHooks = listOf(
            "f$A_FRAME resetBattleScratch",
            "f$DISPLAY_FRAME endSideWindows",
            "f$DISPLAY_FRAME playSoundEffect ${PlayerPhase.SONG_68}",
            "f$DISPLAY_FRAME displayMoveRangeGraphics 3",
            "f$CANCEL_FRAME endAllMus",
            "f$CANCEL_FRAME hideMoveRangeGraphics",
            "f$CANCEL_FRAME refreshUnitSprites",
            "f$CANCEL_FRAME playSoundEffect ${PlayerPhase.SONG_CANCEL}",
            "f${CANCEL_FRAME + 1} startSideWindows",
        )
        assertEquals(expectedHooks, hookLog, "hooks sequence across f${SEED_FRAME + 1}..f$LAST_FRAME")
    }

    @Test
    fun `live Fe8Boot wiring displays enemy range on A and restores map idle on B without stub errors`() {
        val (run, romData, symNames) = ensureFixtures()
        val currentRef = ref ?: error("ReferenceData cleared")
        val resume = resumeRun ?: currentRef.run("ram_trace_prologue_resume").also { resumeRun = it }
        val rom = RomView.ofRom(romData)

        val capturedInputs = Array(1400) { if (it < run.inputs.size) run.inputs[it] else 0 }
        val pulse = intArrayOf(0, 1)
        var stepCount = 0
        var idleAt = -1
        val stubCodes = ArrayList<Int>()

        lateinit var b: Fe8Boot
        b = Fe8Boot(
            rom,
            {
                if (idleAt < 0) {
                    pulse[if (stepCount % 20 in 5..8) 1 else 0]
                } else {
                    val f = stepCount - idleAt + IDLE_FRAME
                    if (f < capturedInputs.size) capturedInputs[f] else 0
                }
            },
            RngService(),
            m4a = Fe8Sound.create(rom),
            saveStorage = StaticSaveImage(resume.sram("s01001")),
        ).also {
            it.onEventStub = { code -> stubCodes += code }
        }
        boot = b

        fun captureFrame() = if (idleAt < 0) -1 else stepCount - idleAt + IDLE_FRAME
        fun stepOne() {
            b.frame()
            stepCount++
            if (idleAt < 0 && b.engine.find(b.playerPhaseScript)?.scrCur == IDLE_POSITION) {
                idleAt = stepCount
            }
        }

        while (captureFrame() < 0) stepOne()

        val ioField = Fe8Boot::class.java.getDeclaredField("io").also { it.isAccessible = true }
        val handlesField = Fe8Boot::class.java.getDeclaredField("spriteHandles")
            .also { it.isAccessible = true }
        val phaseField = Fe8Boot::class.java.getDeclaredField("playerPhaseOrNull")
            .also { it.isAccessible = true }
        val wiringField = Fe8Boot::class.java.getDeclaredField("playerWiring")
            .also { it.isAccessible = true }

        val io = ioField.get(b) as ByteArray
        val hw = b.ui.env.hardware
        val phase = phaseField.get(b) as PlayerPhase
        assertNotNull(wiringField.get(b), "PlayerPhaseWiring must be wired by bmapMain")

        val procsTrace = run.watch("procs")
        val se1PlayerIndex = rom.u16(Fe8Sound.SONG_TABLE + PlayerPhase.SONG_68 * 8 + 4)
        val se1Player = b.m4a!!.players[se1PlayerIndex]
        val song68Header = rom.u32(Fe8Sound.SONG_TABLE + PlayerPhase.SONG_68 * 8)
        val songCancelHeader = rom.u32(Fe8Sound.SONG_TABLE + PlayerPhase.SONG_CANCEL * 8)

        var seenRange = false
        var seenRestored = false
        while (captureFrame() < LAST_FRAME) {
            stepOne()
            val f = captureFrame()
            val want = ProcArrayDump.ofWatch(procsTrace, f, symNames)
            val gotPhase = b.engine.find(b.playerPhaseScript)!!
            assertEquals(want.find("gProcScr_PlayerPhase")!!.scrCur, gotPhase.scrCur, "boot f$f scrCur")

            assertEquals(
                want.find("sProcScr_MoveLimitView") != null,
                b.engine.procs.any { it.script?.name == "sProcScr_MoveLimitView" },
                "boot f$f MoveLimitView",
            )
            assertEquals(
                want.find("gProcScr_GoalDisplay") != null,
                b.engine.procs.any { it.script?.name == "gProcScr_GoalDisplay" },
                "boot f$f GoalDisplay",
            )
            assertEquals(
                want.find("gProcScr_TerrainDisplay") != null,
                b.engine.procs.any { it.script?.name == "gProcScr_TerrainDisplay" },
                "boot f$f TerrainDisplay",
            )
            assertEquals(
                want.find("gProcScr_UnitDisplay_MinimugBox") != null,
                b.engine.procs.any { it.script?.name == "gProcScr_UnitDisplay_MinimugBox" },
                "boot f$f MinimugBox",
            )

            if (f == DISPLAY_FRAME) {
                assertEquals(song68Header, se1Player.songHeader, "boot f$f played SONG_68")
                assertEquals(0, b.loop.bmSt.gameStateBits and BM_FLAG_1, "boot f$f BM_FLAG_1 clear")
                assertEquals(BM_FLAG_0, b.loop.bmSt.gameStateBits and BM_FLAG_0, "boot f$f BM_FLAG_0 set")
                assertEquals(SOLDIER_1_ID, phase.active.unit, "boot f$f active unit")
                assertEquals(US_HIDDEN, b.units.state(SOLDIER_1_ID), "boot f$f Soldier hidden bit")
                assertEquals(0, b.battleBmMap.unit[SOLDIER_1_Y, SOLDIER_1_X], "boot f$f unit map cleared")
                // RefreshUnitSprites is NOT called in label 11, so Soldier keeps its sprite handle.
                val solOffset = b.units.unitOffset(SOLDIER_1_ID)
                assertTrue(word(b.units.bytes, solOffset + 0x3C) != 0, "boot f$f Soldier sprite handle kept")
                val moveCount = countMovement(b.battleBmMap)
                val rangeCount = countRange(b.battleBmMap)
                val bg2NonZero = hw.mapBuffer(2).count { it.toInt() != 0 }
                assertEquals(9, moveCount, "boot f$f movement tiles")
                assertEquals(24, rangeCount, "boot f$f range tiles")
                assertEquals(96, bg2NonZero, "boot f$f BG2 tile count")
                seenRange = true
            }

            if (f == DISPLAY_FRAME + 1) {
                val dumpIo = run.region("f%05d".format(f), "io")
                assertEquals(half(dumpIo, IO_BG2CNT), half(io, IO_BG2CNT), "boot f$f IO BG2CNT")
                assertEquals(half(dumpIo, IO_BLDCNT), half(io, IO_BLDCNT), "boot f$f IO BLDCNT")
                assertEquals(half(dumpIo, IO_BLDALPHA), half(io, IO_BLDALPHA), "boot f$f IO BLDALPHA")
            }

            if (f == CANCEL_FRAME) {
                assertEquals(songCancelHeader, se1Player.songHeader, "boot f$f played SONG_CANCEL")
                assertEquals(0, b.loop.bmSt.gameStateBits and (BM_FLAG_0 or BM_FLAG_1 or BM_FLAG_3))
                assertEquals(0, b.units.state(SOLDIER_1_ID), "boot f$f Soldier state restored")
                assertEquals(SOLDIER_1_ID, b.battleBmMap.unit[SOLDIER_1_Y, SOLDIER_1_X], "boot f$f Soldier on map")
                assertEquals(0, hw.mapBuffer(2).count { it.toInt() != 0 }, "boot f$f BG2 cleared")
                val handles = handlesField.get(b) as UnitSpriteHandles
                assertEquals(0, handles.getUnitSpriteHideFlag(SOLDIER_1_ID), "boot f$f Soldier sprite visible")
            }

            if (f == LAST_FRAME) {
                assertEquals(IDLE_POSITION, gotPhase.scrCur, "boot f$f back in PlayerPhase_MainIdle")
                assertEquals(SOLDIER_1_X, b.loop.bmSt.playerCursorX, "boot f$f cursor x kept")
                assertEquals(SOLDIER_1_Y, b.loop.bmSt.playerCursorY, "boot f$f cursor y kept")
                val dumpIo = run.region("f%05d".format(f), "io")
                assertEquals(half(dumpIo, IO_BLDCNT), half(io, IO_BLDCNT), "boot f$f restored IO BLDCNT")
                assertEquals(half(dumpIo, IO_BLDALPHA), half(io, IO_BLDALPHA), "boot f$f restored IO BLDALPHA")
                assertNull(
                    b.engine.procs.firstOrNull { it.script?.name == "sProcScr_MoveLimitView" },
                    "boot f$f MoveLimitView ended",
                )
                seenRestored = true
            }
        }

        assertTrue(seenRange && seenRestored, "seenRange=$seenRange seenRestored=$seenRestored")
        assertTrue(stubCodes.isEmpty(), "unexpected event stubs: $stubCodes")
    }

    private fun countMovement(map: BmMap): Int {
        var count = 0
        for (y in 0 until map.sizeY) {
            for (x in 0 until map.sizeX) {
                if (map.movement[y, x] < PlayerPhase.MAP_MOVEMENT_MAX) count++
            }
        }
        return count
    }

    private fun countRange(map: BmMap): Int {
        var count = 0
        for (y in 0 until map.sizeY) {
            for (x in 0 until map.sizeX) {
                if (map.range[y, x] != 0) count++
            }
        }
        return count
    }

    private fun half(b: ByteArray, at: Int): Int =
        (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

    private fun word(b: ByteArray, at: Int): Int =
        half(b, at) or (half(b, at + 2) shl 16)

    private fun copyTilemap(ewram: ByteArray, address: Int, out: ShortArray) {
        for (k in 0 until 0x400) out[k] = half(ewram, address - EWRAM + 2 * k).toShort()
    }

    private fun compareTilemap(ewram: ByteArray, address: Int, got: ShortArray, at: String) {
        for (k in 0 until 0x400) {
            assertEquals(half(ewram, address - EWRAM + 2 * k), got[k].toInt() and 0xFFFF, "$at[$k]")
        }
    }

    private fun unitIdAt(units: UnitTable, address: Int): Int {
        if (address == 0) return 0
        return units.bytes[address - UnitTable.BLUE_ADDRESS + 0x0B].toInt() and 0xFF
    }

    private fun readActionData(d: MemDump, active: fe8.game.bm.ActiveUnit) {
        active.action.subjectIndex = d.byte(ACTION_DATA + 0x0C)
        active.action.targetIndex = d.byte(ACTION_DATA + 0x0D)
        active.action.xMove = d.byte(ACTION_DATA + 0x0E)
        active.action.yMove = d.byte(ACTION_DATA + 0x0F)
        active.action.moveCount = d.byte(ACTION_DATA + 0x10)
        active.action.unitActionType = d.byte(ACTION_DATA + 0x11)
    }

    private fun readPool(dump: MemDump, handle: Int, map: BmMap, pool: BmMap.Pool) {
        val first = dump.rowPointer(handle, -2)
        for (y in -2 until map.sizeY + 2) {
            for (x in 0 until map.sizeX + 2) {
                pool[y, x] = dump.byte(first + (y + 2) * (map.sizeX + 2) + x)
            }
        }
    }

    private class StaticSaveImage(private val image: ByteArray) : SaveStorage {
        override fun load(dest: ByteArray): Boolean {
            image.copyInto(dest)
            return true
        }

        override fun store(src: ByteArray) {}
    }

    private class MemDump(val ewram: ByteArray, val iwram: ByteArray) {
        fun byte(address: Int): Int =
            if (address >= IWRAM) {
                iwram[address - IWRAM].toInt() and 0xFF
            } else {
                ewram[address - EWRAM].toInt() and 0xFF
            }

        fun half(address: Int): Int = (byte(address) or (byte(address + 1) shl 8)).toShort().toInt()

        fun word(address: Int): Int =
            byte(address) or (byte(address + 1) shl 8) or
                (byte(address + 2) shl 16) or (byte(address + 3) shl 24)

        fun rowPointer(handle: Int, row: Int): Int = word(word(handle) + 4 * row)
    }

    private companion object {
        const val RUN_NAME = "ram_trace_prologue_enemy_range"
        const val SEED_FRAME = 1285
        const val A_FRAME = 1290
        const val DISPLAY_FRAME = 1291
        const val CANCEL_FRAME = 1325
        const val LAST_FRAME = 1365
        const val IDLE_FRAME = 1172
        const val IDLE_POSITION = 16

        const val SOLDIER_1_ID = 0x82
        const val SOLDIER_1_X = 8
        const val SOLDIER_1_Y = 6
        const val US_HIDDEN = 1 shl 0
        const val BM_FLAG_0 = 1 shl 0
        const val BM_FLAG_1 = 1 shl 1
        const val BM_FLAG_3 = 1 shl 3

        const val EWRAM = 0x02000000
        const val IWRAM = 0x03000000
        const val PALETTE = 0x020228A8
        const val BG2_BUFFER = 0x02023CA8
        const val BG3_BUFFER = 0x020244A8
        const val KEY_STATUS = 0x02024CC0
        const val BM_ST = 0x0202BCB0
        const val PLAY_ST = 0x0202BCF0
        const val GACTIVEUNIT = 0x03004E50
        const val GACTIVEUNIT_ID = 0x0202BE44
        const val GACTIVEUNIT_ORIGIN = 0x0202BE48
        const val ACTION_DATA = 0x0203A958
        const val GBM_MAP_UNIT = 0x0202E4D8
        const val GBM_MAP_TERRAIN = 0x0202E4DC
        const val GBM_MAP_MOVEMENT = 0x0202E4E0
        const val GBM_MAP_RANGE = 0x0202E4E4
        const val GBM_MAP_FOG = 0x0202E4E8
        const val STRAPS = 0x0203A614
        const val TRAP_POOL_SIZE = 0x200
        const val SMS_HANDLE_ARRAY = 0x0203A018
        const val SMS_HANDLE_SIZE = 12
        const val GSMS_HANDLE_IT = 0x0203A4C8
        const val LCD_BUFFER = 0x03003080
        const val GAME_CLOCK = 0x03000014
        const val SE1_PLAYER_ADDR = 0x03006690

        const val IO_BG2CNT = 0x0C
        const val IO_BLDCNT = 0x50
        const val IO_BLDALPHA = 0x52
    }
}
