package fe8.game.minimap

import fe8.game.bm.BmMap

/**
 * Minimap terrain tile index mapping (`IS-9a`, `src/minimap.c`): [connectKindAt],
 * [riverKindAt], [cliffKindAt], [doorTileAt], [bridgeKindAt], [normalizeSeaTerrain],
 * [seaKindAt], and [tileAt].
 */
public class MinimapTerrain(
    private val map: BmMap,
) {
    private fun terrainAt(x: Int, y: Int): Int {
        if (y < 0 || y >= map.sizeY || x < 0 || x >= map.sizeX) return 0
        return map.terrain[y, x] and 0xFF
    }

    /**
     * Returns 4-bit cardinal connection mask (S, N, E, W) for matching terrain IDs.
     *
     * Ported from src/minimap.c: GetMinimapConnectKindAt
     */
    public fun connectKindAt(x: Int, y: Int): Int {
        val id = terrainAt(x, y)
        var index = 0
        if (terrainAt(x, y + 1) == id) index += 1
        index *= 2
        if (terrainAt(x, y - 1) == id) index += 1
        index *= 2
        if (terrainAt(x + 1, y) == id) index += 1
        index *= 2
        if (terrainAt(x - 1, y) == id) index += 1
        return index
    }

    /**
     * Normalizes deeps/gunnels/none terrain IDs to [TERRAIN_SEA].
     *
     * Ported from src/minimap.c: NormalizeSeaMinimapTerrain
     */
    public fun normalizeSeaTerrain(terrainId: Int): Int = when (terrainId) {
        TERRAIN_DEEPS, TERRAIN_GUNNELS, TERRAIN_NONE -> TERRAIN_SEA
        else -> terrainId
    }

    /**
     * Returns 4-bit cardinal connection mask for normalized sea terrain.
     *
     * Ported from src/minimap.c: GetMinimapSeaKindAt
     */
    public fun seaKindAt(x: Int, y: Int): Int {
        val a = normalizeSeaTerrain(terrainAt(x, y))
        var index = 0
        if (normalizeSeaTerrain(terrainAt(x, y + 1)) == a) index += 1
        index *= 2
        if (normalizeSeaTerrain(terrainAt(x, y - 1)) == a) index += 1
        index *= 2
        if (normalizeSeaTerrain(terrainAt(x + 1, y)) == a) index += 1
        index *= 2
        if (normalizeSeaTerrain(terrainAt(x - 1, y)) == a) index += 1
        return index
    }

    /**
     * Returns 4-bit cardinal connection mask for river/water/bridge neighbors.
     *
     * Ported from src/minimap.c: GetMinimapRiverKindAt
     */
    public fun riverKindAt(x: Int, y: Int): Int {
        var index = 0
        if (isRiverNeighbor(terrainAt(x, y + 1))) index += 1
        index *= 2
        if (isRiverNeighbor(terrainAt(x, y - 1))) index += 1
        index *= 2
        if (isRiverNeighbor(terrainAt(x + 1, y))) index += 1
        index *= 2
        if (isRiverNeighbor(terrainAt(x - 1, y))) index += 1
        return index
    }

    /**
     * Returns cliff orientation tile offset (`0x0..0xF`).
     *
     * Ported from src/minimap.c: GetMinimapCliffKindAt
     */
    public fun cliffKindAt(x: Int, y: Int): Int {
        val id = terrainAt(x, y)
        if (terrainAt(x - 1, y) == id || terrainAt(x + 1, y) == id) {
            if (isSeaLike(terrainAt(x, y - 1))) return 4
            if (isSeaLike(terrainAt(x, y + 1))) return 0
            if (terrainAt(x, y - 1) == TERRAIN_DESERT) return 0xC
            return 8
        }
        if (terrainAt(x, y - 1) == id || terrainAt(x, y + 1) == id) {
            if (isSeaLike(terrainAt(x + 1, y))) return 2
            if (isSeaLike(terrainAt(x - 1, y))) return 6
            if (terrainAt(x + 1, y) == TERRAIN_DESERT) return 0xD
            return 9
        }
        if (terrainAt(x - 1, y + 1) == id || terrainAt(x + 1, y - 1) == id) {
            if (isSeaLike(terrainAt(x - 1, y - 1))) return 5
            if (isSeaLike(terrainAt(x + 1, y + 1))) return 1
            if (terrainAt(x - 1, y - 1) == TERRAIN_DESERT) return 0xE
            return 10
        }
        if (terrainAt(x + 1, y + 1) == id || terrainAt(x - 1, y - 1) == id) {
            if (isSeaLike(terrainAt(x + 1, y - 1))) return 3
            if (isSeaLike(terrainAt(x - 1, y + 1))) return 7
            if (terrainAt(x + 1, y - 1) == TERRAIN_DESERT) return 0xF
            return 0xB
        }
        return 8
    }

    /**
     * Returns minimap door tile index (`0x16`, `0x17`, or `7`).
     *
     * Ported from src/minimap.c: GetMinimapDoorTileAt
     */
    public fun doorTileAt(x: Int, y: Int): Int {
        if (terrainAt(x + 1, y) == TERRAIN_DOOR) return 0x16
        if (terrainAt(x - 1, y) == TERRAIN_DOOR) return 0x17
        return 7
    }

    /**
     * Returns horizontal (`0x10`) or vertical (`0x18`) bridge minimap tile index.
     *
     * Ported from src/minimap.c: GetMinimapBridgeKindAt
     */
    public fun bridgeKindAt(x: Int, y: Int): Int {
        if (terrainAt(x + 1, y) == TERRAIN_BRIDGE_REGULAR ||
            terrainAt(x - 1, y) == TERRAIN_BRIDGE_REGULAR
        ) return 0x10
        if (terrainAt(x, y + 1) == TERRAIN_BRIDGE_REGULAR ||
            terrainAt(x, y - 1) == TERRAIN_BRIDGE_REGULAR
        ) return 0x18
        if (terrainAt(x + 1, y) == TERRAIN_RIVER ||
            terrainAt(x - 1, y) == TERRAIN_RIVER
        ) return 0x18
        if (terrainAt(x, y + 1) == TERRAIN_RIVER ||
            terrainAt(x, y - 1) == TERRAIN_RIVER
        ) return 0x10
        if (terrainAt(x + 1, y) == TERRAIN_LAKE ||
            terrainAt(x - 1, y) == TERRAIN_LAKE
        ) return 0x18
        if (terrainAt(x, y + 1) == TERRAIN_LAKE ||
            terrainAt(x, y - 1) == TERRAIN_LAKE
        ) return 0x10
        if (terrainAt(x + 1, y) == TERRAIN_WATER ||
            terrainAt(x - 1, y) == TERRAIN_WATER
        ) return 0x18
        if (terrainAt(x, y + 1) == TERRAIN_WATER ||
            terrainAt(x, y - 1) == TERRAIN_WATER
        ) return 0x10
        return 0x10
    }

    /**
     * Maps the terrain at `([x], [y])` to its minimap tile cell index (`0x00..0x6F`).
     *
     * Ported from src/minimap.c: GetMinimapTileAt
     */
    public fun tileAt(x: Int, y: Int): Int = when (terrainAt(x, y)) {
        TERRAIN_PLAINS -> 1
        TERRAIN_ROAD -> connectKindAt(x, y) + 0x40
        TERRAIN_VILLAGE_REGULAR, TERRAIN_VILLAGE_CLOSED, TERRAIN_HOUSE, TERRAIN_GATE_REGULAR, TERRAIN_INN -> 2
        TERRAIN_ARMORY, TERRAIN_VENDOR -> 3
        TERRAIN_ARENA_REGULAR -> 4
        TERRAIN_FORT -> 5
        TERRAIN_GATE_CASTLE, TERRAIN_RUINS_VILLAGE -> 6
        TERRAIN_FOREST, TERRAIN_SNAG -> 8
        TERRAIN_THICKET -> 9
        TERRAIN_SAND, TERRAIN_DESERT -> 0xA
        TERRAIN_RIVER -> riverKindAt(x, y) + 0x60
        TERRAIN_MOUNTAIN -> 0xB
        TERRAIN_PEAK -> 0x14
        TERRAIN_BRIDGE_REGULAR, TERRAIN_BRIDGE_SNAG -> bridgeKindAt(x, y)
        TERRAIN_WATER -> waterKindAt(x, y) + 0x30
        TERRAIN_SEA, TERRAIN_LAKE, TERRAIN_GLACIER, TERRAIN_SKY, TERRAIN_DEEPS -> seaKindAt(x, y) + 0x30
        TERRAIN_FLOOR_REGULAR, TERRAIN_FLOOR_MAGIC, TERRAIN_DECK -> 0xC
        TERRAIN_PILLAR -> 0xD
        TERRAIN_DOOR -> doorTileAt(x, y)
        TERRAIN_THRONE -> 0xE
        TERRAIN_CHEST_EMPTY, TERRAIN_CHEST_FULL -> 0xF
        TERRAIN_RUINS_REGULAR -> 0x1A
        TERRAIN_DARK -> 0x1B
        TERRAIN_CLIFF, TERRAIN_BONE -> cliffKindAt(x, y) + 0x50
        TERRAIN_BALLISTA_REGULAR, TERRAIN_BALLISTA_LONG, TERRAIN_BALLISTA_KILLER -> 0x13
        TERRAIN_SHIP_FLAT -> 0x3A
        TERRAIN_STAIRS -> stairTileAt(x, y)
        TERRAIN_FENCE_REGULAR, TERRAIN_WALL_REGULAR, TERRAIN_WALL_DAMAGED, TERRAIN_RUBBLE,
        TERRAIN_ROOF, TERRAIN_SHIP_WRECK, TERRAIN_TILE_2C, TERRAIN_TILE_2E, TERRAIN_BARREL,
        TERRAIN_GUNNELS, TERRAIN_BRACE, TERRAIN_MAST,
        -> connectKindAt(x, y) + 0x20
        TERRAIN_VALLEY -> 0x19
        else -> 0
    }

    private fun normalizeWaterTerrain(terrainId: Int): Int = when (terrainId) {
        TERRAIN_FLOOR_REGULAR, TERRAIN_WALL_REGULAR, TERRAIN_BRACE, TERRAIN_NONE -> TERRAIN_WATER
        else -> terrainId
    }

    private fun waterKindAt(x: Int, y: Int): Int {
        val a = normalizeWaterTerrain(terrainAt(x, y))
        var index = 0
        if (normalizeWaterTerrain(terrainAt(x, y + 1)) == a) index += 1
        index *= 2
        if (normalizeWaterTerrain(terrainAt(x, y - 1)) == a) index += 1
        index *= 2
        if (normalizeWaterTerrain(terrainAt(x + 1, y)) == a) index += 1
        index *= 2
        if (normalizeWaterTerrain(terrainAt(x - 1, y)) == a) index += 1
        return index
    }

    private fun stairTileAt(x: Int, y: Int): Int =
        if (terrainAt(x, y - 1) == TERRAIN_STAIRS ||
            terrainAt(x, y + 1) == TERRAIN_STAIRS ||
            terrainAt(x - 1, y) == TERRAIN_STAIRS ||
            terrainAt(x + 1, y) == TERRAIN_STAIRS
        ) 0x12 else 0x11

    private fun isRiverNeighbor(id: Int): Boolean =
        id == TERRAIN_RIVER || id == TERRAIN_SEA || id == TERRAIN_DEEPS ||
            id == TERRAIN_LAKE || id == TERRAIN_BRIDGE_REGULAR

    private fun isSeaLike(id: Int): Boolean =
        id == TERRAIN_SEA || id == TERRAIN_DEEPS || id == TERRAIN_LAKE

    /** `TERRAIN_*` constants from `include/constants/terrains.h`. */
    public companion object {
        /** `TERRAIN_NONE` (`0x00`). */
        public const val TERRAIN_NONE: Int = 0x00
        /** `TERRAIN_PLAINS` (`0x01`). */
        public const val TERRAIN_PLAINS: Int = 0x01
        /** `TERRAIN_ROAD` (`0x02`). */
        public const val TERRAIN_ROAD: Int = 0x02
        /** `TERRAIN_VILLAGE_REGULAR` (`0x03`). */
        public const val TERRAIN_VILLAGE_REGULAR: Int = 0x03
        /** `TERRAIN_VILLAGE_CLOSED` (`0x04`). */
        public const val TERRAIN_VILLAGE_CLOSED: Int = 0x04
        /** `TERRAIN_HOUSE` (`0x05`). */
        public const val TERRAIN_HOUSE: Int = 0x05
        /** `TERRAIN_ARMORY` (`0x06`). */
        public const val TERRAIN_ARMORY: Int = 0x06
        /** `TERRAIN_VENDOR` (`0x07`). */
        public const val TERRAIN_VENDOR: Int = 0x07
        /** `TERRAIN_ARENA_REGULAR` (`0x08`). */
        public const val TERRAIN_ARENA_REGULAR: Int = 0x08
        /** `TERRAIN_FORT` (`0x0A`). */
        public const val TERRAIN_FORT: Int = 0x0A
        /** `TERRAIN_GATE_CASTLE` (`0x0B`). */
        public const val TERRAIN_GATE_CASTLE: Int = 0x0B
        /** `TERRAIN_FOREST` (`0x0C`). */
        public const val TERRAIN_FOREST: Int = 0x0C
        /** `TERRAIN_THICKET` (`0x0D`). */
        public const val TERRAIN_THICKET: Int = 0x0D
        /** `TERRAIN_SAND` (`0x0E`). */
        public const val TERRAIN_SAND: Int = 0x0E
        /** `TERRAIN_DESERT` (`0x0F`). */
        public const val TERRAIN_DESERT: Int = 0x0F
        /** `TERRAIN_RIVER` (`0x10`). */
        public const val TERRAIN_RIVER: Int = 0x10
        /** `TERRAIN_MOUNTAIN` (`0x11`). */
        public const val TERRAIN_MOUNTAIN: Int = 0x11
        /** `TERRAIN_PEAK` (`0x12`). */
        public const val TERRAIN_PEAK: Int = 0x12
        /** `TERRAIN_BRIDGE_REGULAR` (`0x13`). */
        public const val TERRAIN_BRIDGE_REGULAR: Int = 0x13
        /** `TERRAIN_SEA` (`0x15`). */
        public const val TERRAIN_SEA: Int = 0x15
        /** `TERRAIN_LAKE` (`0x16`). */
        public const val TERRAIN_LAKE: Int = 0x16
        /** `TERRAIN_FLOOR_REGULAR` (`0x17`). */
        public const val TERRAIN_FLOOR_REGULAR: Int = 0x17
        /** `TERRAIN_FLOOR_MAGIC` (`0x18`). */
        public const val TERRAIN_FLOOR_MAGIC: Int = 0x18
        /** `TERRAIN_FENCE_REGULAR` (`0x19`). */
        public const val TERRAIN_FENCE_REGULAR: Int = 0x19
        /** `TERRAIN_WALL_REGULAR` (`0x1A`). */
        public const val TERRAIN_WALL_REGULAR: Int = 0x1A
        /** `TERRAIN_WALL_DAMAGED` (`0x1B`). */
        public const val TERRAIN_WALL_DAMAGED: Int = 0x1B
        /** `TERRAIN_RUBBLE` (`0x1C`). */
        public const val TERRAIN_RUBBLE: Int = 0x1C
        /** `TERRAIN_PILLAR` (`0x1D`). */
        public const val TERRAIN_PILLAR: Int = 0x1D
        /** `TERRAIN_DOOR` (`0x1E`). */
        public const val TERRAIN_DOOR: Int = 0x1E
        /** `TERRAIN_THRONE` (`0x1F`). */
        public const val TERRAIN_THRONE: Int = 0x1F
        /** `TERRAIN_CHEST_EMPTY` (`0x20`). */
        public const val TERRAIN_CHEST_EMPTY: Int = 0x20
        /** `TERRAIN_CHEST_FULL` (`0x21`). */
        public const val TERRAIN_CHEST_FULL: Int = 0x21
        /** `TERRAIN_ROOF` (`0x22`). */
        public const val TERRAIN_ROOF: Int = 0x22
        /** `TERRAIN_GATE_REGULAR` (`0x23`). */
        public const val TERRAIN_GATE_REGULAR: Int = 0x23
        /** `TERRAIN_RUINS_VILLAGE` (`0x25`). */
        public const val TERRAIN_RUINS_VILLAGE: Int = 0x25
        /** `TERRAIN_CLIFF` (`0x26`). */
        public const val TERRAIN_CLIFF: Int = 0x26
        /** `TERRAIN_BALLISTA_REGULAR` (`0x27`). */
        public const val TERRAIN_BALLISTA_REGULAR: Int = 0x27
        /** `TERRAIN_BALLISTA_LONG` (`0x28`). */
        public const val TERRAIN_BALLISTA_LONG: Int = 0x28
        /** `TERRAIN_BALLISTA_KILLER` (`0x29`). */
        public const val TERRAIN_BALLISTA_KILLER: Int = 0x29
        /** `TERRAIN_SHIP_FLAT` (`0x2A`). */
        public const val TERRAIN_SHIP_FLAT: Int = 0x2A
        /** `TERRAIN_SHIP_WRECK` (`0x2B`). */
        public const val TERRAIN_SHIP_WRECK: Int = 0x2B
        /** `TERRAIN_TILE_2C` (`0x2C`). */
        public const val TERRAIN_TILE_2C: Int = 0x2C
        /** `TERRAIN_STAIRS` (`0x2D`). */
        public const val TERRAIN_STAIRS: Int = 0x2D
        /** `TERRAIN_TILE_2E` (`0x2E`). */
        public const val TERRAIN_TILE_2E: Int = 0x2E
        /** `TERRAIN_GLACIER` (`0x2F`). */
        public const val TERRAIN_GLACIER: Int = 0x2F
        /** `TERRAIN_VALLEY` (`0x31`). */
        public const val TERRAIN_VALLEY: Int = 0x31
        /** `TERRAIN_BONE` (`0x33`). */
        public const val TERRAIN_BONE: Int = 0x33
        /** `TERRAIN_DARK` (`0x34`). */
        public const val TERRAIN_DARK: Int = 0x34
        /** `TERRAIN_WATER` (`0x35`). */
        public const val TERRAIN_WATER: Int = 0x35
        /** `TERRAIN_GUNNELS` (`0x36`). */
        public const val TERRAIN_GUNNELS: Int = 0x36
        /** `TERRAIN_DECK` (`0x37`). */
        public const val TERRAIN_DECK: Int = 0x37
        /** `TERRAIN_BRACE` (`0x38`). */
        public const val TERRAIN_BRACE: Int = 0x38
        /** `TERRAIN_MAST` (`0x39`). */
        public const val TERRAIN_MAST: Int = 0x39
        /** `TERRAIN_RUINS_REGULAR` (`0x3A`). */
        public const val TERRAIN_RUINS_REGULAR: Int = 0x3A
        /** `TERRAIN_SKY` (`0x3B`). */
        public const val TERRAIN_SKY: Int = 0x3B
        /** `TERRAIN_DEEPS` (`0x3C`). */
        public const val TERRAIN_DEEPS: Int = 0x3C
        /** `TERRAIN_SNAG` (`0x3E`). */
        public const val TERRAIN_SNAG: Int = 0x3E
        /** `TERRAIN_BRIDGE_SNAG` (`0x3F`). */
        public const val TERRAIN_BRIDGE_SNAG: Int = 0x3F
        /** `TERRAIN_BARREL` (`0x40`). */
        public const val TERRAIN_BARREL: Int = 0x40
        /** `TERRAIN_INN` (`0x24`). */
        public const val TERRAIN_INN: Int = 0x24
    }
}
