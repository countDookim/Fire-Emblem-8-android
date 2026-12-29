package fe8.data.loader

import fe8.data.AssetRepo
import fe8.data.IconSheetDef
import fe8.data.MapChangeDef
import fe8.data.MapDef
import fe8.data.MapRepo
import fe8.data.MovingSpriteDef
import fe8.data.PaletteData
import fe8.data.PortraitDef
import fe8.data.StandingSpriteDef
import fe8.data.TextRepo
import gba.data.Bgr555
import gba.data.Lz77
import gba.extract.IndexedPng
import gba.vfs.VirtualFileSystem
import gbafe.extract.fe8.maps.MapsExtractor
import gbafe.extract.fe8.portraits.PortraitsExtractor
import gbafe.text.MessageCodec
import gbafe.text.MsgHuffman

/**
 * Direct ROM loader for [TextRepo], decoding the Huffman-compressed message table once at startup.
 *
 * Isolated in `fe8.data.loader` per ADR 0017 so ROM addresses never leak into `fe8.data.*`.
 */
public object RomTextRepoLoader {
    private const val ROM_BASE = 0x08000000
    private const val MSG_HUFFMAN_TABLE_ADDR = 0x0815A72C
    private const val MSG_HUFFMAN_ROOT_PTR_ADDR = 0x0815D488
    private const val MSG_TABLE_ADDR = 0x0815D48C
    private const val MSG_COUNT = 0x3530 / 4

    /**
     * Decodes all [MSG_COUNT] messages from [rom] into a [TextRepo], optionally loading or
     * overlaying VFS text from [vfs].
     *
     * When [vfs] provides a full `text/<language>/messages.json`, that file is loaded (plus any
     * `overrides.json` patches). Otherwise, any `overrides.json` patches are layered on top of
     * the ROM-decoded strings.
     */
    public fun load(
        rom: ByteArray,
        vfs: VirtualFileSystem? = null,
        language: String = TextRepo.DEFAULT_LANGUAGE,
        codec: MessageCodec = MessageCodec(),
    ): TextRepo {
        if (vfs != null && TextRepo.hasBaseMessages(vfs, language)) {
            return TextRepo.load(vfs, language)
        }
        val rootOffset = u32(rom, MSG_HUFFMAN_ROOT_PTR_ADDR - ROM_BASE) - ROM_BASE
        val huffman = MsgHuffman(rom, MSG_HUFFMAN_TABLE_ADDR - ROM_BASE, rootOffset)
        val tableOffset = MSG_TABLE_ADDR - ROM_BASE
        val messages = Array(MSG_COUNT) { id ->
            val msgOffset = u32(rom, tableOffset + id * 4) - ROM_BASE
            codec.decode(huffman.decode(msgOffset))
        }
        val romRepo = TextRepo(language, messages)
        return if (vfs != null) TextRepo.applyOverrides(romRepo, vfs, language) else romRepo
    }

    private fun u32(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or
            ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or
            ((b[o + 3].toInt() and 0xFF) shl 24)
}

/**
 * Direct ROM loader for [MapRepo], decoding chapter map grids, terrain tables, and map changes.
 *
 * Isolated in `fe8.data.loader` per ADR 0017.
 */
public object RomMapRepoLoader {
    private const val ROM_BASE = 0x08000000
    private const val CHAPTER_DATA_ADDR = 0x088B0890
    private const val CHAPTER_ENTRY_SIZE = 0x94
    private const val CHAPTER_COUNT = 79
    private const val CHAPTER_ASSET_TABLE_ADDR = 0x088B363C

