package fe8.testing

import fe8.game.prep.PrepItemTrade
import fe8.game.prep.PrepItemTradeHooks
import fe8.game.prep.PrepItemTradeState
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
 * Differential test for `PW-prep-items-p3` over `ram_trace_prep_items_trade`
 * (`f02029` -> `f02105` -> `f02167`).
 */
class PrepItemTradeDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_prep_items_trade",
    )

    // calls-audit: PrepItemTrade_Loop_MainKeyHandler — ProcScr_PrepItemTradeScreen PROC_REPEAT (src/prep_itemtrade.c:429) runs between PrepItemTrade_Init (f1978) and PrepItemTrade_ApplyItemSwap (f2074) in calls.txt.
    // calls-audit: PrepItemTrade_OnEnd — ProcScr_PrepItemTradeScreen PROC_CALL (src/prep_itemtrade.c:434) runs after B exits loop before PrepItemScreen_SetupGfx_2 (f2117) in calls.txt.
    @Test
    @VerifiesPort(
        "StartPrepItemTradeScreenProc",
        "PrepItemTrade_Init",
        "DrawPrepScreenItems",
        "PrepItemTrade_ApplyItemSwap",
        "PrepItemTrade_Loop_MainKeyHandler",
        "PrepItemTrade_OnEnd",
    )
    fun matchesPrepItemTradeSwapAndExit() {
        val before = ewram("f02029")
        val after = ewram("f02105")
        val inventories = mutableMapOf(
            1 to readItems(before, 0).toMutableList(),
            3 to readItems(before, 2).toMutableList(),
        )
        val drawn = mutableListOf<String>()
        val startedFaces = mutableMapOf<Int, List<Int>>()
        val endedFaces = mutableListOf<Int>()
        var muralEnded = false
        var broke = false
        var bgPrios: List<Int>? = null

        val hooks = object : PrepItemTradeHooks {
            override fun setBgPriorities(bg0: Int, bg1: Int, bg2: Int, bg3: Int) {
                bgPrios = listOf(bg0, bg1, bg2, bg3)
            }
            override fun getUnitItemCount(unitId: Int): Int =
                inventories[unitId]!!.count { it != 0 }
            override fun getUnitItem(unitId: Int, slot: Int): Int = inventories[unitId]!![slot]
            override fun setUnitItem(unitId: Int, slot: Int, item: Int) {
                inventories[unitId]!![slot] = item
            }
            override fun removeInvalidItems(unitId: Int) {
                val compacted = inventories[unitId]!!.filter { it != 0 }.toMutableList()
                while (compacted.size < 5) compacted += 0
                inventories[unitId] = compacted
            }
            override fun drawItemName(
                textSlot: Int,
                tileX: Int,
                tileY: Int,
                color: Int,
                item: Int,
            ) {
                drawn += "$textSlot,$tileX,$tileY,${item.toString(16)}"
            }
            override fun startFace(slot: Int, unitId: Int, x: Int, y: Int, disp: Int) {
                startedFaces[slot] = listOf(x, y, disp)
            }
            override fun endFace(slot: Int) { endedFaces += slot }
            override fun endMuralBackground() { muralEnded = true }
            override fun breakLoop() { broke = true }
        }

        val state = PrepItemTradeState()
        PrepItemTrade.startProc(state, hooks, unitAId = 1, unitBId = 3)
        assertTrue(state.active)
        assertEquals(listOf(1, 2, 0, 3), bgPrios)
        assertEquals(0, state.cursorItemSlot)
        assertEquals(PrepItemTradeState.NONE_SLOT, state.selectedItemSlot)
        assertEquals(listOf(64, -4, before.getInt(0x02515C + 0x30)), startedFaces[0])
        assertEquals(listOf(174, -4, before.getInt(0x025084 + 0x30)), startedFaces[1])
        assertTrue(drawn.contains("15,4,9,1601"))
        assertTrue(drawn.contains("20,18,9,a3f"))

        // Press A on unit A slot 0 -> selects slot 0, jumps cursor to unit B empty slot (11).
        PrepItemTrade.loopMainKeyHandler(state, hooks, newKeys = 1, repeatedKeys = 0)
        assertEquals(0, state.selectedItemSlot)
        assertEquals(11, state.cursorItemSlot)

        // Press A on unit B empty slot -> swaps 0x1601 from unit 1 slot 0 to unit 3 slot 3.
        PrepItemTrade.loopMainKeyHandler(state, hooks, newKeys = 1, repeatedKeys = 0)
        assertEquals(readItems(after, 0), inventories[1])
        assertEquals(readItems(after, 2), inventories[3])
        assertEquals(PrepItemTradeState.NONE_SLOT, state.selectedItemSlot)
        assertEquals(0, state.cursorItemSlot)

        // Press B -> breaks repeat loop and runs OnEnd.
        PrepItemTrade.loopMainKeyHandler(state, hooks, newKeys = 2, repeatedKeys = 0)
        assertTrue(broke)
        PrepItemTrade.onEnd(state, hooks)
        assertTrue(muralEnded)
        assertEquals(listOf(0, 1), endedFaces)
        assertFalse(state.active)
    }

    private fun ewram(frame: String): ByteBuffer =
        ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("$frame.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

    private fun readItems(ram: ByteBuffer, unitSlot: Int): List<Int> {
        val base = 0x02BE4C + unitSlot * 0x48 + 0x1E
        return (0 until 5).map { ram.getShort(base + it * 2).toInt() and 0xFFFF }
    }
}
