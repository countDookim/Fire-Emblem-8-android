package fe8.game.config

import gbafe.text.Text

/**
 * State of `gConfigUiState` (`struct ConfigScreen` in `include/uiconfig.h`, overlaid on
 * `gGenericBuffer` at `0x02020188`).
 *
 * All [Text] handles are pre-allocated once so steady-state frames perform zero heap allocations.
 * `optionTexts` and `valueTexts` each hold 7 entries because `PutGameOptionRow` indexes with
 * `selectedIdx % 7`, wrapping slot 6 into `text_68` and `text_a0` in the original C struct layout.
 */
public class ConfigUiState {
    /** `selectedOptionIdx` (+0x2A, s16): index into `gGameOptionsUiOrder` (`0..12`). */
    public var selectedOptionIdx: Int = 0

    /** `headOptionIdx` (+0x2C, s16): top visible option index in the 6-row viewport. */
    public var headOptionIdx: Int = 0

    /** `bg1YOffset` (+0x2E, u16): BG1 vertical scroll offset in pixels (`0..112`). */
    public var bg1YOffset: Int = 0

    /** `unk_32` (+0x32, s16): unused FE7 leftover cleared in `Config_Init`. */
    public var unk32: Int = 0

    /** `maxOption` (+0x34, s16): total number of options (`ARRAY_COUNT(gGameOptionsUiOrder) = 13`). */
    public var maxOption: Int = 0

    /** `source` (+0x37, s8): `CONFIG_UI_SOURCE_*` bitmask (`FROMPREP`, `FROMWM`). */
    public var source: Int = 0

    /** `optionTexts[0..5]` (+0x38) plus `text_68` (+0x68) at slot 6. */
    public val optionTexts: Array<Text> = Array(TEXT_RING_SIZE) { Text() }

    /** `valueTexts[0..5]` (+0x70) plus `text_a0` (+0xA0) at slot 6. */
    public val valueTexts: Array<Text> = Array(TEXT_RING_SIZE) { Text() }

    /** `optionHelpText` (+0xA8): bottom bar description text handle (22 tiles wide). */
    public val optionHelpText: Text = Text()

    /** Resets scalar fields to zero (text handles are re-initialized by `Config_Init`). */
    public fun reset() {
        selectedOptionIdx = 0
        headOptionIdx = 0
        bg1YOffset = 0
        unk32 = 0
        maxOption = 0
        source = 0
    }

    /** `CONFIG_UI_SOURCE_*` flags and buffer sizes for [ConfigUiState]. */
    public companion object {
        /** `CONFIG_UI_SOURCE_FROMPREP` (`1 << 0`). */
        public const val SOURCE_FROM_PREP: Int = 1 shl 0

        /** `CONFIG_UI_SOURCE_FROMWM` (`1 << 1`). */
        public const val SOURCE_FROM_WM: Int = 1 shl 1

        /** Ring size covering `optionTexts[0..5]` + `text_68` (and `valueTexts[0..5]` + `text_a0`). */
        public const val TEXT_RING_SIZE: Int = 7
    }
}

/**
 * Per-proc state of `ProcScr_Config_Field` (`struct ConfigProc` in `include/uiconfig.h`).
 */
public class ConfigProcState {
    /** `moving` (+0x30, s16): `CONFIG_MOVE_*` scroll animation step (`0..6`). */
    public var moving: Int = MOVE_NONE

    /** `loadSoloAnimScreen` (+0x36, u8): non-zero if exiting into the solo animation screen. */
    public var loadSoloAnimScreen: Boolean = false

    /** Resets proc fields to their initial defaults. */
    public fun reset() {
        moving = MOVE_NONE
        loadSoloAnimScreen = false
    }

    /** `CONFIG_MOVE_*` constants matching `include/uiconfig.h`. */
    public companion object {
        /** `CONFIG_MOVE_NONE` (0). */
        public const val MOVE_NONE: Int = 0

        /** `CONFIG_MOVE_UP` (1). */
        public const val MOVE_UP: Int = 1

        /** `CONFIG_MOVE_DOWN` (4). */
        public const val MOVE_DOWN: Int = 4
    }
}
