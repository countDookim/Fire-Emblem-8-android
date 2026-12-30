package fe8.ui

/**
 * Semantic bordered UI window box with tile-aligned geometry, theme color, style, and pixel
 * hit-testing for direct-touch mods.
 *
 * Spec: `src/uiutils.c` (`DrawUiFrame2`).
 */
public class UiWindow(
    /** Left edge in 8×8 tile units. */
    public var tileX: Int,
    /** Top edge in 8×8 tile units. */
    public var tileY: Int,
    /** Width in 8×8 tile units (border included). */
    public var widthTiles: Int,
    /** Height in 8×8 tile units (border included). */
    public var heightTiles: Int,
    /** Frame border style. */
    public var style: WindowStyle = WindowStyle.STANDARD,
    /** Whether this window should be drawn. */
    public var visible: Boolean = true,
) {
    /** Left edge in pixels. */
    public val pixelX: Int get() = tileX * SceneRenderer.TILE_SIZE

    /** Top edge in pixels. */
    public val pixelY: Int get() = tileY * SceneRenderer.TILE_SIZE

    /** Total width in pixels. */
    public val widthPx: Int get() = widthTiles * SceneRenderer.TILE_SIZE

    /** Total height in pixels. */
    public val heightPx: Int get() = heightTiles * SceneRenderer.TILE_SIZE

    /** Returns true if logical pixel ([px], [py]) falls inside this window's bounds. */
    public fun containsPixel(px: Int, py: Int): Boolean =
        visible && px >= pixelX && px < pixelX + widthPx && py >= pixelY && py < pixelY + heightPx

    /** Draws this window border using [renderer] and the active theme color. */
    public fun draw(renderer: SceneRenderer, windowColor: Int = 0) {
        if (!visible) return
        renderer.drawWindow(tileX, tileY, widthTiles, heightTiles, style, windowColor)
    }
}

/**
 * Semantic character portrait widget backed by a reusable cached portrait slot (`0..3`).
 *
 * Spec: `src/face.c` (`StartFace2`).
 */
public class PortraitView(
    /** Reusable renderer portrait slot (`0..3`). */
    public val slot: Int,
    /** 1-based portrait ID (`0` hides the portrait). */
    public var portraitId: Int = 0,
    /** Horizontal center coordinate in pixels. */
    public var centerX: Int = 0,
    /** Top Y coordinate in pixels (may be slightly negative for upper-frame busts). */
    public var topY: Int = 0,
    /** Facing direction ([PortraitFacing.LEFT] mirrors horizontally). */
    public var facing: PortraitFacing = PortraitFacing.LEFT,
    /** Layer priority (`0` frontmost .. `3` backmost). */
    public var priority: Int = 3,
    /** Whether the portrait is visible. */
    public var visible: Boolean = true,
) {
    /** Updates the displayed portrait ID and visibility without allocating. */
    public fun show(portraitId: Int, facing: PortraitFacing = this.facing) {
        this.portraitId = portraitId
        this.facing = facing
        this.visible = portraitId > 0
    }

    /** Hides this portrait. */
    public fun hide() {
        visible = false
    }

    /** Draws this portrait onto [renderer]. Allocates **0 B/frame** once cached. */
    public fun draw(renderer: SceneRenderer) {
        if (!visible || portraitId <= 0) return
        renderer.drawPortrait(slot, portraitId, centerX, topY, facing, priority)
    }
}

/**
 * Smoothly gliding and bobbing FE8 pointing-hand cursor widget.
 *
 * Active mode glides halfway toward the target each consecutive frame (snapping immediately when
 * reappearing after a gap) and bobs horizontally using the 32-frame curve in
 * [HandCursorAsset.DEFAULT_BOB_OFFSETS]. Frozen mode sits motionless slightly closer to the item
 * to mark a secondary selection (such as the picked slot during a trade).
 *
 * Spec: `src/uiutils.c` (`DisplayUiHand`, `DisplayFrozenUiHand`).
 */
