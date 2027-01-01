package fe8.testing

import fe8.data.CursorCorner
import fe8.data.CursorPicture
import fe8.data.MapCursorArt
import fe8.data.loader.RomMapCursorArtLoader
import fe8.domain.Faction
import fe8.domain.UnitStatus
import fe8.domain.map.HoverChange
import fe8.domain.map.MapCursorState
import fe8.domain.map.MapUnit
import fe8.domain.map.SelectionPolicy
import fe8.domain.map.TileOccupants
import fe8.domain.map.UnitHover
import fe8.domain.map.UnitSlots
import fe8.domain.map.VanillaSelectionPolicy
import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.BmSt
import fe8.game.bm.MuProc
import fe8.game.bm.UnitTable
import fe8.ui.backend.SpriteCursorCanvas
import fe8.ui.map.CursorAnimation
import fe8.ui.map.CursorCanvas
import fe8.ui.map.CursorStyle
import fe8.ui.map.CursorTint
import fe8.ui.map.MapCursorSprite
import fe8.ui.map.VanillaCursorAnimation
import gba.core.sram.SaveStorage
import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.render.OamBuffer
import gbafe.render.SpriteLayers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Rules for the cursor on the battle map: which unit wakes under it ([UnitHover]), which picture
 * it shows and where ([MapCursorSprite]), and mod rules for both driving the booted game. Vanilla
 * parity against mGBA is in `UnitHoverDifferentialTest` and `MapCursorDifferentialTest`.
 */
