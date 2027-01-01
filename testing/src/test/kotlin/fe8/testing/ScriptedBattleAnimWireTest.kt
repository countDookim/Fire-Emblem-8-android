package fe8.testing

import fe8.game.bm.MeleeBattleAnimationDispatcher
import gba.render.FrameBuffer
import gba.render.PackedCompositor
import gba.testkit.MgbaColorMath
import gba.testkit.ReferenceData
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * The Prologue's scripted duel (`BUG-dev13c5`, issue #13): a `FIGHT` command is fought on the
 * full screen, as `ram_trace_prologue_battle_gfx` shows it, and ends the attacker's action.
 *
 * A New Game boot runs the beginning scene. Frames are counted from the one the `FIGHT` command
 * runs in, f14430 of the capture. The console is later than the count after it: by about 180
 * frames of Valter's battle quote, which the full screen does not show yet (`BUG-dev13c8`), and
 * by up to 7 frames it lost to loading. The `FIGHT_MAP` form and a fatal hit are run on edited
 * copies of the same duel (no capture reaches them).
 */
class ScriptedBattleAnimWireTest {
    private val ref = ReferenceData.fromEnvironment()
    private val rom = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    /** What the duel did, read once the event had moved on and the map had faded back in. */
    private data class Duel(
        /** Whether the fight carried the map mark, over every frame of the map animation. */
        val marks: Set<Boolean>,
        /** Whether the attacker was hidden and off the unit grid on every such frame. */
        val offGrid: Boolean,
        val faded: Boolean,
        val lockBefore: Int,
        val lockAfter: Int,
        /** The most battle figures at once, and those left at the end. */
        val figuresFought: Int,
        val figuresLeft: Int,
        val attackerHp: Int,
        val attackerState: Int,
        /** Whether the scripted flag outlived the duel: the screen opens with animations off. */
        val stillScripted: Boolean,
    )