public class HandCursor(
    private val bobOffsets: IntArray = HandCursorAsset.DEFAULT_BOB_OFFSETS,
) {
    /** Smoothed X coordinate before bobbing offset. */
    public var smoothX: Int = 0
        private set

    /** Smoothed Y coordinate. */
    public var smoothY: Int = 0
        private set

    /** Last clock frame at which the active hand was rendered. */
    public var lastClock: Int = NO_CLOCK
        private set

    /** Target X position in pixels. */
    public var targetX: Int = 0
        private set

    /** Target Y position in pixels. */
    public var targetY: Int = 0
        private set

    /** When true, draws motionless at ([targetX] - 12, [targetY]) without gliding or bobbing. */
    public var frozen: Boolean = false
        private set

    /** Whether the hand cursor is currently shown. */
    public var visible: Boolean = false
        private set

    /** Layer priority passed to [SceneRenderer.drawHandCursor] (`0` = frontmost). */
    public var priority: Int = 0

    /** Moves the animated pointing hand toward ([x], [y]) for frame [clock]. */
    public fun moveTo(x: Int, y: Int, clock: Int) {
        frozen = false
        visible = true
        targetX = x
        targetY = y
        if (lastClock == clock - 1) {
            smoothX = (x + smoothX) shr 1
            smoothY = (y + smoothY) shr 1
        } else {
            smoothX = x
            smoothY = y
        }
        lastClock = clock
    }

    /** Positions a motionless secondary hand at ([x], [y]). */
    public fun showFrozen(x: Int, y: Int) {
        frozen = true
        visible = true
        targetX = x
        targetY = y
        smoothX = x
        smoothY = y
        lastClock = NO_CLOCK
    }

    /** Hides this cursor so its next [moveTo] snaps cleanly to the new target. */
    public fun hide() {
        visible = false
        lastClock = NO_CLOCK
    }

    /** Returns the final drawn top-left X coordinate for frame [clock]. */
    public fun drawnX(clock: Int): Int =
        if (frozen) {
            targetX - FROZEN_OFFSET_X
        } else {
            smoothX + bobOffsets[clock and (bobOffsets.size - 1)] - ACTIVE_OFFSET_X
        }

    /** Returns the final drawn top-left Y coordinate. */
    public fun drawnY(): Int = if (frozen) targetY else smoothY

    /** Renders the cursor via [renderer] using [clock] for horizontal bobbing. */
    public fun draw(renderer: SceneRenderer, clock: Int) {
        if (!visible) return
        renderer.drawHandCursor(drawnX(clock), drawnY(), priority)
    }

    /** Layout constants matching FE8's pointing hand. */
    public companion object {
        /** Sentinel clock value indicating the cursor was not drawn on the previous frame. */
        public const val NO_CLOCK: Int = Int.MIN_VALUE

        /** Base leftward offset in pixels of the animated pointing hand. */
        public const val ACTIVE_OFFSET_X: Int = 14

        /** Base leftward offset in pixels of the frozen secondary pointing hand. */
        public const val FROZEN_OFFSET_X: Int = 12
    }
}

/**
 * Pre-allocated mutable display slot representing one visible row inside an [ItemList].
 *
 * Reused across frames so updating list contents allocates **0 B/frame**.
 */
public class ItemRow {
    /** Item ID (`0` when empty). */
    public var itemId: Int = 0

    /** Display name text. */
    public var name: String = ""

    /** Remaining uses (`0` → `"0"`; `< 0` or `0xFF` → `"--"`, matching `PutNumberOrBlank`). */
    public var uses: Int = 0

    /** Icon sheet index (`-1` hides the icon). */
    public var iconId: Int = -1

    /** Icon palette bank (`0` or `1`). */
    public var iconPaletteBank: Int = 0

    /** Whether this item is usable/highlighted (false renders gray text & uses). */
    public var usable: Boolean = true

    /** Whether this row is currently selected/highlighted with a hover bar. */
    public var selected: Boolean = false

    /** True when this slot holds no item. */
    public val isEmpty: Boolean get() = itemId == 0

    /** Updates all fields in place without allocating. */
    public fun set(
        itemId: Int,
        name: String,
        uses: Int,
        iconId: Int,
        usable: Boolean = true,
        selected: Boolean = false,
        iconPaletteBank: Int = 0,
    ) {
        this.itemId = itemId
        this.name = name
        this.uses = uses
        this.iconId = iconId
        this.usable = usable
        this.selected = selected
        this.iconPaletteBank = iconPaletteBank
    }

    /** Clears this row back to empty. */
    public fun clear() {
        itemId = 0
        name = ""
        uses = 0
        iconId = -1
        iconPaletteBank = 0
        usable = true
        selected = false
    }
}

