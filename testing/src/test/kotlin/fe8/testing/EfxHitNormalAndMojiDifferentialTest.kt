package fe8.testing

import fe8.game.bm.EfxHitEffects
import gba.core.VerifiesPort
import gbafe.anim.Anim
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `BA-p6a` (`EfxHitEffects`) directly against
 * `ram_trace_prologue_attack_gfx` and `ram_trace_prologue_battle_gfx` (`BA-cap1`).
 */
class EfxHitNormalAndMojiDifferentialTest {
    @VerifiesPort(
        "StartBattleAnimHitEffectsDefault",
        "StartBattleAnimHitEffects",
        "NewEfxNormalEffect",
        "efxNormalEffectMain",
        "NewEfxNormalEffectBG",
        "efxNormalEffectBGMain",
        "NewEfxDamageMojiEffect",
        "efxDamageMojiEffectMain",
    )
    @Test
    fun matchesHitEffectsNormalBgAndDamageMojiAgainstBaCap1() {
        val base = Path.of(
            System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
            "reference/out",
        )
        val atkProcs = ByteBuffer.wrap(
            Files.readAllBytes(base.resolve("ram_trace_prologue_attack_gfx/procs.watch.bin")),
        ).order(ByteOrder.LITTLE_ENDIAN)
        val batProcs = ByteBuffer.wrap(
            Files.readAllBytes(base.resolve("ram_trace_prologue_battle_gfx/procs.watch.bin")),
        ).order(ByteOrder.LITTLE_ENDIAN)

        val atkEwram1577 = ByteBuffer.wrap(
            Files.readAllBytes(base.resolve("ram_trace_prologue_attack_gfx/f01577.ewram.bin")),
        ).order(ByteOrder.LITTLE_ENDIAN)
        val hpLut0 = atkEwram1577.getShort(0x3E156).toInt()
        val hpLut1 = atkEwram1577.getShort(0x3E156 + 2).toInt()
        val hpLut2 = atkEwram1577.getShort(0x3E156 + 4).toInt()
        val hpLut3 = atkEwram1577.getShort(0x3E156 + 6).toInt()
        val animL = Anim()
        val animR = Anim()
        val animLB = Anim()
        val animRB = Anim()
        var hpBarStarted = 0
        var lastQuakeKind = -1
        var lastFlashHpDur = -1
        var lastFlashUnitDur = -1
        var avoidStarted = 0
        var bg1ClearedPos = 0
        var flashBgTick = -1
        var normalBgTick = -1
        var normalBgGfxInit = 0
        var bgMapsWritten = 0
        var bg1Cleared = 0
        var defaultColorRestored = 0
        var mojiGfxLoaded = 0
        var mojiObjTick = -1
        var mojiObjHitted = -1
        var currentTick = 0

        val fx = EfxHitEffects(
            object : EfxHitEffects.Env {
                override fun animPosition(anim: Anim): Int =
                    if (anim === animL || anim === animLB) 0 else 1

                override fun anotherSide(anim: Anim): Anim =
                    if (anim === animL) animR else animL

                override fun animAt(index: Int): Anim = when (index) {
                    0 -> animL
                    1 -> animLB
                    2 -> animR
                    else -> animRB
                }

                override fun roundFlag(anim: Anim): Int = 0
                override fun isRoundCrit(anim: Anim): Boolean = false
                override fun hpLutOff(side: Int): Int = 0
                override fun efxHp(index: Int): Int = when (index) {
                    0 -> hpLut0
                    1 -> hpLut1
                    2 -> hpLut2
                    else -> hpLut3
                }
                override val distanceType: Int = 0

                override fun startHpBar(anim: Anim) {
                    hpBarStarted++
                }

                override fun startHitQuake(animTarget: Anim, animAttacker: Anim, kind: Int) {
                    lastQuakeKind = kind
                }

                override fun startFlashHpBar(anim: Anim, duration1: Int, duration2: Int) {
                    lastFlashHpDur = duration2
                }

                override fun startFlashUnit(
                    anim: Anim,
                    duration1: Int,
                    duration2: Int,
                    colorKind: Int,
                ) {
                    lastFlashUnitDur = duration2
                }

                override fun startAvoid(anim: Anim) {
                    avoidStarted++
                }

                override fun clearBg1Position() {
                    bg1ClearedPos++
                }

                override fun startFlashBgWhite(anim: Anim, duration: Int) {
                    flashBgTick = currentTick
                }

                override fun startNormalEffectBg(anim: Anim) {
                    normalBgTick = currentTick
                }

                override fun startDamageMojiObj(anim: Anim, hitted: Int) {
                    mojiObjTick = currentTick
                    mojiObjHitted = hitted
                }

                override fun loadNoDamageMissGfx() {
                    mojiGfxLoaded++
                }

                override fun initNormalEffectBgGfx() {
                    normalBgGfxInit++
                }

                override fun writeBgMap(anim: Anim, frameIndex: Int) {
                    bgMapsWritten++
                }

                override fun clearBg1() {
                    bg1Cleared++
                }

                override fun setDefaultColorEffects() {
                    defaultColorRestored++
                }

                override fun advanceFrameLut(proc: EfxHitEffects.ProcEfxBg): Int {
                    val idx = proc.frame * 2
                    val value = proc.frameConfig[idx].toInt()
                    if (value == -1) return -1
                    val duration = proc.frameConfig[idx + 1].toInt()
                    if (proc.timer == 0) {
                        proc.timer = 1
                        if (proc.timer >= duration) {
                            proc.timer = 0
                            proc.frame++
                        }
                        return value
                    }
                    proc.timer++
                    if (proc.timer >= duration) {
                        proc.timer = 0
                        proc.frame++
                    }
                    return -5 // wait-frame sentinel (C EfxAdvanceFrameLut returns < 0, != -1)
                }
            },
        )

        // 1. StartBattleAnimHitEffectsDefault (EKR_HITTED = 0 on Eirika attacking Soldier).
        fx.startBattleAnimHitEffectsDefault(animL, 0)
        assertEquals(1, hpBarStarted)
        assertEquals(3, lastQuakeKind)
        assertEquals(5, lastFlashHpDur)
        assertEquals(8, lastFlashUnitDur)

        fx.startBattleAnimHitEffectsDefault(animL, 1)
        assertEquals(1, avoidStarted)

        // 2. NormalEffect & NormalEffectBG compared directly against attack_gfx f1577..f1602.
        val overruns = BattleAnimStepGating.mainOverrunFrames()
        val nProc = fx.newEfxNormalEffect(animR)
        assertNotNull(nProc)
        assertEquals(1, bg1ClearedPos)
        currentTick = 0
        for (f in 1578..1602) {
            if (f in overruns) continue
            currentTick++
            val done = fx.efxNormalEffectMain(nProc!!)
            assertEquals(f == 1602, done, "NormalEffect end mismatch at f$f")
            assertEquals(
                readProcTimer(atkProcs, f, 0x085D8DC4),
                nProc.timer,
                "NormalEffect timer mismatch at f$f",
            )
        }
        assertEquals(1, flashBgTick) // f1578: ProcScr_efxFlashBG starts
        assertEquals(4, normalBgTick) // f1581: ProcScr_efxNormalEffectBG starts
        assertTrue(hasProc(atkProcs, 1578, 0x085B98CC))
        assertTrue(hasProc(atkProcs, 1581, 0x085D8DDC))

        val bgProc = fx.newEfxNormalEffectBg(animL)
        assertEquals(1, fx.bgSemaphore)
        assertEquals(1, normalBgGfxInit)
        for (f in 1582..1599) {
            if (f in overruns) continue
            val done = fx.efxNormalEffectBgMain(bgProc)
            assertEquals(f == 1599, done, "NormalEffectBG end mismatch at f$f")
            assertEquals(
                readProcTimer(atkProcs, f, 0x085D8DDC),
                bgProc.timer,
                "NormalEffectBG timer mismatch at f$f",
            )
        }
        assertTrue(hasProc(atkProcs, 1599, 0x085D8DDC))
        assertFalse(hasProc(atkProcs, 1600, 0x085D8DDC))
        assertEquals(10, bgMapsWritten)
        assertEquals(0, fx.bgSemaphore)
        assertEquals(1, bg1Cleared)
        assertEquals(1, defaultColorRestored)

        // 3. DamageMojiEffect compared directly against battle_gfx f14730..f14741.
        val mProc = fx.newEfxDamageMojiEffect(animR, 0)
        assertEquals(1, mojiGfxLoaded)
        currentTick = 0
        for (f in listOf(14731, 14732, 14734, 14735, 14736, 14737, 14738, 14739, 14740, 14741)) {
            currentTick++
            val done = fx.efxDamageMojiEffectMain(mProc)
            assertEquals(f == 14741, done, "DamageMoji end mismatch at f$f")
            assertEquals(
                readProcTimer(batProcs, f, 0x085D8D44),
                mProc.timer,
                "DamageMoji timer mismatch at f$f",
            )
        }
        assertEquals(1, mojiObjTick) // f14731: ProcScr_efxDamageMojiEffectOBJ starts
        assertEquals(0, mojiObjHitted)
        assertTrue(hasProc(batProcs, 14731, 0x085D8D5C))
    }

