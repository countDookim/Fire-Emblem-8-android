package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BattleGenerate
import fe8.game.bm.BmBattle
import fe8.game.bm.BmSt
import fe8.game.bm.EkrBaseKaiten
import fe8.game.bm.EkrUnitKakudai
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.event.EventEngineProc
import fe8.game.event.EventScriptBattle
import fe8.game.event.EventScriptBattleHost
import fe8.game.event.EventState
import fe8.game.event.ScriptMemory
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.core.math.Interpolate
import gbafe.core.mechanics.Mechanics
import gbafe.core.rng.RngService
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.repeat
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * Differential verification of `NewEkrBaseKaiten`, `EkrBaseKaitenMain` (CLOSE, type 0),
 * `NewEkrUnitKakudai` (CLOSE), `UnitKakudaiPrepareAnimScript`, `UnitKakudaiMain`, and
 * `UnitKakudaiEndNop` against `ram_trace_prologue_attack` (`f1482..1500`) and
 * `ram_trace_prologue_battle` (`f14430..14471`), plus the `ScriptBattleDeamon` lock-false hold
 * across `f14430..14469` (BA-p1c).
 *
 * Dump N is the state after step N. Documented no-run spillover steps (where `InitBattleScreen` /
 * `UnitKakudaiPrepareAnimScript` spanned VBlanks at entry, or `ekrBattle_Init` spilled across
 * `f1498` / `f14469`) are skipped identically to [EkrBattleAppearDifferentialTest].
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(120)
class EkrBattleEntryExtrasDifferentialTest {
    private class KaitenSnap(
        val cb: String?,
        val cur: Int,
        val unk29: Int,
        val timer: Int,
        val term: Int,
        val box: List<Int>,
        val unk36: Int,
        val unk3E: Int,
        val type: Int,
        val unk60: Int,
        val animState: Int,
        val animX: Int,
        val animY: Int,
        val animOam2: Int,
        val animOamBase: Int,
        val animPrio: Int,
        val animScrStart: Int,
    )

    private class KakudaiSnap(
        val cb: String?,
        val cur: Int,
        val timer: Int,
        val term: Int,
        val box: List<Int>,
        val leftPos: Int,
        val rightPos: Int,
        val type: Int,
        val validL: Int,
        val validR: Int,
        val pOaml: Int,
        val pOamr: Int,
    )

    private class DeamonSnap(
        val cb: String?,
        val cur: Int,
        val evtProc: Int,
        val lock: Int,
        val parent: Int,
        val eventAddr: Int,
    )

    private class Step(
        val ram: ByteArray,
        val kaiten: KaitenSnap?,
        val kakudai: KakudaiSnap?,
        val deamon: DeamonSnap?,
    )

    private var romBytes: ByteArray? = null
    private var attackSteps: Map<Int, Step>? = null
    private var scriptSteps: Map<Int, Step>? = null

    @AfterAll
    fun release() {
        romBytes = null
        attackSteps = null
        scriptSteps = null
    }

    private fun u8(e: ByteArray, a: Int) = e[a - EWRAM].toInt() and 0xFF
    private fun u16(e: ByteArray, a: Int) = u8(e, a) or (u8(e, a + 1) shl 8)
    private fun s16(e: ByteArray, a: Int) = u16(e, a).toShort().toInt()
    private fun u32(e: ByteArray, a: Int) = u16(e, a) or (u16(e, a + 2) shl 16)
    private fun rawU32(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF) or
        ((b[o + 1].toInt() and 0xFF) shl 8) or ((b[o + 2].toInt() and 0xFF) shl 16) or
        ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun romData(): ByteArray {
        romBytes?.let { return it }
        val file = File(
            System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
            "baserom.gba",
        )
        assumeTrue(file.isFile, "ROM not present (run tools/setup.sh)")
        return file.readBytes().also { romBytes = it }
    }

