package fe8.domain.prep

import fe8.data.GameDatabase
import fe8.data.WeaponType
import fe8.domain.Convoy
import fe8.domain.Faction
import fe8.domain.GameUnit
import fe8.domain.ItemStack
import fe8.domain.UnitRoster
import fe8.domain.UnitStateFlag

/**
 * The nine item category tabs used by Battle Preparations Supply and Item List screens.
 *
 * Spec: `src/prep_utils.c` (`gPrepItemTypePageLut`).
 */
public enum class PrepItemCategory(
    /** Zero-based tab index (`0..8`). */
    public val index: Int,
    /** Lowest [WeaponType.index] included on this tab. */
    public val lowerTypeIndex: Int,
    /** Highest [WeaponType.index] included on this tab. */
    public val upperTypeIndex: Int,
) {
    /** Swords (`ITYPE_SWORD`). */
    SWORD(0, WeaponType.SWORD.index, WeaponType.SWORD.index),

    /** Lances (`ITYPE_LANCE`). */
    LANCE(1, WeaponType.LANCE.index, WeaponType.LANCE.index),

    /** Axes (`ITYPE_AXE`). */
    AXE(2, WeaponType.AXE.index, WeaponType.AXE.index),

    /** Bows (`ITYPE_BOW`). */
    BOW(3, WeaponType.BOW.index, WeaponType.BOW.index),

    /** Staves (`ITYPE_STAFF`). */
    STAFF(4, WeaponType.STAFF.index, WeaponType.STAFF.index),

    /** Anima magic (`ITYPE_ANIMA`). */
    ANIMA(5, WeaponType.ANIMA.index, WeaponType.ANIMA.index),

    /** Light magic (`ITYPE_LIGHT`). */
    LIGHT(6, WeaponType.LIGHT.index, WeaponType.LIGHT.index),

    /** Dark magic (`ITYPE_DARK`). */
    DARK(7, WeaponType.DARK.index, WeaponType.DARK.index),

    /** Consumables, promotion items, dragonstones, monster weapons, and rings. */
    ITEM(8, WeaponType.ITEM.index, WeaponType.DANCE.index),
    ;

    /** Returns true when [weaponType] belongs on this category tab. */
    public fun matches(weaponType: WeaponType): Boolean =
        weaponType.index in lowerTypeIndex..upperTypeIndex

    /** Category lookup helpers. */
    public companion object {
        /** Total number of category tabs. */
        public const val COUNT: Int = 9

        private val byIndex: Array<PrepItemCategory> = entries.toTypedArray()

        /** Returns the [PrepItemCategory] at [index], wrapping modulo [COUNT]. */
        public fun fromIndex(index: Int): PrepItemCategory =
            byIndex[((index % COUNT) + COUNT) % COUNT]

        /**
         * Returns the tab index (`0..8`) for [weaponType], defaulting to [ITEM] (`8`) when no
         * earlier range matches.
         *
         * Spec: `src/prep_utils.c` (`GetPrepPageForItem`).
         */
        public fun pageForWeaponType(weaponType: WeaponType): Int {
            for (i in byIndex.indices) {
                if (byIndex[i].matches(weaponType)) return i
            }
            return ITEM.index
        }
    }
}

/**
 * Moddable policy interface governing convoy deposit legality, category tab mapping, and item
 * usability coloring in preparations Supply and List screens.
 *
 * Vanilla uses [VANILLA]; custom mods may restrict deposits or regroup item categories.
 */
public interface ConvoyFilterRules {
    /** Returns true if [unit] is allowed to deposit [slot] into the convoy. */
    public fun canDeposit(unit: GameUnit, slot: Int, convoy: Convoy): Boolean =
        !convoy.isFull && unit.inventory[slot].isNotEmpty

    /** Returns the category tab index (`0..8`) for [item]. */
    public fun pageForItem(item: ItemStack, database: GameDatabase): Int {
        val weaponType = database.item(item.itemId)?.weaponType
            ?: return PrepItemCategory.ITEM.index
        return PrepItemCategory.pageForWeaponType(weaponType)
    }

    /** Returns true if [item] should render in normal (usable) color for [unit]. */
    public fun isItemUsable(unit: GameUnit, item: ItemStack): Boolean = true

    /** Shared default vanilla ruleset. */
    public companion object {
        /** Default permissive convoy rules matching vanilla FE8. */
        public val VANILLA: ConvoyFilterRules = object : ConvoyFilterRules {}
    }
}

/**
 * Pre-allocated mutable entry representing one item row in a sorted preparations Supply or List
 * buffer (`gPrepScreenItemList`).
 *
 * Spec: `include/prepscreen.h` (`struct PrepScreenItemListEnt`).
 */
public class PrepItemEntry {
    /** Owner character ID (`0` for convoy-owned items). */
    public var ownerCharacterId: Int = 0

    /** Owner roster unit ID (`0` for convoy-owned items). */
    public var ownerUnitId: Int = 0

    /** Item instance (item ID + remaining durability uses). */
    public var item: ItemStack = ItemStack.EMPTY

