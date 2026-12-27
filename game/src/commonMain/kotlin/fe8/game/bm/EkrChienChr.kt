package fe8.game.bm

import gbafe.anim.Anim

/**
 * Deferred AIS sheet graphics loader, palette selection, and battle-animation frame reloader
 * from `src/banim-ekrmain.c`: `NewEkrChienCHR`, `EkrChienCHRMain`, `RegisterAISSheetGraphics`,
 * `ApplyBanimUniquePalette`, `GetBanimPalette`, `UpdateBanimFrame`, and `GetAISLayerId`.
 */
public object EkrChienChr {
    /** Left battle unit position (`EKR_POS_L` / `POS_L`). */
    public const val POS_L: Int = 0

    /** Right battle unit position (`EKR_POS_R` / `POS_R`). */
    public const val POS_R: Int = 1

    /** Base address of OBJ character VRAM (`0x06010000`). */
    public const val OBJ_VRAM0: Int = 0x06010000

    /** Byte size of one battle-animation image sheet (`0x2000`). */
    public const val SHEET_SIZE: Int = 0x2000

    /** Offset of the loaded marker inside `gBanimOaml` / `gBanimOamr2` (`0x57F0 / 4`). */
    public const val OAM_LOADED_WORD_INDEX: Int = 0x57F0 / 4

    /** `ANIM_BIT2_FRONT_FRAME` (`1 shl 8`). */
    public const val ANIM_BIT2_FRONT_FRAME: Int = 1 shl 8

    /** `CLASS_ARCHER`. */
    public const val CLASS_ARCHER: Int = 0x19

    /** `CLASS_ARCHER_F`. */
    public const val CLASS_ARCHER_F: Int = 0x1A

    /** `CLASS_SNIPER`. */
    public const val CLASS_SNIPER: Int = 0x1B

    /** `CLASS_SNIPER_F`. */
    public const val CLASS_SNIPER_F: Int = 0x1C

    /** Palette bank index returned for `CLASS_ARCHER`. */
    public const val BANIM_PAL_ARCHER: Int = 0x25

    /** Palette bank index returned for `CLASS_ARCHER_F`. */
    public const val BANIM_PAL_ARCHER_F: Int = 0x27

    /** Palette bank index returned for `CLASS_SNIPER`. */
    public const val BANIM_PAL_SNIPER: Int = 0x29

    /** Palette bank index returned for `CLASS_SNIPER_F`. */
    public const val BANIM_PAL_SNIPER_F: Int = 0x2B

    /** Status index for petrify (`UNIT_STATUS_PETRIFY`, `0xB`). */
    public const val STATUS_PETRIFY: Int = 0xB

    /** Status index for petrify alternate (`UNIT_STATUS_13`, `0xD`). */
    public const val STATUS_13: Int = 0xD

    /** Size of one 16-color GBA palette bank in bytes (`0x20`). */
    public const val PAL_BANK_BYTES: Int = 0x20

    /** OBJ palette bank for the left battle unit (`PAL_OBJ(0x7)`). */
    public const val PAL_OBJ_LEFT: Int = 0x7

    /** OBJ palette bank for the left triangle-attack slot (`PAL_OBJ(0x8)`). */
    public const val PAL_OBJ_LEFT_TRI: Int = 0x8

    /** OBJ palette bank for the right battle unit (`PAL_OBJ(0x9)`). */
    public const val PAL_OBJ_RIGHT: Int = 0x9

    /** OBJ palette bank for the right triangle-attack slot (`PAL_OBJ(0xA)`). */
    public const val PAL_OBJ_RIGHT_TRI: Int = 0xA

    /** `gBanimScrLeft` EWRAM address. */
    public const val SCR_LEFT_ADDR: Int = 0x0200F1C8

    /** `gBanimScrRight` EWRAM address. */
    public const val SCR_RIGHT_ADDR: Int = 0x02011BC8

    /** `gBanimPaletteLeft` EWRAM address. */
    public const val PAL_LEFT_ADDR: Int = 0x02004088