    private fun load(run: String, range: IntRange): Map<Int, Step> {
        val ref = ReferenceData.fromEnvironment()
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val names = ProcArrayDump.romNames()
        val nm = ProcArrayDump.nmFile()
        assumeTrue(names.isNotEmpty() && nm != null, "decomp nm file not present")
        val funcs = HashMap<Int, String>()
        nm!!.forEachLine {
            val p = it.split(" ")
            if (p.size >= 4 && p[2] == "T") funcs[p[0].toLong(16).toInt() or 1] = p[3]
        }
        val capture = ref.run(run)
        val byStep = capture.dumps.entries.associate { it.value to it.key }
        val out = HashMap<Int, Step>()
        for (n in range) {
            val e = capture.region(byStep.getValue(n), "ewram")
            val all = ProcArrayDump.ofEwram(e, names)
            val bk = all.find("ProcScr_EkrBaseKaiten")?.let { p ->
                val fn = p.u32(0x0C)
                val anim = p.u32(0x5C)
                KaitenSnap(
                    cb = if (fn == 0) null else funcs[fn],
                    cur = p.scrCur,
                    unk29 = p.u8(0x29),
                    timer = p.u16(0x2C).toShort().toInt(),
                    term = p.u16(0x2E).toShort().toInt(),
                    box = listOf(0x32, 0x34, 0x3A, 0x3C).map { p.u16(it).toShort().toInt() },
                    unk36 = p.u16(0x36).toShort().toInt(),
                    unk3E = p.u16(0x3E).toShort().toInt(),
                    type = p.u32(0x44),
                    unk60 = p.u32(0x60),
                    animState = u16(e, anim),
                    animX = s16(e, anim + 0x02),
                    animY = s16(e, anim + 0x04),
                    animOam2 = u16(e, anim + 0x08),
                    animOamBase = u32(e, anim + 0x1C),
                    animPrio = u16(e, anim + 0x0A),
                    animScrStart = u32(e, anim + 0x24),
                )
            }
            val uk = all.find("ProcScr_ekrUnitKakudai")?.let { p ->
                val fn = p.u32(0x0C)
                KakudaiSnap(
                    cb = if (fn == 0) null else funcs[fn],
                    cur = p.scrCur,
                    timer = p.u16(0x2C).toShort().toInt(),
                    term = p.u16(0x2E).toShort().toInt(),
                    box = listOf(0x32, 0x34, 0x3A, 0x3C).map { p.u16(it).toShort().toInt() },
                    leftPos = p.u16(0x36).toShort().toInt(),
                    rightPos = p.u16(0x38).toShort().toInt(),
                    type = p.u32(0x44),
                    validL = p.u32(0x4C),
                    validR = p.u32(0x50),
                    pOaml = p.u32(0x54),
                    pOamr = p.u32(0x58),
                )
            }
            val sd = all.find("ProcScr_ScriptBattleDeamon")?.let { p ->
                val fn = p.u32(0x0C)
                DeamonSnap(
                    cb = if (fn == 0) null else funcs[fn],
                    cur = p.scrCur,
                    evtProc = p.u32(0x58),
                    lock = p.u16(0x64).toShort().toInt(),
                    parent = p.u32(0x14),
                    eventAddr = all.find("ProcScr_StdEventEngine")?.address ?: 0,
                )
            }
            out[n] = Step(e, bk, uk, sd)
        }
        return out
    }

    private fun attack(): Map<Int, Step> =
        attackSteps ?: load(ATTACK, 1481..ATTACK_END).also { attackSteps = it }

    private fun script(): Map<Int, Step> =
        scriptSteps ?: load(SCRIPT, 14429..SCRIPT_END).also { scriptSteps = it }

