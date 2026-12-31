package fe8.game.bridge

import fe8.data.WeaponType
import fe8.data.WeatherType
import fe8.domain.BattleAnimMode
import fe8.domain.BattleForecastType
import fe8.domain.BattleMapState
import fe8.domain.ChapterMode
import fe8.domain.Convoy
import fe8.domain.Faction
import fe8.domain.GameOptions
import fe8.domain.GameSession
import fe8.domain.GameUnit
import fe8.domain.Inventory
import fe8.domain.ItemStack
import fe8.domain.PartyState
import fe8.domain.UnitDisplayType
import fe8.domain.UnitRoster
import fe8.domain.UnitStatus
import fe8.game.RomView
import fe8.game.bm.BmContainer
import fe8.game.bm.BmSt
import fe8.game.bm.PlaySt
import fe8.game.bm.StructCodec
import fe8.game.bm.UnitTable

/**
 * Temporary Strangler-Fig bridge synchronizing modern `fe8.domain.*` state models with the legacy
 * `fe8.game.bm.*` EWRAM-backed structs ([UnitTable], [BmContainer], [PlaySt], [BmSt]).
 *
 * All sync methods mutate target objects in place with **0 B** heap allocations. Non-domain
 * reserved/padding bytes and runtime render handles (such as `pMapSpriteHandle` on `struct Unit`
 * and `unk*` fields on [PlaySt] / [BmSt]) are preserved when writing back into existing legacy
 * instances or buffers.
 *
 * Scheduled for removal in `MIG-5` once legacy `fe8.game.*` callers are fully retired.
 *
 * Spec: `include/bmunit.h`, `include/types.h`, `include/bmcontainer.h`, `src/bmunit.c`.
 */
public object LegacyEwramBridge {
    /** ROM address of `gCharacterData` (`struct CharacterData[]`). */
    public const val CHARACTER_DATA_ADDR: Int = 0x08803D64

    /** Byte size of one `struct CharacterData` entry. */
    public const val CHARACTER_ENTRY_SIZE: Int = 0x34

    /** Number of vanilla character table entries (`1..256`). */
    public const val CHARACTER_COUNT: Int = 256

    /** ROM address of `gClassData` (`struct ClassData[]`). */
    public const val CLASS_DATA_ADDR: Int = 0x08807164

    /** Byte size of one `struct ClassData` entry. */
    public const val CLASS_ENTRY_SIZE: Int = 0x54

    /** Number of vanilla class table entries (`1..127`). */
    public const val CLASS_COUNT: Int = 127

    private const val OFF_CHARACTER = 0x00
    private const val OFF_CLASS = 0x04
    private const val OFF_LEVEL = 0x08
    private const val OFF_EXP = 0x09
    private const val OFF_AI_FLAGS = 0x0A
    private const val OFF_INDEX = 0x0B
    private const val OFF_STATE = 0x0C
    private const val OFF_X = 0x10
    private const val OFF_Y = 0x11
    private const val OFF_MAX_HP = 0x12
    private const val OFF_CUR_HP = 0x13
    private const val OFF_POW = 0x14
    private const val OFF_SKL = 0x15
    private const val OFF_SPD = 0x16
    private const val OFF_DEF = 0x17
    private const val OFF_RES = 0x18
    private const val OFF_LCK = 0x19
    private const val OFF_CON_BONUS = 0x1A
    private const val OFF_RESCUE = 0x1B
    private const val OFF_BALLISTA = 0x1C
    private const val OFF_MOV_BONUS = 0x1D
    private const val OFF_ITEMS = 0x1E
    private const val OFF_RANKS = 0x28
    private const val OFF_STATUS = 0x30
    private const val OFF_TORCH_BARRIER = 0x31
    private const val OFF_SUPPORTS = 0x32
    private const val OFF_LEADER = 0x38
    private const val OFF_SUPPORT_BITS = 0x39
    private const val OFF_PAD_3A = 0x3A
    private const val OFF_PAD_3B = 0x3B
    private const val OFF_MAP_SPRITE_HANDLE = 0x3C
    private const val OFF_AI_CONFIG = 0x40
    private const val OFF_AI_1 = 0x42
    private const val OFF_AI_A_PC = 0x43
    private const val OFF_AI_2 = 0x44
    private const val OFF_AI_B_PC = 0x45
    private const val OFF_AI_COUNTER = 0x46
    private const val OFF_PAD_47 = 0x47

