package fe8.game.bm

/**
 * Door/chest key and lockpick command effects and execution (`src/bmmenu.c`, `src/bmusemind.c`,
 * `src/bmitemuse.c`, `C14-key-p1`, `C14-key-p2`).
 */
public class DoorAndChestKey(
    private val units: UnitTable,
    private val active: ActiveUnit,
) {
    /** Hooks to key lookup, tile events, item use, sound, and target selection. */
    public class Hooks {
        /** `GetUnitKeyItemSlotForTerrain(unitId, terrain)`. */
        public var getUnitKeyItemSlotForTerrain: (unitId: Int, terrain: Int) -> Int = { _, _ -> -1 }

        /** `UnitUpdateUsedItem(unitId, slot)`. */
        public var unitUpdateUsedItem: (unitId: Int, slot: Int) -> Unit = { _, _ -> }

        /** `StartAvailableDoorTileEvent(x, y)`. */
        public var startAvailableDoorTileEvent: (x: Int, y: Int) -> Unit = { _, _ -> }

        /** `StartAvailableChestTileEvent(x, y)`. */
        public var startAvailableChestTileEvent: (x: Int, y: Int) -> Unit = { _, _ -> }

        /** `PlaySoundEffect(sfxId)`. */
        public var playSoundEffect: (sfxId: Int) -> Unit = {}

        /** Sets `gBattleTarget.statusOut`. */
        public var setTargetStatusOut: (value: Int) -> Unit = {}

        /** Clears `gBattleActor.hasItemEffectTarget = 0`. */
        public var clearActorItemEffectTarget: () -> Unit = {}

        /** `gBmMapTerrain[y][x]`. */
        public var terrainAt: (x: Int, y: Int) -> Int = { _, _ -> 0 }

        /** `IsThereClosedChestAt(x, y)`. */
        public var isThereClosedChestAt: (x: Int, y: Int) -> Boolean = { _, _ -> false }

        /** `MakeTargetListForDoorAndBridges(unitId, terrain)` returning target count. */
        public var countDoorOrBridgeTargets: (unitId: Int, terrain: Int) -> Int = { _, _ -> 0 }

        /** `MakeTargetListForPick(unitId)`. */
        public var makeTargetListForPick: (unitId: Int) -> Unit = {}

        /** `NewTargetSelection(&gSelectInfo_Pick)`. */
        public var startPickTargetSelection: () -> Unit = {}
    }

    /** Replaceable hooks for subsystems outside this file. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/bmmenu.c: DoorCommandEffect
     */
    public fun doorCommandEffect(): Int {
        active.action.unitActionType = UNIT_ACTION_DOOR
        active.action.subjectIndex = active.unitId
        active.action.itemSlotIndex = hooks.getUnitKeyItemSlotForTerrain(active.unitId, TERRAIN_DOOR)
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A or
            UnitItemMenu.MENU_ACT_CLEAR
    }

    /**
     * Ported from src/bmusemind.c: ExecKeyItem
     */
    public fun execKeyItem() {
        val subjectId = active.action.subjectIndex
        hooks.unitUpdateUsedItem(subjectId, active.action.itemSlotIndex)

        val off = units.unitOffset(subjectId)
        val x = units.bytes[off + OFF_X].toInt() and 0xFF
        val y = units.bytes[off + OFF_Y].toInt() and 0xFF

        hooks.startAvailableDoorTileEvent(x - 1, y)
        hooks.startAvailableDoorTileEvent(x + 1, y)
        hooks.startAvailableDoorTileEvent(x, y - 1)
        hooks.startAvailableDoorTileEvent(x, y + 1)
        hooks.startAvailableChestTileEvent(x, y)

        hooks.playSoundEffect(SONG_B1)
        hooks.setTargetStatusOut(-1)
    }

    /**
     * Transcribed from src/bmmenu.c: ChestCommandEffect (not verified: no chest-open capture yet)
     */
    public fun chestCommandEffect(): Int {
        active.action.unitActionType = UNIT_ACTION_CHEST
        active.action.itemSlotIndex = hooks.getUnitKeyItemSlotForTerrain(active.unitId, TERRAIN_CHEST_FULL)
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A or
            UnitItemMenu.MENU_ACT_CLEAR
    }

    /**
     * Transcribed from src/bmmenu.c: PickCommandEffect (not verified: no Rogue Pick capture yet)
     */
    public fun pickCommandEffect(): Int {
        hooks.makeTargetListForPick(active.action.subjectIndex)
        hooks.startPickTargetSelection()
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A or
            UnitItemMenu.MENU_ACT_CLEAR
    }

    /**
     * Transcribed from src/bmmenu.c: PickSelection_OnSelect (not verified: no Rogue Pick capture yet)
     */
    public fun pickSelectionOnSelect(targetX: Int, targetY: Int): Int {
        active.action.xOther = targetX
        active.action.yOther = targetY
        active.action.unitActionType = UNIT_ACTION_PICK
        return UnitItemMenu.MENU_ACT_SKIPCURSOR or
            UnitItemMenu.MENU_ACT_END or
            UnitItemMenu.MENU_ACT_SND6A or
            UnitItemMenu.MENU_ACT_CLEAR
    }

    /**
     * Transcribed from src/bmusemind.c: ActionPick (not verified: no Rogue Pick capture yet)
     */
    public fun actionPick() {
        hooks.clearActorItemEffectTarget()
        val x = active.action.xOther
        val y = active.action.yOther
        hooks.startAvailableDoorTileEvent(x, y)
        hooks.startAvailableChestTileEvent(x, y)
        hooks.playSoundEffect(SONG_B1)
        hooks.setTargetStatusOut(-1)
    }

    /**
     * Transcribed from src/bmitemuse.c: CanUnitUseChestKeyItem (not verified: no chest-key capture yet)
     */
    public fun canUnitUseChestKeyItem(unitId: Int): Boolean {
        val off = units.unitOffset(unitId)
        val x = units.bytes[off + OFF_X].toInt() and 0xFF
        val y = units.bytes[off + OFF_Y].toInt() and 0xFF
        if (hooks.terrainAt(x, y) != TERRAIN_CHEST_FULL) return false
        return hooks.isThereClosedChestAt(x, y)
    }

    /**
     * Transcribed from src/bmitemuse.c: CanUnitUseDoorKeyItem (not verified: no tracecall capture yet)
     */
    public fun canUnitUseDoorKeyItem(unitId: Int): Boolean =
        hooks.countDoorOrBridgeTargets(unitId, TERRAIN_DOOR) > 0

    /** Constants for `DoorAndChestKey`. */
    public companion object {
        /** `UNIT_ACTION_DOOR`. */
        public const val UNIT_ACTION_DOOR: Int = 0x12

        /** `UNIT_ACTION_CHEST`. */
        public const val UNIT_ACTION_CHEST: Int = 0x14

        /** `UNIT_ACTION_PICK`. */
        public const val UNIT_ACTION_PICK: Int = 0x15

        /** `TERRAIN_DOOR`. */
        public const val TERRAIN_DOOR: Int = 0x1E

        /** `TERRAIN_CHEST_FULL`. */
        public const val TERRAIN_CHEST_FULL: Int = 0x21

        /** `SONG_B1` (door/chest open SFX). */
        public const val SONG_B1: Int = 0xB1

        private const val OFF_X: Int = 0x10
        private const val OFF_Y: Int = 0x11
    }
}
