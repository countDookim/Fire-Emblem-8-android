package fe8.game.opinfo

/**
 * Title-screen idle Class Reel controller wiring [ClassReel], [ClassNameIntro],
 * [ClassIntroSprites], and [ClassInfoDisplay] with zero per-frame steady-state allocations.
 */
public class ClassReelWire(
    private val env: ClassReel.Env,
    private val introEnv: ClassNameIntro.Env,
    private val infoEnv: ClassInfoDisplay.Env,
) {
    /** Active root `ClassReel` proc state, or `null` when inactive. */
    public var activeReel: ClassReel.ProcState? = null
        private set

    /** True while the title-idle Class Reel is running. */
    public val isActive: Boolean
        get() = activeReel != null

    /** Launches the Class Reel for [classSet] on title-screen idle timeout. */
    public fun startFromTitleIdle(classSet: Int) {
        val proc = ClassReel.startClassReel(classSet)
        activeReel = proc
        ClassReel.classReelInit(env, proc)
    }

    /** Steps one frame of the active Class Reel with zero heap allocations. */
    public fun stepFrame() {
        val proc = activeReel ?: return
        ClassReel.loop(env, proc)
        if (proc.gotoLabel == ClassReel.LABEL_END || proc.gotoLabel == ClassReel.LABEL_FADE_OUT) {
            if (proc.gotoLabel == ClassReel.LABEL_FADE_OUT) {
                ClassReel.fadeOutBgm(env)
            }
            ClassReel.onEnd(env, proc)
            activeReel = null
        }
    }

    /** Completes the active class-name intro and transitions root reel mode to `3`. */
    public fun finishIntro(intro: ClassNameIntro.ProcState) {
        ClassNameIntro.onEnd(introEnv, intro)
    }

    /** Completes the active class showcase and transitions root reel mode back to `2`. */
    public fun finishShowcase() {
        ClassInfoDisplay.onEnd(infoEnv)
    }
}