    private const val OFF_DATA_ENTRY_ID = 0x04
    private const val SHARED_SUPPORT_SLOTS = 6

    /**
     * Resolves a ROM `CharacterData` or `ClassData` pointer into its 1-based numeric ID
     * (`pData->number`), or `0` when [pointer] is `0`.
     */
    public fun resolveDefinitionId(rom: RomView, pointer: Int): Int =
        if (pointer == 0) 0 else rom.u8(pointer + OFF_DATA_ENTRY_ID)

    /**
     * Computes the vanilla ROM pointer for character definition [characterId] (`0` → `0`).
     */
    public fun characterDataPointer(characterId: Int): Int {
        if (characterId == 0) return 0
        require(characterId in 1..CHARACTER_COUNT) {
            "Character ID out of vanilla range: $characterId (1..$CHARACTER_COUNT)"
        }
        return CHARACTER_DATA_ADDR + (characterId - 1) * CHARACTER_ENTRY_SIZE
    }

    /**
     * Computes the vanilla ROM pointer for class definition [classId] (`0` → `0`).
     */
    public fun classDataPointer(classId: Int): Int {
        if (classId == 0) return 0
        require(classId in 1..CLASS_COUNT) {
            "Class ID out of vanilla range: $classId (1..$CLASS_COUNT)"
        }
        return CLASS_DATA_ADDR + (classId - 1) * CLASS_ENTRY_SIZE
    }

    /**
     * Decodes a packed vanilla 16-bit item word (`(uses shl 8) or itemId`) into an [ItemStack].
     */
    public fun decodeItem16(raw: Int): ItemStack {
        val id = raw and 0xFF
        val uses = (raw ushr 8) and 0xFF
        return ItemStack.of(id, uses)
    }

    /**
     * Encodes an [ItemStack] into a packed vanilla 16-bit item word (`(uses shl 8) or itemId`).
     *
     * Rejects modded [ItemStack] values whose `itemId` or `uses` exceed `0xFF` so the temporary
     * vanilla bridge fails fast instead of silently truncating or aliasing items.
     */
    public fun encodeItem16(item: ItemStack): Int {
        if (item.isEmpty) return 0
        require(item.itemId <= 0xFF) {
            "Item ID out of vanilla range: ${item.itemId} (0..255)"
        }
        require(item.uses <= 0xFF) {
            "Item uses out of vanilla range: ${item.uses} (0..255)"
        }
        return (item.uses shl 8) or item.itemId
    }

