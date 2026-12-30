package fe8.testing

import fe8.domain.BattleMapState
import fe8.domain.Convoy
import fe8.domain.Faction
import fe8.domain.GameSession
import fe8.domain.GameUnit
import fe8.domain.PartyState
import fe8.domain.UnitRoster
import fe8.game.RomView
import fe8.game.bm.BmSt
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitTable
import fe8.game.bridge.LegacyEwramBridge

/**
 * Test-only codec translating 256 KiB mGBA EWRAM snapshots into modern `fe8.domain.*` models
 * (and back) so behavioral differential tests assert on domain state instead of raw RAM offsets.
 *
 * Delegates every field mapping to [LegacyEwramBridge] to avoid drift between runtime bridging
 * and test decoding.
 */
public object GbaStateCodec {
    /** GBA bus base address of EWRAM. */
    public const val EWRAM_BASE: Int = UnitTable.EWRAM_BASE

    /** Size in bytes of GBA EWRAM (256 KiB). */
    public const val EWRAM_SIZE: Int = 0x40000

    /** GBA bus address of `gBmSt`. */
    public const val BMST_ADDR: Int = 0x0202BCB0

    /** GBA bus address of `gPlaySt`. */
    public const val PLAYST_ADDR: Int = 0x0202BCF0

    /** GBA bus address of `gUnitArrayBlue` (start of all 4 contiguous unit arrays). */
    public const val UNIT_ARRAY_ADDR: Int = UnitTable.BLUE_ADDRESS

    /** GBA bus address of `gConvoyItemArray`. */
    public const val CONVOY_ADDR: Int = 0x0203A81C

    /** EWRAM byte offset of `gBmSt`. */
    public const val BMST_OFFSET: Int = BMST_ADDR - EWRAM_BASE

    /** EWRAM byte offset of `gPlaySt`. */
    public const val PLAYST_OFFSET: Int = PLAYST_ADDR - EWRAM_BASE

    /** EWRAM byte offset of the contiguous 4-faction unit arrays. */
    public const val UNIT_ARRAY_OFFSET: Int = UNIT_ARRAY_ADDR - EWRAM_BASE

    /** EWRAM byte offset of `gConvoyItemArray`. */
    public const val CONVOY_OFFSET: Int = CONVOY_ADDR - EWRAM_BASE

    /** Returns the EWRAM byte offset of unit [unitId], or `-1` if [unitId] is invalid. */
    public fun unitOffsetInEwram(unitId: Int): Int {
        val masked = unitId and 0xFF
        val slot = when (masked) {
            in 0x01..0x3E -> masked - 0x01
            in 0x81..0xB2 -> UnitTable.BLUE_COUNT + masked - 0x81
            in 0x41..0x54 -> UnitTable.BLUE_COUNT + UnitTable.RED_COUNT + masked - 0x41
            in 0xC1..0xC5 ->
                UnitTable.BLUE_COUNT + UnitTable.RED_COUNT + UnitTable.GREEN_COUNT + masked - 0xC1
            else -> return -1
        }
        return UNIT_ARRAY_OFFSET + slot * UnitTable.UNIT_SIZE
    }

    /** Decodes unit [unitId] from [ewram] into [into] (or a new [GameUnit] if omitted). */
    public fun decodeUnit(
        ewram: ByteArray,
        unitId: Int,
        rom: RomView,
        into: GameUnit? = null,
    ): GameUnit {
        val masked = unitId and 0xFF
        val offset = unitOffsetInEwram(masked)
        require(offset >= 0) { "Invalid unit ID: 0x${masked.toString(16)}" }
        val faction = Faction.fromUnitId(masked)
            ?: error("No faction for unit ID: 0x${masked.toString(16)}")
        val target = into ?: GameUnit(masked, faction)
        require(target.unitId == masked) {
            "Target GameUnit ID ${target.unitId} does not match requested $masked"
        }
        LegacyEwramBridge.syncUnitFromBytes(ewram, offset, rom, target)
        return target
    }

    /** Encodes [unit] into [ewram], optionally preserving padding and `pMapSpriteHandle`. */
    public fun encodeUnit(
        unit: GameUnit,
        ewram: ByteArray,
        preserveNonDomainBytes: Boolean = true,
    ) {
        val offset = unitOffsetInEwram(unit.unitId)
        require(offset >= 0) { "Invalid unit ID: 0x${unit.unitId.toString(16)}" }
        LegacyEwramBridge.syncUnitToBytes(unit, ewram, offset, preserveNonDomainBytes)
    }

    /** Decodes all 137 unit slots from [ewram] into [into]. */
    public fun decodeRoster(
        ewram: ByteArray,
        rom: RomView,
        into: UnitRoster = UnitRoster(),
    ): UnitRoster {
        decodeFaction(ewram, rom, into, Faction.BLUE)
        decodeFaction(ewram, rom, into, Faction.GREEN)
        decodeFaction(ewram, rom, into, Faction.RED)
        decodeFaction(ewram, rom, into, Faction.PURPLE)
        return into
    }