    /**
     * Decodes all chapter maps from [rom] into a [MapRepo], overlaying any `maps/chapter_XX.tmj`
     * or `maps/overrides/chapter_XX.tmj` files found in [vfs].
     */
    public fun load(
        rom: ByteArray,
        vfs: VirtualFileSystem? = null,
    ): MapRepo {
        val table = arrayOfNulls<MapDef>(CHAPTER_COUNT)
        val chapterBase = CHAPTER_DATA_ADDR - ROM_BASE
        val assetBase = CHAPTER_ASSET_TABLE_ADDR - ROM_BASE
        for (chapterIndex in 0 until CHAPTER_COUNT) {
            val co = chapterBase + chapterIndex * CHAPTER_ENTRY_SIZE
            val tileConfigId = u8(rom, co + 0x07)
            val mainLayerId = u8(rom, co + 0x08)
            val changeLayerId = u8(rom, co + 0x0B)
            if (mainLayerId == 0) continue

            val mainOffset = assetOffset(rom, assetBase, mainLayerId)
            val cfgOffset = assetOffset(rom, assetBase, tileConfigId)
            if (mainOffset < 0 || cfgOffset < 0) continue

            val mainData = Lz77.decode(rom, mainOffset).data
            val cfgData = Lz77.decode(rom, cfgOffset).data
            val width = mainData[0].toInt() and 0xFF
            val height = mainData[1].toInt() and 0xFF
            val tiles = IntArray(width * height) { i -> u16(mainData, 2 + i * 2) shr 2 }
            val terrains = IntArray(MapDef.METATILES) { i ->
                cfgData[MapDef.METATILES * 8 + i].toInt() and 0xFF
            }
            val changes = if (changeLayerId != 0) {
                val changeOffset = assetOffset(rom, assetBase, changeLayerId)
                if (changeOffset >= 0) {
                    MapsExtractor.readChanges(rom, changeOffset).map { ch ->
                        MapChangeDef(
                            id = ch.id,
                            x = ch.x,
                            y = ch.y,
                            width = ch.w,
                            height = ch.h,
                            tiles = IntArray(ch.cells.size) { i ->
                                val raw = ch.cells[i]
                                if (raw == 0) MapChangeDef.NO_CHANGE else raw shr 2
                            },
                        )
                    }
                } else {
                    emptyList()
                }
            } else {
                emptyList()
            }
            table[chapterIndex] = MapDef(
                chapterIndex = chapterIndex,
                width = width,
                height = height,
                tiles = tiles,
                terrains = terrains,
                changes = changes,
            )
        }
        val romRepo = MapRepo(table)
        return if (vfs != null) MapRepo.applyOverrides(romRepo, vfs) else romRepo
    }

    private fun assetOffset(rom: ByteArray, assetBase: Int, assetId: Int): Int {
        val ptr = u32(rom, assetBase + assetId * 4)
        return if (ptr == 0) -1 else ptr - ROM_BASE
    }

    private fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
    private fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
    private fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)
}

/**
 * Direct ROM loader for [AssetRepo], reading portrait metadata, standing/moving map-sprite
 * metadata, and shared icon/map-sprite palettes without decoding all pixel sheets eagerly.
 *
 * Isolated in `fe8.data.loader` per ADR 0017.
 */
public object RomAssetRepoLoader {
    private const val ROM_BASE = 0x08000000

    private const val PORTRAIT_DATA_ADDR = 0x088ACBE0
    private const val PORTRAIT_COUNT = 0x12D0 / PortraitsExtractor.ENTRY_SIZE

    private const val STANDING_SPRITE_TABLE_ADDR = 0x088AF880
    private const val STANDING_SPRITE_ENTRY_SIZE = 8
    private const val STANDING_SPRITE_COUNT = 0x358 / STANDING_SPRITE_ENTRY_SIZE

    private const val MOVING_SPRITE_TABLE_ADDR = 0x089A2E00
    private const val MOVING_SPRITE_ENTRY_SIZE = 8
    private const val MOVING_SPRITE_COUNT = 0x3F8 / MOVING_SPRITE_ENTRY_SIZE