    /**
     * Copies one 0x48-byte `struct Unit` from [src] at [offset] into [target].
     *
     * For non-blue units, byte `0x38` (`supports[6]`) is mapped into [GameUnit.leaderCharId] and
     * `target.supports[6]` is set to `0` so the domain model avoids leader aliasing.
     */
    public fun syncUnitFromBytes(
        src: ByteArray,
        offset: Int,
        rom: RomView,
        target: GameUnit,
    ) {
        val charPtr = StructCodec.u32(src, offset + OFF_CHARACTER)
        if (charPtr == 0) {
            target.clear()
            return
        }
        target.characterId = resolveDefinitionId(rom, charPtr)
        target.classId = resolveDefinitionId(rom, StructCodec.u32(src, offset + OFF_CLASS))
        target.level = StructCodec.s8(src, offset + OFF_LEVEL)
        target.exp = StructCodec.u8(src, offset + OFF_EXP)
        target.aiFlags = StructCodec.u8(src, offset + OFF_AI_FLAGS)
        target.stateMask = StructCodec.u32(src, offset + OFF_STATE)
        target.x = StructCodec.s8(src, offset + OFF_X)
        target.y = StructCodec.s8(src, offset + OFF_Y)
        target.maxHp = StructCodec.s8(src, offset + OFF_MAX_HP)
        target.currentHp = StructCodec.s8(src, offset + OFF_CUR_HP)
        target.pow = StructCodec.s8(src, offset + OFF_POW)
        target.skl = StructCodec.s8(src, offset + OFF_SKL)
        target.spd = StructCodec.s8(src, offset + OFF_SPD)
        target.def = StructCodec.s8(src, offset + OFF_DEF)
        target.res = StructCodec.s8(src, offset + OFF_RES)
        target.lck = StructCodec.s8(src, offset + OFF_LCK)
        target.conBonus = StructCodec.s8(src, offset + OFF_CON_BONUS)
        target.rescueUnitId = StructCodec.u8(src, offset + OFF_RESCUE)
        target.ballistaIndex = StructCodec.u8(src, offset + OFF_BALLISTA)
        target.movBonus = StructCodec.s8(src, offset + OFF_MOV_BONUS)

        val inv = target.inventory
        val itemCount = minOf(Inventory.DEFAULT_CAPACITY, inv.capacity)
        for (i in 0 until itemCount) {
            inv[i] = decodeItem16(StructCodec.u16(src, offset + OFF_ITEMS + 2 * i))
        }
        for (i in itemCount until inv.capacity) {
            inv[i] = ItemStack.EMPTY
        }

        val ranks = target.weaponRanks
        for (i in 0 until WeaponType.RANK_SLOT_COUNT) {
            ranks[i] = StructCodec.u8(src, offset + OFF_RANKS + i)
        }

        val statusByte = StructCodec.u8(src, offset + OFF_STATUS)
        target.status = UnitStatus.fromId(statusByte and 0xF)
        target.statusDuration = (statusByte ushr 4) and 0xF

        val torchBarrier = StructCodec.u8(src, offset + OFF_TORCH_BARRIER)
        target.torchDuration = torchBarrier and 0xF
        target.barrierDuration = (torchBarrier ushr 4) and 0xF

        val supports = target.supports
        for (i in 0 until SHARED_SUPPORT_SLOTS) {
            supports[i] = StructCodec.u8(src, offset + OFF_SUPPORTS + i)
        }
        val slot6 = StructCodec.u8(src, offset + OFF_LEADER)
        if (target.faction == Faction.BLUE) {
            supports[SHARED_SUPPORT_SLOTS] = slot6
            target.leaderCharId = 0
        } else {
            supports[SHARED_SUPPORT_SLOTS] = 0
            target.leaderCharId = slot6
        }

        target.supportBits = StructCodec.s8(src, offset + OFF_SUPPORT_BITS)
        target.aiConfig = StructCodec.u16(src, offset + OFF_AI_CONFIG)
        target.aiPrimary = StructCodec.u8(src, offset + OFF_AI_1)
        target.aiPrimaryPc = StructCodec.u8(src, offset + OFF_AI_A_PC)
        target.aiSecondary = StructCodec.u8(src, offset + OFF_AI_2)
        target.aiSecondaryPc = StructCodec.u8(src, offset + OFF_AI_B_PC)
        target.aiCounter = StructCodec.u8(src, offset + OFF_AI_COUNTER)
    }

