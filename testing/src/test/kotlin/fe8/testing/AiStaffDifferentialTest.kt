package fe8.testing

import fe8.game.RomView
import fe8.game.bm.CpStaff
import fe8.game.bm.ItemInfo
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `EP12-staff-p1` against `ram_trace_ai_staff` (`assets-ca0e4fc`).
 * Covers the captured no-valid-target branch of `GetAiStaffFuncIndex`, `AiTryDoStaff`, and
 * `AiStaffHealMendRecover` (`src/cp_staff.c`).
 */
class AiStaffDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assetsDir = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )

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

    private fun unitEwramOffset(uid: Int): Int = when (uid) {
        in 0x01 until 0x40 -> UNIT_ARRAY_BLUE + (uid - 1) * UNIT_SIZE
        in 0x41 until 0x80 -> UNIT_ARRAY_GREEN + (uid - 0x41) * UNIT_SIZE
        in 0x81 until 0xC0 -> UNIT_ARRAY_RED + (uid - 0x81) * UNIT_SIZE
        else -> -1
    }

    @Test
    @VerifiesPort("GetAiStaffFuncIndex", "AiTryDoStaff", "AiStaffHealMendRecover")
    fun aiStaffEvalMatchesCh6Turn1Capture() {
        val romFile = File(assetsDir, "baserom.gba")
        assumeTrue(romFile.isFile, "Missing $romFile")
        val dir = File(ref.root, "ram_trace_ai_staff")
        val callsFile = File(dir, "calls.txt")
        assumeTrue(callsFile.isFile, "Missing ram_trace_ai_staff/calls.txt")

        val rom = RomView.ofRom(romFile.readBytes())
        val items = ItemInfo(rom)
        val calls = callsFile.readLines()
            .filter { it.isNotBlank() }
            .associate { line ->
                val p = line.trim().split(Regex("\\s+"))
                p[0] to p.drop(2).map { it.toLong(16).toInt() }
            }

        // Verify GetAiStaffFuncIndex for both captured calls (Mend 0x4C -> 1).
        var healCalls = 0
        var staffDecisionSet = false
        var currentUnitOff = 0
        var currentEw = ByteArray(0)
        var currentIw = ByteArray(0)
        var checkedAllyFlags = 0

        val cpStaff = CpStaff()
        cpStaff.hooks.apply {
            canUnitUseStaff = { item -> (items.getItemAttributes(item) and CpStaff.IA_STAFF) != 0 }
            itemAttributes = { item -> items.getItemAttributes(item) }
            itemRequiredExp = { item -> items.getItemRequiredExp(item) }
            activeUnitStatus = { currentEw[currentUnitOff + 0x30].toInt() and 0x0F }
            activeUnitItem = { slot -> u16(currentEw, currentUnitOff + 0x1E + slot * 2) }
            decisionPerformed = { staffDecisionSet }
            setStaffDecision = { _, _, _, _ -> staffDecisionSet = true }
            aiHealThreshold = { currentEw[AI_STATE + 0x7C].toInt() and 0xFF }
            isBerserked = { (currentEw[AI_STATE + 0x78].toInt() and 0x04) != 0 }
            mapWidth = { u16(currentEw, BM_MAP_SIZE) }
            mapHeight = { u16(currentEw, BM_MAP_SIZE + 2) }
            activeUnitId = { currentEw[ACTIVE_UNIT_ID].toInt() and 0xFF }
            movementAt = { x, y ->
                val mapPtr = u32(currentEw, BM_MAP_MOVEMENT)
                val rowPtr = u32At(currentEw, currentIw, mapPtr + y * 4)
                u8At(currentEw, currentIw, rowPtr + x)
            }
            unitIdAt = { x, y ->
                val mapPtr = u32(currentEw, BM_MAP_UNIT)
                val rowPtr = u32At(currentEw, currentIw, mapPtr + y * 4)
                u8At(currentEw, currentIw, rowPtr + x)
            }
            hasHealTargetFlag = { uid ->
                checkedAllyFlags++
                val off = unitEwramOffset(uid)
                off >= 0 && (currentEw[off + 0x0A].toInt() and 0x01) != 0
            }
            safestAdjacentPos = { _, _ ->
                healCalls++
                -1
            }
        }

        for (k in 1..2) {
            val entry = checkNotNull(calls["call_GetAiStaffFuncIndex_${k}_entry"])
            val exit = checkNotNull(calls["call_GetAiStaffFuncIndex_${k}_exit"])
            val item = entry[1]
            val expectedIdx = exit[1]
            assertEquals(expectedIdx, cpStaff.getAiStaffFuncIndex(item), "GetAiStaffFuncIndex #$k")
        }

        // Verify all 24 AiTryDoStaff calls return 0 (no decision performed).
        var staffHealRuns = 0
        cpStaff.hooks.apply {
            activeUnitItem = { slot ->
                val item = u16(currentEw, currentUnitOff + 0x1E + slot * 2)
                if (item != 0 && (items.getItemAttributes(item) and CpStaff.IA_STAFF) != 0) {
                    staffHealRuns++
                }
                item
            }
        }
        for (k in 1..24) {
            val ewIn = File(dir, "call_AiTryDoStaff_${k}_entry.ewram.bin").readBytes()
            val iwIn = File(dir, "call_AiTryDoStaff_${k}_entry.iwram.bin").readBytes()
            val ewOut = File(dir, "call_AiTryDoStaff_${k}_exit.ewram.bin").readBytes()
            val exit = checkNotNull(calls["call_AiTryDoStaff_${k}_exit"])
            currentEw = ewIn
            currentIw = iwIn
            val activePtr = u32(iwIn, ACTIVE_UNIT_IWRAM)
            currentUnitOff = activePtr - 0x02000000
            staffDecisionSet = false

            val performed = cpStaff.aiTryDoStaff()
            assertEquals(exit[1] != 0, performed, "AiTryDoStaff #$k return")
            assertEquals(
                ewOut[AI_DECISION + 0x0A] != 0.toByte(),
                performed,
                "AiTryDoStaff #$k gAiDecision.actionPerformed",
            )
        }
        assertEquals(2, staffHealRuns, "2 enemy units hold a healing staff (Red[8], Red[15])")

        // Verify both AiStaffHealMendRecover calls traverse the captured movement/unit maps and
        // check all non-self reachable allies before leaving gAiDecision untouched.
        val expectedCheckedAllies = intArrayOf(10, 3)
        for (k in 1..2) {
            val ewOut = File(dir, "call_AiStaffHealMendRecover_${k}_exit.ewram.bin").readBytes()
            val iwOut = File(dir, "call_AiStaffHealMendRecover_${k}_exit.iwram.bin").readBytes()
            currentEw = ewOut
            currentIw = iwOut
            staffDecisionSet = false
            checkedAllyFlags = 0
            cpStaff.aiStaffHealMendRecover(0)
            assertEquals(
                expectedCheckedAllies[k - 1],
                checkedAllyFlags,
                "AiStaffHealMendRecover #$k non-self reachable allies checked",
            )
            assertFalse(staffDecisionSet, "AiStaffHealMendRecover #$k sets no decision")
            assertEquals(
                ewOut[AI_DECISION + 0x0A] != 0.toByte(),
                staffDecisionSet,
                "AiStaffHealMendRecover #$k exit actionPerformed",
            )
        }
    }

    @Test
    @VerifiesPort("AiTryDoStaff", "AiStaffHealMendRecover")
    fun aiStaffEvalMatchesCh6PositiveHealCapture() {
        val romFile = File(assetsDir, "baserom.gba")
        assumeTrue(romFile.isFile, "Missing $romFile")
        val dir = File(ref.root, "ram_trace_ai_staff_positive")
        val callsFile = File(dir, "calls.txt")
        assumeTrue(callsFile.isFile, "Missing ram_trace_ai_staff_positive/calls.txt")

        val rom = RomView.ofRom(romFile.readBytes())
        val items = ItemInfo(rom)
        val calls = callsFile.readLines()
            .filter { it.isNotBlank() }
            .associate { line ->
                val p = line.trim().split(Regex("\\s+"))
                p[0] to p.drop(2).map { it.toLong(16).toInt() }
            }

        var currentEw = ByteArray(0)
        var currentIw = ByteArray(0)
        var currentUnitOff = 0
        var decisionSet = false
        var decidedX = -1
        var decidedY = -1
        var decidedTarget = -1
        var decidedSlot = -1
        var safestCalls = 0
        var safestX = -1
        var safestY = -1

        val cpStaff = CpStaff()
        cpStaff.hooks.apply {
            canUnitUseStaff = { item -> (items.getItemAttributes(item) and CpStaff.IA_STAFF) != 0 }
            itemAttributes = { item -> items.getItemAttributes(item) }
            itemRequiredExp = { item -> items.getItemRequiredExp(item) }
            activeUnitStatus = { currentEw[currentUnitOff + 0x30].toInt() and 0x0F }
            activeUnitItem = { slot -> u16(currentEw, currentUnitOff + 0x1E + slot * 2) }
            decisionPerformed = { decisionSet }
            setStaffDecision = { x, y, targetId, itemIdx ->
                decisionSet = true
                decidedX = x
                decidedY = y
                decidedTarget = targetId
                decidedSlot = itemIdx
            }
            aiHealThreshold = { currentEw[AI_STATE + 0x7C].toInt() and 0xFF }
            isBerserked = { (currentEw[AI_STATE + 0x78].toInt() and 0x04) != 0 }
            mapWidth = { u16(currentEw, BM_MAP_SIZE) }
            mapHeight = { u16(currentEw, BM_MAP_SIZE + 2) }
            activeUnitId = { currentEw[ACTIVE_UNIT_ID].toInt() and 0xFF }
            movementAt = { x, y ->
                val mapPtr = u32(currentEw, BM_MAP_MOVEMENT)
                val rowPtr = u32At(currentEw, currentIw, mapPtr + y * 4)
                u8At(currentEw, currentIw, rowPtr + x)
            }
            unitIdAt = { x, y ->
                val mapPtr = u32(currentEw, BM_MAP_UNIT)
                val rowPtr = u32At(currentEw, currentIw, mapPtr + y * 4)
                u8At(currentEw, currentIw, rowPtr + x)
            }
            hasHealTargetFlag = { uid ->
                val off = unitEwramOffset(uid)
                off >= 0 && (currentEw[off + 0x0A].toInt() and 0x01) != 0
            }
            unitCurrentHp = { uid ->
                val off = unitEwramOffset(uid)
                if (off >= 0) currentEw[off + 0x13].toInt() and 0xFF else 0
            }
            unitMaxHp = { uid ->
                val off = unitEwramOffset(uid)
                if (off >= 0) currentEw[off + 0x12].toInt() and 0xFF else 1
            }
            safestAdjacentPos = { x, y ->
                safestCalls++
                safestX = x
                safestY = y
                val ewOut = File(dir, "call_AiStaffHealMendRecover_2_exit.ewram.bin").readBytes()
                val dx = ewOut[AI_DECISION + 0x02].toInt() and 0xFF
                val dy = ewOut[AI_DECISION + 0x03].toInt() and 0xFF
                dx or (dy shl 8)
            }
        }

        // Call #3 of AiTryDoStaff dispatches AiStaffHealMendRecover #2 and sets AI_ACTION_STAFF.
        // Use call_AiStaffHealMendRecover_2_exit dumps which carry the prepared gBmMapMovement/Unit.
        val ewOut = File(dir, "call_AiStaffHealMendRecover_2_exit.ewram.bin").readBytes()
        val iwOut = File(dir, "call_AiStaffHealMendRecover_2_exit.iwram.bin").readBytes()
        val exit = checkNotNull(calls["call_AiTryDoStaff_3_exit"])
        val adjEntry = checkNotNull(calls["call_GetAiSafestAccessibleAdjacentPosition_1_entry"])
        currentEw = ewOut
        currentIw = iwOut
        currentUnitOff = u32(iwOut, ACTIVE_UNIT_IWRAM) - 0x02000000

        val performed = cpStaff.aiTryDoStaff()
        assertEquals(exit[1] != 0, performed, "AiTryDoStaff #3 return (true)")
        assertEquals(1, safestCalls, "GetAiSafestAccessibleAdjacentPosition call count")
        assertEquals(adjEntry[1], safestX, "GetAiSafestAccessibleAdjacentPosition x")
        assertEquals(adjEntry[2], safestY, "GetAiSafestAccessibleAdjacentPosition y")
        assertEquals(ewOut[AI_DECISION + 0x02].toInt() and 0xFF, decidedX, "decision xPos")
        assertEquals(ewOut[AI_DECISION + 0x03].toInt() and 0xFF, decidedY, "decision yPos")
        assertEquals(ewOut[AI_DECISION + 0x06].toInt() and 0xFF, decidedTarget, "decision targetId")
        assertEquals(ewOut[AI_DECISION + 0x07].toInt() and 0xFF, decidedSlot, "decision itemSlot")
    }

    private companion object {
        const val ACTIVE_UNIT_ID = 0x02BE44 // gActiveUnitId (0x0202BE44)
        const val UNIT_ARRAY_BLUE = 0x02BE4C // gUnitArrayBlue (0x0202BE4C)
        const val UNIT_ARRAY_RED = 0x02CFBC // gUnitArrayRed (0x0202CFBC)
        const val UNIT_ARRAY_GREEN = 0x02DDCC // gUnitArrayGreen (0x0202DDCC)
        const val UNIT_SIZE = 0x48 // sizeof(struct Unit)
        const val BM_MAP_SIZE = 0x02E4D4 // gBmMapSize (0x0202E4D4)
        const val BM_MAP_UNIT = 0x02E4D8 // gBmMapUnit (0x0202E4D8)
        const val BM_MAP_MOVEMENT = 0x02E4E0 // gBmMapMovement (0x0202E4E0)
        const val ACTIVE_UNIT_IWRAM = 0x4E50 // gActiveUnit (0x03004E50)
        const val AI_STATE = 0x03AA04 // gAiState
        const val AI_DECISION = 0x03AA94 // gAiDecision
    }
}
