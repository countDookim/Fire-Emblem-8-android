package gbafe.anim

/**
 * Hardware OAM and affine-matrix emitter for `struct Anim` sprite frames (`src/animedrv.c`).
 */
public object AnimRenderer {
    /** Destination sink for `AnimDisplay` / `AnimDisplayPrivate` OAM & affine writes. */
    public interface OamSink {
        /** Current affine group index (`gOamAffinePutId`). */
        public var affinePutId: Int

        /** Number of OAM entries already emitted in `gOam` (capped at 128). */
        public val oamCount: Int

        /** Writes one 2x2 affine matrix `(pa, pb, pc, pd)` and advances `gOamAffinePutIt`. */
        public fun putAffine(pa: Short, pb: Short, pc: Short, pd: Short)

        /** Writes one OAM entry (`attr01` low/high 16-bit halves combined, `attr2`). */
        public fun putOam(attr01: Int, attr2: Short)
    }

    /** One parsed entry of `struct AnimSpriteData`. */
    public data class SpriteEntry(
        /** OAM header (`0xFFFFnnnn` affine count, `1` terminator, else attr0/1 flags). */
        val header: Int,
        /** `as.affine.pa` / `as.object.oam2`. */
        val word1: Short,
        /** `as.affine.pb` / `as.object.x`. */
        val word2: Short,
        /** `as.affine.pc` / `as.object.y`. */
        val word3: Short,
        /** `as.affine.pd` (affine entries only). */
        val word4: Short = 0,
    )

    /**
     * Public wrapper matching `AnimDisplay(anim)`.
     *
     * Ported from src/animedrv.c: AnimDisplay
     */
    public fun display(anim: Anim, entries: List<SpriteEntry>?, sink: OamSink) {
        displayPrivate(anim, entries, sink)
    }

    /**
     * Emits affine matrices and clipped OAM entries for [anim].
     *
     * Ported from src/animedrv.c: AnimDisplayPrivate
     */
    public fun displayPrivate(anim: Anim, entries: List<SpriteEntry>?, sink: OamSink) {
        if (entries == null || entries.isEmpty()) return
        val baseAffineId = sink.affinePutId
        var idx = 0

        val firstHeader = entries[0].header
        if ((firstHeader and 0xFFFF0000.toInt()) == 0xFFFF0000.toInt()) {
            val count = firstHeader and 0xFFFF
            for (i in 0 until count) {
                val e = entries[idx++]
                sink.putAffine(e.word1, e.word2, e.word3, e.word4)
                sink.affinePutId += 1
            }
        }

        while (idx < entries.size && sink.oamCount < 128) {
            val e = entries[idx++]
            if (e.header == 1) break

            var x = e.word2.toInt() + anim.xPosition
            val y = e.word3.toInt() + anim.yPosition

            if (x > 0x100 || x < -0x40) x = 0x180
            if (y > 0x0A0 || y < -0x40) x = 0x180

            x = x and 0x1FF
            val yMasked = y and 0x0FF

            var base = if ((e.header and 0x100) != 0) baseAffineId shl 25 else 0
            base += anim.oamBase

            val attr01 = (e.header + base) or (x shl 16) or yMasked
            val attr2 = ((e.word1.toInt() and 0xF3FF) + anim.oam2Base).toShort()
            sink.putOam(attr01, attr2)
        }
    }
}
