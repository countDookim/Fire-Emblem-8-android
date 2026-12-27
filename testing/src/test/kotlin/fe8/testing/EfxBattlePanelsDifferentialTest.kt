package fe8.testing

import fe8.game.RomView
import fe8.game.bm.EfxBattlePanels
import fe8.game.bm.EfxBattlePanels.HpBarColorChangeCallback
import fe8.game.bm.EfxBattlePanels.SplitedColorBuf
import fe8.game.bm.EfxBattlePanels.WeaponIconCallback
import fe8.game.bm.EfxBattlePanels.WeaponIconEndCallback
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.anim.Anim
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * Differential verification of [EfxBattlePanels] (`ProcScr_efxWeaponIcon` /
 * `src/banim-efxflashobj.c`, `ProcScr_efxHPBarColorChange` / `src/banim-efxflashunit.c`, and
 * `EfxAdvanceFrameLut` / `src/banim-ekrutils.c`) against `ram_trace_prologue_attack`
 * (`f1504..1986`, BA-p9d).
 *
 * Both procs start on `PROC_TREE_3` at `f1505` with zeroed counters and run once per step across
 * `f1506..1984`, skipping the `InBattleMainRoutine` VBlank overrun steps recorded by `BA-cap3`
 * via [BattleAnimStepGating.mainOverrunFrames], before ending at `f1985` via
 * `EndProcEfxWeaponIcon` (which triggers `sub_8054F78`
 * and clears `gpProcEfxWeaponIcon`) and `EndEfxHPBarColorChange` (which leaves
 * `gpProcEfxHpBarColorChange` stale).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(120)
class EfxBattlePanelsDifferentialTest {
    private var steps: Map<Int, Step>? = null
    private var rom: RomView? = null

    @AfterAll
    fun release() {
        steps = null
        rom = null
    }

    private fun u8(e: ByteArray, a: Int, base: Int = EWRAM): Int = e[a - base].toInt() and 0xFF
    private fun u16(e: ByteArray, a: Int, base: Int = EWRAM): Int =
        u8(e, a, base) or (u8(e, a + 1, base) shl 8)
    private fun s16(e: ByteArray, a: Int, base: Int = EWRAM): Int =
        u16(e, a, base).toShort().toInt()
    private fun u32(e: ByteArray, a: Int, base: Int = EWRAM): Int =
        u16(e, a, base) or (u16(e, a + 2, base) shl 16)

    private fun romData(): RomView {
        rom?.let { return it }
        val file = File(
            System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
            "baserom.gba",
        )
        assumeTrue(file.isFile, "ROM not present (run tools/setup.sh)")
        return RomView.ofRom(file.readBytes()).also { rom = it }
    }

