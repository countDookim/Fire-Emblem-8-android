package fe8.game.bm

import gbafe.anim.Anim

/**
 * Battle-animation level-up stat-gain AP effects and panel teardown from
 * `src/banim-efxlvup.c` and `src/banim-ekrlvup.c`: `NewEkrLvupApfx`, `EkrLvupApfxMain`,
 * `EkrLvupApfxEndEach`, `BanimDrawStatupAp`, `EkrLvup_PutWindowOffScreen`, `EkrLvup_ResetScreen`,
 * `EkrLvup_OnEnd`, and `EndEkrLevelUp`.
 */
public object EkrLevelUpFinish {
    /** `EKR_LVUP_UI_BASE` (`0x50` = 80). */
    public const val EKR_LVUP_UI_BASE: Int = 0x50

    /** `OAM2_LAYER(0x3)` mask inside `oam2Base`. */
    public const val OAM2_LAYER_MASK: Int = 0x3 shl 10

    /** `OAM2_LAYER(0x2)` value inside `oam2Base`. */
    public const val OAM2_LAYER_2: Int = 0x2 shl 10

    /** `EKRDRGON_TYPE_DRACO_ZOMBIE`. */
    public const val EKRDRGON_TYPE_DRACO_ZOMBIE: Int = 2

    /** `EKRDRGON_TYPE_DEMON_KING`. */
    public const val EKRDRGON_TYPE_DEMON_KING: Int = 3

    /** State for `ProcScr_EkrLvupApfx` (`0x08759564`). */
    public class ApfxProcState(
        /** `proc->pal` (palette bank index offset). */
        public val pal: Int,
        /** `proc->clock`. */
        public var clock: Int = 0,
    )

    /** State for the teardown callbacks of `ProcScr_EkrLevelup` (`0x0875932C`). */
    public class LevelUpProcState(
        /** `proc->ais_main`. */
        public var aisMain: Anim? = null,
        /** `proc->ais_core`. */
        public var aisCore: Anim? = null,
        /** `proc->timer`. */
        public var timer: Int = 0,
        /** `proc->finished`. */
        public var finished: Boolean = false,
        /** True once the current callback calls `Proc_Break(proc)`. */
        public var broken: Boolean = false,
    )

    /** Platform hooks for `EkrLevelUpFinish`. */
    public interface Env {
        /** `GetBattleAnimArenaFlag()`. */
        public fun isArena(): Boolean = false

        /** `GetBanimDragonStatusType()`. */
        public fun dragonStatusType(): Int = 0

        /** `gEkrLvupApfxUnexist` flag. */
        public var apfxUnexist: Boolean

        /** Decompresses `Img_ManimLevelUpStatGain` to `OBJ_VRAM0 + (chr & 0x3FF) * 0x20`. */
        public fun decompressApfxImg(chr: Int)

        /** Applies `Pal_ManimLevelUp` to OBJ palette bank [bank]. */
        public fun applyApfxPalette(bank: Int)

        /** Copies cycling colors from offset `colorOffset` into palette bank `(0x10 + pal)`. */
        public fun copyApfxCyclePalette(pal: Int, colorOffset: Int)

        /** `Proc_EndEach(ProcScr_EkrLvupApfx)`. */
        public fun endEachApfxProc()

        /** Starts `NewEkrsubAnimeEmulator(x, y, scriptId, type, oam2Base, 0, PROC_TREE_5)`. */
        public fun startStatupEmulator(x: Int, y: Int, scriptId: Int, type: Int, oam2Base: Int)

        /** Starts `ProcScr_eobjLvup` (`0x0875957C`) when `index != 0`. */
        public fun startEobjLvupProc(index: Int, gain: Int)

        /** Sets `gEkrLvupScrollPos1` and `gEkrLvupScrollPos2`. */
        public fun setScrollPositions(pos1: Int, pos2: Int)

        /** Sets `gFaces[0]->yPos`. */
        public fun setFaceYPos(yPos: Int)

        /** Copies `gEfxPal -> PAL_BG(0)`, runs `EfxPalBlackInOut` on `(2,4)` and `(0x13,0xC)`. */
        public fun applyWindowFadePalette(ref: Int)

        /** `EndEkrTerrainfx`. */
        public fun endTerrainFx()

        /** `SetBackgroundMapDataOffset(bg, offset)`. */
        public fun setBgMapDataOffset(bg: Int, offset: Int)

        /** `SetBackgroundScreenSize(bg, size)`. */
        public fun setBgScreenSize(bg: Int, size: Int)

        /** `BG_SetPosition(2, 0, 0)` + `NewEkrTerrainfx`. */
        public fun restartTerrainFxForBattle()

        /** Clears `gBG1TilemapBuffer` and calls `BG_EnableSyncByMask(BG1_SYNC_BIT)`. */
        public fun clearAndSyncBg1()

        /** `EkrGauge_Setup44(mode)`. */
        public fun ekrGaugeSetup44(mode: Int)

        /** Sets `gLCDControlBuffer.bg{0..3}cnt.priority`. */
        public fun setBgPriorities(bg0: Int, bg1: Int, bg2: Int, bg3: Int)

        /** `EndFaceById(0)`. */
        public fun endFace0()

        /** Ends `gpProcEfxPartsofScroll` and `gpProcEfxleveluphb`. */
        public fun endScrollAndHBlankProcs()

        /** Re-enables `efxStatusUnit` (both sides), `efxWeaponIcon`, and `efxHPBarColorChange`. */
        public fun enableBattleHudEffects()

        /** `Proc_End(gpProcEkrLevelup)`. */
        public fun endLevelUpProc()
    }

