package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.GameControl
import fe8.game.RomView
import fe8.game.bm.PLAY_FLAG_HARD
import fe8.game.bm.PlaySt
import fe8.game.flags.Fe8EventFlags
import fe8.game.save.Fe8SramLayout
import fe8.game.savemenu.DifficultyMenuState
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
import java.util.TreeMap
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * `PC-10` WIRE: end-to-end verification of Easy New Game and the Prologue tutorial through
 * [Fe8Boot] (`realTitleMenu = true`, whole ROM, persistent in-memory [SaveStorage]):
 * 1. Easy New Game -> Prologue opening -> Prologue tutorial Turns 1..3 (box dialogues, forced
 *    select/destination/Wait/Attack-only menus, enemy spawn, EP1, `Tutorial7` forecast A-mask,
 *    EP2 + O'Neill vs Seth scripted battle, Turn 3 flashing cursor + Eirika scripted crit kill on
 *    O'Neill) -> `EventScr_Prologue_EndingScene` -> `gProcScr_SaveMenuPostChapter` (save slot 0)
 *    -> Chapter 1 `gProcScr_ChapterIntro` -> Chapter 1 opening event -> Chapter 1 Turn 1 idle
 *    `PlayerPhase`, verified against `ram_trace_newgame_easy` (`PC-cap3`) and a fresh reboot
 *    `Restart Chapter` reload on slot 0.
 * 2. Live forced-control and wrong-unit rejection/recovery (`Turn 1` Seth selection ->
 *    `Event38_ChangeActiveUnit` / `ClearActiveUnit`, `IGNORE_KEYS(R|START|B)` masking,
 *    off-tile destination snap, and Wait-only / Attack-only menu overrides).
 * 3. Two-pass [AllocationMeter] check asserting `0 B/frame` steady-state allocation during Easy
 *    Prologue tutorial idle.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(600)
class EasyTutorialWireTest {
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
            RngService().apply { seedLikeBoot() },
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

    private fun activeMenuItemCount(boot: Fe8Boot): Int {
        val menu = menuProc(boot) ?: return -1
        return (menu.state as Menu.MenuProc).itemCount
    }

    private fun unitByte(boot: Fe8Boot, id: Int, off: Int): Int =
        boot.units.bytes[boot.units.unitOffset(id) + off].toInt() and 0xFF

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

    private fun cursor(boot: Fe8Boot): Pair<Int, Int> =
        boot.loop.bmSt.playerCursorX to boot.loop.bmSt.playerCursorY

    private fun tutorialQueue(boot: Fe8Boot): Pair<Int, Int> =
        boot.control.playSt.tutorialExecType to boot.control.playSt.tutorialCounter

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

    private fun startEasyNewGameToTurn1Idle(boot: Fe8Boot, feeder: KeyFeeder) {
        val menu = waitForTitleSaveMenu(boot, feeder)
        val ms = menu.state as SaveMenuState
        assertEquals(
            PostSaveMenu.MAIN_MENU_OPTION_NEW_GAME,
            ms.mainSelBitfile,
            "Empty SRAM defaults to New Game",
        )
        // A -> difficulty select (default 0 = Easy)
        pressKey(boot, feeder, BOXED_A)
        var guard = 0
        while (guard++ < 120) {
            val d = diffProc(boot)
            if (d != null && d.scrCur == DIFF_LABEL_LOOP_CUR && !hasProc(boot, "ProcScr_BmFadeIN")) {
                break
            }
            boot.frame()
        }
        val diff = checkNotNull(diffProc(boot)) { "DifficultySelect did not start" }
        assertEquals(0, (diff.state as DifficultyMenuState).currentSelection, "Easy selected")
        // A -> confirm Easy -> slot select
        pressKey(boot, feeder, BOXED_A)
        guard = 0
        while (guard++ < 120 &&
            !(ms.jumpLabel == SaveMenuNewGame.PL_SAVE_SLOT_SEL && menu.idleCb != null &&
                !hasProc(boot, "ProcScr_BmFadeIN"))
        ) {
            boot.frame()
        }
        assertEquals(SaveMenuNewGame.PL_SAVE_SLOT_SEL, ms.jumpLabel, "entered slot select")
        assertEquals(0, ms.difficulty, "Easy difficulty 0")
        // A -> write slot 0 and launch Prologue
        pressKey(boot, feeder, BOXED_A)

        // Advance Prologue opening and ExecTut box (pulsing A, never START) until Turn 1
        // PlayerPhase MainIdle (scrCur == 16) is reached with no active event engine.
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
        assertTrue(sawOpeningBox, "ExecTut BoxDialogue ran before Turn 1")
        assertEquals(PP_MAIN_IDLE, playerPhaseProc(boot)?.scrCur, "Turn 1 PlayerPhase idle reached")
        assertEquals(0, boot.control.playSt.chapterIndex, "Prologue chapterIndex 0")
        assertEquals(1, boot.control.playSt.chapterTurnNumber, "Prologue turn 1")
        assertEquals(0, boot.control.playSt.controller, "Easy controller == 0")
        assertEquals(0, boot.control.playSt.chapterStateBits and PLAY_FLAG_HARD, "non-Hard")
        assertEquals(2 to 1, tutorialQueue(boot), "Tutorial0 queued at Turn 1 idle")
        assertEquals(9 to 5, cursor(boot), "cursor reset onto Eirika (9, 5)")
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

    private fun moveCursorTo(boot: Fe8Boot, feeder: KeyFeeder, targetX: Int, targetY: Int) {
        var guard = 0
        while (
            (cursor(boot) != (targetX to targetY) ||
                ((boot.loop.bmSt.playerCursorDisplayX or boot.loop.bmSt.playerCursorDisplayY) and 0xF) != 0) &&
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

    private fun sramCopy(boot: Fe8Boot): ByteArray =
        ByteArray(Fe8SramLayout.SRAM_SIZE).also { boot.sram.copyOut(it) }

    @Test
    fun `easy tutorial prologue through chapter 1 turn 1 and reboot restart`() {
        assumeTrue(available(), "reference data / ROM / nm file")
        val run = ref.run(RUN_EASY)
        val flagsWatch = run.watch("flags")
        val playStWatch = run.watch("gplayst")
        val blueWatch = run.watch("blue")

        val storage = MemoryStorage()
        val feeder = KeyFeeder()
        val boot = bootRealTitle(storage, feeder)
        val stubs = TreeMap<Int, Int>()
        boot.onEventStub = { code -> stubs.merge(code, 1, Int::plus) }

        startEasyNewGameToTurn1Idle(boot, feeder)
        assertTrue(storage.flushes >= 1, "New Game flushed slot 0")
        assertEquals(0, boot.units.countRedUnits(), "no red units spawned yet in Turn 1")

        // Turn 1: Select Eirika (9,5) -> Tutorial0 -> off-tile A at (10,5) -> Tutorial1 hint snaps
        // to (4,5) -> A at (4,5) -> Eirika moves -> Wait-only menu -> Rapier give + durability box
        // -> Turn 1 Enemy Phase (ONeillSpawn + Soldier attack) -> Turn 2 start event.
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            isRangeIdle(boot) && !boot.eventEngine.eventEngineExists()
        }
        assertEquals(3 to 2, tutorialQueue(boot), "Tutorial1 queued after Tutorial0")
        assertTrue(hasProc(boot, "sProcScr_MoveLimitView"), "MoveLimitView open on Eirika")

        // Move right to (10,5) and press off-tile A -> Tutorial1 fail branch snaps to (4,5).
        moveCursorTo(boot, feeder, 10, 5)
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            isRangeIdle(boot) && !boot.eventEngine.eventEngineExists()
        }
        assertEquals(4 to 5, cursor(boot), "Tutorial1 fail branch snapped cursor to (4, 5)")
        assertEquals(3 to 2, tutorialQueue(boot), "Tutorial1 re-queued after hint")

        // Confirm forced destination (4,5) -> Wait-only unit menu -> Wait -> Rapier give -> EP1 ->
        // Turn 2 start event -> Turn 2 PlayerPhase MainIdle.
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            menuProc(boot) != null && !boot.eventEngine.eventEngineExists()
        }
        assertEquals(1, activeMenuItemCount(boot), "Turn 1 menu overridden to Wait-only (1 item)")
        assertEquals(4 to 5, boot.units.xPos(EIRIKA_ID) to boot.units.yPos(EIRIKA_ID))

        pressKey(boot, feeder, BOXED_A)
        var sawGotItem = false
        var sawSpawn = false
        var sawTurn2Start = false
        drainEventsAndDialogues(boot, feeder, limit = 10000) {
            if (hasProc(boot, "ProcScr_GotItem")) sawGotItem = true
            if (boot.units.countRedUnits() == 3) sawSpawn = true
            val ps = boot.control.playSt
            if (ps.chapterTurnNumber == 2 && ps.faction == 0) sawTurn2Start = true
            sawTurn2Start && isMainIdle(boot)
        }
        assertTrue(sawGotItem, "ProcScr_GotItem ran for Rapier")
        assertTrue(sawSpawn, "ONeillSpawn loaded 3 red units")
        assertEquals(2, boot.control.playSt.chapterTurnNumber, "reached Turn 2")
        assertEquals(2 to 5, tutorialQueue(boot), "Tutorial4 queued at Turn 2 idle")
        assertEquals(4 to 5, cursor(boot), "Turn 2 cursor on Eirika (4, 5)")

        // Turn 2: Select Eirika -> Tutorial4 -> A at (4,5) -> Tutorial5 -> Attack-only menu ->
        // Tutorial6 -> A Attack -> A weapon -> TargetSelection + Tutorial7 forecast box (A masked
        // during forecast tutorial) -> A confirm target -> CombatAction kills Soldier 1 ->
        // Tutorial8 -> Tutorial9 Seth scripted kill + OneEnemyLeft -> EP2 -> Turn 3 idle.
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            isRangeIdle(boot) && !boot.eventEngine.eventEngineExists()
        }
        assertEquals(3 to 6, tutorialQueue(boot), "Tutorial5 queued")

        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            menuProc(boot) != null && !boot.eventEngine.eventEngineExists()
        }
        assertEquals(1, activeMenuItemCount(boot), "Turn 2 menu overridden to Attack-only (1 item)")

        // A -> weapon menu -> A -> TargetSelection + BKSEL + Tutorial7 forecast box
        pressKey(boot, feeder, BOXED_A)
        repeat(6) { boot.frame() }
        assertNotNull(menuProc(boot), "weapon list opened")
        pressKey(boot, feeder, BOXED_A)
        var sawForecastBox = false
        var aMaskedDuringForecast = false
        drainEventsAndDialogues(boot, feeder, limit = 3000) {
            if (hasProc(boot, "gProcScr_BKSEL")) {
                if (!sawForecastBox && boot.keys.ignoreMask and 1 != 0) {
                    aMaskedDuringForecast = true
                }
                if (boot.eventEngine.eventEngineExists()) {
                    sawForecastBox = true
                }
            }
            sawForecastBox && hasProc(boot, "gProcScr_TargetSelection") &&
                !boot.eventEngine.eventEngineExists()
        }
        assertTrue(sawForecastBox, "Tutorial7 ran with BKSEL")
        assertTrue(aMaskedDuringForecast, "A masked in ignoreMask during Tutorial7 forecast box")
        assertEquals(1 to 9, tutorialQueue(boot), "Tutorial8 queued after Tutorial7")

        // A -> confirm target -> CombatAction -> Tutorial8 -> Tutorial9 (Seth kills Soldier 2) ->
        // OneEnemyLeft -> EP2 (O'Neill AI no action) -> Turn 3 OneillSethBattle + TutEirikaAttack
        // -> Turn 3 PlayerPhase MainIdle.
        pressKey(boot, feeder, BOXED_A)
        var sawScriptedDeamon = false
        var sawTurn3Cursor = false
        drainEventsAndDialogues(boot, feeder, limit = 12000) {
            if (hasProc(boot, "ProcScr_ScriptBattleDeamon")) sawScriptedDeamon = true
            if (boot.control.playSt.chapterTurnNumber == 3 &&
                hasProc(boot, "ProcScr_EventDisplayCursor")
            ) {
                sawTurn3Cursor = true
            }
            val ps = boot.control.playSt
            ps.chapterTurnNumber == 3 && ps.faction == 0 && isMainIdle(boot)
        }
        assertTrue(sawScriptedDeamon, "ProcScr_ScriptBattleDeamon ran in Turn 2/3")
        assertTrue(sawTurn3Cursor, "Turn 3 flashing cursor on Eirika ran")
        assertEquals(11, boot.units.currentHp(SETH_ID), "O'Neill vs Seth reduced Seth HP to 11")
        assertEquals(9, boot.units.xPos(BOSS_ID), "O'Neill moved to (9, 6)")
        assertEquals(6, boot.units.yPos(BOSS_ID), "O'Neill moved to (9, 6)")
        assertEquals(2 to 11, tutorialQueue(boot), "TutorialA queued at Turn 3 idle")

        // Turn 3: Select Eirika -> TutorialA -> wrong-tile A at (4,5) -> TutorialB hint snaps
        // cursor to (8,6) -> A at (8,6) -> Eirika moves -> Attack-only menu -> weapon ->
        // TutorialD forecast box -> A target -> scripted crit kill on O'Neill -> TutorialE ->
        // EventScr_Prologue_EndingScene -> gProcScr_SaveMenuPostChapter.
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            isRangeIdle(boot) && !boot.eventEngine.eventEngineExists()
        }
        assertEquals(3 to 12, tutorialQueue(boot), "TutorialB queued")

        // Wrong tile (4,5) -> TutorialB hint snaps cursor to (8,6).
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            isRangeIdle(boot) && !boot.eventEngine.eventEngineExists()
        }
        assertEquals(8 to 6, cursor(boot), "TutorialB fail branch snapped cursor to (8, 6)")

        // Destination (8,6) -> Attack-only menu -> weapon -> TargetSelection + TutorialD.
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            menuProc(boot) != null && !boot.eventEngine.eventEngineExists()
        }
        assertEquals(1, activeMenuItemCount(boot), "Turn 3 menu overridden to Attack-only (1 item)")

        pressKey(boot, feeder, BOXED_A)
        repeat(6) { boot.frame() }
        pressKey(boot, feeder, BOXED_A)
        var sawForecastBox3 = false
        drainEventsAndDialogues(boot, feeder, limit = 4000) {
            if (hasProc(boot, "gProcScr_BKSEL") && boot.eventEngine.eventEngineExists()) {
                sawForecastBox3 = true
            }
            sawForecastBox3 && hasProc(boot, "gProcScr_TargetSelection") &&
                !boot.eventEngine.eventEngineExists()
        }
        assertEquals(1 to 15, tutorialQueue(boot), "TutorialE queued after TutorialD")

        // Confirm target -> Eirika scripted crit kill on O'Neill -> TutorialE -> EndingScene ->
        // gProcScr_SaveMenuPostChapter.
        pressKey(boot, feeder, BOXED_A)
        val gc = boot.engine.find(boot.control.script)!!
        var sawFlagE7 = false
        var sawBossDead = false
        drainEventsAndDialogues(boot, feeder, limit = 12000) {
            if (!boot.units.isValid(BOSS_ID)) sawBossDead = true
            if (boot.flags.checkFlag(0xE7)) sawFlagE7 = true
            gc.child?.script?.name == SAVE_MENU_POST
        }
        assertTrue(sawBossDead, "O'Neill defeated by Eirika scripted crit")
        assertTrue(sawFlagE7, "TutorialE ran and set permanent flag 0xE7")
        assertEquals(0 to 0, tutorialQueue(boot), "tutorial queue empty after TutorialE")

        val refFlags = flagsWatch.step(30374)
        val gotFlags = ByteArray(refFlags.size)
        boot.flags.copyOut(gotFlags)
        assertArrayEquals(
            refFlags.copyOfRange(0, Fe8EventFlags.PERMANENT_SAVE_BYTES),
            gotFlags.copyOfRange(0, Fe8EventFlags.PERMANENT_SAVE_BYTES),
            "Easy permanent flags at Prologue end match f30374",
        )

        // Compare Prologue-end post-chapter state vs ram_trace_newgame_easy f30374.
        assertEquals(1, boot.control.playSt.chapterIndex, "chapterIndex advanced 0 -> 1")
        assertEquals(17, unitByte(boot, EIRIKA_ID, 0x12), "Eirika leveled to 17 maxHP")
        assertEquals(17, boot.units.currentHp(EIRIKA_ID), "Eirika healed to 17 HP")
        assertEquals(2, unitByte(boot, EIRIKA_ID, 0x08), "Eirika leveled to Lv 2")
        assertEquals(22, unitByte(boot, EIRIKA_ID, 0x09), "Eirika exp == 22")
        assertEquals(30, boot.units.currentHp(SETH_ID), "Seth healed to 30 HP")
        assertEquals(
            blueWatch.u8(30374, 0x48 + 0x08),
            unitByte(boot, EIRIKA_ID, 0x08),
            "Eirika level matches f30374",
        )
        assertEquals(
            blueWatch.u8(30374, 0x48 + 0x09),
            unitByte(boot, EIRIKA_ID, 0x09),
            "Eirika exp matches f30374",
        )
        assertEquals(
            blueWatch.u8(30374, 0x48 + 0x12),
            unitByte(boot, EIRIKA_ID, 0x12),
            "Eirika maxHP matches f30374",
        )
        assertEquals(
            blueWatch.u8(30374, 0x48 + 0x13),
            boot.units.currentHp(EIRIKA_ID),
            "Eirika curHP matches f30374",
        )
        assertEquals(
            blueWatch.u8(30374, 0x13),
            boot.units.currentHp(SETH_ID),
            "Seth curHP matches f30374",
        )

        // Post-chapter save menu: save on slot 0 -> flush SRAM -> ChapterIntro -> Chapter 1 opening
        // -> Chapter 1 Turn 1 PlayerPhase idle.
        val flushesBeforePostSave = storage.flushes
        var postGuard = 0
        while (postGuard++ < 120) {
            val sm = gc.child?.state as? SaveMenuState
            if (sm != null && sm.jumpLabel == SaveMenuNewGame.PL_SAVE_SLOT_SEL &&
                gc.child?.idleCb != null && !hasProc(boot, "ProcScr_BmFadeIN")
            ) {
                break
            }
            boot.frame()
        }
        // A -> confirm box -> LEFT -> Yes -> A -> save slot 0
        pressKey(boot, feeder, BOXED_A)
        repeat(10) { boot.frame() }
        val postState = gc.child!!.state as SaveMenuState
        if (postState.cursorConfig == 2) {
            pressKey(boot, feeder, BOXED_LEFT)
            repeat(6) { boot.frame() }
        }
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder, limit = 1000) {
            gc.child?.script?.name != SAVE_MENU_POST
        }
        assertEquals(flushesBeforePostSave + 1, storage.flushes, "post-chapter save flushed once")
        assertTrue(boot.saveLib.isSaveValid(0), "slot 0 valid after post-chapter save")

        // Verify chapter-save metadata against ram_trace_newgame_easy s30900.
        val refEndSram = run.sram("s30900")
        assertArrayEquals(
            refEndSram.copyOfRange(0, Fe8SramLayout.HEADER_SIZE),
            storage.bytes.copyOfRange(0, Fe8SramLayout.HEADER_SIZE),
            "Easy post-chapter SRAM header matches s30900",
        )

        // Advance Chapter 1 intro + opening event to Chapter 1 Turn 1 PlayerPhase idle.
        var sawChapterIntro = false
        drainEventsAndDialogues(boot, feeder, limit = 20000) {
            if (hasProc(boot, "gProcScr_ChapterIntro")) sawChapterIntro = true
            val ps = boot.control.playSt
            ps.chapterIndex == 1 && ps.chapterTurnNumber == 1 && ps.faction == 0 &&
                isMainIdle(boot)
        }
        assertTrue(sawChapterIntro, "Chapter 1 ChapterIntro ran")
        assertEquals(emptyMap<Int, Int>(), stubs.toMap(), "no event stubs ran")
        assertEquals(0, boot.control.playSt.controller, "Easy controller preserved in Ch1")
        assertEquals(0, boot.control.playSt.chapterStateBits and PLAY_FLAG_HARD, "non-Hard in Ch1")

        assertTrue(boot.flags.checkFlag(0xE7), "TutorialE permanent flag 0xE7 set")
        assertTrue(!boot.flags.checkFlag(0x84), "EVFLAG_HIDE_BLINKING_ICON cleared for Ch1 Turn 1")
        val refPs = PlaySt().also { it.decode(playStWatch.step(30758), 0) }
        assertEquals(refPs.chapterIndex, boot.control.playSt.chapterIndex, "Ch1 chapterIndex")
        assertEquals(refPs.controller, boot.control.playSt.controller, "Ch1 controller")
        assertEquals(1, boot.control.playSt.chapterTurnNumber, "Ch1 turn 1")
        assertEquals(
            2 to 10,
            tutorialQueue(boot),
            "Ch1 Turn 1 queued Ch1Tut_SethMoveToEnemy (ONSELECT, 10)",
        )

        boot.render()
        assertTrue(
            boot.screen.pixels.any { (it and 0xFFFFFF) != 0 },
            "Chapter 1 Turn 1 rendered screen non-blank",
        )

        // Reboot a fresh Fe8Boot(realTitleMenu = true) and Restart Chapter on slot 0.
        val feeder2 = KeyFeeder()
        val reloaded = bootRealTitle(storage, feeder2)
        val menu2 = waitForTitleSaveMenu(reloaded, feeder2)
        val ms2 = menu2.state as SaveMenuState
        assertTrue(reloaded.saveLib.isSaveValid(0), "slot 0 valid on reboot")
        assertEquals(
            PostSaveMenu.MAIN_MENU_OPTION_RESUME,
            ms2.mainSelBitfile,
            "Resume Chapter is index 0 after Ch1 Turn 1 auto-suspend",
        )
        pressKey(reloaded, feeder2, BOXED_DOWN)
        repeat(6) { reloaded.frame() }
        assertEquals(1, ms2.mainSelect, "DOWN selected Restart Chapter")

        pressKey(reloaded, feeder2, BOXED_A)
        var rGuard = 0
        while (rGuard++ < 120 &&
            !(ms2.jumpLabel == SaveMenuNewGame.PL_SAVE_SLOT_SEL && menu2.idleCb != null)
        ) {
            reloaded.frame()
        }
        assertEquals(SaveMenuNewGame.PL_SAVE_SLOT_SEL, ms2.jumpLabel, "Restart slot select")
        assertEquals(0, ms2.susSlot, "slot 0 selected")

        pressKey(reloaded, feeder2, BOXED_A)
        rGuard = 0
        while (rGuard++ < 60 && ms2.cursorConfig != 2) {
            reloaded.frame()
        }
        assertEquals(2, ms2.cursorConfig, "Restart confirm opened on Cancel")
        repeat(6) { reloaded.frame() }
        pressKey(reloaded, feeder2, BOXED_LEFT)
        repeat(6) { reloaded.frame() }
        assertEquals(1, ms2.cursorConfig, "LEFT focused Yes")
        pressKey(reloaded, feeder2, BOXED_A)

        val gc2 = reloaded.engine.find(reloaded.control.script)!!
        rGuard = 0
        while (rGuard++ < 180 && (gc2.state as GameControl.State).nextAction != 1) {
            reloaded.frame()
        }
        assertEquals(1, (gc2.state as GameControl.State).nextAction, "ReadGameSave(0) ran")

        rGuard = 0
        while (rGuard++ < 1200 && reloaded.eventEngine.findStd() == null) {
            feeder2.current = if (rGuard % 8 in 2..3) BOXED_A else ZERO_KEY
            reloaded.frame()
        }
        assertNotNull(reloaded.eventEngine.findStd(), "reloaded Chapter 1 event started")
        assertEquals(1, reloaded.control.playSt.chapterIndex, "reloaded chapterIndex == 1")
        assertEquals(0, reloaded.control.playSt.controller, "reloaded Easy controller == 0")
        assertTrue(hasProc(reloaded, "gProc_BMapMain"), "Chapter 1 map active on reload")
        reloaded.render()
        assertTrue(
            reloaded.screen.pixels.any { (it and 0xFFFFFF) != 0 },
            "reloaded Chapter 1 rendered frame non-blank",
        )
    }

    @Test
    fun `live Fe8Boot forced controls reject wrong unit Seth and mask illegal inputs`() {
        assumeTrue(romFile.isFile, "ROM not present")
        val storage = MemoryStorage()
        val feeder = KeyFeeder()
        val boot = bootRealTitle(storage, feeder)
        startEasyNewGameToTurn1Idle(boot, feeder)

        // Move cursor to Seth (4, 4) and press A -> Tutorial0 fail branch -> Event38_ChangeActiveUnit
        // -> ClearActiveUnit restores Seth US_HIDDEN=0, snaps cursor to Eirika (9, 5), opens hint
        // box, and re-queues Tutorial0 (2, 1).
        moveCursorTo(boot, feeder, 4, 4)
        pressKey(boot, feeder, BOXED_A)
        assertEquals(1, boot.units.state(SETH_ID) and 1, "Seth selected briefly (US_HIDDEN)")

        var sawHintBox = false
        var sawSnap = false
        drainEventsAndDialogues(boot, feeder, limit = 600) {
            if (hasProc(boot, "gProcScr_BoxDialogue")) sawHintBox = true
            if (cursor(boot) == (9 to 5) && (boot.units.state(SETH_ID) and 1) == 0) sawSnap = true
            sawHintBox && sawSnap && isMainIdle(boot)
        }
        assertTrue(sawHintBox, "Tutorial0 fail branch opened hint BoxDialogue")
        assertTrue(sawSnap, "Event38/ClearActiveUnit cleared Seth US_HIDDEN and snapped to (9, 5)")
        assertEquals(2 to 1, tutorialQueue(boot), "Tutorial0 re-queued after wrong-unit rejection")

        // Select Eirika cleanly -> Event31_DisplayEffectRange opens MoveLimitView during Tutorial0,
        // and Tutorial0 sets IGNORE_KEYS(R | START | B) = 0x010A.
        pressKey(boot, feeder, BOXED_A)
        var sawMoveRangeDuringEvent = false
        drainEventsAndDialogues(boot, feeder) {
            if (boot.eventEngine.eventEngineExists() && hasProc(boot, "sProcScr_MoveLimitView")) {
                sawMoveRangeDuringEvent = true
            }
            isRangeIdle(boot) && !boot.eventEngine.eventEngineExists()
        }
        assertTrue(sawMoveRangeDuringEvent, "Event31_DisplayEffectRange opened MoveLimitView")
        assertEquals(
            IGNORE_R_START_B,
            boot.keys.ignoreMask and IGNORE_R_START_B,
            "Tutorial0 set IGNORE_KEYS(R | START | B)",
        )

        // Pressing B, START, and R during RangeDisplayIdle is masked and does not cancel Eirika.
        for (ignoredKey in listOf(BOXED_B, BOXED_START, BOXED_R)) {
            pressKey(boot, feeder, ignoredKey)
            repeat(4) { boot.frame() }
            assertTrue(isRangeIdle(boot), "masked key kept RangeDisplayIdle active")
            assertTrue(hasProc(boot, "sProcScr_MoveLimitView"), "MoveLimitView stayed open")
        }

        // Move to forced destination (4, 5) and confirm -> Wait-only menu where B is also masked.
        moveCursorTo(boot, feeder, 4, 5)
        pressKey(boot, feeder, BOXED_A)
        drainEventsAndDialogues(boot, feeder) {
            menuProc(boot) != null && !boot.eventEngine.eventEngineExists()
        }
        assertEquals(1, activeMenuItemCount(boot), "menu overridden to Wait-only")
        pressKey(boot, feeder, BOXED_B)
        repeat(4) { boot.frame() }
        assertNotNull(menuProc(boot), "B masked inside Wait-only menu")
    }

    @Test
    @Tag("serial")
    fun `steady idle during easy tutorial allocates 0 B`() {
        assumeTrue(AllocationMeter.supported && romFile.isFile, "allocation meter / ROM")

        val pass1 = measureTutorialIdle()
        val pass2 = measureTutorialIdle()
        val worst = pass1.indices.maxOf { minOf(pass1[it], pass2[it]) }
        assertEquals(0L, worst, "Easy tutorial PlayerPhase idle worst min-pass alloc = $worst B")
    }

    private fun measureTutorialIdle(): LongArray {
        val storage = MemoryStorage()
        val feeder = KeyFeeder()
        val boot = bootRealTitle(storage, feeder)
        boot.gpuFrame
        startEasyNewGameToTurn1Idle(boot, feeder)
        feeder.current = ZERO_KEY
        repeat(60) {
            boot.frame()
            boot.pack()
        }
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
        const val DIFF_LABEL_LOOP_CUR = 10
        const val PP_MAIN_IDLE = 16
        const val SETH_ID = 1
        const val EIRIKA_ID = 2
        const val BOSS_ID = 0x81
        const val IGNORE_R_START_B = 0x010A
        const val SAVE_MENU_POST = "gProcScr_SaveMenuPostChapter"
        const val ALLOC_WINDOW = 90
        val ZERO_KEY: Any = 0
        val BOXED_A: Any = 0x01
        val BOXED_B: Any = 0x02
        val BOXED_START: Any = 0x08
        val BOXED_RIGHT: Any = 0x10
        val BOXED_LEFT: Any = 0x20
        val BOXED_UP: Any = 0x40
        val BOXED_DOWN: Any = 0x80
        val BOXED_R: Any = 0x100
    }
}
