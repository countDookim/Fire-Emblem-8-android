package fe8.domain

import fe8.data.WeatherType
import gba.testkit.AllocationMeter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DomainModelsTest {
    @Test
    fun `faction lookup covers all vanilla ranges and rejects gaps`() {
        assertEquals(62, Faction.BLUE.capacity)
        assertEquals(20, Faction.GREEN.capacity)
        assertEquals(50, Faction.RED.capacity)
        assertEquals(5, Faction.PURPLE.capacity)
        assertEquals(137, UnitRoster.TOTAL_CAPACITY)

        assertEquals(Faction.BLUE, Faction.fromUnitId(0x01))
        assertEquals(Faction.BLUE, Faction.fromUnitId(0x3E))
        assertNull(Faction.fromUnitId(0x3F))
        assertEquals(Faction.GREEN, Faction.fromUnitId(0x41))
        assertEquals(Faction.GREEN, Faction.fromUnitId(0x54))
        assertNull(Faction.fromUnitId(0x55))
        assertEquals(Faction.RED, Faction.fromUnitId(0x81))
        assertEquals(Faction.RED, Faction.fromUnitId(0xB2))
        assertNull(Faction.fromUnitId(0xB3))
        assertEquals(Faction.PURPLE, Faction.fromUnitId(0xC1))
        assertEquals(Faction.PURPLE, Faction.fromUnitId(0xC5))
        assertNull(Faction.fromUnitId(0xC6))
        assertNull(Faction.fromUnitId(0x00))

        assertEquals(0x81, Faction.RED.unitIdForSlot(0))
        assertEquals(0xB2, Faction.RED.unitIdForSlot(49))
        assertThrows(IllegalArgumentException::class.java) { Faction.PURPLE.unitIdForSlot(5) }
    }

    @Test
    fun `item stack packs modded ids and uses cleanly`() {
        assertTrue(ItemStack.EMPTY.isEmpty)
        assertEquals(0, ItemStack.EMPTY.itemId)
        assertEquals(0, ItemStack.EMPTY.uses)
        assertEquals(ItemStack.EMPTY, ItemStack.of(0, 12))

        val modded = ItemStack.of(itemId = 420, uses = 350)
        assertTrue(modded.isNotEmpty)
        assertEquals(420, modded.itemId)
        assertEquals(350, modded.uses)

        val repaired = modded.withUses(500)
        assertEquals(420, repaired.itemId)
        assertEquals(500, repaired.uses)

        assertEquals(349, modded.decrementUses().uses)
        assertEquals(ItemStack.EMPTY, ItemStack.of(1, 1).decrementUses())
        assertEquals(ItemStack.EMPTY, ItemStack.of(1, 0).decrementUses())
        assertEquals(ItemStack.of(1, 0), ItemStack.of(1, 0).decrementUses(unbreakable = true))
        assertEquals(modded, modded.decrementUses(unbreakable = true))
        assertEquals(ItemStack.EMPTY, ItemStack.EMPTY.decrementUses(unbreakable = true))
        assertEquals(ItemStack.EMPTY, ItemStack.EMPTY.withUses(9))

        assertThrows(IllegalArgumentException::class.java) { ItemStack.of(-1, 1) }
        assertThrows(IllegalArgumentException::class.java) { ItemStack.of(1, 0x10000) }
    }

    @Test
    fun `inventory add swap remove and compact preserve order`() {
        val inv = Inventory()
        assertTrue(inv.isEmpty)
        assertEquals(-1, inv.add(ItemStack.EMPTY))

        val a = ItemStack.of(1, 46)
        val b = ItemStack.of(2, 30)
        val c = ItemStack.of(3, 20)
        val d = ItemStack.of(4, 15)
        val e = ItemStack.of(108, 3)

        assertEquals(0, inv.add(a))
        assertEquals(1, inv.add(b))
        assertEquals(2, inv.add(c))
        assertEquals(3, inv.add(d))
        assertEquals(4, inv.add(e))
        assertTrue(inv.isFull)
        assertEquals(-1, inv.add(ItemStack.of(99, 1)))

        inv.swap(0, 2)
        assertEquals(c, inv[0])
        assertEquals(a, inv[2])

        assertTrue(inv.hasItem(108))
        assertEquals(4, inv.indexOfItem(108))
        assertEquals(-1, inv.indexOfItem(0))

        val removed = inv.removeAt(1)
        assertEquals(b, removed)
        assertEquals(4, inv.count)
        assertEquals(c, inv[0])
        assertEquals(a, inv[1])
        assertEquals(d, inv[2])
        assertEquals(e, inv[3])
        assertEquals(ItemStack.EMPTY, inv[4])

        inv[1] = ItemStack.EMPTY
        inv.compact()
        assertEquals(3, inv.count)
        assertEquals(c, inv[0])
        assertEquals(d, inv[1])
        assertEquals(e, inv[2])
    }

    @Test
    fun `convoy handles overflow compaction and chapter access rules`() {
        val convoy = Convoy()
        for (i in 0 until Convoy.DEFAULT_CAPACITY) {
            assertEquals(i, convoy.add(ItemStack.of(i + 1, 10)))
        }
        assertTrue(convoy.isFull)
        assertEquals(ItemStack.EMPTY, convoy.overflowItem)

        val extra = ItemStack.of(200, 5)
        assertEquals(-1, convoy.add(extra))
        assertEquals(extra, convoy.overflowItem)

        assertEquals(ItemStack.of(2, 10), convoy.removeAt(1))
        assertEquals(99, convoy.count)
        assertEquals(ItemStack.of(1, 10), convoy[0])
        assertEquals(ItemStack.of(3, 10), convoy[1])
        assertEquals(0, convoy.indexOfItem(1))

        assertEquals(99, convoy.add(extra))
        assertEquals(ItemStack.EMPTY, convoy.overflowItem)

        assertFalse(Convoy.hasAccess(Convoy.CHAPTER_PROLOGUE))
        assertFalse(Convoy.hasAccess(Convoy.CHAPTER_1))
        assertTrue(Convoy.hasAccess(0x02))
        assertFalse(Convoy.hasAccess(Convoy.CHAPTER_5X))
        assertFalse(Convoy.hasAccess(Convoy.CHAPTER_CASTLE_FRELIA))

        assertFalse(Convoy.hasAccess(0x02, isOnWorldMap = true, nextUnclearedChapter = 0x00))
        assertFalse(Convoy.hasAccess(0x02, isOnWorldMap = true, nextUnclearedChapter = 0x01))
        assertFalse(Convoy.hasAccess(0x02, isOnWorldMap = true, nextUnclearedChapter = 0x38))
        assertTrue(Convoy.hasAccess(0x00, isOnWorldMap = true, nextUnclearedChapter = 0x02))
        assertTrue(Convoy.hasAccess(0x00, isOnWorldMap = true, nextUnclearedChapter = 0x05))
    }

    @Test
    fun `game unit enforces hp status fog and kill rules`() {
        val blue = GameUnit(unitId = 0x01, faction = Faction.BLUE)
        blue.characterId = 1
        blue.classId = 2
        blue.maxHp = 20
        blue.setHp(25)
        assertEquals(20, blue.currentHp)
        blue.setHp(25, effectiveMaxHp = 25)
        assertEquals(25, blue.currentHp)
        blue.addHp(3, effectiveMaxHp = 25)
        assertEquals(25, blue.currentHp)
        blue.addHp(-30, effectiveMaxHp = 25)
        assertEquals(0, blue.currentHp)
        blue.addHp(12)
        assertEquals(12, blue.currentHp)

        blue.addState(UnitStateFlag.PREV_NOT_DEPLOYED)
        blue.addState(UnitStateFlag.CUTSCENE_UNIT)
        blue.addState(UnitStateFlag.PREP_SELECTED)
        blue.addState(UnitStateFlag.PREV_AWAY)
        blue.addState(UnitStateFlag.BIT_20)
        blue.addState(UnitStateFlag.BIT_23)
        blue.addState(UnitStateFlag.BIT_27)
        blue.arenaLevel = 5
        assertEquals(5, blue.arenaLevel)
        assertTrue(blue.hasState(UnitStateFlag.PREV_NOT_DEPLOYED))
        assertTrue(blue.hasState(UnitStateFlag.CUTSCENE_UNIT))
        assertTrue(blue.hasState(UnitStateFlag.PREP_SELECTED))
        assertTrue(blue.hasState(UnitStateFlag.PREV_AWAY))
        assertTrue(blue.hasState(UnitStateFlag.BIT_20))
        assertTrue(blue.hasState(UnitStateFlag.BIT_23))
        assertTrue(blue.hasState(UnitStateFlag.BIT_27))
        blue.arenaLevel = 0
        assertEquals(0, blue.arenaLevel)
        assertTrue(blue.hasState(UnitStateFlag.PREP_SELECTED))
        assertThrows(IllegalArgumentException::class.java) { blue.arenaLevel = 8 }
        assertThrows(IllegalArgumentException::class.java) { blue.arenaLevel = -1 }

        blue.applyStatus(UnitStatus.POISON)
        assertEquals(UnitStatus.POISON, blue.status)
        assertEquals(UnitStatus.DEFAULT_DURATION, blue.statusDuration)
        blue.applyStatus(UnitStatus.NONE)
        assertEquals(UnitStatus.NONE, blue.status)
        assertEquals(0, blue.statusDuration)
        blue.applyStatus(UnitStatus.SLEEP, 3)
        assertEquals(3, blue.statusDuration)

        blue.torchDuration = 2
        assertEquals(5, blue.fogViewRange(chapterVisionRange = 3, isThief = false))
        assertEquals(10, blue.fogViewRange(chapterVisionRange = 3, isThief = true))

        blue.addState(UnitStateFlag.NOT_DEPLOYED)
        assertFalse(blue.isAvailable)
        blue.removeState(UnitStateFlag.NOT_DEPLOYED)
        assertTrue(blue.isAvailable)

        blue.leaderCharId = 9
        blue.weaponRanks[0] = 31
        blue.supports[2] = 81
        blue.inventory.add(ItemStack.of(1, 46))

        val dest = GameUnit(unitId = 0x02, faction = Faction.BLUE)
        dest.copyFrom(blue)
        assertEquals(0x02, dest.unitId)
        assertEquals(Faction.BLUE, dest.faction)
        assertEquals(1, dest.characterId)
        assertEquals(9, dest.leaderCharId)
        assertEquals(31, dest.weaponRanks[0])
        assertEquals(81, dest.supports[2])
        assertEquals(ItemStack.of(1, 46), dest.inventory[0])

        blue.removeFromPlay(isPhantom = false)
        assertTrue(blue.isValid)
        assertTrue(blue.isDead)
        assertTrue(blue.isHidden)

        dest.removeFromPlay(isPhantom = true)
        assertFalse(dest.isValid)
        assertEquals(0x02, dest.unitId)

        val red = GameUnit(unitId = 0x81, faction = Faction.RED)
        red.characterId = 0x66
        red.removeFromPlay()
        assertFalse(red.isValid)
        assertEquals(0x81, red.unitId)
    }

    @Test
    fun `unit roster manages allocation counts queries and temp cleanup`() {
        val roster = UnitRoster()
        assertNull(roster.unit(0x00))
        assertNull(roster.unit(0x3F))
        assertNull(roster.unit(0x55))
        assertNotNull(roster.unit(0x01))
        assertNotNull(roster.unit(0xC5))

        val eirika = checkNotNull(roster.allocate(Faction.BLUE))
        eirika.characterId = 1
        eirika.classId = 2
        val phantom = checkNotNull(roster.allocate(Faction.BLUE))
        phantom.characterId = 200
        phantom.classId = 0x51
        val merlinus = checkNotNull(roster.allocate(Faction.BLUE))
        merlinus.characterId = 100
        merlinus.classId = 0x52
        merlinus.addState(UnitStateFlag.NOT_DEPLOYED)

        val ally = checkNotNull(roster.allocate(Faction.GREEN))
        ally.characterId = 50
        val enemy = checkNotNull(roster.allocate(Faction.RED))
        enemy.characterId = 102

        assertEquals(2, roster.countAvailableBlueUnits())
        assertEquals(1, roster.countLiving(Faction.GREEN))
        assertEquals(1, roster.countLiving(Faction.RED))
        assertTrue(roster.areAnyEnemiesAlive())
        assertSame(eirika, roster.findByCharacterId(1))
        assertSame(enemy, roster.findByCharacterId(102, Faction.RED))
        assertNull(roster.findByCharacterId(102, Faction.BLUE))
        assertSame(merlinus, roster.findSupplyUnit { it.characterId == 100 })

        var seen = 0
        roster.forEachValid { seen++ }
        assertEquals(5, seen)

        roster.clearTemporaryUnits { it.classId == 0x51 }
        assertTrue(eirika.isValid && eirika.isHidden)
        assertFalse(phantom.isValid)
        assertTrue(merlinus.isValid && merlinus.isHidden)
        assertEquals(0, roster.countLiving(Faction.GREEN))
        assertEquals(0, roster.countLiving(Faction.RED))
        assertFalse(roster.areAnyEnemiesAlive())
    }

    @Test
    fun `party battle map and game session state helpers behave cleanly`() {
        val session = GameSession()
        session.party.setGoldClamped(999_990)
        session.party.addGold(500)
        assertEquals(PartyState.MAX_GOLD, session.party.gold)
        session.party.addGold(Int.MAX_VALUE)
        assertEquals(PartyState.MAX_GOLD, session.party.gold)
        session.party.addGold(-1_500_000)
        assertEquals(0, session.party.gold)

        assertEquals(ChapterMode.UNSET, ChapterMode.fromId(0))
        assertEquals(ChapterMode.COMMON, ChapterMode.fromId(1))
        assertEquals(ChapterMode.EIRIKA, ChapterMode.fromId(2))
        assertEquals(ChapterMode.EPHRAIM, ChapterMode.fromId(3))

        assertTrue(session.party.isEasyTutorialMode)
        session.party.options.controllerFlag = true
        assertFalse(session.party.isEasyTutorialMode)
        session.party.options.controllerFlag = false

        session.party.weather = WeatherType.RAIN
        session.party.chapterMode = ChapterMode.EIRIKA
        session.party.addFlag(PlayStateFlag.HARD)
        assertFalse(session.party.isEasyTutorialMode)
        session.party.options.battleAnimMode = BattleAnimMode.SOLO
        session.party.options.isFirstPlaythroughOverride = true
        session.party.bonusClaimFlag = true
        session.party.rankingBonusScore = 123
        session.party.extraMapHeaderValue = 456
        session.party.chapterBattlesWon = 7
        session.party.preserveDeployState = true
        assertTrue(session.party.isHardMode)

        val partyCopy = PartyState()
        partyCopy.copyFrom(session.party)
        assertEquals(WeatherType.RAIN, partyCopy.weather)
        assertEquals(ChapterMode.EIRIKA, partyCopy.chapterMode)
        assertEquals(BattleAnimMode.SOLO, partyCopy.options.battleAnimMode)
        assertTrue(partyCopy.options.isFirstPlaythroughOverride)
        assertTrue(partyCopy.bonusClaimFlag)
        assertEquals(123, partyCopy.rankingBonusScore)
        assertEquals(456, partyCopy.extraMapHeaderValue)
        assertEquals(7, partyCopy.chapterBattlesWon)
        assertTrue(partyCopy.preserveDeployState)

        partyCopy.clear()
        assertFalse(partyCopy.options.isFirstPlaythroughOverride)
        assertFalse(partyCopy.bonusClaimFlag)
        assertEquals(0, partyCopy.rankingBonusScore)
        assertEquals(0, partyCopy.extraMapHeaderValue)
        assertEquals(0, partyCopy.chapterBattlesWon)
        assertFalse(partyCopy.preserveDeployState)

        assertEquals(0, session.mapState.tradeStartSlot)
        session.mapState.lockGame()
        session.mapState.suspendGfx()
        session.mapState.markActionTaken(TakenActionFlag.TRADE)
        session.mapState.setCursorPosition(7, 4)
        session.mapState.tradeStartSlot = 2
        session.mapState.clearForChapterStart()
        assertTrue(session.mapState.isLocked)
        assertFalse(session.mapState.isGfxSuspended)
        assertFalse(session.mapState.hasTakenAction(TakenActionFlag.TRADE))
        assertEquals(0, session.mapState.cursorX)
        assertEquals(0, session.mapState.tradeStartSlot)

        val unit = checkNotNull(session.roster.allocate(Faction.BLUE))
        unit.characterId = 1
        unit.setPosition(3, 8)
        session.beginActiveUnit(unit)
        assertSame(unit, session.activeUnit())
        assertEquals(3, session.activeMoveOriginX)
        assertEquals(8, session.activeMoveOriginY)

        session.reset()
        assertNull(session.activeUnit())
        assertFalse(unit.isValid)
        assertFalse(session.mapState.isLocked)
        assertEquals(0, session.party.gold)
        assertEquals(ChapterMode.COMMON, session.party.chapterMode)
    }

    @Test
    fun `steady domain mutations and queries allocate zero bytes`() {
        val session = GameSession()
        val u1 = checkNotNull(session.roster.allocate(Faction.BLUE))
        u1.characterId = 1
        u1.maxHp = 30
        u1.currentHp = 20
        u1.inventory.add(ItemStack.of(1, 46))
        u1.inventory.add(ItemStack.of(2, 30))

        val u2 = checkNotNull(session.roster.allocate(Faction.RED))
        u2.characterId = 102
        u2.maxHp = 25
        u2.currentHp = 25

        val item = ItemStack.of(108, 3)
        var sink = 0
        val allocated = AllocationMeter.measureMin(warmup = 500, iterations = 1000) {
            val a = session.roster.unit(0x01)!!
            a.inventory.swap(0, 1)
            a.inventory.add(item)
            val removed = a.inventory.removeAt(2)
            val slot = session.convoy.add(removed)
            val back = session.convoy.removeAt(slot)
            a.addHp(-1)
            a.addHp(1)
            a.applyStatus(UnitStatus.POISON)
            a.applyStatus(UnitStatus.NONE)
            a.setPosition(4, 5)
            session.party.addGold(10)
            session.party.addGold(-10)
            session.mapState.markActionTaken(TakenActionFlag.TRADE)
            session.mapState.clearTakenActions()
            var count = 0
            session.roster.forEachValid { count += it.currentHp }
            sink += count + session.roster.countAvailableBlueUnits() +
                session.roster.countLiving(Faction.RED) + back.itemId
        }
        assertTrue(sink > 0)
        assertEquals(0L, allocated, "Expected 0 B allocated during steady domain mutations")
    }
}
