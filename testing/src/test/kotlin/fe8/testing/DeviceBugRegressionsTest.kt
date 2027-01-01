package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.GameControl
import fe8.game.RomView
import fe8.game.bm.ActionData
import fe8.game.bm.BMapMain
import fe8.game.bm.BattleMapStart
import fe8.game.bm.MeleeBattleAnimationDispatcher
import fe8.game.bm.PlaySt
import fe8.game.bm.SeizeAction
import fe8.game.chapterstatus.ChapterStatusProcState
import fe8.game.event.EventInfo
import fe8.game.event.EventInfos
import fe8.game.event.ScriptMemory
import fe8.game.flags.Fe8EventFlags
import fe8.game.guide.GuideDetails
import fe8.game.guide.GuideDraw
import fe8.game.guide.GuideListScroll
import fe8.game.guide.GuideScreen
import fe8.game.guide.GuideState
import fe8.game.opinfo.ClassReel
import fe8.game.ui.HelpBoxState
import fe8.game.ui.Menu
import gba.core.sram.SaveStorage
import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * Regression tests for the four `0.1.1003` on-device bugs (`BUG-dev1`–`BUG-dev4`) and
 * the `2026-12-30` Neon review findings.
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

    /** Puts the first blue and red units of the map into the two battle units. */
    private fun fillBattle(boot: Fe8Boot) {
        val units = boot.units
        val red = (FIRST_RED until LAST_RED).first { units.isValid(it) }
        for ((unit, id) in listOf(boot.sharedBattle.actor to 1, boot.sharedBattle.target to red)) {
            val at = units.unitOffset(id)
            units.bytes.copyInto(unit.bytes, 0, at, at + UNIT_SIZE)
            val item = (units.bytes[at + OFF_ITEMS].toInt() and 0xFF) or
                ((units.bytes[at + OFF_ITEMS + 1].toInt() and 0xFF) shl 8)
            unit.weaponBefore = item
            unit.terrainId = boot.battleBmMap.terrain[units.yPos(id), units.xPos(id)]
        }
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
    fun `BUG-dev12 a delayed face end leaves a help box that reused the face proc alone`() {
        assumeInputs()
        val rig = TalkRig(romBytes(), File(ref.root, "ram_trace_prologue_resume"))
        // Display bit 12: no mouth or blink children, so the face frees a single proc slot.
        val face = checkNotNull(rig.face.startFace(0, 2, 0, 0, 1 shl 12))
        rig.face.endFaceIn8Frames(face)
        rig.face.endFace(face)
        val helpBox = rig.engine.start(
            ProcScript("stand-in help box", listOf(ProcScripts.block(), ProcScripts.end())) {
                HelpBoxState()
            },
            3,
        )
        assertSame(face, helpBox, "the freed face slot is reused")

        repeat(10) { for (tree in 0 until 8) rig.engine.run(rig.engine.root(tree)) }

        assertEquals("stand-in help box", helpBox.script?.name)
    }

    @Test
    fun `BUG-dev12 R opens help on the map menu and on the unit action menu`() {
        assumeInputs()
        val keysRef = intArrayOf(0)
        val boot = bootAtPlayerPhase(keysRef)
        fun press(key: Int) {
            keysRef[0] = key
            repeat(2) { boot.frame() }
            keysRef[0] = 0
            repeat(60) { boot.frame() }
        }
        fun live(name: String) = boot.engine.procs.any { it.script?.name == name }
        fun openHelpAndClose(menu: String) {
            assertTrue(live("sProc_Menu"), "$menu is open")
            press(R_BUTTON)
            assertTrue(live("gProcScr_HelpBox"), "$menu help box is showing")
            press(B_BUTTON)
            assertTrue(live("sProc_Menu"), "$menu is back")
            press(B_BUTTON)
            assertFalse(live("sProc_Menu"), "$menu closed")
        }
        val eirika = boot.units.index(1)
        val x = boot.units.xPos(eirika)
        val y = boot.units.yPos(eirika)

        boot.loop.bmSt.placeCursor(0, 0)
        press(A_BUTTON)
        openHelpAndClose("map menu")

        boot.loop.bmSt.placeCursor(x, y)
        press(A_BUTTON) // selects the unit
        press(A_BUTTON) // moves it onto its own tile, opening the action menu
        openHelpAndClose("unit action menu")
    }

    @Test
    fun `BUG-dev1 class reel resets bg layout renders non-blank and exits to title`() {
        assumeInputs()
        assertEquals(GameControl.GAME_ACTION_CLASS_REEL, ClassReel.GAME_ACTION_CLASS_REEL)
        assertEquals(GameControl.GAME_ACTION_EVENT_RETURN, ClassReel.GAME_ACTION_EVENT_RETURN)

        val keysRef = intArrayOf(0)
        val boot = Fe8Boot(
            RomView.ofRom(romBytes()),
            { keysRef[0] },
            RngService(),
        )
        val hw = boot.ui.env.hardware
        val controlProc = boot.engine.find(boot.control.script)!!
        val initialLock = controlProc.lockCnt
        val startHook = boot.control.hooks.startClassReel!!

        // Dirty BG2 tile offset like TitleScreen.init does before entering Class Reel.
        hw.setTileDataOffset(2, 0x8000)

        val cont = startHook.invoke(controlProc)
        assertFalse(cont, "startClassReel yields while blocking child runs")
        assertEquals(0x8000, hw.tileDataOffset(2), "ClassIntro_Init sets BG2 tile offset to 0x8000 (affine LensFlare)")
        assertEquals(1, hw.lcd.dispcnt and 7, "ClassIntro_Init runs in DISPCNT mode 1")
        assertTrue(boot.classReelPlayer.isActive, "ClassReelPlayer must stay active after start")
        assertEquals(initialLock + 1, controlProc.lockCnt, "GameControl must be blocked by child host proc")

        // Step several idle frames and verify rendered output is non-blank.
        var sawNonBlank = false
        repeat(8) {
            boot.frame()
            boot.render()
            if (boot.screen.pixels.any { (it and 0xFFFFFF) != 0 }) {
                sawNonBlank = true
            }
        }
        assertTrue(sawNonBlank, "Class Reel must render non-blank pixels")
        assertTrue(boot.classReelPlayer.isActive, "ClassReelPlayer must run multiple frames")
        assertEquals(initialLock + 1, controlProc.lockCnt, "GameControl stays locked while reel plays")

        // Pressing A exits the reel to GAME_ACTION_EVENT_RETURN (0) and unlocks GameControl.
        keysRef[0] = 1
        var guard = 0
        while (boot.classReelPlayer.isActive && guard++ < 10) {
            boot.frame()
        }
        assertFalse(boot.classReelPlayer.isActive, "A press exits ClassReelPlayer")
        boot.frame() // runs child PROC_END to decrement parent.lockCnt
        assertEquals(initialLock, controlProc.lockCnt, "GameControl unlocks after reel exits")
        assertEquals(
            GameControl.GAME_ACTION_EVENT_RETURN,
            (controlProc.state as GameControl.State).nextAction,
            "A press must return to TitleScreen (GAME_ACTION_EVENT_RETURN)",
        )
    }

    @Test
    fun `BUG-dev1c class reel showcase renders mini anim terrain platforms and description text`() {
        assumeInputs()
        val keysRef = intArrayOf(0)
        val boot = Fe8Boot(
            RomView.ofRom(romBytes()),
            { keysRef[0] },
            RngService(),
        )
        val hw = boot.ui.env.hardware
        val reel = boot.classReelPlayer
        val controlProc = boot.engine.find(boot.control.script)!!
        boot.control.hooks.startClassReel!!.invoke(controlProc)

        // Advance through the class-name intro until ClassInfoDisplay initializes.
        var frames = 0
        while (!reel.hasMiniBanimLoaded && frames < 400) {
            boot.frame()
            frames++
        }
        assertTrue(reel.hasMiniBanimLoaded, "Showcase must load real EkrUnitMainMini banim")
        assertEquals(0x06F6, reel.currentDescTextId, "First entry descTextId is MSG_6F6")
        assertEquals(0x14, reel.miniTerrainLeft, "Left terrain matches gClassReelData[0]")
        assertEquals(0x14, reel.miniTerrainRight, "Right terrain matches gClassReelData[0]")

        // Verify class description text was written onto BG0 row 15.
        val bg0 = hw.mapBuffer(0)
        var descTiles = 0
        for (col in 2 until 28) {
            if (bg0[15 * 32 + col].toInt() != 0) descTiles++
        }
        assertTrue(descTiles > 0, "Class description text must populate BG0 row 15")

        // Verify OBJ VRAM regions for mini unit (0x180) and terrain platforms (0x380, 0x3C0).
        val miniVram = 0x10000 + 0x180 * 0x20
        val terrainLVram = 0x10000 + 0x380 * 0x20
        val terrainRVram = 0x10000 + 0x3C0 * 0x20
        assertTrue(
            hw.vram.copyOfRange(miniVram, miniVram + 0x400).any { it.toInt() != 0 },
            "EkrUnitMainMini sheet VRAM (0x180) must be populated",
        )
        assertTrue(
            hw.vram.copyOfRange(terrainLVram, terrainLVram + 0x800).any { it.toInt() != 0 },
            "EkrTerrainfx left platform VRAM (0x380) must be populated",
        )
        assertTrue(
            hw.vram.copyOfRange(terrainRVram, terrainRVram + 0x800).any { it.toInt() != 0 },
            "EkrTerrainfx right platform VRAM (0x3C0) must be populated",
        )

        // Verify OBJ palettes 2 (mini unit), 10 (left terrain), and 11 (right terrain) are loaded.
        for ((name, bank) in listOf("mini" to 2, "terrainL" to 10, "terrainR" to 11)) {
            val base = 0x100 + bank * 16
            var nonZero = 0
            for (i in 0 until 16) {
                if (hw.palette[base + i].toInt() != 0) nonZero++
            }
            assertTrue(nonZero > 0, "OBJ palette bank $bank ($name) must be populated")
        }

        // Advance through WIN0 window-in and confirm unit X slides to 180 and renders non-blank.
        repeat(30) { boot.frame() }
        assertEquals(180, reel.currentShowcaseX, "Showcase mini-anim X must clamp at 180")
        boot.render()
        val nonBlank = boot.screen.pixels.count { (it and 0xFFFFFF) != 0 }
        assertTrue(nonBlank > 1000, "Showcase frame must render substantial non-blank pixels")
    }

    @Test
    fun `BUG-dev2 live battle animations fall back safely and EvCheck0B_AREA handles Ch1 misc list`() {
        assumeInputs()
        val keysRef = intArrayOf(0)
        val boot = bootAtPlayerPhase(keysRef)
        val mapAnim = boot.mapAnim!!
        fillBattle(boot)

        boot.control.playSt.animationType = MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_OFF
        assertFalse(
            mapAnim.hooks.battleAnimationsOn(),
            "PLAY_ANIMCONF_OFF must run map battle animations",
        )
        boot.control.playSt.animationType = MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_ON
        assertTrue(
            mapAnim.hooks.battleAnimationsOn(),
            "PLAY_ANIMCONF_ON must enable full-screen melee battle animations (BUG-dev2b)",
        )
        boot.control.playSt.animationType = MeleeBattleAnimationDispatcher.PLAY_ANIMCONF_ON_UNIQUE_BG
        assertTrue(
            mapAnim.hooks.battleAnimationsOn(),
            "PLAY_ANIMCONF_ON_UNIQUE_BG must enable full-screen melee battle anims (BUG-dev2b)",
        )

        // Verify EvCheck0B_AREA directly against synthetic normal & reversed rects.
        val synthetic = ByteArray(16)
        val fakeScript = 0x08001234
        val flag = 0x0011
        // word 0: cmd 0x0B | flag
        synthetic[0] = 0x0B
        synthetic[2] = (flag and 0xFF).toByte()
        synthetic[3] = ((flag ushr 8) and 0xFF).toByte()
        // word 1: script pointer
        synthetic[4] = (fakeScript and 0xFF).toByte()
        synthetic[5] = ((fakeScript ushr 8) and 0xFF).toByte()
        synthetic[6] = ((fakeScript ushr 16) and 0xFF).toByte()
        synthetic[7] = ((fakeScript ushr 24) and 0xFF).toByte()
        // word 2: reversed rect (x1=7, y1=9, x2=0, y2=0)
        synthetic[8] = 7
        synthetic[9] = 9
        synthetic[10] = 0
        synthetic[11] = 0

        val mem = ScriptMemory { address ->
            (synthetic[address].toInt() and 0xFF) or
                ((synthetic[address + 1].toInt() and 0xFF) shl 8)
        }
        val infos = EventInfos(mem, Fe8EventFlags.create(), PlaySt())
        val inside = EventInfo().apply { listScript = 0; xPos = 3; yPos = 5 }
        assertEquals(1, infos.evCheck0BArea(inside))
        assertEquals(fakeScript, inside.script)
        assertEquals(flag, inside.flag)

        val corner = EventInfo().apply { listScript = 0; xPos = 7; yPos = 9 }
        assertEquals(1, infos.evCheck0BArea(corner))

        val outside = EventInfo().apply { listScript = 0; xPos = 8; yPos = 5 }
        assertEquals(0, infos.evCheck0BArea(outside))

        // Verify gEventListCmdInfoTable[0x0B] is registered (not todo()).
        assertEquals(1, infos.gEventListCmdInfoTable[0x0B].func(EventInfo().apply { listScript = 0; xPos = 0; yPos = 0 }))

        // Verify real Chapter 1 EventListScr_Ch1_Misc walks cleanly through EvCheck0B_AREA.
        val rom = romBytes()
        val romMem = ScriptMemory { a ->
            val o = a - 0x08000000
            (rom[o].toInt() and 0xFF) or ((rom[o + 1].toInt() and 0xFF) shl 8)
        }
        val chapters = fe8.game.bm.ChapterData(RomView.ofRom(rom))
        val ch1Infos = EventInfos(
            romMem,
            Fe8EventFlags.create(),
            PlaySt().apply { chapterIndex = 1 },
            object : fe8.game.event.EventInfoHooks {
                override fun chapterEventGroup(chapter: Int): Int =
                    chapters.getChapterEventDataPointer(chapter)
            },
        )
        // Inside (0,0)..(7,9) triggers the Ch1 AREA misc event without throwing; outside returns false.
        assertTrue(ch1Infos.checkForWaitEvents(3, 5))
        assertFalse(ch1Infos.checkForWaitEvents(10, 5))
    }

    @Test
    fun `BUG-dev3 unwired unit menu commands refuse cleanly without orphaned face`() {
        assumeInputs()
        val keysRef = intArrayOf(0)
        val boot = bootAtPlayerPhase(keysRef)
        val menu = boot.unitActionMenu!!
        val menuProc = Menu.MenuProc()
        val itemEntry = Menu.MenuItemProc().apply { availability = Menu.MENU_ENABLED }

        val refused = listOf(
            "Item" to menu.hooks.onItemCommand,
            "Trade" to menu.hooks.onTradeCommand,
            "Staff" to menu.hooks.onStaffCommand,
            "Rescue" to menu.hooks.onRescueCommand,
            "Drop" to menu.hooks.onDropCommand,
            "Take" to menu.hooks.onTakeCommand,
            "Give" to menu.hooks.onGiveCommand,
            "Talk" to menu.hooks.onTalkCommand,
            "Steal" to menu.hooks.onStealCommand,
            "Armory" to menu.hooks.onArmoryCommand,
            "Vendor" to menu.hooks.onVendorCommand,
        )
        for ((name, handler) in refused) {
            assertEquals(
                Menu.MENU_ACT_SND6B,
                checkNotNull(handler) { "$name handler must be registered" }.invoke(menuProc, itemEntry),
                "$name click must return MENU_ACT_SND6B refusal beep",
            )
            assertNull(boot.talkScene.face.gFaces[0], "$name click must not spawn orphaned gFaces[0]")
        }
    }

    @Test
    @Tag("serial")
    fun `BUG-dev4 options screen exit keeps black fade intact clears win0 and scroll`() {
        assumeInputs()
        val keysRef = intArrayOf(0)
        val boot = bootAtPlayerPhase(keysRef)
        val options = boot.optionsScreen!!
        val hw = boot.ui.env.hardware
        val proc = boot.engine.start(options.fieldScript, 3)

        // Run init and scroll BG1 down so bgVofs[1] != 0.
        options.configInit(proc)
        assertTrue((hw.lcd.dispcnt and (1 shl 13)) != 0, "WIN0 enabled on Options init")
        hw.lcd.bgVofs[1] = 112
        hw.mapBuffer(2)[0] = 0x1234

        // Simulate black fade active (BLDCNT darken effect = 3, BLDY = 0x10) before configHandleExit.
        hw.lcd.setBlendConfig(3, 0, 0, 0x10)
        assertTrue(options.configHandleExit(proc))
        assertEquals(0, hw.lcd.dispcnt and (1 shl 13), "WIN0 must be disabled on exit")
        assertEquals(3, (hw.lcd.bldcnt ushr 6) and 3, "configHandleExit must NOT clear active black fade effect")
        assertEquals(0x10, hw.lcd.blendY, "configHandleExit must NOT clear active BLDY=0x10")
        for (bg in 0..3) {
            assertEquals(0, hw.lcd.bgHofs[bg], "BG$bg hofs must be reset")
            assertEquals(0, hw.lcd.bgVofs[bg], "BG$bg vofs must be reset")
            assertEquals(0, hw.mapBuffer(bg)[0].toInt(), "BG$bg tilemap must be cleared")
        }

        // Verify steady-state PlayerPhase idle renders cleanly with 0 B/frame allocation.
        boot.engine.end(proc)
        if (AllocationMeter.supported) {
            val allocated = AllocationMeter.measureMin(warmup = 30, iterations = 10) {
                boot.frame()
                boot.render()
            }
            assertEquals(0L, allocated, "Steady frame after Options close allocated $allocated B")
        }
    }

    @Test
    fun `BUG-dev4b options and guide exit force-sync SMS OBJ VRAM on first resume frame`() {
        assumeInputs()
        val keysRef = intArrayOf(0)
        val boot = bootAtPlayerPhase(keysRef)
        val hw = boot.ui.env.hardware
        val options = checkNotNull(boot.optionsScreen)
        val guide = checkNotNull(boot.guideScreen)
        val unitSprites = checkNotNull(boot.unitSprites)

        // Capture expected SMS OBJ VRAM slice (OBJ VRAM +0x1000, size 0x2000).
        unitSprites.forceSyncUnitSpriteSheet()
        val objSmsStart = 0x10000 + 0x1000
        val objSmsSize = 0x2000
        val expectedSms = hw.vram.copyOfRange(objSmsStart, objSmsStart + objSmsSize)
        assertTrue(expectedSms.any { it.toInt() != 0 }, "SMS OBJ VRAM should be non-empty")

        // Verify refreshBMapGraphics restores SMS OBJ VRAM immediately even when syncFlag == 0
        // (i.e. Options/Guide overwrote OBJ VRAM without unloading unit sprite slots).
        for ((name, refresh) in listOf(
            "Options" to { options.hooks.refreshBMapGraphics() },
            "Guide" to { guide.hooks.refreshBMapGraphics() },
        )) {
            assertEquals(0, unitSprites.syncFlag, "$name precondition: syncFlag == 0")
            // Corrupt SMS OBJ VRAM region as OptionsScreen/GuideScreen sprites do.
            for (i in objSmsStart until objSmsStart + objSmsSize) {
                hw.vram[i] = 0x5A.toByte()
            }
            refresh()
            val after = hw.vram.copyOfRange(objSmsStart, objSmsStart + objSmsSize)
            assertTrue(
                after.contentEquals(expectedSms),
                "$name exit refreshBMapGraphics must force-sync SMS OBJ VRAM immediately",
            )
        }
    }

    @Test
    fun `BUG-dev5 chapter status RIGHT and LEFT toggle works with null boss and render`() {
        assumeInputs()
        val keysRef = intArrayOf(0)
        val boot = bootAtPlayerPhase(keysRef)
        val cs = checkNotNull(boot.chapterStatus)

        cs.startChapterStatusScreen(null)
        repeat(30) {
            boot.frame()
            boot.render()
        }
        val proc = checkNotNull(boot.engine.find(cs.script))
        val st = proc.state as ChapterStatusProcState
        st.units[1] = 0

        keysRef[0] = 0x10 // RIGHT
        boot.frame()
        boot.render()
        keysRef[0] = 0
        repeat(10) { boot.frame(); boot.render() }
        assertEquals(1, st.unitIndex, "RIGHT must toggle to unitIndex 1 even when boss is null")

        keysRef[0] = 0x20 // LEFT
        boot.frame()
        boot.render()
        keysRef[0] = 0
        repeat(10) { boot.frame(); boot.render() }
        assertEquals(0, st.unitIndex, "LEFT must toggle back to unitIndex 0")

        keysRef[0] = 0x02 // B
        boot.frame()
        boot.render()
        keysRef[0] = 0
        var guard = 0
        while (boot.loop.bmSt.lock != 0 && guard++ < 240) {
            boot.frame()
            boot.render()
        }
        assertEquals(0, boot.loop.bmSt.lock, "ChapterStatus must exit cleanly without locking")
    }

    @Test
    fun `BUG-dev5 chapter 1 chapter status RIGHT and LEFT toggle works with boss Breguet and render`() {
        assumeInputs()
        val keysRef = intArrayOf(0)
        val boot = bootAtPlayerPhase(keysRef)
        val ch1Ewram = ref.run("ram_trace_prologue_end").region("f25510", "ewram")
        boot.units.loadFrom(ch1Ewram)
        boot.control.playSt.chapterIndex = 1
        boot.control.playSt.chapterTurnNumber = 1

        val cs = checkNotNull(boot.chapterStatus)
        val bossId = cs.getEnemyBossUnit()
        assertEquals(0x81, bossId, "Chapter 1 Turn 1 boss Breguet should be unit 0x81")

        cs.startChapterStatusScreen(null)
        repeat(30) {
            boot.frame()
            boot.render()
        }
        val proc = checkNotNull(boot.engine.find(cs.script))
        val st = proc.state as ChapterStatusProcState
        assertEquals(0x81, st.units[1], "Chapter 1 ChapterStatus must populate boss Breguet in units[1]")

        keysRef[0] = 0x10 // RIGHT -> Breguet
        boot.frame()
        boot.render()
        keysRef[0] = 0
        repeat(15) { boot.frame(); boot.render() }
        assertEquals(1, st.unitIndex, "RIGHT must toggle to Breguet (unitIndex 1)")

        keysRef[0] = 0x20 // LEFT -> Eirika
        boot.frame()
        boot.render()
        keysRef[0] = 0
        repeat(15) { boot.frame(); boot.render() }
        assertEquals(0, st.unitIndex, "LEFT must toggle back to Eirika (unitIndex 0)")

        keysRef[0] = 0x02 // B
        boot.frame()
        boot.render()
        keysRef[0] = 0
        var guard = 0
        while (boot.loop.bmSt.lock != 0 && guard++ < 240) {
            boot.frame()
            boot.render()
        }
        assertEquals(0, boot.loop.bmSt.lock, "Chapter 1 ChapterStatus must exit cleanly without locking")
    }

    @Test
    fun `BUG-dev6 guide moveGuideDetailText renders all 4 visible lines without clobbering`() {
        assumeInputs()
        val rom = RomView.ofRom(romBytes())
        val keysRef = intArrayOf(0)
        val boot = bootAtPlayerPhase(keysRef)
        val hw = boot.ui.env.hardware
        val text = boot.talkScene.text
        val messages = boot.talkScene.messages
        val state = GuideState()
        val guideScreen = boot.guideScreen!!
        val draw = GuideDraw(rom, hw, boot.flags, text, messages, state)
        val listScroll = GuideListScroll(
            boot.engine,
            rom,
            hw,
            boot.flags,
            boot.keys,
            text,
            messages,
            state,
            draw,
            guideScreen::putGuideBottomBarText,
        )
        val details = GuideDetails(
            boot.engine,
            rom,
            hw,
            boot.flags,
            boot.keys,
            text,
            messages,
            state,
            draw,
            listScroll,
            playSoundEffect = {},
            lockMenuScrollBar = {},
            unlockMenuScrollBar = {},
            endMenuScrollBar = {},
            endMuralBackground = {},
            drawSpritesScript = { boot.guideScreen!!.script },
        )

        text.resetText()
        for (i in state.entryTexts.indices) {
            text.initText(state.entryTexts[i], 19)
        }
        // Pick a real multi-line guide entry (entry 0 has >= 4 lines in vanilla ROM).
        val bg1 = hw.mapBuffer(1)
        bg1.fill(0)
        details.moveGuideDetailText(0, GuideDetails.DETAILS_STAY)
        assertTrue(state.numDetailLines >= 2, "Guide entry 0 should be multi-line (got ${state.numDetailLines})")
        val visibleLines = minOf(state.numDetailLines, 4)
        for (row in 0 until visibleLines) {
            val rowOff = 11 + row * 0x40 + 0x100
            val nonZero = (0 until 10).any { bg1[rowOff + it].toInt() != 0 }
            assertTrue(nonZero, "Guide detail row $row (bg1[$rowOff..]) must be drawn, not clobbered by title")
        }
    }

    @Test
    fun `BUG-dev11 ActionData encodeFields and decodeFields round-trip all modelled bytes`() {
        val src = ActionData().apply {
            subjectIndex = 1
            targetIndex = 0x42
            xMove = 2
            yMove = 3
            moveCount = 4
            unitActionType = SeizeAction.UNIT_ACTION_SEIZE
            itemSlotIndex = 1
            xOther = 7
            yOther = 8
            trapType = 5
            suspendPointType = 1
        }
        val buf = ByteArray(0x38)
        src.encodeFields(buf)
        val dst = ActionData().apply { decodeFields(buf) }
        assertEquals(src.subjectIndex, dst.subjectIndex)
        assertEquals(src.targetIndex, dst.targetIndex)
        assertEquals(src.xMove, dst.xMove)
        assertEquals(src.yMove, dst.yMove)
        assertEquals(src.moveCount, dst.moveCount)
        assertEquals(src.unitActionType, dst.unitActionType)
        assertEquals(src.itemSlotIndex, dst.itemSlotIndex)
        assertEquals(src.xOther, dst.xOther)
        assertEquals(src.yOther, dst.yOther)
        assertEquals(src.trapType, dst.trapType)
        assertEquals(src.suspendPointType, dst.suspendPointType)
    }

    @Test
    fun `BUG-dev11 resuming from Ch1 seize suspend restores actionData and does not crash`() {
        assumeInputs()
        val rom = RomView.ofRom(romBytes())
        var savedSram = ref.run("ram_trace_prologue_resume").sram("s01001").copyOf()
        val save = object : SaveStorage {
            override fun load(dest: ByteArray): Boolean {
                savedSram.copyInto(dest)
                return true
            }

            override fun store(src: ByteArray) {
                savedSram = src.copyOf()
            }
        }

        // 1. Boot to player phase, switch to Ch1, place Eirika on gate (2,2), suspend during Seize.
        val pulse = arrayOf<Any>(0, 1)
        var frame = 0
        var ready = false
        val boot = Fe8Boot(
            rom,
            @Suppress("UNCHECKED_CAST")
            ({ if (ready) 0 else pulse[if (frame % 20 in 5..8) 1 else 0] } as () -> Int),
            RngService(),
            saveStorage = save,
        )
        while (frame < 3000 && boot.engine.find(boot.playerPhaseScript)?.scrCur != 16) {
            boot.frame()
            frame++
        }
        assertEquals(16, boot.engine.find(boot.playerPhaseScript)?.scrCur, "idle player phase")
        ready = true

        boot.control.playSt.chapterIndex = 1
        boot.control.playSt.chapterModeIndex = 1
        boot.control.playSt.chapterStateBits = boot.control.playSt.chapterStateBits and (1 shl 3).inv()
        val eirika = boot.units.index(1)
        val off = boot.units.unitOffset(eirika)
        boot.units.bytes[off + 0x10] = 2
        boot.units.bytes[off + 0x11] = 2
        val active = checkNotNull(boot.liveActiveUnit)
        active.unit = eirika
        active.unitId = eirika
        active.action.subjectIndex = eirika
        active.action.xMove = 2
        active.action.yMove = 2
        active.action.unitActionType = SeizeAction.UNIT_ACTION_SEIZE
        active.action.suspendPointType = BattleMapStart.SUSPEND_POINT_DURINGACTION
        checkNotNull(boot.playerPhase).hooks.writeSuspendSave(BMapMain.SAVE_ID_SUSPEND)

        // 2. Cold-restart a brand new Fe8Boot sharing the saved SRAM and resume automatically.
        var rFrame = 0
        val resumed = Fe8Boot(
            rom,
            @Suppress("UNCHECKED_CAST")
            ({ pulse[if (rFrame % 20 in 5..8) 1 else 0] } as () -> Int),
            RngService(),
            saveStorage = save,
        )
        assertTrue(
            resumed.saveLib.isValidSuspendSave(BMapMain.SAVE_ID_SUSPEND),
            "Suspend save written before Seize must be valid on cold restart",
        )
        var sawDuringActionResume = false
        while (rFrame < 3000) {
            resumed.frame()
            resumed.render()
            rFrame++
            val act = resumed.liveActiveUnit
            if (act != null && act.action.unitActionType == SeizeAction.UNIT_ACTION_SEIZE) {
                assertEquals(eirika, act.action.subjectIndex, "restored subjectIndex")
                sawDuringActionResume = true
            }
            if (sawDuringActionResume && resumed.eventEngine.eventEngineExists()) break
        }
        assertTrue(
            sawDuringActionResume,
            "Cold resume from Ch1 Seize suspend must restore ActionData and execute Seize without crashing",
        )
    }

    @Test
    fun `BUG-dev10 Ch1 post-seize world map runs Ch2 beginning event without stall or skip`() {
        assumeInputs()
        val romView = RomView(listOf(0x08000000 to romFile.readBytes()))
        var frame = 0
        // Tap A periodically to advance dialogue; never press START so we do not skip.
        val boot = Fe8Boot(
            romView,
            @Suppress("UNCHECKED_CAST")
            ({ if (frame % 30 in 5..6) 0x01 else 0 } as () -> Int),
            RngService(),
        )
        // Put gPlaySt and gGMData at the state immediately after seizing Chapter 1.
        boot.control.playSt.chapterIndex = 1 // CHAPTER_L_1 (Ch1)
        val gm = boot.worldMapData
        gm.currentNode = 1 // WM_NODE_CastleFrelia
        gm.setNodeState(0, 1) // BorderMulan valid
        gm.setNodeState(1, 1) // CastleFrelia valid
        gm.openPathsLength = 1
        gm.setOpenPath(0, 0) // WM_PATH_00
        gm.stateRaw = 0
        gm.setUnitId(0, 1) // Eirika
        gm.setUnitLocation(0, 1) // CastleFrelia
        gm.setUnitState(0, 1)

        // Stop the default title GameControl so only the post-Ch1 world map runs.
        boot.engine.end(boot.engine.find(boot.control.script))
        // Start the world map wrapper just like GameControl does after Ch1 ends.
        boot.control.hooks.worldMapWrapperProvider?.let { provider ->
            boot.engine.start(provider(), 3)
        } ?: error("worldMapWrapperProvider not wired")

        val maxFrames = 2000
        var sawWm = false
        var sawEvent = false
        var sawPath1 = false
        var sawNode2Valid = false
        var sawSkipFlag = false
        var reachedLoop = false
        var lastEventPc = -1
        var stuckFrames = 0
        var maxStuckFrames = 0
        var maxStuckPc = -1
        while (frame < maxFrames) {
            boot.frame()
            boot.render()
            frame++
            val wmProc = boot.engine.procs.firstOrNull {
                it.script?.name == "ProcScr_WorldMapMain"
            }
            if (wmProc != null) {
                sawWm = true
                if (wmProc.scrCur >= 29) reachedLoop = true
            }
            if (gm.openPathsLength >= 2 && gm.openPath(1) == 1) sawPath1 = true
            if (gm.nodeState(2) and 1 != 0) sawNode2Valid = true
            if (gm.stateRaw and 0x40 != 0) sawSkipFlag = true
            val evProc = boot.engine.procs.firstOrNull {
                it.state is fe8.game.event.EventEngineProc
            }?.state as? fe8.game.event.EventEngineProc
            if (evProc != null) {
                sawEvent = true
                val pc = evProc.pEventCurrent
                if (pc == lastEventPc) {
                    stuckFrames++
                    if (stuckFrames > maxStuckFrames) {
                        maxStuckFrames = stuckFrames
                        maxStuckPc = pc
                    }
                } else {
                    lastEventPc = pc
                    stuckFrames = 0
                }
            } else {
                stuckFrames = 0
            }
            if (sawEvent && reachedLoop) break
        }
        val eventStillRunning = boot.eventEngine.eventEngineExists()
        assertTrue(sawWm, "World map must start after Ch1 seize")
        assertTrue(sawEvent, "Ch2 beginning event must execute")
        assertTrue(sawNode2Valid, "Ch2 beginning event must reveal Ide (node 2) via Event97/99")
        assertTrue(sawPath1, "Ch2 beginning event must open WM_PATH_01 via Event90")
        assertTrue(!sawSkipFlag, "Ch2 beginning event must not prematurely set GM_STATE_SKIPPED")
        assertTrue(
            !eventStillRunning,
            "Ch2 beginning event must finish cleanly (lastEventPc=0x${lastEventPc.toString(16)}, " +
                "maxStuck=$maxStuckFrames at 0x${maxStuckPc.toString(16)})",
        )
        assertTrue(
            reachedLoop,
            "ProcScr_WorldMapMain must advance past WorldMap_PostBeginningEvent into " +
                "WorldMap_Loop (frame=$frame)",
        )
    }

    @Test
    fun `BUG-dev10 GmapBaseEntry uses PROC_MARK_WMSTUFF 8 and syncs palette on end`() {
        val engine = gbafe.proc.ProcEngine()
        val hw = gbafe.render.BgHardware()
        val gmData = fe8.game.worldmap.GmData(ByteArray(0x10000), gbafe.core.rng.RngService())
        val baseEntry = fe8.game.worldmap.WorldMapBaseEntry(engine, hw, gmData, { null })
        val lcd = hw.lcd
        lcd.bldcnt = 0x1234
        lcd.blendCoeffA = 7
        lcd.blendCoeffB = 9
        lcd.blendY = 3
        val proc = requireNotNull(baseEntry.startGmBaseEntry(nodeId = 2, speedMode = 1)) {
            "startGmBaseEntry must create a proc"
        }
        assertTrue(
            proc.mark == 8,
            "gProcScr_GmapBaseEntry must use PROC_MARK_WMSTUFF (8), got ${proc.mark}",
        )
        // Step once to run init() and overwrite blend registers.
        engine.run(engine.root(3))
        // End the proc to trigger onEnd() and verify blend restore + palette sync.
        hw.modifiedPalette = false
        baseEntry.endGmBaseEntry()
        assertTrue(lcd.bldcnt == 0x1234, "onEnd must restore BLDCNT")
        assertTrue(lcd.blendCoeffA == 7, "onEnd must restore BLDALPHA coeff A")
        assertTrue(lcd.blendCoeffB == 9, "onEnd must restore BLDALPHA coeff B")
        assertTrue(lcd.blendY == 3, "onEnd must restore BLDY")
        assertTrue(hw.modifiedPalette, "onEnd must call enablePaletteSync()")
    }

    private companion object {
        const val FIRST_RED = 0x81
        const val LAST_RED = 0xC0
        const val UNIT_SIZE = 0x48
        const val OFF_ITEMS = 0x1E
        const val R_BUTTON = 0x100
        const val B_BUTTON = 0x002
        const val A_BUTTON = 0x001
    }
}
