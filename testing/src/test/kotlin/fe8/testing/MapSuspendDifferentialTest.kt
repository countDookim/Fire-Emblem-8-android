package fe8.testing

import fe8.game.GameControl
import fe8.game.RomView
import fe8.game.SoundWrapper
import fe8.game.bm.ActionData
import fe8.game.bm.BMapMain
import fe8.game.bm.BattleMapKind
import fe8.game.bm.BattleMapNodes
import fe8.game.bm.BattleMapStart
import fe8.game.bm.BmDifficulty
import fe8.game.bm.BmMap
import fe8.game.bm.BmMapRender
import fe8.game.bm.BmSt
import fe8.game.bm.CamMove
import fe8.game.bm.ChapterData
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.EntityBmMaps
import fe8.game.bm.MapMenu
import fe8.game.bm.MovementMap
import fe8.game.bm.PlaySt
import fe8.game.bm.PlayerPhase
import fe8.game.bm.UnitTable
import fe8.game.event.EventAsmCall
import fe8.game.event.EventBgm
import fe8.game.event.EventConst
import fe8.game.event.EventEngine
import fe8.game.event.EventEngineHooks
import fe8.game.event.EventEngineProc
import fe8.game.event.EventFade
import fe8.game.event.EventMoveToChapter
import fe8.game.event.EventScrCore
import fe8.game.event.EventState
import fe8.game.event.EventText
import fe8.game.event.EventTextHost
import fe8.game.event.ScriptMemory
import fe8.game.event.writeSuspendPlayerIdle
import fe8.game.flags.Fe8EventFlags
import fe8.game.save.BmSaveGmap
import fe8.game.save.BmSaveLib
import fe8.game.save.BmSuspendSave
import fe8.game.save.Fe8SramLayout as L
import fe8.game.save.Fe8SuspendLayout as S
import fe8.game.save.SuspendRam
import fe8.game.scene.IntSupplier
import fe8.game.text.Fe8Text
import fe8.game.ui.GreenText
import fe8.game.ui.Menu
import fe8.game.ui.MenuOverrides
import fe8.game.ui.UiHand
import fe8.game.worldmap.GmData
import gba.core.VerifiesPort
import gba.core.sram.CartSram
import gba.testkit.ReferenceData
import gba.testkit.WatchTrace
import gbafe.core.flags.FlagStore
import gbafe.core.rng.RngService
import gbafe.core.time.GameClock
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.proc.ProcScripts.end
import gbafe.render.BgHardware
import gbafe.render.LcdControl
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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification of `IS-4b` (Map Suspend command, event prompt opcodes, and map
 * teardown) against `ram_trace_prologue_suspend` (`IS-suspend-cap`):
 * - `f1249..1296` & `f1465..1488` (Cancel): `MapMenu_SuspendCommand` (`0x17`), `sub_80B5D3C`,
 *   `CallSuspendPromptEvent` (`EventScr_SuspendPrompt` `0x085920B8`, `EV_EXEC_CUTSCENE`),
 *   `Event10_ModifyEvBit(4)` (`evStateBits = 0x0032`), `IfNoSelectedGoto(0)` Cancel jump, `REMA`,
 *   `EVBIT_T(7)`, `ENDA`, and map-idle restoration with SRAM untouched (`s01248 == s01488`).
 * - `f1734..1739` (Confirm suspend write & `EvtTextShow2`): `WriteSuspendPlayerIdle`
 *   (`gActionData.suspendPointType = 0`, `WriteSuspendSave(3)` matching `s01739` and the 528-byte
 *   diff from `s01734`), and `EvtTextShow2(0x8ff)` with `EV_STATE_0020` (`TALK_FLAG_NOSKIP`).
 * - `f2014..2017` (`MUSCMID(0x7fff)`): `Event13_BgmFadeIn` subcode 4 -> `Sound_FadeOutBGM(4)` and
 *   `EVC_ADVANCE_YIELD`, followed by `FADI(4)`.
 * - `f2081..2082` (`MNTS(0)`): `Event2A_MoveToChapter` `EVSUBCMD_MNTS` -> `SetNextGameActionId(0)`,
 *   `EV_STATE_CHANGEGM | EV_STATE_CHANGECH`, `DeleteAll6CWaitMusicRelated()`, `Sound_FadeOutBGM(4)`.
 * - `f2096..2099` (Map teardown & return to title): `EventEngine.onEnd` (`EV_STATE_CHANGEGM`) ->
 *   `EndBMapMain` (`PROC_MARK_DISP` procs ended, `GameControl.lockCnt` `1 -> 0`, `gProc_BMapMain`
 *   and `gProcScr_PlayerPhase` ended) and `GameControl.postChapterSwitch` -> `gProcScr_TitleScreen`.
 */
class MapSuspendDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private fun openTrace(): Pair<ReferenceData.Run, ByteArray> {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        assumeTrue(romFile.isFile, "ROM not present (run tools/setup.sh)")
        val run = ref.run(RUN)
        assumeTrue(run.hasWatch("procs"), "$RUN has no procs watch")
        assumeTrue(run.hasWatch("evglobals"), "$RUN has no evglobals watch")
        assumeTrue(run.hasSram, "$RUN has no SRAM dumps")
        return run to romFile.readBytes()
    }

    @Test
    @VerifiesPort(
        "MapMenu_SuspendCommand",
        "sub_80B5D3C",
        "CallSuspendPromptEvent",
        "Event10_ModifyEvBit",
    )
    fun `map menu Suspend dispatches prompt event, sets evStateBits 0x0032, and cancel restores idle`() {
        val (run, romBytes) = openTrace()
        val procsTrace = run.watch("procs")
        val globalsTrace = run.watch("evglobals")
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine().also { it.init() }
        val hw = BgHardware()
        val vramHost = SuspendMenuVramHost()
        val text = TextSystem(romBytes, vramHost, Fe8Text.CONFIG)
        val keys = KeyStatus()
        val sprites = SpriteLayers()
        var clock = 0
        var lock = 0
        val hand = UiHand(rom, sprites)
        val greenText = GreenText(engine, rom, hw) { clock }
        val playSt = PlaySt()
        val bm = BmSt()
        val units = UnitTable(rom)
        val map = BmMap(rom, ChapterData(rom), bm)
        val camMove = CamMove(engine, bm)
        val root = u32(romBytes, 0x0815D488 - ROM_BASE) - ROM_BASE
        val messages = MsgStrings(
            romBytes, MsgHuffman(romBytes, 0x0815A72C - ROM_BASE, root), 0x0815D48C - ROM_BASE,
        )

        val phase = PlayerPhase(
            engine, bm, playSt, map, units, camMove, EntityBmMaps(map, units, playSt),
            BmMapRender(bm, map, hw), keys, { false },
            movementMap = MovementMap(rom, map, units, playSt),
        )
        val sounds = ArrayList<Int>()
        val menu = Menu(engine, rom, hw, text, messages, keys, hand, greenText, camMove.script)
        menu.hooks.lockGame = { lock++ }
        menu.hooks.unlockGame = { lock-- }
        menu.hooks.playSoundEffect = { sounds.add(it) }
        menu.hooks.gameClock = IntSupplier { clock }

        val unusedFlags = object : FlagStore {
            override fun checkFlag(id: Int): Boolean = error("no flag read on story map")
            override fun setFlag(id: Int): Unit = error("not used")
            override fun clearFlag(id: Int): Unit = error("not used")
        }
        val mapMenu = MapMenu(engine, rom, playSt, unusedFlags, hw, text, messages) {
            phase.script
        }
        val words = scriptWords(romBytes)
        val eventState = EventState()
        val eventFlags = Fe8EventFlags.create()
        val eventEngine = EventEngine(
            engine, eventState, words,
            object : EventEngineHooks {
                override fun lockGame() {
                    lock++
                }
                override fun resumeGameplay() {
                    lock--
                }
                override fun freezeMenu() {
                    menu.freezeMenu()
                }
                override fun chapterIndex(): Int = playSt.chapterIndex
            },
        )
        EventScrCore(
            eventState, words, flags = eventFlags, rng = RngService(), playSt = playSt, keys = keys,
        ).registerAll(eventEngine)
        var textTypeStartCalls = 0
        eventEngine.register(0x1A) { proc ->
            textTypeStartCalls++
            proc.activeTextType = words.u16(proc.pEventCurrent) and 0xF
            EventConst.EVC_ADVANCE_YIELD
        }

        // Seed f1248 before opening the map menu on f1250.
        val ew1248 = run.region("f01248", "ewram")
        val iw1248 = run.region("f01248", "iwram")
        playSt.decode(ew1248, GPLAYST - EWRAM)
        bm.decode(ew1248, GBMST - EWRAM)
        map.initChapterMap(playSt.chapterIndex)
        units.loadFrom(ew1248)
        readPool(ew1248, iw1248, GBM_MAP_TERRAIN, map.terrain)
        readPool(ew1248, iw1248, GBM_MAP_UNIT, map.unit)
        for (bg in 0..1) {
            val at = (if (bg == 0) BG0_BUFFER else BG1_BUFFER) - EWRAM
            for (i in 0 until 0x400) hw.mapBuffer(bg)[i] = u16(ew1248, at + 2 * i).toShort()
        }
        for (i in 0 until 0x200) {
            hw.palette[i] = u16(ew1248, PALETTE_BUFFER - EWRAM + 2 * i).toShort()
        }
        hw.lcd.readFrom(iw1248, LCD_BUFFER - IWRAM)
        keys.readFrom(ew1248, KEY_STATUS - EWRAM)
        hand.prevX = s16(ew1248, HAND_PREV - EWRAM)
        hand.prevY = s16(ew1248, HAND_PREV - EWRAM + 2)
        hand.prevClockFrame = u32(ew1248, HAND_PREV - EWRAM + 4)
        System.arraycopy(run.region("f01248", "vram"), 0, vramHost.vram, 0, 0x18000)
        text.initTextFont(null, 0x06001000, 0x80, 0)
        text.activeFont.chrCounter = u16(ew1248, DEFAULT_FONT - EWRAM + 0x12)

        val dump1250 = ProcArrayDump.ofEwram(run.region("r01250", "ewram"), names)
        val menu1250 = dump1250.find(MENU_SCRIPT)!!
        val shown = HashMap<Int, ProcArrayDump.Proc>()
        for (i in 0 until menu1250.u8(0x60)) {
            val item = dump1250.Proc(procSlot(menu1250.u32(0x34 + 4 * i)))
            shown[item.u8(0x3C)] = item
        }
        mapMenu.hooks.battleMapKind = { BattleMapKind.getBattleMapKind(playSt.chapterIndex, NoNodes) }
        mapMenu.hooks.isGuideLocked = { !shown.containsKey(GUIDE_ITEM_NUMBER) }
        mapMenu.hooks.guideTextShowGreenOrNormal = {
            shown.getValue(GUIDE_ITEM_NUMBER).u8(0x34 + 3) != 4
        }
        var sub80B5D3CCalls = 0
        mapMenu.hooks.callSuspendPromptEvent = {
            sub80B5D3CCalls++
            eventEngine.callSuspendPromptEvent()
        }
        mapMenu.install(menu, rom)
        var suspendReturn = -1
        val realSuspend = menu.callbacks.getValue(MapMenu.SUSPEND_COMMAND)
        menu.callbacks[MapMenu.SUSPEND_COMMAND] = Menu.MenuFunc { m, item, d, n ->
            realSuspend.invoke(m, item, d, n).also { suspendReturn = it }
        }
        phase.hooks.unitSelectEnabled = true
        phase.hooks.startMapMenu = { x ->
            menu.startOrphanMenuAdjusted(Menu.MAP_MENU_DEF, x, 1, 0x17)
        }
        val phaseProc = engine.start(phase.script, 2)
        engine.goto(phaseProc, 9)
        engine.run(engine.root(2))

        // Step frames 1249..1296 with real inputs: A (1250) opens map menu, UP x2 (1270, 1280)
        // selects Suspend (slot 4), A (1295) invokes MapMenu_SuspendCommand -> sub_80B5D3C ->
        // CallSuspendPromptEvent, and f1296 runs Event10_ModifyEvBit(4) + TEXTSTART.
        clock = u32(iw1248, CLOCK - IWRAM)
        for (f in 1249..1296) {
            keys.update(run.inputs[f - 1])
            clock++
            sprites.clear()
            engine.run(engine.root(1))
            if (lock == 0) engine.run(engine.root(2))
            engine.run(engine.root(3))
            if (f == 1295) {
                assertEquals(1, sub80B5D3CCalls, "f1295 MapMenu_SuspendCommand called sub_80B5D3C")
                assertEquals(0x17, suspendReturn, "f1295 MapMenu_SuspendCommand return")
                assertNull(engine.find(menu.menuScript), "f1295 menu ended")
                val ev1295 = dumpEv(procsTrace, 1295, names)
                val evProc = eventEngine.findStd()!!.state as EventEngineProc
                assertEquals(ev1295.u32(EV_P_START), evProc.pEventStart, "f1295 pEventStart")
                assertEquals(ev1295.u32(EV_P_CUR), evProc.pEventCurrent, "f1295 pEventCurrent")
                assertEquals(ev1295.u8(EV_EXEC_TYPE), evProc.execType, "f1295 execType")
                assertEquals(1, lock, "f1295 game locked by cutscene event")
            }
        }
        assertEquals(listOf(0x68, 0x66, 0x66, 0x6A), sounds, "open, cursor x2, suspend select")
        assertEquals(1, textTypeStartCalls, "f1296 TEXTSTART ran after EVBIT_MODIFY(4)")
        val ev1296Ref = dumpEv(procsTrace, 1296, names)
        val evState1296 = eventEngine.findStd()!!.state as EventEngineProc
        assertEquals(ev1296Ref.u32(EV_P_CUR), evState1296.pEventCurrent, "f1296 pEventCurrent")
        assertEquals(ev1296Ref.u16(EV_STATE_BITS), evState1296.evStateBits, "f1296 evStateBits")
        assertEquals(0x0032, evState1296.evStateBits, "EVBIT_MODIFY(4) -> EV_STATE_NOSKIP|0020|0002")
        assertEquals(ev1296Ref.u8(EV_ACTIVE_TEXT_TYPE), evState1296.activeTextType, "f1296 textType")

        // Cancel tail (f1467..1486): TalkChoice returned 0 -> Event1D_WaitForLockTalk stores 0 in
        // slot C -> SETVAL(7, 1) -> BNE jumps to LABEL(0) -> REMA -> EVBIT_T(7) -> ENDA.
        val r1467Ew = run.region("r01467", "ewram")
        val r1467Iw = run.region("r01467", "iwram")
        val cancelState = EventState().apply { load(r1467Iw, EventState.BASE_ADDRESS - IWRAM) }
        val cancelEvRef1467 = ProcArrayDump.ofEwram(r1467Ew, names).find("ProcScr_StdEventEngine")!!
        var cancelEndTalk = 0
        var cancelClearBubble = 0
        var cancelFadeFaces = 0
        var cancelUnlock = 0
        val cancelEngine = EventEngine(
            engine, cancelState, words,
            object : EventEngineHooks {
                override fun endEventTalk() {
                    cancelEndTalk++
                }
                override fun resumeGameplay() {
                    cancelUnlock++
                }
            },
        )
        EventScrCore(
            cancelState, words, flags = Fe8EventFlags.create(), rng = RngService(),
            playSt = PlaySt(), keys = keys,
        ).registerAll(cancelEngine)
        val waitScript = ProcScript("gUnknown_08591DE8", listOf(end()))
        EventText(
            cancelState, words,
            recordingTextHost(
                engine,
                talkChoiceResult = 0,
                faceExists = true,
                waitScript = waitScript,
                onEndTalk = { cancelEndTalk++ },
                onClearBubble = { cancelClearBubble++ },
                onFadeFaces = { proc ->
                    cancelFadeFaces++
                    engine.startBlocking(waitScript, proc.proc!!)
                },
            ),
        ).registerOn(cancelEngine)
        val cancelProc = seedEventEngineProc(cancelEngine, cancelEvRef1467)
        // r01467 is just before Talk finishes at f1468 (Event1D_WaitForLockTalk advances
        // 0x85920C4 -> 0x85920C8 at f1468->1469), then f1469->1470 runs SETVAL(7,1), BNE -> REMA.
        cancelEngine.onUpdate(cancelProc)
        cancelEngine.onUpdate(cancelProc)
        val ev1470Ref = dumpEv(procsTrace, 1470, names)
        assertEquals(0, cancelState.slots[0xC], "cancel slot C = 0")
        assertEquals(1, cancelState.slots[7], "cancel slot 7 = 1")
        assertEquals(ev1470Ref.u32(EV_P_CUR), cancelProc.pEventCurrent, "f1470 BNE -> REMA yielded")
        assertEquals(ev1470Ref.u16(EV_STATE_BITS), cancelProc.evStateBits, "f1470 evStateBits")
        assertEquals(1, cancelFadeFaces, "REMA starts face fade witness")
        assertTrue(cancelClearBubble >= 1, "REMA cleared talk bubble")
        // Unblock waitForFaces, then step through EVBIT_T(7) and ENDA -> EventScr_08592114 -> end.
        engine.endEach(waitScript)
        engine.run(engine.root(3))
        val ev1485Ref = dumpEv(procsTrace, 1485, names)
        assertEquals(ev1485Ref.u16(EV_STATE_BITS), cancelProc.evStateBits, "f1485 EVBIT_T(7) 0x00B2")
        assertEquals(ev1485Ref.u32(EV_P_CUR), cancelProc.pEventCurrent, "f1485 EventScr_08592114")
        assertEquals(
            globalsTrace.step(1485).copyOfRange(0x80, 0x80 + 14 * 4).toIntWords(),
            cancelState.slots.toList(),
            "f1485 event slots",
        )
        engine.run(engine.root(3)) // yield() after repeat breaks
        engine.run(engine.root(3)) // end() -> EventEngine_OnEnd
        assertNull(cancelEngine.findStd(), "f1486 cancel event engine ended")
        assertEquals(1, cancelUnlock, "f1486 resumeGameplay unlocked")
        assertArrayEquals(run.sram("s01248"), run.sram("s01488"), "cancel leaves SRAM untouched")
    }

    @Test
    @VerifiesPort("WriteSuspendPlayerIdle")
    fun `confirm path runs WriteSuspendPlayerIdle matching s01739 and EvtTextShow2 0x8ff`() {
        val (run, romBytes) = openTrace()
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val rom = RomView.ofRom(romBytes)
        val words = scriptWords(romBytes)
        val ew1734 = run.region("r01734", "ewram")
        val iw1734 = run.region("r01734", "iwram")
        val s1734 = run.sram("s01734")
        val s1739 = run.sram("s01739")

        val engine = ProcEngine().also { it.init() }
        val sram = CartSram().also { it.copyIn(s1734) }
        val lib = BmSaveLib(sram).also { it.sramInit() }
        val suspendSave = BmSuspendSave(lib, rom)
        val playSt = PlaySt().also { it.decode(ew1734, GPLAYST - EWRAM) }
        val bmSt = BmSt().also { it.decode(ew1734, GBMST - EWRAM) }
        val rng = RngService().apply { primary.load(u16(iw1734, 0), u16(iw1734, 2), u16(iw1734, 4)) }
        val units = UnitTable(rom).also { it.loadFrom(ew1734) }
        val flags = Fe8EventFlags.create().also { it.copyIn(iw1734, GFLAGS - IWRAM) }
        val clock = GameClock().apply { set(2604L) } // time_saved stored by WriteSuspendSave at f1735..1738
        val eventState = EventState().apply { load(iw1734, EventState.BASE_ADDRESS - IWRAM) }
        val gmData = GmData(iw1734.copyOf(0x8000), rng)
        val menuOverrides = loadMenuOverrides(iw1734)
        val ram = SuspendRam(
            playSt, bmSt, rng, units, flags, clock, eventState,
            actionData = ew1734.copyOfRange(GACTION - EWRAM, GACTION - EWRAM + S.ACTION_SIZE),
            traps = ew1734.copyOfRange(GTRAPS - EWRAM, GTRAPS - EWRAM + S.TRAP_MAX_COUNT * S.TRAP_SIZE),
            convoy = ew1734.copyOfRange(GCONVOY - EWRAM, GCONVOY - EWRAM + SuspendRam.CONVOY_BYTES),
            gmData = gmData,
            menuOverrides = menuOverrides,
        )
        iw1734.copyInto(ram.dungeonState, 0, GDUNGEON - IWRAM, GDUNGEON - IWRAM + S.DUNGEON_STATE_SIZE)
        ew1734.copyInto(lib.pidStatsData, 0, GPIDSTATS - EWRAM, GPIDSTATS - EWRAM + lib.pidStatsData.size)
        ew1734.copyInto(
            lib.chapterStatsData, 0, GCHAPSTATS - EWRAM, GCHAPSTATS - EWRAM + lib.chapterStatsData.size,
        )
        // Seed gGenericBuffer stale empty unit records as in SuspendSaveReferenceTest.
        val entry = L.SUSPEND1_OFFSET
        for (k in 0 until S.UNIT_SAVE_AMOUNT_BLUE) {
            s1739.copyInto(
                suspendSave.genericBuffer, k * S.PACKED_UNIT_SIZE,
                entry + S.BLUE_UNITS + k * S.PACKED_UNIT_SIZE,
                entry + S.BLUE_UNITS + (k + 1) * S.PACKED_UNIT_SIZE,
            )
        }
        for (k in S.UNIT_SAVE_AMOUNT_BLUE until S.UNIT_SAVE_AMOUNT_RED + S.UNIT_SAVE_AMOUNT_GREEN) {
            s1739.copyInto(
                suspendSave.genericBuffer, k * S.PACKED_UNIT_SIZE,
                entry + S.RED_UNITS + k * S.PACKED_UNIT_SIZE,
                entry + S.RED_UNITS + (k + 1) * S.PACKED_UNIT_SIZE,
            )
        }

        // Seed a non-zero sentinel in ActionData.suspendPointType so writing 0 is observable.
        val action = ActionData().apply { suspendPointType = 9 }
        val evEngine = EventEngine(engine, eventState, words)
        EventScrCore(
            eventState, words, flags = flags, rng = rng, playSt = playSt, keys = KeyStatus(),
        ).registerAll(evEngine)
        val initTalkCalls = ArrayList<Triple<Int, Int, Boolean>>()
        val startTalkCalls = ArrayList<Triple<Int, Int, Int>>()
        val talkFlags = ArrayList<Int>()
        var talkRunning = false
        EventText(
            eventState, words,
            recordingTextHost(
                engine,
                talkChoiceResult = 1,
                isTalkRunning = { talkRunning },
                onInitTalk = { chr, lines, unpack -> initTalkCalls += Triple(chr, lines, unpack) },
                onStartTalkMsg = { x, y, msg ->
                    talkRunning = true
                    startTalkCalls += Triple(x, y, msg)
                },
                onSetTalkFlag = { f -> talkFlags += f },
            ),
        ).registerOn(evEngine)
        EventAsmCall(
            words,
            mapOf(
                EventAsmCall.WRITE_SUSPEND_PLAYER_IDLE to {
                    writeSuspendPlayerIdle(action) { slot ->
                        ram.actionData[0x16] = action.suspendPointType.toByte()
                        suspendSave.writeSuspendSave(ram, slot)
                    }
                },
            ),
            onUnknown = { error("unexpected ASMC ${it.toUInt().toString(16)}") },
        ).registerOn(evEngine)

        val ev1734Ref = ProcArrayDump.ofEwram(ew1734, names).find("ProcScr_StdEventEngine")!!
        val evProc = seedEventEngineProc(evEngine, ev1734Ref)

        // Step 1 (f1735): SETVAL(7, 1) -> BNE (not taken: slotC == 1 == slot7) -> ASMC(WriteSuspendPlayerIdle).
        engine.run(engine.root(3))
        assertEquals(ActionData.SUSPEND_POINT_PLAYERIDLE, action.suspendPointType)
        assertEquals(0, ram.actionData[0x16].toInt())
        val ew1738 = run.region("r01738", "ewram")
        val ev1738Ref = ProcArrayDump.ofEwram(ew1738, names).find("ProcScr_StdEventEngine")!!
        assertEquals(ev1738Ref.u32(EV_P_CUR), evProc.pEventCurrent, "f1738 pEventCurrent after ASMC")

        // Verify SRAM written by WriteSuspendPlayerIdle -> WriteSuspendSave(3) matches s01739.
        val got = ByteArray(L.SRAM_SIZE).also { sram.copyOut(it) }
        assertEquals(1, got[L.HEADER_LAST_SUSPEND_SLOT].toInt(), "last_suspend_slot flipped 0 -> 1")
        assertEquals(0, got[entry + S.ACTION + 0x16].toInt(), "saved ActionData.suspendPointType = 0")
        for (i in 0 until 4) got[RESERVED_PROBE + i] = s1739[RESERVED_PROBE + i]
        got[entry + S.SUPPLY + SUPPLY_SIZE - 1] = s1739[entry + S.SUPPLY + SUPPLY_SIZE - 1]
        val wm1c = entry + S.WM_STUFF + BmSaveGmap.INFO_BITS_1C
        assertEquals(s1739[wm1c].toInt() and 0x0F, got[wm1c].toInt() and 0x0F)
        got[wm1c] = ((got[wm1c].toInt() and 0x0F) or (s1739[wm1c].toInt() and 0xF0)).toByte()
        val check = BmSaveLib(CartSram().also { it.copyIn(got) })
        val sum = check.sramChecksum32(entry, L.SUSPEND_SIZE)
        for (i in 0 until 4) {
            got[L.blockInfoOffset(L.SAVE_ID_SUSPEND_ALT) + L.INFO_CHECKSUM32 + i] =
                (sum shr (8 * i)).toByte()
        }
        val diffs = (0 until L.SRAM_SIZE).filter { got[it] != s1739[it] }
        assertTrue(diffs.isEmpty(), "SRAM diffs vs s01739: ${diffs.take(20)}")

        // Step 2 (f1739): EvtTextShow2(0x8ff) continues talk without InitTalk and sets TALK_FLAG_NOSKIP.
        engine.run(engine.root(3))
        val ev1739Ref = ProcArrayDump.ofEwram(run.region("f01739", "ewram"), names).find("ProcScr_StdEventEngine")!!
        assertEquals(ev1739Ref.u32(EV_P_CUR), evProc.pEventCurrent, "f1739 pEventCurrent at TEXTEND")
        assertTrue(initTalkCalls.isEmpty(), "EvtTextShow2 does not call InitTalk")
        assertEquals(listOf(Triple(1, 1, 0x8FF)), startTalkCalls, "EvtTextShow2(0x8ff)")
        assertEquals(listOf(TALK_FLAG_NOSKIP), talkFlags, "EV_STATE_0020 sets TALK_FLAG_NOSKIP")
    }

    @Test
    @VerifiesPort("Event13_BgmFadeIn", "Event2A_MoveToChapter")
    fun `MUSCMID fades out BGM and MNTS sets GAME_ACTION_EVENT_RETURN and CHANGEGM`() {
        val (run, romBytes) = openTrace()
        val procsTrace = run.watch("procs")
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val words = scriptWords(romBytes)

        // Part A: f2014..2017 MUSCMID(0x7fff) (subcode 4) -> Sound_FadeOutBGM(4) + FADI(4).
        run {
            val engine = ProcEngine().also { it.init() }
            val ew2014 = run.region("r02014", "ewram")
            val iw2014 = run.region("r02014", "iwram")
            val state = EventState().apply { load(iw2014, EventState.BASE_ADDRESS - IWRAM) }
            val sound = SoundWrapper(engine, null) { 0 }.apply { startBgmCore(9, -1) }
            assertTrue(sound.isSongPlaying, "r02014 gSoundSt.is_song_playing == 1")
            val lcd = LcdControl().apply { readFrom(iw2014, LCD_BUFFER - IWRAM) }
            val screenFade = ScreenFade(engine, lcd)

            val evEngine = EventEngine(engine, state, words)
            EventScrCore(
                state, words, flags = Fe8EventFlags.create(), rng = RngService(),
                playSt = PlaySt(), keys = KeyStatus(),
            ).registerAll(evEngine)
            EventFade(words, screenFade).registerOn(evEngine)
            val bgm = EventBgm(state, words, sound)
            bgm.registerOn(evEngine)
            evEngine.register(0x13, bgm.event13BgmFadeIn)
            EventText(state, words, recordingTextHost(engine)).registerOn(evEngine)

            val evProc = seedEventEngineProc(evEngine, dumpEv(procsTrace, 2014, names))
            // f2014: TEXTEND finishes and advances to MUSCMID(0x7fff) (0x085920E8).
            engine.run(engine.root(3))
            assertEquals(dumpEv(procsTrace, 2015, names).u32(EV_P_CUR), evProc.pEventCurrent, "f2015")
            assertTrue(sound.isSongPlaying, "before MUSCMID at f2015 song still playing")

            // f2015: MUSCMID(0x7fff) calls Sound_FadeOutBGM(4) and yields -> 0x085920EC.
            engine.run(engine.root(3))
            assertEquals(dumpEv(procsTrace, 2016, names).u32(EV_P_CUR), evProc.pEventCurrent, "f2016")
            assertFalse(sound.isSongPlaying, "MUSCMID(0x7fff) clears isSongPlaying")

            // f2016: FADI(4) starts fade to black and yields -> 0x085920F0 with EV_STATE_FADEDIN.
            engine.run(engine.root(3))
            val ev2017 = dumpEv(procsTrace, 2017, names)
            assertEquals(ev2017.u32(EV_P_CUR), evProc.pEventCurrent, "f2017 pEventCurrent")
            assertEquals(ev2017.u16(EV_STATE_BITS), evProc.evStateBits, "f2017 evStateBits 0x0132")
            assertEquals(0, run.region("r02017", "ewram")[GSOUNDST - EWRAM + 6].toInt())
        }

        // Part B: f2081..2082 MNTS(0) -> SetNextGameActionId(0), EV_STATE_CHANGEGM | CHANGECH,
        // DeleteAll6CWaitMusicRelated(), Sound_FadeOutBGM(4), REMA.
        run {
            val engine = ProcEngine().also { it.init() }
            val ew2081 = run.region("r02081", "ewram")
            val iw2081 = run.region("r02081", "iwram")
            val state = EventState().apply { load(iw2081, EventState.BASE_ADDRESS - IWRAM) }
            val control = GameControl(
                engine, KeyStatus(),
                { ProcScript("intro", listOf(end())) },
                { ProcScript("op", listOf(end())) },
            )
            control.playSt.decode(ew2081, GPLAYST - EWRAM)
            val gcProc = control.startGame()
            // Sentinel non-zero nextAction so MNTS setting 0 (GAME_ACTION_EVENT_RETURN) is verified.
            (gcProc.state as GameControl.State).nextAction = GameControl.GAME_ACTION_USR_SKIPPED
            control.sound.startBgmCore(9, -1)
            control.sound.startSongDelayed(9, 10, -1)
            assertNotNull(engine.find(control.sound.delayedSongScript), "delayed song proc exists")

            val evEngine = EventEngine(engine, state, words)
            EventScrCore(
                state, words, flags = Fe8EventFlags.create(), rng = RngService(),
                playSt = control.playSt, keys = KeyStatus(),
            ).registerAll(evEngine)
            EventMoveToChapter(
                state, words, control.playSt, control.sound,
                setNextGameActionId = { id -> control.setNextGameActionId(id) },
                setNextChapterId = { id -> control.setNextChapterId(id) },
                gotoChapterWithoutSave = { error("MNC3 not expected") },
            ).registerOn(evEngine)
            var endTalkCalls = 0
            var clearBubbleCalls = 0
            var resetFacesCalls = 0
            EventText(
                state, words,
                recordingTextHost(
                    engine,
                    onEndTalk = { endTalkCalls++ },
                    onClearBubble = { clearBubbleCalls++ },
                    onResetFaces = { resetFacesCalls++ },
                ),
            ).registerOn(evEngine)

            val evProc = seedEventEngineProc(evEngine, dumpEv(procsTrace, 2081, names))
            engine.run(engine.root(3))

            val ev2082 = dumpEv(procsTrace, 2082, names)
            assertEquals(ev2082.u32(EV_P_CUR), evProc.pEventCurrent, "f2082 pEventCurrent")
            assertEquals(ev2082.u16(EV_STATE_BITS), evProc.evStateBits, "f2082 evStateBits 0x0D32")
            assertEquals(
                GameControl.GAME_ACTION_EVENT_RETURN,
                (gcProc.state as GameControl.State).nextAction,
                "f2082 MNTS(0) sets nextAction = 0",
            )
            assertNull(engine.find(control.sound.delayedSongScript), "DeleteAll6CWaitMusicRelated")
            assertFalse(control.sound.isSongPlaying, "Sound_FadeOutBGM(4)")
            assertEquals(1, endTalkCalls, "REMA EndTalk")
            assertEquals(1, clearBubbleCalls, "REMA ClearTalkBubble")
            assertEquals(1, resetFacesCalls, "REMA ResetFaces")
        }
    }

    @Test
    @VerifiesPort("EndBMapMain")
    fun `EndBMapMain ends DISP procs, unlocks GameControl, ends BMapMain, and reaches TitleScreen`() {
        val (run, romBytes) = openTrace()
        val procsTrace = run.watch("procs")
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val words = scriptWords(romBytes)
        val rom = RomView.ofRom(romBytes)
        val ew2096 = run.region("r02096", "ewram")
        val iw2096 = run.region("r02096", "iwram")

        val engine = ProcEngine().also { it.init() }
        val keys = KeyStatus()
        val titleStandIn = ProcScript("gProcScr_TitleScreen", listOf(block()))
        var endAllMusCalls = 0
        var endMuCalls = 0
        var restoreAfterEvent5Calls = 0
        var resumeGameplayCalls = 0
        var endEventTalkCalls = 0
        var eventEndCleanupCalls = 0

        val control = GameControl(
            engine, keys,
            { ProcScript("intro", listOf(end())) },
            { ProcScript("op", listOf(end())) },
        )
        control.playSt.decode(ew2096, GPLAYST - EWRAM)
        control.hooks.endAllMus = ProcFunc { endAllMusCalls++ }
        val bm = BmSt().apply { decode(ew2096, GBMST - EWRAM) }
        val hw = BgHardware()
        val chapters = ChapterData(rom)
        val map = BmMap(rom, chapters, bm)
        val bmapMainScript = ProcScript("gProc_BMapMain", listOf(block()), { BattleMapStart.BMapMainState() })
        val playerPhaseScript = ProcScript("gProcScr_PlayerPhase", listOf(block()))
        val battleMapStart = BattleMapStart(
            engine, control.playSt, bm, hw, chapters, map,
            ChapterMapGfx(rom, chapters, hw, control.playSt), BmMapRender(bm, map, hw),
            Fe8EventFlags.create(), RngService(), GameClock(),
            UnitTable(rom),
            BattleMapStart.Hooks().apply { this.bmapMainScript = bmapMainScript },
        )

        val gcDump2096 = ProcArrayDump.ofWatch(procsTrace, 2096, names).find("gProcScr_GameControl")!!
        val gcProc = control.startGame()
        gcProc.idleCb = null
        gcProc.scrCur = gcDump2096.scrCur
        gcProc.lockCnt = gcDump2096.u8(PROC_LOCK_CNT)
        val gcState = gcProc.state as GameControl.State
        gcState.nextAction = gcDump2096.u8(GC_NEXT_ACTION)
        gcState.nextChapter = gcDump2096.u8(GC_NEXT_CHAPTER)

        val mapMainProc = battleMapStart.startBMapMain(gcProc)
        // startBMapMain increments gcProc.lockCnt once; match f2096 lockCnt = 1 directly.
        gcProc.lockCnt = gcDump2096.u8(PROC_LOCK_CNT)
        engine.start(playerPhaseScript, mapMainProc)

        val eventState = EventState().apply { load(iw2096, EventState.BASE_ADDRESS - IWRAM) }
        val evEngine = EventEngine(
            engine, eventState, words,
            object : EventEngineHooks {
                override fun restoreAfterEvent5(mapSpritePalIdOverride: Int) {
                    restoreAfterEvent5Calls++
                }
                override fun endMapForChangeGm() {
                    endMuCalls++
                    battleMapStart.endBMapMain()
                }
                override fun resumeGameplay() {
                    resumeGameplayCalls++
                }
                override fun endEventTalk() {
                    endEventTalkCalls++
                }
                override fun eventEndCleanup(proc: EventEngineProc) {
                    eventEndCleanupCalls++
                }
            },
        )
        EventScrCore(
            eventState, words, flags = Fe8EventFlags.create(), rng = RngService(),
            playSt = control.playSt, keys = keys,
        ).registerAll(evEngine)
        // Sentinel entry in callQueue to verify EV_STATE_CHANGEGM clears it.
        eventState.callQueue[0] = 0x085920B8
        eventState.callQueue[1] = 0x0101
        seedEventEngineProc(evEngine, dumpEv(procsTrace, 2096, names))

        // f2097: EventScr_08592114 ENDA -> EventEngine_OnEnd (EV_STATE_CHANGEGM) -> EndBMapMain.
        engine.run(engine.root(3))
        assertNull(evEngine.findStd(), "f2097 StdEventEngine ended")
        assertNull(engine.find(battleMapStart.vSyncScript), "f2097 PROC_MARK_DISP sProc_BMVSync ended")
        assertNull(engine.find(battleMapStart.mapTaskScript), "f2097 PROC_MARK_DISP gProc_MapTask ended")
        assertNull(engine.find(bmapMainScript), "f2097 gProc_BMapMain ended")
        assertNull(engine.find(playerPhaseScript), "f2097 gProcScr_PlayerPhase ended")
        val gc2097 = ProcArrayDump.ofWatch(procsTrace, 2097, names).find("gProcScr_GameControl")!!
        assertEquals(gc2097.u8(PROC_LOCK_CNT), gcProc.lockCnt, "f2097 GameControl lockCnt 1 -> 0")
        assertEquals(0, eventState.callQueue[0], "EV_STATE_CHANGEGM cleared callQueue")
        assertEquals(1, restoreAfterEvent5Calls, "restoreAfterEvent5")
        assertEquals(1, endMuCalls, "endMapForChangeGm")
        assertEquals(1, resumeGameplayCalls, "resumeGameplay")
        assertEquals(1, endEventTalkCalls, "endEventTalk")
        assertEquals(1, eventEndCleanupCalls, "eventEndCleanup")

        // f2098..2099: GameControl yields at LGAMECTRL_POST_NORMAL_CHAPTER then runs
        // GameControl_PostChapterSwitch (GAME_ACTION_EVENT_RETURN -> TitleScreen).
        engine.run(engine.root(3))
        val gc2098 = ProcArrayDump.ofWatch(procsTrace, 2098, names).find("gProcScr_GameControl")!!
        assertEquals(gc2098.scrCur, gcProc.scrCur, "f2098 GameControl scrCur")
        assertEquals(gc2098.u8(PROC_LOCK_CNT), gcProc.lockCnt, "f2098 lockCnt")

        // In GameControl, startTitleScreen runs titleScreen?.start(proc, 0) else starts titleStandInScript.
        // Verify GameControl_PostChapterSwitch runs endAllMus and jumps to LGAMECTRL_TITLE_DIRECT.
        engine.run(engine.root(3))
        val gc2099 = ProcArrayDump.ofWatch(procsTrace, 2099, names).find("gProcScr_GameControl")!!
        assertEquals(gc2099.scrCur, gcProc.scrCur, "f2099 GameControl scrCur at TitleScreen")
        assertEquals(gc2099.u8(PROC_LOCK_CNT), gcProc.lockCnt, "f2099 lockCnt = 1")
        assertEquals(1, endAllMusCalls, "f2099 GameControl_PostChapterSwitch called endAllMus")
        assertSame(control.titleStandInScript, gcProc.child?.script, "f2099 TitleScreen child")
    }

    @Test
    fun `synthetic MapMenu_SuspendCommand MENU_DISABLED invokes MenuFrozenHelpBox and returns SND6B`() {
        val engine = ProcEngine().also { it.init() }
        val hw = BgHardware()
        val rom = RomView.ofRom(ByteArray(0x200))
        val mapMenu = MapMenu(
            engine, rom, PlaySt(), Fe8EventFlags.create(), hw,
            TextSystem(ByteArray(0x200), SuspendMenuVramHost(), Fe8Text.CONFIG),
            MsgStrings(ByteArray(0x200), MsgHuffman(ByteArray(0x200), 0, 0), 0),
        ) { ProcScript("phase", listOf(end())) }

        val menuProc = Menu.MenuProc()
        val itemProc = Menu.MenuItemProc().apply { availability = Menu.MENU_DISABLED }

        assertThrows(IllegalStateException::class.java) {
            mapMenu.suspendCommand(menuProc, itemProc)
        }

        var helpMenu: Menu.MenuProc? = null
        var helpMsg = -1
        var promptCalls = 0
        mapMenu.hooks.callSuspendPromptEvent = { promptCalls++ }
        mapMenu.hooks.menuFrozenHelpBox = { m, msg ->
            helpMenu = m
            helpMsg = msg
        }

        val actions = mapMenu.suspendCommand(menuProc, itemProc)
        assertEquals(Menu.MENU_ACT_SND6B, actions)
        assertSame(menuProc, helpMenu)
        assertEquals(0x864, helpMsg)
        assertEquals(0, promptCalls)
    }

    private fun seedEventEngineProc(
        events: EventEngine,
        dump: ProcArrayDump.Proc,
    ): EventEngineProc {
        val proc = events.create(dump.u32(EV_P_START), dump.u8(EV_EXEC_TYPE))
        proc.pEventIdk = dump.u32(EV_P_IDK)
        proc.pEventCurrent = dump.u32(EV_P_CUR)
        proc.evStateBits = dump.u16(EV_STATE_BITS)
        proc.activeTextType = dump.u8(EV_ACTIVE_TEXT_TYPE)
        proc.chapterIndex = dump.u8(EV_CHAPTER_INDEX)
        proc.proc!!.scrCur = dump.scrCur
        proc.proc!!.idleCb = if (dump.u32(PROC_IDLE_CB) != 0) {
            events.stdScript.cmds[4].ptr as ProcFunc
        } else {
            null
        }
        return proc
    }

    private fun dumpEv(procsTrace: WatchTrace, step: Int, names: Map<Int, String>): ProcArrayDump.Proc =
        ProcArrayDump.ofWatch(procsTrace, step, names).find("ProcScr_StdEventEngine")!!

    private fun loadMenuOverrides(iwram: ByteArray): MenuOverrides {
        val overrides = MenuOverrides()
        for (i in 0 until MenuOverrides.MENU_OVERRIDE_MAX) {
            val base = SMENUOVERRIDES - IWRAM + i * 8
            val cmdId = u16(iwram, base)
            val kind = u16(iwram, base + 2)
            val func = u16(iwram, base + 4) or (u16(iwram, base + 6) shl 16)
            overrides.setOverride(i, cmdId, kind, func)
        }
        return overrides
    }

    private fun readPool(e: ByteArray, iw: ByteArray, handle: Int, pool: BmMap.Pool) {
        fun word(a: Int): Int = if (a >= IWRAM) u32(iw, a - IWRAM) else u32(e, a - EWRAM)
        fun byte(a: Int): Int = e[a - EWRAM].toInt() and 0xFF
        val first = word(word(handle) - 8)
        for (y in -2 until 10 + 2) {
            for (x in 0 until 15 + 2) {
                pool[y, x] = byte(first + (y + 2) * (15 + 2) + x)
            }
        }
    }

    private fun recordingTextHost(
        engine: ProcEngine,
        talkChoiceResult: Int = 0,
        faceExists: Boolean = false,
        isTalkRunning: () -> Boolean = { false },
        waitScript: ProcScript = ProcScript("waitFaces", listOf(end())),
        onEndTalk: () -> Unit = {},
        onClearBubble: () -> Unit = {},
        onResetFaces: () -> Unit = {},
        onFadeFaces: (EventEngineProc) -> Unit = { _ -> },
        onInitTalk: (Int, Int, Boolean) -> Unit = { _, _, _ -> },
        onStartTalkMsg: (Int, Int, Int) -> Unit = { _, _, _ -> },
        onSetTalkFlag: (Int) -> Unit = {},
    ): EventTextHost = object : EventTextHost {
        override fun endTalk() = onEndTalk()
        override fun endCgText() {}
        override fun endBoxDialogue() {}
        override fun changeUnitSpritePalette(id: Int) {}
        override fun disableMapDisp(proc: EventEngineProc): Int = EventConst.EVC_ADVANCE_YIELD
        override fun refreshBMapGraphics() {}
        override fun clearTalkTilemaps() {}
        override fun enableMapDisp(proc: EventEngineProc): Int = EventConst.EVC_ADVANCE_YIELD
        override fun clearTalkBubble() = onClearBubble()
        override fun resetAllFaces() = onResetFaces()
        override fun faceExists(): Boolean = faceExists
        override fun fadeOutFacesAndWait(proc: EventEngineProc) {
            onFadeFaces(proc)
            if (engine.find(waitScript) == null && faceExists) {
                engine.startBlocking(waitScript, proc.proc!!)
            }
        }
        override fun resumeTalk() {}
        override fun isTalkRunning(): Boolean = isTalkRunning.invoke()
        override fun cgTextExists(): Boolean = false
        override fun boxDialogueExists(): Boolean = false
        override fun talkChoiceResult(): Int = talkChoiceResult
        override fun setBlendAlpha(a: Int, b: Int) {}
        override var textSpeed: Int = 0
        override fun initTalk(chr: Int, lines: Int, unpackBubble: Boolean) =
            onInitTalk(chr, lines, unpackBubble)
        override fun startTalkMsg(x: Int, y: Int, msg: Int) = onStartTalkMsg(x, y, msg)
        override fun setTalkFlag(flag: Int) = onSetTalkFlag(flag)
        override fun startCgText(msg: Int, flags: Int) {}
        override fun boxDialogueSize(msg: Int): Pair<Int, Int> = 0 to 0
        override fun startBoxDialogue(x: Int, y: Int, msg: Int, flags: Int) {}
    }

    private fun ByteArray.toIntWords(): List<Int> =
        List(size / 4) { i -> u32(this, i * 4) }

    private fun scriptWords(rom: ByteArray): ScriptMemory = ScriptMemory { address ->
        val offset = address - ROM_BASE
        if (offset in 0 until rom.size - 1) u16(rom, offset) else 0
    }

    private fun procSlot(address: Int): Int = (address - PROC_ARRAY) / PROC_SIZE

    private fun u16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun s16(b: ByteArray, o: Int): Int = u16(b, o).toShort().toInt()

    private fun u32(b: ByteArray, o: Int): Int =
        u16(b, o) or (u16(b, o + 2) shl 16)

    private companion object {
        const val RUN = "ram_trace_prologue_suspend"
        const val ROM_BASE = 0x08000000
        const val EWRAM = 0x02000000
        const val IWRAM = 0x03000000

        const val PROC_ARRAY = 0x02024E68
        const val PROC_SIZE = 0x6C
        const val PROC_IDLE_CB = 0x0C
        const val PROC_LOCK_CNT = 0x28
        const val GC_NEXT_ACTION = 0x29
        const val GC_NEXT_CHAPTER = 0x2A

        const val EV_P_START = 0x30
        const val EV_P_IDK = 0x34
        const val EV_P_CUR = 0x38
        const val EV_STATE_BITS = 0x3C
        const val EV_EXEC_TYPE = 0x41
        const val EV_ACTIVE_TEXT_TYPE = 0x42
        const val EV_CHAPTER_INDEX = 0x43

        const val MENU_SCRIPT = 0x085B64D0
        const val GUIDE_ITEM_NUMBER = 2
        const val TALK_FLAG_NOSKIP = 1 shl 2

        const val GSOUNDST = 0x02024E5C
        const val GPLAYST = 0x0202BCF0
        const val GBMST = 0x0202BCB0
        const val KEY_STATUS = 0x02024CC0
        const val BG0_BUFFER = 0x02022CA8
        const val BG1_BUFFER = 0x020234A8
        const val PALETTE_BUFFER = 0x020228A8
        const val DEFAULT_FONT = 0x02028E70
        const val HAND_PREV = 0x02024CD4
        const val GTRAPS = 0x0203A614
        const val GCONVOY = 0x0203A81C
        const val GACTION = 0x0203A958
        const val GPIDSTATS = 0x0203E894
        const val GCHAPSTATS = 0x0203ECF4
        const val GFLAGS = 0x03005250
        const val GDUNGEON = 0x030017A0
        const val SMENUOVERRIDES = 0x03001870
        const val CLOCK = 0x03000014
        const val LCD_BUFFER = 0x03003080
        const val GBM_MAP_TERRAIN = 0x0202E4DC
        const val GBM_MAP_UNIT = 0x0202E4D8

        const val RESERVED_PROBE = 0x73A0
        const val SUPPLY_SIZE = 0xB0

        val NoNodes = object : BattleMapNodes {
            override fun chapterId(node: Int): Int = -1
            override fun isCleared(node: Int): Boolean = error("a story chapter reads no node")
            override fun encounters(node: Int): Int = error("a story chapter reads no node")
            override fun placementFlag(node: Int): Int = error("a story chapter reads no node")
        }
    }
}

private class SuspendMenuVramHost : TextHost {
    val vram = ByteArray(0x18000)

    override fun language(): Int = 1

    override fun applyTextPalette(talk: Boolean, palid: Int) = Unit

    override fun readVram32(addr: Int): Int {
        var v = 0
        for (k in 0..3) v = v or ((vram[addr - 0x06000000 + k].toInt() and 0xFF) shl (8 * k))
        return v
    }

    override fun writeVram32(addr: Int, value: Int) {
        for (k in 0..3) vram[addr - 0x06000000 + k] = (value shr (8 * k)).toByte()
    }

    override fun clearVram(dest: Int, byteCount: Int) {
        java.util.Arrays.fill(vram, dest - 0x06000000, dest - 0x06000000 + byteCount, 0)
    }
}
