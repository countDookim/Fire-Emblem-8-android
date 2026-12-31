package fe8.testing

import fe8.data.GameDatabase
import fe8.data.TextRepo
import fe8.data.loader.RomGameDatabaseLoader
import fe8.domain.Convoy
import fe8.domain.GameUnit
import fe8.domain.ItemStack
import fe8.domain.prep.ConvoyFilterRules
import fe8.domain.prep.ConvoyRules
import fe8.domain.prep.PrepItemCategory
import fe8.domain.prep.PrepItemEntry
import fe8.game.RomView
import fe8.ui.FadeTarget
import fe8.ui.ItemList
import fe8.ui.PortraitFacing
import fe8.ui.SceneRenderer
import fe8.ui.ScreenStack
import fe8.ui.TextColor
import fe8.ui.UiAction
import fe8.ui.UiAudioSink
import fe8.ui.UiContext
import fe8.ui.UiInputTracker
import fe8.ui.UiSound
import fe8.ui.WindowStyle
import fe8.ui.prep.PrepItemListScreen
import fe8.ui.prep.PrepSupplyScreen
import fe8.ui.prep.SupplyMode
import gba.testkit.AllocationMeter
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * Behavioral differential tests for `PW-prep-supply` (`ConvoyRules`, `PrepSupplyScreen`,
 * `PrepItemListScreen`) verified against `ram_trace_prep_supply_and_list` via [GbaStateCodec].
 */
class PrepSupplyDifferentialTest {
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val romFile = File(assets, "baserom.gba")
    private val runDir: Path = Path.of(assets.path, "reference/out/ram_trace_prep_supply_and_list")

    private fun assumeInputs() {
        assumeTrue(
            romFile.isFile && Files.isDirectory(runDir),
            "reference data / ROM not present",
        )
    }

    private fun loadDb(): Pair<RomView, GameDatabase> {
        val romBytes = romFile.readBytes()
        return RomView.ofRom(romBytes) to RomGameDatabaseLoader.load(romBytes)
    }

    private open class NoOpRenderer : SceneRenderer {
        override fun beginFrame(backdropArgb: Int) {}
        override fun drawWindow(
            tileX: Int,
            tileY: Int,
            widthTiles: Int,
            heightTiles: Int,
            style: WindowStyle,
            windowColor: Int,
        ) {}
        override fun clearContentRect(tileX: Int, tileY: Int, widthTiles: Int, heightTiles: Int) {}
        override fun drawText(
            xPx: Int,
            yPx: Int,
            text: String,
            color: TextColor,
            rightAlign: Boolean,
            maxWidthPx: Int,
        ) {}
        override fun drawNumberOrBlank(rightXpx: Int, yPx: Int, value: Int, color: TextColor) {}
        override fun drawIcon(xPx: Int, yPx: Int, iconId: Int, paletteBank: Int) {}
        override fun drawHighlightBar(xPx: Int, yPx: Int, widthPx: Int, heightPx: Int) {}
        override fun drawPortrait(
            slot: Int,
            portraitId: Int,
            centerX: Int,
            topY: Int,
            facing: PortraitFacing,
            priority: Int,
        ) {}
        override fun drawHandCursor(xPx: Int, yPx: Int, priority: Int) {}
        override fun setFade(target: FadeTarget, level: Int) {}
        override fun endFrame() {}
        override fun measureTextWidth(text: String): Int = text.length * 6
    }

    private class RecordingRenderer : NoOpRenderer() {
        var highlightBarCalls: Int = 0
        val highlightBarYs: MutableList<Int> = mutableListOf()
        val drawnTexts: MutableList<String> = mutableListOf()

        fun reset() {
            highlightBarCalls = 0
            highlightBarYs.clear()
            drawnTexts.clear()
        }

        override fun drawHighlightBar(xPx: Int, yPx: Int, widthPx: Int, heightPx: Int) {
            highlightBarCalls++
            highlightBarYs += yPx
        }

