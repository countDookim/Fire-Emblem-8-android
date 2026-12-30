package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.GameControl
import fe8.game.RomView
import fe8.game.bm.MeleeBattleAnimationDispatcher
import fe8.game.opinfo.ClassReel
import fe8.game.ui.Menu
import gba.core.sram.SaveStorage
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * Regression tests for the four `0.1.1003` on-device bugs (`BUG-dev1`–`BUG-dev4`).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(120)
class DeviceBugRegressionsTest {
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

    private class MemorySave(private val image: ByteArray) : SaveStorage {
        override fun load(dest: ByteArray): Boolean {
            image.copyInto(dest)
            return true
        }

        override fun store(src: ByteArray) {}
    }

    private fun bootAtPlayerPhase(keysRef: IntArray): Fe8Boot {
        val pulse = arrayOf<Any>(0, 1)
        var frame = 0
        var ready = false
        val boot = Fe8Boot(
            RomView.ofRom(romBytes()),
            @Suppress("UNCHECKED_CAST")
            ({
                if (ready) keysRef[0] else pulse[if (frame % 20 in 5..8) 1 else 0]
            } as () -> Int),
            RngService(),
            saveStorage = MemorySave(ref.run("ram_trace_prologue_resume").sram("s01001")),
        )
        while (frame < 3000 && boot.engine.find(boot.playerPhaseScript)?.scrCur != 16) {
            boot.frame()
            frame++
        }
        assertEquals(16, boot.engine.find(boot.playerPhaseScript)?.scrCur, "idle player phase")
        ready = true
        return boot
    }

    @Test
    fun `BUG-dev1 class reel constants align and blocking child runs multiple frames`() {
        assumeInputs()
        assertEquals(GameControl.GAME_ACTION_CLASS_REEL, ClassReel.GAME_ACTION_CLASS_REEL)
        assertEquals(GameControl.GAME_ACTION_EVENT_RETURN, ClassReel.GAME_ACTION_EVENT_RETURN)

        val keysRef = intArrayOf(0)
        val boot = Fe8Boot(
            RomView.ofRom(romBytes()),
            { keysRef[0] },
            RngService(),
        )
        val controlProc = boot.engine.find(boot.control.script)!!
        val initialLock = controlProc.lockCnt
        val startHook = boot.control.hooks.startClassReel!!
        val cont = startHook.invoke(controlProc)
        assertFalse(cont, "startClassReel yields while blocking child runs")
        assertTrue(boot.classReelPlayer.isActive, "ClassReelPlayer must stay active after start")
        assertEquals(initialLock + 1, controlProc.lockCnt, "GameControl must be blocked by child host proc")

        // Step several idle frames and verify ClassReelPlayer stays active for > 1 frame.
        repeat(5) { boot.frame() }
        assertTrue(boot.classReelPlayer.isActive, "ClassReelPlayer must run multiple frames")
        assertEquals(initialLock + 1, controlProc.lockCnt, "GameControl stays locked while reel plays")

        // Pressing A exits the reel cleanly and unlocks GameControl on end().
        keysRef[0] = 1
        var guard = 0
        while (boot.classReelPlayer.isActive && guard++ < 10) {
            boot.frame()
        }
        assertFalse(boot.classReelPlayer.isActive, "A press exits ClassReelPlayer")
        boot.frame() // runs child PROC_END to decrement parent.lockCnt
        assertEquals(initialLock, controlProc.lockCnt, "GameControl unlocks after reel exits")
    }

    @Test
    fun `BUG-dev2 live battle animations fall back safely to map animations`() {
        assumeInputs()
        val keysRef = intArrayOf(0)
        val boot = bootAtPlayerPhase(keysRef)
        val mapAnim = boot.mapAnim!!

        boot.control.playSt.animationType = MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_ON
        assertFalse(
            mapAnim.hooks.battleAnimationsOn(),
            "PLAY_ANIMCONF_ON must fall back to map anims until full sheet rendering is ready",
        )
        boot.control.playSt.animationType = MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_ON_UNIQUE_BG
        assertFalse(
            mapAnim.hooks.battleAnimationsOn(),
            "PLAY_ANIMCONF_ON_UNIQUE_BG must fall back to map anims until full sheet rendering is ready",
        )
    }

    @Test
    fun `BUG-dev3 item trade and staff menu clicks refuse cleanly without orphaned face`() {
        assumeInputs()
        val keysRef = intArrayOf(0)
        val boot = bootAtPlayerPhase(keysRef)
        val menu = boot.unitActionMenu!!
        val menuProc = Menu.MenuProc()
        val itemEntry = Menu.MenuItemProc().apply { availability = Menu.MENU_ENABLED }

        assertEquals(
            Menu.MENU_ACT_SND6B,
            menu.hooks.onItemCommand!!.invoke(menuProc, itemEntry),
        )
        assertNull(boot.talkScene.face.gFaces[0], "Item click must not spawn orphaned gFaces[0]")

        assertEquals(
            Menu.MENU_ACT_SND6B,
            menu.hooks.onTradeCommand!!.invoke(menuProc, itemEntry),
        )
        assertNull(boot.talkScene.face.gFaces[0], "Trade click must not spawn orphaned gFaces[0]")

        assertEquals(
            Menu.MENU_ACT_SND6B,
            menu.hooks.onStaffCommand!!.invoke(menuProc, itemEntry),
        )
        assertNull(boot.talkScene.face.gFaces[0], "Staff click must not spawn orphaned gFaces[0]")
    }

    @Test
    fun `BUG-dev4 options screen exit clears win0 blend scroll and tilemaps`() {
        assumeInputs()
        val keysRef = intArrayOf(0)
        val boot = bootAtPlayerPhase(keysRef)
        val options = boot.optionsScreen!!
        val hw = boot.ui.env.hardware
        val proc = boot.engine.start(options.fieldScript, 3)

        options.configInit(proc)
        assertTrue((hw.lcd.dispcnt and (1 shl 13)) != 0, "WIN0 enabled on Options init")
        hw.lcd.bgVofs[1] = 112
        hw.mapBuffer(2)[0] = 0x1234

        assertTrue(options.configHandleExit(proc))
        assertEquals(0, hw.lcd.dispcnt and (1 shl 13), "WIN0 must be disabled on exit")
        assertEquals(0, (hw.lcd.bldcnt ushr 6) and 3, "blend effect must be cleared on exit")
        for (bg in 0..3) {
            assertEquals(0, hw.lcd.bgHofs[bg], "BG$bg hofs must be reset")
            assertEquals(0, hw.lcd.bgVofs[bg], "BG$bg vofs must be reset")
            assertEquals(0, hw.mapBuffer(bg)[0].toInt(), "BG$bg tilemap must be cleared")
        }
    }
}
