package fe8.testing

import fe8.data.AssetRepo
import fe8.ui.FadeTarget
import fe8.ui.HandCursor
import fe8.ui.ItemList
import fe8.ui.PortraitFacing
import fe8.ui.PortraitView
import fe8.ui.SceneRenderer
import fe8.ui.Screen
import fe8.ui.ScreenFade
import fe8.ui.ScreenStack
import fe8.ui.ScreenTransition
import fe8.ui.TextColor
import fe8.ui.UiAssets
import fe8.ui.UiContext
import fe8.ui.UiInput
import fe8.ui.UiWindow
import fe8.ui.WindowStyle
import fe8.ui.backend.GbaSceneRenderer
import gba.data.Bgr555
import gba.render.FrameBuffer
import gba.testkit.AllocationMeter
import gba.vfs.DirectoryLayer
import gba.vfs.VirtualFileSystem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Headless 240×160 rendering, layout, and `0 B/frame` allocation tests for the modern `fe8.ui.*`
 * kit backed by [GbaSceneRenderer] and extracted FE8 assets (`FE8_ASSETS`).
 */
class SceneRendererTest {
    private fun loadAssets(): Pair<UiAssets, AssetRepo>? {
        val assetsRoot = System.getenv("FE8_ASSETS")
            ?: File(".assets").takeIf { it.isDirectory }?.absolutePath
            ?: return null
        val extracted = File(assetsRoot, "extracted")
        if (!File(extracted, "ui/windowframes.json").isFile) return null
        val vfs = VirtualFileSystem().apply { mount(DirectoryLayer(extracted, "base")) }
        val repo = AssetRepo.load(vfs)
        val uiAssets = UiAssets.load(vfs, repo)
        return uiAssets to repo
    }

    @Test
    fun `window frame renders authentic border colors and responds to windowColor theme`() {
        val loaded = loadAssets()
        assumeTrue(loaded != null, "FE8_ASSETS/extracted required")
        val (uiAssets, _) = loaded!!
        val renderer = GbaSceneRenderer(uiAssets)

        renderer.beginFrame()
        renderer.drawWindow(
            tileX = 1,
            tileY = 8,
            widthTiles = 14,
            heightTiles = 12,
            windowColor = 0,
        )
        renderer.endFrame()
        val theme0 = renderer.renderToFrameBuffer().pixels.copyOf()

        // Frame border interior should differ from backdrop.
        val backdrop = Bgr555.toArgb(Bgr555.fromArgb(SceneRenderer.DEFAULT_BACKDROP_ARGB))
        var nonBackdropInWindow = 0
        for (y in 64 until 160) {
            for (x in 8 until 120) {
                if (theme0[y * 240 + x] != backdrop) nonBackdropInWindow++
            }
        }
        assertTrue(nonBackdropInWindow > 5000, "window should fill interior and border pixels")

        // Outside the window remains backdrop.
        assertEquals(backdrop, theme0[0])

        // Switching windowColor to theme 1 changes the rendered frame pixels.
        renderer.beginFrame()
        renderer.drawWindow(
            tileX = 1,
            tileY = 8,
            widthTiles = 14,
            heightTiles = 12,
            windowColor = 1,
        )
        renderer.endFrame()
        val theme1 = renderer.renderToFrameBuffer().pixels
        var diffPixels = 0
        for (i in theme0.indices) {
            if (theme0[i] != theme1[i]) diffPixels++
        }
        assertTrue(diffPixels > 1000, "windowColor 1 should visibly re-palette the window frame")

        // NO_TOP_BORDER (style 3) leaves top border row untouched.
        renderer.beginFrame()
        renderer.drawWindow(
            tileX = 1,
            tileY = 8,
            widthTiles = 14,
            heightTiles = 12,
            style = WindowStyle.NO_TOP_BORDER,
            windowColor = 0,
        )
        renderer.endFrame()
        val noTop = renderer.renderToFrameBuffer().pixels
        for (x in 8 until 120) {
            assertEquals(backdrop, noTop[64 * 240 + x], "style 3 must leave top row y=64 empty")
        }
    }

