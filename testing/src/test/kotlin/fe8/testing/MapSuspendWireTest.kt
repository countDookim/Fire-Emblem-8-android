package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.GameControl
import fe8.game.RomView
import fe8.game.bm.ActionData
import fe8.game.save.BmSuspendSave
import fe8.game.save.Fe8SramLayout
import fe8.game.savemenu.PostSaveMenu
import fe8.game.savemenu.SaveMenuNewGame
import fe8.game.savemenu.SaveMenuState
import fe8.game.ui.Menu
import gba.core.sram.SaveStorage
import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.proc.Proc
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * `IS-4` WIRE: end-to-end verification of Map menu `Suspend` through [Fe8Boot]
 * (`realTitleMenu = true`, whole ROM, persistent in-memory [SaveStorage]):
 * 1. Cancel + Confirm + Title Resume round-trip:
 *    - Resume from `ram_trace_prologue_suspend` initial SRAM (`s01248`) into Prologue
 *      `PlayerPhase` idle at `(5, 5)`.
 *    - Open `gMapMenuDef` (`A`), select `Suspend` (`UP` x2, `A`), wait for `gProcScr_TalkChoice`
 *      (`TalkChoice_OnIdle`), toggle `RIGHT` -> `LEFT` -> `B` cancel, and verify SRAM is untouched
 *      and `PlayerPhase` idle at `(5, 5)` is restored cleanly.
 *    - Reopen `gMapMenuDef`, select `Suspend`, wait for `gProcScr_TalkChoice`, toggle
 *      `RIGHT` -> `LEFT` -> `A` confirm, verify `WriteSuspendPlayerIdle` updates SRAM cleanly
 *      (`isValidSuspendSave`, `suspendPointType == SUSPEND_POINT_PLAYERIDLE`), dismiss `0x8ff`
 *      (`A`), advance through `MUSCMID(0x7fff)` + `FADI(4)` + `MNTS(0)` -> `EndBMapMain` ->
 *      `GameControl_PostChapterSwitch` -> `gProcScr_TitleScreen`, press `START` to open
 *      `ProcScr_SaveMenu` with `MAIN_MENU_OPTION_RESUME` (`sus_slot_cur = 0`), and verify
 *      resuming both in-session and after a fresh reboot reloads Prologue `PlayerPhase` cleanly
 *      with units at their suspended coordinates.
 * 2. `@Tag("serial")` steady-state `0 B/frame` allocation check during `TalkChoice_OnIdle`.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class MapSuspendWireTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val romFile = File(assets, "baserom.gba")
    private var cachedRomBytes: ByteArray? = null

    /** Releases cached ROM bytes after all tests in this class complete. */
    @AfterAll
    fun release() {
        cachedRomBytes = null
    }

    private fun romBytes(): ByteArray =
        cachedRomBytes ?: romFile.readBytes().also { cachedRomBytes = it }

    private fun available(): Boolean =
        ref.available && romFile.isFile && ProcArrayDump.romNames().isNotEmpty()

    private class MemoryStorage(initial: ByteArray? = null) : SaveStorage {
        val bytes = ByteArray(Fe8SramLayout.SRAM_SIZE)
        var hasData = initial != null
        var flushes = 0

        init {
            initial?.copyInto(bytes)
        }

        override fun load(dest: ByteArray): Boolean {
            if (!hasData) return false
            bytes.copyInto(dest)
            return true
        }

        override fun store(src: ByteArray) {
            src.copyInto(bytes)
            hasData = true
            flushes++
        }
    }

    private class KeyFeeder {
        var current: Any = ZERO_KEY
    }

    private fun bootRealTitle(storage: SaveStorage, feeder: KeyFeeder): Fe8Boot {
        val source: () -> Any = { feeder.current }
        @Suppress("UNCHECKED_CAST")
        return Fe8Boot(
            RomView.ofRom(romBytes()),
            source as () -> Int,
            RngService(),
            saveStorage = storage,
            realTitleMenu = true,
        )
    }

    private fun saveMenu(boot: Fe8Boot): Proc? =
        boot.engine.procs.firstOrNull { it.script?.name == "ProcScr_SaveMenu" }

    private fun hasProc(boot: Fe8Boot, name: String): Boolean =
        boot.engine.procs.any { it.script?.name == name }

    private fun liveNames(boot: Fe8Boot): List<String> =
        boot.engine.procs.mapNotNull { it.script?.name }

    private fun sramCopy(boot: Fe8Boot): ByteArray =
        ByteArray(Fe8SramLayout.SRAM_SIZE).also { boot.sram.copyOut(it) }

    private fun pressKey(boot: Fe8Boot, feeder: KeyFeeder, key: Any, holdFrames: Int = 1) {
        feeder.current = key
        repeat(holdFrames) { boot.frame() }
        feeder.current = ZERO_KEY
    }

    private fun waitForSaveMenuMainLoop(boot: Fe8Boot, feeder: KeyFeeder, pressStartOnTitle: Boolean): Proc {
        var guard = 0
        while (guard++ < 2500) {
            val menu = saveMenu(boot)
            val fadeIn = hasProc(boot, "ProcScr_BmFadeIN")
            if (menu != null && !fadeIn &&
                (menu.state as SaveMenuState).jumpLabel == SaveMenuNewGame.PL_MAIN_LOOP &&
                menu.idleCb != null
            ) {
                feeder.current = ZERO_KEY
                return menu
            }
            feeder.current = if (menu == null && guard % 8 in 2..3) {
                if (pressStartOnTitle) BOXED_START else BOXED_A
            } else {
                ZERO_KEY
            }
            boot.frame()
        }
        error("ProcScr_SaveMenu did not settle within 2500 frames: ${liveNames(boot)}")
    }

    private fun resumeFromSaveMenu(boot: Fe8Boot, feeder: KeyFeeder, pressStartOnTitle: Boolean) {
        val menu = waitForSaveMenuMainLoop(boot, feeder, pressStartOnTitle)
        val ms = menu.state as SaveMenuState
        assertTrue(
            ms.mainOptions and PostSaveMenu.MAIN_MENU_OPTION_RESUME != 0,
            "MAIN_MENU_OPTION_RESUME available in mainOptions=0x${ms.mainOptions.toString(16)}",
        )
        assertEquals(
            PostSaveMenu.MAIN_MENU_OPTION_RESUME,
            ms.mainSelBitfile,
            "MAIN_MENU_OPTION_RESUME selected by default",
        )
        assertEquals(0, ms.susSlotCur, "sus_slot_cur == 0")

        // A -> enter slot select
        pressKey(boot, feeder, BOXED_A)
        var guard = 0
        while (guard++ < 120 &&
            !(ms.jumpLabel == SaveMenuNewGame.PL_SAVE_SLOT_SEL && menu.idleCb != null)
        ) {
            boot.frame()
        }
        assertEquals(SaveMenuNewGame.PL_SAVE_SLOT_SEL, ms.jumpLabel, "entered slot select")

        // A -> ReadSuspendSave -> GAME_ACTION_4
        pressKey(boot, feeder, BOXED_A)
        val gc = boot.engine.find(boot.control.script)!!
        guard = 0
        while (guard++ < 180 && (gc.state as GameControl.State).nextAction != 4) {
            boot.frame()
        }
        assertEquals(4, (gc.state as GameControl.State).nextAction, "nextAction == 4")

        // Wait for PlayerPhase main idle (scrCur == 16)
        guard = 0
        while (guard++ < 400 && boot.engine.find(boot.playerPhaseScript)?.scrCur != 16) {
            boot.frame()
        }
        assertEquals(
            16,
            boot.engine.find(boot.playerPhaseScript)?.scrCur,
            "resumed into PlayerPhase idle: ${liveNames(boot)}",
        )
    }

    private fun openSuspendAndWaitChoice(boot: Fe8Boot, feeder: KeyFeeder): Proc {
        // Open gMapMenuDef on empty tile (5, 5)
        pressKey(boot, feeder, BOXED_A)
        var guard = 0
        while (guard++ < 30 && !hasProc(boot, "sProc_Menu")) boot.frame()
        val menuProc = boot.engine.procs.firstOrNull { it.script?.name == "sProc_Menu" }
        assertNotNull(menuProc, "gMapMenuDef opened")
        val menuState = menuProc!!.state as Menu.MenuProc
        assertEquals(6, menuState.itemCount, "gMapMenuDef has 6 items")
        assertEquals(0, menuState.itemCurrent, "gMapMenuDef starts at slot 0")

        // UP x2 -> slot 4 (Suspend)
        pressKey(boot, feeder, BOXED_UP)
        repeat(2) { boot.frame() }
        pressKey(boot, feeder, BOXED_UP)
        repeat(2) { boot.frame() }
        assertEquals(4, menuState.itemCurrent, "Suspend selected at slot 4")

        // A -> MapMenu_SuspendCommand -> EventScr_SuspendPrompt -> wait for TalkChoice_OnIdle
        pressKey(boot, feeder, BOXED_A)
        val choiceScript = boot.talkScene.talkChoiceScript
        guard = 0
        while (guard++ < 300) {
            val choice = boot.engine.find(choiceScript)
            // scrCur == 2 is active repeat(talkChoiceIdleFn) after 8-frame PROC_SLEEP at scrCur == 1.
            if (choice != null && choice.scrCur == 2) {
                return choice
            }
            boot.frame()
        }
        error("gProcScr_TalkChoice did not reach TalkChoice_OnIdle: ${liveNames(boot)}")
    }

    @Test
    fun `map menu suspend cancel, confirm, title save menu, and resume round-trip`() {
        assumeTrue(available(), "reference data / ROM / nm file")
        val initialSram = ref.run(RUN_SUSPEND).sram("s01248")
        val storage = MemoryStorage(initialSram)
        val feeder = KeyFeeder()
        val boot = bootRealTitle(storage, feeder)
        boot.onEventStub = { code -> error("Unexpected unported event opcode 0x${code.toString(16)}") }

        resumeFromSaveMenu(boot, feeder, pressStartOnTitle = false)

        assertEquals(0, boot.control.playSt.chapterIndex, "Prologue chapterIndex 0")
        assertEquals(1, boot.control.playSt.chapterTurnNumber, "Prologue turn 1")
        assertEquals(5, boot.control.playSt.xCursor, "initial xCursor 5")
        assertEquals(5, boot.control.playSt.yCursor, "initial yCursor 5")
        assertEquals(5, boot.loop.bmSt.playerCursorX, "initial playerCursorX 5")
        assertEquals(5, boot.loop.bmSt.playerCursorY, "initial playerCursorY 5")
        val unit1X = boot.units.xPos(1)
        val unit1Y = boot.units.yPos(1)
        val unit2X = boot.units.xPos(2)
        val unit2Y = boot.units.yPos(2)

        // --- Part 1: Cancel Suspend -> SRAM untouched and map idle restored ---
        val sramBeforeCancel = sramCopy(boot)
        val flushesBeforeCancel = storage.flushes
        openSuspendAndWaitChoice(boot, feeder)

        pressKey(boot, feeder, BOXED_RIGHT)
        repeat(2) { boot.frame() }
        pressKey(boot, feeder, BOXED_LEFT)
        repeat(2) { boot.frame() }
        pressKey(boot, feeder, BOXED_B)
        assertEquals(0, boot.talkScene.talk.getTalkChoiceResult(), "B cancel sets choice result 0")

        var guard = 0
        while (guard++ < 120 &&
            (boot.eventEngine.eventEngineExists() ||
                hasProc(boot, "gProcScr_Talk") ||
                boot.engine.find(boot.playerPhaseScript)?.scrCur != 16 ||
                boot.loop.bmSt.lock != 0)
        ) {
            boot.frame()
        }
        assertFalse(boot.eventEngine.eventEngineExists(), "StdEventEngine ended after cancel")
        assertNull(boot.engine.find(boot.talkScene.talkChoiceScript), "TalkChoice ended")
        assertFalse(hasProc(boot, "gProcScr_Talk"), "Talk ended")
        assertEquals(0, boot.loop.bmSt.lock, "bmSt.lock unlocked after cancel")
        assertEquals(16, boot.engine.find(boot.playerPhaseScript)?.scrCur, "PlayerPhase idle restored")
        assertEquals(5, boot.loop.bmSt.playerCursorX, "cursor X restored at 5")
        assertEquals(5, boot.loop.bmSt.playerCursorY, "cursor Y restored at 5")
        assertEquals(flushesBeforeCancel, storage.flushes, "cancel did not flush SRAM")
        assertArrayEquals(sramBeforeCancel, sramCopy(boot), "cancel left SRAM untouched")

        // --- Part 2: Confirm Suspend -> SRAM written, 0x8ff dismissed, TitleScreen -> SaveMenu ---
        openSuspendAndWaitChoice(boot, feeder)

        pressKey(boot, feeder, BOXED_RIGHT)
        repeat(2) { boot.frame() }
        pressKey(boot, feeder, BOXED_LEFT)
        repeat(2) { boot.frame() }
        pressKey(boot, feeder, BOXED_A)
        assertEquals(1, boot.talkScene.talk.getTalkChoiceResult(), "A confirm sets choice result 1")

        // Wait for WriteSuspendPlayerIdle -> WriteSuspendSave(3) and EvtTextShow2(0x8ff) wait-for-input
        val waitScript = boot.talkScene.talk.waitForInputScript
        guard = 0
        while (guard++ < 400 && boot.engine.find(waitScript)?.scrCur != 3) {
            boot.frame()
        }
        assertEquals(3, boot.engine.find(waitScript)?.scrCur, "EvtTextShow2(0x8ff) waiting for A")
        assertTrue(storage.flushes > flushesBeforeCancel, "WriteSuspendPlayerIdle flushed SRAM")
        assertTrue(
            boot.saveLib.isValidSuspendSave(BmSuspendSave.SAVE_ID_SUSPEND),
            "valid suspend save in SRAM",
        )
        assertEquals(
            ActionData.SUSPEND_POINT_PLAYERIDLE,
            boot.bmapMain.suspendPointType,
            "bmapMain.suspendPointType == SUSPEND_POINT_PLAYERIDLE",
        )

        // Dismiss 0x8ff and advance through MUSCMID(0x7fff), FADI(4), MNTS(0), EndBMapMain -> TitleScreen
        pressKey(boot, feeder, BOXED_A)
        val gc = boot.engine.find(boot.control.script)!!
        guard = 0
        while (guard++ < 300 && gc.child?.script?.name != "gProcScr_TitleScreen") {
            boot.frame()
        }
        assertEquals("gProcScr_TitleScreen", gc.child?.script?.name, "returned to TitleScreen")
        assertNull(boot.engine.find(boot.bmapMain.script), "gProc_BMapMain ended")
        assertNull(boot.engine.find(boot.playerPhaseScript), "gProcScr_PlayerPhase ended")
        assertNull(boot.engine.find(boot.battleMap.vSyncScript), "sProc_BMVSync ended")
        assertNull(boot.engine.find(boot.battleMap.mapTaskScript), "gProc_MapTask ended")
        assertFalse(boot.eventEngine.eventEngineExists(), "StdEventEngine ended")
        assertFalse(hasProc(boot, "gProcScr_Talk"), "Talk ended")
        assertEquals(0, boot.loop.bmSt.lock, "bmSt.lock == 0")
        assertEquals(1, gc.lockCnt, "GameControl lockCnt == 1 on TitleScreen")

        // Wait for TitleScreen to enter idle and press START -> ProcScr_SaveMenu -> Resume (in-session)
        repeat(40) { boot.frame() }
        resumeFromSaveMenu(boot, feeder, pressStartOnTitle = true)
        assertEquals(0, boot.control.playSt.chapterIndex, "in-session resume chapterIndex 0")
        assertEquals(1, boot.control.playSt.chapterTurnNumber, "in-session resume turn 1")
        assertEquals(5, boot.loop.bmSt.playerCursorX, "in-session resume cursorX 5")
        assertEquals(5, boot.loop.bmSt.playerCursorY, "in-session resume cursorY 5")
        assertEquals(unit1X, boot.units.xPos(1), "in-session resume unit 1 X")
        assertEquals(unit1Y, boot.units.yPos(1), "in-session resume unit 1 Y")
        assertEquals(unit2X, boot.units.xPos(2), "in-session resume unit 2 X")
        assertEquals(unit2Y, boot.units.yPos(2), "in-session resume unit 2 Y")
        boot.render()
        assertTrue(boot.screen.pixels.any { (it and 0xFFFFFF) != 0 }, "in-session resumed screen non-blank")

        // --- Part 3: Reboot a fresh Fe8Boot sharing the same MemoryStorage and Resume ---
        val rebootFeeder = KeyFeeder()
        val rebootBoot = bootRealTitle(storage, rebootFeeder)
        rebootBoot.onEventStub = { code ->
            error("Unexpected unported event opcode 0x${code.toString(16)}")
        }
        resumeFromSaveMenu(rebootBoot, rebootFeeder, pressStartOnTitle = true)
        assertEquals(0, rebootBoot.control.playSt.chapterIndex, "reboot resume chapterIndex 0")
        assertEquals(1, rebootBoot.control.playSt.chapterTurnNumber, "reboot resume turn 1")
        assertEquals(5, rebootBoot.loop.bmSt.playerCursorX, "reboot resume cursorX 5")
        assertEquals(5, rebootBoot.loop.bmSt.playerCursorY, "reboot resume cursorY 5")
        assertEquals(unit1X, rebootBoot.units.xPos(1), "reboot resume unit 1 X")
        assertEquals(unit1Y, rebootBoot.units.yPos(1), "reboot resume unit 1 Y")
        assertEquals(unit2X, rebootBoot.units.xPos(2), "reboot resume unit 2 X")
        assertEquals(unit2Y, rebootBoot.units.yPos(2), "reboot resume unit 2 Y")
        rebootBoot.render()
        assertTrue(
            rebootBoot.screen.pixels.any { (it and 0xFFFFFF) != 0 },
            "reboot resumed screen non-blank",
        )
    }

    @Test
    @Tag("serial")
    fun `TalkChoice_OnIdle steady state allocates zero bytes per frame`() {
        assumeTrue(AllocationMeter.supported && available(), "allocation meter / reference data")
        val first = talkChoiceIdleBytes()
        val second = talkChoiceIdleBytes()
        var best = 0
        var current = 0
        for (i in first.indices) {
            current = if (minOf(first[i], second[i]) == 0L) current + 1 else 0
            best = maxOf(best, current)
        }
        assertTrue(
            best >= 45,
            "longest zero-allocation run in TalkChoice_OnIdle: $best of ${first.size} frames " +
                "(pass1=${first.toList()}, pass2=${second.toList()})",
        )
    }

    private fun talkChoiceIdleBytes(): LongArray {
        val initialSram = ref.run(RUN_SUSPEND).sram("s01248")
        val storage = MemoryStorage(initialSram)
        val feeder = KeyFeeder()
        val boot = bootRealTitle(storage, feeder)
        boot.gpuFrame
        resumeFromSaveMenu(boot, feeder, pressStartOnTitle = false)
        openSuspendAndWaitChoice(boot, feeder)
        feeder.current = ZERO_KEY
        // Warm up past initial lazy UiHand setup and sprite/pack caches.
        repeat(20) {
            boot.frame()
            boot.pack()
        }
        val bytes = LongArray(60)
        for (i in bytes.indices) {
            val before = AllocationMeter.current()
            boot.frame()
            boot.pack()
            bytes[i] = AllocationMeter.current() - before
        }
        return bytes
    }

    private companion object {
        const val RUN_SUSPEND = "ram_trace_prologue_suspend"
        val ZERO_KEY: Any = 0
        val BOXED_A: Any = 0x01
        val BOXED_B: Any = 0x02
        val BOXED_START: Any = 0x08
        val BOXED_RIGHT: Any = 0x10
        val BOXED_LEFT: Any = 0x20
        val BOXED_UP: Any = 0x40
    }
}
