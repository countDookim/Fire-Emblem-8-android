package fe8.testing

import fe8.data.WeatherType
import fe8.domain.BattleAnimMode
import fe8.domain.BattleForecastType
import fe8.domain.BattleMapState
import fe8.domain.ChapterMode
import fe8.domain.Convoy
import fe8.domain.Faction
import fe8.domain.GameSession
import fe8.domain.GameUnit
import fe8.domain.ItemStack
import fe8.domain.UnitDisplayType
import fe8.domain.UnitStateFlag
import fe8.domain.UnitStatus
import fe8.game.RomView
import fe8.game.bm.BmContainer
import fe8.game.bm.BmSt
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitTable
import fe8.game.bridge.LegacyEwramBridge
import gba.testkit.RamSymbols
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Round-trip parity and edge-case tests for [GbaStateCodec] and [LegacyEwramBridge] against both
 * synthetic fixtures and real mGBA EWRAM dumps.
 */
class GbaStateCodecRoundTripTest {
    @Test
    fun symbolAddressesMatchRamSymbols() {
        val symbols = RamSymbols.fromEnvironment()
        assertEquals(symbols["gBmSt"].address, GbaStateCodec.BMST_ADDR)
        assertEquals(symbols["gBmSt"].size, BmSt.SIZE)
        assertEquals(symbols["gPlaySt"].address, GbaStateCodec.PLAYST_ADDR)
        assertEquals(symbols["gPlaySt"].size, PlaySt.SIZE)
        assertEquals(symbols["gConvoyItemArray"].address, GbaStateCodec.CONVOY_ADDR)
        assertEquals(symbols["gConvoyItemArray"].size, BmContainer.CONVOY_BYTES)
    }

    @Test
    fun roundTripsRealPrepItemsTradeDumpsLosslessly() {
        val assets = requireAssetsDir()
        val rom = RomView.ofRom(Files.readAllBytes(assets.resolve("baserom.gba")))
        val beforePath = assets.resolve("reference/out/ram_trace_prep_items_trade/f02029.ewram.bin")
        val afterPath = assets.resolve("reference/out/ram_trace_prep_items_trade/f02105.ewram.bin")

        assertDumpRoundTrips(beforePath, rom)
        assertDumpRoundTrips(afterPath, rom)

        val before = GbaStateCodec.decodeSession(Files.readAllBytes(beforePath), rom)
        val after = GbaStateCodec.decodeSession(Files.readAllBytes(afterPath), rom)

        assertEquals(15, before.convoy.count)
        assertEquals(0, before.mapState.tradeStartSlot)

        // Verify the captured trade between unit 1 and unit 3 in domain inventory terms.
        val unit1Before = before.roster.unit(1)!!
        val unit3Before = before.roster.unit(3)!!
        val unit1After = after.roster.unit(1)!!
        val unit3After = after.roster.unit(3)!!
        val traded = unit1Before.inventory[0]
        assertEquals(ItemStack.of(0x01, 0x16), traded)
        assertEquals(unit1Before.inventory[1], unit1After.inventory[0])
        assertEquals(unit1Before.inventory[2], unit1After.inventory[1])
        assertEquals(ItemStack.EMPTY, unit1After.inventory[2])
        assertEquals(traded, unit3After.inventory[3])
        assertEquals(unit3Before.inventory[0], unit3After.inventory[0])
        assertEquals(unit3Before.inventory[1], unit3After.inventory[1])
        assertEquals(unit3Before.inventory[2], unit3After.inventory[2])
    }

