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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `EP1b-heal` against `ram_trace_phase_terrain_heal`
 * (`EP1b-heal-cap`, `assets-206c986`).
 */
class TerrainHealPhaseDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assetsDir = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val runDir = "ram_trace_phase_terrain_heal"

    private fun u16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, off: Int): Int =
        u16(b, off) or (u16(b, off + 2) shl 16)

    private fun loadMap(rom: RomView, ew: ByteArray): BmMap {
        val w = u16(ew, 0x02E4D4)
        val h = u16(ew, 0x02E4D6)
        val map = BmMap(rom, ChapterData(rom), BmSt())
        map.initChapterMap(1)
        val tptr = u32(ew, 0x02E4DC)
        for (y in 0 until h) {
            val rowPtr = u32(ew, (tptr - 0x02000000) + y * 4) - 0x02000000
            for (x in 0 until w) {
                map.terrain[y, x] = ew[rowPtr + x].toInt() and 0xFF
            }
        }
        return map
    }

    private fun loadBlueUnits(units: UnitTable, ew: ByteArray) {
        val base = 0x02BE4C
        for (i in 0 until 62) {
            val src = base + i * UnitTable.UNIT_SIZE
            val dst = units.unitOffset(i + 1)
            ew.copyInto(units.bytes, dst, src, src + UnitTable.UNIT_SIZE)
        }
    }

    @Test
    @VerifiesPort(
        "MakeTerrainHealTargetList",
        "GetTerrainHealAmount",
        "GetTerrainHealsStatus",
        "ApplyHazardHealing",
        "BeginUnitHealAnim",
        "TerrainHealDisplay_Display",
        "FinishDamageDisplay",
        "TerrainHealDisplay_Next",
    )
    fun terrainHealTargetAndDisplayMatchCapture() {
        val romFile = File(assetsDir, "baserom.gba")
        assumeTrue(romFile.isFile, "Missing $romFile")
        val dir = File(ref.root, runDir)
        assumeTrue(File(dir, "calls.txt").isFile, "Missing calls.txt")

        val rom = RomView.ofRom(romFile.readBytes())
        val ewEntry = File(dir, "call_MakeTerrainHealTargetList_3_exit.ewram.bin").readBytes()
        val ewDispOut = File(dir, "call_TerrainHealDisplay_Display_1_exit.ewram.bin").readBytes()
        val ewNextIn = File(dir, "call_TerrainHealDisplay_Next_1_entry.ewram.bin").readBytes()
        val ewNextOut = File(dir, "call_TerrainHealDisplay_Next_1_exit.ewram.bin").readBytes()

        val units = UnitTable(rom)
        loadBlueUnits(units, ewEntry)
        val targets = SelectTargets()
        val map = loadMap(rom, ewEntry)
        val traps = MapTraps(ByteArray(MapTraps.POOL_SIZE), map, units, PlaySt(), Fe8EventFlags.create(), targets)
        val phaseTargets = PhaseTargets(
            rom = rom,
            units = units,
            targets = targets,
            map = map,
            traps = traps,
            rng = RngService(),
            maxHp = { id -> units.bytes[units.unitOffset(id) + 0x12].toInt() and 0xFF },
        )

        // Verify terrain heal lookups against Fort (0x0A) and ordinary grass/plain (0x01).
        assertEquals(20, phaseTargets.getTerrainHealAmount(0x0A), "Fort heal amount")
        assertEquals(0, phaseTargets.getTerrainHealAmount(0x01), "Plain heal amount")
        assertEquals(0, phaseTargets.getTerrainHealsStatus(0x01), "Plain heals status")

        // Verify MakeTerrainHealTargetList(FACTION_BLUE) matches sSelectTargetCount / sSelectTargetList.
        phaseTargets.makeTerrainHealTargetList(0x00)
        val expectedCount = u32(ewEntry, 0x03E0EC)
        assertEquals(expectedCount, targets.getSelectTargetCount(), "Blue terrain heal target count")
        for (i in 0 until expectedCount) {
            val off = 0x03DDEC + i * 12
            assertEquals(ewEntry[off].toInt(), targets.targetX(i), "target[$i] x")
            assertEquals(ewEntry[off + 1].toInt(), targets.targetY(i), "target[$i] y")
            assertEquals(ewEntry[off + 2].toInt(), targets.targetUid(i), "target[$i] uid")
            assertEquals(ewEntry[off + 3].toInt(), targets.targetExtra(i), "target[$i] extra")
        }

        // Set up PhaseAilments with battle-actor capture hooks.
        var actorWeapon = 0
        var actorHpInitial = 0
        var actorHp = 0
        var hitHpChange = 0
        var hiddenUid = -1
        var shownUid = -1
        var endedMus = false
        var hitTerminated = false
        var animStarted = false

        val ailments = PhaseAilments(
            units = units,
            targets = targets,
            maxHp = { id -> units.bytes[units.unitOffset(id) + 0x12].toInt() and 0xFF },
        )
        val capturedSubject = ewNextIn[0x03A958 + 0x0C].toInt() and 0xFF
        val capturedNextActorHp = ewNextIn[0x03A4EC + 0x13].toInt() and 0xFF

        ailments.hooks.apply {
            hideUnitSprite = { hiddenUid = it }
            showUnitSprite = { shownUid = it }
            endAllMus = { endedMus = true }
            actionSubjectIndex = { capturedSubject }
            battleInitItemEffect = { uid, _ ->
                actorHpInitial = units.currentHp(uid)
                actorHp = actorHpInitial
            }
            setBattleActorWeapon = { actorWeapon = it }
            battleActorHpInitial = { actorHpInitial }
            battleActorHp = { actorHp }
            setBattleActorHp = { actorHp = it }
            setBattleHitHpChange = { hitHpChange = it }
            battleHitTerminate = { hitTerminated = true }
            beginBattleAnimations = { animStarted = true }
        }

        val engine = ProcEngine()
        val script = ProcScript("TerrainHealTest", listOf(ProcScripts.end()), PhaseAilments::State)
        val proc = engine.start(script, 0)

        // TerrainHealDisplay_Display -> BeginUnitHealAnim.
        ailments.terrainHealDisplayDisplay(proc)
        assertEquals(3, hiddenUid, "HideUnitSprite called for Franz")
        assertEquals(u16(ewDispOut, 0x03A4EC + 0x48), actorWeapon, "gBattleActor.weapon")
        assertEquals(ewDispOut[0x03A4EC + 0x72].toInt() and 0xFF, actorHpInitial, "hpInitial")
        assertEquals(ewDispOut[0x03A4EC + 0x13].toInt() and 0xFF, actorHp, "actor curHP")
        assertEquals(ewDispOut[0x03A5EC + 3].toInt(), hitHpChange, "battleHit hpChange")
        assertTrue(hitTerminated && animStarted, "BattleHitTerminate + BeginBattleAnimations")

        // FinishDamageDisplay restores gActionData.subjectIndex's map sprite when gBattleActor.unit.curHP != 0.
        actorHp = capturedNextActorHp
        ailments.finishDamageDisplay()
        assertTrue(endedMus, "EndAllMus called")
        assertEquals(capturedSubject, shownUid, "ShowUnitSprite called for gActionData.subjectIndex")

        // TerrainHealDisplay_Next -> ApplyHazardHealing commits 15 -> 19 and increments index.
        ailments.terrainHealDisplayNext(proc)
        val expectedFranzHp = ewNextOut[0x02BEDC + 0x13].toInt() and 0xFF
        val expectedIndex = u16(ewNextOut, 0x025234 + 0x4C).toShort().toInt()
        assertEquals(expectedFranzHp, units.currentHp(3), "Franz HP after terrain heal")
        assertEquals(expectedIndex, (proc.state as PhaseAilments.State).index, "proc->unk_4C")
    }
}
