package fe8.domain

/**
 * Unit allegiance faction (`FACTION_*` / `FACTION_ID_*`).
 *
 * Vanilla slot ranges are 62 blue, 20 green, 50 red, and 5 purple units.
 *
 * Spec: `include/bmunit.h`, `src/bmunit.c`.
 */
public enum class Faction(
    /** Sequential faction index (`FACTION_ID_*`, 0..3). */
    public val factionId: Int,
    /** Unit ID base offset (`FACTION_*`: 0x00, 0x40, 0x80, 0xC0). */
    public val baseId: Int,
    /** Pre-allocated unit pool capacity for this faction. */
    public val capacity: Int,
) {
    /** Player army (`FACTION_BLUE`, unit IDs `0x01..0x3E`). */
    BLUE(factionId = 0, baseId = 0x00, capacity = 62),

    /** Allied NPC army (`FACTION_GREEN`, unit IDs `0x41..0x54`). */
    GREEN(factionId = 1, baseId = 0x40, capacity = 20),

    /** Enemy army (`FACTION_RED`, unit IDs `0x81..0xB2`). */
    RED(factionId = 2, baseId = 0x80, capacity = 50),

    /** Link Arena fourth team (`FACTION_PURPLE`, unit IDs `0xC1..0xC5`). */
    PURPLE(factionId = 3, baseId = 0xC0, capacity = 5),
    ;

    /** First valid unit ID belonging to this faction (`baseId + 1`). */
    public val firstUnitId: Int get() = baseId + 1

    /** Exclusive upper bound for valid unit IDs in this faction (`baseId + 1 + capacity`). */
    public val endUnitIdExclusive: Int get() = baseId + 1 + capacity

    /** Returns the unit ID for 0-based [slot] within this faction. */
    public fun unitIdForSlot(slot: Int): Int {
        require(slot in 0 until capacity) {
            "Slot $slot out of bounds for faction $name (capacity $capacity)"
        }
        return baseId + 1 + slot
    }

    /** Lookup helpers for [Faction]. */
    public companion object {
        /** Total number of factions. */
        public const val COUNT: Int = 4

        /** Mask isolating the faction base bits (`0xC0`) of a unit ID. */
        public const val ID_MASK: Int = 0xC0

        private val byFactionId: Array<Faction> = entries.toTypedArray()

        /** Returns the [Faction] for sequential [factionId] (0..3), or `null` if invalid. */
        public fun fromFactionId(factionId: Int): Faction? =
            if (factionId in byFactionId.indices) byFactionId[factionId] else null

        /** Returns the [Faction] matching a raw faction base (`0x00`, `0x40`, `0x80`, `0xC0`). */
        public fun fromBaseId(baseId: Int): Faction? = when (baseId) {
            0x00 -> BLUE
            0x40 -> GREEN
            0x80 -> RED
            0xC0 -> PURPLE
            else -> null
        }

        /** Returns the [Faction] owning [unitId] (`0x01..0x3E`, `0x41..0x54`, etc.), or `null`. */
        public fun fromUnitId(unitId: Int): Faction? {
            val masked = unitId and 0xFF
            return when (masked) {
                in BLUE.firstUnitId until BLUE.endUnitIdExclusive -> BLUE
                in GREEN.firstUnitId until GREEN.endUnitIdExclusive -> GREEN
                in RED.firstUnitId until RED.endUnitIdExclusive -> RED
                in PURPLE.firstUnitId until PURPLE.endUnitIdExclusive -> PURPLE
                else -> null
            }
        }
    }
}

/**
 * Timed status condition applied to a unit (`UNIT_STATUS_*`).
 *
 * Spec: `include/bmunit.h`, `src/bmunit.c`.
 */
