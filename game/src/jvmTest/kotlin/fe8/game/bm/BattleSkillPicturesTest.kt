package fe8.game.bm

import fe8.game.RomView
import gbafe.anim.Anim
import gbafe.render.BgHardware
import gbafe.render.OamBuffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class BattleSkillPicturesTest {
    @Test
    fun `no casting circle starts while another picture is up`() {
        // `Spec: src/banim-efxmisc.c`, `NewEfxMagfcast`. No vanilla script reaches this. The
        // empty ROM and the failing callbacks show that nothing else is touched.
        val rom = RomView(emptyList())
        val hw = BgHardware()
        val hpBar = EfxHpBar(
            object : EfxHpBar.Env {
                override fun roundFlag(anim: Anim): Int = error("unused")

                override fun nextRoundIsRound2(proc: EfxHpBar.ProcEfxHpBar): Boolean =
                    error("unused")
            },
            arrayOfNulls(4),
            IntArray(2),
        ) { error("unused") }
        val pictures = BattleHitPictures(
            rom, hw, OamBuffer(), { error("unused") }, hpBar, { error("unused") },
            { error("unused") }, { error("unused") }, { error("unused") }, { error("unused") },
        )
        var started = 0
        val skills = BattleSkillPictures(
            rom, hw, pictures, hpBar, arrayOfNulls(4), { error("unused") },
            { _, _ -> error("unused") }, { _, _ -> error("unused") }, { started++ },
            { error("unused") }, { error("unused") },
        )
        hpBar.bgSemaphore = 1

        for (critical in listOf(false, true)) {
            assertFalse(skills.startCasting(Anim(), critical))
        }
        assertEquals(0, started, "procs started")
        assertEquals(1, hpBar.bgSemaphore)
    }
}
