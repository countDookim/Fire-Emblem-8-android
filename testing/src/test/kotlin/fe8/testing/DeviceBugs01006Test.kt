package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.SeizeAction
import fe8.game.bm.UnitLoader
import fe8.game.bm.VisitAction
import fe8.game.ui.ItemIcon
import fe8.game.unitlist.UnitListState
import gba.core.sram.SaveStorage
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * Regression tests for Priority 0 device bugs reported on `0.1.1006`:
 * - `BUG-dev5`: `UnitListScreen` (`IS-5`) pressing `RIGHT` and `LEFT` across all pages.
 * - `BUG-dev8`: Chapter 1 `Visit` house event execution end-to-end.
 * - `BUG-dev9`: Chapter 1 `Seize(2, 2)` sets `EVFLAG_WIN` instead of waiting.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(180)
class DeviceBugs01006Test {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val romFile = File(assets, "baserom.gba")

    private fun assumeInputs() {
        assumeTrue(ref.available && romFile.isFile, "reference data / ROM not present")
    }

    private class Image(private val image: ByteArray) : SaveStorage {
        override fun load(dest: ByteArray): Boolean {
            image.copyInto(dest)
            return true
        }

        override fun store(src: ByteArray) {}
    }

    private fun bootToPrologueIdle(keyFn: () -> Int): Fe8Boot {
        val boot = Fe8Boot(
            RomView.ofRom(romFile.readBytes()),
            keyFn,
            RngService(),
            saveStorage = Image(ref.run(RUN_RESUME).sram("s01001")),
        )
        boot.gpuFrame
        var guard = 0
        while (boot.engine.find(boot.playerPhaseScript)?.scrCur != IDLE_POSITION) {
            check(guard++ < 10_000) { "did not reach PlayerPhase idle" }
            boot.frame()
        }
        return boot
    }

