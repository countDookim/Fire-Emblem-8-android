package fe8.game.guide

import gbafe.text.Text

/**
 * State of `gGuideSt` (`struct GuideSt` in `include/bmguide.h`, overlaid on `gGenericBuffer` at
 * `0x02020188`).
 */
public class GuideState {
    /** `categoryIdx` (+0x29, s8): selected category row index. */
    public var categoryIdx: Int = 0

    /** `unk_2a` (+0x2A, s8): category scroll top offset (`y1` calculation in `src/bmguide.c`). */
    public var categoryScroll: Int = 0

    /** `unk_2b` (+0x2B, s8): selected entry row index within the active category. */
    public var entryIdx: Int = 0

    /** `unk_2c` (+0x2C, s8): entry scroll top offset. */
    public var entryScroll: Int = 0

    /** `unk_2d` (+0x2D, u8): active animation/direction flag. */
    public var unk2d: Int = 0

    /** `detailLinesScrolled` (+0x2E, s8): top line offset in the detail view. */
    public var detailLinesScrolled: Int = 0

    /** `state` (+0x2F, u8): `GUIDE_STATE_0..2`. */
    public var state: Int = GUIDE_STATE_0

    /** `sortMode` (+0x30, u8): `0` = topic, `1` = chapter (`CheckFlag(0xB3)`). */
    public var sortMode: Int = SORT_MODE_TOPIC

    /** `unk_3c` (+0x3C, u8): number of unlocked chapter categories. */
    public var numChapterCategories: Int = 0

    /** `unk_3d` (+0x3D, u8): number of unlocked topic categories. */
    public var numTopicCategories: Int = 0

    /** `unk_3e` (+0x3E, u8): number of unlocked entries in the active category. */
    public var numEntries: Int = 0

    /** `numDetailLines` (+0x3F, u8): wrapped line count of the active detail text. */
    public var numDetailLines: Int = 0

    /** `unk_40[20]` (+0x40): unlocked chapter category IDs. */
    public val chapterCategories: IntArray = IntArray(MAX_CATEGORIES)

    /** `unk_54[20]` (+0x54): unlocked topic category IDs. */
    public val topicCategories: IntArray = IntArray(MAX_CATEGORIES)

    /** `unk_68[20]` (+0x68): unlocked `gGuideTable` entry indices for the active category. */
    public val entries: IntArray = IntArray(MAX_ENTRIES)

    /** `unk_7c[6]` + `unk_ac` (slot 6): category list text handles (9 tiles wide). */
    public val categoryTexts: Array<Text> = Array(TEXT_RING_SIZE) { Text() }

    /** `unk_b4[6]` + `unk_e4` (slot 6): entry / detail list text handles (18 tiles wide). */
    public val entryTexts: Array<Text> = Array(TEXT_RING_SIZE) { Text() }

    /** `unk_ec` (+0xEC): bottom bar text handle (22 tiles wide). */
    public val bottomBarText: Text = Text()

    /** Resets scalar state fields (text handles are re-initialized by `Guide_Init`). */
    public fun reset() {
        categoryIdx = 0
        entryIdx = 0
        categoryScroll = 0
        entryScroll = 0
        unk2d = 0
        detailLinesScrolled = 0
        state = GUIDE_STATE_0
        sortMode = SORT_MODE_TOPIC
        numChapterCategories = 0
        numTopicCategories = 0
        numEntries = 0
        numDetailLines = 0
        chapterCategories.fill(0)
        topicCategories.fill(0)
        entries.fill(0)
    }

    /** Constants matching `include/bmguide.h`. */
    public companion object {
        /** `GUIDE_STATE_0` (0): browsing categories. */
        public const val GUIDE_STATE_0: Int = 0

        /** `GUIDE_STATE_1` (1): browsing entries. */
        public const val GUIDE_STATE_1: Int = 1

        /** `GUIDE_STATE_2` (2): reading detail text. */
        public const val GUIDE_STATE_2: Int = 2

        /** `GUIDE_SORT_MODE_TOPIC` (0). */
        public const val SORT_MODE_TOPIC: Int = 0

        /** `GUIDE_SORT_MODE_CHAPTER` (1). */
        public const val SORT_MODE_CHAPTER: Int = 1

        /** Max category slots (`unk_40` / `unk_54`). */
        public const val MAX_CATEGORIES: Int = 20

        /** Max entry slots (`unk_68`). */
        public const val MAX_ENTRIES: Int = 64

        /** Ring size covering 6 visible rows plus 1 offscreen scratch handle. */
        public const val TEXT_RING_SIZE: Int = 7
    }
}

/**
 * Per-proc state of `ProcScr_E_Guide1` (`struct GuideProc` in `include/bmguide.h`).
 */
public class GuideProcState {
    /** `unk_2c` (+0x2C). */
    public var unk2c: Int = 0

    /** `unk_34` (+0x34). */
    public var unk34: Int = 0

    /** `unk_38` (+0x38). */
    public var unk38: Int = 0

    /** `unk_3c` (+0x3C). */
    public var unk3c: Int = 0
}
