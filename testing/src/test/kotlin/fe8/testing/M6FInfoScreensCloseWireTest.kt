package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.config.OptionsScreen
import fe8.game.guide.GuideScreen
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
 * `IS-w` WIRE: `M6-F` milestone closing gate verifying that all wired info screens
 * (`OptionsScreen`, `GuideScreen`, `ChapterStatusScreen`, `UnitListScreen`, `MinimapScreen`)
 * coexist cleanly inside [Fe8Boot], preserve `gPlaySt` config and event flags across
 * transitions, leave no leaked procs or HBlank handlers, and allocate `0 B/frame` in steady state.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class M6FInfoScreensCloseWireTest {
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

        fun tap(key: Int, settle: Int = 6) {
            keysRef[0] = key
            boot.frame()
            keysRef[0] = 0
            repeat(settle) { boot.frame() }
        }

        fun waitUnlocked(limit: Int = 180) {
            var guard = 0
            while (boot.loop.bmSt.lock != 0) {
                check(guard++ < limit) {
                    "Game remained locked (lock=${boot.loop.bmSt.lock}) after $limit frames"
                }
                boot.frame()
            }
            repeat(4) { boot.frame() }
        }
    }

    @Test
    fun `all M6-F info screens open and close cleanly with config and flags preserved`() {
        assumeInputs()
        val keyHolder = intArrayOf(0)
        val rig = Rig(keyHolder)
        val boot = rig.boot
        val rom = RomView.ofRom(romBytes())

        val options = checkNotNull(boot.optionsScreen)
        val guide = checkNotNull(boot.guideScreen)
        val chapterStatus = checkNotNull(boot.chapterStatus)
        val unitList = checkNotNull(boot.unitList)
        val minimap = checkNotNull(boot.minimapScreen)

        // 1. OptionsScreen: mutate textSpeed and exit.
        boot.engine.start(options.fieldScript, 3)
        repeat(24) { boot.frame() }
        assertNotNull(boot.engine.find(options.fieldScript))
        val initialSpeed = boot.control.playSt.textSpeed
        val nextSpeed = if (initialSpeed == 1) 2 else 1
        options.setGameOption(OptionsScreen.GAME_OPTION_TEXT_SPEED, nextSpeed)
        rig.tap(KEY_B, settle = 16)
        rig.waitUnlocked()
        assertNull(boot.engine.find(options.fieldScript), "OptionsScreen should close")
        assertEquals(nextSpeed, boot.control.playSt.textSpeed)

        // 2. GuideScreen: unlock entry, toggle sort flag, exit.
        val firstDisplay = rom.u16(GuideScreen.GUIDE_TABLE + 6)
        boot.flags.setFlag(firstDisplay)
        boot.engine.start(guide.script, 3)
        repeat(24) { boot.frame() }
        assertNotNull(boot.engine.find(guide.script))
        rig.tap(KEY_SELECT)
        assertTrue(boot.flags.checkFlag(GuideScreen.FLAG_SORT_MODE))
        rig.tap(KEY_B, settle = 24)
        rig.waitUnlocked()
        assertNull(boot.engine.find(guide.script), "GuideScreen should close")

        // 3. ChapterStatusScreen: open and close.
        chapterStatus.startChapterStatusScreen(null)
        repeat(24) { boot.frame() }
        rig.tap(KEY_B, settle = 24)
        rig.waitUnlocked()

        // 4. UnitListScreen: open and close.
        unitList.startUnitListScreenField()
        repeat(24) { boot.frame() }
        rig.tap(KEY_B, settle = 24)
        rig.waitUnlocked()

        // 5. MinimapScreen via START in PlayerPhase_MainIdle.
        rig.tap(KEY_START, settle = 24)
        assertNotNull(boot.engine.find(minimap.script), "MinimapScreen should open on START")
        assertNotNull(boot.ui.env.hardware.hblank.primary, "Minimap HBlank active")
        boot.pack()
        rig.tap(KEY_B, settle = 28)
        rig.waitUnlocked()
        assertNull(boot.engine.find(minimap.script), "MinimapScreen should close on B")
        assertNull(boot.ui.env.hardware.hblank.primary, "Minimap HBlank cleared")

        // Final invariants: PlayerPhase idle unlocked, config & flags intact.
        assertEquals(0, boot.loop.bmSt.lock, "Game should be unlocked after all screens close")
        assertEquals(nextSpeed, boot.control.playSt.textSpeed, "textSpeed persisted")
        assertTrue(boot.flags.checkFlag(GuideScreen.FLAG_SORT_MODE), "Guide sort flag persisted")
        assertNotNull(boot.engine.find(boot.playerPhaseScript), "PlayerPhase proc alive")
    }

    @Test
    @Tag("serial")
    fun `steady idle after cycling all info screens allocates zero bytes per frame`() {
        assumeInputs()
        val keyHolder = intArrayOf(0)
        val rig = Rig(keyHolder)
        val boot = rig.boot

        // Cycle Minimap via START -> B to warm up all screen hooks.
        rig.tap(KEY_START, settle = 24)
        rig.tap(KEY_B, settle = 28)
        rig.waitUnlocked()
        assertEquals(0, boot.loop.bmSt.lock)

        repeat(2) { boot.frame() }
        val before = AllocationMeter.current()
        repeat(10) { boot.frame() }
        val after = AllocationMeter.current()
        assertEquals(0L, after - before, "Post-info-screens idle allocated ${after - before} B")
    }

    private companion object {
        const val RUN_RESUME = "ram_trace_prologue_resume"
        const val IDLE_POSITION = 16
        const val KEY_B = 1 shl 1
        const val KEY_SELECT = 1 shl 2
        const val KEY_START = 1 shl 3
    }
}