    /**
     * Writes [source] as a 0x48-byte `struct Unit` into [dst] at [offset].
     *
     * For non-blue units, [GameUnit.leaderCharId] is written to byte `0x38` (`supports[6]`).
     * When [preserveNonDomainBytes] is `true`, padding bytes (`0x3A`, `0x3B`, `0x47`) and the
     * runtime `pMapSpriteHandle` pointer (`0x3C..0x3F`) already in [dst] are left untouched.
     */
    public fun syncUnitToBytes(
        source: GameUnit,
        dst: ByteArray,
        offset: Int,
        preserveNonDomainBytes: Boolean = true,
    ) {
        if (!source.isValid && preserveNonDomainBytes &&
            StructCodec.u32(dst, offset + OFF_CHARACTER) == 0
        ) {
            return
        }
        StructCodec.put32(dst, offset + OFF_CHARACTER, characterDataPointer(source.characterId))
        StructCodec.put32(dst, offset + OFF_CLASS, classDataPointer(source.classId))
        StructCodec.put8(dst, offset + OFF_LEVEL, source.level)
        StructCodec.put8(dst, offset + OFF_EXP, source.exp)
        StructCodec.put8(dst, offset + OFF_AI_FLAGS, source.aiFlags)
        StructCodec.put8(dst, offset + OFF_INDEX, source.unitId)
        StructCodec.put32(dst, offset + OFF_STATE, source.stateMask)
        StructCodec.put8(dst, offset + OFF_X, source.x)
        StructCodec.put8(dst, offset + OFF_Y, source.y)
        StructCodec.put8(dst, offset + OFF_MAX_HP, source.maxHp)
        StructCodec.put8(dst, offset + OFF_CUR_HP, source.currentHp)
        StructCodec.put8(dst, offset + OFF_POW, source.pow)
        StructCodec.put8(dst, offset + OFF_SKL, source.skl)
        StructCodec.put8(dst, offset + OFF_SPD, source.spd)
        StructCodec.put8(dst, offset + OFF_DEF, source.def)
        StructCodec.put8(dst, offset + OFF_RES, source.res)
        StructCodec.put8(dst, offset + OFF_LCK, source.lck)
        StructCodec.put8(dst, offset + OFF_CON_BONUS, source.conBonus)
        StructCodec.put8(dst, offset + OFF_RESCUE, source.rescueUnitId)
        StructCodec.put8(dst, offset + OFF_BALLISTA, source.ballistaIndex)
        StructCodec.put8(dst, offset + OFF_MOV_BONUS, source.movBonus)

        val inv = source.inventory
        for (i in 0 until Inventory.DEFAULT_CAPACITY) {
            val raw = if (i < inv.capacity) encodeItem16(inv[i]) else 0
            StructCodec.put16(dst, offset + OFF_ITEMS + 2 * i, raw)
        }

        val ranks = source.weaponRanks
        for (i in 0 until WeaponType.RANK_SLOT_COUNT) {
            StructCodec.put8(dst, offset + OFF_RANKS + i, ranks[i])
        }

        val statusByte = (source.status.id and 0xF) or ((source.statusDuration and 0xF) shl 4)
        StructCodec.put8(dst, offset + OFF_STATUS, statusByte)

        val torchBarrier =
            (source.torchDuration and 0xF) or ((source.barrierDuration and 0xF) shl 4)
        StructCodec.put8(dst, offset + OFF_TORCH_BARRIER, torchBarrier)

        val supports = source.supports
        for (i in 0 until SHARED_SUPPORT_SLOTS) {
            StructCodec.put8(dst, offset + OFF_SUPPORTS + i, supports[i])
        }
        val slot6 = if (source.faction == Faction.BLUE) {
            supports[SHARED_SUPPORT_SLOTS]
        } else {
            source.leaderCharId
        }
        StructCodec.put8(dst, offset + OFF_LEADER, slot6)
        StructCodec.put8(dst, offset + OFF_SUPPORT_BITS, source.supportBits)

        if (!preserveNonDomainBytes) {
            dst[offset + OFF_PAD_3A] = 0
            dst[offset + OFF_PAD_3B] = 0
            StructCodec.put32(dst, offset + OFF_MAP_SPRITE_HANDLE, 0)
            dst[offset + OFF_PAD_47] = 0
        }

        StructCodec.put16(dst, offset + OFF_AI_CONFIG, source.aiConfig)
        StructCodec.put8(dst, offset + OFF_AI_1, source.aiPrimary)
        StructCodec.put8(dst, offset + OFF_AI_A_PC, source.aiPrimaryPc)
        StructCodec.put8(dst, offset + OFF_AI_2, source.aiSecondary)
        StructCodec.put8(dst, offset + OFF_AI_B_PC, source.aiSecondaryPc)
        StructCodec.put8(dst, offset + OFF_AI_COUNTER, source.aiCounter)
    }

    /** Copies unit [unitId] from [unitTable] into [target]. */
    public fun syncUnitFromLegacy(
        unitTable: UnitTable,
        rom: RomView,
        unitId: Int,
        target: GameUnit,
    ) {
        val masked = unitId and 0xFF
        val offset = unitTable.unitOffset(masked)
        require(offset >= 0) { "Invalid unit ID: 0x${masked.toString(16)}" }
        require(target.unitId == masked) {
            "Target GameUnit ID 0x${target.unitId.toString(16)} does not match requested " +
                "0x${masked.toString(16)}"
        }
        syncUnitFromBytes(unitTable.bytes, offset, rom, target)
    }

    /**
     * Copies [source] into [unitTable] at [unitId], preserving padding bytes and
     * `pMapSpriteHandle`.
     */
    public fun syncUnitToLegacy(
        source: GameUnit,
        unitTable: UnitTable,
        unitId: Int = source.unitId,
        preserveNonDomainBytes: Boolean = true,
    ) {
        val masked = unitId and 0xFF
        val offset = unitTable.unitOffset(masked)
        require(offset >= 0) { "Invalid unit ID: 0x${masked.toString(16)}" }
        require(source.unitId == masked) {
            "Source GameUnit ID 0x${source.unitId.toString(16)} does not match requested " +
                "0x${masked.toString(16)}"
        }
        syncUnitToBytes(source, unitTable.bytes, offset, preserveNonDomainBytes)
    }

