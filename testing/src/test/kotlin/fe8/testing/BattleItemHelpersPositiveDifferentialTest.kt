package fe8.testing

import fe8.game.bm.BmBattle
import fe8.game.bm.BmSt
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import fe8.game.RomView
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `EP-29a` against `ram_trace_battle_item_helpers_positive`
 * (`assets-87a99d3`), verifying both `0` and `1` return branches of `IsItemCoveringRange` and
 * `IsItemEffectiveAgainst`.
 */
class BattleItemHelpersPositiveDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val romFile = File(ref.root.parentFile.parentFile, "baserom.gba")

    private fun makeBattle(rom: RomView): BmBattle {
        val table = UnitTable(rom)
        val loader = UnitLoader(table, rom, { 0 }, RngService(), { false })
        return BmBattle(rom, table, loader, PlaySt(), BmSt()) { _, _ -> 0 }
    }

    @Test
    @VerifiesPort("IsItemCoveringRange", "IsItemEffectiveAgainst")
    fun `item range and effectiveness match both branches in capture`() {
        val dir = File(ref.root, "ram_trace_battle_item_helpers_positive")
        val callsFile = File(dir, "calls.txt")
        assumeTrue(callsFile.isFile && romFile.isFile, "Missing capture or ROM")

        val rom = RomView.ofRom(romFile.readBytes())
        val battle = makeBattle(rom)

        val entries = mutableMapOf<String, List<String>>()
        val exits = mutableMapOf<String, List<String>>()
        callsFile.forEachLine { line ->
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.size < 7) return@forEachLine
            val tag = parts[0]
            when {
                tag.endsWith("_entry") -> entries[tag.removeSuffix("_entry")] = parts
                tag.endsWith("_exit") -> exits[tag.removeSuffix("_exit")] = parts
            }
        }

        var coverTrue = 0
        var coverFalse = 0
        var effTrue = 0
        var effFalse = 0

        for ((key, en) in entries.toSortedMap()) {
            val ex = exits[key] ?: continue
            val r0In = en[3].toLong(16).toInt()
            val r1In = en[4].toLong(16).toInt()
            val expected = ex[3].toLong(16).toInt() != 0
            when {
                key.startsWith("call_IsItemCoveringRange_") -> {
                    val actual = battle.isItemCoveringRange(r0In, r1In)
                    assertEquals(expected, actual, "$key item=0x${r0In.toString(16)} range=$r1In")
                    if (actual) coverTrue++ else coverFalse++
                }
                key.startsWith("call_IsItemEffectiveAgainst_") -> {
                    val ew = File(dir, "${key}_entry.ewram.bin").readBytes()
                    val unitOff = r1In - EWRAM_BASE
                    val actual = battle.isItemEffectiveAgainst(r0In and 0xFFFF, ew, unitOff)
                    assertEquals(expected, actual, "$key item=0x${(r0In and 0xFFFF).toString(16)}")
                    if (actual) effTrue++ else effFalse++
                }
            }
        }

        assertEquals(18, coverTrue, "IsItemCoveringRange true count")
        assertEquals(4, coverFalse, "IsItemCoveringRange false count")
        assertEquals(4, effTrue, "IsItemEffectiveAgainst true count")
        assertEquals(6, effFalse, "IsItemEffectiveAgainst false count")
    }

    private companion object {
        const val EWRAM_BASE = 0x02000000
    }
}