/**
 * Pre-allocated vertical item list widget suitable for unit inventories, trade panels, shops,
 * and convoy lists.
 *
 * Each row renders an optional selection highlight bar, a 16×16 item icon, variable-width item
 * name, and right-aligned remaining-uses count (`PutNumberOrBlank` semantics).
 *
 * Spec: `src/prep_itemtrade.c` (`DrawPrepScreenItems`).
 */
public class ItemList(
    /** Left X coordinate in pixels where row icons begin. */
    public var xPx: Int,
    /** Top Y coordinate in pixels of row 0. */
    public var yPx: Int,
    /** Width of the list content area in pixels (used for right-aligned uses & hit-testing). */
    public var widthPx: Int = DEFAULT_WIDTH_PX,
    /** Maximum number of visible rows pre-allocated for this list. */
    public val maxRows: Int = DEFAULT_MAX_ROWS,
    /** Vertical spacing in pixels between rows (`16` = 2 tiles, matching FE8). */
    public val rowHeightPx: Int = DEFAULT_ROW_HEIGHT_PX,
) {
    private val rows: Array<ItemRow> = Array(maxRows) { ItemRow() }

    /** Number of populated rows (`0..maxRows`). */
    public var count: Int = 0
        private set

    /** Returns the pre-allocated [ItemRow] at [index]. */
    public fun row(index: Int): ItemRow = rows[index]

    /** Updates row [index] in place, expanding [count] if needed. Allocates **0 B**. */
    public fun setRow(
        index: Int,
        itemId: Int,
        name: String,
        uses: Int,
        iconId: Int,
        usable: Boolean = true,
        selected: Boolean = false,
        iconPaletteBank: Int = 0,
    ) {
        rows[index].set(itemId, name, uses, iconId, usable, selected, iconPaletteBank)
        if (index + 1 > count) count = index + 1
    }

    /** Marks only [selectedIndex] as highlighted (or none when `-1`). */
    public fun setSelectedIndex(selectedIndex: Int) {
        for (i in 0 until maxRows) {
            rows[i].selected = (i == selectedIndex)
        }
    }

    /** Clears all rows and resets [count] to `0` without allocating. */
    public fun clear() {
        for (i in 0 until maxRows) {
            rows[i].clear()
        }
        count = 0
    }

    /** Returns the top Y pixel coordinate of row [index]. */
    public fun rowY(index: Int): Int = yPx + index * rowHeightPx

    /** Returns the anchor X pixel coordinate where a [HandCursor] points for this list. */
    public fun cursorAnchorX(): Int = xPx

    /**
     * Hit-tests logical pixel ([px], [py]) against visible rows (including the trailing empty
     * slot when [allowEmptySlot] is true). Returns the row index or `-1`.
     */
    public fun hitTestRow(px: Int, py: Int, allowEmptySlot: Boolean = false): Int {
        if (px < xPx || px >= xPx + widthPx) return -1
        val limit = if (allowEmptySlot && count < maxRows) count + 1 else count
        for (i in 0 until limit) {
            val ry = rowY(i)
            if (py >= ry && py < ry + rowHeightPx) return i
        }
        return -1
    }

    /** Draws all populated rows (and any selected highlight bar, incl. a trailing empty slot). */
    public fun draw(renderer: SceneRenderer) {
        for (i in 0 until maxRows) {
            val r = rows[i]
            val ry = rowY(i)
            if (r.selected && widthPx > ICON_TEXT_GAP_PX) {
                renderer.drawHighlightBar(
                    xPx = xPx + ICON_TEXT_GAP_PX,
                    yPx = ry,
                    widthPx = widthPx - ICON_TEXT_GAP_PX,
                    heightPx = rowHeightPx,
                )
            }
            if (r.isEmpty) continue
            if (r.iconId >= 0) {
                renderer.drawIcon(xPx, ry, r.iconId, r.iconPaletteBank)
            }
            val textColor = if (r.usable) TextColor.WHITE else TextColor.GRAY
            val usesColor = if (r.usable) TextColor.BLUE else TextColor.GRAY
            renderer.drawText(
                xPx = xPx + ICON_TEXT_GAP_PX,
                yPx = ry,
                text = r.name,
                color = textColor,
            )
            renderer.drawNumberOrBlank(
                rightXpx = xPx + widthPx,
                yPx = ry,
                value = r.uses,
                color = usesColor,
            )
        }
    }

    /** Default FE8 item-panel layout constants. */
    public companion object {
        /** Standard unit inventory size. */
        public const val DEFAULT_MAX_ROWS: Int = 5

        /** Standard two-tile row spacing in pixels. */
        public const val DEFAULT_ROW_HEIGHT_PX: Int = 16

        /** Standard horizontal space reserved for a 16×16 icon before the item name. */
        public const val ICON_TEXT_GAP_PX: Int = 16

        /** Standard trade/prep item panel content width in pixels (11.5 tiles = 92 px). */
        public const val DEFAULT_WIDTH_PX: Int = 92
    }
}

