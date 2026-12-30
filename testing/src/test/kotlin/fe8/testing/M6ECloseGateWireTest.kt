package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.GameControl
import fe8.game.RomView
import fe8.game.bm.PLAY_FLAG_HARD
import fe8.game.bm.PlaySt
import fe8.game.event.EventConst
import fe8.game.event.EventEngineProc
import fe8.game.event.GameOverCaller.Companion.PLAY_FLAG_TUTORIAL
import fe8.game.flags.Fe8EventFlags
import fe8.game.save.Fe8SramLayout
import fe8.game.savemenu.DifficultyMenuState
import fe8.game.savemenu.PostSaveMenu
import fe8.game.savemenu.SaveMenuChoice
import fe8.game.savemenu.SaveMenuNewGame
import fe8.game.savemenu.SaveMenuState
import fe8.game.ui.Menu
import gba.core.sram.SaveStorage
import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.proc.Proc
import java.io.File
import java.util.TreeMap
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * `PC-easy-w` M6-E close gate over [Fe8Boot] (`realTitleMenu = true`, whole ROM, persistent
 * in-memory [SaveStorage]):
 * 1. End-to-end Easy New Game (`NEWGAME_EASY`, slot 0) through Prologue tutorial Turns 1..3 ->
 *    post-chapter save -> Chapter 1 intro/opening -> Chapter 1 Turn 1 idle -> fresh reboot
 *    `Restart Chapter` reload, then on the same [SaveStorage] Normal New Game (slot 1, confirming
 *    suspend overwrite while preserving coexisting Easy slot 0) through Prologue Turns 1..3 ->
 *    post-chapter save -> Chapter 1 intro/opening -> Chapter 1 Turn 1 idle -> fresh reboot
 *    `Restart Chapter` reload, asserting no cross-mode flag/tutorial corruption and `PlaySt` /
 *    party parity.
 * 2. Normal `Resume Chapter` regression from `ram_trace_prologue_resume` (`s01001`) through
 *    `ram_trace_prologue_end` (`f25510`) into Chapter 1 Turn 1 + fresh reboot `Restart Chapter`.
 * 3. Two-pass [AllocationMeter] checks asserting `0 B/frame` steady allocation in Easy
 *    `gProcScr_SaveMenuPostChapter` idle, Easy Chapter 1 Turn 1 idle, and Normal Chapter 1
 *    Turn 1 idle.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(600)
