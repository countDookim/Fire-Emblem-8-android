package fe8.domain

import fe8.data.WeatherType

/**
 * Player-configurable game options stored inside [PartyState].
 *
 * Spec: `include/types.h` (`PlaySt_OptionBits`).
 */
public class GameOptions {
    /** Uses generic battle-animation palettes instead of unique character palettes when true. */
    public var useGenericUnitColor: Boolean = false

    /** Hides the on-map terrain window when true. */
    public var disableTerrainDisplay: Boolean = false

    /** On-map unit info window style. */
    public var unitDisplayType: UnitDisplayType = UnitDisplayType.PANEL

    /** Moves the cursor automatically to the Lord at the start of player phase when true. */
    public var autoCursor: Boolean = false

    /** Dialogue text speed tier (0..2). */
    public var textSpeed: Int = 0

    /** Fast map movement/game speed when true. */
    public var fastGameSpeed: Boolean = false

    /** Mutes background music when true. */
    public var disableBgm: Boolean = false

    /** Mutes sound effects when true. */
    public var disableSoundEffects: Boolean = false

    /** Window frame color theme index (0..3). */
    public var windowColor: Int = 0

    /** Disables automatic turn end when no player units remain able to move. */
    public var disableAutoEndTurns: Boolean = false

    /** Hides dialogue subtitle help when true. */
    public var noSubtitleHelp: Boolean = false

    /** Hides the map objective goal window when true. */
    public var disableGoalDisplay: Boolean = false

    /** Battle animation playback mode. */
    public var battleAnimMode: BattleAnimMode = BattleAnimMode.ON

    /** Battle forecast window detail level. */
    public var battleForecastType: BattleForecastType = BattleForecastType.NORMAL

    /** Controller/input preference flag. */
    public var controllerFlag: Boolean = false

    /** Shows chapter ranking display when true. */
    public var rankDisplay: Boolean = false

    /** Debug control override for red phase (0..3). */
    public var debugControlRed: Int = 0

    /** Debug control override for green phase (0..3). */
    public var debugControlGreen: Int = 0

    /** Resets all options to their default values. */
    public fun clear() {
        useGenericUnitColor = false
        disableTerrainDisplay = false
        unitDisplayType = UnitDisplayType.PANEL
        autoCursor = false
        textSpeed = 0
        fastGameSpeed = false
        disableBgm = false
        disableSoundEffects = false
        windowColor = 0
        disableAutoEndTurns = false
        noSubtitleHelp = false
        disableGoalDisplay = false
        battleAnimMode = BattleAnimMode.ON
        battleForecastType = BattleForecastType.NORMAL
        controllerFlag = false
        rankDisplay = false
        debugControlRed = 0
        debugControlGreen = 0
    }

    /** Copies all option values from [other] without allocating. */
    public fun copyFrom(other: GameOptions) {
        useGenericUnitColor = other.useGenericUnitColor
        disableTerrainDisplay = other.disableTerrainDisplay
        unitDisplayType = other.unitDisplayType
        autoCursor = other.autoCursor
        textSpeed = other.textSpeed
        fastGameSpeed = other.fastGameSpeed
        disableBgm = other.disableBgm
        disableSoundEffects = other.disableSoundEffects
        windowColor = other.windowColor
        disableAutoEndTurns = other.disableAutoEndTurns
        noSubtitleHelp = other.noSubtitleHelp
        disableGoalDisplay = other.disableGoalDisplay
        battleAnimMode = other.battleAnimMode
        battleForecastType = other.battleForecastType
        controllerFlag = other.controllerFlag
        rankDisplay = other.rankDisplay
        debugControlRed = other.debugControlRed
        debugControlGreen = other.debugControlGreen
    }
}

/**
 * Persistent campaign and chapter state for the player's party (replacing raw `PlaySt`).
 *
 * Pre-allocated and mutated in place with **0 B/frame** steady-state allocations.
 *
 * Spec: `include/types.h` (`struct PlaySt`).
 */
