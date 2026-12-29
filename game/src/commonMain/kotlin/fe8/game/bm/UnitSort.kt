package fe8.game.bm

/**
 * Player unit compaction stack used when reordering the blue unit array.
 *
 * Mirrors `sUnitStackBase`, `sUnitStackTop`, and `sUnitStackSize` in `src/bmusort.c`.
 * Operates on caller-provided raw unit-struct byte buffers (`UNIT_STRUCT_SIZE = 0x48`)
 * with zero steady-state allocations.
 */
public class UnitSort {
    private var stackBuffer: ByteArray = EMPTY_BYTES
    private var stackCount: Int = 0
    private var stackNextIndex: Int = 0

    /** Current number of pushed units on the stack. */
    public val count: Int get() = stackCount

    /** Next unit `index` assigned by [pushUnit] (`sUnitStackSize`). */
    public val nextIndex: Int get() = stackNextIndex

    /**
     * Ported from `src/bmusort.c: InitUnitStack`.
     *
     * Resets the unit stack to write into [buffer] starting with `sUnitStackSize = 1`.
     */
    public fun initUnitStack(buffer: ByteArray) {
        stackBuffer = buffer
        stackCount = 0
        stackNextIndex = 1
    }

    /**
     * Ported from `src/bmusort.c: PushUnit`.
     *
     * Clears destination `sUnitStackTop->pCharacterData = 0`, copies the unit struct at
     * [unitOffset] inside [source] to the top of the stack, sets the copied unit's `index`
     * (`+0x0B`) to `sUnitStackSize`, clears the source unit's `maxHP` (`+0x12`) to `0`, and
     * advances `sUnitStackSize` and `sUnitStackTop`.
     */
    public fun pushUnit(source: ByteArray, unitOffset: Int) {
        val dstOff = stackCount * UNIT_STRUCT_SIZE
        // sUnitStackTop->pCharacterData = 0;
        for (i in 0 until 4) {
            stackBuffer[dstOff + i] = 0
        }
        // CopyUnit(unit, sUnitStackTop);
        source.copyInto(
            destination = stackBuffer,
            destinationOffset = dstOff,
            startIndex = unitOffset,
            endIndex = unitOffset + UNIT_STRUCT_SIZE,
        )
        // sUnitStackTop->index = sUnitStackSize;
        stackBuffer[dstOff + OFF_INDEX] = stackNextIndex.toByte()
        // unit->maxHP = 0; (offset 0x12)
        source[unitOffset + OFF_MAX_HP] = 0
        stackNextIndex = (stackNextIndex + 1) and 0xFF
        stackCount++
    }

    /**
     * Transcribed from `src/bmusort.c: LoadPlayerUnitsFromUnitStack`
     * (not verified: not in `ram_trace_prep_main_menu`).
     */
    public fun loadPlayerUnitsFromUnitStack(blueUnits: ByteArray, blueUnitsOffset: Int = 0) {
        val totalBlueBytes = BLUE_UNIT_COUNT * UNIT_STRUCT_SIZE
        for (i in 0 until totalBlueBytes) {
            blueUnits[blueUnitsOffset + i] = 0
        }
        val copyBytes = stackCount * UNIT_STRUCT_SIZE
        stackBuffer.copyInto(
            destination = blueUnits,
            destinationOffset = blueUnitsOffset,
            startIndex = 0,
            endIndex = copyBytes,
        )
    }

    /** Unit-stack layout constants. */
    public companion object {
        /** Size of one `struct Unit` in bytes (`0x48`). */
        public const val UNIT_STRUCT_SIZE: Int = 0x48

        /** Number of blue unit slots cleared by `LoadPlayerUnitsFromUnitStack` (`0x3E`). */
        public const val BLUE_UNIT_COUNT: Int = 0x3E

        private const val OFF_INDEX: Int = 0x0B
        private const val OFF_MAX_HP: Int = 0x12
        private val EMPTY_BYTES: ByteArray = ByteArray(0)
    }
}
