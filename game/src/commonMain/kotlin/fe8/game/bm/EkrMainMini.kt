package fe8.game.bm

import gbafe.anim.Anim

/**
 * Mini battle-animation driver (`src/banim-ekrmainmini.c`) used by the title-idle Class Reel:
 * `NewEkrUnitMainMini`, `EndEkrMainMini`, `EkrMainMini_Loop`, `EkrMainMini_InitAnim`,
 * `EkrMainMini_UpdateAnim`, `EkrMainMini_ExecCommands`, `NewEfxAnimeDrvProc`, and
 * `EndEfxAnimeDrvProc`.
 */
public object EkrMainMini {
    /** `ANIM_BIT3_COMMAND` flag. */
    public const val ANIM_BIT3_COMMAND: Int = 1 shl 0

    /** `ANIM_BIT3_FRAME` flag. */
    public const val ANIM_BIT3_FRAME: Int = 1 shl 1

    /** `ANIM_BIT3_HIT_EFFECT_APPLIED` flag. */
    public const val ANIM_BIT3_HIT_EFFECT_APPLIED: Int = 1 shl 2

    /** `ANIM_CMD_WAIT_01`. */
    public const val ANIM_CMD_WAIT_01: Int = 0x01

    /** `ANIM_CMD_WAIT_04`. */
    public const val ANIM_CMD_WAIT_04: Int = 0x04

    /** `ANIM_CMD_WAIT_0D`. */
    public const val ANIM_CMD_WAIT_0D: Int = 0x0D

    /** `ANIM_CMD_WAIT_18`. */
    public const val ANIM_CMD_WAIT_18: Int = 0x18

    /** `ANIM_BIT2_STOP`. */
    public const val ANIM_BIT2_STOP: Int = 1 shl 3

    /** State descriptor matching `struct EkrMainMiniDesc`. */
    public class Desc(
        /** `desc->bid`. */
        public var bid: Int = 0,
        /** `desc->round_type`. */
        public var roundType: Int = 0,
        /** `desc->x`. */
        public var x: Int = 0,
        /** `desc->y`. */
        public var y: Int = 0,
        /** `desc->oam2_chr`. */
        public var oam2Chr: Int = 0,
        /** `desc->oam2_pal`. */
        public var oam2Pal: Int = 0,
        /** `desc->pos`. */
        public var pos: Int = 0,
        /** `desc->valid`. */
        public var valid: Int = 0,
        /** `desc->img_sheet`. */
        public var imgSheet: Int = 0,
        /** `desc->anim1`. */
        public var anim1: Anim? = null,
        /** `desc->anim2`. */
        public var anim2: Anim? = null,
        /** True once `Proc_Start(ProcScr_EkrUnitMainMini)` is active. */
        public var procActive: Boolean = false,
        /** True while blocking on `C01`. */
        public var blocking: Boolean = false,
    )

    /** Platform hooks for `EkrMainMini`. */
    public interface Env {
        /** `AnimClearAll()`. */
        public fun animClearAll()

        /** Starts `ProcScr_EfxAnimeDrv` on `PROC_TREE_4`. */
        public fun startAnimeDrvProc()

        /** Ends `gpProcEfxAnimeDrv`. */
        public fun endAnimeDrvProc()

        /** Starts `ProcScr_EkrUnitMainMini` on `PROC_TREE_4`. */
        public fun startUnitMainMiniProc(desc: Desc)

        /** Ends `desc->proc`. */
        public fun endUnitMainMiniProc(desc: Desc)

        /** `AnimCreate(script, priority)` for slot [layer] (`0` front, `1` back). */
        public fun createAnimForMini(desc: Desc, layer: Int): Anim

        /** `AnimDelete(anim)`. */
        public fun deleteAnim(anim: Anim?)

        /** Reloads graphics, palette, and script buffers for `desc->bid`. */
        public fun loadMiniBanimAssets(desc: Desc)

        /** `NewEkrChienCHR(anim)` when `anim->pImgSheet != desc->img_sheet`. */
        public fun registerChienChr(anim: Anim)

        /** `EkrMainMini_C01_Blocking(anim)`. */
        public fun onCommand01Blocking(desc: Desc, anim: Anim) {}

        /** `EkrMainMini_C0D_ExecNextRoundAfterAttack(anim)`. */
        public fun onCommand0DNextRound(desc: Desc, anim: Anim) {}
    }

    /**
     * Ported from src/banim-ekrmainmini.c: NewEfxAnimeDrvProc
     *
     * Starts `ProcScr_EfxAnimeDrv` on `PROC_TREE_4` and clears all active anim slots.
     */
    public fun newEfxAnimeDrvProc(env: Env) {
        env.startAnimeDrvProc()
        env.animClearAll()
    }