    private fun verifyIntroExtras(
        runName: String,
        steps: Map<Int, Step>,
        fullDumpStep: Int,
        kaitenStart: Int,
        kaitenGone: Int,
        noRunKaiten: Set<Int>,
        kakudaiStart: Int,
        kakudaiPrepared: Int,
        kakudaiGone: Int,
        noRunKakudai: Set<Int>,
    ) {
        val rom = RomView.ofRom(romData())
        val ref = ReferenceData.fromEnvironment().run(runName)
        val byStep = ref.dumps.entries.associate { it.value to it.key }
        val fullDumpName = byStep.getValue(fullDumpStep)
        val fullVram = ref.region(fullDumpName, "vram")
        val fullPal = ref.region(fullDumpName, "pal")

        val preKaiten = steps.getValue(kaitenStart - 1)
        assertEquals(null, preKaiten.kaiten, "pre kaiten absent")
        val preKakudai = steps.getValue(kakudaiStart - 1)
        assertEquals(null, preKakudai.kakudai, "pre kakudai absent")

        var activeRam = steps.getValue(kakudaiStart).ram
        val loc = IntArray(4)
        var distanceType = 0
        val banimValid = BooleanArray(2)
        var dragonStatus = 0
        var initPosReal = 1
        var battleEndFlag = 0
        var leftStatus = 0
        var rightStatus = 0
        var battleStatsConfig = 0
        val forceChgDebug = IntArray(2)
        val modesBase = IntArray(2)

        fun readEnv(ram: ByteArray) {
            activeRam = ram
            for (i in 0..3) loc[i] = s16(ram, BM_LOCATION + 2 * i)
            distanceType = s16(ram, DISTANCE_TYPE)
            for (i in 0..1) banimValid[i] = s16(ram, BANIM_VALID + 2 * i) != 0
            val lDrg = u8(ram, DRAGON_STATUS)
            val rDrg = u8(ram, DRAGON_STATUS + 0x10)
            dragonStatus = if (lDrg != 0) lDrg else rDrg
            initPosReal = u32(ram, INIT_POS_REAL)
            battleEndFlag = u32(ram, BATTLE_END_FLAG)
            val buL = u32(ram, BATTLE_UNIT_L)
            val buR = u32(ram, BATTLE_UNIT_R)
            leftStatus = u8(ram, buL + UNIT_STATUS_OFFSET) and 0xF
            rightStatus = u8(ram, buR + UNIT_STATUS_OFFSET) and 0xF
            battleStatsConfig = u16(ram, BATTLE_STATS)
            for (i in 0..1) forceChgDebug[i] = u32(ram, FORCE_UNIT_CHG_DEBUG + 4 * i)
            modesBase[0] = u32(ram, MODES_LEFT)
            modesBase[1] = u32(ram, MODES_RIGHT)
        }

        val kaitenCalls = ArrayList<String>()
        var createdAnimScript = 0
        var kaitenVramSrc = 0
        var kaitenPalSrc = 0
        var kaitenPalBank = -1
        var kaitenPalWords = 0

        val kaitenHooks = object : EkrBaseKaiten.Hooks {
            override fun setBlendConfig(effect: Int, a: Int, b: Int, y: Int) {
                kaitenCalls += "blendConfig($effect,$a,$b,$y)"
            }

            override fun setBlendTargetA(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int) {
                kaitenCalls += "blendTargetA($bg0,$bg1,$bg2,$bg3,$obj)"
            }

            override fun setBlendTargetB(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int) {
                kaitenCalls += "blendTargetB($bg0,$bg1,$bg2,$bg3,$obj)"
            }

            override fun setBlendTarget2Backdrop(on: Int) {
                kaitenCalls += "blendTarget2Bd($on)"
            }

            override fun lz77UnCompVram(src: Int, dst: Int) {
                kaitenVramSrc = src
                kaitenCalls += "lz77Vram(0x${src.toString(16)},0x${dst.toString(16)})"
            }

            override fun cpuFastCopyPalette(src: Int, palBank: Int, words: Int) {
                kaitenPalSrc = src
                kaitenPalBank = palBank
                kaitenPalWords = words
                kaitenCalls += "cpuFastCopyPal($palBank,$words)"
            }

            override fun enablePaletteSync() {
                kaitenCalls += "paletteSync"
            }

            override fun animCreate(
                script: Int,
                displayPriority: Int,
                oam2Base: Int,
                oamBaseFlag: Int,
                x: Int,
                y: Int,
            ) {
                createdAnimScript = script
                kaitenCalls += "animCreate($displayPriority,0x${oam2Base.toString(16)}," +
                    "0x${oamBaseFlag.toString(16)},$x,$y)"
            }

            override fun setAnimPosition(x: Int, y: Int) {
                kaitenCalls += "animPos($x,$y)"
            }

            override fun animDelete() {
                kaitenCalls += "animDelete"
            }
        }

        val kakudaiCalls = ArrayList<String>()
        val kakudaiSheetSrc = IntArray(2) { -1 }

        val kakudaiHooks = object : EkrUnitKakudai.Hooks {
            override fun updateBanimFrame() {
                kakudaiCalls += "updateBanimFrame"
            }

            override fun endEfxStatusUnits(animSlot: Int) {
                kakudaiCalls += "endEfxStatusUnits($animSlot)"
            }

            override fun deleteEachEfxStatusUnit() {
                kakudaiCalls += "deleteEachEfxStatusUnit"
            }

            override fun efxPalModifyPetrifyEffect(line: Int, length: Int) {
                kakudaiCalls += "petrify($line,$length)"
            }

            override fun lz77UnCompWram(target: Int, src: Int) {
                if (target in 0..1) kakudaiSheetSrc[target] = src
                kakudaiCalls += "lz77Wram($target)"
            }

            override fun registerDataMove(dstVram: Int, size: Int) {
                kakudaiCalls += "registerDataMove(0x${dstVram.toString(16)},0x${size.toString(16)})"
            }

            override fun banimUpdateSpriteRotScale(
                oamPtr: Int,
                xScale: Int,
                yScale: Int,
                affineSlot: Int,
            ) {
                kakudaiCalls += "rotScale(0x${oamPtr.toString(16)},$xScale,$yScale,$affineSlot)"
            }

            override fun animDisplay(
                x: Int,
                y: Int,
                state2: Int,
                oam2Base: Int,
                oamBase: Int,
            ) {
                kakudaiCalls += "animDisplay($x,$y,0x${state2.toString(16)}," +
                    "0x${oam2Base.toString(16)},$oamBase)"
            }
        }

        val kaiten = EkrBaseKaiten(
            rom = rom,
            env = object : EkrBaseKaiten.Env {
                override val bmLocation get() = loc
                override val distanceType get() = distanceType
            },
            hooks = kaitenHooks,
        )

        val kakudai = EkrUnitKakudai(
            rom = rom,
            env = object : EkrUnitKakudai.Env {
                override val bmLocation get() = loc
                override val distanceType get() = distanceType
                override val banimValid get() = banimValid
                override val dragonStatusType get() = dragonStatus
                override val initPosReal get() = initPosReal
                override val battleEndFlag get() = battleEndFlag
                override fun hasAnim(slot: Int) = u32(activeRam, G_ANIMS + 4 * slot) != 0
                override val leftStatusIndex get() = leftStatus
                override val rightStatusIndex get() = rightStatus
                override val battleStatsConfig get() = battleStatsConfig
                override val forceUnitChgDebug get() = forceChgDebug
                override fun oamPoolBase(side: Int) = if (side == 0) OAML else OAMR2
                override fun banimModeOffset(side: Int, frontMode: Int) =
                    rom.u32(modesBase[side] + 4 * frontMode)

                override fun banimModeImg(side: Int, modeOffset: Int): Int {
                    val scr = if (side == 0) SCR_LEFT else SCR_RIGHT
                    return u32(activeRam, scr + modeOffset + 4)
                }

                override fun banimModeOamOffset(side: Int, modeOffset: Int): Int {
                    val scr = if (side == 0) SCR_LEFT else SCR_RIGHT
                    return u32(activeRam, scr + modeOffset + 8)
                }
            },
            hooks = kakudaiHooks,
        )

        val kaitenByName = mapOf("EkrBaseKaitenMain" to EkrBaseKaiten.Callback.MAIN)
        val kakudaiByName = mapOf(
            "UnitKakudaiPrepareAnimScript" to EkrUnitKakudai.Callback.PREPARE_ANIM_SCRIPT,
            "UnitKakudaiMain" to EkrUnitKakudai.Callback.MAIN,
            "UnitKakudaiEndNop" to EkrUnitKakudai.Callback.END_NOP,
        )

        val start = minOf(kaitenStart, kakudaiStart)
        val end = maxOf(kaitenGone, kakudaiGone)
        val kaitenSizes = HashMap<Int, Int>()
        val kakudaiSizes = HashMap<Int, Int>()

        for (n in start..end) {
            val step = steps.getValue(n)
            val prev = steps.getValue(n - 1)
            if (n == kakudaiStart) {
                readEnv(step.ram)
                kakudai.start(0)
            } else if (n > kakudaiStart && !kakudai.ended && n !in noRunKakudai) {
                readEnv(prev.ram)
                kakudai.runStep()
            }

            if (n == kaitenStart) {
                readEnv(step.ram)
                kaiten.start(0)
            } else if (n > kaitenStart && !kaiten.ended && n !in noRunKaiten) {
                readEnv(prev.ram)
                kaiten.runStep()
            }

            kaitenSizes[n] = kaitenCalls.size
            kakudaiSizes[n] = kakudaiCalls.size
            val tag = "f$n"

            if (n >= kaitenStart) {
                assertEquals(n >= kaitenGone, kaiten.ended, "$tag kaiten ended")
                if (!kaiten.ended) {
                    val k = step.kaiten!!
                    assertEquals(k.cb?.let { kaitenByName.getValue(it) }, kaiten.callback, "$tag k cb")
                    assertEquals(k.cur, kaiten.cursor, "$tag k cur")
                    assertEquals(k.unk29, kaiten.unk29, "$tag k unk29")
                    assertEquals(k.timer, kaiten.timer, "$tag k timer")
                    assertEquals(k.term, kaiten.terminator, "$tag k term")
                    assertEquals(
                        k.box,
                        listOf(kaiten.x1, kaiten.x2, kaiten.y1, kaiten.y2),
                        "$tag k box",
                    )
                    assertEquals(k.unk36, kaiten.unk36, "$tag k unk36")
                    assertEquals(k.unk3E, kaiten.unk3E, "$tag k unk3E")
                    assertEquals(k.type, kaiten.type, "$tag k type")
                    assertEquals(k.unk60, kaiten.unk60, "$tag k unk60")
                    assertEquals(k.animX, kaiten.animX, "$tag k animX")
                    assertEquals(k.animY, kaiten.animY, "$tag k animY")
                    assertEquals(k.animScrStart, createdAnimScript, "$tag k animScrStart")
                    assertEquals(0x4800, k.animOam2, "$tag k oam2")
                    assertEquals(0x400, k.animOamBase, "$tag k oamBase")
                    assertEquals(100, k.animPrio, "$tag k prio")
                    assertEquals(if (n < kaitenGone - 1) 1 else 0, k.animState, "$tag k animState")
                } else {
                    assertEquals(null, step.kaiten, "$tag k gone")
                }
            }

            if (n >= kakudaiStart) {
                assertEquals(n >= kakudaiGone, kakudai.ended, "$tag uk ended")
                if (!kakudai.ended) {
                    val uk = step.kakudai!!
                    assertEquals(
                        uk.cb?.let { kakudaiByName.getValue(it) },
                        kakudai.callback,
                        "$tag uk cb",
                    )
                    assertEquals(uk.cur, kakudai.cursor, "$tag uk cur")
                    assertEquals(uk.type, kakudai.type, "$tag uk type")
                    assertEquals(uk.validL, kakudai.validL, "$tag uk validL")
                    assertEquals(uk.validR, kakudai.validR, "$tag uk validR")
                    if (n >= kakudaiPrepared) {
                        assertEquals(uk.timer, kakudai.timer, "$tag uk timer")
                        assertEquals(uk.term, kakudai.terminator, "$tag uk term")
                        assertEquals(
                            uk.box,
                            listOf(kakudai.x1, kakudai.x2, kakudai.y1, kakudai.y2),
                            "$tag uk box",
                        )
                        assertEquals(uk.leftPos, kakudai.leftPos, "$tag uk leftPos")
                        assertEquals(uk.rightPos, kakudai.rightPos, "$tag uk rightPos")
                        assertEquals(uk.pOaml, kakudai.pOaml, "$tag uk pOaml")
                        assertEquals(uk.pOamr, kakudai.pOamr, "$tag uk pOamr")
                    }
                } else {
                    assertEquals(null, step.kakudai, "$tag uk gone")
                }
            }
        }

        // Verify Kaiten's LZ77 VRAM decompression and OBJ palette 4 copy against the real dump.
        val vramBuf = ByteArray(0x4000)
        val vramSize = rom.decompressInto(kaitenVramSrc, vramBuf, 0)
        assertArrayEquals(
            fullVram.copyOfRange(0x10000, 0x10000 + vramSize),
            vramBuf.copyOfRange(0, vramSize),
            "EkrBaseKaiten OBJ_VRAM0",
        )
        assertEquals(4, kaitenPalBank, "pal bank")
        assertEquals(4, kaitenPalWords, "pal words")
        val expectedPalBytes = ByteArray(kaitenPalWords * 4) { i ->
            rom.u8(kaitenPalSrc + i).toByte()
        }
        val palOffset = 0x200 + kaitenPalBank * 0x20
        assertArrayEquals(
            fullPal.copyOfRange(palOffset, palOffset + expectedPalBytes.size),
            expectedPalBytes,
            "EkrBaseKaiten PAL_OBJ(4)",
        )

        // Verify Kakudai's LZ77 sheets against EWRAM sheet buffers and OBJ_VRAM1 in the full dump.
        val prepEwram = steps.getValue(kakudaiPrepared).ram
        val sheetL = ByteArray(0x2000)
        val sizeL = rom.decompressInto(kakudaiSheetSrc[0], sheetL, 0)
        assertArrayEquals(
            prepEwram.copyOfRange(IMG_SHEET_LEFT - EWRAM, IMG_SHEET_LEFT - EWRAM + sizeL),
            sheetL.copyOfRange(0, sizeL),
            "gBanimLeftImgSheetBuf",
        )
        assertArrayEquals(
            fullVram.copyOfRange(0x14000, 0x14000 + sizeL),
            sheetL.copyOfRange(0, sizeL),
            "OBJ_VRAM1 left sheet",
        )
        val sheetR = ByteArray(0x2000)
        val sizeR = rom.decompressInto(kakudaiSheetSrc[1], sheetR, 0)
        assertArrayEquals(
            prepEwram.copyOfRange(IMG_SHEET_RIGHT - EWRAM, IMG_SHEET_RIGHT - EWRAM + sizeR),
            sheetR.copyOfRange(0, sizeR),
            "gBanimRightImgSheetBuf",
        )
        assertArrayEquals(
            fullVram.copyOfRange(0x16000, 0x16000 + sizeR),
            sheetR.copyOfRange(0, sizeR),
            "OBJ_VRAM1 right sheet",
        )

        // Verify exact hook call sequences for both procs.
        val kx1 = (loc[0] + loc[2]) * 8 + 8
        val ky1 = (loc[1] + loc[3]) * 8 + 8
        val expectedKaitenCalls = listOf(
            "blendConfig(0,10,6,0)",
            "blendTargetA(0,0,0,0,0)",
            "blendTargetB(0,0,1,1,0)",
            "blendTarget2Bd(1)",
            "lz77Vram(0x${kaitenVramSrc.toString(16)},0x6010000)",
            "cpuFastCopyPal(4,4)",
            "paletteSync",
            "animCreate(100,0x4800,0x400,$kx1,$ky1)",
        ) + (0 until DURATION).map { t ->
            val x = Interpolate.interpolate(Interpolate.LINEAR, kx1, 0x78, t, DURATION)
            val y = Interpolate.interpolate(Interpolate.LINEAR, ky1, 0x68, t, DURATION)
            "animPos($x,$y)"
        } + listOf("animDelete")
        assertEquals(expectedKaitenCalls, kaitenCalls, "EkrBaseKaiten hook calls")
        assertEquals(8, kaitenSizes.getValue(kaitenStart), "kaiten start hook count")
        assertEquals(8 + DURATION, kaitenSizes.getValue(kaitenGone - 2), "kaiten pre-delete count")
        assertEquals(expectedKaitenCalls.size, kaitenSizes.getValue(kaitenGone - 1), "kaiten delete")

        val ux1 = loc[0] * 16 + 8
        val uy1 = loc[1] * 16 + 8
        val ux2 = loc[2] * 16 + 8
        val uy2 = loc[3] * 16 + 8
        val expectedKakudaiCalls = ArrayList<String>()
        val prepCleanup = if (u32(steps.getValue(kakudaiPrepared - 1).ram, BATTLE_END_FLAG) != 0) {
            listOf("deleteEachEfxStatusUnit")
        } else {
            emptyList()
        }
        expectedKakudaiCalls += listOf("updateBanimFrame") + prepCleanup + listOf(
            "lz77Wram(0)",
            "lz77Wram(1)",
            "registerDataMove(0x6014000,0x4000)",
        )
        val prepHookCount = 4 + prepCleanup.size
        for (t in 1..DURATION) {
            val scale = Interpolate.interpolate(Interpolate.LINEAR, 0x250, 0x100, t, DURATION)
            val lx = Interpolate.interpolate(Interpolate.LINEAR, ux1, kakudai.leftPos, t, DURATION)
            val ly = Interpolate.interpolate(Interpolate.LINEAR, uy1, 0x58, t, DURATION)
            val rx = Interpolate.interpolate(Interpolate.LINEAR, ux2, kakudai.rightPos, t, DURATION)
            val ry = Interpolate.interpolate(Interpolate.LINEAR, uy2, 0x58, t, DURATION)
            expectedKakudaiCalls += "rotScale(0x${OAML.toString(16)},$scale,$scale,0)"
            expectedKakudaiCalls += "animDisplay($lx,$ly,0x400,0x7200,0)"
            expectedKakudaiCalls += "rotScale(0x${OAMR2.toString(16)},$scale,$scale,1)"
            expectedKakudaiCalls += "animDisplay($rx,$ry,0x400,0x9300,0)"
        }
        assertEquals(expectedKakudaiCalls, kakudaiCalls, "EkrUnitKakudai hook calls")
        assertEquals(0, kakudaiSizes.getValue(kakudaiStart), "kakudai start hook count")
        assertEquals(prepHookCount, kakudaiSizes.getValue(kakudaiPrepared), "kakudai prepare hooks")
        assertEquals(expectedKakudaiCalls.size, kakudaiSizes.getValue(kakudaiPrepared + DURATION))
        assertEquals(expectedKakudaiCalls.size, kakudaiSizes.getValue(kakudaiGone))
    }

