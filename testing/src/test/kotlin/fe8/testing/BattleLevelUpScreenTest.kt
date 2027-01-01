package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.bm.UnitTable
import gba.render.FrameBuffer
import gba.testkit.ReferenceData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

private const val CAPTURE = "ram_trace_prologue_levelup_anim"

/** The letters' anim script, which starts on the level-up's first run. */
internal const val LEVEL_UP_LETTERS = 0x085C71E4

/** Eirika's `struct CharacterData`. */
private const val EIRIKA_DATA = 0x08803D64

/** Offsets of `struct Unit`. */
private const val INDEX = 0x0B
private const val STATE = 0x0C
private const val CUR_HP = 0x13
private const val EXP = 0x09
private const val RESCUE = 0x1B
private const val RANKS = 0x28

/** `US_RESCUING`, and `US_RESCUED | US_HIDDEN` of the unit carried. */
private const val RESCUING = 0x10
private const val CARRIED = 0x21

/** Where a unit keeps its Anima rank. */
private const val ANIMA = 5

/** Max HP, Pow, Skl, Spd, Def, Res and Lck of `struct Unit`. */
private val PANEL_STATS = listOf(0x12, 0x14, 0x15, 0x16, 0x17, 0x18, 0x19)

/** Where [boot]'s unit table holds Eirika. */
private fun eirika(boot: Fe8Boot): Int = (1 until 0x40)
    .filter { boot.units.isValid(it) }
    .map { boot.units.unitOffset(it) }
    .single { at ->
        (0 until 4).all { boot.units.bytes[at + it] == (EIRIKA_DATA shr 8 * it).toByte() }
    }

/**
 * The Prologue's attack of `ram_trace_prologue_attack_gfx` at its first idle player phase, with
 * Eirika one point of experience short of a level, 1 HP taken so the soldier's blow leaves her
 * the level-up capture's 6, and growths that give its gains (HP, Skl, Lck and Def).
 */
internal fun levelUpFightAtIdle(
    ref: ReferenceData,
    assets: File,
    withSound: Boolean = false,
): AttackReplay {
    assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
    assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
    // HP, Pow, Skl, Spd, Def, Res, Lck, in Eirika's character data.
    val growths = intArrayOf(100, 0, 100, 0, 100, 0, 100)
    val replay = AttackReplay(
        ref, assets, "ram_trace_prologue_attack_gfx", 1600, withSound = withSound,
        patchRom = { rom ->
            val at = EIRIKA_DATA - 0x08000000 + 0x1C
            growths.forEachIndexed { i, growth -> rom[at + i] = growth.toByte() }
        },
    )
    val boot = replay.game
    replay.runUntil {
        boot.engine.find(boot.playerPhaseScript)?.scrCur == AttackReplay.IDLE_POSITION
    }
    val eirika = eirika(boot)
    boot.units.bytes[eirika + EXP] = 99
    boot.units.bytes[eirika + CUR_HP] = (boot.units.bytes[eirika + CUR_HP] - 1).toByte()
    return replay
}

/**
 * A level-up on the full-screen battle screen through the real boot, against
 * `ram_trace_prologue_levelup_anim`, in which Eirika levels up by defeating the Prologue's boss.
 *
 * Here she attacks a soldier instead ([levelUpFightAtIdle]). Only what does not depend on the
 * enemy is compared: the level-up's own sprites, palettes, registers and video memory, and
 * the panel on screen.
 *
 * Frames are counted from the level-up's first run, count 1, the capture's watch step 10076. The
 * console loses eight frames loading the light show's last pictures (counts from 76 on are eight
 * steps later in the capture), two setting the screen up (ten) and one restoring the platforms
 * (eleven). The frames of the last two losses are not compared.
 *
 * Spec: `src/banim-ekrlvup.c`, `src/banim-efxlvup.c`, `src/banim-ekrlvupfan.c`.
 */
class BattleLevelUpScreenTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )

    @Test
    fun `the level-up plays over the battle screen as the capture does`() =
        assertPlaysAsCapture(levelUpFightAtIdle(ref, assets, withSound = true))

    /**
     * Carrying someone halves Skl and Spd in the battle copy of the unit. The panel shows the
     * unit's own, as the capture's unit who carries nobody does.
     *
     * The unit carried is a copy of the other one the Prologue has, which stays to move, so the
     * turn does not end with the fight.
     */
    @Test
    fun `a rescuing unit's panel shows its own stats`() {
        val replay = levelUpFightAtIdle(ref, assets, withSound = true)
        val units = replay.game.units
        val eirika = eirika(replay.game)
        val other = (1 until 0x40)
            .map { units.unitOffset(it) to units.isValid(it) }
            .first { (at, valid) -> valid && at != eirika }
            .first
        val carried = (1 until 0x40).first { !units.isValid(it) }
        val at = units.unitOffset(carried)
        units.bytes.copyInto(units.bytes, at, other, other + UnitTable.UNIT_SIZE)
        units.bytes[at + INDEX] = carried.toByte()
        units.bytes[eirika + STATE] = (units.bytes[eirika + STATE].toInt() or RESCUING).toByte()
        units.bytes[eirika + RESCUE] = carried.toByte()
        units.bytes[at + STATE] = (units.bytes[at + STATE].toInt() or CARRIED).toByte()
        units.bytes[at + RESCUE] = units.bytes[eirika + INDEX]
        assertPlaysAsCapture(replay)
    }

    /**
     * A weapon's stat bonuses raise the battle copy too, and no weapon here has any: once the
     * fight is worked out every stat of the copy is changed, and it is given a magic rank.
     */
    @Test
    fun `the panel takes neither stats nor magic labels from the battle copy`() =
        assertPlaysAsCapture(levelUpFightAtIdle(ref, assets, withSound = true)) { boot ->
            val copy = boot.sharedBattle.actor.bytes
            for (at in PANEL_STATS) copy[at] = (copy[at] + 3).toByte()
            copy[RANKS + ANIMA] = 1
        }

    /**
     * Plays [replay] to the end of its fight against the capture, calling [atStart] on the
     * level-up's first run.
     */
    private fun assertPlaysAsCapture(replay: AttackReplay, atStart: (Fe8Boot) -> Unit = {}) {
        val boot = replay.game
        val eirika = eirika(boot)

        val run = ref.run(CAPTURE)
        val oam = run.watch("oam")
        val palette = run.watch("pal")
        val io = run.watch("displayio")
        val hardware = boot.ui.env.hardware
        val m4a = checkNotNull(boot.m4a)
        val headers = SONGS.associateBy { m4a.songs.header(it) }

        val differences = ArrayList<String>()
        /* The song and count of every start, with the counts before the panel's negative. */
        val starts = ArrayList<Pair<Int, Int>>()
        val playing = IntArray(m4a.players.size)
        val clocks = IntArray(m4a.players.size)
        var steps = 0
        var count = 0
        var compared = 0
        val scrolls = ArrayList<Pair<Int, Int>>()
        val barColors = HashSet<List<Short>>()
        while (count < LAST_COUNT) {
            assertTrue(steps < STEP_LIMIT, "the level-up never ran (count $count)")
            replay.step()
            steps++
            val player = boot.battleAnim ?: continue
            if (count > 0) {
                count++
            } else if (
                player.animPool.slots.any { it.state != 0 && it.pScrStart == LEVEL_UP_LETTERS }
            ) {
                count = 1
            }
            m4a.players.forEachIndexed { i, effect ->
                // A start is a new song on the player, or its clock starting over.
                val again = effect.songHeader != playing[i] || effect.clock < clocks[i]
                val song = headers[effect.songHeader]
                if (again && song != null) starts += song to (if (count > 0) count else steps)
                playing[i] = effect.songHeader
                clocks[i] = effect.clock
            }
            if (count == 1) {
                atStart(boot)
                // The fanfare started before the count did: make its step relative to it.
                for (i in starts.indices) {
                    starts[i] = starts[i].first to starts[i].second - steps + 1
                }
            }
            val lag = when (count) {
                in 1..LAST_UNLAGGED -> 0
                in FIRST_AFTER_SHOW..LAST_OF_SHOW -> SHOW_LAG
                in FIRST_SET_UP..LAST_BEFORE_RESET -> SET_UP_LAG
                in FIRST_AFTER_RESET..LAST_COUNT -> RESET_LAG
                else -> continue
            }
            val frame = START + count + lag

            if (count !in CONSOLE_ONLY) {
                val ours = ownObjects(oamBytes(boot))
                val theirs = ownObjects(oam.step(frame))
                if (ours != theirs) {
                    differences += "count $count sprites: only ours ${ours - theirs.toSet()}, " +
                        "only captured ${theirs - ours.toSet()}"
                }
            }
            for (row in COMPARED_PALETTES) {
                for (i in row * 16 until row * 16 + 16) {
                    // The map's own colour there changes until the panel's texts load theirs.
                    if (i == MAP_COLOR && count < FIRST_TEXT) continue
                    // Bit 15 of a colour is not shown.
                    val want = palette.u16(frame, 2 * i) and 0x7FFF
                    val got = hardware.paletteRam[i].toInt() and 0x7FFF
                    if (want != got) differences += "count $count colour $i"
                }
            }
            // The registers show a step's writes from the next VBlank on; the teardown loses one
            // more frame, so its first count is left out.
            if (count != FIRST_AFTER_RESET) {
                if (hardware.lcd.dispcnt and 0xFF00 != io.u16(frame, 0) and 0xFF00) {
                    differences += "count $count DISPCNT"
                }
                for (bg in 0..3) {
                    if (hardware.lcd.bgCnt[bg] != io.u16(frame, BG0CNT + 2 * bg)) {
                        differences += "count $count BG$bg control"
                    }
                }
            }
            if (count in PANEL_STILL) {
                barColors += (HP_BAR_COLORS).map { hardware.paletteRam[it] }
            }
            if (count in SLIDE_IN) {
                val registers = ByteArray(IO_BYTES)
                hardware.hblank.active?.onHBlank(NAME_LINE, registers)
                val name = registers[BG2HOFS].toInt() and 0xFF
                hardware.hblank.active?.onHBlank(STAT_LINE, registers)
                scrolls += name to (registers[BG2HOFS].toInt() and 0xFF)
            }
            DUMPS[count]?.let { dump ->
                val vram = run.region(dump, "vram")
                val memory = if (dump == LETTERS_DUMP) LETTERS_MEMORY else PANEL_MEMORY
                for ((name, range) in memory) {
                    val wrong = range.count { hardware.vram[it] != vram[it] }
                    if (wrong != 0) differences += "count $count $dump: $wrong bytes of $name"
                }
                if (dump != LETTERS_DUMP) assertPanel(boot, run.frameRgb(dump), count)
            }
            compared++
            if (differences.size > 10) break
        }
        assertEquals(emptyList<String>(), differences.take(10), "differences from the capture")
        assertEquals(COMPARED, compared)
        // The HP bars stop pulsing while the panel is up.
        assertEquals(1, barColors.size, "colours the HP bars showed under the panel")
        assertEquals(SONG_STARTS, starts, "songs started (song, count)")
        // The name plate slides in two frames ahead of the stats below it.
        assertEquals(SLIDE_SCROLLS, scrolls, "BG2 scroll of the name plate and of the stats")

        replay.runToCombatEnd()
        assertNull(hardware.hblank.primary, "the panel's scanline handler stayed")
        assertEquals(
            listOf(2, 17, 9, 6, 4),
            listOf(LEVEL, MAX_HP, SKL, LCK, DEF).map { boot.units.bytes[eirika + it].toInt() },
            "level, max HP, Skl, Lck and Def after the fight",
        )
    }

    /** The panel's name plate and stats, which nothing of the map or the enemy shows through. */
    private fun assertPanel(boot: Fe8Boot, want: ByteArray, count: Int) {
        boot.render()
        var different = 0
        for ((columns, rows) in PANEL) {
            for (y in rows) {
                for (x in columns) {
                    val at = (y * FrameBuffer.GBA_WIDTH + x) * 3
                    val color = ((want[at].toInt() and 0xF8) shl 16) or
                        ((want[at + 1].toInt() and 0xF8) shl 8) or (want[at + 2].toInt() and 0xF8)
                    val got = boot.screen.pixels[y * boot.screen.width + x] and 0xF8F8F8
                    if (got != color) different++
                }
            }
        }
        assertEquals(0, different, "panel pixels at count $count")
    }

    private fun oamBytes(boot: Fe8Boot): ByteArray {
        val oam = boot.loop.oam.oam
        return ByteArray(oam.size * 2) { (oam[it / 2].toInt() shr (it % 2 * 8)).toByte() }
    }

    /**
     * The objects the level-up puts up, in order: the letters, the portrait, the stat arrows and
     * the platforms, which use tiles below the gauge's or the face's palette.
     */
    private fun ownObjects(oam: ByteArray): List<Triple<Int, Int, Int>> =
        (0 until 128).mapNotNull { i ->
            fun half(j: Int) = (oam[i * 8 + j * 2].toInt() and 0xFF) or
                ((oam[i * 8 + j * 2 + 1].toInt() and 0xFF) shl 8)
            val attr0 = half(0)
            val attr2 = half(2)
            val hidden = attr0 and 0x300 == 0x200 || attr0 and 0xFF in 160 until 192
            val own = attr2 and 0x3FF in OWN_TILES || attr2 ushr 12 == FACE_PALETTE
            Triple(attr0, half(1), attr2).takeIf { own && !hidden }
        }

    private companion object {
        const val STEP_LIMIT = 2000

        /** The capture's watch step at count 0. */
        const val START = 10075
        const val LAST_UNLAGGED = 75
        const val FIRST_AFTER_SHOW = 76
        const val LAST_OF_SHOW = 83
        const val SHOW_LAG = 8
        const val FIRST_SET_UP = 85
        const val LAST_BEFORE_RESET = 355
        const val FIRST_AFTER_RESET = 357
        const val SET_UP_LAG = 10
        const val RESET_LAG = 11
        const val LAST_COUNT = 369
        const val COMPARED = LAST_OF_SHOW + (LAST_BEFORE_RESET - FIRST_SET_UP + 1) +
            (LAST_COUNT - FIRST_AFTER_RESET + 1)
        const val FIRST_TEXT = 87

        /** The console shows the portrait twice on the frame it starts, during a lag. */
        val CONSOLE_ONLY = setOf(87)

        const val MAP_COLOR = 14

        /** BG rows of the text, the box and the map; OBJ rows of the arrows and the face. */
        val COMPARED_PALETTES = listOf(0, 1) + (6..15) + listOf(17, 18, 31)
        /** The HP bars' OBJ palette rows, and the counts on which the panel stands. */
        val HP_BAR_COLORS = 27 * 16 until 29 * 16
        val PANEL_STILL = 111..340

        const val BG0CNT = 8
        const val IO_BYTES = 0x60
        const val BG2HOFS = 0x18

        /** A scanline of the name plate and one of the stats. */
        const val NAME_LINE = 50
        const val STAT_LINE = 100
        val SLIDE_IN = 93..101
        val SLIDE_SCROLLS = listOf(
            126 to 144, 108 to 144, 90 to 126, 72 to 108, 54 to 90, 36 to 72, 18 to 54,
            0 to 36, 0 to 18,
        )

        val OWN_TILES = 0x40 until 0x180
        const val FACE_PALETTE = 15

        const val LETTERS_DUMP = "f09680"

        /** The counts of the dumps. */
        val DUMPS = mapOf(47 to LETTERS_DUMP, 157 to "f09800", 277 to "f09920")

        /**
         * Video memory the level-up owns. The letters dump is taken before the panel loads; the
         * burst's picture is where the panel's box comes to be. The box's tilemap has 15 rows:
         * what the console copies past them is below the screen.
         */
        val LETTERS_MEMORY = listOf(
            "BG1 tiles" to (0x2000 until 0x28C0),
            "BG1 map" to (0x6800 until 0x7800),
            "BG2 map" to (0x5000 until 0x6000),
            "letters" to (0x10800 until 0x11800),
        )
        val PANEL_MEMORY = listOf(
            "box and text tiles" to (0x2000 until 0x3800),
            "BG1 map" to (0x6800 until 0x6D40),
            "BG2 map" to (0x5000 until 0x6000),
            "face tiles" to (0x10000 until 0x11000),
            "arrow tiles" to (0x11400 until 0x12000),
            "platform tiles" to (0x12000 until 0x13000),
            "right HP bar" to (0x13600 until 0x13780),
        )

        val PANEL = listOf((14 until 138) to (50 until 60), (14 until 138) to (82 until 126))

        const val SONG_FANFARE = 0x5B
        const val SONG_LEVEL = 0x2CD
        const val SONG_STAT = 0x76
        val SONGS = listOf(SONG_FANFARE, SONG_LEVEL, SONG_STAT)

        /**
         * The fanfare's proc is in the capture 18 steps before the level-up's and plays its song
         * on its 16th run; the level rises once the box is in, then HP, Skl, Lck and Def, twenty
         * frames apart.
         */
        val SONG_STARTS = listOf(
            SONG_FANFARE to -2, SONG_LEVEL to 134, SONG_STAT to 155, SONG_STAT to 175,
            SONG_STAT to 195, SONG_STAT to 215,
        )

        const val LEVEL = 0x08
        const val MAX_HP = 0x12
        const val SKL = 0x15
        const val DEF = 0x17
        const val LCK = 0x19
    }
}
