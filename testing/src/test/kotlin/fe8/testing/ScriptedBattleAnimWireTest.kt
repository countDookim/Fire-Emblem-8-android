package fe8.testing

import gba.testkit.ReferenceData
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * The Prologue's scripted duel plays a battle animation (`BUG-dev13a`, issue #13: it was skipped).
 *
 * A New Game boot runs the beginning scene. The fight's hits and HP are compared with the EWRAM of
 * the same scripted duel in `ram_trace_prologue_battle`. The original shows it full screen there;
 * the map animation stands in until `BUG-dev13c`. The `FIGHT_MAP` form and a fatal hit are run on
 * edited copies of the same duel (no capture reaches them).
 */
class ScriptedBattleAnimWireTest {
    private val ref = ReferenceData.fromEnvironment()
    private val rom = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    /** One frame of the running fight, as the info box and the game show it. */
    private data class Frame(
        val attackerHp: Int,
        val defenderHp: Int,
        val eventHeld: Boolean,
        val rounds: Int,
    )

    private fun names(p: PrologueBoot): List<String> =
        p.boot.engine.procs.mapNotNull { it.script?.name }

    /** What the duel did, read when the event stops waiting for it. */
    private data class Duel(
        /** Whether the fight carried the map mark, over every frame it played. */
        val marks: Set<Boolean>,
        val faded: Boolean,
        val lockBefore: Int,
        val lockAfter: Int,
        val figures: Int,
        val attackerHp: Int,
        val attackerState: Int,
    )

    /**
     * Boots [romFile] and runs the beginning scene to the end of the scripted duel. A non-null
     * [seededHp] replaces the attacker's current HP before the hits are played.
     */
    private fun playDuel(romFile: File, seededHp: Int? = null): Duel {
        val p = PrologueBoot(romFile)
        var seeded = seededHp == null
        var lockBefore = -1
        var waiting = false
        var faded = false
        val marks = HashSet<Boolean>()
        var result: Duel? = null
        p.onFrame = {
            val units = p.boot.units
            val running = names(p)
            val deamon = "ProcScr_ScriptBattleDeamon" in running
            // Every frame until the fight: the scene reloads the unit after first loading it.
            if (seededHp != null && !waiting && !deamon && units.currentHp(SETH) > 0) {
                units.bytes[units.unitOffset(SETH) + OFF_CUR_HP] = seededHp.toByte()
                seeded = true
            }
            if ("ProcScr_MapAnimEventBattle" in running) {
                marks.add(p.boot.sharedBattle.stats.config and CONFIG_MAPANIMS != 0)
            }
            if ("ProcScr_MuDeathFade" in running) faded = true
            if (deamon) {
                waiting = true
            } else if (!waiting) {
                lockBefore = p.boot.loop.gameLock()
            } else if (result == null) {
                result = Duel(
                    marks,
                    faded,
                    lockBefore,
                    p.boot.loop.gameLock(),
                    running.count { it == "ProcScr_Mu" },
                    units.currentHp(SETH),
                    units.state(SETH),
                )
            }
        }
        while (result == null) {
            check(p.frame < 24000) { "the duel never ended" }
            p.advance()
        }
        assertTrue(seeded, "the attacker's HP was set before the fight")
        return checkNotNull(result)
    }

    /** A copy of the ROM in [dir] whose duel command is `FIGHT_MAP` instead of `FIGHT`. */
    private fun fightMapRom(dir: File): File {
        val bytes = rom.readBytes()
        assertEquals(FIGHT.toByte(), bytes[DUEL_COMMAND], "the duel's command byte")
        bytes[DUEL_COMMAND] = FIGHT_MAP.toByte()
        return File(dir, "fight_map.gba").apply { writeBytes(bytes) }
    }

    @Test
    fun `a FIGHT_MAP fight is marked and leaves its figures on the map`(@TempDir dir: File) {
        assumeTrue(ref.available && rom.isFile, "reference data / ROM not present")
        val duel = playDuel(fightMapRom(dir))

        assertEquals(setOf(true), duel.marks, "marked as a map fight while it plays")
        assertEquals(duel.lockBefore, duel.lockAfter, "the fight releases its game lock")
        // The original leaves them too: the scene's script removes them.
        assertEquals(2, duel.figures, "both battle figures remain")
    }