    private fun verifyScriptBattleDeamonHold(steps: Map<Int, Step>) {
        val ref = ReferenceData.fromEnvironment().run(SCRIPT)
        val romBytes = romData()
        val rom = RomView.ofRom(romBytes)
        val mem = ScriptMemory { a ->
            val o = a - 0x08000000
            (romBytes[o].toInt() and 0xFF) or ((romBytes[o + 1].toInt() and 0xFF) shl 8)
        }

        val preStep = steps.getValue(SCRIPT_DEAMON_START - 1)
        assertEquals(null, preStep.deamon, "pre ScriptBattleDeamon absent")
        val preRam = preStep.ram

        val table = UnitTable(rom).also { it.loadFrom(preRam) }
        val playSt = PlaySt().also { it.decode(preRam, GPLAYST - EWRAM) }
        val bmSt = BmSt().also { it.decode(preRam, GBMST - EWRAM) }
        val rng = RngService()
        val loader = UnitLoader(table, rom, { 0 }, rng, { false })
        val battle = BmBattle(rom, table, loader, playSt, bmSt) { y, x ->
            u8(preRam, u32(preRam, u32(preRam, GBMMAPTERRAIN) + 4 * y) + x)
        }
        val gen = BattleGenerate(battle, rom, loader, playSt, rng, Mechanics())

        val evGlobals = ref.watch("evglobals").step(SCRIPT_DEAMON_START)
        val state = EventState()
        for (i in state.slots.indices) state.slots[i] = rawU32(evGlobals, 0x80 + 4 * i)
        for (i in state.slotQueue.indices) state.slotQueue[i] = rawU32(evGlobals, 0xB8 + 4 * i)

        var currentLock = u8(preRam, BMST_LOCK)
        assertEquals(1, currentLock, "pre gBmSt.lock")

        val host = object : EventScriptBattleHost {
            override fun getUnitStructFromEventParameter(pid: Int): Int =
                table.getUnitFromCharId(pid)

            override fun gameLock(): Int = currentLock
        }

        val engine = ProcEngine().also { it.init() }
        val scriptBattle = EventScriptBattle(engine, state, mem, table, gen, host)
        val parentScript = ProcScript("ProcScr_StdEventEngine", listOf(repeat(ProcFunc { }), end()))
        val parent = engine.start(parentScript, 0)
        val evtProc = EventEngineProc().also {
            it.proc = parent
            it.pEventCurrent = SCRIPT_CMD_PC
            it.evStateBits = u16(preRam, steps.getValue(SCRIPT_DEAMON_START).deamon!!.eventAddr + 0x3C)
        }

        assertEquals(2, scriptBattle.event3FScriptBattle.run(evtProc), "EVC_ADVANCE_YIELD")
        assertEquals(PROC_MARK_EVENT_ANIM, parent.mark, "f14430 event proc mark")
        assertNotNull(engine.find(scriptBattle.deamonScript), "f14430 deamon started")

        val f14430Deamon = steps.getValue(SCRIPT_DEAMON_START).deamon!!
        assertEquals("ScriptBattleDeamon", f14430Deamon.cb, "f14430 deamon cb")
        assertEquals(1, f14430Deamon.cur, "f14430 deamon cur")
        assertEquals(1, f14430Deamon.lock, "f14430 deamon lock")
        assertEquals(f14430Deamon.eventAddr, f14430Deamon.evtProc, "f14430 deamon evtProc")
        assertEquals(f14430Deamon.eventAddr, f14430Deamon.parent, "f14430 deamon parent")
        assertTrue(f14430Deamon.eventAddr != 0, "event engine proc present")

        for (n in (SCRIPT_DEAMON_START + 1)..SCRIPT_DEAMON_END) {
            val step = steps.getValue(n)
            currentLock = u8(step.ram, BMST_LOCK)
            assertEquals(2, currentLock, "f$n gBmSt.lock held")
            engine.run(engine.root(0))

            assertNotNull(engine.find(scriptBattle.deamonScript), "f$n deamon stays active")
            assertEquals(PROC_MARK_EVENT_ANIM, parent.mark, "f$n event mark stays 7")

            val sd = step.deamon!!
            assertEquals("ScriptBattleDeamon", sd.cb, "f$n dump deamon cb")
            assertEquals(1, sd.cur, "f$n dump deamon cur")
            assertEquals(1, sd.lock, "f$n dump deamon lock")
            assertEquals(sd.eventAddr, sd.evtProc, "f$n dump deamon evtProc")
        }
    }

