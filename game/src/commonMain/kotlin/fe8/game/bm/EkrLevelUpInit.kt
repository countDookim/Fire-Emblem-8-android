package fe8.game.bm

import gbafe.anim.Anim

/**
 * Battle-animation level-up initialization functions from `src/banim-ekrlvup.c`:
 * `NewEkrLevelup`, `EkrLvup_OnPrepare`, `EkrLvup_InitScreen`, `EkrLvup_InitLevelUpBox`,
 * `EkrLvup_SetBgs`, `EkrLvup_InitPalette`, `EkrLvup_InitStatusText`, and `EkrLvup_DrawUnitName`.
 */
public object EkrLevelUpInit {
    /** `EKR_DISTANCE_PROMOTION`. */
    public const val EKR_DISTANCE_PROMOTION: Int = 4

    /** `EKR_LVUP_UI_BASE` (`0x50` = 80). */
    public const val EKR_LVUP_UI_BASE: Int = 0x50

    /** `EKRLVUP_STAT_MAX` (`8`). */
    public const val EKRLVUP_STAT_MAX: Int = 8

    /** `OAM2_LAYER(0x3)` mask inside `oam2Base`. */
    public const val OAM2_LAYER_MASK: Int = 0x3 shl 10

    /** `EKRDRGON_TYPE_DRACO_ZOMBIE`. */
    public const val EKRDRGON_TYPE_DRACO_ZOMBIE: Int = 2

    /** `EKRDRGON_TYPE_DEMON_KING`. */
    public const val EKRDRGON_TYPE_DEMON_KING: Int = 3

    /** State for `ProcScr_EkrLevelup` (`0x0875932C`). */
    public class ProcState(
        /** `proc->ais_main`. */
        public var aisMain: Anim? = null,
        /** `proc->ais_core`. */
        public var aisCore: Anim? = null,
        /** `proc->is_promotion`. */
        public var isPromotion: Boolean = false,
        /** `proc->timer`. */
        public var timer: Int = 0,
        /** `proc->finished`. */
        public var finished: Boolean = false,
        /** `proc->unk_44`. */
        public var unk44: Int = 0,
        /** `proc->unk_48`. */
        public var unk48: Int = 0,
        /** `proc->unk_4C`. */
        public var unk4C: Int = 0,
        /** `proc->unk_50`. */
        public var unk50: Int = 0,
        /** True once the current callback calls `Proc_Break(proc)`. */
        public var broken: Boolean = false,
    )

    /** Snapshot of the unit stats read by `EkrLvup_InitStatusText`. */
    public class UnitStatSnapshot(
        /** `unit->level` / `bunit2->levelPrevious`. */
        public val levelPrevious: Int,
        /** Base stats in `EKRLVUP_STAT_*` order: HP, POW, SKL, SPD, LCK, DEF, RES, CON. */
        public val baseStats: IntArray,
        /** Stat changes (`changeHP..changeCon`). */
        public val statChanges: IntArray,
        /** `unit->pCharacterData->portraitId`. */
        public val portraitId: Int,
        /** `unit->pClassData->nameTextId`. */
        public val classNameTextId: Int,
        /** `UnitHasMagicRank(unit)`. */
        public val hasMagicRank: Boolean,
    )

    /** Platform hooks for `EkrLevelUpInit`. */
    public interface Env {
        /** `gEkrDistanceType`. */
        public fun distanceType(): Int = 0

        /** `GetAnimAnotherSide(ais)`. */
        public fun animAnotherSide(ais: Anim): Anim

        /** `GetAnimPosition(ais)` (`0` left, `1` right). */
        public fun animPosition(ais: Anim): Int = 1

        /** `GetBattleAnimArenaFlag()`. */
        public fun isArena(): Boolean = false

        /** `GetBanimDragonStatusType()`. */
        public fun dragonStatusType(): Int = 0

