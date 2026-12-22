package fe8.game.chapterstatus

import fe8.game.RomView
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.ChapterTitle
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitSprites
import fe8.game.bm.UnitSpritesOam
import gbafe.core.time.GameClock
import gbafe.proc.Proc
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.yield
import gbafe.render.BgHardware
import gbafe.render.SpriteLayers
import gbafe.render.SpriteObject
import gbafe.text.TextSystem

/**
 * Chapter status OBJ sprite drawer, faction-selector palette glow, and live playtime display
 * (`src/uichapterstatus.c`): [init] (`StatusScreenSpriteDraw_Init`), [loop]
 * (`StatusScreenSpriteDraw_Loop`), [updateStatusFactionSelectorGlow], and [script]
 * (`ProcScr_StatusScreenSpriteDraw`).
 *
 * @param rom ROM view holding `Sprite_ChapterStatus_*`, `gObject_32x16`, label graphics, and palettes
 * @param hardware BG/OBJ VRAM, `BG0` tilemap buffer, and palette buffer
 * @param sprites sprite layer lists receiving OAM objects
 * @param playSt `gPlaySt` checked for `PLAY_FLAG_POSTGAME` and chapter title lookup
 * @param text text system used by [TextSystem.putTime] on `BG0`
 * @param chapterMapGfx shared OBJ UI graphics loader (`LoadObjUIGfx`)
 * @param chapterTitle chapter title palette and graphic loader
 * @param unitSprites standing map sprite sheet animator (`SyncUnitSpriteSheet`)
 * @param unitSpritesOam unit map sprite OAM drawer (`PutUnitSprite`)
 * @param gameClock frame clock (`gGameClock`) driving playtime and sprite animation
 */
