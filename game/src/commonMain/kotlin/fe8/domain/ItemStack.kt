package fe8.domain

import kotlin.jvm.JvmInline

/**
 * Value-typed item instance holding an item definition ID and remaining durability uses.
 *
 * Packs `itemId` (bits 0..15) and `uses` (bits 16..31) inside a single [Int] so inventories,
 * convoys, and UI lists stay **0 B/frame** with no heap boxing while supporting up to 65,535
 * distinct modded item IDs and durability values.
 *
 * Spec: `include/bmitem.h`.
 */
@JvmInline
public value class ItemStack(
    /** Packed `(uses shl 16) or itemId` representation (`0` == [EMPTY]). */
    public val raw: Int,
) {
    /** Plain item definition ID (`0` when [isEmpty]). */
    public val itemId: Int get() = raw and MAX_ITEM_ID

    /** Remaining durability uses (`0` for unbreakable or empty stacks). */
    public val uses: Int get() = (raw ushr 16) and MAX_USES

    /** True when this slot contains no item. */
    public val isEmpty: Boolean get() = raw == 0

    /** True when this slot holds an item. */
    public val isNotEmpty: Boolean get() = raw != 0

    /** Returns a copy of this stack with remaining durability replaced by [newUses]. */
    public fun withUses(newUses: Int): ItemStack =
        if (isEmpty) EMPTY else of(itemId, newUses)

    /**
     * Returns a copy with 1 durability spent, or [EMPTY] when [uses] is `<= 1` (breaking the
     * item). Unbreakable items ([unbreakable] == `true`) and [EMPTY] stacks are returned
     * unchanged.
     *
     * Spec: `src/bmitem.c` (`GetItemAfterUse`).
     */
    public fun decrementUses(unbreakable: Boolean = false): ItemStack {
        if (isEmpty || unbreakable) return this
        return if (uses <= 1) EMPTY else of(itemId, uses - 1)
    }

    /** Formats item ID and remaining uses for diagnostics. */
    override fun toString(): String =
        if (isEmpty) "ItemStack.EMPTY" else "ItemStack(id=$itemId, uses=$uses)"

    /** Constructors and constants for [ItemStack]. */
    public companion object {
        /** Maximum item ID supported by the packed representation. */
        public const val MAX_ITEM_ID: Int = 0xFFFF

        /** Maximum durability uses supported by the packed representation. */
        public const val MAX_USES: Int = 0xFFFF

        /** Empty inventory or convoy slot. */
        public val EMPTY: ItemStack = ItemStack(0)

        /** Creates an [ItemStack] from [itemId] and remaining [uses]. */
        public fun of(itemId: Int, uses: Int = 0): ItemStack {
            require(itemId in 0..MAX_ITEM_ID) {
                "Item ID out of range: $itemId (0..$MAX_ITEM_ID)"
            }
            require(uses in 0..MAX_USES) {
                "Item uses out of range: $uses (0..$MAX_USES)"
            }
            if (itemId == 0) return EMPTY
            return ItemStack((uses shl 16) or itemId)
        }
    }
}

/**
 * Fixed-capacity unit inventory backed by a pre-allocated [IntArray] (**0 B/frame**).
 *
 * Vanilla units carry [DEFAULT_CAPACITY] (5) items. All mutations keep zero heap allocations.
 *
 * Spec: `include/bmunit.h`, `src/bmunit.c` (`UnitAddItem`, `UnitRemoveInvalidItems`,
 * `UnitRemoveItem`, `GetUnitItemCount`, `UnitHasItem`).
 */
