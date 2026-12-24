package fe8.testing

import fe8.game.mapanim.MapSpellAssocFx
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.core.rng.LcgRng
import gbafe.proc.ProcEngine
import gbafe.render.BgHardware
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `EP-23d` against `ram_trace_mapanim_ranged_spell`
 * (`assets-ca0e4fc`), covering `ProcScr_SpellAssocVulenrary` callbacks and
 * `NewMapAnimEffectAnimator`.
 */
class MapAnimRangedSpellDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()

    private fun u16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, off: Int): Int =
        u16(b, off) or (u16(b, off + 2) shl 16)

    @Test
    @VerifiesPort(
        "NewMapAnimEffectAnimator",
        "MapAnimCallSpellAssocVulenrary",
        "MapAnim_AnimateSubjectIdle",
        "MapAnim_SubjectResetAnim",
    )
    fun vulnerarySpellAssocMatchesCapture() {
        val dir = File(ref.root, "ram_trace_mapanim_ranged_spell")
        val callsFile = File(dir, "calls.txt")
        assumeTrue(callsFile.isFile, "Missing ram_trace_mapanim_ranged_spell/calls.txt")

        val calls = callsFile.readLines()
            .filter { it.isNotBlank() }
            .associate { line ->
                val p = line.trim().split(Regex("\\s+"))
                p[0] to p.drop(2).map { it.toLong(16).toInt() }
            }

        val procs = ProcEngine()
        val fx = MapSpellAssocFx(procs, BgHardware(), LcgRng())

        // Verify MapAnim_AnimateSubjectIdle invokes StartMuActionAnim on captured subject MU.
        val ewIdleIn = File(dir, "call_MapAnim_AnimateSubjectIdle_1_entry.ewram.bin").readBytes()
        val subjectMu = u32(ewIdleIn, 0x02515C) // manim actor[0].mu
        var actionMu = -1
        fx.mapAnimAnimateSubjectIdle(subjectMu) { actionMu = it }
        assertEquals(subjectMu, actionMu, "StartMuActionAnim subject MU")

        // Verify MapAnimCallSpellAssocVulenrary -> NewMapAnimEffectAnimator args & proc state.
        val newEntry = checkNotNull(calls["call_NewMapAnimEffectAnimator_1_entry"])
        val newExit = checkNotNull(calls["call_NewMapAnimEffectAnimator_1_exit"])
        val capturedUnit = newEntry[1]
        val capturedImg = newEntry[2]
        val capturedPal = newExit[2]
        val animProc = fx.mapAnimCallSpellAssocVulenrary(capturedUnit)
        val state = animProc.state as MapSpellAssocFx.EffectAnimatorState
        assertEquals(MapSpellAssocFx.TREE_SHAKER, animProc.rootIndex, "PROC_TREE_3")
        assertEquals(capturedUnit, state.unit, "proc->unit")
        assertEquals(capturedImg, state.img, "proc->img")
        assertEquals(capturedPal, state.pal, "proc->pal")
        assertEquals(MapSpellAssocFx.VULNERARY_SONG, state.song, "proc->song")

        // Verify MapAnim_SubjectResetAnim invokes StartMuDelayedFaceDefender on subject MU.
        var resetMu = -1
        fx.mapAnimSubjectResetAnim(subjectMu) { resetMu = it }
        assertEquals(subjectMu, resetMu, "StartMuDelayedFaceDefender subject MU")
    }
}