    @Test
    @VerifiesPort(
        "NewEkrBaseKaiten",
        "EkrBaseKaitenMain",
        "NewEkrUnitKakudai",
        "UnitKakudaiPrepareAnimScript",
        "UnitKakudaiMain",
        "UnitKakudaiEndNop",
    )
    fun `attack entry base kaiten and unit kakudai procs f1482 to f1500`() {
        verifyIntroExtras(
            runName = ATTACK,
            steps = attack(),
            fullDumpStep = 1490,
            kaitenStart = 1482,
            kaitenGone = 1497,
            noRunKaiten = setOf(1483, 1484),
            kakudaiStart = 1482,
            kakudaiPrepared = 1485,
            kakudaiGone = 1500,
            noRunKakudai = setOf(1483, 1484, 1498),
        )
    }

    @Test
    @VerifiesPort(
        "NewEkrBaseKaiten",
        "EkrBaseKaitenMain",
        "NewEkrUnitKakudai",
        "UnitKakudaiPrepareAnimScript",
        "UnitKakudaiMain",
        "UnitKakudaiEndNop",
        "ScriptBattleDeamon",
    )
    fun `scripted battle entry base kaiten, unit kakudai and script battle deamon f14430 to f14471`() {
        val steps = script()
        verifyScriptBattleDeamonHold(steps)
        verifyIntroExtras(
            runName = SCRIPT,
            steps = steps,
            fullDumpStep = 14460,
            kaitenStart = 14451,
            kaitenGone = 14468,
            noRunKaiten = setOf(14452, 14453, 14454, 14455),
            kakudaiStart = 14450,
            kakudaiPrepared = 14456,
            kakudaiGone = 14471,
            noRunKakudai = setOf(14451, 14452, 14453, 14454, 14455, 14469),
        )
    }