    /**
     * Ported from src/banim-ekrmainmini.c: EndEfxAnimeDrvProc
     *
     * Ends `gpProcEfxAnimeDrv`.
     */
    public fun endEfxAnimeDrvProc(env: Env) {
        env.endAnimeDrvProc()
    }

    /**
     * Ported from src/banim-ekrmainmini.c: NewEkrUnitMainMini
     *
     * Starts `ProcScr_EkrUnitMainMini`, initializes both front/back anims, and marks `desc.valid`.
     */
    public fun newEkrUnitMainMini(env: Env, desc: Desc) {
        env.startUnitMainMiniProc(desc)
        ekrMainMiniInitAnim(env, desc)
        desc.procActive = true
        desc.valid = 1
    }

    /**
     * Ported from src/banim-ekrmainmini.c: EndEkrMainMini
     *
     * Deletes both front/back anims, clears their pointers, and ends `desc->proc`.
     */
    public fun endEkrMainMini(env: Env, desc: Desc) {
        env.deleteAnim(desc.anim1)
        env.deleteAnim(desc.anim2)
        desc.anim1 = null
        desc.anim2 = null
        env.endUnitMainMiniProc(desc)
        desc.procActive = false
        desc.valid = 0
    }

    /**
     * Ported from src/banim-ekrmainmini.c: EkrMainMini_Loop
     *
     * Executes queued commands for both `desc.anim1` and `desc.anim2`.
     */
    public fun ekrMainMiniLoop(env: Env, desc: Desc) {
        desc.anim1?.let { ekrMainMiniExecCommands(env, desc, it) }
        desc.anim2?.let { ekrMainMiniExecCommands(env, desc, it) }
    }

    /**
     * Ported from src/banim-ekrmainmini.c: EkrMainMini_InitAnim
     *
     * Loads assets and creates both front and back anim slots for [desc].
     */
    public fun ekrMainMiniInitAnim(env: Env, desc: Desc) {
        env.loadMiniBanimAssets(desc)
        val a1 = env.createAnimForMini(desc, 0)
        val a2 = env.createAnimForMini(desc, 1)
        val oam2 = (desc.oam2Pal shl 12) or (desc.oam2Chr and 0x3FF)
        a1.xPosition = desc.x
        a1.yPosition = desc.y
        a1.oam2Base = oam2
        a2.xPosition = desc.x
        a2.yPosition = desc.y
        a2.oam2Base = oam2
        desc.anim1 = a1
        desc.anim2 = a2
    }

    /**
     * Ported from src/banim-ekrmainmini.c: EkrMainMini_UpdateAnim
     *
     * Reloads assets and updates script/position/OAM2 for the active mini anim pair.
     */
    public fun ekrMainMiniUpdateAnim(env: Env, desc: Desc) {
        env.loadMiniBanimAssets(desc)
        val oam2 = (desc.oam2Pal shl 12) or (desc.oam2Chr and 0x3FF)
        desc.anim1?.let {
            it.xPosition = desc.x
            it.yPosition = desc.y
            it.oam2Base = oam2
        }
        desc.anim2?.let {
            it.xPosition = desc.x
            it.yPosition = desc.y
            it.oam2Base = oam2
        }
    }

    /**
     * Partially ported from src/banim-ekrmainmini.c: EkrMainMini_ExecCommands
     * (unexercised: command opcodes other than `C01`, `C0D`, `FRAME` sheet swap).
     *
     * Drains queued command bytes on [anim], dispatches `C01`/`C0D`, and registers deferred
     * sheet graphics when `ANIM_BIT3_FRAME` is set with a new sheet pointer.
     */
    public fun ekrMainMiniExecCommands(env: Env, desc: Desc, anim: Anim) {
        if ((anim.state3 and ANIM_BIT3_COMMAND) != 0) {
            for (i in 0 until anim.commandQueueSize) {
                when (anim.commandQueue[i].toInt() and 0xFF) {
                    ANIM_CMD_WAIT_01 -> env.onCommand01Blocking(desc, anim)
                    ANIM_CMD_WAIT_0D -> env.onCommand0DNextRound(desc, anim)
                }
            }
            anim.commandQueueSize = 0
            anim.state3 = anim.state3 and ANIM_BIT3_COMMAND.inv()
        }
        if ((anim.state3 and ANIM_BIT3_FRAME) != 0) {
            if (anim.pImgSheet != 0 && anim.pImgSheet != desc.imgSheet) {
                env.registerChienChr(anim)
                desc.imgSheet = anim.pImgSheet
            }
            anim.state3 = anim.state3 and ANIM_BIT3_FRAME.inv()
        }
    }
}
