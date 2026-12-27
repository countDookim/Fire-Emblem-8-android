package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BmMap
import fe8.game.bm.BmSt
import fe8.game.bm.ChapterData
import fe8.game.bm.MapTraps
import fe8.game.bm.PhaseAilments
import fe8.game.bm.PhaseTargets
import fe8.game.bm.PlaySt
import fe8.game.bm.SelectTargets
import fe8.game.bm.UnitTable
import fe8.game.flags.Fe8EventFlags
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `EP1b-poison` against `ram_trace_phase_poison_decay`, covering
 * `MakePoisonDamageTargetList`, `BeginUnitPoisonDamageAnim`, `PoisonDamageDisplay_Display`, and
 * `PoisonDamageDisplay_Next` on `chapter6.sav` Turn 10 Green Phase (`GREEN[2]` `0x43` at `(25,12)`
 * takes fatal poison damage `1 -> 0` in fog).
 */
class PoisonPhaseDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(ref.root.parentFile.parentFile, "baserom.gba")

    private fun u16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, off: Int): Int =
        u16(b, off) or (u16(b, off + 2) shl 16)

    @Test
    @VerifiesPort(
        "MakePoisonDamageTargetList",
        "BeginUnitPoisonDamageAnim",
        "PoisonDamageDisplay_Display",
        "PoisonDamageDisplay_Next",
    )
    fun `poison target list, anim setup, fog fade, and fatal tick match capture`() {
        val dir = File(ref.root, "ram_trace_phase_poison_decay")
        val makeInFile = File(dir, "call_MakePoisonDamageTargetList_1_entry.ewram.bin")
        assumeTrue(makeInFile.isFile && romFile.isFile, "Missing capture or ROM")

        val rom = RomView.ofRom(romFile.readBytes())
        val makeIn = makeInFile.readBytes()
        val makeOut = File(dir, "call_MakePoisonDamageTargetList_1_exit.ewram.bin").readBytes()
        val animOut = File(dir, "call_BeginUnitPoisonDamageAnim_1_exit.ewram.bin").readBytes()
        val nextIn = File(dir, "call_PoisonDamageDisplay_Next_1_entry.ewram.bin").readBytes()
        val nextOut = File(dir, "call_PoisonDamageDisplay_Next_1_exit.ewram.bin").readBytes()

        // 1. Seed RngService from gRNState (0x03000000) in call_MakePoisonDamageTargetList_1_entry.iwram.bin.
        val makeInIw = File(dir, "call_MakePoisonDamageTargetList_1_entry.iwram.bin").readBytes()
        val rng = RngService()
        rng.primary.load(u16(makeInIw, 0), u16(makeInIw, 2), u16(makeInIw, 4))

        val units = UnitTable(rom).also { it.loadFrom(makeIn) }
        val targets = SelectTargets()
        val map = BmMap(rom, ChapterData(rom), BmSt()).also { it.initChapterMap(6) }
        val traps = MapTraps(ByteArray(MapTraps.POOL_SIZE), map, units, PlaySt(), Fe8EventFlags.create(), targets)
        val phaseTargets = PhaseTargets(
            rom = rom,
            units = units,
            targets = targets,
            map = map,
            traps = traps,
            rng = rng,
            maxHp = { id -> units.bytes[units.unitOffset(id) + 0x12].toInt() and 0xFF },
        )

        phaseTargets.makePoisonDamageTargetList(0x40)
        assertEquals(1, targets.getSelectTargetCount(), "poison target count")
        val expX = makeOut[G_TARGET_LIST + 0].toInt() and 0xFF
        val expY = makeOut[G_TARGET_LIST + 1].toInt() and 0xFF
        val expUid = makeOut[G_TARGET_LIST + 2].toInt() and 0xFF
        val expExtra = makeOut[G_TARGET_LIST + 3].toInt() and 0xFF
        assertEquals(expX, targets.targetX(0), "target x")
        assertEquals(expY, targets.targetY(0), "target y")
        assertEquals(expUid, targets.targetUid(0), "target uid")
        assertEquals(expExtra, targets.targetExtra(0), "target damage roll")

        // 2. Verify PoisonDamageDisplay_Display -> BeginUnitPoisonDamageAnim (curHP still 1 so RenderBmMapOnBg2 does not run).
        val nextUnits = UnitTable(rom).also { it.loadFrom(nextIn) }
        val ailments = PhaseAilments(
            units = nextUnits,
            targets = targets,
            maxHp = { id -> nextUnits.bytes[nextUnits.unitOffset(id) + 0x12].toInt() and 0xFF },
        )
        val visionRange = nextIn[G_PLAY_ST + 0x0D].toInt() and 0xFF
        var hiddenUid = -1
        var initEffectUid = -1
        var initEffectSlot = -99
        var hitTerminated = false
        var battleActorHp = nextUnits.currentHp(expUid)
        val initialHp = battleActorHp
        var hpChange = 0
        var hitInfo = 0
        var animStarted = false
        var fogBg2Rendered = false
        var waitChecked = false
        var spritesRefreshed = false

        ailments.hooks.hideUnitSprite = { hiddenUid = it }
        ailments.hooks.battleInitItemEffect = { uid, slot ->
            initEffectUid = uid
            initEffectSlot = slot
        }
        ailments.hooks.battleActorHpInitial = { initialHp }
        ailments.hooks.battleActorHp = { battleActorHp }
        ailments.hooks.setBattleActorHp = { battleActorHp = it }
        ailments.hooks.setBattleHitHpChange = { hpChange = it }
        ailments.hooks.orBattleHitInfo = { hitInfo = hitInfo or it }
        ailments.hooks.battleHitTerminate = { hitTerminated = true }
        ailments.hooks.beginMapAnimForPoisonDmg = { animStarted = true }
        ailments.hooks.chapterVisionRange = { visionRange }
        ailments.hooks.renderBmMapOnBg2 = { fogBg2Rendered = true }
        ailments.hooks.actionSubjectIndex = { expUid }
        ailments.hooks.checkForWaitEvents = { waitChecked = true; false }
        ailments.hooks.refreshUnitSprites = { spritesRefreshed = true }

        val proc = ProcEngine().start(
            ProcScript("PoisonPhaseTest", listOf(ProcScripts.end()), PhaseAilments::State),
            0,
        )

        ailments.poisonDamageDisplayDisplay(proc)
        assertEquals(expUid, hiddenUid, "HideUnitSprite uid")
        assertEquals(expUid, initEffectUid, "BattleInitItemEffect uid")
        assertEquals(-1, initEffectSlot, "BattleInitItemEffect slot")
        assertEquals(animOut[G_BATTLE_ACTOR + 0x13].toInt() and 0xFF, battleActorHp, "battle actor clamped HP")
        assertEquals(initialHp, hpChange, "gBattleHitIterator->hpChange")
        assertTrue((hitInfo and PhaseAilments.BATTLE_HIT_INFO_FINISHES) != 0, "FINISHES flag")
        assertTrue(hitTerminated, "BattleHitTerminate called")
        assertTrue(animStarted, "BeginMapAnimForPoisonDmg called")
        assertFalse(fogBg2Rendered, "RenderBmMapOnBg2 must not run while curHP is still 1")

        // 3. Verify PoisonDamageDisplay_Next matches exit unit HP, status, and index.
        ailments.poisonDamageDisplayNext(proc)
        val unitOff = G_UNIT_GREEN + 2 * UNIT_SIZE
        assertEquals(nextOut[unitOff + 0x13].toInt() and 0xFF, nextUnits.currentHp(expUid), "post-tick HP")
        assertEquals(nextOut[unitOff + 0x30].toInt() and 0xFF, nextUnits.bytes[nextUnits.unitOffset(expUid) + 0x30].toInt() and 0xFF, "post-tick status")
        assertEquals(1, (proc.state as PhaseAilments.State).index, "proc->unk_4C incremented")
        assertTrue(waitChecked, "CheckForWaitEvents called on death")
        assertTrue(spritesRefreshed, "RefreshUnitSprites called on death")
    }

    private companion object {
        const val G_PLAY_ST = 0x02BCF0
        const val G_UNIT_GREEN = 0x02DDCC
        const val G_BATTLE_ACTOR = 0x03A4EC
        const val G_TARGET_LIST = 0x03DDEC
        const val UNIT_SIZE = 0x48
    }
}
