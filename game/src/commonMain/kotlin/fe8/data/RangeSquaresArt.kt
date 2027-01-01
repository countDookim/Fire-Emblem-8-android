package fe8.data

/** The colour cycle a range square shimmers in. */
public enum class RangeTint {
    /** Where a unit can walk. */
    MOVE,

    /** What a unit can strike. */
    ATTACK,

    /** What a unit's staff can reach. */
    STAFF,
}

/**
 * The pictures and colour cycles of the range squares. A picture is a 16x16 pixel square stored
 * as four 8x8 tiles of 4 bit colour indexes; a cycle is a run of colours that the sixteen colours
 * of a square slide along.
 */
public class RangeSquaresArt(
    /** A square growing to fill its tile, one picture per frame. */
    public val opening: List<ByteArray>,
    /** The grown square. */
    public val grown: ByteArray,
    private val moveCycle: ShortArray,
    private val attackCycle: ShortArray,
    private val staffCycle: ShortArray,
) {
    /** The colour cycle of [tint]. */
    public fun cycle(tint: RangeTint): ShortArray = when (tint) {
        RangeTint.MOVE -> moveCycle
        RangeTint.ATTACK -> attackCycle
        RangeTint.STAFF -> staffCycle
    }
}