    @Test
    fun roundTripsRealPrologueDumpsAndNonBlueLeaderAliasing() {
        val assets = requireAssetsDir()
        val rom = RomView.ofRom(Files.readAllBytes(assets.resolve("baserom.gba")))
        val dumps = listOf(
            "reference/out/ram_trace_prologue_clear/f02960.ewram.bin",
            "reference/out/ram_trace_prologue_end/f09444.ewram.bin",
            "reference/out/ram_trace_prologue_end/f25580.ewram.bin",
            "reference/out/ram_trace_prologue_attack/f01260.ewram.bin",
            "reference/out/ram_trace_prologue_options/f01865.ewram.bin",
        )
        for (rel in dumps) {
            assertDumpRoundTrips(assets.resolve(rel), rom)
        }

        val ch1Path = assets.resolve("reference/out/ram_trace_prologue_end/f25580.ewram.bin")
        val ch1Start = GbaStateCodec.decodeSession(Files.readAllBytes(ch1Path), rom)
        assertEquals(BattleMapState.NO_TRADE_SLOT, ch1Start.mapState.tradeStartSlot)
        val enemy = ch1Start.roster.unit(0x82)!!
        assertTrue(enemy.isValid)
        assertEquals(Faction.RED, enemy.faction)
        assertEquals(70, enemy.leaderCharId)
        assertEquals(0, enemy.supports[GameUnit.SUPPORT_SLOT_COUNT - 1])
    }

