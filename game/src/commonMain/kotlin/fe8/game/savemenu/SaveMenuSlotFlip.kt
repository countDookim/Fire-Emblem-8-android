package fe8.game.savemenu

import fe8.game.RomView
import fe8.game.bm.ChapterTitle
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.render.OamBuffer

/**
 * The step after a save slot was chosen in the post-chapter save menu (`PC-4e2`,
 * `src/savemenu.c`): [saveMenuRegisterSlotSelected] starts the slot box flip and
 * [saveMenuWaitSlotBoxScrolling] drives it: refreshes slot 0 metadata, flips OBJ affine matrix
 * `sus_slot`, rebuilds the option bitfields ([SaveMenuChoice]) and picks the next proc label.
 *
 * @param engine proc scheduler, for `Proc_Goto`
 * @param rom ROM view supplying the sine table
 * @param oam OAM shadow buffer (`gOam`) whose affine matrix `sus_slot` is flipped
 * @param chapterTitle chapter title loader (`PutChapterTitleGfx`)
 * @param slotData slot metadata and palette loader
 * @param choice option bitfield builder (`InitSaveMenuChoice`)
 */
public class SaveMenuSlotFlip(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val oam: OamBuffer,
    private val chapterTitle: ChapterTitle,
    private val slotData: SaveSlotData,
    private val choice: SaveMenuChoice,
    /** Callbacks for the parts that other tasks own. */
    public val hooks: Hooks = Hooks(),
) {
    /** External callbacks. Defaults are no-ops until their owning tasks are ported. */
    public class Hooks(
        /** `PlaySoundEffect(songId)`. */
        public var playSoundEffect: (songId: Int) -> Unit = {},
        /** `StartBgmVolumeChange(volume, end, time, proc)`. */
        public var startBgmVolumeChange: (Int, Int, Int, Proc?) -> Unit = { _, _, _, _ -> },
        /** `SaveMenuModifySaveSlot(slot, valid, position)`; wired by [SaveMenuAssembly]. */
        public var modifySaveSlot: (slot: Int, valid: Boolean, position: Int) -> Int =
            { slot, _, _ -> slot },
    )

    /**
     * Starts the slot flip: jump target [SaveMenuPostChapter.PL_SAVEMENU_SLOT_SELECTED] and a
     * zeroed frame counter.
     *
     * Ported from src/savemenu.c: SaveMenuRegisterSlotSelected
     */
    public fun saveMenuRegisterSlotSelected(proc: Proc) {
        val state = proc.state as SaveMenuState
        state.jumpLabel = SaveMenuPostChapter.PL_SAVEMENU_SLOT_SELECTED
        state.scrollCnt = 0
    }

    /**
     * One frame of the slot box flip: at frame 8 refreshes the data, title image and palette of
     * slot `sus_slot` and of suspend slot `SAVE_ID_SUSPEND_ALT` (4); at frame `0x20` rebuilds the
     * options and jumps on; at `0x30` returns to the main menu. Frames `0..0xF` update OBJ affine
     * matrix `sus_slot` so the slot box squashes vertically to frame 7 and reopens through
     * frame 16.
     *
     * Partially ported from src/savemenu.c: SaveMenuWaitSlotBoxScrolling. Verified (`PC-cap1`
     * `ram_trace_prologue_end` `f9805..9844` for `MAIN_MENU_OPTION_INVALID` and affine flip;
     * `PC-11m` `ram_trace_title_copy_erase` and `ram_trace_title_erase_suspend` for frame 8
     * with non-zero `sus_slot`, valid and empty `chapter_idx`, and slot 4 suspend valid/invalid
     * `unk_44 = 0xF0`, for frame `0x20` `cursor_slot != 0xFF` restore and
     * `SaveMenuModifySaveSlot` advance, and for frame `0x30` `PL_SAVEMENU_BACK_TO_MAIN` reset
     * when the active option leaves `main_options`). Unverified: the `MAIN_MENU_OPTION_NEW_GAME`
     * branch at frame `0x20`.
     */
    public fun saveMenuWaitSlotBoxScrolling(proc: Proc) {
        val state = proc.state as SaveMenuState
        if (state.scrollCnt == SCROLL_FRAME_REFRESH_DATA) {
            slotData.saveMenuInitSaveSlotData(state.susSlot, state.slots)
            slotData.saveMenuInitSaveSlotData(SAVE_ID_SUSPEND_ALT, state.slots)
            val chapterIdx = state.slots.chapterIdx[state.susSlot]
            val titleBase = (OBJ_PRIORITY_2 + OBJCHR_SAVEMENU_TITLEGFX) * TILE_SIZE_4BPP
            val chr = ((state.susSlot * TITLE_SLOT_BYTES + titleBase) and VRAM_OFFSET_MASK) /
                TILE_SIZE_4BPP
            val titleId = if (chapterIdx != EMPTY_SLOT_IDX) chapterIdx else EMPTY_TITLE_ID
            chapterTitle.putChapterTitleGfx(chr, titleId)
            slotData.saveMenuInitSlotPalette(state.susSlot)
        } else if (state.scrollCnt == SCROLL_FRAME_NEXT_STATE) {
            choice.initSaveMenuChoice(state)

            if (state.mainSelBitfile == PostSaveMenu.MAIN_MENU_OPTION_NEW_GAME) {
                engine.goto(proc, PL_SAVEMENU_NEW_GAME)
                hooks.startBgmVolumeChange(
                    BGM_FADE_START_VOL,
                    BGM_FADE_END_VOL,
                    BGM_FADE_DURATION,
                    null,
                )
            } else if (state.mainSelBitfile == PostSaveMenu.MAIN_MENU_OPTION_INVALID) {
                engine.goto(proc, SaveMenuPostChapter.PL_SAVEMENU_EXIT_FADE)
            } else if (state.mainSelBitfile and state.mainOptions != 0) {
                if (state.cursorSlot != EMPTY_SLOT_IDX) {
                    state.susSlot = state.cursorSlot
                    state.cursorSlot = EMPTY_SLOT_IDX
                } else {
                    state.susSlot = hooks.modifySaveSlot(state.susSlot, true, SLOT_SEARCH_FORWARD)
                }
                engine.goto(proc, SaveMenuPostChapter.PL_SAVEMENU_SAVE_SLOT_SEL)
            }
        } else if (state.scrollCnt == SCROLL_FRAME_RETURN_TO_MAIN) {
            state.susSlot = 0
            state.cursorSlot = EMPTY_SLOT_IDX
            state.scrollCnt = 0
            state.mainSelect = 0
            state.mainSelBitfile = SaveMenuChoice.saveMenuGetBitfile(state.mainOptions, 0)
            hooks.playSoundEffect(SONG_SE_SYS_WINDOW_CANSEL1)
            engine.goto(proc, PL_SAVEMENU_BACK_TO_MAIN)
            return
        }

        val frame = state.scrollCnt
        if (frame == FLIP_END_FRAME) {
            setAffine(state.susSlot, AFFINE_UNIT)
        } else if (frame <= FLIP_COLLAPSE_END_FRAME) {
            setAffine(state.susSlot, AFFINE_UNIT - frame * FLIP_SCALE_STEP)
        } else if (frame < FLIP_END_FRAME) {
            setAffine(state.susSlot, frame * FLIP_SCALE_STEP - FLIP_REOPEN_BASE)
        }
        state.scrollCnt = (frame + 1) and BYTE_MASK
    }

    /**
     * Writes OAM affine matrix [slot] (`0..2`) at angle 0 with vertical reciprocal scale [yScale]
     * (`0x100` = 1x height, smaller values squash the slot box vertically during the flip).
     */
    private fun setAffine(slot: Int, yScale: Int) {
        val sin0 = rom.u16(SIN_LOOKUP).toShort().toInt()
        val cos0 = rom.u16(SIN_LOOKUP + COS_OFFSET * S16_BYTES).toShort().toInt()
        oam.setObjAffine(
            slot,
            cos0 * AFFINE_NUMERATOR_SCALE / AFFINE_UNIT,
            -sin0 * AFFINE_NUMERATOR_SCALE / yScale,
            sin0 * AFFINE_NUMERATOR_SCALE / AFFINE_UNIT,
            cos0 * AFFINE_NUMERATOR_SCALE / yScale,
        )
    }

    private companion object {
        const val PL_SAVEMENU_BACK_TO_MAIN = 4
        const val PL_SAVEMENU_NEW_GAME = 18
        const val SONG_SE_SYS_WINDOW_CANSEL1 = 0x6B
        const val SIN_LOOKUP = SaveMenuScreen.SIN_LOOKUP_ADDRESS
        const val COS_OFFSET = 0x40
        const val S16_BYTES = 2
        const val AFFINE_UNIT = 0x100
        const val AFFINE_NUMERATOR_SCALE = 16
        const val SAVE_ID_SUSPEND_ALT = 4
        const val EMPTY_SLOT_IDX = 0xFF
        const val EMPTY_TITLE_ID = -1
        const val SLOT_SEARCH_FORWARD = 1
        const val SCROLL_FRAME_REFRESH_DATA = 8
        const val SCROLL_FRAME_NEXT_STATE = 0x20
        const val SCROLL_FRAME_RETURN_TO_MAIN = 0x30
        const val FLIP_COLLAPSE_END_FRAME = 7
        const val FLIP_END_FRAME = 0x10
        const val FLIP_SCALE_STEP = 0x20
        const val FLIP_REOPEN_BASE = 0xE0
        const val BGM_FADE_START_VOL = 0xC0
        const val BGM_FADE_END_VOL = 0
        const val BGM_FADE_DURATION = 0x10
        const val BYTE_MASK = 0xFF
        const val OBJ_PRIORITY_2 = 2 shl 10
        const val TILE_SIZE_4BPP = 0x20
        const val TITLE_SLOT_BYTES = 0x800
        const val VRAM_OFFSET_MASK = 0x1FFFF
        const val OBJCHR_SAVEMENU_TITLEGFX = SaveMenuScreen.OBJCHR_SAVEMENU_TITLEGFX
    }
}
