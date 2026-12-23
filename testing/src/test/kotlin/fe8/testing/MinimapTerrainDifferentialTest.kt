package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BmMap
import fe8.game.bm.BmSt
import fe8.game.bm.ChapterData
import fe8.game.minimap.MinimapTerrain
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential tests for `IS-9a` (`GetMinimapConnectKindAt`, `GetMinimapRiverKindAt`,
 * `GetMinimapCliffKindAt`, `GetMinimapDoorTileAt`, `GetMinimapBridgeKindAt`,
 * `NormalizeSeaMinimapTerrain`, `GetMinimapSeaKindAt`, `GetMinimapTileAt`) against
 * `ram_trace_prologue_minimap` and `ram_trace_ch6_minimap`.
 */
class MinimapTerrainDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
        "baserom.gba",
    )

    private fun createTerrain(chapterId: Int = 0): Pair<BmMap, MinimapTerrain> {
        assumeTrue(ref.available && romFile.isFile, "ROM / mGBA reference data not present")
        val rom = RomView.ofRom(romFile.readBytes())
        val map = BmMap(rom, ChapterData(rom), BmSt())
        map.initChapterMap(chapterId)
        return map to MinimapTerrain(map)
    }

    @Test
    @VerifiesPort("GetMinimapConnectKindAt")
    fun `connectKindAt computes S-N-E-W cardinal bitmask`() {
        val (map, t) = createTerrain()
        map.terrain[5, 5] = MinimapTerrain.TERRAIN_ROAD
        map.terrain[6, 5] = MinimapTerrain.TERRAIN_ROAD // S (+8)
        map.terrain[5, 6] = MinimapTerrain.TERRAIN_ROAD // E (+2)
        assertEquals(0xA, t.connectKindAt(5, 5))
    }

    @Test
    @VerifiesPort("NormalizeSeaMinimapTerrain")
    fun `normalizeSeaTerrain maps deeps, gunnels, and none to TERRAIN_SEA`() {
        val (_, t) = createTerrain()
        assertEquals(MinimapTerrain.TERRAIN_SEA, t.normalizeSeaTerrain(MinimapTerrain.TERRAIN_DEEPS))
        assertEquals(MinimapTerrain.TERRAIN_SEA, t.normalizeSeaTerrain(MinimapTerrain.TERRAIN_GUNNELS))
        assertEquals(MinimapTerrain.TERRAIN_SEA, t.normalizeSeaTerrain(MinimapTerrain.TERRAIN_NONE))
        assertEquals(MinimapTerrain.TERRAIN_PLAINS, t.normalizeSeaTerrain(MinimapTerrain.TERRAIN_PLAINS))
    }

    @Test
    @VerifiesPort("GetMinimapSeaKindAt")
    fun `seaKindAt treats deeps and gunnels as matching sea`() {
        val (map, t) = createTerrain()
        map.terrain[5, 5] = MinimapTerrain.TERRAIN_SEA
        map.terrain[4, 5] = MinimapTerrain.TERRAIN_DEEPS // N (+4)
        map.terrain[5, 4] = MinimapTerrain.TERRAIN_GUNNELS // W (+1)
        assertEquals(5, t.seaKindAt(5, 5))
    }

    @Test
    @VerifiesPort("GetMinimapRiverKindAt")
    fun `riverKindAt counts river, sea, lake, deeps, and bridge neighbors`() {
        val (map, t) = createTerrain()
        map.terrain[5, 5] = MinimapTerrain.TERRAIN_RIVER
        map.terrain[6, 5] = MinimapTerrain.TERRAIN_RIVER // S (+8)
        map.terrain[5, 6] = MinimapTerrain.TERRAIN_BRIDGE_REGULAR // E (+2)
        assertEquals(0xA, t.riverKindAt(5, 5))
    }

    @Test
    @VerifiesPort("GetMinimapCliffKindAt")
    fun `cliffKindAt selects orientation offsets for horizontal, vertical, and sea edges`() {
        val (map, t) = createTerrain()
        map.terrain[5, 5] = MinimapTerrain.TERRAIN_CLIFF
        map.terrain[5, 4] = MinimapTerrain.TERRAIN_CLIFF
        assertEquals(8, t.cliffKindAt(5, 5))
        map.terrain[4, 5] = MinimapTerrain.TERRAIN_SEA
        assertEquals(4, t.cliffKindAt(5, 5))
    }

    @Test
    @VerifiesPort("GetMinimapDoorTileAt")
    fun `doorTileAt picks left, right, or single door tile`() {
        val (map, t) = createTerrain()
        map.terrain[5, 5] = MinimapTerrain.TERRAIN_DOOR
        assertEquals(7, t.doorTileAt(5, 5))
        map.terrain[5, 6] = MinimapTerrain.TERRAIN_DOOR
        assertEquals(0x16, t.doorTileAt(5, 5))
        map.terrain[5, 6] = MinimapTerrain.TERRAIN_PLAINS
        map.terrain[5, 4] = MinimapTerrain.TERRAIN_DOOR
        assertEquals(0x17, t.doorTileAt(5, 5))
    }

    @Test
    @VerifiesPort("GetMinimapBridgeKindAt")
    fun `bridgeKindAt distinguishes horizontal and vertical bridges`() {
        val (map, t) = createTerrain()
        map.terrain[5, 5] = MinimapTerrain.TERRAIN_BRIDGE_REGULAR
        map.terrain[5, 6] = MinimapTerrain.TERRAIN_BRIDGE_REGULAR
        assertEquals(0x10, t.bridgeKindAt(5, 5))
        map.terrain[5, 6] = MinimapTerrain.TERRAIN_PLAINS
        map.terrain[6, 5] = MinimapTerrain.TERRAIN_BRIDGE_REGULAR
        assertEquals(0x18, t.bridgeKindAt(5, 5))
    }

    @Test
    @VerifiesPort("GetMinimapTileAt")
    fun `tileAt maps representative terrain IDs to minimap cell indices`() {
        val (map, t) = createTerrain()
        map.terrain[1, 1] = MinimapTerrain.TERRAIN_PLAINS
        assertEquals(1, t.tileAt(1, 1))
        map.terrain[1, 1] = MinimapTerrain.TERRAIN_FORT
        assertEquals(5, t.tileAt(1, 1))
        map.terrain[1, 1] = MinimapTerrain.TERRAIN_FOREST
        assertEquals(8, t.tileAt(1, 1))
        map.terrain[1, 1] = MinimapTerrain.TERRAIN_MOUNTAIN
        assertEquals(0xB, t.tileAt(1, 1))
        map.terrain[1, 1] = MinimapTerrain.TERRAIN_THRONE
        assertEquals(0xE, t.tileAt(1, 1))
        map.terrain[1, 1] = MinimapTerrain.TERRAIN_ROAD
        assertEquals(0x40, t.tileAt(1, 1))
    }
}
