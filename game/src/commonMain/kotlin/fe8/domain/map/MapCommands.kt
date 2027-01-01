package fe8.domain.map

import fe8.domain.Faction

/** What a frame's commands do while the player looks around the map with no unit picked up. */
public enum class BrowseAction {
    /** Nothing. */
    NONE,

    /** Jump to the next unit that can still act. */
    NEXT_UNIT,

    /** Open the stats of the unit under the cursor. */
    UNIT_STATS,

    /** Open the map menu. */
    MAP_MENU,

    /** Pick up the unit under the cursor to move it. */
    TAKE_COMMAND,

    /** Show the range of the unit under the cursor. */
    SHOW_RANGE,

    /** Open the overview of the map. */
    OVERVIEW,
}

/**
 * What [commands] do with the cursor on [hovered] (null: an empty tile). The next-unit button
 * wins over everything, and nothing else acts while the view is fading ([isViewFading]).
 *
 * Spec: `src/playerphase.c` (`PlayerPhase_MainIdle`).
 */
public fun browseAction(
    commands: CommandSet,
    hovered: MapUnit?,
    phase: Faction,
    isPreparing: Boolean,
    isViewFading: Boolean,
    policy: SelectionPolicy,
): BrowseAction {
    if (PlayerIntent.Command.NEXT_UNIT in commands) return BrowseAction.NEXT_UNIT
    if (isViewFading) return BrowseAction.NONE
    if (PlayerIntent.Command.INSPECT in commands && hovered != null &&
        policy.canShowStats(hovered)
    ) {
        return BrowseAction.UNIT_STATS
    }
    if (PlayerIntent.Command.CONFIRM in commands) {
        when (policy.selectionOf(hovered, phase, isPreparing)) {
            Selection.EMPTY, Selection.SPENT -> return BrowseAction.MAP_MENU
            Selection.COMMAND -> return BrowseAction.TAKE_COMMAND
            Selection.OBSERVE -> return BrowseAction.SHOW_RANGE
            Selection.LOCKED -> Unit
        }
    }
    return if (PlayerIntent.Command.OVERVIEW in commands) {
        BrowseAction.OVERVIEW
    } else {
        BrowseAction.NONE
    }
}

/** A movement range on screen: one unit's, or all enemies' together. */
public interface ShownRange {
    /** The unit whose range shows, or null for the combined range. */
    public val unit: MapUnit?

    /** What [unit] amounts to for the player; only asked when there is a unit. */
    public val selection: Selection

    /** Whether there are both an attack range and a staff range to switch between. */
    public val hasBothRanges: Boolean

    /** Whether [unit] may end its move on the cursor's tile. */
    public val canStopAtCursor: Boolean

    /**
     * Starts the scripted event of choosing the cursor's tile, if the chapter has one, and says
     * whether it did.
     */
    public fun startDestinationEvent(): Boolean
}

/** What a frame's commands do while a movement range shows. */
public enum class RangeAction {
    /** Nothing. */
    NONE,

    /** Play the refusal sound. */
    REFUSE,

    /** Walk the unit to the cursor. */
    MOVE,

    /** Put the range away. */
    CANCEL,

    /** Open the stats of the unit under the cursor. */
    UNIT_STATS,

    /** Put the cursor back where the move starts. */
    RETURN_TO_START,

    /** A scripted event took the choice over. */
    DESTINATION_EVENT,

    /** Switch between the attack range and the staff range. */
    SWAP_RANGES,
}

/**
 * What [commands] do while [range] shows. A confirm that does not walk the unit decides alone;
 * one that does still gives way to cancel, inspect or next-unit pressed in the same frame.
 *
 * Spec: `src/playerphase.c` (`PlayerPhase_RangeDisplayIdle`).
 */
public fun rangeAction(commands: CommandSet, range: ShownRange): RangeAction {
    var action = RangeAction.NONE
    if (PlayerIntent.Command.CONFIRM in commands) {
        action = confirmOnRange(range)
        if (action != RangeAction.MOVE) return action
    }
    return when {
        PlayerIntent.Command.CANCEL in commands ->
            if (range.unit?.hasMoved == true) RangeAction.REFUSE else RangeAction.CANCEL
        PlayerIntent.Command.INSPECT in commands -> RangeAction.UNIT_STATS
        PlayerIntent.Command.NEXT_UNIT in commands -> RangeAction.RETURN_TO_START
        else -> action
    }
}

private fun confirmOnRange(range: ShownRange): RangeAction {
    val unit = range.unit ?: return swapOrCancel(range)
    if (range.startDestinationEvent()) return RangeAction.DESTINATION_EVENT
    if (range.selection != Selection.COMMAND && !unit.hasMoved) return swapOrCancel(range)
    return if (range.canStopAtCursor) RangeAction.MOVE else RangeAction.REFUSE
}

private fun swapOrCancel(range: ShownRange): RangeAction =
    if (range.hasBothRanges) RangeAction.SWAP_RANGES else RangeAction.CANCEL
