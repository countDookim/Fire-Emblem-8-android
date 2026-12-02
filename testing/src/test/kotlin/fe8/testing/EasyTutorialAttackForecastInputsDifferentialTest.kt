package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.AttackMapSelect
import fe8.game.bm.AttackRange
import fe8.game.bm.AttackTargets
import fe8.game.bm.BattleForecast
import fe8.game.bm.BattleGenerate
import fe8.game.bm.BattleStats
import fe8.game.bm.BattleUnit
import fe8.game.bm.BmBattle
import fe8.game.bm.BmMap
import fe8.game.bm.BmMapRender
import fe8.game.bm.BmSt
import fe8.game.bm.CamMove
import fe8.game.bm.ChapterData
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.CombatAction
import fe8.game.bm.EntityBmMaps
import fe8.game.bm.ItemInfo
import fe8.game.bm.ItemMenuLine
import fe8.game.bm.MapCursor
import fe8.game.bm.MenuItemPanel
import fe8.game.bm.MenuTargets
import fe8.game.bm.MoveLimitView
import fe8.game.bm.MovementMap
import fe8.game.bm.Mu
import fe8.game.bm.MuHooks
import fe8.game.bm.MuProc
import fe8.game.bm.MuUnit
import fe8.game.bm.PathArrow
import fe8.game.bm.PlaySt
import fe8.game.bm.PlayerPhase
import fe8.game.bm.SelectTargets
import fe8.game.bm.SupportReliance
import fe8.game.bm.TargetSelection
import fe8.game.bm.UnitActionMenu
import fe8.game.bm.UnitFacing
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.event.EventAsmCall
import fe8.game.event.EventConst.EV_STATE_SKIPPING
import fe8.game.event.EventEngine
import fe8.game.event.EventEngineHooks
import fe8.game.event.EventEngineProc
import fe8.game.event.EventInfoHooks
import fe8.game.event.EventInfos
import fe8.game.event.EventMenuOverride
import fe8.game.event.EventScrCore
import fe8.game.event.EventScrHooks
import fe8.game.event.EventState
import fe8.game.event.EventText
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
import gba.testkit.GbaMem
import gba.testkit.RamSymbols
import gba.testkit.ReferenceData
import gbafe.core.mechanics.Mechanics
import gbafe.core.rng.LcgRng
import gbafe.core.rng.RngService
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcBoolFunc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.render.BgHardware
import gbafe.render.LcdControl
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * `PC-10u` against `ram_trace_easy_attack_forecast_inputs`: per-frame differential verification
 * across `f22435..22914` covering:
 *
 * 1. Attack-only `sProc_Menu` (`f22448..22580`), `Tutorial5`/`Tutorial6`, masked `B`/`START`/`R`,
 *    clamped `UP`/`DOWN`, and `A` opening `gWeaponSelectMenuDef`.
 * 2. Weapon select menu (`f22580..22650`, Rapier), masked `B`/`START`/`R`, clamped `UP`/`DOWN`,
 *    and `A` opening `gProcScr_TargetSelection` + `gProcScr_BKSEL` (`0x010A -> 0x010B`).
 * 3. `BKSEL` slide-in `A` mask (`f22653`) and `Tutorial7` `BoxDialogue` (`f22656..22826`),
 *    `R` ignore (`f22690`), `LEFT`/`RIGHT`/`A` page advance while `EventEngineExists` holds `A`,
 *    and `START` skip (`f22820..22826`).
 * 4. Live forecast (`f22826..22914`, `0x010A`), masked `B`/`START`/`R`, single-target `d-pad`
 *    no-op (`LEFT`/`RIGHT`/`UP`/`DOWN`), and `A` confirming target into `sProcScr_CombatAction`.
 *
 * Frame stepping uses `gbmst.u8(step - 1, 0) != 0` (`gBmSt.main_loop_ended`) to skip VBlank
 * overrun frames and `gbmst.u8(step, 0) == 0` to detect mid-call overrun snapshots dynamically.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class EasyTutorialAttackForecastInputsDifferentialTest {
    private var shared: Cached? = null
    private var loaded = false

    private class Cached(
        val run: ReferenceData.Run,
        val romBytes: ByteArray,
        val procNames: Map<Int, String>,
        val trace: EventTrace,
    )

    /** Releases cached trace and ROM buffers after all tests in this class complete. */
    @AfterAll
    fun release() {
        shared = null
        loaded = false
    }

    private fun cached(): Cached {
        if (!loaded) {
            val ref = ReferenceData.fromEnvironment()
            val romFile = File(
                System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
                "baserom.gba",
            )
            val names = ProcArrayDump.romNames()
            if (ref.available && romFile.isFile && names.isNotEmpty()) {
                val run = ref.run(RUN)
                val trace = EventTrace.prologue(ref, RUN)
                if (trace != null && run.hasWatch("keys") && run.hasWatch("gbmst")) {
                    shared = Cached(run, romFile.readBytes(), names, trace)
                }
            }
            loaded = true
        }
        val c = shared
        assumeTrue(c != null, "mGBA reference data, ROM, or nm file not present")
        return c!!
    }

    @Test
    @VerifiesPort(
        "UpdateKeyStatus", "_UpdateKeyStatus", "SetKeyStatus_IgnoreMask",
        "Event3D_MenuOverride", "OverriddenMenuAvailability", "AttackCommandUsability",
        "Menu_OnIdle", "ProcessMenuDpadInput", "ProcessMenuSelectInput",
        "UnitActionMenu_Attack", "StartUnitWeaponSelect", "WeaponSelectMenu_IsAvailable",
        "WeaponSelectMenu_Draw", "WeaponSelectMenu_SwitchIn", "WeaponSelectMenu_Selected",
        "NewTargetSelection", "TargetSelection_Loop", "TargetSelection_HandleMoveInput",
        "TargetSelection_HandleSelectInput", "EndTargetSelection",
        "AttackMapSelect_SwitchIn", "AttackMapSelect_Select", "AttackMapSelect_End",
        "NewBattleForecast", "BattleForecast_OnNewBattle", "BattleForecast_LoopSlideIn",
        "BattleForecast_LoopDisplay", "TriggerBattleForcastToturialEvent",
        "MapEventEngineExists_", "EventEngineExists", "EventEngine_CanStartSkip",
        "EventEngine_StartSkip", "TalkWaitForInput_OnIdle",
        "sub_808A87C", "sub_808BB74", "ActionCombat",
    )
    fun `attack forecast inputs f22435 to f22914 match capture per frame`() {
        val sim = ForecastSim(cached())
        sim.runRange(22435..22914)

        // Phase 1: Attack-only sProc_Menu (f22448..22580)
        assertTrue(sim.tutorial5SetOverridesAt22441, "Tutorial5 rebuilt overrides to Attack-only at f22441")
        assertTrue(sim.attackMenuOpenedAt22448, "Attack-only menu opened frozen at f22448")
        assertEquals(0x010A, sim.ignoreMaskAt[22524], "Tutorial6 set R|START|B mask at f22524")
        assertTrue(sim.tutorial6EndedAt22526, "Tutorial6 ended and resumed menu at f22526")
        assertTrue(sim.attackMenuMaskedAt[22530] == true, "B masked at f22530")
        assertTrue(sim.attackMenuMaskedAt[22540] == true, "START masked at f22540")
        assertTrue(sim.attackMenuMaskedAt[22550] == true, "R masked at f22550")
        assertEquals(0, sim.attackMenuCursorAt[22560], "UP kept cursor 0 at f22560")
        assertEquals(0, sim.attackMenuCursorAt[22570], "DOWN kept cursor 0 at f22570")
        assertTrue(sim.weaponMenuOpenedAt22580, "A opened gWeaponSelectMenuDef at f22580")

        // Phase 2: Weapon select menu (f22580..22650)
        assertTrue(sim.weaponMenuMaskedAt[22600] == true, "weapon menu B masked at f22600")
        assertTrue(sim.weaponMenuMaskedAt[22610] == true, "weapon menu START masked at f22610")
        assertTrue(sim.weaponMenuMaskedAt[22620] == true, "weapon menu R masked at f22620")
        assertEquals(0, sim.weaponMenuCursorAt[22630], "weapon menu UP kept cursor 0 at f22630")
        assertEquals(0, sim.weaponMenuCursorAt[22640], "weapon menu DOWN kept cursor 0 at f22640")
        assertTrue(sim.targetSelOpenedAt22650, "A opened TargetSelection and BKSEL at f22650")
        assertEquals(0x010B, sim.ignoreMaskAt[22650], "NewBattleForecast masked A at f22650")

        // Phase 3: BKSEL slide-in & Tutorial7 (f22650..22826)
        assertTrue(sim.slideInAMaskedAt22653, "A at f22653 masked during BKSEL slide-in")
        assertTrue(sim.tutorial7StartedAt22656, "TriggerBattleForcastToturialEvent cleared A and started Tutorial7 at f22656")
        assertEquals(0x0100, sim.ignoreMaskAt[22657], "Tutorial7 set IGNORE_KEYS(R) at f22657")
        assertTrue(sim.tutorial7RIgnoredAt22690, "Tutorial7 ignored R at f22690")
        assertTrue(sim.tutorial7LeftDismissedAt22700, "Tutorial7 LEFT dismissed page 1 at f22700")
        assertTrue(sim.tutorial7RightAdvancedAt22760, "Tutorial7 RIGHT advanced box at f22760")
        assertTrue(sim.tutorial7SkippedAt22820, "START skipped Tutorial7 at f22820")
        assertTrue(sim.tutorial7BoxGoneAt22821, "Tutorial7 BoxDialogue gone at f22821")
        assertEquals(0x010A, sim.ignoreMaskAt[22823], "Tutorial7 restored 0x010A mask at f22823")
        assertTrue(sim.tutorial7EndedAt22826, "Tutorial7 StdEventEngine gone at f22826")
        assertEquals(0, sim.tutorial7CloseSoundCount, "START skip bypassed Tutorial7 close SFX")

        // Phase 4: Live forecast & confirm (f22826..22914)
        assertTrue(sim.liveForecastMaskedAt[22840] == true, "live forecast B masked at f22840")
        assertTrue(sim.liveForecastMaskedAt[22850] == true, "live forecast START masked at f22850")
        assertTrue(sim.liveForecastMaskedAt[22860] == true, "live forecast R masked at f22860")
        for (dpadStep in listOf(22870, 22880, 22890, 22900)) {
            assertTrue(
                sim.liveForecastDpadKeptTargetAt[dpadStep] == true,
                "single target unchanged on d-pad at f$dpadStep",
            )
        }
        assertEquals(0, sim.switchOutCount, "single-target d-pad never called onSwitchOut")
        assertEquals(1, sim.switchInCount, "onSwitchIn ran only once on selection init")
        assertFalse(sim.sounds.contains(SONG_CURSOR_LR), "single-target d-pad played no switch sound")
        assertTrue(sim.targetConfirmedAt22910, "A confirmed target and ended TargetSelection/BKSEL at f22910")
        assertTrue(sim.combatStartedAt22914, "sProcScr_CombatAction started at f22914")
    }

    @Test
    @VerifiesPort("AttackMapSelect_Select", "EventEngineExists")
    fun `Fe8Boot wiring ignores A in AttackMapSelect while StdEventEngine is active`() {
        val c = cached()
        val run = c.run
        val sym = RamSymbols.fromEnvironment()
        val rom = RomView.ofRom(c.romBytes)
        var rawKeys = 0
        val boot = Fe8Boot(rom, { rawKeys }, RngService())
        boot.bmapMain

        // Seed from r22684 (TargetSelection + BKSEL open, Tutorial7 StdEventEngine active).
        val ew = run.region("r22684", "ewram")
        val iw = run.region("r22684", "iwram")
        boot.units.loadFrom(ew)
        boot.control.playSt.decode(ew, sym["gPlaySt"].address - GbaMem.EWRAM)
        boot.loop.bmSt.decode(ew, sym["gBmSt"].address - GbaMem.EWRAM)
        boot.battleBmMap.initChapterMap(boot.control.playSt.chapterIndex)
        EntityBmMaps(boot.battleBmMap, boot.units, boot.control.playSt).refreshEntityBmMaps()
        boot.flags.copyIn(iw, sym["gPermanentFlagBits"].address - GbaMem.IWRAM)
        boot.keys.ignoreMask = 0x0100

        val wiringField = Fe8Boot::class.java.getDeclaredField("playerWiring").apply { isAccessible = true }
        val wiring = wiringField.get(boot)!!
        val eirika = boot.units.getUnitFromCharId(1)
        val enemy = boot.battleBmMap.unit[5, 5]
        // Set active unit and action data on Fe8Boot's battle map state.
        val activeField = Fe8Boot::class.java.getDeclaredField("activeUnit").apply { isAccessible = true }
        val active = activeField.get(boot) as ActiveUnit
        active.unit = eirika
        active.unitId = eirika
        active.action.subjectIndex = eirika
        active.action.itemSlotIndex = 0
        active.action.unitActionType = 0

        // Populate target list with the single adjacent soldier via wiring's unitMenu hook.
        val unitMenuField = wiring.javaClass.getDeclaredField("unitMenu").apply { isAccessible = true }
        val unitMenu = unitMenuField.get(wiring) as UnitActionMenu
        unitMenu.hooks.makeTargetListForWeapon(eirika, boot.units.item(eirika, 0))
        unitMenu.hooks.startAttackTargetSelection()

        // Start a yielding event engine (simulating Tutorial7 active).
        val evProc = boot.eventEngine.create(0x089EF53C, 1)
        assertTrue(boot.eventEngine.eventEngineExists(), "StdEventEngine active")

        // Run one frame with A pressed while StdEventEngine exists: TargetSelection must stay open.
        rawKeys = 0x0001
        boot.keys.update(rawKeys)
        boot.engine.run(boot.engine.root(3))
        val targetSelField = wiring.javaClass.getDeclaredField("targetSelection").apply { isAccessible = true }
        val targetSelection = targetSelField.get(wiring) as TargetSelection
        assertNotNull(boot.engine.find(targetSelection.script), "TargetSelection stays open when event runs")
        assertEquals(0, active.action.unitActionType, "action type stays 0 while event runs")

        // End StdEventEngine (leaving ignoreMask = 0x010A): pressing A must now confirm combat.
        boot.engine.end(evProc.proc)
        assertFalse(boot.eventEngine.eventEngineExists(), "StdEventEngine ended")
        boot.keys.ignoreMask = 0x010A
        boot.keys.update(0)
        boot.keys.update(0x0001)
        boot.engine.run(boot.engine.root(3))
        assertNull(boot.engine.find(targetSelection.script), "TargetSelection ends on A once event ends")
        assertEquals(2, active.action.unitActionType, "UNIT_ACTION_COMBAT set on A once event ends")
        assertEquals(enemy, active.action.targetIndex, "targetIndex set to enemy once event ends")
    }

    private inner class ForecastSim(private val c: Cached) {
        val run = c.run
        val romBytes = c.romBytes
        val rom = RomView.ofRom(romBytes)
        val gbmst = run.watch("gbmst")
        val keysWatch = run.watch("keys")
        val ignWatch = run.watch("ignkeys")
        val procsWatch = run.watch("procs")
        val playStWatch = run.watch("gplayst")
        val actionWatch = run.watch("actiondata")
        val bstatsWatch = run.watch("bstats")
        val inputs = run.inputs
        val sym = RamSymbols.fromEnvironment()

        val engine = ProcEngine().also { it.init() }
        val hw = BgHardware()
        val keys = KeyStatus()
        val sprites = SpriteLayers()
        var clock = 0

        val chapters = ChapterData(rom)
        val bm = BmSt()
        val playSt = PlaySt()
        val map = BmMap(rom, chapters, bm)
        val units = UnitTable(rom)
        val active = ActiveUnit()
        val itemInfo = ItemInfo(rom)
        val loader = UnitLoader(units, rom, { 0 }, RngService(), { false })
        val entityMaps = EntityBmMaps(map, units, playSt)
        val moves = MovementMap(rom, map, units, playSt)
        val arrow = PathArrow(map, units, moves, active, bm)
        val camMove = CamMove(engine, bm)
        val range = AttackRange(map, units, itemInfo, entityMaps, loader)
        val selectTargets = SelectTargets()
        val attackTargets = AttackTargets(
            map, units, itemInfo, range, ByteArray(TRAP_POOL_SIZE), selectTargets,
        )
        val support = SupportReliance(rom, units, playSt) { bm.gameStateBits }
        val menuTargets = MenuTargets(attackTargets, entityMaps, units, rom, support)
        val view = MoveLimitView(engine, bm, map, hw, rom, BmMapRender(bm, map, hw)).also {
            it.gameClock = IntSupplier { clock }
        }
        val messages = buildMessages(romBytes)
        val sounds = ArrayList<Int>()
        val scene = TalkScene(
            rom, romBytes, hw, engine, sprites, keys, { clock }, messages,
            { sounds += it }, { playSt.textSpeed }, {}, LcgRng(),
        ).also { it.text.resetText() }
        val box = BoxDialogue(
            engine, scene.text, messages, newKeys = { keys.newKeys }, view = rom, layers = sprites,
        ).also { b ->
            b.hooks.decompress = scene::decompressToVram
            b.hooks.applyPalette = scene::applyPalette
            b.hooks.clearAllTalkFlags = scene.talk::clearAllTalkFlags
            b.hooks.startTalkWaitForInput = { p, x, y -> scene.talk.startTalkWaitForInput(p, x, y) }
            b.hooks.textDisplaySpeed = scene::textDisplaySpeed
            b.hooks.gameClock = { clock }
            b.hooks.playOpenSound = { sounds += SONG_2E6 }
            b.hooks.playCloseSound = { sounds += SONG_2E7 }
            b.hooks.playSound = { sounds += it }
        }
        val hand = UiHand(rom, sprites)
        val greenText = GreenText(engine, rom, hw) { clock }
        val menu = Menu(
            engine, rom, hw, scene.text, messages, keys, hand, greenText, camMove.script,
        ).also { m ->
            m.hooks.lockGame = { bm.lock = (bm.lock + 1) and 0xFF }
            m.hooks.unlockGame = { if (bm.lock > 0) bm.lock-- }
            m.hooks.gameClock = IntSupplier { clock }
            m.hooks.playSoundEffect = { sounds += it }
            m.hooks.endFaceById = { slot -> scene.face.endFaceById(slot) }
        }
        val iconTable = ByteArray(ItemIcon.MAX_ICON_COUNT * ItemIcon.ICON_ENTRY_SIZE)
        val iconGfxTable = ByteArray(ItemIcon.MAX_ICON_GFX_COUNT)
        val battle = BmBattle(rom, units, loader, playSt, bm) { y, x -> map.terrain[y, x] }
        val gen = BattleGenerate(battle, rom, loader, playSt, RngService(), Mechanics())
        val forecast = BattleForecast(
            engine, battle, gen, itemInfo, units, active, playSt, bm, map, hw, rom,
            scene.text, messages, iconTable, iconGfxTable, sprites, { clock }, keys,
        )
        val panel = MenuItemPanel(
            engine, units, battle, itemInfo, loader, bm, scene.text, messages, hw, rom,
            iconTable, iconGfxTable,
        ) { _, _, _ -> }
        val itemLine = ItemMenuLine(
            scene.text, itemInfo, messages, hw, rom, iconTable, iconGfxTable,
        )
        val unitMenu = UnitActionMenu(units, active, itemInfo, loader, map, range, hw, bm, playSt)
        val targetSelection = TargetSelection(
            engine, selectTargets, keys, camMove,
        ) { UiFrame.clearBg0Bg1(hw) }
        val cursor = MapCursor(rom, bm, sprites).also { it.gameClock = { clock } }
        val attackSelect: AttackMapSelect
        val combat = CombatAction(engine, battle, gen, units, active)
        val flags = Fe8EventFlags.create()
        val eventState = EventState()
        val mem = ScriptMemory { a -> u16(romBytes, a - ROM_BASE) }
        val textHost = EventTextTalkHost(
            engine, scene.talk, scene.bubble, scene.face, scene, scene,
            readTextSpeed = { playSt.textSpeed },
            writeTextSpeed = { playSt.textSpeed = it },
            stringFromIndex = scene::stringFromIndex,
            boxDialogue = box,
        )
        val eventText = EventText(eventState, mem, textHost)
        val events: EventEngine
        val infos: EventInfos
        val phase: PlayerPhase
        val mu: Mu
        val ppProc: Proc
        val workingMovementScript = IntArray(0x40)

        var tutorial5SetOverridesAt22441 = false
        var attackMenuOpenedAt22448 = false
        var tutorial6EndedAt22526 = false
        var weaponMenuOpenedAt22580 = false
        var targetSelOpenedAt22650 = false
        var slideInAMaskedAt22653 = false
        var tutorial7StartedAt22656 = false
        var tutorial7RIgnoredAt22690 = false
        var tutorial7LeftDismissedAt22700 = false
        var tutorial7RightAdvancedAt22760 = false
        var tutorial7SkippedAt22820 = false
        var tutorial7BoxGoneAt22821 = false
        var tutorial7EndedAt22826 = false
        var tutorial7CloseSoundCount = 0
        var targetConfirmedAt22910 = false
        var combatStartedAt22914 = false

        var switchOutCount = 0
        var switchInCount = 0
        val ignoreMaskAt = HashMap<Int, Int>()
        val attackMenuMaskedAt = HashMap<Int, Boolean>()
        val attackMenuCursorAt = HashMap<Int, Int>()
        val weaponMenuMaskedAt = HashMap<Int, Boolean>()
        val weaponMenuCursorAt = HashMap<Int, Int>()
        val liveForecastMaskedAt = HashMap<Int, Boolean>()
        val liveForecastDpadKeptTargetAt = HashMap<Int, Boolean>()

        init {
            val ew = run.region("r22434", "ewram")
            val iw = run.region("r22434", "iwram")
            bm.decode(ew, sym["gBmSt"].address - GbaMem.EWRAM)
            playSt.decode(ew, sym["gPlaySt"].address - GbaMem.EWRAM)
            map.initChapterMap(playSt.chapterIndex)
            units.loadFrom(ew)
            readPool(ew, iw, sym["gBmMapTerrain"].address, map, map.terrain)
            readPool(ew, iw, sym["gBmMapUnit"].address, map, map.unit)
            readPool(ew, iw, sym["gBmMapMovement"].address, map, map.movement)
            readPool(ew, iw, sym["gBmMapRange"].address, map, map.range)
            readPool(ew, iw, sym["gBmMapFog"].address, map, map.fog)
            flags.copyIn(iw, sym["gPermanentFlagBits"].address - GbaMem.IWRAM)
            keys.readFrom(ew, sym["sKeyStatusBuffer"].address - GbaMem.EWRAM)
            keys.ignoreMask = GbaMem.u16(iw, GbaMem.IWRAM, sym["gKeyStatusIgnoredSt"].address)
            scene.lcg.set(GbaMem.u32(iw, GbaMem.IWRAM, LCG))
            clock = GbaMem.u32(iw, GbaMem.IWRAM, sym["gGameClock"].address)

            for (bg in 0..3) {
                for (k in 0 until 0x400) {
                    hw.mapBuffer(bg)[k] =
                        GbaMem.u16(ew, GbaMem.EWRAM, BG_BUFFERS[bg] + 2 * k).toShort()
                }
            }
            for (i in 0 until BgHardware.PALETTE_COLORS) {
                hw.palette[i] =
                    GbaMem.u16(ew, GbaMem.EWRAM, sym["gPaletteBuffer"].address + 2 * i).toShort()
            }
            hw.lcd.readFrom(iw, LCD_BUFFER - GbaMem.IWRAM)
            scene.text.initTextFont(null, 0x06001000, 0x80, 0)
            iconTable.fill(0x55)
            iconGfxTable.fill(0x55)

            val activePtr = readWord(ew, iw, sym["gActiveUnit"].address)
            active.unit = if (activePtr == 0) 0 else {
                units.bytes[activePtr - UnitTable.BLUE_ADDRESS + 0x0B].toInt() and 0xFF
            }
            active.unitId = readByte(ew, iw, sym["gActiveUnitId"].address)
            active.moveOriginX = readHalf(ew, iw, sym["gActiveUnitMoveOrigin"].address)
            active.moveOriginY = readHalf(ew, iw, sym["gActiveUnitMoveOrigin"].address + 2)
            val actAddr = sym["gActionData"].address
            active.action.subjectIndex = readByte(ew, iw, actAddr + 0x0C)
            active.action.targetIndex = readByte(ew, iw, actAddr + 0x0D)
            active.action.xMove = readByte(ew, iw, actAddr + 0x0E)
            active.action.yMove = readByte(ew, iw, actAddr + 0x0F)
            active.action.moveCount = readByte(ew, iw, actAddr + 0x10)
            active.action.unitActionType = readByte(ew, iw, actAddr + 0x11)
            active.action.itemSlotIndex = readByte(ew, iw, actAddr + 0x12)

            val bActor = sym["gBattleActor"].address - GbaMem.EWRAM
            val bTarget = sym["gBattleTarget"].address - GbaMem.EWRAM
            ew.copyInto(battle.actor.bytes, 0, bActor, bActor + BattleUnit.SIZE)
            ew.copyInto(battle.target.bytes, 0, bTarget, bTarget + BattleUnit.SIZE)
            battle.stats.decode(ew, sym["gBattleStats"].address - GbaMem.EWRAM)

            val scriptedPtr = readWord(ew, iw, actAddr + 0x18)
            if (scriptedPtr != 0) {
                for (k in gen.scriptHits.indices) {
                    gen.scriptHits[k] = readWord(ew, iw, actAddr + 0x1C + 4 * k)
                }
                gen.setScriptedBattle(gen.scriptHits)
            }

            val sMenuOverridesAddr = sym["sMenuOverrides"].address
            for (i in 0 until MenuOverrides.MENU_OVERRIDE_MAX) {
                menu.overrides.setOverride(
                    i,
                    GbaMem.u16(iw, GbaMem.IWRAM, sMenuOverridesAddr + i * 8),
                    GbaMem.u16(iw, GbaMem.IWRAM, sMenuOverridesAddr + i * 8 + 2),
                    GbaMem.u32(iw, GbaMem.IWRAM, sMenuOverridesAddr + i * 8 + 4),
                )
            }

            val chapters = ChapterData(rom)
            val gfx = ChapterMapGfx(
                rom, chapters, hw, playSt,
                resetText = { scene.text.resetText() },
                loadUiFrameGraphics = { UiFrame.loadUiFrameGraphics(hw, rom, playSt.windowColor) },
                resetIconGraphics = { ItemIcon.resetIconGraphics(iconTable, iconGfxTable) },
                loadIconPalettes = { ItemIcon.loadIconPalettes(hw, rom, it) },
            )
            events = EventEngine(
                engine, eventState, mem,
                object : EventEngineHooks {
                    override fun startPressed(): Boolean = keys.newKeys and KeyStatus.START_BUTTON != 0
                    override fun blendY(): Int = hw.lcd.blendY
                    override fun chapterIndex(): Int = playSt.chapterIndex
                    override fun lockGame() { bm.lock = (bm.lock + 1) and 0xFF }
                    override fun freezeMenu() { menu.freezeMenu() }
                    override fun resumeGameplay() {
                        if (bm.lock > 0) bm.lock--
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
                },
            )

            forecast.hooks.eventEngineExists = { events.eventEngineExists() }
            val facing = UnitFacing(units, active, workingMovementScript)
            facing.setAutoMuMoveScript = { mu.setAutoMuMoveScript(it) }
            val rawSelect = AttackMapSelect(
                engine, selectTargets, active, units, facing, camMove, forecast, hw,
            ).also {
                it.hooks.eventEngineExists = { events.eventEngineExists() }
                it.hooks.hideMoveRangeGraphics = { view.hideMoveRangeGraphics() }
                it.hooks.lockGame = { bm.lock = (bm.lock + 1) and 0xFF }
                it.hooks.unlockGame = { if (bm.lock > 0) bm.lock-- }
                it.hooks.restartWeaponList = { unitMenu.unitActionMenuAttackFromProc() }
            }
            attackSelect = rawSelect
            val wrappedSelect = object : TargetSelection.SelectInfo {
                override fun onInit(proc: Proc) = rawSelect.onInit(proc)
                override fun onEnd(proc: Proc) = rawSelect.onEnd(proc)
                override fun onUnk08(proc: Proc) = rawSelect.onUnk08(proc)
                override fun onSwitchIn(proc: Proc, target: Int): Int {
                    switchInCount++
                    return rawSelect.onSwitchIn(proc, target)
                }
                override fun onSwitchOut(proc: Proc, target: Int): Int {
                    switchOutCount++
                    return rawSelect.onSwitchOut(proc, target)
                }
                override fun onSelect(proc: Proc, target: Int): Int = rawSelect.onSelect(proc, target)
                override fun onCancel(proc: Proc, target: Int): Int = rawSelect.onCancel(proc, target)
                override fun onHelp(proc: Proc, target: Int): Int = rawSelect.onHelp(proc, target)
            }

            targetSelection.hooks.playSoundEffect = { sounds += it }
            targetSelection.hooks.endFaceById = { slot -> scene.face.endFaceById(slot) }
            targetSelection.hooks.putMapCursor =
                PlayerPhase.PutMapCursor { x, y, kind -> cursor.put(x, y, kind) }
            targetSelection.hooks.lockGame = { bm.lock = (bm.lock + 1) and 0xFF }
            targetSelection.hooks.unlockGame = { if (bm.lock > 0) bm.lock-- }

            unitMenu.hooks.weaponTargetCount = { unit, item ->
                attackTargets.makeTargetListForWeapon(unit, item)
                attackTargets.targets.getSelectTargetCount()
            }
            unitMenu.hooks.makeTargetListForWeapon = { unit, item ->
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
            unitMenu.hooks.unportedUsability = { _, _ -> Menu.MENU_NOTSHOWN }
            unitMenu.hooks.cursorScreenX = { bm.cursorTargetX - bm.cameraX }
            unitMenu.hooks.startAttackTargetSelection = {
                targetSelection.newTargetSelection(wrappedSelect)
            }
            unitMenu.hooks.resetIconGraphics = { ItemIcon.resetIconGraphics(iconTable, iconGfxTable) }
            unitMenu.hooks.loadIconPalettes = IntConsumer { palId ->
                ItemIcon.loadIconPalette(hw, rom, 0, palId)
                ItemIcon.loadIconPalette(hw, rom, 1, palId + 1)
            }
            unitMenu.hooks.chapterIndex = IntSupplier { playSt.chapterIndex }
            unitMenu.hooks.startFace = UnitActionMenu.FaceStarter { slot, fid, x, y, disp ->
                scene.face.startFace(slot, fid, x, y, disp)
            }
            unitMenu.hooks.setFaceBlinkControlById = UnitActionMenu.BlinkSetter { slot, control ->
                scene.face.setFaceBlinkControlById(slot, control)
            }
            unitMenu.hooks.forceMenuItemPanel = UnitActionMenu.PanelStarter { m, u, x, y ->
                panel.forceMenuItemPanel(m, u, x, y)
            }
            unitMenu.hooks.updateMenuItemPanel = IntConsumer { panel.updateMenuItemPanel(it) }
            unitMenu.hooks.drawItemMenuLine = UnitActionMenu.ItemLineDrawer { row, item, ok, at ->
                itemLine.drawItemMenuLine(row, item, ok, hw.mapBuffer(0), at)
            }
            unitMenu.hooks.resetTextFont = { scene.text.resetTextFont() }
            unitMenu.hooks.displayMoveRangeGraphics =
                IntConsumer { view.displayMoveRangeGraphics(it) }
            unitMenu.hooks.hideMoveRangeGraphics = { view.hideMoveRangeGraphics() }
            unitMenu.install(menu, rom)
            registerMenuStandIns(Menu.UNIT_ACTION_MENU_DEF)
            registerMenuStandIns(Menu.WEAPON_SELECT_MENU_DEF)

            infos = EventInfos(mem, flags, playSt).also { inf ->
                inf.hooks = object : EventInfoHooks {
                    override fun callEvent(script: Int, execType: Int) =
                        events.callEvent(script, execType)
                    override fun chapterEventGroup(chapter: Int): Int =
                        chapters.getChapterEventDataPointer(chapter)
                    override fun areAnyEnemyUnitDead(): Boolean = units.areAnyEnemyUnitAlive()
                    override fun countAvailableBlueUnits(): Int = units.countAvailableBlueUnits()
                }
            }
            forecast.hooks.tutorialPending = { infos.checkBattleForecastTutorialEvent() }
            forecast.hooks.startTutorialEvent = { infos.startBattleForecastTutorialEvent() }

            mu = Mu(engine, bm, playSt, keys, camMove.script, ClassHooks(romBytes))
            val capMu = ProcArrayDump.ofEwram(ew, c.procNames).find("ProcScr_Mu")!!
            val eirika = units.getUnitFromCharId(1)
            mu.startMu(
                MuUnit(
                    address = capMu.u32(0x2C),
                    xPos = units.xPos(eirika),
                    yPos = units.yPos(eirika),
                    classId = units.classId(eirika),
                    state = units.state(eirika),
                    spritePalette = 0,
                ),
            )

            phase = PlayerPhase(
                engine, bm, playSt, map, units, camMove,
                entityMaps, BmMapRender(bm, map, hw), keys,
                { events.eventEngineExists() },
                active = active,
                movementMap = moves,
                pathArrow = arrow,
            )
            val h = phase.hooks
            h.unitSelectEnabled = true
            h.tryCallSelectEvents = ProcFunc { infos.tryCallSelectEvents() }
            h.startDestSelectedEvent = { infos.startDestSelectedEvent() }
            h.startAfterUnitMovedEvent = { infos.startAfterUnitMovedEvent() }
            h.checkForWaitEvents = {
                infos.checkForWaitEvents(units.xPos(active.unit), units.yPos(active.unit))
            }
            h.runWaitEvents = {
                infos.runWaitEvents(units.xPos(active.unit), units.yPos(active.unit))
            }
            h.shouldCallEndEvent = { infos.shouldCallEndEvent() }
            h.startTutorialEvent = ProcFunc { infos.startPlayerPhaseStartTutorialEvent() }
            h.displayMoveRangeGraphics = { f -> view.displayMoveRangeGraphics(f) }
            h.hideMoveRangeGraphics = ProcFunc { view.hideMoveRangeGraphics() }
            h.generateAttackRange = { unit ->
                map.bmMapFill(map.other, 0)
                map.bmMapFill(map.range, 0)
                range.generateUnitCompleteAttackRange(unit)
                PlayerPhase.LIMITVIEW_RED or PlayerPhase.LIMITVIEW_BLUE
            }
            h.pathArrowDispInit = { mode -> arrow.init(mode) }
            h.startUnitActionMenu = { x ->
                scene.text.resetTextFont()
                menu.startSemiCenteredOrphanMenu(Menu.UNIT_ACTION_MENU_DEF, x, 1, 22)
            }
            h.muExists = ProcBoolFunc { mu.muExists() }
            h.muExistsActive = { mu.muExistsActive() }
            h.setAutoMuMoveScript = { script -> mu.setAutoMuMoveScript(script) }
            h.endAllMus = ProcFunc { mu.endAllMus() }
            h.startMu = { unit ->
                mu.startMu(
                    MuUnit(
                        address = UnitTable.BLUE_ADDRESS + units.unitOffset(unit),
                        xPos = units.xPos(unit),
                        yPos = units.yPos(unit),
                        classId = units.classId(unit),
                        state = units.state(unit),
                        spritePalette = 0,
                    ),
                )
            }
            h.setAutoMuDefaultFacing = ProcFunc {
                (engine.find(mu.script)?.state as? MuProc)?.let { mu.setMuDefaultFacing(it) }
            }
            h.actionCombat = ProcBoolFunc { combat.actionCombat(it) }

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
            EventAsmCall(
                mem,
                mapOf(0x0801D7E8 to { _ -> phase.playPhaseForcePressAButtonInRangeDisp() }),
            ).registerOn(events)

            // Seed MoveLimitView (already open at r22434 with blue+red flags) and PlayerPhase at
            // rangeDisplayIdle (scrCur=25).
            view.displayMoveRangeGraphics(PlayerPhase.LIMITVIEW_BLUE or PlayerPhase.LIMITVIEW_RED)
            engine.endEach(view.changeScript)
            ppProc = engine.start(phase.script, 2)
            ppProc.scrCur = 25
            engine.setRepeatCb(ppProc, phase.rangeDisplayIdleCb)
            arrow.init(0)
        }

        private fun registerMenuStandIns(def: Int) {
            for (offset in intArrayOf(0x0C, 0x10, 0x18, 0x1C)) {
                val cb = rom.u32(def + offset)
                if (cb != 0 && cb !in menu.callbacks) {
                    menu.callbacks[cb] = Menu.MenuFunc { _, _, _, _ -> 0 }
                }
            }
            val list = rom.u32(def + 8)
            var i = 0
            while (rom.u32(list + 0x24 * i + 0xC) != 0) {
                val item = list + 0x24 * i
                val sel = rom.u32(item + 0x14)
                if (sel != 0 && sel !in menu.callbacks) {
                    menu.callbacks[sel] = Menu.MenuFunc { _, _, _, _ -> 0 }
                }
                for (offset in intArrayOf(0x10, 0x18, 0x1C, 0x20)) {
                    val cb = rom.u32(item + offset)
                    if (cb != 0 && cb !in menu.callbacks) {
                        menu.callbacks[cb] = Menu.MenuFunc { _, _, _, _ -> 0 }
                    }
                }
                i++
            }
        }

        fun runRange(steps: IntRange) {
            val actualKeys = ByteArray(KeyStatus.STRUCT_SIZE)
            val wantBm = BmSt()
            val wantPlay = PlaySt()
            val wantStats = BattleStats()
            var tutorial7CloseSoundsBefore = 0

            for (step in steps) {
                val prevEnded = if (step == gbmst.firstStep) {
                    bm.mainLoopEnded != 0
                } else {
                    gbmst.u8(step - 1, 0) != 0
                }
                if (prevEnded) {
                    clock = step - CLOCK_DELTA
                    keys.update(inputs[step - 1])
                    sprites.clear()
                    if (bm.lock == 0) engine.run(engine.root(2))
                    engine.run(engine.root(3))
                    engine.run(engine.root(5))
                    engine.run(engine.root(4))
                    scene.flushTileMoves()
                }

                // Per-step keys and ignore mask match on every step (even VBlank overruns).
                keys.writeTo(actualKeys)
                assertEquals(
                    keysWatch.step(step).toList(),
                    actualKeys.toList(),
                    "sKeyStatusBuffer at f$step",
                )
                val wantIgn = GbaMem.u16(ignWatch.step(step), 0, 0)
                assertEquals(wantIgn, keys.ignoreMask, "gKeyStatusIgnoredSt at f$step")
                ignoreMaskAt[step] = keys.ignoreMask

                val overrun = gbmst.u8(step, 0) == 0
                val capProcs = ProcArrayDump.ofWatch(procsWatch, step, c.procNames)

                if (!overrun) {
                    wantBm.decode(gbmst.step(step), 0)
                    // At f22914 BeginBattleAnimations starts EkrBattleStarting (not wired here),
                    // which increments gBmSt.lock to 1.
                    if (step < 22914) {
                        assertEquals(wantBm.lock, bm.lock, "gBmSt.lock at f$step")
                    }
                    assertEquals(wantBm.playerCursorX, bm.playerCursorX, "cursorX at f$step")
                    assertEquals(wantBm.playerCursorY, bm.playerCursorY, "cursorY at f$step")
                    assertEquals(wantBm.cursorTargetX, bm.cursorTargetX, "cursorTargetX at f$step")
                    assertEquals(wantBm.cursorTargetY, bm.cursorTargetY, "cursorTargetY at f$step")

                    wantPlay.decode(playStWatch.step(step), 0)
                    assertEquals(wantPlay.tutorialExecType, playSt.tutorialExecType, "tutExecType at f$step")
                    assertEquals(wantPlay.tutorialCounter, playSt.tutorialCounter, "tutCounter at f$step")

                    val act = actionWatch.step(step)
                    assertEquals(act[0x0C].toInt() and 0xFF, active.action.subjectIndex, "subject at f$step")
                    assertEquals(act[0x0D].toInt() and 0xFF, active.action.targetIndex, "target at f$step")
                    assertEquals(act[0x0E].toInt() and 0xFF, active.action.xMove, "xMove at f$step")
                    assertEquals(act[0x0F].toInt() and 0xFF, active.action.yMove, "yMove at f$step")
                    assertEquals(act[0x11].toInt() and 0xFF, active.action.unitActionType, "actionType at f$step")
                    assertEquals(act[0x12].toInt() and 0xFF, active.action.itemSlotIndex, "itemSlot at f$step")

                    val capPp = capProcs.find("gProcScr_PlayerPhase")!!
                    assertEquals(capPp.scrCur, ppProc.scrCur, "PlayerPhase scrCur at f$step")

                    val capView = capProcs.find("sProcScr_MoveLimitView")
                    val myView = engine.find(view.viewScript)
                    assertEquals(capView != null, myView != null, "MoveLimitView at f$step")
                    if (capView != null && myView != null) {
                        assertEquals(
                            capView.u16(0x4A),
                            (myView.state as MoveLimitView.State).flags,
                            "MoveLimitView flags at f$step",
                        )
                    }

                    val capEv = capProcs.find("ProcScr_StdEventEngine")
                    val myEv = events.findStd()
                    assertEquals(capEv != null, myEv != null, "StdEventEngine at f$step")
                    if (capEv != null && myEv != null) {
                        val es = myEv.state as EventEngineProc
                        assertEquals(capEv.scrCur, myEv.scrCur, "StdEventEngine scrCur at f$step")
                        assertEquals(capEv.u32(0x38), es.pEventCurrent, "pEventCurrent at f$step")
                        assertEquals(capEv.u16(0x3C), es.evStateBits, "evStateBits at f$step")
                        assertEquals(capEv.u8(0x41), es.execType, "execType at f$step")
                        assertEquals(capEv.u8(0x42), es.activeTextType, "activeTextType at f$step")
                    }

                    compareMenu(capProcs, step)
                    comparePanelAndFace(capProcs, step)
                    compareBoxDialogue(capProcs, step)
                    compareTargetSelectionAndForecast(capProcs, wantStats, step)

                    val capCombat = capProcs.find("sProcScr_CombatAction")
                    val myCombat = engine.find(combat.script)
                    assertEquals(capCombat != null, myCombat != null, "CombatAction at f$step")
                    if (capCombat != null && myCombat != null) {
                        assertEquals(capCombat.scrCur, myCombat.scrCur, "CombatAction scrCur at f$step")
                    }
                }

                // Snapshot comparisons (LCD + BG0/BG1 + SelectTargets) at key dumpram steps.
                val dumpTag = "r$step"
                if (run.dumps.containsKey(dumpTag) && !overrun) {
                    val ew = run.region(dumpTag, "ewram")
                    val iw = run.region(dumpTag, "iwram")
                    if (step in 22653..22910) {
                        val lcd = LcdControl().also { it.readFrom(iw, LCD_BUFFER - GbaMem.IWRAM) }
                        for (bg in 0..1) {
                            assertEquals(lcd.bgHofs[bg], hw.lcd.bgHofs[bg], "$dumpTag BG$bg hofs")
                            assertEquals(lcd.bgVofs[bg], hw.lcd.bgVofs[bg], "$dumpTag BG$bg vofs")
                            for (k in 0 until 0x400) {
                                assertEquals(
                                    GbaMem.u16(ew, GbaMem.EWRAM, BG_BUFFERS[bg] + 2 * k),
                                    hw.mapBuffer(bg)[k].toInt() and 0xFFFF,
                                    "$dumpTag BG$bg[$k]",
                                )
                            }
                        }
                    }
                    if (step >= 22580) {
                        val wantCount = ew[SELECT_TARGET_COUNT - GbaMem.EWRAM].toInt() and 0xFF
                        assertEquals(wantCount, selectTargets.getSelectTargetCount(), "$dumpTag targetCount")
                        for (i in 0 until wantCount) {
                            val base = SELECT_TARGET_LIST - GbaMem.EWRAM + i * 8
                            val t = selectTargets.getTarget(i)
                            assertEquals(ew[base].toInt(), t.x, "$dumpTag target $i x")
                            assertEquals(ew[base + 1].toInt(), t.y, "$dumpTag target $i y")
                            assertEquals(ew[base + 2].toInt(), t.uid, "$dumpTag target $i uid")
                        }
                    }
                }

                // Explicit phase milestone assertions.
                val myMenu = engine.find(menu.menuScript)
                val myEv = events.findStd()
                val myBox = engine.find(box.script)
                val myWait = engine.find(scene.talk.waitForInputScript)
                val myTs = engine.find(targetSelection.script)
                val myBk = forecast.find()

                if (step == 22441) {
                    assertEquals(1, menu.overrides.kind(0), "sMenuOverrides populated at f22441")
                    assertTrue(
                        (0 until 14).none { menu.overrides.cmdId(it) == 0x4F },
                        "Attack overrideId (0x4F) kept un-hidden",
                    )
                    tutorial5SetOverridesAt22441 = true
                }
                if (step == 22448) {
                    assertNotNull(myMenu, "sProc_Menu started at f22448")
                    val ms = myMenu!!.state as Menu.MenuProc
                    assertEquals(1, ms.itemCount, "Attack-only itemCount == 1")
                    assertEquals(1, ms.menuItems[0]!!.itemNumber, "only Attack item")
                    assertTrue(ms.state and Menu.MENU_STATE_FROZEN != 0, "menu frozen at f22448")
                    attackMenuOpenedAt22448 = true
                }
                if (step == 22526) {
                    assertNull(myEv, "Tutorial6 ended at f22526")
                    val ms = myMenu!!.state as Menu.MenuProc
                    assertEquals(Menu.MENU_STATE_GAMELOCKING, ms.state, "menu unfrozen at f22526")
                    tutorial6EndedAt22526 = true
                }
                if (step in setOf(22530, 22540, 22550)) {
                    assertEquals(0, keys.heldKeys, "Attack menu masked heldKeys == 0 at f$step")
                    assertEquals(0, keys.newKeys, "Attack menu masked newKeys == 0 at f$step")
                    assertNotNull(myMenu, "Attack menu stays open at f$step")
                    attackMenuMaskedAt[step] = true
                }
                if (step in setOf(22560, 22570)) {
                    assertNotNull(myMenu, "Attack menu stays open on UP/DOWN at f$step")
                    attackMenuCursorAt[step] = (myMenu!!.state as Menu.MenuProc).itemCurrent
                }
                if (step == 22580) {
                    assertNotNull(myMenu, "weapon menu opened at f22580")
                    val ms = myMenu!!.state as Menu.MenuProc
                    assertEquals(Menu.WEAPON_SELECT_MENU_DEF, ms.def, "gWeaponSelectMenuDef at f22580")
                    assertEquals(1, ms.itemCount, "Rapier-only weapon count == 1")
                    assertNotNull(engine.find(panel.script), "MenuItemPanel started at f22580")
                    assertNotNull(scene.face.gFaces[0], "E_FACE started at f22580")
                    assertNotNull((scene.face.gFaces[0]!!.state as FaceState).pBlinkProc, "FaceBlink started")
                    weaponMenuOpenedAt22580 = true
                }
                if (step in setOf(22600, 22610, 22620)) {
                    assertEquals(0, keys.heldKeys, "weapon menu masked heldKeys == 0 at f$step")
                    assertEquals(0, keys.newKeys, "weapon menu masked newKeys == 0 at f$step")
                    assertNotNull(myMenu, "weapon menu stays open at f$step")
                    weaponMenuMaskedAt[step] = true
                }
                if (step in setOf(22630, 22640)) {
                    assertNotNull(myMenu, "weapon menu stays open on UP/DOWN at f$step")
                    weaponMenuCursorAt[step] = (myMenu!!.state as Menu.MenuProc).itemCurrent
                }
                if (step == 22650) {
                    assertNull(myMenu, "weapon menu closed at f22650")
                    assertNotNull(myTs, "TargetSelection started at f22650")
                    assertNotNull(myBk, "BKSEL started at f22650")
                    targetSelOpenedAt22650 = true
                }
                if (step == 22653) {
                    assertEquals(0x010B, keys.ignoreMask, "A masked during slide-in at f22653")
                    assertEquals(0, keys.heldKeys, "f22653 heldKeys == 0")
                    assertEquals(0, keys.newKeys, "f22653 newKeys == 0")
                    assertNotNull(myTs, "TargetSelection stays open at f22653")
                    assertNotNull(myBk, "BKSEL stays open at f22653")
                    assertEquals(9, myBk!!.scrCur, "BKSEL in LoopSlideIn at f22653")
                    slideInAMaskedAt22653 = true
                }
                if (step == 22656) {
                    assertNotNull(myEv, "Tutorial7 started at f22656")
                    assertEquals(11, myBk!!.scrCur, "BKSEL in LoopDisplay at f22656")
                    tutorial7StartedAt22656 = true
                }
                if (step == 22690) {
                    assertEquals(0, keys.heldKeys, "R masked in Tutorial7 at f22690")
                    assertEquals(0, keys.newKeys, "R masked in Tutorial7 at f22690")
                    assertNotNull(myWait, "TalkWaitForInput stays open on R at f22690")
                    assertEquals(3, myWait!!.scrCur, "TalkWaitForInput stays at idle on R at f22690")
                    tutorial7RIgnoredAt22690 = true
                }
                if (step == 22700) {
                    assertEquals(KEY_LEFT, keys.newKeys, "LEFT pressed at f22700")
                    assertEquals(3, myWait?.scrCur, "LEFT breaks TalkWaitForInput at f22700")
                    tutorial7LeftDismissedAt22700 = true
                }
                if (step == 22760) {
                    assertEquals(KEY_RIGHT, keys.newKeys, "RIGHT pressed at f22760")
                    assertNotNull(myBox, "BoxDialogue active at f22760")
                    tutorial7RightAdvancedAt22760 = true
                }
                if (step == 22819) {
                    tutorial7CloseSoundsBefore = sounds.count { it == SONG_2E7 }
                }
                if (step == 22820) {
                    assertEquals(KEY_START, keys.newKeys, "START pressed at f22820")
                    val es = myEv!!.state as EventEngineProc
                    assertTrue(es.evStateBits and EV_STATE_SKIPPING != 0, "EV_STATE_SKIPPING set at f22820")
                    assertEquals(8, myBox!!.scrCur, "START jumps BoxDialogue to label 2 at f22820")
                    tutorial7SkippedAt22820 = true
                }
                if (step == 22821) {
                    assertNull(myBox, "Tutorial7 BoxDialogue gone at f22821")
                    assertNull(engine.find(box.mergeScript), "MergeBoxDialogue gone at f22821")
                    assertNull(engine.find(box.drawTextExtScript), "DrawTextExt gone at f22821")
                    assertNull(engine.find(box.talkBoxIdleScript), "TalkBoxIdle gone at f22821")
                    tutorial7BoxGoneAt22821 = true
                }
                if (step == 22826) {
                    assertNull(myEv, "Tutorial7 StdEventEngine gone at f22826")
                    assertNotNull(myTs, "TargetSelection stays live at f22826")
                    assertNotNull(myBk, "BKSEL stays live at f22826")
                    tutorial7CloseSoundCount = sounds.count { it == SONG_2E7 } - tutorial7CloseSoundsBefore
                    tutorial7EndedAt22826 = true
                }
                if (step in setOf(22840, 22850, 22860)) {
                    assertEquals(0, keys.heldKeys, "live forecast masked heldKeys == 0 at f$step")
                    assertEquals(0, keys.newKeys, "live forecast masked newKeys == 0 at f$step")
                    assertNotNull(myTs, "TargetSelection stays open at f$step")
                    assertNotNull(myBk, "BKSEL stays open at f$step")
                    liveForecastMaskedAt[step] = true
                }
                if (step in setOf(22870, 22880, 22890, 22900)) {
                    assertNotNull(myTs, "TargetSelection stays open on d-pad at f$step")
                    assertNotNull(myBk, "BKSEL stays open on d-pad at f$step")
                    assertEquals(0, (myTs!!.state as TargetSelection.State).currentTarget, "target stays 0 at f$step")
                    liveForecastDpadKeptTargetAt[step] = true
                }
                if (step == 22910) {
                    assertNull(myTs, "TargetSelection ended on A at f22910")
                    assertNull(myBk, "BKSEL ended on A at f22910")
                    assertEquals(2, active.action.unitActionType, "UNIT_ACTION_COMBAT set at f22910")
                    assertEquals(0x82, active.action.targetIndex, "targetIndex set to Soldier at f22910")
                    targetConfirmedAt22910 = true
                }
                if (step == 22914) {
                    assertNotNull(engine.find(combat.script), "sProcScr_CombatAction started at f22914")
                    combatStartedAt22914 = true
                }
            }
        }

        private fun compareMenu(capProcs: ProcArrayDump, step: Int) {
            val capMenu = capProcs.find(MENU_SCRIPT_ADDR)
            val myMenu = engine.find(menu.menuScript)
            assertEquals(capMenu != null, myMenu != null, "sProc_Menu at f$step")
            if (capMenu == null || myMenu == null) return
            val ms = myMenu.state as Menu.MenuProc
            assertEquals(capMenu.u32(0x30), ms.def, "menu def at f$step")
            assertEquals(capMenu.u8(0x60), ms.itemCount, "menu itemCount at f$step")
            assertEquals(capMenu.u8(0x61), ms.itemCurrent, "menu itemCurrent at f$step")
            assertEquals(capMenu.u8(0x62), ms.itemPrevious, "menu itemPrevious at f$step")
            assertEquals(capMenu.u8(0x63), ms.state, "menu state at f$step")
            for (i in 0 until ms.itemCount) {
                val item = ms.menuItems[i]!!
                val o = capProcs.Proc((capMenu.u32(0x34 + 4 * i) - ProcArrayDump.ARRAY_ADDRESS) / ProcArrayDump.PROC_SIZE)
                assertEquals(o.u32(0x30), item.def, "item $i def at f$step")
                assertEquals(o.u8(0x3C), item.itemNumber, "item $i number at f$step")
                assertEquals(o.u8(0x3D), item.availability, "item $i availability at f$step")
            }
        }

        private fun comparePanelAndFace(capProcs: ProcArrayDump, step: Int) {
            val capPanel = capProcs.find("gProcCmd_MenuItemPanel")
            val myPanel = engine.find(panel.script)
            assertEquals(capPanel != null, myPanel != null, "MenuItemPanel at f$step")
            if (capPanel != null && myPanel != null) {
                val ps = myPanel.state as MenuItemPanel.State
                assertEquals(capPanel.u32(0x2C), UnitTable.BLUE_ADDRESS + ps.unitOffset, "panel unit at f$step")
                assertEquals(capPanel.u8(0x30), ps.x, "panel x at f$step")
                assertEquals(capPanel.u8(0x31), ps.y, "panel y at f$step")
                assertEquals(capPanel.u8(0x33).toByte().toInt(), ps.itemSlotIndex, "panel slot at f$step")
            }

            val capFace = capProcs.find("gProcScr_E_FACE")
            val myFace = scene.face.gFaces[0]
            assertEquals(capFace != null, myFace != null, "gProcScr_E_FACE at f$step")
            if (capFace != null && myFace != null) {
                val fs = myFace.state as FaceState
                assertEquals(capFace.u16(0x3E), fs.faceId, "faceId at f$step")
                assertEquals(capFace.u16(0x34), fs.xPos, "face x at f$step")
                assertEquals(capFace.u16(0x36), fs.yPos, "face y at f$step")
                val capBlink = capProcs.findAll(BLINK_SCRIPT).firstOrNull { it.u32(0x2C) == capFace.address }
                val myBlink = fs.pBlinkProc
                assertEquals(capBlink != null, myBlink != null, "FaceBlink at f$step")
                if (capBlink != null && myBlink != null) {
                    val bs = myBlink.state as FaceBlinkState
                    assertEquals(capBlink.u16(0x30), bs.blinkControl, "blinkControl at f$step")
                    assertEquals(capBlink.scrCur, myBlink.scrCur, "blink scrCur at f$step")
                }
            }
        }

        private fun compareBoxDialogue(capProcs: ProcArrayDump, step: Int) {
            val capBox = capProcs.find("gProcScr_BoxDialogue")
            val myBox = engine.find(box.script)
            assertEquals(capBox != null, myBox != null, "BoxDialogue at f$step")
            if (capBox != null && myBox != null) {
                assertEquals(capBox.scrCur, myBox.scrCur, "BoxDialogue scrCur at f$step")
            }
            val capMerge = capProcs.find("ProcScr_MergeBoxDialogue")
            val myMerge = engine.find(box.mergeScript)
            assertEquals(capMerge != null, myMerge != null, "MergeBoxDialogue at f$step")
            if (capMerge != null && myMerge != null) {
                assertEquals(capMerge.scrCur, myMerge.scrCur, "Merge scrCur at f$step")
                assertEquals(
                    capMerge.u16(0x48).toShort().toInt(),
                    (myMerge.state as HelpBoxState).timer,
                    "Merge timer at f$step",
                )
            }
            val capText = capProcs.find("ProcScr_BoxDialogueDrawTextExt")
            val myText = engine.find(box.drawTextExtScript)
            assertEquals(capText != null, myText != null, "DrawTextExt at f$step")
            if (capText != null && myText != null) {
                assertEquals(capText.scrCur, myText.scrCur, "DrawTextExt scrCur at f$step")
                val t = myText.state as BoxDialogueTextState
                assertEquals(capText.u16(0x48), t.currentLine, "DrawTextExt line at f$step")
            }
            val capWait = capProcs.find("gProcScr_TalkWaitForInput")
            val myWait = engine.find(scene.talk.waitForInputScript)
            assertEquals(capWait != null, myWait != null, "TalkWaitForInput at f$step")
            if (capWait != null && myWait != null) {
                assertEquals(capWait.scrCur, myWait.scrCur, "TalkWaitForInput scrCur at f$step")
            }
        }

        private fun compareTargetSelectionAndForecast(
            capProcs: ProcArrayDump,
            wantStats: BattleStats,
            step: Int,
        ) {
            val capTs = capProcs.find("gProcScr_TargetSelection")
            val myTs = engine.find(targetSelection.script)
            assertEquals(capTs != null, myTs != null, "TargetSelection at f$step")
            if (capTs != null && myTs != null) {
                val ts = myTs.state as TargetSelection.State
                assertEquals(capTs.scrCur, myTs.scrCur, "TargetSelection scrCur at f$step")
                assertEquals(capTs.u16(0x34), ts.flags, "TargetSelection flags at f$step")
                val capTargetIdx = (capTs.u32(0x30) - SELECT_TARGET_LIST) / 8
                assertEquals(capTargetIdx, ts.currentTarget, "TargetSelection currentTarget at f$step")
            }

            val capBk = capProcs.find("gProcScr_BKSEL")
            val myBk = forecast.find()
            assertEquals(capBk != null, myBk != null, "BKSEL at f$step")
            if (capBk != null && myBk != null) {
                val s = myBk.state as BattleForecast.State
                assertEquals(capBk.scrCur, myBk.scrCur, "BKSEL scrCur at f$step")
                assertEquals(capBk.u8(0x32), s.frameKind, "BKSEL frameKind at f$step")
                assertEquals(capBk.u8(0x33), s.ready, "BKSEL ready at f$step")
                if (s.ready != 0) {
                    assertEquals(capBk.u32(0x2C), s.frameCount, "BKSEL frameCount at f$step")
                    assertEquals(capBk.u8(0x30), s.x and 0xFF, "BKSEL x at f$step")
                    assertEquals(capBk.u8(0x31), s.y and 0xFF, "BKSEL y at f$step")
                    assertEquals(capBk.u8(0x34), s.needContentUpdate, "BKSEL needUpdate at f$step")
                    assertEquals(capBk.u8(0x35), s.side and 0xFF, "BKSEL side at f$step")
                    assertEquals(capBk.u8(0x36), s.slideOffset and 0xFF, "BKSEL slideOffset at f$step")
                    assertEquals(capBk.u8(0x50), s.hitCountA and 0xFF, "BKSEL hitCountA at f$step")
                    assertEquals(capBk.u8(0x51), s.hitCountB and 0xFF, "BKSEL hitCountB at f$step")
                    assertEquals(capBk.u8(0x52), s.isEffectiveA, "BKSEL isEffectiveA at f$step")
                    assertEquals(capBk.u8(0x53), s.isEffectiveB, "BKSEL isEffectiveB at f$step")
                }
            }

            if (step >= 22650) {
                wantStats.decode(bstatsWatch.step(step), 0)
                // CombatAction's default BeginBattleAnimations stand-in sets CONFIG_MAPANIMS (0x10).
                if (step < 22914) {
                    assertEquals(wantStats.config, battle.stats.config, "bstats config at f$step")
                } else {
                    assertEquals(
                        wantStats.config,
                        battle.stats.config and BattleStats.CONFIG_MAPANIMS.inv(),
                        "bstats config at f$step",
                    )
                }
                assertEquals(wantStats.range, battle.stats.range, "bstats range at f$step")
                assertEquals(wantStats.damage, battle.stats.damage, "bstats damage at f$step")
                assertEquals(wantStats.attack, battle.stats.attack, "bstats attack at f$step")
                assertEquals(wantStats.defense, battle.stats.defense, "bstats defense at f$step")
                assertEquals(wantStats.hitRate, battle.stats.hitRate, "bstats hitRate at f$step")
                assertEquals(wantStats.critRate, battle.stats.critRate, "bstats critRate at f$step")
            }
        }

        private fun readByte(ew: ByteArray, iw: ByteArray, addr: Int): Int =
            if (addr >= GbaMem.IWRAM) {
                iw[addr - GbaMem.IWRAM].toInt() and 0xFF
            } else {
                ew[addr - GbaMem.EWRAM].toInt() and 0xFF
            }

        private fun readHalf(ew: ByteArray, iw: ByteArray, addr: Int): Int =
            readByte(ew, iw, addr) or (readByte(ew, iw, addr + 1) shl 8)

        private fun readWord(ew: ByteArray, iw: ByteArray, addr: Int): Int =
            readHalf(ew, iw, addr) or (readHalf(ew, iw, addr + 2) shl 16)

        private fun readPool(
            ewram: ByteArray,
            iwram: ByteArray,
            handle: Int,
            map: BmMap,
            pool: BmMap.Pool,
        ) {
            val ptr = readWord(ewram, iwram, handle)
            for (y in -2 until map.sizeY + 2) {
                val row = readWord(ewram, iwram, ptr + 4 * y)
                for (x in 0 until map.sizeX + 2) {
                    pool[y, x] = readByte(ewram, iwram, row + x)
                }
            }
        }
    }

    private class ClassHooks(private val rom: ByteArray) : MuHooks {
        private fun classByte(jid: Int, o: Int): Int =
            rom[GCLASS_DATA - ROM_BASE + (jid - 1) * CLASS_SIZE + o].toInt() and 0xFF

        override fun classAttributes(jid: Int): Int = classByte(jid, 0x28) or
            (classByte(jid, 0x29) shl 8) or (classByte(jid, 0x2A) shl 16) or
            (classByte(jid, 0x2B) shl 24)

        override fun classSlowWalking(jid: Int): Int = classByte(jid, 0x07)

        private companion object {
            const val GCLASS_DATA = 0x08807164
            const val CLASS_SIZE = 0x54
        }
    }

    private fun buildMessages(romBytes: ByteArray): MsgStrings = MsgStrings(
        romBytes,
        MsgHuffman(
            romBytes,
            0x0815A72C - ROM_BASE,
            word(romBytes, 0x0815D488 - ROM_BASE) and 0x01FFFFFF,
        ),
        0x0815D48C - ROM_BASE,
    )

    private fun word(b: ByteArray, o: Int): Int =
        (0..3).fold(0) { acc, i -> acc or ((b[o + i].toInt() and 0xFF) shl (8 * i)) }

    private fun u16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private companion object {
        const val RUN = "ram_trace_easy_attack_forecast_inputs"
        const val ROM_BASE = 0x08000000
        const val CLOCK_DELTA = 1130
        const val TRAP_POOL_SIZE = 0x200
        const val TUTORIAL_EVENTS_OFFSET = 0x1C
        const val MENU_SCRIPT_ADDR = 0x085B64D0
        const val BLINK_SCRIPT = 0x08591264
        const val LCG = 0x03000008
        const val LCD_BUFFER = 0x03003080
        const val SELECT_TARGET_LIST = 0x0203DDEC
        const val SELECT_TARGET_COUNT = 0x0203E0EC
        val BG_BUFFERS = intArrayOf(0x02022CA8, 0x020234A8, 0x02023CA8, 0x020244A8)

        const val KEY_START = 0x0008
        const val KEY_RIGHT = 0x0010
        const val KEY_LEFT = 0x0020

        const val SONG_CURSOR_LR = 0x67
        const val SONG_2E6 = 0x2E6
        const val SONG_2E7 = 0x2E7
    }
}
