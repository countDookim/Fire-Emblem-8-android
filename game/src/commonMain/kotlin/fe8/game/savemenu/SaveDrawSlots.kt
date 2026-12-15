package fe8.game.savemenu

import fe8.game.RomView
import fe8.game.mapanim.ApProcs
import fe8.game.scene.IntConsumer
import fe8.game.scene.IntSupplier
import fe8.game.ui.UiHand
import gbafe.core.collections.IntKeyMap
import gbafe.proc.Proc
import gbafe.render.SpriteLayers
import gbafe.render.SpriteObject

/**
 * The `SaveMenuProc` fields (`include/savemenu.h`) that the slot, banner and play-time drawing
 * of `src/savedraw.c` reads, on top of [SaveMenuParent].
 */
public interface SaveDrawSlotsParent : SaveMenuParent {
    /** `jump_label` (+0x2E, `u8`): target proc label (`PL_SAVEMENU_*`). */
    public val jumpLabel: Int

    /**
     * `unk_2f` (+0x2F, `u8` in the decomp): horizontal menu scroll offset (`0` on the main menu
     * list, `0xDC` = 220 once scrolled into the save slot list).
     */
    public val menuXOffset: Int

    /** `main_select` (+0x2B, `u8`): index of the highlighted main menu option. */
    public val mainSelect: Int

    /** `main_options` (+0x30, `u8`): bitfield of the main menu options (`MAIN_MENU_OPTION_*`). */
    public val mainOptions: Int

    /** `unk_31` (+0x31, `u8` in the decomp): number of visible main menu options. */
    public val mainOptionCount: Int

    /** `cursor_slot` (+0x2D, `u8`): static copy-source cursor slot, `0xFF` when none is shown. */
    public val cursorSlot: Int

    /**
     * `cursor_config` (+0x36, `u8`): confirm prompt box cursor state (`0` = hidden, `1` = confirm,
     * `2` = cancel).
     */
    public val cursorConfig: Int

    /**
     * `unk_44` (+0x44, `u16` in the decomp): suspend bookmark dismissal spin angle and reciprocal
     * scale (`0x100` at rest; starts at `0xF0` and decrements by `16` per frame during dismissal).
     */
    public var bookmarkAngleScale: Int

    /**
     * `unk_46` (+0x46, `u16` in the decomp): horizontal scroll offset of the extras menu (`0` when
     * hidden, `0xDC` = 220 when shown, `0x1B8` = 440 when scrolled past to an extras slot select).
     */
    public val extrasXOffset: Int

    /** `played_time[slot]` (+0x48, `int`): play time in frames of save slot [slot]. */
    public fun playedTime(slot: Int): Int

    /** `total_time` (+0x54, `int`): play time in frames of the active suspend save. */
    public val totalTime: Int
}

/**
 * Save slot boxes, banner and play-time sprites of the save menu (`PC-4c1`, `src/savedraw.c`).
 *
 * The slot loop [loopMain] calls the fog scroll, palette cycle and particle steps through
 * parameters because they belong to other tasks (`PC-4c2`).
 *
 * @param layers sprite layers receiving the sprites (`PutSpriteExt`)
 * @param rom ROM view holding the sprite objects and their pointer tables
 * @param cursor owner of the cursor proc targets (`sub_80AB4F4`)
 * @param uiHand the pointing hand (`DisplayUiHand`)
 * @param apProcs suspend bookmark animation procs
 * @param clock `GetGameClock()`, passed to [UiHand.displayUiHand]
 */
