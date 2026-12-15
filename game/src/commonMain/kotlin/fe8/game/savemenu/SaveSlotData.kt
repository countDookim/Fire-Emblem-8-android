package fe8.game.savemenu

import fe8.game.RomView
import fe8.game.bm.ChapterTitle
import fe8.game.bm.PLAY_FLAG_COMPLETE
import fe8.game.bm.PLAY_FLAG_HARD
import fe8.game.bm.PlaySt
import fe8.game.save.BmSaveLib
import gbafe.render.BgHardware

/**
 * The per-slot metadata and slot palettes of the save menu (`src/difficultymenu.c`), as far as the
 * post-chapter save menu runs them.
 *
 * It holds the three `EWRAM_OVERLAY` tables (`gPlayStChapterBits`, `gPlayStChapterMode`,
 * `gPlayStOptionBits`) and fills the slot fields of `struct SaveMenuProc` kept in [Slots].
 *
 * @param lib the save library whose SRAM the slots are read from.
 * @param chapterTitle supplies `GetChapterTitleExtra` and the title palette loader.
 * @param hardware the palette buffer (`gPaletteBuffer`) that is written.
 * @param rom the ROM the difficult-slot palette colours are read from.
 * @param chapterIndexOnWmNode `LoadSavedWMStuff(slot, &gmap)` followed by
 *   `GetChapterIndexOnWmNode(&gmap)`: the chapter index of the world map node a world map save
 *   (`save_menu_type == 4`, not complete) stands on. Not run by the capture; the default throws.
 */