    /** Source slot index within the owner's inventory or the convoy. */
    public var itemSlot: Int = 0

    /** Clears this entry to empty. */
    public fun clear() {
        ownerCharacterId = 0
        ownerUnitId = 0
        item = ItemStack.EMPTY
        itemSlot = 0
    }

    /** Copies all fields from [other] without allocating. */
    public fun copyFrom(other: PrepItemEntry) {
        ownerCharacterId = other.ownerCharacterId
        ownerUnitId = other.ownerUnitId
        item = other.item
        itemSlot = other.itemSlot
    }
}

/**
 * Pre-allocated, zero-allocation sortable list backing `PrepSupplyScreen` and `PrepItemListScreen`.
 *
 * Mirrors `SomethingPrepListRelated`, `sub_8098048` (page partition + Shell sort), and
 * `sub_80982B8` (convoy write-back preserving post-sort order).
 *
 * Spec: `src/prep_utils.c`.
 */
public class ConvoyItemList(
    /** Maximum number of simultaneous unit + convoy item entries. */
    public val capacity: Int = MAX_ENTRIES,
) {
    private val entries: Array<PrepItemEntry> = Array(capacity) { PrepItemEntry() }
    private val scratch: Array<PrepItemEntry> = Array(capacity) { PrepItemEntry() }
    private val tempSwap: PrepItemEntry = PrepItemEntry()

    /** Number of entries matching the active category page (stored at `0 until count`). */
    public var count: Int = 0
        private set

    /** Total number of entries across all categories (stored at `0 until totalCount`). */
    public var totalCount: Int = 0
        private set

    /** Returns the [PrepItemEntry] at [index]. */
    public operator fun get(index: Int): PrepItemEntry = entries[index]

    /**
     * Collects items from [roster] (excluding dead, away, and [excludedUnit]) and/or [convoy],
     * partitions matching [page] entries to the front, and sorts them by `itemId` ascending then
     * `uses` ascending using FE8's Shell-sort gap sequence.
     *
     * Spec: `src/prep_utils.c` (`SomethingPrepListRelated`, `sub_8098048`).
     */
    public fun rebuild(
        roster: UnitRoster,
        convoy: Convoy,
        excludedUnit: GameUnit?,
        page: Int,
        includeUnits: Boolean,
        includeConvoy: Boolean,
        database: GameDatabase,
        rules: ConvoyFilterRules = ConvoyFilterRules.VANILLA,
    ) {
        totalCount = 0

        if (includeUnits) {
            for (slot in 0 until Faction.BLUE.capacity) {
                val unit = roster.unitAt(Faction.BLUE, slot) ?: continue
                if (!unit.isValid) continue
                if (unit.hasState(UnitStateFlag.DEAD) || unit.hasState(UnitStateFlag.AWAY)) {
                    continue
                }
                if (unit === excludedUnit) continue
                val inv = unit.inventory
                for (i in 0 until inv.count) {
                    if (totalCount >= capacity) break
                    val entry = entries[totalCount++]
                    entry.ownerCharacterId = unit.characterId
                    entry.ownerUnitId = unit.unitId
                    entry.item = inv[i]
                    entry.itemSlot = i
                }
            }
        }

        if (includeConvoy) {
            for (i in 0 until convoy.capacity) {
                val stack = convoy[i]
                if (stack.isEmpty) break
                if (totalCount >= capacity) break
                val entry = entries[totalCount++]
                entry.ownerCharacterId = 0
                entry.ownerUnitId = 0
                entry.item = stack
                entry.itemSlot = i
            }
        }

        partitionAndSort(page, database, rules)
    }

    /**
     * Rewrites [convoy] from all non-empty convoy-owned entries (`ownerCharacterId == 0`) in
     * their current list order, matching `sub_80982B8`.
     */
    public fun writeBackConvoy(convoy: Convoy) {
        convoy.clear()
        for (i in 0 until totalCount) {
            val entry = entries[i]
            if (entry.ownerCharacterId != 0) continue
            if (entry.item.isEmpty) continue
            convoy.add(entry.item)
        }
    }

    private fun partitionAndSort(
        page: Int,
        database: GameDatabase,
        rules: ConvoyFilterRules,
    ) {
        var write = 0
        for (i in 0 until totalCount) {
            val entry = entries[i]
            if (rules.pageForItem(entry.item, database) == page) {
                scratch[write++].copyFrom(entry)
            }
        }
        val pageCount = write
        for (i in 0 until totalCount) {
            val entry = entries[i]
            if (rules.pageForItem(entry.item, database) != page) {
                scratch[write++].copyFrom(entry)
            }
        }

        // Knuth Shell-sort matching sub_8098048 (itemId asc, then uses asc).
        var gap = 1
        while (gap < pageCount / 3) {
            gap = gap * 3 + 1
        }
        while (gap > 0) {
            for (i in gap until pageCount) {
                var k = i - gap
                while (k >= 0) {
                    val a = scratch[k].item
                    val b = scratch[k + gap].item
                    if (a.itemId > b.itemId || (a.itemId == b.itemId && a.uses > b.uses)) {
                        tempSwap.copyFrom(scratch[k])
                        scratch[k].copyFrom(scratch[k + gap])
                        scratch[k + gap].copyFrom(tempSwap)
                    } else if (a.itemId != b.itemId) {
                        break
                    }
                    k -= gap
                }
            }
            gap /= 3
        }

        for (i in 0 until totalCount) {
            entries[i].copyFrom(scratch[i])
        }
        for (i in totalCount until capacity) {
            entries[i].clear()
        }
        count = pageCount
    }

    /** Constants for [ConvoyItemList]. */
    public companion object {
        /** Capacity matching vanilla `gPrepScreenItemList` (400 entries). */
        public const val MAX_ENTRIES: Int = 400
    }
}