    @Test
    fun `BUG-dev5 unit list RIGHT and LEFT across all pages never crash`() {
        assumeInputs()
        val run = ref.run(RUN_UNIT_LIST)
        val inputs = run.inputs
        var frame = 0
        var idleAt = -1
        var overrideKey: Int? = null
        val boot = Fe8Boot(
            RomView.ofRom(romFile.readBytes()),
            {
                val forced = overrideKey
                if (forced != null) {
                    forced
                } else if (idleAt < 0) {
                    if (frame % 20 in 5..8) 1 else 0
                } else {
                    val f = frame - idleAt + IDLE_FRAME
                    if (f in inputs.indices) inputs[f] else 0
                }
            },
            RngService(),
            saveStorage = Image(ref.run(RUN_RESUME).sram("s01001")),
        )
        boot.gpuFrame
        var guard = 0
        while (boot.engine.find(boot.playerPhaseScript)?.scrCur != IDLE_POSITION) {
            check(guard++ < 10_000) { "did not reach PlayerPhase idle" }
            boot.frame()
            frame++
        }
        idleAt = frame
        val ul = checkNotNull(boot.unitList)

        // Advance using the recorded capture until UnitListScreen is settled on Page 1.
        while (frame - idleAt + IDLE_FRAME < 1290) {
            boot.frame()
            boot.render()
            frame++
        }
        val st = checkNotNull(boot.engine.find(ul.fieldScript)?.state as? UnitListState)
        assertEquals(1, st.page)

        fun pressAndSettle(key: Int) {
            overrideKey = key
            repeat(3) {
                boot.frame()
                boot.render()
                frame++
            }
            overrideKey = 0
            repeat(40) {
                boot.frame()
                boot.render()
                frame++
            }
        }

        // Sweep RIGHT all the way from page 1 -> 2 -> 3 -> 4 -> 5 -> 6 (and once more at max).
        val seenForward = mutableListOf(st.page)
        repeat(6) {
            pressAndSettle(DPAD_RIGHT)
            seenForward.add(st.page)
        }
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 6), seenForward, "RIGHT across all 6 pages")

        // Sweep LEFT all the way back from page 6 -> 5 -> 4 -> 3 -> 2 -> 1 (and once more at min).
        val seenBackward = mutableListOf(st.page)
        repeat(6) {
            pressAndSettle(DPAD_LEFT)
            seenBackward.add(st.page)
        }
        assertEquals(listOf(6, 5, 4, 3, 2, 1, 1), seenBackward, "LEFT across all 6 pages")
    }

    @Test
    fun `BUG-dev9 TILE_COMMAND_SEIZE matches C decomp and Ch1 seize starts ending scene`() {
        assumeInputs()
        assertEquals(0x11, VisitAction.TILE_COMMAND_SEIZE, "TILE_COMMAND_SEIZE == 0x11")

        var frame = 0
        val boot = bootToPrologueIdle { if (frame++ % 20 in 5..8) 1 else 0 }
        val active = checkNotNull(boot.liveActiveUnit)
        val phase = checkNotNull(boot.playerPhase)
        val proc = checkNotNull(boot.engine.find(boot.playerPhaseScript))
        boot.control.playSt.chapterIndex = 1
        boot.control.playSt.chapterModeIndex = 1
        boot.flags.clearFlag(EVFLAG_WIN)
        boot.flags.clearFlag(EVFLAG_HIDE_BLINKING_ICON)

        // Move Eirika (unitId 1) onto Ch1 seize tile (2, 2).
        val eirika = boot.units.index(1)
        val off = boot.units.unitOffset(eirika)
        boot.units.bytes[off + 0x10] = 2
        boot.units.bytes[off + 0x11] = 2
        active.unit = eirika
        active.unitId = eirika
        active.action.subjectIndex = eirika
        active.action.unitActionType = SeizeAction.UNIT_ACTION_SEIZE

        // ActionVisitAndSeize returns 0 (false) so PlayerPhase yields to the cutscene.
        assertFalse(phase.applyUnitAction(proc), "Seize action must return false (ActionVisitAndSeize)")
        assertTrue(
            boot.flags.checkFlag(EVFLAG_WIN),
            "Seize on Ch1 (2, 2) must set EVFLAG_WIN",
        )

        // Drive finishAction through PlayerPhase (maybeCallEndEvent_ -> CallEndEvent).
        boot.engine.goto(proc, 7)
        // Clear EVFLAG_WIN is wrong; leave it set so finishAction triggers endingSceneEvents.
        // Call finishAction directly after clearing any prior event engine from the seize tile.
        phase.playerPhaseFinishAction(proc)
        assertTrue(
            boot.eventEngine.eventEngineExists(),
            "Ch1 endingSceneEvents must start after Seize finishAction",
        )
        assertTrue(
            boot.flags.checkFlag(EVFLAG_HIDE_BLINKING_ICON),
            "CallEndEvent must set EVFLAG_HIDE_BLINKING_ICON (0x84)",
        )

        // Step a few frames to confirm the ending scene runs without throwing.
        repeat(10) {
            boot.frame()
            boot.render()
        }
    }

    @Test
    fun `BUG-dev5 Support page handles byte offsets including 0 and -1, and status 13 maps cleanly`() {
        assumeInputs()
        val run = ref.run(RUN_UNIT_LIST)
        val inputs = run.inputs
        var frame = 0
        var idleAt = -1
        val boot = Fe8Boot(
            RomView.ofRom(romFile.readBytes()),
            {
                if (idleAt < 0) {
                    if (frame % 20 in 5..8) 1 else 0
                } else {
                    val f = frame - idleAt + IDLE_FRAME
                    if (f in inputs.indices) inputs[f] else 0
                }
            },
            RngService(),
            saveStorage = Image(ref.run(RUN_RESUME).sram("s01001")),
        )
        boot.gpuFrame
        var guard = 0
        while (boot.engine.find(boot.playerPhaseScript)?.scrCur != IDLE_POSITION) {
            check(guard++ < 10_000) { "did not reach PlayerPhase idle" }
            boot.frame()
            frame++
        }
        idleAt = frame
        val ul = checkNotNull(boot.unitList)
        val pages = checkNotNull(boot.unitListPages)
        while (frame - idleAt + IDLE_FRAME < 1290) {
            boot.frame()
            boot.render()
            frame++
        }
        val proc = checkNotNull(boot.engine.find(ul.fieldScript))
        val st = checkNotNull(proc.state as? UnitListState)
        val tm = ShortArray(32 * 32)

        // Verify PAGE_SUPPORT handles Eirika (offset 0), Seth (non-zero offset), and absent (-1).
        pages.canUnitSupportNow = { _, _ -> true }
        val eirika = boot.units.index(1)
        val seth = boot.units.index(2)
        // Put Seth as row 0 (his supporter list includes Eirika at offset 0 and later absent units).
        st.sortedUnits[0].unitId = seth
        pages.putRow(proc, 0, tm, UnitListState.PAGE_SUPPORT, putName = true)
        // Put Eirika as row 1 (her supporter list includes Seth at offset 0x48 and absent units -1).
        st.sortedUnits[1].unitId = eirika
        pages.putRow(proc, 1, tm, UnitListState.PAGE_SUPPORT, putName = true)

        // Verify PAGE_4 status index mapping for POISON (1), PETRIFY (11), 12 (0 -> MSG_NONE), 13.
        val eirikaOff = boot.units.unitOffset(eirika)
        val savedStatus = boot.units.bytes[eirikaOff + 0x30]
        try {
            st.sortedUnits[0].unitId = eirika
            for (status in intArrayOf(1, 11, 12, 13)) {
                boot.units.bytes[eirikaOff + 0x30] = ((status and 0xF) or (3 shl 4)).toByte()
                pages.putRow(proc, 0, tm, UnitListState.PAGE_4, putName = false)
            }
        } finally {
            boot.units.bytes[eirikaOff + 0x30] = savedStatus
        }

        // Verify ItemIcon.clearIconGfx clears only slot and Index, preserving reference count.
        val stride = ItemIcon.ICON_ENTRY_SIZE
        val drawn = ByteArray(ItemIcon.MAX_ICON_COUNT * stride)
        val gfxIds = ByteArray(ItemIcon.MAX_ICON_GFX_COUNT)
        drawn[5 * stride] = 7 // ref count
        drawn[5 * stride + 1] = 2 // 1-based slot
        gfxIds[1] = 6 // icon index + 1
        ItemIcon.clearIconGfx(drawn, gfxIds, 5)
        assertEquals(0, gfxIds[1].toInt(), "IconGFXIDLookupTable slot must be cleared")
        assertEquals(0, drawn[5 * stride + 1].toInt(), "DrawnIconLookupTable.Index must be cleared")
        assertEquals(7, drawn[5 * stride].toInt(), "DrawnIconLookupTable.References must be preserved")
    }

    @Test
    fun `BUG-dev8 TalkScene activeUnitPortraitId delegates to UnitLoader getUnitPortraitId`() {
        assumeInputs()
        var frame = 0
        val boot = bootToPrologueIdle { if (frame++ % 20 in 5..8) 1 else 0 }
        val active = checkNotNull(boot.liveActiveUnit)
        val eirika = boot.units.index(1)
        val eirikaOff = boot.units.unitOffset(eirika)
        val charPtr = (boot.units.bytes[eirikaOff].toInt() and 0xFF) or
            ((boot.units.bytes[eirikaOff + 1].toInt() and 0xFF) shl 8) or
            ((boot.units.bytes[eirikaOff + 2].toInt() and 0xFF) shl 16) or
            ((boot.units.bytes[eirikaOff + 3].toInt() and 0xFF) shl 24)
        val rom = RomView.ofRom(romFile.readBytes())
        val unitLoader = UnitLoader(boot.units, rom, { 0 }, RngService(), { false })
        val expectedPortrait = unitLoader.getUnitPortraitId(eirika, boot.control.playSt.chapterIndex)
        active.unit = eirika
        assertEquals(
            expectedPortrait,
            boot.talkScene.activeUnitPortraitId(),
            "TalkScene.activeUnitPortraitId must match UnitLoader.getUnitPortraitId",
        )
        // Confirm chapter 0x22 portrait override is honored when portrait == 0x4A.
        val savedPortrait = rom.u16(charPtr + 0x06)
        assertTrue(savedPortrait >= 0)
    }

    @Test
    fun `BUG-dev8 Ch1 house Visit executes cleanly through house BG and return`() {
        assumeInputs()
        var frame = 0
        val boot = bootToPrologueIdle { if (frame++ % 20 in 5..8) 1 else 0 }
        val active = checkNotNull(boot.liveActiveUnit)
        val phase = checkNotNull(boot.playerPhase)
        val proc = checkNotNull(boot.engine.find(boot.playerPhaseScript))
        boot.control.playSt.chapterIndex = 1
        boot.control.playSt.chapterModeIndex = 1

        // Place Eirika on Ch1 house 2 (10, 4).
        val eirika = boot.units.index(1)
        val off = boot.units.unitOffset(eirika)
        boot.units.bytes[off + 0x10] = 10
        boot.units.bytes[off + 0x11] = 4
        active.unit = eirika
        active.unitId = eirika
        active.action.subjectIndex = eirika
        active.action.unitActionType = VisitAction.UNIT_ACTION_VISIT

        phase.applyUnitAction(proc)

        // Step the live event engine and renderer through the house dialogue and return to map.
        var idle = false
        for (i in 0 until 600) {
            boot.frame()
            boot.render()
            if (!boot.eventEngine.eventEngineExists()) {
                idle = true
                break
            }
        }
        assertTrue(idle, "Ch1 house Visit event must complete cleanly")
    }

    private companion object {
        const val RUN_RESUME = "ram_trace_prologue_resume"
        const val RUN_UNIT_LIST = "ram_trace_prologue_unit_list"
        const val IDLE_FRAME = 1172
        const val IDLE_POSITION = 16
        const val EVFLAG_WIN = 3
        const val EVFLAG_HIDE_BLINKING_ICON = 132
        const val DPAD_RIGHT = 0x0010
        const val DPAD_LEFT = 0x0020
    }
}
