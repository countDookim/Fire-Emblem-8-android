package fe8.data

import gba.data.IndexedImage
import gba.data.JsonReader
import gba.extract.IndexedPng
import gba.vfs.TextureOverride
import gba.vfs.TextureOverrides
import gba.vfs.VirtualFileSystem

/**
 * Immutable palette storing one or more 16-color ARGB8888 banks for zero-allocation color reads.
 */
public class PaletteData(
    colors: IntArray,
    /** Number of colors per bank (16 for 4bpp GBA palettes). */
    public val colorsPerBank: Int = COLORS_PER_BANK,
) {
    private val entries: IntArray = colors.copyOf()

    /** Total number of colors stored in this palette. */
    public val size: Int get() = entries.size

    /** Number of full banks stored in this palette. */
    public val bankCount: Int get() = if (colorsPerBank > 0) entries.size / colorsPerBank else 0

    /** Returns the ARGB8888 color at flat index [index]. */
    public fun color(index: Int): Int = entries[index]

    /** Returns the ARGB8888 color at [bank] and [slot] (`0 until colorsPerBank`). */
    public fun color(bank: Int, slot: Int): Int = entries[bank * colorsPerBank + slot]

    /** Returns a defensive copy of the color entries for a single [bank]. */
    public fun copyBank(bank: Int): IntArray {
        val start = bank * colorsPerBank
        return entries.copyOfRange(start, start + colorsPerBank)
    }

    /** Constants for [PaletteData]. */
    public companion object {
        /** Colors per standard 4bpp palette bank. */
        public const val COLORS_PER_BANK: Int = 16
    }
}

/**
 * Immutable metadata for one character portrait or generic class card (`portraits/portraits.json`).
 *
 * Spec: `include/types.h` (`struct FaceData`), `src/face.c`.
 */
public data class PortraitDef(
    /** 1-based portrait ID (`fid`). */
    public val fid: Int,
    /** VFS path to the main face tile sheet PNG, or `null` for card-only portraits. */
    public val sheetPath: String?,
    /** VFS path to the chibi/mini portrait PNG, or `null`. */
    public val chibiPath: String?,
    /** VFS path to the mouth animation strip PNG, or `null`. */
    public val mouthPath: String?,
    /** VFS path to the generic card PNG, or `null`. */
    public val cardPath: String?,
    /** Mouth tile-offset X inside the assembled face. */
    public val mouthX: Int,
    /** Mouth tile-offset Y inside the assembled face. */
    public val mouthY: Int,
    /** Eyes tile-offset X inside the assembled face. */
    public val eyesX: Int,
    /** Eyes tile-offset Y inside the assembled face. */
    public val eyesY: Int,
    /** Blink timing kind (`FACE_BLINK_*`). */
    public val blinkKind: Int,
) {
    /** True when this portrait has a full dialogue face sheet. */
    public val hasSheet: Boolean get() = sheetPath != null

    /** True when this portrait is a generic card image. */
    public val hasCard: Boolean get() = cardPath != null
}

/**
 * Immutable metadata for one standing map sprite (`mapsprites/mapsprites.json`).
 *
 * Spec: `src/unit_icon_wait_data.c`, `include/unit_icon_data.h`.
 */
public data class StandingSpriteDef(
    /** 0-based standing map sprite ID (`ClassDef.mapSpriteId`). */
    public val id: Int,
    /** VFS path to the sprite sheet PNG. */
    public val imagePath: String,
    /** Width of one animation frame in pixels (16 or 32). */
    public val width: Int,
    /** Height of one animation frame in pixels (16 or 32). */
    public val height: Int,
    /** Number of vertically stacked frames (3 in vanilla). */
    public val frames: Int,
    /** Idle animation pattern index. */
    public val pattern: Int,
)

/**
 * Immutable metadata for one moving map sprite (`mapsprites/mapsprites.json`).
 *
 * Spec: `include/mu.h`, `src/mu.c`.
 */
public data class MovingSpriteDef(
    /** 0-based table index (`classId - 1`). */
    public val id: Int,
    /** 1-based class ID owning this moving sprite. */
    public val classId: Int,
    /** VFS path to the moving sprite sheet PNG. */
    public val imagePath: String,
    /** Number of animation frames defined in the AP data. */
    public val frameCount: Int,
    /** Number of animation scripts (directions/states) defined in the AP data. */
    public val animCount: Int,
)

/**
 * Immutable metadata describing the item/UI icon sheet (`ui/icons.json`).
 *
 * Spec: `include/icon.h`, `src/icon.c`.
 */