        /** `gEkrInitPosReal`. */
        public fun initPosReal(): Int = 0

        /** Reads the leveling unit's stat snapshot (`isRight = proc.aisMain != null`). */
        public fun levelUpUnitStats(isRight: Boolean): UnitStatSnapshot

        /** `NewEfxSpellCast()`. */
        public fun newEfxSpellCast()

        /** `NewEfxLvupOBJ2(ais, x, y)`. */
        public fun newEfxLvupObj2(ais: Anim?, x: Int, y: Int)

        /** `NewEfxLvupBG2(ais)`. */
        public fun newEfxLvupBg2(ais: Anim?)

        /** `NewEfxLvupBGCOL(ais)`. */
        public fun newEfxLvupBgCol(ais: Anim?)

        /** `NewEfxlvupbg(ais)`. */
        public fun newEfxLvupBg(ais: Anim?)

        /** `RegisterEfxSpellCastEnd()`. */
        public fun registerEfxSpellCastEnd()

        /** Records `CpuFastFill(0, bgTilemap, 0x800)` + `RegisterDataMove` calls. */
        public fun clearAndMoveBgTilemaps()

        /** `NewEkrTerrainfx(buf)` setting layer 3 on both terrain procs. */
        public fun startTerrainFx()

        /** Sets `gLCDControlBuffer.bg{0..3}cnt.priority`. */
        public fun setBgPriorities(bg0: Int, bg1: Int, bg2: Int, bg3: Int)

        /** Sets `gEkrLvupScrollPos1` and `gEkrLvupScrollPos2`. */
        public fun setLvupScrollPositions(pos1: Int, pos2: Int)

        /** `BG_SetPosition(bg, x, y)`. */
        public fun setBgPosition(bg: Int, x: Int, y: Int)

        /** `SetBackgroundMapDataOffset(bg, offset)`. */
        public fun setBgMapDataOffset(bg: Int, offset: Int)

        /** `SetBackgroundScreenSize(bg, size)`. */
        public fun setBgScreenSize(bg: Int, size: Int)

        /** Starts `ProcScr_EfxPartsofScroll` and `ProcScr_Efxleveluphb` + `EfxUpdatePartsofScroll`. */
        public fun startScrollAndHBlankProcs()

        /** `EkrGauge_Setup44(mode)`. */
        public fun ekrGaugeSetup44(mode: Int)

        /** Disables `efxStatusUnit` (both sides), `efxWeaponIcon`, and `efxHPBarColorChange`. */
        public fun disableBattleHudEffects()

        /** `SetWinEnable(0, 0, 0)` + `SetDefaultColorEffects()`. */
        public fun resetWindowsAndBlend()

        /** Loads level-up box frame and AP gfx/palettes into VRAM and palette RAM. */
        public fun loadLevelUpBoxAndApGfx()

        /** Starts portrait face slot 0 at `(0xBC, EKR_LVUP_UI_BASE)` with `yPos = 0xA0`. */
        public fun startUnitFace(portraitId: Int, x: Int, y: Int, disp: Int, yPos: Int)

        /** `SetPrimaryHBlankHandler(EkrLvupHBlank)`. */
        public fun setPrimaryHBlankHandler()

        /** `BG_EnableSyncByMask(mask)`. */
        public fun enableBgSync(mask: Int)

        /** `EnablePaletteSync()`. */
        public fun enablePaletteSync()

        /** `CpuFastCopy(PAL_BG(0), gEfxPal, 0x400)`. */
        public fun backupBgPalette()

        /** Writes `gEkrLvupPreLevel` and `gEkrLvupPostLevel`. */
        public fun setLevels(preLevel: Int, postLevel: Int)

        /** Writes `gEkrLvupBaseStatus[i]` and `gEkrLvupPostStatus[i]`. */
        public fun setStat(index: Int, baseValue: Int, postValue: Int)