public class SaveDrawSlots(
    private val layers: SpriteLayers,
    private val rom: RomView,
    private val cursor: SaveDrawCursor,
    private val uiHand: UiHand,
    private val apProcs: ApProcs,
    private val clock: IntSupplier,
) {
    /**
     * Stand-ins for the part of `sub_80AAF6C` that no capture runs (the extras option list,
     * which needs `sub_80AAC40`) and for `sub_80AB514`; each fails loudly until ported.
     */
    public class Hooks(
        /** `sub_80AAF6C` past its early exit (extras option boxes). */
        public var extraOptions: (Proc) -> Unit = { error("sub_80AAF6C body not ported") },
        /** `sub_80AB514(1, y, proc)`: the static second cursor. */
        public var staticCursor: (Int, Proc) -> Unit = { _, _ -> error("sub_80AB514 not ported") },
    )

    /** Replaceable not-yet-ported parts, see [Hooks]. */
    public val hooks: Hooks = Hooks()

    private val sprites = IntKeyMap<SpriteObject>()

    /** Loads and caches the OAM [SpriteObject] at ROM address [address]. */
    private fun sprite(address: Int): SpriteObject {
        val cached = sprites[address]
        if (cached != null) return cached
        return rom.objN(address).also { sprites[address] = it }
    }

    /** Loads the OAM [SpriteObject] at slot [index] of ROM pointer table [table]. */
    private fun sprite(table: Int, index: Int): SpriteObject =
        sprite(rom.u32(table + POINTER_SIZE * index))

    /** Returns the parent `SaveMenuProc` view ([SaveDrawSlotsParent]) attached to [proc]. */
    private fun parent(proc: Proc): SaveDrawSlotsParent =
        checkNotNull(proc.parent?.state as? SaveDrawSlotsParent) {
            "SaveDrawProc requires a SaveDrawSlotsParent parent"
        }

    /**
     * Index of the lowest set bit of the low 8 bits of [bitfile], or `0xFF` (the original's
     * `u8` `-1`) if none.
     *
     * Ported from src/savemenu.c: BitfileToIndex (checked on the single captured input, the
     * label of the chosen main option; the no-bit-set result is not captured)
     */
    public fun bitfileToIndex(bitfile: Int): Int {
        for (i in 0 until BITS_PER_BYTE) {
            if (((bitfile shr i) and 1) != 0) return i
        }
        return NO_SLOT
    }

    /**
     * Draws the play time (hours, minutes and seconds) above the slot boxes on sprite layer 13
     * (`sub_80AA7EC` in the decomp). Shows `total_time` when Resume (`MAIN_MENU_OPTION_RESUME`) is
     * selected and `played_time[sus_slot]` otherwise.
     *
     * Partially ported from src/savedraw.c: sub_80AA7EC. Verified (`PC-11h`, title continue and
     * resume runs): the `total_time` branch (`main_sel_bitfile == 1`), the `played_time` branch,
     * and the slide-in y with the one-digit hours, minutes and seconds sprites. Unverified: the
     * hours > 9 and hours > 99 digits (no captured play time is that long); `FormatTime` is
     * inlined.
     */
    public fun drawPlayTime(proc: Proc) {
        val menu = parent(proc)
        // ((slideOffset << 24) + 0x92000000) >> 24: unsigned byte of (slideOffset + 0x92).
        val slideOffset =
            TIME_SLIDE_DISTANCE - (menu.menuXOffset * TIME_SLIDE_DISTANCE) / MENU_SCROLL_MAX_X
        val y = (slideOffset + TIME_BASE_Y) and BYTE_MASK
        val x = TIME_BASE_X

        val frames = if (menu.mainSelBitfile == MAIN_MENU_OPTION_RESUME) {
            menu.totalTime
        } else {
            menu.playedTime(menu.susSlot)
        }
        var hours = (frames.toUInt() / FRAMES_PER_HOUR).toInt() and UINT16_MASK
        val minutes = ((frames.toUInt() / FRAMES_PER_MINUTE) % MINUTES_PER_HOUR).toInt()
        val seconds = ((frames.toUInt() / FRAMES_PER_SECOND) % SECONDS_PER_MINUTE).toInt()

        layers.putExt(
            PLAY_TIME_SPRITE_LAYER,
            x + TIME_LABEL_X_OFFSET,
            y + TIME_LABEL_Y_OFFSET,
            sprite(SPRITE_TIME_LABEL),
            oam2Palette(PLAY_TIME_LABEL_PAL),
        )
        val digitsPal = oam2Palette(PLAY_TIME_DIGITS_PAL)
        if (hours > MAX_TWO_DIGIT_HOURS) {
            layers.putExt(
                PLAY_TIME_SPRITE_LAYER,
                x + HOURS_HUNDREDS_X_OFFSET,
                y + LARGE_DIGIT_Y_OFFSET,
                sprite(DIGITS_LARGE, hours / DIGITS_PER_HUNDRED),
                digitsPal,
            )
            hours -= (hours / DIGITS_PER_HUNDRED) * DIGITS_PER_HUNDRED
        }
        if (hours > MAX_ONE_DIGIT_HOURS) {
            layers.putExt(
                PLAY_TIME_SPRITE_LAYER,
                x + HOURS_TENS_X_OFFSET,
                y + LARGE_DIGIT_Y_OFFSET,
                sprite(DIGITS_LARGE, hours / DECIMAL_BASE),
                digitsPal,
            )
        }
        layers.putExt(
            PLAY_TIME_SPRITE_LAYER,
            x + HOURS_ONES_X_OFFSET,
            y + LARGE_DIGIT_Y_OFFSET,
            sprite(DIGITS_LARGE, hours % DECIMAL_BASE),
            digitsPal,
        )
        layers.putExt(
            PLAY_TIME_SPRITE_LAYER,
            x + HOURS_COLON_X_OFFSET,
            y + HOURS_COLON_Y_OFFSET,
            sprite(DIGITS_LARGE, COLON_SPRITE_INDEX),
            digitsPal,
        )
        layers.putExt(
            PLAY_TIME_SPRITE_LAYER,
            x + MINUTES_TENS_X_OFFSET,
            y + LARGE_DIGIT_Y_OFFSET,
            sprite(DIGITS_LARGE, minutes / DECIMAL_BASE),
            digitsPal,
        )
        layers.putExt(
            PLAY_TIME_SPRITE_LAYER,
            x + MINUTES_ONES_X_OFFSET,
            y + LARGE_DIGIT_Y_OFFSET,
            sprite(DIGITS_LARGE, minutes % DECIMAL_BASE),
            digitsPal,
        )
        layers.putExt(
            PLAY_TIME_SPRITE_LAYER,
            x + SECONDS_COLON_X_OFFSET,
            y + SECONDS_COLON_Y_OFFSET,
            sprite(DIGITS_SMALL, COLON_SPRITE_INDEX),
            digitsPal,
        )
        layers.putExt(
            PLAY_TIME_SPRITE_LAYER,
            x + SECONDS_TENS_X_OFFSET,
            y,
            sprite(DIGITS_SMALL, seconds / DECIMAL_BASE),
            digitsPal,
        )
        layers.putExt(
            PLAY_TIME_SPRITE_LAYER,
            x + SECONDS_ONES_X_OFFSET,
            y,
            sprite(DIGITS_SMALL, seconds % DECIMAL_BASE),
            digitsPal,
        )
    }

    /**
     * Draws the top-left banner box and the label of the chosen main (or extras) option on sprite
     * layer 4 (`sub_80AADE0` in the decomp).
     *
     * Partially ported from src/savedraw.c: sub_80AADE0. Verified (`PC-11g`, title resume run
     * `f1003..f1062`, sprite output per frame): the banner position while scrolling and settled,
     * and the main option label for `unk_46 == 0`. Unverified: the `unk_46 != 0` extras label
     * (no run scrolls into the extras menu).
     */
    public fun drawSelectedOptionBanner(proc: Proc) {
        val menu = parent(proc)
        val y =
            ((menu.menuXOffset * BANNER_SLIDE_HEIGHT) / MENU_SCROLL_MAX_X + BANNER_START_Y_OAM0) and
                BYTE_MASK

        layers.putExt(
            MENU_SPRITE_LAYER,
            BANNER_X,
            y,
            sprite(SPRITE_BANNER),
            oam2Palette(BANNER_BOX_PAL),
        )
        val label = if (menu.extrasXOffset != 0) {
            if ((menu.extraSelBitfile and EXTRA_MENU_OPTION_MAP) != 0) {
                EXTRA_BANNER_MAP_LABEL
            } else {
                EXTRA_BANNER_DEFAULT_LABEL
            }
        } else {
            bitfileToIndex(menu.mainSelBitfile and BYTE_MASK) and BYTE_MASK
        }
        layers.putExt(
            MENU_SPRITE_LAYER,
            BANNER_LABEL_X,
            y + OPTION_LABEL_OFFSET,
            sprite(LABEL_TABLE, label),
            oam2Palette(OPTION_LABEL_PAL),
        )
    }

    /**
     * Draws one main menu option box: the box frame on sprite layer 4 at ([x], [y]) with OBJ
     * palette [boxPalId], then the option label [spriteIdx] 8 pixels right and down with OBJ
     * palette [labelPalId] (`sub_80AABC4` in the decomp).
     *
     * Ported from src/savedraw.c: sub_80AABC4
     */
    public fun drawMainMenuOptionBox(
        x: Int,
        y: Int,
        spriteIdx: Int,
        boxPalId: Int,
        labelPalId: Int,
    ) {
        layers.putExt(
            MENU_SPRITE_LAYER,
            x and OAM1_X_MASK,
            y,
            sprite(SPRITE_BANNER),
            oam2Palette(boxPalId),
        )
        layers.putExt(
            MENU_SPRITE_LAYER,
            (x + OPTION_LABEL_OFFSET) and OAM1_X_MASK,
            y + OPTION_LABEL_OFFSET,
            sprite(LABEL_TABLE, spriteIdx and BYTE_MASK),
            oam2Palette(labelPalId),
        )
    }

    /**
     * Draws the main menu option boxes while the menu is not fully scrolled to the slot list or
     * extras menu (`xOffset < 220`), and sets the cursor target onto the highlighted option while
     * `PL_SAVEMENU_MAIN_LOOP` is active (`sub_80AAE90` in the decomp).
     *
     * Ported from src/savedraw.c: sub_80AAE90
     */
    public fun drawMainMenuOptions(proc: Proc) {
        val menu = parent(proc)
        val xOffset = menu.menuXOffset + menu.extrasXOffset
        if (xOffset >= MENU_SCROLL_MAX_X) return
        var y = MAIN_LIST_CENTER_Y - ((menu.mainOptionCount * MAIN_OPTION_STEP_Y) shr 1)
        if (y < MAIN_LIST_MIN_Y) y = MAIN_LIST_MIN_Y
        for (i in 0 until menu.mainOptionCount) {
            val spriteIdx =
                bitfileToIndex(SaveMenuChoice.saveMenuGetBitfile(menu.mainOptions, i))
            val boxPalId = if (i == menu.mainSelect) {
                MAIN_OPTION_SELECTED_PAL
            } else {
                MAIN_OPTION_UNSELECTED_PAL
            }
            drawMainMenuOptionBox(
                BANNER_X - xOffset,
                y + i * MAIN_OPTION_STEP_Y,
                spriteIdx,
                boxPalId,
                OPTION_LABEL_PAL,
            )
        }
        if (menu.jumpLabel == PL_SAVEMENU_MAIN_LOOP) {
            cursor.setTarget(
                MAIN_CURSOR_MODE,
                MAIN_CURSOR_X,
                y + menu.mainSelect * MAIN_OPTION_STEP_Y,
                proc,
            )
        }
    }

    /**
     * Draws the extras option boxes while the extras menu is scrolled into view (`extrasXOffset` in
     * `1..439`; `sub_80AAF6C` in the decomp).
     *
     * Transcribed from src/savedraw.c: sub_80AAF6C (not verified: early exit only,
     * `unk_46 == 0` is the only case PC-cap1 runs; the rest runs [Hooks.extraOptions])
     */
    public fun drawExtrasMenuOptions(proc: Proc) {
        val menu = parent(proc)
        if (((menu.extrasXOffset - 1) and UINT16_MASK) > MAX_ACTIVE_EXTRAS_OFFSET) return
        hooks.extraOptions(proc)
    }

    /**
     * Draws the play time, the selected-option banner, the three save slot boxes and labels on
     * sprite layer 4, the suspend bookmark (`APProc` when resting or affine `Sprite_08A20588`
     * during dismissal), the confirm prompt box with its pointing hand, and queues the slot cursor
     * targets (`sub_80AB05C` in the decomp).
     *
     * Partially ported from src/savedraw.c: sub_80AB05C. Verified (`PC-11h`, title continue and
     * resume runs, sprite output per frame): the slot boxes and labels, the play time, the
     * banner, the bookmark sprite for `unk_44 != 0x100` and for the `main_sel_bitfile != 1`
     * resting case, and the confirm box. Unverified: the effect of `APProc_SetParameters` /
     * `APProc_Delete` on the bookmark sprite proc (its own sprites are not compared), the
     * `cursor_slot` static cursor hook and `DisplayUiHand`.
     */
    public fun drawSlotList(proc: Proc) {
        val menu = parent(proc)

        if (menu.menuXOffset != 0) {
            drawPlayTime(proc)
            drawSelectedOptionBanner(proc)

            for (i in 0 until SLOT_COUNT) {
                val y = if (menu.jumpLabel == PL_SAVEMENU_SLOT_SELECTED && menu.susSlot == i) {
                    SLOT_SELECTED_HIDE_Y
                } else {
                    0
                }
                val x = (SLOT_BOX_BASE_X - menu.menuXOffset) and OAM1_X_MASK
                val boxY = y + SLOT_BOX_BASE_Y + i * SLOT_BOX_STRIDE_Y
                layers.putExt(
                    MENU_SPRITE_LAYER,
                    x,
                    boxY,
                    sprite(SLOT_BOX_TABLE, i),
                    oam2Palette(i * 2 + SLOT_BOX_PAL_BASE),
                )
                layers.putExt(
                    MENU_SPRITE_LAYER,
                    x,
                    boxY + SLOT_LABEL_Y_OFFSET,
                    sprite(SLOT_LABEL_TABLE, i),
                    oam2Palette(i * 2 + SLOT_LABEL_PAL_BASE),
                )
            }

            if (menu.susSlotCur != NO_SLOT) {
                val bookmarkY = menu.susSlotCur * SLOT_BOX_STRIDE_Y
                if (menu.bookmarkAngleScale != BOOKMARK_REST_SCALE) {
                    menu.approc?.let { apProcs.delete(it) }
                    menu.approc = null
                    layers.putExt(
                        MENU_SPRITE_LAYER,
                        BOOKMARK_SPIN_X,
                        bookmarkY + BOOKMARK_SPIN_Y_OFFSET,
                        sprite(SPRITE_BOOKMARK),
                        BOOKMARK_OAM2,
                    )
                } else if (menu.mainSelBitfile == MAIN_MENU_OPTION_RESUME) {
                    apProcs.setParameters(
                        checkNotNull(menu.approc),
                        BOOKMARK_AP_REST_X_RESUME - menu.menuXOffset,
                        bookmarkY + BOOKMARK_AP_Y_OFFSET,
                        BOOKMARK_AP_OAM2,
                    )
                } else {
                    apProcs.setParameters(
                        checkNotNull(menu.approc),
                        BOOKMARK_AP_REST_X_DEFAULT,
                        bookmarkY + BOOKMARK_AP_Y_OFFSET,
                        BOOKMARK_AP_OAM2,
                    )
                    layers.putExt(
                        MENU_SPRITE_LAYER,
                        BOOKMARK_REST_SPRITE_X_BASE - menu.menuXOffset,
                        bookmarkY + BOOKMARK_SPIN_Y_OFFSET,
                        sprite(SPRITE_BOOKMARK),
                        BOOKMARK_OAM2,
                    )
                }
            }
        }

        if (menu.jumpLabel == PL_SAVEMENU_SAVE_SLOT_SEL ||
            menu.jumpLabel == PL_SAVEMENU_SLOT_SELECTED
        ) {
            if (menu.cursorConfig != 0) {
                layers.putExt(
                    MENU_SPRITE_LAYER,
                    CONFIRM_BOX_X,
                    CONFIRM_BOX_Y,
                    sprite(SPRITE_CONFIRM_BOX),
                    oam2Palette(CONFIRM_BOX_PAL),
                )
                val handX =
                    ((menu.cursorConfig - 1) % CONFIRM_OPTION_COUNT) * CONFIRM_HAND_STRIDE_X +
                        CONFIRM_HAND_BASE_X
                uiHand.displayUiHand(handX, CONFIRM_HAND_Y, clock())
                cursor.setTarget(
                    SLOT_CURSOR_MODE,
                    SLOT_CURSOR_X,
                    menu.susSlot * SLOT_BOX_STRIDE_Y + SLOT_BOX_BASE_Y,
                    proc,
                )
            } else if (menu.susSlot != NO_SLOT) {
                cursor.setTarget(
                    SLOT_CURSOR_MODE,
                    SLOT_CURSOR_X,
                    menu.susSlot * SLOT_BOX_STRIDE_Y + SLOT_BOX_BASE_Y,
                    proc,
                )
            }

            if (menu.cursorSlot != NO_SLOT) {
                hooks.staticCursor(menu.cursorSlot * SLOT_BOX_STRIDE_Y + SLOT_BOX_BASE_Y, proc)
            }
        }
    }

    /**
     * One frame of `ProcScr_savedraw`: while [SaveDrawProc.drawActive] is set, remembers the chosen
     * option bitfile and draws the menu, then scrolls the fog.
     *
     * @param proc the `ProcScr_savedraw` proc
     * @param paletteCycle `sub_80AACBC` (`PC-4c2`)
     * @param scrollFog `SaveDraw_ScrollFogBG`
     * @param particles `sub_80AB56C` (`PC-4c2`), given [SaveDrawProc.frameCounter]
     *
     * Partially ported from src/savedraw.c: SaveDraw_Loop_Main. Verified (`PC-11g`, title
     * menu_items, continue and resume runs): the `unk_29 != 0` path with
     * `main_sel_bitfile < 0x100` and not `0x20` (`unk_33` against the captured proc, the `unk_2a`
     * argument of `sub_80AB56C`, each step called once, and the sprites of `sub_80AAE90` and
     * `sub_80AB05C`; the order of the steps is not observable). Unverified:
     * `unk_29 == 0` and the `0x20` extras arm (no run reaches them); the effects behind the
     * [paletteCycle], [scrollFog] and [particles] parameters are not run by these tests.
     */
    public fun loopMain(
        proc: Proc,
        paletteCycle: (Proc) -> Unit,
        scrollFog: (Proc) -> Unit,
        particles: IntConsumer,
    ) {
        val state = proc.state as SaveDrawProc
        if (state.drawActive != 0) {
            val menu = parent(proc)
            if (menu.mainSelBitfile < MAIN_OPTION_BITFIELD_LIMIT) {
                val chosen = if (menu.mainSelBitfile == MAIN_MENU_OPTION_EXTRAS) {
                    menu.extraSelBitfile
                } else {
                    menu.mainSelBitfile
                }
                state.selectedOptionBitfile = chosen and BYTE_MASK
            }
            drawMainMenuOptions(proc)
            drawExtrasMenuOptions(proc)
            drawSlotList(proc)
            paletteCycle(proc)
        }
        scrollFog(proc)
        particles(state.frameCounter)
    }

    /** Encodes OBJ palette bank [index] (`0..15`) into `OAM2_PAL(index)`. */
    private fun oam2Palette(index: Int): Int = (index and OAM2_PAL_MASK) shl OAM2_PAL_SHIFT

    private companion object {
        const val POINTER_SIZE = 4
        const val BITS_PER_BYTE = 8
        const val BYTE_MASK = 0xFF
        const val UINT16_MASK = 0xFFFF
        const val SLOT_COUNT = 3
        const val NO_SLOT = 0xFF
        const val FRAMES_PER_SECOND = 60u
        const val FRAMES_PER_MINUTE = 3600u
        const val FRAMES_PER_HOUR = 216000u
        const val SECONDS_PER_MINUTE = 60u
        const val MINUTES_PER_HOUR = 60u
        const val MENU_SPRITE_LAYER = 4
        const val PLAY_TIME_SPRITE_LAYER = 13
        const val PLAY_TIME_LABEL_PAL = 2
        const val PLAY_TIME_DIGITS_PAL = 7
        const val MENU_SCROLL_MAX_X = 220
        const val TIME_SLIDE_DISTANCE = 0x20
        const val TIME_BASE_X = 143
        const val TIME_BASE_Y = 0x92
        const val TIME_LABEL_X_OFFSET = 6
        const val TIME_LABEL_Y_OFFSET = -14
        const val LARGE_DIGIT_Y_OFFSET = -8
        const val HOURS_HUNDREDS_X_OFFSET = 10
        const val HOURS_TENS_X_OFFSET = 18
        const val HOURS_ONES_X_OFFSET = 26
        const val HOURS_COLON_X_OFFSET = 34
        const val HOURS_COLON_Y_OFFSET = -7
        const val MINUTES_TENS_X_OFFSET = 42
        const val MINUTES_ONES_X_OFFSET = 50
        const val SECONDS_COLON_X_OFFSET = 58
        const val SECONDS_COLON_Y_OFFSET = 1
        const val SECONDS_TENS_X_OFFSET = 66
        const val SECONDS_ONES_X_OFFSET = 74
        const val COLON_SPRITE_INDEX = 10
        const val MAX_TWO_DIGIT_HOURS = 99
        const val MAX_ONE_DIGIT_HOURS = 9
        const val DIGITS_PER_HUNDRED = 100
        const val DECIMAL_BASE = 10
        const val BANNER_SLIDE_HEIGHT = 48
        const val BANNER_START_Y_OAM0 = 0x1D0
        const val BANNER_X = 48
        const val BANNER_LABEL_X = 56
        const val BANNER_BOX_PAL = 2
        const val OPTION_LABEL_OFFSET = 8
        const val OPTION_LABEL_PAL = 4
        const val EXTRA_BANNER_DEFAULT_LABEL = 8
        const val EXTRA_BANNER_MAP_LABEL = 10
        const val MAIN_LIST_CENTER_Y = 68
        const val MAIN_LIST_MIN_Y = 2
        const val MAIN_OPTION_STEP_Y = 25
        const val MAIN_OPTION_SELECTED_PAL = 1
        const val MAIN_OPTION_UNSELECTED_PAL = 6
        const val MAIN_CURSOR_MODE = 0
        const val MAIN_CURSOR_X = 28
        const val MAX_ACTIVE_EXTRAS_OFFSET = 438
        const val SLOT_SELECTED_HIDE_Y = 0x100
        const val SLOT_BOX_BASE_X = 248
        const val SLOT_BOX_BASE_Y = 32
        const val SLOT_BOX_STRIDE_Y = 32
        const val SLOT_LABEL_Y_OFFSET = 8
        const val SLOT_BOX_PAL_BASE = 10
        const val SLOT_LABEL_PAL_BASE = 11
        const val BOOKMARK_REST_SCALE = 0x100
        const val BOOKMARK_SPIN_X = 202
        const val BOOKMARK_SPIN_Y_OFFSET = 30
        const val BOOKMARK_AP_REST_X_RESUME = 436
        const val BOOKMARK_AP_REST_X_DEFAULT = 320
        const val BOOKMARK_AP_Y_OFFSET = 48
        const val BOOKMARK_AP_OAM2 = 0x3140
        const val BOOKMARK_REST_SPRITE_X_BASE = 422
        const val BOOKMARK_OAM2 = 0x3000
        const val CONFIRM_BOX_X = 44
        const val CONFIRM_BOX_Y = 128
        const val CONFIRM_BOX_PAL = 2
        const val CONFIRM_HAND_BASE_X = 52
        const val CONFIRM_HAND_STRIDE_X = 44
        const val CONFIRM_HAND_Y = 136
        const val CONFIRM_OPTION_COUNT = 2
        const val SLOT_CURSOR_MODE = 1
        const val SLOT_CURSOR_X = 12
        const val MAIN_OPTION_BITFIELD_LIMIT = 0x100
        const val MAIN_MENU_OPTION_RESUME = 1 shl 0
        const val MAIN_MENU_OPTION_EXTRAS = 1 shl 5
        const val EXTRA_MENU_OPTION_MAP = 1 shl 4
        const val OAM1_X_MASK = 0x1FF
        const val OAM2_PAL_MASK = 0xF
        const val OAM2_PAL_SHIFT = 12
        const val PL_SAVEMENU_MAIN_LOOP = 2
        const val PL_SAVEMENU_SAVE_SLOT_SEL = 5
        const val PL_SAVEMENU_SLOT_SELECTED = 6

        /** `Sprite_08A20590`: play time label. */
        const val SPRITE_TIME_LABEL = 0x08A20590

        /** `Sprite_08A2051C`: banner box. */
        const val SPRITE_BANNER = 0x08A2051C

        /** `Sprite_08A20588`: suspend bookmark mark. */
        const val SPRITE_BOOKMARK = 0x08A20588

        /** `Sprite_08A20536`: confirm prompt box. */
        const val SPRITE_CONFIRM_BOX = 0x08A20536

        /** `SpriteArray_08A2067C`: large digits (hours, minutes), index 10 is the colon. */
        const val DIGITS_LARGE = 0x08A2067C

        /** `SpriteArray_08A20650`: small digits (seconds), index 10 is the colon. */
        const val DIGITS_SMALL = 0x08A20650

        /** `SpriteArray_08A209B8`: banner option labels. */
        const val LABEL_TABLE = 0x08A209B8

        /** `SpriteArray_08A209F0`: slot box tops. */
        const val SLOT_BOX_TABLE = 0x08A209F0

        /** `SpriteArray_08A209E4`: slot box labels. */
        const val SLOT_LABEL_TABLE = 0x08A209E4
    }
}
