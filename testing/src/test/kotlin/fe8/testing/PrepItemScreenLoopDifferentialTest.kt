package fe8.testing

import fe8.game.prep.PrepItemScreen
import fe8.game.prep.PrepItemScreenHooks
import fe8.game.prep.PrepItemScreenState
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
 * Differential test for `PW-prep-items-p2` over `ram_trace_prep_items_trade`
 * (`f01913`, `f01945`, `f01967`, `f02167`, `f02353`).
 */
class PrepItemScreenLoopDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_prep_items_trade",
    )

    @Test
    @VerifiesPort(
        "PrepItemScreen_DpadKeyHandler",
        "PrepItemScreen_DrawSelectedUnitDetails",
        "PrepItemScreen_DrawUnitItems",
        "PutPrepItemScreenPromptText",
        "PrepItemDrawPopupBox",
        "PrepItemScreen_Loop_MainKeyHandler",
        "StartPrepItemTradeScreen",
        "PrepItemScreen_OnEnd",
    )
    fun matchesUnitGridPopupAndTradeLaunch() {
        val f1913 = ewram("f01913")
        val f1945 = ewram("f01945")
        val f1967 = ewram("f01967")
        val pis = 0x0254BC

        val events = mutableListOf<String>()
        val sprites = mutableListOf<List<Int>>()
        var latestChar = -1
        var tradePair: Pair<Int, Int>? = null
        var gotoLabel = -1
        var hblank = true
        val itemsByUnit = mapOf(
            1 to listOf(0x1601, 0x2009, 0x036C),
            2 to listOf(0x124C, 0x026C, 0x1E4B),
            3 to listOf(0x0A3F, 0x016C, 0x233F),
        )

        val hooks = object : PrepItemScreenHooks {
            override fun getPrepUnitAmount(): Int = f1945.get(0x0121CC + 0x100).toInt() and 0xFF
            override fun getUnitFromPrepList(prepIdx: Int): Int = prepIdx + 1
            override fun getUnitCharId(unitId: Int): Int = unitId
            override fun setLatestCharId(charId: Int) { latestChar = charId }
            override fun getUnitItemCount(unitId: Int): Int = itemsByUnit[unitId]?.size ?: 0
            override fun getUnitItem(unitId: Int, slot: Int): Int = itemsByUnit[unitId]!![slot]
            override fun drawItemName(
                textSlot: Int,
                tileX: Int,
                tileY: Int,
                color: Int,
                item: Int,
            ) {
                events += "item:$textSlot,$tileX,$tileY,$color,${item.toString(16)}"
            }
            override fun drawPromptString(
                textSlot: Int,
                tileX: Int,
                tileY: Int,
                color: Int,
                msgId: Int,
            ) {
                events += "prompt:$textSlot,$tileX,$tileY,${msgId.toString(16)}"
            }
            override fun drawUnitSummaryHeader(unitId: Int, level: Int, exp: Int) {
                events += "header:$unitId"
            }
            override fun putPopupSprite(x: Int, y: Int, size: Int, oam2: Int) {
                sprites += listOf(x, y, size, oam2)
            }
            override fun setHBlankInstalled(installed: Boolean) { hblank = installed }
            override fun gotoLabel(label: Int) { gotoLabel = label }
            override fun startTradeScreen(unitAId: Int, unitBId: Int) {
                tradePair = unitAId to unitBId
            }
        }

        val state = PrepItemScreenState().apply {
            active = true
            selectedUnitIdx = f1913.get(pis + 0x2B).toInt() and 0xFF
            hoverUnitIdx = f1945.get(pis + 0x2A).toInt() and 0xFF
            scrollOffset = 0
        }

        // Verify prompt text & popup box sprite geometry.
        PrepItemScreen.putPromptText(hooks, 18, 10)
        assertTrue(events.contains("prompt:25,19,11,583"))
        assertTrue(events.contains("prompt:26,19,13,584"))
        PrepItemScreen.drawPopupBox(hooks, x = 136, y = 81, w = 9, h = 6, oam2 = 0xA440)
        assertTrue(sprites.first() == listOf(136, 81, 0, 0xA440))
        assertTrue(sprites.any { it == listOf(136 + 9 * 8, 81 + 6 * 8, 0, 0xA440 + 13) })

        // Verify selected unit details draw + unitInfoBg state.
        PrepItemScreen.drawSelectedUnitDetails(state, hooks)
        assertTrue(state.unitSelected)
        assertEquals(31, state.unitInfoBg.y)
        assertTrue(events.contains("header:1"))
        assertTrue(events.contains("item:15,4,9,0,1601"))

        // DPAD_RIGHT moves hoverUnitIdx 1 -> 2 matching f01945 -> f01967.
        PrepItemScreen.loopMainKeyHandler(
            state,
            hooks,
            newKeys = 0,
            repeatedKeys = 0x0010,
            heldKeys = 0x0010,
        )
        assertEquals(f1967.get(pis + 0x2A).toInt() and 0xFF, state.hoverUnitIdx)
        assertEquals(3, state.pUnitIds[1])
        assertTrue(events.contains("item:20,19,9,0,a3f"))

        // Pressing A on valid partner (hover=2, sel=0) jumps to label 6 & launches Trade.
        PrepItemScreen.loopMainKeyHandler(state, hooks, newKeys = 1, repeatedKeys = 0, heldKeys = 0)
        assertEquals(6, gotoLabel)
        PrepItemScreen.startTradeScreen(state, hooks)
        assertEquals(1 to 3, tradePair)
        assertEquals(3, latestChar)
        assertFalse(hblank)
        assertFalse(state.active)
    }

    private fun ewram(frame: String): ByteBuffer =
        ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("$frame.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
}