    /** Copies all 137 unit slots from [unitTable] into [roster]. */
    public fun syncRosterFromLegacy(unitTable: UnitTable, rom: RomView, roster: UnitRoster) {
        syncFactionFromLegacy(unitTable, rom, roster, Faction.BLUE)
        syncFactionFromLegacy(unitTable, rom, roster, Faction.GREEN)
        syncFactionFromLegacy(unitTable, rom, roster, Faction.RED)
        syncFactionFromLegacy(unitTable, rom, roster, Faction.PURPLE)
    }

    /** Copies all 137 unit slots from [roster] into [unitTable]. */
    public fun syncRosterToLegacy(
        roster: UnitRoster,
        unitTable: UnitTable,
        preserveNonDomainBytes: Boolean = true,
    ) {
        syncFactionToLegacy(roster, unitTable, Faction.BLUE, preserveNonDomainBytes)
        syncFactionToLegacy(roster, unitTable, Faction.GREEN, preserveNonDomainBytes)
        syncFactionToLegacy(roster, unitTable, Faction.RED, preserveNonDomainBytes)
        syncFactionToLegacy(roster, unitTable, Faction.PURPLE, preserveNonDomainBytes)
    }

    /** Copies all 100 supply convoy slots from raw 200-byte [src] at [offset] into [target]. */
    public fun syncConvoyFromBytes(src: ByteArray, offset: Int, target: Convoy) {
        val count = minOf(BmContainer.CONVOY_ITEM_COUNT, target.capacity)
        for (i in 0 until count) {
            target[i] = decodeItem16(StructCodec.u16(src, offset + 2 * i))
        }
        for (i in count until target.capacity) {
            target[i] = ItemStack.EMPTY
        }
        target.overflowItem = ItemStack.EMPTY
    }

    /** Writes [source] convoy slots into raw 200-byte [dst] at [offset]. */
    public fun syncConvoyToBytes(source: Convoy, dst: ByteArray, offset: Int) {
        for (i in 0 until BmContainer.CONVOY_ITEM_COUNT) {
            val raw = if (i < source.capacity) encodeItem16(source[i]) else 0
            StructCodec.put16(dst, offset + 2 * i, raw)
        }
    }

    /** Copies convoy contents from legacy [container] into [target]. */
    public fun syncConvoyFromLegacy(container: BmContainer, target: Convoy) {
        syncConvoyFromBytes(container.items, 0, target)
    }

    /** Copies convoy contents from [source] into legacy [container]. */
    public fun syncConvoyToLegacy(source: Convoy, container: BmContainer) {
        syncConvoyToBytes(source, container.items, 0)
    }

    /** Copies legacy [playSt] fields into [target] without allocating. */
    public fun syncPartyFromLegacy(playSt: PlaySt, target: PartyState) {
        target.timeSavedFrames = playSt.timeSaved
        target.timeChapterStartedFrames = playSt.timeChapterStarted
        target.gold = playSt.partyGoldAmount
        target.saveSlot = playSt.gameSaveSlot
        target.visionRange = playSt.chapterVisionRange
        target.chapterIndex = playSt.chapterIndex
        target.activeFaction = Faction.fromBaseId(playSt.faction) ?: Faction.BLUE
        target.turnNumber = playSt.chapterTurnNumber
        target.cursorX = playSt.xCursor
        target.cursorY = playSt.yCursor
        target.stateFlagsMask = playSt.chapterStateBits
        target.weather = WeatherType.fromId(playSt.chapterWeatherId)
        target.chapterTotalSupportGain = playSt.chapterTotalSupportGain
        target.playthroughId = playSt.playthroughIdentifier
        target.lastUnitListPage = (playSt.unk19 ushr 4) and 0xF
        target.lastUnitSortType = playSt.lastUnitSortType
        target.chapterMode = ChapterMode.fromId(playSt.chapterModeIndex)
        target.unsealedCharacterId0 = playSt.unk1C0
        target.unsealedCharacterId1 = playSt.unk1C1
        playSt.playerName.copyInto(target.playerName, 0, 0, PartyState.PLAYER_NAME_SIZE)
        target.bonusClaimFlag = playSt.unk2B00 != 0
        target.rankingBonusScore = playSt.unk2C04
        target.extraMapHeaderValue = playSt.unk2C0D
        target.lastRankingTotalGold = playSt.totalGold
        target.lastRankingTotalExp = playSt.unk30Unk82
        target.combatRank = playSt.combatRank
        target.expRank = playSt.expRank
        target.fundsRank = playSt.fundsRank
        target.tacticsRank = playSt.tacticsRank
        target.survivalRank = playSt.survivalRank
        syncOptionsFromLegacy(playSt, target.options)
        target.chapterBattlesWon = playSt.unk48
        target.preserveDeployState = playSt.unk4A1 != 0
        target.saveMenuType = playSt.saveMenuType
        target.tutorialExecType = playSt.tutorialExecType
        target.tutorialCounter = playSt.tutorialCounter
    }