    private const val ICON_COUNT = 224
    private const val ICON_PALETTE_ADDR = 0x085996F4
    private const val MAP_SPRITE_PALETTE_ADDR = 0x0859EE20

    /**
     * Reads asset metadata and palettes from [rom], merging any VFS metadata JSONs
     * (`portraits/portraits.json`, `mapsprites/mapsprites.json`, `ui/icons.json`) and an
     * overridden `ui/icons.png` palette when present in [vfs]. ROM supplies any absent section,
     * all 4 faction `mapSpritePalettes` banks, and a lazy face decoder fallback. All
     * [TextureOverride] entries are pre-resolved once across the final merged tables.
     */
    public fun load(
        rom: ByteArray,
        vfs: VirtualFileSystem? = null,
    ): AssetRepo {
        val defaultIconPalettes = PaletteData(
            Bgr555.readPalette(rom, ICON_PALETTE_ADDR - ROM_BASE, 2 * 16),
        )
        val mapSpritePalettes = PaletteData(
            Bgr555.readPalette(rom, MAP_SPRITE_PALETTE_ADDR - ROM_BASE, 4 * 16),
        )
        val faceDecoder: (Int) -> AssetRepo.DecodedFace? = { fid ->
            if (fid !in 1..PORTRAIT_COUNT) {
                null
            } else {
                val e = (PORTRAIT_DATA_ADDR - ROM_BASE) + (fid - 1) * PortraitsExtractor.ENTRY_SIZE
                if (u32(rom, e) == 0) {
                    null
                } else {
                    val face = PortraitsExtractor.face(rom, PORTRAIT_DATA_ADDR - ROM_BASE, fid)
                    AssetRepo.DecodedFace(face.image, PaletteData(face.palette))
                }
            }
        }
        val portraits = if (vfs != null && vfs.resolve(AssetRepo.PORTRAITS_PATH) != null) {
            AssetRepo.loadPortraits(vfs)
        } else {
            readPortraits(rom)
        }
        val (standing, moving) = if (
            vfs != null && vfs.resolve(AssetRepo.MAP_SPRITES_PATH) != null
        ) {
            AssetRepo.loadMapSprites(vfs)
        } else {
            readStandingSprites(rom) to readMovingSprites(rom)
        }
        val icons = if (vfs != null && vfs.resolve(AssetRepo.ICONS_PATH) != null) {
            AssetRepo.loadIcons(vfs)
        } else {
            IconSheetDef(
                imagePath = "ui/icons.png",
                iconWidth = 16,
                iconHeight = 16,
                perRow = 16,
                count = ICON_COUNT,
                paletteCount = 2,
            )
        }
        val iconPalettes = if (
            icons != null && vfs != null && vfs.resolve(icons.imagePath) != null
        ) {
            PaletteData(IndexedPng.read(vfs.read(icons.imagePath)).palette)
        } else {
            defaultIconPalettes
        }
        val overrides = if (vfs != null) {
            AssetRepo.resolveAllOverrides(vfs, portraits, standing, moving, icons)
        } else {
            emptyMap()
        }
        return AssetRepo(
            portraitsById = portraits,
            standingById = standing,
            movingByClassId = moving,
            icons = icons,
            iconPalettes = iconPalettes,
            mapSpritePalettes = mapSpritePalettes,
            overridesByPath = overrides,
            vfs = vfs,
            portraitFaceDecoder = faceDecoder,
        )
    }

