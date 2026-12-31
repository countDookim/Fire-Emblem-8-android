package fe8.domain.map

/**
 * The scripted camera slide from one view position to another, used when the game moves the view
 * by itself (to a unit about to act, an event target, or back after a menu). The step lengths are
 * planned once into a caller-owned table and then played from its end, without allocating.
 *
 * Spec: `src/bm.c` (`CamMove_OnInit`, `CamMove_OnLoop`).
 */
public object CameraGlide {
    /** Capacity of a step table. */
    public const val MAX_STEPS: Int = 0x100

    /**
     * Fills [steps] with the [CameraPolicy.glideStep] lengths covering [distance] pixels, the
     * last one holding the remainder. Entry 0 is always empty and never played.
     *
     * @return the index of the first step to play; count down from it to 1.
     */
    public fun planSteps(policy: CameraPolicy, distance: Int, steps: ByteArray): Int {
        var remaining = distance
        var index = 0
        while (true) {
            check(index < steps.size) { "Camera glide too slow for $distance pixels" }
            val step = if (index == 0) {
                0
            } else {
                policy.glideStep(index).coerceIn(0, Byte.MAX_VALUE.toInt())
            }
            if (remaining - step < 0) {
                steps[index] = remaining.toByte()
                return index
            }
            remaining -= step
            steps[index] = step.toByte()
            index++
        }
    }

    /**
     * Where the camera is on one axis while [remaining] of the [total] glide distance is still to
     * be covered, on the straight line from [from] to [to].
     */
    public fun position(from: Int, to: Int, remaining: Int, total: Int): Int =
        to + (from - to) * remaining / total
}
