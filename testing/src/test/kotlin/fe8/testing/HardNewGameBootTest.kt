package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.Fe8Sound
import fe8.game.RomView
import fe8.game.bm.PLAY_FLAG_HARD
import fe8.game.save.BmSaveLib
import fe8.game.savemenu.DifficultyMenuState
import fe8.game.savemenu.SaveMenuChoice
import fe8.game.savemenu.SaveMenuState
import gba.core.sram.CartSram
import gba.core.sram.SaveStorage
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * `D-27` regression: verifies New Game across Easy (`0`), Normal (`1`), and Hard (`2`) in live
 * [Fe8Boot] (`realTitleMenu = true`) reaches Prologue `PlayerPhase` cleanly, including populated
 * SRAM with a suspend save and rebooting into the save menu with a Hard save in SRAM.
 */
@Timeout(300)
class HardNewGameBootTest {
    private val ref = ReferenceData.fromEnvironment()

    private fun rom(): RomView {
        val romFile = File(
            System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
            "baserom.gba",
        )
        assumeTrue(romFile.isFile, "ROM not present")
        return RomView.ofRom(romFile.readBytes())
    }

    private fun advanceToSaveMenu(boot: Fe8Boot, setKeys: (Int) -> Unit, render: Boolean = false) {
        var guard = 0
        while (guard++ < 2500) {
            val menu = boot.engine.procs.firstOrNull { it.script?.name == "ProcScr_SaveMenu" }
            val fadeIn = boot.engine.procs.any { it.script?.name == "ProcScr_BmFadeIN" }
            if (menu != null && !fadeIn && (menu.state as SaveMenuState).jumpLabel == 2 &&
                menu.idleCb != null
            ) {
                return
            }
            setKeys(if (guard % 8 in 2..3) KEY_A else 0)
            boot.frame()
            if (render) {
                boot.render()
                boot.pack()
            }
        }
        error("ProcScr_SaveMenu label 2 not reached")
    }

    private fun waitForDifficultySelect(
        boot: Fe8Boot,
        setKeys: (Int) -> Unit,
        render: Boolean = false,
    ): DifficultyMenuState {
        var guard = 0
        while (guard++ < 120) {
            setKeys(0)
            boot.frame()
            if (render) {
                boot.render()
                boot.pack()
            }
            val diff = boot.engine.procs.firstOrNull {
                it.script?.name == "ProcScr_NewGameDifficultySelect"
            }
            val fadeIn = boot.engine.procs.any { it.script?.name == "ProcScr_BmFadeIN" }
            if (diff != null && !fadeIn && diff.idleCb != null) {
                return diff.state as DifficultyMenuState
            }
        }
        error("ProcScr_NewGameDifficultySelect loop not reached")
    }

    private fun waitForSlotSelect(
        boot: Fe8Boot,
        setKeys: (Int) -> Unit,
        render: Boolean = false,
    ): SaveMenuState {
        var guard = 0
        while (guard++ < 200) {
            setKeys(0)
            boot.frame()
            if (render) {
                boot.render()
                boot.pack()
            }
            val menu = boot.engine.procs.firstOrNull { it.script?.name == "ProcScr_SaveMenu" }
            val fadeIn = boot.engine.procs.any { it.script?.name == "ProcScr_BmFadeIN" }
            if (menu != null && !fadeIn && (menu.state as SaveMenuState).jumpLabel == 5 &&
                menu.idleCb != null
            ) {
                return menu.state as SaveMenuState
            }
        }
        error("ProcScr_SaveMenu label 5 not reached")
    }