public class PartyState {
    /** Game clock frames recorded when the save was written. */
    public var timeSavedFrames: Int = 0

    /** Game clock frames recorded when the current chapter started. */
    public var timeChapterStartedFrames: Int = 0

    /** Current party gold (clamped to `0..MAX_GOLD` via [setGoldClamped] / [addGold]). */
    public var gold: Int = 0

    /** Active save slot index (0..2). */
    public var saveSlot: Int = 0

    /** Fog-of-war vision range (`0` means no fog). */
    public var visionRange: Int = 0

    /** Current chapter index (0-based into `GameDatabase.chapter`). */
    public var chapterIndex: Int = 0

    /** Faction currently taking its turn phase. */
    public var activeFaction: Faction = Faction.BLUE

    /** Current chapter turn number (starts at 1). */
    public var turnNumber: Int = 0

    /** Persisted map cursor tile column. */
    public var cursorX: Int = 0

    /** Persisted map cursor tile row. */
    public var cursorY: Int = 0

    /** Bitmask of [PlayStateFlag] flags. */
    public var stateFlagsMask: Int = 0

    /** Active chapter weather condition. */
    public var weather: WeatherType = WeatherType.FINE

    /** Total support points earned during the current chapter. */
    public var chapterTotalSupportGain: Int = 0

    /** Unique playthrough ID assigned when starting a new game. */
    public var playthroughId: Int = 0

    /** Last viewed page index on the Unit List screen. */
    public var lastUnitListPage: Int = 0

    /** Last sort configuration on the Unit List screen. */
    public var lastUnitSortType: Int = 0

    /** Current story route / chapter mode. */
    public var chapterMode: ChapterMode = ChapterMode.COMMON

    /** First unsealed character ID slot (`PlaySt::unk1C[0]`). */
    public var unsealedCharacterId0: Int = 0

    /** Second unsealed character ID slot (`PlaySt::unk1C[1]`). */
    public var unsealedCharacterId1: Int = 0

    /** Legacy fixed-length player/tactician name buffer (11 bytes, used by Link Arena). */
    public val playerName: ByteArray = ByteArray(PLAYER_NAME_SIZE)

    /** Total gold valuation at the last chapter ranking snapshot. */
    public var lastRankingTotalGold: Int = 0

    /** Total experience gained at the last chapter ranking snapshot. */
    public var lastRankingTotalExp: Int = 0

    /** Combat rank from the previous chapter (0..4). */
    public var combatRank: Int = 0

    /** Experience rank from the previous chapter (0..4). */
    public var expRank: Int = 0

    /** Funds rank from the previous chapter (0..4). */
    public var fundsRank: Int = 0

    /** Tactics rank from the previous chapter (0..4). */
    public var tacticsRank: Int = 0

    /** Survival rank from the previous chapter (0..4). */
    public var survivalRank: Int = 0

    /** Player options and preferences. */
    public val options: GameOptions = GameOptions()

    /** Save menu entry context (0..7). */
    public var saveMenuType: Int = 0

    /** Tutorial execution mode (0..15). */
    public var tutorialExecType: Int = 0

    /** Tutorial step counter. */
    public var tutorialCounter: Int = 0

    /** True when playing Difficult (Hard) mode. */
    public val isHardMode: Boolean get() = hasFlag(PlayStateFlag.HARD)

    /** True when inside Battle Preparations. */
    public val isPrepScreen: Boolean get() = hasFlag(PlayStateFlag.PREP_SCREEN)

    /** True when Easy-mode tutorials are enabled. */
    public val isTutorial: Boolean get() = hasFlag(PlayStateFlag.TUTORIAL)

    /** True when in Creature Campaign / postgame. */
    public val isPostgame: Boolean get() = hasFlag(PlayStateFlag.POSTGAME)

    /** True when the current chapter is complete. */
    public val isComplete: Boolean get() = hasFlag(PlayStateFlag.COMPLETE)

    /** True when playing an extra map / Link Arena. */
    public val isExtraMap: Boolean get() = hasFlag(PlayStateFlag.EXTRA_MAP)

