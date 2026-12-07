package fe8.game.statscreen

import fe8.game.ui.HelpBoxInfo
import gbafe.proc.Proc
import gbafe.text.Text

/**
 * `struct StatScreenInfo` (`sStatScreenInfo` at `0x0203E764` in `include/statscreen.h`):
 * cross-call state storing the last viewed unit ID and the active unit-cycling config mask.
 */
public class StatScreenInfo {
    /** `unk00` (u8, +0x00). */
    public var unk00: Int = 0

    /** `unitId` (u8, +0x01): deployment index of the last unit viewed on the stat screen. */
    public var unitId: Int = 0

    /** `config` (u16, +0x02): `STATSCREEN_CONFIG_*` filter mask for unit cycling. */
    public var config: Int = 0
}

/**
 * Stat screen runtime state (`gStatScreen` of `struct StatScreenSt` at `0x02003BFC`,
 * `sStatScreenInfo`, and the `gUiTmScratchA/B/C` tilemap staging buffers in `src/statscreen.c`
 * and `include/statscreen.h`). All buffers and [Text] handles are pre-allocated once.
 */
public class StatScreenState {
    /** `gStatScreen.page` (u8, +0x00): active page index (`0..2`). */
    public var page: Int = 0

    /** `gStatScreen.pageAmt` (u8, +0x01): total number of pages (`STATSCREEN_PAGE_MAX`). */
    public var pageAmt: Int = 0

    /** `gStatScreen.pageSlideKey` (u16, +0x02): `0`, `DPAD_RIGHT`, or `DPAD_LEFT`. */
    public var pageSlideKey: Int = 0

    /** `gStatScreen.xDispOff` (s16, +0x04): horizontal page slide display offset. */
    public var xDispOff: Int = 0

    /** `gStatScreen.yDispOff` (s16, +0x06): vertical unit slide display offset. */
    public var yDispOff: Int = 0

    /** `gStatScreen.inTransition` (s8, +0x08): whether a page or unit slide is active. */
    public var inTransition: Boolean = false

    /**
     * `gStatScreen.unit` (+0x0C): deployment index of the displayed unit (`0` for none), resolved
     * through [fe8.game.bm.UnitTable].
     */
    public var unit: Int = 0

    /** `gStatScreen.mu` (+0x10): map unit sprite proc (`StartUiMu`), or `null`. */
    public var mu: Proc? = null

    /** `gStatScreen.help` (+0x14): active/last help box descriptor, or `null`. */
    public var help: HelpBoxInfo? = null

    /** `gStatScreen.text` (+0x18): pre-allocated [STATSCREEN_TEXT_MAX] text strips. */
    public val text: Array<Text> = Array(STATSCREEN_TEXT_MAX) { Text() }

    /** `gUiTmScratchA` (0x280 u16 entries): right-panel BG0 text tilemap staging buffer. */
    public val tmScratchA: ShortArray = ShortArray(TM_SCRATCH_A_SIZE)

    /** `gUiTmScratchB` (0x280 u16 entries): secondary tilemap staging buffer. */
    public val tmScratchB: ShortArray = ShortArray(TM_SCRATCH_B_SIZE)

    /** `gUiTmScratchC` (0x240 u16 entries): right-panel BG2 box/bar tilemap staging buffer. */
    public val tmScratchC: ShortArray = ShortArray(TM_SCRATCH_C_SIZE)

    /** `sStatScreenInfo`: last viewed unit ID and unit-cycling configuration mask. */
    public val info: StatScreenInfo = StatScreenInfo()

    /**
     * Returns the last unit deployment ID stored on [info] (`sStatScreenInfo.unitId`).
     *
     * Transcribed from src/statscreen.c: GetLastStatScreenUid (not verified: no differential test
     * exercises this getter directly in IS-1a)
     */
    public fun getLastStatScreenUid(): Int = info.unitId

    /**
     * Updates the last unit deployment ID stored on [info] (`sStatScreenInfo.unitId`).
     *
     * Transcribed from src/statscreen.c: SetLastStatScreenUid (not verified: no differential test
     * exercises this setter directly in IS-1a)
     */
    public fun setLastStatScreenUid(uid: Int) {
        info.unitId = uid and 0xFF
    }

