package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.BanimInit
import fe8.game.bm.EkrBattleMainLoop
import gba.testkit.ReferenceData
import gba.testkit.WatchTrace
import gbafe.anim.AnimPool
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

private const val RUN = "ram_trace_banim_far_attack"
private const val TERRAIN_RUINS = 0x25

/** The first frame of the capture on which the ranged fight's screen stands still. */
internal const val RANGED_FIRST_FRAME = 1569

/** How many frames this boot is ahead of the capture as that fight starts. */
internal const val RANGED_LEAD = 11

/** The replay of `ram_trace_banim_far_attack` at its first idle player phase. */
internal fun rangedFightAtIdle(ref: ReferenceData, assets: File, endFrame: Int): AttackReplay {
    assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
    assumeTrue(ProcArrayDump.romNames().isNotEmpty(), "decomp nm file")
    val replay = AttackReplay(
        ref, assets, RUN, endFrame,
        save = ref.run("sram_chapter2_boot").sram("s00001"),
    )
    val boot = replay.game
    replay.runUntil {
        boot.engine.find(boot.playerPhaseScript)?.scrCur == AttackReplay.IDLE_POSITION
    }
    // Resuming does not apply the save's map changes yet: the brigand stands on ruins.
    boot.battleBmMap.terrain[3, 12] = TERRAIN_RUINS
    return replay
}

/**
 * Ranged fights on the full-screen battle screen through the real boot, resumed from the chapter
 * 2 save of `ram_trace_banim_far_attack`, in which a pegasus knight throws a javelin two tiles at
 * a brigand. The other cases change the two units before the same inputs attack.
 *
 * Spec: `src/banim-efxbattle.c`, `src/banim-efxmagic-phywpn.c`, `src/banim-efxskill.c`,
 * `src/banim-ekrmain.c`.
 */
class BattleRangedFightTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )

    @Test
    fun `the javelin, the pan and the shaking platform match the capture`() {
        val replay = idle()
        val boot = replay.game
        replay.runUntil { replay.captureFrame == FIRST_FRAME - RANGED_LEAD - 1 }
        val run = replay.run
        val oam = run.watch("oam")
        val palette = run.watch("pal")
        val io = run.watch("displayio")
        val panDumps = panDumps()
        val hardware = boot.ui.env.hardware

        val differences = ArrayList<String>()
        var scroll1 = 0
        var scroll2 = 0
        var platformSprite = 0
        var weapon = 0
        var compared = 0
        var dumps = 0
        fun sheet() = hardware.vram.copyOfRange(RIGHT_SHEET, RIGHT_SHEET + SHEET_BYTES)
        var shown = sheet()
        val sheetFrames = ArrayList<Int>()
        for (frame in FIRST_FRAME..LAST_FRAME) {
            if (frame == LAG_FRAME) continue
            replay.step()
            val ours = visibleObjects(oamBytes(boot))
            val theirs = visibleObjects(oam.step(frame))
            if (ours != theirs) {
                differences += "f$frame objects only ours ${ours - theirs.toSet()}, " +
                    "only captured ${theirs - ours.toSet()}"
            }
            if (ours.any { it.tile == TERRAIN_TILE }) platformSprite++
            if (ours.any { it.tile in WEAPON_TILES }) weapon++
            val pictured = hardware.mapBuffer(1).any { it.toInt() != 0 }
            for (row in COMPARED_PALETTES) {
                // The impact picture's colours only matter while it is up.
                if (row == 1 && !pictured) continue
                for (i in row * 16 until row * 16 + 16) {
                    // Bit 15 of a colour is not shown.
                    val want = palette.u16(frame, 2 * i) and 0x7FFF
                    val got = hardware.paletteRam[i].toInt() and 0x7FFF
                    if (want != got) differences += "f$frame colour $i"
                }
            }
            val now = sheet()
            if (!now.contentEquals(shown)) sheetFrames += frame
            shown = now
            // The registers show a step's scrolls from the next VBlank on.
            if (compared > 0) {
                if (io.u16(frame, BG1HOFS) != scroll1) differences += "f$frame BG1 scroll"
                if (io.u16(frame, BG2HOFS) != scroll2) differences += "f$frame BG2 scroll"
            }
            scroll1 = hardware.lcd.bgHofs[1] and 0x1FF
            scroll2 = hardware.lcd.bgHofs[2] and 0x1FF
            panDumps[frame]?.let { dump ->
                // The platforms' tilemap after each step of the view's pan.
                val ewram = run.region(dump, "ewram")
                val map = hardware.mapBuffer(2)
                val wrong = (0 until 20 * 32).count { i ->
                    val at = BG2_MAP + 2 * i
                    val want = (ewram[at].toInt() and 0xFF) or (ewram[at + 1].toInt() shl 8)
                    want.toShort() != map[i]
                }
                if (wrong != 0) differences += "f$frame $dump: $wrong platform tiles"
                dumps++
            }
            compared++
            if (differences.size > 10) break
        }
        assertEquals(emptyList<String>(), differences.take(10), "differences from the capture")
        assertEquals(LAST_FRAME - FIRST_FRAME, compared)
        assertEquals(panDumps.size, dumps, "the pan's dumps")
        // The published run has no video memory; a local run of its script changes the thrower's
        // sheet on these frames, with the sprites that use it.
        assertEquals(SHEET_FRAMES, sheetFrames, "frames the thrower's sheet changed")
        assertTrue(weapon > 0, "no javelin was drawn")
        assertTrue(platformSprite > 0, "the struck side's platform never shook as a sprite")
        replay.runToCombatEnd()
    }

    @Test
    fun `a brigand answers with a hand axe that comes back`() {
        // The thrower's script address on each frame the axe is out, and coming back.
        val flying = ArrayList<Int>()
        var returning = 0
        var after: Int? = null
        var axeTiles = false
        val tiles = ByteArray(0x1000)
        rom().decompressInto(AXE_IMAGE, tiles, 0)
        val fight = fight(setUp = { boot -> arm(boot, BRIGAND, item = ITEM_HAND_AXE) }) { boot ->
            val player = checkNotNull(boot.battleAnim)
            val thrower = player.anims[0]?.pScrCurrent ?: return@fight
            val back = player.animPool.running(AXE_RETURN_LEFT)
            if (back || player.animPool.running(AXE_FAR_LEFT)) {
                flying += thrower
                if (back) returning++
            } else if (returning > 0 && after == null) {
                after = thrower
            }
            val vram = boot.ui.env.hardware.vram
            if (tiles.indices.all { vram[SPELL_TILES + it] == tiles[it] }) axeTiles = true
        }
        assertTrue(axeTiles, "the axe's tiles were never loaded")
        assertTrue(returning >= MIN_RETURN_FRAMES, "frames of the way back: $returning")
        // The script reaches its wait a few frames into the throw and stays on it.
        val held = flying.drop(THROW_FRAMES_BEFORE_WAIT).toSet()
        assertEquals(1, held.size, "the thrower moved on before the axe was back: $held")
        assertTrue(after !in held, "the thrower still waits with the axe in hand")
        assertTrue(fight.viewTurns >= 2, "the view panned ${fight.viewTurns} times")
    }

    @Test
    fun `an archer answers with an arrow`() {
        var arrow = 0
        fight(setUp = { arm(it, BRIGAND, CLASS_ARCHER, ITEM_IRON_BOW) }) { boot ->
            if (checkNotNull(boot.battleAnim).animPool.running(ARROW_FAR_LEFT)) arrow++
        }
        assertTrue(arrow > 0, "no arrow flew")
    }

    @Test
    fun `a mage's circle stands on his side of a ranged fight`() {
        var aside = 0
        val fight = fight(setUp = { arm(it, BRIGAND, CLASS_MAGE, ITEM_FIRE) }) { boot ->
            val hardware = boot.ui.env.hardware
            val shown = hardware.mapBuffer(1).any { it.toInt() != 0 }
            if (shown && hardware.lcd.bgHofs[1] == ASIDE_LEFT) aside++
        }
        assertTrue(aside > 0, "no picture stood on the left side")
        assertTrue(fight.viewTurns >= 2, "the view panned ${fight.viewTurns} times")
    }

    @Test
    fun `a Great Shield pans to its user and back before the javelin flies`() {
        // The left fighter's column on each frame until the javelin, and on the picture's frames.
        val columns = ArrayList<Int>()
        val pictured = ArrayList<Int>()
        var javelinSeen = false
        fight(setUp = { boot ->
            // The shield turns on the attacker's level% roll.
            boot.units.bytes[unitAt(boot, ATTACKER) + LEVEL] = 100
            arm(boot, BRIGAND, CLASS_GENERAL, ITEM_IRON_LANCE)
        }) { boot ->
            val player = checkNotNull(boot.battleAnim)
            if (player.animPool.running(JAVELIN_FROM_RIGHT)) javelinSeen = true
            val x = player.anims[0]?.xPosition ?: return@fight
            if (javelinSeen) return@fight
            columns += x
            val hardware = boot.ui.env.hardware
            val shown = hardware.mapBuffer(1).any { it.toInt() != 0 }
            if (shown && hardware.lcd.bgHofs[1] == ASIDE_LEFT) pictured += x
        }
        assertTrue(javelinSeen, "no javelin")
        val start = columns.first()
        assertTrue(pictured.isNotEmpty(), "the shield's picture was not moved to its user")
        assertEquals(setOf(start + VIEW_SPAN), pictured.toSet(), "the view under the picture")
        assertEquals(start, columns.last(), "the view as the javelin leaves")
    }

    @Test
    fun `a ranged blow that kills pans back for the experience bar`() {
        var firstX: Int? = null
        var lastX: Int? = null
        val fight = fight(setUp = { it.units.bytes[unitAt(it, BRIGAND) + CUR_HP] = 1 }) { boot ->
            val x = checkNotNull(boot.battleAnim).anims[0]?.xPosition ?: return@fight
            if (firstX == null) firstX = x
            lastX = x
        }
        assertEquals(0, fight.gauges[0], "HP of the brigand")
        assertEquals(2, fight.viewTurns, "pans")
        assertEquals(firstX, lastX, "the view ends on the side that gains experience")
    }

    @Test
    fun `a far away side starts off the screen`() {
        assumeTrue(File(assets, "baserom.gba").isFile, "ROM")
        val rom = rom()
        for (view in 0..1) {
            val init = BanimInit(
                rom, AnimPool(),
                BanimInit.Buffers({ 0 }, { 0 }, 0, 0, 0, 0, 0, 0, 0),
            )
            init.valid.fill(true)
            init.distanceType = BanimInit.EKR_DISTANCE_FARFAR
            init.initPosReal = view
            init.initMainAnims()
            val away = if (view == 0) listOf(2, 3) else listOf(0, 1)
            val off = (0..3).filter { init.anims[it]?.xPosition == 0x180 }
            assertEquals(away, off, "anims off the screen with the view on side $view")
        }
    }

    /** What a fight that ran to its end did: the gauges' HP and how often the view panned. */
    private class Fight(val gauges: IntArray, val viewTurns: Int)

    /**
     * Runs the attack with the units changed by [setUp] to the end of the combat, calling
     * [eachFrame] on every frame of the battle, and checks that the gauges end on the battle's HP.
     */
    private fun fight(setUp: (Fe8Boot) -> Unit, eachFrame: (Fe8Boot) -> Unit): Fight {
        val replay = idle()
        val boot = replay.game
        setUp(boot)
        fun inBattle() =
            boot.battleAnim?.currentMainUpdate == EkrBattleMainLoop.MainUpdate.IN_BATTLE
        replay.runUntil { inBattle() }
        val player = checkNotNull(boot.battleAnim)
        var frames = 0
        var x: Int? = null
        var moving = false
        var turns = 0
        var shaking = 0
        while (inBattle()) {
            replay.step()
            eachFrame(boot)
            // A pan moves the left fighter a long way; a shake only by a few dots.
            val now = player.anims[0]?.xPosition
            val step = if (now != null && x != null) now - x!! else 0
            shaking = if (step == 0) shaking + 1 else 0
            if (!moving && (step >= PAN_STEP || step <= -PAN_STEP)) {
                turns++
                moving = true
            } else if (shaking > PAN_REST) {
                moving = false
            }
            x = now
            assertTrue(++frames < FIGHT_LIMIT, "the fight did not end by itself")
        }
        val gauges = player.gaugeHp.copyOf()
        val battle = boot.sharedBattle
        assertEquals(battle.target.bytes[CUR_HP].toInt(), gauges[0], "gauge of the brigand")
        assertEquals(battle.actor.bytes[CUR_HP].toInt(), gauges[1], "gauge of the knight")
        replay.runToCombatEnd()
        return Fight(gauges, turns)
    }

    private fun idle(): AttackReplay = rangedFightAtIdle(ref, assets, LAST_FRAME)

    private fun rom() = RomView.ofRom(File(assets, "baserom.gba").readBytes())

    /** The dumps taken after each step of the pan redrew the platforms, by frame. */
    private fun panDumps(): Map<Int, String> =
        File(assets, "reference/out/$RUN/calls.txt").readLines()
            .map { it.split(" ") }
            .filter { line -> PAN_CALLS.any { line[0].startsWith(it) } }
            .filter { it[0].endsWith("_exit") }
            .associate { it[1].toInt() to it[0] }

    /** The offset of the unit standing on [tile]. */
    private fun unitAt(boot: Fe8Boot, tile: Pair<Int, Int>): Int =
        (1 until 0xC0).filter { boot.units.isValid(it) }
            .map { boot.units.unitOffset(it) }
            .single {
                boot.units.bytes[it + X].toInt() == tile.first &&
                    boot.units.bytes[it + Y].toInt() == tile.second
            }

    /** Gives the unit on [tile] a class and one [item]. */
    private fun arm(boot: Fe8Boot, tile: Pair<Int, Int>, classId: Int? = null, item: Int) {
        val unit = unitAt(boot, tile)
        val bytes = boot.units.bytes
        if (classId != null) {
            val address = CLASS_TABLE + (classId - 1) * CLASS_SIZE
            for (i in 0 until 4) bytes[unit + CLASS_PTR + i] = (address shr 8 * i).toByte()
            // Rank S in every weapon type.
            for (i in 0 until 8) bytes[unit + RANKS + i] = -5
        }
        bytes[unit + ITEMS] = item.toByte()
        bytes[unit + ITEMS + 1] = 40
        bytes.fill(0, unit + ITEMS + 2, unit + ITEMS + 10)
    }

    private fun AnimPool.running(script: Int): Boolean =
        slots.any { it.state != 0 && it.pScrStart == script }

    /** One object of OAM: its attributes, and the tile it draws from. */
    private data class Obj(val attr0: Int, val attr1: Int, val attr2: Int) {
        val tile: Int get() = attr2 and 0x3FF
    }

    private fun oamBytes(boot: Fe8Boot): ByteArray {
        val oam = boot.loop.oam.oam
        return ByteArray(oam.size * 2) { (oam[it / 2].toInt() shr (it % 2 * 8)).toByte() }
    }

    /** The objects on screen, but the weapon triangle arrows, which the game clock moves. */
    private fun visibleObjects(oam: ByteArray): List<Obj> = (0 until 128).mapNotNull { i ->
        fun half(j: Int) = (oam[i * 8 + j * 2].toInt() and 0xFF) or
            ((oam[i * 8 + j * 2 + 1].toInt() and 0xFF) shl 8)
        val attr0 = half(0)
        val y = attr0 and 0xFF
        val hidden = attr0 and 0x300 == 0x200 || y in 160 until 192
        Obj(attr0, half(1), half(2)).takeUnless { hidden || it.tile in ARROW_TILES }
    }

    private fun WatchTrace.u16(frame: Int, offset: Int): Int = u16(step = frame, offset = offset)

    private companion object {

        /** From the first frame the battle screen stands still to the start of its closing. */
        const val FIRST_FRAME = RANGED_FIRST_FRAME
        const val LAST_FRAME = 1832

        /** The right side's sheet in video memory, and the frames it changes. */
        const val RIGHT_SHEET = 0x16000
        const val SHEET_BYTES = 0x2000
        val SHEET_FRAMES = listOf(1612, 1673)

        /** The frame the console spent unpacking a fighter's sheet. */
        const val LAG_FRAME = 1672


        val PAN_CALLS = listOf("call_sub_80534E4_", "call_sub_8053514_", "call_sub_8053584_")

        /** BG palettes 1, 4 and 5; OBJ palettes 2, 3, 7 and 9. */
        val COMPARED_PALETTES = listOf(1, 4, 5, 18, 19, 23, 25)

        /** `gBG2TilemapBuffer` in EWRAM, and the BG1 and BG2 horizontal scrolls in IO. */
        const val BG2_MAP = 0x23CA8
        const val BG1HOFS = 0x14
        const val BG2HOFS = 0x18

        val ARROW_TILES = 0x1CA..0x1CD
        val WEAPON_TILES = 0x40 until 0xC0
        const val TERRAIN_TILE = 0xC0
        const val SPELL_TILES = 0x10800

        const val AXE_IMAGE = 0x085D9C5C
        const val AXE_FAR_LEFT = 0x085DA758
        const val AXE_RETURN_LEFT = 0x085DA778
        const val JAVELIN_FROM_RIGHT = 0x085DC6F8
        const val THROW_FRAMES_BEFORE_WAIT = 5

        /** How far the view of a two-tile fight pans. */
        const val VIEW_SPAN = 0x20
        const val ARROW_FAR_LEFT = 0x085DA8F0
        const val ASIDE_LEFT = 0x18
        const val MIN_RETURN_FRAMES = 10

        const val PAN_STEP = 3
        const val PAN_REST = 3

        /** The map tiles of the two fighters once the knight has moved, and before. */
        val ATTACKER = 6 to 3
        val BRIGAND = 12 to 3

        const val LEVEL = 0x08
        const val X = 0x10
        const val Y = 0x11
        const val CUR_HP = 0x13
        const val CLASS_PTR = 0x04
        const val ITEMS = 0x1E
        const val RANKS = 0x28
        const val CLASS_TABLE = 0x08807164
        const val CLASS_SIZE = 0x54

        const val CLASS_GENERAL = 0x0B
        const val CLASS_ARCHER = 0x19
        const val CLASS_MAGE = 0x25
        const val ITEM_IRON_LANCE = 0x14
        const val ITEM_HAND_AXE = 0x28
        const val ITEM_IRON_BOW = 0x2D
        const val ITEM_FIRE = 0x38

        const val FIGHT_LIMIT = 1800
    }
}