    /** Returns true if [flag] is set in [stateFlagsMask]. */
    public fun hasFlag(flag: PlayStateFlag): Boolean = (stateFlagsMask and flag.mask) != 0

    /** Sets [flag] in [stateFlagsMask]. */
    public fun addFlag(flag: PlayStateFlag) {
        stateFlagsMask = stateFlagsMask or flag.mask
    }

    /** Clears [flag] from [stateFlagsMask]. */
    public fun removeFlag(flag: PlayStateFlag) {
        stateFlagsMask = stateFlagsMask and flag.mask.inv()
    }

    /** Sets [gold] clamped to `0..MAX_GOLD`. */
    public fun setGoldClamped(amount: Int) {
        gold = when {
            amount < 0 -> 0
            amount > MAX_GOLD -> MAX_GOLD
            else -> amount
        }
    }

    /** Adds [delta] (positive or negative) to [gold], clamped to `0..MAX_GOLD`. */
    public fun addGold(delta: Int) {
        val next = gold.toLong() + delta.toLong()
        gold = when {
            next < 0L -> 0
            next > MAX_GOLD.toLong() -> MAX_GOLD
            else -> next.toInt()
        }
    }

    /** Resets all party state fields to their initial defaults. */
    public fun clear() {
        timeSavedFrames = 0
        timeChapterStartedFrames = 0
        gold = 0
        saveSlot = 0
        visionRange = 0
        chapterIndex = 0
        activeFaction = Faction.BLUE
        turnNumber = 0
        cursorX = 0
        cursorY = 0
        stateFlagsMask = 0
        weather = WeatherType.FINE
        chapterTotalSupportGain = 0
        playthroughId = 0
        lastUnitListPage = 0
        lastUnitSortType = 0
        chapterMode = ChapterMode.COMMON
        unsealedCharacterId0 = 0
        unsealedCharacterId1 = 0
        playerName.fill(0)
        lastRankingTotalGold = 0
        lastRankingTotalExp = 0
        combatRank = 0
        expRank = 0
        fundsRank = 0
        tacticsRank = 0
        survivalRank = 0
        options.clear()
        saveMenuType = 0
        tutorialExecType = 0
        tutorialCounter = 0
    }

    /** Copies all fields from [other] without allocating. */
    public fun copyFrom(other: PartyState) {
        timeSavedFrames = other.timeSavedFrames
        timeChapterStartedFrames = other.timeChapterStartedFrames
        gold = other.gold
        saveSlot = other.saveSlot
        visionRange = other.visionRange
        chapterIndex = other.chapterIndex
        activeFaction = other.activeFaction
        turnNumber = other.turnNumber
        cursorX = other.cursorX
        cursorY = other.cursorY
        stateFlagsMask = other.stateFlagsMask
        weather = other.weather
        chapterTotalSupportGain = other.chapterTotalSupportGain
        playthroughId = other.playthroughId
        lastUnitListPage = other.lastUnitListPage
        lastUnitSortType = other.lastUnitSortType
        chapterMode = other.chapterMode
        unsealedCharacterId0 = other.unsealedCharacterId0
        unsealedCharacterId1 = other.unsealedCharacterId1
        other.playerName.copyInto(playerName)
        lastRankingTotalGold = other.lastRankingTotalGold
        lastRankingTotalExp = other.lastRankingTotalExp
        combatRank = other.combatRank
        expRank = other.expRank
        fundsRank = other.fundsRank
        tacticsRank = other.tacticsRank
        survivalRank = other.survivalRank
        options.copyFrom(other.options)
        saveMenuType = other.saveMenuType
        tutorialExecType = other.tutorialExecType
        tutorialCounter = other.tutorialCounter
    }

    /** Shared campaign constants. */
    public companion object {
        /** Maximum party gold cap (`999,999`). */
        public const val MAX_GOLD: Int = 999_999

        /** Fixed byte length of [playerName] (`PlaySt::playerName`). */
        public const val PLAYER_NAME_SIZE: Int = 11
    }
}