public enum class UnitStatus(
    /** Numeric status identifier (0..13). */
    public val id: Int,
) {
    /** No active status effect. */
    NONE(0),

    /** Loses HP each turn. */
    POISON(1),

    /** Unable to act until duration expires or cured. */
    SLEEP(2),

    /** Unable to use magic or staves. */
    SILENCED(3),

    /** Attacks the nearest unit regardless of faction. */
    BERSERK(4),

    /** Temporary attack boost (Filla's Might ring). */
    ATTACK(5),

    /** Temporary defense boost (Ninis's Grace ring). */
    DEFENSE(6),

    /** Temporary critical boost (Thor's Ire ring). */
    CRIT(7),

    /** Temporary avoid boost (Set's Litany ring). */
    AVOID(8),

    /** Unused sick status slot. */
    SICK(9),

    /** Recover status slot. */
    RECOVER(10),

    /** Turned to stone; cannot act and always hit/crit. */
    PETRIFY(11),

    /** Unused status slot 12. */
    UNUSED_12(12),

    /** Alternate petrify status slot 13. */
    PETRIFY_ALT(13),
    ;

    /** Lookup helpers for [UnitStatus]. */
    public companion object {
        /** Default turn duration applied by `SetUnitStatus` for non-zero statuses. */
        public const val DEFAULT_DURATION: Int = 5

        /** Maximum duration representable in vanilla 4-bit storage. */
        public const val MAX_VANILLA_DURATION: Int = 15

        private val byId: Array<UnitStatus> = entries.toTypedArray()

        /** Returns the [UnitStatus] for numeric [id], defaulting to [NONE] if out of range. */
        public fun fromId(id: Int): UnitStatus =
            if (id in byId.indices) byId[id] else NONE
    }
}

/**
 * Per-unit boolean state flags (`US_*`).
 *
 * Spec: `include/bmunit.h`.
 */
public enum class UnitStateFlag(
    /** Bit position matching the vanilla state mask. */
    public val bit: Int,
) {
    /** Hidden from the map and map sprites. */
    HIDDEN(0),

    /** Cannot be selected by the player. */
    UNSELECTABLE(1),

    /** Defeated/dead (retained in blue roster for records/revival). */
    DEAD(2),

    /** In roster but not deployed on the current map. */
    NOT_DEPLOYED(3),

    /** Currently carrying another unit (Rescue). */
    RESCUING(4),

    /** Currently being carried by another unit. */
    RESCUED(5),

    /** Has ended its action this phase (also marks cantoing state). */
    HAS_MOVED(6),

    /** Standing under a roof tile. */
    UNDER_ROOF(7),

    /** Has been seen by the player army (fog-of-war / UI tracking). */
    SEEN(8),

    /** Concealed by fog of war. */
    FOG_HIDDEN(9),

    /** AI has already processed this unit this phase. */
    HAS_MOVED_AI(10),

    /** Currently riding a ballista trap. */
    IN_BALLISTA(11),

    /** Drops its last inventory item on defeat. */
    DROP_ITEM(12),

    /** Receives boosted growth rates (`ITEM_METISSTOME`). */
    GROWTH_BOOST(13),

    /** Solo battle animation override bit 1. */
    SOLO_ANIM_1(14),

    /** Solo battle animation override bit 2. */
    SOLO_ANIM_2(15),

    /** Reserved unavailable flag (`US_BIT16`). */
    AWAY(16),

    /** Live reserved flag (`US_BIT20`; bits 17..19 hold [GameUnit.arenaLevel]). */
    BIT_20(20),

    /** Unit was not deployed in the previous map/prep snapshot (`US_BIT21`). */
    PREV_NOT_DEPLOYED(21),

    /** Cutscene-only actor flag (`US_BIT22`). */
    CUTSCENE_UNIT(22),

    /** Live reserved flag (`US_BIT23`). */
    BIT_23(23),

    /** Unit is currently selected for deployment in Battle Preparations (`US_BIT25`). */
    PREP_SELECTED(25),

    /** Unit was marked [AWAY] in the previous snapshot (`US_BIT26`). */
    PREV_AWAY(26),

    /** Live reserved flag (`US_BIT27`). */
    BIT_27(27),
    ;

    /** Precomputed single-bit mask (`1 shl bit`). */
    public val mask: Int = 1 shl bit

    /** Combined flag masks and bitfield constants. */
    public companion object {
        /** Mask of flags making a blue unit unavailable for deployment/action. */
        public val UNAVAILABLE_MASK: Int = DEAD.mask or NOT_DEPLOYED.mask or AWAY.mask

        /** Mask covering the two solo-animation override bits. */
        public val SOLO_ANIM_MASK: Int = SOLO_ANIM_1.mask or SOLO_ANIM_2.mask

        /** Bit shift for [GameUnit.arenaLevel] inside [GameUnit.stateMask] (`UNIT_ARENA_LEVEL`). */
        public const val ARENA_LEVEL_SHIFT: Int = 17

        /** Unshifted 3-bit value mask (`0..7`) for [GameUnit.arenaLevel]. */
        public const val ARENA_LEVEL_VALUE_MASK: Int = 0x7

        /** Shifted mask covering bits 17..19 of [GameUnit.stateMask]. */
        public const val ARENA_LEVEL_MASK: Int = ARENA_LEVEL_VALUE_MASK shl ARENA_LEVEL_SHIFT
    }
}