    private companion object {
        const val ATTACK = "ram_trace_prologue_attack"
        const val ATTACK_END = 1500

        const val SCRIPT = "ram_trace_prologue_battle"
        const val SCRIPT_DEAMON_START = 14430
        const val SCRIPT_DEAMON_END = 14469
        const val SCRIPT_END = 14471
        const val SCRIPT_CMD_PC = 0x089EEF88
        const val PROC_MARK_EVENT_ANIM = 7

        const val DURATION = 0xB
        const val EWRAM = 0x02000000
        const val G_ANIMS = 0x02000000
        const val MODES_LEFT = 0x0200005C
        const val MODES_RIGHT = 0x02000060
        const val IMG_SHEET_LEFT = 0x02000088
        const val IMG_SHEET_RIGHT = 0x02002088
        const val OAML = 0x020041C8
        const val OAMR2 = 0x020099C8
        const val SCR_LEFT = 0x0200F1C8
        const val SCR_RIGHT = 0x02011BC8
        const val BATTLE_END_FLAG = 0x02017724
        const val INIT_POS_REAL = 0x02017744
        const val DRAGON_STATUS = 0x02020048
        const val GBMST = 0x0202BCB0
        const val BMST_LOCK = 0x0202BCB1
        const val GPLAYST = 0x0202BCF0
        const val GBMMAPTERRAIN = 0x0202E4DC
        const val BATTLE_STATS = 0x0203A4D4
        const val BANIM_VALID = 0x0203E104
        const val DISTANCE_TYPE = 0x0203E120
        const val BM_LOCATION = 0x0203E122
        const val BATTLE_UNIT_L = 0x0203E188
        const val BATTLE_UNIT_R = 0x0203E18C
        const val FORCE_UNIT_CHG_DEBUG = 0x0203E1A4
        const val UNIT_STATUS_OFFSET = 0x30
    }
}
