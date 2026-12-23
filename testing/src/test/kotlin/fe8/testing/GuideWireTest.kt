package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.guide.GuideScreen
import fe8.game.guide.GuideState
import gba.core.sram.SaveStorage
import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * `IS-8` WIRE: end-to-end verification of `GuideScreen` (`ProcScr_E_Guide1`) through [Fe8Boot],
 * including opening, `GUIDE_STATE_0..2` browsing, `SELECT` sort flag `0xB3`, `readFlag`, clean
 * `B` exit restoring the map, and a `@Tag("serial")` `0 B/frame` steady-state idle check.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class GuideWireTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val romFile = File(assets, "baserom.gba")
    private var cachedRomBytes: ByteArray? = null

    @AfterAll
    fun release() {
        cachedRomBytes = null
    }

    private fun romBytes(): ByteArray =
        cachedRomBytes ?: romFile.readBytes().also { cachedRomBytes = it }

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

    private inner class Rig(private val keysRef: IntArray) {
        private val pulse = arrayOf<Any>(0, 1)
        var frame = 0
            private set
        var idleAt = -1
            private set
        val boot: Fe8Boot

        init {
            val keyFn = @Suppress("UNCHECKED_CAST") ({
                if (idleAt < 0) pulse[if (frame % 20 in 5..8) 1 else 0] else keysRef[0]
            } as () -> Int)
            boot = Fe8Boot(
                RomView.ofRom(romBytes()),
                keyFn,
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
        }

        fun tap(key: Int) {
            keysRef[0] = key
            boot.frame()
            keysRef[0] = 0
            repeat(5) { boot.frame() }
        }
    }

    @Test
    fun `guide screen opens via Fe8Boot, toggles sort, marks readFlag, exits cleanly`() {
        assumeInputs()
        val keyHolder = intArrayOf(0)
        val rig = Rig(keyHolder)
        val boot = rig.boot
        val guide = checkNotNull(boot.guideScreen)
        val rom = RomView.ofRom(romBytes())

        // Unlock first Guide entry so IsGuideLocked() == false and Guide text is green.
        val firstDisplay = rom.u16(GuideScreen.GUIDE_TABLE + 6)
        val firstRead = rom.u16(GuideScreen.GUIDE_TABLE + 8)
        boot.flags.setFlag(firstDisplay)
        assertEquals(false, guide.isGuideLocked())
        assertEquals(false, guide.bmGuideTextShowGreenOrNormal())

        // Start Guide on PROC_TREE_3 (as MapMenu_GuideCommand does).
        val proc = boot.engine.start(guide.script, 3)
        repeat(24) { boot.frame() }
        assertNotNull(boot.engine.find(guide.script), "ProcScr_E_Guide1 active")
        assertNotNull(boot.engine.find(boot.muralBackground.script), "mural active")
        assertEquals(0x3F00, boot.ui.env.hardware.lcd.dispcnt, "Guide DISPCNT == 0x3F00")

        // SELECT toggles sortMode & flag 0xB3.
        rig.tap(0x0004)
        assertEquals(GuideState.SORT_MODE_CHAPTER, guide.state.sortMode)
        assertTrue(boot.flags.checkFlag(GuideScreen.FLAG_SORT_MODE))
        repeat(6) { boot.frame() }

        // A -> state 1, A -> state 2 (sets readFlag).
        rig.tap(0x0001)
        assertEquals(GuideState.GUIDE_STATE_1, guide.state.state)
        rig.tap(0x0001)
        assertEquals(GuideState.GUIDE_STATE_2, guide.state.state)
        assertTrue(boot.flags.checkFlag(firstRead), "readFlag set on detail open")

        // B -> 1 -> 0 -> exit back to map.
        rig.tap(0x0002)
        assertEquals(GuideState.GUIDE_STATE_1, guide.state.state)
        repeat(6) { boot.frame() }
        rig.tap(0x0002)
        assertEquals(GuideState.GUIDE_STATE_0, guide.state.state)
        rig.tap(0x0002)
        repeat(32) { boot.frame() }
        assertNull(proc.script, "Guide exited cleanly")
        assertEquals(0, boot.loop.bmSt.lock, "game lock released")
        assertEquals(0x1F00, boot.ui.env.hardware.lcd.dispcnt, "map DISPCNT restored")
    }

    @Test
    @Tag("serial")
    fun `guide screen steady idle allocates 0 bytes per frame`() {
        assumeInputs()
        val keyHolder = intArrayOf(0)
        val rig = Rig(keyHolder)
        val boot = rig.boot
        val guide = checkNotNull(boot.guideScreen)
        val rom = RomView.ofRom(romBytes())
        boot.flags.setFlag(rom.u16(GuideScreen.GUIDE_TABLE + 6))

        boot.engine.start(guide.script, 3)
        repeat(24) { boot.frame() }
        assertNotNull(boot.engine.find(guide.script))

        assumeTrue(AllocationMeter.supported, "allocation meter not supported")
        val before = AllocationMeter.current()
        repeat(10) { boot.frame() }
        val allocated = AllocationMeter.current() - before
        assertEquals(0L, allocated, "GuideScreen idle must allocate 0 B/frame")
    }

    private companion object {
        const val RUN_RESUME = "ram_trace_prologue_resume"
        const val IDLE_POSITION = 16
    }
}
