package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.bm.EkrBattleMainLoop
import fe8.game.bm.EkrBattleRound
import gba.render.FrameBuffer
import gba.testkit.ReferenceData
import gbafe.anim.Anim
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * The fighters of the full-screen battle screen through the real boot, against mGBA's RAM of
 * `ram_trace_prologue_attack` (Eirika attacks a soldier and is countered, animations on).
 *
 * From the frame the battle proc creates the fighters (the game's f1498) every frame's four anims
 * and both HP gauges are compared with the capture until the experience bar is due (f1861).
 */
class BattleFighterAnimTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )

    @Test
    fun `the fighters play the fight as the capture does`() {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        val replay = AttackReplay(ref, assets, RUN, END_FRAME)
        val boot = replay.game
        val run = replay.run
        val byStep = run.dumps.entries.associate { it.value to it.key }
        replay.runUntil {
            boot.battleAnim?.currentMainUpdate == EkrBattleMainLoop.MainUpdate.IN_BATTLE
        }
        val player = checkNotNull(boot.battleAnim)

        val differences = ArrayList<String>()
        for (frame in FIRST_FRAME..LAST_FRAME) {
            if (frame in LAG_FRAMES) continue
            replay.step()
            val ewram = run.region(byStep.getValue(frame), "ewram")
            fun u8(at: Int) = ewram[at - EWRAM].toInt() and 0xFF
            fun u16(at: Int) = u8(at) or (u8(at + 1) shl 8)
            fun u32(at: Int) = u16(at) or (u16(at + 2) shl 16)

            fun compare(what: String, want: Int, got: Int) {
                if (want != got) {
                    differences += "f$frame $what want ${want.toString(16)} got ${got.toString(16)}"
                }
            }
            for (i in 0 until 4) {
                val p = u32(G_ANIMS + 4 * i)
                val anim = checkNotNull(player.anims[i]) { "anim $i at f$frame" }
                compare("anim $i state", u16(p), anim.state)
                compare("anim $i x", u16(p + 0x02), anim.xPosition and 0xFFFF)
                compare("anim $i y", u16(p + 0x04), anim.yPosition and 0xFFFF)
                compare("anim $i timer", u16(p + 0x06), anim.timer and 0xFFFF)
                compare("anim $i state2", u16(p + 0x0C), anim.state2)
                compare("anim $i round", u8(p + 0x0E), anim.nextRoundId)
                compare("anim $i state3", u16(p + 0x10), anim.state3)
                compare("anim $i round type", u8(p + 0x12), anim.currentRoundType)
                compare("anim $i script", u32(p + 0x20), anim.pScrCurrent)
                compare("anim $i sprites", u32(p + 0x3C), anim.pSpriteData)
            }
            for (side in 0..1) {
                compare("gauge $side", u16(GAUGE_HP + 2 * side), player.gaugeHp[side])
            }
            if (differences.size > 20) break
        }
        assertEquals(emptyList<String>(), differences.take(20), "differences from the capture")

        // The battle screen closes where the game goes on to the experience bar.
        var closing = 0
        while (player.currentMainUpdate == EkrBattleMainLoop.MainUpdate.IN_BATTLE) {
            replay.step()
            closing++
        }
        assertTrue(closing <= 1, "the battle went on for $closing frames after f$LAST_FRAME")
        replay.runToCombatEnd()
    }

    @Test
    fun `the screen with attacking fighters matches the captured frames`() {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        val replay = AttackReplay(ref, assets, GFX_RUN, END_FRAME)
        val boot = replay.game
        replay.runUntil { inBattle(replay) }

        var compared = 0
        for (frame in FIRST_FRAME..LAST_FRAME) {
            if (frame in LAG_FRAMES) continue
            replay.step()
            if (frame !in SCREEN_FRAMES) continue
            boot.render()
            val want = replay.run.frameRgb("f%05d".format(frame))
            var different = 0
            for (y in 0 until HP_BAR_TOP) {
                for (x in 0 until FrameBuffer.GBA_WIDTH) {
                    if (isMasked(x, y)) continue
                    val at = (y * FrameBuffer.GBA_WIDTH + x) * 3
                    val color = ((want[at].toInt() and 0xF8) shl 16) or
                        ((want[at + 1].toInt() and 0xF8) shl 8) or (want[at + 2].toInt() and 0xF8)
                    if (boot.screen.pixels[y * boot.screen.width + x] and 0xF8F8F8 != color) {
                        different++
                    }
                }
            }
            assertEquals(0, different, "pixels of f$frame differ")
            compared++
        }
        assertEquals(SCREEN_FRAMES.size, compared)
    }

    @Test
    fun `a killing blow drains the bar and fades the loser out`() {
        val player = fight { boot, enemy -> boot.units.bytes[enemy + CUR_HP] = 1 }
        assertEquals(0, player.gaugeHp[0], "HP of the soldier")
        val faded = player.lastAnimStates.take(2).all { it and ANIM_HIDDEN != 0 }
        assertTrue(faded, "the soldier is still on screen: ${player.lastAnimStates}")
    }

    @Test
    fun `blows that take no HP still let the fight end`() {
        val player = fight { boot, enemy -> boot.units.bytes[enemy + DEFENSE] = 100 }
        // Only Eirika loses HP; the soldier's armour holds.
        assertEquals(player.startHp0, player.gaugeHp[0], "HP of the soldier")
    }

    @Test
    fun `missed blows still let the fight end`() {
        val player = fight { boot, enemy -> boot.units.bytes[enemy + SPEED] = 100 }
        assertEquals(player.startHp0, player.gaugeHp[0], "HP of the soldier")
    }

    @Test
    fun `a critical blow plays the critical attack`() {
        // Luck this far below zero makes every blow against the soldiers critical.
        val player = fight { boot, enemy -> boot.units.bytes[enemy + LUCK] = -100 }
        assertTrue(ROUND_CRIT_CLOSE in player.roundTypes, "no critical: ${player.roundTypes}")
    }

    @Test
    fun `the view waits for the other side to strike first`() {
        val anims = arrayOfNulls<Anim>(4)
        val env = object : EkrBattleRound.Env {
            override val initialHitSide = 0
            override val initPosReal = 1
            override val banimLinkArenaFlag = 0
            override val triangleUnitPresent = false
            override val battleConfigRefresh = false
            override val distanceType = 0
            override val bButtonHeld = false
            override val battleAnimArenaFlag = false
            override val hpBarCount = 0
            override val deadEventExist = 0
            override val namewinAppearUnexist = true
            override val dragonDead = false
            override val banimExpGain = IntArray(2)
            override var ctrlC01Blocking = 1
        }
        val round = EkrBattleRound(anims, BooleanArray(2), IntArray(2), env)
        round.idleCb = EkrBattleRound.IdleCb.POST_DRAGON_INTRO
        round.runIdle()
        repeat(7) { round.runIdle() }
        assertEquals(EkrBattleRound.IdleCb.WAIT_8050290, round.idleCb)
        round.runIdle()
        assertEquals(EkrBattleRound.IdleCb.SET_FLASHING_EFFECT, round.idleCb)
    }

    private class Outcome(
        val gaugeHp: IntArray,
        val startHp0: Int,
        val lastAnimStates: List<Int>,
        val roundTypes: Set<Int>,
    )

    private fun inBattle(replay: AttackReplay) =
        replay.game.battleAnim?.currentMainUpdate == EkrBattleMainLoop.MainUpdate.IN_BATTLE

    /**
     * The captured attack with the soldiers changed by [change] (given the offset of a unit), run
     * to the end of its battle screen. The bars must end on the HP the battle worked out.
     */
    private fun fight(change: (Fe8Boot, Int) -> Unit): Outcome {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        val replay = AttackReplay(ref, assets, RUN, END_FRAME)
        val boot = replay.game
        replay.runUntil {
            boot.engine.find(boot.playerPhaseScript)?.scrCur == AttackReplay.IDLE_POSITION
        }
        for (id in FIRST_ENEMY until LAST_ENEMY) {
            if (boot.units.isValid(id)) change(boot, boot.units.unitOffset(id))
        }
        replay.runUntil { inBattle(replay) }
        val player = checkNotNull(boot.battleAnim)
        val startHp0 = player.gaugeHp[0]
        var states = emptyList<Int>()
        val roundTypes = HashSet<Int>()
        var frames = 0
        while (inBattle(replay)) {
            if (player.anims[0] != null) states = player.anims.map { it?.state ?: 0 }
            for (anim in player.anims) anim?.let { roundTypes += it.currentRoundType }
            replay.step()
            assertTrue(++frames < FIGHT_LIMIT, "the fight did not end by itself")
        }
        val battle = boot.sharedBattle
        val got = player.gaugeHp.copyOf()
        assertEquals(battle.target.bytes[CUR_HP].toInt(), got[0], "gauge of the soldier")
        assertEquals(battle.actor.bytes[CUR_HP].toInt(), got[1], "gauge of Eirika")
        replay.runToCombatEnd()
        return Outcome(got, startHp0, states, roundTypes)
    }

    /** The river's animation and the weapon triangle arrows, which the game clock animates. */
    private fun isMasked(x: Int, y: Int): Boolean {
        val river = (x < 58 && y in 26 until 48) || (x in 58 until 130 && y < 26) ||
            (x in 58 until 90 && y in 26 until 40)
        val arrow = (x in 54 until 62 || x in 133 until 141) && y in 121 until 137
        // One pixel of a CRT digit shares a colour with the HP bar's pulse (`BUG-dev13c2`).
        return river || arrow || (x == 233 && y == 131)
    }

    private companion object {
        const val RUN = "ram_trace_prologue_attack"
        const val END_FRAME = 2070
        const val GFX_RUN = "ram_trace_prologue_attack_gfx"

        /** Captured screens of both blows; the flash frames are not drawn yet. */
        val SCREEN_FRAMES = setOf(1611, 1659, 1692, 1784, 1818, 1860)

        /** The HP bars pulse in the game (`BUG-dev13c2`). */
        const val HP_BAR_TOP = 144
        const val FIRST_ENEMY = 0x81
        const val LAST_ENEMY = 0xC0
        const val CUR_HP = 0x13
        const val LUCK = 0x19
        const val SPEED = 0x16
        const val ROUND_CRIT_CLOSE = 1
        const val DEFENSE = 0x17
        const val ANIM_HIDDEN = 1 shl 1
        const val FIGHT_LIMIT = 1500
        const val FIRST_FRAME = 1498
        const val LAST_FRAME = 1860

        /** Frames the console took two VBlanks for, so the first dump is taken midway. */
        val LAG_FRAMES = setOf(1581, 1751, 1788)
        const val EWRAM = 0x02000000
        const val G_ANIMS = 0x02000000
        const val GAUGE_HP = 0x0203E1AC
    }
}