    private fun load(): Map<Int, Step> {
        steps?.let { return it }
        val ref = ReferenceData.fromEnvironment()
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val names = ProcArrayDump.romNames()
        val nm = ProcArrayDump.nmFile()
        assumeTrue(names.isNotEmpty() && nm != null, "decomp nm file not present")
        val funcs = HashMap<Int, String>()
        nm!!.forEachLine { line ->
            val p = line.split(" ")
            if (p.size >= 4 && p[2] == "T") funcs[p[0].toLong(16).toInt() or 1] = p[3]
        }

        val capture = ref.run(RUN)
        val byStep = capture.dumps.entries.associate { it.value to it.key }
        val out = HashMap<Int, Step>(LAST_STEP - FIRST_STEP + 1)

        for (n in FIRST_STEP..LAST_STEP) {
            val dumpName = byStep.getValue(n)
            val e = capture.region(dumpName, "ewram")
            val iw = capture.region(dumpName, "iwram")
            val all = ProcArrayDump.ofEwram(e, names)

            val iconProc = all.find("ProcScr_efxWeaponIcon")?.let { p ->
                val endFn = p.u32(0x08)
                val cbFn = p.u32(0x0C)
                WeaponIconSnap(
                    addr = p.address,
                    cb = if (cbFn == 0) null else funcs[cbFn],
                    endCb = if (endFn == 0) null else funcs[endFn],
                    cursor = p.scrCur,
                    timer = p.u16(0x2C).toShort().toInt(),
                    frame = p.u32(0x44),
                    frameLut = p.u32(0x48),
                    unk4C = p.u32(0x4C),
                    invalid = p.u32(0x50) != 0,
                    eff1 = p.u32(0x54),
                    eff2 = p.u32(0x58),
                )
            }

            val colorProc = all.find("ProcScr_efxHPBarColorChange")?.let { p ->
                val endFn = p.u32(0x08)
                val cbFn = p.u32(0x0C)
                HpBarColorSnap(
                    addr = p.address,
                    cb = if (cbFn == 0) null else funcs[cbFn],
                    endCb = if (endFn == 0) null else funcs[endFn],
                    cursor = p.scrCur,
                    disabled = p.u8(0x29) != 0,
                    timer1 = p.u16(0x2C).toShort().toInt(),
                    timer2 = p.u16(0x2E).toShort().toInt(),
                    frame1 = p.u32(0x44),
                    frameLut1 = p.u32(0x48),
                    frame2 = p.u32(0x4C),
                    frameLut2 = p.u32(0x50),
                    unk54 = p.u32(0x54),
                    unk58 = p.u32(0x58),
                    animAddr = p.u32(0x5C),
                )
            }

            val splitBufs = if (n == 1505) {
                mapOf(
                    SplitedColorBuf.A to IntArray(48) { u8(e, SPLITED_COLOR_BUF_A + it) },
                    SplitedColorBuf.B to IntArray(48) { u8(e, SPLITED_COLOR_BUF_B + it) },
                    SplitedColorBuf.C to IntArray(48) { s16(e, SPLITED_COLOR_BUF_C + it * 2) },
                    SplitedColorBuf.D to IntArray(48) { u8(e, SPLITED_COLOR_BUF_D + it) },
                    SplitedColorBuf.E to IntArray(48) { u8(e, SPLITED_COLOR_BUF_E + it) },
                    SplitedColorBuf.F to IntArray(48) { s16(e, SPLITED_COLOR_BUF_F + it * 2) },
                )
            } else {
                emptyMap()
            }

            out[n] = Step(
                gpWeaponIcon = u32(e, GP_PROC_EFX_WEAPON_ICON),
                gpHpBarColorChange = u32(e, GP_PROC_EFX_HP_BAR_COLOR_CHANGE),
                icon = iconProc,
                color = colorProc,
                factionPal = intArrayOf(s16(e, FACTION_PAL), s16(e, FACTION_PAL + 2)),
                gaugeHp = intArrayOf(s16(e, GAUGE_HP), s16(e, GAUGE_HP + 2)),
                effectiveness = intArrayOf(s16(e, EFFECTIVENESS), s16(e, EFFECTIVENESS + 2)),
                flashHpBarActive = all.find("ProcScr_efxFlashHPBar") != null,
                modifiedPalette = u8(iw, S_MODIFIED_PALETTE, IWRAM),
                palObjLeft = IntArray(16) { u16(e, PALETTE_BUFFER + 0x1B * 32 + it * 2) },
                palObjRight = IntArray(16) { u16(e, PALETTE_BUFFER + 0x1C * 32 + it * 2) },
                splitBufs = splitBufs,
            )
        }
        steps = out
        return out
    }

    private fun assertIconMatches(
        stepNum: Int,
        expected: WeaponIconSnap,
        actual: EfxBattlePanels.ProcEfxWeaponIcon,
    ) {
        assertTrue(actual.active, "f$stepNum icon active")
        assertFalse(actual.ended, "f$stepNum icon ended")
        assertEquals(expected.cursor, actual.cursor, "f$stepNum icon cursor")
        val actualCb = if (actual.callback == WeaponIconCallback.MAIN) "sub_8054F10" else null
        assertEquals(expected.cb, actualCb, "f$stepNum icon cb")
        val actualEndCb =
            if (actual.endCallback == WeaponIconEndCallback.RESTORE) "sub_8054F78" else null
        assertEquals(expected.endCb, actualEndCb, "f$stepNum icon endCb")
        assertEquals(expected.timer, actual.timer, "f$stepNum icon timer")
        assertEquals(expected.frame, actual.frame, "f$stepNum icon frame")
        assertEquals(expected.frameLut, actual.frameLut, "f$stepNum icon frameLut")
        assertEquals(expected.unk4C, actual.unk4C, "f$stepNum icon unk4C")
        assertEquals(expected.invalid, actual.invalid, "f$stepNum icon invalid")
        assertEquals(expected.eff1, actual.eff1, "f$stepNum icon eff1")
        assertEquals(expected.eff2, actual.eff2, "f$stepNum icon eff2")
    }