    @Test
    fun `a fatal FIGHT_MAP hit fades the unit out and marks it dead`(@TempDir dir: File) {
        assumeTrue(ref.available && rom.isFile, "reference data / ROM not present")
        val duel = playDuel(fightMapRom(dir), seededHp = FATAL_HP)

        assertEquals(0, duel.attackerHp, "the captured hit is fatal at the seeded HP")
        assertTrue(duel.faded, "the fallen unit fades out")
        assertEquals(US_HIDDEN or US_DEAD, duel.attackerState and (US_HIDDEN or US_DEAD))
        assertEquals(duel.lockBefore, duel.lockAfter, "the fight releases its game lock")
    }

    @Test
    fun `a fatal FIGHT hit neither fades the unit nor marks it dead`() {
        assumeTrue(ref.available && rom.isFile, "reference data / ROM not present")
        val duel = playDuel(rom, seededHp = FATAL_HP)

        assertEquals(setOf(false), duel.marks, "not marked as a map fight")
        assertEquals(0, duel.attackerHp, "the captured hit is fatal at the seeded HP")
        assertEquals(false, duel.faded, "no death fade")
        assertEquals(0, duel.attackerState and (US_HIDDEN or US_DEAD))
    }

    @Test
    fun `the scripted duel animates the captured hits and holds the event until it ends`() {
        assumeTrue(ref.available && rom.isFile, "reference data / ROM not present")
        val capture = ref.run("ram_trace_prologue_battle")
        val ewram = ByteBuffer.wrap(capture.region("f14440", "ewram"))
            .order(ByteOrder.LITTLE_ENDIAN)
        val actor = BATTLE_ACTOR - EWRAM
        val target = BATTLE_TARGET - EWRAM
        val attackerId = ewram.get(actor + OFF_INDEX).toInt() and 0xFF
        val attackerStart = ewram.get(actor + OFF_MAX_HP).toInt()
        val attackerEnd = ewram.get(actor + OFF_CUR_HP).toInt()
        val defenderEnd = ewram.get(target + OFF_CUR_HP).toInt()
        var capturedRounds = 0
        while (ewram.getInt(HIT_ARRAY - EWRAM + 4 * capturedRounds) and INFO_END == 0) {
            capturedRounds++
        }

        val capturedMapMark = ewram.getShort(BATTLE_STATS - EWRAM).toInt() and CONFIG_MAPANIMS

        val p = PrologueBoot(rom)
        val frames = ArrayList<Frame>()
        var rounds = 0
        var roundRunning = false
        var lockBefore = -1
        var lockAfter = -1
        val hidden = ArrayList<Int>()
        var hooked = false
        var musAfter = -1
        var tableHpAfter = -1
        var eventHeldAfter = false
        p.onFrame = {
            val hooks = p.boot.mapAnim?.hooks
            if (hooks != null && !hooked) {
                val hide = hooks.hideUnitSprite
                hooks.hideUnitSprite = { id ->
                    hidden.add(id)
                    hide(id)
                }
                hooked = true
            }
            val running = names(p)
            val round = "ProcScr_MapAnimDefaultItemEffect" in running
            if (round && !roundRunning) rounds++
            roundRunning = round
            val state = p.boot.mapAnim?.state
            if ("ProcScr_MapAnimEventBattle" in running && state != null) {
                frames.add(
                    Frame(
                        state.hpCur[0],
                        state.hpCur[1],
                        "ProcScr_ScriptBattleDeamon" in running,
                        rounds,
                    ),
                )
            } else if (frames.isEmpty()) {
                lockBefore = p.boot.loop.gameLock()
            } else if (lockAfter < 0) {
                eventHeldAfter = "ProcScr_ScriptBattleDeamon" in running
                if (!eventHeldAfter) {
                    lockAfter = p.boot.loop.gameLock()
                    tableHpAfter = p.boot.units.currentHp(attackerId)
                    musAfter = names(p).count { it == "ProcScr_Mu" }
                }
            }
        }
        assertTrue(p.reachIdle(), "player phase reached after the beginning scene")

        assertTrue(frames.size > 60, "the fight plays over many frames, got ${frames.size}")
        assertTrue(frames.all { it.eventHeld }, "the event waits while the fight plays")
        assertEquals(capturedRounds, rounds, "one animated round per captured hit")
        // The box fills its HP after its first frames; the first hit is a miss.
        val shown = frames.filter { it.attackerHp != 0 }
        assertEquals(attackerStart, shown.first().attackerHp)
        assertEquals(
            setOf(attackerStart),
            shown.filter { it.rounds == 1 }.map { it.attackerHp }.toSet(),
            "the first captured hit misses",
        )
        assertEquals(attackerEnd, frames.last().attackerHp)
        assertEquals(defenderEnd, frames.last().defenderHp)
        assertEquals(
            capturedMapMark,
            p.boot.sharedBattle.stats.config and CONFIG_MAPANIMS,
            "a FIGHT command is not a map-animation fight",
        )
        assertTrue(attackerId in hidden, "the attacker's map sprite is hidden under its figure")
        assertEquals(0, musAfter, "no battle figure is left on the map")
        assertEquals(lockBefore, lockAfter, "the fight releases its game lock")
        assertEquals(attackerEnd, tableHpAfter, "the fight's damage reaches the unit")
    }

