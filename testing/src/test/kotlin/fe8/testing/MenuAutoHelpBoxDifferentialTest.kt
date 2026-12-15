package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.AttackRange
import fe8.game.bm.AttackTargets
import fe8.game.bm.BmBattle
import fe8.game.bm.BmMap
import fe8.game.bm.BmMapRender
import fe8.game.bm.BmSt
import fe8.game.bm.CamMove
import fe8.game.bm.ChapterData
import fe8.game.bm.EntityBmMaps
import fe8.game.bm.ItemInfo
import fe8.game.bm.ItemMenuLine
import fe8.game.bm.MenuItemPanel
import fe8.game.bm.MoveLimitView
import fe8.game.bm.PlaySt
import fe8.game.bm.SelectTargets
import fe8.game.bm.UnitActionMenu
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitTable
import fe8.game.scene.FaceBlinkState
import fe8.game.scene.FaceState
import fe8.game.scene.IntConsumer
import fe8.game.scene.IntSupplier
import fe8.game.scene.TalkScene
import fe8.game.text.Fe8Text
import fe8.game.ui.GreenText
import fe8.game.ui.HelpBox
import fe8.game.ui.HelpBoxExtInfo
import fe8.game.ui.HelpBoxIntroState
import fe8.game.ui.HelpBoxScrollState
import fe8.game.ui.HelpBoxState
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.ItemIcon
import fe8.game.ui.Menu
import fe8.game.ui.MsgSpecialPrefix
import fe8.game.ui.UiHand
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
import gba.testkit.WatchTrace
import gbafe.core.rng.LcgRng
import gbafe.core.rng.RngService
import gbafe.input.KeyStatus
import gbafe.proc.ProcEngine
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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * Differential verification of `IS-2h` against `ram_trace_prologue_help_contexts` (`IS-help-cap`):
 * - Context A1 (`f1405..1600`, `gWeaponSelectMenuDef`): `MenuAutoHelpBoxSelect` (`R` at `f1410`),
 *   `Menu_AutoHelpBox_OnInit` (`sProc_MenuAutoHelpBox` at `f1411`), `ConvoyMenu_HelpBox` ->
 *   `StartItemHelpBox` -> `HbPopulate_AutoItem` (`ITEM_SWORD_STEEL` -> `ITEM_LANCE_SILVER` via
 *   `Menu_AutoHelpBox_OnLoop` / `HasMenuChangedItem` on `DOWN` at `f1455`), `B` close (`f1505`)
 *   returning to `sProc_MenuMain` with `itemCurrent == 1`, `MenuItemPanel`, and `E_FACE`
 *   preserved, `R` reopen (`f1530` on `ITEM_LANCE_SILVER`), `B` close (`f1575`), and exit to
 *   `gUnitActionMenuDef` (`f1600`).
 * - Context A2 (`f1655..1850`, `gItemSelectMenuDef`): `R` (`f1660`, `ITEM_SWORD_STEEL`), `DOWN`
 *   (`f1705`, `ITEM_LANCE_SILVER`), `DOWN` (`f1745`, `ITEM_VULNERARY` with `HB_EXTINFO_NONE` /
 *   `pretextLines = 0`), `B` close (`f1825`, preserving `itemCurrent == 2`), and exit (`f1850`).
 * - Plus untagged unit verification of the unexercised `ConvoyMenu_HelpBox` (`itemNumber >= 5` ->
 *   `gBmSt.um_tmp_item`) and `Menu_AutoHelpBox_OnLoop` (`R_BUTTON` close) branches.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class MenuAutoHelpBoxDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private var rom: RomView? = null

    @AfterAll
    fun releaseReferenceData() {
        rom = null
    }

    private fun loadRom(): RomView {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val romFile = File(
            System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
            "baserom.gba",
        )
        assumeTrue(romFile.isFile, "ROM not present (run tools/setup.sh)")
        return rom ?: RomView.ofRom(romFile.readBytes()).also { rom = it }
    }

    @Test
    @VerifiesPort(
        "MenuAutoHelpBoxSelect",
        "Menu_AutoHelpBox_OnInit",
        "Menu_AutoHelpBox_OnLoop",
        "HasMenuChangedItem",
        "ConvoyMenu_HelpBox",
        "StartItemHelpBox",
        "HbPopulate_AutoItem",
    )
    fun `context A1 weapon select menu auto help, retarget, close, reopen, and preservation match`() {
        val view = loadRom()
        val run = ref.run(RUN)
        assumeTrue(run.hasWatch("procs"), "$RUN has no procs watch")
        assumeTrue(run.hasWatch("keys"), "$RUN has no keys watch")
        assumeTrue(run.hasWatch("helpbox"), "$RUN has no helpbox watch")
        assumeTrue(run.hasWatch("hborigin"), "$RUN has no hborigin watch")
        assumeTrue(run.hasWatch("oam"), "$RUN has no oam watch")
        assumeTrue(run.hasWatch("pal"), "$RUN has no pal watch")
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")

        val sim = Sim(view, run, names)
        sim.seedContext(firstStep = 1405, defAddr = Menu.WEAPON_SELECT_MENU_DEF)
        sim.verifyRange(
            firstStep = 1405,
            lastActiveStep = 1599,
            exitStep = 1600,
            settledSteps = setOf(1445, 1495, 1565),
            oamSnapSteps = setOf(1445, 1495, 1525, 1565, 1595),
            mutableHbiSteps = mapOf(
                1411 to Triple(16, 16, ITEM_SWORD_STEEL),
                1455 to Triple(16, 32, ITEM_LANCE_SILVER),
                1505 to Triple(16, 32, ITEM_LANCE_SILVER),
                1531 to Triple(16, 32, ITEM_LANCE_SILVER),
                1575 to Triple(16, 32, ITEM_LANCE_SILVER),
            ),
            expectedPreservedSlots = mapOf(
                1505 to 1,
                1510 to 1,
                1529 to 1,
                1530 to 1,
                1575 to 1,
                1599 to 1,
            ),
            firstOpenStep = 1411,
        )
        assertEquals(
            listOf(
                0x70, // f1412 HelpBox_OnOpen (R at f1410)
                0x66, // f1455 cursor DOWN
                0x71, // f1505 HelpBox_OnClose (B)
                0x70, // f1532 HelpBox_OnOpen (R at f1530)
                0x71, // f1575 HelpBox_OnClose (B)
                0x68, // f1600 StartSemiCenteredOrphanMenu(gUnitActionMenuDef)
                0x6B, // f1600 ItemMenu_ButtonBPressed cancel SFX
            ),
            sim.sounds,
            "A1 SFX sequence",
        )
    }

    @Test
    @VerifiesPort(
        "MenuAutoHelpBoxSelect",
        "Menu_AutoHelpBox_OnInit",
        "Menu_AutoHelpBox_OnLoop",
        "HasMenuChangedItem",
        "ConvoyMenu_HelpBox",
        "StartItemHelpBox",
        "HbPopulate_AutoItem",
    )
    fun `context A2 item select menu auto help, vulnerary HB_EXTINFO_NONE, and preservation match`() {
        val view = loadRom()
        val run = ref.run(RUN)
        assumeTrue(run.hasWatch("procs"), "$RUN has no procs watch")
        assumeTrue(run.hasWatch("keys"), "$RUN has no keys watch")
        assumeTrue(run.hasWatch("helpbox"), "$RUN has no helpbox watch")
        assumeTrue(run.hasWatch("hborigin"), "$RUN has no hborigin watch")
        assumeTrue(run.hasWatch("oam"), "$RUN has no oam watch")
        assumeTrue(run.hasWatch("pal"), "$RUN has no pal watch")
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")

        val sim = Sim(view, run, names)
        sim.seedContext(firstStep = 1655, defAddr = Menu.ITEM_SELECT_MENU_DEF)
        sim.verifyRange(
            firstStep = 1655,
            lastActiveStep = 1849,
            exitStep = 1850,
            settledSteps = setOf(1695, 1735, 1815),
            oamSnapSteps = setOf(1695, 1735, 1815, 1845),
            mutableHbiSteps = mapOf(
                1661 to Triple(16, 16, ITEM_SWORD_STEEL),
                1705 to Triple(16, 32, ITEM_LANCE_SILVER),
                1745 to Triple(16, 48, ITEM_VULNERARY),
                1825 to Triple(16, 48, ITEM_VULNERARY),
            ),
            expectedPreservedSlots = mapOf(
                1825 to 2,
                1830 to 2,
                1849 to 2,
            ),
            firstOpenStep = 1661,
        )
        assertEquals(
            listOf(
                0x70, // f1662 HelpBox_OnOpen (R at f1660)
                0x66, // f1705 cursor DOWN
                0x66, // f1745 cursor DOWN
                0x71, // f1825 HelpBox_OnClose (B)
                0x68, // f1850 StartSemiCenteredOrphanMenu(gUnitActionMenuDef)
                0x6B, // f1850 ItemMenu_ButtonBPressed cancel SFX
            ),
            sim.sounds,
            "A2 SFX sequence",
        )
    }

    @Test
    fun `uncaptured ConvoyMenu_HelpBox tmp item slot and R button close work`() {
        val view = loadRom()
        val romBytes = view.wholeRomBytes()
        val engine = ProcEngine()
        val hw = BgHardware()
        val host = TextVram()
        val text = TextSystem(romBytes, host, Fe8Text.CONFIG)
        text.resetText()
        val messages = MsgStrings(
            romBytes,
            MsgHuffman(
                romBytes,
                0x0815A72C - ROM_BASE,
                u32(romBytes, 0x0815D488 - ROM_BASE) and 0x01FFFFFF,
            ),
            0x0815D48C - ROM_BASE,
        )
        val keys = KeyStatus()
        val sprites = SpriteLayers()
        val hand = UiHand(view, sprites)
        val playSt = PlaySt().apply { textSpeed = 1 }
        val bm = BmSt().apply { umTmpItem = ITEM_VULNERARY }
        val greenText = GreenText(engine, view, hw) { 0 }
        val menu = Menu(
            engine, view, hw, text, messages, keys, hand, greenText,
            CamMove(engine, bm).script,
        )
        val prompt = HelpPromptSprite(engine, sprites, hw, view)
        val box = HelpBox(
            engine, sprites, hw, view, text, prompt, messages,
            textSpeed = { playSt.textSpeed },
        )
        val units = UnitTable(view)
        val active = ActiveUnit().apply { unit = 1 }
        val itemInfo = ItemInfo(view)
        val map = BmMap(view, ChapterData(view), bm)
        val loader = UnitLoader(units, view, { 0 }, RngService(), { false })
        val range = AttackRange(map, units, itemInfo, EntityBmMaps(map, units, playSt), loader)
        val unitMenu = UnitActionMenu(units, active, itemInfo, loader, map, range, hw, bm, playSt)

        menu.hooks.loadHelpBoxGfx = { vram, palId -> box.loadHelpBoxGfx(vram, palId) }
        menu.hooks.closeHelpBox = { box.closeHelpBox() }
        unitMenu.hooks.startItemHelpBox = { x, y, item -> box.startItemHelpBox(x, y, item) }
        unitMenu.install(menu, view)

        // 1. ConvoyMenu_HelpBox itemNumber >= 5 reads gBmSt.um_tmp_item.
        box.loadHelpBoxGfx(0, -1)
        val menuItem = Menu.MenuItemProc().apply {
            xTile = 2
            yTile = 4
            itemNumber = 5
        }
        unitMenu.convoyMenuHelpBox(Menu.MenuProc(), menuItem)
        val hbProc = engine.find(box.script)!!
        val hbState = hbProc.state as HelpBoxState
        assertEquals(ITEM_VULNERARY, hbState.item)
        assertEquals(itemInfo.getItemDescId(ITEM_VULNERARY), hbState.msgId)
        assertEquals(16, hbState.info!!.xDisplay)
        assertEquals(32, hbState.info!!.yDisplay)

        // 2. Menu_AutoHelpBox_OnLoop R_BUTTON closes the help box and returns to sProc_MenuMain.
        menu.callbacks[UnitActionMenu.WEAPON_SELECT_MENU_IS_AVAILABLE] =
            Menu.MenuFunc { _, _, _, n -> if (n == 0) Menu.MENU_ENABLED else Menu.MENU_NOTSHOWN }
        menu.callbacks[UnitActionMenu.WEAPON_SELECT_MENU_DRAW] = Menu.MenuFunc { _, _, _, _ -> 0 }
        menu.callbacks[UnitActionMenu.WEAPON_SELECT_MENU_SWITCH_IN] =
            Menu.MenuFunc { _, _, _, _ -> 0 }
        units.bytes[units.unitOffset(1) + 0x1E] = (ITEM_SWORD_STEEL and 0xFF).toByte()
        units.bytes[units.unitOffset(1) + 0x1E + 1] = (ITEM_SWORD_STEEL shr 8).toByte()
        engine.end(hbProc)
        val menuProc = menu.startOrphanMenu(Menu.WEAPON_SELECT_MENU_DEF)
        engine.run(engine.root(3))
        keys.newKeys = KEY_R
        engine.run(engine.root(3))
        assertSameScript(menu.menuAutoHelpBoxScript, menuProc)
        keys.newKeys = 0
        engine.run(engine.root(3))
        val openedHb = engine.find(box.script)!!
        assertEquals(ITEM_SWORD_STEEL, (openedHb.state as HelpBoxState).item)
        keys.newKeys = KEY_R
        engine.run(engine.root(3))
        assertSameScript(menu.menuMainScript, menuProc)
        assertEquals(6, openedHb.scrCur)
    }

    private fun assertSameScript(expected: gbafe.proc.ProcScript, proc: gbafe.proc.Proc) {
        assertTrue(proc.scrScript === expected, "expected ${expected.name}, got ${proc.scrScript?.name}")
    }

    private inner class Sim(
        val view: RomView,
        val run: ReferenceData.Run,
        val procNames: Map<Int, String>,
    ) {
        val romBytes = view.wholeRomBytes()
        val engine = ProcEngine().also { it.init() }
        val hw = BgHardware()
        val host = TextVram()
        val text = TextSystem(romBytes, host, Fe8Text.CONFIG)
        val messages = MsgStrings(
            romBytes,
            MsgHuffman(
                romBytes,
                0x0815A72C - ROM_BASE,
                u32(romBytes, 0x0815D488 - ROM_BASE) and 0x01FFFFFF,
            ),
            0x0815D48C - ROM_BASE,
        )
        val keys = KeyStatus()
        val sprites = SpriteLayers()
        val oam = OamBuffer()
        var clock = 0
        val hand = UiHand(view, sprites)
        val greenText = GreenText(engine, view, hw) { clock }
        val units = UnitTable(view)
        val active = ActiveUnit()
        val itemInfo = ItemInfo(view)
        val playSt = PlaySt()
        val bm = BmSt()
        val map = BmMap(view, ChapterData(view), bm)
        val loader = UnitLoader(units, view, { 0 }, RngService(), { false })
        val range = AttackRange(map, units, itemInfo, EntityBmMaps(map, units, playSt), loader)
        val targets = AttackTargets(
            map, units, itemInfo, range, ByteArray(TRAP_POOL_SIZE), SelectTargets(),
        )
        val menu = Menu(
            engine, view, hw, text, messages, keys, hand, greenText,
            CamMove(engine, bm).script,
        )
        val unitMenu = UnitActionMenu(units, active, itemInfo, loader, map, range, hw, bm, playSt)
        val viewLimit = MoveLimitView(engine, bm, map, hw, view, BmMapRender(bm, map, hw))
        val iconTable = ByteArray(ItemIcon.MAX_ICON_COUNT * ItemIcon.ICON_ENTRY_SIZE)
        val iconGfxTable = ByteArray(ItemIcon.MAX_ICON_GFX_COUNT)
        val scene = TalkScene(
            view, romBytes, hw, engine, sprites, keys, { clock }, messages, IntConsumer {},
            { 0 }, {}, LcgRng(),
        )
        val battle = BmBattle(view, units, loader, playSt, bm) { y, x -> map.terrain[y, x] }
        val panel = MenuItemPanel(
            engine, units, battle, itemInfo, loader, bm, text, messages, hw, view, iconTable,
            iconGfxTable,
        ) { _, _, _ -> }
        val itemLine = ItemMenuLine(
            text, itemInfo, messages, hw, view, iconTable, iconGfxTable,
        )
        val prompt = HelpPromptSprite(engine, sprites, hw, view)
        val specialPrefix = MsgSpecialPrefix(view, messages, playSt) { 0 }
        val box = HelpBox(
            engine, sprites, hw, view, text, prompt, messages,
            textSpeed = { playSt.textSpeed },
        )
        val sounds = ArrayList<Int>()
        val procsWatch = run.watch("procs")
        val keysWatch = run.watch("keys")
        val helpboxWatch = run.watch("helpbox")
        val hboriginWatch = run.watch("hborigin")
        val oamWatch = run.watch("oam")
        val palWatch = run.watch("pal")
        val gfxBlockLengths = IntArray(GFX_BLOCKS.size).also { lengths ->
            val scratch = ByteArray(0x2000)
            for (i in GFX_BLOCKS.indices) {
                lengths[i] = view.decompressInto(GFX_BLOCKS[i], scratch, 0)
            }
        }

        init {
            viewLimit.gameClock = IntSupplier { clock }
            menu.hooks.lockGame = { bm.lock++ }
            menu.hooks.unlockGame = { bm.lock-- }
            menu.hooks.playSoundEffect = { song -> sounds += song }
            menu.hooks.gameClock = IntSupplier { clock }
            menu.hooks.endFaceById = { slot -> scene.face.endFaceById(slot) }
            menu.hooks.loadHelpBoxGfx = { vram, palId -> box.loadHelpBoxGfx(vram, palId) }
            menu.hooks.closeHelpBox = { box.closeHelpBox() }

            box.hooks.playSoundEffect = { song -> sounds += song }
            box.hooks.stringInsertSpecialPrefix = specialPrefix::stringInsertSpecialPrefixByCtrl
            HelpBoxExtInfo(itemInfo, messages, text).wireExtInfo(box)

            unitMenu.hooks.weaponTargetCount = { unit, item ->
                targets.makeTargetListForWeapon(unit, item)
                targets.targets.getSelectTargetCount()
            }
            unitMenu.hooks.makeTargetListForWeapon = { unit, item ->
                targets.makeTargetListForWeapon(unit, item)
            }
            unitMenu.hooks.cursorScreenX = { bm.cursorTargetX - bm.cameraX }
            unitMenu.hooks.unportedUsability = { _, _ -> Menu.MENU_NOTSHOWN }
            unitMenu.hooks.resetIconGraphics = {
                ItemIcon.resetIconGraphics(iconTable, iconGfxTable)
            }
            unitMenu.hooks.loadIconPalettes = IntConsumer { palId ->
                ItemIcon.loadIconPalette(hw, view, 0, palId)
                ItemIcon.loadIconPalette(hw, view, 1, palId + 1)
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
            unitMenu.hooks.updateMenuItemPanel = IntConsumer { slot ->
                panel.updateMenuItemPanel(slot)
            }
            unitMenu.hooks.drawItemMenuLine = UnitActionMenu.ItemLineDrawer { row, item, ok, at ->
                itemLine.drawItemMenuLine(row, item, ok, hw.mapBuffer(0), at)
            }
            unitMenu.hooks.resetTextFont = { text.resetTextFont() }
            unitMenu.hooks.displayMoveRangeGraphics =
                IntConsumer { flags -> viewLimit.displayMoveRangeGraphics(flags) }
            unitMenu.hooks.hideMoveRangeGraphics = { viewLimit.hideMoveRangeGraphics() }
            unitMenu.hooks.startItemHelpBox = { x, y, item ->
                box.startItemHelpBox(x, y, item)
            }
            unitMenu.install(menu, view)

            // Stand-ins for unported gItemSelectMenuItems callbacks (ItemSelectMenu_* / Menu_SwitchIn)
            // and unported gUnitActionMenuDef callbacks not exercised in Contexts A1/A2.
            menu.callbacks[ADDR_ITEM_SELECT_USABILITY] = Menu.MenuFunc { _, _, _, number ->
                if (units.item(active.unit, number) == 0) Menu.MENU_NOTSHOWN else Menu.MENU_ENABLED
            }
            menu.callbacks[ADDR_ITEM_SELECT_DRAW] = Menu.MenuFunc { _, _, _, _ -> 0 }
            menu.callbacks[ADDR_ITEM_SELECT_EFFECT] = Menu.MenuFunc { _, _, _, _ -> 0 }
            menu.callbacks[ADDR_MENU_SWITCH_IN] = Menu.MenuFunc { _, item, _, _ ->
                panel.updateMenuItemPanel(item!!.itemNumber)
                0
            }
            menu.callbacks[ADDR_MENU_SWITCH_OUT_DO_NOTHING] = Menu.MenuFunc { _, _, _, _ -> 0 }
        }

        fun ewram(tag: String): ByteArray = run.region(tag, "ewram")
        fun iwram(tag: String): ByteArray = run.region(tag, "iwram")

        fun seedContext(firstStep: Int, defAddr: Int) {
            val tag = "f%05d".format(firstStep)
            val e = ewram(tag)
            val iw = iwram(tag)
            val vram = run.region(tag, "vram")

            units.loadFrom(e)
            playSt.decode(e, PLAY_ST - EWRAM)
            bm.decode(e, BM_ST - EWRAM)
            map.initChapterMap(playSt.chapterIndex)
            readPool(e, iw, GBM_MAP_UNIT, map.unit)
            readPool(e, iw, GBM_MAP_TERRAIN, map.terrain)
            readPool(e, iw, GBM_MAP_MOVEMENT, map.movement)
            readPool(e, iw, GBM_MAP_RANGE, map.range)
            readPool(e, iw, GBM_MAP_FOG, map.fog)

            val activePtr = u32(iw, GACTIVEUNIT - IWRAM)
            active.unit = units.bytes[activePtr - UnitTable.BLUE_ADDRESS + 0x0B].toInt() and 0xFF
            val a = ACTION_DATA - EWRAM
            active.action.subjectIndex = e[a + 0x0C].toInt() and 0xFF
            active.action.targetIndex = e[a + 0x0D].toInt() and 0xFF
            active.action.xMove = e[a + 0x0E].toInt() and 0xFF
            active.action.yMove = e[a + 0x0F].toInt() and 0xFF
            active.action.moveCount = e[a + 0x10].toInt() and 0xFF
            active.action.unitActionType = e[a + 0x11].toInt() and 0xFF

            text.initTextFont(null, 0x06001000, 0x80, 0)
            clock = u32(iw, CLOCK - IWRAM) - 1

            // Start the menu + face + panel and advance 1 frame into sProc_MenuMain.
            val mProc = menu.startOrphanMenu(defAddr)
            scene.face.startFace(
                0, loader.getUnitPortraitId(active.unit, playSt.chapterIndex),
                0xB0, 0xC, 2,
            )
            scene.face.setFaceBlinkControlById(0, 5)
            panel.forceMenuItemPanel(mProc, active.unit, 15, 11)

            // Run 1 init frame to land in sProc_MenuMain and run Menu_OnInit.
            engine.run(engine.root(3))
            engine.run(engine.root(5))
            engine.run(engine.root(4))

            // Overlay exact capture VRAM, palette, tilemaps, LCD, icon tables, font, RNG, and hand.
            for (bg in 0..3) {
                for (k in 0 until 0x400) {
                    hw.mapBuffer(bg)[k] = half(e, BG_BUFFERS[bg] - EWRAM + 2 * k).toShort()
                }
            }
            for (i in 0 until BgHardware.PALETTE_COLORS) {
                hw.palette[i] = half(e, PALETTE - EWRAM + 2 * i).toShort()
            }
            hw.lcd.readFrom(iw, LCD_BUFFER - IWRAM)
            vram.copyInto(host.vram, 0, 0, host.vram.size)
            vram.copyInto(hw.vram, 0, 0, minOf(vram.size, hw.vram.size))
            e.copyInto(iconTable, 0, DRAWN_ICONS - EWRAM, DRAWN_ICONS - EWRAM + iconTable.size)
            e.copyInto(
                iconGfxTable, 0, ICON_GFX_IDS - EWRAM,
                ICON_GFX_IDS - EWRAM + iconGfxTable.size,
            )
            val font = u32(e, GACTIVE_FONT - EWRAM) - EWRAM
            text.activeFont.chrCounter = half(e, font + 0x12)
            text.loadSpecialCharList(e, SPECIAL_CHAR_LIST - EWRAM)

            scene.lcg.set(u32(iw, LCG - IWRAM))
            val capDump = ProcArrayDump.ofWatch(procsWatch, firstStep, procNames)
            val capBlink = capDump.find(BLINK_SCRIPT)!!
            val blinkState =
                (scene.face.gFaces[0]!!.state as FaceState).pBlinkProc!!.state as FaceBlinkState
            blinkState.unk38 = capBlink.u32(0x38)

            hand.prevX = s16(e, ADDR_S_PREV_HAND - EWRAM)
            hand.prevY = s16(e, ADDR_S_PREV_HAND + 2 - EWRAM)
            hand.prevClockFrame = u32(e, ADDR_S_PREV_HAND_CLOCK - EWRAM)
            clock = u32(iw, CLOCK - IWRAM)
            sounds.clear()
            sprites.clear()
        }

        fun verifyRange(
            firstStep: Int,
            lastActiveStep: Int,
            exitStep: Int,
            settledSteps: Set<Int>,
            oamSnapSteps: Set<Int>,
            mutableHbiSteps: Map<Int, Triple<Int, Int, Int>>,
            expectedPreservedSlots: Map<Int, Int>,
            firstOpenStep: Int,
        ) {
            val ownStrip = ByteArray(8)
            var gfxLoaded = false

            for (step in (firstStep + 1)..exitStep) {
                clock = firstStep.let { u32(iwram("f%05d".format(it)), CLOCK - IWRAM) + (step - it) }
                keys.update(run.inputs[step - 1])
                assertEquals(keysWatch.u16(step, KEYS_NEW), keys.newKeys, "newKeys f$step")
                assertEquals(
                    keysWatch.u16(step, KEYS_REPEATED), keys.repeatedKeys, "repeatedKeys f$step",
                )

                sprites.clear()
                oam.syncHi()
                oam.hiPut = 0

                for (tree in 0 until 8) {
                    engine.run(engine.root(tree))
                }
                scene.flushTileMoves()

                sprites.pushLayerObjects(0) { entry ->
                    oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
                }
                sprites.pushLayerObjects(2) { entry ->
                    oam.putHi(entry.oam1, entry.oam0, entry.obj!!.data, entry.oam2)
                }

                if (step == firstOpenStep) gfxLoaded = true

                val dump = ProcArrayDump.ofWatch(procsWatch, step, procNames)

                // 1. sProc_Menu script transition, itemCurrent/itemPrevious, lockCnt, def.
                val capMenu = dump.find(MENU_SCRIPT)!!
                val ownMenuProc = engine.find(menu.menuScript)!!
                val ownMenu = ownMenuProc.state as Menu.MenuProc
                assertEquals(capMenu.u32(MENU_DEF), ownMenu.def, "menu def f$step")
                assertEquals(capMenu.u8(MENU_ITEM_COUNT), ownMenu.itemCount, "menu count f$step")
                assertEquals(capMenu.u8(MENU_ITEM_CUR), ownMenu.itemCurrent, "menu cur f$step")
                assertEquals(capMenu.u8(MENU_ITEM_PREV), ownMenu.itemPrevious, "menu prev f$step")
                assertEquals(capMenu.u8(PROC_LOCK_CNT), ownMenuProc.lockCnt, "menu lock f$step")

                val capScrCur = capMenu.scrCur
                if (step <= lastActiveStep) {
                    if (capScrCur >= 9) {
                        assertTrue(
                            ownMenuProc.scrScript === menu.menuAutoHelpBoxScript,
                            "menu on sProc_MenuAutoHelpBox f$step (capScrCur=$capScrCur)",
                        )
                        val expectedOwnCur = if (capScrCur == 9) 0 else 2
                        assertEquals(expectedOwnCur, ownMenuProc.scrCur, "autoHelp scrCur f$step")
                    } else {
                        assertTrue(
                            ownMenuProc.scrScript === menu.menuMainScript,
                            "menu on sProc_MenuMain f$step (capScrCur=$capScrCur)",
                        )
                        val expectedOwnCur = if (capScrCur == -3) 0 else 1
                        assertEquals(expectedOwnCur, ownMenuProc.scrCur, "menuMain scrCur f$step")
                    }
                } else {
                    assertEquals(Menu.UNIT_ACTION_MENU_DEF, ownMenu.def, "exited to UM f$step")
                }

                expectedPreservedSlots[step]?.let { slot ->
                    assertEquals(slot, ownMenu.itemCurrent, "preserved itemCurrent f$step")
                }

                // 2. Preserved MenuItemPanel and E_FACE across active menu window.
                val capPanel = dump.find(PANEL_SCRIPT)
                val ownPanel = engine.find(panel.script)
                if (capPanel == null) {
                    assertNull(ownPanel, "panel ended f$step")
                } else {
                    assertNotNull(ownPanel, "panel preserved f$step")
                    val ps = ownPanel!!.state as MenuItemPanel.State
                    assertEquals(
                        capPanel.u8(0x33).toByte().toInt(),
                        ps.itemSlotIndex,
                        "panel itemSlot f$step",
                    )
                }

                val capFace = dump.find(FACE_SCRIPT)
                val ownFace = scene.face.gFaces[0]
                if (capFace == null) {
                    assertNull(ownFace, "E_FACE ended f$step")
                } else {
                    assertNotNull(ownFace, "E_FACE preserved f$step")
                    val fs = ownFace!!.state as FaceState
                    assertEquals(capFace.u16(0x3E), fs.faceId, "faceId f$step")
                    assertEquals(capFace.u16(0x34), fs.xPos, "face x f$step")
                    assertEquals(capFace.u16(0x36), fs.yPos, "face y f$step")
                    assertEquals(capFace.u16(0x30), fs.displayBits, "face disp f$step")
                    assertEquals(capFace.u16(0x3C), fs.oam2, "face oam2 f$step")
                }

                // 3. sHbOrigin == (0, 0) and sLastHbi / sMutableHbi.
                assertEquals(hboriginWatch.s16(step, 0), box.originX, "originX f$step")
                assertEquals(hboriginWatch.s16(step, 2), box.originY, "originY f$step")
                if (step < firstOpenStep) {
                    assertNull(box.getLastHelpBoxInfo(), "lastHbi null before open f$step")
                } else {
                    assertNotNull(box.getLastHelpBoxInfo(), "lastHbi non-null f$step")
                }
                mutableHbiSteps[step]?.let { (ex, ey, eitem) ->
                    val rEw = ewram("r%05d".format(step))
                    assertEquals(ADDR_S_MUTABLE_HBI, u32(rEw, ADDR_S_LAST_HBI - EWRAM), "r$step sLastHbi")
                    assertEquals(ex, u8(rEw, ADDR_S_MUTABLE_HBI + 16 - EWRAM), "r$step xDisplay")
                    assertEquals(ey, u8(rEw, ADDR_S_MUTABLE_HBI + 17 - EWRAM), "r$step yDisplay")
                    assertEquals(eitem, half(rEw, ADDR_S_MUTABLE_HBI + 18 - EWRAM), "r$step msgId")
                    assertEquals(ADDR_HB_POPULATE_AUTO_ITEM, u32(rEw, ADDR_S_MUTABLE_HBI + 24 - EWRAM), "r$step populate")
                    val last = box.getLastHelpBoxInfo()!!
                    assertEquals(ex, last.xDisplay, "own lastHbi x f$step")
                    assertEquals(ey, last.yDisplay, "own lastHbi y f$step")
                    assertEquals(eitem, last.msgId, "own lastHbi msgId(item) f$step")
                }

                // 4. gHelpBoxSt (oam2Base + texts[0..2]) once LoadHelpBoxGfx has run.
                if (gfxLoaded) {
                    assertEquals(
                        helpboxWatch.u16(step, 0x30),
                        box.oam2Base,
                        "gHelpBoxSt.oam2_base f$step",
                    )
                    for ((i, strip) in box.texts.withIndex()) {
                        strip.serialize(ownStrip, 0)
                        val at = 0x18 + i * 8
                        assertEquals(
                            (0 until 8).map { helpboxWatch.u8(step, at + it) },
                            (0 until 8).map { ownStrip[it].toInt() and 0xFF },
                            "gHelpBoxSt.text[$i] f$step",
                        )
                    }
                }

                // 5. gProcScr_HelpBox, ProcScr_HelpBoxIntro, gProcScr_HelpBoxTextScroll.
                val capHb = dump.find(BOX)
                val ownHb = engine.find(box.script)
                if (capHb == null) {
                    assertNull(ownHb, "helpBox ended f$step")
                } else {
                    assertNotNull(ownHb, "helpBox active f$step")
                    assertEquals(capHb.scrCur, ownHb!!.scrCur, "helpBox scrCur f$step")
                    val hs = ownHb.state as HelpBoxState
                    assertEquals(
                        listOf(
                            0x38, 0x3A, 0x3C, 0x3E, 0x40, 0x42,
                            0x44, 0x46, 0x48, 0x4A, 0x4C, 0x4E,
                        ).map { capHb.u16(it) },
                        listOf(
                            hs.xBoxInit, hs.yBoxInit, hs.xBoxFinal, hs.yBoxFinal,
                            hs.wBoxInit, hs.hBoxInit, hs.wBoxFinal, hs.hBoxFinal,
                            hs.timer, hs.timerMax, hs.msgId, hs.item,
                        ).map { it and 0xFFFF },
                        "helpBox fields f$step",
                    )
                    if (capHb.scrCur > 1) {
                        assertEquals(
                            listOf(0x30, 0x32, 0x34, 0x36).map { capHb.u16(it) },
                            listOf(hs.xBox, hs.yBox, hs.wBox, hs.hBox).map { it and 0xFFFF },
                            "helpBox rect f$step",
                        )
                    }
                }

                val capIntro = dump.find(INTRO)
                val ownIntro = engine.find(box.introScript)
                if (capIntro == null) {
                    assertNull(ownIntro, "intro ended f$step")
                } else {
                    assertNotNull(ownIntro, "intro active f$step")
                    assertEquals(capIntro.scrCur, ownIntro!!.scrCur, "intro scrCur f$step")
                    val ins = ownIntro.state as HelpBoxIntroState
                    assertEquals(capIntro.u32(0x58), ins.item, "intro item f$step")
                    assertEquals(capIntro.u32(0x5C), ins.msg, "intro msg f$step")
                    if (capIntro.scrCur >= 2) {
                        assertEquals(capIntro.u16(0x64), ins.pretextLines, "intro pretext f$step")
                    }
                }

                val capScroll = dump.find(SCROLL)
                val ownScroll = engine.find(box.textScrollScript)
                if (capScroll == null) {
                    assertNull(ownScroll, "scroll ended f$step")
                } else {
                    assertNotNull(ownScroll, "scroll active f$step")
                    assertEquals(capScroll.scrCur, ownScroll!!.scrCur, "scroll scrCur f$step")
                    val scs = ownScroll.state as HelpBoxScrollState
                    assertEquals(capScroll.u16(0x5C), scs.pretextLines, "scroll pretext f$step")
                    assertEquals(capScroll.u16(0x5E), scs.step, "scroll step f$step")
                    assertEquals(capScroll.u16(0x60), scs.speed, "scroll speed f$step")
                    assertEquals(capScroll.u16(0x62), scs.charsPerStep, "scroll chars f$step")
                }

                // 6. Palette bank 0x15 (Pal_HelpBox) every active frame (synced at VBlank -> step + 1).
                if (step <= lastActiveStep) {
                    val capPal = palWatch.step(step + 1)
                    val expectedPal = (0 until 16).map { i ->
                        half(capPal, (HELP_PAL_BANK * 16 + i) * 2)
                    }
                    val ownPal = (0 until 16).map { i ->
                        hw.palette[HELP_PAL_BANK * 16 + i].toInt() and 0xFFFF
                    }
                    assertEquals(expectedPal, ownPal, "palette bank 0x15 f$step")
                }

                // 7. OAM (HelpBox frame/tab + UiHand) every active frame against oam.watch.bin.
                if (step <= lastActiveStep) {
                    val nextOam = oamWatch.step(step + 1)
                    assertEquals(
                        captureOamBoxEntries(nextOam),
                        ownOamBoxEntries(oam),
                        "HelpBox OAM f$step",
                    )
                    assertEquals(
                        findCapUiHand(nextOam),
                        findOwnUiHand(oam),
                        "UiHand OAM f$step",
                    )
                }

                // 8. Full OAM snapshots (previous step synced into f*.oam.bin).
                if ((step + 1) in oamSnapSteps) {
                    val snapOam = run.region("f%05d".format(step + 1), "oam")
                    assertEquals(
                        captureOamBoxEntries(snapOam),
                        ownOamBoxEntries(oam),
                        "full f${step + 1}.oam HelpBox",
                    )
                    assertEquals(
                        findCapUiHand(snapOam),
                        findOwnUiHand(oam),
                        "full f${step + 1}.oam UiHand",
                    )
                }

                // 9. Settled OBJ VRAM (frame tiles + text strip tiles) at full dumps.
                if (step in settledSteps) {
                    val vramDump = run.region("f%05d".format(step), "vram")
                    for (i in GFX_OFFSETS.indices) {
                        val at = DEFAULT_VRAM_OFFSET + GFX_OFFSETS[i]
                        for (k in 0 until gfxBlockLengths[i]) {
                            assertEquals(
                                vramDump[at + k].toInt() and 0xFF,
                                hw.vram[at + k].toInt() and 0xFF,
                                "frame OBJ VRAM block $i byte $k f$step",
                            )
                        }
                    }
                    checkTextStrips(vramDump, host.vram, step)
                }
            }
        }

        private fun checkTextStrips(vramDump: ByteArray, ownVram: ByteArray, step: Int) {
            for (stripIdx in 0 until 3) {
                val base = 0x13000 + stripIdx * 0x800
                for (halfOffset in intArrayOf(0, 0x400)) {
                    for (b in 0 until 0x360) {
                        val at = base + halfOffset + b
                        assertEquals(
                            vramDump[at].toInt() and 0xFF,
                            ownVram[at].toInt() and 0xFF,
                            "text strip $stripIdx VRAM byte 0x${at.toString(16)} f$step",
                        )
                    }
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
    }

    private companion object {
        const val RUN = "ram_trace_prologue_help_contexts"
        const val EWRAM = GbaMem.EWRAM
        const val IWRAM = GbaMem.IWRAM
        const val ROM_BASE = 0x08000000

        const val KEY_R = 0x0100
        const val KEYS_NEW = 0x04
        const val KEYS_REPEATED = 0x06

        const val ITEM_SWORD_STEEL = 0x1E03
        const val ITEM_LANCE_SILVER = 0x1417
        const val ITEM_VULNERARY = 0x036C

        const val HELP_PAL_BANK = 0x15
        const val DEFAULT_VRAM_OFFSET = 0x13000
        val GFX_BLOCKS = intArrayOf(0x08A0285C, 0x08A02884, 0x08A028AC, 0x08A02914, 0x08A02980)
        val GFX_OFFSETS = intArrayOf(0x360, 0x760, 0xB60, 0xF60, 0x1360)

        const val PROC_LOCK_CNT = 0x28
        const val MENU_DEF = 0x30
        const val MENU_ITEM_COUNT = 0x60
        const val MENU_ITEM_CUR = 0x61
        const val MENU_ITEM_PREV = 0x62

        const val CLOCK = 0x03000014
        const val LCG = 0x03000008
        const val GACTIVEUNIT = 0x03004E50
        const val LCD_BUFFER = 0x03003080
        const val BM_ST = 0x0202BCB0
        const val PLAY_ST = 0x0202BCF0
        const val ACTION_DATA = 0x0203A958
        const val PALETTE = 0x020228A8
        const val DRAWN_ICONS = 0x02026A90
        const val ICON_GFX_IDS = 0x02026E10
        const val GACTIVE_FONT = 0x02028E70
        const val SPECIAL_CHAR_LIST = 0x02028E78
        const val GBM_MAP_UNIT = 0x0202E4D8
        const val GBM_MAP_TERRAIN = 0x0202E4DC
        const val GBM_MAP_MOVEMENT = 0x0202E4E0
        const val GBM_MAP_RANGE = 0x0202E4E4
        const val GBM_MAP_FOG = 0x0202E4E8
        const val ADDR_S_PREV_HAND = 0x0203DDE0
        const val ADDR_S_PREV_HAND_CLOCK = 0x0203DDE4
        const val ADDR_S_MUTABLE_HBI = 0x0203E768
        const val ADDR_S_LAST_HBI = 0x0203E784
        const val ADDR_HB_POPULATE_AUTO_ITEM = 0x08089321

        const val ADDR_ITEM_SELECT_USABILITY = 0x080233D9
        const val ADDR_ITEM_SELECT_DRAW = 0x08023351
        const val ADDR_ITEM_SELECT_EFFECT = 0x08023429
        const val ADDR_MENU_SWITCH_IN = 0x08023499
        const val ADDR_MENU_SWITCH_OUT_DO_NOTHING = 0x080234A9

        const val TRAP_POOL_SIZE = 0x200

        const val MENU_SCRIPT = "sProc_Menu"
        const val PANEL_SCRIPT = "gProcCmd_MenuItemPanel"
        const val FACE_SCRIPT = "gProcScr_E_FACE"
        const val BLINK_SCRIPT = "gProcScr_FaceBlink"
        const val BOX = "gProcScr_HelpBox"
        const val INTRO = "ProcScr_HelpBoxIntro"
        const val SCROLL = "gProcScr_HelpBoxTextScroll"

        val BG_BUFFERS = intArrayOf(0x02022CA8, 0x020234A8, 0x02023CA8, 0x020244A8)

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun half(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
        fun s16(b: ByteArray, o: Int): Int = half(b, o).toShort().toInt()
        fun u32(b: ByteArray, o: Int): Int = half(b, o) or (half(b, o + 2) shl 16)
        fun WatchTrace.s16(step: Int, o: Int): Int = u16(step, o).toShort().toInt()

        fun isBoxOrTabAttr2(a2: Int): Boolean {
            val chr = a2 and 0x3FF
            val pal = (a2 ushr 12) and 0xF
            return (pal == 5 && chr in 0x180..0x1FF) || (pal == 0 && chr == 0x1FB)
        }

        fun captureOamBoxEntries(oamBuf: ByteArray): List<List<Int>> =
            (0 until OamBuffer.OBJ_COUNT).mapNotNull { i ->
                val a0 = half(oamBuf, i * 8)
                val a1 = half(oamBuf, i * 8 + 2)
                val a2 = half(oamBuf, i * 8 + 4)
                if ((a0 and 0x0300) != 0x0200 && isBoxOrTabAttr2(a2)) listOf(a0, a1, a2) else null
            }

        fun ownOamBoxEntries(oam: OamBuffer): List<List<Int>> =
            (0 until oam.hiPut / 4).mapNotNull { i ->
                val a0 = oam.buffer[i * 4].toInt() and 0xFFFF
                val a1 = oam.buffer[i * 4 + 1].toInt() and 0xFFFF
                val a2 = oam.buffer[i * 4 + 2].toInt() and 0xFFFF
                if ((a0 and 0x0300) != 0x0200 && isBoxOrTabAttr2(a2)) listOf(a0, a1, a2) else null
            }

        fun findCapUiHand(oamBuf: ByteArray): List<Int>? {
            for (i in 0 until OamBuffer.OBJ_COUNT) {
                val a0 = half(oamBuf, i * 8)
                if ((a0 and 0x0300) == 0x0200) continue
                val a1 = half(oamBuf, i * 8 + 2)
                val a2 = half(oamBuf, i * 8 + 4)
                if (a2 == 0 && (a1 and 0xC000) == 0x4000) {
                    return listOf(a0, a1, a2)
                }
            }
            return null
        }

        fun findOwnUiHand(oam: OamBuffer): List<Int>? {
            for (i in 0 until oam.hiPut / 4) {
                val a0 = oam.buffer[i * 4].toInt() and 0xFFFF
                if ((a0 and 0x0300) == 0x0200) continue
                val a1 = oam.buffer[i * 4 + 1].toInt() and 0xFFFF
                val a2 = oam.buffer[i * 4 + 2].toInt() and 0xFFFF
                if (a2 == 0 && (a1 and 0xC000) == 0x4000) {
                    return listOf(a0, a1, a2)
                }
            }
            return null
        }
    }
}
