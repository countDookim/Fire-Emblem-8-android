package fe8.data

import fe8.data.loader.RomAssetRepoLoader
import fe8.data.loader.RomMapRepoLoader
import fe8.data.loader.RomTextRepoLoader
import gba.data.IndexedImage
import gba.extract.IndexedPng
import gba.vfs.DirectoryLayer
import gba.vfs.TextureOverrides
import gba.vfs.VfsLayer
import gba.vfs.VirtualFileSystem
import java.io.File
import java.lang.management.ManagementFactory
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Parity, mod-override, texture-override, and zero-allocation tests for [TextRepo], [MapRepo],
 * [AssetRepo], and their isolated ROM loaders.
 */
class AssetAndTextReposTest {

    private fun assetsDir(): File =
        File(System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets")

    private fun loadRomBytes(): ByteArray {
        val file = File(assetsDir(), "baserom.gba")
        assumeTrue(file.isFile, "FE8_ASSETS baserom.gba not present")
        return file.readBytes()
    }

    private fun baseVfs(): VirtualFileSystem {
        val extracted = File(assetsDir(), "extracted")
        assumeTrue(
            File(extracted, "text/en/messages.json").isFile,
            "FE8_ASSETS extracted assets not present",
        )
        return VirtualFileSystem().apply {
            mount(DirectoryLayer(extracted, "base"))
        }
    }

    private class MemoryLayer(
        override val origin: String,
        private val bytesByPath: Map<String, ByteArray>,
    ) : VfsLayer {
        override fun exists(path: String): Boolean = path in bytesByPath
        override fun read(path: String): ByteArray = bytesByPath.getValue(path)
        override fun list(dir: String): List<String> =
            bytesByPath.keys.filter { it.startsWith(dir) }.sorted()

        companion object {
            fun text(origin: String, files: Map<String, String>): MemoryLayer =
                MemoryLayer(origin, files.mapValues { (_, v) -> v.encodeToByteArray() })
        }
    }

    private fun fakePng(colorType: Int): ByteArray {
        val head = ByteArray(32)
        head[0] = 0x89.toByte()
        head[1] = 'P'.code.toByte()
        head[2] = 'N'.code.toByte()
        head[3] = 'G'.code.toByte()
        head[4] = 13
        head[5] = 10
        head[6] = 26
        head[7] = 10
        head[25] = colorType.toByte()
        return head
    }

    private fun tinyIndexedPng(color: Int): ByteArray {
        val img = IndexedImage(1, 1).apply { this[0, 0] = 0 }
        return IndexedPng.write(img, intArrayOf(color))
    }

    @Test
    fun `text repo rom huffman matches extracted messages json across all entries`() {
        val rom = loadRomBytes()
        val vfs = baseVfs()
        val fromRom = RomTextRepoLoader.load(rom)
        val fromVfs = TextRepo.load(vfs)

        assertEquals(3404, fromRom.count)
        assertEquals(fromVfs.count, fromRom.count)
        assertEquals("", fromRom.message(-1))
        assertNull(fromRom.messageOrNull(-1))
        assertNull(fromRom.messageOrNull(fromRom.count))
        assertNull(fromRom.messageOrNull(0x10002))
        assertEquals(fromVfs.message(2), fromVfs.messageByKey("MSG_002"))
        assertEquals(2, fromVfs.indexOfKey("MSG_002"))

        val faceTag = Regex("""\{LoadFace [^}]*\}""")
        for (id in 0 until fromRom.count) {
            val expected = faceTag.replace(fromVfs.message(id), "{LoadFace}")
            val actual = faceTag.replace(fromRom.message(id), "{LoadFace}")
            assertEquals(expected, actual, "Text mismatch at ${TextRepo.formatMessageKey(id)}")
        }
    }

    @Test
    fun `text repo supports multi-layer partial overrides and rom overlay`() {
        val rom = loadRomBytes()
        val vfs = baseVfs()
        val vanillaMsg2 = TextRepo.load(vfs).message(2)

        val modA = MemoryLayer.text(
            "mod:text-a@1.0.0",
            mapOf(
                "text/en/overrides.json" to """
                    {"entries": [
                        {"id": "MSG_002", "text": "ALPHA"},
                        {"id": "MSG_CUSTOM", "text": "CUSTOM_ONE"}
                    ]}
                """.trimIndent(),
            ),
        )
        val modB = MemoryLayer.text(
            "mod:text-b@1.0.0",
            mapOf(
                "text/en/overrides.json" to """
                    {"entries": [
                        {"id": "MSG_002", "text": "BETA"},
                        {"index": 3, "text": "GAMMA"}
                    ]}
                """.trimIndent(),
            ),
        )
        vfs.mount(modA)
        vfs.mount(modB)

        val modded = TextRepo.load(vfs)
        assertEquals("BETA", modded.message(2))
        assertEquals("BETA", modded.messageByKey("MSG_002"))
        assertEquals("GAMMA", modded.message(3))
        assertEquals("CUSTOM_ONE", modded.messageByKey("MSG_CUSTOM"))
        assertEquals(3405, modded.count)

        val overrideOnlyVfs = VirtualFileSystem().apply { mount(modA) }
        val romOverlaid = RomTextRepoLoader.load(rom, overrideOnlyVfs)
        assertEquals("ALPHA", romOverlaid.message(2))
        assertEquals("CUSTOM_ONE", romOverlaid.messageByKey("MSG_CUSTOM"))
        assertEquals(vanillaMsg2, RomTextRepoLoader.load(rom).message(2))
    }

    @Test
    fun `map repo rom matches extracted tmj across all chapters including map changes`() {
        val rom = loadRomBytes()
        val vfs = baseVfs()
        val fromRom = RomMapRepoLoader.load(rom)
        val fromVfs = MapRepo.load(vfs)

        assertEquals(79, fromRom.chapterCount)
        assertEquals(fromVfs.chapterCount, fromRom.chapterCount)
        assertNull(fromRom.map(-1))
        assertNull(fromRom.map(79))

        var verifiedChanges = 0
        for (ch in 0 until 79) {
            val rm = checkNotNull(fromRom.map(ch)) { "Missing ROM map $ch" }
            val vm = checkNotNull(fromVfs.map(ch)) { "Missing VFS map $ch" }
            assertEquals(vm.width, rm.width, "ch $ch width")
            assertEquals(vm.height, rm.height, "ch $ch height")
            assertNotNull(vm.tilesetPath, "ch $ch tilesetPath")
            assertTrue(vm.tilesetPath!!.startsWith("maps/tilesets/"), "ch $ch ${vm.tilesetPath}")
            assertFalse(rm.inBounds(-1, 0))
            assertFalse(rm.inBounds(rm.width, 0))
            assertEquals(-1, rm.tileAt(rm.width, 0))

            for (y in 0 until rm.height) {
                for (x in 0 until rm.width) {
                    assertEquals(vm.tileAt(x, y), rm.tileAt(x, y), "ch $ch tile ($x,$y)")
                    assertEquals(vm.terrainAt(x, y), rm.terrainAt(x, y), "ch $ch terrain ($x,$y)")
                }
            }
            for (mt in 0 until MapDef.METATILES) {
                assertEquals(
                    vm.terrainForMetatile(mt),
                    rm.terrainForMetatile(mt),
                    "ch $ch metatile $mt terrain",
                )
            }
            assertEquals(vm.changeCount, rm.changeCount, "ch $ch changeCount")
            for (i in 0 until rm.changeCount) {
                val rc = rm.changeAt(i)
                val vc = checkNotNull(vm.change(rc.id)) { "ch $ch missing change ${rc.id}" }
                assertEquals(vc.x, rc.x, "ch $ch change ${rc.id} x")
                assertEquals(vc.y, rc.y, "ch $ch change ${rc.id} y")
                assertEquals(vc.width, rc.width, "ch $ch change ${rc.id} w")
                assertEquals(vc.height, rc.height, "ch $ch change ${rc.id} h")
                for (ly in 0 until rc.height) {
                    for (lx in 0 until rc.width) {
                        assertEquals(
                            vc.tileAt(lx, ly),
                            rc.tileAt(lx, ly),
                            "ch $ch change ${rc.id} ($lx,$ly)",
                        )
                    }
                }
                verifiedChanges++
            }
        }
        assertTrue(verifiedChanges > 0, "Expected chapter map changes to be verified")
    }

    @Test
    fun `map repo supports tmj overrides and extra modded chapters`() {
        val customTmj = """
            {
              "width": 2,
              "height": 2,
              "layers": [
                {"name": "main", "type": "tilelayer", "data": [1, 2, 3, 4]},
                {
                  "name": "change_0",
                  "type": "tilelayer",
                  "data": [0, 5, 0, 0],
                  "properties": [
                    {"name": "id", "value": 0},
                    {"name": "x", "value": 0},
                    {"name": "y", "value": 0},
                    {"name": "w", "value": 2},
                    {"name": "h", "value": 1}
                  ]
                }
              ],
              "tilesets": [
                {
                  "image": "tilesets/custom.png",
                  "tiles": [
                    {"id": 0, "properties": [{"name": "terrain", "value": 12}]},
                    {"id": 1, "properties": [{"name": "terrain", "value": 15}]}
                  ]
                }
              ]
            }
        """.trimIndent()

        val overrideVfs = VirtualFileSystem().apply {
            mount(
                MemoryLayer.text(
                    "mod:custom-maps@1.0.0",
                    mapOf(
                        "maps/overrides/chapter_00.tmj" to customTmj,
                        "maps/chapter_79.tmj" to customTmj,
                    ),
                ),
            )
            mount(
                MemoryLayer(
                    "mod:base-tileset@1.0.0",
                    mapOf("maps/tilesets/custom.png" to tinyIndexedPng(0xFF000000.toInt())),
                ),
            )
        }
        val rom = loadRomBytes()
        val overlaid = RomMapRepoLoader.load(rom, overrideVfs)
        val ch0 = checkNotNull(overlaid.map(0))
        assertEquals(2, ch0.width)
        assertEquals(2, ch0.height)
        assertEquals(0, ch0.tileAt(0, 0))
        assertEquals(1, ch0.tileAt(1, 0))
        assertEquals(12, ch0.terrainAt(0, 0))
        assertEquals(15, ch0.terrainAt(1, 0))
        assertEquals("maps/tilesets/custom.png", ch0.tilesetPath)
        val change = checkNotNull(ch0.change(0))
        assertEquals(MapChangeDef.NO_CHANGE, change.tileAt(0, 0))
        assertEquals(4, change.tileAt(1, 0))
        val ch79 = checkNotNull(overlaid.map(79))
        assertEquals("maps/tilesets/custom.png", ch79.tilesetPath)

        // When an override layer provides its own tileset alongside the override, it wins.
        overrideVfs.mount(
            MemoryLayer(
                "mod:override-tileset@1.0.0",
                mapOf(
                    "maps/overrides/tilesets/custom.png" to tinyIndexedPng(0xFFFFFFFF.toInt()),
                ),
            ),
        )
        assertEquals(
            "maps/overrides/tilesets/custom.png",
            checkNotNull(RomMapRepoLoader.load(rom, overrideVfs).map(0)).tilesetPath,
        )
    }

    @Test
    fun `asset repo rom matches vfs metadata palettes and portrait faces`() {
        val rom = loadRomBytes()
        val vfs = baseVfs()
        val fromRom = RomAssetRepoLoader.load(rom)
        val fromVfs = AssetRepo.load(vfs)

        assertEquals(172, fromRom.portraitCount)
        assertEquals(fromVfs.portraitCount, fromRom.portraitCount)
        assertNull(fromRom.portrait(0))
        assertNull(fromRom.portrait(173))
        for (fid in 1..fromRom.maxPortraitId) {
            val rp = checkNotNull(fromRom.portrait(fid))
            val vp = checkNotNull(fromVfs.portrait(fid))
            assertEquals(vp, rp, "portrait $fid")
        }

        assertEquals(107, fromRom.standingSpriteCount)
        assertEquals(fromVfs.standingSpriteCount, fromRom.standingSpriteCount)
        for (id in 0 until fromRom.standingSpriteCount) {
            val rs = checkNotNull(fromRom.standingSprite(id))
            val vs = checkNotNull(fromVfs.standingSprite(id))
            assertEquals(vs, rs, "standing $id")
        }

        assertEquals(127, fromRom.movingSpriteCount)
        assertEquals(fromVfs.movingSpriteCount, fromRom.movingSpriteCount)
        for (classId in 1..fromRom.movingSpriteCount) {
            val rm = checkNotNull(fromRom.movingSprite(classId))
            val vm = checkNotNull(fromVfs.movingSprite(classId))
            assertEquals(vm, rm, "moving class $classId")
        }
        assertEquals(fromVfs.icons, fromRom.icons)

        // Icon palettes (2 x 16) match between ROM and extracted icons.png.
        val romIconPal = checkNotNull(fromRom.iconPalettes)
        val vfsIconPal = checkNotNull(fromVfs.iconPalettes)
        assertEquals(2, romIconPal.bankCount)
        assertArrayEquals(vfsIconPal.copyBank(0), romIconPal.copyBank(0))
        assertArrayEquals(vfsIconPal.copyBank(1), romIconPal.copyBank(1))

        // Map sprite faction 0 matches standing/000.png palette; ROM supplies all 4 banks.
        val romMsPal = checkNotNull(fromRom.mapSpritePalettes)
        val vfsMsPal = checkNotNull(fromVfs.mapSpritePalettes)
        assertEquals(4, romMsPal.bankCount)
        assertArrayEquals(vfsMsPal.copyBank(0), romMsPal.copyBank(0))

        // Out-of-range bank/slot lookups safely return 0 instead of throwing.
        assertEquals(0, fromVfs.mapSpritePaletteColor(1, 0))
        assertEquals(0, fromVfs.mapSpritePaletteColor(-1, 0))
        assertEquals(0, fromVfs.mapSpritePaletteColor(0, 16))
        assertEquals(0, fromVfs.mapSpritePaletteColor(0, -1))
        assertEquals(0, fromRom.iconPaletteColor(2, 0))
        assertEquals(0, fromRom.iconPaletteColor(-1, 0))
        assertEquals(0, fromRom.iconPaletteColor(0, 16))
        assertEquals(0, fromRom.iconPaletteColor(0, -1))

        // Assembled 64x80 neutral face from VFS sheet PNG matches ROM decoder pixel-for-pixel.
        val romFace = checkNotNull(fromRom.decodePortraitFace(1))
        val vfsFace = checkNotNull(fromVfs.decodePortraitFace(1))
        assertEquals(AssetRepo.FACE_WIDTH, vfsFace.image.width)
        assertEquals(AssetRepo.FACE_HEIGHT, vfsFace.image.height)
        assertArrayEquals(romFace.image.pixels, vfsFace.image.pixels)
        assertArrayEquals(romFace.palette.copyBank(0), vfsFace.palette.copyBank(0))
    }

    @Test
    fun `asset repo rom loader merges vfs metadata and keeps rom fallbacks`() {
        val rom = loadRomBytes()
        val vanillaRom = RomAssetRepoLoader.load(rom)
        val customIconsPalette = IntArray(PaletteData.COLORS_PER_BANK) { 0xFF000000.toInt() }
        customIconsPalette[0] = 0xFF445566.toInt()
        val customIconsPng = IndexedPng.write(
            IndexedImage(1, 1).apply { this[0, 0] = 0 },
            customIconsPalette,
        )
        val modVfs = VirtualFileSystem().apply {
            mount(
                MemoryLayer.text(
                    "mod:custom-portraits@1.0.0",
                    mapOf(
                        "portraits/portraits.json" to """
                            {
                              "entries": [
                                {
                                  "fid": 173,
                                  "sheet": "sheet/173.png",
                                  "mouthPos": [2, 5],
                                  "eyesPos": [2, 3],
                                  "blink": 1
                                }
                              ]
                            }
                        """.trimIndent(),
                    ),
                ),
            )
            mount(
                MemoryLayer(
                    "mod:custom-art@1.0.0",
                    mapOf(
                        "portraits/sheet/173@2x.png" to fakePng(colorType = 6),
                        "ui/icons.png" to customIconsPng,
                    ),
                ),
            )
        }

        val merged = RomAssetRepoLoader.load(rom, modVfs)
        assertEquals(1, merged.portraitCount)
        assertNull(merged.portrait(1))
        val p173 = checkNotNull(merged.portrait(173))
        assertEquals("portraits/sheet/173.png", p173.sheetPath)
        assertEquals(2, p173.mouthX)
        assertEquals(5, p173.mouthY)
        assertEquals(1, p173.blinkKind)
        val p173Ov = checkNotNull(merged.portraitSheetOverride(173))
        assertEquals(2, p173Ov.scale)
        assertEquals("portraits/sheet/173@2x.png", p173Ov.path)
        assertNull(merged.decodePortraitFace(173))

        // Untouched sections keep ROM tables and all 4 faction map-sprite palette banks.
        assertEquals(vanillaRom.standingSpriteCount, merged.standingSpriteCount)
        assertEquals(vanillaRom.movingSpriteCount, merged.movingSpriteCount)
        assertEquals(vanillaRom.icons, merged.icons)
        val mergedMsPal = checkNotNull(merged.mapSpritePalettes)
        assertEquals(4, mergedMsPal.bankCount)
        assertArrayEquals(
            checkNotNull(vanillaRom.mapSpritePalettes).copyBank(3),
            mergedMsPal.copyBank(3),
        )
        // VFS-overridden ui/icons.png palette takes precedence over ROM icon palette.
        assertEquals(0xFF445566.toInt(), merged.iconPaletteColor(0, 0))
        assertEquals(0, merged.iconPaletteColor(1, 0))
    }

    @Test
    fun `asset repo pre-resolves texture overrides and palette variants`() {
        val vfs = baseVfs()
        val samplePal = shortArrayOf(0x0000, 0x001F, 0x03E0, 0x7C00)
        val palHash = TextureOverrides.paletteHash(samplePal)
        val p1 = checkNotNull(AssetRepo.load(vfs).portrait(1))
        val p1Sheet = checkNotNull(p1.sheetPath)
        val p1Stem = p1Sheet.removeSuffix(".png")

        val lowMod = MemoryLayer(
            "mod:hd-low@1.0.0",
            mapOf(
                "${p1Stem}@2x.png" to fakePng(colorType = 3),
                "ui/icons@2x.png" to fakePng(colorType = 6),
                "ui/icons@2x.$palHash.png" to fakePng(colorType = 6),
                "mapsprites/standing/000@3x.png" to tinyIndexedPng(0xFF112233.toInt()),
            ),
        )
        val highMod = MemoryLayer(
            "mod:hd-high@1.0.0",
            mapOf(
                "${p1Stem}@4x.png" to fakePng(colorType = 6),
            ),
        )
        vfs.mount(lowMod)
        vfs.mount(highMod)

        val assets = AssetRepo.load(vfs)
        assertEquals(3, assets.textureOverrideCount)

        val p1Override = checkNotNull(assets.portraitSheetOverride(1))
        assertEquals(4, p1Override.scale)
        assertFalse(p1Override.indexed)
        assertEquals("${p1Stem}@4x.png", p1Override.path)

        val iconOverride = checkNotNull(assets.iconsOverride)
        assertEquals(2, iconOverride.scale)
        assertFalse(iconOverride.indexed)
        assertEquals("ui/icons@2x.$palHash.png", iconOverride.imageFor(palHash))
        assertEquals("ui/icons@2x.png", iconOverride.imageFor("00000000"))

        val spriteOverride = checkNotNull(assets.standingSpriteOverride(0))
        assertEquals(3, spriteOverride.scale)
        assertTrue(spriteOverride.indexed)
        assertNull(assets.standingSpriteOverride(1))
        assertNull(assets.portraitSheetOverride(999))
    }

    @Test
    fun `steady reads across text map and asset repos allocate zero bytes`() {
        val vfs = baseVfs()
        val text = TextRepo.load(vfs)
        val maps = MapRepo.load(vfs)
        val assets = AssetRepo.load(vfs)

        val threadBean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        @Suppress("DEPRECATION")
        val tid = Thread.currentThread().id
        var acc = 0
        repeat(100) {
            val map = maps.map(2)!!
            acc += text.message(2).length +
                map.tileAt(3, 4) +
                map.terrainAt(3, 4) +
                (map.change(0)?.tileAt(0, 0) ?: 0) +
                assets.portrait(1)!!.mouthX +
                assets.standingSprite(0)!!.width +
                assets.movingSprite(1)!!.classId +
                assets.iconPaletteColor(0, 1) +
                assets.iconPaletteColor(9, 0) +
                assets.mapSpritePaletteColor(0, 1) +
                assets.mapSpritePaletteColor(9, 0) +
                (assets.portraitSheetOverride(1)?.scale ?: 0) +
                (assets.standingSpriteOverride(0)?.scale ?: 0) +
                (assets.movingSpriteOverride(1)?.scale ?: 0) +
                (assets.iconsOverride?.scale ?: 0)
        }
        val before = threadBean.getThreadAllocatedBytes(tid)
        repeat(1000) {
            val map = maps.map(2)!!
            acc += text.message(2).length +
                map.tileAt(3, 4) +
                map.terrainAt(3, 4) +
                (map.change(0)?.tileAt(0, 0) ?: 0) +
                assets.portrait(1)!!.mouthX +
                assets.standingSprite(0)!!.width +
                assets.movingSprite(1)!!.classId +
                assets.iconPaletteColor(0, 1) +
                assets.iconPaletteColor(9, 0) +
                assets.mapSpritePaletteColor(0, 1) +
                assets.mapSpritePaletteColor(9, 0) +
                (assets.portraitSheetOverride(1)?.scale ?: 0) +
                (assets.standingSpriteOverride(0)?.scale ?: 0) +
                (assets.movingSpriteOverride(1)?.scale ?: 0) +
                (assets.iconsOverride?.scale ?: 0)
        }
        val after = threadBean.getThreadAllocatedBytes(tid)
        assertTrue(acc != 0)
        assertEquals(0L, after - before, "Steady-state repo reads must allocate 0 bytes")
    }
}