    @Test
    fun syntheticRoundTripCoversNewFieldsAliasingAndPreservation() {
        val fakeRom = buildSyntheticRom()
        val unitTable = UnitTable(fakeRom)
        unitTable.initUnits()
        val container = BmContainer()
        val playSt = PlaySt()
        val bmSt = BmSt()

        val source = GameSession()
        val blue = source.roster.unit(0x01)!!
        blue.characterId = 1
        blue.classId = 2
        blue.level = 5
        blue.exp = 42
        blue.aiFlags = 0x13
        blue.stateMask = UnitStateFlag.PREV_NOT_DEPLOYED.mask or
            UnitStateFlag.CUTSCENE_UNIT.mask or
            UnitStateFlag.PREP_SELECTED.mask or
            UnitStateFlag.BIT_27.mask
        blue.arenaLevel = 6
        blue.setPosition(4, 9)
        blue.maxHp = 22
        blue.currentHp = 18
        blue.pow = 7
        blue.skl = 10
        blue.spd = 12
        blue.def = 5
        blue.res = 3
        blue.lck = 8
        blue.conBonus = 2
        blue.movBonus = 1
        blue.rescueUnitId = 0x02
        blue.ballistaIndex = 3
        blue.inventory[0] = ItemStack.of(0x01, 20)
        blue.inventory[4] = ItemStack.of(0x6C, 3)
        blue.weaponRanks[0] = 31
        blue.weaponRanks[7] = 1
        blue.applyStatus(UnitStatus.SLEEP, 3)
        blue.torchDuration = 2
        blue.barrierDuration = 7
        blue.supports[0] = 15
        blue.supports[6] = 44
        blue.supportBits = 0x15
        blue.aiConfig = 0x2018
        blue.aiPrimary = 1
        blue.aiPrimaryPc = 2
        blue.aiSecondary = 3
        blue.aiSecondaryPc = 4
        blue.aiCounter = 5

        val red = source.roster.unit(0x82)!!
        red.characterId = 5
        red.classId = 6
        red.supports[0] = 9
        red.supports[6] = 99 // ignored for non-blue; leaderCharId owns byte 0x38
        red.leaderCharId = 70

        // Seed non-domain bytes on legacy unit struct (padding + pMapSpriteHandle).
        val blueOffset = unitTable.unitOffset(0x01)
        unitTable.bytes[blueOffset + 0x3A] = 0x5A.toByte()
        unitTable.bytes[blueOffset + 0x3B] = 0xA5.toByte()
        unitTable.bytes[blueOffset + 0x3C] = 0x11.toByte()
        unitTable.bytes[blueOffset + 0x3D] = 0x22.toByte()
        unitTable.bytes[blueOffset + 0x3E] = 0x33.toByte()
        unitTable.bytes[blueOffset + 0x3F] = 0x02.toByte()
        unitTable.bytes[blueOffset + 0x47] = 0x7E.toByte()

        source.convoy[0] = ItemStack.of(0x14, 18)
        source.convoy[99] = ItemStack.of(0x6C, 2)

        // Seed unmapped PlaySt reserved fields and low nibble of unk19.
        playSt.unk19 = 0x0A
        playSt.unk1E = 0x55
        playSt.unk2B01 = 0x3F
        playSt.unk2C2 = 0x15
        playSt.unk41x6 = 1
        playSt.configUnk443 = 0x77

        source.party.gold = 12345
        source.party.chapterIndex = 4
        source.party.activeFaction = Faction.GREEN
        source.party.chapterMode = ChapterMode.UNSET
        source.party.weather = WeatherType.RAIN
        source.party.lastUnitListPage = 0x0C
        source.party.bonusClaimFlag = true
        source.party.rankingBonusScore = 321
        source.party.extraMapHeaderValue = 777
        source.party.chapterBattlesWon = 42
        source.party.preserveDeployState = true
        source.party.options.unitDisplayType = UnitDisplayType.BURST
        source.party.options.textSpeed = 3
        source.party.options.isFirstPlaythroughOverride = true
        source.party.options.battleAnimMode = BattleAnimMode.ON_UNIQUE_BG
        source.party.options.battleForecastType = BattleForecastType.DETAIL
        source.party.options.controllerFlag = true

        // Seed unmapped BmSt fields.
        bmSt.unk03 = 0x33
        bmSt.prevVCount = 0x00A0
        bmSt.unk30 = 0x1234
        source.mapState.mainLoopEnded = true
        source.mapState.logicLockCount = 2
        source.mapState.menuTempItem = ItemStack.of(0x09, 12)
        source.mapState.pendingConvoyItem = ItemStack.of(0x6C, 3)
        source.mapState.tradeStartSlot = BattleMapState.NO_TRADE_SLOT

        LegacyEwramBridge.syncSessionToLegacy(source, unitTable, container, playSt, bmSt)

        // Verify non-domain bytes preserved.
        assertEquals(0x5A.toByte(), unitTable.bytes[blueOffset + 0x3A])
        assertEquals(0xA5.toByte(), unitTable.bytes[blueOffset + 0x3B])
        assertEquals(0x02.toByte(), unitTable.bytes[blueOffset + 0x3F])
        assertEquals(0x7E.toByte(), unitTable.bytes[blueOffset + 0x47])
        assertEquals(0xCA, playSt.unk19)
        assertEquals(0x55, playSt.unk1E)
        assertEquals(0x3F, playSt.unk2B01)
        assertEquals(0x15, playSt.unk2C2)
        assertEquals(1, playSt.unk41x6)
        assertEquals(0x77, playSt.configUnk443)
        assertEquals(0x33, bmSt.unk03)
        assertEquals(0x00A0, bmSt.prevVCount)
        assertEquals(0x1234, bmSt.unk30)

        // Verify red unit leader alias written at byte 0x38.
        val redOffset = unitTable.unitOffset(0x82)
        assertEquals(70, unitTable.bytes[redOffset + 0x38].toInt() and 0xFF)

        val decoded = GameSession()
        LegacyEwramBridge.syncSessionFromLegacy(
            unitTable,
            fakeRom,
            container,
            playSt,
            bmSt,
            decoded,
        )

        val dBlue = decoded.roster.unit(0x01)!!
        assertEquals(1, dBlue.characterId)
        assertEquals(2, dBlue.classId)
        assertEquals(5, dBlue.level)
        assertEquals(42, dBlue.exp)
        assertEquals(6, dBlue.arenaLevel)
        assertTrue(dBlue.hasState(UnitStateFlag.PREP_SELECTED))
        assertTrue(dBlue.hasState(UnitStateFlag.BIT_27))
        assertEquals(ItemStack.of(0x01, 20), dBlue.inventory[0])
        assertEquals(ItemStack.of(0x6C, 3), dBlue.inventory[4])
        assertEquals(UnitStatus.SLEEP, dBlue.status)
        assertEquals(3, dBlue.statusDuration)
        assertEquals(2, dBlue.torchDuration)
        assertEquals(7, dBlue.barrierDuration)
        assertEquals(44, dBlue.supports[6])
        assertEquals(0, dBlue.leaderCharId)

        val dRed = decoded.roster.unit(0x82)!!
        assertEquals(9, dRed.supports[0])
        assertEquals(0, dRed.supports[6])
        assertEquals(70, dRed.leaderCharId)

        assertEquals(ItemStack.of(0x14, 18), decoded.convoy[0])
        assertEquals(ItemStack.of(0x6C, 2), decoded.convoy[99])
        assertEquals(ChapterMode.UNSET, decoded.party.chapterMode)
        assertEquals(Faction.GREEN, decoded.party.activeFaction)
        assertEquals(0x0C, decoded.party.lastUnitListPage)
        assertTrue(decoded.party.bonusClaimFlag)
        assertEquals(321, decoded.party.rankingBonusScore)
        assertEquals(777, decoded.party.extraMapHeaderValue)
        assertEquals(42, decoded.party.chapterBattlesWon)
        assertTrue(decoded.party.preserveDeployState)
        assertTrue(decoded.party.options.isFirstPlaythroughOverride)
        assertTrue(decoded.party.options.controllerFlag)
        assertFalse(decoded.party.isEasyTutorialMode)
        assertEquals(ItemStack.of(0x09, 12), decoded.mapState.menuTempItem)
        assertEquals(ItemStack.of(0x6C, 3), decoded.mapState.pendingConvoyItem)
        assertEquals(BattleMapState.NO_TRADE_SLOT, decoded.mapState.tradeStartSlot)

        // Verify preserveNonDomainBytes = false clears padding/sprite handle.
        LegacyEwramBridge.syncUnitToLegacy(dBlue, unitTable, preserveNonDomainBytes = false)
        assertEquals(0.toByte(), unitTable.bytes[blueOffset + 0x3A])
        assertEquals(0.toByte(), unitTable.bytes[blueOffset + 0x3F])
        assertEquals(0.toByte(), unitTable.bytes[blueOffset + 0x47])

        // Verify valid -> invalid transition clears pCharacterData in legacy RAM.
        dRed.removeFromPlay()
        assertFalse(dRed.isValid)
        LegacyEwramBridge.syncUnitToLegacy(dRed, unitTable, preserveNonDomainBytes = true)
        assertFalse(unitTable.isValid(0x82))
        assertEquals(0, unitTable.characterPointer(0x82))
    }