    private fun names(p: PrologueBoot): List<String> =
        p.boot.engine.procs.mapNotNull { it.script?.name }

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
        var offGrid = true
        var figures = 0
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
                figures = maxOf(figures, running.count { it == "ProcScr_Mu" })
                offGrid = offGrid && units.state(SETH) and US_HIDDEN != 0 &&
                    p.boot.battleBmMap.unit[units.yPos(SETH), units.xPos(SETH)] == 0
            }
            if ("ProcScr_MuDeathFade" in running) faded = true
            if (deamon) {
                waiting = true
            } else if (!waiting) {
                lockBefore = p.boot.loop.gameLock()
            } else if (result == null && "sProcScr_BMXFADE" !in running) {
                p.boot.control.playSt.animationType = ANIMATION_OFF
                result = Duel(
                    marks,
                    offGrid,
                    faded,
                    lockBefore,
                    p.boot.loop.gameLock(),
                    figures,
                    running.count { it == "ProcScr_Mu" },
                    units.currentHp(SETH),
                    units.state(SETH),
                    checkNotNull(p.boot.mapAnim).hooks.battleAnimationsOn(),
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
    fun `a FIGHT_MAP fight is a map animation whose figures leave with the action`(
        @TempDir dir: File,
    ) {
        assumeTrue(ref.available && rom.isFile, "reference data / ROM not present")
        val duel = playDuel(fightMapRom(dir))

        assertEquals(setOf(true), duel.marks, "marked as a map fight while it plays")
        assertTrue(duel.offGrid, "the attacker is off the map under its figure")
        assertEquals(2, duel.figuresFought, "one MOVEUNIT per side")
        assertEquals(0, duel.figuresLeft, "the action's end removes them")
        assertEquals(0, duel.attackerState and US_HIDDEN, "the attacker stands again")
        assertEquals(duel.lockBefore, duel.lockAfter, "the fight releases its game lock")
        assertFalse(duel.stillScripted, "the next fight follows the setting again")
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
    fun `a fatal FIGHT hit leaves the unit hidden and not marked dead`() {
        assumeTrue(ref.available && rom.isFile, "reference data / ROM not present")
        val duel = playDuel(rom, seededHp = FATAL_HP)

        assertEquals(emptySet<Boolean>(), duel.marks, "no map animation")
        assertEquals(0, duel.attackerHp, "the captured hit is fatal at the seeded HP")
        assertFalse(duel.faded, "no death fade on the map")
        // `MoveActiveUnit` does not show a unit without HP; the script removes it.
        assertEquals(US_HIDDEN, duel.attackerState and (US_HIDDEN or US_DEAD))
        assertEquals(duel.lockBefore, duel.lockAfter, "the fight releases its game lock")
    }

    @Test
    fun `the scripted duel is fought on the full screen as the capture does`() {
        assumeTrue(ref.available && rom.isFile, "reference data / ROM not present")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        val capture = ref.run("ram_trace_prologue_battle_gfx")

        val p = PrologueBoot(rom)
        var start = -1
        var lockBefore = -1
        var lockAfter = -1
        var mapAnimated = false
        var screenSteps = 0
        var heldWhileScreenRan = true
        val screen = FrameBuffer()
        val differences = ArrayList<String>()
        val comparedAnims = ArrayList<Int>()
        val comparedScreens = ArrayList<Int>()
        p.onFrame = {
            val boot = p.boot
            val running = names(p)
            val deamon = "ProcScr_ScriptBattleDeamon" in running
            val player = boot.battleAnim
            if (start < 0) {
                // A `FIGHT` shows the full screen whatever the setting.
                boot.control.playSt.animationType = ANIMATION_OFF
                if (deamon) {
                    start = p.frame
                    compareActionStart(p, capture.region("f14430", "ewram"))
                } else {
                    lockBefore = boot.loop.gameLock()
                }
            }
            if ("ProcScr_MapAnimEventBattle" in running) mapAnimated = true
            if (start >= 0) {
                val k = p.frame - start
                if (player?.isActive == true) {
                    screenSteps++
                    heldWhileScreenRan = heldWhileScreenRan && deamon
                }
                for ((frame, at) in ANIM_FRAMES) {
                    if (at != k) continue
                    val dump = if (frame in RAM_ONLY) "r$frame" else "f$frame"
                    val ewram = capture.region(dump, "ewram")
                    differences += animDifferences(p, ewram).map { "f$frame $it" }
                    comparedAnims += frame
                }
                for ((frame, at) in SCREEN_FRAMES) {
                    if (at != k) continue
                    boot.pack()
                    PackedCompositor(boot.gpuFrame, boot.tileSheets, MgbaColorMath).render(screen)
                    val count = differentPixels(screen, capture.frameRgb("f$frame"))
                    if (count != 0) differences += "f$frame: $count pixels"
                    comparedScreens += frame
                }
                if (lockAfter < 0 && !deamon && "sProcScr_BMXFADE" !in running) {
                    lockAfter = boot.loop.gameLock()
                    compareActionEnd(p, capture.region("f15085", "ewram"))
                }
            }
        }
        while (lockAfter < 0) {
            check(p.frame < 24000) { "the duel never ended" }
            p.advance()
        }

        assertFalse(mapAnimated, "no map animation")
        assertEquals(ANIM_FRAMES.map { it.first }, comparedAnims, "fighter frames reached")
        assertEquals(SCREEN_FRAMES.map { it.first }, comparedScreens, "screens reached")
        assertEquals(emptyList<String>(), differences, "differences from the capture")
        assertTrue(screenSteps > 400, "the screen ran for $screenSteps frames")
        assertTrue(heldWhileScreenRan, "the event waits while the screen is up")
        assertEquals(lockBefore, lockAfter, "the fight releases its game lock")
    }

    /** The attacker's action as the `FIGHT` command begins it (`UnitBeginAction`). */
    private fun compareActionStart(p: PrologueBoot, dump: ByteArray) {
        val ram = ByteBuffer.wrap(dump).order(ByteOrder.LITTLE_ENDIAN)
        val unit = ram.get(G_ACTIVE_ACTION + OFF_SUBJECT).toInt() and 0xFF
        val action = p.boot.actingUnit.action
        assertEquals(unit, p.boot.actingUnit.unit, "active unit")
        assertEquals(unit, action.subjectIndex, "subject of the action")
        assertEquals(
            ram.get(G_ACTIVE_ACTION + OFF_ACTION_TYPE).toInt(), action.unitActionType,
            "type of the action",
        )
        val captured = ram.getInt(G_UNITS + OFF_STATE)
        val state = p.boot.units.state(unit)
        assertEquals(captured and US_HIDDEN, state and US_HIDDEN, "the attacker is hidden")
        val x = p.boot.units.xPos(unit)
        val y = p.boot.units.yPos(unit)
        assertEquals(0, p.boot.battleBmMap.unit[y, x], "the attacker left the unit grid")
        assertEquals(1, names(p).count { it == "ProcScr_Mu" }, "the attacker's MOVEUNIT")
    }

    /** The map once the action has ended: HP written, the attacker standing, no figure. */
    private fun compareActionEnd(p: PrologueBoot, dump: ByteArray) {
        val ram = ByteBuffer.wrap(dump).order(ByteOrder.LITTLE_ENDIAN)
        val units = p.boot.units
        val unit = p.boot.actingUnit.unit
        val captured = ram.getInt(G_UNITS + OFF_STATE)
        assertEquals(
            captured and (US_HIDDEN or US_UNSELECTABLE or US_DEAD),
            units.state(unit) and (US_HIDDEN or US_UNSELECTABLE or US_DEAD),
            "the attacker's state",
        )
        assertEquals(ram.get(G_UNITS + OFF_CUR_HP).toInt(), units.currentHp(unit), "HP")
        assertEquals(
            units.index(unit),
            p.boot.battleBmMap.unit[units.yPos(unit), units.xPos(unit)],
            "the attacker is back on the unit grid",
        )
        assertEquals(0, names(p).count { it == "ProcScr_Mu" }, "no figure is left")
    }

    /** Where the four fighter anims differ from `gAnims` of [dump]. */
    private fun animDifferences(p: PrologueBoot, dump: ByteArray): List<String> {
        val ram = ByteBuffer.wrap(dump).order(ByteOrder.LITTLE_ENDIAN)
        val differences = ArrayList<String>()
        for (i in 0 until 4) {
            val at = ram.getInt(4 * i) - EWRAM
            val anim = checkNotNull(p.boot.battleAnim?.anims?.get(i)) { "anim $i" }
            fun compare(what: String, want: Int, got: Int) {
                if (want != got) differences += "anim $i $what want $want got $got"
            }
            compare("state", ram.getShort(at).toInt() and 0xFFFF, anim.state)
            compare("x", ram.getShort(at + 2).toInt() and 0xFFFF, anim.xPosition and 0xFFFF)
            compare("y", ram.getShort(at + 4).toInt() and 0xFFFF, anim.yPosition and 0xFFFF)
            compare("timer", ram.getShort(at + 6).toInt() and 0xFFFF, anim.timer and 0xFFFF)
            compare("script", ram.getInt(at + 0x20), anim.pScrCurrent)
            compare("sprites", ram.getInt(at + 0x3C), anim.pSpriteData)
        }
        return differences
    }

    /**
     * The pixels that differ at the GBA's 5 bits per channel, apart from the river, the weapon
     * triangle arrows and the pulsing HP bars with the digit pixel sharing their palette, which
     * the game clock animates.
     */
    private fun differentPixels(got: FrameBuffer, want: ByteArray): Int {
        var different = 0
        for (y in 0 until FrameBuffer.GBA_HEIGHT) {
            for (x in 0 until FrameBuffer.GBA_WIDTH) {
                val river = (x < 58 && y in 26 until 48) || (x in 58 until 130 && y < 26) ||
                    (x in 58 until 90 && y in 26 until 40)
                val arrow = (x in 54 until 62 || x in 133 until 141) && y in 121 until 137
                val pulse = (x in 30..180 && y in 147..151) || (x == 233 && y == 131)
                if (river || arrow || pulse) continue
                val at = (y * FrameBuffer.GBA_WIDTH + x) * 3
                val color = ((want[at].toInt() and 0xF8) shl 16) or
                    ((want[at + 1].toInt() and 0xF8) shl 8) or (want[at + 2].toInt() and 0xF8)
                if (got.pixels[y * got.width + x] and 0xF8F8F8 != color) different++
            }
        }
        return different
    }

    @Test
    fun `a skipped scene plays no duel but applies its damage`() {
        assumeTrue(ref.available && rom.isFile, "reference data / ROM not present")
        val p = PrologueBoot(rom)
        var animated = false
        var foughtHp = -1
        var tableHp = -1
        p.onFrame = {
            val running = names(p)
            if ("ProcScr_MapAnimEventBattle" in running) animated = true
            if (p.boot.battleAnim?.isActive == true) animated = true
            val actor = p.boot.sharedBattle.actor
            if (foughtHp < 0 && actor.bytes[OFF_MAX_HP].toInt() != 0) {
                foughtHp = actor.bytes[OFF_CUR_HP].toInt()
                tableHp = p.boot.units.currentHp(SETH)
            }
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
        val startHp = p.boot.units.currentHp(SETH)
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
        assertTrue(foughtHp in 0 until startHp, "the skipped scene still resolves the fight")
        assertEquals(foughtHp, tableHp, "its damage reaches the unit at once")
        assertFalse(animated, "a skipped fight starts no animation")
    }

    private companion object {
        const val EWRAM = 0x02000000
        const val G_UNITS = 0x2BE4C
        const val G_ACTIVE_ACTION = 0x3A958
        const val OFF_SUBJECT = 0x0C
        const val OFF_ACTION_TYPE = 0x11
        const val OFF_STATE = 0x0C
        const val CONFIG_MAPANIMS = 1 shl 7
        const val OFF_MAX_HP = 0x12
        const val OFF_CUR_HP = 0x13
        const val SETH = 1
        const val VALTER = 0x81
        const val ANIMATION_OFF = MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_OFF

        /** File offset of the duel command's sub-command byte in the Prologue's opening scene. */
        const val DUEL_COMMAND = 0x9EEF88
        const val FIGHT = 0x40
        const val FIGHT_MAP = 0x41

        /** Less than the captured hit on the attacker takes. */
        const val FATAL_HP = 10
        const val US_HIDDEN = 1 shl 0
        const val US_UNSELECTABLE = 1 shl 1
        const val US_DEAD = 1 shl 2
        val START: Any = 0x0008

        /** Captured frames with EWRAM, and the frames after the `FIGHT` each shows. */
        val ANIM_FRAMES = listOf(
            14680 to 70, 14720 to 110, 14730 to 119, 14765 to 152, 14800 to 186,
            14840 to 224, 14880 to 263, 14890 to 273, 14960 to 343, 14995 to 378, 15000 to 383,
        )

        /** The frames of [ANIM_FRAMES] dumped without a screen (`r<frame>`). */
        val RAM_ONLY = setOf(14680, 14720, 14800, 14840, 14880, 14960, 15000)

        /** Captured screens, and the frames after the `FIGHT` each shows. */
        val SCREEN_FRAMES = listOf(
            14648 to 38, 14730 to 119, 14765 to 152, 14890 to 273, 14925 to 308,
            14995 to 378, 15035 to 408, 15055 to 434,
        )
    }
}
