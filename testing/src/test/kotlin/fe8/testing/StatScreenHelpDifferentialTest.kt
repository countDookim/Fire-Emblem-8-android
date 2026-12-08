package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ItemInfo
import fe8.game.bm.PlaySt
import fe8.game.bm.SupportReliance
import fe8.game.bm.UnitTable
import fe8.game.statscreen.StatScreenHelp
import fe8.game.statscreen.StatScreenState
import fe8.game.text.Fe8Text
import fe8.game.ui.HelpBox
import fe8.game.ui.HelpBoxExtInfo
import fe8.game.ui.HelpBoxInfo
import fe8.game.ui.HelpBoxMoveCtrl
import fe8.game.ui.HelpBoxMoveState
import fe8.game.ui.HelpBoxState
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.MsgSpecialPrefix
import fe8.game.ui.UiHand
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gba.testkit.WatchTrace
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.render.BgHardware
import gbafe.render.OamBuffer
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * Differential verification of `IS-2d` ([StatScreenHelp]) against
 * `ram_trace_prologue_statscreen` (`IS-cap1`) Window A (`f1565..1781`, Seth Page 0) and
 * Window B (`f1825..1961`, Seth Page 1), driven purely by `StatScreenHelp` + `HelpBoxMoveCtrl` +
 * `HelpBox` + `HelpBoxExtInfo` with real `keys` watch inputs.
 *
 * Includes an untagged synthetic unit test covering uncaptured branches (`PAGE_2`, non-null
 * `state.help`, `UNIT_STATUS_*`, magic rank `MSG_547` / `MSG_565..MSG_568`, `MSG_6BE` fallback,
 * `HbRedirect_SSItem` empty-slot skip, `canMoveRight`, and `HbRedirect_SSSupports`).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class StatScreenHelpDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private var rom: RomView? = null

    @AfterAll
    fun releaseReferenceData() {
        rom = null
    }

    private class Rig(
        val engine: ProcEngine,
        val layers: SpriteLayers,
        val oam: OamBuffer,
        val vram: TextVram,
        val state: StatScreenState,
        val units: UnitTable,
        val playSt: PlaySt,
        val box: HelpBox,
        val uiHand: UiHand,
        val ctrl: HelpBoxMoveCtrl,
        val ssHelp: StatScreenHelp,
        val sounds: MutableList<Int>,
        var repeatedKeys: Int = 0,
        var newKeys: Int = 0,
        var clock: Int = 0,
    )

    private fun newRig(view: RomView): Rig {
        val romBytes = view.wholeRomBytes()
        val engine = ProcEngine().also { it.init() }
        val hardware = BgHardware()
        val layers = SpriteLayers()
        val oam = OamBuffer()
        val vram = TextVram()
        val textSystem = TextSystem(romBytes, vram, Fe8Text.CONFIG)
        textSystem.resetText()
        val messages = MsgStrings(
            romBytes,
            MsgHuffman(
                romBytes,
                0x0815A72C - 0x08000000,
                u32(romBytes, 0x0815D488 - 0x08000000) and 0x01FFFFFF,
            ),
            0x0815D48C - 0x08000000,
        )
        val prompt = HelpPromptSprite(engine, layers, hardware, view)
        val playSt = PlaySt().apply { textSpeed = 1 }
        val specialPrefix = MsgSpecialPrefix(view, messages, playSt) { 0 }
        val sounds = ArrayList<Int>()
        val itemInfo = ItemInfo(view)
        val box = HelpBox(
            engine, layers, hardware, view, textSystem, prompt, messages,
            textSpeed = { playSt.textSpeed },
        )
        box.hooks.playSoundEffect = { sounds += it }
        box.hooks.stringInsertSpecialPrefix = specialPrefix::stringInsertSpecialPrefixByCtrl
        HelpBoxExtInfo(itemInfo, messages, textSystem).wireExtInfo(box)
        val uiHand = UiHand(view, layers)
        lateinit var rig: Rig
        val ctrl = HelpBoxMoveCtrl(
            engine,
            box,
            uiHand,
            HelpBoxMoveCtrl.Hooks(
                newKeys = { rig.newKeys },
                repeatedKeys = { rig.repeatedKeys },
                gameClock = { rig.clock },
                playSoundEffect = { sounds += it },
            ),
        )
        val state = StatScreenState()
        val units = UnitTable(view)
        val supportReliance = SupportReliance(view, units, playSt)
        val ssHelp = StatScreenHelp(
            state = state,
            helpBox = box,
            moveCtrl = ctrl,
            rom = view,
            units = units,
            itemInfo = itemInfo,
            supportReliance = supportReliance,
        )
        rig = Rig(
            engine, layers, oam, vram, state, units, playSt, box, uiHand, ctrl, ssHelp, sounds,
        )
        return rig
    }

    private fun romView(): RomView {
        val romFile = File(
            System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
            "baserom.gba",
        )
        assumeTrue(romFile.isFile, "ROM not present")
        return rom ?: RomView.ofRom(romFile.readBytes()).also { rom = it }
    }

    @Test
    @VerifiesPort(
        "StartStatScreenHelp",
        "HbPopulate_SSItem",
        "HbPopulate_SSStatus",
        "HbPopulate_SSPower",
        "HbRedirect_SSItem",
        "HbPopulate_SSCharacter",
        "HbPopulate_SSClass",
    )
    fun `window A page 0 and window B page 1 stat-screen help match IS-cap1`() {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val view = romView()
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val run = ref.run(RUN)
        assumeTrue(run.hasWatch("procs"), "$RUN has no procs watch")
        assumeTrue(run.hasWatch("keys"), "$RUN has no keys watch")
        assumeTrue(run.hasWatch("oam"), "$RUN has no oam watch")
        assumeTrue(run.hasWatch("helpbox"), "$RUN has no helpbox watch")
        assumeTrue(run.hasWatch("statscreen"), "$RUN has no statscreen watch")

        val procs = run.watch("procs")
        val keys = run.watch("keys")
        val oamWatch = run.watch("oam")
        val helpboxWatch = run.watch("helpbox")
        val statscreen = run.watch("statscreen")
        val iw1565 = run.region("r01565", "iwram")
        val clockDelta = u32(iw1565, ADDR_G_GAME_CLOCK - GbaMem.IWRAM) - 1565

        // Window A (f1565..1781): Seth Page 0 (`StartStatScreenHelp(0, parent)`).
        val rigA = newRig(view)
        val ew1565 = run.region("r01565", "ewram")
        rigA.units.loadFrom(ew1565)
        val unitAddrA = statscreen.u32(1565, SS_UNIT)
        rigA.state.unit = u8(ew1565, unitAddrA - EWRAM + UNIT_INDEX)
        rigA.state.help = null
        assertEquals(0, statscreen.u32(1564, SS_HELP), "gStatScreen.help null at f1564")

        val ssProcA = rigA.engine.start(
            ProcScript("gProcScr_StatScreen", listOf(block())) { Any() },
            2,
        )
        verifyHelpWindow(
            rig = rigA,
            view = view,
            run = run,
            statScreenProc = ssProcA,
            pageId = StatScreenState.PAGE_0,
            expectedInitialHelp = rigA.ssHelp.helpInfoSs0Pow,
            procs = procs,
            keys = keys,
            oamWatch = oamWatch,
            helpboxWatch = helpboxWatch,
            statscreen = statscreen,
            names = names,
            first = 1565,
            resumeStep = 1777,
            last = 1781,
            clockDelta = clockDelta,
            settledVramSteps = setOf(1590, 1620, 1650, 1680, 1710, 1740, 1770),
        )
        assertEquals(
            listOf(
                0x70,
                HelpBoxMoveCtrl.SONG_SE_SYS_CURSOR_LR1,
                HelpBoxMoveCtrl.SONG_SE_SYS_CURSOR_LR1,
                HelpBoxMoveCtrl.SONG_SE_SYS_CURSOR_LR1,
                HelpBoxMoveCtrl.SONG_SE_SYS_CURSOR_LR1,
                HelpBoxMoveCtrl.SONG_SE_SYS_CURSOR_LR1,
                HelpBoxMoveCtrl.SONG_SE_SYS_CURSOR_LR1,
                0x71,
            ),
            rigA.sounds,
            "Window A SFX sequence",
        )

        // Window B (f1825..1961): Seth Page 1 (`StartStatScreenHelp(1, parent)`).
        val rigB = newRig(view)
        val ew1825 = run.region("r01825", "ewram")
        rigB.units.loadFrom(ew1825)
        val unitAddrB = statscreen.u32(1825, SS_UNIT)
        rigB.state.unit = u8(ew1825, unitAddrB - EWRAM + UNIT_INDEX)
        rigB.state.help = null
        assertEquals(0, statscreen.u32(1824, SS_HELP), "gStatScreen.help null at f1824")

        // Carry over prior UiHand smoothing state from end of Window A (r01825).
        rigB.uiHand.prevX = s16(ew1825, ADDR_S_PREV_HAND - EWRAM)
        rigB.uiHand.prevY = s16(ew1825, ADDR_S_PREV_HAND + 2 - EWRAM)
        rigB.uiHand.prevClockFrame = u32(ew1825, ADDR_S_PREV_HAND_CLOCK - EWRAM)

        val ssProcB = rigB.engine.start(
            ProcScript("gProcScr_StatScreen", listOf(block())) { Any() },
            2,
        )
        verifyHelpWindow(
            rig = rigB,
            view = view,
            run = run,
            statScreenProc = ssProcB,
            pageId = StatScreenState.PAGE_1,
            expectedInitialHelp = rigB.ssHelp.helpInfoSs1Item0,
            procs = procs,
            keys = keys,
            oamWatch = oamWatch,
            helpboxWatch = helpboxWatch,
            statscreen = statscreen,
            names = names,
            first = 1825,
            resumeStep = 1957,
            last = 1961,
            clockDelta = clockDelta,
            settledVramSteps = setOf(1850, 1880, 1950),
        )
        assertEquals(
            listOf(
                0x70,
                HelpBoxMoveCtrl.SONG_SE_SYS_CURSOR_LR1,
                HelpBoxMoveCtrl.SONG_SE_SYS_CURSOR_LR1,
                0x71,
            ),
            rigB.sounds,
            "Window B SFX sequence",
        )
    }

    private fun verifyHelpWindow(
        rig: Rig,
        view: RomView,
        run: ReferenceData.Run,
        statScreenProc: Proc,
        pageId: Int,
        expectedInitialHelp: HelpBoxInfo,
        procs: WatchTrace,
        keys: WatchTrace,
        oamWatch: WatchTrace,
        helpboxWatch: WatchTrace,
        statscreen: WatchTrace,
        names: Map<Int, String>,
        first: Int,
        resumeStep: Int,
        last: Int,
        clockDelta: Int,
        settledVramSteps: Set<Int>,
    ) {
        val ownStrip = ByteArray(8)
        for (step in first..last) {
            rig.clock = step + clockDelta
            rig.repeatedKeys = keys.u16(step, KEYS_REPEATED)
            rig.newKeys = keys.u16(step, KEYS_NEW)
            rig.layers.clear()
            rig.oam.syncHi()
            rig.oam.hiPut = 0

            if (step == first) {
                rig.ssHelp.startStatScreenHelp(pageId, statScreenProc)
                rig.engine.run(rig.engine.root(2))
            } else {
                rig.engine.run(rig.engine.root(2))
                rig.engine.run(rig.engine.root(3))
            }

            rig.layers.pushLayerObjects(0) { entry ->
                rig.oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
            }
            rig.layers.pushLayerObjects(2) { entry ->
                rig.oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
            }

            val dump = ProcArrayDump.ofWatch(procs, step, names)
            val capSs = dump.find("gProcScr_StatScreen")!!
            assertEquals(capSs.u8(0x28), statScreenProc.lockCnt, "statScreen lockCnt f$step")

            // Compare gHelpBoxSt.oam2_base (`0x5180`) and text strips every frame.
            assertEquals(EXPECTED_OAM2_BASE, rig.box.oam2Base, "HelpBox.oam2Base f$step")
            assertEquals(
                helpboxWatch.u16(step, 0x30),
                rig.box.oam2Base,
                "gHelpBoxSt.oam2_base f$step",
            )
            for ((i, strip) in rig.box.texts.withIndex()) {
                strip.serialize(ownStrip, 0)
                val at = 0x18 + i * 8
                assertEquals(
                    (0 until 8).map { helpboxWatch.u8(step, at + it) },
                    (0 until 8).map { ownStrip[it].toInt() and 0xFF },
                    "gHelpBoxSt.text[$i] f$step",
                )
            }

            // Compare gStatScreen.help (`state.help` before resume, `getLastHelpBoxInfo` after).
            val capHelpAddr = statscreen.u32(step, SS_HELP)
            val capHelpX = view.u8(capHelpAddr + OFF_INFO_X)
            val capHelpY = view.u8(capHelpAddr + OFF_INFO_Y)
            if (step < resumeStep) {
                assertSame(expectedInitialHelp, rig.state.help, "gStatScreen.help f$step")
                assertEquals(capHelpX, rig.state.help!!.xDisplay, "gStatScreen.help x f$step")
                assertEquals(capHelpY, rig.state.help!!.yDisplay, "gStatScreen.help y f$step")
            } else {
                val resumed = rig.box.getLastHelpBoxInfo()!!
                assertEquals(capHelpX, resumed.xDisplay, "resumed gStatScreen.help x f$step")
                assertEquals(capHelpY, resumed.yDisplay, "resumed gStatScreen.help y f$step")
            }

            // Compare gProcScr_HelpBoxMoveCtrl (`moveKey`, node `xDisplay`/`yDisplay`).
            val capMv = dump.find(MOVE_CTRL)
            val ownMv = rig.engine.find(rig.ctrl.script)
            if (capMv == null) {
                assertNull(ownMv, "moveCtrl ended f$step")
            } else {
                assertNotNull(ownMv, "moveCtrl active f$step")
                assertEquals(capMv.scrCur, ownMv!!.scrCur, "moveCtrl scrCur f$step")
                val mvState = ownMv.state as HelpBoxMoveState
                val capMvInfo = capMv.u32(0x2C)
                assertEquals(
                    view.u8(capMvInfo + OFF_INFO_X),
                    mvState.info!!.xDisplay,
                    "moveCtrl node xDisplay f$step",
                )
                assertEquals(
                    view.u8(capMvInfo + OFF_INFO_Y),
                    mvState.info!!.yDisplay,
                    "moveCtrl node yDisplay f$step",
                )
                assertEquals(capMv.u16(0x50), mvState.moveKey, "moveCtrl moveKey f$step")
            }

            // Compare gProcScr_HelpBox (`xBox..hBoxFinal`, `msgId`, `item`, `timer`, node coords).
            val capHb = dump.find(BOX)
            val ownHb = rig.engine.find(rig.box.script)
            if (capHb == null) {
                assertNull(ownHb, "helpBox ended f$step")
            } else {
                assertNotNull(ownHb, "helpBox active f$step")
                assertEquals(capHb.scrCur, ownHb!!.scrCur, "helpBox scrCur f$step")
                val s = ownHb.state as HelpBoxState
                val capHbInfo = capHb.u32(0x2C)
                assertEquals(
                    view.u8(capHbInfo + OFF_INFO_X),
                    s.info!!.xDisplay,
                    "helpBox node xDisplay f$step",
                )
                assertEquals(
                    view.u8(capHbInfo + OFF_INFO_Y),
                    s.info!!.yDisplay,
                    "helpBox node yDisplay f$step",
                )
                assertEquals(
                    listOf(
                        0x38, 0x3A, 0x3C, 0x3E, 0x40, 0x42,
                        0x44, 0x46, 0x48, 0x4A, 0x4C, 0x4E,
                    ).map { capHb.u16(it) },
                    listOf(
                        s.xBoxInit, s.yBoxInit, s.xBoxFinal, s.yBoxFinal, s.wBoxInit, s.hBoxInit,
                        s.wBoxFinal, s.hBoxFinal, s.timer, s.timerMax, s.msgId, s.item,
                    ).map { it and 0xFFFF },
                    "helpBox fields f$step",
                )
                if (capHb.scrCur > 1) {
                    assertEquals(
                        listOf(0x30, 0x32, 0x34, 0x36).map { capHb.u16(it) },
                        listOf(s.xBox, s.yBox, s.wBox, s.hBox).map { it and 0xFFFF },
                        "helpBox rect f$step",
                    )
                }
            }

            if (step > first && step + 1 <= last) {
                val ownHand = findOwnUiHand(rig.oam)
                val capHand = findCapUiHand(oamWatch.step(step + 1))
                assertEquals(capHand, ownHand, "UiHand OAM f$step -> f${step + 1}")
            }

            if (step in settledVramSteps) {
                val vramDump = run.region("f%05d".format(step), "vram")
                checkStrips(vramDump, rig.vram.vram, step)
            }
        }
    }

    @Test
    fun `uncaptured page 2, status, power, character fallback, and item redirect branches work`() {
        val view = romView()
        val rig = newRig(view)
        val unitId = 1
        val unitOff = rig.units.unitOffset(unitId)
        val charData = 0x08803D64 // Eirika CharacterData
        val classData = 0x08807164 // Eirika Lord ClassData
        put32(rig.units.bytes, unitOff + 0x00, charData)
        put32(rig.units.bytes, unitOff + 0x04, classData)
        rig.units.bytes[unitOff + UnitTable.OFF_INDEX] = unitId.toByte()
        rig.state.unit = unitId

        // 1. StartStatScreenHelp PAGE_2 and non-null state.help reuse.
        val parent = rig.engine.start(ProcScript("Parent", listOf(block())) { Any() }, 2)
        rig.state.help = null
        rig.ssHelp.startStatScreenHelp(StatScreenState.PAGE_2, parent)
        assertSame(rig.ssHelp.helpInfoSs2Rank0, rig.state.help)
        assertEquals(HelpBox.OBJ_VRAM0.let { 0x5180 }, rig.box.oam2Base)

        val customHelp = HelpBoxInfo(105, 40, 0x548)
        rig.state.help = customHelp
        rig.ssHelp.startStatScreenHelp(StatScreenState.PAGE_0, parent)
        assertSame(customHelp, rig.state.help)

        // 2. HbPopulate_SSStatus across all UNIT_STATUS_* codes.
        val hbState = HelpBoxState()
        val expectedStatuses = mapOf(
            0 to 0x552,
            1 to 0x553,
            2 to 0x554,
            3 to 0x556,
            4 to 0x555,
            5 to 0x558,
            6 to 0x559,
            7 to 0x55A,
            8 to 0x55B,
            11 to 0x557,
            13 to 0x557,
        )
        for ((status, expectedMsg) in expectedStatuses) {
            rig.units.bytes[unitOff + UnitTable.OFF_STATUS] = (status or 0x50).toByte()
            rig.ssHelp.hbPopulateSsStatus(hbState)
            assertEquals(expectedMsg, hbState.msgId, "status=$status")
        }

        // 3. HbPopulate_SSPower & HbPopulate_SSWExp non-magic vs magic rank.
        for (i in 0 until 8) {
            rig.units.bytes[unitOff + 0x28 + i] = 0
        }
        rig.units.bytes[unitOff + 0x28] = 1 // Sword rank -> non-magic
        rig.ssHelp.hbPopulateSsPower(hbState)
        assertEquals(0x546, hbState.msgId)
        for (slot in 0..3) {
            hbState.info = HelpBoxInfo(0, 0, slot)
            rig.ssHelp.hbPopulateSsWExp(hbState)
            assertEquals(0x561 + slot, hbState.msgId)
        }

        rig.units.bytes[unitOff + 0x28 + 4] = 1 // Staff rank -> magic
        rig.ssHelp.hbPopulateSsPower(hbState)
        assertEquals(0x547, hbState.msgId)
        for (slot in 0..3) {
            hbState.info = HelpBoxInfo(0, 0, slot)
            rig.ssHelp.hbPopulateSsWExp(hbState)
            assertEquals(0x565 + slot, hbState.msgId)
        }

        // 4. HbPopulate_SSCharacter zero-descTextId fallback to MSG_6BE.
        val zeroDescChar = findZeroDescCharacterData(view)
        put32(rig.units.bytes, unitOff + 0x00, zeroDescChar)
        rig.ssHelp.hbPopulateSsCharacter(hbState)
        assertEquals(0x6BE, hbState.msgId)

        // 5. HbRedirect_SSItem empty-slot skip and canMoveRight guard.
        for (slot in 0 until 5) {
            rig.units.bytes[unitOff + UnitTable.OFF_ITEMS + slot * 2] = 0
            rig.units.bytes[unitOff + UnitTable.OFF_ITEMS + slot * 2 + 1] = 0
        }
        val mvState = HelpBoxMoveState(rig.ssHelp.helpInfoSs1CharName, 0)
        assertFalse(rig.ctrl.tryRelocateHbRight(mvState), "canMoveRight blocked when items[0]==0")

        // Empty items[0] redirects left to helpInfoSs1CharName.
        mvState.info = rig.ssHelp.helpInfoSs1Item0
        mvState.moveKey = 0
        rig.ssHelp.hbRedirectSsItem(mvState)
        assertSame(rig.ssHelp.helpInfoSs1CharName, mvState.info)

        // Non-empty slot 0, empty slots 1..4: DPAD_DOWN goes to (118, 120).
        rig.units.bytes[unitOff + UnitTable.OFF_ITEMS] = 0x03
        rig.units.bytes[unitOff + UnitTable.OFF_ITEMS + 1] = 0x1E
        assertTrue(rig.ctrl.tryRelocateHbRight(mvState), "canMoveRight allowed when items[0]!=0")
        assertSame(rig.ssHelp.helpInfoSs1Item0, mvState.info)

        assertTrue(rig.ctrl.tryRelocateHbDown(mvState))
        assertEquals(118, mvState.info!!.xDisplay)
        assertEquals(120, mvState.info!!.yDisplay)

        // Page 0 Skl node has xDisplay=105, yDisplay=40.
        val powNode = rig.ssHelp.helpInfoSs0Pow
        assertEquals(105, powNode.adjDown!!.xDisplay)
        assertEquals(40, powNode.adjDown!!.yDisplay)

        // 6. HbRedirect_SSSupports skips when total support level is 0.
        val rank0 = rig.ssHelp.helpInfoSs2Rank0
        val rank1 = rank0.adjDown!!
        val supportsNode = rank1.adjDown!!
        assertEquals(128, supportsNode.xDisplay)
        assertEquals(64, supportsNode.yDisplay)

        mvState.info = rank1
        assertTrue(rig.ctrl.tryRelocateHbDown(mvState))
        assertEquals(24, mvState.info!!.xDisplay)
        assertEquals(80, mvState.info!!.yDisplay)

        mvState.info = supportsNode
        mvState.moveKey = HelpBoxMoveCtrl.DPAD_UP
        rig.ssHelp.hbRedirectSsSupports(mvState)
        assertSame(rank1, mvState.info)
    }

    private fun findZeroDescCharacterData(view: RomView): Int {
        val base = 0x08803D64
        for (i in 0 until 256) {
            val addr = base + i * 0x34
            if (view.u16(addr + 2) == 0) return addr
        }
        error("No CharacterData entry with zero descTextId found")
    }

    private fun checkStrips(capture: ByteArray, own: ByteArray, step: Int) {
        var nonBgPixels = 0
        for (strip in 0 until 3) {
            for (half in 0..1) {
                val at = DEFAULT_STRIP_VRAM_OFFSET + strip * 0x800 + half * 0x400
                for (k in 0 until STRIP_ROW_BYTES) {
                    val c = capture[at + k].toInt() and 0xFF
                    assertEquals(
                        c,
                        own[at + k].toInt() and 0xFF,
                        "strip $strip half $half +$k f$step",
                    )
                    if (c != 0x44) nonBgPixels++
                }
            }
        }
        assertTrue(nonBgPixels > 100, "rendered glyph pixels present in strips f$step")
    }

    private fun findOwnUiHand(oam: OamBuffer): List<Int>? {
        for (i in 0 until oam.hiPut / 4) {
            val a0 = oam.buffer[i * 4].toInt() and 0xFFFF
            val a1 = oam.buffer[i * 4 + 1].toInt() and 0xFFFF
            val a2 = oam.buffer[i * 4 + 2].toInt() and 0xFFFF
            if ((a0 and 0x0300) != 0x0200 && a2 == 0 && (a1 and 0xC000) == 0x4000) {
                var x = a1 and 0x1FF
                if (x >= 256) x -= 512
                return listOf(x, a0 and 0xFF, a2)
            }
        }
        return null
    }

    private fun findCapUiHand(oam: ByteArray): List<Int>? {
        for (i in 0 until 128) {
            val a0 = u16(oam, i * 8)
            if ((a0 and 0x0300) == 0x0200) continue
            val a1 = u16(oam, i * 8 + 2)
            val a2 = u16(oam, i * 8 + 4)
            if (a2 == 0 && (a1 and 0xC000) == 0x4000) {
                var x = a1 and 0x1FF
                if (x >= 256) x -= 512
                return listOf(x, a0 and 0xFF, a2)
            }
        }
        return null
    }

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"
        const val MOVE_CTRL = "gProcScr_HelpBoxMoveCtrl"
        const val BOX = "gProcScr_HelpBox"

        const val EWRAM = GbaMem.EWRAM
        const val ADDR_G_GAME_CLOCK = 0x03000014
        const val ADDR_S_PREV_HAND = 0x0203DDE0
        const val ADDR_S_PREV_HAND_CLOCK = 0x0203DDE4

        const val KEYS_REPEATED = 0x06
        const val KEYS_NEW = 0x08

        const val SS_UNIT = 0x0C
        const val SS_HELP = 0x14
        const val UNIT_INDEX = 0x0B

        const val OFF_INFO_X = 0x10
        const val OFF_INFO_Y = 0x11

        const val EXPECTED_OAM2_BASE = 0x5180
        const val DEFAULT_STRIP_VRAM_OFFSET = 0x13000
        const val STRIP_ROW_BYTES = 0x360

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
        fun s16(b: ByteArray, o: Int): Int = u16(b, o).toShort().toInt()
        fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)
        fun put32(b: ByteArray, o: Int, v: Int) {
            b[o] = (v and 0xFF).toByte()
            b[o + 1] = ((v ushr 8) and 0xFF).toByte()
            b[o + 2] = ((v ushr 16) and 0xFF).toByte()
            b[o + 3] = ((v ushr 24) and 0xFF).toByte()
        }
    }
}
