package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BmBattle
import fe8.game.bm.BmSt
import fe8.game.bm.CamMove
import fe8.game.bm.ChapterData
import fe8.game.bm.ChapterMapGfx
import fe8.game.bm.ItemInfo
import fe8.game.bm.ItemMenuLine
import fe8.game.bm.Mu
import fe8.game.bm.MuProc
import fe8.game.bm.MuUnit
import fe8.game.bm.PlaySt
import fe8.game.bm.SupportReliance
import fe8.game.bm.UnitLoader
import fe8.game.bm.UnitSpriteHandles
import fe8.game.bm.UnitSprites
import fe8.game.bm.UnitTable
import fe8.game.save.PidStats
import fe8.game.scene.PortraitData
import fe8.game.statscreen.StatBarGfx
import fe8.game.statscreen.StatScreen
import fe8.game.statscreen.StatScreenChrome
import fe8.game.statscreen.StatScreenEffects
import fe8.game.statscreen.StatScreenFace
import fe8.game.statscreen.StatScreenHelp
import fe8.game.statscreen.StatScreenLeftPanel
import fe8.game.statscreen.StatScreenPage0
import fe8.game.statscreen.StatScreenPage1
import fe8.game.statscreen.StatScreenPage2
import fe8.game.statscreen.StatScreenState
import fe8.game.text.Fe8Text
import fe8.game.ui.GreenText
import fe8.game.ui.HelpBox
import fe8.game.ui.HelpBoxExtInfo
import fe8.game.ui.HelpBoxMoveCtrl
import fe8.game.ui.HelpPromptSprite
import fe8.game.ui.ItemIcon
import fe8.game.ui.MsgSpecialPrefix
import fe8.game.ui.UiFrame
import fe8.game.ui.UiHand
import gba.core.VerifiesPort
import gba.testkit.GbaMem
import gba.testkit.ReferenceData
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
import gbafe.text.TextHost
import gbafe.text.TextSystem
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertArrayEquals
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
 * Differential verification of `IS-1k` ([StatScreenFace], [StatScreen] display/input/close/help
 * coordinator, [UiFrame.unpackUiBarPalette], [Mu.startUiMu], and [Mu.setMuScreenPosition])
 * against `ram_trace_prologue_statscreen` (`IS-cap1`), covering:
 * - `UnpackUiBarPalette` and `RegisterBlankTile`
 * - `PutFace80x72`, `PutFace80x72_Core`, `PutFace80x72_Standard`, and `ShouldFaceBeRaised` across
 *   Eirika, Seth, and Soldier 1 class card
 * - `StartUiMu` and `SetMuScreenPosition` (`MU_STATE_DISPLAY_UI` and unit-slide positioning)
 * - `DisplayPage` (Pages `0`, `1`, `2`) and `StatScreen_Display` (Eirika, Seth, Soldier 1)
 * - End-to-end `gProcScr_StatScreen` + `StatScreen_OnIdle` + `StatScreen_ResumeFromHelp` +
 *   `StatScreen_OnClose` over both the player session (`f1325..1998`) and enemy Soldier 1 session
 *   (`f2085..2148`).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class StatScreenLoopDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private var romBytesCache: ByteArray? = null

    @AfterAll
    fun releaseCachedRom() {
        romBytesCache = null
    }

    private class Harness(
        val run: ReferenceData.Run,
        val romBytes: ByteArray,
    ) {
        val rom = RomView.ofRom(romBytes)
        val engine = ProcEngine().also { it.init() }
        val hardware = BgHardware()
        val oam = OamBuffer()
        val layers = SpriteLayers()
        val playSt = PlaySt()
        val bmSt = BmSt()
        val keys = KeyStatus()
        val units = UnitTable(rom)
        val pidStats = PidStats(rom)
        val chapterData = ChapterData(rom)
        val unitSprites = UnitSprites(rom, hardware, bmSt)
        val spriteHandles = UnitSpriteHandles(rom, unitSprites, units)
        val chapterMapGfx = ChapterMapGfx(rom, chapterData, hardware, playSt)
        val camMove = CamMove(engine, bmSt)
        val mu = Mu(engine, bmSt, playSt, keys, camMove.script, rom = rom)
        val state = StatScreenState()
        val statBarGfx = StatBarGfx()
        val items = ItemInfo(rom)
        val drawnIconLookupTable = ByteArray(ItemIcon.MAX_ICON_COUNT * ItemIcon.ICON_ENTRY_SIZE)
        val iconGfxIdLookupTable = ByteArray(ItemIcon.MAX_ICON_GFX_COUNT)
        val muUnit = MuUnit(0, 0, 0, 0, 0)

        private var terrainEwram: ByteArray = ByteArray(0)
        var clock: Int = 0
        var suspendCalls = 0
        var resumeCalls = 0
        var clearVCountCalls = 0
        var endFaceBlinkCalls = 0
        val playedSounds = mutableListOf<Int>()

        val unitLoader = UnitLoader(
            table = units,
            rom = rom,
            unsealedCharacter = { if (it == 0) playSt.unk1C0 else playSt.unk1C1 },
            rng = RngService(),
            isHardMode = { (playSt.chapterStateBits and PLAY_FLAG_HARD) != 0 },
        )

        val battle = BmBattle(
            rom = rom,
            table = units,
            loader = unitLoader,
            playSt = playSt,
            bmSt = bmSt,
            terrainAt = { y, x -> readTerrainAt(terrainEwram, y, x) },
        )

        val reliance = SupportReliance(
            rom = rom,
            table = units,
            playSt = playSt,
            gameStateBits = { bmSt.gameStateBits },
        )

        private val textHost = object : TextHost {
            override fun language(): Int = 1

            override fun applyTextPalette(talk: Boolean, palid: Int) {
                val palAddr = PAL_TEXT + if (talk) 0x20 else 0
                val base = palid * 16
                for (i in 0 until 16) {
                    hardware.palette[base + i] = rom.u16(palAddr + 2 * i).toShort()
                }
                hardware.palette[base] = 0
                hardware.enablePaletteSync()
            }

            override fun readVram32(addr: Int): Int {
                val offset = addr - VRAM_BASE
                return (hardware.vram[offset].toInt() and 0xFF) or
                    ((hardware.vram[offset + 1].toInt() and 0xFF) shl 8) or
                    ((hardware.vram[offset + 2].toInt() and 0xFF) shl 16) or
                    ((hardware.vram[offset + 3].toInt() and 0xFF) shl 24)
            }

            override fun writeVram32(addr: Int, value: Int) {
                val offset = addr - VRAM_BASE
                for (k in 0..3) {
                    hardware.vram[offset + k] = (value shr (8 * k)).toByte()
                }
            }

            override fun clearVram(dest: Int, byteCount: Int) {
                val offset = dest - VRAM_BASE
                hardware.vram.fill(0, offset, offset + byteCount)
            }
        }

        val text = TextSystem(romBytes, textHost, Fe8Text.CONFIG)

        val messages = MsgStrings(
            romBytes,
            MsgHuffman(
                romBytes,
                MSG_HUFFMAN_TREE - RomView.ROM_BASE,
                u32(romBytes, MSG_HUFFMAN_ROOT - RomView.ROM_BASE) and 0x01FFFFFF,
            ),
            MSG_TABLE - RomView.ROM_BASE,
        )

        val itemMenuLine = ItemMenuLine(
            items = items,
            text = text,
            messages = messages,
            hardware = hardware,
            rom = rom,
            drawnIconLookupTable = drawnIconLookupTable,
            iconGfxIdLookupTable = iconGfxIdLookupTable,
        )

        val leftPanel = StatScreenLeftPanel(
            state = state,
            hardware = hardware,
            rom = rom,
            units = units,
            unitLoader = unitLoader,
            battle = battle,
            pidStats = pidStats,
            playSt = playSt,
            bmSt = bmSt,
            text = text,
            messages = messages,
            isFirstPlaythrough = { true },
        )

        val page0 = StatScreenPage0(
            state = state,
            hardware = hardware,
            rom = rom,
            units = units,
            battle = battle,
            reliance = reliance,
            leftPanel = leftPanel,
            text = text,
            messages = messages,
            statBarGfx = statBarGfx,
            drawnIconLookupTable = drawnIconLookupTable,
            iconGfxIdLookupTable = iconGfxIdLookupTable,
        )

        val page1 = StatScreenPage1(
            state = state,
            rom = rom,
            units = units,
            unitLoader = unitLoader,
            items = items,
            battle = battle,
            leftPanel = leftPanel,
            text = text,
            messages = messages,
            itemMenuLine = itemMenuLine,
        )

        val page2 = StatScreenPage2(
            state = state,
            hardware = hardware,
            rom = rom,
            units = units,
            items = items,
            reliance = reliance,
            text = text,
            messages = messages,
            statBarGfx = statBarGfx,
            drawnIconLookupTable = drawnIconLookupTable,
            iconGfxIdLookupTable = iconGfxIdLookupTable,
        )

        val face = StatScreenFace(rom) { endFaceBlinkCalls++ }

        val greenText = GreenText(engine, rom, hardware, { clock })

        val chrome = StatScreenChrome(
            engine = engine,
            rom = rom,
            hardware = hardware,
            oam = oam,
            layers = layers,
            state = state,
            gameClock = { clock },
            units = units,
        )

        val effects = StatScreenEffects(
            engine = engine,
            hardware = hardware,
            state = state,
            units = units,
            lcd = hardware.lcd,
        )

        val prompt = HelpPromptSprite(engine, layers, hardware, rom)
        val specialPrefix = MsgSpecialPrefix(rom, messages, playSt) { 0 }
        val helpBox = HelpBox(
            engine = engine,
            layers = layers,
            hardware = hardware,
            rom = rom,
            text = text,
            helpPrompt = prompt,
            messages = messages,
            textSpeed = { playSt.textSpeed },
        ).also { hb ->
            hb.hooks.playSoundEffect = { playedSounds.add(it) }
            hb.hooks.stringInsertSpecialPrefix = specialPrefix::stringInsertSpecialPrefixByCtrl
            HelpBoxExtInfo(items, messages, text).wireExtInfo(hb)
        }
        val uiHand = UiHand(rom, layers)
        val helpMoveCtrl = HelpBoxMoveCtrl(
            engine = engine,
            helpBox = helpBox,
            uiHand = uiHand,
            hooks = HelpBoxMoveCtrl.Hooks(
                newKeys = { keys.newKeys },
                repeatedKeys = { keys.repeatedKeys },
                gameClock = { clock },
                playSoundEffect = { playedSounds.add(it) },
            ),
        )
        val ssHelp = StatScreenHelp(
            state = state,
            helpBox = helpBox,
            moveCtrl = helpMoveCtrl,
            rom = rom,
            units = units,
            itemInfo = items,
            supportReliance = reliance,
        )

        val statScreen = StatScreen(
            engine = engine,
            rom = rom,
            hardware = hardware,
            playSt = playSt,
            units = units,
            pidStats = pidStats,
            state = state,
        )

        init {
            chapterMapGfx.resetText = { text.resetText() }
            chapterMapGfx.loadLegacyUiFrameGraphics = {
                val color = playSt.windowColor
                rom.decompressInto(rom.u32(LEGACY_FRAME_IMAGES + 4 * color), hardware.vram, 0)
                val palAddr = rom.u32(LEGACY_FRAME_PALETTES + 4 * color)
                for (i in 0 until 16) {
                    hardware.palette[16 + i] = rom.u16(palAddr + 2 * i).toShort()
                }
                hardware.enablePaletteSync()
            }
            chapterMapGfx.resetIconGraphics = {
                ItemIcon.resetIconGraphics(drawnIconLookupTable, iconGfxIdLookupTable)
            }
            chapterMapGfx.loadIconPalettes = { palId ->
                ItemIcon.loadIconPalettes(hardware, rom, palId)
            }

            statScreen.wireCoreCallbacks()
            statScreen.hooks.sub80156D4 = { chapterMapGfx.sub80156D4() }
            statScreen.hooks.applyUnitSpritePalettes = { unitSprites.applyUnitSpritePalettes() }
            statScreen.hooks.unpackUiBarPalette = { palId ->
                UiFrame.unpackUiBarPalette(hardware, rom, playSt.windowColor, palId)
            }
            statScreen.hooks.clearSlide = { proc -> effects.clearSlide(proc) }
            statScreen.hooks.bMapDispSuspend = { suspendCalls++ }
            statScreen.hooks.bMapDispResume = { resumeCalls++ }
            statScreen.hooks.endAllMus = { mu.endAllMus() }
            statScreen.hooks.startGreenText = { proc -> greenText.startGreenText(proc) }
            statScreen.hooks.endGreenText = { greenText.endGreenText() }
            statScreen.hooks.playSoundEffect = { playedSounds.add(it) }
            statScreen.hooks.glowyBlendCtrlScript = { chrome.glowBlendCtrlScript }
            statScreen.hooks.pageNameCtrlScript = { chrome.pageNameCtrlScript }
            statScreen.hooks.pageNumCtrlScript = { chrome.pageNumCtrlScript }
            statScreen.hooks.bgOffsetCtrlScript = { chrome.bgOffCtrlScript }

            statScreen.hooks.newKeys = { keys.newKeys }
            statScreen.hooks.repeatedKeys = { keys.repeatedKeys }
            statScreen.hooks.resetText = { text.resetText() }
            statScreen.hooks.resetIconGraphics = {
                ItemIcon.resetIconGraphics(drawnIconLookupTable, iconGfxIdLookupTable)
            }
            statScreen.hooks.initTexts = { leftPanel.initTexts() }
            statScreen.hooks.displayLeftPanel = { leftPanel.displayLeftPanel() }
            statScreen.hooks.displayPage0 = { page0.displayPage0() }
            statScreen.hooks.displayPage1 = { page1.displayPage1() }
            statScreen.hooks.displayPage2 = { page2.displayPage2() }
            statScreen.hooks.putFace80x72 = { proc, tm, at, fid, tileId, palId ->
                face.putFace80x72(proc, hardware, rom, statBarGfx, tm, at, fid, tileId, palId)
            }
            statScreen.hooks.getUnitPortraitId = { unitId ->
                unitLoader.getUnitPortraitId(unitId, playSt.chapterIndex)
            }
            statScreen.hooks.startUiMu = { unitId, x, y ->
                muUnit.address = UnitTable.BLUE_ADDRESS + units.unitOffset(unitId)
                muUnit.xPos = units.xPos(unitId)
                muUnit.yPos = units.yPos(unitId)
                muUnit.classId = units.classId(unitId)
                muUnit.state = units.state(unitId)
                muUnit.ballistaItem = 0
                muUnit.spritePalette = spriteHandles.getUnitSpritePalette(unitId)
                mu.startUiMu(muUnit, x, y)
            }
            statScreen.hooks.startPageSlide = { key, newPage, parent ->
                effects.startPageSlide(key, newPage, parent)
            }
            statScreen.hooks.findNextUnit = { unitId, dir ->
                effects.findNextUnit(unitId, dir)
            }
            statScreen.hooks.startUnitSlide = { unitId, dir, parent ->
                effects.startUnitSlide(unitId, dir, parent)
            }
            statScreen.hooks.startStatScreenHelp = { pageId, parent ->
                ssHelp.startStatScreenHelp(pageId, parent)
            }
            statScreen.hooks.getLastHelpBoxInfo = { helpBox.getLastHelpBoxInfo() }
            statScreen.hooks.clearVCountInterrupt = { clearVCountCalls++ }

            effects.hooks.displayPage = { pageId -> statScreen.displayPage(pageId) }
            effects.hooks.playSoundEffect = { playedSounds.add(it) }
            effects.hooks.setMuScreenPosition = { muProc, x, y ->
                if (muProc is Proc) mu.setMuScreenPosition(muProc, x, y)
            }
            effects.hooks.statScreenDisplay = { proc -> statScreen.display(proc!!) }
            effects.hooks.findStatScreenProc = { engine.find(statScreen.script) }
            effects.hooks.endGlowBlendCtrl = { proc -> chrome.endGlowBlendCtrl(proc) }
            effects.hooks.startGlowBlendCtrl = { chrome.startGlowBlendCtrl() }
        }

        fun seedFrom(
            ewram: ByteArray,
            iwram: ByteArray? = null,
            vram: ByteArray? = null,
            terrainDump: ByteArray = ewram,
        ) {
            terrainEwram = terrainDump
            playSt.decode(ewram, GPLAYST - GbaMem.EWRAM)
            bmSt.decode(ewram, GBMST - GbaMem.EWRAM)
            units.loadFrom(ewram)
            ewram.copyInto(
                pidStats.data,
                0,
                GPID_STATS_DATA - GbaMem.EWRAM,
                GPID_STATS_DATA - GbaMem.EWRAM + PidStats.SIZE,
            )
            for (c in 0 until 512) {
                hardware.palette[c] = u16(ewram, GPALETTE_BUFFER - GbaMem.EWRAM + c * 2).toShort()
            }
            for (bg in 0..3) {
                val tmOff = BG0_TILEMAP - GbaMem.EWRAM + bg * 0x800
                val buf = hardware.mapBuffer(bg)
                for (i in buf.indices) {
                    buf[i] = u16(ewram, tmOff + i * 2).toShort()
                }
            }
            if (iwram != null) {
                hardware.lcd.readFrom(iwram, GLCD_CONTROL - GbaMem.IWRAM)
            }
            if (vram != null) {
                vram.copyInto(hardware.vram)
            }
            state.info.unk00 = u8(ewram, S_STATSCREEN_INFO - GbaMem.EWRAM)
            state.info.unitId = u8(ewram, S_STATSCREEN_INFO - GbaMem.EWRAM + 1)
            state.info.config = u16(ewram, S_STATSCREEN_INFO - GbaMem.EWRAM + 2)
            ewram.copyInto(
                drawnIconLookupTable,
                0,
                DRAWN_ICON_LOOKUP - GbaMem.EWRAM,
                DRAWN_ICON_LOOKUP - GbaMem.EWRAM + drawnIconLookupTable.size,
            )
            ewram.copyInto(
                iconGfxIdLookupTable,
                0,
                ICON_GFX_ID_LOOKUP - GbaMem.EWRAM,
                ICON_GFX_ID_LOOKUP - GbaMem.EWRAM + iconGfxIdLookupTable.size,
            )
            text.activeFont.chrCounter = u16(ewram, G_DEFAULT_FONT + 0x12 - GbaMem.EWRAM)
        }

        fun stepFrame() {
            clock++
            layers.clear()
            engine.run(engine.root(2))
            engine.run(engine.root(3))
            engine.run(engine.root(5))
        }
    }

    private fun openContext(): Pair<ReferenceData.Run, ByteArray> {
        assumeTrue(ref.available, "mGBA reference data not present (run tools/setup.sh)")
        val romFile = File(
            System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
            "baserom.gba",
        )
        assumeTrue(romFile.isFile, "ROM not present (run tools/setup.sh)")
        val romBytes = romBytesCache ?: romFile.readBytes().also { romBytesCache = it }
        val run = ref.run(RUN)
        assumeTrue(
            run.hasWatch("procs") &&
                run.hasWatch("keys") &&
                run.hasWatch("statscreen") &&
                run.hasWatch("gplayst"),
            "$RUN lacks required watches",
        )
        return run to romBytes
    }

    @Test
    @VerifiesPort("UnpackUiBarPalette", "RegisterBlankTile")
    fun `unpackUiBarPalette and registerBlankTile match IS-cap1 palette and VRAM`() {
        val (run, romBytes) = openContext()
        val h = Harness(run, romBytes)
        val ewEntry = run.region("call_StatScreen_Display_1_entry", "ewram")
        val vrSettled = run.region("f01350", "vram")

        // Dirty BGPAL_6 and tile 0x400 to ensure both calls write every entry/byte.
        for (i in 0 until 16) {
            h.hardware.palette[StatScreenState.BGPAL_6 * 16 + i] = 0x1234.toShort()
        }
        h.hardware.modifiedPalette = false
        h.hardware.vram.fill(0x5A, BLANK_TILE * 0x20, (BLANK_TILE + 1) * 0x20)

        UiFrame.unpackUiBarPalette(h.hardware, h.rom, 0, StatScreenState.BGPAL_6)
        assertTrue(h.hardware.modifiedPalette, "enablePaletteSync called")
        for (i in 0 until 16) {
            val idx = StatScreenState.BGPAL_6 * 16 + i
            assertEquals(
                u16(ewEntry, GPALETTE_BUFFER - GbaMem.EWRAM + idx * 2),
                h.hardware.palette[idx].toInt() and 0xFFFF,
                "BGPAL_6[$i]",
            )
        }

        h.statScreen.registerBlankTile(BLANK_TILE)
        assertArrayEquals(
            vrSettled.copyOfRange(BLANK_TILE * 0x20, (BLANK_TILE + 1) * 0x20),
            h.hardware.vram.copyOfRange(BLANK_TILE * 0x20, (BLANK_TILE + 1) * 0x20),
            "RegisterBlankTile(0x400) zeroed VRAM tile",
        )
    }

    @Test
    @VerifiesPort(
        "PutFace80x72",
        "PutFace80x72_Core",
        "PutFace80x72_Standard",
        "ShouldFaceBeRaised",
    )
    fun `putFace80x72 renders Eirika, Seth, and Soldier 1 class card matching IS-cap1`() {
        val (run, romBytes) = openContext()

        data class FaceCase(
            val label: String,
            val entryDump: String,
            val settledDump: String,
            val unitId: Int,
            val expectedFid: Int,
            val isPortrait: Boolean,
        )

        val cases = listOf(
            FaceCase(
                "Eirika",
                "call_StatScreen_Display_1_entry",
                "f01350",
                UNIT_EIRIKA,
                2,
                true,
            ),
            FaceCase(
                "Seth",
                "call_StatScreen_Display_2_entry",
                "f01500",
                UNIT_SETH,
                4,
                true,
            ),
            FaceCase(
                "Soldier 1",
                "call_StatScreen_Display_5_entry",
                "f02110",
                UNIT_SOLDIER1,
                0x74,
                false,
            ),
        )

        for (c in cases) {
            val h = Harness(run, romBytes)
            val ewEntry = run.region(c.entryDump, "ewram")
            val ewSettled = run.region(c.settledDump, "ewram")
            val vrSettled = run.region(c.settledDump, "vram")
            val palSettled = run.region(c.settledDump, "pal")
            h.seedFrom(ewEntry)

            val fid = h.unitLoader.getUnitPortraitId(c.unitId, h.playSt.chapterIndex)
            assertEquals(c.expectedFid, fid, "${c.label}: portrait fid")
            assertFalse(h.face.shouldFaceBeRaised(fid), "${c.label}: ShouldFaceBeRaised == false")

            val dummyProc = h.engine.start(ProcScript("Dummy", listOf(block())), 2)
            h.hardware.modifiedPalette = false
            h.endFaceBlinkCalls = 0

            h.face.putFace80x72(
                dummyProc,
                h.hardware,
                h.rom,
                h.statBarGfx,
                h.hardware.mapBuffer(2),
                tilemapIndex(1, 1),
                fid,
                FACE_CHR,
                StatScreenState.BGPAL_FACE,
            )

            assertEquals(1, h.endFaceBlinkCalls, "${c.label}: Proc_EndEach(gProcScr_08591204)")
            assertTrue(h.hardware.modifiedPalette, "${c.label}: palette sync enabled")

            for (i in 0 until 16) {
                val idx = StatScreenState.BGPAL_FACE * 16 + i
                assertEquals(
                    u16(palSettled, idx * 2),
                    h.hardware.palette[idx].toInt() and 0xFFFF,
                    "${c.label}: BGPAL_FACE[$i]",
                )
            }

            // Compare 10x9 face tilemap region at BG2(1, 1) against settled EWRAM.
            val bg2Off = BG0_TILEMAP - GbaMem.EWRAM + 2 * 0x800
            for (row in 1..9) {
                for (col in 1..10) {
                    val idx = row * 32 + col
                    assertEquals(
                        u16(ewSettled, bg2Off + idx * 2),
                        h.hardware.mapBuffer(2)[idx].toInt() and 0xFFFF,
                        "${c.label}: BG2($col,$row)",
                    )
                }
            }

            // Verify portrait/class-card VRAM at 0x4E0 * 0x20.
            // Portraits decompress 0x1000 bytes (128 4bpp tiles); class cards decompress 10x9 tiles.
            val vramBytes = if (c.isPortrait) 0x1000 else 10 * 9 * 0x20
            val vramStart = FACE_CHR * 0x20
            assertArrayEquals(
                vrSettled.copyOfRange(vramStart, vramStart + vramBytes),
                h.hardware.vram.copyOfRange(vramStart, vramStart + vramBytes),
                "${c.label}: face VRAM",
            )
        }

        // Also directly exercise PutFace80x72_Standard on a fresh tilemap for Eirika.
        val hStd = Harness(run, romBytes)
        val tm = ShortArray(32 * 32)
        val tileref = (StatScreenState.BGPAL_FACE shl 12) + (FACE_CHR and 0x3FF)
        val eirikaFaceInfo = PortraitData.of(2)
        hStd.face.putFace80x72Standard(
            tm,
            tilemapIndex(1, 1),
            tileref,
            hStd.rom.u8(eirikaFaceInfo + 0x14),
            hStd.rom.u8(eirikaFaceInfo + 0x15),
        )
        val ewEirika = run.region("f01350", "ewram")
        val bg2Off = BG0_TILEMAP - GbaMem.EWRAM + 2 * 0x800
        // Rows 5..8 are untouched by the 5-row corner clear in PutFace80x72_Core.
        for (row in 6..9) {
            for (col in 1..10) {
                val idx = row * 32 + col
                assertEquals(
                    u16(ewEirika, bg2Off + idx * 2),
                    tm[idx].toInt() and 0xFFFF,
                    "putFace80x72Standard($col,$row)",
                )
            }
        }
    }

    @Test
    @VerifiesPort("StartUiMu", "SetMuScreenPosition")
    fun `startUiMu and setMuScreenPosition match ProcScr_Mu watch in IS-cap1`() {
        val (run, romBytes) = openContext()
        val names = ProcArrayDump.romNames()
        assumeTrue(names.isNotEmpty(), "decomp nm file not present")
        val procsWatch = run.watch("procs")

        val h = Harness(run, romBytes)
        h.seedFrom(run.region("call_StatScreen_Display_1_entry", "ewram"))

        val muProc = h.statScreen.hooks.startUiMu(UNIT_EIRIKA, 80, 138)
        assertNotNull(muProc, "StartUiMu returned proc")
        val muState = muProc!!.state as MuProc
        assertEquals(Mu.MU_STATE_DISPLAY_UI, muState.state, "MU_STATE_DISPLAY_UI")
        assertEquals(80 shl 4, muState.xQ4, "xQ4 = 80 << 4")
        assertEquals(138 shl 4, muState.yQ4, "yQ4 = 138 << 4")
        assertEquals(5, muProc.rootIndex, "ProcScr_Mu on PROC_TREE_5")

        val watchedMu = ProcArrayDump.ofWatch(procsWatch, 1332, names).find("ProcScr_Mu")!!
        assertEquals(watchedMu.u8(MU_OFF_STATE), muState.state, "watch MU state at f1332")
        assertEquals(
            watchedMu.u16(MU_OFF_X_Q4).toShort().toInt(),
            muState.xQ4,
            "watch MU x_q4 at f1332",
        )
        assertEquals(
            watchedMu.u16(MU_OFF_Y_Q4).toShort().toInt(),
            muState.yQ4,
            "watch MU y_q4 at f1332",
        )

        // Verify SetMuScreenPosition against f1478 (UnitSlide fade-out step on Eirika -> Seth).
        val watched1478 = ProcArrayDump.ofWatch(procsWatch, 1478, names).find("ProcScr_Mu")!!
        val wx = watched1478.u16(MU_OFF_X_Q4).toShort().toInt()
        val wy = watched1478.u16(MU_OFF_Y_Q4).toShort().toInt()
        h.mu.setMuScreenPosition(muProc, wx shr 4, wy shr 4)
        assertEquals(wx, muState.xQ4, "SetMuScreenPosition xQ4 at f1478")
        assertEquals(wy, muState.yQ4, "SetMuScreenPosition yQ4 at f1478")
    }

    @Test
    @VerifiesPort("DisplayPage", "StatScreen_Display")
    fun `displayPage and display match Eirika, Seth, and Soldier 1 across IS-cap1`() {
        val (run, romBytes) = openContext()

        // 1. DisplayPage on Eirika for Pages 0 (f01350), 1 (f01380), and 2 (f01410).
        // Run 0 -> 1 -> 2 sequentially on one harness so icon VRAM slots advance just like IS-cap1.
        val hPage = Harness(run, romBytes)
        hPage.seedFrom(
            run.region("call_StatScreen_Display_1_entry", "ewram"),
            terrainDump = run.region("f01325", "ewram"),
        )
        hPage.state.unit = UNIT_EIRIKA
        hPage.text.resetText()
        ItemIcon.resetIconGraphics(hPage.drawnIconLookupTable, hPage.iconGfxIdLookupTable)
        hPage.leftPanel.initTexts()
        hPage.leftPanel.displayLeftPanel()

        val pageCases = listOf(
            Triple(0, "f01350", "Eirika Page 0"),
            Triple(1, "f01380", "Eirika Page 1"),
            Triple(2, "f01410", "Eirika Page 2"),
        )
        for ((pageId, settledName, label) in pageCases) {
            val ewSettled = run.region(settledName, "ewram")
            hPage.state.page = pageId
            hPage.state.tmScratchA.fill(0x1111.toShort())
            hPage.state.tmScratchC.fill(0x2222.toShort())

            hPage.statScreen.displayPage(pageId)

            assertScratchMatchesRect(hPage, ewSettled, label)
        }

        // 2. StatScreen_Display on Eirika, Seth, and Soldier 1.
        data class DisplayCase(
            val label: String,
            val entryDump: String,
            val exitDump: String,
            val settledDump: String,
            val terrainDump: String,
            val unitId: Int,
            val isPortrait: Boolean,
        )

        val displayCases = listOf(
            DisplayCase(
                "Eirika",
                "call_StatScreen_Display_1_entry",
                "call_StatScreen_Display_1_exit",
                "f01350",
                "f01325",
                UNIT_EIRIKA,
                true,
            ),
            DisplayCase(
                "Seth",
                "call_StatScreen_Display_2_entry",
                "call_StatScreen_Display_2_exit",
                "f01500",
                "f01500",
                UNIT_SETH,
                true,
            ),
            DisplayCase(
                "Soldier 1",
                "call_StatScreen_Display_5_entry",
                "call_StatScreen_Display_5_exit",
                "f02110",
                "f02080",
                UNIT_SOLDIER1,
                false,
            ),
        )

        for (c in displayCases) {
            val h = Harness(run, romBytes)
            val ewEntry = run.region(c.entryDump, "ewram")
            val iwEntry = run.region(c.entryDump, "iwram")
            val ewExit = run.region(c.exitDump, "ewram")
            val ewSettled = run.region(c.settledDump, "ewram")
            val vrSettled = run.region(c.settledDump, "vram")
            val palSettled = run.region(c.settledDump, "pal")
            val terrainEw = run.region(c.terrainDump, "ewram")

            // Seed VRAM from pre-display settled frame (or InitDisplay) so static BG tiles exist.
            h.seedFrom(ewEntry, iwEntry, vrSettled, terrainEw)
            h.state.unit = c.unitId
            h.state.page = 0
            h.state.pageAmt = 0
            h.hardware.modifiedBgs = 0
            h.hardware.modifiedPalette = false

            val proc = h.engine.start(ProcScript("gProcScr_StatScreen", listOf(block())), 2)
            h.statScreen.display(proc)

            assertEquals(StatScreenState.PAGE_MAX, h.state.pageAmt, "${c.label}: pageAmt")
            assertEquals(7, h.hardware.modifiedBgs and 7, "${c.label}: BG0|BG1|BG2 sync")
            assertTrue(h.hardware.modifiedPalette, "${c.label}: palette sync")

            val muProc = h.state.mu
            assertNotNull(muProc, "${c.label}: gStatScreen.mu started")
            val muState = muProc!!.state as MuProc
            assertEquals(Mu.MU_STATE_DISPLAY_UI, muState.state, "${c.label}: MU_STATE_DISPLAY_UI")
            assertEquals(80 shl 4, muState.xQ4, "${c.label}: MU xQ4")
            assertEquals(138 shl 4, muState.yQ4, "${c.label}: MU yQ4")

            // Verify BGPAL_FACE and BGPAL_2 (0x08A01EE4 vs 0x08A01F04).
            for (bank in listOf(StatScreenState.BGPAL_2, StatScreenState.BGPAL_FACE)) {
                for (i in 0 until 16) {
                    val idx = bank * 16 + i
                    assertEquals(
                        u16(palSettled, idx * 2),
                        h.hardware.palette[idx].toInt() and 0xFFFF,
                        "${c.label}: palette[$idx] (bank $bank)",
                    )
                }
            }

            // Full BG0 and BG2 tilemaps (left panel, 10x9 portrait at (1,1), 18x18 page at (12,2)).
            for (bg in listOf(0, 2)) {
                val tmOff = BG0_TILEMAP - GbaMem.EWRAM + bg * 0x800
                val actual = h.hardware.mapBuffer(bg).map { it.toInt() and 0xFFFF }
                val expected = (0 until 0x400).map { u16(ewExit, tmOff + it * 2) }
                assertEquals(expected, actual, "${c.label}: BG$bg tilemap vs exit")
            }

            val vramBytes = if (c.isPortrait) 0x1000 else 10 * 9 * 0x20
            val vramStart = FACE_CHR * 0x20
            assertArrayEquals(
                vrSettled.copyOfRange(vramStart, vramStart + vramBytes),
                h.hardware.vram.copyOfRange(vramStart, vramStart + vramBytes),
                "${c.label}: portrait/card VRAM",
            )
        }
    }

    @Test
    @VerifiesPort(
        "gProcScr_StatScreen",
        "StatScreen_OnIdle",
        "StatScreen_ResumeFromHelp",
        "StatScreen_OnClose",
    )
    fun `full stat screen proc lifecycle matches player and enemy sessions in IS-cap1`() {
        val (run, romBytes) = openContext()
        val keysWatch = run.watch("keys")
        val ssWatch = run.watch("statscreen")
        val playWatch = run.watch("gplayst")

        // Session 1: Player Eirika (f1325..1998): Pages 0->1->2->1->0, unit slides Eirika->Seth->
        // Eirika->Seth, Help Window A, Page 0->1, Help Window B, Page 1->0, B close.
        val h1 = Harness(run, romBytes)
        h1.seedFrom(
            run.region("call_StartStatScreen_1_entry", "ewram"),
            run.region("call_StartStatScreen_1_entry", "iwram"),
            terrainDump = run.region("f01325", "ewram"),
        )
        val parent1 = h1.engine.start(ProcScript("gProcScr_PlayerPhase", listOf(block())), 2)
        h1.statScreen.startStatScreen(UNIT_EIRIKA, parent1)

        val ssProc1 = h1.engine.find(h1.statScreen.script)!!
        assertEquals(3, ssProc1.scrCur, "StartStatScreen pauses at sleep(2)")
        assertEquals(1, parent1.lockCnt, "PlayerPhase blocked")

        // Advance past blacken sleep(2), initDisplay+display+children, and post-display sleep(2).
        while (ssProc1.scrCur != 16) {
            h1.stepFrame()
        }
        assertEquals(1, h1.suspendCalls, "BMapDispSuspend called once")
        assertNotNull(h1.engine.find(h1.chrome.glowBlendCtrlScript))
        assertNotNull(h1.engine.find(h1.chrome.pageNameCtrlScript))
        assertNotNull(h1.engine.find(h1.chrome.pageNumCtrlScript))
        assertNotNull(h1.engine.find(h1.chrome.bgOffCtrlScript))
        assertBg0AndBg2Match(h1, run.region("f01350", "ewram"), "Eirika open Page 0")

        // Page slides: 0 -> 1 (RIGHT), 1 -> 2 (RIGHT), 2 -> 1 (LEFT), 1 -> 0 (LEFT).
        val pageSteps = listOf(
            Triple(1355, 1, "f01380"),
            Triple(1385, 2, "f01410"),
            Triple(1415, 1, "f01440"),
            Triple(1445, 0, "f01470"),
        )
        for ((keyFrame, expectedPage, settledDump) in pageSteps) {
            h1.keys.readFrom(keysWatch.step(keyFrame))
            h1.stepFrame()
            h1.keys.readFrom(keysWatch.step(keyFrame + 1))
            while (ssProc1.lockCnt > 0) {
                h1.stepFrame()
            }
            assertEquals(expectedPage, h1.state.page, "page after f$keyFrame")
            assertFalse(h1.state.inTransition, "settled after f$keyFrame")
            assertBg0AndBg2Match(h1, run.region(settledDump, "ewram"), "settled $settledDump")
        }

        // Unit slides: DOWN Eirika->Seth (f1475), UP Seth->Eirika (f1505), DOWN Eirika->Seth (f1535).
        val unitSteps = listOf(
            Triple(1475, UNIT_SETH, "f01500"),
            Triple(1505, UNIT_EIRIKA, "f01530"),
            Triple(1535, UNIT_SETH, "f01560"),
        )
        for ((keyFrame, expectedUnit, settledDump) in unitSteps) {
            h1.keys.readFrom(keysWatch.step(keyFrame))
            h1.stepFrame()
            h1.keys.readFrom(keysWatch.step(keyFrame + 1))
            while (ssProc1.lockCnt > 0) {
                h1.stepFrame()
            }
            assertEquals(expectedUnit, h1.state.unit, "unit after f$keyFrame")
            assertFalse(h1.state.inTransition, "unit slide settled after f$keyFrame")
            assertBg0AndBg2Match(h1, run.region(settledDump, "ewram"), "settled $settledDump")
        }

        // Help Window A (f1565..1779): R opens HelpBoxMoveCtrl, navigates, B closes, ResumeFromHelp.
        h1.keys.readFrom(keysWatch.step(1565))
        h1.stepFrame()
        assertEquals(11, ssProc1.scrCur, "Proc_Goto(proc, 0) at label 0")
        assertEquals(1, ssProc1.lockCnt, "HelpBoxMoveCtrl blocks StatScreen")
        assertNotNull(h1.engine.find(h1.helpMoveCtrl.script), "HelpBoxMoveCtrl active")

        for (f in 1566..1775) {
            h1.keys.readFrom(keysWatch.step(f))
            h1.stepFrame()
        }
        // f1776: HelpBoxMoveCtrl closes HelpBox and unlocks StatScreen; f1777..1779: ResumeFromHelp -> sleep(2) -> OnIdle.
        h1.keys.readFrom(keysWatch.step(1776))
        h1.stepFrame()
        assertEquals(0, ssProc1.lockCnt, "StatScreen unlocked after HelpBoxMoveCtrl ends")
        assertNull(h1.engine.find(h1.helpMoveCtrl.script))
        while (ssProc1.scrCur != 16) {
            h1.stepFrame()
        }
        assertNotNull(h1.state.help, "StatScreen_ResumeFromHelp restored non-null state.help")
        assertSame(
            h1.helpBox.getLastHelpBoxInfo(),
            h1.state.help,
            "state.help matches GetLastHelpBoxInfo after Window A",
        )

        // Page 0 -> 1 (f1795), then Help Window B (f1825..1959).
        h1.keys.readFrom(keysWatch.step(1795))
        h1.stepFrame()
        h1.keys.readFrom(keysWatch.step(1796))
        while (ssProc1.lockCnt > 0) {
            h1.stepFrame()
        }
        assertEquals(1, h1.state.page)
        assertNull(h1.state.help, "StartPageSlide cleared state.help before Window B")
        assertBg0AndBg2Match(h1, run.region("f01820", "ewram"), "Seth Page 1 before Window B")

        h1.keys.readFrom(keysWatch.step(1825))
        h1.stepFrame()
        assertEquals(11, ssProc1.scrCur)
        assertEquals(1, ssProc1.lockCnt)
        for (f in 1826..1955) {
            h1.keys.readFrom(keysWatch.step(f))
            h1.stepFrame()
        }
        h1.keys.readFrom(keysWatch.step(1956))
        h1.stepFrame()
        assertEquals(0, ssProc1.lockCnt)
        while (ssProc1.scrCur != 16) {
            h1.stepFrame()
        }
        assertNotNull(h1.state.help, "StatScreen_ResumeFromHelp restored Page 1 help")
        assertSame(
            h1.helpBox.getLastHelpBoxInfo(),
            h1.state.help,
            "state.help matches GetLastHelpBoxInfo after Window B",
        )

        // Page 1 -> 0 (f1975).
        h1.keys.readFrom(keysWatch.step(1975))
        h1.stepFrame()
        h1.keys.readFrom(keysWatch.step(1976))
        while (ssProc1.lockCnt > 0) {
            h1.stepFrame()
        }
        assertEquals(0, h1.state.page)

        // B close (f1995..1998): run tree 2 first to inspect StatScreen_OnIdle's immediate
        // darken/DISPCNT/backdrop output before tree 3's GlowyBlendCtrl runs on f1995, then run
        // trees 3 and 5 and compare against r01995 IWRAM.
        h1.keys.readFrom(keysWatch.step(1995))
        h1.clock++
        h1.layers.clear()
        h1.engine.run(h1.engine.root(2))
        assertEquals(StatScreen.SONG_SE_SYS_WINDOW_CANSEL1, h1.playedSounds.last())
        assertEquals(0x3D00, h1.hardware.lcd.dispcnt and 0x3F00, "B close disables BG1")
        assertEquals(3, (h1.hardware.lcd.bldcnt shr 6) and 3, "B close sets darken blend")
        assertEquals(0x10, h1.hardware.lcd.blendY, "B close sets BLDY = 0x10")
        assertEquals(0x20, h1.hardware.lcd.bldcnt and 0x3F, "B close sets targetA=0, backdropA=1")
        assertEquals(0, h1.hardware.palette[0].toInt() and 0xFFFF, "B close clears backdrop")
        h1.engine.run(h1.engine.root(3))
        h1.engine.run(h1.engine.root(5))
        val iw1995 = run.region("r01995", "iwram")
        assertEquals(
            u16(iw1995, GLCD_CONTROL - GbaMem.IWRAM),
            h1.hardware.lcd.dispcnt,
            "r01995 DISPCNT",
        )
        assertEquals(
            u16(iw1995, GLCD_CONTROL + 0x3C - GbaMem.IWRAM) and 0xFF,
            h1.hardware.lcd.bldcnt and 0xFF,
            "r01995 BLDCNT low",
        )

        h1.keys.readFrom(keysWatch.step(1996))
        while (h1.engine.find(h1.statScreen.script) != null) {
            h1.stepFrame()
        }

        val ew1998 = run.region("r01998", "ewram")
        val iw1998 = run.region("r01998", "iwram")
        assertEquals(0, parent1.lockCnt, "PlayerPhase unlocked on close")
        assertEquals(1, h1.resumeCalls, "BMapDispResume called")
        assertEquals(1, h1.clearVCountCalls, "SetInterrupt_LCDVCountMatch(NULL) called")
        assertNull(h1.engine.find(h1.chrome.glowBlendCtrlScript), "GlowyBlendCtrl ended")
        assertNull(h1.engine.find(h1.mu.script), "EndAllMus ended MU")
        assertEquals(
            u16(iw1998, GLCD_CONTROL - GbaMem.IWRAM),
            h1.hardware.lcd.dispcnt,
            "r01998 DISPCNT (all disp layers off)",
        )
        assertEquals(
            playWatch.u8(1998, PLAYST_CHAPTER_STATE_BITS),
            h1.playSt.chapterStateBits,
            "f1998 chapterStateBits",
        )
        assertEquals(
            u8(ew1998, S_STATSCREEN_INFO - GbaMem.EWRAM + 1),
            h1.state.info.unitId,
            "r01998 sStatScreenInfo.unitId == Seth (1)",
        )

        // Session 2: Enemy Soldier 1 (f2085..2148): open Page 0, RIGHT Page 0->1, B close.
        val h2 = Harness(run, romBytes)
        h2.seedFrom(
            run.region("call_StartStatScreen_2_entry", "ewram"),
            run.region("call_StartStatScreen_2_entry", "iwram"),
            terrainDump = run.region("f02080", "ewram"),
        )
        val parent2 = h2.engine.start(ProcScript("gProcScr_PlayerPhase", listOf(block())), 2)
        h2.statScreen.startStatScreen(UNIT_SOLDIER1, parent2)

        val ssProc2 = h2.engine.find(h2.statScreen.script)!!
        while (ssProc2.scrCur != 16) {
            h2.stepFrame()
        }
        assertEquals(0, h2.state.page)
        assertBg0AndBg2Match(h2, run.region("f02110", "ewram"), "Soldier 1 Page 0")

        // Page 0 -> 1 (f2115).
        h2.keys.readFrom(keysWatch.step(2115))
        h2.stepFrame()
        h2.keys.readFrom(keysWatch.step(2116))
        while (ssProc2.lockCnt > 0) {
            h2.stepFrame()
        }
        assertEquals(1, h2.state.page)
        assertBg0AndBg2Match(h2, run.region("f02140", "ewram"), "Soldier 1 Page 1")

        // B close on Page 1 (f2145..2148).
        h2.keys.readFrom(keysWatch.step(2145))
        h2.stepFrame()
        assertEquals(StatScreen.SONG_SE_SYS_WINDOW_CANSEL1, h2.playedSounds.last())
        h2.keys.readFrom(keysWatch.step(2146))
        while (h2.engine.find(h2.statScreen.script) != null) {
            h2.stepFrame()
        }

        val ew2148 = run.region("r02148", "ewram")
        assertEquals(0, parent2.lockCnt, "PlayerPhase unlocked on Soldier 1 close")
        assertEquals(1, h2.resumeCalls)
        assertEquals(1, h2.clearVCountCalls)
        assertNull(h2.engine.find(h2.mu.script))
        assertEquals(0, h2.hardware.lcd.dispcnt and 0x1F00)
        assertEquals(
            playWatch.u8(2148, PLAYST_CHAPTER_STATE_BITS),
            h2.playSt.chapterStateBits,
            "f2148 chapterStateBits == 1",
        )
        assertEquals(
            u8(ew2148, S_STATSCREEN_INFO - GbaMem.EWRAM + 1),
            h2.state.info.unitId,
            "r02148 sStatScreenInfo.unitId == 0x82",
        )
        assertEquals(
            ssWatch.u8(2145, 0x00),
            h2.state.page,
            "Soldier 1 final page == 1",
        )
    }

    private fun assertScratchMatchesRect(h: Harness, ewSettled: ByteArray, label: String) {
        val bg0Off = BG0_TILEMAP - GbaMem.EWRAM
        val bg2Off = BG0_TILEMAP - GbaMem.EWRAM + 2 * 0x800
        for (row in 0 until 18) {
            for (col in 0 until 18) {
                val srcIdx = row * 32 + col
                val dstIdx = (row + 2) * 32 + (col + 12)
                assertEquals(
                    u16(ewSettled, bg0Off + dstIdx * 2),
                    h.state.tmScratchA[srcIdx].toInt() and 0xFFFF,
                    "$label tmScratchA($col,$row)",
                )
                assertEquals(
                    u16(ewSettled, bg2Off + dstIdx * 2),
                    h.state.tmScratchC[srcIdx].toInt() and 0xFFFF,
                    "$label tmScratchC($col,$row)",
                )
            }
        }
    }

    private fun assertBg0AndBg2Match(h: Harness, ewram: ByteArray, label: String) {
        for (bg in listOf(0, 2)) {
            val tmOff = BG0_TILEMAP - GbaMem.EWRAM + bg * 0x800
            val actual = h.hardware.mapBuffer(bg).map { it.toInt() and 0xFFFF }
            val expected = (0 until 0x400).map { u16(ewram, tmOff + it * 2) }
            assertEquals(expected, actual, "$label BG$bg tilemap")
        }
    }

    private companion object {
        const val RUN = "ram_trace_prologue_statscreen"

        const val UNIT_SETH = 0x01
        const val UNIT_EIRIKA = 0x02
        const val UNIT_SOLDIER1 = 0x82

        const val BLANK_TILE = 0x400
        const val FACE_CHR = 0x4E0
        const val PLAY_FLAG_HARD = 1 shl 6

        const val GPALETTE_BUFFER = 0x020228A8
        const val BG0_TILEMAP = 0x02022CA8
        const val DRAWN_ICON_LOOKUP = 0x02026A90
        const val ICON_GFX_ID_LOOKUP = 0x02026E10
        const val G_DEFAULT_FONT = 0x02028E58
        const val GBMST = 0x0202BCB0
        const val GPLAYST = 0x0202BCF0
        const val GBM_MAP_TERRAIN = 0x0202E4DC
        const val S_STATSCREEN_INFO = 0x0203E764
        const val GPID_STATS_DATA = 0x0203E894
        const val GLCD_CONTROL = 0x03003080
        const val VRAM_BASE = 0x06000000

        const val PLAYST_CHAPTER_STATE_BITS = 0x14
        const val MU_OFF_STATE = 0x3F
        const val MU_OFF_X_Q4 = 0x4C
        const val MU_OFF_Y_Q4 = 0x4E

        const val PAL_TEXT = 0x0859EF00
        const val LEGACY_FRAME_PALETTES = 0x085B6440
        const val LEGACY_FRAME_IMAGES = 0x085B6460
        const val MSG_HUFFMAN_TREE = 0x0815A72C
        const val MSG_HUFFMAN_ROOT = 0x0815D488
        const val MSG_TABLE = 0x0815D48C

        fun tilemapIndex(x: Int, y: Int): Int = (y shl 5) + x

        fun readTerrainAt(ewram: ByteArray, y: Int, x: Int): Int {
            val rowsPtr = u32(ewram, GBM_MAP_TERRAIN - GbaMem.EWRAM)
            val rowPtr = u32(ewram, rowsPtr - GbaMem.EWRAM + 4 * y)
            return u8(ewram, rowPtr - GbaMem.EWRAM + x)
        }

        fun u8(b: ByteArray, o: Int) = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int) = u8(b, o) or (u8(b, o + 1) shl 8)
        fun u32(b: ByteArray, o: Int) = u16(b, o) or (u16(b, o + 2) shl 16)
    }
}