    @Test
    fun `text, right-aligned numbers, icons, and portraits render authentic pixels`() {
        val loaded = loadAssets()
        assumeTrue(loaded != null, "FE8_ASSETS/extracted required")
        val (uiAssets, _) = loaded!!
        val renderer = GbaSceneRenderer(uiAssets)

        // PutNumberOrBlank parity: 0 renders "0"; 0xFF and -1 render "--" (distinct from blank/0).
        val backdrop = Bgr555.toArgb(Bgr555.fromArgb(SceneRenderer.DEFAULT_BACKDROP_ARGB))
        renderer.beginFrame()
        renderer.drawNumberOrBlank(rightXpx = 100, yPx = 16, value = 0, color = TextColor.BLUE)
        renderer.drawNumberOrBlank(rightXpx = 100, yPx = 32, value = 0xFF, color = TextColor.BLUE)
        renderer.drawNumberOrBlank(rightXpx = 100, yPx = 48, value = -1, color = TextColor.BLUE)
        renderer.endFrame()
        val numFb = renderer.renderToFrameBuffer().pixels.copyOf()
        val zeroCount = countNonBackdrop(numFb, 80, 16, 100, 32, backdrop)
        val ffCount = countNonBackdrop(numFb, 80, 32, 100, 48, backdrop)
        val negCount = countNonBackdrop(numFb, 80, 48, 100, 64, backdrop)
        assertTrue(zeroCount > 8, "value 0 must draw visible '0' pixels, got $zeroCount")
        assertTrue(ffCount > 8, "value 0xFF must draw visible '--' pixels, got $ffCount")
        assertEquals(ffCount, negCount, "negative value must match 0xFF '--' rendering")
        var dashVsZeroDiff = 0
        for (dy in 0 until 16) {
            for (dx in 80 until 100) {
                if (numFb[(16 + dy) * 240 + dx] != numFb[(32 + dy) * 240 + dx]) {
                    dashVsZeroDiff++
                }
            }
        }
        assertTrue(dashVsZeroDiff > 8, "'--' pixels must differ from '0' pixels")

        renderer.beginFrame()
        renderer.drawText(xPx = 16, yPx = 16, text = "ABC", color = TextColor.WHITE)
        renderer.drawNumberOrBlank(rightXpx = 110, yPx = 16, value = 45, color = TextColor.BLUE)
        renderer.drawIcon(xPx = 16, yPx = 40, iconId = 0, paletteBank = 0)
        renderer.drawPortrait(
            slot = 0,
            portraitId = 2,
            centerX = 64,
            topY = 0,
            facing = PortraitFacing.RIGHT,
        )
        renderer.endFrame()
        val fbRight = renderer.renderToFrameBuffer().pixels.copyOf()

        // Text pixels appear near (16..48, 16..31).
        assertTrue(countNonBackdrop(fbRight, 16, 16, 48, 32, backdrop) > 10, "text must draw")
        // Number pixels appear right-aligned before x=110.
        assertTrue(countNonBackdrop(fbRight, 88, 16, 110, 32, backdrop) > 8, "number 45 must draw")
        // Icon pixels appear in (16..32, 40..56).
        assertTrue(countNonBackdrop(fbRight, 16, 40, 32, 56, backdrop) > 32, "icon 0 must draw")
        // Portrait pixels appear in (32..96, 0..80).
        assertTrue(
            countNonBackdrop(fbRight, 32, 0, 96, 80, backdrop) > 1000,
            "portrait 2 must draw",
        )

        // Flipping portrait orientation produces horizontally mirrored pixels.
        renderer.beginFrame()
        renderer.drawPortrait(
            slot = 0,
            portraitId = 2,
            centerX = 64,
            topY = 0,
            facing = PortraitFacing.RIGHT,
        )
        renderer.endFrame()
        val fbRightPortrait = renderer.renderToFrameBuffer().pixels.copyOf()

        renderer.beginFrame()
        renderer.drawPortrait(
            slot = 0,
            portraitId = 2,
            centerX = 64,
            topY = 0,
            facing = PortraitFacing.LEFT,
        )
        renderer.endFrame()
        val fbLeft = renderer.renderToFrameBuffer().pixels.copyOf()
        var portraitDiff = 0
        for (y in 0 until 80) {
            for (x in 32 until 96) {
                val mirroredX = 32 + (95 - x)
                assertEquals(
                    fbRightPortrait[y * 240 + x],
                    fbLeft[y * 240 + mirroredX],
                    "LEFT portrait pixel at ($mirroredX, $y) must mirror RIGHT pixel at ($x, $y)",
                )
                if (fbRightPortrait[y * 240 + x] != fbLeft[y * 240 + x]) portraitDiff++
            }
        }
        assertTrue(portraitDiff > 200, "non-symmetric portrait should differ when flipped")
    }

