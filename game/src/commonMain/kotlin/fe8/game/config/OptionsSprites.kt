package fe8.game.config

import fe8.game.RomView
import fe8.game.ui.ItemIcon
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
 * Options screen sprite child proc `gProcScr_DrawConfigUiSprites` (`IS-7b`, `src/uiconfig.c`):
 * [configSpritesInit] (`ConfigSprites_Init`) and [drawConfigUiSprites] (`DrawConfigUiSprites`).
 */
public class OptionsSprites(
    private val rom: RomView,
    private val hardware: BgHardware,
    private val sprites: SpriteLayers,
    private val uiHand: UiHand,
    private val menuScrollBar: MenuScrollBar,
    private val optionsScreen: OptionsScreen,
    private val uiState: ConfigUiState,
    private val gameClock: GameClock,
    private val getGameOption: (index: Int) -> Int,
) {
    private val headerSprite: SpriteObject = rom.objN(SPRITE_CONFIG_HEADER)
    private val initFunc = ProcFunc { configSpritesInit() }
    private val loopFunc = ProcFunc { drawConfigUiSprites() }

    /**
     * Child sprite proc script `gProcScr_DrawConfigUiSprites` (`0x08A2ECA8`).
     *
     * Transcribed from src/uiconfig.c: gProcScr_DrawConfigUiSprites (not verified: data tables
     * are not in `decomp_functions.tsv`).
     */
    public val script: ProcScript = ProcScript(
        "gProcScr_DrawConfigUiSprites",
        listOf(
            name("DrawConfigUiSprites"),
            call(initFunc),
            repeat(loopFunc),
            end(),
        ),
    )

    /**
     * Loads icon palette 1 into OBJ palette bank 18 and unpacks vertical spinning arrows at OBJ
     * tile `0x80`, palette 3.
     *
     * Ported from src/uiconfig.c: ConfigSprites_Init
     */
    public fun configSpritesInit() {
        ItemIcon.loadIconPalette(hardware, rom, 1, 18)
        UiVArrow.unpackUiVArrowGfx(hardware, rom, ARROW_OBJ_CHR, ARROW_OBJ_PAL)
    }

    /**
     * Draws the options header sprite, frozen left-column hand, active selector hand, and updates
     * the menu scrollbar config.
     *
     * Partially ported from src/uiconfig.c: DrawConfigUiSprites
     *
     * Verified: header sprite, frozen hand, active hand, and 13-row scrollbar config update.
     * Unexercised: blinking "A Press" prompt for `GAME_OPTION_ANIMATION` value `3` (`Solo`).
     */
    public fun drawConfigUiSprites() {
        val optionIdx = optionsScreen.optionIdAt(uiState.selectedOptionIdx)
        val value = getGameOption(optionIdx)
        val clock = gameClock.frames.toInt()

        sprites.put(0, HEADER_X, HEADER_Y, headerSprite, HEADER_OAM2)

        val y = (uiState.selectedOptionIdx - uiState.headOptionIdx) * ROW_HEIGHT + ROW_BASE_Y
        uiHand.displayFrozenUiHand(FROZEN_HAND_X, y)
        uiHand.displayUiHand(optionsScreen.selectorXPos(optionIdx, value) - 2, y, clock)

        menuScrollBar.updateMenuScrollBarConfig(
            SCROLL_BAR_SEGMENTS,
            uiState.bg1YOffset,
            uiState.maxOption,
            OptionsScreen.VISIBLE_ROWS,
        )
    }

    /** ROM addresses and sprite layout constants for [OptionsSprites]. */
    public companion object {
        /** ROM address of `gSprite_ConfigurationUiHeader`. */
        public const val SPRITE_CONFIG_HEADER: Int = 0x08A2E986

        private const val ARROW_OBJ_CHR = 0x80
        private const val ARROW_OBJ_PAL = 3

        private const val HEADER_X = 18
        private const val HEADER_Y = 8
        private const val HEADER_OAM2 = 0xC0 + (2 shl 12)

        private const val FROZEN_HAND_X = 16
        private const val ROW_HEIGHT = 16
        private const val ROW_BASE_Y = 40
        private const val SCROLL_BAR_SEGMENTS = 10
    }
}
