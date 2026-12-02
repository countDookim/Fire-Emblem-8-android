package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.PlaySt
import fe8.game.event.EventEngine
import fe8.game.event.EventEngineHooks
import fe8.game.event.EventEngineProc
import fe8.game.event.EventHandler
import fe8.game.event.EventScrCore
import fe8.game.event.EventScrHooks
import fe8.game.event.EventState
import fe8.game.event.EventText
import fe8.game.event.EventTextTalkHost
import fe8.game.event.ScriptMemory
import fe8.game.flags.Fe8EventFlags
import fe8.game.savemenu.SaveMenuState
import fe8.game.scene.TalkScene
import fe8.game.text.Fe8Text
import fe8.game.ui.BoxDialogue
import fe8.game.ui.BoxDialogueTextState
import fe8.game.ui.HelpBoxState
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gbafe.core.rng.LcgRng
import gbafe.core.rng.RngService
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts
import gbafe.render.BgHardware
import gbafe.render.SpriteLayers
import gba.render.FrameBuffer
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * `PC-10e` against `ram_trace_newgame_easy`: the proc tree of the three tutorial boxes
 * (`f18230..18384`, `f18561..18743`, `f18810..18983`) per frame, from the box start to the
 * last frame of the box proc. Compared per frame: which of `gProcScr_BoxDialogue`,
 * `ProcScr_MergeBoxDialogue`, `ProcScr_BoxDialogueDrawTextExt`, `ProcScr_TalkBoxIdle`,
 * `gUnknown_08A01800` and `gProcScr_TalkWaitForInput` exist and their script positions; the text
 * proc's cursor fields; and the page waits (`[A]` wait: the wait proc exists from the frame of
 * `[A]` until the A press, `f18240..18271`, `f18330..18361`, `f18571..18601`,
 * `f18690..18721`, and in the third box). The wait proc here is a stand-in with the script of
 * `gProcScr_TalkWaitForInput` (its own port is tested with the scene `Talk`). The A presses
 * come from the capture's recorded input.
 */