    /** `gBanimPaletteRight` EWRAM address. */
    public const val PAL_RIGHT_ADDR: Int = 0x02004128

    /** State for one `ProcScr_ekrChienCHR` (`gProc_ekrChienCHR`) instance. */
    public class ProcState(
        /** `proc->anim`: the animation whose sheet graphics will be registered next tick. */
        public var anim: Anim? = null,
        /** True once `Proc_Break(proc)` has been called. */
        public var broken: Boolean = false,
    )

    /** Entry in `banim_data[]` (`struct BattleAnim`, 0x20 bytes). */
    public data class BanimEntry(
        /** Pointer to mode offset table (`banim[bid].modes`). */
        public val modes: Int,
        /** Pointer to compressed script (`banim[bid].script`). */
        public val script: Int,
        /** Pointer to compressed right OAM data (`banim[bid].oam_r`). */
        public val oamR: Int,
        /** Pointer to compressed left OAM data (`banim[bid].oam_l`). */
        public val oamL: Int,
        /** Pointer to compressed palette buffer (`banim[bid].pal`). */
        public val pal: Int,
    )

    /** Platform hooks for `NewEkrChienCHR`, `RegisterAISSheetGraphics`, and `UpdateBanimFrame`. */
    public interface Env {
        /** `gBanimValid[pos]`. */
        public fun banimValid(pos: Int): Boolean

        /** `gBanimIdx[pos]`. */
        public fun banimIdx(pos: Int): Int

        /** `gBanimFactionPal[pos]`. */
        public fun banimFactionPal(pos: Int): Int

        /** `gBanimUniquePal[pos]`. */
        public fun banimUniquePal(pos: Int): Int

        /** `gBanimUniquePaletteDisabled[pos]`. */
        public fun banimUniquePaletteDisabled(pos: Int): Int

        /** `gpEkrBattleUnitLeft/Right->unit.pClassData->number`. */
        public fun battleUnitClassId(pos: Int): Int

        /** `gBattleActor.unit.statusIndex` (`pos == 0`) or `gBattleTarget.unit.statusIndex`. */
        public fun battleUnitStatusIndex(pos: Int): Int

        /** Reads `banim_data[bid]`. */
        public fun banimEntry(bid: Int): BanimEntry

        /** Reads `character_battle_animation_palette_table[charaPal].pal`. */
        public fun charaPalPtr(charaPal: Int): Int

        /** `gpImgSheet[pos] = value`. */
        public fun setImgSheetPtr(pos: Int, value: Int)

        /** `gpBanimModesLeft/Right = value`. */
        public fun setBanimModes(pos: Int, value: Int)

        /** `Proc_Start(gProc_ekrChienCHR, PROC_TREE_3)` with `proc->anim = anim`. */
        public fun startEkrChienChrProc(anim: Anim): ProcState

        /** `LZ77UnCompWram(src, dst)`. */
        public fun lz77UnCompWram(src: Int, dst: Int)

        /** `RegisterDataMove(src, dst, size)`. */
        public fun registerDataMove(src: Int, dst: Int, size: Int)

        /** `gBanimPaletteLeft` (`POS_L`) or `gBanimPaletteRight` (`POS_R`), 160 bytes (40 u32s). */
        public fun banimPaletteBuf(pos: Int): IntArray

        /** Copies one 32-byte palette row from `gBanimPalette*[factionPal]` to `PAL_OBJ(objBank)`. */
        public fun copyPaletteToObj(pos: Int, factionPal: Int, objBank: Int)

        /** Copies `gBanimTriAtkPalettes[pos]` to `PAL_OBJ(objBank)`. */
        public fun copyTriAtkPaletteToObj(pos: Int, objBank: Int)

        /** `gpEfxUnitPaletteBackup[pos] = &PAL_BUF_COLOR(gBanimPalette*, factionPal, 0)`. */
        public fun setUnitPaletteBackup(pos: Int, factionPal: Int)

