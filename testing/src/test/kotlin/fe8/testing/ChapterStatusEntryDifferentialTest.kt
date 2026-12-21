package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BattleMapKind
import fe8.game.bm.BattleMapNodes
import fe8.game.bm.BmMap
import fe8.game.bm.BmMapRender
import fe8.game.bm.BmSt
import fe8.game.bm.CamMove
import fe8.game.bm.ChapterData
import fe8.game.bm.EntityBmMaps
import fe8.game.bm.MapMenu
import fe8.game.bm.MovementMap
import fe8.game.bm.PlaySt
import fe8.game.bm.PlayerPhase
import fe8.game.bm.UnitSprites
import fe8.game.bm.UnitTable
import fe8.game.chapterstatus.ChapterStatusProcState
import fe8.game.chapterstatus.ChapterStatusScreen
import fe8.game.text.Fe8Text
import fe8.game.ui.GreenText
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.HelpPromptSprState
import fe8.game.ui.Menu
import fe8.game.ui.UiHand
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gbafe.core.flags.FlagStore
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.proc.ProcScripts.end
import gbafe.render.BgHardware
import gbafe.render.ScreenFade
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextHost
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-6a` ([MapMenu.statusCommand], [ChapterStatusScreen],
 * [ChapterStatusProcState]) against `ram_trace_prologue_status` (`f1248..1305` and
 * `f1850..1910`):
 * - `MapMenu_StatusCommand` & `StartChapterStatusScreen`: `A`/`DOWN`/`A` from map idle through
 *   `gMapMenuDef`, `ProcScr_FadeToBlack`, and `BMapDispSuspend` to `ChapterStatus_Init`
 *   (`f1270..1277` and `f1875..1882`).
 * - `GetEnemyBossUnit`, `CountEnemyBossUnits`, `CountUnitsByFaction`: Prologue counts (`2`, `3`,
 *   `1` boss) and O'Neill (`0x81`, `0x0202CFBC`).
 * - `ChapterStatus_Init`: `ChapterStatusProc` fields, `LCDControlBuffer` (`BG3CNT = 0x0F0A`,
 *   offsets, `WIN0`, `WININ`/`WINOUT`, `DISPCNT = 0x2000`), palettes, `BG0..2` tilemaps, VRAM
 *   regions, and child procs (`gProcScr_HelpPromptSpr`, mural, `ProcScr_StatusScreenSpriteDraw`).
 * - `ChapterStatus_SetupFont`: `Pal_Text` in OBJ bank `0x1A` and `gStatusScreenSt.font` / `th`.
 * - `ChapterStatus_ShowAllLayers`: `DISPCNT = 0x2000 -> 0x3F00`.
 */
class ChapterStatusEntryDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private fun assumeInputs() {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        assumeTrue(romFile.isFile, "ROM not present (run tools/setup.sh)")
    }

    private class Harness(
        val run: ReferenceData.Run,
        romBytes: ByteArray,
    ) {
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine()
        val hardware = BgHardware()
        val keys = KeyStatus()
        val sprites = SpriteLayers()
        val playSt = PlaySt()
        val bmSt = BmSt()
        val units = UnitTable(rom)
        val chapterData = ChapterData(rom)
        val map = BmMap(rom, chapterData, bmSt)
        val camMove = CamMove(engine, bmSt)
        val fade = ScreenFade(engine, hardware.lcd)
        val hand = UiHand(rom, sprites)
        val unitSprites = UnitSprites(rom, hardware, bmSt)
        val helpPromptSprite = HelpPromptSprite(engine, sprites, hardware, rom)
        val muralScript = ProcScript("ProcScr_SlidingWallBg", listOf(block()))
        val spriteDrawScript = ProcScript("ProcScr_StatusScreenSpriteDraw", listOf(block()))

        var clock = 0
        var lock = 0
        var suspendCalls = 0
        var statusReturn = -1
        var statusCmdCalls = 0
        var startScreenParents = mutableListOf<Proc?>()

        private val textHost = object : TextHost {
            override fun language(): Int = 1

            override fun applyTextPalette(talk: Boolean, palid: Int) {
                val palAddr = PAL_TEXT + if (talk) 0x20 else 0
                val base = palid * 16
                for (i in 0 until 16) {
                    hardware.palette[base + i] = rom.u16(palAddr + 2 * i).toShort()
                }
                hardware.palette[base] = 0
                hardware.enablePaletteSync()
            }

            override fun readVram32(addr: Int): Int {
                val offset = addr - VRAM_BASE
                return (hardware.vram[offset].toInt() and 0xFF) or
                    ((hardware.vram[offset + 1].toInt() and 0xFF) shl 8) or
                    ((hardware.vram[offset + 2].toInt() and 0xFF) shl 16) or
                    ((hardware.vram[offset + 3].toInt() and 0xFF) shl 24)
            }

            override fun writeVram32(addr: Int, value: Int) {
                val offset = addr - VRAM_BASE
                for (k in 0..3) {
                    hardware.vram[offset + k] = (value shr (8 * k)).toByte()
                }
            }

            override fun clearVram(dest: Int, byteCount: Int) {
                hardware.vram.fill(0, dest - VRAM_BASE, dest - VRAM_BASE + byteCount)
            }
        }

        val text = TextSystem(romBytes, textHost, Fe8Text.CONFIG)
        val greenText = GreenText(engine, rom, hardware) { clock }
        val messages: MsgStrings
        val phase: PlayerPhase
        val menu: Menu
        val mapMenu: MapMenu
        val chapterStatus: ChapterStatusScreen

        init {
            val root = u32(romBytes, 0x0815D488 - ROM_BASE) - ROM_BASE
            messages = MsgStrings(
                romBytes,
                MsgHuffman(romBytes, 0x0815A72C - ROM_BASE, root),
                0x0815D48C - ROM_BASE,
            )
            phase = PlayerPhase(
                engine,
                bmSt,
                playSt,
                map,
                units,
                camMove,
                EntityBmMaps(map, units, playSt),
                BmMapRender(bmSt, map, hardware),
                keys,
                { false },
                movementMap = MovementMap(rom, map, units, playSt),
            )
            menu = Menu(
                engine,
                rom,
                hardware,
                text,
                messages,
                keys,
                hand,
                greenText,
                camMove.script,
            )
            menu.hooks.lockGame = { lock++ }
            menu.hooks.unlockGame = { lock-- }
            menu.hooks.gameClock = fe8.game.scene.IntSupplier { clock }

            val unusedFlags = object : FlagStore {
                override fun checkFlag(id: Int) = error("no flag read in story status menu")
                override fun setFlag(id: Int) = error("not used")
                override fun clearFlag(id: Int) = error("not used")
            }
            mapMenu = MapMenu(engine, rom, playSt, unusedFlags, hardware, text, messages) {
                phase.script
            }
            mapMenu.hooks.battleMapKind = {
                BattleMapKind.getBattleMapKind(playSt.chapterIndex, NoNodes)
            }
            mapMenu.hooks.isGuideLocked = { false }
            mapMenu.hooks.guideTextShowGreenOrNormal = { true }

            unitSprites.gameClock = { clock }

            chapterStatus = ChapterStatusScreen(
                engine = engine,
                rom = rom,
                hardware = hardware,
                playSt = playSt,
                units = units,
                text = text,
                fade = fade,
                helpPromptSprite = helpPromptSprite,
                unitSprites = unitSprites,
                battleMapNodes = NoNodes,
            )
            chapterStatus.hooks.lockGame = {
                lock++
                bmSt.lock = (bmSt.lock + 1) and 0xFF
            }
            chapterStatus.hooks.unlockGame = {
                lock--
                bmSt.lock = (bmSt.lock - 1) and 0xFF
            }
            chapterStatus.hooks.bMapDispSuspend = {
                suspendCalls++
                bmSt.gameGfxSemaphore++
                hardware.palette[0] = 0
                hardware.enablePaletteSync()
                engine.blockEachMarked(2)
            }
            chapterStatus.hooks.startMuralBackground = { parent, vramOffset, pal ->
                val dst = if (vramOffset == 0) hardware.tileDataOffset(3) else vramOffset
                rom.decompressInto(IMG_COMM_GAME_BG_SCREEN, hardware.vram, dst)
                val tileRef = (((dst - hardware.tileDataOffset(3)) / 0x20) and 0xFFF) + (pal shl 12)
                val tm = hardware.mapBuffer(3)
                for (i in 0 until 0x280) {
                    tm[i] = (i + tileRef).toShort()
                }
                engine.start(muralScript, parent)
            }
            chapterStatus.hooks.statusScreenSpriteDrawScript = { spriteDrawScript }

            mapMenu.hooks.startChapterStatusScreen = { parent ->
                startScreenParents.add(parent)
                chapterStatus.startChapterStatusScreen(parent)
            }
            mapMenu.install(menu, rom)
            val realStatus = menu.callbacks.getValue(MapMenu.STATUS_COMMAND)
            menu.callbacks[MapMenu.STATUS_COMMAND] = Menu.MenuFunc { m, item, d, n ->
                statusCmdCalls++
                realStatus.invoke(m, item, d, n).also { statusReturn = it }
            }
        }

        fun seedFrom(ewram: ByteArray, iwram: ByteArray, vram: ByteArray? = null) {
            playSt.decode(ewram, PLAY_ST - EWRAM)
            bmSt.decode(ewram, BM_ST - EWRAM)
            lock = bmSt.lock
            map.initChapterMap(playSt.chapterIndex)
            units.loadFrom(ewram)
            readPool(ewram, iwram, GBM_MAP_TERRAIN, map.terrain)
            readPool(ewram, iwram, GBM_MAP_UNIT, map.unit)
            for (bg in 0..3) {
                val at = BG0_BUFFER - EWRAM + bg * 0x800
                val buf = hardware.mapBuffer(bg)
                for (i in buf.indices) {
                    buf[i] = u16(ewram, at + 2 * i).toShort()
                }
            }
            for (i in 0 until 0x200) {
                hardware.palette[i] = u16(ewram, PALETTE_BUFFER - EWRAM + 2 * i).toShort()
            }
            hardware.lcd.readFrom(iwram, LCD_BUFFER - IWRAM)
            keys.readFrom(ewram, KEY_STATUS - EWRAM)
            clock = u32(iwram, CLOCK - IWRAM)
            hand.prevX = u16(ewram, HAND_PREV - EWRAM).toShort().toInt()
            hand.prevY = u16(ewram, HAND_PREV - EWRAM + 2).toShort().toInt()
            hand.prevClockFrame = u32(ewram, HAND_PREV - EWRAM + 4)
            if (vram != null) {
                vram.copyInto(hardware.vram)
            }
            text.initTextFont(null, 0x06001000, 0x80, 0)
            text.activeFont.chrCounter = u16(ewram, DEFAULT_FONT - EWRAM + 0x12)
        }

        private fun readPool(e: ByteArray, iw: ByteArray, handle: Int, pool: BmMap.Pool) {
            fun word(a: Int): Int =
                if (a >= IWRAM) u32(iw, a - IWRAM) else u32(e, a - EWRAM)
            fun byte(a: Int): Int = e[a - EWRAM].toInt() and 0xFF
            val first = word(word(handle) - 8)
            for (y in -2 until map.sizeY + 2) {
                for (x in 0 until map.sizeX + 2) {
                    pool[y, x] = byte(first + (y + 2) * (map.sizeX + 2) + x)
                }
            }
        }
    }

    @Test
    @VerifiesPort("MapMenu_StatusCommand", "StartChapterStatusScreen")
    fun `mapMenu statusCommand and startChapterStatusScreen match entry 1 and entry 2`() {
        assumeInputs()
        verifyMenuEntryWindow(
            seedFrame = 1248,
            seedFullDump = 1248,
            cmdFrame = 1270,
            initEntryFrame = 1277,
        )
        verifyMenuEntryWindow(
            seedFrame = 1850,
            seedFullDump = 1850,
            cmdFrame = 1875,
            initEntryFrame = 1882,
        )
    }

    private fun verifyMenuEntryWindow(
        seedFrame: Int,
        seedFullDump: Int,
        cmdFrame: Int,
        initEntryFrame: Int,
    ) {
        val h = Harness(ref.run(RUN), romFile.readBytes())
        val ewSeed = regionEwram(h.run, seedFrame)
        val iwSeed = regionIwram(h.run, seedFrame)
        val vrSeed = h.run.region("f%05d".format(seedFullDump), "vram")
        h.seedFrom(ewSeed, iwSeed, vrSeed)

        h.phase.hooks.unitSelectEnabled = true
        h.phase.hooks.endSideWindows = ProcFunc {}
        h.phase.hooks.startMapMenu = { x ->
            h.menu.startOrphanMenuAdjusted(Menu.MAP_MENU_DEF, x, 1, 0x17)
        }
        val phaseProc = h.engine.start(h.phase.script, 2)
        h.engine.goto(phaseProc, 9)
        h.engine.run(h.engine.root(2))

        // Step through initEntryFrame so fade, BMapDispSuspend, and ChapterStatus_Init settle.
        // -> FadeToBlack -> BMapDispSuspend independently of ChapterStatus_Init.
        for (f in (seedFrame + 1)..initEntryFrame) {
            h.keys.update(h.run.inputs[f - 1])
            h.clock++
            h.sprites.clear()
            h.engine.run(h.engine.root(1))
            if (h.lock == 0) h.engine.run(h.engine.root(2))
            h.engine.run(h.engine.root(3))
            if (f == cmdFrame + 5) {
                val rFade = regionIwram(h.run, f)
                assertEquals(0x10, h.hardware.lcd.blendY, "f$f BLDY after FadeToBlack")
                assertLcdMatches(h, rFade, "f$f")
            }
            if (f == initEntryFrame - 1) {
                val cs = h.engine.find(h.chapterStatus.script)
                assertNotNull(cs, "f$f gProcScr_ChapterStatusScreen active")
                assertEquals(3, cs!!.rootIndex, "PROC_TREE_3")
                assertEquals(0, (cs.state as ChapterStatusProcState).unk3f, "unk_3f = 0")
                assertEquals(3, cs.scrCur, "WaitForFade broke, ready for BMapDispSuspend")
                assertEquals(0, h.suspendCalls, "f$f BMapDispSuspend not called yet")
            }
        }

        assertEquals(1, h.statusCmdCalls, "f$cmdFrame MapMenu_StatusCommand call count")
        assertEquals(0x17, h.statusReturn, "f$cmdFrame MapMenu_StatusCommand return")
        assertEquals(
            listOf<Proc?>(null),
            h.startScreenParents,
            "f$cmdFrame StartChapterStatusScreen parent",
        )
        assertEquals(1, h.suspendCalls, "f$initEntryFrame BMapDispSuspend count")

        val idx = if (cmdFrame == 1270) 1 else 2
        val ewInitEntry = h.run.region("call_ChapterStatus_Init_${idx}_entry", "ewram")
        assertEquals(
            u8(ewInitEntry, BM_ST - EWRAM + 0x02),
            h.bmSt.gameGfxSemaphore,
            "f$initEntryFrame gameGfxSemaphore",
        )
        assertEquals(
            u8(ewInitEntry, BM_ST - EWRAM + 0x01),
            h.bmSt.lock,
            "f$initEntryFrame gBmSt.lock",
        )
    }

    @Test
    @VerifiesPort("GetEnemyBossUnit", "CountEnemyBossUnits", "CountUnitsByFaction")
    fun `faction counts and enemy boss match call_ChapterStatus_Init_1 and _2`() {
        assumeInputs()
        val romBytes = romFile.readBytes()
        for (idx in 1..2) {
            val h = Harness(ref.run(RUN), romBytes)
            val ewEntry = h.run.region("call_ChapterStatus_Init_${idx}_entry", "ewram")
            val iwEntry = h.run.region("call_ChapterStatus_Init_${idx}_entry", "iwram")
            val ewExit = h.run.region("call_ChapterStatus_Init_${idx}_exit", "ewram")
            val procAddr = procAddressFromCalls(h.run, "call_ChapterStatus_Init_${idx}_entry")
            val procOff = procAddr - EWRAM

            h.seedFrom(ewEntry, iwEntry)

            val blueCount = h.chapterStatus.countUnitsByFaction(ChapterStatusScreen.FACTION_BLUE)
            val redCount = h.chapterStatus.countUnitsByFaction(ChapterStatusScreen.FACTION_RED)
            val bossCount = h.chapterStatus.countEnemyBossUnits()
            val bossId = h.chapterStatus.getEnemyBossUnit()

            assertEquals(2, blueCount, "entry $idx FACTION_BLUE count")
            assertEquals(3, redCount, "entry $idx FACTION_RED count")
            assertEquals(1, bossCount, "entry $idx boss count")
            assertEquals(0x81, bossId, "entry $idx boss unit ID (O'Neill)")
            assertEquals(u8(ewExit, procOff + CS_NUM_ALLY), blueCount, "entry $idx CS_NUM_ALLY")
            assertEquals(u8(ewExit, procOff + CS_NUM_ENEMY), redCount, "entry $idx CS_NUM_ENEMY")
            assertEquals(
                u32(ewExit, procOff + CS_UNIT_1),
                UnitTable.BLUE_ADDRESS + h.units.unitOffset(bossId),
                "entry $idx CS_UNIT_1 address",
            )
        }
    }

    @Test
    @VerifiesPort("ChapterStatus_Init")
    fun `chapterStatusInit matches state, LCD, palettes, tilemaps, VRAM, and child procs`() {
        assumeInputs()
        verifyInitCase(idx = 1, priorFullFrame = 1265, settledFullFrame = 1305)
        verifyInitCase(idx = 2, priorFullFrame = 1850, settledFullFrame = 1910)
    }

    private fun verifyInitCase(idx: Int, priorFullFrame: Int, settledFullFrame: Int) {
        val h = Harness(ref.run(RUN), romFile.readBytes())
        val ewEntry = h.run.region("call_ChapterStatus_Init_${idx}_entry", "ewram")
        val iwEntry = h.run.region("call_ChapterStatus_Init_${idx}_entry", "iwram")
        val ewExit = h.run.region("call_ChapterStatus_DrawText_${idx}_entry", "ewram")
        val iwPostInit = h.run.region("call_ChapterStatus_DrawText_${idx}_entry", "iwram")
        val vrPrior = h.run.region("f%05d".format(priorFullFrame), "vram")
        val ewSettled = h.run.region("f%05d".format(settledFullFrame), "ewram")
        val vrSettled = h.run.region("f%05d".format(settledFullFrame), "vram")

        val procAddr = procAddressFromCalls(h.run, "call_ChapterStatus_Init_${idx}_entry")
        val procOff = procAddr - EWRAM

        h.seedFrom(ewEntry, iwEntry, vrPrior)
        h.hardware.modifiedBgs = 0
        h.hardware.modifiedPalette = false

        val proc = h.engine.start(h.chapterStatus.script, 3)
        val state = proc.state as ChapterStatusProcState
        // Dirty fields initialized by ChapterStatus_Init to verify each write.
        state.unk3c = 0x1234
        state.helpTextActive = true
        state.focusUnitOnExit = true
        state.unk2d = 7
        state.unitIndex = 1
        state.timer = 99
        state.restoreStateOnExit = true
        state.unk3f = u8(ewEntry, procOff + CS_FROM_PREP)

        h.chapterStatus.init(proc)

        // ChapterStatusProc fields match call_ChapterStatus_Init_N_exit.
        assertEquals(u8(ewExit, procOff + CS_RESTORE_STATE) != 0, state.restoreStateOnExit)
        assertEquals(u8(ewExit, procOff + CS_FOCUS_ON_EXIT) != 0, state.focusUnitOnExit)
        assertEquals(u8(ewExit, procOff + CS_TIMES_COMPLETED), state.timesCompleted)
        assertEquals(u8(ewExit, procOff + CS_UNK_2D), state.unk2d)
        assertEquals(u8(ewExit, procOff + CS_UNIT_INDEX), state.unitIndex)
        assertEquals(u8(ewExit, procOff + CS_NUM_ALLY), state.numAllyUnits)
        assertEquals(u8(ewExit, procOff + CS_NUM_ENEMY), state.numEnemyUnits)
        assertEquals(
            u32(ewExit, procOff + CS_UNIT_0),
            UnitTable.BLUE_ADDRESS + h.units.unitOffset(state.units[0]),
        )
        assertEquals(
            u32(ewExit, procOff + CS_UNIT_1),
            UnitTable.BLUE_ADDRESS + h.units.unitOffset(state.units[1]),
        )
        assertEquals(u16(ewExit, procOff + CS_UNK_3C), state.unk3c)
        assertEquals(u8(ewExit, procOff + CS_HELP_ACTIVE) != 0, state.helpTextActive)
        assertEquals(u8(ewExit, procOff + CS_FROM_PREP), state.unk3f)
        assertEquals(u8(ewExit, procOff + CS_TIMER), state.timer)

        // Sync flags & LCDControlBuffer (including BG3CNT = 0x0F0A and DISPCNT = 0x2000).
        assertTrue((h.hardware.modifiedBgs and 0xF) == 0xF, "all 4 BGs marked for sync")
        assertTrue(h.hardware.modifiedPalette, "palette marked for sync")
        assertEquals(0x0F0A, h.hardware.lcd.bgCnt[3], "BG3CNT priority = 2 (0x0F0A)")
        assertLcdMatches(h, iwPostInit, "init $idx")

        // BG0 & BG1 cleared; BG2 matches Tsa_ChapterStatusUi at exit and settled full dump.
        for (bg in 0..1) {
            assertTrue(h.hardware.mapBuffer(bg).all { it.toInt() == 0 }, "BG$bg cleared")
        }
        val bg2Off = BG0_BUFFER - EWRAM + 2 * 0x800
        val expectedBg2Exit = (0 until 0x400).map { u16(ewExit, bg2Off + it * 2) }
        val actualBg2 = h.hardware.mapBuffer(2).map { it.toInt() and 0xFFFF }
        assertEquals(expectedBg2Exit, actualBg2, "init $idx BG2 vs exit")
        val expectedBg2Settled = (0 until 0x400).map { u16(ewSettled, bg2Off + it * 2) }
        assertEquals(expectedBg2Settled, actualBg2, "init $idx BG2 vs f$settledFullFrame")

        // Palettes: BG 1, 2..4, 14..15; OBJ 2 (18), 8..9 (24..25), 11..15 (27..31).
        for (bank in listOf(1, 2, 3, 4, 14, 15, 18, 24, 25, 27, 28, 29, 30, 31)) {
            for (c in 0 until 16) {
                val palIdx = bank * 16 + c
                assertEquals(
                    u16(ewExit, PALETTE_BUFFER - EWRAM + palIdx * 2),
                    h.hardware.palette[palIdx].toInt() and 0xFFFF,
                    "init $idx palette[$palIdx] (bank $bank)",
                )
            }
        }

        // Flush BG tilemaps and verify BG/OBJ VRAM tiles against settled full dump.
        h.hardware.flushBackgrounds()
        val vramRanges = listOf(
            0x0000 to 0x1000, // UiFrame
            0x5800 to 0x6000, // Img_08A2E5EC at BG_CHR_ADDR(0x2C0)
            0x7000 to 0x7800, // BG2 tilemap (Tsa_ChapterStatusUi)
            0x13000 to 0x13300, // Img_PlayStatusSprites at OBJ_CHR_ADDR(0x180)
            0x13300 to 0x135C0, // Img_ChapterStatusSelectorSprite at OBJ_CHR_ADDR(0x198)
        )
        for ((start, end) in vramRanges) {
            assertArrayEquals(
                vrSettled.copyOfRange(start, end),
                h.hardware.vram.copyOfRange(start, end),
                "init $idx VRAM 0x${start.toString(16)}..0x${end.toString(16)}",
            )
        }

        // Child procs started: gProcScr_HelpPromptSpr, mural, ProcScr_StatusScreenSpriteDraw.
        val helpPromptProc = h.engine.find(h.helpPromptSprite.script)
        assertNotNull(helpPromptProc, "init $idx started gProcScr_HelpPromptSpr")
        val promptState = helpPromptProc!!.state as HelpPromptSprState
        assertEquals(200, promptState.xDisplay)
        assertEquals(18, promptState.yDisplay)
        assertEquals(0x2000, promptState.tileref)
        assertNotNull(h.engine.find(h.muralScript), "init $idx started mural child proc")
        assertNotNull(h.engine.find(h.spriteDrawScript), "init $idx started StatusScreenSpriteDraw")
    }

    @Test
    @VerifiesPort("ChapterStatus_SetupFont")
    fun `chapterStatusSetupFont sets Pal_Text bank 0x1A and gStatusScreenSt font and th`() {
        assumeInputs()
        val romBytes = romFile.readBytes()
        for (idx in 1..2) {
            val h = Harness(ref.run(RUN), romBytes)
            val ewEntry = h.run.region("call_ChapterStatus_DrawText_${idx}_entry", "ewram")
            val iwEntry = h.run.region("call_ChapterStatus_DrawText_${idx}_entry", "iwram")
            val ewExit = h.run.region("call_ChapterStatus_DrawText_${idx}_exit", "ewram")

            h.seedFrom(ewEntry, iwEntry)
            h.hardware.modifiedPalette = false

            h.chapterStatus.setupFont()

            assertTrue(h.hardware.modifiedPalette, "setupFont $idx palette sync requested")
            for (c in 0 until 16) {
                val palIdx = 0x1A * 16 + c
                assertEquals(
                    u16(ewExit, PALETTE_BUFFER - EWRAM + palIdx * 2),
                    h.hardware.palette[palIdx].toInt() and 0xFFFF,
                    "setupFont $idx OBJ pal 0x1A[$c]",
                )
            }

            val stOff = G_STATUS_SCREEN_ST - EWRAM
            val font = h.chapterStatus.statusScreenSt.font
            assertEquals(u32(ewExit, stOff + 0x08), font.vramDest, "font.vramDest")
            assertEquals(u16(ewExit, stOff + 0x18), font.tileref, "font.tileref")
            assertEquals(u16(ewExit, stOff + 0x1A), font.chrCounter, "font.chrCounter")
            assertEquals(u16(ewExit, stOff + 0x1C), font.palid, "font.palid")
            assertEquals(u8(ewExit, stOff + 0x1E), font.lang, "font.lang")
            assertEquals(Fe8Text.CONFIG.glyphsSystem, font.glyphs, "font.glyphs system")

            val th = h.chapterStatus.statusScreenSt.th
            assertEquals(0, th.chrPosition)
            assertEquals(32, th.tileWidth)
            assertEquals(0, th.dbId)
            assertFalse(th.dbEnabled)
            assertFalse(th.isPrinting)
            assertEquals(0, th.x)
            assertEquals(0, th.colorId)
            assertSame(h.text.defaultFont, h.text.activeFont, "default font restored")
        }
    }

    @Test
    @VerifiesPort("ChapterStatus_ShowAllLayers")
    fun `chapterStatusShowAllLayers sets DISPCNT BG0 to BG3 and OBJ on`() {
        assumeInputs()
        val romBytes = romFile.readBytes()
        for (idx in 1..2) {
            val h = Harness(ref.run(RUN), romBytes)
            val iwBefore = h.run.region("call_ChapterStatus_DrawText_${idx}_exit", "iwram")
            val iwAfter = h.run.region("call_StatusScreenSpriteDraw_Init_${idx}_entry", "iwram")

            h.hardware.lcd.readFrom(iwBefore, LCD_BUFFER - IWRAM)
            assertEquals(0x2000, h.hardware.lcd.dispcnt, "pre-ShowAllLayers DISPCNT")

            h.chapterStatus.showAllLayers()

            assertEquals(0x3F00, h.hardware.lcd.dispcnt, "post-ShowAllLayers DISPCNT")
            assertLcdMatches(h, iwAfter, "showAllLayers $idx")
        }
    }

    private fun assertLcdMatches(h: Harness, iwram: ByteArray, label: String) {
        val lcdOff = LCD_BUFFER - IWRAM
        val actual = h.hardware.lcd
        assertEquals(u16(iwram, lcdOff + 0x00), actual.dispcnt, "$label DISPCNT")
        for (bg in 0..3) {
            assertEquals(u16(iwram, lcdOff + 0x0C + 4 * bg), actual.bgCnt[bg], "$label BG${bg}CNT")
            assertEquals(
                u16(iwram, lcdOff + 0x1C + 4 * bg),
                actual.bgHofs[bg],
                "$label BG${bg}HOFS",
            )
            assertEquals(
                u16(iwram, lcdOff + 0x1E + 4 * bg),
                actual.bgVofs[bg],
                "$label BG${bg}VOFS",
            )
            assertEquals(u8(iwram, lcdOff + 0x2C + bg), actual.winH[bg], "$label winH[$bg]")
            assertEquals(u8(iwram, lcdOff + 0x30 + bg), actual.winV[bg], "$label winV[$bg]")
        }
        assertEquals(u32(iwram, lcdOff + 0x34), actual.wincnt, "$label WINCNT")
        assertEquals(u16(iwram, lcdOff + 0x3C), actual.bldcnt, "$label BLDCNT")
        assertEquals(u8(iwram, lcdOff + 0x44), actual.blendCoeffA, "$label blendCoeffA")
        assertEquals(u8(iwram, lcdOff + 0x45), actual.blendCoeffB, "$label blendCoeffB")
        assertEquals(u8(iwram, lcdOff + 0x46), actual.blendY, "$label blendY")
    }

    private fun regionEwram(run: ReferenceData.Run, frame: Int): ByteArray =
        run.region(dumpKey(run, frame), "ewram")

    private fun regionIwram(run: ReferenceData.Run, frame: Int): ByteArray =
        run.region(dumpKey(run, frame), "iwram")

    private fun dumpKey(run: ReferenceData.Run, frame: Int): String {
        val full = "f%05d".format(frame)
        if (full in run.dumps) return full
        val ram = "r%05d".format(frame)
        if (ram in run.dumps) return ram
        error("no dump for frame $frame in $RUN")
    }

    private fun procAddressFromCalls(run: ReferenceData.Run, tag: String): Int {
        val callsFile = File(ref.root, "$RUN/calls.txt")
        val row = callsFile.readLines()
            .map { it.trim().split(Regex("\\s+")) }
            .first { it[0] == tag }
        return row[3].toInt(16)
    }

    private object NoNodes : BattleMapNodes {
        override fun chapterId(node: Int): Int = error("story chapter reads no node")
        override fun isCleared(node: Int): Boolean = error("story chapter reads no node")
        override fun encounters(node: Int): Int = error("story chapter reads no node")
        override fun placementFlag(node: Int): Int = error("story chapter reads no node")
    }

    private companion object {
        const val RUN = "ram_trace_prologue_status"
        const val EWRAM = 0x02000000
        const val IWRAM = 0x03000000
        const val VRAM_BASE = 0x06000000
        const val ROM_BASE = 0x08000000

        const val G_STATUS_SCREEN_ST = 0x02004BBC
        const val PALETTE_BUFFER = 0x020228A8
        const val BG0_BUFFER = 0x02022CA8
        const val KEY_STATUS = 0x02024CC0
        const val DEFAULT_FONT = 0x02028E58
        const val BM_ST = 0x0202BCB0
        const val PLAY_ST = 0x0202BCF0
        const val GBM_MAP_UNIT = 0x0202E4D8
        const val GBM_MAP_TERRAIN = 0x0202E4DC
        const val HAND_PREV = 0x0203DDE0
        const val LCD_BUFFER = 0x03003080
        const val CLOCK = 0x03000014

        const val PAL_TEXT = 0x0859EF00
        const val IMG_COMM_GAME_BG_SCREEN = 0x08B12DB4

        const val CS_RESTORE_STATE = 0x29
        const val CS_FOCUS_ON_EXIT = 0x2A
        const val CS_TIMES_COMPLETED = 0x2B
        const val CS_UNK_2D = 0x2D
        const val CS_UNIT_INDEX = 0x2E
        const val CS_NUM_ALLY = 0x30
        const val CS_NUM_ENEMY = 0x31
        const val CS_UNIT_0 = 0x34
        const val CS_UNIT_1 = 0x38
        const val CS_UNK_3C = 0x3C
        const val CS_HELP_ACTIVE = 0x3E
        const val CS_FROM_PREP = 0x3F
        const val CS_TIMER = 0x40

        fun u8(b: ByteArray, o: Int) = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int) = u8(b, o) or (u8(b, o + 1) shl 8)
        fun u32(b: ByteArray, o: Int) = u16(b, o) or (u16(b, o + 2) shl 16)
    }
}