public data class IconSheetDef(
    /** VFS path to the icon sheet PNG. */
    public val imagePath: String,
    /** Width of a single icon in pixels. */
    public val iconWidth: Int,
    /** Height of a single icon in pixels. */
    public val iconHeight: Int,
    /** Number of icons arranged per sheet row. */
    public val perRow: Int,
    /** Total number of icons on the sheet. */
    public val count: Int,
    /** Number of 16-color palettes stored in the sheet. */
    public val paletteCount: Int,
)

/**
 * Immutable repository of visual asset metadata (portraits, standing/moving map sprites, icons,
 * shared palettes) and pre-resolved [TextureOverride] hooks loaded once from [VirtualFileSystem]
 * or ROM.
 *
 * All metadata, palette, and texture-override lookups are O(1) with **0 B/frame** steady-state
 * allocations. Heavy PNG pixel decoding is deferred to load-time helpers ([decodePortraitFace],
 * [loadImage]).
 */
public class AssetRepo(
    portraitsById: Array<PortraitDef?> = emptyArray(),
    standingById: Array<StandingSpriteDef?> = emptyArray(),
    movingByClassId: Array<MovingSpriteDef?> = emptyArray(),
    /** Item/UI icon sheet metadata, or `null` if unavailable. */
    public val icons: IconSheetDef? = null,
    /** Item/UI icon palette banks (2 × 16 ARGB colors in vanilla), or `null`. */
    public val iconPalettes: PaletteData? = null,
    /** Map-sprite faction palette banks (4 × 16 ARGB colors in vanilla), or `null`. */
    public val mapSpritePalettes: PaletteData? = null,
    private val overridesByPath: Map<String, TextureOverride> = emptyMap(),
    private val vfs: VirtualFileSystem? = null,
    private val portraitFaceDecoder: ((Int) -> DecodedFace?)? = null,
) {
    /** Assembled indexed face image paired with its 16-color ARGB palette. */
    public class DecodedFace(
        /** Indexed pixels (palette index 0 is transparent). */
        public val image: IndexedImage,
        /** 16-color ARGB palette. */
        public val palette: PaletteData,
    )

    private val portraitsTable: Array<PortraitDef?> = portraitsById.copyOf()
    private val standingTable: Array<StandingSpriteDef?> = standingById.copyOf()
    private val movingTable: Array<MovingSpriteDef?> = movingByClassId.copyOf()

    private val portraitCountValue: Int = portraitsTable.count { it != null }
    private val standingCountValue: Int = standingTable.count { it != null }
    private val movingCountValue: Int = movingTable.count { it != null }

    // Pre-indexed override arrays avoid HashMap lookups on hot render paths.
    private val portraitSheetOverrides: Array<TextureOverride?> =
        Array(portraitsTable.size) { fid ->
            portraitsTable[fid]?.sheetPath?.let { overridesByPath[it] }
        }
    private val standingOverrides: Array<TextureOverride?> =
        Array(standingTable.size) { id ->
            standingTable[id]?.imagePath?.let { overridesByPath[it] }
        }
    private val movingOverrides: Array<TextureOverride?> =
        Array(movingTable.size) { classId ->
            movingTable[classId]?.imagePath?.let { overridesByPath[it] }
        }

    /** Pre-resolved texture override for the icon sheet, or `null` for vanilla. */
    public val iconsOverride: TextureOverride? = icons?.imagePath?.let { overridesByPath[it] }

    /** Number of non-null portraits registered. */
    public val portraitCount: Int get() = portraitCountValue

    /** Highest valid 1-based portrait ID. */
    public val maxPortraitId: Int get() = (portraitsTable.size - 1).coerceAtLeast(0)

    /** Number of non-null standing map sprites registered. */
    public val standingSpriteCount: Int get() = standingCountValue

    /** Number of non-null moving map sprites registered. */
    public val movingSpriteCount: Int get() = movingCountValue

    /** Number of pre-resolved texture overrides attached to this repository. */
    public val textureOverrideCount: Int get() = overridesByPath.size

    /** Returns the [PortraitDef] for 1-based [fid], or `null` if out of range. */
    public fun portrait(fid: Int): PortraitDef? =
        if (fid in 1 until portraitsTable.size) portraitsTable[fid] else null

    /** Returns the [StandingSpriteDef] for 0-based [id], or `null` if out of range. */
    public fun standingSprite(id: Int): StandingSpriteDef? =
        if (id in standingTable.indices) standingTable[id] else null

    /** Returns the [MovingSpriteDef] for 1-based [classId], or `null` if out of range. */
    public fun movingSprite(classId: Int): MovingSpriteDef? =
        if (classId in 1 until movingTable.size) movingTable[classId] else null

    /**
     * Returns the ARGB8888 icon palette color for [bank] (`0` or `1`) and [slot], or `0` if
     * absent or out of range.
     */
    public fun iconPaletteColor(bank: Int, slot: Int): Int {
        val pal = iconPalettes ?: return 0
        if (bank !in 0 until pal.bankCount || slot !in 0 until pal.colorsPerBank) return 0
        return pal.color(bank, slot)
    }

    /**
     * Returns the ARGB8888 faction map-sprite palette color for [factionIndex] (`0..3`) and
     * [slot], or `0` if absent or out of range.
     */
    public fun mapSpritePaletteColor(factionIndex: Int, slot: Int): Int {
        val pal = mapSpritePalettes ?: return 0
        if (factionIndex !in 0 until pal.bankCount || slot !in 0 until pal.colorsPerBank) return 0
        return pal.color(factionIndex, slot)
    }

    /** Returns the pre-resolved [TextureOverride] for [assetPath], or `null` for vanilla. */
    public fun textureOverride(assetPath: String): TextureOverride? = overridesByPath[assetPath]

    /** Returns the pre-resolved [TextureOverride] for portrait [fid]'s main sheet, or `null`. */
    public fun portraitSheetOverride(fid: Int): TextureOverride? =
        if (fid in 1 until portraitSheetOverrides.size) portraitSheetOverrides[fid] else null

    /** Returns the pre-resolved [TextureOverride] for standing sprite [id], or `null`. */
    public fun standingSpriteOverride(id: Int): TextureOverride? =
        if (id in standingOverrides.indices) standingOverrides[id] else null

    /** Returns the pre-resolved [TextureOverride] for moving sprite [classId], or `null`. */
    public fun movingSpriteOverride(classId: Int): TextureOverride? =
        if (classId in 1 until movingOverrides.size) movingOverrides[classId] else null

    /**
     * Load-time helper: reads and decodes an indexed PNG asset at [assetPath] from the mounted
     * VFS, returning `null` if no VFS is attached or the file is missing.
     */
    public fun loadImage(assetPath: String): IndexedPng.Decoded? {
        val mounted = vfs ?: return null
        val normalized = VirtualFileSystem.normalize(assetPath)
        if (mounted.resolve(normalized) == null) return null
        return IndexedPng.read(mounted.read(normalized))
    }

    /**
     * Load-time helper: returns the assembled 64×80 neutral face for portrait [fid] (using its
     * sheet PNG from VFS or the ROM face decoder when backed by ROM), or `null` if unavailable.
     *
     * Spec: `src/face.c` (`gSprite_Face96x96`).
     */
    public fun decodePortraitFace(fid: Int): DecodedFace? {
        val def = portrait(fid) ?: return null
        val sheetPath = def.sheetPath
        if (sheetPath != null && vfs != null && vfs.resolve(sheetPath) != null) {
            val decoded = IndexedPng.read(vfs.read(sheetPath))
            return DecodedFace(assemblePortraitFace(decoded.image), PaletteData(decoded.palette))
        }
        return portraitFaceDecoder?.invoke(fid)
    }

    /** Loaders and portrait assembly helpers for [AssetRepo]. */
    public companion object {
        /** Path to portrait metadata in the VFS. */
        public const val PORTRAITS_PATH: String = "portraits/portraits.json"

        /** Path to map-sprite metadata in the VFS. */
        public const val MAP_SPRITES_PATH: String = "mapsprites/mapsprites.json"

        /** Path to icon metadata in the VFS. */
        public const val ICONS_PATH: String = "ui/icons.json"

        /** Width in pixels of an assembled neutral portrait face. */
        public const val FACE_WIDTH: Int = 64

        /** Height in pixels of an assembled neutral portrait face. */
        public const val FACE_HEIGHT: Int = 80

        /**
         * Assembles the 64×80 neutral face from a 256×32 portrait tile sheet PNG.
         *
         * Spec: `src/face.c` (`gSprite_Face96x96`).
         */
        public fun assemblePortraitFace(sheet: IndexedImage): IndexedImage {
            val face = IndexedImage(FACE_WIDTH, FACE_HEIGHT)
            copyBlock(sheet, 0, 0, 64, 32, face, 0, 0)
            copyBlock(sheet, 64, 0, 64, 32, face, 0, 32)
            copyBlock(sheet, 128, 0, 32, 16, face, 0, 64)
            copyBlock(sheet, 128, 16, 32, 16, face, 32, 64)
            return face
        }

        private fun copyBlock(
            src: IndexedImage,
            sx: Int,
            sy: Int,
            w: Int,
            h: Int,
            dst: IndexedImage,
            dx: Int,
            dy: Int,
        ) {
            for (y in 0 until h) {
                for (x in 0 until w) {
                    dst[dx + x, dy + y] = src[sx + x, sy + y]
                }
            }
        }

        /**
         * Loads an [AssetRepo] from [vfs], reading portrait, map-sprite, and icon metadata,
         * palette banks, and pre-resolving all [TextureOverrides] once at load time.
         *
         * Missing sections remain empty/null so tests or partial mod layers can mount only the
         * assets they care about.
         */
        public fun load(
            vfs: VirtualFileSystem,
            defaultIconPalettes: PaletteData? = null,
            defaultMapSpritePalettes: PaletteData? = null,
            portraitFaceDecoder: ((Int) -> DecodedFace?)? = null,
        ): AssetRepo {
            val portraits = loadPortraits(vfs)
            val (standing, moving) = loadMapSprites(vfs)
            val icons = loadIcons(vfs)
            val iconPalettes = icons?.let {
                if (vfs.resolve(it.imagePath) != null) {
                    PaletteData(IndexedPng.read(vfs.read(it.imagePath)).palette)
                } else {
                    null
                }
            } ?: defaultIconPalettes
            val mapSpritePalettes =
                defaultMapSpritePalettes ?: loadFirstStandingPalette(vfs, standing)
            val overrides = resolveAllOverrides(vfs, portraits, standing, moving, icons)
            return AssetRepo(
                portraitsById = portraits,
                standingById = standing,
                movingByClassId = moving,
                icons = icons,
                iconPalettes = iconPalettes,
                mapSpritePalettes = mapSpritePalettes,
                overridesByPath = overrides,
                vfs = vfs,
                portraitFaceDecoder = portraitFaceDecoder,
            )
        }

        /**
         * Resolves [TextureOverrides] for every unique asset path registered in [portraits],
         * [standing], [moving], and [icons].
         */
        internal fun resolveAllOverrides(
            vfs: VirtualFileSystem,
            portraits: Array<PortraitDef?>,
            standing: Array<StandingSpriteDef?>,
            moving: Array<MovingSpriteDef?>,
            icons: IconSheetDef?,
        ): Map<String, TextureOverride> {
            val resolver = TextureOverrides(vfs)
            val paths = LinkedHashSet<String>()
            for (p in portraits) {
                if (p == null) continue
                p.sheetPath?.let(paths::add)
                p.chibiPath?.let(paths::add)
                p.mouthPath?.let(paths::add)
                p.cardPath?.let(paths::add)
            }
            for (s in standing) if (s != null) paths.add(s.imagePath)
            for (m in moving) if (m != null) paths.add(m.imagePath)
            icons?.imagePath?.let(paths::add)

            val resolved = HashMap<String, TextureOverride>()
            for (path in paths) {
                if (!path.endsWith(".png")) continue
                val ov = resolver.resolve(path)
                if (ov != null) resolved[path] = ov
            }
            return resolved
        }

        internal fun loadPortraits(vfs: VirtualFileSystem): Array<PortraitDef?> {
            if (vfs.resolve(PORTRAITS_PATH) == null) return emptyArray()
            val doc = JsonReader.parse(vfs.readText(PORTRAITS_PATH)).asObject()
            val entries = doc["entries"] as? List<*> ?: return emptyArray()
            val parsed = ArrayList<PortraitDef>(entries.size)
            var maxFid = 0
            for (raw in entries) {
                val obj = raw.asObject()
                val fid = obj.reqInt("fid")
                if (fid > maxFid) maxFid = fid
                val mouthPos = obj["mouthPos"] as? List<*>
                val eyesPos = obj["eyesPos"] as? List<*>
                parsed.add(
                    PortraitDef(
                        fid = fid,
                        sheetPath = (obj["sheet"] as? String)?.let { "portraits/$it" },
                        chibiPath = (obj["chibi"] as? String)?.let { "portraits/$it" },
                        mouthPath = (obj["mouth"] as? String)?.let { "portraits/$it" },
                        cardPath = (obj["card"] as? String)?.let { "portraits/$it" },
                        mouthX = mouthPos?.getOrNull(0)?.asInt() ?: 0,
                        mouthY = mouthPos?.getOrNull(1)?.asInt() ?: 0,
                        eyesX = eyesPos?.getOrNull(0)?.asInt() ?: 0,
                        eyesY = eyesPos?.getOrNull(1)?.asInt() ?: 0,
                        blinkKind = obj["blink"]?.asInt() ?: 0,
                    ),
                )
            }
            val table = arrayOfNulls<PortraitDef>(maxFid + 1)
            for (p in parsed) {
                if (p.fid in 1 until table.size) table[p.fid] = p
            }
            return table
        }

        internal fun loadMapSprites(
            vfs: VirtualFileSystem,
        ): Pair<Array<StandingSpriteDef?>, Array<MovingSpriteDef?>> {
            if (vfs.resolve(MAP_SPRITES_PATH) == null) {
                return emptyArray<StandingSpriteDef?>() to emptyArray()
            }
            val doc = JsonReader.parse(vfs.readText(MAP_SPRITES_PATH)).asObject()
            val standingList = doc["standing"] as? List<*> ?: emptyList<Any?>()
            val parsedStanding = ArrayList<StandingSpriteDef>(standingList.size)
            var maxStandingId = -1
            for (raw in standingList) {
                val obj = raw.asObject()
                val id = obj.reqInt("id")
                if (id > maxStandingId) maxStandingId = id
                parsedStanding.add(
                    StandingSpriteDef(
                        id = id,
                        imagePath = "mapsprites/${obj.reqString("image")}",
                        width = obj.reqInt("width"),
                        height = obj.reqInt("height"),
                        frames = obj["frames"]?.asInt() ?: 3,
                        pattern = obj["pattern"]?.asInt() ?: 0,
                    ),
                )
            }
            val standing = arrayOfNulls<StandingSpriteDef>(maxStandingId + 1)
            for (s in parsedStanding) if (s.id in standing.indices) standing[s.id] = s

            val movingList = doc["moving"] as? List<*> ?: emptyList<Any?>()
            val parsedMoving = ArrayList<MovingSpriteDef>(movingList.size)
            var maxClassId = 0
            for (raw in movingList) {
                val obj = raw.asObject()
                val classId = obj.reqInt("classId")
                if (classId > maxClassId) maxClassId = classId
                val frames = obj["frames"] as? List<*>
                val anims = obj["anims"] as? List<*>
                parsedMoving.add(
                    MovingSpriteDef(
                        id = obj.reqInt("id"),
                        classId = classId,
                        imagePath = "mapsprites/${obj.reqString("image")}",
                        frameCount = frames?.size ?: 0,
                        animCount = anims?.size ?: 0,
                    ),
                )
            }
            val moving = arrayOfNulls<MovingSpriteDef>(maxClassId + 1)
            for (m in parsedMoving) if (m.classId in 1 until moving.size) moving[m.classId] = m
            return standing to moving
        }

        internal fun loadIcons(vfs: VirtualFileSystem): IconSheetDef? {
            if (vfs.resolve(ICONS_PATH) == null) return null
            val obj = JsonReader.parse(vfs.readText(ICONS_PATH)).asObject()
            return IconSheetDef(
                imagePath = "ui/${obj.reqString("image")}",
                iconWidth = obj.reqInt("iconWidth"),
                iconHeight = obj.reqInt("iconHeight"),
                perRow = obj.reqInt("perRow"),
                count = obj.reqInt("count"),
                paletteCount = obj.reqInt("palettes"),
            )
        }

        private fun loadFirstStandingPalette(
            vfs: VirtualFileSystem,
            standing: Array<StandingSpriteDef?>,
        ): PaletteData? {
            val first = standing.firstOrNull { it != null && vfs.resolve(it.imagePath) != null }
                ?: return null
            return PaletteData(IndexedPng.read(vfs.read(first.imagePath)).palette)
        }

        @Suppress("UNCHECKED_CAST")
        private fun Any?.asObject(): Map<String, Any?> =
            this as? Map<String, Any?> ?: throw IllegalArgumentException("Expected JSON object")

        private fun Any?.asInt(): Int =
            (this as? Number)?.toInt() ?: throw IllegalArgumentException("Expected JSON integer")

        private fun Map<String, Any?>.reqInt(key: String): Int = this[key].asInt()

        private fun Map<String, Any?>.reqString(key: String): String =
            this[key] as? String ?: throw IllegalArgumentException("Missing string '$key'")
    }
}