    private fun assertColorMatches(
        stepNum: Int,
        expected: HpBarColorSnap,
        actual: EfxBattlePanels.ProcEfxHpBarColorChange,
    ) {
        assertTrue(actual.active, "f$stepNum color active")
        assertFalse(actual.ended, "f$stepNum color ended")
        assertEquals(expected.cursor, actual.cursor, "f$stepNum color cursor")
        val actualCb = when (actual.callback) {
            HpBarColorChangeCallback.MAIN -> "EfxHPBarColorChangeMain"
            null -> null
        }
        assertEquals(expected.cb, actualCb, "f$stepNum color cb")
        assertNull(expected.endCb, "f$stepNum color endCb")
        assertEquals(expected.disabled, actual.disabled, "f$stepNum color disabled")
        assertEquals(expected.timer1, actual.timer1, "f$stepNum color timer1")
        assertEquals(expected.timer2, actual.timer2, "f$stepNum color timer2")
        assertEquals(expected.frame1, actual.frame1, "f$stepNum color frame1")
        assertEquals(expected.frameLut1, actual.frameLut1, "f$stepNum color frameLut1")
        assertEquals(expected.frame2, actual.frame2, "f$stepNum color frame2")
        assertEquals(expected.frameLut2, actual.frameLut2, "f$stepNum color frameLut2")
        assertEquals(expected.unk54, actual.unk54, "f$stepNum color unk54")
        assertEquals(expected.unk58, actual.unk58, "f$stepNum color unk58")
        assertNotEquals(0, expected.animAddr, "f$stepNum color animAddr")
        assertNotNull(actual.anim, "f$stepNum color anim")
    }

