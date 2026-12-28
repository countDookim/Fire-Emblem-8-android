package fe8.testing

import fe8.game.shop.ShopScroll
import gba.core.VerifiesPort
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-shop-p4` (`ShopScroll.kt`) against `ram_trace_ch2_map_shop_ui`
 * and `ram_trace_ch2_map_shop_ui2`.
 */
class ShopScrollDifferentialTest {
    private val assetsRoot: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out",
    )

    @Test
    @VerifiesPort(
        "ShopTryMoveHand",
        "ShopTryScrollPage",
        "ShopUpdateBg2Offset",
        "RegisterShopState",
        "Shop_TryMoveHandPage",
        "ShouldDisplayUpArrow",
        "ShouldDisplayDownArrow",
        "DisplayShopUiArrows",
    )
    fun matchesCapturedCh2ShopScrollBehaviorAndCalls() {
        val calls1 = Files.readAllLines(assetsRoot.resolve("ram_trace_ch2_map_shop_ui/calls.txt"))
        val calls2 = Files.readAllLines(assetsRoot.resolve("ram_trace_ch2_map_shop_ui2/calls.txt"))

        val regExit = calls1.first { it.startsWith("call_RegisterShopState_1_exit ") }.split(' ')
        // RegisterShopState returns -bg2_base = -72 (0xFFFFFFB8).
        assertEquals(0xFFFFFFB8L, regExit[4].toLong(16))

        for (name in listOf("call_RegisterShopState_1_entry", "call_Shop_TryMoveHandPage_1_entry", "call_ShopTryMoveHand_1_entry")) {
            assertTrue(calls1.any { it.startsWith("$name ") }, "Missing $name in calls1")
        }
        for (name in listOf("call_ShopTryScrollPage_1_entry", "call_ShopUpdateBg2Offset_1_entry", "call_DisplayShopUiArrows_1_entry", "call_ShouldDisplayUpArrow_1_entry", "call_ShouldDisplayDownArrow_1_entry")) {
            assertTrue(calls2.any { it.startsWith("$name ") }, "Missing $name in calls2")
        }

        val scroll = ShopScroll()
        var rep = 0
        var sfx = -1
        val arrows = mutableListOf<Triple<Int, Int, Boolean>>()
        val drawn = mutableListOf<Int>()
        scroll.hooks.repeatedKeys = { rep }
        scroll.hooks.playSoundEffect = { sfx = it }
        scroll.hooks.displayUiVArrow = { x, y, _, flip -> arrows += Triple(x, y, flip) }

        scroll.registerShopState(headLoc = 0, itemCnt = 7, lines = 5, handLoc = 0, bg2Base = 72) {
            drawn += it
        }
        assertEquals(-72, scroll.state.bg2Base)
        assertEquals(0, scroll.state.bg2Off)
        assertFalse(scroll.shouldDisplayUpArrow())
        assertTrue(scroll.shouldDisplayDownArrow())

        scroll.displayShopUiArrows()
        assertEquals(listOf(Triple(120, 152, false)), arrows)

        // Move down to row 4 -> triggers page scroll + drawLine(5) + smooth BG2 offset step (+4).
        rep = ShopScroll.DPAD_DOWN
        repeat(4) { scroll.shopTryMoveHandPage() }
        assertEquals(4, scroll.state.headLoc)
        assertEquals(1, scroll.state.handLoc)
        assertEquals(4, scroll.state.bg2Off)
        assertEquals(listOf(5), drawn)
        assertEquals(ShopScroll.SONG_SE_SYS_CURSOR_UD1, sfx)
        assertTrue(scroll.shouldDisplayUpArrow())
        assertTrue(scroll.shouldDisplayDownArrow())
        assertEquals(8, scroll.shopUpdateBg2Offset(4, 16, 4))
    }
}
