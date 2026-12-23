package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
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
 * `IS-9` WIRE: end-to-end verification of `MinimapScreen` (`ProcScr_Minimap`) triggered by
 * `START` in `PlayerPhase_MainIdle` through [Fe8Boot], including open/close animations, HBlank
 * registration and cleanup, `L` transparency blend, and `@Tag("serial")` `0 B/frame` steady-state
 * allocation check.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class MinimapWireTest {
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
    }

    @Test
    fun `START opens minimap, animates open, toggles L blend, and B closes cleanly`() {
        assumeInputs()
        val keyHolder = intArrayOf(0)
        val rig = Rig(keyHolder)
        val boot = rig.boot
        val minimap = checkNotNull(boot.minimapScreen)

        // Press START on PlayerPhase idle.
        keyHolder[0] = KEY_START
        boot.frame()
        keyHolder[0] = 0
        assertNotNull(boot.engine.find(minimap.script), "ProcScr_Minimap active after START")

        // Advance through lock/clear/init/openAnim (17 frames + setup frames).
        repeat(24) { boot.frame() }
        assertNotNull(boot.ui.env.hardware.hblank.primary, "Minimap HBlank handler active")
        assertTrue(boot.ui.env.hardware.mapBuffer(1)[0] != 0.toShort(), "BG1 minimap populated")
        boot.pack()

        // Hold L to enable transparency blend.
        keyHolder[0] = KEY_L
        boot.frame()
        assertEquals(1, (boot.ui.env.hardware.lcd.bldcnt ushr 6) and 3)
        keyHolder[0] = 0
        boot.frame()
        assertEquals(3, (boot.ui.env.hardware.lcd.bldcnt ushr 6) and 3)

        // Press B to trigger close animation and exit.
        keyHolder[0] = KEY_B
        boot.frame()
        keyHolder[0] = 0
        repeat(26) { boot.frame() }
        assertNull(boot.engine.find(minimap.script), "ProcScr_Minimap closed after B")
        assertNull(boot.ui.env.hardware.hblank.primary, "HBlank handler cleared on close")
    }

    @Test
    @Tag("serial")
    fun `minimap idle loop allocates zero bytes per frame`() {
        assumeInputs()
        val keyHolder = intArrayOf(0)
        val rig = Rig(keyHolder)
        val boot = rig.boot
        val minimap = checkNotNull(boot.minimapScreen)

        keyHolder[0] = KEY_START
        boot.frame()
        keyHolder[0] = 0
        repeat(26) { boot.frame() }
        assertNotNull(boot.engine.find(minimap.script), "minimap should be idle")

        // Warm up 2 frames.
        repeat(2) { boot.frame() }
        val before = AllocationMeter.current()
        repeat(10) { boot.frame() }
        val after = AllocationMeter.current()
        assertEquals(0L, after - before, "minimap idle allocated ${after - before} B over 10 frames")
    }

    private companion object {
        const val RUN_RESUME = "ram_trace_prologue_resume"
        const val IDLE_POSITION = 16
        const val KEY_B = 1 shl 1
        const val KEY_START = 1 shl 3
        const val KEY_L = 1 shl 9
    }
}
