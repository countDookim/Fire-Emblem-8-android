package fe8.ui

/**
 * Window border frame styles matching FE8's four model tilemaps.
 *
 * Spec: `src/uiutils.c` (`sUiFrameModelTilemapLookup`, `DrawUiFrame2`).
 */
public enum class WindowStyle(
    /** Index into [WindowFrameAsset.modelTilemaps] (`0..3`). */
    public val index: Int,
) {
    /** Classic bordered window frame. */
    STANDARD(0),

    /** Plain bordered frame variant. */
    PLAIN(1),

    /** Alternative bordered frame variant. */
    ALT(2),

    /** Window frame without a top border row (used when continuing below a header). */
    NO_TOP_BORDER(3),
}

/**
 * Semantic system text colors matching FE8's standard dialogue/UI palette entries.
 *
 * Spec: `include/fontgrp.h` (`TEXT_COLOR_SYSTEM_*`).
 */
public enum class TextColor(
    /** Palette slot ordinal (`0..5`). */
    public val index: Int,
) {
    /** Standard bright white text. */
    WHITE(0),

    /** Muted gray text for disabled or unusable entries. */
    GRAY(1),

    /** Cyan-blue text for numeric values and stat highlights. */
    BLUE(2),

    /** Gold/yellow text for headers and emphasized labels. */
    GOLD(3),

    /** Green text for positive modifiers and buffs. */
    GREEN(4),

    /** Dark ink text used on light parchment or help boxes. */
    BLACK(5),
}

/**
 * Orientation of a character portrait drawn on screen.
 *
 * Spec: `include/face.h` (`FACE_96x80`, `FACE_96x80_FLIPPED`).
 */
public enum class PortraitFacing {
    /** Facing left (mirrored horizontally for right-side dialogue or left-side trade panel). */
    LEFT,

    /** Facing right (unmirrored portrait orientation). */
    RIGHT,
}

/**
 * Target color for full-screen brightness fades.
 *
 * Spec: `src/hardware.c` (`BLDCNT_EFFECT_DARKEN`, `BLDCNT_EFFECT_LIGHTEN`).
 */
public enum class FadeTarget {
    /** No fade effect applied. */
    NONE,

    /** Fade toward solid black (`EVY` darkens all layers). */
    BLACK,

    /** Fade toward solid white (`EVY` brightens all layers). */
    WHITE,
}

/**
 * Semantic 2D rendering contract consumed by screens and UI widgets in `fe8.ui.*`.
 *
 * Exposes high-level game UI primitives (windows, text, numbers, icons, portraits, hand cursors,
 * highlight bars, and fades) with **0 B/frame** steady-state rendering and **zero** exposure of
 * GBA VRAM/OAM/BG registers. Concrete backends (such as `fe8.ui.backend.GbaSceneRenderer`) map
 * these calls onto the shared 240×160 software and OpenGL ES 3.0 renderer.
 */
public interface SceneRenderer {
    /** Logical viewport width in pixels (`240` in vanilla mode; moddable per ADR 0017 / `D7`). */
    public val viewportWidth: Int get() = SCREEN_WIDTH

    /** Logical viewport height in pixels (`160` in vanilla mode; moddable per ADR 0017 / `D7`). */
    public val viewportHeight: Int get() = SCREEN_HEIGHT

    /** Begins a new frame, clearing previous UI commands and setting the backdrop color. */
    public fun beginFrame(backdropArgb: Int = DEFAULT_BACKDROP_ARGB)

    /** Draws a bordered UI window at tile coordinates ([tileX], [tileY]). */
    public fun drawWindow(
        tileX: Int,
        tileY: Int,
        widthTiles: Int,
        heightTiles: Int,
        style: WindowStyle = WindowStyle.STANDARD,
        windowColor: Int = 0,
    )

    /**
     * Clears a rectangular tile region on the foreground content layer (text, icons, highlights)
     * without erasing window borders beneath it.
     */
    public fun clearContentRect(tileX: Int, tileY: Int, widthTiles: Int, heightTiles: Int)

    /**
     * Draws [text] in [color] using the loaded variable-width system font at pixel coordinates
     * ([xPx], [yPx]). When [rightAlign] is true, [xPx] is the right edge of the text.
     */
    public fun drawText(
        xPx: Int,
        yPx: Int,
        text: String,
        color: TextColor = TextColor.WHITE,
        rightAlign: Boolean = false,
        maxWidthPx: Int = 0,
    )

    /**
     * Draws an integer right-aligned at ([rightXpx], [yPx]) matching FE8's `PutNumberOrBlank`:
     * `0` renders `"0"`, and negative values or `0xFF` render `"--"` (used for unbreakable
     * weapons where `GetItemUses(item) == 0xFF`).
     *
     * Spec: `src/fontgrp.c` (`PutNumberOrBlank`).
     */
    public fun drawNumberOrBlank(
        rightXpx: Int,
        yPx: Int,
        value: Int,
        color: TextColor = TextColor.BLUE,
    )

    /** Draws a 16×16 item or UI icon at pixel coordinates ([xPx], [yPx]). */
    public fun drawIcon(
        xPx: Int,
        yPx: Int,
        iconId: Int,
        paletteBank: Int = 0,
    )

    /**
     * Draws a horizontal row-highlight bar on the content layer at ([xPx], [yPx]) to mark the
     * hovered or selected list row. Call before [drawText] so glyphs render crisply on top.
     */
    public fun drawHighlightBar(
        xPx: Int,
        yPx: Int,
        widthPx: Int,
        heightPx: Int,
    )

    /**
     * Draws a character portrait in reusable slot [slot] (`0..3`) centered horizontally at
     * [centerX] with its top edge at [topY]. Backends cache decoded face pixels per slot so
     * repeated frames allocate **0 B/frame**.
     *
     * Spec: `src/face.c` (`StartFace2`).
     */
    public fun drawPortrait(
        slot: Int,
        portraitId: Int,
        centerX: Int,
        topY: Int,
        facing: PortraitFacing = PortraitFacing.LEFT,
        priority: Int = 3,
    )

    /**
     * Draws the pointing-hand cursor at top-left pixel position ([xPx], [yPx]).
     *
     * Spec: `src/uiutils.c` (`DisplayUiHand`, `DisplayFrozenUiHand`).
     */
    public fun drawHandCursor(
        xPx: Int,
        yPx: Int,
        priority: Int = 0,
    )

    /**
     * Sets the full-screen fade effect for the current frame.
     *
     * @param target Black, white, or none.
     * @param level Fade intensity from `0` (clear) to `16` (completely faded).
     */
    public fun setFade(target: FadeTarget, level: Int)

    /** Finishes assembling the current frame so the backend can rasterize or upload it. */
    public fun endFrame()

    /** Returns the pixel width of [text] using the renderer's active system font. */
    public fun measureTextWidth(text: String): Int

    /** Standard logical dimensions and colors. */
    public companion object {
        /** Native GBA/FE8 screen width in pixels. */
        public const val SCREEN_WIDTH: Int = 240

        /** Native GBA/FE8 screen height in pixels. */
        public const val SCREEN_HEIGHT: Int = 160

        /** Tile grid size in pixels. */
        public const val TILE_SIZE: Int = 8

        /** Default dark backdrop ARGB8888 color used behind menu/trade panels. */
        public const val DEFAULT_BACKDROP_ARGB: Int = 0xFF101828.toInt()
    }
}
