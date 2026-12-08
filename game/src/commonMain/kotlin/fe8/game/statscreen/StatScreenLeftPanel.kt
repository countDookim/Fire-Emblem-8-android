package fe8.game.statscreen

import fe8.game.RomView
import fe8.game.bm.BmBattle
import fe8.game.bm.BmSt
import fe8.game.bm.PlaySt
import fe8.game.bm.StructCodec
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.save.PidStats
import gbafe.render.BgHardware
import gbafe.text.MsgStrings
import gbafe.text.TextSystem

/**
 * Descriptor for one static label or pre-rendered text strip drawn by
 * [StatScreenLeftPanel.displayTexts] (`struct SSTextDispInfo` in `include/statscreen.h`).
 *
 * @property textIndex index into [StatScreenState.text] (`gStatScreen.text`).
 * @property tilemapOffset destination offset in the target tilemap buffer (e.g. `gUiTmScratchA`).
 * @property color `TEXT_COLOR_*` palette index used when [msgId] is non-null.
 * @property xOff horizontal pixel offset inside the text strip when [msgId] is non-null.
 * @property msgId message ID passed to `GetStringFromIndex`, or `null` to call `PutText` directly.
 */
public data class SSTextDispInfo(
    public val textIndex: Int,
    public val tilemapOffset: Int,
    public val color: Int,
    public val xOff: Int,
    public val msgId: Int? = null,
)

/**
 * Stat screen text initialization and left-panel / BWL rendering (`src/statscreen.c`):
 * [initTexts], [displayTexts], [displayLeftPanel], and [displayBwl].
 *
 * Allocates no heap memory per call; reuses [StatScreenState.text], [StatScreenState.tmScratchA],
 * and [BgHardware.mapBuffer] slot 0.
 */
