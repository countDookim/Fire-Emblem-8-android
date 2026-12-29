package fe8.data

import gba.data.JsonReader
import gba.vfs.VirtualFileSystem

/**
 * Immutable rectangular tile-change block (doors, chests, bridges, village ruins) applied over a
 * [MapDef] when triggered by map events or unit actions.
 *
 * Unchanged cells hold [NO_CHANGE] (`-1`); changed cells hold the replacement metatile index.
 *
 * Spec: `include/types.h` (`struct MapChange`), `src/bmtrick.c` (`ApplyMapChangesById`).
 */
public class MapChangeDef(
    /** Event-referenced map-change identifier. */
    public val id: Int,
    /** Left tile column on the parent map. */
    public val x: Int,
    /** Top tile row on the parent map. */
    public val y: Int,
    /** Width of this change block in tiles. */
    public val width: Int,
    /** Height of this change block in tiles. */
    public val height: Int,
    tiles: IntArray,
) {
    private val cells: IntArray = tiles.copyOf(width * height)

    /**
     * Returns the replacement metatile index at local offset ([localX], [localY]), or [NO_CHANGE]
     * if that tile is unchanged or out of bounds.
     */
    public fun tileAt(localX: Int, localY: Int): Int {
        if (localX !in 0 until width || localY !in 0 until height) return NO_CHANGE
        return cells[localY * width + localX]
    }

    /** Constants for [MapChangeDef]. */
    public companion object {
        /** Sentinel marking a cell inside a change rectangle that leaves the map unchanged. */
        public const val NO_CHANGE: Int = -1
    }
}

/**
 * Immutable definition of a chapter battle map: dimensions, metatile grid, metatile-to-terrain
 * lookup table, event tile changes, and optional tileset image path.
 *
 * All tile and terrain queries are O(1) array reads with **0 B/frame** steady-state allocations.
 *
 * Spec: `src/bmmap.c` (`UnpackChapterMap`, `InitChapterMap`), `src/bmtrick.c`.
 */
public class MapDef(
    /** 0-based chapter index associated with this map. */
    public val chapterIndex: Int,
    /** Map width in tiles. */
    public val width: Int,
    /** Map height in tiles. */
    public val height: Int,
    tiles: IntArray,
    terrains: IntArray,
    changes: List<MapChangeDef> = emptyList(),
    /** VFS path to the tileset PNG image referenced by a `.tmj` map, or `null` for ROM-only. */
    public val tilesetPath: String? = null,
) {
    private val tileGrid: IntArray = tiles.copyOf(width * height)
    private val metatileTerrains: IntArray = terrains.copyOf()
    private val changeList: List<MapChangeDef> = changes.toList()
    private val changesById: Array<MapChangeDef?> = buildChangeLookup(changeList)

    /** Number of map-change blocks registered for this chapter map. */
    public val changeCount: Int get() = changeList.size

    /** Number of metatiles covered by this map's terrain lookup table. */
    public val metatileCount: Int get() = metatileTerrains.size

    /** Returns true if tile coordinate ([x], [y]) lies within the map bounds. */
    public fun inBounds(x: Int, y: Int): Boolean =
        x in 0 until width && y in 0 until height

    /** Returns the metatile index at ([x], [y]), or `-1` if out of bounds. */
    public fun tileAt(x: Int, y: Int): Int {
        if (!inBounds(x, y)) return -1
        return tileGrid[y * width + x]
    }

    /** Returns the terrain ID for [metatileId], or `0` if out of range. */
    public fun terrainForMetatile(metatileId: Int): Int =
        if (metatileId in metatileTerrains.indices) metatileTerrains[metatileId] else 0

    /** Returns the terrain ID at tile coordinate ([x], [y]), or `0` if out of bounds. */
    public fun terrainAt(x: Int, y: Int): Int {
        val metatile = tileAt(x, y)
        return if (metatile >= 0) terrainForMetatile(metatile) else 0
    }

    /** Returns the [MapChangeDef] at list position [index]. */
    public fun changeAt(index: Int): MapChangeDef = changeList[index]

    /** Returns the [MapChangeDef] with matching [changeId], or `null` if absent. */
    public fun change(changeId: Int): MapChangeDef? {
        if (changeId in changesById.indices) {
            val fast = changesById[changeId]
            if (fast != null) return fast
        }
        for (i in changeList.indices) {
            val c = changeList[i]
            if (c.id == changeId) return c
        }
        return null
    }

    /** Constants for [MapDef]. */
    public companion object {
        /** Standard metatile count per tileset configuration. */
        public const val METATILES: Int = 1024

        private fun buildChangeLookup(list: List<MapChangeDef>): Array<MapChangeDef?> {
            var maxId = -1
            for (i in list.indices) {
                val id = list[i].id
                if (id in 0..255 && id > maxId) maxId = id
            }
            if (maxId < 0) return emptyArray()
            val table = arrayOfNulls<MapChangeDef>(maxId + 1)
            for (i in list.indices) {
                val c = list[i]
                if (c.id in table.indices && table[c.id] == null) {
                    table[c.id] = c
                }
            }
            return table
        }
    }
}

