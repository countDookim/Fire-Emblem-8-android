package fe8.game.bm

import gbafe.render.OamBuffer

/**
 * `AnimDisplayPrivate` for the sprite lists of the full-screen battle screen: the fighters and the
 * gauge's scaled HP figure. All of them take their affine matrices from one run that starts over
 * each frame.
 *
 * Spec: `src/animedrv.c` (`AnimDisplayPrivate`).
 */
internal class BattleSprites(private val oam: OamBuffer) {
    /** `gOamAffinePutId`. */
    private var affinePut = 0
    private val entry = ShortArray(4)

    /** Starts the affine matrices over, as `SyncHiOam` (`src/hardware.c`) does each frame. */
    fun resetAffine() {
        affinePut = 0
    }

    /**
     * Puts the affine matrices and objects of the sprite list at [start] of [bytes] at [x], [y].
     * [oamBase] is added to the first attribute of each object and [oam2Base] to the third.
     */
    /** `InitOam(0)`: drops what has been put this frame. */
    fun clearObjects() {
        oam.clear(0, 128)
        affinePut = 0
    }

    fun display(bytes: ByteArray, start: Int, x: Int, y: Int, oamBase: Int, oam2Base: Int) {
        var at = start
        if (at < 0 || at + ENTRY_BYTES > bytes.size) return
        val affineBase = affinePut
        if (half(bytes, at + 2) == 0xFFFF) {
            val count = half(bytes, at)
            for (i in 0 until count) {
                oam.setObjAffine(
                    affinePut++,
                    half(bytes, at + 4),
                    half(bytes, at + 6),
                    half(bytes, at + 8),
                    half(bytes, at + 10),
                )
                at += ENTRY_BYTES
            }
        }
        while (at + ENTRY_BYTES <= bytes.size) {
            val attr0 = half(bytes, at)
            var attr1 = half(bytes, at + 2)
            if (attr0 == 1 && attr1 == 0) break
            var left = half(bytes, at + 6).toShort() + x
            val top = half(bytes, at + 8).toShort() + y
            if (left > 0x100 || left < -0x40 || top > 0xA0 || top < -0x40) left = 0x180
            if (attr0 and OAM0_AFFINE != 0) attr1 += affineBase shl 9
            entry[0] = 1
            entry[1] = (attr0 + oamBase).toShort()
            entry[2] = attr1.toShort()
            entry[3] = (half(bytes, at + 4) and 0xF3FF).toShort()
            oam.putHi(left and 0x1FF, top and 0xFF, entry, oam2Base)
            at += ENTRY_BYTES
        }
    }

    private fun half(bytes: ByteArray, at: Int): Int =
        (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8)

    private companion object {
        const val ENTRY_BYTES = 12
        const val OAM0_AFFINE = 1 shl 8
    }
}
