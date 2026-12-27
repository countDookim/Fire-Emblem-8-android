package fe8.game.opinfo

/**
 * Class-name intro letter and icon sprite procs (`src/opinfo.c`): `StartClassNameIntroLetter`,
 * `ClassIntroLetter_Init`, `ClassIntroLetter_LoopFadeIn`, `ClassIntroLetter_LoopDisplay`,
 * `ClassIntroLetter_LoopFadeOut`, `StartClassNameIntroIcon`, `ClassIntroIcon_Init`, and
 * `ClassIntroIcon_LoopFadeIn`.
 */
public object ClassIntroSprites {
    /** State for `gProcScr_opinfoview` (`0x08A2EFC0`). */
    public class LetterProcState(
        /** `proc->charIndex`. */
        public val charIndex: Int,
        /** `proc->timer`. */
        public var timer: Int = 0,
        /** `proc->unk_2e` (base X coordinate for this letter). */
        public var xPos: Int = 0,
        /** True once `Proc_Break(proc)` is called. */
        public var broken: Boolean = false,
    )

    /** State for `gProcScr_opinfoicon` (`0x08A2EFF8`). */
    public class IconProcState(
        /** `proc->classId`. */
        public val classId: Int,
        /** `proc->timer`. */
        public var timer: Int = 0,
        /** `proc->numIcons`. */
        public var numIcons: Int = 0,
        /** `proc->unk_2e` (palette row offset). */
        public var unk2e: Int = 0,
        /** True once `Proc_Break(proc)` is called. */
        public var broken: Boolean = false,
    )

    /** Platform hooks for [ClassIntroSprites]. */
    public interface Env {
        /** `sub_80B2A14(charIndex, x, y, scaleX, scaleY, alpha)`. */
        public fun drawLetterAffine(
            charIndex: Int,
            x: Int,
            y: Int,
            scaleX: Int,
            scaleY: Int,
            alpha: Int,
        )

        /** Clears `parent->letterProcsPtr[charIndex]`. */
        public fun clearLetterProcSlot(charIndex: Int)

        /** Loads icon sprites and returns `numIcons` for [classId]. */
        public fun loadIconGfx(proc: IconProcState): Int

        /** `sub_80B30FC(fade, numIcons, unk2e)`. */
        public fun updateIconPaletteFade(fade: Int, numIcons: Int, unk2e: Int)
    }

    /**
     * Ported from src/opinfo.c: StartClassNameIntroLetter
     *
     * Starts `gProcScr_opinfoview` for [charIndex].
     */
    public fun startLetter(charIndex: Int): LetterProcState = LetterProcState(charIndex = charIndex)

    /**
     * Ported from src/opinfo.c: ClassIntroLetter_Init
     *
     * Resets `timer` and computes `xPos = parentBaseX + charIndex * 12`.
     */
    public fun letterInit(proc: LetterProcState, parentBaseX: Int) {
        proc.timer = 0
        proc.xPos = parentBaseX + proc.charIndex * 12
    }

    /**
     * Ported from src/opinfo.c: ClassIntroLetter_LoopFadeIn
     *
     * Scales letter horizontally from `0` to `0x100` in steps of `0x10`, breaking at `0x100`.
     */
    public fun letterLoopFadeIn(env: Env, proc: LetterProcState) {
        val timer = proc.timer
        val xOff = (0x10 - (timer shr 4)) * 2
        env.drawLetterAffine(
            charIndex = proc.charIndex,
            x = proc.xPos - xOff,
            y = 0x18,
            scaleX = timer,
            scaleY = 0x100,
            alpha = 0x10 - (timer / 16),
        )
        proc.timer = timer + 0x10
        if (proc.timer == 0x100) {
            proc.timer = 0
            proc.broken = true
        }
    }

    /**
     * Ported from src/opinfo.c: ClassIntroLetter_LoopDisplay
     *
     * Draws the letter at full `0x100 x 0x100` scale with zero fade and keeps `timer = 0`.
     */
    public fun letterLoopDisplay(env: Env, proc: LetterProcState) {
        env.drawLetterAffine(proc.charIndex, proc.xPos, 0x18, 0x100, 0x100, 0)
        proc.timer = 0
    }

    /**
     * Ported from src/opinfo.c: ClassIntroLetter_LoopFadeOut
     *
     * Stretches horizontally while shrinking vertically and fading out to `timer == 0x100`.
     */
    public fun letterLoopFadeOut(env: Env, proc: LetterProcState) {
        val timer = proc.timer
        env.drawLetterAffine(
            charIndex = proc.charIndex,
            x = proc.xPos,
            y = 0x18,
            scaleX = 0x100 + timer,
            scaleY = 0x100 - timer,
            alpha = timer / 16,
        )
        if (timer == 0x100) {
            env.clearLetterProcSlot(proc.charIndex)
            proc.broken = true
        }
        proc.timer = timer + 8
    }

    /**
     * Ported from src/opinfo.c: StartClassNameIntroIcon
     *
     * Starts `gProcScr_opinfoicon` for [classId].
     */
    public fun startIcon(classId: Int): IconProcState = IconProcState(classId = classId)

    /**
     * Ported from src/opinfo.c: ClassIntroIcon_Init
     *
     * Resets `timer`, initializes icon gfx via [Env.loadIconGfx], and stores `numIcons`.
     */
    public fun iconInit(env: Env, proc: IconProcState) {
        proc.timer = 0
        proc.numIcons = env.loadIconGfx(proc)
    }

    /**
     * Ported from src/opinfo.c: ClassIntroIcon_LoopFadeIn
     *
     * Fades the icon palette in over `33` ticks (`0x10 -> 0`).
     */
    public fun iconLoopFadeIn(env: Env, proc: IconProcState) {
        proc.timer++
        val fade = if (proc.timer >= 33) {
            proc.broken = true
            0
        } else {
            0x10 - (proc.timer shr 1)
        }
        env.updateIconPaletteFade(fade, proc.numIcons, proc.unk2e)
    }
}
