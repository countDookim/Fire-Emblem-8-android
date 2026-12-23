package fe8.game.unitlist

import fe8.game.RomView
import fe8.game.bm.UnitSprites
import fe8.game.bm.UnitSpritesOam
import fe8.game.scene.IntSupplier
import fe8.game.ui.MenuScrollBar
import fe8.game.ui.UiHand
import gbafe.core.time.GameClock
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.name
import gbafe.proc.ProcScripts.repeat
import gbafe.render.BgHardware
import gbafe.render.SpriteLayers
import gbafe.render.SpriteObject

/**
 * Per-proc state of `ProcScr_bmview` (`struct UnitListScreenSpritesProc` in
 * `include/unitlistscreen.h`).
 */
public class UnitListSpritesState {
    /** `unk_2c` (+0x2C): parent `UnitListScreenProc` state. */
    public var parentState: UnitListState? = null

    /** `unk_34` (+0x34): child `ProcScr_menu_scroll` proc. */
    public var scrollBarProc: Proc? = null

    /** `unk_38` (+0x38, u16): previous-frame vertical pixel scroll offset. */
    public var prevScrollOff: Int = 0

    /** `unk_3a` (+0x3A, u8): non-zero while vertical scroll clipping is active. */
    public var isScrolling: Int = 0

    /** `unk_3b` (+0x3B, u8): sort-arrow vertical bob animation counter. */
    public var arrowBobClock: Int = 0

    /** `unk_3c` (+0x3C, u8): row-highlight palette glow phase counter. */
    public var glowClock: Int = 0

    /** `unk_3e` (+0x3E, s16): left spinning page-turn arrow X coordinate. */
    public var leftArrowX: Int = 0

    /** `unk_40` (+0x40, s16): right spinning page-turn arrow X coordinate. */
    public var rightArrowX: Int = 0

    /** `unk_42` (+0x42, s16): left spinning page-turn arrow rotation accumulator. */
    public var leftArrowPhase: Int = 0

    /** `unk_44` (+0x44, s16): right spinning page-turn arrow rotation accumulator. */
    public var rightArrowPhase: Int = 0

    /** `unk_46` (+0x46, s16): left spinning page-turn arrow rotation step (`4..31`). */
    public var leftArrowSpeed: Int = 0

    /** `unk_48` (+0x48, s16): right spinning page-turn arrow rotation step (`4..31`). */
    public var rightArrowSpeed: Int = 0

    /** Resets all proc fields to zero/null. */
    public fun reset() {
        parentState = null
        scrollBarProc = null
        prevScrollOff = 0
        isScrolling = 0
        arrowBobClock = 0
        glowClock = 0
        leftArrowX = 0
        rightArrowX = 0
        leftArrowPhase = 0
        rightArrowPhase = 0
        leftArrowSpeed = 0
        rightArrowSpeed = 0
    }
}

/**
 * Unit-list child sprite proc `ProcScr_bmview` (`IS-5d`, `src/unitlistscreen.c`):
 * [init] (`UnitListScreenSprites_Init`), [main] (`UnitListScreenSprites_Main`),
 * [dummy] (`UnitListScreenSprites_Dummy`), and [script] (`ProcScr_bmview`).
 *
 * All sprite objects, [ProcFunc] callbacks, and state buffers are pre-allocated once so steady-state
 * frames perform zero heap allocations.
 */