public class ChapterStatusSprites(
    private val rom: RomView,
    private val hardware: BgHardware,
    private val sprites: SpriteLayers,
    private val playSt: PlaySt,
    private val text: TextSystem,
    private val chapterMapGfx: ChapterMapGfx,
    private val chapterTitle: ChapterTitle,
    private val unitSprites: UnitSprites,
    private val unitSpritesOam: UnitSpritesOam,
    private val gameClock: GameClock,
) {
    private val spritePlayCountLabel: SpriteObject = rom.objN(SPRITE_PLAY_COUNT_LABEL)
    private val spritePlayerLabel: SpriteObject = rom.objN(SPRITE_PLAYER_LABEL)
    private val spriteEnemyLabel: SpriteObject = rom.objN(SPRITE_ENEMY_LABEL)
    private val spriteObjectiveLabel: SpriteObject = rom.objN(SPRITE_OBJECTIVE_LABEL)
    private val spriteTurnLabel: SpriteObject = rom.objN(SPRITE_TURN_LABEL)
    private val spriteFundsLabel: SpriteObject = rom.objN(SPRITE_FUNDS_LABEL)
    private val spriteFactionSelector: SpriteObject = rom.objN(SPRITE_FACTION_SELECTOR)
    private val spriteChapterBanner: SpriteObject = rom.objN(SPRITE_CHAPTER_BANNER)
    private val spritePlaytimeBanner: SpriteObject = rom.objN(SPRITE_PLAYTIME_BANNER)
    private val spriteChapterName: SpriteObject = rom.objN(SPRITE_CHAPTER_NAME)
    private val object32x16: SpriteObject = rom.objN(OBJECT_32X16)
    private val selectorBaseColor: Int = rom.u16(PAL_08A2E8F0 + SELECTOR_BASE_COLOR_INDEX * 2)

    /**
     * Child proc script `ProcScr_StatusScreenSpriteDraw` (`0x08A01CA4`): yields one frame, runs
     * [init], then repeats [loop] every frame until ended by `ChapterStatus_OnEnd`.
     *
     * Transcribed from src/uichapterstatus.c: ProcScr_StatusScreenSpriteDraw (not verified: procs
     * watch cannot tag a script directly; its yield, init, and loop timing are verified through
     * StatusScreenSpriteDraw_Init and StatusScreenSpriteDraw_Loop)
     */
    public val script: ProcScript = ProcScript(
        "ProcScr_StatusScreenSpriteDraw",
        listOf(
            yield(),
            call(ProcFunc { init(it) }),
            repeat(ProcFunc { loop(it) }),
            end(),
        ),
        newState = { ChapterStatusProcState() },
    )

    /**
     * Loads shared OBJ UI graphics, label/selector palettes (`0x14`, `0x17`), label tiles at OBJ
     * `0x340`, clears [ChapterStatusProcState.unk64], and loads the chapter title palette (`0x13`)
     * and graphics at OBJ `0x380` (`0xB80`).
     *
     * Ported from src/uichapterstatus.c: StatusScreenSpriteDraw_Init
     */
    public fun init(proc: Proc) {
        chapterMapGfx.loadObjUiGfx()

        applyPalette(PAL_STATUS_SCREEN_LABEL_SPRITES, OBJ_LABEL_PAL_BANK)
        applyPalette(PAL_08A2E8F0, OBJ_SELECTOR_PAL_BANK)

        rom.decompressInto(
            IMG_STATUS_SCREEN_LABEL_SPRITES,
            hardware.vram,
            OBJ_VRAM0 + OBJ_LABEL_CHR * TILE_SIZE_4BPP,
        )

        (proc.state as ChapterStatusProcState).unk64 = 0

        chapterTitle.sub80895B4(TITLE_PAL_CONFIG, OBJ_TITLE_PAL_BANK)
        chapterTitle.putChapterTitleGfx(TITLE_CHR_ARG, chapterTitle.getChapterTitleWM(playSt))
    }

    /**
     * Pushes all chapter-status banners, labels, faction selector, unit text strips, active unit
     * map sprite, and optional play-count icon to layer 4, updates playtime on `BG0`, syncs the
     * standing unit sprite sheet, and updates the faction selector palette glow.
     *
     * Partially ported from src/uichapterstatus.c: StatusScreenSpriteDraw_Loop (verified:
     * `unk_3f == 0` field status screen with non-zero `units[unitIndex]` and `timesCompleted == 0`;
     * unverified: `unk_3f != 0` prep screen branch, `units[unitIndex] == 0` null-unit branch, and
     * `timesCompleted != 0` play-count icon branch)
     */
    public fun loop(proc: Proc) {
        val parent = checkNotNull(proc.parent) {
            "ProcScr_StatusScreenSpriteDraw requires a parent proc"
        }
        val parentState = parent.state as ChapterStatusProcState

        sprites.put(SPRITE_LAYER, 4, 3, spriteChapterBanner, OAM2_CHAPTER_BANNER)
        sprites.put(SPRITE_LAYER, 150, 124, spritePlaytimeBanner, OAM2_PLAYTIME_BANNER)

        if (parentState.unk3f == 0) {
            sprites.put(SPRITE_LAYER, 4, 11, spriteChapterName, OAM2_CHAPTER_NAME)
        }

        sprites.put(
            SPRITE_LAYER,
            parentState.unitIndex * SELECTOR_X_STRIDE,
            SELECTOR_Y,
            spriteFactionSelector,
            OAM2_FACTION_SELECTOR,
        )

        sprites.put(SPRITE_LAYER, 8, 37, spritePlayerLabel, 0)
        sprites.put(SPRITE_LAYER, 64, 37, spriteEnemyLabel, 0)
        sprites.put(SPRITE_LAYER, 18, 115, spriteTurnLabel, 0)
        sprites.put(SPRITE_LAYER, 18, 131, spriteFundsLabel, 0)
        sprites.put(SPRITE_LAYER, 28, 67, spriteObjectiveLabel, 0)

        for (i in 0 until 2) {
            sprites.put(
                SPRITE_LAYER,
                UNIT_NAME_X + i * TEXT_STRIP_STRIDE_X,
                UNIT_NAME_Y,
                object32x16,
                OAM2_UNIT_NAME_BASE + i * TEXT_STRIP_TILE_STRIDE,
            )
        }

        sprites.put(SPRITE_LAYER, UNIT_LEVEL_X, UNIT_LEVEL_Y, object32x16, OAM2_UNIT_LEVEL)

        for (i in 0 until 2) {
            sprites.put(
                SPRITE_LAYER,
                UNIT_HP_X + i * TEXT_STRIP_STRIDE_X,
                UNIT_HP_Y,
                object32x16,
                OAM2_UNIT_HP_BASE + i * TEXT_STRIP_TILE_STRIDE,
            )
        }

        text.putTime(
            hardware.mapBuffer(0),
            TIME_BG0_OFFSET,
            TextSystem.COLOR_SYSTEM_BLUE,
            gameClock.get().toInt(),
            false,
        )

        hardware.enableBgSyncByMask(BG0_SYNC_BIT)

        val unitId = parentState.units[parentState.unitIndex]
        if (unitId != 0) {
            unitSpritesOam.putUnitSprite(SPRITE_LAYER, UNIT_SPRITE_X, UNIT_SPRITE_Y, unitId)
        }

        unitSprites.syncUnitSpriteSheet()

        if (parentState.timesCompleted != 0 && (playSt.chapterStateBits and PLAY_FLAG_POSTGAME) == 0) {
            sprites.put(SPRITE_LAYER, PLAY_COUNT_X, PLAY_COUNT_Y, spritePlayCountLabel, 0)
        }

        updateStatusFactionSelectorGlow(parent)
    }

    /**
     * Cycles `PAL_OBJ_COLOR(7, 14)` (`hardware.palette[0x17E]`) from `Pal_08A2E8F0[0x2F]` using a
     * triangle wave over [ChapterStatusProcState.timer], resetting `timer = 0` after computing the
     * current frame's color when [ChapterStatusProcState.unitIndex] changes from
     * [ChapterStatusProcState.unitIndexPrev].
     *
     * Ported from src/uichapterstatus.c: UpdateStatusFactionSelectorGlow
     */
    public fun updateStatusFactionSelectorGlow(proc: Proc) {
        val state = proc.state as ChapterStatusProcState
        val base = selectorBaseColor
        var mod = (state.timer ushr 1) and 0x1F

        state.timer = (state.timer + 1) and 0xFF

        if (mod > 16) {
            mod = 16 - (mod and 15)
        }

        if (state.unitIndex != state.unitIndexPrev) {
            state.unitIndexPrev = state.unitIndex
            state.timer = 0
        }

        val scale = 16 - mod
        val r = (((base and RED_MASK) * scale) shr 4) and RED_MASK
        val g = (((base and GREEN_MASK) * scale) shr 4) and GREEN_MASK
        val b = (((base and BLUE_MASK) * scale) shr 4) and BLUE_MASK
        hardware.palette[PAL_SELECTOR_GLOW_INDEX] = (r + g + b).toShort()

        hardware.enablePaletteSync()
    }

    private fun applyPalette(romAddr: Int, bankId: Int) {
        val dstStart = bankId * PALETTE_BANK_COLORS
        for (i in 0 until PALETTE_BANK_COLORS) {
            hardware.palette[dstStart + i] = rom.u16(romAddr + 2 * i).toShort()
        }
        hardware.enablePaletteSync()
    }

    /** ROM addresses, OAM2 constants, and layout coordinates for chapter-status sprites. */
    public companion object {
        /** ROM address of `gObject_32x16` (`src/ctc.c`). */
        public const val OBJECT_32X16: Int = 0x08590F8C

        /** ROM address of `Sprite_ChapterStatus_PlayCountLabel`. */
        public const val SPRITE_PLAY_COUNT_LABEL: Int = 0x08A01AA4

        /** ROM address of `Sprite_ChapterStatus_PlayerLabel`. */
        public const val SPRITE_PLAYER_LABEL: Int = 0x08A01AAC

        /** ROM address of `Sprite_ChapterStatus_EnemyLabel`. */
        public const val SPRITE_ENEMY_LABEL: Int = 0x08A01ABA

        /** ROM address of `Sprite_ChapterStatus_ObjectiveLabel`. */
        public const val SPRITE_OBJECTIVE_LABEL: Int = 0x08A01AC8

        /** ROM address of `Sprite_ChapterStatus_TurnLabel`. */
        public const val SPRITE_TURN_LABEL: Int = 0x08A01AD6

        /** ROM address of `Sprite_ChapterStatus_FundsLabel`. */
        public const val SPRITE_FUNDS_LABEL: Int = 0x08A01ADE

        /** ROM address of `Sprite_ChapterStatus_FactionSelector`. */
        public const val SPRITE_FACTION_SELECTOR: Int = 0x08A01AE6

        /** ROM address of `Sprite_ChapterStatus_ChapterBanner`. */
        public const val SPRITE_CHAPTER_BANNER: Int = 0x08A01B18

        /** ROM address of `Sprite_ChapterStatus_PlaytimeBanner`. */
        public const val SPRITE_PLAYTIME_BANNER: Int = 0x08A01B2C

        /** ROM address of `Sprite_ChapterStatus_ChapterName`. */
        public const val SPRITE_CHAPTER_NAME: Int = 0x08A01C7C

        /** ROM address of `Img_StatusScreenLabelSprites`. */
        public const val IMG_STATUS_SCREEN_LABEL_SPRITES: Int = 0x08A2E214

        /** ROM address of `Pal_StatusScreenLabelSprites`. */
        public const val PAL_STATUS_SCREEN_LABEL_SPRITES: Int = 0x08A2E4A4

        /** ROM address of `Pal_08A2E8F0`. */
        public const val PAL_08A2E8F0: Int = 0x08A2E8F0

        private const val OBJ_VRAM0 = 0x10000
        private const val TILE_SIZE_4BPP = 0x20
        private const val PALETTE_BANK_COLORS = 16
        private const val BG0_SYNC_BIT = 1 shl 0
        private const val PLAY_FLAG_POSTGAME = 1 shl 2

        private const val OBJ_LABEL_CHR = 0x340
        private const val OBJ_LABEL_PAL_BANK = 0x14
        private const val OBJ_SELECTOR_PAL_BANK = 0x17
        private const val OBJ_TITLE_PAL_BANK = 0x13
        private const val TITLE_PAL_CONFIG = 0x80
        private const val TITLE_CHR_ARG = 0xB80

        private const val SPRITE_LAYER = 4
        private const val OAM2_LAYER_SHIFT = 10
        private const val OAM2_PAL_SHIFT = 12

        private const val OAM2_CHAPTER_BANNER =
            0x180 + (1 shl OAM2_LAYER_SHIFT) + (8 shl OAM2_PAL_SHIFT)
        private const val OAM2_PLAYTIME_BANNER =
            0x180 + (1 shl OAM2_LAYER_SHIFT) + (9 shl OAM2_PAL_SHIFT)
        private const val OAM2_CHAPTER_NAME =
            0x380 + (1 shl OAM2_LAYER_SHIFT) + (3 shl OAM2_PAL_SHIFT)
        private const val OAM2_FACTION_SELECTOR =
            0x180 + (1 shl OAM2_LAYER_SHIFT) + (7 shl OAM2_PAL_SHIFT)
        private const val OAM2_UNIT_NAME_BASE = 0x3C0 + (10 shl OAM2_PAL_SHIFT)
        private const val OAM2_UNIT_LEVEL = 0x3D0 + (10 shl OAM2_PAL_SHIFT)
        private const val OAM2_UNIT_HP_BASE = 0x3D4 + (10 shl OAM2_PAL_SHIFT)

        private const val SELECTOR_X_STRIDE = 56
        private const val SELECTOR_Y = 44
        private const val UNIT_NAME_X = 160
        private const val UNIT_NAME_Y = 60
        private const val UNIT_LEVEL_X = 180
        private const val UNIT_LEVEL_Y = 75
        private const val UNIT_HP_X = 156
        private const val UNIT_HP_Y = 91
        private const val TEXT_STRIP_STRIDE_X = 32
        private const val TEXT_STRIP_TILE_STRIDE = 4
        private const val UNIT_SPRITE_X = 136
        private const val UNIT_SPRITE_Y = 61
        private const val PLAY_COUNT_X = 219
        private const val PLAY_COUNT_Y = 3

        private const val TIME_BG0_X = 19
        private const val TIME_BG0_Y = 16
        private const val TIME_BG0_OFFSET = TIME_BG0_Y * 32 + TIME_BG0_X

        private const val SELECTOR_BASE_COLOR_INDEX = 0x2F
        private const val PAL_SELECTOR_GLOW_INDEX = 0x100 + 7 * 16 + 14
        private const val RED_MASK = 0x1F
        private const val GREEN_MASK = 0x1F shl 5
        private const val BLUE_MASK = 0x1F shl 10
    }
}
