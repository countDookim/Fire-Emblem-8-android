package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.AttackRange
import fe8.game.bm.AttackTargets
import fe8.game.bm.BattleUnit
import fe8.game.bm.BmBattle
import fe8.game.bm.BmMap
import fe8.game.bm.BmMapRender
import fe8.game.bm.BmSt
import fe8.game.bm.CamMove
import fe8.game.bm.ChapterData
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.EntityBmMaps
import fe8.game.bm.ItemInfo
import fe8.game.bm.ItemMenuLine
import fe8.game.bm.MenuItemPanel
import fe8.game.bm.MenuTargets
import fe8.game.bm.MoveLimitView
import fe8.game.bm.PlaySt
import fe8.game.bm.SelectTargets
import fe8.game.bm.SupportReliance
import fe8.game.bm.UnitActionMenu
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.event.EventConst.EVC_ADVANCE_YIELD
import fe8.game.event.EventEngine
import fe8.game.event.EventEngineHooks
import fe8.game.event.EventEngineProc
import fe8.game.event.EventHandler
import fe8.game.event.EventInfoHooks
import fe8.game.event.EventInfos
import fe8.game.event.EventMenuOverride
import fe8.game.event.EventScrCore
import fe8.game.event.EventScrHooks
import fe8.game.event.EventState
import fe8.game.event.EventText
import fe8.game.event.EventTextHost
import fe8.game.event.EventTextTalkHost
import fe8.game.event.ScriptMemory
import fe8.game.flags.Fe8EventFlags
import fe8.game.scene.FaceBlinkState
import fe8.game.scene.FaceState
import fe8.game.scene.IntConsumer
import fe8.game.scene.IntSupplier
import fe8.game.scene.TalkScene
import fe8.game.ui.BoxDialogue
import fe8.game.ui.BoxDialogueTextState
import fe8.game.ui.GreenText
import fe8.game.ui.HelpBoxState
import fe8.game.ui.ItemIcon
import fe8.game.ui.Menu
import fe8.game.ui.MenuOverrides
import fe8.game.ui.UiFrame
import fe8.game.ui.UiHand
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.core.rng.LcgRng
import gbafe.core.rng.RngService
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.render.BgHardware
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * PC-10c / PC-10h: differential verification of the Easy tutorial unit menu overrides against
 * `ram_trace_newgame_easy`.
 *
 * - `Event3D_MenuOverride` rebuilding `sMenuOverrides` to Wait-only (`f18988`) and Attack-only
 *   (`f22441`).
 * - Wait-only unit menu (`f19068..f19081`): lists Wait only and `A` at `f19080` selects Wait.
 * - Attack-only unit menu (`f22448..f22560`, seeded from `r22447` + `f22400.vram.bin`):
 *   `PlayerPhase_ApplyUnitMovement` starts `Tutorial6` (`EventInfos.startAfterUnitMovedEvent`)
 *   and `gUnitActionMenuDef`; `AttackCommandUsability` uses real `AttackTargets.makeTargetListForWeapon`
 *   and `SelectTargets.getSelectTargetCount()`; the menu is frozen by `_FreezeMenu`/`FreezeMenu`
 *   while `BoxDialogue` consumes the tutorial `A` presses at `f22470` and `f22500`; `EventEngine_OnEnd`
 *   resumes the menu at `f22526`; `A` at `f22530` runs `UnitActionMenu_Attack` ->
 *   `StartUnitWeaponSelect` opening `gWeaponSelectMenuDef`, `MenuItemPanel`, `Face` and
 *   `MoveLimitView`; `A` at `f22559` (dump `22560`) runs `WeaponSelectMenu_Selected` ->
 *   `EquipUnitItemSlot`, `ClearBg0Bg1`, `MakeTargetListForWeapon` and `BallistaRangeMenu_SwitchOut`.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class EasyTutorialMenuOverrideDifferentialTest {
    private var shared: CachedInputs? = null
    private var loaded = false

    private class CachedInputs(
        val run: ReferenceData.Run,
        val romBytes: ByteArray,
        val procNames: Map<Int, String>,
        val trace: EventTrace?,
    )

    /** Releases cached trace and ROM buffers after all tests complete. */
    @AfterAll
    fun release() {
        shared = null
        loaded = false
    }

    private fun inputs(): CachedInputs {
        if (!loaded) {
            val ref = ReferenceData.fromEnvironment()
            val romFile = File(
                System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
                "baserom.gba",
            )
            if (ref.available && romFile.isFile) {
                val run = ref.run(RUN)
                if (run.dumps.containsKey("r19068")) {
                    shared = CachedInputs(
                        run = run,
                        romBytes = romFile.readBytes(),
                        procNames = ProcArrayDump.romNames(),
                        trace = EventTrace.prologue(ref, RUN),
                    )
                }
            }
            loaded = true
        }
        val c = shared
        assumeTrue(c != null, "mGBA reference data or ROM not present (run tools/setup.sh)")
        return c!!
    }

    @Test
    @VerifiesPort("Event3D_MenuOverride", "ResetMenuOverrides", "AddMenuOverride")
    fun `Event3D_MenuOverride rebuilds sMenuOverrides to the Wait-only table`() {
        assertOverrideCommand(
            seedTag = "r17010", seedEntries = 2, step = 18987, mask = WAIT_ONLY_MASK,
            wantEntries = 14, wantMissing = 0x6B,
        )
    }

    @Test
    @VerifiesPort("Event3D_MenuOverride", "ResetMenuOverrides", "AddMenuOverride")
    fun `Event3D_MenuOverride rebuilds sMenuOverrides to the Attack-only table`() {
        assertOverrideCommand(
            seedTag = "r22440", seedEntries = 14, step = 22440, mask = ATTACK_ONLY_MASK,
            wantEntries = 14, wantMissing = 0x4F,
        )
    }

    private fun assertOverrideCommand(
        seedTag: String,
        seedEntries: Int,
        step: Int,
        mask: Int,
        wantEntries: Int,
        wantMissing: Int,
    ) {
        val c = inputs()
        val run = c.run
        assumeTrue(run.dumps.containsKey(seedTag), "no $seedTag dump")
        val trace = c.trace
        assumeTrue(trace != null, "no per-step trace")
        val romBytes = c.romBytes
        val mem = ScriptMemory { a ->
            val o = a - ROM_BASE
            (romBytes[o].toInt() and 0xFF) or ((romBytes[o + 1].toInt() and 0xFF) shl 8)
        }
        val engineState = checkNotNull(trace!!.at(step + 1).engine) { "no engine at f${step + 1}" }
        var cmd = engineState.pEventStart
        while (cmd < engineState.pEventStart + 0x100 && mem.u16(cmd) != EVT_MENUOVERRIDE_WORD) {
            cmd += 2
        }
        assertEquals(EVT_MENUOVERRIDE_WORD, mem.u16(cmd), "override command in the script")
        assertEquals(mask, mem.u16(cmd + 2), "command argument")

        val overrides = loadTable(run.region(seedTag, "iwram"))
        assertEquals(seedEntries, countUsed(overrides), "seed table entries")
        val procs = ProcEngine()
        val state = EventState()
        val events = EventEngine(procs, state, mem, object : EventEngineHooks {})
        EventMenuOverride(mem) { overrides }.registerOn(events)
        val real = events.lo[0x3D]
        var runs = 0
        events.register(0x3D, EventHandler { p ->
            runs++
            real.run(p)
        })
        // The next command after the override yields, so only the override runs.
        for (code in 0 until 0x100) {
            if (code != 0x3D) events.register(code, EventHandler { EVC_ADVANCE_YIELD })
        }
        val proc = events.create(engineState.pEventStart, engineState.execType)
        proc.pEventCurrent = cmd
        events.onUpdate(proc)
        assertEquals(1, runs, "Event3D_MenuOverride runs")

        val want = loadTable(run.region(dumpTag(run, step + 1), "iwram"))
        assertTables(want, overrides, "after f$step")
        assertEquals(wantEntries, countUsed(overrides), "entries")
        for (i in 0 until wantEntries) {
            assertEquals(MenuOverrides.MENU_ALWAYS_NOT_SHOWN, overrides.func(i), "func $i")
            assertEquals(MenuOverrides.MENU_OVERRIDE_ISAVAILABLE, overrides.kind(i), "kind $i")
            assertTrue(overrides.cmdId(i) != wantMissing, "slot $i hides the kept command")
        }
    }

    @Test
    @VerifiesPort(
        "OverriddenMenuAvailability", "MenuAlwaysNotShown", "MenuAlwaysEnabled", "EffectWait",
    )
    fun `Wait-only unit menu lists Wait only at f19068 and A at f19080 selects it`() {
        val c = inputs()
        val sim = Sim(c, seedFrame = 19068, vramFrame = null)
        sim.seedMenuAlreadyStarted()
        assertEquals(listOf(WAIT_ITEM_NUMBER to Menu.MENU_ENABLED), sim.items, "items")
        assertEquals(emptyList<Int>(), sim.standInCalls, "stand-in usability calls")
        sim.compareMenu(
            ProcArrayDump.ofEwram(sim.ewram(19068), c.procNames),
            "f19068",
            compareRuntimeFields = false,
        )
        for (f in 19068..19080) sim.stepMenuOnly(f)
        assertEquals(listOf(UnitActionMenu.EFFECT_WAIT), sim.selectCallbacks, "select callbacks")
        sim.compareActionEnded(19081)
        assertEquals(1, sim.active.action.unitActionType, "unitActionType after A")
    }

    @Test
    @VerifiesPort(
        "OverriddenMenuAvailability", "MenuAlwaysNotShown", "AttackCommandUsability",
        "UnitActionMenu_Attack", "StartUnitWeaponSelect", "DisplayUnitStandingAttackRange",
        "HideMoveRangeGraphicsWrapper", "WeaponSelectMenu_IsAvailable", "WeaponSelectMenu_Draw",
        "WeaponSelectMenu_SwitchIn", "WeaponSelectMenu_Selected", "BallistaRangeMenu_SwitchOut",
        "EquipUnitItemSlot", "MakeTargetListForWeapon", "GetSelectTargetCount",
        "FreezeMenu", "ResumeMenu", "_FreezeMenu", "Menu_OnIdle",
    )
    fun `Attack-only unit menu runs f22448 through A at f22530 to the weapon list at f22560`() {
        val c = inputs()
        val sim = Sim(c, seedFrame = 22447, vramFrame = 22400)
        sim.seedPreMovement()

        for (f in 22448..22559) {
            sim.stepAttackWindow(f)
        }

        // Tutorial boxes consumed f22470 and f22500 while the menu was frozen, then f22530 picked
        // Attack and f22559 (dump 22560) picked the Rapier to enter attack target selection.
        assertEquals(emptyList<Int>(), sim.standInCalls, "stand-in usability calls")
        assertEquals(
            listOf(
                UnitActionMenu.UNIT_ACTION_MENU_ATTACK,
                UnitActionMenu.WEAPON_SELECT_MENU_SELECTED,
            ),
            sim.selectCallbacks,
            "Attack and weapon select callbacks fire once each",
        )
        assertEquals(1, sim.faceCalls, "face started once")
        assertEquals(1, sim.faceEnds, "face ended once on weapon selection")
        assertEquals(1, sim.panelCalls, "item panel started once")
        assertEquals(listOf(1), sim.panelSlots, "item panel showed slot 1")
        assertEquals(1, sim.resetCalls, "icon graphics reset once")
        assertEquals(listOf(4), sim.paletteCalls, "icon palette 4 loaded")
        assertEquals(1, sim.rowsDrawn.size, "one weapon row drawn")
        assertEquals(1, sim.selectCalls, "target selection started once")
        assertEquals(listOf(sim.units.item(sim.active.unit, 0)), sim.listItems, "equipped weapon")
        assertTrue(sim.frozenHandCount > 0, "frozen hand drawn while tutorial box open")
    }

    private fun dumpTag(run: ReferenceData.Run, step: Int): String {
        val full = "f%05d".format(step)
        return if (run.dumps.containsKey(full)) full else "r%05d".format(step)
    }

    private fun countUsed(t: MenuOverrides): Int =
        (0 until MenuOverrides.MENU_OVERRIDE_MAX).count { t.kind(it) != 0 }

    /** `sMenuOverrides` (16 entries of cmdid u16, kind u16, func u32) from an IWRAM dump. */
    private fun loadTable(iwram: ByteArray): MenuOverrides {
        val t = MenuOverrides()
        for (i in 0 until MenuOverrides.MENU_OVERRIDE_MAX) {
            val b = SMENUOVERRIDES - IWRAM + i * 8
            t.setOverride(i, u16(iwram, b), u16(iwram, b + 2), u32(iwram, b + 4))
        }
        return t
    }

    private fun assertTables(want: MenuOverrides, got: MenuOverrides, at: String) {
        for (i in 0 until MenuOverrides.MENU_OVERRIDE_MAX) {
            assertEquals(want.kind(i), got.kind(i), "$at slot $i kind")
            assertEquals(want.cmdId(i), got.cmdId(i), "$at slot $i cmdid")
            assertEquals(want.func(i), got.func(i), "$at slot $i func")
        }
    }

    private inner class Sim(
        val cached: CachedInputs,
        val seedFrame: Int,
        val vramFrame: Int?,
    ) {
        val data = cached.run
        val names = data.dumps.entries.associate { it.value to it.key }
        val romBytes = cached.romBytes
        val rom = RomView.ofRom(romBytes)
        val procNames = cached.procNames
        val engine = ProcEngine()
        val hw = BgHardware()
        val keys = KeyStatus()
        val sprites = SpriteLayers()
        var clock = 0
        val hand = UiHand(rom, sprites)
        val greenText = GreenText(engine, rom, hw) { clock }
        val units = UnitTable(rom)
        val active = ActiveUnit()
        val itemInfo = ItemInfo(rom)
        val bmSt = BmSt()
        val playSt = PlaySt()
        val map = BmMap(rom, ChapterData(rom), bmSt)
        val loader = UnitLoader(units, rom, { 0 }, RngService(), { false })
        val entityMaps = EntityBmMaps(map, units, playSt)
        val range = AttackRange(map, units, itemInfo, entityMaps, loader)
        val selectTargets = SelectTargets()
        val attackTargets = AttackTargets(
            map, units, itemInfo, range, ByteArray(TRAP_POOL_SIZE), selectTargets,
        )
        val support = SupportReliance(rom, units, playSt) { bmSt.gameStateBits }
        val menuTargets = MenuTargets(attackTargets, entityMaps, units, rom, support)
        val unitMenu = UnitActionMenu(units, active, itemInfo, loader, map, range, hw, bmSt, playSt)
        val view = MoveLimitView(engine, bmSt, map, hw, rom, BmMapRender(bmSt, map, hw))
        val menu: Menu
        val scene: TalkScene
        val itemLine: ItemMenuLine
        val battle: BmBattle
        val panel: MenuItemPanel
        val box: BoxDialogue
        val waitScript = gbafe.proc.ProcScript(
            "gProcScr_TalkWaitForInput",
            listOf(
                gbafe.proc.ProcScripts.mark(5),
                gbafe.proc.ProcScripts.sleep(8),
                gbafe.proc.ProcScripts.repeat(
                    gbafe.proc.ProcFunc {
                        if (keys.newKeys and 0xF3 != 0) engine.breakProc(it)
                    },
                ),
                gbafe.proc.ProcScripts.sleep(1),
                gbafe.proc.ProcScripts.end(),
            ),
        )
        val eventState = EventState()
        val flags = Fe8EventFlags.create()
        val mem = ScriptMemory { a ->
            val o = a - ROM_BASE
            (romBytes[o].toInt() and 0xFF) or ((romBytes[o + 1].toInt() and 0xFF) shl 8)
        }
        val events: EventEngine
        val eventInfos: EventInfos

        val iconTable = ByteArray(ItemIcon.MAX_ICON_COUNT * ItemIcon.ICON_ENTRY_SIZE)
        val iconGfxTable = ByteArray(ItemIcon.MAX_ICON_GFX_COUNT)
        val selectCallbacks = ArrayList<Int>()
        val standInCalls = ArrayList<Int>()
        val items = ArrayList<Pair<Int, Int>>()
        val listItems = ArrayList<Int>()
        val panelSlots = ArrayList<Int>()
        val paletteCalls = ArrayList<Int>()
        val rowsDrawn = ArrayList<Int>()
        var faceCalls = 0
        var faceEnds = 0
        var panelCalls = 0
        var resetCalls = 0
        var selectCalls = 0
        var arrowCalls = 0
        var frozenHandCount = 0
        var frozenHandLastX = -1
        var frozenHandLastY = -1
        lateinit var menuProc: Menu.MenuProc

        init {
            val root = u32(romBytes, 0x0815D488 - ROM_BASE) - ROM_BASE
            val messages = MsgStrings(
                romBytes, MsgHuffman(romBytes, 0x0815A72C - ROM_BASE, root), 0x0815D48C - ROM_BASE,
            )
            scene = TalkScene(
                rom, romBytes, hw, engine, sprites, keys, { clock }, messages, IntConsumer {},
                { playSt.textSpeed }, {}, LcgRng(),
            )
            menu = Menu(
                engine, rom, hw, scene.text, messages, keys, hand, greenText,
                CamMove(engine, bmSt).script,
            )
            menu.hooks.lockGame = { bmSt.lock++ }
            menu.hooks.unlockGame = { if (bmSt.lock > 0) bmSt.lock-- }
            menu.hooks.gameClock = IntSupplier { clock }
            menu.hooks.displayFrozenUiHand = { x, y ->
                frozenHandCount++
                frozenHandLastX = x
                frozenHandLastY = y
            }
            menu.hooks.endFaceById = { slot ->
                faceEnds++
                scene.face.endFaceById(slot)
            }
            view.gameClock = IntSupplier { clock }
            unitMenu.hooks.weaponTargetCount = { unit, item ->
                attackTargets.makeTargetListForWeapon(unit, item)
                attackTargets.targets.getSelectTargetCount()
            }
            unitMenu.hooks.makeTargetListForWeapon = { unit, item ->
                listItems.add(item)
                attackTargets.makeTargetListForWeapon(unit, item)
            }
            unitMenu.hooks.rescueTargetCount = { unit ->
                menuTargets.makeRescueTargetList(unit)
                menuTargets.targets.getSelectTargetCount()
            }
            unitMenu.hooks.takeTargetCount = { unit ->
                menuTargets.makeTakeTargetList(unit)
                menuTargets.targets.getSelectTargetCount()
            }
            unitMenu.hooks.tradeTargetCount = { unit ->
                menuTargets.makeTradeTargetList(unit)
                menuTargets.targets.getSelectTargetCount()
            }
            unitMenu.hooks.talkTargetCount = { unit ->
                menuTargets.makeTalkTargetList(unit)
                menuTargets.targets.getSelectTargetCount()
            }
            unitMenu.hooks.supportTargetCount = { unit ->
                menuTargets.makeTargetListForSupport(unit)
                menuTargets.targets.getSelectTargetCount()
            }
            unitMenu.hooks.unportedUsability = { _, number ->
                standInCalls.add(number)
                Menu.MENU_NOTSHOWN
            }
            unitMenu.hooks.cursorScreenX = { bmSt.cursorTargetX - bmSt.cameraX }
            unitMenu.hooks.startAttackTargetSelection = { selectCalls++ }
            unitMenu.hooks.resetIconGraphics = {
                resetCalls++
                ItemIcon.resetIconGraphics(iconTable, iconGfxTable)
            }
            unitMenu.hooks.loadIconPalettes = IntConsumer { palId ->
                paletteCalls.add(palId)
                ItemIcon.loadIconPalette(hw, rom, 0, palId)
                ItemIcon.loadIconPalette(hw, rom, 1, palId + 1)
            }
            unitMenu.hooks.chapterIndex = IntSupplier { playSt.chapterIndex }
            unitMenu.hooks.startFace = UnitActionMenu.FaceStarter { slot, fid, x, y, disp ->
                faceCalls++
                scene.face.startFace(slot, fid, x, y, disp)
            }
            unitMenu.hooks.setFaceBlinkControlById = UnitActionMenu.BlinkSetter { slot, control ->
                scene.face.setFaceBlinkControlById(slot, control)
            }
            battle = BmBattle(rom, units, loader, playSt, bmSt) { y, x -> map.terrain[y, x] }
            panel = MenuItemPanel(
                engine, units, battle, itemInfo, loader, bmSt, scene.text, messages, hw, rom,
                iconTable, iconGfxTable,
            ) { _, _, _ -> arrowCalls++ }
            unitMenu.hooks.forceMenuItemPanel = UnitActionMenu.PanelStarter { m, u, x, y ->
                panelCalls++
                panel.forceMenuItemPanel(m, u, x, y)
            }
            unitMenu.hooks.updateMenuItemPanel = IntConsumer {
                panelSlots.add(it)
                panel.updateMenuItemPanel(it)
            }
            itemLine = ItemMenuLine(
                scene.text, itemInfo, messages, hw, rom, iconTable, iconGfxTable,
            )
            unitMenu.hooks.drawItemMenuLine = UnitActionMenu.ItemLineDrawer { row, item, ok, at ->
                rowsDrawn.add(at)
                itemLine.drawItemMenuLine(row, item, ok, hw.mapBuffer(0), at)
            }
            unitMenu.hooks.resetTextFont = { scene.text.resetTextFont() }
            unitMenu.hooks.displayMoveRangeGraphics =
                IntConsumer { view.displayMoveRangeGraphics(it) }
            unitMenu.hooks.hideMoveRangeGraphics = { view.hideMoveRangeGraphics() }
            unitMenu.install(menu, rom)
            for (callback in listOf(
                UnitActionMenu.EFFECT_WAIT,
                UnitActionMenu.UNIT_ACTION_MENU_ATTACK,
                UnitActionMenu.WEAPON_SELECT_MENU_SELECTED,
            )) {
                val real = menu.callbacks.getValue(callback)
                menu.callbacks[callback] = Menu.MenuFunc { m, i, d, n ->
                    selectCallbacks.add(callback)
                    real.invoke(m, i, d, n)
                }
            }

            box = BoxDialogue(
                engine, scene.text, messages, newKeys = { keys.newKeys }, view = rom,
                layers = sprites,
            ).also { b ->
                b.hooks.clearAllTalkFlags = scene.talk::clearAllTalkFlags
                b.hooks.startTalkWaitForInput = { p, _, _ ->
                    engine.startBlocking(waitScript, p)
                }
                b.hooks.textDisplaySpeed = { playSt.textSpeed }
                b.hooks.gameClock = { clock }
                b.hooks.applyPalette = { src, palId -> scene.applyPalette(src, palId) }
            }
            val chapters = ChapterData(rom)
            val gfx = ChapterMapGfx(
                rom, chapters, hw, playSt,
                resetText = { scene.text.resetText() },
                loadUiFrameGraphics = { UiFrame.loadUiFrameGraphics(hw, rom, playSt.windowColor) },
                resetIconGraphics = { ItemIcon.resetIconGraphics(iconTable, iconGfxTable) },
                loadIconPalettes = { ItemIcon.loadIconPalettes(hw, rom, it) },
            )
            val baseHost = EventTextTalkHost(
                engine, scene.talk, scene.bubble, scene.face, scene, scene,
                readTextSpeed = { playSt.textSpeed },
                writeTextSpeed = { playSt.textSpeed = it },
                stringFromIndex = scene::stringFromIndex,
                boxDialogue = box,
            )
            val textHost = object : EventTextHost by baseHost {
                override fun boxDialogueExists(): Boolean = engine.find(box.script) != null
                override fun endBoxDialogue() { box.sub808BB74() }
                override fun startBoxDialogue(x: Int, y: Int, msg: Int, flags: Int) {
                    box.startBoxDialogue(x, y, msg)
                    box.setDialogueBoxConfig(flags)
                }
            }
            val eventText = EventText(eventState, mem, textHost)
            val eventHooks = object : EventEngineHooks {
                override fun blendY(): Int = hw.lcd.blendY
                override fun chapterIndex(): Int = playSt.chapterIndex
                override fun lockGame() { bmSt.lock++ }
                override fun freezeMenu() { menu.freezeMenu() }
                override fun resumeGameplay() {
                    if (bmSt.lock > 0) bmSt.lock--
                    menu.resumeMenu()
                }
                override fun resetTextFont() {
                    scene.text.setTextFont(null)
                    scene.text.initSystemTextFont()
                    UiFrame.loadUiFrameGraphics(hw, rom, playSt.windowColor)
                }
                override fun restoreAfterEvent5(mapSpritePalIdOverride: Int) {
                    gfx.readGameSaveCoreGfx()
                    gfx.unpackChapterMapPalette()
                }
                override fun endEventTalk() {
                    textHost.endTalk()
                    textHost.endCgText()
                    textHost.endBoxDialogue()
                }
                override fun eventEndCleanup(proc: EventEngineProc) {
                    eventText.endTextFaces(proc)
                }
            }
            events = EventEngine(engine, eventState, mem, eventHooks)
            EventScrCore(
                eventState, mem, flags = flags, rng = RngService(), playSt = playSt, keys = keys,
                hooks = object : EventScrHooks {
                    override fun tutorialEvent(chapterIndex: Int, index: Int): Int {
                        val group = chapters.getChapterEventDataPointer(chapterIndex)
                        val list = rom.u32(group + TUTORIAL_EVENTS_OFFSET)
                        return if (list == 0) 0 else rom.u32(list + 4 * index)
                    }
                    override fun countRedUnits(): Int = units.countRedUnits()
                    override fun countGreenUnits(): Int = units.countGreenUnits()
                },
            ).registerAll(events)
            eventText.registerOn(events)
            EventMenuOverride(mem) { menu.overrides }.registerOn(events)
            eventInfos = EventInfos(mem, flags, playSt).also { infos ->
                infos.hooks = object : EventInfoHooks {
                    override fun callEvent(script: Int, execType: Int) {
                        events.create(script, execType)
                    }
                    override fun chapterEventGroup(chapter: Int): Int =
                        chapters.getChapterEventDataPointer(chapter)
                }
            }
        }

        fun ewram(frame: Int): ByteArray = data.region(names.getValue(frame), "ewram")

        fun iwram(frame: Int): ByteArray = data.region(names.getValue(frame), "iwram")

        private fun seedBaseState() {
            val e = ewram(seedFrame)
            val iw = iwram(seedFrame)
            units.loadFrom(e)
            bmSt.decode(e, BM_ST - EWRAM)
            playSt.decode(e, PLAY_ST - EWRAM)
            map.initChapterMap(playSt.chapterIndex)
            readPool(e, iw, GBM_MAP_UNIT, map.unit)
            readPool(e, iw, GBM_MAP_TERRAIN, map.terrain)
            readPool(e, iw, GBM_MAP_MOVEMENT, map.movement)
            readPool(e, iw, GBM_MAP_RANGE, map.range)
            readPool(e, iw, GBM_MAP_FOG, map.fog)
            readAction(e, iw)
            keys.readFrom(e, KEY_STATUS - EWRAM)
            keys.ignoreMask = u16(iw, KEY_IGNORED - IWRAM)
            scene.lcg.set(u32(iw, LCG - IWRAM))
            flags.copyIn(iw.copyOfRange(PERMANENT_FLAGS - IWRAM, PERMANENT_FLAGS - IWRAM + 0x30))
            for (bg in 0..3) {
                for (k in 0 until 0x400) {
                    hw.mapBuffer(bg)[k] = u16(e, BG_BUFFERS[bg] - EWRAM + 2 * k).toShort()
                }
            }
            for (i in 0 until BgHardware.PALETTE_COLORS) {
                hw.palette[i] = u16(e, PALETTE - EWRAM + 2 * i).toShort()
            }
            hw.lcd.readFrom(iw, LCD_BUFFER - IWRAM)
            scene.text.initTextFont(null, 0x06001000, 0x80, 0)
            if (vramFrame != null) {
                val vram = data.region(names.getValue(vramFrame), "vram")
                vram.copyInto(hw.vram, 0, 0, minOf(vram.size, hw.vram.size))
            }
            iconTable.fill(0x55)
            iconGfxTable.fill(0x55)
            val table = loadTable(iw)
            for (i in 0 until MenuOverrides.MENU_OVERRIDE_MAX) {
                menu.overrides.setOverride(i, table.cmdId(i), table.kind(i), table.func(i))
            }
            e.copyInto(battle.actor.bytes, 0, GBATTLE_ACTOR - EWRAM, GBATTLE_ACTOR - EWRAM + BattleUnit.SIZE)
            e.copyInto(battle.target.bytes, 0, GBATTLE_TARGET - EWRAM, GBATTLE_TARGET - EWRAM + BattleUnit.SIZE)
            clock = u32(iw, CLOCK - IWRAM)
        }

        fun seedMenuAlreadyStarted() {
            seedBaseState()
            keys.update(data.inputs[seedFrame - 1])
            val proc = menu.startSemiCenteredOrphanMenu(
                Menu.UNIT_ACTION_MENU_DEF, bmSt.cursorTargetX - bmSt.cameraX, 1, 22,
            )
            menuProc = proc.state as Menu.MenuProc
            for (i in 0 until menuProc.itemCount) {
                val item = menuProc.menuItems[i]!!
                items.add(item.itemNumber to item.availability)
            }
        }

        fun seedPreMovement() {
            seedBaseState()
        }

        fun stepMenuOnly(f: Int) {
            if (f > seedFrame) keys.update(data.inputs[f - 1])
            clock = u32(iwram(f), CLOCK - IWRAM)
            sprites.clear()
            for (tree in 0 until 8) engine.run(engine.root(tree))
        }

        fun stepAttackWindow(f: Int) {
            // Two single-frame VBlank overruns shift dumps vs game steps:
            // - f22470 catches BoxDialogueInterpreter_Main mid-call after A at inputs[22469];
            //   f22471 is the completion of that same frame (so no extra step runs at 22471).
            // - f22531 catches gWeaponSelectMenuDef mid-startup (as in WeaponSelectMenuDifferentialTest);
            //   from f22531 onward game step f completes at dump d = f + 1.
            val d = if (f > 22530) f + 1 else f
            if (f != 22471) {
                keys.update(data.inputs[d - 1])
                clock = u32(iwram(d), CLOCK - IWRAM)
                if (f == 22448) {
                    eventInfos.startAfterUnitMovedEvent()
                    scene.text.resetTextFont()
                    val proc = menu.startSemiCenteredOrphanMenu(
                        Menu.UNIT_ACTION_MENU_DEF, bmSt.cursorTargetX - bmSt.cameraX, 1, 22,
                    )
                    menuProc = proc.state as Menu.MenuProc
                    for (i in 0 until menuProc.itemCount) {
                        val item = menuProc.menuItems[i]!!
                        items.add(item.itemNumber to item.availability)
                    }
                    assertEquals(listOf(1 to Menu.MENU_ENABLED), items, "Attack-only item list")
                }
                sprites.clear()
                for (tree in 0 until 8) engine.run(engine.root(tree))
                scene.flushTileMoves()
            }
            compareFrame(f, d)
        }

        private fun compareFrame(f: Int, d: Int) {
            val e = ewram(d)
            val iw = iwram(d)
            val at = "f$f (dump $d)"
            val dump = ProcArrayDump.ofEwram(e, procNames)

            if (f == 22470) {
                // Mid-call overrun: box dialogue page finished in Kotlin while capture is mid-str;
                // WaitForInput is not started in dump 22470 yet, and the unit menu stays frozen.
                val textRow = dump.find("ProcScr_BoxDialogueDrawTextExt")!!
                val textProc = engine.find(box.drawTextExtScript)!!
                val t = textProc.state as BoxDialogueTextState
                assertTrue(textRow.u32(0x2C) < (0x202B156 + t.strPos), "$at mid-call str")
                assertEquals(null, dump.find("gProcScr_TalkWaitForInput"), "$at no wait yet")
                compareMenu(dump, at)
                return
            }

            compareMenu(dump, at)
            compareEventEngine(dump, at)
            compareBoxDialogue(dump, e, at)
            compareView(dump, at)
            compareSelectTargets(e, at)
            // At dump 22560, startAttackTargetSelection (PC-10i) opens BattleForecast and masks A.
            if (d < 22560) {
                assertEquals(u16(iw, KEY_IGNORED - IWRAM), keys.ignoreMask, "$at ignoreMask")
            }

            if (f == 22448) {
                assertTrue(menuProc.state and Menu.MENU_STATE_FROZEN != 0, "$at frozen on start")
                assertEquals(23 * 8, frozenHandLastX, "$at frozen hand x")
                assertEquals(4 * 8, frozenHandLastY, "$at frozen hand y")
                assertEquals(0, playSt.tutorialExecType, "$at cleared tutExecType")
                assertEquals(0, playSt.tutorialCounter, "$at cleared tutCounter")
            }
            if (f in 22448..22525) {
                assertEquals(emptyList<Int>(), selectCallbacks, "$at no menu select while frozen")
                assertEquals(Menu.MENU_STATE_FROZEN or Menu.MENU_STATE_GAMELOCKING, menuProc.state, "$at frozen state")
            }
            if (f == 22524) {
                val wantPs = PlaySt().also { it.decode(e, PLAY_ST - EWRAM) }
                assertEquals(wantPs.tutorialExecType, playSt.tutorialExecType, "$at tutExecType")
                assertEquals(wantPs.tutorialCounter, playSt.tutorialCounter, "$at tutCounter")
            }
            if (f == 22526) {
                assertEquals(Menu.MENU_STATE_GAMELOCKING, menuProc.state, "$at resumed menu state")
                assertEquals(0, scene.text.activeFont.chrCounter, "$at chrCounter reset by EventEngine_OnEnd")
            }
            if (f >= 22531) {
                comparePools(e, iw, at)
                compareTilemaps(e, at)
                compareFace(dump, iw, at)
                val a = ACTION_DATA - EWRAM
                assertEquals(
                    e[a + 0x11].toInt() and 0xFF, active.action.unitActionType, "$at unitActionType",
                )
                assertEquals(
                    e[a + 0x12].toInt() and 0xFF, active.action.itemSlotIndex, "$at itemSlotIndex",
                )
                compareActiveUnit(e, iw, at)
                if (d == 22532 || d == 22559) compareIcons(e, at)
                if (d < 22560) {
                    assertEquals(1, faceCalls, "$at face started")
                    comparePanel(dump, e, at)
                }
            } else {
                compareTilemaps(e, at)
            }
            compareVram(d)
        }

        private fun compareEventEngine(dump: ProcArrayDump, at: String) {
            val original = dump.find("ProcScr_StdEventEngine")
            val mine = engine.find(events.stdScript)
            assertEquals(original != null, mine != null, "$at StdEventEngine exists")
            if (original == null) return
            val s = mine!!.state as EventEngineProc
            assertEquals(original.scrCur, mine.scrCur, "$at StdEventEngine scrCur")
            assertEquals(original.u32(0x38), s.pEventCurrent, "$at pEventCurrent")
            assertEquals(original.u16(0x3C), s.evStateBits, "$at evStateBits")
            assertEquals(original.u8(0x41), s.execType, "$at execType")
            assertEquals(original.u8(0x42), s.activeTextType, "$at activeTextType")
        }

        private fun compareBoxDialogue(dump: ProcArrayDump, e: ByteArray, at: String) {
            val boxRow = dump.find("gProcScr_BoxDialogue")
            val boxProc = engine.find(box.script)
            assertEquals(boxRow != null, boxProc != null, "$at gProcScr_BoxDialogue")
            if (boxRow != null && boxProc != null) {
                assertEquals(boxRow.scrCur, boxProc.scrCur, "$at BoxDialogue scrCur")
            }
            assertEquals(
                dump.find("ProcScr_TalkBoxIdle") != null,
                engine.find(box.talkBoxIdleScript) != null,
                "$at TalkBoxIdle",
            )
            assertEquals(
                dump.find("gUnknown_08A01800") != null,
                engine.find(box.unknown08A01800Script) != null,
                "$at 08A01800",
            )
            val mergeRow = dump.find("ProcScr_MergeBoxDialogue")
            val mergeProc = engine.find(box.mergeScript)
            assertEquals(mergeRow != null, mergeProc != null, "$at MergeBoxDialogue")
            if (mergeRow != null && mergeProc != null) {
                assertEquals(mergeRow.scrCur, mergeProc.scrCur, "$at merge scrCur")
                val s = mergeProc.state as HelpBoxState
                assertEquals(
                    mergeRow.u16(0x48).toShort().toInt(), s.timer, "$at merge timer",
                )
            }
            val textRow = dump.find("ProcScr_BoxDialogueDrawTextExt")
            val textProc = engine.find(box.drawTextExtScript)
            assertEquals(textRow != null, textProc != null, "$at BoxDialogueDrawTextExt")
            if (textRow != null && textProc != null) {
                assertEquals(textRow.scrCur, textProc.scrCur, "$at DrawTextExt scrCur")
                val t = textProc.state as BoxDialogueTextState
                assertEquals(textRow.u16(0x48), t.currentLine, "$at text line")
                assertEquals(textRow.u16(0x4E), t.unk4e, "$at text unk4e")
                // x_offset is stale proc memory on the start frame before sub_808B09C runs.
                if (textRow.scrCur > 1) {
                    assertEquals(textRow.u8(0x52), t.xOffset, "$at text xOffset")
                }
            }
            val waitRow = dump.find("gProcScr_TalkWaitForInput")
            val waitProc = engine.find(waitScript)
            assertEquals(waitRow != null, waitProc != null, "$at TalkWaitForInput")
            if (waitRow != null && waitProc != null) {
                assertEquals(waitRow.scrCur, waitProc.scrCur, "$at WaitForInput scrCur")
            }
            if (boxRow != null) {
                assertEquals(
                    u16(e, GBOX_DIALOGUE_CONF + 0x42 - EWRAM),
                    box.getDialogueBoxConfig(),
                    "$at dialogueBoxConfig",
                )
            }
        }

        private fun compareSelectTargets(e: ByteArray, at: String) {
            val wantCount = e[SELECT_TARGET_COUNT - EWRAM].toInt() and 0xFF
            assertEquals(wantCount, selectTargets.getSelectTargetCount(), "$at sSelectTargetCount")
            assertEquals(
                u16(e, SELECT_TARGET_ROOT - EWRAM).toShort().toInt(),
                selectTargets.rootX,
                "$at rootX",
            )
            assertEquals(
                u16(e, SELECT_TARGET_ROOT + 2 - EWRAM).toShort().toInt(),
                selectTargets.rootY,
                "$at rootY",
            )
            for (i in 0 until wantCount) {
                val base = SELECT_TARGET_LIST - EWRAM + i * 8
                val t = selectTargets.getTarget(i)
                assertEquals(e[base].toInt(), t.x, "$at target $i x")
                assertEquals(e[base + 1].toInt(), t.y, "$at target $i y")
                assertEquals(e[base + 2].toInt(), t.uid, "$at target $i uid")
                assertEquals(e[base + 3].toInt(), t.extra, "$at target $i extra")
            }
        }

        private fun compareActiveUnit(e: ByteArray, iw: ByteArray, at: String) {
            val unitAt = units.unitOffset(active.unit)
            val dumpAt = u32(iw, GACTIVEUNIT - IWRAM) - EWRAM
            for (k in 0 until UNIT_SIZE) {
                assertEquals(
                    e[dumpAt + k], units.bytes[unitAt + k], "$at unit byte 0x${k.toString(16)}",
                )
            }
        }

        fun compareMenu(
            dump: ProcArrayDump,
            at: String,
            compareRuntimeFields: Boolean = true,
        ) {
            val original = dump.find(MENU_SCRIPT)
            val mine = engine.find(menu.menuScript)
            assertEquals(original != null, mine != null, "$at menu proc exists")
            if (original == null) return
            val m = mine!!.state as Menu.MenuProc
            assertEquals(original.u8(0x60), m.itemCount, "$at itemCount")
            for (k in 0..3) {
                val got = when (k) {
                    0 -> m.rect.x
                    1 -> m.rect.y
                    2 -> m.rect.w
                    else -> m.rect.h
                }
                assertEquals(original.u8(0x2C + k).toByte().toInt(), got, "$at menu rect $k")
            }
            assertEquals(original.u32(0x30), m.def, "$at menu def")
            if (compareRuntimeFields) {
                assertEquals(original.u8(0x61), m.itemCurrent, "$at itemCurrent")
                assertEquals(original.u8(0x62), m.itemPrevious, "$at itemPrevious")
                assertEquals(original.u8(0x63), m.state, "$at menu state")
                assertEquals(original.u8(0x64) and 3, m.backBg, "$at backBg")
                assertEquals((original.u8(0x64) shr 2) and 3, m.frontBg, "$at frontBg")
                assertEquals(original.u16(0x66), m.tileref, "$at tileref")
            }
            for (i in 0 until m.itemCount) {
                val o = dump.Proc(procSlot(original.u32(0x34 + 4 * i)))
                val item = m.menuItems[i]!!
                assertEquals(o.u32(0x30), item.def, "$at item $i def")
                assertEquals(o.u8(0x3C), item.itemNumber, "$at item $i number")
                assertEquals(o.u8(0x3D), item.availability, "$at item $i availability")
                assertEquals(o.u16(0x2A), item.xTile, "$at item $i x")
                assertEquals(o.u16(0x2C), item.yTile, "$at item $i y")
            }
        }

        private fun compareView(dump: ProcArrayDump, at: String) {
            val original = dump.find("sProcScr_MoveLimitView")
            val mine = engine.find(view.viewScript)
            assertEquals(original != null, mine != null, "$at range view exists")
            if (original == null) return
            assertEquals(
                original.u16(0x4A), (mine!!.state as MoveLimitView.State).flags,
                "$at range view flags",
            )
        }

        private fun compareFace(dump: ProcArrayDump, iw: ByteArray, at: String) {
            val original = dump.findAll(FACE_SCRIPT)
            val mine = scene.face.gFaces[0]
            assertEquals(original.size, if (mine != null) 1 else 0, "$at face count")
            assertEquals(u32(iw, LCG - IWRAM), scene.lcg.value, "$at random number generator")
            if (mine == null) return
            val face = original[0]
            val state = mine.state as FaceState
            assertEquals(face.u16(0x30), state.displayBits, "$at face display bits")
            assertEquals(face.u16(0x34), state.xPos, "$at face x")
            assertEquals(face.u16(0x36), state.yPos, "$at face y")
            assertEquals(face.u16(0x3C), state.oam2, "$at face oam2")
            assertEquals(face.u16(0x3E), state.faceId, "$at face portrait")
            assertEquals(face.u8(0x40), state.faceSlot, "$at face slot")
            assertEquals(face.u8(0x41), state.spriteLayer, "$at face sprite layer")
            val blink = dump.findAll(BLINK_SCRIPT).first { it.u32(0x2C) == face.address }
            val blinkProc = state.pBlinkProc!!
            val actual = blinkProc.state as FaceBlinkState
            assertEquals(blink.u16(0x30), actual.blinkControl, "$at blink control")
            assertEquals(blink.u16(0x32), actual.unk32, "$at blink unk32")
            assertEquals(blink.u32(0x38), actual.unk38, "$at blink interval")
            assertEquals(blink.scrCur, blinkProc.scrCur, "$at blink script position")
        }

        private fun comparePanel(dump: ProcArrayDump, e: ByteArray, at: String) {
            val original = dump.find(PANEL_SCRIPT)!!
            val mine = engine.find(panel.script)
            assertEquals(true, mine != null, "$at item panel proc")
            val state = mine!!.state as MenuItemPanel.State
            assertEquals(
                original.u32(0x2C), UnitTable.BLUE_ADDRESS + state.unitOffset, "$at panel unit",
            )
            assertEquals(original.u8(0x30), state.x, "$at panel x")
            assertEquals(original.u8(0x31), state.y, "$at panel y")
            assertEquals(original.u8(0x32), state.iconPalIndex, "$at panel icon palette")
            assertEquals(original.u8(0x33).toByte().toInt(), state.itemSlotIndex, "$at panel slot")
            assertEquals(original.u8(0x64) != 0, state.drawArrow, "$at panel draw_arrow")
            // ForceMenuItemPanel initialises text strips 0..2; entries 3..5 remain stale proc memory.
            for (i in 0 until 3) {
                val o = 0x34 + 8 * i
                val t = state.text[i]
                assertEquals(original.u16(o), t.chrPosition, "$at panel text $i chr position")
                assertEquals(original.u8(o + 2), t.x, "$at panel text $i x")
                assertEquals(original.u8(o + 3), t.colorId, "$at panel text $i colour")
                assertEquals(original.u8(o + 4), t.tileWidth, "$at panel text $i tile width")
                assertEquals(original.u8(o + 5) != 0, t.dbEnabled, "$at panel text $i db")
                assertEquals(original.u8(o + 6), t.dbId, "$at panel text $i buffer half")
            }
            for ((bu, address) in listOf(
                battle.actor to GBATTLE_ACTOR, battle.target to GBATTLE_TARGET,
            )) {
                for (i in 0 until BattleUnit.SIZE) {
                    assertEquals(
                        e[address - EWRAM + i], bu.bytes[i], "$at battle unit $address+$i",
                    )
                }
            }
        }

        private fun comparePools(e: ByteArray, iw: ByteArray, at: String) {
            val want = BmMap(rom, ChapterData(rom), bmSt)
                .also { it.initChapterMap(playSt.chapterIndex) }
            readPool(e, iw, GBM_MAP_MOVEMENT, want.movement)
            readPool(e, iw, GBM_MAP_RANGE, want.range)
            for (y in 0 until map.sizeY) {
                for (x in 0 until map.sizeX) {
                    assertEquals(
                        want.movement[y, x], map.movement[y, x], "$at movement map ($x,$y)",
                    )
                    assertEquals(want.range[y, x], map.range[y, x], "$at range map ($x,$y)")
                }
            }
        }

        private fun compareTilemaps(e: ByteArray, at: String) {
            for (bg in 0..3) {
                for (k in 0 until 0x400) {
                    assertEquals(
                        u16(e, BG_BUFFERS[bg] - EWRAM + 2 * k),
                        hw.mapBuffer(bg)[k].toInt() and 0xFFFF,
                        "$at BG$bg[$k] (x=${k % 32}, y=${k / 32})",
                    )
                }
            }
        }

        private fun compareIcons(e: ByteArray, at: String) {
            for (k in 0 until ItemIcon.MAX_ICON_COUNT * ItemIcon.ICON_ENTRY_SIZE) {
                assertEquals(
                    e[DRAWN_ICONS - EWRAM + k], iconTable[k], "$at DrawnIconLookupTable[$k]",
                )
            }
            for (k in 0 until ItemIcon.MAX_ICON_GFX_COUNT) {
                assertEquals(
                    e[ICON_GFX_IDS - EWRAM + k], iconGfxTable[k], "$at IconGFXIDLookupTable[$k]",
                )
            }
            for (k in 0x40 until 0x60) {
                assertEquals(
                    u16(e, PALETTE - EWRAM + 2 * k), hw.palette[k].toInt() and 0xFFFF,
                    "$at icon palette colour 0x${k.toString(16)}",
                )
            }
        }

        private fun compareVram(d: Int) {
            if (!names.getValue(d).startsWith("f")) return
            val dump = data.region(names.getValue(d), "vram")
            val at = "dump $d VRAM"
            val counter = scene.text.activeFont.chrCounter
            for (slot in 0 until counter) {
                for (k in 0 until 0x40) {
                    val a = 0x1000 + slot * 0x40 + k
                    assertEquals(dump[a], hw.vram[a], "$at text slot $slot byte $k")
                }
            }
            if (scene.face.gFaces[0] != null) {
                val tiles = 0x10000 + scene.face.tileOffsetOf(0)
                for (row in 0 until FACE_TILE_ROWS) {
                    for (k in 0 until FACE_TILE_ROW_BYTES) {
                        val a = tiles + row * 0x400 + k
                        assertEquals(dump[a], hw.vram[a], "$at face tile byte 0x${a.toString(16)}")
                    }
                }
                val pal = data.region(names.getValue(d), "pal")
                val from = (scene.face.paletteIdOf(0) + 0x10) * 32
                for (k in 0 until 32) {
                    assertEquals(pal[from + k], hw.palette[(from + k) / 2].let {
                        (if (k % 2 == 0) it.toInt() else it.toInt() shr 8).toByte()
                    }, "$at face palette byte $k")
                }
            }
            for (slot in 0 until ItemIcon.MAX_ICON_GFX_COUNT) {
                if (iconGfxTable[slot].toInt() == 0 || iconGfxTable[slot].toInt() == 0x55) continue
                val from = (0x20 * ItemIcon.getIconGfxTileIndex(slot + 1)) and 0x1FFE0
                for (a in from until from + ItemIcon.ICON_BYTES) {
                    assertEquals(
                        dump[a], hw.vram[a], "$at icon slot $slot byte 0x${a.toString(16)}",
                    )
                }
            }
        }

        private fun readPool(e: ByteArray, iw: ByteArray, handle: Int, pool: BmMap.Pool) {
            fun byte(address: Int) =
                (if (address >= IWRAM) iw[address - IWRAM] else e[address - EWRAM]).toInt() and 0xFF
            fun mem32(address: Int) = byte(address) or (byte(address + 1) shl 8) or
                (byte(address + 2) shl 16) or (byte(address + 3) shl 24)
            val first = mem32(mem32(handle) - 8)
            for (y in -2 until map.sizeY + 2) {
                for (x in 0 until map.sizeX + 2) {
                    pool[y, x] = byte(first + (y + 2) * (map.sizeX + 2) + x)
                }
            }
        }

        fun readAction(e: ByteArray, iw: ByteArray) {
            val pointer = u32(iw, GACTIVEUNIT - IWRAM)
            active.unit = if (pointer == 0) 0 else {
                units.bytes[pointer - UnitTable.BLUE_ADDRESS + 0x0B].toInt() and 0xFF
            }
            val a = ACTION_DATA - EWRAM
            active.action.subjectIndex = e[a + 0x0C].toInt() and 0xFF
            active.action.targetIndex = e[a + 0x0D].toInt() and 0xFF
            active.action.xMove = e[a + 0x0E].toInt() and 0xFF
            active.action.yMove = e[a + 0x0F].toInt() and 0xFF
            active.action.moveCount = e[a + 0x10].toInt() and 0xFF
            active.action.unitActionType = e[a + 0x11].toInt() and 0xFF
            active.action.itemSlotIndex = e[a + 0x12].toInt() and 0xFF
        }

        fun compareActionEnded(frame: Int) {
            val e = ewram(frame)
            val a = ACTION_DATA - EWRAM
            val at = "f$frame gActionData"
            assertEquals(e[a + 0x0C].toInt() and 0xFF, active.action.subjectIndex, "$at subject")
            assertEquals(e[a + 0x0D].toInt() and 0xFF, active.action.targetIndex, "$at target")
            assertEquals(e[a + 0x0E].toInt() and 0xFF, active.action.xMove, "$at xMove")
            assertEquals(e[a + 0x0F].toInt() and 0xFF, active.action.yMove, "$at yMove")
            assertEquals(e[a + 0x10].toInt() and 0xFF, active.action.moveCount, "$at moveCount")
            assertEquals(
                e[a + 0x11].toInt() and 0xFF, active.action.unitActionType, "$at unitActionType",
            )
            assertNull(ProcArrayDump.ofEwram(e).find(MENU_SCRIPT), "$at menu proc ended")
            assertNull(engine.find(menu.menuScript), "mine menu proc ended")
        }

        fun procSlot(address: Int): Int =
            (address - ProcArrayDump.ARRAY_ADDRESS) / ProcArrayDump.PROC_SIZE
    }

    private companion object {
        const val RUN = "ram_trace_newgame_easy"
        const val EWRAM = 0x02000000
        const val IWRAM = 0x03000000
        const val ROM_BASE = 0x08000000
        const val KEY_STATUS = 0x02024CC0
        const val KEY_IGNORED = 0x03000010
        const val BM_ST = 0x0202BCB0
        const val PLAY_ST = 0x0202BCF0
        const val CLOCK = 0x03000014
        const val ACTION_DATA = 0x0203A958
        const val GACTIVEUNIT = 0x03004E50
        const val MENU_SCRIPT = 0x085B64D0
        const val SMENUOVERRIDES = 0x03001870
        const val PERMANENT_FLAGS = 0x03005250
        const val PALETTE = 0x020228A8
        const val LCD_BUFFER = 0x03003080
        const val DRAWN_ICONS = 0x02026A90
        const val ICON_GFX_IDS = 0x02026E10
        const val TRAP_POOL_SIZE = 0x200
        const val GBM_MAP_UNIT = 0x0202E4D8
        const val GBM_MAP_TERRAIN = 0x0202E4DC
        const val GBM_MAP_MOVEMENT = 0x0202E4E0
        const val GBM_MAP_RANGE = 0x0202E4E4
        const val GBM_MAP_FOG = 0x0202E4E8
        const val SELECT_TARGET_ROOT = 0x0203DDE8
        const val SELECT_TARGET_LIST = 0x0203DDEC
        const val SELECT_TARGET_COUNT = 0x0203E0EC
        const val GBOX_DIALOGUE_CONF = 0x0203E7E8
        const val FACE_SCRIPT = 0x08591154
        const val BLINK_SCRIPT = 0x08591264
        const val LCG = 0x03000008
        const val PANEL_SCRIPT = 0x0859AE88
        const val UNIT_SIZE = 0x48
        const val GBATTLE_ACTOR = 0x0203A4EC
        const val GBATTLE_TARGET = 0x0203A56C
        const val FACE_TILE_ROWS = 6
        const val FACE_TILE_ROW_BYTES = 12 * 0x20
        const val TUTORIAL_EVENTS_OFFSET = 0x1C
        val BG_BUFFERS = intArrayOf(0x02022CA8, 0x020234A8, 0x02023CA8, 0x020244A8)

        /** `EvtOverrideUnitMenu` command word: `EV_CMD_MENUOVERRIDE` (0x3D), length 2, sub 0. */
        const val EVT_MENUOVERRIDE_WORD = 0x3D20

        /** Every `EVENT_MENUOVERRIDE_*` bit of the unit menu except `EVENT_MENUOVERRIDE_WAIT`. */
        const val WAIT_ONLY_MASK = 0xFFFB

        /** Every unit menu bit except `EVENT_MENUOVERRIDE_ATTACK`. */
        const val ATTACK_ONLY_MASK = 0xFFFE

        /** Item number of Wait in `gUnitActionMenuItems`. */
        const val WAIT_ITEM_NUMBER = 28

        fun u16(b: ByteArray, at: Int) =
            (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

        fun u32(b: ByteArray, at: Int) = u16(b, at) or (u16(b, at + 2) shl 16)
    }
}
