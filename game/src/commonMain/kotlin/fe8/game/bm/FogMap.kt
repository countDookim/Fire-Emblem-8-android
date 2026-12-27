package fe8.game.bm

/**
 * Fog-of-war vision and torch helpers (`src/fogmap.c`, `src/bmunit.c`, `src/bmmap.c`,
 * `src/bmitemuse.c`, `src/bmusemind.c`, `C14-fog-p1`).
 */
public class FogMap(
    private val units: UnitTable,
    private val playSt: PlaySt,
) {
    /** Hooks to map/trap/battle subsystems outside `FogMap`. */
    public class Hooks {
        /** `MapAddInRange(x, y, range, value)`. */
        public var mapAddInRange: (x: Int, y: Int, range: Int, value: Int) -> Unit =
            { _, _, _, _ -> }

        /** `GetUnitClassAttributes(unitId)` (`CA_*` flags). */
        public var getUnitAttributes: (unitId: Int) -> Int = { 0 }

        /** `RefreshEntityBmMaps()`. */
        public var refreshEntityBmMaps: () -> Unit = {}

        /** `RefreshUnitSprites()`. */
        public var refreshUnitSprites: () -> Unit = {}

        /** `UpdateMapViewWithFog` tilemap refresh hook. */
        public var renderBmMapWithFog: (mode: Int) -> Unit = {}

        /** `FastUpdateMapViewWithFog` hook. */
        public var fastRenderFogTiles: () -> Unit = {}

        /** `BattleInitItemEffect` / `BattleApplyItemEffect` hooks. */
        public var battleInitItemEffect: (unitId: Int, slot: Int) -> Unit = { _, _ -> }

        /** `BattleApplyItemEffect`. */
        public var battleApplyItemEffect: () -> Unit = {}

        /** `ForEachTrap`: invokes [cb] for each active trap `(type, x, y, extra)`. */
        public var forEachTrap: (cb: (type: Int, x: Int, y: Int, extra: Int) -> Unit) -> Unit = {}
    }

    /** Replaceable hooks for subsystems outside this file. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/bmunit.c: GetUnitFogViewRange
     *
     * Base chapter vision range, plus `+5` for `CA_THIEF`, plus the unit's `torchDuration`.
     */
    public fun getUnitFogViewRange(unitId: Int): Int {
        var result = playSt.chapterVisionRange
        if ((hooks.getUnitAttributes(unitId) and CA_THIEF) != 0) {
            result += 5
        }
        val off = units.unitOffset(unitId)
        val torch = (units.bytes[off + OFF_STATUS_TORCH].toInt() and 0xF0) ushr 4
        return result + torch
    }

    /**
     * Ported from src/bmmap.c: RefreshTorchlightsOnBmMap
     *
     * Adds `1` in range `extra` around every `TRAP_TORCHLIGHT` trap.
     */
    public fun refreshTorchlightsOnBmMap() {
        hooks.forEachTrap { type, x, y, extra ->
            if (type == TRAP_TORCHLIGHT) {
                hooks.mapAddInRange(x, y, extra, 1)
            }
        }
    }

    /**
     * Ported from src/bmitemuse.c: CanUnitUseTorchItem
     *
     * True iff the chapter has fog (`chapterVisionRange != 0`) and the unit's torch duration
     * is not already maxed (`4`).
     */
    public fun canUnitUseTorchItem(unitId: Int): Boolean {
        if (playSt.chapterVisionRange == 0) return false
        val off = units.unitOffset(unitId)
        val torch = (units.bytes[off + OFF_STATUS_TORCH].toInt() and 0xF0) ushr 4
        return torch != 4
    }

    /**
     * Partially ported from src/bmusemind.c: ExecTorchItem
     * (unexercised: popup/map-anim triggers stay behind hooks).
     */
    public fun execTorchItem(unitId: Int, slot: Int) {
        hooks.battleInitItemEffect(unitId, slot)
        val off = units.unitOffset(unitId)
        val statusByte = units.bytes[off + OFF_STATUS_TORCH].toInt() and 0x0F
        units.bytes[off + OFF_STATUS_TORCH] = (statusByte or (4 shl 4)).toByte()
        hooks.battleApplyItemEffect()
        hooks.refreshEntityBmMaps()
        hooks.renderBmMapWithFog(1)
    }

    /**
     * Transcribed from src/fogmap.c: UpdateMapViewWithFog
     * (not verified: full tilemap renderer delegated to hook).
     */
    public fun updateMapViewWithFog(mode: Int) {
        hooks.renderBmMapWithFog(mode)
        hooks.refreshUnitSprites()
    }

    /**
     * Transcribed from src/fogmap.c: FastUpdateMapViewWithFog
     * (not verified: incremental tilemap refresh delegated to hook).
     */
    public fun fastUpdateMapViewWithFog() {
        hooks.fastRenderFogTiles()
    }

    /** Constants for `FogMap`. */
    public companion object {
        /** `CA_THIEF`. */
        public const val CA_THIEF: Int = 0x00000008

        /** `TRAP_TORCHLIGHT`. */
        public const val TRAP_TORCHLIGHT: Int = 0x03

        // Unit.torchDuration shares byte 0x31 high nibble with barrierDuration (0x31 low nibble).
        private const val OFF_STATUS_TORCH: Int = 0x31
    }
}
