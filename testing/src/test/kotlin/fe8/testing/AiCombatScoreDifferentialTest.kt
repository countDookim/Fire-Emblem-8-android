package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.AiCombatSimulationSt
import fe8.game.bm.AiState
import fe8.game.bm.BmBattle
import fe8.game.bm.BmMap
import fe8.game.bm.BmSt
import fe8.game.bm.ChapterData
import fe8.game.bm.CpBattle
import fe8.game.bm.CpDecide
import fe8.game.bm.CpUtility
import fe8.game.bm.EntityBmMaps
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
 * Differential verification for `EP12-score-p1` and `EP12-score-p2` against
 * `ram_trace_ai_score_combat_p1` and `ram_trace_ai_score_combat_p2` (`chapter6.sav` Turn 2
 * enemy combat evaluation at `f2856..2857`).
 */
class AiCombatScoreDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(ref.root.parentFile.parentFile, "baserom.gba")

    private fun u16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, off: Int): Int =
        u16(b, off) or (u16(b, off + 2) shl 16)

    private fun u8At(ew: ByteArray, iw: ByteArray, addr: Int): Int = when {
        addr in 0x02000000 until 0x02040000 -> ew[addr - 0x02000000].toInt() and 0xFF
        addr in 0x03000000 until 0x03008000 -> iw[addr - 0x03000000].toInt() and 0xFF
        else -> error("Address out of EWRAM/IWRAM: 0x${addr.toString(16)}")
    }

    private fun u32At(ew: ByteArray, iw: ByteArray, addr: Int): Int = when {
        addr in 0x02000000 until 0x02040000 -> u32(ew, addr - 0x02000000)
        addr in 0x03000000 until 0x03008000 -> u32(iw, addr - 0x03000000)
        else -> error("Address out of EWRAM/IWRAM: 0x${addr.toString(16)}")
    }

    private fun loadMapPlane(ew: ByteArray, iw: ByteArray, mapPtrOff: Int, plane: BmMap.Pool, w: Int, h: Int) {
        val mapPtr = u32(ew, mapPtrOff)
        for (y in 0 until h) {
            val rowPtr = u32At(ew, iw, mapPtr + y * 4)
            for (x in 0 until w) {
                plane[y, x] = u8At(ew, iw, rowPtr + x)
            }
        }
    }

    private fun makeSetup(
        rom: RomView,
        ew: ByteArray,
        iw: ByteArray,
        initCoeff: Boolean = true,
    ): Pair<CpBattle, BmBattle> {
        val w = u16(ew, BM_MAP_SIZE)
        val h = u16(ew, BM_MAP_SIZE + 2)
        val map = BmMap(rom, ChapterData(rom), BmSt()).also { it.initChapterMap(6) }
        loadMapPlane(ew, iw, BM_MAP_UNIT, map.unit, w, h)
        loadMapPlane(ew, iw, BM_MAP_TERRAIN, map.terrain, w, h)
        loadMapPlane(ew, iw, BM_MAP_MOVEMENT, map.movement, w, h)
        loadMapPlane(ew, iw, BM_MAP_OTHER, map.other, w, h)

        val units = UnitTable(rom).also { it.loadFrom(ew) }
        val playSt = PlaySt().also { it.decode(ew, G_PLAY_ST) }
        val bmSt = BmSt()
        val rng = RngService()
        val loader = UnitLoader(units, rom, { 0 }, rng, { false })
        val aiState = AiState().also { it.combatWeightTableId = ew[G_AI_STATE + 0x7D].toInt() and 0xFF }
        val active = ActiveUnit().also { it.unit = ew[ACTIVE_UNIT_ID].toInt() and 0xFF }
        val entityMaps = EntityBmMaps(map, units, playSt)
        val util = CpUtility(rom, units, playSt, aiState, loader, map, entityMaps, active)
        val decide = CpDecide(ProcEngine(), units, aiState, active, util, entityMaps, rom, loader, map).also {
            util.decide = it
        }
        val battle = BmBattle(rom, units, loader, playSt, bmSt) { y, x -> map.terrain[y, x] }
        ew.copyInto(battle.actor.bytes, 0, G_BATTLE_ACTOR, G_BATTLE_ACTOR + 0x80)
        ew.copyInto(battle.target.bytes, 0, G_BATTLE_TARGET, G_BATTLE_TARGET + 0x80)
        val cpBattle = CpBattle(rom, units, aiState, active, map, entityMaps, loader, decide, util, playSt)
        cpBattle.battleUnits = battle
        if (initCoeff) cpBattle.aiComputeCombatScore(AiCombatSimulationSt())
        return cpBattle to battle
    }

    private fun loadCalls(dir: File): Map<String, List<Int>> =
        File(dir, "calls.txt").readLines()
            .filter { it.isNotBlank() }
            .associate { line ->
                val p = line.trim().split(Regex("\\s+"))
                p[0] to p.drop(2).map { it.toLong(16).toInt() }
            }

    @Test
    @VerifiesPort(
        "AiGetOpponentLowHpScoreComponent",
        "AiGetTurnCombatScoreComponent",
        "AiGetDamageTakenScoreComponent",
        "AiGetDangerScoreComponent",
    )
    fun `combat score components match ch6 combat capture`() {
        val dir = File(ref.root, "ram_trace_ai_score_combat_p1")
        assumeTrue(File(dir, "calls.txt").isFile && romFile.isFile, "Missing capture or ROM")
        val rom = RomView.ofRom(romFile.readBytes())
        val calls = loadCalls(dir)

        for (k in 1..3) {
            for ((fn, eval) in listOf(
                "AiGetOpponentLowHpScoreComponent" to { cb: CpBattle -> cb.aiGetOpponentLowHpScoreComponent() },
                "AiGetTurnCombatScoreComponent" to { cb: CpBattle -> cb.aiGetTurnCombatScoreComponent() },
                "AiGetDamageTakenScoreComponent" to { cb: CpBattle -> cb.aiGetDamageTakenScoreComponent() },
                "AiGetDangerScoreComponent" to { cb: CpBattle -> cb.aiGetDangerScoreComponent() },
            )) {
                val ew = File(dir, "call_${fn}_${k}_entry.ewram.bin").readBytes()
                val iw = File(dir, "call_${fn}_${k}_entry.iwram.bin").readBytes()
                val expected = checkNotNull(calls["call_${fn}_${k}_exit"])[1]
                val (cpBattle, _) = makeSetup(rom, ew, iw)
                assertEquals(expected, eval(cpBattle), "$fn #$k")
            }
        }
    }

    @Test
    @VerifiesPort(
        "AiGetLowHpScoreComponent",
        "AiGetFriendZoneCombatPositionScoreComponent",
        "AiGetCombatPositionScore",
    )
    fun `position score and low hp components match ch6 combat capture`() {
        val dir = File(ref.root, "ram_trace_ai_score_combat_p2")
        assumeTrue(File(dir, "calls.txt").isFile && romFile.isFile, "Missing capture or ROM")
        val rom = RomView.ofRom(romFile.readBytes())
        val calls = loadCalls(dir)

        for (k in 1..3) {
            val ew = File(dir, "call_AiGetLowHpScoreComponent_${k}_entry.ewram.bin").readBytes()
            val iw = File(dir, "call_AiGetLowHpScoreComponent_${k}_entry.iwram.bin").readBytes()
            val expected = checkNotNull(calls["call_AiGetLowHpScoreComponent_${k}_exit"])[1]
            val (cpBattle, _) = makeSetup(rom, ew, iw)
            assertEquals(expected, cpBattle.aiGetLowHpScoreComponent(), "AiGetLowHpScoreComponent #$k")
        }

        val targetIds = intArrayOf(0x05, 0x05, 0x06, 0x0A)
        for (k in 1..4) {
            val fzEntry = checkNotNull(calls["call_AiGetFriendZoneCombatPositionScoreComponent_${k}_entry"])
            val fzExit = checkNotNull(calls["call_AiGetFriendZoneCombatPositionScoreComponent_${k}_exit"])
            val ewFz = File(dir, "call_AiGetFriendZoneCombatPositionScoreComponent_${k}_entry.ewram.bin").readBytes()
            val iwFz = File(dir, "call_AiGetFriendZoneCombatPositionScoreComponent_${k}_entry.iwram.bin").readBytes()
            val (cbFz, _) = makeSetup(rom, ewFz, iwFz, initCoeff = false)
            assertEquals(
                fzExit[1],
                cbFz.aiGetFriendZoneCombatPositionScoreComponent(fzEntry[1], fzEntry[2]),
                "AiGetFriendZoneCombatPositionScoreComponent #$k",
            )

            val cpEntry = checkNotNull(calls["call_AiGetCombatPositionScore_${k}_entry"])
            val cpExit = checkNotNull(calls["call_AiGetCombatPositionScore_${k}_exit"])
            val ewCp = File(dir, "call_AiGetCombatPositionScore_${k}_entry.ewram.bin").readBytes()
            val iwCp = File(dir, "call_AiGetCombatPositionScore_${k}_entry.iwram.bin").readBytes()
            val (cbCp, _) = makeSetup(rom, ewCp, iwCp, initCoeff = false)
            val st = AiCombatSimulationSt().also {
                it.xMove = cpEntry[1]
                it.yMove = cpEntry[2]
                it.targetId = targetIds[k - 1]
            }
            assertEquals(
                cpExit[1],
                cbCp.aiGetCombatPositionScore(cpEntry[1], cpEntry[2], st),
                "AiGetCombatPositionScore #$k",
            )
        }
    }

    private companion object {
        const val ACTIVE_UNIT_ID = 0x02BE44
        const val G_PLAY_ST = 0x02BCF0
        const val BM_MAP_SIZE = 0x02E4D4
        const val BM_MAP_UNIT = 0x02E4D8
        const val BM_MAP_TERRAIN = 0x02E4DC
        const val BM_MAP_MOVEMENT = 0x02E4E0
        const val BM_MAP_OTHER = 0x02E4F0
        const val G_BATTLE_ACTOR = 0x03A4EC
        const val G_BATTLE_TARGET = 0x03A56C
        const val G_AI_STATE = 0x03AA04
    }
}
