package fe8.testing

import fe8.domain.Faction
import fe8.domain.UnitStatus
import fe8.domain.map.HiddenTiles
import fe8.domain.map.MapUnit
import fe8.domain.map.MoveRangePolicy
import fe8.domain.map.UnitPlacement
import fe8.domain.map.UnitSlots
import fe8.domain.map.VanillaMoveRangePolicy
import fe8.domain.map.WalkOrder
import fe8.ui.map.CursorScheme
import fe8.ui.map.UnitWalk
import fe8.ui.map.WalkScene
import fe8.ui.map.WalkingUnit
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** [UnitWalk] and the walk rules under it, on a map of fakes. */
class UnitWalkTest {
    private data class Unit(
        override var faction: Faction = Faction.BLUE,
        override var hasActed: Boolean = false,
        override var hasMoved: Boolean = false,
        override var isAbsent: Boolean = false,
        override var status: UnitStatus = UnitStatus.NONE,
        override var isCommandable: Boolean = true,
        override var isEgg: Boolean = false,
        override var canBeRepositioned: Boolean = true,
        override var isInBallista: Boolean = false,
        override var avoidsTraps: Boolean = false,
    ) : MapUnit

    /** A walk of unit 1 from (3, 3), and what it asked of the map, in order. */
    private class Map : WalkingUnit, HiddenTiles, WalkScene, UnitPlacement {
        val log = mutableListOf<String>()
        var trap: Pair<Int, Int>? = null
        var unseen: Pair<Int, Int>? = null
        var arrow: IntArray? = null
        var carried = 0
        var rides = false
        var x = 3
        var y = 3

        override val slot = 1
        override var endX = -1
        override var endY = -1
        override var hasTakenAction = false
        override var isStoppedShort = false
        override var isWalking = false

        override fun stopShort() {
            isStoppedShort = true
            hasTakenAction = true
        }

        override fun spendMovement() {
            log += "spend"
        }

        override fun hidesTrap(x: Int, y: Int) = trap == x to y
        override fun hidesUnit(x: Int, y: Int) = unseen == x to y

        override fun pathOrders() = arrow
        override fun startWalking(orders: IntArray) {
            log += "walk"
        }

        override fun startArrivalEvent() {
            log += "event"
        }

        override fun openUnitMenu() {
            log += "menu"
        }

        override fun columnOf(slot: Int) = x
        override fun rowOf(slot: Int) = y
        override fun carriedBy(slot: Int) = carried
        override fun isRidingBallista(slot: Int) = rides
        override fun place(slot: Int, x: Int, y: Int) {
            log += "place $slot $x,$y"
            if (slot == this.slot) {
                this.x = x
                this.y = y
            }
        }

        override fun placeBallista(slot: Int, x: Int, y: Int) {
            log += "ballista $slot $x,$y"
        }
    }

    private val map = Map()
    private val unit = Unit()
    private val scheme = CursorScheme()
    private val walk =
        UnitWalk(scheme, UnitSlots { if (it == 1) unit else null }, map, map, map, map)

    private val orders = intArrayOf(
        WalkOrder.RIGHT, WalkOrder.RIGHT, WalkOrder.DOWN, WalkOrder.LEFT, WalkOrder.UP,
        WalkOrder.UP, WalkOrder.HALT, -1,
    )

    private fun plan(): Pair<Pair<Int, Int>, IntArray> {
        map.isStoppedShort = false
        val walked = orders.copyOf()
        walk.plan(walked)
        return (map.endX to map.endY) to walked
    }

    @Test
    fun `a clear walk ends where its orders lead and leaves them alone`() {
        val (end, walked) = plan()
        assertEquals(4 to 2, end)
        assertArrayEquals(orders, walked)
        assertEquals(false, map.isStoppedShort)
    }

    @Test
    fun `a hidden trap stops the walker on its tile unless the walker avoids traps`() {
        map.trap = 5 to 4
        val (end, walked) = plan()
        assertEquals(5 to 4, end)
        assertEquals(true, map.isStoppedShort)
        val cut = orders.copyOf().also { it[3] = WalkOrder.HALT }
        assertArrayEquals(cut, walked)

        unit.avoidsTraps = true
        assertEquals(4 to 2, plan().first)
        assertEquals(false, map.isStoppedShort)

        // A mod decides for itself who springs a trap.
        scheme.range = object : MoveRangePolicy by VanillaMoveRangePolicy {
            override fun springsTraps(unit: MapUnit): Boolean = true
        }
        assertEquals(5 to 4, plan().first)
    }

    @Test
    fun `a hidden unit stops the walker on the tile before it, traps or not`() {
        map.unseen = 5 to 4
        unit.avoidsTraps = true
        val (end, walked) = plan()
        assertEquals(5 to 3, end)
        assertEquals(true, map.isStoppedShort)
        val bumped = orders.copyOf().also {
            it[2] = WalkOrder.BUMP
            it[3] = WalkOrder.HALT
        }
        assertArrayEquals(bumped, walked)
        // A trap on the same tile is reached first by a walker that springs it.
        unit.avoidsTraps = false
        map.trap = 5 to 4
        assertEquals(5 to 4, plan().first)
    }

    @Test
    fun `the unit walks the path arrow, and without one stays where it is`() {
        walk.start()
        assertEquals(emptyList<String>(), map.log)
        assertEquals(-1, map.endX)

        map.arrow = orders.copyOf()
        walk.start()
        assertEquals(listOf("walk"), map.log)
        assertEquals(4 to 2, map.endX to map.endY)
        assertEquals(false, walk.isWalking)
        map.isWalking = true
        assertEquals(true, walk.isWalking)
    }

    @Test
    fun `arriving places the unit and its companions, then spends movement and opens the menu`() {
        map.endX = 7
        map.endY = 8
        walk.arrive()
        assertEquals(listOf("place 1 7,8", "spend", "event", "menu"), map.log)

        map.log.clear()
        map.carried = 9
        map.rides = true
        walk.arrive()
        assertEquals(
            listOf("place 1 7,8", "place 9 7,8", "ballista 1 7,8", "spend", "event", "menu"),
            map.log,
        )
    }

    @Test
    fun `movement is only spent by a unit that has not moved or acted`() {
        map.endX = 3
        map.endY = 4
        unit.hasMoved = true
        walk.arrive()
        assertEquals(listOf("place 1 3,4", "event", "menu"), map.log)

        map.log.clear()
        unit.hasMoved = false
        map.hasTakenAction = true
        walk.arrive()
        assertEquals(listOf("place 1 3,4", "event", "menu"), map.log)

        map.log.clear()
        map.isStoppedShort = true
        walk.arrive()
        assertEquals(listOf("place 1 3,4", "event"), map.log)
    }
}
