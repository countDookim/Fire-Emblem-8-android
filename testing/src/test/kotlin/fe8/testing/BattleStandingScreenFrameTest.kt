package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.EkrBanimBg
import fe8.game.bm.EkrBattleMainLoop
import fe8.game.bm.MeleeBattleAnimationDispatcher
import gba.render.FrameBuffer
import gba.render.PackedCompositor
import gba.testkit.MgbaColorMath
import gba.testkit.ReferenceData
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * The full-screen battle screen through the real boot, against mGBA's own frames of
 * `ram_trace_prologue_attack_gfx` (Eirika attacks a soldier, animations on).
 *
 * The reference is `f01577`, the standing screen as the first attack starts: the darkened map,
 * the ground under both fighters, the soldier, the name and weapon boxes and the gauge. In it
 * Eirika's attack is already drawn, so on her side a pixel may instead match `f01497`, the end of
 * the entry, where she still waits. Two places are not compared: the tip of her sword where it
 * crosses the soldier's arm, and the river of the map behind, whose animation is at another point
 * of its cycle.
 */
class BattleStandingScreenFrameTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )

    private fun battleRunning(boot: Fe8Boot) =
        boot.engine.procs.any { it.script?.name == "sProcScr_Fe8MeleeBattleAnim" }

    /** The screen has opened and `ekrBattle` runs. */
    private fun fighting(boot: Fe8Boot) =
        boot.battleAnim?.currentMainUpdate == EkrBattleMainLoop.MainUpdate.IN_BATTLE

    @Test
    fun `the standing battle screen matches the capture`() {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        val replay = AttackReplay(ref, assets, "ram_trace_prologue_attack_gfx", END_FRAME)
        val boot = replay.game
        replay.runUntil { fighting(boot) }
        repeat(FRAMES_TO_SETTLE) { replay.step() }
        boot.render()

        val standing = replay.run.frameRgb("f01577")
        val entry = replay.run.frameRgb("f01497")
        assertMatches(boot.screen, standing, entry) { _, _ -> true }

        // The battle proc makes the anims anew; the fighters and the gauge stay.
        repeat(FRAMES_INTO_BATTLE) { replay.step() }
        boot.render()
        assertMatches(boot.screen, standing, entry) { x, y -> !isArrow(x, y) && !isPulsing(x, y) }

        replay.runUntil { !battleRunning(boot) }
        replay.runToCombatEnd()
    }

    /**
     * The opening and the closing, every tenth screen of `ram_trace_prologue_attack`.
     *
     * The frame the screen starts to fight is the game's f1496 and the frame it starts to close
     * f1989. The console loses f1483-1484, f1497 and f1995-1997 to loading graphics, which the
     * port does not, so the frames between are counted in steps.
     */
    @Test
    fun `the screen opens and closes as the capture does`() {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        val replay = AttackReplay(ref, assets, "ram_trace_prologue_attack", END_FRAME)
        val boot = replay.game
        replay.runUntil {
            boot.engine.find(boot.playerPhaseScript)?.scrCur == AttackReplay.IDLE_POSITION
        }
        // The windows blend, which mGBA rounds its own way.
        val screen = FrameBuffer()
        fun frameOf(boot: Fe8Boot): IntArray {
            boot.pack()
            PackedCompositor(boot.gpuFrame, boot.tileSheets, MgbaColorMath).render(screen)
            return screen.pixels.copyOf()
        }
        val opening = ArrayList<IntArray>()
        val nameRows = ArrayList<List<List<Short>>>()
        while (!fighting(boot)) {
            replay.step()
            opening += frameOf(boot)
            val text = boot.ui.env.hardware.mapBuffer(0)
            nameRows += List(NAME_ROWS) { row -> List(30) { text[row * 32 + it] } }
        }
        assertSlidesDown(nameRows.takeLast(NAME_SLIDE_STEPS))
        val differences = ArrayList<String>()
        fun compare(frame: Int, got: IntArray) {
            val want = replay.run.frameRgb("f%05d".format(frame))
            var different = 0
            for (y in 0 until FrameBuffer.GBA_HEIGHT) {
                for (x in 0 until FrameBuffer.GBA_WIDTH) {
                    if (isRiver(x, y) || isOtherUnit(x, y)) continue
                    val at = y * FrameBuffer.GBA_WIDTH + x
                    if (got[at] and 0xF8F8F8 != colorAt(want, x, y)) different++
                }
            }
            if (different != 0) differences += "f$frame: $different pixels"
        }
        for ((frame, back) in OPENING_FRAMES) compare(frame, opening[opening.lastIndex - back])

        replay.runUntil {
            boot.battleAnim?.currentMainUpdate == EkrBattleMainLoop.MainUpdate.ENTRY_OR_ENDING
        }
        var steps = 0
        for ((frame, after) in CLOSING_FRAMES) {
            while (steps < after) {
                replay.step()
                steps++
            }
            compare(frame, frameOf(boot))
        }
        assertEquals(emptyList<String>(), differences, "differences from the capture")
        replay.runToCombatEnd()
        assertFalse(boot.mu.muExists(), "the actor stayed a moving unit")
    }

    /**
     * The name boxes come in from above: at every step of [slide] the rows on screen are the last
     * rows of the boxes where they settle (`Spec: src/banim-ekrdispup.c`, `ekrDispUPMain`).
     */
    private fun assertSlidesDown(slide: List<List<List<Short>>>) {
        val settled = slide.last()
        val heights = LinkedHashSet<Int>()
        for (rows in slide) {
            val height = rows.indexOfLast { row -> row.any { it != BLANK_PANEL } } + 1
            assertEquals(settled.takeLast(height), rows.take(height), "$height rows of the boxes")
            heights += height
        }
        assertEquals((1..NAME_ROWS).toSet(), heights, "heights the boxes showed at")
    }

    @Test
    fun `the unit colour background setting puts a picture behind the same furniture`() {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        val replay = AttackReplay(ref, assets, "ram_trace_prologue_attack_gfx", END_FRAME)
        val boot = replay.game
        replay.runUntil {
            boot.engine.find(boot.playerPhaseScript)?.scrCur == AttackReplay.IDLE_POSITION
        }
        boot.control.playSt.animationType =
            MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_ON_UNIQUE_BG
        replay.runUntil { fighting(boot) }
        repeat(FRAMES_TO_SETTLE) { replay.step() }
        boot.render()

        val standing = replay.run.frameRgb("f01577")
        val entry = replay.run.frameRgb("f01497")
        // The gauge and boxes below the platforms are the same; the map above them is not there.
        assertMatches(boot.screen, standing, entry) { _, y -> y >= PANELS_TOP }
        var changed = 0
        for (y in SKY_ROWS) {
            for (x in 0 until FrameBuffer.GBA_WIDTH) {
                val got = boot.screen.pixels[y * boot.screen.width + x] and 0xF8F8F8
                if (got != colorAt(standing, x, y)) changed++
            }
        }
        val sky = SKY_ROWS.count() * FrameBuffer.GBA_WIDTH
        assertTrue(changed > sky * 9 / 10, "only $changed of $sky pixels left the map")

        // Likewise the first frame after it shows the map and its units as the next one does.
        replay.runUntil { !battleRunning(boot) }
        val closing = frameOf(boot)
        replay.step()
        assertSame(closing, frameOf(boot), "the first frame after the battle") { x, y ->
            x >= MAP_WATER_END_X || y >= MAP_WATER_END_Y
        }
    }

    @Test
    fun `the unit colour background is the picture of the target's terrain`() {
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
        val rom = RomView.ofRom(File(assets, "baserom.gba").readBytes())
        val plains = rom.u8(TERRAIN_BACKGROUND + TERRAIN_PLAINS)
        val house = rom.u8(TERRAIN_BACKGROUND + TERRAIN_HOUSE)
        // Two different pictures, the house one past the 0x31 entries once assumed.
        assertEquals(59, house)
        assertNotEquals(plains, house)

        for ((terrain, value) in listOf(TERRAIN_PLAINS to plains, TERRAIN_HOUSE to house)) {
            assertBackgroundLoaded(rom, terrain, value)
        }
    }

    /** Starts the Prologue attack with the enemies on [terrain] and checks picture [value]. */
    private fun assertBackgroundLoaded(rom: RomView, terrain: Int, value: Int) {
        val replay = AttackReplay(ref, assets, "ram_trace_prologue_attack_gfx", END_FRAME)
        val boot = replay.game
        replay.runUntil {
            boot.engine.find(boot.playerPhaseScript)?.scrCur == AttackReplay.IDLE_POSITION
        }
        boot.control.playSt.animationType =
            MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_ON_UNIQUE_BG
        // Only tiles under enemies change, which the attacker's path never crosses.
        for (id in FIRST_ENEMY until LAST_ENEMY) {
            if (!boot.units.isValid(id)) continue
            boot.battleBmMap.terrain[boot.units.yPos(id), boot.units.xPos(id)] = terrain
        }
        replay.runUntil { fighting(boot) }

        val entry = EkrBanimBg.BATTLE_BG_DATA_TABLE_ADDR + (value - 1) * 12
        val hardware = boot.ui.env.hardware
        val unpacked = ByteArray(0x8000)

        val tileBytes = rom.decompressInto(rom.u32(entry), unpacked, 0)
        val tilesAt = EkrBanimBg.BG_IMG_DST_ADDR - 0x06000000
        assertArrayEquals(
            unpacked.copyOf(tileBytes),
            hardware.vram.copyOfRange(tilesAt, tilesAt + tileBytes),
            "BG3 tiles of terrain $terrain",
        )

        val paletteBytes = rom.decompressInto(rom.u32(entry + 8), unpacked, 0)
        val first = EkrBanimBg.BG_PAL_START_ROW * 16
        val colors = minOf(paletteBytes / 2, 16 * 16 - first)
        val want = ShortArray(colors) {
            val low = unpacked[it * 2].toInt() and 0xFF
            (low or ((unpacked[it * 2 + 1].toInt() and 0xFF) shl 8)).toShort()
        }
        assertArrayEquals(
            want,
            hardware.palette.copyOfRange(first, first + colors),
            "BG palettes of terrain $terrain",
        )
    }

    private fun frameOf(boot: Fe8Boot): IntArray {
        boot.render()
        return boot.screen.pixels.copyOf()
    }

    private fun assertSame(
        got: IntArray,
        want: IntArray,
        what: String,
        compared: (x: Int, y: Int) -> Boolean,
    ) {
        var different = 0
        for (y in 0 until FrameBuffer.GBA_HEIGHT) {
            for (x in 0 until FrameBuffer.GBA_WIDTH) {
                val at = y * FrameBuffer.GBA_WIDTH + x
                if (compared(x, y) && got[at] != want[at]) different++
            }
        }
        assertEquals(0, different, "pixels of $what differ")
    }

    private fun assertMatches(
        screen: FrameBuffer,
        standing: ByteArray,
        entry: ByteArray,
        compared: (x: Int, y: Int) -> Boolean,
    ) {
        val different = ArrayList<String>()
        for (y in 0 until FrameBuffer.GBA_HEIGHT) {
            for (x in 0 until FrameBuffer.GBA_WIDTH) {
                if (isRiver(x, y) || isSwordTip(x, y) || !compared(x, y)) continue
                val got = screen.pixels[y * screen.width + x] and 0xF8F8F8
                val rightFighter = x in RIGHT_FIGHTER_X && y in FIGHTER_Y
                if (got != colorAt(standing, x, y) &&
                    !(rightFighter && got == colorAt(entry, x, y))
                ) {
                    different += "($x,$y)"
                }
            }
        }
        assertEquals(emptyList<String>(), different.take(20), "${different.size} pixels differ")
    }

    /** The pixel of an mGBA `frame.rgb` at the GBA's 5 bits per channel. */
    private fun colorAt(rgb: ByteArray, x: Int, y: Int): Int {
        val at = (y * FrameBuffer.GBA_WIDTH + x) * 3
        return ((rgb[at].toInt() and 0xF8) shl 16) or ((rgb[at + 1].toInt() and 0xF8) shl 8) or
            (rgb[at + 2].toInt() and 0xF8)
    }

    /** The weapon triangle arrows of both sides, which the game clock animates. */
    private fun isArrow(x: Int, y: Int) = (x in 54 until 62 || x in 133 until 141) && y >= 121 &&
        y < 137

    /**
     * The HP bars and the one digit pixel sharing their palette, which pulse from the battle
     * proc on: [BattleFighterAnimTest] compares them at the captured point of the cycle.
     */
    private fun isPulsing(x: Int, y: Int) =
        (x in 30..180 && y in 147..151) || (x == 233 && y == 131)

    /**
     * The map sprites of the units not fighting and the top of the river, which the game clock
     * animates.
     */
    private fun isOtherUnit(x: Int, y: Int) = (x in 64 until 80 && y in 56 until 80) ||
        (x in 128 until 160 && y in 88 until 112) || (x in 160 until 176 && y in 120 until 140) ||
        (x < 64 && y in 16 until 26)

    private fun isSwordTip(x: Int, y: Int) = x in 101..106 && y in 82..84

    /** The two stretches of river, clear of the name box. */
    private fun isRiver(x: Int, y: Int) =
        (x < 58 && y in 26 until 48) || (x in 58 until 130 && y < 26) ||
            (x in 58 until 90 && y in 26 until 40)

    private companion object {
        const val END_FRAME = 2124
        /** Frames after `NewEkrBattle` until the platforms and boxes are in place. */
        const val FRAMES_TO_SETTLE = 3
        const val FRAMES_INTO_BATTLE = 12
        const val PANELS_TOP = 112

        /** The rows of the name boxes, their blank tile and the steps they slide in. */
        const val NAME_ROWS = 6
        const val BLANK_PANEL: Short = 0x80
        const val NAME_SLIDE_STEPS = 11

        /** Captured frames of the opening, and the steps each is before f1496. */
        val OPENING_FRAMES = listOf(1470 to 23, 1480 to 13, 1490 to 6)

        /** Captured frames of the closing, and the steps each is after f1989. */
        val CLOSING_FRAMES = listOf(1990 to 1, 2000 to 8, 2010 to 18, 2020 to 28)
        /** The corner of the map whose river water animates once the map is back. */
        const val MAP_WATER_END_X = 130
        const val MAP_WATER_END_Y = 48
        const val TERRAIN_PLAINS = 0x01
        const val TERRAIN_HOUSE = 0x05

        /** `gBanimBGLutDefault`, the table of battle tileset 0. */
        const val TERRAIN_BACKGROUND = 0x0880CD1B
        const val FIRST_ENEMY = 0x81
        const val LAST_ENEMY = 0xC0
        val SKY_ROWS = 32..47
        val RIGHT_FIGHTER_X = 96 until 208
        val FIGHTER_Y = 56 until 104
    }
}
