package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ItemInfo
import fe8.game.bm.PlaySt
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
 * Differential verification of `IS-2c` ([HelpBoxMoveCtrl] and directional [HelpBoxInfo] links)
 * against `ram_trace_prologue_statscreen` (`IS-cap1`) Window A (`f1565..1781`, Seth Page 0) and
 * Window B (`f1825..1961`, Seth Page 1), plus synthetic unit coverage (untagged) for uncaptured
 * branches (`StartMovingHelpBoxExt` non-zero `sHbOrigin`, null `adj*`, `canMoveRight == false`,
 * `R_BUTTON` close, and `redirect` skip).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class HelpBoxMoveCtrlDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private var rom: RomView? = null

    @AfterAll
    fun releaseReferenceData() {
        rom = null
    }

    private data class Rig(
        val engine: ProcEngine,
        val layers: SpriteLayers,
        val oam: OamBuffer,
        val box: HelpBox,
        val uiHand: UiHand,
        val ctrl: HelpBoxMoveCtrl,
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
        val textSystem = TextSystem(romBytes, TextVram(), Fe8Text.CONFIG)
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
        val box = HelpBox(
            engine, layers, hardware, view, textSystem, prompt, messages,
            textSpeed = { playSt.textSpeed },
        )
        box.hooks.playSoundEffect = { sounds += it }
        box.hooks.stringInsertSpecialPrefix = specialPrefix::stringInsertSpecialPrefixByCtrl
        HelpBoxExtInfo(ItemInfo(view), messages, textSystem).wireExtInfo(box)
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
        rig = Rig(engine, layers, oam, box, uiHand, ctrl, sounds)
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
        "StartMovingHelpBox",
        "HbMoveCtrl_OnInitBox",
        "HbMoveCtrl_OnIdle",
        "TryRelocateHbUp",
        "TryRelocateHbDown",
        "TryRelocateHbLeft",
        "TryRelocateHbRight",
    )
    fun `page 0 and page 1 moving help-box navigation matches IS-cap1`() {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val view = romView()
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val run = ref.run(RUN)
        assumeTrue(run.hasWatch("procs"), "$RUN has no procs watch")
        assumeTrue(run.hasWatch("keys"), "$RUN has no keys watch")
        assumeTrue(run.hasWatch("oam"), "$RUN has no oam watch")
        assumeTrue(run.hasWatch("statscreen"), "$RUN has no statscreen watch")

        val procs = run.watch("procs")
        val keys = run.watch("keys")
        val oamWatch = run.watch("oam")
        val statscreen = run.watch("statscreen")
        val iw1565 = run.region("r01565", "iwram")
        val clockDelta = u32(iw1565, ADDR_G_GAME_CLOCK - GbaMem.IWRAM) - 1565

        // Window A (f1565..1781): Page 0 nodes and directional graph.
        val charInfo = HelpBoxInfo(24, 80, 0x26F)
        val classInfo = HelpBoxInfo(6, 104, 0x30E)
        val powInfo = HelpBoxInfo(102, 24, 0x546)
        val defInfo = HelpBoxInfo(102, 88, 0x54B)
        val resInfo = HelpBoxInfo(102, 104, 0x54C)
        val affinityInfo = HelpBoxInfo(166, 88, 0x551)
        val statusInfo = HelpBoxInfo(166, 104, 0x552)

        powInfo.adjLeft = charInfo
        charInfo.adjDown = classInfo
        charInfo.adjRight = defInfo
        classInfo.adjUp = charInfo
        classInfo.adjRight = resInfo
        resInfo.adjUp = defInfo
        resInfo.adjLeft = classInfo
        resInfo.adjRight = statusInfo
        statusInfo.adjUp = affinityInfo
        statusInfo.adjLeft = resInfo
        affinityInfo.adjDown = statusInfo
        affinityInfo.adjLeft = defInfo
        defInfo.adjDown = resInfo
        defInfo.adjLeft = charInfo
        defInfo.adjRight = affinityInfo

        val page0NodesByAddr = mapOf(
            ADDR_HELP_CHAR to charInfo,
            ADDR_HELP_CLASS to classInfo,
            ADDR_HELP_SS0_POW to powInfo,
            ADDR_HELP_SS0_DEF to defInfo,
            ADDR_HELP_SS0_RES to resInfo,
            ADDR_HELP_SS0_AFFINITY to affinityInfo,
            ADDR_HELP_SS0_STATUS to statusInfo,
        )

        val rigA = newRig(view)
        val ssProcA = rigA.engine.start(
            ProcScript("gProcScr_StatScreen", listOf(block())) { Any() },
            2,
        )
        verifyMovingWindow(
            rig = rigA,
            run = run,
            statScreenProc = ssProcA,
            startInfo = powInfo,
            nodesByAddr = page0NodesByAddr,
            procs = procs,
            keys = keys,
            oamWatch = oamWatch,
            names = names,
            first = 1565,
            last = 1781,
            clockDelta = clockDelta,
            handSnapshots = setOf(1590, 1620, 1770),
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
        assertSame(defInfo, rigA.box.getLastHelpBoxInfo(), "Window A final sLastHbi")

        // Window B (f1825..1961): Page 1 item nodes with redirect callbacks.
        val ew1825 = run.region("r01825", "ewram")
        val unitAddr = statscreen.u32(1825, SS_UNIT)
        val itemWords = IntArray(3) { slot ->
            u16(ew1825, unitAddr - EWRAM + UNIT_ITEMS + slot * 2)
        }
        val itemInfo = ItemInfo(view)
        val redirectLog = ArrayList<Pair<Int, Int>>()
        fun populateItem(s: HelpBoxState) {
            val item = itemWords[s.info!!.msgId]
            s.item = item
            s.msgId = itemInfo.getItemDescId(item)
        }
        val item0Info = HelpBoxInfo(104, 24, 0, ::populateItem).apply {
            redirect = { s -> redirectLog += 0 to s.moveKey }
        }
        val item1Info = HelpBoxInfo(104, 40, 1, ::populateItem).apply {
            redirect = { s -> redirectLog += 1 to s.moveKey }
        }
        val item2Info = HelpBoxInfo(104, 56, 2, ::populateItem).apply {
            redirect = { s -> redirectLog += 2 to s.moveKey }
        }
        item0Info.adjDown = item1Info
        item1Info.adjUp = item0Info
        item1Info.adjDown = item2Info
        item2Info.adjUp = item1Info

        val page1NodesByAddr = mapOf(
            ADDR_HELP_SS1_ITEM0 to item0Info,
            ADDR_HELP_SS1_ITEM1 to item1Info,
            ADDR_HELP_SS1_ITEM2 to item2Info,
        )

        val rigB = newRig(view)
        // Carry over prior UiHand smoothing state from end of Window A (r01825).
        rigB.uiHand.prevX = s16(ew1825, ADDR_S_PREV_HAND - EWRAM)
        rigB.uiHand.prevY = s16(ew1825, ADDR_S_PREV_HAND + 2 - EWRAM)
        rigB.uiHand.prevClockFrame = u32(ew1825, ADDR_S_PREV_HAND_CLOCK - EWRAM)

        val ssProcB = rigB.engine.start(
            ProcScript("gProcScr_StatScreen", listOf(block())) { Any() },
            2,
        )
        verifyMovingWindow(
            rig = rigB,
            run = run,
            statScreenProc = ssProcB,
            startInfo = item0Info,
            nodesByAddr = page1NodesByAddr,
            procs = procs,
            keys = keys,
            oamWatch = oamWatch,
            names = names,
            first = 1825,
            last = 1961,
            clockDelta = clockDelta,
            handSnapshots = setOf(1850, 1950),
        )
        assertEquals(
            listOf(
                0 to 0,
                1 to HelpBoxMoveCtrl.DPAD_DOWN,
                1 to 0,
                2 to HelpBoxMoveCtrl.DPAD_DOWN,
                2 to 0,
            ),
            redirectLog,
            "Window B redirect callback sequence",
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
        assertSame(item2Info, rigB.box.getLastHelpBoxInfo(), "Window B final sLastHbi")
    }

    private fun verifyMovingWindow(
        rig: Rig,
        run: ReferenceData.Run,
        statScreenProc: Proc,
        startInfo: HelpBoxInfo,
        nodesByAddr: Map<Int, HelpBoxInfo>,
        procs: WatchTrace,
        keys: WatchTrace,
        oamWatch: WatchTrace,
        names: Map<Int, String>,
        first: Int,
        last: Int,
        clockDelta: Int,
        handSnapshots: Set<Int>,
    ) {
        for (step in first..last) {
            rig.clock = step + clockDelta
            rig.repeatedKeys = keys.u16(step, KEYS_REPEATED)
            rig.newKeys = keys.u16(step, KEYS_NEW)
            rig.layers.clear()
            rig.oam.syncHi()
            rig.oam.hiPut = 0

            if (step == first) {
                rig.box.loadHelpBoxGfx(0, -1)
                rig.ctrl.startMovingHelpBox(startInfo, statScreenProc)
                // StatScreen_OnIdle ran on tree 2 this frame; run child sleep(1) tick.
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

            val capMv = dump.find(MOVE_CTRL)
            val ownMv = rig.engine.find(rig.ctrl.script)
            if (capMv == null) {
                assertNull(ownMv, "moveCtrl ended f$step")
            } else {
                assertNotNull(ownMv, "moveCtrl active f$step")
                assertEquals(capMv.scrCur, ownMv!!.scrCur, "moveCtrl scrCur f$step")
                assertEquals(
                    capMv.u32(0x0C) != 0,
                    ownMv.idleCb != null,
                    "moveCtrl idleCb active f$step",
                )
                val mvState = ownMv.state as HelpBoxMoveState
                assertSame(
                    nodesByAddr.getValue(capMv.u32(0x2C)),
                    mvState.info,
                    "moveCtrl info f$step",
                )
                assertEquals(capMv.u16(0x50), mvState.moveKey, "moveCtrl moveKey f$step")
            }

            val capHb = dump.find(BOX)
            val ownHb = rig.engine.find(rig.box.script)
            if (capHb == null) {
                assertNull(ownHb, "helpBox ended f$step")
            } else {
                assertNotNull(ownHb, "helpBox active f$step")
                assertEquals(capHb.scrCur, ownHb!!.scrCur, "helpBox scrCur f$step")
                val s = ownHb.state as HelpBoxState
                assertSame(
                    nodesByAddr.getValue(capHb.u32(0x2C)),
                    s.info,
                    "helpBox info f$step",
                )
                assertEquals(
                    listOf(0x38, 0x3A, 0x3C, 0x3E, 0x40, 0x42, 0x44, 0x46, 0x48, 0x4A, 0x4C, 0x4E)
                        .map { capHb.u16(it) },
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

            // VBlank flushes layer 2 DisplayUiHand into OAM observed at step + 1.
            if (step > first && step + 1 <= last) {
                val ownHand = findOwnUiHand(rig.oam)
                val capHand = findCapUiHand(oamWatch.step(step + 1))
                assertEquals(capHand, ownHand, "UiHand OAM f$step -> f${step + 1}")
            }

            if (step in handSnapshots) {
                val ew = run.region("f%05d".format(step), "ewram")
                assertEquals(s16(ew, ADDR_S_PREV_HAND - EWRAM), rig.uiHand.prevX, "prevX f$step")
                assertEquals(
                    s16(ew, ADDR_S_PREV_HAND + 2 - EWRAM),
                    rig.uiHand.prevY,
                    "prevY f$step",
                )
                assertEquals(
                    u32(ew, ADDR_S_PREV_HAND_CLOCK - EWRAM),
                    rig.uiHand.prevClockFrame,
                    "prevClockFrame f$step",
                )
            }
        }
    }

    @Test
    fun `uncaptured origin, null adj, canMoveRight guard, R close, and redirect skip work`() {
        val view = romView()
        val rig = newRig(view)
        val parent = rig.engine.start(ProcScript("Parent", listOf(block())) { Any() }, 2)

        lateinit var slot1: HelpBoxInfo
        val charNode = HelpBoxInfo(24, 80, 0x26F)
        val slot0 = HelpBoxInfo(104, 24, 0x546)
        val slot2 = HelpBoxInfo(104, 56, 0x548)
        slot1 = HelpBoxInfo(104, 40, 0x547).apply {
            redirect = { s ->
                if (s.moveKey == HelpBoxMoveCtrl.DPAD_DOWN) {
                    rig.ctrl.tryRelocateHbDown(s)
                }
            }
        }
        charNode.adjRight = slot0
        slot0.adjLeft = charNode
        slot0.adjDown = slot1
        slot1.adjUp = slot0
        slot1.adjDown = slot2
        slot2.adjUp = slot1

        var allowRight = false
        rig.ctrl.hooks.canMoveRight = { info -> !(info === charNode && !allowRight) }

        rig.box.loadHelpBoxGfx(0, -1)
        rig.clock = 100
        val mvProc = rig.ctrl.startMovingHelpBoxExt(charNode, parent, x = 2, y = 3)
        assertEquals(2, rig.box.originX)
        assertEquals(3, rig.box.originY)
        assertEquals(1, parent.lockCnt)

        // Advance sleep(1) on frame 0 and enter OnInitBox/OnIdle on frame 1.
        rig.engine.run(rig.engine.root(2))
        rig.clock = 101
        rig.layers.clear()
        rig.engine.run(rig.engine.root(2))
        rig.engine.run(rig.engine.root(3))
        assertEquals(4, mvProc.scrCur)
        assertEquals(2 * 8 + 24, rig.uiHand.prevX)
        assertEquals(3 * 8 + 80, rig.uiHand.prevY)

        // Null adjUp / adjDown / adjLeft and blocked canMoveRight must not move or play SFX.
        val mvState = mvProc.state as HelpBoxMoveState
        assertFalse(rig.ctrl.tryRelocateHbUp(mvProc))
        assertFalse(rig.ctrl.tryRelocateHbDown(mvProc))
        assertFalse(rig.ctrl.tryRelocateHbLeft(mvProc))
        assertFalse(rig.ctrl.tryRelocateHbRight(mvProc))
        assertSame(charNode, mvState.info)
        assertEquals(0, mvState.moveKey)

        // With canMoveRight true, Right moves to slot0; Down skips slot1 -> slot2 via redirect.
        allowRight = true
        rig.sounds.clear()
        rig.clock = 102
        rig.repeatedKeys = HelpBoxMoveCtrl.DPAD_RIGHT
        rig.layers.clear()
        rig.engine.run(rig.engine.root(2))
        rig.engine.run(rig.engine.root(3))
        assertSame(slot0, mvState.info)
        assertEquals(HelpBoxMoveCtrl.DPAD_RIGHT, mvState.moveKey)
        assertEquals(listOf(HelpBoxMoveCtrl.SONG_SE_SYS_CURSOR_LR1), rig.sounds)

        // OnInitBox runs on next frame, resetting moveKey to 0.
        rig.repeatedKeys = 0
        rig.clock = 103
        rig.layers.clear()
        rig.engine.run(rig.engine.root(2))
        rig.engine.run(rig.engine.root(3))
        assertEquals(0, mvState.moveKey)

        // Down moves to slot1 whose redirect skips to slot2.
        rig.repeatedKeys = HelpBoxMoveCtrl.DPAD_DOWN
        rig.clock = 104
        rig.layers.clear()
        rig.engine.run(rig.engine.root(2))
        rig.engine.run(rig.engine.root(3))
        assertSame(slot2, mvState.info)
        assertEquals(HelpBoxMoveCtrl.DPAD_DOWN, mvState.moveKey)

        // R_BUTTON breaks moveCtrl and closes HelpBox on the following frame.
        rig.repeatedKeys = 0
        rig.newKeys = HelpBoxMoveCtrl.R_BUTTON
        rig.clock = 105
        rig.layers.clear()
        rig.engine.run(rig.engine.root(2))
        rig.engine.run(rig.engine.root(3))
        assertNull(mvProc.idleCb)
        assertNotNull(rig.engine.find(rig.ctrl.script))

        rig.newKeys = 0
        rig.clock = 106
        rig.layers.clear()
        rig.engine.run(rig.engine.root(2))
        rig.engine.run(rig.engine.root(3))
        assertNull(rig.engine.find(rig.ctrl.script))
        assertEquals(0, parent.lockCnt)
        assertEquals(6, rig.engine.find(rig.box.script)!!.scrCur)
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
        const val UNIT_ITEMS = 0x1E

        const val ADDR_HELP_CHAR = 0x08A00B38
        const val ADDR_HELP_CLASS = 0x08A00B54
        const val ADDR_HELP_SS0_POW = 0x08A00BC4
        const val ADDR_HELP_SS0_DEF = 0x08A00C34
        const val ADDR_HELP_SS0_RES = 0x08A00C50
        const val ADDR_HELP_SS0_AFFINITY = 0x08A00CDC
        const val ADDR_HELP_SS0_STATUS = 0x08A00CF8
        const val ADDR_HELP_SS1_ITEM0 = 0x08A00DA0
        const val ADDR_HELP_SS1_ITEM1 = 0x08A00DBC
        const val ADDR_HELP_SS1_ITEM2 = 0x08A00DD8

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
        fun s16(b: ByteArray, o: Int): Int = u16(b, o).toShort().toInt()
        fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)
    }
}
