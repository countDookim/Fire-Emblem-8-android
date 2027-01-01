package fe8.game.bm

import fe8.game.RomView
import fe8.game.scene.IntSupplier
import fe8.game.ui.ItemIcon
import gbafe.render.BgHardware
import gbafe.render.OamBuffer
import gbafe.text.Font
import gbafe.text.MsgStrings
import gbafe.text.Text
import gbafe.text.TextSystem

/**
 * What the full-screen battle screen shows while the fighters stand: the battle map left behind
 * (darkened) or the unit-colour background, a terrain platform under each side, the name and
 * weapon boxes and the HP gauge with its HIT, DMG and CRT figures.
 *
 * [EkrDispUP] and [EkrGauge] decide what is drawn where; this class supplies their pictures.
 * [BattleTransition] slides them in and out.
 *
 * Spec: `src/banim-ekrbattlestarting.c`, `src/banim-ekrdispup.c`, `src/banim-ekrgauge.c`,
 * `src/banim-ekrmainmini.c` (`NewEkrTerrainfx`).
 *
 * @param prep the values of the battle, filled before [open].
 * @param gaugeHp `gEkrGaugeHp[2]`, lowered by the HP bar effect while the screen is up.
 */
internal class BattleStandingScreen(
    private val rom: RomView,
    private val hw: BgHardware,
    private val oam: OamBuffer,
    /** Puts the scaled HP figure, which has affine matrices. */
    private val painter: BattleSprites,
    private val text: TextSystem,
    private val messages: MsgStrings,
    private val items: ItemInfo,
    private val prep: BanimPrepare,
    private val battle: BmBattle,
    private val gaugeHp: IntArray,
    /** `gEkrHitNow[2]`: a side's HP figure is drawn double height while its HP bar runs. */
    private val hitNow: () -> IntArray,
    private val clock: IntSupplier,
) {
    /** `gBanimFont`: the font of the name and weapon boxes. */
    private val font = Font()
    private val nameTexts = Array(4) { Text() }

    /** Work area for one LZ77 unpack (`gUnk_Banim_020145C8` and friends). */
    private val scratch = ByteArray(0x2000)

    /** `gTmA_Banim`: where the two platform tilemaps are composed. */
    private val platformMap = ShortArray(0x800)

    /** The `AnimSpriteData` lists of the gauge, copied from the ROM by [open]. */
    private val gaugeSprites = ByteArray(GAUGE_SPRITES_END - GAUGE_SPRITES)
    private val spriteScratch = ShortArray(4)

    /** The digits, bars and large figure of a running HP bar. */
    private val running = BattleRunningGauge(rom, hw)
    private val digits = ShortArray(3)
    private val validSides = BooleanArray(2)
    private var offsetX = 0
    private var offsetY = 0

    /** Whether the gauge and the name boxes are running (`NewEkrGauge`, `NewEkrDispUP`). */
    private var gaugeActive = false
    private var nameBoxesActive = false

    private val dispUpHooks = object : EkrDispUP.Hooks {
        override fun fillBgRect(tileOffset: Int, width: Int, height: Int, pal: Int, chr: Int) {
            EfxUtils.fillBgRect(hw.mapBuffer(0), tileOffset, width, height, pal, chr)
        }

        override fun copyBgPanelLeft(iy: Int, ix1: Int, height: Int, mapIdx: Int) {
            copyPanel(TSA_NAME_LEFT + mapIdx, iy + ix1, 15, height, 2)
        }

        override fun copyBgPanelRight(iy: Int, ix2: Int, height: Int, mapIdx: Int) {
            copyPanel(TSA_NAME_RIGHT + mapIdx, iy + ix2, 15, height, 3)
        }

        override fun enableBg0Sync() {
            hw.enableBgSyncByMask(1)
        }
    }

    private val dispUp = EkrDispUP(
        env = object : EkrDispUP.Env {
            override val distanceType: Int get() = prep.distanceType
        },
        hooks = dispUpHooks,
    )

    private val gauge = EkrGauge(
        env = object : EkrGauge.Env {
            override val quakeX: Int get() = 0
            override val quakeY: Int get() = 0
            override val gaugeHp: IntArray get() = this@BattleStandingScreen.gaugeHp
            override val factionPal: IntArray get() = prep.factionPal
            override val hit: IntArray get() = prep.gaugeHit
            override val dmg: IntArray get() = prep.gaugeDmg
            override val crt: IntArray get() = prep.gaugeCrt
            override val weaponBeforeLeft: Int get() = unit(0).weaponBefore
            override val weaponBeforeRight: Int get() = unit(1).weaponBefore
            override val gameClock: Int get() = clock()
            override val distanceType: Int get() = prep.distanceType
            override val maxHp: IntArray get() = prep.maxHp
            override val wtaBonus: IntArray get() = prep.wtaBonus
            override val hitNow: IntArray get() = this@BattleStandingScreen.hitNow()
            override val banimValid: BooleanArray get() = validSides
        },
        hooks = object : EkrGauge.Hooks {
            override fun copyHpBarPalette(side: Int, purple: Boolean, factionPal: Int) {
                val src = if (purple) PAL_HP_BAR_PURPLE else PAL_HP_BAR + factionPal * 0x20
                copyPalette(src, OBJ_PAL + 0xB + side)
            }

            override fun lz77UnCompSideGfx() {
                rom.decompressInto(IMG_SIDE_LABELS, hw.vram, OBJ_VRAM + 0x3800)
                rom.decompressInto(IMG_WTA_ARROW_1, hw.vram, OBJ_VRAM + 0x3940)
                rom.decompressInto(IMG_WTA_ARROW_2, hw.vram, OBJ_VRAM + 0x3D40)
            }

            override fun copySideFactionPalette(side: Int, factionPal: Int) {
                copyPalette(PAL_SIDE + factionPal * 0x20, OBJ_PAL + 5 + side)
            }

            override fun enablePaletteSync() {
                hw.enablePaletteSync()
            }

            override fun modDecAndRegisterHitDmgCrit(
                hit0: Int,
                dmg0: Int,
                crt0: Int,
                hit1: Int,
                dmg1: Int,
                crt1: Int,
            ) {
                putFigure(0x1D0, hit0)
                putFigure(0x1D4, dmg0)
                putFigure(0x1D8, crt0)
                putFigure(0x1F0, hit1)
                putFigure(0x1F4, dmg1)
                putFigure(0x1F8, crt1)
            }

            override fun loadIconPalette(palSlot: Int, palBank: Int) {
                ItemIcon.loadIconPalette(hw, rom, palSlot, palBank)
            }

            override fun loadIconObjectGraphics(weaponId: Int, oamTile: Int) {
                ItemIcon.loadIconObjectGraphics(hw, rom, items.getItemIconId(weaponId), oamTile)
            }

            override fun applyMiscUiPalette(palOffset: Int) {
                copyPalette(PAL_MISC_UI, palOffset)
            }

            override fun fillBgRect(
                tileOffset: Int,
                width: Int,
                height: Int,
                tile: Int,
                chr: Int,
            ) {
                EfxUtils.fillBgRect(hw.mapBuffer(0), tileOffset, width, height, tile, chr)
            }

            override fun copyBgPanelLeft(
                rowOffset: Int,
                colOffset: Int,
                height: Int,
                srcOffset: Int,
            ) {
                copyPanel(TSA_GAUGE_LEFT + srcOffset, rowOffset + colOffset, 15, height, 2)
            }

            override fun copyBgPanelRight(
                rowOffset: Int,
                colOffset: Int,
                height: Int,
                srcOffset: Int,
                leftHidden: Boolean,
            ) {
                val tsa = if (leftHidden) TSA_GAUGE_RIGHT_ALONE else TSA_GAUGE_RIGHT
                copyPanel(tsa + srcOffset, rowOffset + colOffset, 16, height, 3)
            }

            override fun enableBg0Sync() {
                hw.enableBgSyncByMask(1)
            }

            override fun updateHpDigits(d0: Int, d1: Int, d2: Int, d3: Int) {
                running.stageDigits(d0, d1, d2, d3)
            }

            override fun updateHpBarTiles(side: Int, upperRow: Boolean, barHp: Int, barMax: Int) {
                running.stageHpBarRow(side + (if (upperRow) 0 else 2), barHp, barMax)
            }

            override fun displayArrowAnim(
                side: Int,
                x: Int,
                y: Int,
                oam2Base: Int,
                oamBase: Int,
                rotScale: Boolean,
            ) {
                // The "arrow" is the side's HP figure, drawn large while its bar runs.
                if (rotScale) {
                    val figure = running.largeFigure
                    painter.display(figure, 0, x + offsetX, y + offsetY, oamBase, oam2Base)
                } else {
                    putSprites(SPRITES_ARROW, x, y, oam2Base)
                }
            }

            override fun displayHpBar(side: Int, upperRow: Boolean, x: Int, y: Int, oam2Base: Int) {
                putSprites(SPRITES_HP_BAR, x, y, oam2Base)
            }

            override fun displayStaticPanelSprites(
                side: Int,
                part: Int,
                x: Int,
                y: Int,
                oam2Base: Int,
            ) {
                val list = when {
                    part == 0 -> SPRITES_LABELS
                    side == 0 -> SPRITES_FRAME_LEFT
                    else -> SPRITES_FRAME_RIGHT
                }
                putSprites(list, x, y, oam2Base)
            }

            override fun displayWtaArrow(
                side: Int,
                x: Int,
                y: Int,
                oam2Base: Int,
                wtaBonus: Int,
                clk: Int,
            ) {
                val first = if (wtaBonus > 0) SPRITES_WTA_UP else SPRITES_WTA_DOWN
                putSprites(first + clk * SPRITES_WTA_STRIDE, x, y, oam2Base)
            }

            override fun displayWeaponIcon(side: Int, x: Int, y: Int, oam2Base: Int) {
                putSprites(SPRITES_ICON, x, y, oam2Base)
            }
        },
    )

    /**
     * `NewEkrGauge`, `NewEkrDispUP` and `EfxClearScreenFx`: sets the battle screen up over the
     * suspended map, with the platforms and the pictures of the boxes. [drawNameBoxes] and
     * [drawGauge] put the boxes on screen. [prep] must be filled.
     */
    public fun open() {
        rom.wholeRomBytes().copyInto(
            gaugeSprites,
            0,
            GAUGE_SPRITES - RomView.ROM_BASE,
            GAUGE_SPRITES_END - RomView.ROM_BASE,
        )
        running.reset()
        validSides[0] = prep.valid[0] != 0
        validSides[1] = prep.valid[1] != 0
        hw.lcd.dispcnt = hw.lcd.dispcnt and DISPCNT_KEPT
        hw.lcd.setDispEnable(1, 1, 1, 1, 1)
        for (bg in 0..2) {
            hw.lcd.setBgPosition(bg, 0, 0)
            hw.setTileDataOffset(bg, 0)
            hw.fill(hw.mapBuffer(bg), 0)
        }
        for (bg in 0..3) {
            hw.setMapDataOffset(bg, 0x6000 + bg * 0x800)
            hw.lcd.bgCnt[bg] = (hw.lcd.bgCnt[bg] and 3.inv()) or bg
        }
        hw.setTileDataOffset(3, 0x8000)
        hw.lcd.setBlendConfig(0, 10, 6, 0)
        hw.lcd.setBlendTargetA(0, 0, 0, 0, 0)
        hw.lcd.setBlendTargetB(0, 0, 1, 1, 0)
        hw.lcd.setBlendBackdropB(1)

        gauge.newEkrGauge()
        dispUp.newEkrDispUp()
        gaugeActive = true
        nameBoxesActive = true
        putPlatforms()
        putNameBoxes()
        hw.enableBgSyncByMask(7)
        hw.enablePaletteSync()
    }

    /** One frame of the gauge: its sprites, and the digits and HP bar when the HP changed. */
    public fun drawGauge(quakeX: Int, quakeY: Int) {
        if (!gaugeActive) return
        offsetX = quakeX
        offsetY = quakeY
        gauge.ekrGaugeMain()
    }

    /** One frame of `gProc_ekrDispUP`: redraws the name boxes while they move. */
    fun drawNameBoxes() {
        if (nameBoxesActive) dispUp.ekrDispUPMain()
    }

    /** `EkrGauge_Clr323A`: moves the gauge, whose panels are redrawn until [settleGauge]. */
    fun moveGauge(x: Int, y: Int) {
        gauge.clr323A(x, y)
    }

    /** `EkrGauge_ClrInitFlag` and `EkrGauge_SetInitFlag`. */
    fun settleGauge(settled: Boolean) {
        if (settled) gauge.setInitFlag() else gauge.clrInitFlag()
    }

    /** `EkrDispUP_SetPositionUnsync`: moves the name boxes. */
    fun moveNameBoxes(x: Int, y: Int) {
        dispUp.setPositionUnsync(x, y)
    }

    /** `UnsyncEkrDispUP` and `SyncEkrDispUP`. */
    fun settleNameBoxes(settled: Boolean) {
        if (settled) dispUp.syncEkrDispUp() else dispUp.unsyncEkrDispUp()
    }

    /** `EndEkrDispUP`. */
    fun endNameBoxes() {
        dispUp.endEkrDispUp()
        nameBoxesActive = false
    }

    /** `EndEkrGauge`. */
    fun endGauge() {
        gauge.endEkrGauge()
        gaugeActive = false
    }

    /** `EkrGauge_Setup44`: how many BG priority levels the gauge's sprites drop back. */
    fun setGaugePriority(levels: Int) {
        gauge.setup44(levels)
    }

    /** The VBlank copy of the HP digits and bars the last [drawGauge] changed. */
    fun syncTiles() {
        running.syncTiles()
    }

    /** `EndEkrGauge`, `EndEkrDispUP`. */
    public fun close() {
        endGauge()
        endNameBoxes()
    }

    /** `gpEkrBattleUnitLeft` / `Right`. */
    private fun unit(side: Int): BattleUnit =
        if ((side == 0) == prep.leftIsActor) battle.actor else battle.target

    /** `EfxTmCpyBG` + `sub_8070D04`: a panel of the ROM tilemap at [tsa] into BG0. */
    private fun copyPanel(tsa: Int, dst: Int, width: Int, height: Int, pal: Int) {
        val map = hw.mapBuffer(0)
        for (row in 0 until height) {
            for (column in 0 until width) {
                val at = dst + row * 32 + column
                val entry = rom.u16(tsa + (row * width + column) * 2)
                map[at] = (((entry and 0xFFF) or (pal shl 12)) + PANEL_CHR).toShort()
            }
        }
    }

    private fun copyPalette(src: Int, bank: Int) {
        for (i in 0 until 16) hw.palette[bank * 16 + i] = rom.u16(src + i * 2).toShort()
        hw.enablePaletteSync()
    }

    /** Copies glyph [digit] of the gauge digit sheet to OBJ tile [tile]. */
    private fun putDigit(tile: Int, digit: Int) {
        copyTile(GFX_DIGITS + digit * TILE_BYTES, OBJ_VRAM + tile * TILE_BYTES)
    }

    /** One of HIT, DMG and CRT: the three digits of `ModDec` from OBJ tile [tile]. */
    private fun putFigure(tile: Int, value: Int) {
        modDec(value, digits)
        for (i in 0 until 3) putDigit(tile + i, digits[i].toInt())
        hw.vram.fill(0, OBJ_VRAM + (tile + 3) * TILE_BYTES, OBJ_VRAM + (tile + 4) * TILE_BYTES)
    }

    private fun copyTile(src: Int, dst: Int) {
        for (i in 0 until TILE_BYTES) hw.vram[dst + i] = rom.u8(src + i).toByte()
    }

    private fun putSprites(list: Int, x: Int, y: Int, oam2Base: Int) {
        MeleeBattleAnimPlayer.putAnimSprites(
            oam,
            gaugeSprites,
            list - GAUGE_SPRITES,
            x + offsetX,
            y + offsetY,
            oam2Base,
            spriteScratch,
        )
    }

    /**
     * `NewEkrTerrainfx` for the BG platforms (`bg_index` 2) and `EkrTerrainfx_PutTiles`: each
     * side's ground tiles and palette, placed by the distance of the fight.
     */
    private fun putPlatforms() {
        platformMap.fill(0)
        val distance = prep.distanceType
        // The side the view starts on in a ranged fight (battle quotes are not asked).
        val startsLeft = prep.initialHitSide != 1
        var offsetA = 0
        var offsetB = 0
        var offsetC = 0
        when (distance) {
            DISTANCE_CLOSE, DISTANCE_PROMOTION -> {
                offsetA = 33
                offsetB = 48
            }
            DISTANCE_FAR -> {
                offsetA = 29
                offsetB = 48
                if (startsLeft) offsetC = -4
            }
            DISTANCE_FARFAR -> {
                offsetA = 3
                offsetB = 48
                if (startsLeft) offsetC = -30
            }
            else -> {
                if (prep.floorfx[0] != -1) {
                    offsetA = 39
                    offsetB = 3
                }
                if (prep.floorfx[1] != -1) {
                    offsetA = 3
                    offsetB = 42
                }
            }
        }
        val near = distance == DISTANCE_CLOSE || distance == DISTANCE_PROMOTION
        val half = if (near) 0 else 0x800
        for (side in 0..1) {
            val floor = prep.floorfx[side]
            if (floor == -1) continue
            val entry = TERRAIN_TABLE + floor * TERRAIN_ENTRY_SIZE
            rom.decompressInto(rom.u32(entry + 12), scratch, 0)
            val chr = if (side == 0) PLATFORM_CHR + 0x40 else PLATFORM_CHR
            scratch.copyInto(hw.vram, chr * TILE_BYTES, half, half + 0x800)
            copyPalette(rom.u32(entry + 16), 4 + side)
            val tsa = rom.u32(TSA_PLATFORMS + (distance * 2 + side) * 4)
            val start = PLATFORM_ORIGIN + if (side == 0) offsetA else offsetB
            val attributes = ((4 + side) shl 12) + PLATFORM_CHR
            for (row in 0 until 5) {
                for (column in 0 until 15) {
                    platformMap[start + row * PLATFORM_STRIDE + column] =
                        (rom.u16(tsa + (row * 15 + column) * 2) + attributes).toShort()
                }
            }
        }
        val view = PLATFORM_ORIGIN + offsetC - PLATFORM_VIEW
        val bg2 = hw.mapBuffer(2)
        for (row in 0 until 20) {
            for (column in 0 until 32) {
                bg2[row * 32 + column] = platformMap[view + row * PLATFORM_STRIDE + column]
            }
        }
    }

    /** `EfxPrepareScreenFx`: the panel tiles, the four box texts and BG0's blank fill. */
    private fun putNameBoxes() {
        rom.decompressInto(IMG_PANELS, hw.vram, PANEL_CHR * TILE_BYTES)
        text.initTextFont(font, 0x06000000 + TEXT_CHR * TILE_BYTES, TEXT_CHR, 2)
        text.setTextDrawNoClear()
        putBox(nameTexts[0], 7, 0x38, IMG_NAME_LEFT, unitName(0))
        putBox(nameTexts[2], 8, 0x40, IMG_ITEM_LEFT, weaponName(0))
        putBox(nameTexts[3], 7, 0x38, IMG_NAME_RIGHT, unitName(1))
        putBox(nameTexts[1], 8, 0x3E, IMG_ITEM_RIGHT, weaponName(1))
        text.setTextFont(null)

        val bg0 = hw.mapBuffer(0)
        bg0.fill(PANEL_CHR.toShort())
        for (row in 0 until 20) {
            for (column in 0 until 2) {
                val entry = rom.u16(TSA_EDGE + (row * 2 + column) * 2)
                val pal = if (column == 0) 3 else 2
                bg0[row * 32 + 0x1E + column] =
                    (((entry and 0xFFF) or (pal shl 12)) + PANEL_CHR).toShort()
            }
        }
        copyPalette(PAL_PANELS + prep.factionPal[0] * 0x20, 2)
        copyPalette(PAL_PANELS + prep.factionPal[1] * 0x20, 3)
    }

    private fun putBox(box: Text, width: Int, centre: Int, picture: Int, string: ByteArray) {
        text.initText(box, width)
        text.setCursor(box, text.getStringTextCenteredPos(centre, string))
        rom.decompressInto(picture, hw.vram, (TEXT_CHR + box.chrPosition * 2) * TILE_BYTES)
        text.drawString(box, string)
    }

    private fun unitName(side: Int): ByteArray {
        if (prep.valid[side] == 0) return NO_NAME
        val bytes = unit(side).bytes
        var character = 0
        for (i in 3 downTo 0) character = (character shl 8) or (bytes[i].toInt() and 0xFF)
        return messages.getStringFromIndex(rom.u16(character))
    }

    private fun weaponName(side: Int): ByteArray =
        if (prep.valid[side] == 0) NO_NAME else items.getItemName(unit(side).weaponBefore, messages)

    private companion object {
        val NO_NAME = byteArrayOf(0)

        const val DISTANCE_CLOSE = 0
        const val DISTANCE_FAR = 1
        const val DISTANCE_FARFAR = 2
        const val DISTANCE_PROMOTION = 4

        /** `DISPCNT` bits kept: all but the video mode and the 1D OBJ mapping. */
        const val DISPCNT_KEPT = 0x47.inv()

        const val TILE_BYTES = 0x20
        const val OBJ_VRAM = 0x10000
        const val OBJ_PAL = 16
        const val PANEL_CHR = 0x80
        const val TEXT_CHR = 0xC4
        const val PLATFORM_CHR = 640

        const val PLATFORM_ORIGIN = 0x35A
        const val PLATFORM_VIEW = 0x2B5
        const val PLATFORM_STRIDE = 0x42

        const val TERRAIN_TABLE = 0x08EE0008
        const val TERRAIN_ENTRY_SIZE = 24
        const val TSA_PLATFORMS = 0x085B9D6C

        const val TSA_NAME_LEFT = 0x0880210C
        const val TSA_NAME_RIGHT = 0x088021C0
        const val TSA_GAUGE_LEFT = 0x08802274
        const val TSA_GAUGE_RIGHT = 0x08802348
        const val TSA_GAUGE_RIGHT_ALONE = 0x08802428
        const val TSA_EDGE = 0x08802508

        const val IMG_PANELS = 0x08801C14
        const val IMG_NAME_LEFT = 0x08801F7C
        const val IMG_ITEM_LEFT = 0x08801FF4
        const val IMG_NAME_RIGHT = 0x08802044
        const val IMG_ITEM_RIGHT = 0x088020BC
        const val IMG_SIDE_LABELS = 0x088025D8
        const val IMG_WTA_ARROW_1 = 0x08802674
        const val IMG_WTA_ARROW_2 = 0x08802698
        const val GFX_DIGITS = 0x088026E4

        const val PAL_PANELS = 0x08802558
        const val PAL_SIDE = 0x08802884
        const val PAL_HP_BAR = 0x08802B04
        const val PAL_HP_BAR_PURPLE = 0x08802C84
        const val PAL_MISC_UI = 0x0859ED70

        const val GAUGE_SPRITES = 0x085B93D0
        const val GAUGE_SPRITES_END = 0x085B95F0
        const val SPRITES_HP_BAR = 0x085B93D0
        const val SPRITES_ARROW = 0x085B940C
        const val SPRITES_LABELS = 0x085B9424
        const val SPRITES_FRAME_LEFT = 0x085B949C
        const val SPRITES_FRAME_RIGHT = 0x085B94F0
        const val SPRITES_ICON = 0x085B9544
        const val SPRITES_WTA_UP = 0x085B955C
        const val SPRITES_WTA_DOWN = 0x085B95A4
        const val SPRITES_WTA_STRIDE = 0x18
    }
}
