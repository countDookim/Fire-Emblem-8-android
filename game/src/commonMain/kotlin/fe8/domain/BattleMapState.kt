package fe8.domain

import fe8.domain.map.MapCamera

/**
 * Transient runtime state for the active chapter map screen (camera, cursor, locks, and
 * per-move action flags), replacing raw `BmSt`.
 *
 * Pre-allocated and mutated in place with **0 B/frame** steady-state allocations.
 *
 * Spec: `include/types.h` (`struct BmSt`), `src/bmio.c` (`ClearBattleMapState`), `src/bm.c`.
 */
public class BattleMapState : MapCamera {
    /** Set when the main loop finishes a frame and cleared on the next VBlank tick. */
    public var mainLoopEnded: Boolean = false

    /** Re-entrant game-logic lock depth (`> 0` pauses map logic). */
    public var logicLockCount: Int = 0

    /** Re-entrant map-display suspend depth (`> 0` pauses map rendering). */
    public var gfxSuspendCount: Int = 0

    /** Bitmask of [BattleMapFlag] transient state flags. */
    public var flagsMask: Int = 0

    /** Current camera left edge in map pixels. */
    override var cameraX: Int = 0

    /** Current camera top edge in map pixels. */
    override var cameraY: Int = 0

    /** Camera left edge at the previous map redraw. */
    public var cameraPrevX: Int = 0

    /** Camera top edge at the previous map redraw. */
    public var cameraPrevY: Int = 0

    /** Active map cursor column in tiles. */
    public var cursorX: Int = 0

    /** Active map cursor row in tiles. */
    public var cursorY: Int = 0

    /** Cursor tile column from the previous unit-info refresh (`-1` forces refresh). */
    public var cursorPrevX: Int = 0

    /** Cursor tile row from the previous unit-info refresh. */
    public var cursorPrevY: Int = 0

    /** Target cursor X in map pixels (used to anchor pop-up menus). */
    public var cursorTargetX: Int = 0

    /** Target cursor Y in map pixels. */
    public var cursorTargetY: Int = 0

    /** Rendered cursor sprite X in map pixels. */
    public var cursorDisplayX: Int = 0

    /** Rendered cursor sprite Y in map pixels. */
    public var cursorDisplayY: Int = 0

    /** Tile column at the top-left edge of the visible map viewport. */
    public var mapRenderOriginX: Int = 0

    /** Tile row at the top-left edge of the visible map viewport. */
    public var mapRenderOriginY: Int = 0

    /** Maximum valid [cameraX] in map pixels. */
    override var cameraMaxX: Int = 0

    /** Maximum valid [cameraY] in map pixels. */
    override var cameraMaxY: Int = 0

    /** Temporary item displayed by the active unit menu entry (e.g., Dance). */
    public var menuTempItem: ItemStack = ItemStack.EMPTY

    /** Item queued to be sent to the supply convoy (`ItemStack.EMPTY` if none). */
    public var pendingConvoyItem: ItemStack = ItemStack.EMPTY

    /** Horizontal sub-tile offset (0..15) during stepped camera scrolling. */
    override var stepScrollOffsetX: Int = 0

    /** Vertical sub-tile offset (0..15) during stepped camera scrolling. */
    override var stepScrollOffsetY: Int = 0

    /** Horizontal per-frame pixel step during stepped camera scrolling. */
    override var stepScrollDeltaX: Int = 0

    /** Vertical per-frame pixel step during stepped camera scrolling. */
    override var stepScrollDeltaY: Int = 0

    /** First alpha weight (of 16) for scanline-band blend pair A. */
    public var altBlendACa: Int = 0

    /** Second alpha weight (of 16) for scanline-band blend pair A. */
    public var altBlendACb: Int = 0

    /** First alpha weight (of 16) for scanline-band blend pair B. */
    public var altBlendBCa: Int = 0

    /** Second alpha weight (of 16) for scanline-band blend pair B. */
    public var altBlendBCb: Int = 0

    /** True immediately after restoring a chapter from a suspend save. */
    public var justResumed: Boolean = false

    /** Bitmask of [TakenActionFlag] actions already performed during the current unit move. */
    public var takenActionMask: Int = 0

    /** Counter toggling which danger-zone overlay range is drawn. */
    public var dangerZoneSwapCount: Int = 0

    /**
     * Initial hovered item slot when opening Trade (`0` after [clearForChapterStart], or
     * [NO_TRADE_SLOT] / `-1` once set by `UnitBeginAction`).
     *
     * Spec: `src/bmio.c:964` (`ClearBattleMapState`), `src/bmunit.c:1069` (`UnitBeginAction`).
     */
    public var tradeStartSlot: Int = 0

    /** True when [logicLockCount] is non-zero. */
    public val isLocked: Boolean get() = logicLockCount != 0

    /** True when [gfxSuspendCount] is positive. */
    public val isGfxSuspended: Boolean get() = gfxSuspendCount > 0

    /** Increments [logicLockCount]. */
    public fun lockGame() {
        logicLockCount++
    }

    /** Decrements [logicLockCount]. */
    public fun unlockGame() {
        logicLockCount--
    }