        override fun drawText(
            xPx: Int,
            yPx: Int,
            text: String,
            color: TextColor,
            rightAlign: Boolean,
            maxWidthPx: Int,
        ) {
            drawnTexts += text
        }
    }

    private fun tap(stack: ScreenStack, tracker: UiInputTracker, action: UiAction) {
        stack.update(tracker.updateMask(action.mask))
        stack.update(tracker.updateMask(0))
    }

    private fun itemsOf(unit: GameUnit): List<ItemStack> =
        (0 until unit.inventory.capacity)
            .map { unit.inventory[it] }
            .dropLastWhile { it.isEmpty }

    private fun itemsOf(convoy: Convoy): List<ItemStack> =
        (0 until convoy.capacity)
            .map { convoy[it] }
            .dropLastWhile { it.isEmpty }

    @Test
    fun `give item to supply matches mGBA call dump bit-exact`() {
        assumeInputs()
        val (rom, db) = loadDb()
        val entryBytes = Files.readAllBytes(
            runDir.resolve("call_PrepItemSupply_GiveItemToSupply_1_entry.ewram.bin"),
        )
        val exitBytes = Files.readAllBytes(
            runDir.resolve("call_PrepItemSupply_GiveItemToSupply_1_exit.ewram.bin"),
        )

        val session = GbaStateCodec.decodeSession(entryBytes, rom)
        val expected = GbaStateCodec.decodeSession(exitBytes, rom)
        val unit = session.roster.unit(1)!!
        val expectedUnit = expected.roster.unit(1)!!
        val firstItem = unit.inventory[0]
        val expectedPage = PrepItemCategory.pageForWeaponType(
            db.item(firstItem.itemId)!!.weaponType,
        )

        val sounds = mutableListOf<UiSound>()
        val context = UiContext(audio = UiAudioSink { sounds += it })
        val stack = ScreenStack(context)
        val screen = PrepSupplyScreen(unit, session.roster, session.convoy, db)
        val tracker = UiInputTracker()

        stack.push(screen)
        assertEquals(SupplyMode.GIVE_TAKE_MENU, screen.state.mode)
        assertEquals(0, screen.state.menuIndex)

        // Confirm Give -> enters GIVE mode.
        tap(stack, tracker, UiAction.CONFIRM)
        assertEquals(SupplyMode.GIVE, screen.state.mode)
        assertEquals(UiSound.CONFIRM, sounds.last())

        // Confirm slot 0 -> deposits item, compacts unit inventory, sets category tab.
        tap(stack, tracker, UiAction.CONFIRM)
        assertEquals(itemsOf(expectedUnit), itemsOf(unit))
        assertEquals(itemsOf(expected.convoy), itemsOf(session.convoy))
        assertEquals(expectedPage, screen.state.currentPage)
        assertEquals(SupplyMode.GIVE, screen.state.mode)

        // Back twice -> Give/Take menu -> Pop.
        tap(stack, tracker, UiAction.CANCEL)
        assertEquals(SupplyMode.GIVE_TAKE_MENU, screen.state.mode)
        tap(stack, tracker, UiAction.CANCEL)
        assertTrue(stack.isEmpty)
    }