    private fun lerp(a: Int, b: Int, cur: Int, max: Int): Int = a + ((b - a) * cur) / max

    /**
     * Ported from src/banim-efxlvup.c: NewEkrLvupApfx
     *
     * Loads stat-gain graphics and palettes into banks `pal + 0x10` and `pal + 0x11`, starts
     * `ProcScr_EkrLvupApfx`, and clears `gEkrLvupApfxUnexist`.
     */
    public fun newEkrLvupApfx(env: Env, chr: Int, pal: Int): ApfxProcState {
        env.decompressApfxImg(chr)
        env.applyApfxPalette(pal + 0x10)
        env.applyApfxPalette(pal + 0x11)
        env.apfxUnexist = false
        return ApfxProcState(pal = pal, clock = 0)
    }

    /**
     * Ported from src/banim-efxlvup.c: EkrLvupApfxMain
     *
     * Every 4th tick, advances the 16-step stat-gain palette cycling offset.
     */
    public fun ekrLvupApfxMain(env: Env, proc: ApfxProcState) {
        val clock = ++proc.clock
        if ((clock and 3) != 0) return
        val newColorOffset = (clock shr 2) and 0xF
        env.copyApfxCyclePalette(proc.pal, newColorOffset)
    }

    /**
     * Ported from src/banim-efxlvup.c: EkrLvupApfxEndEach
     *
     * Ends all `ProcScr_EkrLvupApfx` instances and sets `gEkrLvupApfxUnexist = true`.
     */
    public fun ekrLvupApfxEndEach(env: Env) {
        env.endEachApfxProc()
        env.apfxUnexist = true
    }

    /**
     * Partially ported from src/banim-efxlvup.c: BanimDrawStatupAp
     * (unexercised: negative `gain < 0` arm).
     *
     * Starts the arrow sub-anim emulator and, when `index != 0`, spawns `ProcScr_eobjLvup`.
     */
    public fun banimDrawStatupAp(
        env: Env,
        chr: Int,
        pal: Int,
        x: Int,
        y: Int,
        index: Int,
        gain: Int,
    ) {
        val oam2 = (pal shl 12) or (chr or 0x400)
        env.startStatupEmulator(x - 0x12, y - 0x04, 1, 0, oam2)
        if (index == 0) return
        env.startEobjLvupProc(index, gain)
    }

    /**
     * Ported from src/banim-ekrlvup.c: EkrLvup_PutWindowOffScreen
     *
     * Slides the level-up box and face off-screen while fading BG rows back to `0` over 9 ticks.
     */
    public fun ekrLvupPutWindowOffScreen(env: Env, proc: LevelUpProcState) {
        val scroll = lerp(0, 0x90, proc.timer, 8)
        val pos = lerp(0, -EKR_LVUP_UI_BASE, proc.timer, 8)
        val pal = lerp(8, 0, proc.timer, 8)

        env.setScrollPositions(scroll, scroll)
        env.setFaceYPos(EKR_LVUP_UI_BASE - pos)
        env.applyWindowFadePalette(pal)

        if (++proc.timer > 8) {
            proc.timer = 0
            proc.broken = true
        }
    }

    /**
     * Partially ported from src/banim-ekrlvup.c: EkrLvup_ResetScreen
     * (unexercised: arena, `EKRDRGON_TYPE_DEMON_KING`, and `EKRDRGON_TYPE_DRACO_ZOMBIE` arms).
     *
     * Restores battle terrain FX, BG offsets/sizes/priorities, anim layer 2, gauge mode 0,
     * clears BG1, and ends face slot 0.
     */
    public fun ekrLvupResetScreen(env: Env, proc: LevelUpProcState) {
        val restoreTerrain = !env.isArena() && env.dragonStatusType() != EKRDRGON_TYPE_DEMON_KING
        if (restoreTerrain) {
            env.endTerrainFx()
        }

        env.setBgMapDataOffset(0, 0x6000)
        env.setBgMapDataOffset(1, 0x6800)
        env.setBgMapDataOffset(2, 0x7000)
        env.setBgScreenSize(1, 0)
        env.setBgScreenSize(2, 0)

        if (restoreTerrain) {
            env.restartTerrainFxForBattle()
        }

        proc.aisMain?.let { it.oam2Base = (it.oam2Base and OAM2_LAYER_MASK.inv()) or OAM2_LAYER_2 }
        proc.aisCore?.let { it.oam2Base = (it.oam2Base and OAM2_LAYER_MASK.inv()) or OAM2_LAYER_2 }

        env.clearAndSyncBg1()
        env.ekrGaugeSetup44(0)

        if (env.dragonStatusType() == EKRDRGON_TYPE_DRACO_ZOMBIE) {
            env.setBgPriorities(0, 1, 3, 2)
        } else {
            env.setBgPriorities(0, 1, 2, 3)
        }

        env.endFace0()
        proc.broken = true
    }

    /**
     * Ported from src/banim-ekrlvup.c: EkrLvup_OnEnd
     *
     * Ends scroll and HBlank procs, re-enables battle HUD effects, and marks `proc.finished`.
     */
    public fun ekrLvupOnEnd(env: Env, proc: LevelUpProcState) {
        env.endScrollAndHBlankProcs()
        env.enableBattleHudEffects()
        proc.finished = true
    }

    /**
     * Ported from src/banim-ekrlvup.c: EndEkrLevelUp
     *
     * Terminates `gpProcEkrLevelup`.
     */
    public fun endEkrLevelUp(env: Env) {
        env.endLevelUpProc()
    }
}