class MapCursorViewRulesTest {
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )

    private data class Unit(
        override var faction: Faction = Faction.BLUE,
        override var hasActed: Boolean = false,
        override var hasMoved: Boolean = false,
        override var isAbsent: Boolean = false,
        override var status: UnitStatus = UnitStatus.NONE,
        override var isCommandable: Boolean = true,
        override var isEgg: Boolean = false,
        override var canBeRepositioned: Boolean = true,
        override var isInBallista: Boolean = false,
        override var avoidsTraps: Boolean = false,
    ) : MapUnit

    /** Units by tile; slot 9 stands on a tile but no unit fills it. */
    private class Board {
        /** Roster slots on the tiles of row 1, by column. */
        val tiles = intArrayOf(0, 1, 2, 9, 0, 0, 0)
        val units = mutableMapOf(1 to Unit(), 2 to Unit())
        val cursor = MapCursorState()
        val hover = UnitHover(
            TileOccupants { x, y -> if (y == 1 && x in tiles.indices) tiles[x] else 0 },
            UnitSlots { units[it] },
        )

        /** One frame with the cursor on ([x], [y]), as a cursor update leaves it. */
        fun frame(
            x: Int,
            y: Int = 1,
            policy: SelectionPolicy = VanillaSelectionPolicy,
        ): HoverChange {
            cursor.previousTileX = cursor.tileX
            cursor.previousTileY = cursor.tileY
            cursor.tileX = x
            cursor.tileY = y
            return hover.update(cursor, policy)
        }
    }

    private fun wakes(unit: MapUnit) = VanillaSelectionPolicy.wakesUnderCursor(unit)

    @Test
    fun `only the player's units that can still act wake under the cursor`() {
        assertTrue(wakes(Unit()))
        assertTrue(wakes(Unit(status = UnitStatus.POISON)))
        // The original does not ask whether the unit ever takes orders.
        assertTrue(wakes(Unit(isCommandable = false)))
        assertTrue(!wakes(Unit(faction = Faction.RED)))
        assertTrue(!wakes(Unit(faction = Faction.GREEN)))
        assertTrue(!wakes(Unit(hasActed = true)))
        assertTrue(!wakes(Unit(status = UnitStatus.SLEEP)))
        assertTrue(!wakes(Unit(status = UnitStatus.BERSERK)))
    }

    @Test
    fun `a unit wakes on the fifth frame, once, and rests when the cursor leaves`() {
        val board = Board()
        // The frame the cursor arrives does not count.
        assertEquals(HoverChange.NONE, board.frame(1))
        repeat(4) { assertEquals(HoverChange.NONE, board.frame(1)) }
        assertEquals(HoverChange.WAKE, board.frame(1))
        assertEquals(1, board.hover.unitId)
        repeat(20) { assertEquals(HoverChange.NONE, board.frame(1)) }
        assertEquals(HoverChange.REST, board.frame(5))
        assertEquals(1, board.hover.unitId)
        assertEquals(0, board.hover.restingFrames)
        assertEquals(HoverChange.NONE, board.frame(5))
    }

    @Test
    fun `the count starts over on every tile, and any unit left behind rests`() {
        val board = Board()
        repeat(3) { board.frame(1) }
        // On to the next unit: the first one rests though it never woke.
        assertEquals(HoverChange.REST, board.frame(2))
        assertEquals(1, board.hover.unitId)
        repeat(4) { assertEquals(HoverChange.NONE, board.frame(2)) }
        assertEquals(HoverChange.WAKE, board.frame(2))
        assertEquals(2, board.hover.unitId)

        // An empty tile, a slot without a unit and a tile off the map have nobody to rest.
        board.frame(5)
        assertEquals(HoverChange.NONE, board.frame(6))
        board.frame(3)
        assertEquals(HoverChange.NONE, board.frame(5))
        board.cursor.tileX = -1
        assertEquals(HoverChange.NONE, board.frame(5))

        board.frame(1)
        board.hover.reset()
        assertEquals(0, board.hover.restingFrames)
    }

    @Test
    fun `the fifth frame arriving with a move wakes the new unit and rests nobody`() {
        val board = Board()
        board.frame(1)
        board.hover.restingFrames = 4
        assertEquals(HoverChange.WAKE, board.frame(2))
        assertEquals(2, board.hover.unitId)
        assertEquals(5, board.hover.restingFrames)
    }

    private val wide = picture(7)
    private val frames = List(16) { picture(it % 3) }
    private val art = MapCursorArt(frames, wide)

    private fun picture(inset: Int) = CursorPicture(listOf(CursorCorner(inset, inset)))

    private class Drawn : CursorCanvas {
        var picture: CursorPicture? = null
        var x = 0
        var y = 0
        var tint: CursorTint? = null

        override fun draw(
            picture: CursorPicture,
            screenX: Int,
            screenY: Int,
            tint: CursorTint,
        ) {
            this.picture = picture
            x = screenX
            y = screenY
            this.tint = tint
        }
    }

    @Test
    fun `each style has its picture and tint, and the pulse moves every other frame`() {
        var clock = 0
        val drawn = Drawn()
        val cursor = MapCursorSprite(lazy { art }, BmSt(), { clock }, drawn)
        for (frame in 0 until 40) {
            clock = frame
            cursor.show(0, 0, CursorStyle.BROWSE)
            assertSame(frames[(frame / 2) % 16], drawn.picture, "frame $frame")
            assertEquals(CursorTint.NORMAL, drawn.tint)
        }
        clock = 21
        cursor.show(0, 0, CursorStyle.OVER_UNIT)
        assertSame(wide, drawn.picture)
        assertEquals(CursorTint.NORMAL, drawn.tint)
        cursor.show(0, 0, CursorStyle.TARGET)
        assertSame(frames[10], drawn.picture)
        assertEquals(CursorTint.TARGET, drawn.tint)
        cursor.show(0, 0, CursorStyle.TARGET_HELD)
        assertSame(frames[0], drawn.picture)
        assertEquals(CursorTint.TARGET, drawn.tint)
    }

    @Test
    fun `the cursor is placed by the camera and only a target cursor glides`() {
        var clock = 10
        val drawn = Drawn()
        val camera = BmSt().also {
            it.cameraX = 16
            it.cameraY = 8
        }
        val cursor = MapCursorSprite(lazy { art }, camera, { clock }, drawn)
        cursor.show(48, 32, CursorStyle.TARGET)
        assertEquals(32 to 24, drawn.x to drawn.y)
        clock++
        cursor.show(80, 64, CursorStyle.TARGET)
        assertEquals(48 to 40, drawn.x to drawn.y)
        // A frame was missed: no glide.
        clock += 2
        cursor.show(96, 80, CursorStyle.TARGET)
        assertEquals(80 to 72, drawn.x to drawn.y)
        clock++
        cursor.show(48, 32, CursorStyle.BROWSE)
        assertEquals(32 to 24, drawn.x to drawn.y)
    }

    @Test
    fun `every cursor picture is drawn with the ROM's own sprite entries`() {
        val romFile = File(assets, "baserom.gba")
        assumeTrue(romFile.isFile, "baserom.gba not present")
        val rom = RomView.ofRom(romFile.readBytes())
        val art = RomMapCursorArtLoader.load(rom.wholeRomBytes())
        assertEquals(16, art.pulse.size)
        val sprites = SpriteLayers()
        val canvas = SpriteCursorCanvas(sprites)
        fun check(picture: CursorPicture, address: Int) {
            sprites.clear()
            canvas.draw(picture, 0, 0, CursorTint.NORMAL)
            var data: ShortArray? = null
            sprites.pushLayerObjects(4) { data = it.obj?.data }
            val want = rom.objN(address).data
            assertEquals(want.toList(), data?.toList(), "sprite at ${address.toString(16)}")
        }
        art.pulse.forEachIndexed { i, picture -> check(picture, rom.u32(PULSE_TABLE + 4 * i)) }
        check(art.overUnit, OVER_UNIT_SPRITE)
    }

    private class Image(private val image: ByteArray) : SaveStorage {
        override fun load(dest: ByteArray): Boolean {
            image.copyInto(dest)
            return true
        }

        override fun store(src: ByteArray) {}
    }

    /** The booted game at the idle player phase of the resumed Prologue. */
    private fun game(held: () -> Int = { 0 }): Fe8Boot {
        val ref = ReferenceData.fromEnvironment()
        assumeTrue(ref.available && File(assets, "baserom.gba").isFile, "reference data / ROM")
        var frame = 0
        var playing = false
        val boot = Fe8Boot(
            RomView.ofRom(File(assets, "baserom.gba").readBytes()),
            { if (playing) held() else if (frame % 20 in 5..8) KEY_A else 0 },
            RngService(),
            saveStorage = Image(ref.run("ram_trace_prologue_resume").sram("s01001")),
        )
        while (boot.engine.find(boot.playerPhaseScript)?.scrCur != IDLE_POSITION) {
            boot.frame()
            check(++frame < 3000) { "the boot never reached the idle player phase" }
        }
        playing = true
        return boot
    }

    private fun Fe8Boot.hasFigure(id: Int): Boolean {
        val address = UnitTable.BLUE_ADDRESS + units.unitOffset(id)
        return engine.procs.any { (it.state as? MuProc)?.unitAddress == address }
    }

    /** Puts the cursor on unit [id] and lets it rest there. */
    private fun Fe8Boot.restOn(id: Int) {
        loop.bmSt.placeCursor(units.xPos(id), units.yPos(id))
        repeat(12) { frame() }
    }

    /** A mod whose enemies, not the player's units, stir under the cursor. */
    private object EnemiesStir : SelectionPolicy by VanillaSelectionPolicy {
        override fun wakesUnderCursor(unit: MapUnit): Boolean = unit.faction == Faction.RED
    }

    @Test
    fun `a mod's selection rules decide which unit wakes in the booted game`() {
        val vanilla = game()
        vanilla.restOn(ENEMY)
        assertTrue(!vanilla.hasFigure(ENEMY))
        vanilla.restOn(PLAYER)
        assertTrue(vanilla.hasFigure(PLAYER))

        val modded = game()
        modded.cursorScheme.selection = EnemiesStir
        modded.restOn(PLAYER)
        assertTrue(!modded.hasFigure(PLAYER))
        modded.restOn(ENEMY)
        assertTrue(modded.hasFigure(ENEMY))
    }

    @Test
    fun `a mod's animation changes the cursor of the booted game`() {
        val boot = game()
        val shown = mutableListOf<CursorStyle>()
        val mine = CursorPicture(listOf(CursorCorner(MARK_X, MARK_Y)))
        boot.cursorScheme.animation = CursorAnimation { art, style, frame ->
            shown += style
            if (style == CursorStyle.BROWSE) {
                mine
            } else {
                VanillaCursorAnimation.picture(art, style, frame)
            }
        }
        fun marked(): Boolean {
            val tileX = boot.loop.bmSt.playerCursorDisplayX - boot.loop.bmSt.cameraX
            val tileY = boot.loop.bmSt.playerCursorDisplayY - boot.loop.bmSt.cameraY
            val oam = boot.loop.oam.oam
            return (0 until OamBuffer.OBJ_COUNT).any { i ->
                (oam[i * 4].toInt() and 0xFF) == tileY + MARK_Y &&
                    (oam[i * 4 + 1].toInt() and 0x1FF) == tileX + MARK_X
            }
        }
        boot.frame()
        boot.frame()
        assertEquals(CursorStyle.BROWSE, shown.last())
        assertTrue(marked(), "the mod's picture is in OAM")

        // Over a unit that wakes, the game asks for the other style.
        boot.loop.bmSt.placeCursor(boot.units.xPos(PLAYER), boot.units.yPos(PLAYER))
        boot.frame()
        boot.frame()
        assertEquals(CursorStyle.OVER_UNIT, shown.last())
    }

    /** Presses [key] for one frame and lets the game react to it. */
    private fun Fe8Boot.press(key: Int, hold: (Int) -> kotlin.Unit) {
        hold(key)
        frame()
        hold(0)
        repeat(12) { frame() }
    }

    @Test
    fun `the range display browses and a unit wakes anew after its selection is cancelled`() {
        var held = 0
        val boot = game { held }
        val shown = mutableListOf<CursorStyle>()
        boot.cursorScheme.animation = CursorAnimation { art, style, frame ->
            shown += style
            VanillaCursorAnimation.picture(art, style, frame)
        }
        boot.restOn(PLAYER)
        assertEquals(CursorStyle.OVER_UNIT, shown.last())

        boot.press(KEY_A) { held = it }
        shown.clear()
        boot.frame()
        assertEquals(listOf(CursorStyle.BROWSE), shown, "on the range, even over the unit")

        // Back at the idle player phase the count starts over, so the unit wakes once more.
        boot.press(KEY_B) { held = it }
        assertTrue(boot.hasFigure(PLAYER))
        shown.clear()
        boot.frame()
        assertEquals(listOf(CursorStyle.OVER_UNIT), shown)
    }

    @Test
    @Tag("serial")
    fun `the hover and the cursor allocate nothing in steady state`() {
        if (!AllocationMeter.supported) return
        val board = Board()
        val sprites = SpriteLayers()
        var clock = 0
        val cursor = MapCursorSprite(
            lazy { art }, BmSt(), { clock }, SpriteCursorCanvas(sprites),
        )
        val styles = CursorStyle.entries.toTypedArray()
        var sink = 0
        val bytes = AllocationMeter.measureMin(warmup = 200, iterations = 100) {
            repeat(64) {
                clock++
                sink += board.frame(1 + (clock / 8) % 3).ordinal
                sprites.clear()
                cursor.show(16, 16, styles[clock % styles.size])
            }
        }
        assertTrue(sink > 0)
        assertEquals(0L, bytes)
    }

    private companion object {
        /** The idle command of the player phase script. */
        const val IDLE_POSITION = 16

        /** A player unit and the first enemy of the Prologue. */
        const val PLAYER = 1
        const val ENEMY = 0x81

        const val KEY_A = 1
        const val KEY_B = 2

        const val MARK_X = 3
        const val MARK_Y = 5

        /** `sMapCursorSpriteLut` and `sSprite_MapCursorStretched`. */
        const val PULSE_TABLE = 0x0859A4C0
        const val OVER_UNIT_SPRITE = 0x0859A4A6
    }
}
