package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.bm.EkrBattleMainLoop
import fe8.game.bm.EkrBattleRound
import gba.audio.M4aPlayer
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
    fun `the fight starts the captured sounds on their frames`() {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        val replay = AttackReplay(ref, assets, RUN, END_FRAME, withSound = true)
        val boot = replay.game
        val run = replay.run
        val byStep = run.dumps.entries.associate { it.value to it.key }
        replay.runUntil { inBattle(replay) }
        val m4a = checkNotNull(boot.m4a)
        fun captured(frame: Int) =
            M4aRam.sound(run.region(byStep.getValue(frame), "iwram")).first

        val want = SongStarts(captured(FIRST_FRAME - 1))
        val got = SongStarts(m4a.players)
        for (frame in FIRST_FRAME..LAST_FRAME) {
            if (frame in LAG_FRAMES) continue
            replay.step()
            want.add(frame, captured(frame))
            got.add(frame, m4a.players)
        }
        assertTrue(want.starts.size >= MIN_STARTS, "captured starts: ${want.starts}")
        assertEquals(want.starts, got.starts, "songs started (frame, player, song header)")
    }

    /** The songs the sound effect players start: a new header, or its clock starting over. */
    private class SongStarts(players: List<M4aPlayer>) {
        private val headers = IntArray(players.size) { players[it].songHeader }
        private val clocks = IntArray(players.size) { players[it].clock }
        val starts = ArrayList<String>()

        fun add(frame: Int, players: List<M4aPlayer>) {
            for (i in FIRST_EFFECT_PLAYER until players.size) {
                val player = players[i]
                if (player.songHeader != headers[i] || player.clock < clocks[i]) {
                    starts += "f$frame player $i song ${player.songHeader.toString(16)}"
                }
                headers[i] = player.songHeader
                clocks[i] = player.clock
            }
        }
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
    fun `a devil weapon's blow lands on its own wielder`() {
        val devil = withWeaponEffect(ITEM_RAPIER, EFFECT_DEVIL)
        val outcome = fight(patchRom = devil, setUp = { replay ->
            // The devil always turns at this luck; the soldier's blows do nothing.
            unit(replay, EIRIKA)[LUCK] = -100
            unit(replay, EIRIKA)[DEFENSE] = 100
            unit(replay, EIRIKA)[MAX_HP] = 60
            unit(replay, EIRIKA)[CUR_HP] = 60
        })
        assertEquals(outcome.startHp0, outcome.gaugeHp[0], "HP of the soldier")
        assertTrue(outcome.gaugeHp[1] < 60, "Eirika was not hurt: ${outcome.gaugeHp[1]}")
        assertEquals(setOf(EIRIKA_SIDE), outcome.flashed, "the sides that flashed")
    }

    @Test
    fun `a draining blow fills the attacker's bar and the drainer can still die`() {
        val drain = withWeaponEffect(ITEM_RAPIER, EFFECT_HP_DRAIN)
        val outcome = fight(combatEnds = false, patchRom = drain, setUp = { replay ->
            unit(replay, EIRIKA)[MAX_HP] = 60
            unit(replay, EIRIKA)[CUR_HP] = 5
        }) { boot, enemy -> boot.units.bytes[enemy + POWER] = 100 }
        assertEquals(0, outcome.gaugeHp[1], "HP of Eirika")
        assertTrue(outcome.gauges1.max() > 5, "nothing was drained: ${outcome.gauges1}")
        val faded = outcome.lastAnimStates.drop(2).all { it and ANIM_HIDDEN != 0 }
        assertTrue(faded, "Eirika is still on screen: ${outcome.lastAnimStates}")
    }

    @Test
    fun `a draining blow that takes no HP keeps both bars in step`() {
        val drain = withWeaponEffect(ITEM_RAPIER, EFFECT_HP_DRAIN)
        val outcome = fight(patchRom = drain) { boot, enemy ->
            boot.units.bytes[enemy + DEFENSE] = 100
        }
        assertEquals(outcome.startHp0, outcome.gaugeHp[0], "HP of the soldier")
    }

    @Test
    fun `a Nosferatu counter drains through its spell animation`() {
        // Eirika dies, so the action ends at the game over and not back on the map.
        val outcome = fight(combatEnds = false) { boot, enemy ->
            becomes(boot, enemy, CLASS_SHAMAN, ITEM_NOSFERATU)
            boot.units.bytes[enemy + DARK_RANK] = -5 // Rank S.
            boot.units.bytes[enemy + MAX_HP] = 60
            boot.units.bytes[enemy + CUR_HP] = 30
            boot.units.bytes[enemy + SKILL] = 100
        }
        val soldier = outcome.gauges0
        assertTrue(
            soldier.zipWithNext().any { (before, after) -> after > before },
            "nothing was drained: $soldier",
        )
    }

    @Test
    fun `the dragonstone's fight stands and ends`() {
        // Its attack scripts hold no hit command, so it is not played (`LG-dragons`).
        val outcome = fight(checkGauges = false, combatEnds = false) { boot, enemy ->
            becomes(boot, enemy, CLASS_MANAKETE_MYRRH, ITEM_DRAGONSTONE)
        }
        assertTrue(outcome.frames <= STANDING_FRAMES, "ran ${outcome.frames} frames")
    }

    /** Gives the unit at [offset] the class [classId] and only the weapon [item]. */
    private fun becomes(boot: Fe8Boot, offset: Int, classId: Int, item: Int) {
        val address = CLASS_TABLE + (classId - 1) * CLASS_SIZE
        for (i in 0 until 4) boot.units.bytes[offset + CLASS_PTR + i] = (address shr 8 * i).toByte()
        boot.units.bytes[offset + ITEMS] = item.toByte()
        boot.units.bytes[offset + ITEMS + 1] = 40
        boot.units.bytes.fill(0, offset + ITEMS + 2, offset + ITEMS + 10)
    }

    /** A ROM change giving [item] the weapon effect [effect]. */
    private fun withWeaponEffect(item: Int, effect: Int): (ByteArray) -> Unit = { rom ->
        rom[ITEM_TABLE + item * ITEM_SIZE + ITEM_EFFECT] = effect.toByte()
    }

    /** The bytes of unit [id] as a view that writes into the unit table. */
    private fun unit(replay: AttackReplay, id: Int) = UnitBytes(
        replay.game.units.bytes,
        replay.game.units.unitOffset(id),
    )

    private class UnitBytes(private val bytes: ByteArray, private val offset: Int) {
        operator fun set(field: Int, value: Int) {
            bytes[offset + field] = value.toByte()
        }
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
        /** The HP each gauge showed, frame by frame. */
        val gauges0: List<Int>,
        val gauges1: List<Int>,
        /** The sides whose fighter took the flash palette. */
        val flashed: Set<Int>,
        val frames: Int,
    )

    private fun inBattle(replay: AttackReplay) =
        replay.game.battleAnim?.currentMainUpdate == EkrBattleMainLoop.MainUpdate.IN_BATTLE

    /**
     * The captured attack with the soldiers changed by [change] (given the offset of a unit) and
     * anything else by [setUp], run to the end of its battle screen. With [checkGauges] the bars
     * must end on the HP the battle worked out; [combatEnds] also runs the action to its end.
     */
    private fun fight(
        checkGauges: Boolean = true,
        combatEnds: Boolean = true,
        patchRom: (ByteArray) -> Unit = {},
        setUp: (AttackReplay) -> Unit = {},
        change: (Fe8Boot, Int) -> Unit = { _, _ -> },
    ): Outcome {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        val replay = AttackReplay(ref, assets, RUN, END_FRAME, patchRom = patchRom)
        val boot = replay.game
        replay.runUntil {
            boot.engine.find(boot.playerPhaseScript)?.scrCur == AttackReplay.IDLE_POSITION
        }
        setUp(replay)
        for (id in FIRST_ENEMY until LAST_ENEMY) {
            if (boot.units.isValid(id)) change(boot, boot.units.unitOffset(id))
        }
        replay.runUntil { inBattle(replay) }
        val player = checkNotNull(boot.battleAnim)
        val startHp0 = player.gaugeHp[0]
        val palette = boot.ui.env.hardware.palette
        val flash = ShortArray(16) { i ->
            val at = FLASH_PALETTE + 2 * i
            val low = replay.romBytes[at].toInt() and 0xFF
            (low or (replay.romBytes[at + 1].toInt() shl 8)).toShort()
        }
        var states = emptyList<Int>()
        val roundTypes = HashSet<Int>()
        val gauges = listOf(ArrayList<Int>(), ArrayList<Int>())
        val flashed = HashSet<Int>()
        var frames = 0
        while (inBattle(replay)) {
            if (player.anims[0] != null) states = player.anims.map { it?.state ?: 0 }
            for (anim in player.anims) anim?.let { roundTypes += it.currentRoundType }
            for (side in 0..1) {
                gauges[side] += player.gaugeHp[side]
                val row = FIGHTER_PALETTE + side * 2 * 16
                if (flash.indices.all { palette[row + it] == flash[it] }) flashed += side
            }
            replay.step()
            assertTrue(++frames < FIGHT_LIMIT, "the fight did not end by itself")
        }
        val battle = boot.sharedBattle
        val got = player.gaugeHp.copyOf()
        if (checkGauges) {
            assertEquals(battle.target.bytes[CUR_HP].toInt(), got[0], "gauge of the soldier")
            assertEquals(battle.actor.bytes[CUR_HP].toInt(), got[1], "gauge of Eirika")
        }
        if (combatEnds) replay.runToCombatEnd()
        return Outcome(got, startHp0, states, roundTypes, gauges[0], gauges[1], flashed, frames)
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
        const val MAX_HP = 0x12
        const val POWER = 0x14
        const val SKILL = 0x15
        const val CLASS_PTR = 0x04
        const val ITEMS = 0x1E
        const val DARK_RANK = 0x2F

        const val EIRIKA = 2
        const val EIRIKA_SIDE = 1
        const val ITEM_RAPIER = 0x09
        const val ITEM_NOSFERATU = 0x47
        const val ITEM_DRAGONSTONE = 0xAA
        const val CLASS_SHAMAN = 0x2D
        const val CLASS_MANAKETE_MYRRH = 0x3C
        const val EFFECT_HP_DRAIN = 2
        const val EFFECT_DEVIL = 4

        /** `gClassData` (an address) and `gItemData` (a ROM file offset). */
        const val CLASS_TABLE = 0x08807164
        const val CLASS_SIZE = 0x54
        const val ITEM_TABLE = 0x809B10
        const val ITEM_SIZE = 0x24
        const val ITEM_EFFECT = 0x1F
        const val FLASH_PALETTE = 0x802D24
        const val FIGHTER_PALETTE = 0x100 + 0x7 * 16

        /** Frames a screen of standing fighters stays in battle. */
        const val STANDING_FRAMES = 20
        const val ANIM_HIDDEN = 1 shl 1
        const val FIGHT_LIMIT = 1500

        /** The players before this one play the background music. */
        const val FIRST_EFFECT_PLAYER = 2
        const val MIN_STARTS = 10
        const val FIRST_FRAME = 1498
        const val LAST_FRAME = 1860

        /** Frames the console took two VBlanks for, so the first dump is taken midway. */
        val LAG_FRAMES = setOf(1581, 1751, 1788)
        const val EWRAM = 0x02000000
        const val G_ANIMS = 0x02000000
        const val GAUGE_HP = 0x0203E1AC
    }
}