/**
 * Pure Kotlin operations for transferring items between units and the supply convoy with
 * **0 B/frame** allocations.
 *
 * Spec: `src/bmcontainer.c`, `src/prep_itemsupply.c`, `src/prep_itemscreen.c`.
 */
public object ConvoyRules {
    /**
     * Removes the item at [unitSlot] from [unit], compacts [unit]'s inventory, and appends the
     * item to [convoy].
     *
     * @return the destination category tab index (`0..8`) on success, or `-1` if disallowed or
     * empty.
     *
     * Spec: `src/prep_itemsupply.c` (`PrepItemSupply_GiveItemToSupply`).
     */
    public fun deposit(
        unit: GameUnit,
        unitSlot: Int,
        convoy: Convoy,
        database: GameDatabase,
        rules: ConvoyFilterRules = ConvoyFilterRules.VANILLA,
    ): Int {
        if (unitSlot !in 0 until unit.inventory.capacity) return -1
        if (!rules.canDeposit(unit, unitSlot, convoy)) return -1
        val item = unit.inventory[unitSlot]
        if (item.isEmpty) return -1
        unit.inventory[unitSlot] = ItemStack.EMPTY
        unit.inventory.compact()
        val targetPage = rules.pageForItem(item, database)
        if (convoy.add(item) < 0) return -1
        return targetPage
    }

    /**
     * Transfers the entry at [listIndex] from [list] into [unit]'s inventory, compacts [unit]'s
     * inventory, clears the entry, and rewrites [convoy] in sorted list order.
     *
     * Spec: `src/prep_itemsupply.c` (`sub_809E2C8`), `src/prep_utils.c` (`sub_80982B8`).
     */
    public fun withdraw(
        unit: GameUnit,
        list: ConvoyItemList,
        listIndex: Int,
        convoy: Convoy,
    ): Boolean {
        if (unit.inventory.isFull || listIndex !in 0 until list.count) return false
        val entry = list[listIndex]
        if (entry.item.isEmpty) return false
        unit.inventory.add(entry.item)
        unit.inventory.compact()
        entry.item = ItemStack.EMPTY
        list.writeBackConvoy(convoy)
        return true
    }

    /**
     * Deposits every item in [unit]'s inventory (front-to-back) into [convoy] until either
     * [unit]'s inventory is empty or [convoy] reaches full capacity.
     *
     * @return the number of items deposited.
     *
     * Spec: `src/prep_itemscreen.c` (`PrepItemScreen_GiveAll`).
     */
    public fun giveAll(unit: GameUnit, convoy: Convoy): Int {
        val unitItemCount = unit.inventory.count
        val convoyItemCount = convoy.count
        var moved = 0
        while (moved < unitItemCount && moved + convoyItemCount < convoy.capacity) {
            val item = unit.inventory[0]
            if (item.isEmpty) break
            if (convoy.add(item) < 0) break
            unit.inventory.removeAt(0)
            moved++
        }
        return moved
    }

    /**
     * Clamps the active page cursor and scroll offset after the page item count changes.
     *
     * Spec: `src/prep_itemsupply.c` (`sub_809E100`).
     */
    public fun clampPageCursor(
        pageCount: Int,
        cursorIndices: IntArray,
        scrollRows: IntArray,
        page: Int,
        visibleRows: Int = DEFAULT_VISIBLE_ROWS,
    ) {
        if (pageCount <= 0) {
            cursorIndices[page] = 0
            scrollRows[page] = 0
            return
        }
        if (cursorIndices[page] > pageCount - 1) {
            cursorIndices[page] = pageCount - 1
        }
        if (pageCount > visibleRows - 1) {
            val maxScroll = pageCount - visibleRows
            if (scrollRows[page] > maxScroll) {
                scrollRows[page] = maxScroll.coerceAtLeast(0)
            }
        } else {
            scrollRows[page] = 0
        }
        val cursor = cursorIndices[page]
        if (cursor < scrollRows[page]) {
            scrollRows[page] = cursor
        } else if (cursor >= scrollRows[page] + visibleRows) {
            scrollRows[page] = cursor - visibleRows + 1
        }
    }

    /** Default number of visible convoy item rows in vanilla preparations UI. */
    public const val DEFAULT_VISIBLE_ROWS: Int = 7
}
