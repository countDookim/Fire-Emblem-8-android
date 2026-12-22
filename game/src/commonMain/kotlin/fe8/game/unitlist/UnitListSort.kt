package fe8.game.unitlist

import fe8.game.RomView
import fe8.game.bm.BmBattle
import fe8.game.bm.StructCodec
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable

/**
 * Unit-list sorting (`IS-5b`, `src/unitlistscreen.c`): [sortUnitList].
 *
 * Operates in-place on [UnitListState.sortedUnits] with zero allocations per sort.
 */
public class UnitListSort(
    private val rom: RomView,
    private val units: UnitTable,
    private val battle: BmBattle,
    private val state: UnitListState,
) {
    /**
     * Partially ported from src/unitlistscreen.c: SortUnitList
     *
     * Bubble-sorts [UnitListState.sortedUnits]`[0..sortedUnitCount)` in-place according to [key]
     * and [order] (`order and 1`), returning `true` if at least one swap occurred.
     * Verified: `UNITLIST_SORTKEY_1` ascending (`order and 1 == 0`) by `CharacterData.sort_order`
     * then `US_UNSELECTABLE`, and `UNITLIST_SORTKEY_7` (`GetUnitPower`) both descending
     * (`order and 1 == 0`) and ascending (`order and 1 == 1`).
     * Excluded: `UNITLIST_SORTKEY_1` descending, `UNITLIST_SORTKEY_2..6`, `UNITLIST_SORTKEY_8..32`,
     * and `SortUnitList_GetUnitSoloAnimation`.
     */
    public fun sortUnitList(key: Int, order: Int): Boolean {
        val dir = order and 1
        val count = state.sortedUnitCount
        val sorted = state.sortedUnits

        return when (key) {
            SORTKEY_1 -> {
                if (dir != 0) {
                    error("UNITLIST_SORTKEY_1 descending is excluded in IS-5b")
                }
                var changed = false
                for (i in 0 until count - 1) {
                    for (j in 0 until count - 1 - i) {
                        if (charSortOrder(sorted[j + 1]) < charSortOrder(sorted[j])) {
                            swap(sorted, j, j + 1)
                            changed = true
                        }
                    }
                }
                for (i in 0 until count - 1) {
                    for (j in 0 until count - 1 - i) {
                        if (unselectableBit(sorted[j + 1]) < unselectableBit(sorted[j])) {
                            swap(sorted, j, j + 1)
                            changed = true
                        }
                    }
                }
                changed
            }

            SORTKEY_7 -> {
                var changed = false
                for (i in 0 until count - 1) {
                    for (j in 0 until count - 1 - i) {
                        val pNext = unitPower(sorted[j + 1])
                        val pCurr = unitPower(sorted[j])
                        val shouldSwap = if (dir == 0) pNext > pCurr else pNext < pCurr
                        if (shouldSwap) {
                            swap(sorted, j, j + 1)
                            changed = true
                        }
                    }
                }
                changed
            }

            else -> error("SortUnitList key $key is excluded in IS-5b")
        }
    }

    private fun charSortOrder(ent: SortedUnitEnt): Int {
        val offset = units.unitOffset(ent.unitId)
        val charPtr = StructCodec.u32(units.bytes, offset + UnitLoader.OFF_CHARACTER)
        return rom.u8(charPtr + CHAR_OFF_SORT_ORDER)
    }

    private fun unselectableBit(ent: SortedUnitEnt): Long {
        val stateWord = units.state(ent.unitId).toLong() and 0xFFFFFFFFL
        return stateWord and UnitTable.US_UNSELECTABLE.toLong()
    }

    private fun unitPower(ent: SortedUnitEnt): Int =
        battle.getUnitPower(units.bytes, units.unitOffset(ent.unitId))

    private fun swap(sorted: Array<SortedUnitEnt>, i: Int, j: Int) {
        val tmp = sorted[i]
        sorted[i] = sorted[j]
        sorted[j] = tmp
    }

    /** Sort-key and character struct constants. */
    public companion object {
        /** `UNITLIST_SORTKEY_1` (Name / character `sort_order`). */
        public const val SORTKEY_1: Int = 1

        /** `UNITLIST_SORTKEY_7` (Power / Str or Mag). */
        public const val SORTKEY_7: Int = 7

        private const val CHAR_OFF_SORT_ORDER = 0x0A
    }
}
