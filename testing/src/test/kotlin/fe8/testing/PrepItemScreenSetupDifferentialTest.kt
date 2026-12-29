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
 * Differential test for `PW-prep-items-p1` over `ram_trace_prep_items_trade` (`f01881`).
 */
class PrepItemScreenSetupDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_prep_items_trade",
    )

    // calls-audit: PrepItemScreen_DrawFunds — ProcScr_PrepItemScreen PROC_CALL(PrepItemScreen_DrawFunds) (src/prep_itemscreen.c:1519) sets DrawFundsSpriteProc visible=1 at (168,133) in f01881.ewram.bin.
    @Test
    @VerifiesPort(
        "StartPrepItemScreen",
        "PrepItemScreen_Init",
        "PrepItemScreen_SetupGfx",
        "PrepItemScreen_OnHBlank",
        "PrepItemScreen_DrawFunds",
        "StartDrawPrepFundsSprite",
        "StartDrawPrepUnitInfoBgSprites",
        "UpdatePrepItemScreenFace",
    )
    fun matchesPrepItemScreenSetupAndSpriteProcs() {
        val ewram = ewram("f01881")
        val io = io("f01881")
        val gold = ewram.getInt(0x02BCF0 + 0x08)

        val bgPos = mutableMapOf<Int, Pair<Int, Int>>()
        var bgPriorities: List<Int>? = null
        var win0: List<Int>? = null
        var blend: List<Int>? = null
        var hblank = false
        var drawnFunds: List<Int>? = null
        var faceCalls = mutableListOf<List<Int>>()

        val hooks = object : PrepItemScreenHooks {
            override fun getPartyGoldAmount(): Int = gold
            override fun getPrepUnitAmount(): Int = ewram.get(0x0121CC + 0x100).toInt() and 0xFF
            override fun getUnitFromPrepList(prepIdx: Int): Int = prepIdx + 1
            override fun setBgPriorities(bg0: Int, bg1: Int, bg2: Int, bg3: Int) {
                bgPriorities = listOf(bg0, bg1, bg2, bg3)
            }
            override fun setBgPosition(bg: Int, x: Int, y: Int) {
                bgPos[bg] = x to y
            }
            override fun setWindow0(left: Int, top: Int, right: Int, bottom: Int) {
                win0 = listOf(left, top, right, bottom)
            }
            override fun setBlendAlpha(eva: Int, evb: Int, targetA: Int, targetB: Int) {
                blend = listOf(eva, evb, targetA, targetB)
            }
            override fun setHBlankInstalled(installed: Boolean) {
                hblank = installed
            }
            override fun drawFundsText(tileX: Int, tileY: Int, amount: Int, goldGlyph: Int) {
                drawnFunds = listOf(tileX, tileY, amount, goldGlyph)
            }
            override fun updateFaceSlot(slot: Int, unitId: Int, x: Int, y: Int, disp: Int) {
                faceCalls += listOf(slot, unitId, x, y, disp)
            }
        }

        val state = PrepItemScreenState()
        PrepItemScreen.startPrepItemScreen(state, hooks)
        assertTrue(state.active)
        assertEquals(PrepItemScreenState.NONE_INDEX, state.selectedUnitIdx)
        assertEquals(0, state.scrollOffset)
        assertEquals(0, state.hoverUnitIdx)
        assertEquals(false, state.fundsSprite.visible)
        assertEquals(false, state.unitInfoBg.visible)
        assertTrue(hblank)

        // Compare BG priorities & scroll offsets against f01881.io.bin.
        val ioPrios = listOf(
            io.getShort(0x08).toInt() and 3,
            io.getShort(0x0A).toInt() and 3,
            io.getShort(0x0C).toInt() and 3,
            io.getShort(0x0E).toInt() and 3,
        )
        assertEquals(ioPrios, bgPriorities)
        assertEquals(io.getShort(0x10).toInt() and 0xFF, bgPos[0]!!.first and 0xFF)
        assertEquals(io.getShort(0x12).toInt() and 0xFF, bgPos[0]!!.second and 0xFF)
        assertEquals(io.getShort(0x14).toInt() and 0xFF, bgPos[1]!!.first and 0xFF)
        assertEquals(io.getShort(0x16).toInt() and 0xFF, bgPos[1]!!.second and 0xFF)
        assertEquals(io.getShort(0x18).toInt() and 0xFF, bgPos[2]!!.first and 0xFF)
        assertEquals(io.getShort(0x1A).toInt() and 0xFF, bgPos[2]!!.second and 0xFF)

        // Compare WIN0 and BLDALPHA against f01881.io.bin.
        assertEquals(listOf(0, 4, 240, 68), win0)
        assertEquals(0x00F0, io.getShort(0x40).toInt() and 0xFFFF)
        assertEquals(0x0444, io.getShort(0x44).toInt() and 0xFFFF)
        assertEquals(listOf(8, 8, 2, 2), blend)
        assertEquals(0x0808, io.getShort(0x52).toInt() and 0xFFFF)

        // DrawFunds updates fundsSprite to match DrawFundsSprite proc at f01881.
        PrepItemScreen.drawFunds(state, hooks)
        val fundsProc = findProc(ewram, 0x08A18944.toInt())
        val infoProc = findProc(ewram, 0x08A1898C.toInt())
        assertEquals(ewram.getInt(fundsProc + 0x2C), state.fundsSprite.x)
        assertEquals(ewram.getInt(fundsProc + 0x30), state.fundsSprite.y)
        assertEquals(ewram.getInt(fundsProc + 0x34), state.fundsSprite.pal)
        assertEquals(ewram.getInt(fundsProc + 0x38) != 0, state.fundsSprite.visible)
        assertEquals(ewram.getInt(infoProc + 0x2C), state.unitInfoBg.x)
        assertEquals(ewram.getInt(infoProc + 0x30), state.unitInfoBg.y)
        assertEquals(ewram.getInt(infoProc + 0x34) != 0, state.unitInfoBg.visible)
        assertEquals(listOf(19, 17, 1210, 0x1E), drawnFunds)

        // Verify HBlank scanline BG0VOFS switching (vcount 159->0 => 248, 71->72 => 252).
        assertEquals(248, PrepItemScreen.onHBlank(state, 160))
        assertEquals(252, PrepItemScreen.onHBlank(state, 71))

        // Verify UpdatePrepItemScreenFace updates slot tracking and forwards to hook.
        PrepItemScreen.updateFace(state, hooks, slot = 0, unitId = 1, x = 60, y = 76, disp = 0x503)
        assertEquals(1, state.pUnitIds[0])
        assertEquals(60, state.xFacePosBySlot[0])
        assertEquals(76, state.yFacePosBySlot[0])
        assertEquals(0x503, state.faceDispBySlot[0])
        assertEquals(listOf(0, 1, 60, 76, 0x503), faceCalls.single())
        assertFalse(state.unitInfoBg.visible)
    }

    private fun ewram(frame: String): ByteBuffer =
        ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("$frame.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

    private fun io(frame: String): ByteBuffer =
        ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("$frame.io.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

    private fun findProc(ram: ByteBuffer, procScrAddr: Int): Int {
        for (i in 0 until 64) {
            val p = 0x024E68 + i * 0x6C
            if (ram.getInt(p) == procScrAddr) return p
        }
        error("Proc ${procScrAddr.toString(16)} not found")
    }
}