/**
 * Story route / chapter mode (`CHAPTER_MODE_*`).
 *
 * Spec: `include/types.h`.
 */
public enum class ChapterMode(
    /** Numeric mode identifier (0..3). */
    public val id: Int,
) {
    /** Initial unset route value (`0`) after `InitPlayConfig`. */
    UNSET(0),

    /** Shared prologue/early chapters (Ch0..Ch8). */
    COMMON(1),

    /** Eirika route. */
    EIRIKA(2),

    /** Ephraim route. */
    EPHRAIM(3),
    ;

    /** Lookup helpers for [ChapterMode]. */
    public companion object {
        /** Returns the [ChapterMode] for numeric [id], defaulting to [UNSET]. */
        public fun fromId(id: Int): ChapterMode = when (id) {
            0 -> UNSET
            1 -> COMMON
            2 -> EIRIKA
            3 -> EPHRAIM
            else -> UNSET
        }
    }
}

/**
 * Global chapter/play state flags (`PLAY_FLAG_*`).
 *
 * Spec: `include/types.h`.
 */
public enum class PlayStateFlag(
    /** Bit position matching the vanilla chapter state mask. */
    public val bit: Int,
) {
    /** Stat screen page selector bit 0. */
    STAT_SCREEN_PAGE_0(0),

    /** Stat screen page selector bit 1. */
    STAT_SCREEN_PAGE_1(1),

    /** Creature Campaign / postgame mode. */
    POSTGAME(2),

    /**
     * Demo/tutorial replay flag (`PLAY_FLAG_TUTORIAL`): suppresses BWL records, saves, and
     * supports. Easy-mode gameplay tutorials are governed by [PartyState.isEasyTutorialMode].
     *
     * Spec: `src/gamecontrol.c:521`, `src/bmsave-bwl.c:276`.
     */
    TUTORIAL(3),

    /** Currently in the Battle Preparations screen. */
    PREP_SCREEN(4),

    /** Current chapter objectives completed. */
    COMPLETE(5),

    /** Difficult (Hard) mode enabled. */
    HARD(6),

    /** Extra map / Link Arena mode active. */
    EXTRA_MAP(7),
    ;

    /** Precomputed single-bit mask (`1 shl bit`). */
    public val mask: Int = 1 shl bit

    /** Combined flag masks. */
    public companion object {
        /** Mask covering the two stat-screen page bits. */
        public val STAT_SCREEN_PAGE_MASK: Int =
            STAT_SCREEN_PAGE_0.mask or STAT_SCREEN_PAGE_1.mask
    }
}

/**
 * Actions taken by the active unit during the current move (`BM_TAKEN_ACTION_*`).
 *
 * Spec: `include/types.h`.
 */