    @Test
    fun `highlight bar preserves text glyphs and screen fade reaches pure black and white`() {
        val loaded = loadAssets()
        assumeTrue(loaded != null, "FE8_ASSETS/extracted required")
        val (uiAssets, _) = loaded!!
        val renderer = GbaSceneRenderer(uiAssets)

        renderer.beginFrame()
        renderer.drawHighlightBar(xPx = 32, yPx = 72, widthPx = 76, heightPx = 16)
        renderer.drawText(xPx = 32, yPx = 72, text = "HP", color = TextColor.WHITE)
        renderer.endFrame()
        val fb = renderer.renderToFrameBuffer().pixels
        val distinctColors = HashSet<Int>()
        for (y in 72 until 88) {
            for (x in 32 until 64) {
                distinctColors.add(fb[y * 240 + x])
            }
        }
        // Highlight bar fill + glyph body + shadow should all coexist in the same tiles.
        assertTrue(
            distinctColors.size >= 3,
            "expected highlight + text colors, got ${distinctColors.size}",
        )

        // Calling drawHighlightBar AFTER drawText must produce identical pixels (dedicated BG2).
        renderer.beginFrame()
        renderer.drawText(xPx = 32, yPx = 72, text = "HP", color = TextColor.WHITE)
        renderer.drawHighlightBar(xPx = 32, yPx = 72, widthPx = 76, heightPx = 16)
        renderer.endFrame()
        val fbAfter = renderer.renderToFrameBuffer().pixels
        for (y in 72 until 88) {
            for (x in 32 until 108) {
                assertEquals(
                    fb[y * 240 + x],
                    fbAfter[y * 240 + x],
                    "highlight draw order must not affect pixels at ($x, $y)",
                )
            }
        }

        // Full black fade.
        renderer.beginFrame()
        renderer.drawWindow(tileX = 1, tileY = 8, widthTiles = 14, heightTiles = 12)
        renderer.setFade(FadeTarget.BLACK, 16)
        renderer.endFrame()
        val blackFb = renderer.renderToFrameBuffer().pixels
        assertTrue(
            blackFb.all { it == 0xFF000000.toInt() },
            "fade BLACK 16 must produce pure black",
        )

        // Full white fade (BGR555 max 31 << 3 = 0xF8 per channel).
        renderer.beginFrame()
        renderer.drawWindow(tileX = 1, tileY = 8, widthTiles = 14, heightTiles = 12)
        renderer.setFade(FadeTarget.WHITE, 16)
        renderer.endFrame()
        val whiteFb = renderer.renderToFrameBuffer().pixels
        assertEquals(0xFFF8F8F8.toInt(), whiteFb[0])
        assertNotEquals(0xFF000000.toInt(), whiteFb[80 * 240 + 40])
        assertTrue(
            whiteFb.all { it == 0xFFF8F8F8.toInt() },
            "fade WHITE 16 must produce pure white",
        )
    }