    private fun hasProc(procs: ByteBuffer, frame: Int, scriptAddr: Int): Boolean {
        val base = (frame - 1) * 0x1B00
        for (i in 0 until 64) {
            if (procs.getInt(base + i * 0x6C) == scriptAddr) return true
        }
        return false
    }

    private fun readProcTimer(procs: ByteBuffer, frame: Int, scriptAddr: Int): Int {
        val base = (frame - 1) * 0x1B00
        for (i in 0 until 64) {
            val off = base + i * 0x6C
            if (procs.getInt(off) == scriptAddr) return procs.getShort(off + 0x2C).toInt()
        }
        error("proc 0x${scriptAddr.toString(16)} not active at f$frame")
    }

    /**
     * The effects of a landed blow go to the struck fighter, and to the striker when the round has
     * the devil flag. Spec: `src/banim-ekrutils.c: StartBattleAnimHitEffects`.
     */
    @Test
    fun `a devil weapon's blow drains, shakes and flashes the attacker`() {
        val anims = Array(4) { Anim() }
        val names = listOf("left", "left back", "right", "right back")
        fun name(anim: Anim) = names[anims.indexOfFirst { it === anim }]
        var flags = 0
        val calls = ArrayList<String>()
        val fx = EfxHitEffects(
            object : EfxHitEffects.Env by QuietHitEnv {
                override fun animPosition(anim: Anim): Int = if (name(anim) < "right") 0 else 1
                override fun animAt(index: Int): Anim = anims[index]
                override fun roundFlag(anim: Anim): Int = if (anim === anims[2]) flags else 0
                override fun efxHp(index: Int): Int = if (index < 2) 10 else 5
                override fun startHpBar(anim: Anim) {
                    calls += "bar ${name(anim)}"
                }
                override fun startHitQuake(animTarget: Anim, animAttacker: Anim, kind: Int) {
                    calls += "quake ${name(animTarget)} from ${name(animAttacker)}"
                }
                override fun startFlashHpBar(anim: Anim, duration1: Int, duration2: Int) {
                    calls += "flash bar ${name(anim)}"
                }
                override fun startFlashUnit(
                    anim: Anim,
                    duration1: Int,
                    duration2: Int,
                    colorKind: Int,
                ) {
                    calls += "flash unit ${name(anim)}"
                }
            },
        )
        fun hitLeft(roundFlags: Int): List<String> {
            flags = roundFlags
            calls.clear()
            fx.startBattleAnimHitEffectsDefault(anims[0], 0)
            return calls.toList()
        }

        assertEquals(
            listOf("bar left", "quake left from right", "flash bar left", "flash unit left"),
            hitLeft(0),
        )
        assertEquals(
            listOf("bar right", "quake right from left", "flash bar right", "flash unit right"),
            hitLeft(ROUND_DEVIL),
        )
    }