    /** Increments [gfxSuspendCount]. */
    public fun suspendGfx() {
        gfxSuspendCount++
    }

    /** Decrements [gfxSuspendCount]. */
    public fun resumeGfx() {
        gfxSuspendCount--
    }

    /** Returns true if [flag] is set in [flagsMask]. */
    public fun hasFlag(flag: BattleMapFlag): Boolean = (flagsMask and flag.mask) != 0

    /** Sets [flag] in [flagsMask]. */
    public fun addFlag(flag: BattleMapFlag) {
        flagsMask = flagsMask or flag.mask
    }

    /** Clears [flag] from [flagsMask]. */
    public fun removeFlag(flag: BattleMapFlag) {
        flagsMask = flagsMask and flag.mask.inv()
    }

    /** Returns true if [action] has been performed during the current unit move. */
    public fun hasTakenAction(action: TakenActionFlag): Boolean =
        (takenActionMask and action.mask) != 0

    /** Marks [action] as performed during the current unit move. */
    public fun markActionTaken(action: TakenActionFlag) {
        takenActionMask = takenActionMask or action.mask
    }

    /** Clears all per-move [TakenActionFlag] bits. */
    public fun clearTakenActions() {
        takenActionMask = 0
    }

    /** Sets the tile cursor coordinates [x], [y]. */
    public fun setCursorPosition(x: Int, y: Int) {
        cursorX = x
        cursorY = y
    }

    /** Sets the camera top-left pixel coordinates [x], [y]. */
    public fun setCameraPosition(x: Int, y: Int) {
        cameraX = x
        cameraY = y
    }

    /**
     * Clears transient battle-map state when starting a new chapter while preserving
     * [logicLockCount], matching `ClearBattleMapState`.
     *
     * Spec: `src/bmio.c` (`ClearBattleMapState`).
     */
    public fun clearForChapterStart() {
        val savedLock = logicLockCount
        clearAll()
        logicLockCount = savedLock
    }

    /** Resets every field including [logicLockCount] and [gfxSuspendCount]. */
    public fun clearAll() {
        mainLoopEnded = false
        logicLockCount = 0
        gfxSuspendCount = 0
        flagsMask = 0
        cameraX = 0
        cameraY = 0
        cameraPrevX = 0
        cameraPrevY = 0
        cursorX = 0
        cursorY = 0
        cursorPrevX = 0
        cursorPrevY = 0
        cursorTargetX = 0
        cursorTargetY = 0
        cursorDisplayX = 0
        cursorDisplayY = 0
        mapRenderOriginX = 0
        mapRenderOriginY = 0
        cameraMaxX = 0
        cameraMaxY = 0
        menuTempItem = ItemStack.EMPTY
        pendingConvoyItem = ItemStack.EMPTY
        stepScrollOffsetX = 0
        stepScrollOffsetY = 0
        stepScrollDeltaX = 0
        stepScrollDeltaY = 0
        altBlendACa = 0
        altBlendACb = 0
        altBlendBCa = 0
        altBlendBCb = 0
        justResumed = false
        takenActionMask = 0
        dangerZoneSwapCount = 0
        tradeStartSlot = 0
    }

    /** Copies all fields from [other] without allocating. */
    public fun copyFrom(other: BattleMapState) {
        mainLoopEnded = other.mainLoopEnded
        logicLockCount = other.logicLockCount
        gfxSuspendCount = other.gfxSuspendCount
        flagsMask = other.flagsMask
        cameraX = other.cameraX
        cameraY = other.cameraY
        cameraPrevX = other.cameraPrevX
        cameraPrevY = other.cameraPrevY
        cursorX = other.cursorX
        cursorY = other.cursorY
        cursorPrevX = other.cursorPrevX
        cursorPrevY = other.cursorPrevY
        cursorTargetX = other.cursorTargetX
        cursorTargetY = other.cursorTargetY
        cursorDisplayX = other.cursorDisplayX
        cursorDisplayY = other.cursorDisplayY
        mapRenderOriginX = other.mapRenderOriginX
        mapRenderOriginY = other.mapRenderOriginY
        cameraMaxX = other.cameraMaxX
        cameraMaxY = other.cameraMaxY
        menuTempItem = other.menuTempItem
        pendingConvoyItem = other.pendingConvoyItem
        stepScrollOffsetX = other.stepScrollOffsetX
        stepScrollOffsetY = other.stepScrollOffsetY
        stepScrollDeltaX = other.stepScrollDeltaX
        stepScrollDeltaY = other.stepScrollDeltaY
        altBlendACa = other.altBlendACa
        altBlendACb = other.altBlendACb
        altBlendBCa = other.altBlendBCa
        altBlendBCb = other.altBlendBCb
        justResumed = other.justResumed
        takenActionMask = other.takenActionMask
        dangerZoneSwapCount = other.dangerZoneSwapCount
        tradeStartSlot = other.tradeStartSlot
    }

    /** Map state constants. */
    public companion object {
        /** Sentinel meaning no initial item slot is selected for Trade. */
        public const val NO_TRADE_SLOT: Int = -1
    }
}
