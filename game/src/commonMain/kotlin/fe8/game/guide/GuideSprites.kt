package fe8.game.guide

import fe8.game.RomView
import fe8.game.ui.MenuScrollBar
import fe8.game.ui.UiHand
import fe8.game.ui.UiVArrow
import gbafe.core.time.GameClock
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
 * Guide screen sprite child proc `gProcScr_Guide_DrawSprites` (`IS-8b`, `src/bmguide.c`):
 * [init] (`GuideSpriteDraw_Init`) and [loop] (`GuideSpriteDraw_Loop`).
 */
public class GuideSprites(
    private val rom: RomView,
    private val hardware: BgHardware,
    private val sprites: SpriteLayers,
    private val uiHand: UiHand,
    private val menuScrollBar: MenuScrollBar,
    private val state: GuideState,
    private val gameClock: GameClock,
) {
    private val bannerSprite: SpriteObject = rom.objN(SPRITE_BANNER_TEXT)
    private val selectSortSprite: SpriteObject = rom.objN(SPRITE_SELECT_SORT)
    private val bBackSprite: SpriteObject = rom.objN(SPRITE_B_BACK)
    private val object16x8: SpriteObject = rom.objN(UiVArrow.OBJECT_16X8)

    private val initFunc = ProcFunc { init() }
    private val loopFunc = ProcFunc { loop() }

    /**
     * Child sprite proc script `gProcScr_Guide_DrawSprites` (`0x08B12B1C`).
     *
     * Transcribed from src/bmguide.c: gProcScr_Guide_DrawSprites (not verified: data tables are
     * not in `decomp_functions.tsv`).
     */
    public val script: ProcScript = ProcScript(
        "gProcScr_Guide_DrawSprites",
        listOf(
            name("E_guideSub"),
            call(initFunc),
            repeat(loopFunc),
            end(),
        ),
    )

    /**
     * Unpacks vertical spinning arrow graphics at OBJ tile `0xE0`, palette bank 3.
     *
     * Ported from src/bmguide.c: GuideSpriteDraw_Init
     */
    public fun init() {
        UiVArrow.unpackUiVArrowGfx(hardware, rom, ARROW_OBJ_CHR, ARROW_OBJ_PAL)
    }

    /**
     * Draws Guide banner, `SELECT`/`B` button sprites, active/frozen hands, vertical scroll
     * arrows across `GUIDE_STATE_0..2`, and updates the menu scrollbar configuration.
     *
     * Ported from src/bmguide.c: GuideSpriteDraw_Loop
     */
    public fun loop() {
        val clock = gameClock.frames.toInt()

        sprites.put(3, 16, 8, bannerSprite, PAL_2_OAM2)
        if (state.state == GuideState.GUIDE_STATE_0) {
            sprites.put(3, 176, 3, selectSortSprite, PAL_2_OAM2)
        }
        sprites.put(3, 176, 15, bBackSprite, PAL_2_OAM2)

        val y1 = (state.categoryIdx - state.categoryScroll) * 2 + 5
        val y2 = (state.entryIdx - state.entryScroll) * 2 + 5

        when (state.state) {
            GuideState.GUIDE_STATE_0 -> {
                uiHand.displayUiHand(12, y1 * 8, clock)
                val catCount = if (state.sortMode != GuideState.SORT_MODE_TOPIC) {
                    state.numChapterCategories
                } else {
                    state.numTopicCategories
                }
                if (catCount > VISIBLE_ROWS) {
                    if (state.categoryScroll != 0) {
                        UiVArrow.displayUiVArrow(sprites, object16x8, 32, 32, ARROW_OAM2, 1, clock)
                    }
                    if (state.categoryScroll < catCount - VISIBLE_ROWS) {
                        UiVArrow.displayUiVArrow(sprites, object16x8, 32, 136, ARROW_OAM2, 0, clock)
                    }
                }
            }
            GuideState.GUIDE_STATE_1 -> {
                uiHand.displayFrozenUiHand(12, y1 * 8)
                uiHand.displayUiHand(80, y2 * 8, clock)
            }
            GuideState.GUIDE_STATE_2 -> {
                uiHand.displayFrozenUiHand(12, y1 * 8)
                if (state.numDetailLines > DETAIL_VISIBLE_LINES) {
                    if (state.detailLinesScrolled != 0) {
                        UiVArrow.displayUiVArrow(sprites, object16x8, 144, 56, ARROW_OAM2, 1, clock)
                    }
                    if (state.detailLinesScrolled < state.numDetailLines - DETAIL_VISIBLE_LINES) {
                        UiVArrow.displayUiVArrow(sprites, object16x8, 144, 128, ARROW_OAM2, 0, clock)
                    }
                }
            }
        }

        menuScrollBar.updateMenuScrollBarConfig(
            SCROLL_BAR_SEGMENTS,
            state.entryScroll * 16,
            state.numEntries,
            VISIBLE_ROWS,
        )
    }

    /** ROM addresses and layout constants for [GuideSprites]. */
    public companion object {
        /** ROM address of `gSprite_GuideBannerText`. */
        public const val SPRITE_BANNER_TEXT: Int = 0x08B12AA8

        /** ROM address of `gSprite_SelectButtonSort`. */
        public const val SPRITE_SELECT_SORT: Int = 0x08B12AC2

        /** ROM address of `gSprite_BButtonBack`. */
        public const val SPRITE_B_BACK: Int = 0x08B12AD0

        private const val ARROW_OBJ_CHR = 0xE0
        private const val ARROW_OBJ_PAL = 3
        private const val ARROW_OAM2 = ARROW_OBJ_CHR + (ARROW_OBJ_PAL shl 12)
        private const val PAL_2_OAM2 = 2 shl 12

        private const val VISIBLE_ROWS = 6
        private const val DETAIL_VISIBLE_LINES = 4
        private const val SCROLL_BAR_SEGMENTS = 10
    }
}