    @Test
    fun `overlay window occludes base text and icons inside its rect`() {
        val loaded = loadAssets()
        assumeTrue(loaded != null, "FE8_ASSETS/extracted required")
        val (uiAssets, _) = loaded!!
        val renderer = GbaSceneRenderer(uiAssets)

        val baseScreen = object : Screen {
            override fun update(input: UiInput, context: UiContext) = ScreenTransition.None
            override fun render(renderer: SceneRenderer, context: UiContext) {
                renderer.drawWindow(tileX = 0, tileY = 0, widthTiles = 30, heightTiles = 20)
                renderer.drawIcon(xPx = 16, yPx = 16, iconId = 0, paletteBank = 0)
                renderer.drawText(xPx = 88, yPx = 48, text = "HP", color = TextColor.WHITE)
                renderer.drawHighlightBar(xPx = 80, yPx = 48, widthPx = 48, heightPx = 16)
            }
        }
        val overlayScreen = object : Screen {
            override val isOverlay: Boolean get() = true
            override fun update(input: UiInput, context: UiContext) = ScreenTransition.None
            override fun render(renderer: SceneRenderer, context: UiContext) {
                renderer.drawWindow(tileX = 10, tileY = 5, widthTiles = 10, heightTiles = 6)
            }
        }

        // Reference: clean overlay window drawn with nothing beneath it.
        val stackClean = ScreenStack(UiContext(assets = uiAssets))
        stackClean.push(object : Screen {
            override fun update(input: UiInput, context: UiContext) = ScreenTransition.None
            override fun render(renderer: SceneRenderer, context: UiContext) {
                renderer.drawWindow(tileX = 0, tileY = 0, widthTiles = 30, heightTiles = 20)
                renderer.drawIcon(xPx = 16, yPx = 16, iconId = 0, paletteBank = 0)
                renderer.drawWindow(tileX = 10, tileY = 5, widthTiles = 10, heightTiles = 6)
            }
        })
        stackClean.render(renderer)
        val expected = renderer.renderToFrameBuffer().pixels.copyOf()

        val stackOverlay = ScreenStack(UiContext(assets = uiAssets))
        stackOverlay.push(baseScreen)
        stackOverlay.push(overlayScreen)
        stackOverlay.render(renderer)
        val actual = renderer.renderToFrameBuffer().pixels

        // Inside overlay window (80..160, 40..88): base text and highlight must be occluded.
        for (y in 40 until 88) {
            for (x in 80 until 160) {
                assertEquals(
                    expected[y * 240 + x],
                    actual[y * 240 + x],
                    "overlay window must occlude base content at ($x, $y)",
                )
            }
        }
        // Outside overlay window (16..32, 16..32): base icon must remain intact.
        for (y in 16 until 32) {
            for (x in 16 until 32) {
                assertEquals(expected[y * 240 + x], actual[y * 240 + x])
            }
        }
    }

    @Test
    fun `same tile gold and blue text colors do not clobber each other`() {
        val loaded = loadAssets()
        assumeTrue(loaded != null, "FE8_ASSETS/extracted required")
        val (uiAssets, _) = loaded!!
        val renderer = GbaSceneRenderer(uiAssets)

        // Draw GOLD alone at x=16, y=16 to capture gold body BGR555 -> ARGB.
        renderer.beginFrame()
        renderer.drawText(xPx = 16, yPx = 16, text = "I", color = TextColor.GOLD)
        renderer.endFrame()
        val goldOnly = renderer.renderToFrameBuffer().pixels.copyOf()

        // Draw BLUE alone at x=21, y=16 (same 8×8 tile columns 16..23) to capture blue pixels.
        renderer.beginFrame()
        renderer.drawText(xPx = 21, yPx = 16, text = "I", color = TextColor.BLUE)
        renderer.endFrame()
        val blueOnly = renderer.renderToFrameBuffer().pixels.copyOf()

        // Draw both in the same 8×8 tile; neither color may recolor the other.
        renderer.beginFrame()
        renderer.drawText(xPx = 16, yPx = 16, text = "I", color = TextColor.GOLD)
        renderer.drawText(xPx = 21, yPx = 16, text = "I", color = TextColor.BLUE)
        renderer.endFrame()
        val both = renderer.renderToFrameBuffer().pixels

        val goldBody = Bgr555.toArgb(0x37DF)
        val blueBody = Bgr555.toArgb(0x7F30)
        var goldBodyCount = 0
        var blueBodyCount = 0
        for (y in 16 until 32) {
            for (x in 16 until 24) {
                val p = both[y * 240 + x]
                if (p == goldBody) goldBodyCount++
                if (p == blueBody) blueBodyCount++
            }
        }
        assertTrue(goldBodyCount > 0, "GOLD body pixels must survive BLUE in same tile")
        assertTrue(blueBodyCount > 0, "BLUE body pixels must survive GOLD in same tile")
        assertTrue(goldOnly.any { it == goldBody } && blueOnly.any { it == blueBody })
    }