    private object QuietHitEnv : EfxHitEffects.Env {
        override fun animPosition(anim: Anim): Int = 0
        override fun anotherSide(anim: Anim): Anim = anim
        override fun animAt(index: Int): Anim = Anim()
        override fun roundFlag(anim: Anim): Int = 0
        override fun isRoundCrit(anim: Anim): Boolean = false
        override fun hpLutOff(side: Int): Int = 0
        override fun efxHp(index: Int): Int = 0
        override val distanceType: Int = 0
        override fun startHpBar(anim: Anim) = Unit
        override fun startHitQuake(animTarget: Anim, animAttacker: Anim, kind: Int) = Unit
        override fun startFlashHpBar(anim: Anim, duration1: Int, duration2: Int) = Unit
        override fun startFlashUnit(anim: Anim, duration1: Int, duration2: Int, colorKind: Int) =
            Unit
        override fun startAvoid(anim: Anim) = Unit
        override fun clearBg1Position() = Unit
        override fun startFlashBgWhite(anim: Anim, duration: Int) = Unit
        override fun startNormalEffectBg(anim: Anim) = Unit
        override fun startDamageMojiObj(anim: Anim, hitted: Int) = Unit
        override fun loadNoDamageMissGfx() = Unit
        override fun initNormalEffectBgGfx() = Unit
        override fun writeBgMap(anim: Anim, frameIndex: Int) = Unit
        override fun clearBg1() = Unit
        override fun setDefaultColorEffects() = Unit
        override fun advanceFrameLut(proc: EfxHitEffects.ProcEfxBg): Int = -1
    }

    private companion object {
        const val ROUND_DEVIL = 0x8000
    }
}
