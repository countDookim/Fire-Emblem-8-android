package fe8.game.bm

/**
 * `gActionData` (`struct ActionData`, bmmind.h, 0x0203A958): the action the player or the AI
 * is building for the active unit. Only the byte fields from `subjectIndex` (0x0C) on are
 * modelled; the other members of the C struct (the 6 bytes of random-number state at the
 * start, `item`, `unk08`, `unk0A`, `scriptedBattleHits` and `script_hits`) are added by the
 * ports that use them. `struct ActionData` is 0x38 bytes.
 */
public class ActionData {
    /** `subjectIndex` (u8, 0x0C): the `index` of the unit acting. */
    public var subjectIndex: Int = 0

    /** `targetIndex` (u8, 0x0D): the `index` of the unit acted on. */
    public var targetIndex: Int = 0

    /** `xMove` (u8, 0x0E): the tile the unit moves to. */
    public var xMove: Int = 0

    /** `yMove` (u8, 0x0F). */
    public var yMove: Int = 0

    /** `moveCount` (u8, 0x10): the movement spent so far. */
    public var moveCount: Int = 0

    /** `unitActionType` (u8, 0x11): `UNIT_ACTION_*`, 0 while none is chosen. */
    public var unitActionType: Int = 0

    /** `itemSlotIndex` (u8, 0x12): the inventory slot of the item the action uses. */
    public var itemSlotIndex: Int = 0

    /** `xOther` (u8, 0x13): the tile an action without a unit target (a wall or trap) aims at. */
    public var xOther: Int = 0

    /** `yOther` (u8, 0x14). */
    public var yOther: Int = 0

    /** `trapType` (u8, 0x15). */
    public var trapType: Int = 0

    /** `suspendPointType` (u8, 0x16). */
    public var suspendPointType: Int = 0

    /**
     * Writes the modelled byte fields (`subjectIndex`..`suspendPointType`, offsets `0x0C..0x16`)
     * into [dest] at [offset] (`struct ActionData`, `include/bmmind.h`).
     */
    public fun encodeFields(dest: ByteArray, offset: Int = 0) {
        dest[offset + 0x0C] = subjectIndex.toByte()
        dest[offset + 0x0D] = targetIndex.toByte()
        dest[offset + 0x0E] = xMove.toByte()
        dest[offset + 0x0F] = yMove.toByte()
        dest[offset + 0x10] = moveCount.toByte()
        dest[offset + 0x11] = unitActionType.toByte()
        dest[offset + 0x12] = itemSlotIndex.toByte()
        dest[offset + 0x13] = xOther.toByte()
        dest[offset + 0x14] = yOther.toByte()
        dest[offset + 0x15] = trapType.toByte()
        dest[offset + 0x16] = suspendPointType.toByte()
    }

    /**
     * Reads the modelled byte fields (`subjectIndex`..`suspendPointType`, offsets `0x0C..0x16`)
     * from [src] at [offset] (`struct ActionData`, `include/bmmind.h`).
     */
    public fun decodeFields(src: ByteArray, offset: Int = 0) {
        subjectIndex = src[offset + 0x0C].toInt() and 0xFF
        targetIndex = src[offset + 0x0D].toInt() and 0xFF
        xMove = src[offset + 0x0E].toInt() and 0xFF
        yMove = src[offset + 0x0F].toInt() and 0xFF
        moveCount = src[offset + 0x10].toInt() and 0xFF
        unitActionType = src[offset + 0x11].toInt() and 0xFF
        itemSlotIndex = src[offset + 0x12].toInt() and 0xFF
        xOther = src[offset + 0x13].toInt() and 0xFF
        yOther = src[offset + 0x14].toInt() and 0xFF
        trapType = src[offset + 0x15].toInt() and 0xFF
        suspendPointType = src[offset + 0x16].toInt() and 0xFF
    }

    /** `suspendPointType` constants (`include/bmmind.h`). */
    public companion object {
        /** `SUSPEND_POINT_PLAYERIDLE`: suspend taken from player phase idle / map menu. */
        public const val SUSPEND_POINT_PLAYERIDLE: Int = 0
    }
}

/**
 * The unit whose turn it is in src/bmunit.c, shared by the player phase, the AI and the
 * battle code: `gActiveUnit`, `gActiveUnitId` and `gActiveUnitMoveOrigin`, with [action]
 * (`gActionData`). The unit is held as the id [UnitTable.unitOffset] takes (0 for NULL), not
 * as a pointer.
 */
public class ActiveUnit {
    /** `gActionData`. */
    public val action: ActionData = ActionData()

    /** `gActiveUnit` as a unit id, or 0 for NULL. */
    public var unit: Int = 0

    /** `gActiveUnitId` (u8): the unit's `index` (faction and slot, as in `Unit.index`). */
    public var unitId: Int = 0

    /**
     * `gActiveUnitMoveOrigin.x` (s16): where the unit stood when its action began (set by
     * `UnitBeginAction` and `UnitBeginCantoAction`).
     */
    public var moveOriginX: Int = 0

    /** `gActiveUnitMoveOrigin.y` (s16). */
    public var moveOriginY: Int = 0
}
