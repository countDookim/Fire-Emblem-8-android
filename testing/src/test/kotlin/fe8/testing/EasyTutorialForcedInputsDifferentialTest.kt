package fe8.testing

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
import fe8.game.bm.UnitActionMenu
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.event.EventAsmCall
import fe8.game.event.EventConst.EVC_ADVANCE_YIELD
import fe8.game.event.EventConst.EV_STATE_SKIPPING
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
import fe8.game.ui.BoxDialogueTextState
import fe8.game.ui.GreenText
import fe8.game.ui.HelpBoxState
import fe8.game.ui.Menu
import fe8.game.ui.MenuOverrides
import fe8.game.ui.UiFrame
import fe8.game.ui.UiHand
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
 * `PC-10t` against `ram_trace_easy_forced_inputs`: differential verification of forced/ignored
 * tutorial inputs across Box 1 (`f18229..18340`), Eirika select & Box 2 (`f18500..18666`),
 * forced-destination idle (`f18666..18805`), and the Wait-only unit menu (`f18853..18921`).
 *
 * All frame stepping uses `gbmst.u8(step - 1, 0) != 0` (`gBmSt.main_loop_ended`) to skip VBlank
 * overrun frames and `gbmst.u8(step, 0) == 0` to identify mid-call overrun snapshots.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class EasyTutorialForcedInputsDifferentialTest {
    private var shared: Cached? = null
    private var loaded = false

    private class Cached(
        val run: ReferenceData.Run,
        val romBytes: ByteArray,
        val procNames: Map<Int, String>,
        val trace: EventTrace,
    )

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
    @VerifiesPort("sub_808A87C", "sub_808A8AC", "sub_808A9F0", "TalkWaitForInput_OnIdle")
    fun `Box 1 ignores R at f18246 dismisses p1 with LEFT at f18250 and closes with B at f18328`() {
        val c = cached()
        val run = c.run
        val gbmst = run.watch("gbmst")
        val keysWatch = run.watch("keys")
        val procsWatch = run.watch("procs")
        val inputs = run.inputs
        val sym = RamSymbols.fromEnvironment()
        val keyIgnoreAddr = sym["gKeyStatusIgnoredSt"].address

        val romBytes = c.romBytes
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine().also { it.init() }
        val hw = BgHardware()
        val keys = KeyStatus()
        val sprites = SpriteLayers()
        var clock = 0
        val playSt = PlaySt().apply { decode(run.region("r18224", "ewram"), PLAY_ST - GbaMem.EWRAM) }
        val messages = buildMessages(romBytes)
        val sounds = ArrayList<Int>()
        val scene = TalkScene(
            rom, romBytes, hw, engine, sprites, keys, { clock }, messages,
            { sounds += it }, { playSt.textSpeed }, {}, LcgRng(),
        ).also { it.text.resetText() }
        val box = BoxDialogue(
            engine, scene.text, messages, newKeys = { keys.newKeys }, view = rom, layers = sprites,
        ).also { b ->
            b.hooks.decompress = scene::decompressToVram
            b.hooks.applyPalette = scene::applyPalette
            b.hooks.clearAllTalkFlags = scene.talk::clearAllTalkFlags
            b.hooks.playOpenSound = { sounds += SONG_2E6 }
            b.hooks.startTalkWaitForInput = { p, x, y -> scene.talk.startTalkWaitForInput(p, x, y) }
            b.hooks.textDisplaySpeed = scene::textDisplaySpeed
            b.hooks.gameClock = { clock }
            b.hooks.playSound = { sounds += it }
            b.hooks.playCloseSound = { sounds += SONG_2E7 }
        }
        val host = EventTextTalkHost(
            engine, scene.talk, scene.bubble, scene.face, scene, scene,
            readTextSpeed = { playSt.textSpeed },
            writeTextSpeed = { playSt.textSpeed = it },
            stringFromIndex = scene::stringFromIndex,
            boxDialogue = box,
        )
        val mem = ScriptMemory { a -> u16(romBytes, a - ROM_BASE) }
        val eventState = EventState()
        val events = EventEngine(engine, eventState, mem, object : EventEngineHooks {})
        EventScrCore(
            eventState, mem, flags = Fe8EventFlags.create(), rng = RngService(),
            playSt = playSt, keys = keys, hooks = object : EventScrHooks {},
        ).registerAll(events)
        EventText(eventState, mem, host).registerOn(events)
        events.register(0x3B, EventHandler { EVC_ADVANCE_YIELD })

        val seedSnap = c.trace.at(18228)
        seedSnap.slots.copyInto(eventState.slots)
        val seedProc = checkNotNull(seedSnap.engine)
        val seedRow = ProcArrayDump.ofWatch(procsWatch, 18228, c.procNames).find("ProcScr_StdEventEngine")!!
        val evProc = events.create(seedProc.pEventStart, seedProc.execType)
        evProc.pEventIdk = seedProc.pEventIdk
        evProc.pEventCurrent = seedProc.pEventCurrent
        evProc.evStateBits = seedProc.evStateBits
        evProc.activeTextType = seedRow.u8(0x42)
        evProc.proc!!.scrCur = 5
        evProc.proc!!.idleCb = ProcFunc { events.onUpdate(it.state as EventEngineProc) }

        keys.readFrom(keysWatch.step(18228))
        keys.ignoreMask = GbaMem.u16(run.region("r18224", "iwram"), GbaMem.IWRAM, keyIgnoreAddr)

        val actualKeys = ByteArray(KeyStatus.STRUCT_SIZE)
        var textBase = 0
        var waitSeenAfterR = false
        var waitBrokeOnLeft = false
        var boxJumpedOnB = false
        var boxClosedAt18339 = false

        for (step in 18229..18340) {
            if (gbmst.u8(step - 1, 0) != 0) {
                keys.update(inputs[step - 1])
                clock = step
                sprites.clear()
                engine.run(engine.root(3))
            }

            keys.writeTo(actualKeys)
            assertEquals(
                keysWatch.step(step).toList(),
                actualKeys.toList(),
                "sKeyStatusBuffer at f$step",
            )
            val dumpTag = "r$step"
            if (run.dumps.containsKey(dumpTag)) {
                assertEquals(
                    GbaMem.u16(run.region(dumpTag, "iwram"), GbaMem.IWRAM, keyIgnoreAddr),
                    keys.ignoreMask,
                    "gKeyStatusIgnoredSt at $dumpTag",
                )
            }

            val capProcs = ProcArrayDump.ofWatch(procsWatch, step, c.procNames)
            val snapEngine = c.trace.at(step).engine!!
            assertEquals(snapEngine.pEventCurrent, evProc.pEventCurrent, "pEventCurrent at f$step")

            val overrun = gbmst.u8(step, 0) == 0
            val capBox = capProcs.find("gProcScr_BoxDialogue")
            val myBox = engine.find(box.script)
            assertEquals(capBox != null, myBox != null, "gProcScr_BoxDialogue at f$step")
            if (capBox != null && myBox != null) {
                assertEquals(capBox.scrCur, myBox.scrCur, "BoxDialogue scrCur at f$step")
            }

            val capMerge = capProcs.find("ProcScr_MergeBoxDialogue")
            val myMerge = engine.find(box.mergeScript)
            assertEquals(capMerge != null, myMerge != null, "ProcScr_MergeBoxDialogue at f$step")
            if (capMerge != null && myMerge != null) {
                assertEquals(capMerge.scrCur, myMerge.scrCur, "Merge scrCur at f$step")
                assertEquals(
                    capMerge.u16(0x48).toShort().toInt(),
                    (myMerge.state as HelpBoxState).timer,
                    "Merge timer at f$step",
                )
            }

            assertEquals(
                capProcs.find("ProcScr_TalkBoxIdle") != null,
                engine.find(box.talkBoxIdleScript) != null,
                "TalkBoxIdle at f$step",
            )
            assertEquals(
                capProcs.find("gUnknown_08A01800") != null,
                engine.find(box.textDelayScript) != null,
                "08A01800 at f$step",
            )

            val capText = capProcs.find("ProcScr_BoxDialogueDrawTextExt")
            val myText = engine.find(box.drawTextExtScript)
            assertEquals(capText != null, myText != null, "DrawTextExt at f$step")
            if (capText != null && myText != null) {
                if (textBase == 0) textBase = capText.u32(0x2C)
                val t = myText.state as BoxDialogueTextState
                if (!overrun) {
                    assertEquals(capText.scrCur, myText.scrCur, "DrawTextExt scrCur at f$step")
                    assertEquals(capText.u32(0x2C) - textBase, t.strPos, "strPos at f$step")
                    assertEquals(capText.u16(0x48), t.currentLine, "currentLine at f$step")
                }
            }

            val capWait = capProcs.find("gProcScr_TalkWaitForInput")
            val myWait = engine.find(scene.talk.waitForInputScript)
            if (!overrun) {
                assertEquals(capWait != null, myWait != null, "TalkWaitForInput at f$step")
                if (capWait != null && myWait != null) {
                    assertEquals(capWait.scrCur, myWait.scrCur, "TalkWaitForInput scrCur at f$step")
                }
            }

            if (step == 18246) {
                assertEquals(KEY_R, keys.newKeys, "R pressed at f18246")
                assertNotNull(myWait, "TalkWaitForInput stays open on R")
                assertEquals(2, myWait!!.scrCur, "TalkWaitForInput stays at idle on R")
                assertEquals(4, myBox!!.scrCur, "BoxDialogue stays open on R")
                waitSeenAfterR = true
            }
            if (step == 18250) {
                assertEquals(KEY_LEFT, keys.newKeys, "LEFT pressed at f18250")
                assertNotNull(myWait, "TalkWaitForInput breaking at f18250")
                assertEquals(3, myWait!!.scrCur, "LEFT breaks TalkWaitForInput to sleep(1)")
                waitBrokeOnLeft = true
            }
            if (step == 18252) {
                assertNull(myWait, "TalkWaitForInput gone after LEFT")
                assertNotNull(myText, "page 2 drawing after LEFT")
            }
            if (step == 18328) {
                assertEquals(KEY_B, keys.newKeys, "B pressed at f18328")
                assertEquals(8, myBox!!.scrCur, "B jumps BoxDialogue to label 2")
                boxJumpedOnB = true
            }
            if (step == 18339) {
                assertFalse(host.boxDialogueExists(), "Box 1 closed at f18339")
                boxClosedAt18339 = true
            }
        }

        assertTrue(waitSeenAfterR, "verified R ignored")
        assertTrue(waitBrokeOnLeft, "verified LEFT dismissed page 1")
        assertTrue(boxJumpedOnB, "verified B closed Box 1")
        assertTrue(boxClosedAt18339, "verified Box 1 teardown at f18339")
        assertEquals(1, sounds.count { it == SONG_2E6 }, "Box 1 open sound once")
        assertEquals(1, sounds.count { it == SONG_2E7 }, "Box 1 close sound once")
    }

    @Test
    @VerifiesPort(
        "sub_808A87C", "sub_808BB74", "TalkWaitForInput_OnIdle",
        "EventEngine_OnUpdate", "EventEngine_CanStartSkip", "EventEngine_StartSkip",
    )
    fun `Box 2 ignores R at f18550 dismisses p1 with RIGHT at f18556 and skips cleanly with START at f18660`() {
        val sim = EasySim(cached())
        sim.runRange(18500..18666)

        assertTrue(sim.box2StartedAt18521, "Box 2 started at f18521")
        assertTrue(sim.box2IgnoredRAt18550, "Box 2 ignored R at f18550")
        assertTrue(sim.box2DismissedWithRightAt18556, "Box 2 dismissed page 1 with RIGHT at f18556")
        assertTrue(sim.box2StartedSkipAt18660, "START triggered EventEngine skip and Box 2 close at f18660")
        assertTrue(sim.box2GoneAt18661, "endAllBoxDialogues ended Box 2 procs at f18661")
        assertTrue(sim.eventGoneAt18666, "StdEventEngine finished at f18666")
        assertEquals(0, sim.sounds.count { it == SONG_2E7 }, "START skip bypasses onBoxDialogueClose SFX")
        assertEquals(0x010A, sim.keys.ignoreMask, "gKeyStatusIgnoredSt = R|START|B at f18666")
    }

    @Test
    @VerifiesPort(
        "UpdateKeyStatus", "_UpdateKeyStatus", "SetKeyStatus_IgnoreMask",
        "HandlePlayerCursorMovement", "HandleMapCursorInput", "PlayerPhase_RangeDisplayIdle",
        "PlayPhaseForcePressAButtonInRangeDisp", "PlayerPhase_RangeDisplayIdle_ForceAPress",
    )
    fun `forced-destination idle f18666 to f18805 masks R START B and moves cursor freely before A confirm`() {
        val sim = EasySim(cached())
        sim.runRange(18500..18810)

        assertEquals(0x010A, sim.ignoreMaskSeenAt[18690], "f18690 ignoreMask 0x010A")
        assertEquals(0x010A, sim.ignoreMaskSeenAt[18700], "f18700 ignoreMask 0x010A")
        assertEquals(0x010A, sim.ignoreMaskSeenAt[18710], "f18710 ignoreMask 0x010A")
        assertEquals(0x010A, sim.ignoreMaskSeenAt[18720], "f18720 ignoreMask 0x010A")
        assertEquals(0x010A, sim.ignoreMaskSeenAt[18750], "f18750 ignoreMask 0x010A")
        assertEquals(0x0000, sim.ignoreMaskSeenAt[18805], "f18805 Tutorial1 clears ignoreMask")

        assertEquals(9 to 5, sim.cursorSeenAt[18690], "R masked at f18690")
        assertEquals(9 to 5, sim.cursorSeenAt[18700], "START masked at f18700")
        assertEquals(9 to 5, sim.cursorSeenAt[18710], "B masked at f18710")
        assertEquals(10 to 5, sim.cursorSeenAt[18720], "RIGHT -> (10,5) at f18720")
        assertEquals(10 to 4, sim.cursorSeenAt[18730], "UP -> (10,4) at f18730")
        assertEquals(10 to 5, sim.cursorSeenAt[18740], "DOWN -> (10,5) at f18740")
        assertEquals(9 to 5, sim.cursorSeenAt[18750], "LEFT -> (9,5) at f18750")
        assertEquals(8 to 5, sim.cursorSeenAt[18760], "LEFT 1 -> (8,5) at f18760")
        assertEquals(7 to 5, sim.cursorSeenAt[18768], "LEFT 2 -> (7,5) at f18768")
        assertEquals(6 to 5, sim.cursorSeenAt[18776], "LEFT 3 -> (6,5) at f18776")
        assertEquals(5 to 5, sim.cursorSeenAt[18784], "LEFT 4 -> (5,5) at f18784")
        assertEquals(4 to 5, sim.cursorSeenAt[18792], "LEFT 5 -> (4,5) at f18792")
        assertEquals(4 to 5, sim.cursorSeenAt[18805], "A at (4,5) triggers Tutorial1 at f18805")
        assertTrue(sim.forcedAConfirmedAt18810, "PlayPhaseForcePressAButtonInRangeDisp confirmed (4,5) at f18810")
    }

    @Test
    @VerifiesPort(
        "Menu_OnIdle", "ProcessMenuDpadInput", "ProcessMenuSelectInput", "EffectWait",
    )
    fun `Wait-only sProc_Menu f18853 to f18921 masks B START R clamps UP DOWN and confirms Wait with A`() {
        val sim = EasySim(cached())
        sim.runRange(18500..18921)

        assertTrue(sim.waitMenuOpenedAt18853, "Wait-only sProc_Menu opened at f18853 with itemCount=1")
        assertTrue(sim.waitMenuUnfrozeAt18856, "Wait-only sProc_Menu unfrozen by f18856")
        assertTrue(sim.waitMenuKeptOpenAt[18870] == true, "B masked at f18870")
        assertTrue(sim.waitMenuKeptOpenAt[18880] == true, "START masked at f18880")
        assertTrue(sim.waitMenuKeptOpenAt[18890] == true, "R masked at f18890")
        assertEquals(0, sim.menuCursorAt[18900], "UP keeps cursor clamped at 0 at f18900")
        assertEquals(0, sim.menuCursorAt[18910], "DOWN keeps cursor clamped at 0 at f18910")
        assertTrue(sim.waitConfirmedAt18920, "A at f18920 confirmed Wait and closed menu")
        assertTrue(sim.tutorial2StartedAt18921, "Tutorial2 started at f18921")
    }

    private inner class EasySim(private val c: Cached) {
        val run = c.run
        val romBytes = c.romBytes
        val rom = RomView.ofRom(romBytes)
        val gbmst = run.watch("gbmst")
        val keysWatch = run.watch("keys")
        val procsWatch = run.watch("procs")
        val actionWatch = run.watch("actiondata")
        val inputs = run.inputs
        val sym = RamSymbols.fromEnvironment()
        val keyIgnoreAddr = sym["gKeyStatusIgnoredSt"].address
        val bmStAddr = sym["gBmSt"].address
        val playStAddr = sym["gPlaySt"].address
        val activeUnitAddr = sym["gActiveUnit"].address
        val activeUnitIdAddr = sym["gActiveUnitId"].address
        val activeOriginAddr = sym["gActiveUnitMoveOrigin"].address
        val bmMapUnitAddr = sym["gBmMapUnit"].address
        val bmMapTerrainAddr = sym["gBmMapTerrain"].address
        val bmMapMovementAddr = sym["gBmMapMovement"].address
        val bmMapRangeAddr = sym["gBmMapRange"].address
        val flagsOffset = sym["gPermanentFlagBits"].address - GbaMem.IWRAM
        val sMenuOverridesAddr = sym["sMenuOverrides"].address
        val clockAddr = sym["gGameClock"].address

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
            b.hooks.playOpenSound = { sounds += SONG_2E6 }
            b.hooks.playCloseSound = { sounds += SONG_2E7 }
        }
        val hand = UiHand(rom, sprites)
        val greenText = GreenText(engine, rom, hw) { clock }
        val menu = Menu(
            engine, rom, hw, scene.text, messages, keys, hand, greenText, camMove.script,
        ).also { m ->
            m.hooks.lockGame = { bm.lock = (bm.lock + 1) and 0xFF }
            m.hooks.unlockGame = { if (bm.lock > 0) bm.lock-- }
            m.hooks.gameClock = IntSupplier { clock }
        }
        val unitMenu = UnitActionMenu(units, active, itemInfo, loader, map, range, hw, bm, playSt)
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
        val sounds = ArrayList<Int>()
        val selectCallbacks = ArrayList<Int>()

        var box2StartedAt18521 = false
        var box2IgnoredRAt18550 = false
        var box2DismissedWithRightAt18556 = false
        var box2StartedSkipAt18660 = false
        var box2GoneAt18661 = false
        var eventGoneAt18666 = false
        var forcedAConfirmedAt18810 = false
        var waitMenuOpenedAt18853 = false
        var waitMenuUnfrozeAt18856 = false
        var waitConfirmedAt18920 = false
        var tutorial2StartedAt18921 = false
        val ignoreMaskSeenAt = HashMap<Int, Int>()
        val cursorSeenAt = HashMap<Int, Pair<Int, Int>>()
        val waitMenuKeptOpenAt = HashMap<Int, Boolean>()
        val menuCursorAt = HashMap<Int, Int>()

        init {
            val ew499 = run.region("r18499", "ewram")
            val iw499 = run.region("r18499", "iwram")
            bm.decode(ew499, bmStAddr - GbaMem.EWRAM)
            playSt.decode(ew499, playStAddr - GbaMem.EWRAM)
            map.initChapterMap(playSt.chapterIndex)
            units.loadFrom(ew499)
            readPool(ew499, iw499, bmMapTerrainAddr, map, map.terrain)
            readPool(ew499, iw499, bmMapUnitAddr, map, map.unit)
            readPool(ew499, iw499, bmMapMovementAddr, map, map.movement)
            readPool(ew499, iw499, bmMapRangeAddr, map, map.range)
            flags.copyIn(iw499, flagsOffset)
            keys.readFrom(ew499, sym["sKeyStatusBuffer"].address - GbaMem.EWRAM)
            keys.ignoreMask = GbaMem.u16(iw499, GbaMem.IWRAM, keyIgnoreAddr)
            clock = GbaMem.u32(iw499, GbaMem.IWRAM, clockAddr)

            val activePtr = readWord(ew499, iw499, activeUnitAddr)
            active.unit = if (activePtr == 0) 0 else {
                units.bytes[activePtr - UnitTable.BLUE_ADDRESS + 0x0B].toInt() and 0xFF
            }
            active.unitId = readByte(ew499, iw499, activeUnitIdAddr)
            active.moveOriginX = readHalf(ew499, iw499, activeOriginAddr)
            active.moveOriginY = readHalf(ew499, iw499, activeOriginAddr + 2)
            active.action.subjectIndex = readByte(ew499, iw499, sym["gActionData"].address + 0x0C)
            active.action.targetIndex = readByte(ew499, iw499, sym["gActionData"].address + 0x0D)
            active.action.xMove = readByte(ew499, iw499, sym["gActionData"].address + 0x0E)
            active.action.yMove = readByte(ew499, iw499, sym["gActionData"].address + 0x0F)
            active.action.moveCount = readByte(ew499, iw499, sym["gActionData"].address + 0x10)
            active.action.unitActionType = readByte(ew499, iw499, sym["gActionData"].address + 0x11)

            for (i in 0 until MenuOverrides.MENU_OVERRIDE_MAX) {
                val b = sMenuOverridesAddr - GbaMem.IWRAM + i * 8
                menu.overrides.setOverride(
                    i,
                    GbaMem.u16(iw499, GbaMem.IWRAM, sMenuOverridesAddr + i * 8),
                    GbaMem.u16(iw499, GbaMem.IWRAM, sMenuOverridesAddr + i * 8 + 2),
                    GbaMem.u32(iw499, GbaMem.IWRAM, sMenuOverridesAddr + i * 8 + 4),
                )
            }

            unitMenu.hooks.weaponTargetCount = { _, _ -> 0 }
            unitMenu.hooks.unportedUsability = { _, _ -> Menu.MENU_NOTSHOWN }
            unitMenu.hooks.resetTextFont = { scene.text.resetTextFont() }
            unitMenu.install(menu, rom)
            registerMenuStandIns(Menu.UNIT_ACTION_MENU_DEF)
            val realWait = menu.callbacks.getValue(UnitActionMenu.EFFECT_WAIT)
            menu.callbacks[UnitActionMenu.EFFECT_WAIT] = Menu.MenuFunc { m, i, d, n ->
                selectCallbacks += UnitActionMenu.EFFECT_WAIT
                realWait.invoke(m, i, d, n)
            }

            events = EventEngine(
                engine, eventState, mem,
                object : EventEngineHooks {
                    override fun startPressed(): Boolean = keys.newKeys and KeyStatus.START_BUTTON != 0
                    override fun blendY(): Int = hw.lcd.blendY
                    override fun chapterIndex(): Int = playSt.chapterIndex
                    override fun lockGame() { bm.lock = (bm.lock + 1) and 0xFF }
                    override fun freezeMenu() { menu.freezeMenu() }
                    override fun resumeGameplay() {
                        if (bm.lock > 0) bm.lock--
                        menu.resumeMenu()
                    }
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
            val capMu = ProcArrayDump.ofEwram(ew499, c.procNames).find("ProcScr_Mu")
            if (capMu != null) {
                val eirika = units.getUnitFromCharId(1)
                mu.startMu(
                    MuUnit(
                        address = capMu.u32(0x2C),
                        xPos = units.xPos(eirika),
                        yPos = units.yPos(eirika),
                        classId = units.classId(eirika),
                        state = units.state(eirika),
                        spritePalette = 0,
                    ),
                )
            }

            lateinit var phaseRef: PlayerPhase
            val unitState = EventUnitState(
                eventState, mem, units, loader,
                object : EventUnitStateHooks {
                    override fun activeUnit(): Int = phaseRef.active.unit
                    override fun unitAt(x: Int, y: Int): Int = map.unit[y, x]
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
            cursorCam.registerOn(events)
            EventMenuOverride(mem) { menu.overrides }.registerOn(events)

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
            h.checkForWaitEvents = {
                infos.checkForWaitEvents(units.xPos(active.unit), units.yPos(active.unit))
            }
            h.runWaitEvents = {
                infos.runWaitEvents(units.xPos(active.unit), units.yPos(active.unit))
            }
            h.shouldCallEndEvent = { infos.shouldCallEndEvent() }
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
            h.startUnitActionMenu = { x ->
                scene.text.resetTextFont()
                menu.startSemiCenteredOrphanMenu(Menu.UNIT_ACTION_MENU_DEF, x, 1, 22)
            }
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
            EventAsmCall(
                mem,
                mapOf(0x0801D7E8 to { _ -> phase.playPhaseForcePressAButtonInRangeDisp() }),
            ).registerOn(events)

            ppProc = engine.start(phase.script, 2)
            engine.goto(ppProc, 9)
            engine.run(engine.root(2))
        }

        private fun registerMenuStandIns(def: Int) {
            for (offset in intArrayOf(0x0C, 0x10, 0x18, 0x1C)) {
                val cb = rom.u32(def + offset)
                if (cb != 0 && cb !in menu.callbacks) {
                    menu.callbacks[cb] = Menu.MenuFunc { _, _, _, _ -> 0 }
                }
            }
            val list = rom.u32(def + 8)
            var i = 0
            while (rom.u32(list + 0x24 * i + 0xC) != 0) {
                val item = list + 0x24 * i
                val sel = rom.u32(item + 0x14)
                if (sel != 0 && sel !in menu.callbacks) {
                    menu.callbacks[sel] = Menu.MenuFunc { _, _, _, _ -> 0 }
                }
                for (offset in intArrayOf(0x10, 0x18, 0x1C, 0x20)) {
                    val cb = rom.u32(item + offset)
                    if (cb != 0 && cb !in menu.callbacks) {
                        menu.callbacks[cb] = Menu.MenuFunc { _, _, _, _ -> 0 }
                    }
                }
                i++
            }
        }

        fun runRange(steps: IntRange) {
            val actualKeys = ByteArray(KeyStatus.STRUCT_SIZE)
            val wantBm = BmSt()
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
                val dumpTag = "r$step"
                if (run.dumps.containsKey(dumpTag)) {
                    val wantMask = GbaMem.u16(run.region(dumpTag, "iwram"), GbaMem.IWRAM, keyIgnoreAddr)
                    assertEquals(wantMask, keys.ignoreMask, "gKeyStatusIgnoredSt at $dumpTag")
                    ignoreMaskSeenAt[step] = keys.ignoreMask
                }

                val capProcs = ProcArrayDump.ofWatch(procsWatch, step, c.procNames)
                val overrun = gbmst.u8(step, 0) == 0

                val capEv = capProcs.find("ProcScr_StdEventEngine")
                val myEv = events.findStd()
                if (!overrun) {
                    assertEquals(capEv != null, myEv != null, "StdEventEngine at f$step")
                }
                if (capEv != null && myEv != null && !overrun) {
                    val es = myEv.state as EventEngineProc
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

                val capPp = capProcs.find("gProcScr_PlayerPhase")!!
                assertEquals(capPp.scrCur, ppProc.scrCur, "PlayerPhase scrCur at f$step")

                wantBm.decode(gbmst.step(step), 0)
                if (!overrun) {
                    assertEquals(wantBm.lock, bm.lock, "gBmSt.lock at f$step")
                    assertEquals(wantBm.playerCursorX, bm.playerCursorX, "cursorX at f$step")
                    assertEquals(wantBm.playerCursorY, bm.playerCursorY, "cursorY at f$step")
                    assertEquals(wantBm.cursorTargetX, bm.cursorTargetX, "cursorTargetX at f$step")
                    assertEquals(wantBm.cursorTargetY, bm.cursorTargetY, "cursorTargetY at f$step")
                    assertEquals(
                        wantBm.playerCursorDisplayX,
                        bm.playerCursorDisplayX,
                        "cursorDispX at f$step",
                    )
                    assertEquals(
                        wantBm.playerCursorDisplayY,
                        bm.playerCursorDisplayY,
                        "cursorDispY at f$step",
                    )
                }
                cursorSeenAt[step] = bm.playerCursorX to bm.playerCursorY

                val capMenu = capProcs.find(MENU_SCRIPT_ADDR)
                val myMenu = engine.find(menu.menuScript)
                if (!overrun) {
                    assertEquals(capMenu != null, myMenu != null, "sProc_Menu at f$step")
                }
                if (capMenu != null && myMenu != null) {
                    val ms = myMenu.state as Menu.MenuProc
                    assertEquals(capMenu.u8(0x60), ms.itemCount, "menu itemCount at f$step")
                    assertEquals(capMenu.u8(0x61), ms.itemCurrent, "menu itemCurrent at f$step")
                    if (!overrun) {
                        assertEquals(capMenu.u8(0x63), ms.state, "menu state at f$step")
                    }
                    waitMenuKeptOpenAt[step] = true
                    menuCursorAt[step] = ms.itemCurrent
                }

                if (step == 18521) box2StartedAt18521 = myBox != null
                if (step == 18550) {
                    assertEquals(KEY_R, keys.newKeys, "R pressed at f18550")
                    assertEquals(3, myWait?.scrCur, "TalkWaitForInput ignores R at f18550")
                    assertEquals(4, myBox?.scrCur, "BoxDialogue stays open on R at f18550")
                    box2IgnoredRAt18550 = true
                }
                if (step == 18556) {
                    assertEquals(KEY_RIGHT, keys.newKeys, "RIGHT pressed at f18556")
                    assertEquals(3, myWait?.scrCur, "RIGHT breaks TalkWaitForInput at f18556")
                }
                if (step == 18558) {
                    assertNull(myWait, "TalkWaitForInput gone after RIGHT")
                    assertNotNull(engine.find(box.drawTextExtScript), "page 2 drawing after RIGHT")
                    box2DismissedWithRightAt18556 = true
                }
                if (step == 18660) {
                    assertEquals(KEY_START, keys.newKeys, "START pressed at f18660")
                    val es = myEv!!.state as EventEngineProc
                    assertTrue(es.evStateBits and EV_STATE_SKIPPING != 0, "EV_STATE_SKIPPING set at f18660")
                    assertEquals(8, myBox!!.scrCur, "START sends BoxDialogue to label 2 at f18660")
                    box2StartedSkipAt18660 = true
                }
                if (step == 18661) {
                    assertNull(myBox, "BoxDialogue gone at f18661")
                    assertNull(engine.find(box.mergeScript), "MergeBoxDialogue gone at f18661")
                    assertNull(engine.find(box.drawTextExtScript), "DrawTextExt gone at f18661")
                    assertNull(engine.find(box.talkBoxIdleScript), "TalkBoxIdle gone at f18661")
                    assertNull(engine.find(box.textDelayScript), "08A01800 gone at f18661")
                    box2GoneAt18661 = true
                }
                if (step == 18666) {
                    assertNull(myEv, "StdEventEngine gone at f18666")
                    assertNotNull(myView, "MoveLimitView active at f18666")
                    eventGoneAt18666 = true
                }
                if (step in setOf(18690, 18700, 18710)) {
                    assertEquals(0, keys.heldKeys, "masked heldKeys == 0 at f$step")
                    assertEquals(0, keys.newKeys, "masked newKeys == 0 at f$step")
                    assertTrue(active.unit != 0, "Eirika stays selected at f$step")
                    assertNotNull(myView, "MoveLimitView stays open at f$step")
                }
                if (step == 18810) {
                    assertNull(myView, "MoveLimitView closed after forced A confirm at f18810")
                    forcedAConfirmedAt18810 = true
                }
                if (step == 18853) {
                    assertNotNull(myMenu, "sProc_Menu opened at f18853")
                    val ms = myMenu!!.state as Menu.MenuProc
                    assertEquals(1, ms.itemCount, "Wait-only menu itemCount == 1")
                    assertEquals(WAIT_ITEM_NUMBER, ms.menuItems[0]!!.itemNumber, "only Wait item")
                    assertEquals(0x41, ms.state, "frozen while after-move event runs at f18853")
                    waitMenuOpenedAt18853 = true
                }
                if (step == 18856) {
                    assertEquals(0x01, (myMenu!!.state as Menu.MenuProc).state, "unfrozen at f18856")
                    waitMenuUnfrozeAt18856 = true
                }
                if (step in setOf(18870, 18880, 18890)) {
                    assertEquals(0, keys.heldKeys, "menu masked heldKeys == 0 at f$step")
                    assertEquals(0, keys.newKeys, "menu masked newKeys == 0 at f$step")
                    assertNotNull(myMenu, "menu stays open at f$step")
                }
                if (step in setOf(18900, 18910)) {
                    assertNotNull(myMenu, "menu stays open on UP/DOWN at f$step")
                }
                if (step == 18920) {
                    assertNull(myMenu, "Wait menu closed on A at f18920")
                    assertEquals(listOf(UnitActionMenu.EFFECT_WAIT), selectCallbacks, "EffectWait ran")
                    assertEquals(1, active.action.unitActionType, "unitActionType == WAIT")
                    waitConfirmedAt18920 = true
                }
                if (step == 18921) {
                    val act = actionWatch.step(step)
                    assertEquals(act[0x11].toInt() and 0xFF, active.action.unitActionType, "actionData type")
                    assertEquals(4, units.xPos(active.unit), "Eirika x == 4 after Wait")
                    assertEquals(5, units.yPos(active.unit), "Eirika y == 5 after Wait")
                    assertTrue(units.state(active.unit) and 0x40 != 0, "Eirika US_HAS_MOVED set")
                    assertEquals(0, playSt.tutorialCounter, "Tutorial2 dequeued at f18921")
                    assertEquals(0, playSt.tutorialExecType, "Tutorial2 execType cleared at f18921")
                    assertNotNull(myEv, "Tutorial2 started at f18921")
                    val es = myEv!!.state as EventEngineProc
                    assertEquals(capEv!!.u32(0x30), es.pEventStart, "Tutorial2 pEventStart at f18921")
                    tutorial2StartedAt18921 = true
                }
            }
        }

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
            word(romBytes, 0x0815D488 - ROM_BASE) and 0x01FFFFFF,
        ),
        0x0815D48C - ROM_BASE,
    )

    private fun word(b: ByteArray, o: Int): Int =
        (0..3).fold(0) { acc, i -> acc or ((b[o + i].toInt() and 0xFF) shl (8 * i)) }

    private fun u16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private companion object {
        const val RUN = "ram_trace_easy_forced_inputs"
        const val ROM_BASE = 0x08000000
        const val PLAY_ST = 0x0202BCF0
        const val MENU_SCRIPT_ADDR = 0x085B64D0
        const val TUTORIAL_EVENTS_OFFSET = 0x1C
        const val WAIT_ITEM_NUMBER = 28
        const val KEY_B = 0x0002
        const val KEY_START = 0x0008
        const val KEY_RIGHT = 0x0010
        const val KEY_LEFT = 0x0020
        const val KEY_R = 0x0100
        const val SONG_2E6 = 0x2E6
        const val SONG_2E7 = 0x2E7
    }
}
