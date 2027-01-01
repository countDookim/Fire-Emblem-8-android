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
 * Zero bytes per frame on the full-screen battle screen while the MISS or NO DAMAGE letters are up,
 * while only the HP bars pulse, while a bar runs under its large HP figure and while an effective
 * weapon's icon flashes, in the attack of `ram_trace_prologue_attack` through the real boot with
 * the soldiers changed so that blows miss or take no HP, and for the flash the Rapier made
 * effective against them; then with silenced soldiers, whose colours pulse, under a Great
 * Shield's background, and while the experience bar is up; and on the steady frames of the
 * screen's opening and closing.
 */
@Tag("serial")
class BattleHitPicturesAllocationTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )

    @Test
    fun `the MISS letters and the bar pulse allocate nothing`() =
        assertSteady { units, unit -> units[unit + SPEED] = OUT_OF_REACH }

    @Test
    fun `the NO DAMAGE letters and the bar pulse allocate nothing`() =
        assertSteady { units, unit -> units[unit + DEFENSE] = OUT_OF_REACH }

    /** As the NO DAMAGE fight, with the Rapier's list of effective classes naming the soldiers. */
    @Test
    fun `an effective weapon's flashing icon allocates nothing`() =
        assertSteady(patchRom = ::rapierAgainstFighters, flashes = true) { units, unit ->
            units[unit + DEFENSE] = OUT_OF_REACH
        }

    /** As the NO DAMAGE fight, with silenced soldiers, whose colours pulse. */
    @Test
    fun `a status pulse allocates nothing`() = assertSteady { units, unit ->
        units[unit + DEFENSE] = OUT_OF_REACH
        units[unit + STATUS] = SILENCED_FOR_THREE
    }

    /** Generals against a maxed-out Eirika, so that their Great Shield always turns. */
    @Test
    fun `a Great Shield's background allocates nothing`() {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        if (!AllocationMeter.supported) return
        val passes = List(PASSES) {
            fight(setUp = { it.game.units.bytes[it.game.units.unitOffset(EIRIKA) + LEVEL] = 100 }) {
                    units, unit ->
                val general = CLASS_TABLE + (CLASS_GENERAL - 1) * CLASS_SIZE
                for (i in 0 until 4) units[unit + CLASS_PTR + i] = (general shr 8 * i).toByte()
            }
        }
        val first = passes.first()
        // Frames on which the picture was already up and no script started anew.
        val steady = (1 until first.frames).filter {
            first.pictured[it] && first.pictured[it - 1] && !first.switched[it]
        }
        assertTrue(steady.size >= MIN_PICTURE_FRAMES, "steady picture frames: $steady")
        val allocating = steady.filter { frame -> passes.minOf { it.bytes[frame] } != 0L }
            .map { frame -> "frame $frame: ${passes.minOf { it.bytes[frame] }} B" }
        assertEquals(emptyList<String>(), allocating, "frames with the skill background")
    }

    /** The attack as captured, whose experience bar opens, fills, waits and shuts. */
    @Test
    fun `the experience bar allocates nothing`() {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        if (!AllocationMeter.supported) return
        val passes = List(PASSES) { fight { _, _ -> } }
        val first = passes.first()
        // The frame that loads the panel is not a steady one, nor is the one that drops it.
        val steady = (1 until first.frames).filter { first.bar[it] && first.bar[it - 1] }
        assertTrue(steady.size >= MIN_BAR_FRAMES, "steady bar frames: $steady")
        val allocating = steady.filter { frame -> passes.minOf { it.bytes[frame] } != 0L }
            .map { frame -> "frame $frame: ${passes.minOf { it.bytes[frame] }} B" }
        assertEquals(emptyList<String>(), allocating, "frames with the experience bar")
    }

    /**
     * The attack as captured, from the screen's first frame to the battle and from the last blow
     * back to the map: the window closing and opening over the map, and the zoom with its sliding
     * panels. Only the frames of [OPENING_EVENTS] and [CLOSING_EVENTS] may allocate.
     */
    @Test
    fun `opening and closing the screen allocate nothing`() {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        if (!AllocationMeter.supported) return
        val passes = List(PASSES) { openingAndClosing() }

        fun check(way: String, frames: Int, events: Set<Int>, of: (Transitions) -> LongArray) {
            for (pass in passes) assertEquals(frames, of(pass).size, "frames of the $way")
            val allocating = (0 until frames).filter { it !in events }.mapNotNull { frame ->
                val bytes = passes.minOf { of(it)[frame] }
                if (bytes == 0L) null else "frame $frame: $bytes B"
            }
            assertEquals(emptyList<String>(), allocating, "steady frames of the $way")
        }
        check("opening", OPENING_FRAMES, OPENING_EVENTS) { it.opening }
        check("closing", CLOSING_FRAMES, CLOSING_EVENTS) { it.closing }
    }

    /** What each frame on the way into the battle and out of it allocated. */
    private class Transitions(val opening: LongArray, val closing: LongArray)

    private fun openingAndClosing(): Transitions {
        val replay = AttackReplay(ref, assets, RUN, END_FRAME)
        val boot = replay.game
        replay.runUntil { boot.battleAnim?.isActive == true }
        val player = checkNotNull(boot.battleAnim)
        val bytes = LongArray(FIGHT_LIMIT)
        val fighting = BooleanArray(FIGHT_LIMIT)
        var frames = 0
        while (player.isActive) {
            val before = AllocationMeter.current()
            replay.step()
            bytes[frames] = AllocationMeter.current() - before
            fighting[frames++] =
                player.currentMainUpdate == EkrBattleMainLoop.MainUpdate.IN_BATTLE
        }
        return Transitions(
            bytes.copyOfRange(0, fighting.indexOf(true)),
            bytes.copyOfRange(fighting.lastIndexOf(true) + 1, frames),
        )
    }

    private fun rapierAgainstFighters(rom: ByteArray) {
        val pointer = ITEM_TABLE + ITEM_RAPIER * ITEM_SIZE + ITEM_EFFECTIVENESS
        var list = 0
        for (i in 2 downTo 0) list = (list shl 8) or (rom[pointer + i].toInt() and 0xFF)
        rom[list] = CLASS_FIGHTER
    }

    /** What one replay of the fight did on each frame of its battle screen. */
    private class Pass {
        val bytes = LongArray(FIGHT_LIMIT)

        /** The frames that drew the letters. */
        val letters = BooleanArray(FIGHT_LIMIT)

        /** The frames that started an animation script, as a blow or its end does. */
        val switched = BooleanArray(FIGHT_LIMIT)

        /** The frames that drew an HP figure large, as a running bar does. */
        val running = BooleanArray(FIGHT_LIMIT)

        /** The frames with a picture on BG1. */
        val pictured = BooleanArray(FIGHT_LIMIT)

        /** The frames with the experience panel on BG1. */
        val bar = BooleanArray(FIGHT_LIMIT)

        /** The frames on which the right side's weapon icon took another colour. */
        val flashing = BooleanArray(FIGHT_LIMIT)
        var frames = 0
    }

    private fun assertSteady(
        patchRom: (ByteArray) -> Unit = {},
        flashes: Boolean = false,
        change: (ByteArray, Int) -> Unit,
    ) {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        if (!AllocationMeter.supported) return
        // The frames of one fight differ, so the same frame is compared over several replays and
        // counts as allocating only if it does in all of them (see `AllocationMeter`).
        val passes = List(PASSES) { fight(patchRom, change = change) }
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

        // The first frames of a bar also start the blow's effects.
        val running = (BAR_START until first.frames).filter { frame ->
            (frame - BAR_START..frame).all { first.running[it] } && !first.switched[frame]
        }
        assertTrue(running.size >= MIN_RUNNING_FRAMES, "steady running frames: $running")
        assertEquals(emptyList<String>(), allocating(running), "frames with a running bar")

        if (!flashes) return
        val flashing = (pulsing + running).filter { first.flashing[it] }
        assertTrue(flashing.size >= MIN_FLASH_FRAMES, "steady flash frames: $flashing")
    }

    /** One replay with every soldier changed by [change], given the unit table and its offset. */
    private fun fight(
        patchRom: (ByteArray) -> Unit = {},
        setUp: (AttackReplay) -> Unit = {},
        change: (ByteArray, Int) -> Unit,
    ): Pass {
        val replay = AttackReplay(ref, assets, RUN, END_FRAME, patchRom = patchRom)
        val boot = replay.game
        replay.runUntil {
            boot.engine.find(boot.playerPhaseScript)?.scrCur == AttackReplay.IDLE_POSITION
        }
        setUp(replay)
        for (id in FIRST_ENEMY until LAST_ENEMY) {
            if (boot.units.isValid(id)) change(boot.units.bytes, boot.units.unitOffset(id))
        }
        fun inBattle() =
            boot.battleAnim?.currentMainUpdate == EkrBattleMainLoop.MainUpdate.IN_BATTLE
        replay.runUntil { inBattle() }
        val player = checkNotNull(boot.battleAnim)
        val scripts = IntArray(player.anims.size)
        val rounds = IntArray(player.anims.size)
        val pass = Pass()
        val palette = boot.ui.env.hardware.palette
        fun icon() = (ICON_ROW until ICON_ROW + 16).sumOf { palette[it].toInt() }
        var colours = icon()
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
            pass.pictured[frame] = boot.ui.env.hardware.mapBuffer(1).any { it != 0.toShort() }
            pass.bar[frame] = boot.ui.env.hardware.mapBuffer(1)[EXP_PANEL].toInt() != 0
            val now = icon()
            pass.flashing[frame] = now != colours
            colours = now
            val oam = boot.loop.oam.oam
            pass.letters[frame] = (0 until OBJECTS).any {
                val attribute = oam[it * 4 + 2].toInt() and LETTERS_MASK
                attribute == LETTERS_LEFT || attribute == LETTERS_RIGHT
            }
            pass.running[frame] = (0 until OBJECTS).any {
                val tile = oam[it * 4 + 2].toInt() and 0x3FF
                oam[it * 4].toInt() and AFFINE_DOUBLE == AFFINE_DOUBLE &&
                    (tile == FIGURE_LEFT || tile == FIGURE_RIGHT)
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
        const val STATUS = 0x30
        const val SILENCED_FOR_THREE: Byte = 0x33
        const val EIRIKA = 2
        const val LEVEL = 0x08
        const val CLASS_PTR = 0x04
        const val CLASS_GENERAL = 0x0B
        const val CLASS_TABLE = 0x08807164
        const val CLASS_SIZE = 0x54
        const val MIN_PICTURE_FRAMES = 25

        /** The left end of the experience panel's frame on BG1. */
        const val EXP_PANEL = 17 * 32 + 6
        const val MIN_BAR_FRAMES = 80

        /** The frames from the screen's start to the battle, and from the battle to the map. */
        const val OPENING_FRAMES = 28
        const val CLOSING_FRAMES = 37

        /** The frames of the opening on which a proc starts or loads. */
        val OPENING_EVENTS = setOf(
            0, // The combat's results are applied and the opening starts.
            15, // The battle screen loads.
            17, // The zoom starts.
            18, // The zoom reads its sprite lists.
        )

        /** The frames of the closing on which a proc starts, loads or ends. */
        val CLOSING_EVENTS = setOf(
            2, // The ending moves on; the slide and zoom the battle interrupted run out.
            3, // The same.
            4, // The ending clears the fighters and starts the platform and windows.
            5, // The zoom starts.
            6, // The zoom reads its sprite lists.
            10, // The name boxes have slid off.
            18, // The map's graphics are restored.
            19, // The zoom ends.
            20, // The ending moves on to opening the window.
            35, // The window is open and the ending moves on.
            36, // The screen's proc ends.
        )

        const val OBJECTS = 128
        /** `gItemData` (a ROM file offset), and what makes the Rapier effective. */
        const val ITEM_TABLE = 0x809B10
        const val ITEM_SIZE = 0x24
        const val ITEM_RAPIER = 0x09
        const val ITEM_EFFECTIVENESS = 0x10
        const val CLASS_FIGHTER: Byte = 0x3F

        /** The palette row of the right weapon's icon. */
        const val ICON_ROW = 0x1E * 16

        /** The double-size affine bits of attribute 0, and the HP figures' tiles. */
        const val AFFINE_DOUBLE = 0x300
        const val FIGURE_LEFT = 0x1CE
        const val FIGURE_RIGHT = 0x1EE

        /** Attribute 2 without the low five tile bits: palette 6 or 5 from tile 0x100. */
        const val LETTERS_MASK = 0xFFE0
        const val LETTERS_LEFT = 0x6100
        const val LETTERS_RIGHT = 0x5100

        /** Frames of the battle screen in which no blow or effect starts. */
        val RUN_UP = 8..38
        val BETWEEN_BLOWS = 170..250

        const val MIN_LETTER_FRAMES = 40
        const val MIN_PULSE_FRAMES = 80
        const val MIN_RUNNING_FRAMES = 10
        const val MIN_FLASH_FRAMES = 20

        /** Frames of a running bar before the steady ones. */
        const val BAR_START = 6
    }
}
