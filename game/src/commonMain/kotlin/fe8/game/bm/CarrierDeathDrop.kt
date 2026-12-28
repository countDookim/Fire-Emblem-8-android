package fe8.game.bm

/**
 * Carrier death rescue-drop location, arc animation, and trap trigger (`src/bmunit.c`,
 * `src/bmmind.c`, `src/bmtrap.c`, `C14-deathdrop-p1`).
 */
public class CarrierDeathDrop(
    private val units: UnitTable,
    private val active: ActiveUnit,
) {
    /** Active `DeathDropAnimProc` state. */
    public class AnimProcState {
        /** Dropped rescuee unit ID (`proc->unit`). */
        public var unitId: Int = 0

        /** Chosen drop tile X (`proc->xDrop`). */
        public var xDrop: Int = 0

        /** Chosen drop tile Y (`proc->yDrop`). */
        public var yDrop: Int = 0

        /** Arc start pixel X (`proc->xFrom = carrier.x * 16`). */
        public var xFrom: Int = 0

        /** Arc start pixel Y (`proc->yFrom = carrier.y * 16`). */
        public var yFrom: Int = 0

        /** Arc end pixel X (`proc->xTo = xDrop * 16`). */
        public var xTo: Int = 0

        /** Arc end pixel Y (`proc->yTo = yDrop * 16`). */
        public var yTo: Int = 0

        /** Current parabolic vertical offset (`proc->yOffset`). */
        public var yOffset: Int = 0

        /** Current vertical velocity (`proc->ySpeed`, starts at `-5`). */
        public var ySpeed: Int = 0

        /** Vertical acceleration (`proc->yAccel = 1`). */
        public var yAccel: Int = 0

        /** Frame counter (`proc->clock`). */
        public var clock: Int = 0

        /** Total arc frames (`proc->clockEnd = 11`). */
        public var clockEnd: Int = 0

        /** Set to `true` when `Proc_Break(proc)` is called. */
        public var broken: Boolean = false
    }

    /** Hooks to map, sprite, sound, and trap subsystems outside this file. */
    public class Hooks {
        /** Map width in tiles (`gBmMapSize.x`). */
        public var mapWidth: Int = 15

        /** Map height in tiles (`gBmMapSize.y`). */
        public var mapHeight: Int = 15

        /** Camera X offset in pixels (`gBmSt.camera.x`). */
        public var cameraX: Int = 0

        /** Camera Y offset in pixels (`gBmSt.camera.y`). */
        public var cameraY: Int = 0

        /** `GenerateExtendedMovementMap(x, y, TerrainTable_MovCost_FlyNormal)`. */
        public var generateFlyExtendedMoveMap: (x: Int, y: Int) -> Unit = { _, _ -> }

        /** Reads `gBmMapMovement[y][x]`. */
        public var movementAt: (x: Int, y: Int) -> Int = { _, _ -> 0xFF }

        /** Reads `gBmMapUnit[y][x]`. */
        public var unitMapAt: (x: Int, y: Int) -> Int = { _, _ -> 0 }

        /** Writes `gBmMapUnit[y][x]`. */
        public var setUnitMapAt: (x: Int, y: Int, value: Int) -> Unit = { _, _, _ -> }

        /** Reads `gBmMapHidden[y][x]`. */
        public var hiddenMapAt: (x: Int, y: Int) -> Int = { _, _ -> 0 }

        /** Reads `gBmMapTerrain[y][x]`. */
        public var terrainAt: (x: Int, y: Int) -> Int = { _, _ -> 0 }

        /** `CanUnitCrossTerrain(unitId, terrain)`. */
        public var canUnitCrossTerrain: (unitId: Int, terrain: Int) -> Boolean = { _, _ -> true }

        /** `UnitDrop(carrierId, x, y)`. */
        public var unitDrop: (carrierId: Int, x: Int, y: Int) -> Unit = { _, _, _ -> }

        /** `UseUnitSprite(GetUnitSMSId(unitId)); ForceSyncUnitSpriteSheet()`. */
        public var syncUnitSprite: (unitId: Int) -> Unit = {}

        /** `PlaySoundEffect(sfxId)`. */
        public var playSoundEffect: (sfxId: Int) -> Unit = {}

        /** `PutUnitSprite(layer, x, y, unitId)`. */
        public var putUnitSprite: (layer: Int, x: Int, y: Int, unitId: Int) -> Unit =
            { _, _, _, _ -> }

        /** `ExecTrap(proc, unitId, mode)`. */
        public var execTrap: (unitId: Int, mode: Int) -> Boolean = { _, _ -> false }

        /** `RefreshEntityBmMaps()`. */
        public var refreshEntityBmMaps: () -> Unit = {}

        /** `RefreshUnitSprites()`. */
        public var refreshUnitSprites: () -> Unit = {}
    }

    /** Replaceable hooks for subsystems outside this file. */
    public val hooks: Hooks = Hooks()

    /**
     * Ported from src/bmunit.c: UnitGetDeathDropLocation
     *
     * Scans bottom-right to top-left using `>=` distance replacement so ties pick the smallest
     * `(y, x)` reachable tile.
     */
    public fun unitGetDeathDropLocation(unitId: Int): Pair<Int, Int> {
        val uOff = units.unitOffset(unitId)
        val ux = units.bytes[uOff + OFF_X].toInt() and 0xFF
        val uy = units.bytes[uOff + OFF_Y].toInt() and 0xFF
        val rescueeId = units.bytes[uOff + OFF_RESCUE].toInt() and 0xFF

        val aOff = units.unitOffset(active.unitId)
        val ax = units.bytes[aOff + OFF_X].toInt() and 0xFF
        val ay = units.bytes[aOff + OFF_Y].toInt() and 0xFF

        hooks.generateFlyExtendedMoveMap(ux, uy)
        hooks.setUnitMapAt(ax, ay, 0xFF)
        hooks.setUnitMapAt(ux, uy, 0)

        var minDistance = 9999
        var xOut = ux
        var yOut = uy
        for (iy in hooks.mapHeight - 1 downTo 0) {
            for (ix in hooks.mapWidth - 1 downTo 0) {
                if (hooks.movementAt(ix, iy) > MAP_MOVEMENT_MAX) continue
                if (hooks.unitMapAt(ix, iy) != 0) continue
                if ((hooks.hiddenMapAt(ix, iy) and HIDDEN_BIT_UNIT) != 0) continue
                if (!hooks.canUnitCrossTerrain(rescueeId, hooks.terrainAt(ix, iy))) continue

                val dist = abs(ix - ux) + abs(iy - uy)
                if (minDistance >= dist) {
                    minDistance = dist
                    xOut = ix
                    yOut = iy
                }
            }
        }

        hooks.setUnitMapAt(ax, ay, 0)
        return xOut to yOut
    }

    /**
     * Ported from src/bmmind.c: DropRescueOnDeath
     *
     * Returns the created [AnimProcState], or `null` when the unit is alive or not rescuing.
     */
    public fun dropRescueOnDeath(unitId: Int): AnimProcState? {
        if (units.currentHp(unitId) != 0) return null
        if ((units.state(unitId) and US_RESCUING) == 0) return null

        val uOff = units.unitOffset(unitId)
        val ux = units.bytes[uOff + OFF_X].toInt() and 0xFF
        val uy = units.bytes[uOff + OFF_Y].toInt() and 0xFF
        val rescueeId = units.bytes[uOff + OFF_RESCUE].toInt() and 0xFF

        val (xDrop, yDrop) = unitGetDeathDropLocation(unitId)
        hooks.unitDrop(unitId, xDrop, yDrop)
        hooks.syncUnitSprite(rescueeId)
        hooks.playSoundEffect(SONG_AC)

        return AnimProcState().apply {
            this.unitId = rescueeId
            this.xDrop = xDrop
            this.yDrop = yDrop
            xFrom = ux * 16
            yFrom = uy * 16
            xTo = xDrop * 16
            yTo = yDrop * 16
            yOffset = 0
            ySpeed = -5
            yAccel = 1
            clock = 0
            clockEnd = DEATH_DROP_FRAMES
        }
    }

    /**
     * Ported from src/bmmind.c: DeathDropSpriteAnim_Loop
     */
    public fun deathDropSpriteAnimLoop(proc: AnimProcState) {
        val x = interpolateLinear(proc.xFrom, proc.xTo, proc.clock, proc.clockEnd)
        var y = interpolateLinear(proc.yFrom, proc.yTo, proc.clock, proc.clockEnd)
        y += proc.yOffset
        proc.yOffset += proc.ySpeed
        proc.ySpeed += proc.yAccel

        hooks.putUnitSprite(
            SPRITE_LAYER,
            x - hooks.cameraX,
            y - hooks.cameraY,
            proc.unitId,
        )

        proc.clock++
        if (proc.clock == proc.clockEnd) {
            proc.broken = true
        }
    }

    /**
     * Ported from src/bmtrap.c: ExecTrapAfterDeathDrop
     */
    public fun execTrapAfterDeathDrop(unitId: Int): Boolean = hooks.execTrap(unitId, TRAP_MODE_DEATH_DROP)

    /**
     * Ported from src/bmmind.c: DeathDropSpriteAnim_ExecAnyTrap
     */
    public fun deathDropSpriteAnimExecAnyTrap(proc: AnimProcState) {
        execTrapAfterDeathDrop(proc.unitId)
    }

    /**
     * Ported from src/bmmind.c: DeathDropSpriteAnim_End
     */
    public fun deathDropSpriteAnimEnd() {
        hooks.refreshEntityBmMaps()
        hooks.refreshUnitSprites()
    }

    private fun interpolateLinear(a: Int, b: Int, current: Int, total: Int): Int {
        if (total == 0) return b
        return a + ((b - a) * current) / total
    }

    private fun abs(v: Int): Int = if (v < 0) -v else v

    /** Constants for `CarrierDeathDrop`. */
    public companion object {
        /** `US_RESCUING`. */
        public const val US_RESCUING: Int = 0x10

        /** `MAP_MOVEMENT_MAX`. */
        public const val MAP_MOVEMENT_MAX: Int = 120

        /** `HIDDEN_BIT_UNIT`. */
        public const val HIDDEN_BIT_UNIT: Int = 0x01

        /** `SONG_AC` (`0xAC`). */
        public const val SONG_AC: Int = 0xAC

        /** Total frames for `DeathDropSpriteAnim_Loop` (`11`). */
        public const val DEATH_DROP_FRAMES: Int = 11

        /** Sprite layer used by `DeathDropSpriteAnim_Loop`. */
        public const val SPRITE_LAYER: Int = 7

        /** Trap execution mode passed by `ExecTrapAfterDeathDrop`. */
        public const val TRAP_MODE_DEATH_DROP: Int = 3

        private const val OFF_X: Int = 0x10
        private const val OFF_Y: Int = 0x11
        private const val OFF_RESCUE: Int = 0x1B
    }
}