    @Test
    fun `take item after tab switching matches mGBA unit and convoy compaction`() {
        assumeInputs()
        val (rom, db) = loadDb()
        val beforeTake = Files.readAllBytes(
            runDir.resolve("call_PrepItemSupply_GiveItemToSupply_1_exit.ewram.bin"),
        )
        val afterTake = Files.readAllBytes(runDir.resolve("f02215.ewram.bin"))

        val session = GbaStateCodec.decodeSession(beforeTake, rom)
        val expected = GbaStateCodec.decodeSession(afterTake, rom)
        val unit = session.roster.unit(1)!!
        val expectedUnit = expected.roster.unit(1)!!

        val context = UiContext()
        val stack = ScreenStack(context)
        val screen = PrepSupplyScreen(unit, session.roster, session.convoy, db)
        val tracker = UiInputTracker()

        stack.push(screen)
        // Move to Take, open Take mode, switch category Right then Left back to Sword (0).
        tap(stack, tracker, UiAction.DOWN)
        assertEquals(1, screen.state.menuIndex)
        tap(stack, tracker, UiAction.CONFIRM)
        assertEquals(SupplyMode.TAKE, screen.state.mode)
        assertEquals(0, screen.state.currentPage)

        tap(stack, tracker, UiAction.RIGHT)
        assertEquals(1, screen.state.currentPage)
        tap(stack, tracker, UiAction.LEFT)
        assertEquals(0, screen.state.currentPage)

        // Withdraw slot 0 (sorted first sword in convoy) -> matches f02215 unit & convoy count.
        val countBefore = session.convoy.count
        tap(stack, tracker, UiAction.CONFIRM)
        assertEquals(countBefore - 1, session.convoy.count)
        assertEquals(itemsOf(expectedUnit), itemsOf(unit))
        assertEquals(itemsOf(expected.convoy), itemsOf(session.convoy))
    }

    @Test
    fun `giveAll matches mGBA call dump bit-exact`() {
        assumeInputs()
        val (rom, _) = loadDb()
        val entryBytes = Files.readAllBytes(
            runDir.resolve("call_PrepItemScreen_GiveAll_1_entry.ewram.bin"),
        )
        val exitBytes = Files.readAllBytes(
            runDir.resolve("call_PrepItemScreen_GiveAll_1_exit.ewram.bin"),
        )

        val session = GbaStateCodec.decodeSession(entryBytes, rom)
        val expected = GbaStateCodec.decodeSession(exitBytes, rom)
        val unit = session.roster.unit(1)!!
        val expectedUnit = expected.roster.unit(1)!!

        val moved = ConvoyRules.giveAll(unit, session.convoy)
        assertEquals(3, moved)
        assertEquals(itemsOf(expectedUnit), itemsOf(unit))
        assertEquals(itemsOf(expected.convoy), itemsOf(session.convoy))
    }

    @Test
    fun `item list screen filters tabs excludes active unit and reports owners`() {
        assumeInputs()
        val (rom, db) = loadDb()
        val bytes = Files.readAllBytes(runDir.resolve("f02215.ewram.bin"))
        val session = GbaStateCodec.decodeSession(bytes, rom)
        val activeUnit = session.roster.unit(1)!!

        var selectedConvoy: PrepItemEntry? = null
        var selectedUnit: PrepItemEntry? = null
        val context = UiContext()
        val stack = ScreenStack(context)
        val screen = PrepItemListScreen(
            activeUnit = activeUnit,
            roster = session.roster,
            convoy = session.convoy,
            database = db,
            onSelectConvoyItem = { selectedConvoy = it },
            onSelectUnitItem = { selectedUnit = it },
        )
        val tracker = UiInputTracker()

        stack.push(screen)
        assertEquals(0, screen.state.currentPage)
        assertTrue(screen.itemList.count > 0)

        // Verify active unit (unitId = 1) is excluded from all entries.
        for (i in 0 until screen.itemList.totalCount) {
            assertFalse(screen.itemList[i].ownerUnitId == activeUnit.unitId)
        }

        // Cycle through all 9 tabs and verify every entry on each page belongs to that tab.
        val tabCounts = IntArray(PrepItemCategory.COUNT)
        for (tab in 0 until PrepItemCategory.COUNT) {
            assertEquals(tab, screen.state.currentPage)
            tabCounts[tab] = screen.itemList.count
            for (i in 0 until screen.itemList.count) {
                val itemId = screen.itemList[i].item.itemId
                val wt = db.item(itemId)!!.weaponType
                assertEquals(tab, PrepItemCategory.pageForWeaponType(wt))
            }
            if (tab < PrepItemCategory.COUNT - 1) {
                tap(stack, tracker, UiAction.RIGHT)
            }
        }
        assertEquals(screen.itemList.totalCount, tabCounts.sum())

        // Wrap RIGHT from tab 8 back to tab 0.
        tap(stack, tracker, UiAction.RIGHT)
        assertEquals(0, screen.state.currentPage)

        // Confirm on first entry fires the matching owner callback.
        val first = screen.itemList[0]
        tap(stack, tracker, UiAction.CONFIRM)
        if (first.ownerCharacterId == 0) {
            assertNotNull(selectedConvoy)
        } else {
            assertNotNull(selectedUnit)
        }

        tap(stack, tracker, UiAction.CANCEL)
        assertTrue(stack.isEmpty)
    }