    private fun advanceToProloguePlayerPhase(
        boot: Fe8Boot,
        setKeys: (Int) -> Unit,
        key: Int = KEY_A,
        renderEvery: Int = 0,
    ) {
        var guard = 0
        while (guard++ < 24000) {
            setKeys(if (guard % 20 in 5..8) key else 0)
            boot.frame()
            if (renderEvery > 0 && guard % renderEvery == 0) {
                boot.render()
                boot.pack()
            }
            if (boot.engine.find(boot.playerPhaseScript) != null &&
                !boot.eventEngine.eventEngineExists()
            ) {
                return
            }
        }
        error(
            "Prologue PlayerPhase not reached; chapter=${boot.control.playSt.chapterIndex}, " +
                "procs=${boot.engine.procs.mapNotNull { it.script?.name }}",
        )
    }

    @Test
    fun `Hard New Game reaches Prologue cleanly in Fe8Boot realTitleMenu`() {
        val rom = rom()
        var rawKeys = 0
        val savedBytes = ByteArray(0x8000)
        var hasSaved = false
        val storage = object : SaveStorage {
            override fun load(dest: ByteArray): Boolean = false
            override fun store(src: ByteArray) {
                src.copyInto(savedBytes)
                hasSaved = true
            }
        }
        val boot = Fe8Boot(
            rom,
            { rawKeys },
            RngService().apply { seedLikeBoot() },
            m4a = Fe8Sound.create(rom),
            saveStorage = storage,
            realTitleMenu = true,
        )

        fun step(keys: Int = 0, render: Boolean = true) {
            rawKeys = keys
            boot.frame()
            if (render) {
                boot.render()
                boot.pack()
            }
        }

        // 1. Advance to title SaveMenu (label 2).
        advanceToSaveMenu(boot, { rawKeys = it })

        // 2. Empty SRAM defaults to New Game; A opens difficulty select.
        step(KEY_A)
        val diffState = waitForDifficultySelect(boot, { rawKeys = it }, render = true)

        // 3. Select Hard (selection 2: Down, Down, A).
        step(KEY_DOWN)
        repeat(10) { step(0) }
        step(KEY_DOWN)
        repeat(10) { step(0) }
        assertEquals(2, diffState.currentSelection, "difficulty selection 2")
        step(KEY_A)

        // 4. Wait for slot select (label 5), then pick empty slot 0 with A.
        val menuState = waitForSlotSelect(boot, { rawKeys = it }, render = true)
        assertEquals(2, menuState.difficulty, "menu difficulty 2")
        step(KEY_A)

        // 5. Advance into Prologue PlayerPhase.
        advanceToProloguePlayerPhase(boot, { rawKeys = it }, key = KEY_A, renderEvery = 60)
        assertEquals(0, boot.control.playSt.chapterIndex, "chapter 0")
        assertTrue(boot.control.playSt.chapterStateBits and PLAY_FLAG_HARD != 0, "PLAY_FLAG_HARD")
        assertEquals(1, boot.control.playSt.controller, "controller 1")
        assertTrue(boot.units.getPhaseAbleUnitCount(0) > 0, "blue units loaded")
        assertTrue(hasSaved, "SRAM flushed")

        // 6. Reboot with Hard save in SRAM and enter SaveMenu (SaveDrawSetDifficultSlotPalette).
        var rawKeys2 = 0
        val storage2 = object : SaveStorage {
            override fun load(dest: ByteArray): Boolean {
                savedBytes.copyInto(dest)
                return true
            }
            override fun store(src: ByteArray) {}
        }
        val boot2 = Fe8Boot(rom, { rawKeys2 }, RngService(), saveStorage = storage2, realTitleMenu = true)
        advanceToSaveMenu(boot2, { rawKeys2 = it })
        repeat(40) {
            rawKeys2 = 0
            boot2.frame()
            boot2.render()
            boot2.pack()
        }
    }