public class Inventory(
    /** Maximum number of item slots (5 in vanilla FE8). */
    public val capacity: Int = DEFAULT_CAPACITY,
) {
    private val slots: IntArray = IntArray(capacity)

    init {
        require(capacity >= 0) { "Inventory capacity must be non-negative: $capacity" }
    }

    /** Returns the [ItemStack] stored at [slot] (or [ItemStack.EMPTY] if empty). */
    public operator fun get(slot: Int): ItemStack = ItemStack(slots[slot])

    /** Writes [item] directly into [slot] without compacting. */
    public operator fun set(slot: Int, item: ItemStack) {
        slots[slot] = item.raw
    }

    /** Number of non-empty items currently held. */
    public val count: Int
        get() {
            var n = 0
            for (i in slots.indices) {
                if (slots[i] != 0) n++
            }
            return n
        }

    /** True when every slot is empty. */
    public val isEmpty: Boolean get() = count == 0

    /** True when no empty slot remains. */
    public val isFull: Boolean get() = count >= capacity

    /** Clears every slot to [ItemStack.EMPTY]. */
    public fun clear() {
        slots.fill(0)
    }

    /**
     * Appends [item] to the first empty slot.
     *
     * @return the slot index where [item] was placed, or `-1` if full or [item] is empty.
     */
    public fun add(item: ItemStack): Int {
        if (item.isEmpty) return -1
        for (i in slots.indices) {
            if (slots[i] == 0) {
                slots[i] = item.raw
                return i
            }
        }
        return -1
    }

    /**
     * Removes the item at [slot], shifts subsequent items down via [compact], and returns the
     * removed [ItemStack].
     */
    public fun removeAt(slot: Int): ItemStack {
        val removed = ItemStack(slots[slot])
        slots[slot] = 0
        compact()
        return removed
    }

    /** Swaps the contents of [slotA] and [slotB] in place. */
    public fun swap(slotA: Int, slotB: Int) {
        if (slotA == slotB) return
        val tmp = slots[slotA]
        slots[slotA] = slots[slotB]
        slots[slotB] = tmp
    }

    /** Moves all non-empty items forward while preserving their relative order. */
    public fun compact() {
        var write = 0
        for (read in slots.indices) {
            val raw = slots[read]
            if (raw != 0) {
                if (write != read) {
                    slots[write] = raw
                    slots[read] = 0
                }
                write++
            }
        }
    }

    /** Returns the first slot index holding plain [itemId], or `-1` if absent. */
    public fun indexOfItem(itemId: Int): Int {
        if (itemId == 0) return -1
        for (i in slots.indices) {
            val raw = slots[i]
            if (raw != 0 && (raw and ItemStack.MAX_ITEM_ID) == itemId) return i
        }
        return -1
    }

    /** Returns true if any slot holds an item with plain [itemId]. */
    public fun hasItem(itemId: Int): Boolean = indexOfItem(itemId) >= 0

    /** Copies all slots from [other] (clearing any extra trailing slots in this inventory). */
    public fun copyFrom(other: Inventory) {
        val n = minOf(slots.size, other.slots.size)
        other.slots.copyInto(slots, 0, 0, n)
        if (n < slots.size) slots.fill(0, n, slots.size)
    }

    /** Defaults for [Inventory]. */
    public companion object {
        /** Vanilla FE8 unit inventory size (`UNIT_ITEM_COUNT`). */
        public const val DEFAULT_CAPACITY: Int = 5
    }
}

/**
 * Fixed-capacity supply convoy storage backed by a pre-allocated [IntArray] (**0 B/frame**).
 *
 * Vanilla holds [DEFAULT_CAPACITY] (100) items. Adding when full records the item in
 * [overflowItem] and returns `-1`, matching `AddItemToConvoy`.
 *
 * Spec: `include/bmcontainer.h`, `src/bmcontainer.c`.
 */