    @Test
    @VerifiesPort(
        "NewEfxWeaponIcon",
        "sub_8054F10",
        "EndProcEfxWeaponIcon",
        "sub_8054F78",
    )
    fun `weapon icon lifecycle, sub_8054F10 stepping, and end callback against prologue attack`() {
        val s = load()
        val romView = romData()
        val hookCalls = ArrayList<String>()

        val hooks = object : EfxBattlePanels.Hooks {
            override fun resetIconGraphics() {
                hookCalls += "resetIconGraphics"
            }

            override fun loadIconPalette(index: Int, dest: Int) {
                hookCalls += "loadIconPalette($index,$dest)"
            }

            override fun efxPalWhiteInOut(palLineBase: Int, line: Int, length: Int, ref: Int) {
                hookCalls += "efxPalWhiteInOut($palLineBase,$line,$length,$ref)"
            }

            override fun enablePaletteSync() {
                hookCalls += "enablePaletteSync"
            }
        }

        val panels = EfxBattlePanels(romView, hooks = hooks)
        val f1504 = s.getValue(1504)
        assertNull(f1504.icon, "f1504 ProcScr_efxWeaponIcon absent")
        assertEquals(0, f1504.gpWeaponIcon, "f1504 gpProcEfxWeaponIcon")
        assertNull(panels.gpProcEfxWeaponIcon, "pre-start gpProcEfxWeaponIcon")

        val f1505 = s.getValue(1505)
        val icon = panels.newEfxWeaponIcon(f1505.effectiveness[0], f1505.effectiveness[1])
        assertTrue(hookCalls.isEmpty(), "NewEfxWeaponIcon emits no hooks on start")
        assertSame(icon, panels.gpProcEfxWeaponIcon, "f1505 gpProcEfxWeaponIcon")
        assertNotEquals(0, f1505.gpWeaponIcon, "f1505 dump gpProcEfxWeaponIcon")
        assertEquals(f1505.icon!!.addr, f1505.gpWeaponIcon, "f1505 gpProcEfxWeaponIcon addr")
        assertEquals(EfxBattlePanels.ROM_LUT_WEAPON_ICON, f1505.icon.frameLut, "f1505 frame_lut")
        assertIconMatches(1505, f1505.icon, icon)

        val wrapSteps = ArrayList<Int>()
        val unk4CValues = ArrayList<Int>()
        unk4CValues += icon.unk4C

        for (n in 1506..1984) {
            val step = s.getValue(n)
            val prev = s.getValue(n - 1)
            hookCalls.clear()

            if (n in NO_RUN_STEPS) {
                assertEquals(prev.icon, step.icon, "f$n no-run icon unchanged")
                assertIconMatches(n, step.icon!!, icon)
                continue
            }

            val willWrap = icon.timer == 0 &&
                romView.u16(icon.frameLut + icon.frame * 4).toShort().toInt() == -2
            if (willWrap) wrapSteps += n

            panels.sub8054F10(icon)
            assertEquals(
                listOf("resetIconGraphics", "enablePaletteSync"),
                hookCalls,
                "f$n sub_8054F10 hook order",
            )
            assertSame(icon, panels.gpProcEfxWeaponIcon, "f$n gpProcEfxWeaponIcon")
            assertEquals(step.icon!!.addr, step.gpWeaponIcon, "f$n gpProcEfxWeaponIcon addr")
            assertIconMatches(n, step.icon, icon)
            unk4CValues += icon.unk4C
        }

        assertEquals(14, wrapSteps.size, "weapon icon -2 restart count")
        assertEquals(
            listOf(
                1538, 1570, 1603, 1635, 1667, 1699, 1731,
                1764, 1797, 1829, 1861, 1893, 1925, 1957,
            ),
            wrapSteps,
            "weapon icon wrap steps",
        )
        assertEquals(0, unk4CValues.min(), "weapon icon min unk4C")
        assertEquals(16, unk4CValues.max(), "weapon icon max unk4C")
        assertEquals(4, icon.timer, "f1984 final timer")
        assertEquals(11, icon.frame, "f1984 final frame")

        // f1985: EndProcEfxWeaponIcon runs sub_8054F78 end callback, ends proc, clears pointer.
        val f1985 = s.getValue(1985)
        val f1986 = s.getValue(1986)
        assertNull(f1985.icon, "f1985 ProcScr_efxWeaponIcon gone")
        assertEquals(0, f1985.gpWeaponIcon, "f1985 gpProcEfxWeaponIcon cleared")
        assertEquals(1, f1985.modifiedPalette, "f1985 sModifiedPalette set by sub_8054F78")
        assertNull(f1986.icon, "f1986 ProcScr_efxWeaponIcon stays gone")
        assertEquals(0, f1986.gpWeaponIcon, "f1986 gpProcEfxWeaponIcon stays cleared")
        assertEquals(0, f1986.modifiedPalette, "f1986 sModifiedPalette cleared after VBlank")

        hookCalls.clear()
        panels.endProcEfxWeaponIcon()
        assertEquals(
            listOf("resetIconGraphics", "enablePaletteSync"),
            hookCalls,
            "f1985 sub_8054F78 end callback hook order",
        )
        assertFalse(icon.active, "f1985 icon active")
        assertTrue(icon.ended, "f1985 icon ended")
        assertNull(icon.callback, "f1985 icon callback")
        assertEquals(4, icon.cursor, "f1985 icon cursor stays 4")
        assertNull(panels.gpProcEfxWeaponIcon, "f1985 gpProcEfxWeaponIcon cleared")
    }

