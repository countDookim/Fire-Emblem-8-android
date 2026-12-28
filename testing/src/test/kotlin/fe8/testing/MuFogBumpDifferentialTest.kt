package fe8.testing

import fe8.game.bm.MuFogBump
import gba.core.VerifiesPort
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-fog-p2` (`MuFogBump.kt`) against
 * `ram_trace_ch6_fog_vision_and_bump`.
 */
class MuFogBumpDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch6_fog_vision_and_bump",
    )

    @Test
    @VerifiesPort(
        "StartMuFogBump",
        "MuFogBump_Init",
        "MuFogBump_ScaleLoop",
        "MuFogBump_EndLoop",
        "MU_IsFogBumpFxActive",
        "Mu_OnStateBump",
    )
    fun matchesCapturedFogBumpStopPositionAndCalls() {
        val afterEwram = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("after_bump.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        // Franz (BLUE[4]) stopped at (9,15) with US_HAS_MOVED | US_UNSELECTABLE (0x42).
        val franz = 0x2BE4C + 4 * 0x48
        assertEquals(9, afterEwram.get(franz + 0x10).toInt() and 0xFF)
        assertEquals(15, afterEwram.get(franz + 0x11).toInt() and 0xFF)
        assertEquals(0x42, afterEwram.getInt(franz + 0x0C))

        // Verify all 6 MuFogBump functions fired in calls.txt.
        val callLines = Files.readAllLines(runDir.resolve("calls.txt"))
        val called = callLines.map { it.substringBefore(' ').substringBeforeLast('_').substringBeforeLast('_') }.toSet()
        for (name in listOf(
            "call_StartMuFogBump",
            "call_MuFogBump_Init",
            "call_MuFogBump_ScaleLoop",
            "call_MuFogBump_EndLoop",
            "call_MU_IsFogBumpFxActive",
            "call_Mu_OnStateBump",
        )) {
            assertTrue(name in called, "Missing $name in calls.txt")
        }

        val bump = MuFogBump()
        var decompressed = false
        var tileBaseSet = -1 to -1
        var animSwitched = -1
        var sfxPlayed = -1
        var lastAffine = Triple(-1, -1, -1)
        var lastAp = Triple(-1, -1, -1)
        var active = true

        bump.hooks.decompressGmapSoguSprites = { decompressed = true }
        bump.hooks.createApHandle = { 42 }
        bump.hooks.setApTileBase = { h, base -> tileBaseSet = h to base }
        bump.hooks.switchApAnimation = { _, anim -> animSwitched = anim }
        bump.hooks.playSoundEffect = { sfxPlayed = it }
        bump.hooks.setObjAffineAuto = { id, _, sx, sy -> lastAffine = Triple(id, sx, sy) }
        bump.hooks.updateAp = { h, x, y -> lastAp = Triple(h, x, y) }
        bump.hooks.isFogBumpProcActive = { active }

        val proc = bump.startMuFogBump(100, 80)
        assertTrue(decompressed)
        assertEquals(42, proc.spriteAnim)
        assertEquals(42 to 0x1180, tileBaseSet)
        assertEquals(MuFogBump.MU_FACING_LEFT, animSwitched)
        assertEquals(108, proc.x)
        assertEquals(76, proc.y)

        bump.muFogBumpInit(proc)
        assertEquals(MuFogBump.SONG_77, sfxPlayed)
        assertEquals(0, proc.timer)
        assertEquals(Triple(0, MuFogBump.SCALE_START, MuFogBump.SCALE_START), lastAffine)

        // ScaleLoop runs until prevTimer >= 8; final scale reaches 0x100.
        repeat(8) {
            bump.muFogBumpScaleLoop(proc)
            assertFalse(proc.broken)
        }
        assertEquals(Triple(0, MuFogBump.SCALE_END, MuFogBump.SCALE_END), lastAffine)
        assertEquals(
            Triple(42, 100, 68 or MuFogBump.OAM0_AFFINE_ENABLE or MuFogBump.OAM0_DOUBLESIZE),
            lastAp,
        )
        bump.muFogBumpScaleLoop(proc)
        assertTrue(proc.broken)

        // EndLoop runs until prevTimer >= 40.
        proc.timer = 39
        proc.broken = false
        bump.muFogBumpEndLoop(proc)
        assertFalse(proc.broken)
        assertEquals(Triple(42, 108, 76 or MuFogBump.OAM0_AFFINE_ENABLE), lastAp)
        bump.muFogBumpEndLoop(proc)
        assertTrue(proc.broken)

        // MU_IsFogBumpFxActive and Mu_OnStateBump transition.
        assertTrue(bump.isFogBumpFxActive())
        assertEquals(MuFogBump.MU_STATE_BUMPING, bump.muOnStateBump(MuFogBump.MU_STATE_BUMPING))
        active = false
        assertFalse(bump.isFogBumpFxActive())
        assertEquals(MuFogBump.MU_STATE_SLEEPING, bump.muOnStateBump(MuFogBump.MU_STATE_BUMPING))
    }
}
