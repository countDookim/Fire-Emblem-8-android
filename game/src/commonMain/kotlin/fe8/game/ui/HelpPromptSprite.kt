package fe8.game.ui

import fe8.game.RomView
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.yield
import gbafe.render.BgHardware
import gbafe.render.SpriteLayers
import gbafe.render.SpriteObject

/**
 * Per-proc state of `gProcScr_HelpPromptSpr` (`struct HelpPromptSprProc` at `+0x2C..` in
 * `include/statscreen.h`), storing the screen position and OAM palette reference of the
 * `"R is Info"` prompt sprite.
 */
public class HelpPromptSprState {
    /** `xDisplay` (+0x2C): horizontal screen position of the prompt sprite in pixels. */
    public var xDisplay: Int = 0

    /** `yDisplay` (+0x30): vertical screen position of the prompt sprite in pixels. */
    public var yDisplay: Int = 0

    /**
     * `tileref` (+0x34): OAM attribute 2 base (`TILEREF(0, 0xF & palid)`) encoding tile 0 and the
     * 4-bit OBJ palette bank (`0..15`).
     */
    public var tileref: Int = 0
}

/**
 * The `"R is Info"` prompt sprite (`sSprite_MetaHelp`, `gProcScr_HelpPromptSpr` in
 * `src/statscreen.c`) shown on the stat screen and save/title menu to indicate R-button help:
 * [startHelpPromptSprite] starts (or reuses) the proc, which submits the two-part OAM prompt
 * (32x16 at tile `0xB` + 8x16 at tile `0xF`) to sprite layer 0 every frame, and
 * [endHelpPromptSprite] ends it. `MoveHelpPromptSprite` is not run by the title menu captures and
 * is not ported here.
 *
 * @param engine proc scheduler running `gProcScr_HelpPromptSpr`
 * @param layers sprite layer lists receiving the prompt object
 * @param hardware palette buffer for `ApplyPalette`
 * @param rom ROM view holding `sSprite_MetaHelp` and `Pal_MapBattleInfoNum`
 */
public class HelpPromptSprite(
    private val engine: ProcEngine,
    private val layers: SpriteLayers,
    private val hardware: BgHardware,
    private val rom: RomView,
) {
    private val promptSprite: SpriteObject = rom.objN(SPRITE_META_HELP)

    /**
     * `gProcScr_HelpPromptSpr`: yields one frame, then repeats [helpPromptOnIdle] until ended.
     *
     * Transcribed from src/statscreen.c: gProcScr_HelpPromptSpr (not verified: the procs watch
     * cannot tag a script; the one-frame yield shows as the proc's first drawn frame)
     */
    public val script: ProcScript = ProcScript(
        "gProcScr_HelpPromptSpr",
        listOf(
            yield(),
            repeat(ProcFunc { helpPromptOnIdle(it) }),
            end(),
        ),
        newState = { HelpPromptSprState() },
    )

    /**
     * Draws `sSprite_MetaHelp` on sprite layer 0 ([PROMPT_LAYER]) at the proc's `(xDisplay,
     * yDisplay)` coordinates with its [HelpPromptSprState.tileref].
     *
     * Ported from src/statscreen.c: HelpPrompt_OnIdle
     */
    public fun helpPromptOnIdle(proc: Proc) {
        val state = proc.state as HelpPromptSprState
        layers.put(PROMPT_LAYER, state.xDisplay, state.yDisplay, promptSprite, state.tileref)
    }

    /**
     * Loads `Pal_MapBattleInfoNum` into OBJ palette bank `palId + 0x10`, starts
     * `gProcScr_HelpPromptSpr` under [parent] if not already active, and updates its display
     * position and OAM2 palette reference (`palid` in the decomp).
     *
     * Ported from src/statscreen.c: StartHelpPromptSprite
     */
    public fun startHelpPromptSprite(x: Int, y: Int, palId: Int, parent: Proc): Proc {
        var proc = engine.find(script)
        applyPalette(PAL_MAP_BATTLE_INFO_NUM, palId + OBJ_PALETTE_BASE)
        if (proc == null) proc = engine.start(script, parent)
        val state = proc.state as HelpPromptSprState
        state.xDisplay = x
        state.yDisplay = y
        state.tileref = (palId and PAL_BANK_MASK) shl OAM2_PAL_SHIFT
        return proc
    }

    /**
     * Ends the running `gProcScr_HelpPromptSpr` proc if one exists (`SaveMenu_EndHelpPromptSprite`
     * calls this on `B` back to main).
     *
     * Ported from src/statscreen.c: EndHelpPromptSprite
     */
    public fun endHelpPromptSprite() {
        engine.find(script)?.let { engine.end(it) }
    }

    /** Copies one 16-color RGB555 palette from [romAddress] into palette bank [palId]. */
    private fun applyPalette(romAddress: Int, palId: Int) {
        for (i in 0 until COLORS_PER_PALETTE) {
            hardware.palette[palId * COLORS_PER_PALETTE + i] =
                rom.u16(romAddress + BYTES_PER_COLOR * i).toShort()
        }
        hardware.enablePaletteSync()
    }

    /** Addresses, layer, and OAM constants of the `"R is Info"` prompt sprite. */
    public companion object {
        /** ROM address of `sSprite_MetaHelp` (`src/statscreen.c`). */
        public const val SPRITE_META_HELP: Int = 0x08A00B10

        /** ROM address of `Pal_MapBattleInfoNum` (`include/prepscreen.h`). */
        public const val PAL_MAP_BATTLE_INFO_NUM: Int = 0x08A1D79C

        /** Highest-priority OAM sprite layer used by `PutSprite(0, ...)` in `HelpPrompt_OnIdle`. */
        public const val PROMPT_LAYER: Int = 0

        /** OBJ palettes start at bank 16 in `gPaletteBuffer` (`OBPAL_OFFSET` / `+0x10`). */
        private const val OBJ_PALETTE_BASE = 0x10
        private const val PAL_BANK_MASK = 0xF
        private const val OAM2_PAL_SHIFT = 12
        private const val COLORS_PER_PALETTE = 16
        private const val BYTES_PER_COLOR = 2
    }
}
