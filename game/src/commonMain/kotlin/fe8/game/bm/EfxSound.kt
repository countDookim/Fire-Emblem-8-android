package fe8.game.bm

import fe8.game.RomView
import gbafe.anim.Anim

/**
 * Battle animation sound driver (`src/banim-efxsound.c`).
 *
 * Manages battle SE queueing (`gEfxSoundSeExist`, `ProcScr_efxSoundSE`), terrain/con sound-type
 * classification, hit/miss/critical SFX selection, stereo panning, and battle BGM override/restore.
 */
public class EfxSound(
    private val env: Env,
) {
    /** External battle state and audio hooks required by [EfxSound]. */
    public interface Env {
        /** `(gBmSt.gameStateBits & BM_FLAG_5) != 0`. */
        public val isBmFlag5Set: Boolean

        /** `GetBattleAnimArenaFlag() == 1`. */
        public val isArenaBattle: Boolean

        /** `GetBanimLinkArenaFlag() == 1`. */
        public val isLinkArenaBattle: Boolean

        /** `CheckBanimHensei() == true`. */
        public val isHensei: Boolean

        /** `gEkrDistanceType`. */
        public val distanceType: Int

        /** `gEkrInitialHitSide`. */
        public val initialHitSide: Int

        /** `gBanimFactionPal[side]`. */
        public fun banimFactionPal(side: Int): Int

        /** `gBanimValid[side] != 0`. */
        public fun isBanimValid(side: Int): Boolean

        /** `gBanimTerrain[side]`. */
        public fun banimTerrain(side: Int): Int

        /** `gBanimCon[side]`. */
        public fun banimCon(side: Int): Int

        /** `gBanimIdx[side]`. */
        public fun banimIdx(side: Int): Int

        /** `GetAnimPosition(anim)` (`0` = left, `1` = right). */
        public fun animPosition(anim: Anim): Int

        /** `GetAnimAnotherSide(anim)`. */
        public fun anotherSide(anim: Anim): Anim

        /** `GetAISLayerId(anim)`. */
        public fun aisLayerId(anim: Anim): Int

        /** `GetRoundFlagByAnim(anim)`. */
        public fun roundFlag(anim: Anim): Int

        /** `CheckRoundCrit(anim) == true`. */
        public fun isRoundCrit(anim: Anim): Boolean

        /** `gEfxHpLutOff[side]`. */
        public fun hpLutOff(side: Int): Int

        /** `GetEfxHp(index)`. */
        public fun efxHp(index: Int): Int

        /**
         * `GetProperAnimSoundLocation`: how far the middle of the picture [anim] shows is from
         * the anim's own x, see [properAnimSoundLocation].
         */
        public fun animSoundLocation(anim: Anim): Int

        /** Lookup in `gBanimSongTable1..8` (`tableIndex` in `1..8`). */
        public fun lookupBanimSong(tableIndex: Int, soundType: Int, offset: Int): Int

        /** `Sound_SetBGMVolume(volume)` (sets SE1..SE7 volume). */
        public fun setBgmVolume(volume: Int)

        /** `PlaySoundEffect(songId)`. */
        public fun playSoundEffect(songId: Int)

        /** `Sound_SetSEVolume(volume)` (sets BGM1/BGM2 volume). */
        public fun setSeVolume(volume: Int)

        /** `OverrideBgm(songId)`. */
        public fun overrideBgm(songId: Int)

        /** `RestoreBgm()`. */
        public fun restoreBgm()

        /** `MakeBgmOverridePersist()`. */
        public fun makeBgmOverridePersist()

        /** `m4aMPlayImmInit` + `m4aMPlayPanpotControl` for [songId]'s player. */
        public fun setSongPan(songId: Int, pan: Int)

        /** `Screen2Pan(x)` used when `M4aPlayWithPostionCtrl(..., flag = 0)`. */
        public fun screenToPan(x: Int): Int

        /** `Proc_Start(ProcScr_efxSoundSE, PROC_TREE_3)`. */
        public fun startSoundSeProc(songId: Int, volume: Int)

        /** Left battle unit character ID (`UNIT_CHAR_ID(&gpEkrBattleUnitLeft->unit)`). */
        public val leftCharId: Int get() = 0

        /** True when left unit faction is `FACTION_BLUE`. */
        public val isLeftBlue: Boolean get() = false

        /** Right battle unit `weaponBefore`. */
        public val rightWeaponBefore: Int get() = 0

        /** Right battle unit class ID. */
        public val rightClassId: Int get() = 0

        /** `EkrCheckWeaponSieglindeSiegmund(weapon)`. */
        public fun isSieglindeOrSiegmund(weapon: Int): Boolean = false

        /** `EkrCheckAttackRound(1)`. */
        public fun hasAttackRound1(): Boolean = false

        /** `gBattleStats.config`. */
        public val battleStatsConfig: Int get() = 0

        /** `EfxCheckRetaliation(side)`. */
        public fun isRetaliation(side: Int): Boolean = false

        /** `EfxCheckStaffType(weapon)`. */
        public fun staffType(weapon: Int): Int = 0

        /** `gBattleActor.weaponBefore`. */
        public val actorWeaponBefore: Int get() = 0

        /** `gBattleTarget.weaponBefore`. */
        public val targetWeaponBefore: Int get() = 0

        /** `Sound_SetDefaultMaxNumChannels()`. */
        public fun setDefaultMaxNumChannels() {}
    }

    /** `struct ProcEfxSoundSE` fields. */
    public class ProcSoundSe(
        /** `index` (song ID). */
        public val index: Int,
        /** `volume`. */
        public val volume: Int,
    ) {
        /** `timer` (+0x2C). */
        public var timer: Int = 0
    }

    /** `gEkrMainBgmPlaying`. */
    public var mainBgmPlaying: Boolean = false
        private set

    /** `gEfxSoundSeExist`. */
    public var soundSeExist: Boolean = false
        private set

    /** `RegisterEfxSoundSeExist`. */
    public fun registerSoundSeExist() {
        soundSeExist = true
    }

    /** `UnregisterEfxSoundSeExist`. */
    public fun unregisterSoundSeExist() {
        soundSeExist = false
    }

    /**
     * Plays [songId] at [volume] immediately if no battle SE is currently active, otherwise
     * queues a `ProcScr_efxSoundSE` wait proc.
     *
     * Partially ported from src/banim-efxsound.c: EfxPlaySE (unexercised: BM_FLAG_5 and queued
     * ProcScr_efxSoundSE arms)
     */
    public fun efxPlaySe(songId: Int, volume: Int) {
        if (env.isBmFlag5Set) return
        if (!soundSeExist) {
            soundSeExist = true
            env.setBgmVolume(volume)
            env.playSoundEffect(songId)
            return
        }
        env.startSoundSeProc(songId, volume)
    }

    /**
     * Loops until `timer == 5` or `gEfxSoundSeExist` clears; returns `true` when the proc breaks.
     *
     * Transcribed from src/banim-efxsound.c: Loop6C_efxSoundSE (not verified: wait proc not
     * active on boundary dumps in BA-cap1)
     */
    public fun loop6CEfxSoundSe(proc: ProcSoundSe): Boolean {
        proc.timer += 1
        if (proc.timer == 5) return true
        if (!soundSeExist) {
            soundSeExist = true
            env.setBgmVolume(proc.volume)
            env.playSoundEffect(proc.index)
            return true
        }
        return false
    }

    /**
     * Applies stereo panning for [songId] based on screen X coordinate [x].
     *
     * Transcribed from src/banim-efxsound.c: M4aPlayWithPostionCtrl (not verified: the `flag` 0
     * arm; the pans of the other arm match `ram_trace_prologue_attack`)
     */
    public fun m4aPlayWithPostionCtrl(songId: Int, x: Int, flag: Int): Int? {
        if (env.isBmFlag5Set) return null
        val pan = if (flag != 0) {
            if (x <= 0x77) {
                (x * x) / 0x78 - 0x78
            } else {
                val dx = 0xF0 - x
                0x78 - (dx * dx) / 0x78
            }
        } else {
            env.screenToPan(x)
        }
        env.setSongPan(songId, pan)
        return pan
    }

    /**
     * Maps a terrain ID to `gBanimSongTable*` index (`0..6`).
     *
     * Partially ported from src/banim-efxsound.c: GetEfxSoundType1FromTerrain (unexercised:
     * arena flag and non-plains/forest terrain arms)
     */
    public fun getEfxSoundType1FromTerrain(terrain: Int): Int {
        if (env.isArenaBattle) return 0
        return when (terrain) {
            0x02, 0x0C -> 1 // FOREST, THICKET
            0x10, 0x15, 0x16, 0x17, 0x3D -> 2 // RIVER, SEA, LAKE, DEEPS, WATER
            0x11, 0x18, 0x26, 0x27, 0x2B, 0x37 -> 3 // PEAK, CLIFF, SHIP_FLAT, BONE, DARK, GUNNELS
            0x0E, 0x0F -> 4 // SAND, DESERT
            0x13, 0x14 -> 5 // BRIDGE_REGULAR, BRIDGE_14
            0x03, 0x04, 0x08, 0x09, 0x0D, 0x1A, 0x1B, 0x1C,
            0x1E, 0x1F, 0x20, 0x21, 0x22, 0x23, 0x30, 0x31,
            0x32, 0x33, 0x38,
            -> 6
            else -> 0
        }
    }

    /**
     * `GetEfxSoundType2FromBaseCon`.
     *
     * Transcribed from src/banim-efxsound.c: GetEfxSoundType2FromBaseCon (not verified:
     * terrain table song lookup not traced)
     */
    public fun getEfxSoundType2FromBaseCon(baseCon: Int): Int {
        if (baseCon < 5) return 0
        if (baseCon <= 8) return 1
        if (baseCon <= 0x0B) return 2
        if (baseCon <= 0x0F) return 3
        return 0
    }

    /** `GetEfxHpChangeType`. */
    public fun getEfxHpChangeType(anim: Anim): Int {
        val side = env.animPosition(anim)
        val offset = env.hpLutOff(side) * 2 + side
        val hp1 = env.efxHp(offset)
        val hp2 = env.efxHp(offset + 2)
        if (hp1 != hp2) {
            return if (hp2 != 0) EFX_HPT_CHANGED else EFX_HPT_DEFEATED
        }
        return EFX_HPT_NOT_CHANGE
    }

    /** `IsAnimSoundInPositionMaybe`: true while [anim]'s picture is on its own side. */
    private fun isAnimSoundInPosition(anim: Anim): Boolean {
        val soundPos = env.animSoundLocation(anim) + anim.xPosition
        return if (env.animPosition(anim) == 0) soundPos <= 0x58 else soundPos > 0x97
    }

    /** The commands of `EfxPlaySEwithCmdCtrl` that always play the same song, -1 for none. */
    private fun singleSong(cmd: Int): Int = when (cmd) {
        47 -> 0x2F8
        51 -> 0xE7
        54 -> 0xCE
        55 -> 0xCF
        56 -> 0xCB
        58 -> 0x2D3
        59 -> 0x2D4
        62 -> 0xF1
        63 -> 0x136
        64 -> 0x117
        65 -> 0xEB
        66 -> 0xEA
        67 -> 0x2CF
        68 -> 0x2D0
        69 -> 0x2D1
        70 -> 0x2D2
        72 -> 0xED
        73 -> 0x135
        74 -> 0x134
        75 -> 0x2DD
        76 -> 0x2DE
        77 -> 0x2DF
        79 -> 0x2F7
        80 -> 0x2E8
        86 -> 0x325
        87 -> 0x326
        88 -> 0x327
        90 -> 0x32A
        91 -> 0x32B
        92 -> 0x32C
        94 -> 0x32E
        95 -> 0x332
        96 -> 0x3B7
        97 -> 0x32F
        98 -> 0x330
        99 -> 0x331
        100 -> 0x320
        101 -> 0x321
        104 -> 0x3C0
        106 -> 0x3C2
        107 -> 0x3C3
        108 -> 0x3C4
        115 -> 0x322
        116 -> 0x37D
        117 -> 0x329
        118 -> 0x37A
        119 -> 0x37B
        120 -> 0x2E4
        121 -> 0x37C
        122 -> 0x37F
        123 -> 0xDE
        else -> -1
    }

    /**
     * The sound of an animation command that has no other effect here, picked as
     * `BattleAIS_ExecCommands` does: command 47, a mage's critical cast, is heard through the
     * picture it starts, which is silent for the animations of [QUIET_MAGFCAST]; commands 59 and
     * 80 are not in the game's list of sounds. Every other command goes to
     * [efxPlaySeWithCmdCtrl]. Returns the song, -1 for none.
     *
     * Spec: src/banim-main.c: BattleAIS_ExecCommands; src/banim-efxmisc.c: NewEfxMagfcast,
     * NewEfxMagfcastBG.
     */
    public fun playCommandSound(anim: Anim, cmd: Int): Int = when (cmd) {
        CMD_MAGFCAST_CRITICAL ->
            if (env.banimIdx(env.animPosition(anim)) in QUIET_MAGFCAST) {
                -1
            } else {
                efxPlaySeWithCmdCtrl(anim, cmd)
            }
        CMD_NO_SOUND_59, CMD_NO_SOUND_80 -> -1
        else -> efxPlaySeWithCmdCtrl(anim, cmd)
    }

    /**
     * Triggers the battle sound effect for AIS command [cmd] on [anim].
     *
     * Transcribed from src/banim-efxsound.c: EfxPlaySEwithCmdCtrl (not verified: individual
     * command dispatches not captured via tracecall in BA-cap1)
     */
    public fun efxPlaySeWithCmdCtrl(anim: Anim, cmd: Int): Int {
        val anim2 = env.anotherSide(anim)
        if (env.aisLayerId(anim) == 1) return -1

        val pos = env.animPosition(anim)
        val terrain = env.banimTerrain(pos)
        var soundType = getEfxSoundType1FromTerrain(terrain)
        // A fighter that has left its bridge sounds as over the water.
        if (terrain == TERRAIN_BRIDGE_14 && !isAnimSoundInPosition(anim)) soundType = 2
        val baseCon = env.banimCon(pos)
        val val2 = getEfxSoundType2FromBaseCon(baseCon)
        var soundPos = env.animSoundLocation(anim) + anim.xPosition
        var volume = 0x100
        var songId = -1

        when (cmd) {
            25 -> songId = SONG_D1
            27 -> songId = env.lookupBanimSong(1, soundType, pos + val2 * 2)
            28 -> songId = env.lookupBanimSong(2, soundType, pos + val2 * 2)
            29 -> songId = env.lookupBanimSong(3, soundType, pos + val2 * 2)
            30 -> songId = env.lookupBanimSong(4, soundType, pos + val2 * 2)
            31, 32, 33 -> {
                efxPlayCriticalHittedSfx(anim2)
                val hpType = getEfxHpChangeType(anim2)
                if (hpType != EFX_HPT_NOT_CHANGE &&
                    (env.roundFlag(anim) and ANIM_ROUND_PIERCE) != 0
                ) {
                    efxPlaySe(SONG_3CF, 0x100)
                    m4aPlayWithPostionCtrl(SONG_3CF, anim.xPosition, 1)
                }
                songId = when (hpType) {
                    EFX_HPT_CHANGED -> when (cmd) {
                        31 -> SONG_D2
                        32 -> SONG_D3
                        else -> SONG_D4
                    }
                    EFX_HPT_DEFEATED -> SONG_D5
                    EFX_HPT_NOT_CHANGE -> SONG_2CE
                    else -> -1
                }
                soundPos = env.animSoundLocation(anim2) + anim2.xPosition
            }
            34 -> songId = SONG_C9
            35 -> songId = SONG_C8
            36 -> songId = SONG_CA
            37 -> songId = if (pos == 0) SONG_263 - 1 else SONG_263
            40 -> songId = 0xF6
            41 -> songId = 0x141
            42 -> songId = 0x142
            43 -> songId = if (pos == 0) SONG_267 - 1 else SONG_267
            60 -> {
                songId = if (pos == 0) SONG_263 - 1 else SONG_263
                volume = 0x80
            }
            // The four classes of banim indices 0xBC..0xBF have their own entry.
            52 -> songId = if (env.banimIdx(1 - pos) in 0xBC..0xBF) {
                env.lookupBanimSong(1, soundType, pos + 4)
            } else {
                env.lookupBanimSong(1, soundType, pos + val2 * 2)
            }
            53 -> songId = if (pos == 0) SONG_265 - 1 else SONG_265
            89 -> songId = env.lookupBanimSong(5, soundType, pos + val2 * 2)
            93 -> songId = env.lookupBanimSong(6, soundType, pos + val2 * 2)
            102 -> songId = env.lookupBanimSong(7, soundType, pos + val2 * 2)
            103 -> songId = env.lookupBanimSong(8, soundType, pos + val2 * 2)
            in 109..112 -> songId = env.lookupBanimSong(1, soundType, pos + (cmd - 109) * 2)
            else -> songId = singleSong(cmd)
        }

        if (songId != -1) {
            efxPlaySe(songId, volume)
            m4aPlayWithPostionCtrl(songId, soundPos.toShort().toInt(), 1)
        }
        return songId
    }

    /**
     * `EfxPlayHittedSFX`.
     *
     * Transcribed from src/banim-efxsound.c: EfxPlayHittedSFX (not verified: hit SFX dispatch
     * not captured via tracecall in BA-cap1)
     */
    public fun efxPlayHittedSfx(anim: Anim): Int {
        val animR = env.anotherSide(anim)
        efxPlayCriticalHittedSfx(anim)
        if (getEfxHpChangeType(animR) != EFX_HPT_NOT_CHANGE &&
            (env.roundFlag(anim) and ANIM_ROUND_PIERCE) != 0
        ) {
            efxPlaySe(SONG_3CF, 0x100)
            m4aPlayWithPostionCtrl(SONG_3CF, anim.xPosition, 1)
        }
        val songId = when (getEfxHpChangeType(anim)) {
            EFX_HPT_CHANGED -> SONG_D4
            EFX_HPT_DEFEATED -> SONG_D5
            EFX_HPT_NOT_CHANGE -> SONG_2CE
            else -> -1
        }
        if (songId != -1) {
            efxPlaySe(songId, 0x100)
            m4aPlayWithPostionCtrl(songId, anim.xPosition, 1)
        }
        return songId
    }

    /** `EfxPlayCriticalHittedSFX`. */
    public fun efxPlayCriticalHittedSfx(anim: Anim) {
        val animR = env.anotherSide(anim)
        val hpType = getEfxHpChangeType(anim)
        if ((hpType == EFX_HPT_CHANGED || hpType == EFX_HPT_DEFEATED) && env.isRoundCrit(animR)) {
            efxPlaySe(SONG_D8, 0x100)
            m4aPlayWithPostionCtrl(SONG_D8, anim.xPosition, 1)
        }
    }

    /** `EfxOverrideBgm`. */
    public fun efxOverrideBgm(songId: Int, volume: Int) {
        if (env.isBmFlag5Set) return
        env.setSeVolume(volume)
        env.overrideBgm(songId)
    }

    /**
     * Selects and overrides the main battle BGM based on arena/promotion/boss/staff state.
     *
     * Partially ported from src/banim-efxsound.c: EkrPlayMainBGM (unexercised: arena,
     * link-arena, promotion, sacred weapon, boss, dancer, and staff arms)
     */
    public fun ekrPlayMainBgm(): Int {
        if (env.isBmFlag5Set) {
            mainBgmPlaying = false
            return -1
        }
        mainBgmPlaying = true

        var songId = if (env.banimFactionPal(env.initialHitSide) != 1) {
            SONG_ATTACK
        } else {
            SONG_DEFENSE
        }

        if (env.isArenaBattle) {
            env.setDefaultMaxNumChannels()
            efxOverrideBgm(SONG_IN_THE_COLOSSEUM, 0x100)
            return SONG_IN_THE_COLOSSEUM
        }
        if (env.isLinkArenaBattle) {
            efxOverrideBgm(SONG_IN_THE_COLOSSEUM, 0x100)
            return SONG_IN_THE_COLOSSEUM
        }
        if (env.distanceType == 4) { // EKR_DISTANCE_PROMOTION
            efxOverrideBgm(SONG_TO_A_HIGHER_PLACE, 0x100)
            return SONG_TO_A_HIGHER_PLACE
        }

        val leftPid = env.leftCharId
        val sacred = env.isSieglindeOrSiegmund(env.rightWeaponBefore) &&
            env.hasAttackRound1() &&
            env.isBanimValid(0) &&
            leftPid != CHAR_LYON &&
            leftPid != CHAR_LYON_FINAL &&
            leftPid != CHAR_FOMORTIIS
        if (sacred) {
            efxOverrideBgm(SONG_SACRED_STRENGTH, 0x100)
            return SONG_SACRED_STRENGTH
        }

        var bossSong = getBanimBossBgm(leftPid)
        if (env.isLeftBlue || !env.isBanimValid(0)) bossSong = -1
        if (bossSong != -1) {
            efxOverrideBgm(bossSong, 0x100)
            return bossSong
        }

        val staffType = when {
            env.isRetaliation(0) -> env.staffType(env.actorWeaponBefore)
            env.isRetaliation(1) -> env.staffType(env.targetWeaponBefore)
            else -> 0
        }
        if (staffType == 2) songId = SONG_CURING
        else if (staffType == 1) songId = SONG_HEALING

        if (songId != -1) {
            efxOverrideBgm(songId, 0x100)
            return songId
        }
        mainBgmPlaying = false
        return -1
    }

    /**
     * Restores the map BGM overridden by [ekrPlayMainBgm], or persists the override during
     * preparations / `BM_FLAG_5` / inactive battle BGM.
     *
     * Partially ported from src/banim-efxsound.c: EkrRestoreBGM (unexercised: hensei and
     * `BM_FLAG_5` persist arm)
     */
    public fun ekrRestoreBgm() {
        if (env.isHensei || env.isBmFlag5Set || !mainBgmPlaying) {
            env.makeBgmOverridePersist()
            return
        }
        env.restoreBgm()
    }

    /** `GetBanimBossBGM`. */
    public fun getBanimBossBgm(charId: Int): Int = when (charId) {
        0x48, 0x4A -> 0x1C // Tirado, Carlyle -> SONG_POWERFUL_FOE
        0x42, 0x43, 0x44 -> 0x1B // O'Neill, Breguet, Bone -> SONG_THE_BATTLE_MUST_BE_WON
        else -> -1
    }

    /** Constants for [EfxSound]. */
    public companion object {
        /** `EFX_HPT_CHANGED`. */
        public const val EFX_HPT_CHANGED: Int = 0

        /** `EFX_HPT_DEFEATED`. */
        public const val EFX_HPT_DEFEATED: Int = 1

        /** `EFX_HPT_NOT_CHANGE`. */
        public const val EFX_HPT_NOT_CHANGE: Int = 2

        /** `ANIM_ROUND_PIERCE`. */
        public const val ANIM_ROUND_PIERCE: Int = 0x0200

        /** `SONG_ATTACK`. */
        public const val SONG_ATTACK: Int = 0x19

        /** `SONG_DEFENSE`. */
        public const val SONG_DEFENSE: Int = 0x1A

        /** `SONG_SACRED_STRENGTH`. */
        public const val SONG_SACRED_STRENGTH: Int = 0x1E

        /** `SONG_IN_THE_COLOSSEUM`. */
        public const val SONG_IN_THE_COLOSSEUM: Int = 0x39

        /** `SONG_CURING`. */
        public const val SONG_CURING: Int = 0x20

        /** `SONG_HEALING`. */
        public const val SONG_HEALING: Int = 0x1F

        /** `SONG_TO_A_HIGHER_PLACE`. */
        public const val SONG_TO_A_HIGHER_PLACE: Int = 0x3A

        /** `SONG_C8`. */
        public const val SONG_C8: Int = 0xC8

        /** `SONG_C9`. */
        public const val SONG_C9: Int = 0xC9

        /** `SONG_CA`. */
        public const val SONG_CA: Int = 0xCA

        /** `SONG_D1`. */
        public const val SONG_D1: Int = 0xD1

        /** `SONG_D2`. */
        public const val SONG_D2: Int = 0xD2

        /** `SONG_D3`. */
        public const val SONG_D3: Int = 0xD3

        /** `SONG_D4`. */
        public const val SONG_D4: Int = 0xD4

        /** `SONG_D5`. */
        public const val SONG_D5: Int = 0xD5

        /** `SONG_D8`. */
        public const val SONG_D8: Int = 0xD8

        /** `SONG_265`; the left side plays the song before it. */
        public const val SONG_265: Int = 0x265

        /** `SONG_263`. */
        public const val SONG_263: Int = 0x263

        /** `SONG_267`. */
        public const val SONG_267: Int = 0x267

        /** `SONG_2CE`. */
        public const val SONG_2CE: Int = 0x2CE

        /** `SONG_3CF`. */
        public const val SONG_3CF: Int = 0x3CF

        /** `gBanimSongTable1`..`8`, each a list per terrain sound type. */
        private val SONG_TABLES = intArrayOf(
            0x08758D20, 0x08758D3C, 0x08758D58, 0x08758D74,
            0x08758E00, 0x08758E8C, 0x08758F18, 0x08758FA4,
        )

        /**
         * The song at [offset] of the list for terrain sound type [soundType] in the game's song
         * table [tableIndex] (`1..8`) of [rom].
         */
        public fun lookupBanimSong(
            rom: RomView,
            tableIndex: Int,
            soundType: Int,
            offset: Int,
        ): Int = rom.u16(rom.u32(SONG_TABLES[tableIndex - 1] + soundType * 4) + offset * 2)

        /**
         * `GetProperAnimSoundLocation` for the sprite list at [offset] of [sprites]: the mean of
         * the objects' horizontal centres, each weighted by its area, relative to the anim's x.
         * An empty list gives `0x7FFFFFFF`.
         *
         * Spec: src/banim-efxsound.c: GetProperAnimSoundLocation.
         */
        internal fun properAnimSoundLocation(sprites: ByteArray, offset: Int): Int {
            fun half(at: Int): Int =
                (sprites[at].toInt() and 0xFF) or ((sprites[at + 1].toInt() and 0xFF) shl 8)
            var at = offset
            // The affine matrices come before the objects.
            if (half(at + 2) == 0xFFFF) at += half(at) * SPRITE_ENTRY_BYTES
            var weighted = 0
            var total = 0
            while (at + SPRITE_ENTRY_BYTES <= sprites.size) {
                val attr0 = half(at)
                val attr1 = half(at + 2)
                if (attr0 == 1 && attr1 == 0) break
                val shapeAndSize = (attr0 ushr 14) * 4 + (attr1 ushr 14)
                val width = SPRITE_WIDTHS[shapeAndSize]
                val area = width * SPRITE_HEIGHTS[shapeAndSize]
                weighted += area * (half(at + 6).toShort() + (width shr 1))
                total += area
                at += SPRITE_ENTRY_BYTES
            }
            return if (total == 0) Int.MAX_VALUE else weighted / total
        }

        private const val SPRITE_ENTRY_BYTES: Int = 12

        /** `gAnimSpriteRotScalePosX`: object widths by shape, then size. */
        private val SPRITE_WIDTHS =
            intArrayOf(8, 16, 32, 64, 16, 32, 32, 64, 8, 8, 16, 32, -1, -1, -1, -1)

        /** `gAnimSpriteRotScalePosY`: object heights by shape, then size. */
        private val SPRITE_HEIGHTS =
            intArrayOf(8, 16, 32, 64, 8, 8, 16, 32, 16, 32, 32, 64, -1, -1, -1, -1)

        private const val TERRAIN_BRIDGE_14: Int = 0x14

        private const val CMD_MAGFCAST_CRITICAL: Int = 47
        private const val CMD_NO_SOUND_59: Int = 59
        private const val CMD_NO_SOUND_80: Int = 80

        /** The male, female and pupil mage animations, whose critical cast is silent. */
        private val QUIET_MAGFCAST = intArrayOf(0x6A, 0x6B, 0x94)

        private const val CHAR_LYON: Int = 0x40
        private const val CHAR_LYON_FINAL: Int = 0x6C
        private const val CHAR_FOMORTIIS: Int = 0xBE
    }
}