/**
 * Immutable repository of chapter [MapDef]s loaded once from VFS Tiled `.tmj` files or the ROM.
 *
 * Indexed lookups ([map]) are O(1) sparse array reads with **0 B/frame** steady-state allocations.
 */
public class MapRepo(
    mapsByChapter: Array<MapDef?>,
) {
    private val table: Array<MapDef?> = mapsByChapter.copyOf()
    private val loadedCount: Int = table.count { it != null }

    /** Highest valid 0-based chapter index stored in this repository. */
    public val maxChapterIndex: Int get() = (table.size - 1).coerceAtLeast(0)

    /** Number of non-null chapter maps loaded. */
    public val chapterCount: Int get() = loadedCount

    /** Returns the [MapDef] for 0-based [chapterIndex], or `null` if absent or out of range. */
    public fun map(chapterIndex: Int): MapDef? =
        if (chapterIndex in table.indices) table[chapterIndex] else null

    /** Internal backing table used by same-module loaders when applying `.tmj` overrides. */
    internal val rawMaps: Array<MapDef?> get() = table

    /** Loaders and path helpers for [MapRepo]. */
    public companion object {
        private val CHAPTER_FILE_RX = Regex("""^chapter_(\d+)\.tmj$""")

        /** Standard VFS path for chapter [chapterIndex]'s Tiled map (`maps/chapter_XX.tmj`). */
        public fun chapterPath(chapterIndex: Int): String =
            "maps/chapter_${chapterIndex.toString().padStart(2, '0')}.tmj"

        /** Optional override VFS path (`maps/overrides/chapter_XX.tmj`). */
        public fun chapterOverridePath(chapterIndex: Int): String =
            "maps/overrides/chapter_${chapterIndex.toString().padStart(2, '0')}.tmj"

        /**
         * Resolves the highest-priority `.tmj` path for [chapterIndex] in [vfs], preferring
         * `maps/overrides/chapter_XX.tmj` over `maps/chapter_XX.tmj`, or `null` if neither exists.
         */
        public fun resolveChapterPath(vfs: VirtualFileSystem, chapterIndex: Int): String? {
            val override = chapterOverridePath(chapterIndex)
            if (vfs.resolve(override) != null) return override
            val base = chapterPath(chapterIndex)
            if (vfs.resolve(base) != null) return base
            return null
        }

        /**
         * Parses a single Tiled `.tmj` JSON document into a [MapDef].
         *
         * [tmjPath] is used to resolve the tileset's relative `image` path into a normalized VFS
         * path.
         */
        public fun parseTmj(
            chapterIndex: Int,
            json: String,
            tmjPath: String? = null,
            vfs: VirtualFileSystem? = null,
        ): MapDef {
            val doc = JsonReader.parse(json).asObject()
            val width = doc.reqInt("width")
            val height = doc.reqInt("height")
            val layers = doc.reqList("layers")

            var mainTiles: IntArray? = null
            val changes = ArrayList<MapChangeDef>()
            for (rawLayer in layers) {
                val layer = rawLayer.asObject()
                if (layer["type"] != "tilelayer") continue
                val name = layer["name"] as? String ?: continue
                val data = layer.reqList("data")
                if (name == "main") {
                    require(data.size == width * height) {
                        "Map layer 'main' has ${data.size} cells, expected ${width * height}"
                    }
                    mainTiles = IntArray(data.size) { i ->
                        val gid = data[i].asInt()
                        if (gid > 0) gid - 1 else 0
                    }
                } else if (name.startsWith("change_")) {
                    val props = readIntProperties(layer["properties"])
                    val id = props["id"] ?: name.removePrefix("change_").toIntOrNull() ?: continue
                    val cx = props["x"] ?: 0
                    val cy = props["y"] ?: 0
                    val cw = props["w"] ?: width
                    val ch = props["h"] ?: height
                    val cells = IntArray(cw * ch) { MapChangeDef.NO_CHANGE }
                    for (ly in 0 until ch) {
                        val mapY = cy + ly
                        if (mapY !in 0 until height) continue
                        for (lx in 0 until cw) {
                            val mapX = cx + lx
                            if (mapX !in 0 until width) continue
                            val gid = data[mapY * width + mapX].asInt()
                            if (gid > 0) cells[ly * cw + lx] = gid - 1
                        }
                    }
                    changes.add(MapChangeDef(id, cx, cy, cw, ch, cells))
                }
            }
            val tiles = mainTiles ?: throw IllegalArgumentException(
                "TMJ map for chapter $chapterIndex is missing 'main' tilelayer",
            )

            val terrains = IntArray(MapDef.METATILES)
            var tilesetPath: String? = null
            val tilesets = doc["tilesets"] as? List<*>
            val firstTileset = tilesets?.firstOrNull()?.asObject()
            if (firstTileset != null) {
                val imageRel = firstTileset["image"] as? String
                if (imageRel != null) {
                    val primary = resolveRelativePath(tmjPath, imageRel)
                    tilesetPath = if (
                        vfs != null &&
                        vfs.resolve(primary) == null &&
                        tmjPath?.startsWith("maps/overrides/") == true
                    ) {
                        val baseFallback = VirtualFileSystem.normalize("maps/$imageRel")
                        if (vfs.resolve(baseFallback) != null) baseFallback else primary
                    } else {
                        primary
                    }
                }
                val tileDefs = firstTileset["tiles"] as? List<*>
                if (tileDefs != null) {
                    for (rawTile in tileDefs) {
                        val tileObj = rawTile.asObject()
                        val tileId = tileObj.reqInt("id")
                        if (tileId in terrains.indices) {
                            val props = readIntProperties(tileObj["properties"])
                            terrains[tileId] = props["terrain"] ?: 0
                        }
                    }
                }
            }
            return MapDef(
                chapterIndex = chapterIndex,
                width = width,
                height = height,
                tiles = tiles,
                terrains = terrains,
                changes = changes,
                tilesetPath = tilesetPath,
            )
        }

        /**
         * Loads all `maps/chapter_XX.tmj` maps discovered in [vfs], applying any
         * `maps/overrides/chapter_XX.tmj` overrides. When [chapterIndices] is supplied, only
         * those chapter indices are loaded.
         */
        public fun load(
            vfs: VirtualFileSystem,
            chapterIndices: IntArray? = null,
        ): MapRepo {
            val indices = chapterIndices?.toSet() ?: discoverChapterIndices(vfs)
            val maxIdx = indices.maxOrNull() ?: -1
            val table = arrayOfNulls<MapDef>(maxIdx + 1)
            for (idx in indices) {
                val path = resolveChapterPath(vfs, idx) ?: continue
                table[idx] = parseTmj(idx, vfs.readText(path), path, vfs)
            }
            return MapRepo(table)
        }

        /**
         * Overlays any `maps/chapter_XX.tmj` or `maps/overrides/chapter_XX.tmj` files found in
         * [vfs] onto [base], returning [base] unchanged when no `.tmj` maps are present.
         */
        public fun applyOverrides(base: MapRepo, vfs: VirtualFileSystem): MapRepo {
            val discovered = discoverChapterIndices(vfs)
            if (discovered.isEmpty()) return base
            val maxIdx = maxOf(base.rawMaps.size - 1, discovered.max())
            val table = arrayOfNulls<MapDef>(maxIdx + 1)
            base.rawMaps.copyInto(table)
            for (idx in discovered) {
                val path = resolveChapterPath(vfs, idx) ?: continue
                table[idx] = parseTmj(idx, vfs.readText(path), path, vfs)
            }
            return MapRepo(table)
        }

        /**
         * Discovers all chapter indices that have a `.tmj` file under `maps/` or
         * `maps/overrides/`.
         */
        public fun discoverChapterIndices(vfs: VirtualFileSystem): Set<Int> {
            val indices = LinkedHashSet<Int>()
            for (dir in arrayOf("maps", "maps/overrides")) {
                for (path in vfs.list(dir)) {
                    val parent = path.substringBeforeLast('/', "")
                    if (parent != dir) continue
                    val fileName = path.substringAfterLast('/')
                    val match = CHAPTER_FILE_RX.matchEntire(fileName) ?: continue
                    val idx = match.groupValues[1].toIntOrNull() ?: continue
                    indices.add(idx)
                }
            }
            return indices
        }

        private fun resolveRelativePath(baseFile: String?, relative: String): String {
            if (baseFile == null) return VirtualFileSystem.normalize(relative)
            val baseDir = baseFile.substringBeforeLast('/', "")
            val combined = if (baseDir.isEmpty()) relative else "$baseDir/$relative"
            return VirtualFileSystem.normalize(combined)
        }

        private fun readIntProperties(raw: Any?): Map<String, Int> {
            val list = raw as? List<*> ?: return emptyMap()
            val out = HashMap<String, Int>(list.size * 2)
            for (item in list) {
                val prop = item.asObject()
                val name = prop["name"] as? String ?: continue
                val value = (prop["value"] as? Number)?.toInt() ?: continue
                out[name] = value
            }
            return out
        }

        @Suppress("UNCHECKED_CAST")
        private fun Any?.asObject(): Map<String, Any?> =
            this as? Map<String, Any?> ?: throw IllegalArgumentException("Expected JSON object")

        private fun Any?.asInt(): Int =
            (this as? Number)?.toInt() ?: throw IllegalArgumentException("Expected JSON integer")

        private fun Map<String, Any?>.reqInt(key: String): Int = this[key].asInt()

        private fun Map<String, Any?>.reqList(key: String): List<Any?> =
            this[key] as? List<Any?> ?: throw IllegalArgumentException("Missing JSON array '$key'")
    }
}