@Timeout(300)
class EasyTutorialBoxDialogueDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()

    private fun word(b: ByteArray, o: Int): Int =
        (0..3).fold(0) { acc, i -> acc or ((b[o + i].toInt() and 0xFF) shl (8 * i)) }

    private fun u16(b: ByteArray, o: Int) =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    @Test
    @VerifiesPort(
        "gProcScr_BoxDialogue", "ProcScr_MergeBoxDialogue", "ProcScr_BoxDialogueDrawTextExt",
        "ProcScr_TalkBoxIdle", "BoxDialogueInterpreter_Main", "sub_808B904", "sub_808B7B8",
        "sub_808B844", "sub_808A87C", "sub_808A8AC", "sub_808A9F0",
    )
    fun `third box proc tree matches f18810 to f18983`() = window(18810, 18983, 18811)

    @Test
    @VerifiesPort(
        "gProcScr_BoxDialogue", "ProcScr_MergeBoxDialogue", "ProcScr_BoxDialogueDrawTextExt",
        "ProcScr_TalkBoxIdle", "BoxDialogueInterpreter_Main",
    )
    fun `second box proc tree matches f18561 to f18743`() = window(18561, 18743, 18562)

    @Test
    @VerifiesPort(
        "gProcScr_BoxDialogue", "ProcScr_MergeBoxDialogue", "ProcScr_BoxDialogueDrawTextExt",
        "ProcScr_TalkBoxIdle", "BoxDialogueInterpreter_Main",
    )
    fun `first box proc tree matches f18230 to f18384`() = window(18230, 18384, 18240)

    @Test
    @VerifiesPort(
        "sub_800E31C", "Event1A_TEXTSTART", "Event1B_TEXTSHOW", "Event1D_WaitForLockTalk",
        "InitBoxDialogue", "sub_808A8AC", "sub_808ACFC", "sub_808BAA4",
    )
    fun `first box event host wiring matches f18229 to f18386 VRAM palette and OAM`() {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val romFile = File(
            System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
            "baserom.gba",
        )
        assumeTrue(romFile.isFile, "ROM not present")
        val run = ref.run(RUN)
        assumeTrue(run.dumps.containsKey("r18240") && run.dumps.containsKey("f18600"), "dumps")
        val trace = EventTrace.prologue(ref, RUN)
        assumeTrue(trace != null, "event trace")
        val watch = run.watch("procs")
        val romBytes = RomView.ofRom(romFile.readBytes()).wholeRomBytes()
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine().also { it.init() }
        val hw = BgHardware()
        val keys = KeyStatus()
        val sprites = SpriteLayers()
        var clock = 0
        val playSt = PlaySt().apply { decode(run.region("r18220", "ewram"), PLAY_ST - EWRAM) }
        val messages = MsgStrings(
            romBytes,
            MsgHuffman(
                romBytes,
                0x0815A72C - 0x08000000,
                word(romBytes, 0x0815D488 - 0x08000000) and 0x01FFFFFF,
            ),
            0x0815D48C - 0x08000000,
        )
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
        val mem = ScriptMemory { a -> u16(romBytes, a - 0x08000000) }
        val eventState = EventState()
        val events = EventEngine(engine, eventState, mem, object : EventEngineHooks {})
        EventScrCore(
            eventState, mem, flags = Fe8EventFlags.create(), rng = RngService(),
            playSt = playSt, keys = keys, hooks = object : EventScrHooks {},
        ).registerAll(events)
        EventText(eventState, mem, host).registerOn(events)
        // Ignore non-text commands after TEXTEND/REMA (CURSOR_FLASHING_CHAR at f18386+).
        events.register(0x3B, EventHandler { 2 })

        val seedSnap = trace!!.at(18228)
        seedSnap.slots.copyInto(eventState.slots)
        val seedProc = checkNotNull(seedSnap.engine)
        val seedRow = ProcArrayDump.ofWatch(watch, 18228, names).find("ProcScr_StdEventEngine")!!
        val evProc = events.create(seedProc.pEventStart, seedProc.execType)
        evProc.pEventIdk = seedProc.pEventIdk
        evProc.pEventCurrent = seedProc.pEventCurrent
        evProc.evStateBits = seedProc.evStateBits
        evProc.activeTextType = seedRow.u8(0x42)
        evProc.proc!!.scrCur = 5
        evProc.proc!!.idleCb = ProcFunc { events.onUpdate(it.state as EventEngineProc) }

        val inputs = run.inputs
        for (step in 18229..18386) {
            keys.update(inputs[step - 1])
            clock = step
            if (step != LAG_FRAME + 1) {
                sprites.clear()
                engine.run(engine.root(3))
            }
            val snapEngine = trace.at(step).engine!!
            val capProcs = ProcArrayDump.ofWatch(watch, step, names)
            assertEquals(snapEngine.pEventCurrent, evProc.pEventCurrent, "pEventCurrent at f$step")
            assertEquals(
                capProcs.find("ProcScr_StdEventEngine")!!.u8(0x42),
                evProc.activeTextType,
                "textType at f$step",
            )
            val capBox = capProcs.find("gProcScr_BoxDialogue")
            assertEquals(capBox != null, host.boxDialogueExists(), "boxDialogueExists at f$step")
            val capWait = capProcs.find("gProcScr_TalkWaitForInput")
            val myWait = engine.find(scene.talk.waitForInputScript)
            assertEquals(capWait != null, myWait != null, "TalkWaitForInput at f$step")
            if (capWait != null && myWait != null) {
                assertEquals(capWait.scrCur, myWait.scrCur, "TalkWaitForInput scrCur at f$step")
            }
            val dumpTag = "r%05d".format(step)
            if (step in 18240..18370 && step != LAG_FRAME && run.dumps.containsKey(dumpTag)) {
                assertEquals(
                    capturePool(run.region(dumpTag, "ewram"), run.region(dumpTag, "iwram")),
                    ownPool(sprites),
                    "layer 2 box OAM sprites at $dumpTag",
                )
            }
        }

        // Config 0x110 and open/close/blip sounds fired.
        assertEquals(0x110, box.getDialogueBoxConfig(), "config 0x110")
        assertEquals(1, sounds.count { it == SONG_2E6 }, "open sound")
        assertEquals(1, sounds.count { it == SONG_2E7 }, "close sound")
        assertTrue(sounds.any { it == 0x2E5 }, "yellow box text blip")

        // Palette bank 0x15 matches r18240 and f18600.
        val palCap = run.region("f18600", "pal")
        val ew18240 = run.region("r18240", "ewram")
        for (i in 0 until 16) {
            val got = hw.palette[0x15 * 16 + i].toInt() and 0xFFFF
            assertEquals(u16(palCap, 0x15 * 32 + 2 * i), got, "f18600 pal 0x15[$i]")
            assertEquals(u16(ew18240, 0x228A8 + 0x15 * 32 + 2 * i), got, "r18240 pal 0x15[$i]")
        }

        // Yellow box decompressed blocks (1..5) in OBJ VRAM match f18600 (and 1..4 match f18550).
        val vram18550 = run.region("f18550", "vram")
        val vram18600 = run.region("f18600", "vram")
        for ((idx, range) in listOf(
            1 to (0x13360 until 0x13400),
            2 to (0x13760 until 0x13800),
            3 to (0x13B60 until 0x13C00),
            4 to (0x13F80 until 0x14000),
            5 to (0x14380 until 0x14400),
        )) {
            for (addr in range) {
                assertEquals(vram18600[addr], hw.vram[addr], "box block $idx VRAM 0x${addr.toString(16)}")
                if (idx <= 4) {
                    assertEquals(vram18550[addr], hw.vram[addr], "f18550 block $idx 0x${addr.toString(16)}")
                }
            }
        }

        // Teardown cleared strips 0, 1, 4 matching f18550 VRAM.
        scene.text.setTextFont(box.font)
        for ((i, t) in box.texts.withIndex()) {
            if (i == 2 || i == 3) continue
            val base = scene.text.getTextDrawDest(t.apply { x = 0 }) - 0x06000000
            for (row in 0..1) {
                for (o in 0 until 0x360 step 4) {
                    val a = base + row * 0x400 + o
                    assertEquals(word(vram18550, a), word(hw.vram, a), "strip $i row $row +$o")
                }
            }
        }
    }

    @Test
    fun `live Fe8Boot realTitleMenu renders Easy tutorial popup non-black`() {
        val romFile = File(
            System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
            "baserom.gba",
        )
        assumeTrue(romFile.isFile, "ROM not present")
        val rom = RomView.ofRom(romFile.readBytes())
        var rawKeys = 0
        val boot = Fe8Boot(
            rom,
            { rawKeys },
            RngService(),
            realTitleMenu = true,
        )

        fun step(keys: Int = 0) {
            rawKeys = keys
            boot.frame()
        }

        // 1. Advance boot screens / op anim / title to ProcScr_SaveMenu (label 2, main list).
        var guard = 0
        while (guard++ < 2500) {
            val menu = boot.engine.procs.firstOrNull { it.script?.name == "ProcScr_SaveMenu" }
            val fadeIn = boot.engine.procs.any { it.script?.name == "ProcScr_BmFadeIN" }
            if (menu != null && !fadeIn && (menu.state as SaveMenuState).jumpLabel == 2 &&
                menu.idleCb != null
            ) {
                break
            }
            step(if (guard % 8 in 2..3) KEY_A else 0)
        }
        assertTrue(
            boot.engine.procs.any { it.script?.name == "ProcScr_SaveMenu" },
            "reached title SaveMenu",
        )

        // 2. Empty SRAM defaults to New Game; A opens difficulty select (default 0 = Easy); A starts.
        step(KEY_A)
        repeat(40) { step(0) }
        assertTrue(
            boot.engine.procs.any { it.script?.name == "ProcScr_NewGameDifficultySelect" },
            "entered difficulty select",
        )
        step(KEY_A)

        // 3. Advance Prologue opening (A skips talk/waits, never START) until BoxDialogue starts.
        guard = 0
        while (guard++ < 18000 && boot.engine.procs.none { it.script?.name == "gProcScr_BoxDialogue" }) {
            val press = if (guard % 8 == 0) KEY_A else 0
            step(press)
        }
        assertTrue(
            boot.engine.procs.any { it.script?.name == "gProcScr_BoxDialogue" },
            "Easy tutorial BoxDialogue started",
        )

        // 4. Let page 1 finish drawing and wait at gProcScr_TalkWaitForInput, then render.
        guard = 0
        while (guard++ < 600 && boot.engine.procs.none { it.script?.name == "gProcScr_TalkWaitForInput" }) {
            step(0)
        }
        assertTrue(
            boot.engine.procs.any { it.script?.name == "gProcScr_TalkWaitForInput" },
            "page 1 reached TalkWaitForInput",
        )
        step(0)
        boot.render()

        // 5. Verify hardware VRAM, OBJ palette 0x15, OAM box sprites, and non-black rendered pixels.
        val hw = boot.ui.env.hardware
        val expectedPal = rom.pal(0x0859EF80, 16) // gPal_YellowTextBox
        for (i in 0 until 16) {
            assertEquals(expectedPal[i], hw.palette[0x15 * 16 + i], "OBJ palette bank 5[$i]")
        }
        val expectedVram = ByteArray(BgHardware.VRAM_SIZE)
        for ((src, dst) in listOf(
            0x08A029A8 to 0x13360,
            0x08A02A1C to 0x13760,
            0x08A02A94 to 0x13B60,
            0x08A02B3C to 0x13F80,
            0x08A02BAC to 0x14380,
        )) {
            val size = rom.decompressInto(src, expectedVram, dst)
            for (k in 0 until size) {
                assertEquals(
                    expectedVram[dst + k],
                    hw.vram[dst + k],
                    "yellow box VRAM byte 0x${(dst + k).toString(16)}",
                )
            }
        }
        val oam = boot.loop.oam.oam
        val boxOamCount = (0 until 128).count { idx ->
            val a0 = oam[idx * 4].toInt() and 0xFFFF
            val a2 = oam[idx * 4 + 2].toInt() and 0xFFFF
            (a0 and 0x300) != 0x200 && (a2 and 0xF000) == 0x5000
        }
        assertTrue(boxOamCount > 0, "OAM contains box sprites using palette bank 5")

        // Convert yellow box palette colors (BGR555 -> ARGB) and verify rendered pixels inside box.
        val boxColors = (1 until 16).map { idx ->
            FrameBuffer.bgr555ToArgb(hw.palette[0x15 * 16 + idx].toInt() and 0xFFFF)
        }.toSet()
        var nonBlack = 0
        var yellowMatches = 0
        for (y in 40..120) {
            for (x in 32..208) {
                val px = boot.screen[x, y]
                if ((px and 0x00FFFFFF) != 0) nonBlack++
                if (px in boxColors) yellowMatches++
            }
        }
        assertTrue(nonBlack > 1000, "box region rendered non-black ($nonBlack px)")
        assertTrue(yellowMatches > 500, "box region shows yellow box palette ($yellowMatches px)")

        // 6. Advance all [A] waits with A until the box closes and EventDisplayCursor starts.
        guard = 0
        while (guard++ < 1000 && boot.engine.procs.any { it.script?.name == "gProcScr_BoxDialogue" }) {
            val wait = boot.engine.procs.firstOrNull { it.script?.name == "gProcScr_TalkWaitForInput" }
            if (wait != null && wait.sleepTime == 0 && wait.scrCur < 3) {
                step(KEY_A)
                step(0)
            } else {
                step(0)
            }
        }
        assertFalse(
            boot.engine.procs.any { it.script?.name == "gProcScr_BoxDialogue" },
            "BoxDialogue closed cleanly after A",
        )
        guard = 0
        while (guard++ < 10 &&
            boot.engine.procs.none { it.script?.name == "ProcScr_EventDisplayCursor" }
        ) {
            step(0)
        }
        assertTrue(
            boot.engine.procs.any { it.script?.name == "ProcScr_EventDisplayCursor" },
            "event resumed after Event1D_WaitForLockTalk",
        )
    }

    private fun isBoxAttr(a2: Int): Boolean = a2 and 0xF000 == 0x5000

    private fun capturePool(ewram: ByteArray, iwram: ByteArray): List<List<Int>> {
        val allocIt = GbaMem.u32(iwram, GbaMem.IWRAM, 0x03004970)
        var addr = word(ewram, 0x0202A58C - GbaMem.EWRAM + 2 * 0x10)
        val out = ArrayList<List<Int>>()
        while (addr in 0x02029D8C until allocIt) {
            val base = addr - GbaMem.EWRAM
            if (isBoxAttr(u16(ewram, base + 8))) {
                out += listOf(
                    u16(ewram, base + 4).toShort().toInt(), u16(ewram, base + 6).toShort().toInt(),
                    u16(ewram, base + 8), word(ewram, base + 0x0C),
                )
            }
            addr = word(ewram, base)
        }
        return out
    }

    private fun ownPool(layers: SpriteLayers): List<List<Int>> {
        val out = ArrayList<List<Int>>()
        var e = layers.layers[2].next
        while (e != null && e in layers.pool) {
            if (isBoxAttr(e.oam2)) out += listOf(e.oam1, e.oam0, e.oam2, e.obj!!.id)
            e = e.next
        }
        return out
    }

    internal fun window(
        firstFrame: Int,
        last: Int,
        confDump: Int,
        lagFrames: Set<Int> = setOf(LAG_FRAME),
        midCallFrames: Set<Int> = setOf(MID_CALL_FRAME),
        scriptBehindFrames: Set<Int> = emptySet(),
        scanBack: Int = 0,
        minTextFrames: Int = 100,
        minWaitFrames: Int = 50,
    ) {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val romFile = File(
            System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
            "baserom.gba",
        )
        assumeTrue(romFile.isFile, "ROM not present")
        val run = ref.run(RUN)
        val confName = "r$confDump"
        assumeTrue(run.dumps.containsKey(confName), "no $confName dump")
        val watch = run.watch("procs")
        // A box that started up to `scanBack` frames before the window is followed from its start.
        val first = (firstFrame - scanBack..last).first {
            scanBack == 0 ||
                ProcArrayDump.ofWatch(watch, it, names).find("gProcScr_BoxDialogue") != null
        }
        val rom = RomView.ofRom(romFile.readBytes()).wholeRomBytes()
        val engine = ProcEngine()
        val textSystem = TextSystem(rom, TextVram(), Fe8Text.CONFIG)
        textSystem.resetText()
        val messages = MsgStrings(
            rom,
            MsgHuffman(
                rom,
                0x0815A72C - 0x08000000,
                word(rom, 0x0815D488 - 0x08000000) and 0x01FFFFFF,
            ),
            0x0815D48C - 0x08000000,
        )
        val layers = SpriteLayers()
        var now = first
        val inputs = run.inputs
        fun newKeysAt(f: Int): Int = inputs[f] and inputs[f - 1].inv()
        val box = BoxDialogue(
            engine, textSystem, messages, newKeys = { newKeysAt(now) },
            view = RomView.ofRom(rom), layers = layers,
        )
        val waitScript = ProcScript(
            "gProcScr_TalkWaitForInput",
            listOf(
                ProcScripts.mark(5),
                ProcScripts.sleep(8),
                ProcScripts.repeat(
                    ProcFunc { if (newKeysAt(now) and 0xF3 != 0) engine.breakProc(it) },
                ),
                ProcScripts.sleep(1),
                ProcScripts.end(),
            ),
        )
        box.hooks.startTalkWaitForInput = { p, _, _ -> engine.startBlocking(waitScript, p) }
        fun dump(step: Int) = ProcArrayDump.ofWatch(watch, step, names)
        // unk_4c of the first text proc row in its loop is the text speed of the box.
        val speed = (first..last).firstNotNullOf {
            dump(it).find("ProcScr_BoxDialogueDrawTextExt")?.takeIf { r -> r.scrCur == 4 }
                ?.u16(0x4C)
        }
        box.hooks.textDisplaySpeed = { speed }
        val start = dump(first).find("gProcScr_BoxDialogue")!!
        val boxProc = box.startBoxDialogue(start.u32(0x2C), start.u32(0x30), start.u16(0x34))
        box.setDialogueBoxConfig(u16(run.region(confName, "ewram"), CONF + 0x42))
        var textBase = 0
        var waitFrames = 0
        var textFrames = 0
        for (step in first..last) {
            now = step
            val d = dump(step)
            val boxRow = d.find("gProcScr_BoxDialogue")
            assertEquals(boxRow != null, engine.count(box.script) == 1, "box proc at f$step")
            if (boxRow != null) {
                assertEquals(boxRow.scrCur, boxProc.scrCur, "box script position at f$step")
            }
            assertEquals(
                d.find("ProcScr_TalkBoxIdle") != null,
                engine.count(box.talkBoxIdleScript) == 1,
                "idle proc at f$step",
            )
            assertEquals(
                d.find("gUnknown_08A01800") != null,
                engine.count(box.textDelayScript) == 1,
                "gUnknown_08A01800 at f$step",
            )
            val merge = d.find("ProcScr_MergeBoxDialogue")
            val mergeProc = engine.find(box.mergeScript)
            assertEquals(merge != null, mergeProc != null, "merge proc at f$step")
            if (merge != null && mergeProc != null) {
                assertEquals(merge.scrCur, mergeProc.scrCur, "merge script position at f$step")
                val s = mergeProc.state as HelpBoxState
                assertEquals(merge.u16(0x48).toShort().toInt(), s.timer, "merge timer at f$step")
            }
            var skipRest = false
            val textRow = d.find("ProcScr_BoxDialogueDrawTextExt")
            val textProc = engine.find(box.drawTextExtScript)
            assertEquals(textRow != null, textProc != null, "text proc at f$step")
            if (textRow != null && textProc != null) {
                if (textBase == 0) {
                    textBase = textRow.u32(0x2C)
                }
                val t = textProc.state as BoxDialogueTextState
                if (step !in scriptBehindFrames) {
                    assertEquals(textRow.scrCur, textProc.scrCur, "text script position at f$step")
                }
                if (step in midCallFrames) {
                    // The snapshot caught the A-press call (up to 0x80 characters) half done:
                    // the drawn prefix of the page is shorter than what the finished call drew.
                    val cap = textRow.u32(0x2C) - textBase
                    assertTrue(cap in 1 until t.strPos, "mid-call str $cap < ${t.strPos} at f$step")
                    assertEquals(textRow.u16(0x4E), t.charsPerStep, "unk_4e at f$step")
                    textFrames++
                    skipRest = true
                }
                if (!skipRest) assertEquals(textRow.u32(0x2C) - textBase, t.strPos, "str at f$step")
                if (!skipRest) {
                    assertEquals(textRow.u16(0x48), t.currentLine, "current_line at f$step")
                    assertEquals(textRow.u16(0x4E), t.charsPerStep, "unk_4e at f$step")
                    // x_offset is stale memory on the first frame (the state is not cleared at
                    // start).
                    if (textFrames > 0 && step !in lagFrames) {
                        assertEquals(textRow.u8(0x52), t.xOffset, "x_offset at f$step")
                    }
                    textFrames++
                }
            }
            val wait = d.find("gProcScr_TalkWaitForInput")
            val waitProc = engine.find(waitScript)
            if (step !in midCallFrames) {
                assertEquals(wait != null, waitProc != null, "page wait proc at f$step")
            }
            if (step in midCallFrames) {
                // The [A] that starts the wait is the end of the call the snapshot caught half done.
                assertEquals(null, wait, "capture has no page wait yet at f$step")
            } else if (wait != null && waitProc != null) {
                assertEquals(wait.scrCur, waitProc.scrCur, "page wait position at f$step")
                waitFrames++
            }
            if (step !in lagFrames && step !in midCallFrames) {
                layers.clear()
                engine.run(engine.root(3))
            }
        }
        assertTrue(textFrames > minTextFrames, "the text proc was compared per frame")
        assertTrue(waitFrames >= minWaitFrames, "the page waits were compared")
        assertEquals(0, engine.count(box.script), "the box proc has ended")
    }

    private companion object {
        const val RUN = "ram_trace_newgame_easy"

        /** The capture's main loop skipped a frame here (the proc tree did not run). */
        const val LAG_FRAME = 18240

        /**
         * The A press at f18569 starts a call of `BoxDialogueInterpreter_Main` with the 0x80
         * character budget. The capture's f18570 snapshot is in the middle of it (the drawing
         * overran the vblank: `gGameClock` still ticks once per vblank, f18569..18573 =
         * 17439..17443, and the page is 38 chars in at f18570 and 52 at f18571, which the
         * budget-1 slow path of f18571 (`unk_4e` = 1, no keys, `unk_4a` timer) cannot draw).
         * The call ended during the next vblank period, so that frame's logic run is missing: the
         * merge timer at f18571 is one lower than after two runs. The port runs once for both.
         */
        const val MID_CALL_FRAME = 18570
        const val CONF = 0x0203E7E8 - 0x02000000
        const val EWRAM = 0x02000000
        const val PLAY_ST = 0x0202BCF0
        const val KEY_A = 0x0001
        const val SONG_2E6 = 0x2E6
        const val SONG_2E7 = 0x2E7
    }
}