    /**
     * Sets the unit-cycling configuration mask (`STATSCREEN_CONFIG_*`) on [info]
     * (`sStatScreenInfo.config`).
     *
     * Ported from src/statscreen.c: SetStatScreenConfig
     */
    public fun setStatScreenConfig(config: Int) {
        info.config = config and 0xFFFF
    }

    /** Palette banks, config flags, page IDs, text strip indices, and scratch buffer sizes. */
    public companion object {
        /** `STATSCREEN_BGPAL_HALO`: BG palette bank for the stat screen halo. */
        public const val BGPAL_HALO: Int = 1

        /** `STATSCREEN_BGPAL_2`: BG palette bank for the portrait frame accent. */
        public const val BGPAL_2: Int = 2

        /** `STATSCREEN_BGPAL_EQUIPMENT_FRAME_AND_HIGHLIGHT`: BG palette bank for UI frames. */
        public const val BGPAL_EQUIPMENT_FRAME_AND_HIGHLIGHT: Int = 3

        /** `STATSCREEN_BGPAL_ITEMICONS`: first BG palette bank for item icons (`4..5`). */
        public const val BGPAL_ITEMICONS: Int = 4

        /** `STATSCREEN_BGPAL_EXTICONS`: second BG palette bank for weapon/extended icons. */
        public const val BGPAL_EXTICONS: Int = 5

        /** `STATSCREEN_BGPAL_6`: BG palette bank for stat bars (`UnpackUiBarPalette`). */
        public const val BGPAL_6: Int = 6

        /** `STATSCREEN_BGPAL_EQUIPMENT_LABEL`: BG palette bank for equipment label graphics. */
        public const val BGPAL_EQUIPMENT_LABEL: Int = 7

        /** `STATSCREEN_BGPAL_FACE`: BG palette bank for the unit portrait. */
        public const val BGPAL_FACE: Int = 11

        /** `STATSCREEN_BGPAL_BACKGROUND`: first of four BG palette banks (`12..15`). */
        public const val BGPAL_BACKGROUND: Int = 12

        /** `STATSCREEN_OBJPAL_4`: OBJ palette slot for stat screen objects. */
        public const val OBJPAL_4: Int = 4

        /** `STATSCREEN_CONFIG_NONDEAD`: skip dead units when cycling. */
        public const val CONFIG_NONDEAD: Int = 1 shl 0

        /** `STATSCREEN_CONFIG_NONBENCHED`: skip undeployed/benched units when cycling. */
        public const val CONFIG_NONBENCHED: Int = 1 shl 1

        /** `STATSCREEN_CONFIG_NONUNK9`: skip `US_BIT9` units when cycling. */
        public const val CONFIG_NONUNK9: Int = 1 shl 2

        /** `STATSCREEN_CONFIG_NONROOFED`: skip `US_UNDER_A_ROOF` units when cycling. */
        public const val CONFIG_NONROOFED: Int = 1 shl 3

        /** `STATSCREEN_CONFIG_NONUNK16`: skip `US_BIT16` units when cycling. */
        public const val CONFIG_NONUNK16: Int = 1 shl 4

        /** `STATSCREEN_CONFIG_NONSUPPLY`: skip supply-convoy units when cycling. */
        public const val CONFIG_NONSUPPLY: Int = 1 shl 5

        /** `STATSCREEN_PAGE_0`: Personal Data page. */
        public const val PAGE_0: Int = 0

        /** `STATSCREEN_PAGE_1`: Items page. */
        public const val PAGE_1: Int = 1

        /** `STATSCREEN_PAGE_2`: Weapon Level & Supports page. */
        public const val PAGE_2: Int = 2

        /** `STATSCREEN_PAGE_MAX`: total number of pages. */
        public const val PAGE_MAX: Int = 3

        /** `STATSCREEN_TEXT_CHARANAME`. */
        public const val TEXT_CHARANAME: Int = 0

        /** `STATSCREEN_TEXT_CLASSNAME`. */
        public const val TEXT_CLASSNAME: Int = 1

        /** `STATSCREEN_TEXT_UNUSUED`. */
        public const val TEXT_UNUSED: Int = 2

        /** `STATSCREEN_TEXT_POWLABEL`. */
        public const val TEXT_POWLABEL: Int = 3

        /** `STATSCREEN_TEXT_SKLLABEL`. */
        public const val TEXT_SKLLABEL: Int = 4

        /** `STATSCREEN_TEXT_SPDLABEL`. */
        public const val TEXT_SPDLABEL: Int = 5

        /** `STATSCREEN_TEXT_LCKLABEL`. */
        public const val TEXT_LCKLABEL: Int = 6

        /** `STATSCREEN_TEXT_DEFLABEL`. */
        public const val TEXT_DEFLABEL: Int = 7

        /** `STATSCREEN_TEXT_RESLABEL`. */
        public const val TEXT_RESLABEL: Int = 8

        /** `STATSCREEN_TEXT_MOVLABEL`. */
        public const val TEXT_MOVLABEL: Int = 9

        /** `STATSCREEN_TEXT_CONLABEL`. */
        public const val TEXT_CONLABEL: Int = 10

        /** `STATSCREEN_TEXT_AIDLABEL`. */
        public const val TEXT_AIDLABEL: Int = 11

        /** `STATSCREEN_TEXT_RESCUENAME`. */
        public const val TEXT_RESCUENAME: Int = 12

        /** `STATSCREEN_TEXT_AFFINLABEL`. */
        public const val TEXT_AFFINLABEL: Int = 13

        /** `STATSCREEN_TEXT_STATUS`. */
        public const val TEXT_STATUS: Int = 14

        /** `STATSCREEN_TEXT_ITEM0`. */
        public const val TEXT_ITEM0: Int = 15

        /** `STATSCREEN_TEXT_ITEM1`. */
        public const val TEXT_ITEM1: Int = 16

        /** `STATSCREEN_TEXT_ITEM2`. */
        public const val TEXT_ITEM2: Int = 17

        /** `STATSCREEN_TEXT_ITEM3`. */
        public const val TEXT_ITEM3: Int = 18

        /** `STATSCREEN_TEXT_ITEM4`. */
        public const val TEXT_ITEM4: Int = 19

        /** `STATSCREEN_TEXT_BSRANGE`. */
        public const val TEXT_BSRANGE: Int = 20

        /** `STATSCREEN_TEXT_BSATKLABEL`. */
        public const val TEXT_BSATKLABEL: Int = 21

        /** `STATSCREEN_TEXT_BSHITLABEL`. */
        public const val TEXT_BSHITLABEL: Int = 22

        /** `STATSCREEN_TEXT_BSCRTLABEL`. */
        public const val TEXT_BSCRTLABEL: Int = 23

        /** `STATSCREEN_TEXT_BSAVOLABEL`. */
        public const val TEXT_BSAVOLABEL: Int = 24

        /** `STATSCREEN_TEXT_WEXP0`. */
        public const val TEXT_WEXP0: Int = 25

        /** `STATSCREEN_TEXT_WEXP1`. */
        public const val TEXT_WEXP1: Int = 26

        /** `STATSCREEN_TEXT_WEXP2`. */
        public const val TEXT_WEXP2: Int = 27

        /** `STATSCREEN_TEXT_WEXP3`. */
        public const val TEXT_WEXP3: Int = 28

        /** `STATSCREEN_TEXT_SUPPORT0`. */
        public const val TEXT_SUPPORT0: Int = 29

        /** `STATSCREEN_TEXT_SUPPORT1`. */
        public const val TEXT_SUPPORT1: Int = 30

        /** `STATSCREEN_TEXT_SUPPORT2`. */
        public const val TEXT_SUPPORT2: Int = 31

        /** `STATSCREEN_TEXT_SUPPORT3`. */
        public const val TEXT_SUPPORT3: Int = 32

        /** `STATSCREEN_TEXT_SUPPORT4`. */
        public const val TEXT_SUPPORT4: Int = 33

        /** `STATSCREEN_TEXT_BWL`. */
        public const val TEXT_BWL: Int = 34

        /** `STATSCREEN_TEXT_MAX`: total [Text] slots in `gStatScreen.text`. */
        public const val TEXT_MAX: Int = 35

        /** `STATSCREEN_TEXT_MAX` alias matching `include/statscreen.h`. */
        public const val STATSCREEN_TEXT_MAX: Int = TEXT_MAX

        /** Length of `gUiTmScratchA` in u16 entries (`0x280`). */
        public const val TM_SCRATCH_A_SIZE: Int = 0x280

        /** Length of `gUiTmScratchB` in u16 entries (`0x280`). */
        public const val TM_SCRATCH_B_SIZE: Int = 0x280

        /** Length of `gUiTmScratchC` in u16 entries (`0x240`). */
        public const val TM_SCRATCH_C_SIZE: Int = 0x240
    }
}