    /** Encodes all 137 unit slots from [roster] into [ewram]. */
    public fun encodeRoster(
        roster: UnitRoster,
        ewram: ByteArray,
        preserveNonDomainBytes: Boolean = true,
    ) {
        encodeFaction(roster, ewram, Faction.BLUE, preserveNonDomainBytes)
        encodeFaction(roster, ewram, Faction.GREEN, preserveNonDomainBytes)
        encodeFaction(roster, ewram, Faction.RED, preserveNonDomainBytes)
        encodeFaction(roster, ewram, Faction.PURPLE, preserveNonDomainBytes)
    }

    /** Decodes `gConvoyItemArray` from [ewram] into [into]. */
    public fun decodeConvoy(ewram: ByteArray, into: Convoy = Convoy()): Convoy {
        LegacyEwramBridge.syncConvoyFromBytes(ewram, CONVOY_OFFSET, into)
        return into
    }

    /** Encodes [convoy] into `gConvoyItemArray` inside [ewram]. */
    public fun encodeConvoy(convoy: Convoy, ewram: ByteArray) {
        LegacyEwramBridge.syncConvoyToBytes(convoy, ewram, CONVOY_OFFSET)
    }

    /** Decodes `gPlaySt` from [ewram] into [into]. */
    public fun decodeParty(ewram: ByteArray, into: PartyState = PartyState()): PartyState {
        val playSt = PlaySt()
        playSt.decode(ewram, PLAYST_OFFSET)
        LegacyEwramBridge.syncPartyFromLegacy(playSt, into)
        return into
    }

    /**
     * Encodes [party] into `gPlaySt` inside [ewram], preserving unmapped `unk*` and reserved
     * bitfields already present in [ewram].
     */
    public fun encodeParty(party: PartyState, ewram: ByteArray) {
        val playSt = PlaySt()
        playSt.decode(ewram, PLAYST_OFFSET)
        LegacyEwramBridge.syncPartyToLegacy(party, playSt)
        playSt.encode(ewram, PLAYST_OFFSET)
    }

    /** Decodes `gBmSt` from [ewram] into [into]. */
    public fun decodeMapState(
        ewram: ByteArray,
        into: BattleMapState = BattleMapState(),
    ): BattleMapState {
        val bmSt = BmSt()
        bmSt.decode(ewram, BMST_OFFSET)
        LegacyEwramBridge.syncMapStateFromLegacy(bmSt, into)
        return into
    }

    /**
     * Encodes [mapState] into `gBmSt` inside [ewram], preserving unmapped `unk*` and `prevVCount`
     * fields already present in [ewram].
     */
    public fun encodeMapState(mapState: BattleMapState, ewram: ByteArray) {
        val bmSt = BmSt()
        bmSt.decode(ewram, BMST_OFFSET)
        LegacyEwramBridge.syncMapStateToLegacy(mapState, bmSt)
        bmSt.encode(ewram, BMST_OFFSET)
    }

    /** Decodes roster, convoy, party state, and map state from [ewram] into [into]. */
    public fun decodeSession(
        ewram: ByteArray,
        rom: RomView,
        into: GameSession = GameSession(),
    ): GameSession {
        decodeRoster(ewram, rom, into.roster)
        decodeConvoy(ewram, into.convoy)
        decodeParty(ewram, into.party)
        decodeMapState(ewram, into.mapState)
        into.convoy.overflowItem = into.mapState.pendingConvoyItem
        return into
    }

    /** Encodes roster, convoy, party state, and map state from [session] into [ewram]. */
    public fun encodeSession(
        session: GameSession,
        ewram: ByteArray,
        preserveNonDomainBytes: Boolean = true,
    ) {
        encodeRoster(session.roster, ewram, preserveNonDomainBytes)
        encodeConvoy(session.convoy, ewram)
        encodeParty(session.party, ewram)
        encodeMapState(session.mapState, ewram)
    }

    private fun decodeFaction(
        ewram: ByteArray,
        rom: RomView,
        roster: UnitRoster,
        faction: Faction,
    ) {
        for (slot in 0 until faction.capacity) {
            val unit = roster.unitAt(faction, slot) ?: continue
            val offset = unitOffsetInEwram(unit.unitId)
            LegacyEwramBridge.syncUnitFromBytes(ewram, offset, rom, unit)
        }
    }

    private fun encodeFaction(
        roster: UnitRoster,
        ewram: ByteArray,
        faction: Faction,
        preserveNonDomainBytes: Boolean,
    ) {
        for (slot in 0 until faction.capacity) {
            val unit = roster.unitAt(faction, slot) ?: continue
            val offset = unitOffsetInEwram(unit.unitId)
            LegacyEwramBridge.syncUnitToBytes(unit, ewram, offset, preserveNonDomainBytes)
        }
    }
}
