package fe8.game.bm

import gbafe.anim.Anim

/**
 * Unit and HP-bar hit flash procs (`src/banim-efxflashunit.c`): `NewEfxFlashUnit`,
 * `EfxFlashUnitMain`, `EfxFlashUnitRestorePal`, and `NewEfxFlashHPBar`.
 */
public class EfxFlashUnit(
    private val env: Env,
) {
    /** Palette and battle-state hooks used by unit and HP-bar flash procs. */
    public interface Env {
        /** `GetAnimPosition(anim)` (`0` = left, `1` = right). */
        public fun animPosition(anim: Anim): Int

        /** Copy `Pal_BanimUnitFlashing` to `PAL_OBJ(OBPAL_EFX_UNIT_L/R)` for [pos]. */
        public fun copyFlashUnitPalette(pos: Int)

        /** Copy `gpEfxUnitPaletteBackup[pos]` to `PAL_OBJ(OBPAL_EFX_UNIT_L/R)` for [pos]. */
        public fun restoreUnitPalette(pos: Int)

        /** `EnablePaletteSync()`. */
        public fun enablePaletteSync()
    }

    /** `struct ProcEfxFlashing` fields used by `efxFlashUnit` and `efxFlashHPBar`. */
    public class ProcEfxFlashing(
        /** `anim` (+0x5C). */
        public val anim: Anim,
        /** `terminator` (+0x2E, u16): start delay frame. */
        public val terminator: Int,
        /** `terminator2` (+0x30, u16): end frame. */
        public val terminator2: Int,
        /** `unk29` (+0x29): flash color/variant byte. */
        public val unk29: Int = 0,
    ) {
        /** `timer` (+0x2C, s16). */
        public var timer: Int = 0

        /** `true` when `NewEfxFlashHPBar` immediately called `Proc_Break` (`duration == 0`). */
        public var brokeImmediately: Boolean = false
    }

    /**
     * Ported from src/banim-efxflashunit.c: NewEfxFlashUnit
     */
    public fun newEfxFlashUnit(
        anim: Anim,
        duration1: Int,
        duration2: Int,
        colorKind: Int,
    ): ProcEfxFlashing = ProcEfxFlashing(
        anim = anim,
        terminator = duration1 and 0xFFFF,
        terminator2 = duration2 and 0xFFFF,
        unk29 = colorKind,
    )

    /**
     * Partially ported from src/banim-efxflashunit.c: EfxFlashUnitMain
     * (unexercised: `timer < terminator` delay arm and `EfxBgFlashingForDragon` arm).
     *
     * Returns `true` when `timer >= terminator2` (`Proc_Break`).
     */
    public fun flashUnitMain(proc: ProcEfxFlashing): Boolean {
        proc.timer = (proc.timer + 1).toShort().toInt()
        if (proc.timer < proc.terminator) return false
        env.copyFlashUnitPalette(env.animPosition(proc.anim))
        env.enablePaletteSync()
        return proc.timer >= proc.terminator2
    }

    /**
     * Partially ported from src/banim-efxflashunit.c: EfxFlashUnitRestorePal
     * (unexercised: `BanimSetFrontPaletteForDragon` arm).
     */
    public fun flashUnitRestorePal(proc: ProcEfxFlashing): Boolean {
        env.restoreUnitPalette(env.animPosition(proc.anim))
        env.enablePaletteSync()
        return true
    }

    /**
     * Partially ported from src/banim-efxflashunit.c: NewEfxFlashHPBar
     * (unexercised: `duration != 0` arm).
     *
     * Sets `brokeImmediately = true` when `duration == 0` (matching C's immediate `Proc_Break`).
     */
    public fun newEfxFlashHpBar(
        anim: Anim,
        duration: Int,
        duration2: Int,
    ): ProcEfxFlashing = ProcEfxFlashing(
        anim = anim,
        terminator = duration and 0xFFFF,
        terminator2 = duration2 and 0xFFFF,
    ).apply {
        if (terminator == 0) brokeImmediately = true
    }
}
