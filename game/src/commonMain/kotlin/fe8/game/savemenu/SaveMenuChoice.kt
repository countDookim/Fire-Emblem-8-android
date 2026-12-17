package fe8.game.savemenu

import fe8.game.save.SaveExtras

/**
 * The option bitfields of the save menu (`AddMainMenuOption`, `AddExtraMenuOption`,
 * `InitSaveMenuChoice`, `src/savedraw.c`) and `SaveMenuGetBitfile` (`src/savemenu.c`).
 *
 * @param hooks overrides of the Extras queries (mods, tests); an unset one falls back to [extras]
 * @param extras the `IsExtra*Enabled` queries of `src/bmsave-lib.c` on the save RAM; null keeps the
 *   fixed answers of [Hooks]' defaults
 */
public class SaveMenuChoice(
    /** Overrides of the Extras availability queries. */
    public val hooks: Hooks = Hooks(),
    /** The save-RAM backed queries. */
    private val extras: SaveExtras? = null,
) {
    /**
     * Overrides of the `IsExtra*Enabled` queries of `src/bmsave-lib.c`. A null entry uses
     * [SaveExtras] when given; without it the fixed stand-in answers apply (link arena, support
     * viewer, free map and bonus claim false, the sound room true).
     */
    public class Hooks(
        /** `IsExtraLinkArenaEnabled(0)`. */
        public var linkArena: (() -> Boolean)? = null,
        /** `IsExtraSoundRoomEnabled()` (the original always answers 1). */
        public var soundRoom: (() -> Boolean)? = null,
        /** `IsExtraSupportViewerEnabled()`. */
        public var supportViewer: (() -> Boolean)? = null,
        /** `IsExtraFreeMapEnabled()`. */
        public var freeMap: (() -> Boolean)? = null,
        /** `IsExtraBonusClaimEnabled()`. */
        public var bonusClaim: (() -> Boolean)? = null,
    )

    /** Queries `IsExtraLinkArenaEnabled(0)` via [hooks] override or [extras] (`index` is unused in `src/bmsave-lib.c`). */
    private fun linkArenaEnabled() =
        hooks.linkArena?.invoke() ?: extras?.isExtraLinkArenaEnabled(0) ?: false

    /** Queries `IsExtraSoundRoomEnabled()` via [hooks] override or [extras]. */
    private fun soundRoomEnabled() =
        hooks.soundRoom?.invoke() ?: extras?.isExtraSoundRoomEnabled() ?: true

    /** Queries `IsExtraSupportViewerEnabled()` via [hooks] override or [extras]. */
    private fun supportViewerEnabled() =
        hooks.supportViewer?.invoke() ?: extras?.isExtraSupportViewerEnabled() ?: false

    /** Queries `IsExtraFreeMapEnabled()` via [hooks] override or [extras]. */
    private fun freeMapEnabled() =
        hooks.freeMap?.invoke() ?: extras?.isExtraFreeMapEnabled() ?: false

    /** Queries `IsExtraBonusClaimEnabled()` via [hooks] override or [extras]. */
    private fun bonusClaimEnabled() =
        hooks.bonusClaim?.invoke() ?: extras?.isExtraBonusClaimEnabled() ?: false

    /**
     * Sets [option] in [SaveMenuState.mainOptions] (`main_options`) and increments
     * [SaveMenuState.mainOptionCount] (`unk_31` in the decomp).
     *
     * Ported from src/savedraw.c: AddMainMenuOption
     */
    public fun addMainMenuOption(state: SaveMenuState, option: Int) {
        state.mainOptions = (state.mainOptions or option) and BYTE_MASK
        state.mainOptionCount = (state.mainOptionCount + 1) and BYTE_MASK
    }

    /**
     * Sets [option] in [SaveMenuState.extraOptions] (`extra_options`) and increments
     * [SaveMenuState.maxChoice] (`max_choice`).
     *
     * Ported from src/savedraw.c: AddExtraMenuOption
     */
    public fun addExtraMenuOption(state: SaveMenuState, option: Int) {
        state.extraOptions = (state.extraOptions or option) and BYTE_MASK
        state.maxChoice = (state.maxChoice + 1) and BYTE_MASK
    }

    /**
     * Rebuilds [SaveMenuState.mainOptions] / [SaveMenuState.mainOptionCount] (`unk_31` in the
     * decomp) from the slot metadata ([SaveSlotData.Slots.bookmarkAngleScale] (`unk_44` in the
     * decomp), [SaveSlotData.Slots.chapterIdx]) and [SaveMenuState.extraOptions] /
     * [SaveMenuState.maxChoice] from the [hooks] / [extras] queries; a non-empty Extras list adds
     * [PostSaveMenu.MAIN_MENU_OPTION_EXTRAS] to the main options.
     *
     * Ported from src/savedraw.c: InitSaveMenuChoice. Checked at f9844 with three used slots,
     * no `RESUME` and two Extras; the `count` 1..2 / 0 and `RESUME` branches are not observed and
     * the `IsExtra*Enabled` queries come from [extras], checked in `TitleSaveMenuExtrasDifferentialTest`.
     */
    public fun initSaveMenuChoice(state: SaveMenuState) {
        var count = 0
        state.mainOptionCount = 0
        state.mainOptions = 0

        if (state.slots.bookmarkAngleScale == BOOKMARK_REST_SCALE) {
            addMainMenuOption(state, PostSaveMenu.MAIN_MENU_OPTION_RESUME)
        }

        for (i in 0 until SLOT_COUNT) {
            if (state.slots.chapterIdx[i] != EMPTY_SLOT_IDX) count++
        }

        if (count > 0) {
            addMainMenuOption(state, PostSaveMenu.MAIN_MENU_OPTION_RESTART)
            if (count < SLOT_COUNT) addMainMenuOption(state, MAIN_MENU_OPTION_COPY)
            addMainMenuOption(state, MAIN_MENU_OPTION_ERASE)
        }

        if (count < SLOT_COUNT) addMainMenuOption(state, PostSaveMenu.MAIN_MENU_OPTION_NEW_GAME)

        state.extraOptions = 0
        state.maxChoice = 0

        if (linkArenaEnabled()) addExtraMenuOption(state, PostSaveMenu.EXTRA_MENU_OPTION_LINK_ARENA)
        if (soundRoomEnabled()) addExtraMenuOption(state, EXTRA_MENU_OPTION_SOUND_ROOM)
        if (supportViewerEnabled()) addExtraMenuOption(state, EXTRA_MENU_OPTION_SUPPORT)
        if (freeMapEnabled()) addExtraMenuOption(state, PostSaveMenu.EXTRA_MENU_OPTION_MAP)
        if (bonusClaimEnabled()) addExtraMenuOption(state, EXTRA_MENU_OPTION_BONUS_CLAIM)

        if (state.extraOptions != 0) {
            state.mainOptions = (state.mainOptions or PostSaveMenu.MAIN_MENU_OPTION_EXTRAS) and BYTE_MASK
            state.mainOptionCount = (state.mainOptionCount + 1) and BYTE_MASK
        }
    }

    /** Bit values and helpers shared with [SaveMenuSlotFlip]. */
    public companion object {
        /** `MAIN_MENU_OPTION_COPY` (1 << 2). */
        public const val MAIN_MENU_OPTION_COPY: Int = 1 shl 2

        /** `MAIN_MENU_OPTION_ERASE` (1 << 3). */
        public const val MAIN_MENU_OPTION_ERASE: Int = 1 shl 3

        /** `EXTRA_MENU_OPTION_SOUND_ROOM` (1 << 1). */
        public const val EXTRA_MENU_OPTION_SOUND_ROOM: Int = 1 shl 1

        /** `EXTRA_MENU_OPTION_SUPPORT` (1 << 2). */
        public const val EXTRA_MENU_OPTION_SUPPORT: Int = 1 shl 2

        /** `EXTRA_MENU_OPTION_BONUS_CLAIM` (1 << 5). */
        public const val EXTRA_MENU_OPTION_BONUS_CLAIM: Int = 1 shl 5

        /**
         * The [number]th set bit of the low 8 bits of [bitfile] as a mask, or `0xFF` (the
         * original returns `-1` as `u8`).
         *
         * Partially ported from src/savemenu.c: SaveMenuGetBitfile (verified: items 0 and 1 of
         * options `0x2B` against the title runs; not verified: the `-1` result when [number] is
         * past the last set bit, which no run reaches)
         */
        public fun saveMenuGetBitfile(bitfile: Int, number: Int): Int {
            var count = 0
            for (i in 0 until CHAR_BIT) {
                if ((bitfile shr i) and 1 != 0) {
                    if (number == count) return (1 shl i) and BYTE_MASK
                    count++
                }
            }
            return INVALID_BITFILE
        }

        /** Number of chapter save slots (`0..2`). */
        private const val SLOT_COUNT = 3

        /** Sentinel chapter title id (`0xFF`) in `chapter_idx` for an empty save slot. */
        private const val EMPTY_SLOT_IDX = 0xFF

        /** `SaveMenuProc::unk_44` (`0x100`): suspend bookmark at rest (valid suspend save present). */
        private const val BOOKMARK_REST_SCALE = 0x100

        /** Number of bits in a `u8` option bitfield (`CHAR_BIT` in `src/savemenu.c`). */
        private const val CHAR_BIT = 8

        /** Low-byte mask for `u8` struct fields and return values. */
        private const val BYTE_MASK = 0xFF

        /** Sentinel `u8` (`-1` as `u8`) returned by [saveMenuGetBitfile] when [number] is out of range. */
        private const val INVALID_BITFILE = 0xFF
    }
}