    /**
     * Copies [source] fields into legacy [playSt] while preserving all unmapped `unk*` and
     * padding bitfields already present on [playSt].
     */
    public fun syncPartyToLegacy(source: PartyState, playSt: PlaySt) {
        playSt.timeSaved = source.timeSavedFrames
        playSt.timeChapterStarted = source.timeChapterStartedFrames
        playSt.partyGoldAmount = source.gold
        playSt.gameSaveSlot = source.saveSlot
        playSt.chapterVisionRange = source.visionRange
        playSt.chapterIndex = source.chapterIndex
        playSt.faction = source.activeFaction.baseId
        playSt.chapterTurnNumber = source.turnNumber
        playSt.xCursor = source.cursorX
        playSt.yCursor = source.cursorY
        playSt.chapterStateBits = source.stateFlagsMask
        playSt.chapterWeatherId = source.weather.id
        playSt.chapterTotalSupportGain = source.chapterTotalSupportGain
        playSt.playthroughIdentifier = source.playthroughId
        playSt.unk19 = (playSt.unk19 and 0xF) or ((source.lastUnitListPage and 0xF) shl 4)
        playSt.lastUnitSortType = source.lastUnitSortType
        playSt.chapterModeIndex = source.chapterMode.id
        playSt.unk1C0 = source.unsealedCharacterId0
        playSt.unk1C1 = source.unsealedCharacterId1
        source.playerName.copyInto(playSt.playerName, 0, 0, PartyState.PLAYER_NAME_SIZE)
        playSt.unk2B00 = if (source.bonusClaimFlag) 1 else 0
        playSt.unk2C04 = source.rankingBonusScore
        playSt.unk2C0D = source.extraMapHeaderValue
        playSt.totalGold = source.lastRankingTotalGold
        playSt.unk30Unk82 = source.lastRankingTotalExp
        playSt.combatRank = source.combatRank
        playSt.expRank = source.expRank
        playSt.fundsRank = source.fundsRank
        playSt.tacticsRank = source.tacticsRank
        playSt.survivalRank = source.survivalRank
        syncOptionsToLegacy(source.options, playSt)
        playSt.unk48 = source.chapterBattlesWon
        playSt.unk4A1 = if (source.preserveDeployState) 1 else 0
        playSt.saveMenuType = source.saveMenuType
        playSt.tutorialExecType = source.tutorialExecType
        playSt.tutorialCounter = source.tutorialCounter
    }