    @Test
    @VerifiesPort(
        "NewEfxHpBarColorChange",
        "EfxHPBarColorChangeMain",
        "EndEfxHPBarColorChange",
        "EfxAdvanceFrameLut",
    )
    fun `hp bar color change lifecycle, EfxHPBarColorChangeMain, and EfxAdvanceFrameLut`() {
        val s = load()
        val romView = romData()
        var curStep = s.getValue(1504)
        val hookCalls = ArrayList<String>()
        val splitBufs = SplitedColorBuf.entries.associateWith { IntArray(48) }
        val palObjL = IntArray(16)
        val palObjR = IntArray(16)

        val env = object : EfxBattlePanels.Env {
            override val factionPal: IntArray get() = curStep.factionPal
            override val gaugeHp: IntArray get() = curStep.gaugeHp
        }

        val hooks = object : EfxBattlePanels.Hooks {
            override fun efxSplitColor(palAddr: Int, dst: SplitedColorBuf, length: Int) {
                hookCalls += "efxSplitColor(0x${palAddr.toUInt().toString(16)},$dst,$length)"
                val out = splitBufs.getValue(dst)
                for (i in 0 until length) {
                    val c = romView.u16(palAddr + i * 2)
                    out[i * 3] = c and 0x1F
                    out[i * 3 + 1] = (c ushr 5) and 0x1F
                    out[i * 3 + 2] = (c ushr 10) and 0x1F
                }
            }

            override fun sub8071574(
                src1: SplitedColorBuf,
                src2: SplitedColorBuf,
                pal: SplitedColorBuf,
                length: Int,
                ref: Int,
            ) {
                hookCalls += "sub8071574($src1,$src2,$pal,$length,$ref)"
                val b1 = splitBufs.getValue(src1)
                val b2 = splitBufs.getValue(src2)
                val out = splitBufs.getValue(pal)
                for (i in 0 until length * 3) {
                    out[i] = (((b2[i] - b1[i]) * 0x100) / ref).toShort().toInt()
                }
            }

            override fun efxDecodeSplitedPalette(
                palBank: Int,
                src1: SplitedColorBuf,
                src2: SplitedColorBuf,
                src3: SplitedColorBuf,
                length: Int,
                ref: Int,
                unk: Int,
            ) {
                hookCalls += "efxDecodeSplitedPalette($palBank,$src1,$src2,$src3,$length,$ref,$unk)"
                val dst = if (palBank == EfxBattlePanels.OBPAL_EFXHPBAR_L) palObjL else palObjR
                val b1 = splitBufs.getValue(src1)
                val b2 = splitBufs.getValue(src2)
                val b3 = splitBufs.getValue(src3)
                for (i in 0 until length) {
                    val r: Int
                    val g: Int
                    val b: Int
                    if (ref != unk) {
                        r = ((b3[i * 3] * ref) shr 8) + b1[i * 3]
                        g = ((b3[i * 3 + 1] * ref) shr 8) + b1[i * 3 + 1]
                        b = ((b3[i * 3 + 2] * ref) shr 8) + b1[i * 3 + 2]
                    } else {
                        r = b2[i * 3]
                        g = b2[i * 3 + 1]
                        b = b2[i * 3 + 2]
                    }
                    dst[i] = (r and 0x1F) or ((g and 0x1F) shl 5) or ((b and 0x1F) shl 10)
                }
            }

            override fun cpuFastCopy(srcAddr: Int, palBank: Int, size: Int) {
                hookCalls += "cpuFastCopy(0x${srcAddr.toUInt().toString(16)},$palBank,$size)"
            }

            override fun enablePaletteSync() {
                hookCalls += "enablePaletteSync"
            }
        }

        val panels = EfxBattlePanels(romView, env, hooks)
        assertNull(curStep.color, "f1504 ProcScr_efxHPBarColorChange absent")
        assertEquals(0, curStep.gpHpBarColorChange, "f1504 gpProcEfxHpBarColorChange")
        assertNull(panels.gpProcEfxHpBarColorChange, "pre-start gpProcEfxHpBarColorChange")

        val f1505 = s.getValue(1505)
        curStep = f1505
        val anim = Anim()
        val color = panels.newEfxHpBarColorChange(anim)
        assertSame(color, panels.gpProcEfxHpBarColorChange, "f1505 gpProcEfxHpBarColorChange")
        assertSame(anim, color.anim, "f1505 color.anim")
        assertNotEquals(0, f1505.gpHpBarColorChange, "f1505 dump gpProcEfxHpBarColorChange")
        assertEquals(
            f1505.color!!.addr,
            f1505.gpHpBarColorChange,
            "f1505 gpProcEfxHpBarColorChange addr",
        )
        assertEquals(
            EfxBattlePanels.ROM_LUT_HP_BAR_COLOR_1,
            f1505.color.frameLut1,
            "f1505 frame_lut1",
        )
        assertEquals(
            EfxBattlePanels.ROM_LUT_HP_BAR_COLOR_2,
            f1505.color.frameLut2,
            "f1505 frame_lut2",
        )
        assertColorMatches(1505, f1505.color, color)

        val facL = f1505.factionPal[0]
        val facR = f1505.factionPal[1]
        val palBaseL = (EfxBattlePanels.ROM_PAL_HP_BAR_BASE + facL * 0x20).toUInt().toString(16)
        val palFlashL = (EfxBattlePanels.ROM_PAL_HP_BAR_FLASH + facL * 0x20).toUInt().toString(16)
        val palBaseR = (EfxBattlePanels.ROM_PAL_HP_BAR_BASE + facR * 0x20).toUInt().toString(16)
        val palFlashR = (EfxBattlePanels.ROM_PAL_HP_BAR_FLASH + facR * 0x20).toUInt().toString(16)
        assertEquals(
            listOf(
                "efxSplitColor(0x$palBaseL,A,16)",
                "efxSplitColor(0x$palFlashL,B,16)",
                "sub8071574(A,B,C,16,5)",
                "efxSplitColor(0x$palBaseR,D,16)",
                "efxSplitColor(0x$palFlashR,E,16)",
                "sub8071574(D,E,F,16,5)",
            ),
            hookCalls,
            "f1505 NewEfxHpBarColorChange hook order",
        )
        for (buf in SplitedColorBuf.entries) {
            assertArrayEquals(
                f1505.splitBufs.getValue(buf),
                splitBufs.getValue(buf),
                "f1505 gEfxSplitedColorBuf$buf",
            )
        }

        val c1WrapSteps = ArrayList<Int>()
        val c2WrapSteps = ArrayList<Int>()
        val unk54Values = ArrayList<Int>()
        val unk58Values = ArrayList<Int>()
        unk54Values += color.unk54
        unk58Values += color.unk58

        for (n in 1506..1984) {
            val step = s.getValue(n)
            val prev = s.getValue(n - 1)
            curStep = step
            hookCalls.clear()

            if (n in NO_RUN_STEPS) {
                assertEquals(prev.color, step.color, "f$n no-run color unchanged")
                assertColorMatches(n, step.color!!, color)
                continue
            }

            assertTrue(step.gaugeHp.all { it <= 80 }, "f$n gaugeHp <= 80")
            if (color.timer1 == 0 &&
                romView.u16(color.frameLut1 + color.frame1 * 4).toShort().toInt() == -2
            ) {
                c1WrapSteps += n
            }
            if (color.timer2 == 0 &&
                romView.u16(color.frameLut2 + color.frame2 * 4).toShort().toInt() == -2
            ) {
                c2WrapSteps += n
            }

            panels.efxHpBarColorChangeMain(color)
            assertSame(color, panels.gpProcEfxHpBarColorChange, "f$n gpProcEfxHpBarColorChange")
            assertEquals(
                step.color!!.addr,
                step.gpHpBarColorChange,
                "f$n gpProcEfxHpBarColorChange addr",
            )
            assertColorMatches(n, step.color, color)

            assertEquals(
                listOf(
                    "efxDecodeSplitedPalette(11,A,B,C,16,${color.unk54},5)",
                    "efxDecodeSplitedPalette(12,D,E,F,16,${color.unk54},5)",
                    "enablePaletteSync",
                ),
                hookCalls,
                "f$n EfxHPBarColorChangeMain hook order",
            )

            if (!step.flashHpBarActive) {
                assertArrayEquals(step.palObjLeft, palObjL, "f$n PAL_OBJ(11)")
                assertArrayEquals(step.palObjRight, palObjR, "f$n PAL_OBJ(12)")
            }

            unk54Values += color.unk54
            unk58Values += color.unk58
        }

        assertEquals(13, c1WrapSteps.size, "color1 -2 restart count")
        assertEquals(
            listOf(
                1542, 1578, 1615, 1651, 1687, 1723, 1760,
                1797, 1833, 1869, 1905, 1941, 1977,
            ),
            c1WrapSteps,
            "color1 wrap steps",
        )
        assertEquals(5, c2WrapSteps.size, "color2 -2 restart count")
        assertEquals(listOf(1587, 1667, 1747, 1829, 1909), c2WrapSteps, "color2 wrap steps")
        assertEquals(0, unk54Values.min(), "color unk54 min")
        assertEquals(5, unk54Values.max(), "color unk54 max")
        assertEquals(0, unk58Values.min(), "color unk58 min")
        assertEquals(4, unk58Values.max(), "color unk58 max")
        assertEquals(4, color.frame1, "f1984 final frame1")
        assertEquals(8, color.frame2, "f1984 final frame2")

        // f1985: EndEfxHPBarColorChange calls Proc_End without clearing gpProcEfxHpBarColorChange.
        val f1984 = s.getValue(1984)
        val f1985 = s.getValue(1985)
        val f1986 = s.getValue(1986)
        assertNull(f1985.color, "f1985 ProcScr_efxHPBarColorChange gone")
        assertEquals(
            f1984.gpHpBarColorChange,
            f1985.gpHpBarColorChange,
            "f1985 gpProcEfxHpBarColorChange keeps stale pointer",
        )
        assertNull(f1986.color, "f1986 ProcScr_efxHPBarColorChange stays gone")
        assertEquals(
            f1984.gpHpBarColorChange,
            f1986.gpHpBarColorChange,
            "f1986 gpProcEfxHpBarColorChange keeps stale pointer",
        )

        hookCalls.clear()
        panels.endEfxHpBarColorChange()
        assertTrue(hookCalls.isEmpty(), "EndEfxHPBarColorChange emits no hooks")
        assertFalse(color.active, "f1985 color active")
        assertTrue(color.ended, "f1985 color ended")
        assertNull(color.callback, "f1985 color callback")
        assertEquals(3, color.cursor, "f1985 color cursor stays 3")
        assertSame(color, panels.gpProcEfxHpBarColorChange, "f1985 gpProcEfxHpBarColorChange stale")
    }

