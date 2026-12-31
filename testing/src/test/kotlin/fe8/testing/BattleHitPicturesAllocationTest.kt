package fe8.testing

import fe8.game.bm.EkrBattleMainLoop
import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Zero bytes per frame on the full-screen battle screen while the MISS or NO DAMAGE letters are up
 * and while only the HP bars pulse, in the attack of `ram_trace_prologue_attack` through the real
 * boot with the soldiers changed so that blows miss or take no HP.
 */
@Tag("serial")
class BattleHitPicturesAllocationTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )

    @Test
    fun `the MISS letters and the bar pulse allocate nothing`() = assertSteady(SPEED)

    @Test
    fun `the NO DAMAGE letters and the bar pulse allocate nothing`() = assertSteady(DEFENSE)

    /** What one replay of the fight did on each frame of its battle screen. */
    private class Pass {
        val bytes = LongArray(FIGHT_LIMIT)

        /** The frames that drew the letters. */
        val letters = BooleanArray(FIGHT_LIMIT)

        /** The frames that started an animation script, as a blow or its end does. */
        val switched = BooleanArray(FIGHT_LIMIT)
        var frames = 0
    }

    private fun assertSteady(field: Int) {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        if (!AllocationMeter.supported) return
        // The frames of one fight differ, so the same frame is compared over several replays and
        // counts as allocating only if it does in all of them (see `AllocationMeter`).
        val passes = List(PASSES) { fight(field) }
        val first = passes.first()
        val bytes = LongArray(first.frames) { frame -> passes.minOf { it.bytes[frame] } }

        fun allocating(frames: List<Int>) = frames.filter { bytes[it] != 0L }
            .map { "frame $it: ${bytes[it]} B" }

        // The first frame of the letters follows the start of their effect.
        val lettered = (1 until first.frames).filter {
            first.letters[it] && first.letters[it - 1] && !first.switched[it]
        }
        assertTrue(lettered.size >= MIN_LETTER_FRAMES, "steady letter frames: $lettered")
        assertEquals(emptyList<String>(), allocating(lettered), "frames with letters up")

        // The fighters' run-up to the first blow and the stretch before the counter.
        val pulsing = (RUN_UP + BETWEEN_BLOWS).filter {
            !first.letters[it] && !first.switched[it]
        }
        assertTrue(pulsing.size >= MIN_PULSE_FRAMES, "steady pulse frames: $pulsing")
        assertEquals(emptyList<String>(), allocating(pulsing), "frames with the bar pulse only")
    }

    /** One replay with byte [field] of every soldier set far above what Eirika can beat. */
    private fun fight(field: Int): Pass {
        val replay = AttackReplay(ref, assets, RUN, END_FRAME)
        val boot = replay.game
        replay.runUntil {
            boot.engine.find(boot.playerPhaseScript)?.scrCur == AttackReplay.IDLE_POSITION
        }
        for (id in FIRST_ENEMY until LAST_ENEMY) {
            if (boot.units.isValid(id)) {
                boot.units.bytes[boot.units.unitOffset(id) + field] = OUT_OF_REACH
            }
        }
        fun inBattle() =
            boot.battleAnim?.currentMainUpdate == EkrBattleMainLoop.MainUpdate.IN_BATTLE
        replay.runUntil { inBattle() }
        val player = checkNotNull(boot.battleAnim)
        val scripts = IntArray(player.anims.size)
        val rounds = IntArray(player.anims.size)
        val pass = Pass()
        while (inBattle()) {
            val frame = pass.frames++
            val before = AllocationMeter.current()
            replay.step()
            pass.bytes[frame] = AllocationMeter.current() - before
            for (i in scripts.indices) {
                val anim = player.anims[i] ?: continue
                val round = anim.nextRoundId shl 8 or anim.currentRoundType
                if (anim.pScrStart != scripts[i] || round != rounds[i]) {
                    pass.switched[frame] = true
                }
                scripts[i] = anim.pScrStart
                rounds[i] = round
            }
            val oam = boot.loop.oam.oam
            pass.letters[frame] = (0 until OBJECTS).any {
                val attribute = oam[it * 4 + 2].toInt() and LETTERS_MASK
                attribute == LETTERS_LEFT || attribute == LETTERS_RIGHT
            }
        }
        return pass
    }

    private companion object {
        const val RUN = "ram_trace_prologue_attack"
        const val END_FRAME = 2070
        const val PASSES = 5
        const val FIGHT_LIMIT = 1500

        const val FIRST_ENEMY = 0x81
        const val LAST_ENEMY = 0xC0
        const val SPEED = 0x16
        const val DEFENSE = 0x17
        const val OUT_OF_REACH: Byte = 100

        const val OBJECTS = 128

        /** Attribute 2 without the low five tile bits: palette 6 or 5 from tile 0x100. */
        const val LETTERS_MASK = 0xFFE0
        const val LETTERS_LEFT = 0x6100
        const val LETTERS_RIGHT = 0x5100

        /** Frames of the battle screen in which no blow or effect starts. */
        val RUN_UP = 8..38
        val BETWEEN_BLOWS = 170..250

        const val MIN_LETTER_FRAMES = 40
        const val MIN_PULSE_FRAMES = 80
    }
}