    @Test
    fun pointerHelpersRejectOutOfRangeIds() {
        assertEquals(0, LegacyEwramBridge.characterDataPointer(0))
        assertEquals(0, LegacyEwramBridge.classDataPointer(0))
        assertThrows(IllegalArgumentException::class.java) {
            LegacyEwramBridge.characterDataPointer(LegacyEwramBridge.CHARACTER_COUNT + 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LegacyEwramBridge.classDataPointer(LegacyEwramBridge.CLASS_COUNT + 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LegacyEwramBridge.encodeItem16(ItemStack.of(0x100, 1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LegacyEwramBridge.encodeItem16(ItemStack.of(1, 0x100))
        }
    }

    @Test
    fun rejectsMismatchedUnitIdsAndNormalizesSignedDecodeUnitId() {
        val fakeRom = buildSyntheticRom()
        val unitTable = UnitTable(fakeRom)
        unitTable.initUnits()
        val blue = GameUnit(0x01, Faction.BLUE).apply {
            characterId = 1
            classId = 2
        }
        val red = GameUnit(0x82, Faction.RED).apply {
            characterId = 5
            classId = 6
            leaderCharId = 70
        }

        // Mismatched unitId rejected symmetrically (same-faction and cross-faction).
        assertThrows(IllegalArgumentException::class.java) {
            LegacyEwramBridge.syncUnitToLegacy(blue, unitTable, unitId = 0x02)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LegacyEwramBridge.syncUnitToLegacy(blue, unitTable, unitId = 0x82)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LegacyEwramBridge.syncUnitFromLegacy(unitTable, fakeRom, 0x82, blue)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LegacyEwramBridge.syncUnitFromLegacy(unitTable, fakeRom, 0x02, blue)
        }

        // Signed s8 unitId (-126 == 0x82.toByte()) decodes to canonical unsigned 0x82.
        val ewram = ByteArray(GbaStateCodec.EWRAM_SIZE)
        GbaStateCodec.encodeUnit(red, ewram)
        val decodedNew = GbaStateCodec.decodeUnit(ewram, -126, fakeRom)
        assertEquals(0x82, decodedNew.unitId)
        assertEquals(Faction.RED, decodedNew.faction)
        assertEquals(70, decodedNew.leaderCharId)

        val target = GameUnit(0x82, Faction.RED)
        val decodedInto = GbaStateCodec.decodeUnit(ewram, -126, fakeRom, target)
        assertEquals(0x82, decodedInto.unitId)
        assertEquals(70, decodedInto.leaderCharId)
    }

    @Test
    fun syncConvoyAndSessionManageOverflowItemWithoutStaleState() {
        val fakeRom = buildSyntheticRom()
        val unitTable = UnitTable(fakeRom)
        unitTable.initUnits()
        val container = BmContainer()
        val playSt = PlaySt()
        val bmSt = BmSt()

        // Pre-existing stale overflowItem is cleared by syncConvoyFromLegacy.
        val convoy = Convoy()
        convoy.overflowItem = ItemStack.of(0x6C, 3)
        LegacyEwramBridge.syncConvoyFromLegacy(container, convoy)
        assertEquals(ItemStack.EMPTY, convoy.overflowItem)

        // syncSessionFromLegacy mirrors bmSt.itemUnk2E into session.convoy.overflowItem.
        val session = GameSession()
        val pending = ItemStack.of(0x14, 9)
        bmSt.itemUnk2E = LegacyEwramBridge.encodeItem16(pending)
        LegacyEwramBridge.syncSessionFromLegacy(
            unitTable,
            fakeRom,
            container,
            playSt,
            bmSt,
            session,
        )
        assertEquals(pending, session.mapState.pendingConvoyItem)
        assertEquals(pending, session.convoy.overflowItem)

        // Clearing bmSt.itemUnk2E clears both pendingConvoyItem and convoy.overflowItem.
        bmSt.itemUnk2E = 0
        LegacyEwramBridge.syncSessionFromLegacy(
            unitTable,
            fakeRom,
            container,
            playSt,
            bmSt,
            session,
        )
        assertEquals(ItemStack.EMPTY, session.mapState.pendingConvoyItem)
        assertEquals(ItemStack.EMPTY, session.convoy.overflowItem)

        // GbaStateCodec.decodeSession mirrors bmSt.itemUnk2E into convoy.overflowItem too.
        val ewram = ByteArray(GbaStateCodec.EWRAM_SIZE)
        bmSt.itemUnk2E = LegacyEwramBridge.encodeItem16(pending)
        bmSt.encode(ewram, GbaStateCodec.BMST_OFFSET)
        val decoded = GbaStateCodec.decodeSession(ewram, fakeRom)
        assertEquals(pending, decoded.convoy.overflowItem)
    }

    private fun assertDumpRoundTrips(dumpPath: Path, rom: RomView) {
        val original = Files.readAllBytes(dumpPath)
        val roundTripped = original.copyOf()
        val session = GbaStateCodec.decodeSession(original, rom)
        GbaStateCodec.encodeSession(session, roundTripped)

        assertArrayEquals(
            original.copyOfRange(
                GbaStateCodec.UNIT_ARRAY_OFFSET,
                GbaStateCodec.UNIT_ARRAY_OFFSET + UnitTable.TOTAL_SIZE,
            ),
            roundTripped.copyOfRange(
                GbaStateCodec.UNIT_ARRAY_OFFSET,
                GbaStateCodec.UNIT_ARRAY_OFFSET + UnitTable.TOTAL_SIZE,
            ),
            "Unit array bytes diverged for ${dumpPath.fileName}",
        )
        assertArrayEquals(
            original.copyOfRange(
                GbaStateCodec.CONVOY_OFFSET,
                GbaStateCodec.CONVOY_OFFSET + BmContainer.CONVOY_BYTES,
            ),
            roundTripped.copyOfRange(
                GbaStateCodec.CONVOY_OFFSET,
                GbaStateCodec.CONVOY_OFFSET + BmContainer.CONVOY_BYTES,
            ),
            "Convoy bytes diverged for ${dumpPath.fileName}",
        )
        assertArrayEquals(
            original.copyOfRange(
                GbaStateCodec.PLAYST_OFFSET,
                GbaStateCodec.PLAYST_OFFSET + PlaySt.SIZE,
            ),
            roundTripped.copyOfRange(
                GbaStateCodec.PLAYST_OFFSET,
                GbaStateCodec.PLAYST_OFFSET + PlaySt.SIZE,
            ),
            "PlaySt bytes diverged for ${dumpPath.fileName}",
        )
        assertArrayEquals(
            original.copyOfRange(
                GbaStateCodec.BMST_OFFSET,
                GbaStateCodec.BMST_OFFSET + BmSt.SIZE,
            ),
            roundTripped.copyOfRange(
                GbaStateCodec.BMST_OFFSET,
                GbaStateCodec.BMST_OFFSET + BmSt.SIZE,
            ),
            "BmSt bytes diverged for ${dumpPath.fileName}",
        )
        // Also verify every gameplay byte of valid units round-trips into a freshly zeroed buffer.
        val zeroed = ByteArray(GbaStateCodec.EWRAM_SIZE)
        GbaStateCodec.encodeRoster(session.roster, zeroed, preserveNonDomainBytes = false)
        for (slot in 0 until UnitTable.BLUE_COUNT + UnitTable.RED_COUNT +
            UnitTable.GREEN_COUNT + UnitTable.PURPLE_COUNT
        ) {
            val base = GbaStateCodec.UNIT_ARRAY_OFFSET + slot * UnitTable.UNIT_SIZE
            val hasCharacter = original[base] != 0.toByte() ||
                original[base + 1] != 0.toByte() ||
                original[base + 2] != 0.toByte() ||
                original[base + 3] != 0.toByte()
            if (!hasCharacter) {
                assertEquals(0.toByte(), zeroed[base])
                assertEquals(0.toByte(), zeroed[base + 1])
                assertEquals(0.toByte(), zeroed[base + 2])
                assertEquals(0.toByte(), zeroed[base + 3])
                continue
            }
            for (b in 0 until UnitTable.UNIT_SIZE) {
                if (b in 0x3A..0x3F || b == 0x47) continue
                assertEquals(
                    original[base + b],
                    zeroed[base + b],
                    "Domain byte 0x${b.toString(16)} diverged for slot $slot in " +
                        "${dumpPath.fileName}",
                )
            }
        }
    }

    private fun buildSyntheticRom(): RomView {
        val bytes = ByteArray(0x01000000)
        val charBase = LegacyEwramBridge.CHARACTER_DATA_ADDR - 0x08000000
        for (id in 1..10) {
            bytes[charBase + (id - 1) * LegacyEwramBridge.CHARACTER_ENTRY_SIZE + 4] = id.toByte()
        }
        val classBase = LegacyEwramBridge.CLASS_DATA_ADDR - 0x08000000
        for (id in 1..10) {
            bytes[classBase + (id - 1) * LegacyEwramBridge.CLASS_ENTRY_SIZE + 4] = id.toByte()
        }
        return RomView.ofRom(bytes)
    }

    private fun requireAssetsDir(): Path {
        val env = System.getenv("FE8_ASSETS")
        val path = if (!env.isNullOrBlank()) Path.of(env) else Path.of(".assets")
        assumeTrue(Files.isRegularFile(path.resolve("baserom.gba")), "FE8_ASSETS not available")
        return path
    }
}