    /** Copies legacy [bmSt] fields into [target] without allocating. */
    public fun syncMapStateFromLegacy(bmSt: BmSt, target: BattleMapState) {
        target.mainLoopEnded = bmSt.mainLoopEnded != 0
        target.logicLockCount = bmSt.lock
        target.gfxSuspendCount = bmSt.gameGfxSemaphore
        target.flagsMask = bmSt.gameStateBits
        target.cameraX = bmSt.cameraX
        target.cameraY = bmSt.cameraY
        target.cameraPrevX = bmSt.cameraPreviousX
        target.cameraPrevY = bmSt.cameraPreviousY
        target.cursorX = bmSt.playerCursorX
        target.cursorY = bmSt.playerCursorY
        target.cursorPrevX = bmSt.cursorPreviousX
        target.cursorPrevY = bmSt.cursorPreviousY
        target.cursorTargetX = bmSt.cursorTargetX
        target.cursorTargetY = bmSt.cursorTargetY
        target.cursorDisplayX = bmSt.playerCursorDisplayX
        target.cursorDisplayY = bmSt.playerCursorDisplayY
        target.mapRenderOriginX = bmSt.mapRenderOriginX
        target.mapRenderOriginY = bmSt.mapRenderOriginY
        target.cameraMaxX = bmSt.cameraMaxX
        target.cameraMaxY = bmSt.cameraMaxY
        target.menuTempItem = decodeItem16(bmSt.umTmpItem)
        target.pendingConvoyItem = decodeItem16(bmSt.itemUnk2E)
        target.stepScrollOffsetX = bmSt.stepScrollOffsetX
        target.stepScrollOffsetY = bmSt.stepScrollOffsetY
        target.stepScrollDeltaX = bmSt.stepScrollDeltaX
        target.stepScrollDeltaY = bmSt.stepScrollDeltaY
        target.altBlendACa = bmSt.altBlendACa
        target.altBlendACb = bmSt.altBlendACb
        target.altBlendBCa = bmSt.altBlendBCa
        target.altBlendBCb = bmSt.altBlendBCb
        target.justResumed = bmSt.justResumed != 0
        target.takenActionMask = bmSt.takenAction
        target.dangerZoneSwapCount = bmSt.swapActionRangeCount
        target.tradeStartSlot = bmSt.unk3F
    }

    /**
     * Copies [source] fields into legacy [bmSt] while preserving unmapped `unk*` and `prevVCount`
     * fields already present on [bmSt].
     */
    public fun syncMapStateToLegacy(source: BattleMapState, bmSt: BmSt) {
        bmSt.mainLoopEnded = if (source.mainLoopEnded) 1 else 0
        bmSt.lock = source.logicLockCount
        bmSt.gameGfxSemaphore = source.gfxSuspendCount
        bmSt.gameStateBits = source.flagsMask
        bmSt.cameraX = source.cameraX
        bmSt.cameraY = source.cameraY
        bmSt.cameraPreviousX = source.cameraPrevX
        bmSt.cameraPreviousY = source.cameraPrevY
        bmSt.playerCursorX = source.cursorX
        bmSt.playerCursorY = source.cursorY
        bmSt.cursorPreviousX = source.cursorPrevX
        bmSt.cursorPreviousY = source.cursorPrevY
        bmSt.cursorTargetX = source.cursorTargetX
        bmSt.cursorTargetY = source.cursorTargetY
        bmSt.playerCursorDisplayX = source.cursorDisplayX
        bmSt.playerCursorDisplayY = source.cursorDisplayY
        bmSt.mapRenderOriginX = source.mapRenderOriginX
        bmSt.mapRenderOriginY = source.mapRenderOriginY
        bmSt.cameraMaxX = source.cameraMaxX
        bmSt.cameraMaxY = source.cameraMaxY
        bmSt.umTmpItem = encodeItem16(source.menuTempItem)
        bmSt.itemUnk2E = encodeItem16(source.pendingConvoyItem)
        bmSt.stepScrollOffsetX = source.stepScrollOffsetX
        bmSt.stepScrollOffsetY = source.stepScrollOffsetY
        bmSt.stepScrollDeltaX = source.stepScrollDeltaX
        bmSt.stepScrollDeltaY = source.stepScrollDeltaY
        bmSt.altBlendACa = source.altBlendACa
        bmSt.altBlendACb = source.altBlendACb
        bmSt.altBlendBCa = source.altBlendBCa
        bmSt.altBlendBCb = source.altBlendBCb
        bmSt.justResumed = if (source.justResumed) 1 else 0
        bmSt.takenAction = source.takenActionMask
        bmSt.swapActionRangeCount = source.dangerZoneSwapCount
        bmSt.unk3F = source.tradeStartSlot
    }

    /** Copies all legacy live-state containers into [session] without allocating. */
    public fun syncSessionFromLegacy(
        unitTable: UnitTable,
        rom: RomView,
        container: BmContainer,
        playSt: PlaySt,
        bmSt: BmSt,
        session: GameSession,
    ) {
        syncRosterFromLegacy(unitTable, rom, session.roster)
        syncConvoyFromLegacy(container, session.convoy)
        syncPartyFromLegacy(playSt, session.party)
        syncMapStateFromLegacy(bmSt, session.mapState)
        session.convoy.overflowItem = session.mapState.pendingConvoyItem
    }

