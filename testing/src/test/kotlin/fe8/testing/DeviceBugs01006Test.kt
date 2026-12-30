package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.SeizeAction
import fe8.game.bm.VisitAction
import fe8.game.unitlist.UnitListState
import gba.core.sram.SaveStorage
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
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
    fun `BUG-dev9 TILE_COMMAND_SEIZE matches C decomp and Ch1 seize sets EVFLAG_WIN`() {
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

        // Move Eirika (unitId 1) onto Ch1 seize tile (2, 2).
        val eirika = boot.units.index(1)
        val off = boot.units.unitOffset(eirika)
        boot.units.bytes[off + 0x10] = 2
        boot.units.bytes[off + 0x11] = 2
        active.unit = eirika
        active.action.subjectIndex = eirika
        active.action.unitActionType = SeizeAction.UNIT_ACTION_SEIZE

        phase.applyUnitAction(proc)
        assertTrue(
            boot.flags.checkFlag(EVFLAG_WIN),
            "Seize on Ch1 (2, 2) must set EVFLAG_WIN",
        )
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
        const val DPAD_RIGHT = 0x0010
        const val DPAD_LEFT = 0x0020
    }
}
