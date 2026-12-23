package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.config.OptionsScreen
import fe8.game.ui.Menu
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
 * `IS-7` WIRE: end-to-end verification of `OptionsScreen` (`ProcScr_Config_Field`) through
 * [Fe8Boot] replaying `ram_trace_prologue_options` (`prologue.sav`, `f1245..1865`), plus a
 * `@Tag("serial")` steady-state `0 B/frame` allocation check during Options idle.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class OptionsWireTest {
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

    private inner class Rig(
        inputs: IntArray,
        private val withPack: Boolean = true,
    ) {
        private val pulse = arrayOf<Any>(0, 1)
        private val boxedInputs = Array<Any>(inputs.size) { inputs[it] }
        var frame = 0
            private set
        var idleAt = -1
            private set
        val boot: Fe8Boot

        init {
            val keyFn = @Suppress("UNCHECKED_CAST") ({
                if (idleAt < 0) {
                    pulse[if (frame % 20 in 5..8) 1 else 0]
                } else {
                    val f = frame - idleAt + IDLE_FRAME
                    if (f in boxedInputs.indices) boxedInputs[f] else boxedInputs[0]
                }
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

        val captureFrame: Int get() = frame - idleAt + IDLE_FRAME

        fun step() {
            boot.frame()
            if (withPack) boot.pack()
            frame++
        }

        fun runTo(targetCaptureFrame: Int) {
            var guard = 0
            while (captureFrame < targetCaptureFrame) {
                check(guard++ < 10_000) {
                    "runTo($targetCaptureFrame) exceeded guard at f$captureFrame"
                }
                step()
            }
        }
    }

    @Test
    fun `options screen replay covers open, textSpeed, scroll, windowColor, exit, and reopen`() {
        assumeInputs()
        val run = ref.run(RUN_OPTIONS)
        val rig = Rig(run.inputs.copyOf(), withPack = true)
        val boot = rig.boot
        val hw = boot.ui.env.hardware
        val options = checkNotNull(boot.optionsScreen)
        val menu = checkNotNull(boot.playerMenu)

        // Open Options from gMapMenuDef.
        rig.runTo(1320)
        assertNotNull(boot.engine.find(options.fieldScript), "ProcScr_Config_Field active at f1320")
        assertNotNull(boot.engine.find(boot.muralBackground.script), "mural active at f1320")
        assertEquals(0x3F00, hw.lcd.dispcnt, "Options DISPCNT == 0x3F00")
        assertEquals(1, boot.control.playSt.textSpeed, "initial textSpeed == 1")
        assertEquals(0, boot.control.playSt.windowColor, "initial windowColor == 0")

        // Change textSpeed 1 -> 2 -> 1 -> 2 -> 3.
        rig.runTo(1405)
        assertEquals(3, boot.control.playSt.textSpeed, "f1405 textSpeed == 3")

        // Scroll to GAME_OPTION_WINDOW_COLOR (row 12) and step 0 -> 1 -> 2.
        rig.runTo(1535)
        assertEquals(12, options.uiState.selectedOptionIdx, "f1535 at row 12 (WINDOW_COLOR)")
        assertEquals(112, options.uiState.bg1YOffset, "f1535 bg1YOffset == 112")
        assertEquals(2, boot.control.playSt.windowColor, "f1535 windowColor == 2")

        val palBuf = run.watch("palbuf")
        for (c in 0 until 16) {
            assertEquals(
                palBuf.u16(1530, 0x20 + c * 2),
                hw.palette[16 + c].toInt() and 0xFFFF,
                "live BG pal[1][$c] updated to windowColor 2",
            )
        }

        // Exit with B (persisted settings remain intact).
        rig.runTo(1590)
        assertNull(boot.engine.find(options.fieldScript), "Options closed after B")
        assertEquals(3, boot.control.playSt.textSpeed, "textSpeed persisted after exit")
        assertEquals(2, boot.control.playSt.windowColor, "windowColor persisted after exit")

        // Reopen and confirm windowColor 2 persists.
        rig.runTo(1660)
        assertNotNull(boot.engine.find(options.fieldScript), "Options reopened at f1660")
        assertEquals(2, options.getGameOption(OptionsScreen.GAME_OPTION_WINDOW_COLOR))
        assertNotNull(boot.engine.find(menu.menuScript) == null)
        boot.render()
        assertTrue(boot.screen.pixels.any { (it and 0xFFFFFF) != 0 }, "Options render non-blank")
    }

    @Test
    @Tag("serial")
    fun `options screen steady idle allocates 0 bytes per frame`() {
        assumeInputs()
        val run = ref.run(RUN_OPTIONS)
        val rig = Rig(run.inputs.copyOf(), withPack = false)
        val options = checkNotNull(rig.boot.optionsScreen)

        rig.runTo(1320)
        assertNotNull(rig.boot.engine.find(options.fieldScript), "Options active at f1320")

        // Warm up once, then verify 10 idle frames allocate 0 bytes.
        rig.step()
        assumeTrue(AllocationMeter.supported, "allocation meter not supported")
        val before = AllocationMeter.current()
        repeat(10) {
            rig.boot.frame()
        }
        val allocated = AllocationMeter.current() - before
        assertEquals(0L, allocated, "OptionsScreen idle must allocate 0 B/frame")
    }

    private companion object {
        const val RUN_RESUME = "ram_trace_prologue_resume"
        const val RUN_OPTIONS = "ram_trace_prologue_options"
        const val IDLE_FRAME = 1172
        const val IDLE_POSITION = 16
    }
}
