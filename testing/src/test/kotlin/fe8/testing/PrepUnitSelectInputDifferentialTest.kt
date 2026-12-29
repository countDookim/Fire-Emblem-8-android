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
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `PW-prep-deploy-p2` against `ram_trace_prep_unit_select`
 * (`f01859..f02089`, `f02307`).
 */
class PrepUnitSelectInputDifferentialTest {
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
        "PrepCheckCanSelectUnit",
        "PrepCheckCanUnselectUnit",
        "PrepUnit_HandlePressA",
        "ShouldPrepUnitMenuScroll",
        "PrepUpdateMenuTsaScroll",
        "PrepUnit_DrawSMSAndObjs",
        "ProcPrepUnit_Idle",
        "ProcPrepUnit_OnEnd",
    )
    fun verifiesForcedRejectDeployToggleScrollAndEndAgainstCapture() {
        val ram = readEwram("f01859")
        val targetUndeploy = readEwram("f01925")
        val targetRedeploy = readEwram("f01947")
        val targetScroll = readEwram("f02089")
        val units = unitAccess(ram)

        val roster = PrepRoster(isForceDeployedChar = { charId -> charId == 0x01 })
        roster.makePrepUnitList(units)

        val events = mutableListOf<String>()
        var lastLabel = -1
        var smsCount = 0
        val hooks = object : PrepUnitSelectHooks {
            override fun playSoundEffect(songId: Int) { events += "sfx:$songId" }
            override fun onGotoLabel(label: Int) {
                lastLabel = label
                events += "goto:$label"
            }
            override fun fillBgTileRect(bg: Int, x: Int, y: Int, w: Int, h: Int, tile: Int) {
                events += "fill:$bg,$x,$y,$w,$h,$tile"
            }
            override fun enableBgSyncByMask(mask: Int) { events += "bgSync:$mask" }
            override fun putUnitSprite(layer: Int, x: Int, y: Int, unitId: Int) { smsCount++ }
            override fun setWinEnable(win0: Boolean, win1: Boolean, objWin: Boolean) {
                events += "win:$win0,$win1"
            }
            override fun setBgPosition(bg: Int, x: Int, y: Int) {
                events += "bgPos:$bg,$x,$y"
            }
            override fun endMuralBackground() { events += "endMural" }
            override fun drawPrepUnitOverlaySprites(
                buttonBlank: Int,
                curCounter: Int,
                inLinkArena: Boolean,
            ) {
                events += "overlay:$buttonBlank,$curCounter"
            }
            override fun syncUnitSpriteSheet() { events += "syncSms" }
        }

        val select = PrepUnitSelect(roster, units, hooks)
        val parent = PrepAtMenuState(curCounter = 10, maxCounter = 10, yDiff = 0)
        val state = PrepUnitSelectState(curCounter = 10, maxCounter = 10)

        // 1. Forced unit [0] (Eirika, charId=0x01): A rejected (SONG_6C).
        select.idle(state, newKeys = PrepUnitSelect.A_BUTTON, heldKeys = 0, repeatedKeys = 0)
        assertEquals(10, state.curCounter)
        assertEquals(0x00000001, units.state(1))
        assertTrue(events.contains("sfx:${PrepUnitSelect.SONG_6C}"))

        // 2. RIGHT -> [1] (optional unit).
        select.idle(
            state,
            newKeys = 0,
            heldKeys = 0,
            repeatedKeys = PrepUnitSelect.DPAD_RIGHT,
        )
        assertEquals(1, state.listNumCur)
        assertEquals(1, state.listNumPre)

        // 3. A -> undeploy [1] (matches f01925 EWRAM).
        select.idle(state, newKeys = PrepUnitSelect.A_BUTTON, heldKeys = 0, repeatedKeys = 0)
        assertEquals(targetUndeploy.get(0x0254BC + 0x29).toInt() and 0xFF, state.curCounter)
        assertEquals(targetUndeploy.getInt(0x02BE4C + 0x48 + 0x0C), units.state(2))

        // 4. A -> re-deploy [1] (matches f01947 EWRAM).
        select.idle(state, newKeys = PrepUnitSelect.A_BUTTON, heldKeys = 0, repeatedKeys = 0)
        assertEquals(targetRedeploy.get(0x0254BC + 0x29).toInt() and 0xFF, state.curCounter)
        assertEquals(targetRedeploy.getInt(0x02BE4C + 0x48 + 0x0C), units.state(2))

        // 5. Scroll DOWN past row 5 (13 units -> row 6 triggers scroll + TSA clear).
        assertFalse(select.shouldScroll(state))
        for (step in 0 until 5) {
            select.idle(
                state,
                newKeys = 0,
                heldKeys = 0,
                repeatedKeys = PrepUnitSelect.DPAD_DOWN,
            )
            // Finish any 16px scroll animation (4px/frame).
            var guard = 0
            while (state.listNumPre != state.listNumCur && guard < 10) {
                select.idle(state, newKeys = 0, heldKeys = 0, repeatedKeys = 0)
                guard++
            }
        }
        assertEquals(targetScroll.getShort(0x0254BC + 0x2E).toInt() and 0xFFFF, state.listNumCur)
        assertEquals(targetScroll.getShort(0x0254BC + 0x2C).toInt() and 0xFFFF, state.listNumPre)
        assertEquals(16, state.yDiffCur)
        assertTrue(events.contains("fill:2,16,0,13,1,0")) // PrepUpdateMenuTsaScroll(0)

        // 6. PrepUnit_DrawSMSAndObjs draws visible SMS sprites.
        select.drawSmsAndObjs(state)
        assertTrue(smsCount > 0)
        assertTrue(events.contains("syncSms"))
        assertTrue(events.contains("overlay:0,10"))

        // 7. SELECT triggers label 3; B triggers label 0x0A.
        select.idle(
            state,
            newKeys = PrepUnitSelect.SELECT_BUTTON,
            heldKeys = 0,
            repeatedKeys = 0,
        )
        assertEquals(PrepUnitSelect.PROC_LABEL_PREPUNIT_PRESS_SELECT, lastLabel)
        select.idle(state, newKeys = PrepUnitSelect.B_BUTTON, heldKeys = 0, repeatedKeys = 0)
        assertEquals(PrepUnitSelect.PROC_LABEL_PREPUNIT_PRESS_B, lastLabel)

        // 8. ProcPrepUnit_OnEnd copies yDiff, curCounter, latestPid, and ends mural BG.
        select.onEnd(state, parent)
        assertEquals(16, parent.yDiff)
        assertEquals(10, parent.curCounter)
        assertEquals(units.charId(roster.getUnitFromPrepList(11)), roster.prepGetLatestCharId())
        assertTrue(events.contains("endMural"))
    }
}
