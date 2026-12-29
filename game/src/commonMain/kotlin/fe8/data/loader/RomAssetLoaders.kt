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
     * Reads asset metadata and palettes from [rom], attaching any [TextureOverride] entries
     * resolved from [vfs] and a lazy ROM face decoder for [AssetRepo.decodePortraitFace].
     */
    public fun load(
        rom: ByteArray,
        vfs: VirtualFileSystem? = null,
    ): AssetRepo {
        val iconPalettes = PaletteData(
            Bgr555.readPalette(rom, ICON_PALETTE_ADDR - ROM_BASE, 2 * 16),
        )
        val mapSpritePalettes = PaletteData(
            Bgr555.readPalette(rom, MAP_SPRITE_PALETTE_ADDR - ROM_BASE, 4 * 16),
        )
        val faceDecoder: (Int) -> AssetRepo.DecodedFace? = { fid ->
            val e = (PORTRAIT_DATA_ADDR - ROM_BASE) + (fid - 1) * PortraitsExtractor.ENTRY_SIZE
            if (fid !in 1..PORTRAIT_COUNT || u32(rom, e) == 0) {
                null
            } else {
                val face = PortraitsExtractor.face(rom, PORTRAIT_DATA_ADDR - ROM_BASE, fid)
                AssetRepo.DecodedFace(face.image, PaletteData(face.palette))
            }
        }
        val portraits = readPortraits(rom)
        val standing = readStandingSprites(rom)
        val moving = readMovingSprites(rom)
        val icons = IconSheetDef(
            imagePath = "ui/icons.png",
            iconWidth = 16,
            iconHeight = 16,
            perRow = 16,
            count = ICON_COUNT,
            paletteCount = 2,
        )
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
        val base = PORTRAIT_DATA_ADDR - ROM_BASE
        for (i in 0 until PORTRAIT_COUNT) {
            val e = base + i * PortraitsExtractor.ENTRY_SIZE
            val fid = i + 1
            val pad = fid.toString().padStart(3, '0')
            table[fid] = PortraitDef(
                fid = fid,
                sheetPath = if (u32(rom, e) != 0) "portraits/sheet/$pad.png" else null,
                chibiPath = if (u32(rom, e + 4) != 0) "portraits/chibi/$pad.png" else null,
                mouthPath = if (u32(rom, e + 12) != 0) "portraits/mouth/$pad.png" else null,
                cardPath = if (u32(rom, e + 16) != 0) "portraits/card/$pad.png" else null,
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
        val base = MOVING_SPRITE_TABLE_ADDR - ROM_BASE
        for (i in 0 until MOVING_SPRITE_COUNT) {
            val e = base + i * MOVING_SPRITE_ENTRY_SIZE
            val classId = i + 1
            val hasData = u32(rom, e) != 0 && u32(rom, e + 4) != 0
            if (hasData) {
                table[classId] = MovingSpriteDef(
                    id = i,
                    classId = classId,
                    imagePath = "mapsprites/moving/${i.toString().padStart(3, '0')}.png",
                    frameCount = 0,
                    animCount = 0,
                )
            }
        }
        return table
    }

    private fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
    private fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
    private fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)
}