    private data class WeaponIconSnap(
        val addr: Int,
        val cb: String?,
        val endCb: String?,
        val cursor: Int,
        val timer: Int,
        val frame: Int,
        val frameLut: Int,
        val unk4C: Int,
        val invalid: Boolean,
        val eff1: Int,
        val eff2: Int,
    )

    private data class HpBarColorSnap(
        val addr: Int,
        val cb: String?,
        val endCb: String?,
        val cursor: Int,
        val disabled: Boolean,
        val timer1: Int,
        val timer2: Int,
        val frame1: Int,
        val frameLut1: Int,
        val frame2: Int,
        val frameLut2: Int,
        val unk54: Int,
        val unk58: Int,
        val animAddr: Int,
    )

    private class Step(
        val gpWeaponIcon: Int,
        val gpHpBarColorChange: Int,
        val icon: WeaponIconSnap?,
        val color: HpBarColorSnap?,
        val factionPal: IntArray,
        val gaugeHp: IntArray,
        val effectiveness: IntArray,
        val flashHpBarActive: Boolean,
        val modifiedPalette: Int,
        val palObjLeft: IntArray,
        val palObjRight: IntArray,
        val splitBufs: Map<SplitedColorBuf, IntArray>,
    )

    private companion object {
        const val RUN = "ram_trace_prologue_attack"
        const val FIRST_STEP = 1504
        const val LAST_STEP = 1986
        const val EWRAM = 0x02000000
        const val IWRAM = 0x03000000

        const val GP_PROC_EFX_WEAPON_ICON = 0x02017774
        const val GP_PROC_EFX_HP_BAR_COLOR_CHANGE = 0x0201777C
        const val SPLITED_COLOR_BUF_A = 0x0201F948
        const val SPLITED_COLOR_BUF_B = 0x0201F978
        const val SPLITED_COLOR_BUF_C = 0x0201F9A8
        const val SPLITED_COLOR_BUF_D = 0x0201FA08
        const val SPLITED_COLOR_BUF_E = 0x0201FA38
        const val SPLITED_COLOR_BUF_F = 0x0201FA68
        const val PALETTE_BUFFER = 0x020228A8
        const val FACTION_PAL = 0x0203E114
        const val GAUGE_HP = 0x0203E1AC
        const val EFFECTIVENESS = 0x0203E1D8
        const val S_MODIFIED_PALETTE = 0x0300000E

        val NO_RUN_STEPS = BattleAnimStepGating.mainOverrunFrames()
    }
}