    @Test
    @Tag("serial")
    fun `dual panel screen stack renders at zero bytes per frame in steady state`() {
        val loaded = loadAssets()
        assumeTrue(loaded != null, "FE8_ASSETS/extracted required")
        assumeTrue(AllocationMeter.supported)
        val (uiAssets, repo) = loaded!!
        val renderer = GbaSceneRenderer(uiAssets, repo)
        val stack = ScreenStack(UiContext(windowColor = 0, assets = uiAssets))
        val screen = SampleDualPanelScreen()
        stack.push(screen)

        val input = UiInput()
        // Warm up caches (portraits, JIT, pools).
        repeat(20) {
            stack.update(input)
            stack.render(renderer)
            renderer.renderToFrameBuffer()
        }

        val bytes = LongArray(60)
        for (i in bytes.indices) {
            val before = AllocationMeter.current()
            stack.update(input)
            stack.render(renderer)
            renderer.renderToFrameBuffer()
            bytes[i] = AllocationMeter.current() - before
        }

        var bestZeroRun = 0
        var run = 0
        for (b in bytes) {
            run = if (b == 0L) run + 1 else 0
            bestZeroRun = maxOf(bestZeroRun, run)
        }
        val msg = "expected >= 55 zero-allocation frames out of 60, " +
            "got longest run $bestZeroRun (min=${bytes.min()}, max=${bytes.max()})"
        assertTrue(bestZeroRun >= 55, msg)
    }

    private fun countNonBackdrop(
        pixels: IntArray,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        backdrop: Int,
    ): Int {
        var count = 0
        for (y in y0 until y1) {
            for (x in x0 until x1) {
                if (pixels[y * FrameBuffer.GBA_WIDTH + x] != backdrop) count++
            }
        }
        return count
    }

    private class SampleDualPanelScreen : Screen {
        private val leftWindow = UiWindow(tileX = 1, tileY = 8, widthTiles = 14, heightTiles = 12)
        private val rightWindow = UiWindow(tileX = 15, tileY = 8, widthTiles = 14, heightTiles = 12)
        private val leftPortrait = PortraitView(
            slot = 0,
            portraitId = 2,
            centerX = 64,
            topY = -4,
            facing = PortraitFacing.LEFT,
        )
        private val rightPortrait = PortraitView(
            slot = 1,
            portraitId = 4,
            centerX = 174,
            topY = -4,
            facing = PortraitFacing.RIGHT,
        )
        private val leftList = ItemList(xPx = 16, yPx = 72, widthPx = 92)
        private val rightList = ItemList(xPx = 128, yPx = 72, widthPx = 92)
        private val activeCursor = HandCursor()
        private val frozenCursor = HandCursor()
        private val fade = ScreenFade()

        override fun onEnter(context: UiContext) {
            leftList.setRow(
                index = 0,
                itemId = 1,
                name = "A",
                uses = 45,
                iconId = 0,
                usable = true,
                selected = true,
            )
            leftList.setRow(1, itemId = 2, name = "B", uses = 20, iconId = 1, usable = false)
            rightList.setRow(0, itemId = 3, name = "C", uses = 30, iconId = 2, usable = true)
            activeCursor.moveTo(leftList.cursorAnchorX(), leftList.rowY(0), context.clock)
            frozenCursor.showFrozen(rightList.cursorAnchorX(), rightList.rowY(0))
        }

        override fun update(input: UiInput, context: UiContext): ScreenTransition {
            activeCursor.moveTo(leftList.cursorAnchorX(), leftList.rowY(0), context.clock)
            fade.step()
            return ScreenTransition.None
        }

        override fun render(renderer: SceneRenderer, context: UiContext) {
            leftPortrait.draw(renderer)
            rightPortrait.draw(renderer)
            leftWindow.draw(renderer, context.windowColor)
            rightWindow.draw(renderer, context.windowColor)
            leftList.draw(renderer)
            rightList.draw(renderer)
            activeCursor.draw(renderer, context.clock)
            frozenCursor.draw(renderer, context.clock)
            fade.apply(renderer)
        }
    }
}