    @Test
    fun `a skipped scene plays no scripted duel`() {
        assumeTrue(ref.available && rom.isFile, "reference data / ROM not present")
        val p = PrologueBoot(rom)
        var animated = false
        p.onFrame = {
            val running = names(p)
            if ("ProcScr_MapAnimEventBattle" in running) animated = true
        }
        // START once the beginning scene has loaded both duelists (Seth and Valter).
        while (p.boot.mapAnim == null || p.boot.units.currentHp(SETH) <= 0 ||
            p.boot.units.currentHp(VALTER) <= 0
        ) {
            check(p.frame < 24000) { "duelists never loaded" }
            p.advance()
        }
        assertTrue(p.boot.eventEngine.eventEngineExists(), "still inside the beginning scene")
        assertEquals(0, p.boot.sharedBattle.actor.bytes[OFF_MAX_HP].toInt(), "not fought yet")
        // Each START skips one part of the scene, so press it again for every part.
        p.idle = true
        while (p.boot.eventEngine.eventEngineExists()) {
            check(p.frame < 24000) { "the skipped scene never ended" }
            p.keys = START
            p.advance(2)
            p.keys = PrologueBoot.ZERO
            p.advance(20)
        }
        p.idle = false
        assertTrue(p.reachIdle(), "player phase reached after skipping")
        val fought = p.boot.sharedBattle.actor.bytes[OFF_MAX_HP].toInt() != 0
        assertTrue(fought, "the skipped scene still resolves the fight")
        assertEquals(false, animated, "a skipped fight starts no animation")
    }

    private companion object {
        const val EWRAM = 0x02000000
        const val BATTLE_STATS = 0x0203A4D4
        const val CONFIG_MAPANIMS = 1 shl 7
        const val BATTLE_ACTOR = 0x0203A4EC
        const val BATTLE_TARGET = 0x0203A56C
        const val HIT_ARRAY = 0x0203A5EC
        const val OFF_INDEX = 0x0B
        const val OFF_MAX_HP = 0x12
        const val OFF_CUR_HP = 0x13
        const val SETH = 1
        const val VALTER = 0x81

        /** File offset of the duel command's sub-command byte in the Prologue's opening scene. */
        const val DUEL_COMMAND = 0x9EEF88
        const val FIGHT = 0x40
        const val FIGHT_MAP = 0x41

        /** Less than the captured hit on the attacker takes. */
        const val FATAL_HP = 10
        const val US_HIDDEN = 1 shl 0
        const val US_DEAD = 1 shl 2

        /** `BATTLE_HIT_INFO_END` in the packed hit word (`info` starts at bit 19). */
        const val INFO_END = 0x10 shl 19
        val START: Any = 0x0008
    }
}