public class StatScreenLeftPanel(
    private val state: StatScreenState,
    private val hardware: BgHardware,
    private val rom: RomView,
    private val units: UnitTable,
    private val unitLoader: UnitLoader,
    private val battle: BmBattle,
    private val pidStats: PidStats,
    private val playSt: PlaySt,
    private val bmSt: BmSt,
    private val text: TextSystem,
    private val messages: MsgStrings,
    private val isFirstPlaythrough: () -> Boolean = { true },
) {
    /**
     * Initializes all 35 [StatScreenState.text] strips with their fixed tile widths from
     * `sSSMasterTextInitInfo`.
     *
     * Ported from src/statscreen.c: InitTexts
     */
    public fun initTexts() {
        for (i in TEXT_INIT_WIDTHS.indices) {
            text.initText(state.text[i], TEXT_INIT_WIDTHS[i])
        }
    }

    /**
     * Draws each descriptor in [infos] into [tm] (defaulting to [StatScreenState.tmScratchA]):
     * draws the decoded message string when `msgId != null`, or places the existing text strip
     * via `PutText` when `msgId == null`.
     *
     * Partially ported from src/statscreen.c: DisplayTexts (verified: msgId != null PutDrawText path
     * in IS-cap1; unverified: msgId == null PutText path)
     */
    public fun displayTexts(
        infos: Array<SSTextDispInfo>,
        tm: ShortArray = state.tmScratchA,
    ) {
        for (info in infos) {
            val strip = state.text[info.textIndex]
            val msgId = info.msgId
            if (msgId != null) {
                text.putDrawText(
                    strip,
                    tm,
                    info.tilemapOffset,
                    info.color,
                    info.xOff,
                    messages.getStringFromIndex(msgId),
                )
            } else {
                text.putText(strip, tm, info.tilemapOffset)
            }
        }
    }

    /**
     * Clears BG0, generates UI battle stats for [StatScreenState.unit], and draws the left-panel
     * character name, class name, level/exp labels and numbers, and current/max HP on BG0.
     *
     * Partially ported from src/statscreen.c: DisplayLeftPanel (verified: Eirika at f1331/1510,
     * Seth at f1480/1540, and Soldier 1 at f2091 in ram_trace_prologue_statscreen; unverified:
     * curHp > 99 and maxHp > 99 dash branches)
     */
    public fun displayLeftPanel() {
        val unitId = state.unit
        val offset = units.unitOffset(unitId)
        val charPtr = StructCodec.u32(units.bytes, offset + UnitLoader.OFF_CHARACTER)
        val nameStr = messages.getStringFromIndex(rom.u16(charPtr))
        val nameXOff = text.getStringTextCenteredPos(NAME_CENTER_WIDTH, nameStr)

        val bg0 = hardware.mapBuffer(0)
        hardware.fill(bg0, 0)

        // Generate battle stats for unit for display later
        battle.battleGenerateUiStats(
            units.bytes,
            offset,
            battle.getUnitEquippedWeaponSlot(units.bytes, offset),
        )

        // Display character name
        text.putDrawText(
            state.text[StatScreenState.TEXT_CHARANAME],
            bg0,
            tilemapIndex(3, 10),
            TextSystem.COLOR_SYSTEM_WHITE,
            nameXOff,
            nameStr,
        )

        // Display class name
        val classPtr = StructCodec.u32(units.bytes, offset + UnitTable.OFF_CLASS)
        text.putDrawText(
            state.text[StatScreenState.TEXT_CLASSNAME],
            bg0,
            tilemapIndex(1, 13),
            TextSystem.COLOR_SYSTEM_WHITE,
            0,
            messages.getStringFromIndex(rom.u16(classPtr)),
        )

        // Display Lv/E labels
        text.putTwoSpecialChar(
            bg0,
            tilemapIndex(1, 15),
            TEXT_COLOR_SYSTEM_GOLD,
            TEXT_SPECIAL_LV_A,
            TEXT_SPECIAL_LV_B,
        )
        text.putSpecialChar(bg0, tilemapIndex(5, 15), TEXT_COLOR_SYSTEM_GOLD, TEXT_SPECIAL_E)

        // Display Hp/'/' labels
        text.putTwoSpecialChar(
            bg0,
            tilemapIndex(1, 17),
            TEXT_COLOR_SYSTEM_GOLD,
            TextSystem.SPECIAL_HP_A,
            TextSystem.SPECIAL_HP_B,
        )
        text.putSpecialChar(bg0, tilemapIndex(5, 17), TEXT_COLOR_SYSTEM_GOLD, TEXT_SPECIAL_SLASH)

        // Display level
        val level = StructCodec.s8(units.bytes, offset + UnitLoader.OFF_LEVEL)
        text.putNumberOrBlank(bg0, tilemapIndex(4, 15), TEXT_COLOR_SYSTEM_BLUE, level)

        // Display exp
        val exp = StructCodec.u8(units.bytes, offset + UnitLoader.OFF_EXP)
        text.putNumberOrBlank(bg0, tilemapIndex(7, 15), TEXT_COLOR_SYSTEM_BLUE, exp)

        // Display current hp
        val curHp = unitLoader.getUnitCurrentHp(offset)
        if (curHp > MAX_DISPLAY_HP) {
            text.putTwoSpecialChar(
                bg0,
                tilemapIndex(3, 17),
                TEXT_COLOR_SYSTEM_BLUE,
                TEXT_SPECIAL_DASH,
                TEXT_SPECIAL_DASH,
            )
        } else {
            text.putNumberOrBlank(bg0, tilemapIndex(4, 17), TEXT_COLOR_SYSTEM_BLUE, curHp)
        }

        // Display max hp
        val maxHp = unitLoader.getUnitMaxHp(offset)
        if (maxHp > MAX_DISPLAY_HP) {
            text.putTwoSpecialChar(
                bg0,
                tilemapIndex(6, 17),
                TEXT_COLOR_SYSTEM_BLUE,
                TEXT_SPECIAL_DASH,
                TEXT_SPECIAL_DASH,
            )
        } else {
            text.putNumberOrBlank(bg0, tilemapIndex(7, 17), TEXT_COLOR_SYSTEM_BLUE, maxHp)
        }
    }

    /**
     * Draws the unit's B/W/L record on row 14 of [StatScreenState.tmScratchA] when playing a
     * non-first-playthrough story map for a blue unit with tracked [PidStats].
     *
     * Partially ported from src/statscreen.c: DisplayBwl (verified: early returns via
     * IsFirstPlaythrough on Eirika/Seth and non-blue/null-stats on Soldier 1 in
     * ram_trace_prologue_statscreen; unverified: B/W/L draw body on non-first playthrough)
     */
    public fun displayBwl() {
        val unitId = state.unit
        val pid = units.charId(unitId)
        if (pidStats.getPidStats(pid) < 0) return

        if ((bmSt.gameStateBits and BM_FLAG_LINKARENA) != 0) return
        if ((playSt.chapterStateBits and PLAY_FLAG_TUTORIAL) != 0) return
        if ((playSt.chapterStateBits and PLAY_FLAG_EXTRA_MAP) != 0) return
        if (isFirstPlaythrough()) return
        if ((units.index(unitId) and FACTION_MASK) != UnitLoader.FACTION_BLUE) return

        val bwlText = state.text[StatScreenState.TEXT_BWL]
        text.clearText(bwlText)

        text.textInsertDrawString(
            bwlText,
            0,
            TEXT_COLOR_SYSTEM_GOLD,
            messages.getStringFromIndex(MSG_BWL_BATTLE),
        )
        text.textInsertDrawString(
            bwlText,
            BWL_WIN_X,
            TEXT_COLOR_SYSTEM_GOLD,
            messages.getStringFromIndex(MSG_BWL_WIN),
        )
        text.textInsertDrawString(
            bwlText,
            BWL_LOSS_X,
            TEXT_COLOR_SYSTEM_GOLD,
            messages.getStringFromIndex(MSG_BWL_LOSS),
        )

        val tm = state.tmScratchA
        text.putText(bwlText, tm, tilemapIndex(3, 14))

        val battleAmt = pidStats.battleAmt(pid)
        text.putNumber(
            tm,
            tilemapIndex(3 + countDigits(battleAmt), 14),
            TEXT_COLOR_SYSTEM_BLUE,
            battleAmt,
        )

        val winAmt = pidStats.winAmt(pid)
        text.putNumber(
            tm,
            tilemapIndex(7 + countDigits(winAmt), 14),
            TEXT_COLOR_SYSTEM_BLUE,
            winAmt,
        )

        val lossAmt = pidStats.lossAmt(pid)
        text.putNumber(
            tm,
            tilemapIndex(11 + countDigits(lossAmt), 14),
            TEXT_COLOR_SYSTEM_BLUE,
            lossAmt,
        )
    }

    /** Constants and helpers for left-panel and BWL rendering. */
    public companion object {
        /** `sSSMasterTextInitInfo` tile widths for slots `0..34`. */
        public val TEXT_INIT_WIDTHS: IntArray = intArrayOf(
            7, 8, 3,
            3, 3, 3, 3, 3, 3, 3, 3, 3,
            9, 7, 9,
            7, 7, 7, 7, 7,
            7, 3, 3, 3, 4,
            2, 2, 2, 2,
            7, 7, 7, 7, 7,
            16,
        )

        /** `TEXT_COLOR_SYSTEM_BLUE` (`include/fontgrp.h`). */
        public const val TEXT_COLOR_SYSTEM_BLUE: Int = 2

        /** `TEXT_COLOR_SYSTEM_GOLD` (`include/fontgrp.h`). */
        public const val TEXT_COLOR_SYSTEM_GOLD: Int = 3

        /** `TEXT_SPECIAL_DASH` (`include/fontgrp.h`). */
        public const val TEXT_SPECIAL_DASH: Int = 0x14

        /** `TEXT_SPECIAL_SLASH` (`include/fontgrp.h`). */
        public const val TEXT_SPECIAL_SLASH: Int = 0x16

        /** `TEXT_SPECIAL_E` (`include/fontgrp.h`). */
        public const val TEXT_SPECIAL_E: Int = 0x1D

        /** `TEXT_SPECIAL_LV_A` (`include/fontgrp.h`). */
        public const val TEXT_SPECIAL_LV_A: Int = 0x24

        /** `TEXT_SPECIAL_LV_B` (`include/fontgrp.h`). */
        public const val TEXT_SPECIAL_LV_B: Int = 0x25

        private const val NAME_CENTER_WIDTH = 0x30
        private const val MAX_DISPLAY_HP = 99
        private const val BM_FLAG_LINKARENA = 1 shl 6
        private const val PLAY_FLAG_TUTORIAL = 1 shl 3
        private const val PLAY_FLAG_EXTRA_MAP = 1 shl 7
        private const val FACTION_MASK = 0xC0

        private const val MSG_BWL_BATTLE = 0x051F
        private const val MSG_BWL_WIN = 0x0520
        private const val MSG_BWL_LOSS = 0x0521
        private const val BWL_WIN_X = 32
        private const val BWL_LOSS_X = 64

        /** `TILEMAP_INDEX(x, y)` for 32-column tilemap buffers. */
        internal fun tilemapIndex(x: Int, y: Int): Int = (y shl 5) + x

        /**
         * Returns the base-10 digit count of [number] (1 for 0).
         *
         * Transcribed from src/bonusclaim_helpbox.c: CountDigits (not verified: BWL draw body
         * does not run on first playthrough)
         */
        internal fun countDigits(number: Int): Int {
            var remaining = number
            var digits = 0
            do {
                digits++
                remaining /= 10
            } while (remaining != 0)
            return digits
        }
    }
}