    @Test
    fun `custom ConvoyFilterRules blocks disallowed deposit`() {
        assumeInputs()
        val (rom, db) = loadDb()
        val bytes = Files.readAllBytes(runDir.resolve("f01797.ewram.bin"))
        val session = GbaStateCodec.decodeSession(bytes, rom)
        val unit = session.roster.unit(1)!!
        val originalItems = itemsOf(unit)
        val originalConvoyCount = session.convoy.count

        val denyAll = object : ConvoyFilterRules {
            override fun canDeposit(unit: GameUnit, slot: Int, convoy: Convoy): Boolean = false
        }
        assertEquals(-1, ConvoyRules.deposit(unit, 0, session.convoy, db, denyAll))
        assertEquals(originalItems, itemsOf(unit))
        assertEquals(originalConvoyCount, session.convoy.count)
    }

    @Test
    fun `initial menuIndex defaults to Take when unit inventory is empty`() {
        assumeInputs()
        val (rom, db) = loadDb()
        val bytes = Files.readAllBytes(runDir.resolve("f01797.ewram.bin"))
        val session = GbaStateCodec.decodeSession(bytes, rom)
        val unit = session.roster.unit(1)!!
        val context = UiContext()

        val nonEmptyScreen = PrepSupplyScreen(unit, session.roster, session.convoy, db)
        nonEmptyScreen.onEnter(context)
        assertEquals(0, nonEmptyScreen.state.menuIndex)

        while (!unit.inventory.isEmpty) {
            unit.inventory.removeAt(0)
        }
        val emptyScreen = PrepSupplyScreen(unit, session.roster, session.convoy, db)
        emptyScreen.onEnter(context)
        assertEquals(1, emptyScreen.state.menuIndex)
    }

