package fe8.testing

import fe8.game.bm.EfxUtils
import gba.core.VerifiesPort
import gbafe.anim.Anim
import gbafe.anim.AnimPool
import gbafe.anim.AnimRenderer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `BA-p9f` (`AnimPool`, `AnimRenderer`, `EfxUtils` rotscale helpers)
 * against `ram_trace_prologue_attack_gfx` (`f01577.oam.bin`, `BA-cap1`).
 */
class AnimDisplayDifferentialTest {
    private val atkDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_prologue_attack_gfx",
    )

    private class CaptureOamSink : AnimRenderer.OamSink {
        override var affinePutId: Int = 0
        val affines = mutableListOf<ShortArray>()
        val oam = mutableListOf<Pair<Int, Short>>()
        override val oamCount: Int get() = oam.size

        override fun putAffine(pa: Short, pb: Short, pc: Short, pd: Short) {
            affines += shortArrayOf(pa, pb, pc, pd)
        }

        override fun putOam(attr01: Int, attr2: Short) {
            oam += attr01 to attr2
        }
    }

    @Test
    @VerifiesPort("AnimClearAll", "AnimSort", "AnimDelete")
    fun managesPoolOrderClearAndDelete() {
        val ewram = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("f01577.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val animsWatch = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("anims.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val liveSlotCount = (0 until 4).count { i ->
            animsWatch.getInt((1577 - 1) * 16 + i * 4) != 0
        }
        assertEquals(4, liveSlotCount)
        val capPrio = ewram.getShort(0x28F78 + 0x0E).toInt() and 0xFFFF
        assertEquals(1, capPrio)

        val pool = AnimPool()
        val low = pool.create(0x08001000, capPrio)!!
        val high = pool.create(0x08002000, 30)!!
        val mid = pool.create(0x08003000, 20)!!

        assertSame(high, pool.first)
        assertSame(mid, high.pNext)
        assertSame(low, mid.pNext)

        // Mutate priority and verify AnimSort re-orders descending.
        low.drawLayerPriority = 40
        pool.sort()
        assertSame(low, pool.first)
        assertSame(high, low.pNext)
        assertSame(mid, high.pNext)

        // AnimDelete unlinks middle element and clears state.
        pool.delete(high)
        assertEquals(0, high.state)
        assertSame(mid, low.pNext)
        assertSame(low, mid.pPrev)

        // AnimClearAll resets every slot and list head.
        pool.clearAll()
        assertNull(pool.first)
        assertTrue(pool.slots.all { it.state == 0 && it.pPrev == null && it.pNext == null })
    }

    @Test
    @VerifiesPort(
        "AnimDisplay",
        "AnimDisplayPrivate",
        "GetAnimSpriteRotScaleX",
        "GetAnimSpriteRotScaleY",
        "BanimUpdateSpriteRotScale",
    )
    fun matchesF1577AffineMatricesAndOamEmission() {
        val oamBytes = ByteBuffer.wrap(Files.readAllBytes(atkDir.resolve("f01577.oam.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

        // header packs attr1 in [31:16] (size bits [31:30]) and attr0 in [15:0] (shape [15:14]).
        assertEquals(8, EfxUtils.getAnimSpriteRotScaleX(0x00000000))
        assertEquals(8, EfxUtils.getAnimSpriteRotScaleY(0x00000000))
        assertEquals(32, EfxUtils.getAnimSpriteRotScaleX(0x80000000.toInt()))
        assertEquals(32, EfxUtils.getAnimSpriteRotScaleY(0x80000000.toInt()))
        assertEquals(64, EfxUtils.getAnimSpriteRotScaleX(0xC0000000.toInt()))
        assertEquals(32, EfxUtils.getAnimSpriteRotScaleX(0x80004000.toInt()))
        assertEquals(16, EfxUtils.getAnimSpriteRotScaleY(0x80004000.toInt()))

        // Build rot/scaled sprite entries at identity scale (0x100, 0x100).
        val src = listOf(
            AnimRenderer.SpriteEntry(
                header = 0x40000000, // wide shape, normal
                word1 = 0xB1CE.toShort(),
                word2 = 9,
                word3 = 0x91,
            ),
            AnimRenderer.SpriteEntry(header = 1, word1 = 0, word2 = 0, word3 = 0),
        )
        val scaled = EfxUtils.banimUpdateSpriteRotScale(src, 0x100, 0x100)
        assertEquals(6, scaled.size)

        val anim = Anim().apply {
            xPosition = 0
            yPosition = 0
            oamBase = 0
            oam2Base = 0
        }
        val sink = CaptureOamSink()
        AnimRenderer.display(anim, scaled, sink)

        // Verify 4 emitted affine matrices match f01577.oam.bin byte-for-byte.
        assertEquals(4, sink.affines.size)
        for (g in 0 until 4) {
            for (k in 0 until 4) {
                val expected = oamBytes.getShort(g * 32 + 6 + k * 8)
                assertEquals(expected, sink.affines[g][k], "aff[$g][$k]")
            }
        }

        // Verify emitted OAM preserves tile/pal and applies affine bit + coords.
        assertEquals(1, sink.oam.size)
        val (attr01, attr2) = sink.oam[0]
        assertEquals(0x91, attr01 and 0xFF)
        assertEquals(9, (attr01 ushr 16) and 0x1FF)
        assertTrue((attr01 and 0x100) != 0)
        assertEquals(oamBytes.getShort(4).toInt() and 0xF3FF, attr2.toInt() and 0xF3FF)

        // Verify off-screen X clipping clamps to 0x180.
        val clipSink = CaptureOamSink()
        anim.xPosition = 0x120
        AnimRenderer.displayPrivate(anim, listOf(src[0], src[1]), clipSink)
        assertEquals(0x180, (clipSink.oam[0].first ushr 16) and 0x1FF)
    }
}
