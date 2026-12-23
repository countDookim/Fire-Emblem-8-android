package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.AiDecision
import fe8.game.bm.AiState
import fe8.game.bm.BmBattle
import fe8.game.bm.BmMap
import fe8.game.bm.BmSt
import fe8.game.bm.ChapterData
import fe8.game.bm.CpEquip
import fe8.game.bm.CpPhase
import fe8.game.bm.CpUtility
import fe8.game.bm.EntityBmMaps
import fe8.game.bm.ItemInfo
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.proc.ProcEngine
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `EP12-score-p3` against `ram_trace_ai_multi_score`
 * (`EP12-score-cap`, `assets-abd7ef1`).
 */
class AiOrderAndEquipDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assetsDir = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val runDir = "ram_trace_ai_multi_score"

    private data class Call(val label: String, val r0: Int, val r1: Int)

    private fun readCalls(): Map<String, Call> {
        val file = File(ref.root, "$runDir/calls.txt")
        assumeTrue(file.isFile, "Missing $file")
        val out = mutableMapOf<String, Call>()
        for (line in file.readLines()) {
            val p = line.trim().split(' ')
            if (p.size < 6) continue
            out[p[0]] = Call(p[0], p[3].toLong(16).toInt(), p[4].toLong(16).toInt())
        }
        return out
    }

    private fun setupPhase(ew: ByteArray, rom: RomView): CpPhase {
        val playSt = PlaySt().apply { decode(ew, 0x02BCF0) }
        val units = UnitTable(rom).also { it.loadFrom(ew) }
        val rng = RngService()
        val loader = UnitLoader(units, rom, { 0 }, rng, { false })
        val bmSt = BmSt()
        val map = BmMap(rom, ChapterData(rom), bmSt).also { it.initChapterMap(playSt.chapterIndex) }
        val entityMaps = EntityBmMaps(map, units, playSt)
        val active = ActiveUnit()
        return CpPhase(ProcEngine(), rom, playSt, units, loader, map, entityMaps, active, rng)
    }

    @Test
    @VerifiesPort("GetUnitBattleAiPriority", "GetUnitAiPriority", "SortAiUnitList")
    fun aiPrioritiesAndSortMatchCh6Capture() {
        val romFile = File(assetsDir, "baserom.gba")
        assumeTrue(romFile.isFile, "Missing $romFile")
        val rom = RomView.ofRom(romFile.readBytes())
        val calls = readCalls()
        val dir = File(ref.root, runDir)

        // Check all 27 GetUnitBattleAiPriority and GetUnitAiPriority calls.
        for (i in 1..27) {
            val bpIn = calls.getValue("call_GetUnitBattleAiPriority_${i}_entry")
            val bpOut = calls.getValue("call_GetUnitBattleAiPriority_${i}_exit")
            val ew = File(dir, "${bpIn.label}.ewram.bin").readBytes()
            val phase = setupPhase(ew, rom)
            val unitId = ew[bpIn.r0 - 0x02000000 + 0x0B].toInt() and 0xFF
            assertEquals(bpOut.r0, phase.getUnitBattleAiPriority(unitId), "GetUnitBattleAiPriority #$i (0x${unitId.toString(16)})")

            val apIn = calls.getValue("call_GetUnitAiPriority_${i}_entry")
            val apOut = calls.getValue("call_GetUnitAiPriority_${i}_exit")
            val ewA = File(dir, "${apIn.label}.ewram.bin").readBytes()
            val phaseA = setupPhase(ewA, rom)
            val unitIdA = ewA[apIn.r0 - 0x02000000 + 0x0B].toInt() and 0xFF
            assertEquals(apOut.r0, phaseA.getUnitAiPriority(unitIdA), "GetUnitAiPriority #$i (0x${unitIdA.toString(16)})")
        }

        // Check both SortAiUnitList calls (call #1 = 24 red units, call #2 = 3 green units).
        for (callNum in 1..2) {
            val entry = calls.getValue("call_SortAiUnitList_${callNum}_entry")
            val ewIn = File(dir, "${entry.label}.ewram.bin").readBytes()
            val ewOut = File(dir, "call_SortAiUnitList_${callNum}_exit.ewram.bin").readBytes()
            val phase = setupPhase(ewIn, rom)
            val count = phase.buildAiUnitList()
            assertEquals(entry.r0, count, "SortAiUnitList #$callNum count")
            phase.sortAiUnitList(count)
            for (k in 0 until count) {
                val expectedId = ewOut[0x03AA04 + k].toInt() and 0xFF
                val actualId = phase.aiState.units[k].toInt() and 0xFF
                assertEquals(expectedId, actualId, "SortAiUnitList #$callNum slot $k")
            }
        }
    }

    @Test
    fun zeroDangerEquipMatchesCh6Capture() {
        val romFile = File(assetsDir, "baserom.gba")
        assumeTrue(romFile.isFile, "Missing $romFile")
        val rom = RomView.ofRom(romFile.readBytes())
        val calls = readCalls()
        val dir = File(ref.root, runDir)

        for (callNum in 1..2) {
            val entry = calls.getValue("call_AiEquipBestConsideringDanger_${callNum}_entry")
            val ewIn = File(dir, "${entry.label}.ewram.bin").readBytes()
            val ewOut = File(dir, "call_AiEquipBestConsideringDanger_${callNum}_exit.ewram.bin").readBytes()
            val playSt = PlaySt().apply { decode(ewIn, 0x02BCF0) }
            val units = UnitTable(rom).also { it.loadFrom(ewIn) }
            val rng = RngService()
            val loader = UnitLoader(units, rom, { 0 }, rng, { false })
            val bmSt = BmSt()
            val map = BmMap(rom, ChapterData(rom), bmSt).also { it.initChapterMap(playSt.chapterIndex) }
            val entityMaps = EntityBmMaps(map, units, playSt)
            val active = ActiveUnit()
            val battle = BmBattle(rom, units, loader, playSt, bmSt) { y, x -> map.terrain[y, x] }
            val decision = AiDecision()
            val util = CpUtility(
                rom, units, playSt, AiState(), loader, map, entityMaps, active,
            )
            val equip = CpEquip(rom, units, active, decision, map, loader, battle, util)
            val cpEntry = calls.getValue("call_CpPerform_EquipBest_${callNum}_entry")
            val cpEw = File(dir, "${cpEntry.label}.ewram.bin").readBytes()
            active.unit = cpEw[0x03AA94 + 1].toInt() and 0xFF
            decision.xMove = cpEw[0x03AA94 + 2].toInt() and 0xFF
            decision.yMove = cpEw[0x03AA94 + 3].toInt() and 0xFF
            equip.cpPerformEquipBest()
            val flags = IntArray(5)
            equip.aiEquipBestConsideringDanger(entry.r0, entry.r1, flags)
            assertEquals(0, entry.r0 + entry.r1, "zero danger args #$callNum")
            for (b in 0 until 0x48 * 24) {
                assertEquals(ewOut[0x02CFBC + b], units.bytes[units.unitOffset(0x81) + b], "red byte $b")
            }
        }
    }
}
