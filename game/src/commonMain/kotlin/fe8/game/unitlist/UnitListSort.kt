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
     * Bubble-sorts [UnitListState.sortedUnits]`[0..sortedUnitCount)` in place by the column
     * [key] in direction `order and 1`, returning true if at least one swap occurred. With
     * direction 0 the name, class and affinity columns run smallest first and every other
     * column largest first; direction 1 reverses that. An unknown [key] changes nothing.
     *
     * Verified: name ascending and Str/Mag in both directions against `IS-cap1`. The other
     * columns follow the decomp and are checked for ordering only, without a capture.
     */
    public fun sortUnitList(key: Int, order: Int): Boolean {
        if (key !in SORTKEY_1..SORTKEY_SOLO_ANIMATION) return false
        val smallestFirstByDefault =
            key == SORTKEY_1 || key == SORTKEY_CLASS || key == SORTKEY_AFFINITY
        val ascending = ((order and 1) == 0) == smallestFirstByDefault
        var changed = bubbleSort(ascending) { sortValue(key, it) }
        // The name column then gathers the units that cannot be selected, keeping name order.
        if (key == SORTKEY_1) changed = bubbleSort(ascending) { unselectableBit(it) } || changed
        return changed
    }

    /** Stable in-place bubble sort of the listed units by [value]; true if anything moved. */
    private inline fun bubbleSort(ascending: Boolean, value: (SortedUnitEnt) -> Int): Boolean {
        val count = state.sortedUnitCount
        val sorted = state.sortedUnits
        var changed = false
        for (i in 0 until count - 1) {
            for (j in 0 until count - 1 - i) {
                val next = value(sorted[j + 1])
                val current = value(sorted[j])
                if (if (ascending) next < current else next > current) {
                    swap(sorted, j, j + 1)
                    changed = true
                }
            }
        }
        return changed
    }

    /** The number the column [key] orders [ent] by. */
    private fun sortValue(key: Int, ent: SortedUnitEnt): Int {
        val bytes = units.bytes
        val offset = units.unitOffset(ent.unitId)
        return when (key) {
            SORTKEY_1 -> charSortOrder(ent)
            SORTKEY_CLASS -> rom.u8(classPointer(offset) + CLASS_OFF_SORT_ORDER)
            3 -> bytes[offset + UnitLoader.OFF_LEVEL].toInt()
            4 -> bytes[offset + UnitLoader.OFF_EXP].toInt() and 0xFF
            5 -> battle.getUnitCurrentHp(bytes, offset)
            6 -> battle.getUnitMaxHp(bytes, offset)
            SORTKEY_7 -> battle.getUnitPower(bytes, offset)
            8 -> battle.getUnitSkill(bytes, offset)
            9 -> battle.getUnitSpeed(bytes, offset)
            10 -> battle.getUnitLuck(bytes, offset)
            11 -> battle.getUnitDefense(bytes, offset)
            12 -> battle.getUnitResistance(bytes, offset)
            SORTKEY_AFFINITY -> affinityIcon(offset)
            14 -> equippedWeaponOrder(offset)
            15 -> ent.battleAttack
            16 -> ent.battleHitRate
            17 -> ent.battleAvoidRate
            18 -> battle.unitMov(bytes, offset)
            19 -> battle.unitCon(bytes, offset)
            20 -> units.getUnitAid(ent.unitId)
            21 -> units.statusIndex(ent.unitId)
            22 -> if ((units.state(ent.unitId) and UnitLoader.US_RESCUING) != 0) 1 else 0
            in SORTKEY_FIRST_RANK..SORTKEY_LAST_RANK ->
                bytes[offset + UnitLoader.OFF_RANKS + key - SORTKEY_FIRST_RANK].toInt() and 0xFF
            31 -> ent.supportCount
            else -> units.state(ent.unitId) and US_SOLOANIM
        }
    }

    private fun classPointer(offset: Int): Int =
        StructCodec.u32(units.bytes, offset + UnitLoader.OFF_CLASS)

    private fun characterPointer(offset: Int): Int =
        StructCodec.u32(units.bytes, offset + UnitLoader.OFF_CHARACTER)

    private fun charSortOrder(ent: SortedUnitEnt): Int =
        rom.u8(characterPointer(units.unitOffset(ent.unitId)) + CHAR_OFF_SORT_ORDER)

    private fun unselectableBit(ent: SortedUnitEnt): Int =
        (units.state(ent.unitId) ushr UnitTable.US_UNSELECTABLE.countTrailingZeroBits()) and 1

    private fun affinityIcon(offset: Int): Int {
        val affinity = rom.u8(characterPointer(offset) + CHAR_OFF_AFFINITY)
        return if (affinity == 0) -1 else AFFINITY_ICON_BASE + affinity
    }

    /** Orders by the equipped weapon's item id, then by its remaining uses. */
    private fun equippedWeaponOrder(offset: Int): Int {
        val weapon = battle.getUnitEquippedWeapon(units.bytes, offset)
        return ((weapon and 0xFF) shl 16) or weapon
    }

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

        /** `UNITLIST_SORTKEY_32` (solo battle animation setting), the last sort key. */
        public const val SORTKEY_SOLO_ANIMATION: Int = 32

        private const val SORTKEY_CLASS = 2
        private const val SORTKEY_AFFINITY = 13
        private const val SORTKEY_FIRST_RANK = 23
        private const val SORTKEY_LAST_RANK = 30

        private const val CHAR_OFF_SORT_ORDER = 0x0A
        private const val CHAR_OFF_AFFINITY = 0x09
        private const val CLASS_OFF_SORT_ORDER = 0x0A
        private const val AFFINITY_ICON_BASE = 0x79
        private const val US_SOLOANIM = 0xC000
    }
}