    /** Copies all [session] models back into the legacy containers without allocating. */
    public fun syncSessionToLegacy(
        session: GameSession,
        unitTable: UnitTable,
        container: BmContainer,
        playSt: PlaySt,
        bmSt: BmSt,
        preserveNonDomainBytes: Boolean = true,
    ) {
        syncRosterToLegacy(session.roster, unitTable, preserveNonDomainBytes)
        syncConvoyToLegacy(session.convoy, container)
        syncPartyToLegacy(session.party, playSt)
        syncMapStateToLegacy(session.mapState, bmSt)
    }

    private fun syncFactionFromLegacy(
        unitTable: UnitTable,
        rom: RomView,
        roster: UnitRoster,
        faction: Faction,
    ) {
        for (slot in 0 until faction.capacity) {
            val unit = roster.unitAt(faction, slot) ?: continue
            val offset = unitTable.unitOffset(unit.unitId)
            syncUnitFromBytes(unitTable.bytes, offset, rom, unit)
        }
    }

    private fun syncFactionToLegacy(
        roster: UnitRoster,
        unitTable: UnitTable,
        faction: Faction,
        preserveNonDomainBytes: Boolean,
    ) {
        for (slot in 0 until faction.capacity) {
            val unit = roster.unitAt(faction, slot) ?: continue
            val offset = unitTable.unitOffset(unit.unitId)
            syncUnitToBytes(unit, unitTable.bytes, offset, preserveNonDomainBytes)
        }
    }

    private fun syncOptionsFromLegacy(playSt: PlaySt, target: GameOptions) {
        target.useGenericUnitColor = playSt.unitColor != 0
        target.disableTerrainDisplay = playSt.disableTerrainDisplay != 0
        target.unitDisplayType = UnitDisplayType.fromId(playSt.unitDisplayType)
        target.autoCursor = playSt.autoCursor != 0
        target.textSpeed = playSt.textSpeed
        target.fastGameSpeed = playSt.gameSpeed != 0
        target.disableBgm = playSt.disableBgm != 0
        target.disableSoundEffects = playSt.disableSoundEffects != 0
        target.windowColor = playSt.windowColor
        target.isFirstPlaythroughOverride = playSt.unk41x5 != 0
        target.disableAutoEndTurns = playSt.disableAutoEndTurns != 0
        target.noSubtitleHelp = playSt.noSubtitleHelp != 0
        target.disableGoalDisplay = playSt.disableGoalDisplay != 0
        target.battleAnimMode = BattleAnimMode.fromId(playSt.animationType)
        target.battleForecastType = BattleForecastType.fromId(playSt.battleForecastType)
        target.controllerFlag = playSt.controller != 0
        target.rankDisplay = playSt.rankDisplay != 0
        target.debugControlRed = playSt.debugControlRed
        target.debugControlGreen = playSt.debugControlGreen
    }

    private fun syncOptionsToLegacy(source: GameOptions, playSt: PlaySt) {
        playSt.unitColor = if (source.useGenericUnitColor) 1 else 0
        playSt.disableTerrainDisplay = if (source.disableTerrainDisplay) 1 else 0
        playSt.unitDisplayType = source.unitDisplayType.id
        playSt.autoCursor = if (source.autoCursor) 1 else 0
        playSt.textSpeed = source.textSpeed
        playSt.gameSpeed = if (source.fastGameSpeed) 1 else 0
        playSt.disableBgm = if (source.disableBgm) 1 else 0
        playSt.disableSoundEffects = if (source.disableSoundEffects) 1 else 0
        playSt.windowColor = source.windowColor
        playSt.unk41x5 = if (source.isFirstPlaythroughOverride) 1 else 0
        playSt.disableAutoEndTurns = if (source.disableAutoEndTurns) 1 else 0
        playSt.noSubtitleHelp = if (source.noSubtitleHelp) 1 else 0
        playSt.disableGoalDisplay = if (source.disableGoalDisplay) 1 else 0
        playSt.animationType = source.battleAnimMode.id
        playSt.battleForecastType = source.battleForecastType.id
        playSt.controller = if (source.controllerFlag) 1 else 0
        playSt.rankDisplay = if (source.rankDisplay) 1 else 0
        playSt.debugControlRed = source.debugControlRed
        playSt.debugControlGreen = source.debugControlGreen
    }
}