        /** `EfxPalModifyPetrifyEffect(gPaletteBuffer, PAL_OBJ(objBank), 1)`. */
        public fun applyPetrifyEffect(objBank: Int)

        /** `EnablePaletteSync()`. */
        public fun enablePaletteSync()

        /** `gBanimOaml` (`POS_L`) or `gBanimOamr2` (`POS_R`) base address. */
        public fun banimOamBufAddr(pos: Int): Int

        /** `gBanimOaml[0x57F0 / 4] = 1` (`POS_L`) or `gBanimOamr2[0x57F0 / 4] = 1` (`POS_R`). */
        public fun markOamLoaded(pos: Int)

        /** Whether `gpEkrTriangleUnits[0] != NULL`. */
        public fun hasTriangleUnits(): Boolean = false

        /** Updates `gBanimTriAtkPalettes[0..1]` when triangle units are present. */
        public fun updateTrianglePalettes() {}
    }

    /**
     * Ported from src/banim-ekrmain.c: NewEkrChienCHR
     *
     * Starts `gProc_ekrChienCHR` on `PROC_TREE_3` and binds [anim].
     */
    public fun newEkrChienChr(env: Env, anim: Anim): ProcState = env.startEkrChienChrProc(anim)

    /**
     * Ported from src/banim-ekrmain.c: EkrChienCHRMain
     *
     * Registers the deferred AIS sheet graphics for `proc.anim` and breaks the proc.
     */
    public fun ekrChienChrMain(env: Env, proc: ProcState) {
        val anim = proc.anim
        if (anim != null) {
            registerAisSheetGraphics(env, anim)
        }
        proc.broken = true
    }

    /**
     * Ported from src/banim-ekrmain.c: RegisterAISSheetGraphics
     *
     * Decompresses `anim.pImgSheet` into `anim.pImgSheetBuf` and queues a `0x2000`-byte
     * transfer into OBJ VRAM at `0x06010000 + (anim.oam2Base & 0x3FF) * 0x20`.
     */
    public fun registerAisSheetGraphics(env: Env, anim: Anim) {
        val vramDst = OBJ_VRAM0 + (anim.oam2Base and 0x3FF) * 0x20
        env.lz77UnCompWram(anim.pImgSheet, anim.pImgSheetBuf)
        env.registerDataMove(anim.pImgSheetBuf, vramDst, SHEET_SIZE)
    }

    /**
     * Partially ported from src/banim-ekrmain.c: ApplyBanimUniquePalette
     * (unexercised: `gBanimUniquePaletteDisabled[pos] != 0` arm in `BA-cap1`).
     *
     * When `gBanimUniquePaletteDisabled[pos] != 0`, overwrites words `0..7` of [buf] with
     * words `0x20..0x27` (copying the alternate faction row into slot 0).
     */
    public fun applyBanimUniquePalette(env: Env, buf: IntArray, pos: Int) {
        if (env.banimUniquePaletteDisabled(pos) == 0) return
        for (i in 0 until 8) {
            buf[i] = buf[i + 0x20]
        }
    }

    /**
     * Partially ported from src/banim-ekrmain.c: GetBanimPalette
     * (unexercised: Archer/Sniper class overrides in `BA-cap1`).
     *
     * Maps `CLASS_ARCHER/_F` and `CLASS_SNIPER/_F` to their shared palette bank indices;
     * otherwise returns [banimId].
     */
    public fun getBanimPalette(env: Env, banimId: Int, pos: Int): Int =
        when (env.battleUnitClassId(pos)) {
            CLASS_ARCHER -> BANIM_PAL_ARCHER
            CLASS_ARCHER_F -> BANIM_PAL_ARCHER_F
            CLASS_SNIPER -> BANIM_PAL_SNIPER
            CLASS_SNIPER_F -> BANIM_PAL_SNIPER_F
            else -> banimId
        }