public class SaveSlotData(
    private val lib: BmSaveLib,
    private val chapterTitle: ChapterTitle,
    private val hardware: BgHardware,
    private val rom: RomView,
    private val chapterIndexOnWmNode: (Int) -> Int = {
        TODO("LoadSavedWMStuff / GetChapterIndexOnWmNode: save_menu_type 4 slot")
    },
) {
    /** The slot fields of `struct SaveMenuProc` that [saveMenuInitSaveSlotData] writes. */
    public class Slots {
        /**
         * `chapter_idx[3]` (u8, 0x37): the title image id of each slot, `0xFF` for an empty slot.
         */
        public val chapterIdx: IntArray = IntArray(SLOT_COUNT)

        /**
         * `unk_3a[3]` (`u8`, +0x3A in the decomp): per-slot extras eligibility flags — bit 0
         * (`SLOT_FLAG_NOT_FIRST_CHAPTER`) from `IsGameNotFirstChapter`, bit 1 (`SLOT_FLAG_EID_8A`)
         * from `LoadSavedEid8A` (permanent event flag `0x8A`), bit 2 (`SLOT_FLAG_COMPLETE`) from
         * `PLAY_FLAG_COMPLETE`.
         */
        public val slotFlags: IntArray = IntArray(SLOT_COUNT)

        /** `played_time[3]` (0x48): `time_saved` in frames of each save slot. */
        public val playedTime: IntArray = IntArray(SLOT_COUNT)

        /** `total_time` (0x54): `time_saved` in frames of the suspend save. */
        public var totalTime: Int = 0

        /** `sus_slot_cur` (u8, 0x3F): the game slot the suspend save was made in (`0xFF` none). */
        public var susSlotCur: Int = EMPTY_SLOT_IDX

        /**
         * `unk_44` (`u16`, +0x44 in the decomp): suspend bookmark spin angle and reciprocal scale
         * (`0x100` at rest, or `0xF0` once the suspend save was found invalid / dismissed).
         */
        public var bookmarkAngleScale: Int = BOOKMARK_REST_SCALE
    }

    /** `gPlayStChapterBits[4]`: `chapterStateBits` of each slot's saved `PlaySt`. */
    public val playStChapterBits: IntArray = IntArray(TABLE_SIZE)

    /** `gPlayStChapterMode[4]`: `chapterModeIndex` of each slot's saved `PlaySt`. */
    public val playStChapterMode: IntArray = IntArray(TABLE_SIZE)

    /** `gPlayStOptionBits[4]`: the 8 `config` bytes (`PlaySt` 0x40..0x47) of each slot. */
    public val playStOptionBits: Array<ByteArray> = Array(TABLE_SIZE) { ByteArray(CONFIG_SIZE) }

    private val playSt = PlaySt()

    /** Stand-in for the BIOS bytes `IsGameNotFirstChapter` reads: a non-zero `chapterIndex`. */
    private val biosPlaySt = PlaySt().also { it.chapterIndex = 1 }
    private val encoded = ByteArray(PlaySt.SIZE)

    /**
     * Ported from src/difficultymenu.c: SaveMenuInitSaveSlotData
     *
     * Fills the metadata of [slot] in [slots]: for a game slot (`0..2`, `SAVE_ID_GAME0..2`) from
     * its saved `PlaySt`, or the empty-slot values (`0xFF` title, no time, cleared tables) when
     * the slot is not valid; for the suspend slots (`3` and `4`, `SAVE_ID_SUSPEND` and
     * `SAVE_ID_SUSPEND_ALT`) only while [Slots.bookmarkAngleScale] (`unk_44`) is `0x100`, taking
     * `sus_slot_cur` and `total_time` from suspend slot 3, or setting `unk_44` to `0xF0` when
     * there is no valid suspend save.
     *
     * The C passes the slot number itself as the `PlaySt` pointer of `IsGameNotFirstChapter`
     * (marked `BUG?`), which reads BIOS memory; the capture shows it answers true for slots 0..2
     * (including slot 0 holding chapter 0). The port passes [biosPlaySt], a stand-in `PlaySt`
     * that gives that answer, so bit 0 of `unk_3a` is always set for a valid game slot.
     *
     * Verified on three valid game slots, the suspend slots 3 and 4, the `config` copy, and the
     * empty-slot + no-suspend branches (`PC-11l`, `ram_trace_title_empty_wrap` and
     * `ram_trace_title_slot_nav`). Not run by the capture (transcribed only): the world map
     * branch ([chapterIndexOnWmNode]).
     */
    public fun saveMenuInitSaveSlotData(slot: Int, slots: Slots) {
        if (slot < SLOT_COUNT) {
            if (lib.isSaveValid(slot)) {
                lib.readGameSavePlaySt(slot, playSt)
                var chapterIndex = playSt.chapterIndex
                val complete = playSt.chapterStateBits and PLAY_FLAG_COMPLETE != 0
                if (!complete && playSt.saveMenuType == SAVE_MENU_TYPE_WORLD_MAP) {
                    chapterIndex = chapterIndexOnWmNode(slot)
                }
                val savedChapterIndex = playSt.chapterIndex
                playSt.chapterIndex = chapterIndex
                slots.chapterIdx[slot] = chapterTitle.getChapterTitleExtra(playSt)
                playSt.chapterIndex = savedChapterIndex
                slots.playedTime[slot] = playSt.timeSaved
                slots.slotFlags[slot] = 0
                if (lib.isGameNotFirstChapter(biosPlaySt)) {
                    slots.slotFlags[slot] = slots.slotFlags[slot] or SLOT_FLAG_NOT_FIRST_CHAPTER
                }
                if (lib.loadSavedEid8A(slot)) {
                    slots.slotFlags[slot] = slots.slotFlags[slot] or SLOT_FLAG_EID_8A
                }
                if (playSt.chapterStateBits and PLAY_FLAG_COMPLETE != 0) {
                    slots.slotFlags[slot] = slots.slotFlags[slot] or SLOT_FLAG_COMPLETE
                }
                playStChapterBits[slot] = playSt.chapterStateBits
                playStChapterMode[slot] = playSt.chapterModeIndex
                playSt.encode(encoded, 0)
                encoded.copyInto(
                    playStOptionBits[slot], 0, CONFIG_OFFSET, CONFIG_OFFSET + CONFIG_SIZE,
                )
            } else {
                slots.chapterIdx[slot] = EMPTY_SLOT_IDX
                slots.slotFlags[slot] = 0
                slots.playedTime[slot] = 0
                playStChapterBits[slot] = 0
                playStChapterMode[slot] = 0
                playStOptionBits[slot].fill(0)
            }
        } else if (slots.bookmarkAngleScale == BOOKMARK_REST_SCALE) {
            if (lib.isValidSuspendSave(SAVE_ID_SUSPEND)) {
                lib.readSuspendSavePlaySt(SAVE_ID_SUSPEND, playSt)
                slots.susSlotCur = playSt.gameSaveSlot
                slots.totalTime = playSt.timeSaved
            } else {
                slots.bookmarkAngleScale = BOOKMARK_DISMISS_START_SCALE
            }
        }
    }

    /**
     * Ported from src/difficultymenu.c: SaveMenuInitSlotPalette
     *
     * Loads the two title OBJ palette rows of each of the three slots (banks `0x1A + 2 * i` and
     * `0x1B + 2 * i`, i.e., `PAL_OBJ(10 + 2 * i)` and `PAL_OBJ(11 + 2 * i)`) via
     * [ChapterTitle.sub80895B4]: the config bits pick the hard row (`PLAY_FLAG_HARD` -> `4`),
     * the mode rows (`0x10` common, `0x20` Eirika, `0x40` Ephraim, overridden to `0x20` when
     * `config.controller != 0` and mode != Ephraim), and the dimmed row (`2`) for every slot
     * except [slot]; the first bank also sets bit 0 (`gPal_08A07AD8` vs `gPal_08A07C58`).
     */
    public fun saveMenuInitSlotPalette(slot: Int) {
        for (i in 0 until SLOT_COUNT) {
            var flags = if (playStChapterBits[i] and PLAY_FLAG_HARD != 0) TITLE_PAL_HARD else 0
            val controller = (readU32Le(playStOptionBits[i]) ushr CONTROLLER_BIT) and 1
            val mode = playStChapterMode[i]
            if (controller == 0) {
                if (mode == CHAPTER_MODE_COMMON) flags = flags or TITLE_PAL_MODE_COMMON
                if (mode == CHAPTER_MODE_EIRIKA) {
                    flags = (flags or TITLE_PAL_MODE_EIRIKA) and BYTE_MASK
                }
                if (mode == CHAPTER_MODE_EPHRAIM) flags = flags or TITLE_PAL_MODE_EPHRAIM
            } else if (mode == CHAPTER_MODE_EPHRAIM) {
                flags = flags or TITLE_PAL_MODE_EPHRAIM
            } else {
                flags = (flags or TITLE_PAL_MODE_EIRIKA) and BYTE_MASK
            }
            if (i != slot) flags = (flags or TITLE_PAL_DIMMED) and BYTE_MASK
            chapterTitle.sub80895B4(flags or TITLE_PAL_TABLE_ALT, i * 2 + SLOT_TITLE_PAL_BASE)
            chapterTitle.sub80895B4(flags, i * 2 + SLOT_TITLE_PAL_SECOND)
        }
        hardware.enablePaletteSync()
    }

    /**
     * Transcribed from src/difficultymenu.c: SaveDrawSetDifficultSlotPalette (not verified: the
     * capture has no `PLAY_FLAG_HARD` slot)
     *
     * Pulses seven colours (`PAL_OBJ_COLOR(10 + 2 * slot, 9..15)`) of the hard slots' title
     * palette: for each slot with `PLAY_FLAG_HARD`, blends two ROM colour sets per RGB555 channel
     * by `([frameCounter] >> 1) & 0x1F` (folded to `0..0x10`; `param_1` in the decomp), with
     * [selectedSlot] (`param_2` in the decomp) blending the bright pair and unselected slots
     * blending the dim pair.
     */
    public fun saveDrawSetDifficultSlotPalette(frameCounter: Int, selectedSlot: Int) {
        var blendWeight = (frameCounter shr 1) and PULSE_PHASE_MASK
        if (blendWeight > PULSE_WEIGHT_MAX) {
            blendWeight = PULSE_WEIGHT_MAX - (blendWeight and PULSE_PHASE_MIRROR_MASK)
        }
        for (slot in 0 until SLOT_COUNT) {
            if (playStChapterBits[slot] and PLAY_FLAG_HARD == 0) continue
            var palIndex = slot * SLOT_PALETTE_STRIDE + DIFFICULT_PAL_BASE_OFFSET
            val startColors = rom.pal(
                if (slot == selectedSlot) PAL_SELECTED_A else PAL_OTHER_A,
                PULSE_COLORS,
            )
            val endColors = rom.pal(
                if (slot == selectedSlot) PAL_SELECTED_B else PAL_OTHER_B,
                PULSE_COLORS,
            )
            val inverseWeight = PULSE_WEIGHT_MAX - blendWeight
            for (colorIdx in 0 until PULSE_COLORS) {
                val colorA = startColors[colorIdx].toInt() and UINT16_MASK
                val colorB = endColors[colorIdx].toInt() and UINT16_MASK
                val red = (
                    ((colorA and RGB_RED_MASK) * blendWeight +
                        inverseWeight * (colorB and RGB_RED_MASK)) shr PULSE_BLEND_SHIFT
                    ) and RGB_RED_MASK
                val green = (
                    ((colorA and RGB_GREEN_MASK) * blendWeight +
                        inverseWeight * (colorB and RGB_GREEN_MASK)) shr PULSE_BLEND_SHIFT
                    ) and RGB_GREEN_MASK
                val blue = (
                    ((colorA and RGB_BLUE_MASK) * blendWeight +
                        inverseWeight * (colorB and RGB_BLUE_MASK)) shr PULSE_BLEND_SHIFT
                    ) and RGB_BLUE_MASK
                hardware.palette[palIndex++] = (red + green + blue).toShort()
            }
        }
        hardware.enablePaletteSync()
    }

    /** Decodes the first 4 bytes of [bytes] (little-endian `u32`, `PlaySt_OptionBits`). */
    private fun readU32Le(bytes: ByteArray): Int =
        (bytes[0].toInt() and BYTE_MASK) or ((bytes[1].toInt() and BYTE_MASK) shl 8) or
            ((bytes[2].toInt() and BYTE_MASK) shl 16) or ((bytes[3].toInt() and BYTE_MASK) shl 24)

    private companion object {
        const val SLOT_COUNT = 3
        const val TABLE_SIZE = 4
        const val EMPTY_SLOT_IDX = 0xFF
        const val SAVE_ID_SUSPEND = 3
        const val SAVE_MENU_TYPE_WORLD_MAP = 4
        const val SLOT_FLAG_NOT_FIRST_CHAPTER = 1 shl 0
        const val SLOT_FLAG_EID_8A = 1 shl 1
        const val SLOT_FLAG_COMPLETE = 1 shl 2
        const val BOOKMARK_REST_SCALE = 0x100
        const val BOOKMARK_DISMISS_START_SCALE = 0xF0
        const val CONFIG_OFFSET = 0x40
        const val CONFIG_SIZE = 8
        const val CONTROLLER_BIT = 21
        const val CHAPTER_MODE_COMMON = 1
        const val CHAPTER_MODE_EIRIKA = 2
        const val CHAPTER_MODE_EPHRAIM = 3
        const val TITLE_PAL_TABLE_ALT = 1 shl 0
        const val TITLE_PAL_DIMMED = 1 shl 1
        const val TITLE_PAL_HARD = 1 shl 2
        const val TITLE_PAL_MODE_COMMON = 0x10
        const val TITLE_PAL_MODE_EIRIKA = 0x20
        const val TITLE_PAL_MODE_EPHRAIM = 0x40
        const val SLOT_TITLE_PAL_BASE = 0x1A
        const val SLOT_TITLE_PAL_SECOND = 0x1B
        const val PULSE_COLORS = 7
        const val PULSE_PHASE_MASK = 0x1F
        const val PULSE_PHASE_MIRROR_MASK = 0xF
        const val PULSE_WEIGHT_MAX = 0x10
        const val PULSE_BLEND_SHIFT = 4
        const val SLOT_PALETTE_STRIDE = 0x20
        const val DIFFICULT_PAL_BASE_OFFSET = 0xA0 + 0x109
        const val RGB_RED_MASK = 0x1F
        const val RGB_GREEN_MASK = 0x3E0
        const val RGB_BLUE_MASK = 0x7C00
        const val BYTE_MASK = 0xFF
        const val UINT16_MASK = 0xFFFF

        /** `gUnknown_08A07AEA` / `gUnknown_08A07BEA`: the selected slot's colour pair. */
        const val PAL_SELECTED_A = 0x08A07AEA
        const val PAL_SELECTED_B = 0x08A07BEA

        /** `gUnknown_08A07B0A` / `gUnknown_08A07C0A`: the other slots' colour pair. */
        const val PAL_OTHER_A = 0x08A07B0A
        const val PAL_OTHER_B = 0x08A07C0A
    }
}