public enum class TakenActionFlag(
    /** Bit position matching the vanilla taken-action mask. */
    public val bit: Int,
) {
    /** Took a rescued unit from an ally. */
    TAKE(0),

    /** Traded items with an ally. */
    TRADE(1),

    /** Accessed the supply convoy. */
    SUPPLY(2),

    /** Entered or used a ballista. */
    BALLISTA(3),
    ;

    /** Precomputed single-bit mask (`1 shl bit`). */
    public val mask: Int = 1 shl bit
}

/**
 * Transient battle-map display/mode flags (`BM_FLAG_*`).
 *
 * Spec: `include/types.h`.
 */
public enum class BattleMapFlag(
    /** Bit position matching the vanilla map state flag byte. */
    public val bit: Int,
) {
    /** Scrolls the secondary overlay layer along with the camera. */
    SCROLL_OVERLAY_LAYER(0),

    /** Currently displaying a unit's movement range. */
    SHOW_MOVE_RANGE(1),

    /** Reserved map state flag 2. */
    FLAG_2(2),

    /** Selection tracking flag 3. */
    FLAG_3(3),

    /** Map is currently hosted inside Battle Preparations. */
    PREP_SCREEN(4),

    /** Mutes battle animation music. */
    MUTE_BANIM_BGM(5),

    /** Link Arena battle active. */
    LINK_ARENA(6),
    ;

    /** Precomputed single-bit mask (`1 shl bit`). */
    public val mask: Int = 1 shl bit
}

/**
 * Map unit-info box display style (`PlaySt_OptionBits::unitDisplayType`).
 *
 * Spec: `include/types.h`.
 */
public enum class UnitDisplayType(
    /** Numeric option value (0..2). */
    public val id: Int,
) {
    /** Compact panel with mini-portrait. */
    PANEL(0),

    /** Small floating burst box next to the unit. */
    BURST(1),

    /** Hidden. */
    OFF(2),
    ;

    /** Lookup helpers for [UnitDisplayType]. */
    public companion object {
        /** Returns the [UnitDisplayType] for numeric [id], defaulting to [OFF]. */
        public fun fromId(id: Int): UnitDisplayType = when (id) {
            0 -> PANEL
            1 -> BURST
            else -> OFF
        }
    }
}

/**
 * Battle animation playback preference (`PLAY_ANIMCONF_*`).
 *
 * Spec: `include/types.h`.
 */
public enum class BattleAnimMode(
    /** Numeric option value (0..3). */
    public val id: Int,
) {
    /** Full battle animations with standard backgrounds. */
    ON(0),

    /** Map-only animations. */
    OFF(1),

    /** Per-unit solo animation settings. */
    SOLO(2),

    /** Full battle animations with unique backgrounds. */
    ON_UNIQUE_BG(3),
    ;

    /** Lookup helpers for [BattleAnimMode]. */
    public companion object {
        private val byId: Array<BattleAnimMode> = entries.toTypedArray()

        /** Returns the [BattleAnimMode] for numeric [id], defaulting to [ON]. */
        public fun fromId(id: Int): BattleAnimMode =
            if (id in byId.indices) byId[id] else ON
    }
}

/**
 * Battle forecast window detail level (`PlaySt_OptionBits::battleForecastType`).
 *
 * Spec: `include/types.h`.
 */
public enum class BattleForecastType(
    /** Numeric option value (0..2). */
    public val id: Int,
) {
    /** Standard forecast (HP, Mt, Hit, Crit). */
    NORMAL(0),

    /** Detailed forecast with extra stats. */
    DETAIL(1),

    /** Forecast disabled. */
    OFF(2),
    ;

    /** Lookup helpers for [BattleForecastType]. */
    public companion object {
        /** Returns the [BattleForecastType] for numeric [id], defaulting to [OFF]. */
        public fun fromId(id: Int): BattleForecastType = when (id) {
            0 -> NORMAL
            1 -> DETAIL
            else -> OFF
        }
    }
}