    @Test
    fun `returning to GIVE_TAKE_MENU clears list highlight bar`() {
        assumeInputs()
        val (rom, db) = loadDb()
        val bytes = Files.readAllBytes(runDir.resolve("f01797.ewram.bin"))
        val session = GbaStateCodec.decodeSession(bytes, rom)
        val unit = session.roster.unit(1)!!
        val context = UiContext()
        val stack = ScreenStack(context)
        val screen = PrepSupplyScreen(unit, session.roster, session.convoy, db)
        val tracker = UiInputTracker()
        val renderer = RecordingRenderer()

        stack.push(screen)
        // Enter GIVE, verify highlight bar draws, cancel back -> no highlight bar.
        tap(stack, tracker, UiAction.CONFIRM)
        assertEquals(SupplyMode.GIVE, screen.state.mode)
        renderer.reset()
        screen.render(renderer, context)
        assertTrue(renderer.highlightBarCalls > 0)

        tap(stack, tracker, UiAction.CANCEL)
        assertEquals(SupplyMode.GIVE_TAKE_MENU, screen.state.mode)
        renderer.reset()
        screen.render(renderer, context)
        assertEquals(0, renderer.highlightBarCalls)

        // Enter TAKE, verify highlight bar draws, cancel back -> no highlight bar.
        tap(stack, tracker, UiAction.DOWN)
        tap(stack, tracker, UiAction.CONFIRM)
        assertEquals(SupplyMode.TAKE, screen.state.mode)
        renderer.reset()
        screen.render(renderer, context)
        assertTrue(renderer.highlightBarCalls > 0)

        tap(stack, tracker, UiAction.CANCEL)
        assertEquals(SupplyMode.GIVE_TAKE_MENU, screen.state.mode)
        renderer.reset()
        screen.render(renderer, context)
        assertEquals(0, renderer.highlightBarCalls)

        // Auto-return from GIVE when depositing the last item clears highlight bar.
        while (unit.inventory.count > 1) {
            unit.inventory.removeAt(unit.inventory.count - 1)
        }
        tap(stack, tracker, UiAction.UP)
        tap(stack, tracker, UiAction.CONFIRM)
        assertEquals(SupplyMode.GIVE, screen.state.mode)
        tap(stack, tracker, UiAction.CONFIRM)
        assertEquals(SupplyMode.GIVE_TAKE_MENU, screen.state.mode)
        renderer.reset()
        screen.render(renderer, context)
        assertEquals(0, renderer.highlightBarCalls)

        // Auto-return from TAKE when withdrawing fills inventory clears highlight bar.
        val sampleItem = session.convoy[0]
        while (unit.inventory.count < unit.inventory.capacity - 1) {
            unit.inventory.add(sampleItem)
        }
        tap(stack, tracker, UiAction.DOWN)
        tap(stack, tracker, UiAction.CONFIRM)
        assertEquals(SupplyMode.TAKE, screen.state.mode)
        tap(stack, tracker, UiAction.CONFIRM)
        assertEquals(SupplyMode.GIVE_TAKE_MENU, screen.state.mode)
        renderer.reset()
        screen.render(renderer, context)
        assertEquals(0, renderer.highlightBarCalls)
    }

    @Test
    fun `depositing last occupied slot in GIVE mode clamps index and keeps highlight bar`() {
        assumeInputs()
        val (rom, db) = loadDb()
        val bytes = Files.readAllBytes(runDir.resolve("f01797.ewram.bin"))
        val session = GbaStateCodec.decodeSession(bytes, rom)
        val unit = session.roster.unit(1)!!
        assertTrue(unit.inventory.count >= 2, "expected unit with 2+ items")
        val initialCount = unit.inventory.count
        val remaining = initialCount - 1

        val context = UiContext()
        val stack = ScreenStack(context)
        val screen = PrepSupplyScreen(unit, session.roster, session.convoy, db)
        val tracker = UiInputTracker()
        val renderer = RecordingRenderer()

        stack.push(screen)
        // Enter GIVE mode and move to the last occupied slot (count - 1).
        tap(stack, tracker, UiAction.CONFIRM)
        assertEquals(SupplyMode.GIVE, screen.state.mode)
        for (i in 0 until initialCount - 1) {
            tap(stack, tracker, UiAction.DOWN)
        }
        assertEquals(initialCount - 1, screen.state.unitSlotIndex)

        // Deposit the last occupied slot -> clamps unitSlotIndex and renders highlight there.
        tap(stack, tracker, UiAction.CONFIRM)
        assertEquals(SupplyMode.GIVE, screen.state.mode)
        assertEquals(remaining, unit.inventory.count)
        assertEquals(remaining - 1, screen.state.unitSlotIndex)

        renderer.reset()
        screen.render(renderer, context)
        assertEquals(1, renderer.highlightBarCalls)
        assertEquals(
            listOf(UNIT_LIST_Y + (remaining - 1) * ItemList.DEFAULT_ROW_HEIGHT_PX),
            renderer.highlightBarYs,
        )
    }

