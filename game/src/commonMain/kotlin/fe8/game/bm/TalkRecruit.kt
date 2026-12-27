package fe8.game.bm

/**
 * Unit `Talk` command and faction-change recruitment ported from `src/bmmenu.c`, `src/bmtarget.c`,
 * `src/bmmind.c`, and `src/bmunit.c` (`C14-recruit-p1`).
 */
public class TalkRecruit(
    private val units: UnitTable,
    private val active: ActiveUnit,
) {
    /** Hooks to external target-list, event, UI, and facing subsystems. */
    public class Hooks {
        /** `ForEachAdjacentUnit(x, y, visitor)`. */
        public var forEachAdjacentUnit: (x: Int, y: Int, visitor: (unitId: Int) -> Unit) -> Unit =
            { _, _, _ -> }

        /** `CheckForCharacterEvents(charA, charB)`. */
        public var checkForCharacterEvents: (charA: Int, charB: Int) -> Boolean = { _, _ -> false }

        /** `AddTarget(x, y, uid, extra)`. */
        public var addTarget: (x: Int, y: Int, uid: Int, extra: Int) -> Unit = { _, _, _, _ -> }

        /** `GetSelectTargetCount()`. */
        public var getSelectTargetCount: () -> Int = { 0 }

        /** `ClearRangeMap()`. */
        public var clearRangeMap: () -> Unit = {}

        /** `NewTargetSelection(selectInfoAddr)`. */
        public var newTargetSelection: (selectInfoAddr: Int) -> Unit = {}

        /** `MenuFrozenHelpBox(msgId)`. */
        public var menuFrozenHelpBox: (msgId: Int) -> Unit = {}

        /** `StartUnitHpInfoWindow()`. */
        public var startUnitHpInfoWindow: () -> Unit = {}

        /** `StartSubtitleHelp(msgId)`. */
        public var startSubtitleHelp: (msgId: Int) -> Unit = {}

        /** `ChangeActiveUnitFacing(tx, ty)`. */
        public var changeActiveUnitFacing: (tx: Int, ty: Int) -> Unit = { _, _ -> }

        /** `RefreshUnitHpInfoWindow(unitId)`. */
        public var refreshUnitHpInfoWindow: (unitId: Int) -> Unit = {}

        /** `StartCharacterEvent(charA, charB)`. */
        public var startCharacterEvent: (charA: Int, charB: Int) -> Unit = { _, _ -> }

        /** `GetUnitCharId(unitId)`. */
        public var getUnitCharId: (unitId: Int) -> Int = { 0 }

        /** `GetFreeUnit(faction)`. */
        public var getFreeUnit: (faction: Int) -> Int = { 0 }
    }

    /** Replaceable hooks for subsystems outside this class. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/bmtarget.c: MakeTalkTargetList
     */
    public fun makeTalkTargetList(unitId: Int) {
        val uOff = units.unitOffset(unitId)
        val x = units.bytes[uOff + OFF_X].toInt() and 0xFF
        val y = units.bytes[uOff + OFF_Y].toInt() and 0xFF
        val subjectChar = hooks.getUnitCharId(unitId)
        hooks.clearRangeMap()
        hooks.forEachAdjacentUnit(x, y) { otherId ->
            val oOff = units.unitOffset(otherId)
            val status = units.bytes[oOff + OFF_STATUS].toInt() and 0x0F
            if (status == UNIT_STATUS_BERSERK || status == UNIT_STATUS_SLEEP) {
                return@forEachAdjacentUnit
            }
            val otherChar = hooks.getUnitCharId(otherId)
            if (!hooks.checkForCharacterEvents(subjectChar, otherChar)) {
                return@forEachAdjacentUnit
            }
            val ox = units.bytes[oOff + OFF_X].toInt() and 0xFF
            val oy = units.bytes[oOff + OFF_Y].toInt() and 0xFF
            hooks.addTarget(ox, oy, otherId, otherChar)
        }
    }

    /**
     * Ported from src/bmmenu.c: TalkCommandUsability
     */
    public fun talkCommandUsability(): Int {
        if ((units.state(active.unitId) and US_HAS_MOVED) != 0) {
            return MENU_NOTSHOWN
        }
        makeTalkTargetList(active.unitId)
        if (hooks.getSelectTargetCount() == 0) {
            return MENU_NOTSHOWN
        }
        val status = units.bytes[units.unitOffset(active.unitId) + OFF_STATUS].toInt() and 0x0F
        if (status == UNIT_STATUS_SILENCED) {
            return MENU_DISABLED
        }
        return MENU_ENABLED
    }

    /**
     * Ported from src/bmmenu.c: TalkCommandEffect
     */
    public fun talkCommandEffect(availability: Int): Int {
        if (availability == MENU_DISABLED) {
            hooks.menuFrozenHelpBox(MSG_SILENCED_TALK)
            return UnitItemMenu.MENU_ACT_SND6B
        }
        makeTalkTargetList(active.unitId)
        hooks.newTargetSelection(G_SELECT_INFO_TALK)
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A
    }

    /**
     * Ported from src/bmmenu.c: TalkSupportSelection_OnInit
     */
    public fun talkSupportSelectionOnInit() {
        hooks.startUnitHpInfoWindow()
        hooks.startSubtitleHelp(MSG_TALK_SUBTITLE_HELP)
    }

    /**
     * Ported from src/bmmenu.c: TalkSupportSelection_OnChange
     */
    public fun talkSupportSelectionOnChange(targetId: Int, tx: Int, ty: Int) {
        hooks.changeActiveUnitFacing(tx, ty)
        hooks.refreshUnitHpInfoWindow(targetId)
    }

    /**
     * Ported from src/bmmenu.c: TalkSelection_OnSelect
     */
    public fun talkSelectionOnSelect(targetId: Int): Int {
        active.action.unitActionType = UNIT_ACTION_TALK
        active.action.targetIndex = targetId
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A or
            UnitItemMenu.MENU_ACT_CLEAR
    }

    /**
     * Ported from src/bmmind.c: ActionTalk
     */
    public fun actionTalk(): Int {
        val charA = hooks.getUnitCharId(active.action.subjectIndex)
        val charB = hooks.getUnitCharId(active.action.targetIndex)
        hooks.startCharacterEvent(charA, charB)
        return 0
    }

    /**
     * Ported from src/bmunit.c: UnitChangeFaction
     *
     * Copies [unitId] into a free slot of [faction], clears the original slot, clears
     * `US_DROP_ITEM`, fixes `UNIT_EXP_DISABLED` for blue recruits below max level, and updates
     * any rescue partner's link byte.
     */
    public fun unitChangeFaction(unitId: Int, faction: Int): Int {
        val newUnitId = hooks.getFreeUnit(faction)
        val oldOff = units.unitOffset(unitId)
        val newOff = units.unitOffset(newUnitId)
        if (active.unitId == unitId) {
            active.unitId = newUnitId
        }
        units.bytes.copyInto(units.bytes, newOff, oldOff, oldOff + UnitTable.UNIT_SIZE)
        units.bytes[newOff + OFF_INDEX] = (newUnitId and 0xFF).toByte()
        units.bytes.fill(0, oldOff, oldOff + UnitTable.UNIT_SIZE)

        val exp = units.bytes[newOff + OFF_EXP].toInt() and 0xFF
        val level = units.bytes[newOff + OFF_LEVEL].toInt() and 0xFF
        if (exp == UNIT_EXP_DISABLED) {
            units.bytes[newOff + OFF_EXP] =
                if (faction == FACTION_BLUE && level != UNIT_LEVEL_MAX) 0 else UNIT_EXP_DISABLED.toByte()
        }

        val state = units.state(newUnitId) and US_DROP_ITEM.inv()
        units.setState(newUnitId, state)

        val rescueId = units.bytes[newOff + OFF_RESCUE].toInt() and 0xFF
        if (rescueId != 0) {
            units.bytes[units.unitOffset(rescueId) + OFF_RESCUE] = (newUnitId and 0xFF).toByte()
        }
        return newUnitId
    }

    /** Constants for `TalkRecruit`. */
    public companion object {
        /** `MENU_ENABLED`. */
        public const val MENU_ENABLED: Int = 1

        /** `MENU_DISABLED`. */
        public const val MENU_DISABLED: Int = 2

        /** `MENU_NOTSHOWN`. */
        public const val MENU_NOTSHOWN: Int = 3

        /** `FACTION_BLUE`. */
        public const val FACTION_BLUE: Int = 0x00

        /** `US_HAS_MOVED`. */
        public const val US_HAS_MOVED: Int = 0x40

        /** `US_DROP_ITEM`. */
        public const val US_DROP_ITEM: Int = 0x1000

        /** `UNIT_STATUS_SLEEP`. */
        public const val UNIT_STATUS_SLEEP: Int = 2

        /** `UNIT_STATUS_SILENCED`. */
        public const val UNIT_STATUS_SILENCED: Int = 3

        /** `UNIT_STATUS_BERSERK`. */
        public const val UNIT_STATUS_BERSERK: Int = 4

        /** `UNIT_ACTION_TALK`. */
        public const val UNIT_ACTION_TALK: Int = 0x0D

        /** `UNIT_EXP_DISABLED`. */
        public const val UNIT_EXP_DISABLED: Int = 0xFF

        /** `UNIT_LEVEL_MAX`. */
        public const val UNIT_LEVEL_MAX: Int = 20

        /** `gSelectInfo_Talk`. */
        public const val G_SELECT_INFO_TALK: Int = 0x0859D338

        /** Silenced talk error msg id. */
        public const val MSG_SILENCED_TALK: Int = 0x852

        /** Talk subtitle help msg id. */
        public const val MSG_TALK_SUBTITLE_HELP: Int = 0x86F

        private const val OFF_LEVEL: Int = 0x08
        private const val OFF_EXP: Int = 0x09
        private const val OFF_INDEX: Int = 0x0B
        private const val OFF_X: Int = 0x10
        private const val OFF_Y: Int = 0x11
        private const val OFF_RESCUE: Int = 0x1B
        private const val OFF_STATUS: Int = 0x30
    }
}
