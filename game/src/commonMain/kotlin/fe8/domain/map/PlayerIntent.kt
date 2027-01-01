package fe8.domain.map

import kotlin.jvm.JvmInline

/**
 * Something the player wants to do on the battle map, independent of the input device that asked
 * for it. Control schemes produce these; the map rules decide what they are allowed to do.
 */
public sealed interface PlayerIntent {
    /** Move the cursor by one tile, or by none when both offsets are 0. */
    public data class StepCursor(
        /** Columns to move: -1 (left), 0 or 1 (right). */
        public val dx: Int,
        /** Rows to move: -1 (up), 0 or 1 (down). */
        public val dy: Int,
        /** True when the direction was pressed this frame, false while it is only held. */
        public val isNewPress: Boolean,
    ) : PlayerIntent

    /** Send the cursor straight to a map tile, as a tap on that tile would. */
    public data class SelectTile(
        /** Map column of the tile. */
        public val x: Int,
        /** Map row of the tile. */
        public val y: Int,
    ) : PlayerIntent

    /**
     * A press that is not a cursor move. What it does depends on what is on screen
     * ([browseAction], [rangeAction]).
     */
    public enum class Command : PlayerIntent {
        /** Pick what the cursor is on. */
        CONFIRM,

        /** Back out of a selection. */
        CANCEL,

        /** Jump to the next unit that can still act, or back to where the move started. */
        NEXT_UNIT,

        /** Look at the stats of the unit under the cursor. */
        INSPECT,

        /** Open the overview of the whole map. */
        OVERVIEW,
    }
}

/** The commands asked for in one frame. Building and reading one allocates nothing. */
@JvmInline
public value class CommandSet private constructor(private val bits: Int) {
    /** Whether [command] was asked for. */
    public operator fun contains(command: PlayerIntent.Command): Boolean =
        bits and (1 shl command.ordinal) != 0

    /** These commands and [command]. */
    public operator fun plus(command: PlayerIntent.Command): CommandSet =
        CommandSet(bits or (1 shl command.ordinal))

    /** These commands without [command]. */
    public operator fun minus(command: PlayerIntent.Command): CommandSet =
        CommandSet(bits and (1 shl command.ordinal).inv())

    /** Where a set is built from. */
    public companion object {
        /** No command. */
        public val NONE: CommandSet = CommandSet(0)
    }
}