    /**
     * Partially ported from src/banim-ekrmain.c: UpdateBanimFrame
     * (unexercised: petrify status and `gpEkrTriangleUnits[0] != NULL` arms in `BA-cap1`).
     *
     * Clears `gpImgSheet[0..1]` and reloads scripts, mode pointers, palettes, and OAM tables
     * for each valid battle-animation side.
     */
    public fun updateBanimFrame(env: Env) {
        env.setImgSheetPtr(POS_R, 0)
        env.setImgSheetPtr(POS_L, 0)

        if (env.banimValid(POS_L)) {
            val bid = env.banimIdx(POS_L)
            val bidPal = env.banimFactionPal(POS_L)
            val charaPal = env.banimUniquePal(POS_L)
            val entry = env.banimEntry(bid)
            val palEntry = env.banimEntry(getBanimPalette(env, bid, POS_L))

            env.lz77UnCompWram(entry.script, SCR_LEFT_ADDR)
            env.setBanimModes(POS_L, entry.modes)
            env.lz77UnCompWram(palEntry.pal, PAL_LEFT_ADDR)

            if (charaPal != -1) {
                env.lz77UnCompWram(env.charaPalPtr(charaPal), PAL_LEFT_ADDR)
                applyBanimUniquePalette(env, env.banimPaletteBuf(POS_L), POS_L)
            }

            env.setUnitPaletteBackup(POS_L, bidPal)
            env.copyPaletteToObj(POS_L, bidPal, PAL_OBJ_LEFT)
            env.copyTriAtkPaletteToObj(POS_L, PAL_OBJ_LEFT_TRI)

            // Matches the original C quirk: petrify checks gBattleActor for PAL_OBJ(7) and
            // gBattleTarget for PAL_OBJ(8) inside the POS_L block.
            val actorStatus = env.battleUnitStatusIndex(POS_L)
            if (actorStatus == STATUS_PETRIFY || actorStatus == STATUS_13) {
                env.applyPetrifyEffect(PAL_OBJ_LEFT)
            }
            val targetStatus = env.battleUnitStatusIndex(POS_R)
            if (targetStatus == STATUS_PETRIFY || targetStatus == STATUS_13) {
                env.applyPetrifyEffect(PAL_OBJ_LEFT_TRI)
            }

            env.enablePaletteSync()
            env.lz77UnCompWram(entry.oamL, env.banimOamBufAddr(POS_L))
            env.markOamLoaded(POS_L)
        }

        if (env.banimValid(POS_R)) {
            val bid = env.banimIdx(POS_R)
            val bidPal = env.banimFactionPal(POS_R)
            val charaPal = env.banimUniquePal(POS_R)
            val entry = env.banimEntry(bid)
            val palEntry = env.banimEntry(getBanimPalette(env, bid, POS_R))

            env.lz77UnCompWram(entry.script, SCR_RIGHT_ADDR)
            env.setBanimModes(POS_R, entry.modes)
            env.lz77UnCompWram(palEntry.pal, PAL_RIGHT_ADDR)

            if (charaPal != -1) {
                env.lz77UnCompWram(env.charaPalPtr(charaPal), PAL_RIGHT_ADDR)
                applyBanimUniquePalette(env, env.banimPaletteBuf(POS_R), POS_R)
            }

            env.setUnitPaletteBackup(POS_R, bidPal)
            env.copyPaletteToObj(POS_R, bidPal, PAL_OBJ_RIGHT)
            env.copyTriAtkPaletteToObj(POS_R, PAL_OBJ_RIGHT_TRI)

            env.enablePaletteSync()
            env.lz77UnCompWram(entry.oamR, env.banimOamBufAddr(POS_R))
            env.markOamLoaded(POS_R)
        }

        if (env.hasTriangleUnits()) {
            env.updateTrianglePalettes()
        }
    }

    /**
     * Ported from src/banim-ekrmain.c: GetAISLayerId
     *
     * Returns `0` for back-frame anims and `1` when `ANIM_BIT2_FRONT_FRAME` is set.
     */
    public fun getAisLayerId(anim: Anim): Int =
        if ((anim.state2 and ANIM_BIT2_FRONT_FRAME) == 0) 0 else 1
}
