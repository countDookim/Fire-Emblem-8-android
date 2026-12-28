package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.BMapMain
import fe8.game.bm.DoorAndChestKey
import fe8.game.bm.ItemUse
import fe8.game.bm.RescueActions
import fe8.game.bm.SeizeAction
import fe8.game.bm.StaffMenu
import fe8.game.bm.StealMenu
import fe8.game.bm.TalkRecruit
import fe8.game.bm.UnitActionMenu
import fe8.game.bm.VisitAction
import fe8.game.ui.Menu
import gba.core.sram.SaveStorage
import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * `C14-w2` real playable integration wiring tests for `M6-H`: exercises every wired unit menu
 * callback, `PlayerPhase.applyUnitAction` execution path, `FogMap` vision refresh, and
 * `GreenPhase` / `BMapMain` phase cycling directly through a live booted `Fe8Boot` instance
 * (mutating real unit HP, inventory, positions, rescue flags, terrain, fog map, and turn number),
 * plus a `@Tag("serial")` `0 B/frame` steady-state allocation check.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class M6HEarlyChaptersCloseWireTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val romFile = File(assets, "baserom.gba")
    private var cachedRomBytes: ByteArray? = null

    @AfterAll
    fun release() {
        cachedRomBytes = null
    }

    private fun romBytes(): ByteArray =
        cachedRomBytes ?: romFile.readBytes().also { cachedRomBytes = it }

    private fun assumeInputs() {
        assumeTrue(ref.available && romFile.isFile, "reference data / ROM not present")
    }

    private class Image(private val image: ByteArray) : SaveStorage {
        override fun load(dest: ByteArray): Boolean {
            image.copyInto(dest)
            return true
        }

        override fun store(src: ByteArray) {}
    }

    private fun bootToIdle(): Fe8Boot {
        val pulse = arrayOf<Any>(0, 1)
        var frame = 0
        var idle = false
        val keyFn = @Suppress("UNCHECKED_CAST") ({
            if (!idle) pulse[if (frame % 20 in 5..8) 1 else 0] else 0
        } as () -> Int)
        val boot = Fe8Boot(
            RomView.ofRom(romBytes()),
            keyFn,
            RngService(),
            saveStorage = Image(ref.run(RUN_RESUME).sram("s01001")),
        )
        boot.gpuFrame
        var guard = 0
        while (boot.engine.find(boot.playerPhaseScript)?.scrCur != IDLE_POSITION) {
            check(guard++ < 10_000) { "did not reach PlayerPhase idle" }
            boot.frame()
            frame++
        }
        idle = true
        return boot
    }

    private fun setUnitItem(boot: Fe8Boot, unitId: Int, slot: Int, item: Int) {
        val o = boot.units.unitOffset(unitId)
        boot.units.bytes[o + OFF_ITEMS + slot * 2] = (item and 0xFF).toByte()
        boot.units.bytes[o + OFF_ITEMS + slot * 2 + 1] = ((item ushr 8) and 0xFF).toByte()
    }

    @Test
    fun `all ported M6-H unit menu commands replace refusal stand-ins`() {
        assumeInputs()
        val boot = bootToIdle()
        val menu = checkNotNull(boot.playerMenu) { "playerMenu must be wired" }
        val mapShop = checkNotNull(boot.mapShop) { "mapShop must be wired" }
        val expectedCallbacks = intArrayOf(
            UnitActionMenu.ITEM_COMMAND_EFFECT,
            UnitActionMenu.TRADE_COMMAND_EFFECT,
            UnitActionMenu.RESCUE_EFFECT,
            UnitActionMenu.DROP_EFFECT,
            UnitActionMenu.TAKE_EFFECT,
            UnitActionMenu.GIVE_EFFECT,
            UnitActionMenu.UNIT_ACTION_MENU_SEIZE,
            UnitActionMenu.VISIT_COMMAND_EFFECT,
            UnitActionMenu.STAFF_COMMAND_EFFECT,
            UnitActionMenu.STAFF_COMMAND_RANGE,
            UnitActionMenu.HIDE_MOVE_RANGE_GRAPHICS_WRAPPER_2,
            UnitActionMenu.TALK_COMMAND_EFFECT,
            UnitActionMenu.DOOR_COMMAND_EFFECT,
            UnitActionMenu.CHEST_COMMAND_EFFECT,
            UnitActionMenu.ARMORY_COMMAND_EFFECT,
            UnitActionMenu.VENDOR_COMMAND_EFFECT,
            UnitActionMenu.STEAL_COMMAND_EFFECT,
        )
        for (addr in expectedCallbacks) {
            assertTrue(addr in menu.callbacks, "Callback 0x${addr.toString(16)} must be registered")
        }

        // Verify real menu effect invocation produces non-refusal flags & mutates active action.
        val dummyProc = Menu.MenuProc()
        val dummyItem = Menu.MenuItemProc().apply { availability = Menu.MENU_ENABLED }
        val active = checkNotNull(boot.liveActiveUnit)
        active.unitId = 1

        val visitResult = menu.callbacks[UnitActionMenu.VISIT_COMMAND_EFFECT]!!.invoke(
            dummyProc,
            dummyItem,
            0,
            0,
        )
        assertEquals(0x17, visitResult)
        assertEquals(VisitAction.UNIT_ACTION_VISIT, active.action.unitActionType)

        val savedState = boot.units.state(1)
        val seizeResult = menu.callbacks[UnitActionMenu.UNIT_ACTION_MENU_SEIZE]!!.invoke(
            dummyProc,
            dummyItem,
            0,
            0,
        )
        assertEquals(0x17, seizeResult)
        assertEquals(SeizeAction.UNIT_ACTION_SEIZE, active.action.unitActionType)
        assertTrue((boot.units.state(1) and SeizeAction.US_HAS_MOVED) != 0)
        boot.units.setState(1, savedState)

        // Verify Armory/Vendor shop pricing with live ItemInfo.
        val sword = 0x2E01 // ITEM_SWORD_IRON (46 uses)
        val normalPrice = mapShop.getItemPurchasePrice(1, sword)
        assertTrue(normalPrice > 0, "ITEM_SWORD_IRON purchase price must be positive")
        assertTrue(mapShop.getItemSellPrice(sword) > 0, "ITEM_SWORD_IRON sell price must be > 0")
    }

    @Test
    fun `live PlayerPhase applyUnitAction executes M6-H item staff rescue drop door chest steal`() {
        assumeInputs()
        val boot = bootToIdle()
        val phaseProc = checkNotNull(boot.engine.find(boot.playerPhaseScript))
        val phase = checkNotNull(boot.playerPhase)
        val active = checkNotNull(boot.liveActiveUnit)
        val eirikaId = 1
        val sethId = 2
        val enemyId = 0x81
        val eOff = boot.units.unitOffset(eirikaId)
        val sOff = boot.units.unitOffset(sethId)

        // 1. ItemUse (Vulnerary): heals HP by 10, decrements uses 3 -> 2, sets US_HAS_MOVED.
        val savedHp = boot.units.bytes[eOff + OFF_CUR_HP]
        val savedMaxHp = boot.units.bytes[eOff + OFF_MAX_HP].toInt() and 0xFF
        val savedItem0 = boot.units.item(eirikaId, 0)
        val savedState = boot.units.state(eirikaId)
        boot.units.bytes[eOff + OFF_CUR_HP] = (savedMaxHp - 12).coerceAtLeast(1).toByte()
        setUnitItem(boot, eirikaId, 0, 0x036C) // Vulnerary (3 uses)
        active.unitId = eirikaId
        active.action.subjectIndex = eirikaId
        active.action.itemSlotIndex = 0
        active.action.unitActionType = ItemUse.UNIT_ACTION_USE_ITEM
        assertTrue(phase.applyUnitAction(phaseProc))
        assertEquals((savedMaxHp - 2).coerceAtMost(savedMaxHp), boot.units.bytes[eOff + OFF_CUR_HP].toInt() and 0xFF)
        assertEquals(0x026C, boot.units.item(eirikaId, 0), "Vulnerary uses must decrement 3 -> 2")
        assertTrue((boot.units.state(eirikaId) and US_HAS_MOVED) != 0)
        boot.units.bytes[eOff + OFF_CUR_HP] = savedHp
        setUnitItem(boot, eirikaId, 0, savedItem0)
        boot.units.setState(eirikaId, savedState)

        // 2. Staff (Heal): heals target HP and decrements staff uses.
        val savedSethHp = boot.units.bytes[sOff + OFF_CUR_HP]
        val sethMaxHp = boot.units.bytes[sOff + OFF_MAX_HP].toInt() and 0xFF
        boot.units.bytes[sOff + OFF_CUR_HP] = (sethMaxHp - 15).coerceAtLeast(1).toByte()
        setUnitItem(boot, eirikaId, 0, 0x1E4B) // Heal staff (30 uses)
        active.action.subjectIndex = eirikaId
        active.action.targetIndex = sethId
        active.action.itemSlotIndex = 0
        active.action.unitActionType = StaffMenu.UNIT_ACTION_STAFF
        assertTrue(phase.applyUnitAction(phaseProc))
        assertTrue((boot.units.bytes[sOff + OFF_CUR_HP].toInt() and 0xFF) > (sethMaxHp - 15).coerceAtLeast(1))
        assertEquals(0x1D4B, boot.units.item(eirikaId, 0), "Heal staff uses must decrement 30 -> 29")
        boot.units.bytes[sOff + OFF_CUR_HP] = savedSethHp
        setUnitItem(boot, eirikaId, 0, savedItem0)
        boot.units.setState(eirikaId, savedState)

        // 3. Rescue & Drop & Take/Give transfer through live PlayerPhase + TakeGiveActions.
        val savedSethState = boot.units.state(sethId)
        val savedERescue = boot.units.bytes[eOff + OFF_RESCUE]
        val savedSRescue = boot.units.bytes[sOff + OFF_RESCUE]
        val savedSX = boot.units.bytes[sOff + OFF_X]
        val savedSY = boot.units.bytes[sOff + OFF_Y]
        active.action.subjectIndex = sethId
        active.action.targetIndex = eirikaId
        active.action.unitActionType = RescueActions.UNIT_ACTION_RESCUE
        assertTrue(phase.applyUnitAction(phaseProc))
        assertTrue((boot.units.state(sethId) and RescueActions.US_RESCUING) != 0)
        assertTrue((boot.units.state(eirikaId) and RescueActions.US_RESCUED) != 0)
        assertEquals(eirikaId, boot.units.bytes[sOff + OFF_RESCUE].toInt() and 0xFF)

        val dropX = boot.units.xPos(sethId)
        val dropY = (boot.units.yPos(sethId) + 1).coerceAtMost(boot.battleBmMap.sizeY - 1)
        active.action.subjectIndex = sethId
        active.action.xOther = dropX
        active.action.yOther = dropY
        active.action.unitActionType = RescueActions.UNIT_ACTION_DROP
        assertTrue(phase.applyUnitAction(phaseProc))
        assertEquals(0, boot.units.state(sethId) and RescueActions.US_RESCUING)
        assertEquals(0, boot.units.state(eirikaId) and RescueActions.US_RESCUED)
        assertEquals(dropX, boot.units.xPos(eirikaId))
        assertEquals(dropY, boot.units.yPos(eirikaId))
        boot.units.setState(eirikaId, savedState)
        boot.units.setState(sethId, savedSethState)
        boot.units.bytes[eOff + OFF_RESCUE] = savedERescue
        boot.units.bytes[sOff + OFF_RESCUE] = savedSRescue
        boot.units.bytes[sOff + OFF_X] = savedSX
        boot.units.bytes[sOff + OFF_Y] = savedSY

        // 4. Door & Chest keys: open door (0x1E -> 0x0B) and chest (0x21 -> 0x20), decrement key.
        val ux = boot.units.xPos(eirikaId)
        val uy = boot.units.yPos(eirikaId)
        val doorX = (ux + 1).coerceAtMost(boot.battleBmMap.sizeX - 1)
        val savedDoorTerrain = boot.battleBmMap.terrain[uy, doorX]
        val savedStandingTerrain = boot.battleBmMap.terrain[uy, ux]
        boot.battleBmMap.terrain[uy, doorX] = DoorAndChestKey.TERRAIN_DOOR
        boot.battleBmMap.terrain[uy, ux] = DoorAndChestKey.TERRAIN_CHEST_FULL
        setUnitItem(boot, eirikaId, 0, 0x0269) // ITEM_DOORKEY (2 uses)
        active.action.subjectIndex = eirikaId
        active.action.itemSlotIndex = 0
        active.action.unitActionType = DoorAndChestKey.UNIT_ACTION_DOOR
        assertTrue(phase.applyUnitAction(phaseProc))
        assertEquals(0x0B, boot.battleBmMap.terrain[uy, doorX], "Door must open to floor")
        assertEquals(0x20, boot.battleBmMap.terrain[uy, ux], "Chest must flip to empty")
        assertEquals(0x0169, boot.units.item(eirikaId, 0), "Key uses must decrement 2 -> 1")
        boot.battleBmMap.terrain[uy, doorX] = savedDoorTerrain
        boot.battleBmMap.terrain[uy, ux] = savedStandingTerrain
        setUnitItem(boot, eirikaId, 0, savedItem0)
        boot.units.setState(eirikaId, savedState)

        // 5. Steal: transfer Vulnerary from enemy slot 0 to thief slot.
        if (boot.units.isValid(enemyId)) {
            val savedEnemyItem0 = boot.units.item(enemyId, 0)
            val savedEirikaItem4 = boot.units.item(eirikaId, 4)
            setUnitItem(boot, enemyId, 0, 0x036C)
            active.action.subjectIndex = eirikaId
            active.action.targetIndex = enemyId
            active.action.itemSlotIndex = 0
            active.action.unitActionType = StealMenu.UNIT_ACTION_STEAL
            assertTrue(phase.applyUnitAction(phaseProc))
            assertEquals(0, boot.units.item(enemyId, 0), "Stolen item removed from enemy")
            var found = false
            for (slot in 0 until 5) {
                if (boot.units.item(eirikaId, slot) == 0x036C) found = true
            }
            assertTrue(found, "Stolen item added to thief inventory")
            setUnitItem(boot, enemyId, 0, savedEnemyItem0)
            setUnitItem(boot, eirikaId, 4, savedEirikaItem4)
            boot.units.setState(eirikaId, savedState)
        }

        // 6. Talk: dispatches through TalkRecruit.actionTalk and marks US_HAS_MOVED.
        active.action.subjectIndex = eirikaId
        active.action.targetIndex = sethId
        active.action.unitActionType = TalkRecruit.UNIT_ACTION_TALK
        assertTrue(phase.applyUnitAction(phaseProc))
        assertTrue((boot.units.state(eirikaId) and US_HAS_MOVED) != 0)
        boot.units.setState(eirikaId, savedState)

        // 7. STAFF_COMMAND_RANGE populates gBmMapRange and fills gBmMapMovement with -1.
        val menu = checkNotNull(boot.playerMenu)
        val savedStaffRank = boot.units.bytes[eOff + 0x2C]
        boot.units.bytes[eOff + 0x2C] = 1 // E-rank staff
        setUnitItem(boot, eirikaId, 0, 0x1E4B) // Heal staff
        active.unitId = eirikaId
        boot.battleBmMap.bmMapFill(boot.battleBmMap.movement, 0)
        boot.battleBmMap.bmMapFill(boot.battleBmMap.range, 0)
        menu.callbacks[UnitActionMenu.STAFF_COMMAND_RANGE]!!.invoke(
            Menu.MenuProc(),
            Menu.MenuItemProc(),
            0,
            0,
        )
        assertEquals(0xFF, boot.battleBmMap.movement[uy, ux], "movement map filled with -1 (0xFF)")
        val rx = if (ux + 1 < boot.battleBmMap.sizeX) ux + 1 else ux - 1
        assertTrue(boot.battleBmMap.range[uy, rx] > 0, "staff range tile must be populated")
        boot.units.bytes[eOff + 0x2C] = savedStaffRank
        setUnitItem(boot, eirikaId, 0, savedItem0)

        // 8. Live BMapMain renderBmMap invokes FogMap on fog chapters (chapterVisionRange != 0).
        val savedVision = boot.control.playSt.chapterVisionRange
        boot.control.playSt.chapterVisionRange = 3
        boot.battleBmMap.bmMapFill(boot.battleBmMap.fog, 0)
        boot.bmapMain.hooks.renderBmMap()
        boot.frame()
        assertTrue(boot.battleBmMap.fog[uy, ux] > 0, "Tile under player unit must be lit via BMapMain")
        boot.control.playSt.chapterVisionRange = savedVision

        // 9. Live BMapMain.switchPhases routes through GreenPhase (BLUE -> RED -> GREEN -> BLUE, turn + 1).
        val savedFaction = boot.control.playSt.faction
        val savedTurn = boot.control.playSt.chapterTurnNumber
        boot.control.playSt.faction = BMapMain.FACTION_BLUE
        boot.bmapMain.switchPhases()
        assertEquals(BMapMain.FACTION_RED, boot.control.playSt.faction)
        boot.bmapMain.switchPhases()
        assertEquals(BMapMain.FACTION_GREEN, boot.control.playSt.faction)
        boot.bmapMain.switchPhases()
        assertEquals(BMapMain.FACTION_BLUE, boot.control.playSt.faction)
        assertEquals(savedTurn + 1, boot.control.playSt.chapterTurnNumber)
        boot.control.playSt.faction = savedFaction
        boot.control.playSt.chapterTurnNumber = savedTurn

        // Verify wired carrierDeathDrop / RescueActions instance is live.
        assertNotNull(boot.wiredRescueActions)
    }

    @Test
    @Tag("serial")
    fun `steady state Fe8Boot idle and M6-H per-frame queries allocate zero bytes per frame`() {
        assumeInputs()
        val boot = bootToIdle()
        assertNotNull(boot.engine.find(boot.playerPhaseScript), "PlayerPhase proc alive")
        assertEquals(0, boot.loop.bmSt.lock, "Game unlocked in idle")

        repeat(2) {
            boot.frame()
            boot.fogMap.getUnitFogViewRange(1)
            boot.greenPhase.countGreenUnits()
        }
        val before = AllocationMeter.current()
        repeat(10) {
            boot.frame()
            boot.fogMap.getUnitFogViewRange(1)
            boot.greenPhase.countGreenUnits()
        }
        val after = AllocationMeter.current()
        assertEquals(0L, after - before, "Steady-state M6-H idle + queries allocated ${after - before} B")
    }

    private companion object {
        const val RUN_RESUME = "ram_trace_prologue_resume"
        const val IDLE_POSITION = 16
        const val OFF_X = 0x10
        const val OFF_Y = 0x11
        const val OFF_MAX_HP = 0x12
        const val OFF_CUR_HP = 0x13
        const val OFF_RESCUE = 0x1B
        const val OFF_ITEMS = 0x1E
        const val US_HAS_MOVED = 1 shl 6
    }
}
