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

    private fun readManimActors(ew: ByteArray): MapSpellAssocFx.ManimActors {
        val manim = MapSpellAssocFx.ManimActors()
        for (i in 0 until MapSpellAssocFx.ACTOR_COUNT) {
            val base = G_MANIM_ST + i * ACTOR_STRIDE
            manim.units[i] = u32(ew, base + 0x00)
            manim.mus[i] = u32(ew, base + 0x08)
        }
        manim.subjectActorId = ew[G_MANIM_ST + 0x58].toInt() and 0xFF
        manim.targetActorId = ew[G_MANIM_ST + 0x59].toInt() and 0xFF
        return manim
    }

    @Test
    @VerifiesPort(
        "NewMapAnimEffectAnimator",
        "MapAnimCallSpellAssocVulenrary",
        "MapAnim_AnimateSubjectIdle",
        "MapAnim_SubjectResetAnim",
    )
    fun vulnerarySpellAssocMatchesCapture() {
        val dir = File(ref.root, "ram_trace_mapanim_ranged_spell")
        assumeTrue(dir.isDirectory, "Missing ram_trace_mapanim_ranged_spell")

        val procs = ProcEngine()
        val fx = MapSpellAssocFx(procs, BgHardware(), LcgRng())

        // Verify MapAnim_AnimateSubjectIdle resolves gManimSt.actor[subjectActorId].mu.
        val ewIdleIn = File(dir, "call_MapAnim_AnimateSubjectIdle_1_entry.ewram.bin").readBytes()
        val idleManim = readManimActors(ewIdleIn)
        val expectedIdleMu = idleManim.mus[idleManim.subjectActorId]
        var actionMu = -1
        fx.mapAnimAnimateSubjectIdle(idleManim) { actionMu = it }
        assertEquals(expectedIdleMu, actionMu, "StartMuActionAnim subject MU")

        // Verify MapAnimCallSpellAssocVulenrary -> NewMapAnimEffectAnimator against ProcMapAnimator exit dump.
        val ewCallIn = File(dir, "call_MapAnimCallSpellAssocVulenrary_1_entry.ewram.bin").readBytes()
        val ewNewOut = File(dir, "call_NewMapAnimEffectAnimator_1_exit.ewram.bin").readBytes()
        val callManim = readManimActors(ewCallIn)
        val animProc = fx.mapAnimCallSpellAssocVulenrary(callManim)
        val state = animProc.state as MapSpellAssocFx.EffectAnimatorState
        assertEquals(MapSpellAssocFx.TREE_SHAKER, animProc.rootIndex, "PROC_TREE_3")
        assertEquals(u32(ewNewOut, PROC_ANIMATOR + 0x2C), state.unit, "proc->unit")
        assertEquals(u32(ewNewOut, PROC_ANIMATOR + 0x50), state.img, "proc->img")
        assertEquals(u32(ewNewOut, PROC_ANIMATOR + 0x54), state.pal, "proc->pal")
        assertEquals(u16(ewNewOut, PROC_ANIMATOR + 0x58), state.song, "proc->song")

        // Verify MapAnim_SubjectResetAnim resolves gManimSt.actor[subjectActorId].mu.
        val ewResetIn = File(dir, "call_MapAnim_SubjectResetAnim_1_entry.ewram.bin").readBytes()
        val resetManim = readManimActors(ewResetIn)
        val expectedResetMu = resetManim.mus[resetManim.subjectActorId]
        var resetMu = -1
        fx.mapAnimSubjectResetAnim(resetManim) { resetMu = it }
        assertEquals(expectedResetMu, resetMu, "StartMuDelayedFaceDefender subject MU")
    }

    private companion object {
        const val G_MANIM_ST = 0x03E1F0 // gManimSt (0x0203E1F0)
        const val ACTOR_STRIDE = 0x14 // sizeof(struct ManimActor)
        const val PROC_ANIMATOR = 0x0251C8 // ProcMapAnimator created by NewMapAnimEffectAnimator
    }
}
