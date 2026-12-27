package fe8.game.bm

import gbafe.anim.Anim

/**
 * Mini battle-animation blocking/round-loop commands and battle-platform terrain loader from
 * `src/banim-ekrmainmini.c`: `EkrMainMini_C01_Blocking`, `EkrMainMini_C0D_ExecNextRoundAfterAttack`,
 * `EkrMainMini_CheckBlocking`, `EkrMainMini_EndBlock`, `NewEkrTerrainfx`, `EndEkrTerrainfx`,
 * `EkrTerrainfx_PutTiles`, and `BanimCopyBgTM`.
 */
public object EkrTerrainFx {
    /** `ANIM_BIT3_HIT_EFFECT_APPLIED`. */
    public const val ANIM_BIT3_HIT_EFFECT_APPLIED: Int = 1 shl 2

    /** `EKR_DISTANCE_CLOSE`. */
    public const val EKR_DISTANCE_CLOSE: Int = 0

    /** `EKR_DISTANCE_FAR`. */
    public const val EKR_DISTANCE_FAR: Int = 1

    /** `EKR_DISTANCE_FARFAR`. */
    public const val EKR_DISTANCE_FARFAR: Int = 2

    /** `EKR_DISTANCE_MONOCOMBAT`. */
    public const val EKR_DISTANCE_MONOCOMBAT: Int = 3

    /** `EKR_DISTANCE_PROMOTION`. */
    public const val EKR_DISTANCE_PROMOTION: Int = 4

    /** Descriptor matching `struct EkrTerrainfxDesc`. */
    public class TerrainDesc(
        /** `desc->distance`. */
        public var distance: Int = 0,
        /** `desc->bg_index` (`-1` means OBJ/sprite-backed platform). */
        public var bgIndex: Int = -1,
        /** `desc->terrain_l`. */
        public var terrainL: Int = 0,
        /** `desc->terrain_r`. */
        public var terrainR: Int = 0,
        /** `desc->pal_l`. */
        public var palL: Int = 0,
        /** `desc->pal_r`. */
        public var palR: Int = 0,
        /** `desc->chr_l`. */
        public var chrL: Int = 0,
        /** `desc->chr_r`. */
        public var chrR: Int = 0,
        /** True once `desc->proc1` is started. */
        public var proc1Active: Boolean = false,
        /** True once `desc->proc2` is started. */
        public var proc2Active: Boolean = false,
    )

    /** Platform hooks for `EkrTerrainFx`. */
    public interface Env {
        /** `GetAISLayerId(anim)`. */
        public fun aisLayerId(anim: Anim): Int = if ((anim.state2 and (1 shl 8)) == 0) 0 else 1

        /** Switches `desc->anim1`/`anim2` to the next round's frame pointers. */
        public fun applyNextRoundFrame(desc: EkrMainMini.Desc, anim: Anim)

        /** `NewEkrChienCHR(anim)`. */
        public fun registerChienChr(anim: Anim)

        /** Loads platform graphics/palettes and spawns `proc1`/`proc2` for `bg_index == -1`. */
        public fun startTerrainProcs(desc: TerrainDesc)

        /** Ends `desc->proc1` and `desc->proc2`. */
        public fun endTerrainProcs(desc: TerrainDesc)

        /** Calls `EfxTmCpyExt` for `EkrTerrainfx_PutTiles` / `BanimCopyBgTM`. */
        public fun copyBgTm(dstOffset: Int, width: Int, height: Int)
    }

    /**
     * Ported from src/banim-ekrmainmini.c: EkrMainMini_C01_Blocking
     *
     * Sets `anim.nextRoundId = -2` until `ANIM_BIT3_HIT_EFFECT_APPLIED` is set, then clears
     * the blocking state and resets `nextRoundId = 0`.
     */
    public fun c01Blocking(anim: Anim) {
        anim.nextRoundId = -2
        if ((anim.state3 and ANIM_BIT3_HIT_EFFECT_APPLIED) != 0) {
            anim.state3 = anim.state3 and ANIM_BIT3_HIT_EFFECT_APPLIED
            anim.nextRoundId = 0
            anim.pScrCurrent += 4
        }
    }