        /** Initializes `gBanimFont` and draws stat labels, values, class, and `Lv`. */
        public fun drawInitialStatusTexts(snapshot: UnitStatSnapshot, preLevel: Int)

        /** Draws `gpEkrLvupUnit->pClassData->nameTextId` into BG2 tilemap `(2, 7)`. */
        public fun drawUnitNameText(nameTextId: Int, tileX: Int, tileY: Int)
    }

    /**
     * Partially ported from src/banim-ekrlvup.c: NewEkrLevelup
     * (unexercised: `EKR_DISTANCE_PROMOTION` arm).
     *
     * Starts `ProcScr_EkrLevelup`, binding `ais_main`, `ais_core`, and resetting timer/finished.
     */
    public fun newEkrLevelup(env: Env, ais: Anim): ProcState = ProcState(
        aisMain = ais,
        aisCore = env.animAnotherSide(ais),
        isPromotion = env.distanceType() == EKR_DISTANCE_PROMOTION,
        timer = 0,
        finished = false,
    )

    /**
     * Partially ported from src/banim-ekrlvup.c: EkrLvup_OnPrepare
     * (unexercised: `is_promotion == true` early break).
     *
     * Sequences spell cast, `efxLvupOBJ2` (tick 1), `efxLvupBG2`/`BGCOL` (tick 25),
     * `Efxlvupbg` (tick 59), spell-cast end (tick 73), and breaks on tick 83.
     */
    public fun ekrLvupOnPrepare(env: Env, proc: ProcState) {
        if (proc.isPromotion) {
            proc.broken = true
            return
        }
        when (++proc.timer) {
            1 -> {
                env.newEfxSpellCast()
                env.newEfxLvupObj2(proc.aisMain, 0x78, 0x58)
            }
            25 -> {
                env.newEfxLvupBg2(proc.aisMain)
                env.newEfxLvupBgCol(proc.aisMain)
            }
            59 -> env.newEfxLvupBg(proc.aisMain)
            73 -> env.registerEfxSpellCastEnd()
            83 -> {
                proc.timer = 0
                proc.broken = true
            }
        }
    }

    /**
     * Partially ported from src/banim-ekrlvup.c: EkrLvup_InitScreen
     * (unexercised: `FARFAR`, arena, `EKRDRGON_TYPE_DRACO_ZOMBIE`, and `EKRDRGON_TYPE_DEMON_KING`).
     *
     * Clears BG1/BG2 tilemaps, starts terrain FX, moves both units to layer 3, configures BG
     * priorities/offsets/screen sizes, starts scroll + HBlank procs, and resets windows/blend.
     */
    public fun ekrLvupInitScreen(env: Env, proc: ProcState) {
        env.clearAndMoveBgTilemaps()

        if (!env.isArena() && env.dragonStatusType() != EKRDRGON_TYPE_DEMON_KING) {
            env.startTerrainFx()
        }

        proc.aisMain?.let { it.oam2Base = (it.oam2Base and OAM2_LAYER_MASK.inv()) or OAM2_LAYER_MASK }
        proc.aisCore?.let { it.oam2Base = (it.oam2Base and OAM2_LAYER_MASK.inv()) or OAM2_LAYER_MASK }

        if (env.dragonStatusType() == EKRDRGON_TYPE_DRACO_ZOMBIE) {
            proc.aisCore?.let {
                it.oam2Base = (it.oam2Base and OAM2_LAYER_MASK.inv()) or (0x2 shl 10)
            }
            env.setBgPriorities(2, 1, 0, 2)
        } else {
            env.setBgPriorities(2, 1, 0, 3)
        }

        env.setLvupScrollPositions(0x90, 0x90)
        env.setBgPosition(2, 0, 8)
        env.setBgPosition(1, 0, 8)
        env.setBgMapDataOffset(0, 0x6000)
        env.setBgMapDataOffset(1, 0x6800)
        env.setBgMapDataOffset(2, 0x5000)
        env.setBgScreenSize(1, 1)
        env.setBgScreenSize(2, 1)

        env.startScrollAndHBlankProcs()
        env.ekrGaugeSetup44(2)
        env.disableBattleHudEffects()
        env.resetWindowsAndBlend()
        proc.broken = true
    }

