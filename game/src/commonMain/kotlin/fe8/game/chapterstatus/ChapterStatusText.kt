package fe8.game.chapterstatus

import fe8.game.RomView
import fe8.game.bm.BattleMapKind
import fe8.game.bm.BattleMapNodes
import fe8.game.bm.BmGold
import fe8.game.bm.ChapterData
import fe8.game.bm.PlaySt
import fe8.game.bm.StructCodec
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitSprites
import fe8.game.bm.UnitTable
import gbafe.proc.Proc
import gbafe.render.BgHardware
import gbafe.text.MsgStrings
import gbafe.text.TextInitInfo
import gbafe.text.TextSystem

/**
 * Chapter status text, unit strip, portrait, and stat-value drawing (`src/uichapterstatus.c`):
 * [splitObjectiveTextOnNewline], [updateUnitSpritePal], [drawChapterStatusTextForUnit],
 * [drawChapterStatusStatValues], and [drawText] (`ChapterStatus_DrawText`).
 */
public class ChapterStatusText(
    private val rom: RomView,
    private val hardware: BgHardware,
    private val playSt: PlaySt,
    private val units: UnitTable,
    private val unitLoader: UnitLoader,
    private val chapterData: ChapterData,
    private val text: TextSystem,
    private val messages: MsgStrings,
    private val unitSprites: UnitSprites,
    private val battleMapNodes: BattleMapNodes,
    private val statusScreenSt: ChapterStatusFontState,
    private val setupFont: () -> Unit,
    private val putFaceChibi: FaceChibiDrawer,
) {
    /** `PutFaceChibi(fid, tm, 0x280, 4, 0)` callback (`PlayerInterface.putFaceChibi`). */
    public fun interface FaceChibiDrawer {
        /** Loads mini portrait [fid] to BG tile [chr] and palette bank [pal] and writes [tm] at [at]. */
        public fun putFaceChibi(tm: ShortArray, at: Int, fid: Int, chr: Int, pal: Int)
    }

    /** Pre-allocated `gTextInitInfo_ChapterStatus` table (`src/uichapterstatus.c`). */
    private val textInitInfo: Array<TextInitInfo> = arrayOf(
        TextInitInfo(statusScreenSt.objectiveText[0], OBJECTIVE_TEXT_TILES),
        TextInitInfo(statusScreenSt.objectiveText[1], OBJECTIVE_TEXT_TILES),
        TextInitInfo(null, 0),
    )

    private val charWidth = IntArray(1)
    private val blankStatProvider: () -> ByteArray = { messages.getStringFromIndex(MSG_535) }

    /**
     * Scans [str] from [start] via [TextSystem.getCharTextLen] and returns the byte offset
     * immediately after the first `CHFE_L_NL` (`0x01`), or `-1` (`NULL`) if [str] is `null` or
     * `CHFE_L_X` (`0x00`) is reached first.
     *
     * Partially ported from src/uichapterstatus.c: SplitObjectiveTextOnNewline (verified: Prologue
     * single-line `NULL` (`-1`) arm; unverified: `str == null` and `CHFE_L_NL` two-line arms)
     */
    public fun splitObjectiveTextOnNewline(str: ByteArray?, start: Int = 0): Int {
        if (str == null) return -1
        var offset = start
        if ((str[offset].toInt() and 0xFF) == CHFE_L_X) return -1

        while (true) {
            val c = str[offset].toInt() and 0xFF
            if (c == CHFE_L_X) return -1
            if (c == TextSystem.CHAR_NEWLINE) return offset + 1
            offset = text.getCharTextLen(str, offset, charWidth)
        }
    }

    /**
     * Updates OBJ sprite palette 13 (`0x1D`): fills it with black (`0`) when [isHidden] is true,
     * otherwise reloads the standard map sprite palettes via [UnitSprites.applyUnitSpritePalettes].
     *
     * Partially ported from src/uichapterstatus.c: UpdateUnitSpritePal (verified: `isHidden = false`
     * arm calling `ApplyUnitSpritePalettes`; unverified: `isHidden = true` black-palette arm)
     */
    public fun updateUnitSpritePal(isHidden: Boolean) {
        if (isHidden) {
            val palBase = HIDDEN_UNIT_OBJ_PAL_BANK * PALETTE_BANK_COLORS
            hardware.palette.fill(0, palBase, palBase + PALETTE_BANK_COLORS)
            hardware.enablePaletteSync()
        } else {
            unitSprites.applyUnitSpritePalettes()
        }
    }

    /**
     * Clears the portrait slot on `BG0` (`25, 9`, 4x4), clears `gStatusScreenSt.th`, draws the
     * unit's name, level, HP/max HP, mini portrait (`0x280`, palette bank 4), and `"/"`
     * (`MSG_539`), updates unit sprite palettes, and configures `BG2` -> `BG3` alpha blending
     * (`13, 3`).
     *
     * Partially ported from src/uichapterstatus.c: DrawChapterStatusTextForUnit (verified: visible
     * blue Eirika and red O'Neill with `hp < 100`; unverified: `unitId == 0` null arm, hidden
     * `US_UNDER_A_ROOF | US_BIT9` arm, and `hp >= 100` arms)
     */
    public fun drawChapterStatusTextForUnit(unitId: Int) {
        val bg0 = hardware.mapBuffer(0)
        fillRect(bg0, tilemapIndex(PORTRAIT_X, PORTRAIT_Y), PORTRAIT_CLEAR_W, PORTRAIT_CLEAR_H, 0)

        text.setTextFont(statusScreenSt.font)
        text.setTextFontGlyphs(TextSystem.GLYPHS_SYSTEM)

        val th = statusScreenSt.th
        text.spriteTextDrawBackgroundExt(th, 0)

        if (unitId != 0) {
            val offset = units.unitOffset(unitId)
            if ((units.state(unitId) and (UnitTable.US_UNDER_A_ROOF or US_BIT9)) != 0) {
                drawHiddenUnitDashes(th)
                updateUnitSpritePal(true)
            } else {
                text.setColor(th, TextSystem.COLOR_SYSTEM_WHITE)

                val nameTextId = rom.u16(units.characterPointer(unitId))
                val nameStr = messages.getStringFromIndex(nameTextId)
                text.setCursor(th, text.getStringTextCenteredPos(UNIT_NAME_WIDTH_PX, nameStr))
                text.drawString(th, nameStr)

                text.setColor(th, TextSystem.COLOR_SYSTEM_BLUE)

                val level = StructCodec.s8(units.bytes, offset + UnitLoader.OFF_LEVEL)
                text.setCursor(th, UNIT_LEVEL_X)
                text.drawNumberOrBlank(th, level, blankStatProvider)

                val curHp = unitLoader.getUnitCurrentHp(offset)
                if (curHp >= MAX_DISPLAY_HP_EXCLUSIVE) {
                    text.setCursor(th, UNIT_CUR_HP_HIDDEN_X)
                    text.drawString(th, messages.getStringFromIndex(MSG_535))
                } else {
                    text.setCursor(th, UNIT_CUR_HP_X)
                    text.drawNumberOrBlank(th, curHp, blankStatProvider)
                }

                val maxHp = unitLoader.getUnitMaxHp(offset)
                if (maxHp >= MAX_DISPLAY_HP_EXCLUSIVE) {
                    text.setCursor(th, UNIT_MAX_HP_HIDDEN_X)
                    text.drawString(th, messages.getStringFromIndex(MSG_535))
                } else {
                    text.setCursor(th, UNIT_MAX_HP_X)
                    text.drawNumberOrBlank(th, maxHp, blankStatProvider)
                }

                putFaceChibi.putFaceChibi(
                    bg0,
                    tilemapIndex(PORTRAIT_X, PORTRAIT_Y),
                    unitMiniPortraitId(unitId),
                    PORTRAIT_CHR,
                    PORTRAIT_PAL,
                )

                updateUnitSpritePal(false)
            }
        } else {
            drawHiddenUnitDashes(th)
        }

        text.setColor(th, TextSystem.COLOR_SYSTEM_WHITE)
        text.setCursor(th, UNIT_SLASH_X)
        text.drawString(th, messages.getStringFromIndex(MSG_539))

        text.setTextFont(null)

        hardware.enableBgSyncByMask(BG0_SYNC_BIT)

        hardware.lcd.setBlendTargetA(0, 0, 1, 0, 0)
        hardware.lcd.setBlendTargetB(0, 0, 0, 1, 0)
        hardware.lcd.setBlendConfig(BLEND_EFFECT_ALPHA, BLEND_EVA, BLEND_EVB, 0)
        hardware.lcd.setBlendBackdropA(0)
        hardware.lcd.setBlendBackdropB(0)
    }

    /**
     * Clears the stat-values area of `BG0` (`0, 14`, 16x7 inclusive), draws turn count, party gold
     * and `G`, `LV`, and `HP` labels, and marks `BG0` for sync.
     *
     * Ported from src/uichapterstatus.c: DrawChapterStatusStatValues
     */
    public fun drawChapterStatusStatValues() {
        val bg0 = hardware.mapBuffer(0)
        fillRect(bg0, tilemapIndex(0, STAT_AREA_Y), STAT_AREA_W, STAT_AREA_H, 0)

        text.putNumber(
            bg0,
            tilemapIndex(TURN_NUM_X, TURN_NUM_Y),
            TextSystem.COLOR_SYSTEM_BLUE,
            playSt.chapterTurnNumber,
        )

        text.putNumber(
            bg0,
            tilemapIndex(GOLD_NUM_X, GOLD_NUM_Y),
            TextSystem.COLOR_SYSTEM_BLUE,
            BmGold.getPartyGoldAmount(playSt),
        )
        text.putSpecialChar(
            bg0,
            tilemapIndex(GOLD_ICON_X, GOLD_ICON_Y),
            TextSystem.COLOR_SYSTEM_GOLD,
            TextSystem.SPECIAL_G,
        )

        text.putTwoSpecialChar(
            bg0,
            tilemapIndex(LV_LABEL_X, LV_LABEL_Y),
            TextSystem.COLOR_SYSTEM_GOLD,
            TextSystem.SPECIAL_LV_A,
            TextSystem.SPECIAL_LV_B,
        )

        text.putTwoSpecialChar(
            bg0,
            tilemapIndex(HP_LABEL_X, HP_LABEL_Y),
            TextSystem.COLOR_SYSTEM_GOLD,
            TextSystem.SPECIAL_HP_A,
            TextSystem.SPECIAL_HP_B,
        )

        hardware.enableBgSyncByMask(BG0_SYNC_BIT)
    }

    /**
     * Initializes `gChapterStatusText`, sets up `gStatusScreenSt` font, draws the selected unit's
     * text strip and portrait, writes ally/enemy unit counts to `BG1`, draws the centered
     * 1- or 2-line chapter objective text on `BG0`, optionally draws the completion count, and
     * draws stat values.
     *
     * Partially ported from src/uichapterstatus.c: ChapterStatus_DrawText (verified: Prologue
     * non-fog story chapter with 1-line objective and `timesCompleted == 0`; unverified: fog
     * `chapterVisionRange != 0` arm, `BATTLEMAP_KIND_SKIRMISH` (`MSG_1C0`) arm,
     * `numObjectiveTextLines == 2` arm, and `timesCompleted != 0` arm)
     */
    public fun drawText(proc: Proc) {
        val state = proc.state as ChapterStatusProcState

        text.initTextInitInfo(textInitInfo)

        setupFont()

        drawChapterStatusTextForUnit(state.units[state.unitIndex])

        val bg1 = hardware.mapBuffer(1)
        text.putNumber(
            bg1,
            tilemapIndex(ALLY_COUNT_X, COUNT_ROW_Y),
            TextSystem.COLOR_SYSTEM_BLUE,
            state.numAllyUnits,
        )

        if (playSt.chapterVisionRange != 0) {
            text.putSpecialChar(
                bg1,
                tilemapIndex(ENEMY_FOG_DASH_X0, COUNT_ROW_Y),
                TextSystem.COLOR_SYSTEM_BLUE,
                TextSystem.SPECIAL_DASH,
            )
            text.putSpecialChar(
                bg1,
                tilemapIndex(ENEMY_FOG_DASH_X1, COUNT_ROW_Y),
                TextSystem.COLOR_SYSTEM_BLUE,
                TextSystem.SPECIAL_DASH,
            )
        } else {
            text.putNumber(
                bg1,
                tilemapIndex(ENEMY_COUNT_X, COUNT_ROW_Y),
                TextSystem.COLOR_SYSTEM_BLUE,
                state.numEnemyUnits,
            )
        }

        state.numObjectiveTextLines = 1

        val objectiveTextId =
            if (BattleMapKind.getBattleMapKind(playSt.chapterIndex, battleMapNodes) !=
                BattleMapKind.SKIRMISH
            ) {
                chapterData.statusObjectiveTextId(playSt.chapterIndex)
            } else {
                MSG_1C0
            }
        val str = messages.getStringFromIndex(objectiveTextId)

        text.textInsertDrawString(
            statusScreenSt.objectiveText[0],
            text.getStringTextCenteredPos(OBJECTIVE_BOX_WIDTH_PX, str),
            TextSystem.COLOR_SYSTEM_WHITE,
            str,
        )

        val line2Start = splitObjectiveTextOnNewline(str)
        if (line2Start >= 0) {
            text.textInsertDrawString(
                statusScreenSt.objectiveText[1],
                text.getStringTextCenteredPos(OBJECTIVE_BOX_WIDTH_PX, str, line2Start),
                TextSystem.COLOR_SYSTEM_WHITE,
                str,
                line2Start,
            )
            state.numObjectiveTextLines = 2
        }

        val bg0 = hardware.mapBuffer(0)
        if (state.numObjectiveTextLines == 2) {
            text.putText(statusScreenSt.objectiveText[0], bg0, tilemapIndex(OBJECTIVE_X, 10))
            text.putText(statusScreenSt.objectiveText[1], bg0, tilemapIndex(OBJECTIVE_X, 12))
        } else {
            text.putText(statusScreenSt.objectiveText[0], bg0, tilemapIndex(OBJECTIVE_X, 11))
        }

        if (state.timesCompleted != 0 && (playSt.chapterStateBits and PLAY_FLAG_POSTGAME) == 0) {
            text.putNumberOrBlank(
                bg0,
                tilemapIndex(TIMES_COMPLETED_X, TIMES_COMPLETED_Y),
                TextSystem.COLOR_SYSTEM_WHITE,
                state.timesCompleted + 1,
            )
        }

        drawChapterStatusStatValues()

        hardware.enableBgSyncByMask(BG0_SYNC_BIT)
    }

    private fun drawHiddenUnitDashes(th: gbafe.text.Text) {
        val dash = messages.getStringFromIndex(MSG_535)
        text.setColor(th, TextSystem.COLOR_SYSTEM_BLUE)

        text.setCursor(th, UNIT_LEVEL_HIDDEN_X)
        text.drawString(th, dash)

        text.setCursor(th, UNIT_CUR_HP_HIDDEN_X)
        text.drawString(th, dash)

        text.setCursor(th, UNIT_MAX_HP_HIDDEN_X)
        text.drawString(th, dash)
    }

    private fun unitMiniPortraitId(unitId: Int): Int {
        val miniPortrait = units.characterByte(unitId, CHAR_OFF_MINI_PORTRAIT)
        if (miniPortrait != 0) return FID_FACTION_CHIBI + miniPortrait
        return unitLoader.getUnitPortraitId(unitId, playSt.chapterIndex)
    }

    private fun tilemapIndex(x: Int, y: Int): Int = y * TILEMAP_STRIDE + x

    private fun fillRect(tm: ShortArray, at: Int, w: Int, h: Int, value: Int) {
        for (row in 0..h) {
            val start = at + row * TILEMAP_STRIDE
            tm.fill(value.toShort(), start, start + w + 1)
        }
    }

    /** Constants matching `src/uichapterstatus.c` and `include/bmunit.h`. */
    public companion object {
        /** `MSG_1C0`: skirmish objective text id. */
        public const val MSG_1C0: Int = 0x1C0

        /** `MSG_535`: two-dash blank stat text id. */
        public const val MSG_535: Int = 0x535

        /** `MSG_539`: slash separator text id. */
        public const val MSG_539: Int = 0x539

        private const val CHFE_L_X = 0
        private const val TILEMAP_STRIDE = 32
        private const val BG0_SYNC_BIT = 1 shl 0
        private const val PALETTE_BANK_COLORS = 16
        private const val HIDDEN_UNIT_OBJ_PAL_BANK = 0x10 + 13

        private const val US_BIT9 = 1 shl 9
        private const val CHAR_OFF_MINI_PORTRAIT = 8
        private const val FID_FACTION_CHIBI = 0x7F00
        private const val PLAY_FLAG_POSTGAME = 1 shl 2

        private const val OBJECTIVE_TEXT_TILES = 12
        private const val OBJECTIVE_BOX_WIDTH_PX = 96
        private const val OBJECTIVE_X = 1

        private const val PORTRAIT_X = 25
        private const val PORTRAIT_Y = 9
        private const val PORTRAIT_CLEAR_W = 3
        private const val PORTRAIT_CLEAR_H = 3
        private const val PORTRAIT_CHR = 0x280
        private const val PORTRAIT_PAL = 4

        private const val UNIT_NAME_WIDTH_PX = 48
        private const val UNIT_LEVEL_X = 138
        private const val UNIT_LEVEL_HIDDEN_X = 130
        private const val UNIT_CUR_HP_X = 170
        private const val UNIT_CUR_HP_HIDDEN_X = 162
        private const val UNIT_MAX_HP_X = 194
        private const val UNIT_MAX_HP_HIDDEN_X = 186
        private const val UNIT_SLASH_X = 179
        private const val MAX_DISPLAY_HP_EXCLUSIVE = 100

        private const val BLEND_EFFECT_ALPHA = 1
        private const val BLEND_EVA = 13
        private const val BLEND_EVB = 3

        private const val STAT_AREA_Y = 14
        private const val STAT_AREA_W = 15
        private const val STAT_AREA_H = 6
        private const val TURN_NUM_X = 12
        private const val TURN_NUM_Y = 14
        private const val GOLD_NUM_X = 11
        private const val GOLD_NUM_Y = 16
        private const val GOLD_ICON_X = 12
        private const val GOLD_ICON_Y = 16
        private const val LV_LABEL_X = 17
        private const val LV_LABEL_Y = 9
        private const val HP_LABEL_X = 17
        private const val HP_LABEL_Y = 11

        private const val ALLY_COUNT_X = 4
        private const val ENEMY_COUNT_X = 11
        private const val ENEMY_FOG_DASH_X0 = 11
        private const val ENEMY_FOG_DASH_X1 = 12
        private const val COUNT_ROW_Y = 5

        private const val TIMES_COMPLETED_X = 26
        private const val TIMES_COMPLETED_Y = 0
    }
}