    private fun readPortraits(rom: ByteArray): Array<PortraitDef?> {
        val table = arrayOfNulls<PortraitDef>(PORTRAIT_COUNT + 1)
        val names = HashMap<Long, String>()
        val base = PORTRAIT_DATA_ADDR - ROM_BASE
        for (i in 0 until PORTRAIT_COUNT) {
            val e = base + i * PortraitsExtractor.ENTRY_SIZE
            val img = u32(rom, e)
            val chibi = u32(rom, e + 4)
            val pal = u32(rom, e + 8)
            val mouth = u32(rom, e + 12)
            val card = u32(rom, e + 16)
            val fid = i + 1
            val pad = fid.toString().padStart(3, '0')
            fun pathFor(kind: String, ptr: Int): String? {
                if (ptr == 0) return null
                // Match PortraitsExtractor.extract: deduplicate by (imgPtr, palPtr).
                val key = (ptr.toLong() shl 32) or (pal.toLong() and 0xFFFFFFFFL)
                names[key]?.let { return it }
                return "portraits/$kind/$pad.png".also { names[key] = it }
            }
            table[fid] = PortraitDef(
                fid = fid,
                sheetPath = pathFor("sheet", img),
                chibiPath = pathFor("chibi", chibi),
                mouthPath = pathFor("mouth", mouth),
                cardPath = pathFor("card", card),
                mouthX = u8(rom, e + 20),
                mouthY = u8(rom, e + 21),
                eyesX = u8(rom, e + 22),
                eyesY = u8(rom, e + 23),
                blinkKind = u8(rom, e + 24),
            )
        }
        return table
    }

    private fun readStandingSprites(rom: ByteArray): Array<StandingSpriteDef?> {
        val base = STANDING_SPRITE_TABLE_ADDR - ROM_BASE
        return Array(STANDING_SPRITE_COUNT) { i ->
            val e = base + i * STANDING_SPRITE_ENTRY_SIZE
            val pattern = u16(rom, e)
            val sizeCode = u16(rom, e + 2)
            val width = if (sizeCode == 2) 32 else 16
            val height = if (sizeCode == 0) 16 else 32
            StandingSpriteDef(
                id = i,
                imagePath = "mapsprites/standing/${i.toString().padStart(3, '0')}.png",
                width = width,
                height = height,
                frames = 3,
                pattern = pattern,
            )
        }
    }

    private fun readMovingSprites(rom: ByteArray): Array<MovingSpriteDef?> {
        val table = arrayOfNulls<MovingSpriteDef>(MOVING_SPRITE_COUNT + 1)
        val sheetPaths = HashMap<Int, String>()
        val base = MOVING_SPRITE_TABLE_ADDR - ROM_BASE
        for (i in 0 until MOVING_SPRITE_COUNT) {
            val e = base + i * MOVING_SPRITE_ENTRY_SIZE
            val classId = i + 1
            val img = u32(rom, e)
            val anim = u32(rom, e + 4)
            if (img != 0 && anim != 0) {
                val imagePath = sheetPaths.getOrPut(img) {
                    "mapsprites/moving/${i.toString().padStart(3, '0')}.png"
                }
                val (frameCount, animCount) = readApCounts(rom, anim - ROM_BASE)
                table[classId] = MovingSpriteDef(
                    id = i,
                    classId = classId,
                    imagePath = imagePath,
                    frameCount = frameCount,
                    animCount = animCount,
                )
            }
        }
        return table
    }

    /**
     * Reads `(frameCount, animCount)` from an AP header at [base] matching
     * `MapSpritesExtractor.readAp` without allocating frame/anim maps.
     */
    private fun readApCounts(rom: ByteArray, base: Int): Pair<Int, Int> {
        val frameList = base + u16(rom, base)
        val animList = base + u16(rom, base + 2)
        require(animList > frameList) {
            "AP at 0x${base.toString(16)}: anim list before frame list"
        }
        val frameCount = (animList - frameList) / 2
        var limit = Int.MAX_VALUE
        for (i in 0 until frameCount) {
            val start = frameList + u16(rom, frameList + 2 * i)
            if (start < limit) limit = start
        }
        var animCount = 0
        while (animList + 2 * animCount < limit) {
            val animStart = animList + u16(rom, animList + 2 * animCount)
            animCount++
            if (animStart < limit) limit = animStart
        }
        return frameCount to animCount
    }

    private fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
    private fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
    private fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)
}