    @Test
    fun `Hard New Game from populated SRAM with suspend save reaches Prologue`() {
        assumeTrue(ref.available, "reference data not present")
        val rom = rom()
        val initialSram = ref.run("ram_trace_title_resume").sram("s01000").copyOf()
        val tmpSram = CartSram().also { it.copyIn(initialSram) }
        BmSaveLib(tmpSram).also { it.sramInit() }.eraseSaveBlockInfo(2)
        tmpSram.copyOut(initialSram)

        var rawKeys = 0
        val storage = object : SaveStorage {
            override fun load(dest: ByteArray): Boolean {
                initialSram.copyInto(dest)
                return true
            }
            override fun store(src: ByteArray) {}
        }
        val boot = Fe8Boot(
            rom,
            { rawKeys },
            RngService(),
            saveStorage = storage,
            realTitleMenu = true,
        )

        fun step(keys: Int = 0) {
            rawKeys = keys
            boot.frame()
            boot.render()
        }

        // 1. Advance to SaveMenu and navigate to New Game (0x10).
        advanceToSaveMenu(boot, { rawKeys = it })
        val menu = boot.engine.procs.first { it.script?.name == "ProcScr_SaveMenu" }
        val ms = menu.state as SaveMenuState
        var moves = 0
        while (SaveMenuChoice.saveMenuGetBitfile(ms.mainOptions, ms.mainSelect) != 0x10 && moves++ < 10) {
            step(KEY_DOWN)
            repeat(5) { step(0) }
        }
        assertEquals(0x10, SaveMenuChoice.saveMenuGetBitfile(ms.mainOptions, ms.mainSelect))
        step(KEY_A)

        // 2. Wrap UP from 0 -> 2 (Hard) and confirm with START.
        val diffState = waitForDifficultySelect(boot, { rawKeys = it })
        step(KEY_UP)
        repeat(10) { step(0) }
        assertEquals(2, diffState.currentSelection)
        step(KEY_START)

        // 3. Pick slot 2 and confirm suspend-overwrite sub-box (LEFT, A).
        waitForSlotSelect(boot, { rawKeys = it })
        step(KEY_A)
        repeat(12) { step(0) }
        if (ms.cursorConfig != 0) {
            step(KEY_LEFT)
            repeat(12) { step(0) }
            step(KEY_A)
        }

        // 4. Advance into Prologue via START skip.
        advanceToProloguePlayerPhase(boot, { rawKeys = it }, key = KEY_START)
        assertEquals(0, boot.control.playSt.chapterIndex)
        assertTrue(boot.control.playSt.chapterStateBits and PLAY_FLAG_HARD != 0)
        assertEquals(1, boot.control.playSt.controller)
    }

    @Test
    fun `Easy and Normal New Game reach Prologue cleanly in Fe8Boot realTitleMenu`() {
        val rom = rom()
        for ((selection, expectedController) in listOf(0 to 0, 1 to 1)) {
            var rawKeys = 0
            val boot = Fe8Boot(rom, { rawKeys }, RngService(), realTitleMenu = true)
            fun step(keys: Int = 0) {
                rawKeys = keys
                boot.frame()
            }

            advanceToSaveMenu(boot, { rawKeys = it })
            step(KEY_A)
            val diffState = waitForDifficultySelect(boot, { rawKeys = it })
            repeat(selection) {
                step(KEY_DOWN)
                repeat(10) { step(0) }
            }
            assertEquals(selection, diffState.currentSelection, "selection $selection")
            step(KEY_A)

            val menuState = waitForSlotSelect(boot, { rawKeys = it })
            assertEquals(selection, menuState.difficulty, "menu difficulty $selection")
            step(KEY_A)

            advanceToProloguePlayerPhase(boot, { rawKeys = it }, key = KEY_A)
            assertEquals(0, boot.control.playSt.chapterIndex)
            assertEquals(0, boot.control.playSt.chapterStateBits and PLAY_FLAG_HARD)
            assertEquals(expectedController, boot.control.playSt.controller)
        }
    }

    private companion object {
        const val KEY_A = 1 shl 0
        const val KEY_START = 1 shl 3
        const val KEY_LEFT = 1 shl 5
        const val KEY_UP = 1 shl 6
        const val KEY_DOWN = 1 shl 7
    }
}
