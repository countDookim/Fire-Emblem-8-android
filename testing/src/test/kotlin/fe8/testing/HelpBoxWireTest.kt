package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.BattleForecast
import fe8.game.bm.MenuItemPanel
import fe8.game.bm.TargetSelection
import fe8.game.scene.FaceState
import fe8.game.ui.HelpBoxInfo
import fe8.game.ui.HelpBoxMoveState
import fe8.game.ui.HelpBoxState
import fe8.game.ui.Menu
import gba.core.sram.SaveStorage
import gba.testkit.AllocationMeter
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gba.testkit.WatchTrace
import gbafe.core.rng.RngService
import gbafe.render.OamBuffer
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * End-to-end `IS-2` wiring test through real [Fe8Boot] from `prologue.sav`
 * (`ram_trace_prologue_resume`):
 * 1. Stat Screen `R` help (`ram_trace_prologue_statscreen` Windows A & B): Page 0 D-pad node
 *    traversal and `B` resume (`f1565..1781`), then Page 1 `ITEM_SWORD_STEEL` -> `DOWN`
 *    `ITEM_LANCE_SILVER` -> `DOWN` `ITEM_VULNERARY` -> `B` (`f1825..1961`), checking `sLastHbi`,
 *    `gHelpBoxSt`, procs, `oam`, `pal`, and `vram`.
 * 2. Weapon select & Battle forecast `R` help (`ram_trace_prologue_help_contexts`):
 *    - Context A1 (`f1405..1600`, `gWeaponSelectMenuDef`): `R` -> `DOWN` -> `B` -> `R` -> `B` -> `B`,
 *      verifying help box state, `oam`/`pal`/`vram`, and preserved `itemCurrent` / `MenuItemPanel` /
 *      `E_FACE`.
 *    - Context B1 (`f1920..2650`, Turn 1 left `sHbOrigin = (0, 0)`, 6 `Mbp*` nodes including
 *      `WTriEffA` / `WTriEffB`) and Context B2 (`f3395..3710`, Turn 2 right `sHbOrigin = (20, 0)`,
 *      `xBoxFinal = 72`, `UiHand` +160 px shift), verifying state, display, and preserved
 *      `TargetSelection` & `BKSEL`.
 * 3. `@Tag("serial")` steady-state `0 B/frame` allocation check across settled Stat Screen, Weapon
 *    Select, and Battle Forecast help boxes.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class HelpBoxWireTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val romFile = File(assets, "baserom.gba")
    private var cachedRomBytes: ByteArray? = null

    @AfterAll
    fun release() {
        cachedRomBytes = null
    }

    private fun romBytes(): ByteArray =
        cachedRomBytes ?: romFile.readBytes().also { cachedRomBytes = it }

    private class Image(private val image: ByteArray) : SaveStorage {
        override fun load(dest: ByteArray): Boolean {
            image.copyInto(dest)
            return true
        }

        override fun store(src: ByteArray) {}
    }

    private fun assumeInputs() {
        assumeTrue(ref.available && romFile.isFile, "reference data / ROM not present")
    }

    private inner class Rig(
        inputs: IntArray,
        private val withPack: Boolean = true,
    ) {
        private val pulse = arrayOf<Any>(0, 1)
        private val boxedInputs = Array<Any>(inputs.size) { inputs[it] }
        var frame = 0
            private set
        var idleAt = -1
            private set
        val boot: Fe8Boot

        init {
            val keyFn = @Suppress("UNCHECKED_CAST") ({
                if (idleAt < 0) {
                    pulse[if (frame % 20 in 5..8) 1 else 0]
                } else {
                    val f = frame - idleAt + IDLE_FRAME
                    if (f in boxedInputs.indices) boxedInputs[f] else boxedInputs[0]
                }
            } as () -> Int)
            boot = Fe8Boot(
                RomView.ofRom(romBytes()),
                keyFn,
                RngService(),
                saveStorage = Image(ref.run("ram_trace_prologue_resume").sram("s01001")),
            )
            boot.gpuFrame
            var guard = 0
            while (boot.engine.find(boot.playerPhaseScript)?.scrCur != IDLE_POSITION) {
                check(guard++ < 10_000) { "did not reach PlayerPhase idle" }
                boot.frame()
                frame++
            }
            idleAt = frame
        }

        val captureFrame: Int get() = frame - idleAt + IDLE_FRAME

        fun step() {
            boot.frame()
            if (withPack) boot.pack()
            frame++
        }

        fun runTo(targetCaptureFrame: Int, onStep: () -> Unit = {}) {
            var guard = 0
            while (captureFrame < targetCaptureFrame) {
                check(guard++ < 10_000) {
                    "runTo($targetCaptureFrame) exceeded guard at f$captureFrame"
                }
                step()
                onStep()
            }
        }
    }

    @Test
    fun `stat screen R help windows A and B match IS-cap1 through Fe8Boot`() {
        assumeInputs()
        val run = ref.run(RUN_STATSCREEN)
        assumeTrue(run.hasWatch("procs"), "$RUN_STATSCREEN has no procs watch")
        assumeTrue(run.hasWatch("helpbox"), "$RUN_STATSCREEN has no helpbox watch")
        assumeTrue(run.hasWatch("oam"), "$RUN_STATSCREEN has no oam watch")
        assumeTrue(run.hasWatch("pal"), "$RUN_STATSCREEN has no pal watch")
        assumeTrue(run.hasWatch("statscreen"), "$RUN_STATSCREEN has no statscreen watch")
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")

        val procs = run.watch("procs")
        val helpboxWatch = run.watch("helpbox")
        val oamWatch = run.watch("oam")
        val palWatch = run.watch("pal")
        val statscreenWatch = run.watch("statscreen")
        val view = RomView.ofRom(romBytes())
        val hOffsets = IntArray(32) { view.u8(H_OFFSET_LOOKUP + it) }
        val iw1565 = run.region("r01565", "iwram")
        val capClockDelta = u32(iw1565, CLOCK - IWRAM) - 1565

        val rig = Rig(run.inputs.copyOf(), withPack = true)
        val boot = rig.boot
        val ss = checkNotNull(boot.statScreen)
        val box = checkNotNull(boot.helpBox)
        val moveCtrl = checkNotNull(boot.helpBoxMoveCtrl)
        val ssHelp = checkNotNull(boot.statScreenHelp)
        val hw = boot.ui.env.hardware

        val settledVramSteps = setOf(1590, 1620, 1650, 1680, 1710, 1740, 1770, 1850, 1880, 1950)
        val gfxBlockLengths = gfxBlockLengths(view)
        val ownStrip = ByteArray(8)

        fun verifyStatScreenHelpStep(step: Int, resumeStep: Int) {
            val dump = ProcArrayDump.ofWatch(procs, step, names)
            val capSs = dump.find("gProcScr_StatScreen")!!
            val ownSs = boot.engine.find(ss.script)!!
            assertEquals(capSs.u8(0x28), ownSs.lockCnt, "StatScreen lockCnt f$step")

            assertEquals(EXPECTED_OAM2_BASE, box.oam2Base, "oam2Base f$step")
            assertEquals(helpboxWatch.u16(step, 0x30), box.oam2Base, "gHelpBoxSt.oam2_base f$step")
            for ((i, strip) in box.texts.withIndex()) {
                strip.serialize(ownStrip, 0)
                val at = 0x18 + i * 8
                assertEquals(
                    (0 until 8).map { helpboxWatch.u8(step, at + it) },
                    (0 until 8).map { ownStrip[it].toInt() and 0xFF },
                    "gHelpBoxSt.text[$i] f$step",
                )
            }

            val capHelpAddr = statscreenWatch.u32(step, SS_HELP)
            val capHelpX = view.u8(capHelpAddr + OFF_INFO_X)
            val capHelpY = view.u8(capHelpAddr + OFF_INFO_Y)
            if (step < resumeStep) {
                assertEquals(capHelpX, ss.state.help!!.xDisplay, "gStatScreen.help x f$step")
                assertEquals(capHelpY, ss.state.help!!.yDisplay, "gStatScreen.help y f$step")
            } else {
                val resumed = box.getLastHelpBoxInfo()!!
                assertEquals(capHelpX, resumed.xDisplay, "resumed sLastHbi x f$step")
                assertEquals(capHelpY, resumed.yDisplay, "resumed sLastHbi y f$step")
            }

            val capMv = dump.find(MOVE_CTRL)
            val ownMv = boot.engine.find(moveCtrl.script)
            if (capMv == null) {
                assertNull(ownMv, "HelpBoxMoveCtrl ended f$step")
            } else {
                assertNotNull(ownMv, "HelpBoxMoveCtrl active f$step")
                assertEquals(capMv.scrCur, ownMv!!.scrCur, "moveCtrl scrCur f$step")
                val mvState = ownMv.state as HelpBoxMoveState
                val capMvInfo = capMv.u32(0x2C)
                assertEquals(view.u8(capMvInfo + OFF_INFO_X), mvState.info!!.xDisplay, "mv x f$step")
                assertEquals(view.u8(capMvInfo + OFF_INFO_Y), mvState.info!!.yDisplay, "mv y f$step")
                assertEquals(capMv.u16(0x50), mvState.moveKey, "mv moveKey f$step")
            }

            val capHb = dump.find(BOX)
            val ownHb = boot.engine.find(box.script)
            if (capHb == null) {
                assertNull(ownHb, "HelpBox ended f$step")
            } else {
                assertNotNull(ownHb, "HelpBox active f$step")
                assertEquals(capHb.scrCur, ownHb!!.scrCur, "helpBox scrCur f$step")
                val s = ownHb.state as HelpBoxState
                val capHbInfo = capHb.u32(0x2C)
                assertEquals(view.u8(capHbInfo + OFF_INFO_X), s.info!!.xDisplay, "hb x f$step")
                assertEquals(view.u8(capHbInfo + OFF_INFO_Y), s.info!!.yDisplay, "hb y f$step")
                assertHelpBoxFields(capHb, s, step)
            }

            val capPal = palWatch.step(step + 1)
            assertPaletteBank(capPal, hw.palette, HELP_PAL_BANK, "palette f$step")

            val nextOam = oamWatch.step(step + 1)
            if (capHb != null && capHb.scrCur > 1) {
                assertEquals(
                    captureOamBoxEntries(nextOam),
                    ownOamBoxEntries(boot.loop.oam),
                    "HelpBox OAM f$step",
                )
            }
            if (capMv != null && capMv.u32(0x0C) != 0) {
                assertUiHandMatches(
                    findCapUiHand(nextOam),
                    findOwnUiHand(boot.loop.oam),
                    step + capClockDelta,
                    boot.clock.get().toInt(),
                    hOffsets,
                    "UiHand OAM f$step",
                )
            }

            if (step in settledVramSteps) {
                val vramDump = run.region("f%05d".format(step), "vram")
                assertHelpBoxFrameVram(vramDump, hw.vram, gfxBlockLengths, step)
                assertHelpBoxTextVram(vramDump, hw.vram, step)
            }
        }

        // Run to Window A start (f1565) and verify pre-help state at f1564.
        rig.runTo(1564)
        assertNull(box.getLastHelpBoxInfo(), "f1564 sLastHbi null before R")
        assertNull(ss.state.help, "f1564 gStatScreen.help null before R")

        // Window A (f1565..1781): Page 0 R help, D-pad moves across nodes, B close & resume.
        rig.runTo(1782) {
            val f = rig.captureFrame
            if (f in 1565..1781) {
                verifyStatScreenHelpStep(f, resumeStep = 1777)
                if (f == 1566) {
                    assertSame(ssHelp.helpInfoSs0Pow, box.getLastHelpBoxInfo(), "f1566 sLastHbi")
                }
            }
        }
        val windowALast = box.getLastHelpBoxInfo()!!
        assertEquals(102 to 88, windowALast.xDisplay to windowALast.yDisplay, "Window A final sLastHbi")
        assertSame(windowALast, ss.state.help, "Window A resumed state.help")
        assertEquals(16, boot.engine.find(ss.script)?.scrCur, "Window A resumed StatScreen idle")

        // Window B (f1825..1961): Page 1 R help (ITEM_SWORD_STEEL -> ITEM_LANCE_SILVER -> ITEM_VULNERARY -> B).
        rig.runTo(1962) {
            val f = rig.captureFrame
            if (f in 1825..1961) {
                verifyStatScreenHelpStep(f, resumeStep = 1957)
                when (f) {
                    1826 -> assertEquals(ITEM_SWORD_STEEL, (boot.engine.find(box.script)!!.state as HelpBoxState).item)
                    1856 -> assertEquals(ITEM_LANCE_SILVER, (boot.engine.find(box.script)!!.state as HelpBoxState).item)
                    1886 -> assertEquals(ITEM_VULNERARY, (boot.engine.find(box.script)!!.state as HelpBoxState).item)
                }
            }
        }
        val windowBLast = box.getLastHelpBoxInfo()!!
        assertEquals(104 to 56, windowBLast.xDisplay to windowBLast.yDisplay, "Window B final sLastHbi")
        assertSame(windowBLast, ss.state.help, "Window B resumed state.help")
        assertEquals(16, boot.engine.find(ss.script)?.scrCur, "Window B resumed StatScreen idle")
    }

    @Test
    fun `weapon select A1 and battle forecast B1 B2 R help match IS-help-cap through Fe8Boot`() {
        assumeInputs()
        val run = ref.run(RUN_HELP_CONTEXTS)
        for (watch in listOf("procs", "helpbox", "hborigin", "oam", "pal")) {
            assumeTrue(run.hasWatch(watch), "$RUN_HELP_CONTEXTS has no $watch watch")
        }
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")

        val procs = run.watch("procs")
        val helpboxWatch = run.watch("helpbox")
        val hboriginWatch = run.watch("hborigin")
        val oamWatch = run.watch("oam")
        val palWatch = run.watch("pal")
        val view = RomView.ofRom(romBytes())
        val hOffsets = IntArray(32) { view.u8(H_OFFSET_LOOKUP + it) }
        val gfxBlockLengths = gfxBlockLengths(view)
        val iw1405 = run.region("f01405", "iwram")
        val capClockDelta = u32(iw1405, CLOCK - IWRAM) - 1405

        val inputs = run.inputs.copyOf()
        // Context A2 (f1619..1849) opens gItemSelectMenuDef, which awaits M6-H; keep the unit menu
        // idle on Attack until f1869 re-enters WeaponSelect for Context B1.
        for (i in 1619..1849) {
            inputs[i] = 0
        }

        val rig = Rig(inputs, withPack = true)
        val boot = rig.boot
        val box = checkNotNull(boot.helpBox)
        val moveCtrl = checkNotNull(boot.helpBoxMoveCtrl)
        val menu = checkNotNull(boot.playerMenu)
        val hw = boot.ui.env.hardware
        val ownStrip = ByteArray(8)

        val a1SettledSteps = setOf(1445, 1495, 1565)
        val a1OamSnaps = setOf(1445, 1495, 1525, 1565, 1595)
        val a1PreservedSlots = mapOf(1505 to 1, 1510 to 1, 1529 to 1, 1530 to 1, 1575 to 1, 1599 to 1)
        val a1MutableHbi = mapOf(
            1411 to Triple(16, 16, ITEM_SWORD_STEEL),
            1455 to Triple(16, 32, ITEM_LANCE_SILVER),
            1505 to Triple(16, 32, ITEM_LANCE_SILVER),
            1531 to Triple(16, 32, ITEM_LANCE_SILVER),
            1575 to Triple(16, 32, ITEM_LANCE_SILVER),
        )

        // Context A1 (f1405..1600): WeaponSelect R -> DOWN -> B -> R -> B -> B.
        rig.runTo(1406)
        var gfxLoadedA1 = false
        rig.runTo(1601) {
            val step = rig.captureFrame
            val dump = ProcArrayDump.ofWatch(procs, step, names)
            val capMenu = dump.find(MENU_SCRIPT)!!
            val ownMenuProc = boot.engine.find(menu.menuScript)!!
            val ownMenu = ownMenuProc.state as Menu.MenuProc
            assertEquals(capMenu.u32(MENU_DEF), ownMenu.def, "A1 menu def f$step")
            assertEquals(capMenu.u8(MENU_ITEM_COUNT), ownMenu.itemCount, "A1 menu count f$step")
            assertEquals(capMenu.u8(MENU_ITEM_CUR), ownMenu.itemCurrent, "A1 menu cur f$step")
            assertEquals(capMenu.u8(MENU_ITEM_PREV), ownMenu.itemPrevious, "A1 menu prev f$step")
            assertEquals(capMenu.u8(PROC_LOCK_CNT), ownMenuProc.lockCnt, "A1 menu lock f$step")

            if (step < 1600) {
                if (capMenu.scrCur >= 9) {
                    assertSame(menu.menuAutoHelpBoxScript, ownMenuProc.scrScript, "A1 autoHelp f$step")
                } else {
                    assertSame(menu.menuMainScript, ownMenuProc.scrScript, "A1 menuMain f$step")
                }
            } else {
                assertEquals(Menu.UNIT_ACTION_MENU_DEF, ownMenu.def, "A1 exited to UM f$step")
            }

            a1PreservedSlots[step]?.let { slot ->
                assertEquals(slot, ownMenu.itemCurrent, "A1 preserved itemCurrent f$step")
            }

            val capPanel = dump.find(PANEL_SCRIPT)
            val ownPanel = boot.engine.procs.find { it.script?.name == PANEL_SCRIPT }
            if (capPanel == null) {
                assertNull(ownPanel, "A1 panel ended f$step")
            } else {
                assertNotNull(ownPanel, "A1 panel preserved f$step")
                val ps = ownPanel!!.state as MenuItemPanel.State
                assertEquals(capPanel.u8(0x33).toByte().toInt(), ps.itemSlotIndex, "A1 panel slot f$step")
            }

            val capFace = dump.find(FACE_SCRIPT)
            val ownFace = boot.talkScene.face.gFaces[0]
            if (capFace == null) {
                assertNull(ownFace, "A1 E_FACE ended f$step")
            } else {
                assertNotNull(ownFace, "A1 E_FACE preserved f$step")
                val fs = ownFace!!.state as FaceState
                assertEquals(capFace.u16(0x3E), fs.faceId, "A1 faceId f$step")
                assertEquals(capFace.u16(0x34), fs.xPos, "A1 face x f$step")
                assertEquals(capFace.u16(0x36), fs.yPos, "A1 face y f$step")
            }

            assertEquals(hboriginWatch.s16(step, 0), box.originX, "A1 originX f$step")
            assertEquals(hboriginWatch.s16(step, 2), box.originY, "A1 originY f$step")
            if (step == 1411) gfxLoadedA1 = true
            a1MutableHbi[step]?.let { (ex, ey, eitem) ->
                val last = box.getLastHelpBoxInfo()!!
                assertEquals(ex, last.xDisplay, "A1 lastHbi x f$step")
                assertEquals(ey, last.yDisplay, "A1 lastHbi y f$step")
                assertEquals(eitem, last.msgId, "A1 lastHbi item f$step")
            }

            if (gfxLoadedA1) {
                assertEquals(helpboxWatch.u16(step, 0x30), box.oam2Base, "A1 oam2Base f$step")
                for ((i, strip) in box.texts.withIndex()) {
                    strip.serialize(ownStrip, 0)
                    val at = 0x18 + i * 8
                    assertEquals(
                        (0 until 8).map { helpboxWatch.u8(step, at + it) },
                        (0 until 8).map { ownStrip[it].toInt() and 0xFF },
                        "A1 text[$i] f$step",
                    )
                }
            }

            val capHb = dump.find(BOX)
            val ownHb = boot.engine.find(box.script)
            if (capHb == null) {
                assertNull(ownHb, "A1 helpBox ended f$step")
            } else {
                assertNotNull(ownHb, "A1 helpBox active f$step")
                assertEquals(capHb.scrCur, ownHb!!.scrCur, "A1 helpBox scrCur f$step")
                assertHelpBoxFields(capHb, ownHb.state as HelpBoxState, step)
            }

            if (step < 1600) {
                assertPaletteBank(palWatch.step(step + 1), hw.palette, HELP_PAL_BANK, "A1 pal f$step")
                val nextOam = oamWatch.step(step + 1)
                assertEquals(
                    captureOamBoxEntries(nextOam),
                    ownOamBoxEntries(boot.loop.oam),
                    "A1 HelpBox OAM f$step",
                )
                assertUiHandMatches(
                    findCapUiHand(nextOam),
                    findOwnUiHand(boot.loop.oam),
                    step + capClockDelta,
                    boot.clock.get().toInt(),
                    hOffsets,
                    "A1 UiHand OAM f$step",
                )
            }
            if ((step + 1) in a1OamSnaps) {
                val snapOam = run.region("f%05d".format(step + 1), "oam")
                assertEquals(
                    captureOamBoxEntries(snapOam),
                    ownOamBoxEntries(boot.loop.oam),
                    "A1 snap f${step + 1} HelpBox OAM",
                )
                assertUiHandMatches(
                    findCapUiHand(snapOam),
                    findOwnUiHand(boot.loop.oam),
                    step + capClockDelta,
                    boot.clock.get().toInt(),
                    hOffsets,
                    "A1 snap f${step + 1} UiHand OAM",
                )
            }
            if (step in a1SettledSteps) {
                val vramDump = run.region("f%05d".format(step), "vram")
                assertHelpBoxFrameVram(vramDump, hw.vram, gfxBlockLengths, step)
                assertHelpBoxTextVram(vramDump, hw.vram, step)
            }
        }

        // Context B1 (f1920..2650, Turn 1 left sHbOrigin = (0, 0), all 6 Mbp* nodes) and
        // Context B2 (f3395..3710, Turn 2 right sHbOrigin = (20, 0), xBoxFinal = 72, UiHand +160 px).
        rig.runTo(1920)
        val bfHelp = checkNotNull(boot.battleForecastHelp)
        val forecast = checkNotNull(boot.battleForecast)
        val nodesByAddr = mapOf(
            ADDR_HELP_MBP_WTRI_EFF_A to bfHelp.helpInfoMbpWTriEffA,
            ADDR_HELP_MBP_HP to bfHelp.helpInfoMbpHp,
            ADDR_HELP_MBP_MT to bfHelp.helpInfoMbpMt,
            ADDR_HELP_MBP_HIT to bfHelp.helpInfoMbpHit,
            ADDR_HELP_MBP_CRT to bfHelp.helpInfoMbpCrt,
            ADDR_HELP_MBP_WTRI_EFF_B to bfHelp.helpInfoMbpWTriEffB,
        )

        fun verifyForecastHelpStep(
            step: Int,
            lastStep: Int,
            lastHbiCheckpoints: Map<Int, HelpBoxInfo>,
            vramSnapshots: Set<Int>,
            expectRightSideClamp: Boolean,
        ) {
            assertEquals(hboriginWatch.s16(step, 0), box.originX, "sHbOrigin.x f$step")
            assertEquals(hboriginWatch.s16(step, 2), box.originY, "sHbOrigin.y f$step")

            val dump = ProcArrayDump.ofWatch(procs, step, names)
            val capTs = dump.find("gProcScr_TargetSelection")!!
            val ownTs = boot.engine.procs.find { it.script?.name == "gProcScr_TargetSelection" }!!
            val tsState = ownTs.state as TargetSelection.State
            assertEquals(capTs.u8(0x28), ownTs.lockCnt, "TargetSelection lockCnt f$step")
            assertEquals(capTs.u8(0x34), tsState.flags, "TargetSelection flags f$step")

            val capBk = dump.find("gProcScr_BKSEL")!!
            val ownBk = forecast.find()!!
            val bkState = ownBk.state as BattleForecast.State
            assertEquals(capBk.scrCur, ownBk.scrCur, "BKSEL scrCur f$step")
            assertEquals(capBk.s8(0x30), bkState.x, "BKSEL x f$step")
            assertEquals(capBk.s8(0x31), bkState.y, "BKSEL y f$step")
            assertEquals(capBk.s8(0x32), bkState.frameKind, "BKSEL frameKind f$step")
            assertEquals(capBk.s8(0x35), bkState.side, "BKSEL side f$step")
            assertEquals(capBk.s8(0x52), bkState.isEffectiveA, "BKSEL isEffectiveA f$step")
            assertEquals(capBk.s8(0x53), bkState.isEffectiveB, "BKSEL isEffectiveB f$step")

            val capMv = dump.find(MOVE_CTRL)
            val ownMv = boot.engine.find(moveCtrl.script)
            if (capMv == null) {
                assertNull(ownMv, "HelpBoxMoveCtrl ended f$step")
            } else {
                assertNotNull(ownMv, "HelpBoxMoveCtrl active f$step")
                assertEquals(capMv.scrCur, ownMv!!.scrCur, "moveCtrl scrCur f$step")
                val mvState = ownMv.state as HelpBoxMoveState
                assertSame(nodesByAddr.getValue(capMv.u32(0x2C)), mvState.info, "moveCtrl info f$step")
                if (capMv.scrCur >= 2) {
                    assertEquals(capMv.u16(0x50), mvState.moveKey, "moveCtrl moveKey f$step")
                }
            }

            val capHb = dump.find(BOX)
            val ownHb = boot.engine.find(box.script)
            if (capHb == null) {
                assertNull(ownHb, "HelpBox ended f$step")
            } else {
                assertNotNull(ownHb, "HelpBox active f$step")
                assertEquals(capHb.scrCur, ownHb!!.scrCur, "helpBox scrCur f$step")
                val s = ownHb.state as HelpBoxState
                assertSame(nodesByAddr.getValue(capHb.u32(0x2C)), s.info, "helpBox info f$step")
                assertHelpBoxFields(capHb, s, step)
                if (expectRightSideClamp && s.info === bfHelp.helpInfoMbpHp) {
                    assertEquals(72, s.xBoxFinal, "B2 right-clamped xBoxFinal f$step")
                }
            }

            if (capHb != null) {
                assertEquals(helpboxWatch.u16(step, 0x30), box.oam2Base, "oam2_base f$step")
                for ((i, strip) in box.texts.withIndex()) {
                    strip.serialize(ownStrip, 0)
                    val at = 0x18 + i * 8
                    assertEquals(
                        (0 until 8).map { helpboxWatch.u8(step, at + it) },
                        (0 until 8).map { ownStrip[it].toInt() and 0xFF },
                        "text[$i] f$step",
                    )
                }
                assertPaletteBank(palWatch.step(step + 1), hw.palette, HELP_PAL_BANK, "pal f$step")
            }

            lastHbiCheckpoints[step]?.let { expectedNode ->
                assertSame(expectedNode, box.getLastHelpBoxInfo(), "sLastHbi f$step")
            }

            if (step + 1 <= lastStep) {
                val capOam = oamWatch.step(step + 1)
                if (capMv != null && capMv.u32(0x0C) != 0) {
                    assertUiHandMatches(
                        findCapUiHand(capOam),
                        findOwnUiHand(boot.loop.oam),
                        step + capClockDelta,
                        boot.clock.get().toInt(),
                        hOffsets,
                        "UiHand OAM f$step",
                    )
                }
                if (capHb != null && capHb.scrCur > 1) {
                    assertEquals(
                        captureOamBoxEntries(capOam),
                        ownOamBoxEntries(boot.loop.oam),
                        "HelpBox OAM f$step",
                    )
                }
            }

            if (step in vramSnapshots) {
                val snapVram = run.region("f%05d".format(step), "vram")
                val snapPal = run.region("f%05d".format(step), "pal")
                assertHelpBoxFrameVram(snapVram, hw.vram, gfxBlockLengths, step)
                assertHelpBoxTextVram(snapVram, hw.vram, step)
                assertPaletteBank(snapPal, hw.palette, HELP_PAL_BANK, "snap pal f$step")
            }
        }

        val b1LastHbi = mapOf(
            1926 to bfHelp.helpInfoMbpHp,
            2011 to bfHelp.helpInfoMbpWTriEffA,
            2431 to bfHelp.helpInfoMbpWTriEffB,
            2628 to bfHelp.helpInfoMbpHp,
        )
        val b1VramSnaps = setOf(2005, 2508)
        rig.runTo(2651) {
            val step = rig.captureFrame
            if (step in 1921..2650) {
                verifyForecastHelpStep(
                    step = step,
                    lastStep = 2650,
                    lastHbiCheckpoints = b1LastHbi,
                    vramSnapshots = b1VramSnaps,
                    expectRightSideClamp = false,
                )
            }
        }
        assertSame(bfHelp.helpInfoMbpHp, box.getLastHelpBoxInfo(), "B1 final sLastHbi")

        // Context B2 (f3395..3710, Turn 2 right sHbOrigin = (20, 0), xBoxFinal = 72, UiHand +160 px):
        // Run Turn 1 wait + Enemy Phase to Turn 2 Player Phase idle (f3258). Fighter 0x82's Turn 1
        // move uses AI_CMD_0D (unported EP-12 stand-in in CpScript), so apply that single EP-12
        // tile move (8, 6) -> (4, 5) at Turn 2 idle before replaying f3259..3710 verbatim.
        rig.runTo(3258)
        check(boot.control.playSt.chapterTurnNumber == 2 && boot.control.playSt.faction == 0) {
            "expected Turn 2 Player Phase at f3258"
        }
        boot.battleBmMap.unit[6, 8] = 0
        boot.battleBmMap.unit[5, 4] = 0x82
        boot.units.setPosition(0x82, 4, 5)

        rig.runTo(3395)
        val b2LastHbi = mapOf(
            3401 to bfHelp.helpInfoMbpHp,
            3488 to bfHelp.helpInfoMbpWTriEffA,
            3683 to bfHelp.helpInfoMbpHp,
        )
        val b2VramSnaps = setOf(3482, 3565, 3677)
        rig.runTo(3711) {
            val step = rig.captureFrame
            if (step in 3396..3710) {
                verifyForecastHelpStep(
                    step = step,
                    lastStep = 3710,
                    lastHbiCheckpoints = b2LastHbi,
                    vramSnapshots = b2VramSnaps,
                    expectRightSideClamp = true,
                )
            }
        }
        assertSame(bfHelp.helpInfoMbpHp, box.getLastHelpBoxInfo(), "B2 final sLastHbi")
    }

    @Test
    @Tag("serial")
    fun `steady-state settled help box in stat screen, weapon select, and forecast allocates zero bytes per frame`() {
        assumeTrue(AllocationMeter.supported && ref.available && romFile.isFile)

        fun assertZeroAllocRun(label: String, measure: () -> LongArray) {
            val first = measure()
            val second = measure()
            var best = 0
            var current = 0
            for (i in first.indices) {
                current = if (minOf(first[i], second[i]) == 0L) current + 1 else 0
                best = maxOf(best, current)
            }
            assertTrue(best >= 45, "$label longest zero-allocation run: $best of ${first.size} frames")
        }

        assertZeroAllocRun("StatScreen help") {
            val inputs = IntArray(1650)
            inputs[1249] = KEY_LEFT
            inputs[1324] = KEY_R
            inputs[1359] = KEY_R
            val rig = Rig(inputs, withPack = true)
            rig.runTo(1375)
            waitHelpSettled(rig, "StatScreen")
            measureFrames(rig, 60)
        }

        assertZeroAllocRun("WeaponSelect help") {
            val run = ref.run(RUN_HELP_CONTEXTS)
            val inputs = IntArray(1700)
            for (i in 0..1409) inputs[i] = run.inputs[i]
            val rig = Rig(inputs, withPack = true)
            rig.runTo(1425)
            waitHelpSettled(rig, "WeaponSelect")
            measureFrames(rig, 60)
        }

        assertZeroAllocRun("BattleForecast help") {
            val run = ref.run(RUN_HELP_CONTEXTS)
            val inputs = IntArray(2200)
            for (i in 0..1924) {
                inputs[i] = if (i in 1619..1849) 0 else run.inputs[i]
            }
            val rig = Rig(inputs, withPack = true)
            rig.runTo(1940)
            waitHelpSettled(rig, "BattleForecast")
            measureFrames(rig, 60)
        }
    }

    private fun waitHelpSettled(rig: Rig, label: String) {
        val boot = rig.boot
        val box = checkNotNull(boot.helpBox)
        check(boot.engine.find(box.script) != null) { "$label HelpBox not open" }
        var guard = 0
        while (boot.engine.find(box.introScript) != null ||
            boot.engine.find(box.textScrollScript) != null
        ) {
            check(guard++ < 10_000) { "$label HelpBox text did not settle" }
            rig.step()
        }
    }

    private fun assertUiHandMatches(
        cap: List<Int>?,
        own: List<Int>?,
        capClock: Int,
        ownClock: Int,
        hOffsets: IntArray,
        label: String,
    ) {
        if (cap == null || own == null) {
            assertEquals(cap, own, label)
            return
        }
        assertEquals(cap[0], own[0], "$label attr0")
        assertEquals(cap[2], own[2], "$label attr2")
        assertEquals(cap[1] and 0xFE00, own[1] and 0xFE00, "$label attr1 flags")
        fun signedX(attr1: Int): Int {
            val raw = attr1 and 0x1FF
            return if (raw >= 256) raw - 512 else raw
        }
        val capBaseX = signedX(cap[1]) - hOffsets[capClock and 0x1F]
        val ownBaseX = signedX(own[1]) - hOffsets[ownClock and 0x1F]
        assertEquals(capBaseX, ownBaseX, "$label base x")
    }

    private fun measureFrames(rig: Rig, count: Int): LongArray {
        repeat(20) { rig.step() }
        val bytes = LongArray(count)
        for (i in bytes.indices) {
            val before = AllocationMeter.current()
            rig.step()
            bytes[i] = AllocationMeter.current() - before
        }
        return bytes
    }

    private fun assertHelpBoxFields(capHb: ProcArrayDump.Proc, s: HelpBoxState, step: Int) {
        assertEquals(
            listOf(0x38, 0x3A, 0x3C, 0x3E, 0x40, 0x42, 0x44, 0x46, 0x48, 0x4A, 0x4C, 0x4E)
                .map { capHb.u16(it) },
            listOf(
                s.xBoxInit, s.yBoxInit, s.xBoxFinal, s.yBoxFinal, s.wBoxInit, s.hBoxInit,
                s.wBoxFinal, s.hBoxFinal, s.timer, s.timerMax, s.msgId, s.item,
            ).map { it and 0xFFFF },
            "helpBox fields f$step",
        )
        assertEquals(capHb.u8(0x52) != 0, s.noHelpSprite, "helpBox noHelpSprite f$step")
        if (capHb.scrCur > 1) {
            assertEquals(
                listOf(0x30, 0x32, 0x34, 0x36).map { capHb.u16(it) },
                listOf(s.xBox, s.yBox, s.wBox, s.hBox).map { it and 0xFFFF },
                "helpBox rect f$step",
            )
        }
    }

    private fun assertPaletteBank(capPal: ByteArray, ownPal: ShortArray, bank: Int, label: String) {
        val expected = (0 until 16).map { i -> u16(capPal, (bank * 16 + i) * 2) }
        val actual = (0 until 16).map { i -> ownPal[bank * 16 + i].toInt() and 0xFFFF }
        assertEquals(expected, actual, label)
    }

    private fun assertHelpBoxFrameVram(
        vramDump: ByteArray,
        ownVram: ByteArray,
        blockLengths: IntArray,
        step: Int,
    ) {
        for (i in GFX_OFFSETS.indices) {
            val at = DEFAULT_VRAM_OFFSET + GFX_OFFSETS[i]
            for (k in 0 until blockLengths[i]) {
                assertEquals(
                    vramDump[at + k].toInt() and 0xFF,
                    ownVram[at + k].toInt() and 0xFF,
                    "frame OBJ VRAM block $i byte $k f$step",
                )
            }
        }
    }

    private fun assertHelpBoxTextVram(vramDump: ByteArray, ownVram: ByteArray, step: Int) {
        for (stripIdx in 0 until 3) {
            val base = DEFAULT_VRAM_OFFSET + stripIdx * 0x800
            for (halfOffset in intArrayOf(0, 0x400)) {
                for (b in 0 until 0x360) {
                    val at = base + halfOffset + b
                    assertEquals(
                        vramDump[at].toInt() and 0xFF,
                        ownVram[at].toInt() and 0xFF,
                        "text strip $stripIdx VRAM byte 0x${at.toString(16)} f$step",
                    )
                }
            }
        }
    }

    private fun gfxBlockLengths(view: RomView): IntArray {
        val scratch = ByteArray(0x2000)
        return IntArray(GFX_BLOCKS.size) { view.decompressInto(GFX_BLOCKS[it], scratch, 0) }
    }

    private companion object {
        const val RUN_STATSCREEN = "ram_trace_prologue_statscreen"
        const val RUN_HELP_CONTEXTS = "ram_trace_prologue_help_contexts"
        const val IDLE_FRAME = 1172
        const val IDLE_POSITION = 16

        const val KEY_LEFT = 0x0020
        const val KEY_R = 0x0100

        const val ITEM_SWORD_STEEL = 0x1E03
        const val ITEM_LANCE_SILVER = 0x1417
        const val ITEM_VULNERARY = 0x036C

        const val HELP_PAL_BANK = 0x15
        const val DEFAULT_VRAM_OFFSET = 0x13000
        const val EXPECTED_OAM2_BASE = 0x5180

        val GFX_BLOCKS = intArrayOf(0x08A0285C, 0x08A02884, 0x08A028AC, 0x08A02914, 0x08A02980)
        val GFX_OFFSETS = intArrayOf(0x360, 0x760, 0xB60, 0xF60, 0x1360)

        const val MOVE_CTRL = "gProcScr_HelpBoxMoveCtrl"
        const val BOX = "gProcScr_HelpBox"
        const val MENU_SCRIPT = "sProc_Menu"
        const val PANEL_SCRIPT = "gProcCmd_MenuItemPanel"
        const val FACE_SCRIPT = "gProcScr_E_FACE"

        const val SS_HELP = 0x14
        const val OFF_INFO_X = 16
        const val OFF_INFO_Y = 17
        const val CLOCK = 0x03000014
        const val IWRAM = GbaMem.IWRAM
        const val H_OFFSET_LOOKUP = 0x085B6498

        const val PROC_LOCK_CNT = 0x28
        const val MENU_DEF = 0x30
        const val MENU_ITEM_COUNT = 0x60
        const val MENU_ITEM_CUR = 0x61
        const val MENU_ITEM_PREV = 0x62

        const val ADDR_HELP_MBP_WTRI_EFF_A = 0x08A00FD0
        const val ADDR_HELP_MBP_HP = 0x08A00FEC
        const val ADDR_HELP_MBP_MT = 0x08A01008
        const val ADDR_HELP_MBP_HIT = 0x08A01024
        const val ADDR_HELP_MBP_CRT = 0x08A01040
        const val ADDR_HELP_MBP_WTRI_EFF_B = 0x08A0105C

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
        fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)
        fun WatchTrace.s16(step: Int, o: Int): Int = u16(step, o).toShort().toInt()
        fun ProcArrayDump.Proc.s8(field: Int): Int = u8(field).toByte().toInt()

        fun isBoxOrTabAttr2(a2: Int): Boolean {
            val chr = a2 and 0x3FF
            val pal = (a2 ushr 12) and 0xF
            return (pal == 5 && chr in 0x180..0x1FF) || a2 == 0x01FB
        }

        fun captureOamBoxEntries(oamBuf: ByteArray): List<List<Int>> {
            val out = ArrayList<List<Int>>()
            for (i in 0 until OamBuffer.OBJ_COUNT) {
                val a0 = u16(oamBuf, i * 8)
                if ((a0 and 0x0300) == 0x0200) continue
                val a1 = u16(oamBuf, i * 8 + 2)
                val a2 = u16(oamBuf, i * 8 + 4)
                if (isBoxOrTabAttr2(a2)) out += listOf(a0, a1, a2)
            }
            return out
        }

        fun ownOamBoxEntries(oam: OamBuffer): List<List<Int>> {
            val out = ArrayList<List<Int>>()
            for (i in 0 until oam.hiPut / 4) {
                val a0 = oam.buffer[i * 4].toInt() and 0xFFFF
                if ((a0 and 0x0300) == 0x0200) continue
                val a1 = oam.buffer[i * 4 + 1].toInt() and 0xFFFF
                val a2 = oam.buffer[i * 4 + 2].toInt() and 0xFFFF
                if (isBoxOrTabAttr2(a2)) out += listOf(a0, a1, a2)
            }
            return out
        }

        fun findCapUiHand(oamBuf: ByteArray): List<Int>? {
            for (i in 0 until OamBuffer.OBJ_COUNT) {
                val a0 = u16(oamBuf, i * 8)
                if ((a0 and 0x0300) == 0x0200) continue
                val a1 = u16(oamBuf, i * 8 + 2)
                val a2 = u16(oamBuf, i * 8 + 4)
                if (a2 == 0 && (a1 and 0xC000) == 0x4000) return listOf(a0, a1, a2)
            }
            return null
        }

        fun findOwnUiHand(oam: OamBuffer): List<Int>? {
            for (i in 0 until oam.hiPut / 4) {
                val a0 = oam.buffer[i * 4].toInt() and 0xFFFF
                if ((a0 and 0x0300) == 0x0200) continue
                val a1 = oam.buffer[i * 4 + 1].toInt() and 0xFFFF
                val a2 = oam.buffer[i * 4 + 2].toInt() and 0xFFFF
                if (a2 == 0 && (a1 and 0xC000) == 0x4000) return listOf(a0, a1, a2)
            }
            return null
        }
    }
}