class M6ECloseGateWireTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val romFile = File(assets, "baserom.gba")
    private var cachedRomBytes: ByteArray? = null

    /** Releases cached ROM bytes after all tests in this class finish. */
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

    private fun bootRealTitle(
        storage: SaveStorage,
        feeder: KeyFeeder,
        seedLikeBoot: Boolean = true,
    ): Fe8Boot {
        val source: () -> Any = { feeder.current }
        val rng = RngService().apply { if (seedLikeBoot) seedLikeBoot() }
        @Suppress("UNCHECKED_CAST")
        return Fe8Boot(
            RomView.ofRom(romBytes()),
            source as () -> Int,
            rng,
            saveStorage = storage,
            realTitleMenu = true,
        )
    }

    private fun saveMenu(boot: Fe8Boot): Proc? =
        boot.engine.procs.firstOrNull { it.script?.name == "ProcScr_SaveMenu" }

    private fun diffProc(boot: Fe8Boot): Proc? =
        boot.engine.procs.firstOrNull { it.script?.name == "ProcScr_NewGameDifficultySelect" }

    private fun liveNames(boot: Fe8Boot): List<String> =
        boot.engine.procs.mapNotNull { it.script?.name }

    private fun hasProc(boot: Fe8Boot, name: String): Boolean =
        boot.engine.procs.any { it.script?.name == name }

    private fun playerPhaseProc(boot: Fe8Boot): Proc? =
        boot.engine.find(boot.playerPhaseScript)

    private fun menuProc(boot: Fe8Boot): Proc? =
        boot.engine.procs.firstOrNull { it.script?.name == "sProc_Menu" }

    private fun activeMenuItemCount(boot: Fe8Boot): Int =
        menuProc(boot)?.let { (it.state as Menu.MenuProc).itemCount } ?: -1

    private fun unitByte(boot: Fe8Boot, id: Int, off: Int): Int =
        boot.units.bytes[boot.units.unitOffset(id) + off].toInt() and 0xFF

    private fun cursor(boot: Fe8Boot): Pair<Int, Int> =
        boot.loop.bmSt.playerCursorX to boot.loop.bmSt.playerCursorY

    private fun tutorialQueue(boot: Fe8Boot): Pair<Int, Int> =
        boot.control.playSt.tutorialExecType to boot.control.playSt.tutorialCounter

    private fun isMainIdle(boot: Fe8Boot): Boolean {
        val pp = playerPhaseProc(boot) ?: return false
        return pp.scrCur == PP_MAIN_IDLE && pp.idleCb != null &&
            !boot.eventEngine.eventEngineExists()
    }

    private fun isRangeIdle(boot: Fe8Boot): Boolean {
        val pp = playerPhaseProc(boot) ?: return false
        return pp.scrCur > PP_MAIN_IDLE && pp.idleCb != null &&
            hasProc(boot, "sProcScr_MoveLimitView") &&
            menuProc(boot) == null &&
            !hasProc(boot, "gProcScr_TargetSelection")
    }

    private fun pressKey(boot: Fe8Boot, feeder: KeyFeeder, key: Any) {
        feeder.current = key
        boot.frame()
        feeder.current = ZERO_KEY
    }

    private fun stepWithOptionalA(boot: Fe8Boot, feeder: KeyFeeder, frameIndex: Int) {
        val wantA = frameIndex % 10 == 0 && (
            hasProc(boot, "gProcScr_TalkWaitForInput") ||
                hasProc(boot, "gProcScr_ChapterIntro") ||
                hasProc(boot, "ProcScr_WorldMapMain") ||
                hasProc(boot, "gProcScr_Talk") ||
                hasProc(boot, "gProcScr_BoxDialogue")
            )
        feeder.current = if (wantA) BOXED_A else ZERO_KEY
        boot.frame()
    }

    private fun drainEventsAndDialogues(
        boot: Fe8Boot,
        feeder: KeyFeeder,
        limit: Int = 5000,
        stopWhen: () -> Boolean,
    ) {
        var guard = 0
        while (!stopWhen() && guard++ < limit) {
            stepWithOptionalA(boot, feeder, guard)
        }
        feeder.current = ZERO_KEY
        assertTrue(stopWhen(), "condition not met within $limit frames: ${liveNames(boot)}")
    }

    private fun moveCursorTo(boot: Fe8Boot, feeder: KeyFeeder, targetX: Int, targetY: Int) {
        var guard = 0
        while (
            (cursor(boot) != (targetX to targetY) ||
                ((boot.loop.bmSt.playerCursorDisplayX or
                    boot.loop.bmSt.playerCursorDisplayY) and 0xF) != 0) &&
            guard++ < 200
        ) {
            val (cx, cy) = cursor(boot)
            val key = when {
                cx < targetX -> BOXED_RIGHT
                cx > targetX -> BOXED_LEFT
                cy < targetY -> BOXED_DOWN
                cy > targetY -> BOXED_UP
                else -> ZERO_KEY
            }
            pressKey(boot, feeder, key)
            repeat(5) { boot.frame() }
        }
        assertEquals(targetX to targetY, cursor(boot), "cursor moved to ($targetX, $targetY)")
    }

    private fun waitForTitleSaveMenu(boot: Fe8Boot, feeder: KeyFeeder): Proc {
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
            feeder.current = if (menu == null && guard % 8 in 2..3) BOXED_A else ZERO_KEY
            boot.frame()
        }
        error("ProcScr_SaveMenu did not settle within 2500 frames: ${liveNames(boot)}")
    }

    private fun selectMainOption(
        boot: Fe8Boot,
        feeder: KeyFeeder,
        menu: Proc,
        optionBit: Int,
    ) {
        val ms = menu.state as SaveMenuState
        var guard = 0
        while (SaveMenuChoice.saveMenuGetBitfile(ms.mainOptions, ms.mainSelect) != optionBit &&
            guard++ < 10
        ) {
            pressKey(boot, feeder, BOXED_DOWN)
            repeat(6) { boot.frame() }
        }
        assertEquals(
            optionBit,
            SaveMenuChoice.saveMenuGetBitfile(ms.mainOptions, ms.mainSelect),
            "focused main menu option 0x${optionBit.toString(16)}",
        )
    }

    private fun waitForSlotSelect(boot: Fe8Boot, menu: Proc, ms: SaveMenuState) {
        var guard = 0
        while (guard++ < 120 &&
            !(ms.jumpLabel == SaveMenuNewGame.PL_SAVE_SLOT_SEL && menu.idleCb != null &&
                !hasProc(boot, "ProcScr_BmFadeIN"))
        ) {
            boot.frame()
        }
        assertEquals(SaveMenuNewGame.PL_SAVE_SLOT_SEL, ms.jumpLabel, "entered slot select")
    }

    private fun confirmOverwritePrompt(boot: Fe8Boot, feeder: KeyFeeder, ms: SaveMenuState) {
        var guard = 0
        while (guard++ < 60 && ms.cursorConfig != 2) {
            boot.frame()
        }
        assertEquals(2, ms.cursorConfig, "confirm box opened on Cancel")
        repeat(6) { boot.frame() }
        pressKey(boot, feeder, BOXED_LEFT)
        repeat(6) { boot.frame() }
        assertEquals(1, ms.cursorConfig, "LEFT focused Yes")
        pressKey(boot, feeder, BOXED_A)
    }

    private fun startNewGameToTurn1Idle(
        boot: Fe8Boot,
        feeder: KeyFeeder,
        difficulty: Int,
        expectedSlot: Int,
        expectSuspendOverwrite: Boolean,
    ) {
        val menu = waitForTitleSaveMenu(boot, feeder)
        val ms = menu.state as SaveMenuState
        selectMainOption(boot, feeder, menu, PostSaveMenu.MAIN_MENU_OPTION_NEW_GAME)

        pressKey(boot, feeder, BOXED_A)
        var guard = 0
        while (guard++ < 120) {
            val d = diffProc(boot)
            if (d != null && d.scrCur == DIFF_LABEL_LOOP_CUR &&
                !hasProc(boot, "ProcScr_BmFadeIN")
            ) {
                break
            }
            boot.frame()
        }
        val diff = checkNotNull(diffProc(boot)) { "DifficultySelect did not start" }
        val diffState = diff.state as DifficultyMenuState
        repeat(difficulty) {
            pressKey(boot, feeder, BOXED_DOWN)
            repeat(8) { boot.frame() }
        }
        assertEquals(difficulty, diffState.currentSelection, "difficulty $difficulty selected")
        pressKey(boot, feeder, BOXED_A)

        waitForSlotSelect(boot, menu, ms)
        assertEquals(difficulty, ms.difficulty, "menu recorded difficulty $difficulty")
        assertEquals(expectedSlot, ms.susSlot, "selected slot $expectedSlot")
        pressKey(boot, feeder, BOXED_A)
        if (expectSuspendOverwrite) {
            confirmOverwritePrompt(boot, feeder, ms)
        }

        var sawOpeningBox = false
        guard = 0
        while (guard++ < 20000) {
            if (hasProc(boot, "gProcScr_BoxDialogue")) sawOpeningBox = true
            if (isMainIdle(boot)) {
                feeder.current = ZERO_KEY
                break
            }
            feeder.current = if (guard % 8 == 0) BOXED_A else ZERO_KEY
            boot.frame()
        }
        assertTrue(isMainIdle(boot), "Prologue Turn 1 idle reached")
        val wantController = if (difficulty == 0) 0 else 1
        assertEquals(difficulty == 0, sawOpeningBox, "ExecTut BoxDialogue matches Easy=$difficulty")
        assertPrologueTurn1PlaySt(boot, wantController)
    }

    private fun assertPrologueTurn1PlaySt(boot: Fe8Boot, expectedController: Int) {
        val ps = boot.control.playSt
        assertEquals(0, ps.chapterIndex, "Prologue chapterIndex 0")
        assertEquals(1, ps.chapterTurnNumber, "Prologue turn 1")
        assertEquals(
            expectedController,
            ps.controller,
            "Prologue controller == $expectedController",
        )
        assertEquals(0, ps.chapterStateBits and PLAY_FLAG_HARD, "non-Hard")
        assertEquals(0, ps.chapterStateBits and PLAY_FLAG_TUTORIAL, "PLAY_FLAG_TUTORIAL bit clear")
        assertEquals(1, ps.chapterModeIndex, "CHAPTER_MODE_COMMON")
        if (expectedController == 0) {
            assertEquals(2 to 1, tutorialQueue(boot), "Easy Tutorial0 queued at Turn 1 idle")
        } else {
            assertEquals(0 to 0, tutorialQueue(boot), "Normal tutorial queue empty at Turn 1 idle")
        }
    }

    private fun playEasyPrologueTurns1To3ToPostSave(boot: Fe8Boot, feeder: KeyFeeder) {
        // Turn 1: Eirika (9, 5) -> Tutorial0 -> off-tile A at (10, 5) -> Tutorial1 snaps to (4, 5)
        // -> Wait-only menu -> Rapier popup -> EP1 ONeillSpawn -> Turn 2 idle.
        assertEquals(9 to 5, cursor(boot), "Easy Turn 1 cursor on Eirika (9, 5)")
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            isRangeIdle(boot) && !boot.eventEngine.eventEngineExists()
        }
        assertEquals(3 to 2, tutorialQueue(boot), "Tutorial1 queued")

        moveCursorTo(boot, feeder, 10, 5)
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            isRangeIdle(boot) && !boot.eventEngine.eventEngineExists()
        }
        assertEquals(4 to 5, cursor(boot), "Tutorial1 snapped to (4, 5)")

        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            menuProc(boot) != null && !boot.eventEngine.eventEngineExists()
        }
        assertEquals(1, activeMenuItemCount(boot), "Turn 1 Wait-only menu")

        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder, limit = 10000) {
            val ps = boot.control.playSt
            ps.chapterTurnNumber == 2 && ps.faction == 0 && isMainIdle(boot)
        }
        assertEquals(2 to 5, tutorialQueue(boot), "Tutorial4 queued at Turn 2")

        // Turn 2: Eirika -> Tutorial4 -> (4, 5) -> Attack-only -> Rapier -> Tutorial7 -> Soldier
        // kill -> Seth scripted kill -> EP2 -> Turn 3 O'Neill vs Seth -> Turn 3 idle.
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            isRangeIdle(boot) && !boot.eventEngine.eventEngineExists()
        }
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            menuProc(boot) != null && !boot.eventEngine.eventEngineExists()
        }
        assertEquals(1, activeMenuItemCount(boot), "Turn 2 Attack-only menu")

        pressKey(boot, feeder, BOXED_A)
        repeat(6) { boot.frame() }
        pressKey(boot, feeder, BOXED_A)
        var sawForecast2 = false
        drainEventsAndDialogues(boot, feeder, limit = 3000) {
            if (hasProc(boot, "gProcScr_BKSEL") && boot.eventEngine.eventEngineExists()) {
                sawForecast2 = true
            }
            sawForecast2 && hasProc(boot, "gProcScr_TargetSelection") &&
                !boot.eventEngine.eventEngineExists()
        }

        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder, limit = 12000) {
            val ps = boot.control.playSt
            ps.chapterTurnNumber == 3 && ps.faction == 0 && isMainIdle(boot)
        }
        assertEquals(11, boot.units.currentHp(SETH_ID), "O'Neill vs Seth left Seth at 11 HP")
        assertEquals(2 to 11, tutorialQueue(boot), "TutorialA queued at Turn 3")

        // Turn 3: Eirika -> (8, 6) -> Attack-only -> Rapier -> TutorialD -> scripted crit on
        // O'Neill -> TutorialE (0xE7) -> EndingScene -> gProcScr_SaveMenuPostChapter.
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            isRangeIdle(boot) && !boot.eventEngine.eventEngineExists()
        }
        moveCursorTo(boot, feeder, 8, 6)
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            menuProc(boot) != null && !boot.eventEngine.eventEngineExists()
        }
        pressKey(boot, feeder, BOXED_A)
        repeat(6) { boot.frame() }
        pressKey(boot, feeder, BOXED_A)
        var sawForecast3 = false
        drainEventsAndDialogues(boot, feeder, limit = 4000) {
            if (hasProc(boot, "gProcScr_BKSEL") && boot.eventEngine.eventEngineExists()) {
                sawForecast3 = true
            }
            sawForecast3 && hasProc(boot, "gProcScr_TargetSelection") &&
                !boot.eventEngine.eventEngineExists()
        }

        pressKey(boot, feeder, BOXED_A)
        val gc = boot.engine.find(boot.control.script)!!
        drainEventsAndDialogues(boot, feeder, limit = 12000) {
            gc.child?.script?.name == SAVE_MENU_POST
        }
        assertFalse(boot.units.isValid(BOSS_ID), "Easy O'Neill defeated")
        assertTrue(boot.flags.checkFlag(0xE7), "TutorialE permanent flag 0xE7 set")
        assertEquals(0 to 0, tutorialQueue(boot), "tutorial queue cleared after TutorialE")
    }

    private fun findAdjacentReachableTile(
        boot: Fe8Boot,
        targetX: Int,
        targetY: Int,
    ): Pair<Int, Int> {
        val map = boot.battleBmMap
        val candidates = listOf(
            targetX - 1 to targetY,
            targetX + 1 to targetY,
            targetX to targetY - 1,
            targetX to targetY + 1,
        )
        return candidates.first { (x, y) ->
            x in 0 until map.sizeX && y in 0 until map.sizeY &&
                map.movement[y, x] < 0xFF && map.unit[y, x] == 0
        }
    }

    private fun playNormalPrologueTurns1To3ToPostSave(boot: Fe8Boot, feeder: KeyFeeder) {
        // Turn 1: Move Seth to (6, 5) and wait; Eirika waits in place. EP1 clears both Fighters
        // and triggers OneEnemyLeft.
        moveCursorTo(boot, feeder, boot.units.xPos(SETH_ID), boot.units.yPos(SETH_ID))
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            isRangeIdle(boot) && !boot.eventEngine.eventEngineExists()
        }
        moveCursorTo(boot, feeder, 6, 5)
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            menuProc(boot) != null && !boot.eventEngine.eventEngineExists()
        }
        moveMenuToWaitAndConfirm(boot, feeder)
        drainEventsAndDialogues(boot, feeder) { isMainIdle(boot) }

        moveCursorTo(boot, feeder, boot.units.xPos(EIRIKA_ID), boot.units.yPos(EIRIKA_ID))
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            isRangeIdle(boot) && !boot.eventEngine.eventEngineExists()
        }
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            menuProc(boot) != null && !boot.eventEngine.eventEngineExists()
        }
        moveMenuToWaitAndConfirm(boot, feeder)

        var sawOneEnemyLeft = false
        drainEventsAndDialogues(boot, feeder, limit = 12000) {
            val ev = boot.eventEngine.findStd()?.state as? EventEngineProc
            if (ev?.pEventStart == EVENT_ONE_ENEMY_LEFT) sawOneEnemyLeft = true
            val ps = boot.control.playSt
            ps.chapterTurnNumber == 2 && ps.faction == 0 && isMainIdle(boot)
        }
        assertTrue(sawOneEnemyLeft, "Normal Turn 1 EP ran EventScr_Prologue_OneEnemyLeft")

        // Turn 2: Eirika waits in place (Seth already positioned); auto-end advances to EP2 where
        // ONeillAttack runs and O'Neill moves to (9, 6), reaching Turn 3 idle.
        moveCursorTo(boot, feeder, boot.units.xPos(EIRIKA_ID), boot.units.yPos(EIRIKA_ID))
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            isRangeIdle(boot) && !boot.eventEngine.eventEngineExists()
        }
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            menuProc(boot) != null && !boot.eventEngine.eventEngineExists()
        }
        moveMenuToWaitAndConfirm(boot, feeder)
        drainEventsAndDialogues(boot, feeder) { isMainIdle(boot) }

        moveCursorTo(boot, feeder, boot.units.xPos(SETH_ID), boot.units.yPos(SETH_ID))
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            isRangeIdle(boot) && !boot.eventEngine.eventEngineExists()
        }
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            menuProc(boot) != null && !boot.eventEngine.eventEngineExists()
        }
        moveMenuToWaitAndConfirm(boot, feeder)

        var sawBossEvent = false
        drainEventsAndDialogues(boot, feeder, limit = 12000) {
            val ev = boot.eventEngine.findStd()?.state as? EventEngineProc
            if (ev?.pEventStart == EVENT_ONEILL_ATTACK) sawBossEvent = true
            val ps = boot.control.playSt
            ps.chapterTurnNumber == 3 && ps.faction == 0 && isMainIdle(boot)
        }
        assertTrue(sawBossEvent, "Normal Turn 2 EP ran EventScr_Prologue_ONeillAttack")

        // Turn 3: Seth moves adjacent to O'Neill and defeats him -> EndingScene -> PostChapterSave.
        val bx = boot.units.xPos(BOSS_ID)
        val by = boot.units.yPos(BOSS_ID)
        moveCursorTo(boot, feeder, boot.units.xPos(SETH_ID), boot.units.yPos(SETH_ID))
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            isRangeIdle(boot) && !boot.eventEngine.eventEngineExists()
        }
        val (ax, ay) = findAdjacentReachableTile(boot, bx, by)
        moveCursorTo(boot, feeder, ax, ay)
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            menuProc(boot) != null && !boot.eventEngine.eventEngineExists()
        }
        // Item 0 = Attack -> A -> Weapon 0 (ITEM_SWORD_STEEL / ITEM_LANCE_SILVER) -> A -> Target.
        pressKey(boot, feeder, BOXED_A)
        repeat(6) { boot.frame() }
        assertNotNull(menuProc(boot), "weapon menu open")
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder, limit = 1000) {
            hasProc(boot, "gProcScr_BKSEL") &&
                hasProc(boot, "gProcScr_TargetSelection") &&
                !boot.eventEngine.eventEngineExists()
        }
        repeat(4) { boot.frame() }
        pressKey(boot, feeder, BOXED_A)
        val gc = boot.engine.find(boot.control.script)!!
        drainEventsAndDialogues(boot, feeder, limit = 12000) {
            gc.child?.script?.name == SAVE_MENU_POST
        }
        assertFalse(boot.units.isValid(BOSS_ID), "Normal O'Neill defeated in Turn 3")
    }

    private fun moveMenuToWaitAndConfirm(boot: Fe8Boot, feeder: KeyFeeder) {
        val mp = checkNotNull(menuProc(boot)) { "unit menu not open" }.state as Menu.MenuProc
        val target = mp.itemCount - 1
        while (mp.itemCurrent != target) {
            pressKey(boot, feeder, BOXED_DOWN)
            repeat(3) { boot.frame() }
        }
        pressKey(boot, feeder, BOXED_A)
    }

    private fun waitForPostChapterSaveIdle(boot: Fe8Boot) {
        val gc = boot.engine.find(boot.control.script)!!
        var guard = 0
        while (guard++ < 150) {
            val sm = gc.child?.state as? SaveMenuState
            if (sm != null && sm.jumpLabel == SaveMenuNewGame.PL_SAVE_SLOT_SEL &&
                gc.child?.idleCb != null && !hasProc(boot, "ProcScr_BmFadeIN")
            ) {
                return
            }
            boot.frame()
        }
        error("gProcScr_SaveMenuPostChapter did not settle: ${liveNames(boot)}")
    }

    private fun savePostChapterSlot(
        boot: Fe8Boot,
        feeder: KeyFeeder,
        storage: MemoryStorage,
        expectedSlot: Int,
    ) {
        val gc = boot.engine.find(boot.control.script)!!
        waitForPostChapterSaveIdle(boot)
        val postState = gc.child!!.state as SaveMenuState
        assertEquals(
            expectedSlot,
            postState.susSlot,
            "post-chapter defaulted to slot $expectedSlot",
        )

        val flushesBefore = storage.flushes
        pressKey(boot, feeder, BOXED_A)
        repeat(10) { boot.frame() }
        if (postState.cursorConfig == 2) {
            pressKey(boot, feeder, BOXED_LEFT)
            repeat(6) { boot.frame() }
        }
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder, limit = 1000) {
            gc.child?.script?.name != SAVE_MENU_POST
        }
        assertEquals(flushesBefore + 1, storage.flushes, "post-chapter save flushed once")
        assertTrue(boot.saveLib.isSaveValid(expectedSlot), "slot $expectedSlot valid after save")
        assertEquals(
            expectedSlot,
            boot.saveLib.readLastGameSaveId(),
            "last game save id == $expectedSlot",
        )
        assertFalse(boot.saveLib.isValidSuspendSave(3), "suspend save invalidated on chapter save")
    }

    private fun advanceToChapter1Turn1Idle(
        boot: Fe8Boot,
        feeder: KeyFeeder,
        stubs: Map<Int, Int>,
        expectedController: Int,
        expectedTutorialQueue: Pair<Int, Int>,
        expectedEirikaLevel: Int,
        expectedEirikaExp: Int,
        expectedEirikaMaxHp: Int,
        tag: String,
    ) {
        var sawChapterIntro = false
        drainEventsAndDialogues(boot, feeder, limit = 20000) {
            if (hasProc(boot, "gProcScr_ChapterIntro")) sawChapterIntro = true
            val ps = boot.control.playSt
            ps.chapterIndex == 1 && ps.chapterTurnNumber == 1 && ps.faction == 0 &&
                isMainIdle(boot)
        }
        assertTrue(sawChapterIntro, "$tag ran gProcScr_ChapterIntro")
        assertEquals(emptyMap<Int, Int>(), stubs, "$tag ran zero event stubs")
        assertChapter1IdleState(
            boot, expectedController, expectedTutorialQueue,
            expectedEirikaLevel, expectedEirikaExp, expectedEirikaMaxHp, tag,
        )
    }

    private fun assertChapter1IdleState(
        boot: Fe8Boot,
        expectedController: Int,
        expectedTutorialQueue: Pair<Int, Int>,
        expectedEirikaLevel: Int,
        expectedEirikaExp: Int,
        expectedEirikaMaxHp: Int,
        tag: String,
    ) {
        val ps = boot.control.playSt
        assertEquals(1, ps.chapterIndex, "$tag Ch1 chapterIndex == 1")
        assertEquals(1, ps.chapterTurnNumber, "$tag Ch1 turn == 1")
        assertEquals(0, ps.faction, "$tag Ch1 player faction")
        assertEquals(
            expectedController,
            ps.controller,
            "$tag Ch1 controller == $expectedController",
        )
        assertEquals(0, ps.chapterStateBits and PLAY_FLAG_HARD, "$tag Ch1 non-Hard")
        assertEquals(
            0,
            ps.chapterStateBits and PLAY_FLAG_TUTORIAL,
            "$tag Ch1 PLAY_FLAG_TUTORIAL bit clear",
        )
        assertEquals(1, ps.chapterModeIndex, "$tag Ch1 CHAPTER_MODE_COMMON")
        assertEquals(0, ps.partyGoldAmount, "$tag Ch1 gold == 0")
        assertEquals(expectedTutorialQueue, tutorialQueue(boot), "$tag Ch1 tutorialQueue")

        assertTrue(boot.flags.checkFlag(0xE7), "$tag EndingScene flag 0xE7 set")
        assertFalse(boot.flags.checkFlag(0x84), "$tag EVFLAG_HIDE_BLINKING_ICON cleared")

        assertTrue(boot.units.isValid(SETH_ID), "$tag Seth valid")
        assertEquals(30, boot.units.currentHp(SETH_ID), "$tag Seth healed to 30 HP")
        assertTrue(boot.units.isValid(EIRIKA_ID), "$tag Eirika valid")
        assertEquals(expectedEirikaLevel, unitByte(boot, EIRIKA_ID, 0x08), "$tag Eirika level")
        assertEquals(expectedEirikaExp, unitByte(boot, EIRIKA_ID, 0x09), "$tag Eirika exp")
        assertEquals(expectedEirikaMaxHp, unitByte(boot, EIRIKA_ID, 0x12), "$tag Eirika maxHP")
        assertEquals(expectedEirikaMaxHp, boot.units.currentHp(EIRIKA_ID), "$tag Eirika curHP")
        assertTrue(boot.units.countRedUnits() > 0, "$tag Ch1 red units spawned")

        boot.render()
        assertTrue(
            boot.screen.pixels.any { (it and 0xFFFFFF) != 0 },
            "$tag Ch1 rendered screen non-blank",
        )
    }

    private fun rebootAndRestartChapterToTurn1(
        storage: MemoryStorage,
        expectedSlot: Int,
        expectedController: Int,
        expectedTutorialQueue: Pair<Int, Int>,
        expectedEirikaLevel: Int,
        expectedEirikaExp: Int,
        expectedEirikaMaxHp: Int,
        coexistingSlotCheck: Int? = null,
        tag: String,
    ) {
        val feeder = KeyFeeder()
        val reloaded = bootRealTitle(storage, feeder)
        val stubs = TreeMap<Int, Int>()
        reloaded.onEventStub = { code -> stubs.merge(code, 1, Int::plus) }
        val menu = waitForTitleSaveMenu(reloaded, feeder)
        val ms = menu.state as SaveMenuState

        assertTrue(reloaded.saveLib.isSaveValid(expectedSlot), "$tag slot $expectedSlot valid")
        assertTrue(reloaded.saveLib.isValidSuspendSave(3), "$tag auto-suspend valid on reboot")
        assertEquals(expectedSlot, ms.susSlotCur, "$tag suspend points to slot $expectedSlot")
        assertEquals(
            PostSaveMenu.MAIN_MENU_OPTION_RESUME,
            ms.mainSelBitfile,
            "$tag Resume Chapter is default option",
        )
        if (coexistingSlotCheck != null) {
            assertTrue(
                reloaded.saveLib.isSaveValid(coexistingSlotCheck),
                "$tag coexisting slot $coexistingSlotCheck valid",
            )
            assertTrue(
                ms.slots.chapterIdx[coexistingSlotCheck] != 0xFF,
                "$tag coexisting slot $coexistingSlotCheck metadata loaded",
            )
            val otherPs = PlaySt().also {
                reloaded.saveLib.readGameSavePlaySt(coexistingSlotCheck, it)
            }
            assertEquals(1, otherPs.chapterIndex, "$tag coexisting slot Ch1 chapterIndex")
            assertEquals(
                if (expectedController == 0) 1 else 0,
                otherPs.controller,
                "$tag coexisting slot kept distinct controller",
            )
        }

        selectMainOption(reloaded, feeder, menu, PostSaveMenu.MAIN_MENU_OPTION_RESTART)
        pressKey(reloaded, feeder, BOXED_A)
        waitForSlotSelect(reloaded, menu, ms)
        assertEquals(expectedSlot, ms.susSlot, "$tag Restart defaulted to slot $expectedSlot")

        pressKey(reloaded, feeder, BOXED_A)
        confirmOverwritePrompt(reloaded, feeder, ms)

        val gc = reloaded.engine.find(reloaded.control.script)!!
        var guard = 0
        while (guard++ < 180 && (gc.state as GameControl.State).nextAction != expectedSlot + 1) {
            reloaded.frame()
        }
        assertEquals(
            expectedSlot + 1,
            (gc.state as GameControl.State).nextAction,
            "$tag ReadGameSave($expectedSlot) triggered",
        )
        assertFalse(
            reloaded.saveLib.isValidSuspendSave(3),
            "$tag suspend invalidated after Restart Chapter confirm",
        )

        advanceToChapter1Turn1Idle(
            reloaded, feeder, stubs, expectedController, expectedTutorialQueue,
            expectedEirikaLevel, expectedEirikaExp, expectedEirikaMaxHp, "$tag reload",
        )
    }

    @Test
    fun `easy new game tutorial and normal new game coexist into chapter 1 with restart reload`() {
        assumeTrue(available(), "reference data / ROM / nm file")
        val easyRun = ref.run(RUN_EASY)
        val easyFlagsWatch = easyRun.watch("flags")
        val easyPlayStWatch = easyRun.watch("gplayst")
        val easyBlueWatch = easyRun.watch("blue")

        val storage = MemoryStorage()

        // 1. Easy New Game (slot 0) -> Prologue tutorial Turns 1..3 -> post-chapter save ->
        //    Chapter 1 Turn 1 -> reboot Restart Chapter reload to Chapter 1 Turn 1.
        run {
            val feeder = KeyFeeder()
            val boot = bootRealTitle(storage, feeder)
            val stubs = TreeMap<Int, Int>()
            boot.onEventStub = { code -> stubs.merge(code, 1, Int::plus) }

            startNewGameToTurn1Idle(
                boot, feeder, difficulty = 0, expectedSlot = 0, expectSuspendOverwrite = false,
            )
            playEasyPrologueTurns1To3ToPostSave(boot, feeder)

            val refFlags = easyFlagsWatch.step(EASY_END_STEP)
            val gotFlags = ByteArray(refFlags.size).also { boot.flags.copyOut(it) }
            assertArrayEquals(
                refFlags.copyOfRange(0, Fe8EventFlags.PERMANENT_SAVE_BYTES),
                gotFlags.copyOfRange(0, Fe8EventFlags.PERMANENT_SAVE_BYTES),
                "Easy permanent flags at Prologue end match f30374",
            )
            for (off in listOf(0x08, 0x09, 0x12, 0x14, 0x15, 0x16, 0x17, 0x18, 0x19)) {
                assertEquals(
                    easyBlueWatch.u8(EASY_END_STEP, 0x48 + off),
                    unitByte(boot, EIRIKA_ID, off),
                    "Easy Eirika+0x${off.toString(16)} matches f30374",
                )
            }

            savePostChapterSlot(boot, feeder, storage, expectedSlot = 0)
            assertArrayEquals(
                easyRun.sram("s30900").copyOfRange(0, Fe8SramLayout.HEADER_SIZE),
                storage.bytes.copyOfRange(0, Fe8SramLayout.HEADER_SIZE),
                "Easy post-chapter SRAM header matches s30900",
            )

            val refCh1Ps = PlaySt().also { it.decode(easyPlayStWatch.step(EASY_CH1_STEP), 0) }
            advanceToChapter1Turn1Idle(
                boot, feeder, stubs,
                expectedController = refCh1Ps.controller,
                expectedTutorialQueue = 2 to 10,
                expectedEirikaLevel = 2,
                expectedEirikaExp = 22,
                expectedEirikaMaxHp = 17,
                tag = "Easy",
            )
        }

        rebootAndRestartChapterToTurn1(
            storage = storage,
            expectedSlot = 0,
            expectedController = 0,
            expectedTutorialQueue = 2 to 10,
            expectedEirikaLevel = 2,
            expectedEirikaExp = 22,
            expectedEirikaMaxHp = 17,
            tag = "Easy",
        )

        // 2. Normal New Game (slot 1) on the same MemoryStorage -> overwrite Easy Ch1 auto-suspend
        //    while preserving Easy slot 0 -> Normal Prologue Turns 1..3 -> post-chapter save on
        //    slot 1 -> Ch1 Turn 1 -> reboot Restart Chapter reload verifying coexisting slots.
        run {
            val feeder = KeyFeeder()
            val boot = bootRealTitle(storage, feeder)
            val stubs = TreeMap<Int, Int>()
            boot.onEventStub = { code -> stubs.merge(code, 1, Int::plus) }

            startNewGameToTurn1Idle(
                boot, feeder, difficulty = 1, expectedSlot = 1, expectSuspendOverwrite = true,
            )
            assertTrue(boot.saveLib.isSaveValid(0), "Easy slot 0 preserved after Normal New Game")
            assertTrue(boot.saveLib.isValidSuspendSave(3), "Normal Prologue Turn 1 auto-suspended")
            val susPs = PlaySt().also { boot.saveLib.readSuspendSavePlaySt(3, it) }
            assertEquals(0, susPs.chapterIndex, "suspend replaced with Prologue")
            assertEquals(1, susPs.controller, "suspend belongs to Normal (controller == 1)")
            assertEquals(1, susPs.gameSaveSlot, "suspend belongs to slot 1")

            playNormalPrologueTurns1To3ToPostSave(boot, feeder)
            savePostChapterSlot(boot, feeder, storage, expectedSlot = 1)
            assertTrue(boot.saveLib.isSaveValid(0), "Easy slot 0 preserved after Normal Ch1 save")

            advanceToChapter1Turn1Idle(
                boot, feeder, stubs,
                expectedController = 1,
                expectedTutorialQueue = 0 to 0,
                expectedEirikaLevel = 1,
                expectedEirikaExp = 0,
                expectedEirikaMaxHp = 16,
                tag = "Normal",
            )
        }

        rebootAndRestartChapterToTurn1(
            storage = storage,
            expectedSlot = 1,
            expectedController = 1,
            expectedTutorialQueue = 0 to 0,
            expectedEirikaLevel = 1,
            expectedEirikaExp = 0,
            expectedEirikaMaxHp = 16,
            coexistingSlotCheck = 0,
            tag = "Normal",
        )
    }

    @Test
    fun `normal resume regression reaches chapter 1 turn 1 matching capture and reloads`() {
        assumeTrue(available(), "reference data / ROM / nm file")
        val names = ProcArrayDump.romNames()
        val run = ref.run(RUN_NORMAL_END)
        val procs = run.watch("procs")
        val flagsWatch = run.watch("flags")
        val playStWatch = run.watch("gplayst")
        val storage = MemoryStorage(ref.run(RUN_NORMAL_RESUME).sram("s01001"))
        val feeder = KeyFeeder()
        val boot = bootRealTitle(storage, feeder, seedLikeBoot = false)
        val stubs = TreeMap<Int, Int>()
        boot.onEventStub = { code -> stubs.merge(code, 1, Int::plus) }

        val menu = waitForTitleSaveMenu(boot, feeder)
        val ms = menu.state as SaveMenuState
        assertEquals(PostSaveMenu.MAIN_MENU_OPTION_RESUME, ms.mainSelBitfile, "Resume is default")
        pressKey(boot, feeder, BOXED_A)
        waitForSlotSelect(boot, menu, ms)
        pressKey(boot, feeder, BOXED_A)
        var guard = 0
        while (guard++ < 400 && !isMainIdle(boot)) {
            boot.frame()
        }
        assertPrologueTurn1PlaySt(boot, expectedController = 1)

        val idleFrame = (1100 until 1525).first {
            ProcArrayDump.ofWatch(procs, it, names)
                .find("gProcScr_PlayerPhase")?.scrCur == PP_MAIN_IDLE
        }
        val inputs = Array<Any>(run.inputs.size) { run.inputs[it] }
        val gc = boot.engine.find(boot.control.script)!!
        var replayStep = 0
        while (replayStep < 9500 && gc.child?.script?.name != SAVE_MENU_POST) {
            val capStep = idleFrame + replayStep++
            feeder.current = if (capStep < inputs.size) inputs[capStep] else ZERO_KEY
            boot.frame()
        }
        assertEquals(SAVE_MENU_POST, gc.child?.script?.name, "reached SaveMenuPostChapter")

        savePostChapterSlot(boot, feeder, storage, expectedSlot = 0)
        advanceToChapter1Turn1Idle(
            boot, feeder, stubs,
            expectedController = 1,
            expectedTutorialQueue = 0 to 0,
            expectedEirikaLevel = 1,
            expectedEirikaExp = 65,
            expectedEirikaMaxHp = 16,
            tag = "NormalResume",
        )
        val wantFlags = flagsWatch.step(NORMAL_CH1_STEP)
        val gotFlags = ByteArray(wantFlags.size).also { boot.flags.copyOut(it) }
        assertArrayEquals(wantFlags, gotFlags, "NormalResume Ch1 flags match f25510")
        val refPs = PlaySt().also { it.decode(playStWatch.step(NORMAL_CH1_STEP), 0) }
        assertEquals(refPs.chapterStateBits, boot.control.playSt.chapterStateBits)
        assertEquals(refPs.controller, boot.control.playSt.controller)
        assertEquals(refPs.partyGoldAmount, boot.control.playSt.partyGoldAmount)

        rebootAndRestartChapterToTurn1(
            storage = storage,
            expectedSlot = 0,
            expectedController = 1,
            expectedTutorialQueue = 0 to 0,
            expectedEirikaLevel = 1,
            expectedEirikaExp = 65,
            expectedEirikaMaxHp = 16,
            tag = "NormalResume",
        )
    }

    @Test
    @Tag("serial")
    fun `steady idle allocates 0 B in easy post-chapter save and both modes chapter 1`() {
        assumeTrue(AllocationMeter.supported && available(), "allocation meter / reference data")

        assertZeroAllocWindow("Easy SaveMenuPostChapter idle") { measureEasyPostSaveIdle() }
        assertZeroAllocWindow("Easy Chapter 1 Turn 1 idle") { measureChapter1Idle(difficulty = 0) }
        assertZeroAllocWindow("Normal Chapter 1 Turn 1 idle") {
            measureChapter1Idle(difficulty = 1)
        }
    }

    private fun assertZeroAllocWindow(label: String, measurePass: () -> LongArray) {
        val pass1 = measurePass()
        val pass2 = measurePass()
        val worst = pass1.indices.maxOf { minOf(pass1[it], pass2[it]) }
        assertEquals(0L, worst, "$label worst min-pass alloc = $worst B")
    }

    private fun measureEasyPostSaveIdle(): LongArray {
        val storage = MemoryStorage()
        val feeder = KeyFeeder()
        val boot = bootRealTitle(storage, feeder)
        boot.gpuFrame
        startNewGameToTurn1Idle(
            boot, feeder, difficulty = 0, expectedSlot = 0, expectSuspendOverwrite = false,
        )
        playEasyPrologueTurns1To3ToPostSave(boot, feeder)
        waitForPostChapterSaveIdle(boot)
        feeder.current = ZERO_KEY
        repeat(60) {
            boot.frame()
            boot.pack()
        }
        return sampleAllocWindow(boot)
    }

    private fun measureChapter1Idle(difficulty: Int): LongArray {
        val storage = MemoryStorage()
        val feeder = KeyFeeder()
        val boot = bootRealTitle(storage, feeder)
        boot.gpuFrame
        startNewGameToTurn1Idle(
            boot, feeder, difficulty = difficulty, expectedSlot = 0, expectSuspendOverwrite = false,
        )
        if (difficulty == 0) {
            playEasyPrologueTurns1To3ToPostSave(boot, feeder)
        } else {
            playNormalPrologueTurns1To3ToPostSave(boot, feeder)
        }
        savePostChapterSlot(boot, feeder, storage, expectedSlot = 0)
        drainEventsAndDialogues(boot, feeder, limit = 20000) {
            val ps = boot.control.playSt
            ps.chapterIndex == 1 && ps.chapterTurnNumber == 1 && ps.faction == 0 &&
                isMainIdle(boot)
        }
        feeder.current = ZERO_KEY
        repeat(60) {
            boot.frame()
            boot.pack()
        }
        return sampleAllocWindow(boot)
    }

    private fun sampleAllocWindow(boot: Fe8Boot): LongArray {
        val bytes = LongArray(ALLOC_WINDOW)
        for (i in bytes.indices) {
            val before = AllocationMeter.current()
            boot.frame()
            boot.pack()
            bytes[i] = AllocationMeter.current() - before
        }
        return bytes
    }

    private companion object {
        const val RUN_EASY = "ram_trace_newgame_easy"
        const val RUN_NORMAL_RESUME = "ram_trace_prologue_resume"
        const val RUN_NORMAL_END = "ram_trace_prologue_end"
        const val EASY_END_STEP = 30374
        const val EASY_CH1_STEP = 30758
        const val NORMAL_CH1_STEP = 25510
        const val DIFF_LABEL_LOOP_CUR = 10
        const val PP_MAIN_IDLE = 16
        const val SETH_ID = 1
        const val EIRIKA_ID = 2
        const val BOSS_ID = 0x81
        const val EVENT_ONE_ENEMY_LEFT = 0x089EF0D8
        const val EVENT_ONEILL_ATTACK = 0x089EF12C
        const val SAVE_MENU_POST = "gProcScr_SaveMenuPostChapter"
        const val ALLOC_WINDOW = 90
        val ZERO_KEY: Any = 0
        val BOXED_A: Any = 0x01
        val BOXED_RIGHT: Any = 0x10
        val BOXED_LEFT: Any = 0x20
        val BOXED_UP: Any = 0x40
        val BOXED_DOWN: Any = 0x80
    }
}
