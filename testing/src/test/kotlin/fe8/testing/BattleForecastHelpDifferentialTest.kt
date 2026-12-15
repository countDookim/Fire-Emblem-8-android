package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.AttackMapSelect
import fe8.game.bm.AttackRange
import fe8.game.bm.AttackTargets
import fe8.game.bm.BattleForecast
import fe8.game.bm.BattleForecastHelp
import fe8.game.bm.BattleGenerate
import fe8.game.bm.BattleUnit
import fe8.game.bm.BmBattle
import fe8.game.bm.BmMap
import fe8.game.bm.BmSt
import fe8.game.bm.CamMove
import fe8.game.bm.ChapterData
import fe8.game.bm.EntityBmMaps
import fe8.game.bm.ItemInfo
import fe8.game.bm.MapCursor
import fe8.game.bm.PlaySt
import fe8.game.bm.SelectTargets
import fe8.game.bm.TargetSelection
import fe8.game.bm.UnitFacing
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.text.Fe8Text
import fe8.game.ui.HelpBox
import fe8.game.ui.HelpBoxExtInfo
import fe8.game.ui.HelpBoxInfo
import fe8.game.ui.HelpBoxIntroState
import fe8.game.ui.HelpBoxMoveCtrl
import fe8.game.ui.HelpBoxMoveState
import fe8.game.ui.HelpBoxScrollState
import fe8.game.ui.HelpBoxState
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.MsgSpecialPrefix
import fe8.game.ui.UiHand
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gba.testkit.WatchTrace
import gbafe.core.mechanics.Mechanics
import gbafe.core.rng.RngService
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.block
import gbafe.render.BgHardware
import gbafe.render.OamBuffer
import gbafe.render.SpriteLayers
import gbafe.text.MsgHuffman
import gbafe.text.MsgStrings
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * Differential verification of `IS-2j` ([BattleForecastHelp], `StartMovingHelpBoxExt`,
 * `SetHelpBoxInitPosition`, `ApplyHelpBoxPosition`, and non-zero `sHbOrigin` `HbMoveCtrl_OnIdle`)
 * against `ram_trace_prologue_help_contexts` (`IS-help-cap`) Context B1 (`f1920..2650`, Turn 1
 * left side `sHbOrigin = (0, 0)`, all 6 `gHelpInfo_Mbp*` nodes) and Context B2 (`f3395..3710`,
 * Turn 2 right side `sHbOrigin = (20, 0)`, right-clamping `xBoxFinal = 72`, `UiHand` +160 px
 * shift).
 *
 * Includes an untagged synthetic unit test covering uncaptured branches
 * (`StartBattleForecastHelpBox` `proc == null`, `needContentUpdate != 0`, and `frameKind = 2`
 * `gHelpInfo_CbpHp`; `GetBkselHelpBoxMsg` `wt == 0` and `isEffective != 0`; `HbMoveCtrl_OnIdle`
 * `R_BUTTON` close and `sHbOrigin.y != 0`).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class BattleForecastHelpDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private var rom: RomView? = null

    @AfterAll
    fun releaseReferenceData() {
        rom = null
    }

    private class Rig(
        val engine: ProcEngine,
        val hw: BgHardware,
        val layers: SpriteLayers,
        val oam: OamBuffer,
        val textVram: TextVram,
        val units: UnitTable,
        val active: ActiveUnit,
        val bm: BmSt,
        val playSt: PlaySt,
        val map: BmMap,
        val keys: KeyStatus,
        val targets: SelectTargets,
        val attackTargets: AttackTargets,
        val battle: BmBattle,
        val forecast: BattleForecast,
        val selection: TargetSelection,
        val select: AttackMapSelect,
        val box: HelpBox,
        val uiHand: UiHand,
        val ctrl: HelpBoxMoveCtrl,
        val bfHelp: BattleForecastHelp,
        val sounds: MutableList<Int>,
        var clock: Int = 0,
    )

    private fun romView(): RomView {
        val romFile = File(
            System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
            "baserom.gba",
        )
        assumeTrue(romFile.isFile, "ROM not present")
        return rom ?: RomView.ofRom(romFile.readBytes()).also { rom = it }
    }

    private fun newRig(view: RomView): Rig {
        val romBytes = view.wholeRomBytes()
        val engine = ProcEngine().also { it.init() }
        val hw = BgHardware()
        val layers = SpriteLayers()
        val oam = OamBuffer()
        val textVram = TextVram()
        val textSystem = TextSystem(romBytes, textVram, Fe8Text.CONFIG)
        textSystem.resetText()
        val messages = MsgStrings(
            romBytes,
            MsgHuffman(
                romBytes,
                0x0815A72C - ROM_BASE,
                u32(romBytes, 0x0815D488 - ROM_BASE) and 0x01FFFFFF,
            ),
            0x0815D48C - ROM_BASE,
        )
        val units = UnitTable(view)
        val active = ActiveUnit()
        val bm = BmSt()
        val playSt = PlaySt()
        val map = BmMap(view, ChapterData(view), bm)
        val keys = KeyStatus()
        val camMove = CamMove(engine, bm)
        val targets = SelectTargets()
        val items = ItemInfo(view)
        val loader = UnitLoader(units, view, { 0 }, RngService(), { false })
        val range = AttackRange(map, units, items, EntityBmMaps(map, units, playSt), loader)
        val attackTargets = AttackTargets(map, units, items, range, ByteArray(TRAP_POOL_SIZE), targets)
        val battle = BmBattle(view, units, loader, playSt, bm) { y, x -> map.terrain[y, x] }
        val gen = BattleGenerate(battle, view, loader, playSt, RngService(), Mechanics())
        val iconTable = ByteArray(0x380)
        val iconGfxTable = ByteArray(0x40)
        val sounds = ArrayList<Int>()
        lateinit var rig: Rig
        val forecast = BattleForecast(
            engine = engine,
            battle = battle,
            gen = gen,
            items = items,
            units = units,
            active = active,
            playSt = playSt,
            bm = bm,
            map = map,
            hardware = hw,
            rom = view,
            text = textSystem,
            messages = messages,
            drawnIconLookupTable = iconTable,
            iconGfxIdLookupTable = iconGfxTable,
            sprites = layers,
            clock = { rig.clock },
            keys = keys,
        )
        val cursor = MapCursor(view, bm, layers).apply { gameClock = { rig.clock } }
        val selection = TargetSelection(engine, targets, keys, camMove) {}
        selection.hooks.playSoundEffect = { sounds += it }
        selection.hooks.putMapCursor = fe8.game.bm.PlayerPhase.PutMapCursor { x, y, kind ->
            cursor.put(x, y, kind)
        }
        val facing = UnitFacing(units, active, IntArray(0x40))
        val select = AttackMapSelect(engine, targets, active, units, facing, camMove, forecast, hw)

        val prompt = HelpPromptSprite(engine, layers, hw, view)
        val specialPrefix = MsgSpecialPrefix(view, messages, playSt) { 0 }
        val box = HelpBox(
            engine, layers, hw, view, textSystem, prompt, messages,
            textSpeed = { playSt.textSpeed },
        )
        box.hooks.playSoundEffect = { sounds += it }
        box.hooks.stringInsertSpecialPrefix = specialPrefix::stringInsertSpecialPrefixByCtrl
        HelpBoxExtInfo(items, messages, textSystem).wireExtInfo(box)
        val uiHand = UiHand(view, layers)
        val ctrl = HelpBoxMoveCtrl(
            engine,
            box,
            uiHand,
            HelpBoxMoveCtrl.Hooks(
                newKeys = { keys.newKeys },
                repeatedKeys = { keys.repeatedKeys },
                gameClock = { rig.clock },
                playSoundEffect = { sounds += it },
            ),
        )
        val bfHelp = BattleForecastHelp(forecast, battle, box, ctrl)
        select.hooks.startForecastHelp = bfHelp::startBattleForecastHelpBox

        rig = Rig(
            engine, hw, layers, oam, textVram, units, active, bm, playSt, map, keys,
            targets, attackTargets, battle, forecast, selection, select, box, uiHand, ctrl,
            bfHelp, sounds,
        )
        return rig
    }

    @Test
    @VerifiesPort(
        "StartBattleForecastHelpBox",
        "GetBkselHelpBoxMsg",
        "HbPopulate_BkselWTriEffA",
        "HbPopulate_BkselWTriEffB",
        "StartMovingHelpBoxExt",
        "SetHelpBoxInitPosition",
        "ApplyHelpBoxPosition",
        "HbMoveCtrl_OnIdle",
    )
    fun `contexts B1 and B2 battle forecast help match ram_trace_prologue_help_contexts`() {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val view = romView()
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val run = ref.run(RUN)
        for (watch in listOf("procs", "helpbox", "hborigin", "keys", "oam", "pal")) {
            assumeTrue(run.hasWatch(watch), "$RUN has no $watch watch")
        }

        val procs = run.watch("procs")
        val helpboxWatch = run.watch("helpbox")
        val hboriginWatch = run.watch("hborigin")
        val keysWatch = run.watch("keys")
        val oamWatch = run.watch("oam")
        val palWatch = run.watch("pal")

        // Context B1 (f1920..2650): Turn 1 left side sHbOrigin = (0, 0), all 6 Mbp* nodes.
        val rigB1 = newRig(view)
        seedContext(rigB1, run, procs, names, startStep = 1920)
        verifyContext(
            view = view,
            rig = rigB1,
            run = run,
            procs = procs,
            helpboxWatch = helpboxWatch,
            hboriginWatch = hboriginWatch,
            keysWatch = keysWatch,
            oamWatch = oamWatch,
            palWatch = palWatch,
            names = names,
            startStep = 1920,
            lastStep = 2650,
            lastHbiCheckpoints = mapOf(
                1926 to rigB1.bfHelp.helpInfoMbpHp,
                2011 to rigB1.bfHelp.helpInfoMbpWTriEffA,
                2431 to rigB1.bfHelp.helpInfoMbpWTriEffB,
                2628 to rigB1.bfHelp.helpInfoMbpHp,
            ),
            vramSnapshots = setOf(2005, 2508),
            expectedPalLoadSteps = 1925..2650,
        )
        assertEquals(
            listOf(
                0x70,
                HelpBoxMoveCtrl.SONG_SE_SYS_CURSOR_LR1,
                HelpBoxMoveCtrl.SONG_SE_SYS_CURSOR_LR1,
                HelpBoxMoveCtrl.SONG_SE_SYS_CURSOR_LR1,
                HelpBoxMoveCtrl.SONG_SE_SYS_CURSOR_LR1,
                HelpBoxMoveCtrl.SONG_SE_SYS_CURSOR_LR1,
                HelpBoxMoveCtrl.SONG_SE_SYS_CURSOR_LR1,
                0x71,
                0x70,
                0x71,
            ),
            rigB1.sounds,
            "Context B1 SFX sequence",
        )
        assertSame(rigB1.bfHelp.helpInfoMbpHp, rigB1.box.getLastHelpBoxInfo(), "B1 final sLastHbi")

        // Context B2 (f3395..3710): Turn 2 right side sHbOrigin = (20, 0), right clamp & +160 px.
        val rigB2 = newRig(view)
        seedContext(rigB2, run, procs, names, startStep = 3395)
        verifyContext(
            view = view,
            rig = rigB2,
            run = run,
            procs = procs,
            helpboxWatch = helpboxWatch,
            hboriginWatch = hboriginWatch,
            keysWatch = keysWatch,
            oamWatch = oamWatch,
            palWatch = palWatch,
            names = names,
            startStep = 3395,
            lastStep = 3710,
            lastHbiCheckpoints = mapOf(
                3401 to rigB2.bfHelp.helpInfoMbpHp,
                3488 to rigB2.bfHelp.helpInfoMbpWTriEffA,
                3683 to rigB2.bfHelp.helpInfoMbpHp,
            ),
            vramSnapshots = setOf(3482, 3565, 3677),
            expectedPalLoadSteps = 3400..3710,
        )
        assertEquals(
            listOf(
                0x70,
                HelpBoxMoveCtrl.SONG_SE_SYS_CURSOR_LR1,
                0x71,
                0x70,
                0x71,
            ),
            rigB2.sounds,
            "Context B2 SFX sequence",
        )
        assertSame(rigB2.bfHelp.helpInfoMbpHp, rigB2.box.getLastHelpBoxInfo(), "B2 final sLastHbi")
    }

    @Test
    fun `uncaptured branches proc null, needContentUpdate, frameKind 2, GetBkselHelpBoxMsg, R close, and originY`() {
        val view = romView()
        val rig = newRig(view)
        val parent = rig.engine.start(ProcScript("Parent", listOf(block())) { Any() }, 2)

        // 1. GetBkselHelpBoxMsg all 6 wt x isEffective arms.
        assertEquals(0x56B, rig.bfHelp.getBkselHelpBoxMsg(wt = 0, isEffective = 0))
        assertEquals(0x56D, rig.bfHelp.getBkselHelpBoxMsg(wt = 15, isEffective = 0))
        assertEquals(0x56F, rig.bfHelp.getBkselHelpBoxMsg(wt = -15, isEffective = 0))
        assertEquals(0x56C, rig.bfHelp.getBkselHelpBoxMsg(wt = 0, isEffective = 1))
        assertEquals(0x56E, rig.bfHelp.getBkselHelpBoxMsg(wt = 15, isEffective = 1))
        assertEquals(0x570, rig.bfHelp.getBkselHelpBoxMsg(wt = -15, isEffective = 1))

        // 2. StartBattleForecastHelpBox returns early when BKSEL is absent or needContentUpdate != 0.
        assertEquals(0, rig.bfHelp.startBattleForecastHelpBox(parent, 0))
        assertNull(rig.engine.find(rig.ctrl.script), "no HelpBoxMoveCtrl when BKSEL == null")

        val bkProc = rig.engine.start(rig.forecast.script, 3)
        val bkState = bkProc.state as BattleForecast.State
        bkState.frameKind = 2
        bkState.side = 1
        bkState.needContentUpdate = 1
        bkState.isEffectiveA = 1
        bkState.isEffectiveB = 0
        assertEquals(0, rig.bfHelp.startBattleForecastHelpBox(parent, 0))
        assertNull(rig.engine.find(rig.ctrl.script), "no HelpBoxMoveCtrl when needContentUpdate != 0")

        // 3. frameKind = 2 starts gHelpInfo_CbpHp with sHbOrigin = (20, 0), and HbPopulate_BkselWTriEffA/B
        // reflect isEffectiveA/B and wt == 0 / > 0.
        bkState.needContentUpdate = 0
        rig.battle.actor.wTriangleHitBonus = 0
        rig.battle.target.wTriangleHitBonus = 15
        assertEquals(0, rig.bfHelp.startBattleForecastHelpBox(parent, 0))
        val mvProc = rig.engine.find(rig.ctrl.script)
        assertNotNull(mvProc, "frameKind = 2 starts HelpBoxMoveCtrl")
        assertEquals(20, rig.box.originX)
        assertEquals(0, rig.box.originY)
        assertSame(rig.bfHelp.helpInfoCbpHp, (mvProc!!.state as HelpBoxMoveState).info)

        val hbStateA = HelpBoxState()
        rig.bfHelp.hbPopulateBkselWTriEffA(hbStateA)
        assertEquals(0x56C, hbStateA.msgId, "wt == 0 and isEffectiveA == 1 -> 0x56C")

        val hbStateB = HelpBoxState()
        rig.bfHelp.hbPopulateBkselWTriEffB(hbStateB)
        assertEquals(0x56D, hbStateB.msgId, "wt > 0 and isEffectiveB == 0 -> 0x56D")

        // 4. Non-zero sHbOrigin.y shifts UiHand, xBoxInit, and yBoxInit, and R_BUTTON closes HelpBox.
        rig.engine.end(mvProc)
        rig.box.originX = 0
        rig.box.originY = 0
        rig.clock = 50
        val mvExt = rig.ctrl.startMovingHelpBoxExt(rig.bfHelp.helpInfoMbpHp, parent, x = 20, y = 3)
        assertEquals(20, rig.box.originX)
        assertEquals(3, rig.box.originY)
        rig.engine.run(rig.engine.root(2)) // sleep(1)
        rig.clock = 51
        rig.layers.clear()
        rig.engine.run(rig.engine.root(2))
        rig.engine.run(rig.engine.root(3))
        val hbState = rig.engine.find(rig.box.script)!!.state as HelpBoxState
        assertEquals(28 + 20 * 8, hbState.xBoxInit)
        assertEquals(24 + 3 * 8, hbState.yBoxInit)
        assertEquals(28 + 20 * 8, rig.uiHand.prevX)
        assertEquals(24 + 3 * 8, rig.uiHand.prevY)

        rig.keys.newKeys = HelpBoxMoveCtrl.R_BUTTON
        rig.clock = 52
        rig.layers.clear()
        rig.engine.run(rig.engine.root(2))
        rig.engine.run(rig.engine.root(3))
        assertNull(mvExt.idleCb, "R_BUTTON breaks HbMoveCtrl_OnIdle")
        rig.keys.newKeys = 0
        rig.clock = 53
        rig.layers.clear()
        rig.engine.run(rig.engine.root(2))
        rig.engine.run(rig.engine.root(3))
        assertNull(rig.engine.find(rig.ctrl.script), "HelpBoxMoveCtrl ended after R_BUTTON")
        assertEquals(0, parent.lockCnt, "parent unlocked after R_BUTTON close")
        assertEquals(6, rig.engine.find(rig.box.script)!!.scrCur, "HelpBox WaitClose on R_BUTTON")
    }

    private fun seedContext(
        rig: Rig,
        run: ReferenceData.Run,
        procs: WatchTrace,
        names: Map<Int, String>,
        startStep: Int,
    ) {
        val tag = "f%05d".format(startStep)
        val ew = run.region(tag, "ewram")
        val iw = run.region(tag, "iwram")
        val vram = run.region(tag, "vram")
        val pal = run.region(tag, "pal")

        rig.units.loadFrom(ew)
        rig.playSt.decode(ew, PLAY_ST - EWRAM)
        rig.bm.decode(ew, BM_ST - EWRAM)
        rig.map.initChapterMap(rig.playSt.chapterIndex)
        readPool(ew, iw, GBM_MAP_TERRAIN, rig.map.terrain, rig.map.sizeX, rig.map.sizeY)
        readPool(ew, iw, GBM_MAP_UNIT, rig.map.unit, rig.map.sizeX, rig.map.sizeY)
        ew.copyInto(
            rig.battle.actor.bytes,
            0,
            GBATTLE_ACTOR - EWRAM,
            GBATTLE_ACTOR - EWRAM + BattleUnit.SIZE,
        )
        ew.copyInto(
            rig.battle.target.bytes,
            0,
            GBATTLE_TARGET - EWRAM,
            GBATTLE_TARGET - EWRAM + BattleUnit.SIZE,
        )
        rig.battle.stats.decode(ew, GBATTLE_STATS - EWRAM)
        val activePtr = u32(iw, G_ACTIVE_UNIT - IWRAM)
        rig.active.unit = rig.units.bytes[activePtr - UnitTable.BLUE_ADDRESS + 0x0B].toInt() and 0xFF
        rig.targets.initTargets(rig.units.xPos(rig.active.unit), rig.units.yPos(rig.active.unit))
        val targetCount = u32(ew, TARGET_COUNT - EWRAM)
        for (i in 0 until targetCount) {
            val o = TARGET_LIST - EWRAM + i * 12
            rig.targets.addTarget(
                ew[o].toInt(),
                ew[o + 1].toInt(),
                ew[o + 2].toInt() and 0xFF,
                ew[o + 3].toInt() and 0xFF,
            )
        }
        rig.targets.linkTargets()

        // Start TargetSelection + BKSEL and step BKSEL through slide-in to LoopDisplay (scrCur 11).
        rig.selection.newTargetSelection(rig.select)
        for (i in 0 until 6) {
            rig.engine.run(rig.engine.root(3))
        }
        val capBk = ProcArrayDump.ofWatch(procs, startStep, names).find("gProcScr_BKSEL")!!
        val bkProc = rig.forecast.find()!!
        assertEquals(capBk.scrCur, bkProc.scrCur, "seeded BKSEL scrCur f$startStep")
        val bkState = bkProc.state as BattleForecast.State
        bkState.frameCount = capBk.u32(0x2C)
        bkState.x = capBk.s8(0x30)
        bkState.y = capBk.s8(0x31)
        bkState.frameKind = capBk.s8(0x32)
        bkState.ready = capBk.s8(0x33)
        bkState.needContentUpdate = capBk.s8(0x34)
        bkState.side = capBk.s8(0x35)
        bkState.slideOffset = capBk.s8(0x36)
        bkState.hitCountA = capBk.s8(0x50)
        bkState.hitCountB = capBk.s8(0x51)
        bkState.isEffectiveA = capBk.s8(0x52)
        bkState.isEffectiveB = capBk.s8(0x53)

        // Restore palettes, VRAM, bkselPals, and UiHand smoothing state from the exact dump.
        for (i in 0 until BgHardware.PALETTE_COLORS) {
            rig.hw.palette[i] = u16(pal, i * 2).toShort()
        }
        for (k in 0 until 8 * 16) {
            rig.forecast.bkselPals[k] = u16(ew, BKSEL_PALS - EWRAM + k * 2).toShort()
        }
        vram.copyInto(rig.hw.vram, 0, 0, minOf(vram.size, rig.hw.vram.size))
        vram.copyInto(rig.textVram.vram, 0, 0, minOf(vram.size, rig.textVram.vram.size))
        rig.uiHand.prevX = s16(ew, ADDR_S_PREV_HAND - EWRAM)
        rig.uiHand.prevY = s16(ew, ADDR_S_PREV_HAND + 2 - EWRAM)
        rig.uiHand.prevClockFrame = u32(ew, ADDR_S_PREV_HAND_CLOCK - EWRAM)
        rig.box.originX = 0
        rig.box.originY = 0
        rig.clock = u32(iw, ADDR_G_GAME_CLOCK - IWRAM)
    }

    private fun verifyContext(
        view: RomView,
        rig: Rig,
        run: ReferenceData.Run,
        procs: WatchTrace,
        helpboxWatch: WatchTrace,
        hboriginWatch: WatchTrace,
        keysWatch: WatchTrace,
        oamWatch: WatchTrace,
        palWatch: WatchTrace,
        names: Map<Int, String>,
        startStep: Int,
        lastStep: Int,
        lastHbiCheckpoints: Map<Int, HelpBoxInfo>,
        vramSnapshots: Set<Int>,
        expectedPalLoadSteps: IntRange,
    ) {
        val nodesByAddr = mapOf(
            ADDR_HELP_MBP_WTRI_EFF_A to rig.bfHelp.helpInfoMbpWTriEffA,
            ADDR_HELP_MBP_HP to rig.bfHelp.helpInfoMbpHp,
            ADDR_HELP_MBP_MT to rig.bfHelp.helpInfoMbpMt,
            ADDR_HELP_MBP_HIT to rig.bfHelp.helpInfoMbpHit,
            ADDR_HELP_MBP_CRT to rig.bfHelp.helpInfoMbpCrt,
            ADDR_HELP_MBP_WTRI_EFF_B to rig.bfHelp.helpInfoMbpWTriEffB,
        )
        val iwStart = run.region("f%05d".format(startStep), "iwram")
        val clockDelta = u32(iwStart, ADDR_G_GAME_CLOCK - IWRAM) - startStep
        val ownFont = ByteArray(0x18)
        val ownStrip = ByteArray(8)
        var gfxLoaded = false

        for (step in (startStep + 1)..lastStep) {
            rig.clock = step + clockDelta
            rig.keys.repeatedKeys = keysWatch.u16(step, KEYS_REPEATED)
            rig.keys.newKeys = keysWatch.u16(step, KEYS_NEW)
            rig.layers.clear()
            rig.oam.syncHi()
            rig.oam.hiPut = 0

            rig.engine.run(rig.engine.root(3))

            rig.layers.pushLayerObjects(0) { entry ->
                rig.oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
            }
            rig.layers.pushLayerObjects(2) { entry ->
                rig.oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
            }

            // 1. sHbOrigin
            assertEquals(hboriginWatch.s16(step, 0), rig.box.originX, "sHbOrigin.x f$step")
            assertEquals(hboriginWatch.s16(step, 2), rig.box.originY, "sHbOrigin.y f$step")

            // 2. Preserved TargetSelection & BKSEL proc state
            val dump = ProcArrayDump.ofWatch(procs, step, names)
            val capTs = dump.find("gProcScr_TargetSelection")!!
            val ownTs = rig.engine.find(rig.selection.script)!!
            val tsState = ownTs.state as TargetSelection.State
            assertEquals(capTs.u8(0x28), ownTs.lockCnt, "TargetSelection lockCnt f$step")
            assertEquals(capTs.u8(0x34), tsState.flags, "TargetSelection flags f$step")
            assertEquals(
                TARGET_LIST + 12 * tsState.currentTarget,
                capTs.u32(0x30),
                "TargetSelection currentTarget f$step",
            )

            val capBk = dump.find("gProcScr_BKSEL")!!
            val ownBk = rig.forecast.find()!!
            val bkState = ownBk.state as BattleForecast.State
            assertEquals(capBk.scrCur, ownBk.scrCur, "BKSEL scrCur f$step")
            assertEquals(capBk.u32(0x2C), bkState.frameCount, "BKSEL frameCount f$step")
            assertEquals(capBk.s8(0x30), bkState.x, "BKSEL x f$step")
            assertEquals(capBk.s8(0x31), bkState.y, "BKSEL y f$step")
            assertEquals(capBk.s8(0x32), bkState.frameKind, "BKSEL frameKind f$step")
            assertEquals(capBk.s8(0x33), bkState.ready, "BKSEL ready f$step")
            assertEquals(capBk.s8(0x34), bkState.needContentUpdate, "BKSEL needContentUpdate f$step")
            assertEquals(capBk.s8(0x35), bkState.side, "BKSEL side f$step")
            assertEquals(capBk.s8(0x36), bkState.slideOffset, "BKSEL slideOffset f$step")
            assertEquals(capBk.s8(0x50), bkState.hitCountA, "BKSEL hitCountA f$step")
            assertEquals(capBk.s8(0x51), bkState.hitCountB, "BKSEL hitCountB f$step")
            assertEquals(capBk.s8(0x52), bkState.isEffectiveA, "BKSEL isEffectiveA f$step")
            assertEquals(capBk.s8(0x53), bkState.isEffectiveB, "BKSEL isEffectiveB f$step")

            // 3. gProcScr_HelpBoxMoveCtrl
            val capMv = dump.find(MOVE_CTRL)
            val ownMv = rig.engine.find(rig.ctrl.script)
            if (capMv == null) {
                assertNull(ownMv, "HelpBoxMoveCtrl ended f$step")
            } else {
                assertNotNull(ownMv, "HelpBoxMoveCtrl active f$step")
                assertEquals(capMv.scrCur, ownMv!!.scrCur, "moveCtrl scrCur f$step")
                assertEquals(
                    capMv.u32(0x0C) != 0,
                    ownMv.idleCb != null,
                    "moveCtrl idleCb f$step",
                )
                val mvState = ownMv.state as HelpBoxMoveState
                assertSame(nodesByAddr.getValue(capMv.u32(0x2C)), mvState.info, "moveCtrl info f$step")
                // C reuses freed proc slots without zeroing +0x50 until HbMoveCtrl_OnInitBox (scrCur >= 2).
                if (capMv.scrCur >= 2) {
                    assertEquals(capMv.u16(0x50), mvState.moveKey, "moveCtrl moveKey f$step")
                }
            }

            // 4. gProcScr_HelpBox
            val capHb = dump.find(BOX)
            val ownHb = rig.engine.find(rig.box.script)
            if (capHb == null) {
                assertNull(ownHb, "HelpBox ended f$step")
            } else {
                gfxLoaded = true
                assertNotNull(ownHb, "HelpBox active f$step")
                assertEquals(capHb.scrCur, ownHb!!.scrCur, "helpBox scrCur f$step")
                val s = ownHb.state as HelpBoxState
                assertSame(nodesByAddr.getValue(capHb.u32(0x2C)), s.info, "helpBox info f$step")
                assertEquals(
                    listOf(0x38, 0x3A, 0x3C, 0x3E, 0x40, 0x42, 0x44, 0x46, 0x48, 0x4A, 0x4C, 0x4E)
                        .map { capHb.u16(it) },
                    listOf(
                        s.xBoxInit, s.yBoxInit, s.xBoxFinal, s.yBoxFinal, s.wBoxInit, s.hBoxInit,
                        s.wBoxFinal, s.hBoxFinal, s.timer, s.timerMax, s.msgId, s.item,
                    ).map { it and 0xFFFF },
                    "helpBox fields f$step",
                )
                assertEquals(capHb.u8(0x52) != 0, s.noHelpSprite, "helpBox noHelpSprite f$step")
                if (capHb.scrCur > 1) {
                    assertEquals(
                        listOf(0x30, 0x32, 0x34, 0x36).map { capHb.u16(it) },
                        listOf(s.xBox, s.yBox, s.wBox, s.hBox).map { it and 0xFFFF },
                        "helpBox rect f$step",
                    )
                }
            }

            // 5. ProcScr_HelpBoxIntro & gProcScr_HelpBoxTextScroll
            val capIntro = dump.find(INTRO)
            val ownIntro = rig.engine.find(rig.box.introScript)
            if (capIntro == null) {
                assertNull(ownIntro, "HelpBoxIntro ended f$step")
            } else {
                assertNotNull(ownIntro, "HelpBoxIntro active f$step")
                assertEquals(capIntro.scrCur, ownIntro!!.scrCur, "intro scrCur f$step")
                val s = ownIntro.state as HelpBoxIntroState
                assertEquals(capIntro.u32(0x58), s.item, "intro item f$step")
                assertEquals(capIntro.u32(0x5C), s.msg, "intro msg f$step")
                if (capIntro.scrCur >= 2) {
                    assertEquals(capIntro.u16(0x64), s.pretextLines, "intro pretextLines f$step")
                }
            }

            val capScroll = dump.find(SCROLL)
            val ownScroll = rig.engine.find(rig.box.textScrollScript)
            if (capScroll == null) {
                assertNull(ownScroll, "HelpBoxTextScroll ended f$step")
            } else {
                assertNotNull(ownScroll, "HelpBoxTextScroll active f$step")
                assertEquals(capScroll.scrCur, ownScroll!!.scrCur, "scroll scrCur f$step")
                val s = ownScroll.state as HelpBoxScrollState
                assertEquals(capScroll.u16(0x5C), s.pretextLines, "scroll pretextLines f$step")
                assertEquals(capScroll.u16(0x5E), s.step, "scroll step f$step")
                assertEquals(capScroll.u16(0x60), s.speed, "scroll speed f$step")
                assertEquals(capScroll.u16(0x62), s.charsPerStep, "scroll charsPerStep f$step")
            }

            // 6. gHelpBoxSt (helpbox watch) after first LoadHelpBoxGfx (font.glyphs set at openStep + 7)
            if (gfxLoaded) {
                assertEquals(helpboxWatch.u16(step, 0x30), rig.box.oam2Base, "oam2_base f$step")
                if (step >= startStep + 13) {
                    rig.box.font.serialize(ownFont, 0)
                    assertEquals(
                        (0 until 0x18).map { helpboxWatch.u8(step, it) },
                        (0 until 0x18).map { ownFont[it].toInt() and 0xFF },
                        "gHelpBoxSt.font f$step",
                    )
                }
                for ((i, strip) in rig.box.texts.withIndex()) {
                    strip.serialize(ownStrip, 0)
                    val at = 0x18 + i * 8
                    assertEquals(
                        (0 until 8).map { helpboxWatch.u8(step, at + it) },
                        (0 until 8).map { ownStrip[it].toInt() and 0xFF },
                        "gHelpBoxSt.text[$i] f$step",
                    )
                }
            }

            // 7. sLastHbi checkpoints
            lastHbiCheckpoints[step]?.let { expectedNode ->
                assertSame(expectedNode, rig.box.getLastHelpBoxInfo(), "sLastHbi at f$step")
            }

            // 8. Palette bank 0x15 (Pal_HelpBox) once LoadHelpBoxGfx runs
            if (step in expectedPalLoadSteps) {
                val palBuf = palWatch.step(step)
                val capPal = (0 until 16).map { i -> u16(palBuf, (0x15 * 16 + i) * 2) }
                val ownPal = (0 until 16).map { i -> rig.hw.palette[0x15 * 16 + i].toInt() and 0xFFFF }
                assertEquals(capPal, ownPal, "palette bank 0x15 f$step")
            }

            // 9. OAM: UiHand (+160 px shift in B2) and HelpBox frame/tab sprites (step + 1 VBlank)
            if (step + 1 <= lastStep) {
                val capOam = oamWatch.step(step + 1)
                if (capMv != null && capMv.u32(0x0C) != 0) {
                    assertEquals(
                        findCapUiHand(capOam),
                        findOwnUiHand(rig.oam),
                        "UiHand OAM f$step -> f${step + 1}",
                    )
                }
                if (capHb != null && capHb.scrCur > 1) {
                    assertEquals(
                        captureOamBoxEntries(capOam),
                        ownOamBoxEntries(rig.oam),
                        "HelpBox OAM f$step -> f${step + 1}",
                    )
                }
            }

            // 10. Full VRAM, palette, and sPrevHand checks at settled f* snapshots
            if (step in vramSnapshots) {
                val snapTag = "f%05d".format(step)
                val snapEw = run.region(snapTag, "ewram")
                val snapVram = run.region(snapTag, "vram")
                val snapPal = run.region(snapTag, "pal")
                assertEquals(s16(snapEw, ADDR_S_PREV_HAND - EWRAM), rig.uiHand.prevX, "prevX $snapTag")
                assertEquals(s16(snapEw, ADDR_S_PREV_HAND + 2 - EWRAM), rig.uiHand.prevY, "prevY $snapTag")
                assertEquals(
                    u32(snapEw, ADDR_S_PREV_HAND_CLOCK - EWRAM),
                    rig.uiHand.prevClockFrame,
                    "prevClockFrame $snapTag",
                )
                val scratch = ByteArray(0x200)
                for (i in GFX_OFFSETS.indices) {
                    val len = view.decompressInto(GFX_BLOCKS[i], scratch, 0)
                    val at = 0x13000 + GFX_OFFSETS[i]
                    for (k in 0 until len) {
                        assertEquals(
                            snapVram[at + k].toInt() and 0xFF,
                            rig.hw.vram[at + k].toInt() and 0xFF,
                            "frame VRAM block $i byte $k $snapTag",
                        )
                    }
                }
                for (strip in 0 until 3) {
                    for (half in 0..1) {
                        val at = 0x13000 + strip * 0x800 + half * 0x400
                        for (k in 0 until 0x360) {
                            assertEquals(
                                snapVram[at + k].toInt() and 0xFF,
                                rig.textVram.vram[at + k].toInt() and 0xFF,
                                "text strip $strip half $half +$k $snapTag",
                            )
                        }
                    }
                }
                val capSnapPal = (0 until 16).map { i -> u16(snapPal, (0x15 * 16 + i) * 2) }
                val ownSnapPal = (0 until 16).map { i -> rig.hw.palette[0x15 * 16 + i].toInt() and 0xFFFF }
                assertEquals(capSnapPal, ownSnapPal, "snapshot palette bank 0x15 $snapTag")
            }
        }
    }

    private fun readPool(e: ByteArray, iw: ByteArray, handle: Int, pool: BmMap.Pool, sizeX: Int, sizeY: Int) {
        fun byte(address: Int) =
            (if (address >= IWRAM) iw[address - IWRAM] else e[address - EWRAM]).toInt() and 0xFF
        fun mem32(address: Int) = byte(address) or (byte(address + 1) shl 8) or
            (byte(address + 2) shl 16) or (byte(address + 3) shl 24)
        val first = mem32(mem32(handle) - 8)
        for (y in -2 until sizeY + 2) {
            for (x in 0 until sizeX + 2) {
                pool[y, x] = byte(first + (y + 2) * (sizeX + 2) + x)
            }
        }
    }

    private fun findOwnUiHand(oam: OamBuffer): List<Int>? {
        for (i in 0 until oam.hiPut / 4) {
            val a0 = oam.buffer[i * 4].toInt() and 0xFFFF
            val a1 = oam.buffer[i * 4 + 1].toInt() and 0xFFFF
            val a2 = oam.buffer[i * 4 + 2].toInt() and 0xFFFF
            if ((a0 and 0x0300) != 0x0200 && a2 == 0 && (a1 and 0xC000) == 0x4000) {
                var x = a1 and 0x1FF
                if (x >= 256) x -= 512
                return listOf(x, a0 and 0xFF, a2)
            }
        }
        return null
    }

    private fun findCapUiHand(oam: ByteArray): List<Int>? {
        for (i in 0 until 128) {
            val a0 = u16(oam, i * 8)
            if ((a0 and 0x0300) == 0x0200) continue
            val a1 = u16(oam, i * 8 + 2)
            val a2 = u16(oam, i * 8 + 4)
            if (a2 == 0 && (a1 and 0xC000) == 0x4000) {
                var x = a1 and 0x1FF
                if (x >= 256) x -= 512
                return listOf(x, a0 and 0xFF, a2)
            }
        }
        return null
    }

    private fun ownOamBoxEntries(oam: OamBuffer): List<List<Int>> {
        val out = ArrayList<List<Int>>()
        for (i in 0 until oam.hiPut / 4) {
            val a0 = oam.buffer[i * 4].toInt() and 0xFFFF
            val a1 = oam.buffer[i * 4 + 1].toInt() and 0xFFFF
            val a2 = oam.buffer[i * 4 + 2].toInt() and 0xFFFF
            if ((a0 and 0x0300) != 0x0200 && isHelpBoxAttr2(a2)) {
                out += listOf(a0, a1, a2)
            }
        }
        return out
    }

    private fun captureOamBoxEntries(oam: ByteArray): List<List<Int>> {
        val out = ArrayList<List<Int>>()
        for (i in 0 until 128) {
            val a0 = u16(oam, i * 8)
            if ((a0 and 0x0300) == 0x0200) continue
            val a1 = u16(oam, i * 8 + 2)
            val a2 = u16(oam, i * 8 + 4)
            if (isHelpBoxAttr2(a2)) {
                out += listOf(a0, a1, a2)
            }
        }
        return out
    }

    private fun isHelpBoxAttr2(a2: Int): Boolean {
        val chr = a2 and 0x3FF
        val pal = (a2 ushr 12) and 0xF
        return (pal == 5 && chr in 0x180..0x1FF) || a2 == HELP_TAB_OAM2
    }

    private companion object {
        const val RUN = "ram_trace_prologue_help_contexts"
        const val MOVE_CTRL = "gProcScr_HelpBoxMoveCtrl"
        const val BOX = "gProcScr_HelpBox"
        const val INTRO = "ProcScr_HelpBoxIntro"
        const val SCROLL = "gProcScr_HelpBoxTextScroll"

        const val ROM_BASE = 0x08000000
        const val EWRAM = GbaMem.EWRAM
        const val IWRAM = GbaMem.IWRAM

        const val BM_ST = 0x0202BCB0
        const val PLAY_ST = 0x0202BCF0
        const val BKSEL_PALS = 0x0200300C
        const val GBM_MAP_UNIT = 0x0202E4D8
        const val GBM_MAP_TERRAIN = 0x0202E4DC
        const val GBATTLE_STATS = 0x0203A4D4
        const val GBATTLE_ACTOR = 0x0203A4EC
        const val GBATTLE_TARGET = 0x0203A56C
        const val TARGET_LIST = 0x0203DDEC
        const val TARGET_COUNT = 0x0203E0EC
        const val ADDR_S_PREV_HAND = 0x0203DDE0
        const val ADDR_S_PREV_HAND_CLOCK = 0x0203DDE4
        const val G_ACTIVE_UNIT = 0x03004E50
        const val ADDR_G_GAME_CLOCK = 0x03000014

        const val TRAP_POOL_SIZE = 0x200
        const val KEYS_REPEATED = 0x06
        const val KEYS_NEW = 0x08
        const val HELP_TAB_OAM2 = 0x01FB

        const val ADDR_HELP_MBP_WTRI_EFF_A = 0x08A00FD0
        const val ADDR_HELP_MBP_HP = 0x08A00FEC
        const val ADDR_HELP_MBP_MT = 0x08A01008
        const val ADDR_HELP_MBP_HIT = 0x08A01024
        const val ADDR_HELP_MBP_CRT = 0x08A01040
        const val ADDR_HELP_MBP_WTRI_EFF_B = 0x08A0105C

        val GFX_BLOCKS = intArrayOf(0x08A0285C, 0x08A02884, 0x08A028AC, 0x08A02914, 0x08A02980)
        val GFX_OFFSETS = intArrayOf(0x360, 0x760, 0xB60, 0xF60, 0x1360)

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
        fun s16(b: ByteArray, o: Int): Int = u16(b, o).toShort().toInt()
        fun u32(b: ByteArray, o: Int): Int = u16(b, o) or (u16(b, o + 2) shl 16)
        fun WatchTrace.s16(step: Int, off: Int): Int = u16(step, off).toShort().toInt()
        fun ProcArrayDump.Proc.s8(field: Int): Int = u8(field).toByte().toInt()
    }
}