    /**
     * Ported from src/banim-ekrlvup.c: EkrLvup_InitLevelUpBox
     *
     * Loads box/AP graphics, sets `timer = EKR_LVUP_UI_BASE`, starts portrait face 0, and calls
     * [ekrLvupInitStatusText].
     */
    public fun ekrLvupInitLevelUpBox(env: Env, proc: ProcState) {
        env.loadLevelUpBoxAndApGfx()
        env.enablePaletteSync()
        proc.timer = EKR_LVUP_UI_BASE

        val isRight = proc.aisMain?.let { env.animPosition(it) != 0 } ?: true
        val snapshot = env.levelUpUnitStats(isRight)
        env.startUnitFace(snapshot.portraitId, 0xBC, EKR_LVUP_UI_BASE, 0x1042, 0xA0)
        ekrLvupInitStatusText(env, proc)
        proc.broken = true
    }

    /**
     * Ported from src/banim-ekrlvup.c: EkrLvup_SetBgs
     *
     * Installs `EkrLvupHBlank`, enables BG0/BG1/BG2 sync, and schedules palette sync.
     */
    public fun ekrLvupSetBgs(env: Env, proc: ProcState) {
        env.setPrimaryHBlankHandler()
        env.enableBgSync(1 shl 0)
        env.enableBgSync(1 shl 2)
        env.enableBgSync(1 shl 1)
        env.enablePaletteSync()
        proc.broken = true
    }

    /**
     * Ported from src/banim-ekrlvup.c: EkrLvup_InitPalette
     *
     * Waits until `++proc.timer > EKR_LVUP_UI_BASE`, resets scroll velocities (`unk_44..50`),
     * backs up `PAL_BG(0..15)` into `gEfxPal`, and breaks.
     */
    public fun ekrLvupInitPalette(env: Env, proc: ProcState) {
        if (++proc.timer > EKR_LVUP_UI_BASE) {
            proc.timer = 0
            proc.unk44 = 0
            proc.unk48 = 0
            proc.unk4C = -2
            proc.unk50 = -4
            env.backupBgPalette()
            proc.broken = true
        }
    }

    /**
     * Partially ported from src/banim-ekrlvup.c: EkrLvup_InitStatusText
     * (unexercised: `is_promotion == true` and `ais_main == NULL` arms).
     *
     * Populates pre/post level and stat arrays and draws the initial status text entries.
     */
    public fun ekrLvupInitStatusText(env: Env, proc: ProcState) {
        val snapshot = env.levelUpUnitStats(isRight = proc.aisMain != null)
        val preLevel = snapshot.levelPrevious
        val postLevel = if (proc.isPromotion) 1 else preLevel + 1
        env.setLevels(preLevel, postLevel)
        for (i in 0 until EKRLVUP_STAT_MAX) {
            val base = snapshot.baseStats[i]
            val post = if (proc.isPromotion) base else base + snapshot.statChanges[i]
            env.setStat(i, base, post)
        }
        env.drawInitialStatusTexts(snapshot, preLevel)
    }

    /**
     * Transcribed from src/banim-ekrlvup.c: EkrLvup_DrawUnitName
     * (not verified: promotion-only callback, unexercised in `ram_trace_prologue_levelup_anim`).
     *
     * Draws the leveling unit's class name text at BG2 tile `(2, 7)`.
     */
    public fun ekrLvupDrawUnitName(env: Env, proc: ProcState) {
        val snapshot = env.levelUpUnitStats(isRight = proc.aisMain != null)
        env.drawUnitNameText(snapshot.classNameTextId, 2, 7)
    }
}