public class Convoy(
    /** Maximum number of convoy slots (100 in vanilla FE8). */
    public val capacity: Int = DEFAULT_CAPACITY,
) {
    private val slots: IntArray = IntArray(capacity)

    /** Item rejected by the most recent [add] call because the convoy was full (else empty). */
    public var overflowItem: ItemStack = ItemStack.EMPTY

    init {
        require(capacity >= 0) { "Convoy capacity must be non-negative: $capacity" }
    }

    /** Returns the [ItemStack] stored at [slot] (or [ItemStack.EMPTY] if empty). */
    public operator fun get(slot: Int): ItemStack = ItemStack(slots[slot])

    /** Writes [item] directly into [slot] without compacting. */
    public operator fun set(slot: Int, item: ItemStack) {
        slots[slot] = item.raw
    }

    /** Number of non-empty items stored in the convoy. */
    public val count: Int
        get() {
            var n = 0
            for (i in slots.indices) {
                if (slots[i] != 0) n++
            }
            return n
        }

    /** True when the convoy holds no items. */
    public val isEmpty: Boolean get() = count == 0

    /** True when all convoy slots are occupied. */
    public val isFull: Boolean get() = count >= capacity

    /** Clears all convoy slots and [overflowItem]. */
    public fun clear() {
        slots.fill(0)
        overflowItem = ItemStack.EMPTY
    }

    /**
     * Stores [item] in the first empty convoy slot.
     *
     * Clears [overflowItem] first. If the convoy is full, stores [item] in [overflowItem] and
     * returns `-1`.
     *
     * @return the assigned slot index, or `-1` if full or [item] is empty.
     */
    public fun add(item: ItemStack): Int {
        overflowItem = ItemStack.EMPTY
        if (item.isEmpty) return -1
        for (i in slots.indices) {
            if (slots[i] == 0) {
                slots[i] = item.raw
                return i
            }
        }
        overflowItem = item
        return -1
    }

    /**
     * Removes the item at [slot], compacts the remaining list, and returns the removed
     * [ItemStack].
     */
    public fun removeAt(slot: Int): ItemStack {
        val removed = ItemStack(slots[slot])
        slots[slot] = 0
        compact()
        return removed
    }

    /** Shifts all non-empty items forward while preserving their order. */
    public fun compact() {
        var write = 0
        for (read in slots.indices) {
            val raw = slots[read]
            if (raw != 0) {
                if (write != read) {
                    slots[write] = raw
                    slots[read] = 0
                }
                write++
            }
        }
    }

    /** Returns the first convoy slot holding plain [itemId], or `-1` if absent. */
    public fun indexOfItem(itemId: Int): Int {
        if (itemId == 0) return -1
        for (i in slots.indices) {
            val raw = slots[i]
            if (raw != 0 && (raw and ItemStack.MAX_ITEM_ID) == itemId) return i
        }
        return -1
    }

    /** Copies all slots and [overflowItem] from [other]. */
    public fun copyFrom(other: Convoy) {
        val n = minOf(slots.size, other.slots.size)
        other.slots.copyInto(slots, 0, 0, n)
        if (n < slots.size) slots.fill(0, n, slots.size)
        overflowItem = other.overflowItem
    }

    /** Convoy capacity and access-rule helpers. */
    public companion object {
        /** Vanilla FE8 convoy capacity (`CONVOY_ITEM_COUNT`). */
        public const val DEFAULT_CAPACITY: Int = 100

        /** Prologue chapter index (no convoy access). */
        public const val CHAPTER_PROLOGUE: Int = 0x00

        /** Chapter 1 index (no convoy access). */
        public const val CHAPTER_1: Int = 0x01

        /** `CHAPTER_L_5X` index (no convoy access outside the world map). */
        public const val CHAPTER_5X: Int = 0x05

        /** `CHAPTER_CASTLE_FRELIA` index (no convoy access). */
        public const val CHAPTER_CASTLE_FRELIA: Int = 0x38

        /**
         * Returns true when the player can access the supply convoy given [chapterIndex],
         * whether the game is currently on the world map ([isOnWorldMap]), and (when on the
         * world map) [nextUnclearedChapter].
         *
         * Spec: `src/bmcontainer.c` (`HasConvoyAccess`).
         */
        public fun hasAccess(
            chapterIndex: Int,
            isOnWorldMap: Boolean = false,
            nextUnclearedChapter: Int = -1,
        ): Boolean {
            if (isOnWorldMap) {
                return nextUnclearedChapter != CHAPTER_PROLOGUE &&
                    nextUnclearedChapter != CHAPTER_1 &&
                    nextUnclearedChapter != CHAPTER_CASTLE_FRELIA
            }
            if (chapterIndex <= CHAPTER_1) return false
            if (chapterIndex == CHAPTER_CASTLE_FRELIA) return false
            return chapterIndex != CHAPTER_5X
        }
    }
}