/**
 * Full-screen fade-in / fade-out controller using FE8's 0..16 brightness scale (`EVY`).
 *
 * `level == 0` is fully visible; `level == 16` is completely faded to [target].
 *
 * Spec: `src/hardware.c` (`ColorFade`), `src/hardware.c` (`BLDY`).
 */
public class ScreenFade {
    /** Current fade target color. */
    public var target: FadeTarget = FadeTarget.NONE
        private set

    /** Current fade intensity in `0..MAX_LEVEL` (`0` = clear, `16` = solid target color). */
    public var level: Int = 0
        private set

    /** True while fading from opaque (`16`) toward clear (`0`). */
    public var isFadingIn: Boolean = false
        private set

    /** True while fading from clear (`0`) toward opaque (`16`). */
    public var isFadingOut: Boolean = false
        private set

    /** True when neither a fade-in nor a fade-out is currently advancing. */
    public val isDone: Boolean get() = !isFadingIn && !isFadingOut

    private var stepPerTick: Int = 1
    private var tickInterval: Int = 1
    private var tickCounter: Int = 0

    /** Starts fading from fully faded ([MAX_LEVEL]) to clear (`0`). */
    public fun startFadeIn(
        target: FadeTarget = FadeTarget.BLACK,
        stepPerTick: Int = 1,
        tickInterval: Int = 1,
    ) {
        this.target = target
        this.level = MAX_LEVEL
        this.stepPerTick = stepPerTick.coerceAtLeast(1)
        this.tickInterval = tickInterval.coerceAtLeast(1)
        this.tickCounter = 0
        this.isFadingIn = true
        this.isFadingOut = false
    }

    /** Starts fading from clear (`0`) to fully faded ([MAX_LEVEL]). */
    public fun startFadeOut(
        target: FadeTarget = FadeTarget.BLACK,
        stepPerTick: Int = 1,
        tickInterval: Int = 1,
    ) {
        this.target = target
        this.level = 0
        this.stepPerTick = stepPerTick.coerceAtLeast(1)
        this.tickInterval = tickInterval.coerceAtLeast(1)
        this.tickCounter = 0
        this.isFadingOut = true
        this.isFadingIn = false
    }

    /** Immediately clears any active fade. */
    public fun clear() {
        target = FadeTarget.NONE
        level = 0
        isFadingIn = false
        isFadingOut = false
        tickCounter = 0
    }

    /** Immediately snaps to fully faded in [target]. */
    public fun holdOpaque(target: FadeTarget = FadeTarget.BLACK) {
        this.target = target
        this.level = MAX_LEVEL
        this.isFadingIn = false
        this.isFadingOut = false
        this.tickCounter = 0
    }

    /** Advances the active fade by one 59.73 Hz tick. Allocates **0 B**. */
    public fun step() {
        if (isDone) return
        tickCounter++
        if (tickCounter < tickInterval) return
        tickCounter = 0
        if (isFadingIn) {
            level = (level - stepPerTick).coerceAtLeast(0)
            if (level == 0) {
                isFadingIn = false
                target = FadeTarget.NONE
            }
        } else if (isFadingOut) {
            level = (level + stepPerTick).coerceAtMost(MAX_LEVEL)
            if (level == MAX_LEVEL) {
                isFadingOut = false
            }
        }
    }

    /** Applies the current fade level to [renderer]. */
    public fun apply(renderer: SceneRenderer) {
        if (level <= 0 || target == FadeTarget.NONE) {
            renderer.setFade(FadeTarget.NONE, 0)
        } else {
            renderer.setFade(target, level)
        }
    }

    /** Constants for [ScreenFade]. */
    public companion object {
        /** Maximum brightness fade intensity (matching GBA 5-bit `EVY` = 16). */
        public const val MAX_LEVEL: Int = 16
    }
}
