package fe8.testing

import fe8.game.prep.PrepAtMenuState
import fe8.game.prep.PrepRoster
import fe8.game.prep.PrepUnitAccess
import fe8.game.prep.PrepUnitSelect
import fe8.game.prep.PrepUnitSelectHooks
import fe8.game.prep.PrepUnitSelectState
import gba.core.VerifiesPort
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `PW-prep-deploy-p1` against `ram_trace_prep_unit_select`
 * (`f01797.ewram.bin` -> `f01859.ewram.bin`).
 */
class PrepUnitSelectDisplayDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_prep_unit_select",
    )

    private val romBytes: ByteArray by lazy {
        Files.readAllBytes(
            Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"), "baserom.gba"),
        )
    }

    private fun readEwram(frame: String): ByteBuffer =
        ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("$frame.ewram.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)

    private fun unitAccess(ram: ByteBuffer): PrepUnitAccess = object : PrepUnitAccess {
        private fun off(unitId: Int): Int = 0x02BE4C + (unitId - 1) * 0x48

        override fun isValid(unitId: Int): Boolean =
            unitId in 1..62 && ram.getInt(off(unitId)) != 0

        override fun state(unitId: Int): Int = ram.getInt(off(unitId) + 0x0C)

        override fun setState(unitId: Int, value: Int) {
            ram.putInt(off(unitId) + 0x0C, value)
        }

        override fun charId(unitId: Int): Int {
            val pChar = ram.getInt(off(unitId))
            if (pChar == 0) return 0
            return romBytes[pChar - 0x08000000 + 4].toInt() and 0xFF
        }

        override fun attributes(unitId: Int): Int {
            val pChar = ram.getInt(off(unitId))
            val pClass = ram.getInt(off(unitId) + 4)
            val cAttr = if (pChar != 0) readRomInt(pChar - 0x08000000 + 0x28) else 0
            val kAttr = if (pClass != 0) readRomInt(pClass - 0x08000000 + 0x28) else 0
            return cAttr or kAttr
        }

        private fun readRomInt(off: Int): Int =
            (romBytes[off].toInt() and 0xFF) or
                ((romBytes[off + 1].toInt() and 0xFF) shl 8) or
                ((romBytes[off + 2].toInt() and 0xFF) shl 16) or
                ((romBytes[off + 3].toInt() and 0xFF) shl 24)
    }

    @Test
    @VerifiesPort(
        "ProcPrepUnit_OnInit",
        "ProcPrepUnit_InitScreen",
        "PrepUnit_InitTexts",
        "PrepUnit_InitGfx",
        "PrepUnit_InitSMS",
        "PrepUnit_DrawUnitListNames",
        "PrepUnit_DrawPickLeftBar",
        "PrepUnit_DrawUnitItems",
    )
    fun verifiesInitScreenAndDisplayAgainstCapture() {
        val ram = readEwram("f01797")
        val target = readEwram("f01859")
        val units = unitAccess(ram)

        val roster = PrepRoster(
            isForceDeployedChar = { charId -> charId == 0x01 || charId == 0x02 },
        )
        roster.prepSetLatestCharId(ram.getInt(0x0121CC + 0x104))

        val events = mutableListOf<String>()
        val unitColors = mutableMapOf<Int, Int>()
        val hooks = object : PrepUnitSelectHooks {
            override fun getUnitItemCount(unitId: Int): Int {
                val base = 0x02BE4C + (unitId - 1) * 0x48
                var n = 0
                for (i in 0 until 5) {
                    if ((ram.getShort(base + 0x1E + i * 2).toInt() and 0xFFFF) != 0) n++
                }
                return n
            }

            override fun getUnitItem(unitId: Int, slot: Int): Int {
                val base = 0x02BE4C + (unitId - 1) * 0x48
                return ram.getShort(base + 0x1E + slot * 2).toInt() and 0xFFFF
            }

            override fun setupBackgrounds() { events += "setupBg" }
            override fun setDispEnable(enabled: Boolean) { events += "disp:$enabled" }
            override fun clearBg012() { events += "clearBg012" }
            override fun setBgPriorities(bg0: Int, bg1: Int, bg2: Int, bg3: Int) {
                events += "prio:$bg0,$bg1,$bg2,$bg3"
            }
            override fun setBgPosition(bg: Int, x: Int, y: Int) {
                events += "bgPos:$bg,$x,$y"
            }
            override fun enableBgSyncByMask(mask: Int) { events += "bgSync:$mask" }
            override fun setDefaultColorEffects() { events += "defFx" }
            override fun resetText() { events += "resetText" }
            override fun initText(slot: Int, width: Int) { events += "initText:$slot,$width" }
            override fun initUnitSelectGraphics() { events += "initGfx" }
            override fun applyUnitSpritePalettes() { events += "applySmsPal" }
            override fun clearObjPalette(palIndex: Int) { events += "clearObjPal:$palIndex" }
            override fun prepUpdateSms() { events += "updateSms" }
            override fun resetIconGraphics() { events += "resetIcons" }
            override fun fillBgTileRect(bg: Int, x: Int, y: Int, w: Int, h: Int, tile: Int) {
                events += "fill:$bg,$x,$y,$w,$h,$tile"
            }
            override fun drawItemIcon(x: Int, y: Int, iconId: Int) { events += "icon:$x,$y" }
            override fun drawUnitName(
                textSlot: Int,
                tileX: Int,
                tileY: Int,
                color: Int,
                unitId: Int,
            ) {
                unitColors[unitId] = color
                events += "unitName:$textSlot,$tileX,$tileY,$color,$unitId"
            }
            override fun drawItemName(
                textSlot: Int,
                tileX: Int,
                tileY: Int,
                color: Int,
                item: Int,
            ) {
                events += "itemName:$textSlot,$tileX,$tileY,$color"
            }
            override fun putNumberOrBlank(tileX: Int, tileY: Int, color: Int, value: Int) {
                events += "num:$tileX,$tileY,$color,$value"
            }
            override fun putSpecialChar(tileX: Int, tileY: Int, color: Int, glyph: Int) {
                events += "spec:$tileX,$tileY,$color,$glyph"
            }
            override fun drawStringOnSlot(
                textSlot: Int,
                tileX: Int,
                tileY: Int,
                color: Int,
                xOffset: Int,
                msgId: Int,
            ) {
                events += "str:$textSlot,$msgId"
            }
            override fun drawLeftUnitName(unitId: Int) { events += "leftName:$unitId" }
            override fun startParallelWorker() { events += "worker" }
            override fun resetSysHandCursor() { events += "resetHand" }
            override fun displaySysHandCursorTextShadow(tileOffset: Int, enable: Int) {
                events += "handShadow:$tileOffset,$enable"
            }
            override fun showSysHandCursor(x: Int, y: Int, shadowType: Int, oamTileOffset: Int) {
                events += "hand:$x,$y,$shadowType,$oamTileOffset"
            }
            override fun startMenuScrollBarExt(x: Int, y: Int, tileOffset: Int, palBank: Int) {
                events += "scrollBar:$x,$y"
            }
            override fun updateMenuScrollBarConfig(
                segmentHeight: Int,
                yOffset: Int,
                totalRows: Int,
                visibleRows: Int,
            ) {
                events += "scrollCfg:$segmentHeight,$yOffset,$totalRows,$visibleRows"
            }
            override fun startHelpPromptSprite(x: Int, y: Int, palBank: Int) {
                events += "helpPrompt:$x,$y,$palBank"
            }
            override fun startGreenText() { events += "greenText" }
            override fun loadHelpBoxGfx(screenAddrBlock: Int, palBank: Int) {
                events += "helpGfx:$screenAddrBlock,$palBank"
            }
            override fun restartMuralBackground() { events += "mural" }
        }

        val select = PrepUnitSelect(roster, units, hooks)
        val parent = PrepAtMenuState(curCounter = 10, maxCounter = 10, yDiff = 0)
        val state = PrepUnitSelectState()

        select.onInit(state, parent)

        val procBase = 0x0254BC
        assertEquals(target.get(procBase + 0x29).toInt() and 0xFF, state.curCounter)
        assertEquals(target.get(procBase + 0x2A).toInt() and 0xFF, state.maxCounter)
        assertEquals(target.getShort(procBase + 0x2C).toInt() and 0xFFFF, state.listNumPre)
        assertEquals(target.getShort(procBase + 0x2E).toInt() and 0xFFFF, state.listNumCur)
        assertEquals(target.getShort(procBase + 0x30).toInt() and 0xFFFF, state.yDiffCur)
        assertEquals(target.get(procBase + 0x37).toInt() and 0xFF, state.buttonBlank)

        select.initScreen(state)

        // ProcPrepUnit_InitScreen ordering & cursor/scroll config.
        assertTrue(events.contains("prio:2,2,1,3"))
        assertTrue(events.contains("bgPos:2,0,-24"))
        assertTrue(events.contains("hand:112,24,7,2048"))
        assertTrue(events.contains("scrollCfg:10,0,7,6"))

        // PrepUnit_InitTexts slot counts (14 unit names, 5 items, 3 labels).
        assertTrue(events.contains("initText:0,5"))
        assertTrue(events.contains("initText:13,5"))
        assertTrue(events.contains("initText:14,7"))
        assertTrue(events.contains("initText:18,7"))
        assertTrue(events.contains("initText:19,7"))
        assertTrue(events.contains("initText:20,10"))
        assertTrue(events.contains("initText:21,12"))

        // PrepUnit_InitGfx & PrepUnit_InitSMS called.
        assertTrue(events.contains("initGfx"))
        assertTrue(events.contains("applySmsPal"))
        assertTrue(events.contains("clearObjPal:11"))
        assertTrue(events.contains("updateSms"))

        // PrepUnit_DrawUnitListNames drew 6 rows (12 units): forced green, optional white,
        // undeployed gray.
        assertEquals(PrepUnitSelect.TEXT_COLOR_SYSTEM_GREEN, unitColors[1])
        assertEquals(PrepUnitSelect.TEXT_COLOR_SYSTEM_WHITE, unitColors[3])
        assertEquals(PrepUnitSelect.TEXT_COLOR_SYSTEM_GRAY, unitColors[11])
        assertEquals(12, unitColors.size)
        assertTrue(events.contains("unitName:0,16,0,4,1"))
        assertTrue(events.contains("unitName:1,23,0,0,2"))

        // PrepUnit_DrawPickLeftBar: 10/10 full -> remaining 0 (gray), cur 10 (green), max 10 (green).
        assertTrue(events.contains("str:21,1441"))
        assertTrue(events.contains("str:21,1442"))
        assertTrue(events.contains("num:17,1,1,0"))
        assertTrue(events.contains("num:25,1,4,10"))
        assertTrue(events.contains("spec:26,1,0,22"))
        assertTrue(events.contains("num:28,1,4,10"))

        // PrepUnit_DrawUnitItems drew Eirika's items on slot 14+.
        val eirikaItems = hooks.getUnitItemCount(1)
        assertTrue(eirikaItems > 0)
        assertTrue(events.contains("itemName:14,3,5,0"))
    }
}