public class UnitListSprites(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val hardware: BgHardware,
    private val keys: KeyStatus,
    private val sprites: SpriteLayers,
    private val uiHand: UiHand,
    private val menuScrollBar: MenuScrollBar,
    private val unitSprites: UnitSprites,
    private val unitSpritesOam: UnitSpritesOam,
    private val unitListState: UnitListState,
    private val clockSource: GameClock? = null,
    private val gameClock: IntSupplier = IntSupplier { 0 },
    /** Mutable child sprite proc state. */
    public val state: UnitListSpritesState = UnitListSpritesState(),
) {
    private val sortArrowSprite: SpriteObject = rom.objN(SPRITE_SORT_ARROW)
    private val rowBarSprite: SpriteObject = rom.objN(SPRITE_ROW_BAR)
    private val pageBannerSprites: Array<SpriteObject> = Array(PAGE_BANNER_COUNT) {
        rom.objN(rom.u32(SPRITE_ARRAY_PAGE_BANNERS + it * 4))
    }
    private val object8x8: SpriteObject = rom.objN(OBJECT_8X8)
    private val object8x8HFlipped: SpriteObject = rom.objN(OBJECT_8X8_HFLIPPED)

    private val initFunc = ProcFunc { init(it) }
    private val mainFunc = ProcFunc { main(it) }
    private val dummyFunc = ProcFunc { dummy() }

    /**
     * Child sprite proc script for the unit list screen (`ProcScr_bmview` at `0x08A17B08`).
     *
     * Transcribed from src/unitlistscreen.c: ProcScr_bmview (not verified: data tables are not
     * in decomp_functions.tsv; Init and Main lifecycle across f1275..1530 and f1586..1637 are
     * verified in UnitListSpritesAndStatReturnDifferentialTest)
     */
    public val script: ProcScript = ProcScript(
        "ProcScr_bmview",
        listOf(
            name("bmview"),
            call(initFunc),
            repeat(mainFunc),
            call(dummyFunc),
            end(),
        ),
        newState = { state.apply { reset() } },
    )

    /**
     * Initializes `ProcScr_bmview` state, spawns the child `ProcScr_menu_scroll`, syncs the unit
     * sprite sheet, initializes spinning arrow positions/speeds, and decompresses
     * `gImg_UiSpinningArrow_Horizontal` into OBJ VRAM (`0x06010280`).
     *
     * Ported from src/unitlistscreen.c: UnitListScreenSprites_Init
     */
    public fun init(proc: Proc) {
        val st = procState(proc)
        val parent = (proc.parent?.state as? UnitListState) ?: unitListState
        st.parentState = parent
        st.arrowBobClock = 0
        st.glowClock = 0
        st.prevScrollOff = parent.yScrollOff and U16_MASK
        st.isScrolling = 0

        st.scrollBarProc = menuScrollBar.startMenuScrollBar(proc)
        menuScrollBar.putMenuScrollBarAt(SCROLL_BAR_X, SCROLL_BAR_Y)
        menuScrollBar.updateMenuScrollBarConfig(
            SCROLL_BAR_SEGMENTS,
            parent.yScrollOff,
            parent.sortedUnitCount,
            VISIBLE_ROWS,
        )
        menuScrollBar.initMenuScrollBarImg(SCROLL_BAR_VRAM_CHR, SCROLL_BAR_PAL)

        unitSprites.forceSyncUnitSpriteSheet()

        st.leftArrowX = LEFT_ARROW_REST_X
        st.rightArrowX = RIGHT_ARROW_REST_X
        st.rightArrowPhase = 0
        st.leftArrowPhase = 0
        st.rightArrowSpeed = ARROW_REST_SPEED
        st.leftArrowSpeed = ARROW_REST_SPEED

        rom.decompressInto(IMG_UI_SPINNING_ARROW_H, hardware.vram, VRAM_SPINNING_ARROW_OFF)
    }

    /**
     * Per-frame sprite draw and palette glow update for the unit list screen: draws the bobbing
     * sort-direction arrow, active page banner, menu scroll bar config, header `UiHand` or row
     * highlight bar, `gPaletteBuffer[0x19E]` row glow, visible `PutUnitSprite` figures, and
     * bouncing left/right spinning page-turn arrows.
     *
     * Partially ported from src/unitlistscreen.c: UnitListScreenSprites_Main
     *
     * Verified: Pages `1..3` (`MODE_FIELD`), sort direction `0` and `1`, list row cursor `0..1`,
     * header cursor `UiHand`, `LEFT`/`RIGHT` arrow bounce, `PutUnitSprite` for Eirika/Seth, and
     * steady-state `gPaletteBuffer[0x19E]` glow.
     * Excluded/Unverified: scroll clipping (`sub_8090514` when `prevScrollOff != yScrollOff` or
     * `yScrollOff % 16 != 0` or `isScrolling != 0`), `MODE_SOLOANIM` hidden arrows, `page ==
     * maxPages` hidden right arrow, and `sortedUnitCount > 6` scrolling unit rows.
     */
    public fun main(proc: Proc) {
        val st = procState(proc)
        val parent = st.parentState ?: unitListState
        val clock = now()

        val sortArrowX = if (parent.sortDir == 0) SORT_ARROW_X else SORT_ARROW_X + OAM1_VFLIP
        val sortArrowY = SORT_ARROW_BOB_OFFSETS[(st.arrowBobClock / 8) % 4] + SORT_ARROW_BASE_Y
        sprites.putExt(SORT_ARROW_LAYER, sortArrowX, sortArrowY, sortArrowSprite, OAM2_PAL_9)

        sprites.putExt(
            BANNER_AND_BAR_LAYER,
            PAGE_BANNER_X,
            PAGE_BANNER_Y,
            pageBannerSprites[parent.page],
            OAM2_PAL_9,
        )

        menuScrollBar.updateMenuScrollBarConfig(
            SCROLL_BAR_SEGMENTS,
            parent.yScrollOff,
            parent.sortedUnitCount,
            VISIBLE_ROWS,
        )

        if (parent.listState >= UnitListState.STATE_HEADER) {
            val colX = UnitListPages.FIELDS[parent.page][parent.colCursor].xColumn
            uiHand.displayUiHand(colX, parent.rowCursor * ROW_HEIGHT_PX + HAND_BASE_Y, clock)
        } else {
            sprites.putExt(
                BANNER_AND_BAR_LAYER,
                ROW_BAR_X,
                parent.rowCursor * ROW_HEIGHT_PX + ROW_BAR_BASE_Y,
                rowBarSprite,
                OAM2_PAL_9,
            )
        }

        if (st.prevScrollOff != parent.yScrollOff || (parent.yScrollOff % ROW_HEIGHT_PX) != 0) {
            hardware.palette[PAL_ROW_GLOW_IDX] = parent.rowGlowColors[ROW_GLOW_SCROLL_IDX]
            hardware.enablePaletteSync()

            st.glowClock = GLOW_SCROLL_RESET
            st.prevScrollOff = parent.yScrollOff and U16_MASK

            if (st.isScrolling == 0) {
                error("sub_8090514 is excluded in IS-5d")
            }
        } else {
            hardware.palette[PAL_ROW_GLOW_IDX] = parent.rowGlowColors[(st.glowClock / 4) and 0xF]
            hardware.enablePaletteSync()

            if (st.isScrolling == 1) {
                error("sub_8090514 is excluded in IS-5d")
            }
        }

        unitSprites.forceSyncUnitSpriteSheet()

        val firstRow = st.prevScrollOff / ROW_HEIGHT_PX
        val yFrac = -(st.prevScrollOff % ROW_HEIGHT_PX)
        var i = 0
        while (i < VISIBLE_ROWS && i + firstRow < parent.sortedUnitCount) {
            unitSpritesOam.putUnitSprite(
                UNIT_SPRITE_LAYER,
                UNIT_SPRITE_X,
                UNIT_SPRITE_BASE_Y + i * ROW_HEIGHT_PX + yFrac,
                parent.sortedUnits[i + firstRow].unitId,
            )
            i++
        }
        if (st.isScrolling != 0 && i + firstRow < parent.sortedUnitCount) {
            unitSpritesOam.putUnitSprite(
                UNIT_SPRITE_LAYER,
                UNIT_SPRITE_X,
                UNIT_SPRITE_BASE_Y + i * ROW_HEIGHT_PX + yFrac,
                parent.sortedUnits[i + firstRow].unitId,
            )
        }

        if ((keys.newKeys and DPAD_LEFT) != 0) {
            st.leftArrowSpeed = ARROW_BOUNCE_SPEED
            st.leftArrowX = LEFT_ARROW_BOUNCE_X
        }
        if ((keys.newKeys and DPAD_RIGHT) != 0) {
            st.rightArrowSpeed = ARROW_BOUNCE_SPEED
            st.rightArrowX = RIGHT_ARROW_BOUNCE_X
        }

        st.leftArrowPhase = (st.leftArrowPhase + st.leftArrowSpeed).toShort().toInt()
        st.rightArrowPhase = (st.rightArrowPhase + st.rightArrowSpeed).toShort().toInt()

        if (st.leftArrowSpeed > ARROW_REST_SPEED) {
            st.leftArrowSpeed--
        }
        if (st.rightArrowSpeed > ARROW_REST_SPEED) {
            st.rightArrowSpeed--
        }

        if ((clock and 3) == 0) {
            if (st.leftArrowX < LEFT_ARROW_REST_X) {
                st.leftArrowX++
            }
            if (st.rightArrowX > RIGHT_ARROW_REST_X) {
                st.rightArrowX--
            }
        }

        if (parent.page > 1 && parent.mode != UnitListState.MODE_SOLOANIM) {
            val frame = ((st.leftArrowPhase and U16_MASK) ushr 5) % SPINNING_ARROW_FRAMES
            sprites.put(
                SPINNING_ARROW_LAYER,
                st.leftArrowX,
                SPINNING_ARROW_TOP_Y,
                object8x8,
                frame + SPINNING_ARROW_TOP_OAM2,
            )
            sprites.put(
                SPINNING_ARROW_LAYER,
                st.leftArrowX,
                SPINNING_ARROW_BOT_Y,
                object8x8,
                frame + SPINNING_ARROW_BOT_OAM2,
            )
        }

        if (parent.page < parent.maxPages && parent.mode != UnitListState.MODE_SOLOANIM) {
            val frame = ((st.rightArrowPhase and U16_MASK) ushr 5) % SPINNING_ARROW_FRAMES
            sprites.put(
                SPINNING_ARROW_LAYER,
                st.rightArrowX,
                SPINNING_ARROW_TOP_Y,
                object8x8HFlipped,
                frame + SPINNING_ARROW_TOP_OAM2,
            )
            sprites.put(
                SPINNING_ARROW_LAYER,
                st.rightArrowX,
                SPINNING_ARROW_BOT_Y,
                object8x8HFlipped,
                frame + SPINNING_ARROW_BOT_OAM2,
            )
        }

        st.arrowBobClock = (st.arrowBobClock + 1) and U8_MASK
        st.glowClock = (st.glowClock + 1) and U8_MASK
    }

    /**
     * No-op call step placed after `PROC_REPEAT(UnitListScreenSprites_Main)` in [script].
     *
     * Ported from src/unitlistscreen.c: UnitListScreenSprites_Dummy
     */
    public fun dummy() {}

    private fun now(): Int {
        val source = clockSource
        return if (source != null) source.frames.toInt() else gameClock()
    }

    private fun procState(proc: Proc): UnitListSpritesState =
        (proc.state as? UnitListSpritesState) ?: state

    /** ROM addresses, sprite coordinates, and OAM bit constants for `ProcScr_bmview`. */
    public companion object {
        /** ROM address of `Sprite_08A17B64` (sort direction arrow). */
        public const val SPRITE_SORT_ARROW: Int = 0x08A17B64

        /** ROM address of `Sprite_08A17B6C` (active row highlight bar). */
        public const val SPRITE_ROW_BAR: Int = 0x08A17B6C

        /** ROM address of `gSpriteArray_08A17C20` (10 page banner sprite pointers). */
        public const val SPRITE_ARRAY_PAGE_BANNERS: Int = 0x08A17C20

        /** ROM address of `gObject_8x8`. */
        public const val OBJECT_8X8: Int = 0x08590F44

        /** ROM address of `gObject_8x8_HFlipped`. */
        public const val OBJECT_8X8_HFLIPPED: Int = 0x08590FBC

        /** ROM address of `gImg_UiSpinningArrow_Horizontal`. */
        public const val IMG_UI_SPINNING_ARROW_H: Int = 0x08A1C7D8

        private val SORT_ARROW_BOB_OFFSETS = intArrayOf(0, 1, 2, 1)

        private const val PAGE_BANNER_COUNT = 10
        private const val VRAM_SPINNING_ARROW_OFF = 0x10280

        private const val SCROLL_BAR_X = 224
        private const val SCROLL_BAR_Y = 64
        private const val SCROLL_BAR_SEGMENTS = 10
        private const val SCROLL_BAR_VRAM_CHR = 0x7200
        private const val SCROLL_BAR_PAL = 1
        private const val VISIBLE_ROWS = 6
        private const val ROW_HEIGHT_PX = 16

        private const val SORT_ARROW_LAYER = 0xB
        private const val SORT_ARROW_X = 226
        private const val SORT_ARROW_BASE_Y = 7
        private const val OAM1_VFLIP = 1 shl 13
        private const val OAM2_PAL_9 = 9 shl 12

        private const val BANNER_AND_BAR_LAYER = 0xD
        private const val PAGE_BANNER_X = 0x10
        private const val PAGE_BANNER_Y = 8
        private const val ROW_BAR_X = 4
        private const val ROW_BAR_BASE_Y = 0x40
        private const val HAND_BASE_Y = 40

        private const val PAL_ROW_GLOW_IDX = 0x19E
        private const val ROW_GLOW_SCROLL_IDX = 8
        private const val GLOW_SCROLL_RESET = 32

        private const val UNIT_SPRITE_LAYER = 4
        private const val UNIT_SPRITE_X = 8
        private const val UNIT_SPRITE_BASE_Y = 56

        private const val DPAD_RIGHT = 0x0010
        private const val DPAD_LEFT = 0x0020

        private const val LEFT_ARROW_REST_X = 7
        private const val RIGHT_ARROW_REST_X = 225
        private const val LEFT_ARROW_BOUNCE_X = 1
        private const val RIGHT_ARROW_BOUNCE_X = 0xE7
        private const val ARROW_REST_SPEED = 4
        private const val ARROW_BOUNCE_SPEED = 0x1F

        private const val SPINNING_ARROW_LAYER = 0
        private const val SPINNING_ARROW_TOP_Y = 40
        private const val SPINNING_ARROW_BOT_Y = 48
        private const val SPINNING_ARROW_FRAMES = 6
        private const val SPINNING_ARROW_TOP_OAM2 = 0x14 + (1 shl 10) + (1 shl 12)
        private const val SPINNING_ARROW_BOT_OAM2 = 0x1A + (1 shl 10) + (1 shl 12)

        private const val U8_MASK = 0xFF
        private const val U16_MASK = 0xFFFF
    }
}