    /**
     * Ported from src/banim-ekrmainmini.c: EkrMainMini_C0D_ExecNextRoundAfterAttack
     *
     * For layer-0 anims, advances `desc` to the next round frame and triggers `NewEkrChienCHR`
     * when the sheet pointer changes.
     */
    public fun c0dExecNextRound(env: Env, desc: EkrMainMini.Desc, anim: Anim) {
        if (env.aisLayerId(anim) != 0) return
        env.applyNextRoundFrame(desc, anim)
        if (desc.imgSheet != anim.pImgSheet) {
            env.registerChienChr(anim)
            desc.imgSheet = anim.pImgSheet
        }
    }

    /**
     * Ported from src/banim-ekrmainmini.c: EkrMainMini_CheckBlocking
     *
     * Returns true when `desc.anim1` is currently blocked on `C01` (`nextRoundId == -2`).
     */
    public fun checkBlocking(desc: EkrMainMini.Desc): Boolean =
        desc.anim1?.nextRoundId == -2

    /**
     * Ported from src/banim-ekrmainmini.c: EkrMainMini_EndBlock
     *
     * Releases the `C01` block by setting `ANIM_BIT3_HIT_EFFECT_APPLIED` on both anims.
     */
    public fun endBlock(desc: EkrMainMini.Desc) {
        desc.anim1?.let { it.state3 = it.state3 or ANIM_BIT3_HIT_EFFECT_APPLIED }
        desc.anim2?.let { it.state3 = it.state3 or ANIM_BIT3_HIT_EFFECT_APPLIED }
    }

    /**
     * Ported from src/banim-ekrmainmini.c: NewEkrTerrainfx
     *
     * Starts sprite-backed platform procs when `desc.bgIndex == -1`, or copies BG tiles otherwise.
     */
    public fun newEkrTerrainFx(env: Env, desc: TerrainDesc) {
        if (desc.bgIndex == -1) {
            env.startTerrainProcs(desc)
            desc.proc1Active = true
            desc.proc2Active = true
        } else {
            putTiles(env, desc)
        }
    }

    /**
     * Ported from src/banim-ekrmainmini.c: EndEkrTerrainfx
     *
     * Ends both terrain procs when `desc.bgIndex == -1`.
     */
    public fun endEkrTerrainFx(env: Env, desc: TerrainDesc) {
        if (desc.bgIndex == -1) {
            if (desc.proc1Active || desc.proc2Active) {
                env.endTerrainProcs(desc)
                desc.proc1Active = false
                desc.proc2Active = false
            }
        }
    }

    /**
     * Transcribed from src/banim-ekrmainmini.c: EkrTerrainfx_PutTiles
     * (not verified: BG2 path `bg_index != -1` is unexercised in `ram_trace_title_idle_reel`).
     *
     * Copies the left and right battle-platform tilemaps for `desc.distance`.
     */
    public fun putTiles(env: Env, desc: TerrainDesc) {
        val (offsetA, offsetB) = when (desc.distance) {
            EKR_DISTANCE_CLOSE, EKR_DISTANCE_PROMOTION -> 33 to 48
            EKR_DISTANCE_FAR -> 29 to 48
            else -> 3 to 48
        }
        env.copyBgTm(offsetA, 0xF, 5)
        env.copyBgTm(offsetB, 0xF, 5)
    }

    /**
     * Transcribed from src/banim-ekrmainmini.c: BanimCopyBgTM
     * (not verified: BG2 path `bg_index != -1` is unexercised in `ram_trace_title_idle_reel`).
     *
     * Copies one side's platform tilemap using the exact distance/position offset table.
     */
    public fun banimCopyBgTm(env: Env, distance: Int, position: Int) {
        val offset = when (distance) {
            EKR_DISTANCE_CLOSE, EKR_DISTANCE_PROMOTION -> if (position == 0) 33 else 48
            EKR_DISTANCE_FAR -> if (position == 0) 29 else 48
            else -> if (position == 0) 3 else 48
        }
        env.copyBgTm(0x35A + offset, 0xF, 5)
    }
}