    @Test
    fun `deposit does not lose item when convoy is full under permissive custom rules`() {
        assumeInputs()
        val (rom, db) = loadDb()
        val bytes = Files.readAllBytes(runDir.resolve("f01797.ewram.bin"))
        val session = GbaStateCodec.decodeSession(bytes, rom)
        val unit = session.roster.unit(1)!!
        val fillItem = unit.inventory[0]
        while (!session.convoy.isFull) {
            session.convoy.add(fillItem)
        }
        val originalItems = itemsOf(unit)
        val originalConvoy = itemsOf(session.convoy)

        val permissiveRules = object : ConvoyFilterRules {
            override fun canDeposit(unit: GameUnit, slot: Int, convoy: Convoy): Boolean = true
        }
        assertEquals(-1, ConvoyRules.deposit(unit, 0, session.convoy, db, permissiveRules))
        assertEquals(originalItems, itemsOf(unit))
        assertEquals(originalConvoy, itemsOf(session.convoy))
    }

    @Test
    fun `screens resolve Give Take and Supply labels from textRepo`() {
        assumeInputs()
        val (rom, db) = loadDb()
        val bytes = Files.readAllBytes(runDir.resolve("f02215.ewram.bin"))
        val session = GbaStateCodec.decodeSession(bytes, rom)
        val unit = session.roster.unit(1)!!
        val messages = Array(0x5A0) { "" }
        messages[0x598] = "CustomConvoy"
        messages[0x59E] = "CustomGive"
        messages[0x59F] = "CustomTake"
        val customTextRepo = TextRepo(language = "en", messages = messages)
        val context = UiContext()
        val renderer = RecordingRenderer()

        val supply = PrepSupplyScreen(
            unit = unit,
            roster = session.roster,
            convoy = session.convoy,
            database = db,
            textRepo = customTextRepo,
        )
        supply.onEnter(context)
        renderer.reset()
        supply.render(renderer, context)
        assertTrue("CustomGive" in renderer.drawnTexts)
        assertTrue("CustomTake" in renderer.drawnTexts)

        val list = PrepItemListScreen(
            activeUnit = unit,
            roster = session.roster,
            convoy = session.convoy,
            database = db,
            textRepo = customTextRepo,
        )
        val stack = ScreenStack(context)
        val tracker = UiInputTracker()
        stack.push(list)
        // Advance through rows/tabs until hovering a convoy-owned entry.
        var foundConvoy = false
        for (tab in 0 until PrepItemCategory.COUNT) {
            for (row in 0 until list.itemList.count) {
                if (list.state.currentOwnerCharacterId == 0) {
                    foundConvoy = true
                    break
                }
                tap(stack, tracker, UiAction.DOWN)
            }
            if (foundConvoy) break
            tap(stack, tracker, UiAction.RIGHT)
        }
        assertTrue(foundConvoy, "expected at least one convoy-owned entry")
        renderer.reset()
        list.render(renderer, context)
        assertTrue("CustomConvoy" in renderer.drawnTexts)
    }

    @Tag("serial")
    @Test
    fun `PrepSupplyScreen and PrepItemListScreen allocate zero bytes per steady frame`() {
        assumeInputs()
        if (!AllocationMeter.supported) return
        val (rom, db) = loadDb()
        val bytes = Files.readAllBytes(runDir.resolve("f02215.ewram.bin"))
        val session = GbaStateCodec.decodeSession(bytes, rom)
        val unit = session.roster.unit(1)!!
        val context = UiContext()
        val tracker = UiInputTracker()
        val renderer = NoOpRenderer()

        val supply = PrepSupplyScreen(unit, session.roster, session.convoy, db)
        supply.onEnter(context)
        val supplyBytes = AllocationMeter.measureMin(warmup = 30, iterations = 10) {
            supply.update(tracker.updateMask(0), context)
            supply.render(renderer, context)
        }
        assertEquals(0L, supplyBytes, "PrepSupplyScreen must allocate 0 B/frame")

        val list = PrepItemListScreen(unit, session.roster, session.convoy, db)
        list.onEnter(context)
        val listBytes = AllocationMeter.measureMin(warmup = 30, iterations = 10) {
            list.update(tracker.updateMask(0), context)
            list.render(renderer, context)
        }
        assertEquals(0L, listBytes, "PrepItemListScreen must allocate 0 B/frame")
    }

    private companion object {
        private const val UNIT_LIST_Y = 72
    }
}
