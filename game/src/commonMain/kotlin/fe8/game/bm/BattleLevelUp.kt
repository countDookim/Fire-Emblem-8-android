package fe8.game.bm

import fe8.game.RomView
import fe8.game.SoundWrapper
import fe8.game.scene.PortraitData
import gbafe.anim.Anim
import gbafe.anim.AnimPool
import gbafe.render.BgHardware
import gbafe.render.HBlankHandler
import gbafe.render.SpriteLayers
import gbafe.text.Font
import gbafe.text.MsgStrings
import gbafe.text.Text
import gbafe.text.TextSystem

/**
 * The level-up on the full-screen battle screen: the fanfare, [BattleLevelUpFanfare]'s light show,
 * and the panel with the fighter's portrait whose numbers rise one at a time before it slides away.
 * The platforms are drawn with sprites while the panel's text takes their layer. The numbers are
 * the unit's own in [units], without what the fight's copy of it adds or halves (weapon bonuses,
 * carrying someone), plus the level's gains.
 *
 * [EkrLevelUpInit], [EkrLevelUpMain] and [EkrLevelUpFinish] keep the timing; this class does what
 * they ask of the screen. The console's lag frames are not reproduced, and neither is the
 * promotion panel. Not verified against mGBA: level-ups in ranged fights and of the unit on the
 * left, the magic users' labels, platforms three tiles apart and the arrow of a lost stat.
 *
 * Spec: `src/banim-ekrlvup.c`, `src/banim-efxlvup.c`, `src/banim-ekrlvupfan.c`,
 * `src/banim-ekrmainmini.c` (`NewEkrTerrainfx`), `src/face.c`.
 *
 * @param units `gUnitArray*`, which `GetUnit` reads.
 * @param painter puts the sprite lists of the stat arrows and the platforms.
 * @param pool the fighters' anim slots.
 * @param platforms the terrain under the fighters.
 * @param viewSide `gEkrInitPosReal`.
 */
internal class BattleLevelUp(
    private val rom: RomView,
    private val hw: BgHardware,
    private val painter: BattleSprites,
    private val prep: BanimPrepare,
    private val battle: BmBattle,
    private val units: UnitTable,
    private val pool: AnimPool,
    private val anims: Array<Anim?>,
    private val effects: BattleFighterEffects,
    private val platforms: BattlePlatforms,
    private val music: SoundWrapper,
    private val viewSide: () -> Int,
    private val host: Host,
) : EkrLevelUpInit.Env, EkrLevelUpMain.Env, EkrLevelUpFinish.Env {
    /** What the level-up asks of the rest of the battle screen. */
    interface Host {
        /** The sprite lists the face goes on. */
        val sprites: SpriteLayers

        val text: TextSystem
        val messages: MsgStrings

        /** `EkrGauge_Setup44`. */
        fun setGaugePriority(levels: Int)

        /** `gBanimMaxHP[1]`: the right bar grows with the unit. */
        fun showRightMaxHp(hp: Int)
    }

    /** The commands of `ProcScr_EkrLevelup`, each taking at least one frame. */
    private enum class Step {
        PREPARE, INIT_SCREEN, SLEEP_SCREEN, INIT_BOX, SET_BGS, INIT_PALETTE, WINDOW_ON,
        PREPARE_ARROWS, SLEEP_ARROWS, PROMOTION_SCROLL, PROMOTION_NAME, PROMOTION_SCROLL_BACK,
        NEW_LEVEL, COUNTER, STATS, HOLD, NOTHING, WINDOW_OFF, RESET, END, DONE,
    }

    /** One `ekrsubAnimeEmulator`, until [ended]. */
    private class Emulator(val proc: EkrMissRound.ProcSubAnimeEmulator) {
        var ended = false
    }

    private val show = BattleLevelUpFanfare(
        rom, hw, pool, effects.pictures, effects::addEffect, effects::addFlash,
    )
    private val scroll = EfxLevelUpScroll()
    private var scrollRunning = false
    private val hblank = HBlankHandler { vcount, io ->
        // The line 159 write would be lost under the VBlank's registers.
        if (vcount < scroll.lineCount - 1) {
            put16(io, REG_BG2HOFS, scroll.bg2Start[vcount].toInt())
            put16(io, REG_BG1HOFS, scroll.bg1Start[vcount].toInt())
        }
    }

    private var step = Step.DONE
    private var sleep = 0
    private var init = EkrLevelUpInit.ProcState()
    private val main = EkrLevelUpMain.ProcState()
    private val finish = EkrLevelUpFinish.LevelUpProcState()

    /** `gEfxPal`: every colour as the panel opens. */
    private val colors = ShortArray(PALETTE_COLORS)
    private val tsa = ByteArray(BOX_TSA_BYTES)
    private val terrain = ByteArray(TERRAIN_SHEET_BYTES)

    override var preLevel: Int = 0
    override var postLevel: Int = 0
        private set
    private val baseStats = IntArray(EkrLevelUpMain.EKRLVUP_STAT_MAX)
    private val postStats = IntArray(EkrLevelUpMain.EKRLVUP_STAT_MAX)

    /** `gBanimFont` and `gBanimText`. */
    private val font = Font()
    private val labels = Array(EkrLevelUpMain.EKRLVUP_STAT_MAX) { Text() }
    private val values = Array(EkrLevelUpMain.EKRLVUP_STAT_MAX) { Text() }
    private val classText = Text()
    private val levelLabel = Text()
    private val levelText = Text()

    /** The portrait, as `StartFace` draws it from its VBlank on. */
    private var faceShown = false
    private var faceX = 0
    private var faceY = 0
    private val faceSprite by lazy { rom.objN(FACE_SPRITE) }

    /** The emulators of `PROC_TREE_5`, and those of `PROC_TREE_4` under the platforms. */
    private val arrows = ArrayList<Emulator>(16)
    private val grounds = ArrayList<Emulator>(2)
    private val scripts = HashMap<Int, IntArray>()
    private val draw = EkrMissRound.SpriteDraw { sprite, x, y, oam2Base, oamBase ->
        painter.display(rom.wholeRomBytes(), sprite - RomView.ROM_BASE, x, y, oamBase, oam2Base)
    }
    private var arrowX = 0
    private var arrowY = 0
    override var apfxUnexist: Boolean = true

    /** `gpProcEkrLevelup->finished`. */
    val isFinished: Boolean get() = finish.finished

    /** Drops what an earlier battle left. */
    fun reset() {
        if (scrollRunning) hw.hblank.setPrimary(null)
        scrollRunning = false
        step = Step.DONE
        faceShown = false
        arrows.clear()
        grounds.clear()
        apfxUnexist = true
        finish.finished = false
    }

    /** `NewEkrLvlupFan`: the fanfare, over quieter music. */
    fun startFanfare() {
        music.setSeVolume(VOLUME_DUCKED)
        var timer = 0
        effects.addEffect {
            when (++timer) {
                FANFARE_AT -> playLvupSfx(EkrLvupFan.SONG_LEVELUP_FANFARE, VOLUME, FANFARE_X)
                FANFARE_END -> music.setSeVolume(VOLUME)
            }
            timer == FANFARE_END
        }
    }

    /** `NewEkrLevelup` of the fighter [anim], whose first run is the next frame's. */
    fun start(anim: Anim) {
        init = EkrLevelUpInit.newEkrLevelup(this, anim)
        finish.aisMain = init.aisMain
        finish.aisCore = init.aisCore
        finish.timer = 0
        finish.finished = false
        step = Step.PREPARE
        effects.addEffect {
            run()
            step == Step.DONE
        }
    }

    /** `EndEkrLevelUp`. */
    fun end() {
        step = Step.DONE
    }

    /** The VBlank shows the scanline offsets written by the last frame. */
    fun vblank() {
        if (scrollRunning) scroll.efxLevelupHbMain(mainLoopEnded = true)
    }

    /** What `PROC_TREE_5` draws: the stat arrows and the portrait. */
    fun drawSprites() {
        drawEmulators(arrows)
        if (faceShown) {
            host.sprites.putExt(
                FACE_LAYER, faceX and 0x1FF, faceY and 0xFF, faceSprite, FACE_OAM2,
            )
        }
    }

    /** What `PROC_TREE_4` draws: the platforms. */
    fun drawPlatforms() = drawEmulators(grounds)

    private fun drawEmulators(emulators: ArrayList<Emulator>) {
        var i = 0
        while (i < emulators.size) {
            val emulator = emulators[i]
            if (emulator.ended || EkrMissRound.ekrsubAnimeEmulatorMain(emulator.proc, draw)) {
                emulators.removeAt(i)
            } else {
                i++
            }
        }
    }

    private fun run() {
        when (step) {
            Step.PREPARE -> {
                EkrLevelUpInit.ekrLvupOnPrepare(this, init)
                nextIfBroken()
            }
            Step.INIT_SCREEN -> {
                EkrLevelUpInit.ekrLvupInitScreen(this, init)
                nextIfBroken()
            }
            Step.SLEEP_SCREEN -> next()
            Step.INIT_BOX -> {
                EkrLevelUpInit.ekrLvupInitLevelUpBox(this, init)
                nextIfBroken()
            }
            Step.SET_BGS -> {
                EkrLevelUpInit.ekrLvupSetBgs(this, init)
                nextIfBroken()
            }
            Step.INIT_PALETTE -> {
                EkrLevelUpInit.ekrLvupInitPalette(this, init)
                main.timer = init.timer
                main.unk44 = init.unk44
                main.unk48 = init.unk48
                main.unk4C = init.unk4C
                main.unk50 = init.unk50
                main.isPromotion = init.isPromotion
                nextIfBroken()
            }
            Step.WINDOW_ON -> {
                EkrLevelUpMain.ekrLvupPutWindowOnScreen(this, main)
                nextIfMainBroken()
            }
            Step.PREPARE_ARROWS -> {
                EkrLevelUpMain.ekrLvupPrepareApGfx(this, main)
                sleep = 0
                nextIfMainBroken()
            }
            Step.SLEEP_ARROWS -> if (++sleep == ARROWS_SLEEP) next()
            // Only a promotion uses these; each lets one frame go by otherwise.
            Step.PROMOTION_SCROLL, Step.PROMOTION_NAME, Step.PROMOTION_SCROLL_BACK,
            Step.NOTHING,
            -> next()
            Step.NEW_LEVEL -> {
                EkrLevelUpMain.ekrLvupDrawNewLevel(this, main)
                nextIfMainBroken()
            }
            Step.COUNTER -> {
                EkrLevelUpMain.ekrLvupInitCounterForMainAnim(main)
                nextIfMainBroken()
            }
            Step.STATS -> {
                EkrLevelUpMain.ekrLvupMainAnime(this, main)
                nextIfMainBroken()
            }
            Step.HOLD -> {
                EkrLevelUpMain.ekrLvupSetHBlank(this, main)
                nextIfMainBroken()
            }
            Step.WINDOW_OFF -> {
                EkrLevelUpFinish.ekrLvupPutWindowOffScreen(this, finish)
                nextIfFinishBroken()
            }
            Step.RESET -> {
                EkrLevelUpFinish.ekrLvupResetScreen(this, finish)
                nextIfFinishBroken()
            }
            Step.END -> {
                EkrLevelUpFinish.ekrLvupOnEnd(this, finish)
                next()
            }
            Step.DONE -> Unit
        }
    }

    private fun next() {
        step = Step.entries[step.ordinal + 1]
    }

    private fun nextIfBroken() {
        if (!init.broken) return
        init.broken = false
        next()
    }

    private fun nextIfMainBroken() {
        if (!main.broken) return
        main.broken = false
        next()
    }

    private fun nextIfFinishBroken() {
        if (!finish.broken) return
        finish.broken = false
        next()
    }

    // What the panel reads of the battle.

    override fun distanceType(): Int = prep.distanceType
    override fun animPosition(ais: Anim): Int = if (ais.state2 and POS_RIGHT == 0) 0 else 1
    override fun animAnotherSide(ais: Anim): Anim = anims[(1 xor animPosition(ais)) * 2] ?: ais
    override fun isArena(): Boolean = false
    override fun dragonStatusType(): Int = 0
    override fun initPosReal(): Int = viewSide()

    override fun levelUpUnitStats(isRight: Boolean): EkrLevelUpInit.UnitStatSnapshot {
        val fighter = if (isRight == prep.leftIsActor) battle.target else battle.actor
        val id = fighter.bytes[UnitTable.OFF_INDEX].toInt() and 0xFF
        // `GetUnit`: the fight's copy has other stats.
        val bytes = units.bytes
        val unit = units.unitOffset(id)
        val character = units.characterPointer(id)
        val classData = pointer(bytes, unit + UnitTable.OFF_CLASS)
        val con = rom.u8(classData + CLASS_CON).toByte() +
            rom.u8(character + CHARACTER_CON).toByte()
        // In the order of `EKRLVUP_STAT_*`: HP, Pow, Skl, Spd, Lck, Def, Res, Con.
        val stats = IntArray(EkrLevelUpMain.EKRLVUP_STAT_MAX) { i ->
            if (i < STAT_OFFSETS.size) bytes[unit + STAT_OFFSETS[i]].toInt() else con
        }
        val changes = intArrayOf(
            fighter.changeHP, fighter.changePow, fighter.changeSkl, fighter.changeSpd,
            fighter.changeLck, fighter.changeDef, fighter.changeRes, fighter.changeCon,
        )
        return EkrLevelUpInit.UnitStatSnapshot(
            levelPrevious = fighter.levelPrevious,
            baseStats = stats,
            statChanges = changes,
            portraitId = rom.u16(character + CHARACTER_PORTRAIT),
            classNameTextId = rom.u16(classData),
            hasMagicRank = units.unitHasMagicRank(id),
        )
    }

    override fun setLevels(preLevel: Int, postLevel: Int) {
        this.preLevel = preLevel
        this.postLevel = postLevel
    }

    override fun setStat(index: Int, baseValue: Int, postValue: Int) {
        baseStats[index] = baseValue
        postStats[index] = postValue
    }

    override fun baseStatus(index: Int): Int = baseStats[index]
    override fun setBaseStatus(index: Int, value: Int) {
        baseStats[index] = value
    }
    override fun postStatus(index: Int): Int = postStats[index]

    // The light show.

    override fun newEfxSpellCast() = show.startSpellCast()
    override fun registerEfxSpellCastEnd() = show.endSpellCast()
    override fun newEfxLvupObj2(ais: Anim?, x: Int, y: Int) = show.startLetters(x, y)
    override fun newEfxLvupBg2(ais: Anim?) = show.startBurst(checkNotNull(ais))
    override fun newEfxLvupBgCol(ais: Anim?) = show.startColorCycle()
    override fun newEfxLvupBg(ais: Anim?) = show.startShine(checkNotNull(ais))

    // The screen.

    override fun clearAndMoveBgTilemaps() {
        hw.fill(hw.mapBuffer(1), 0)
        hw.fill(hw.mapBuffer(2), 0)
        hw.enableBgSyncByMask((1 shl 1) or (1 shl 2))
        // The second screen block of the 64-wide layers.
        hw.vram.fill(0, BG1_SECOND_BLOCK, BG1_SECOND_BLOCK + SCREEN_BLOCK)
        hw.vram.fill(0, BG2_SECOND_BLOCK, BG2_SECOND_BLOCK + SCREEN_BLOCK)
    }

    override fun startTerrainFx() {
        val distance = prep.distanceType
        val near = distance == BanimInit.EKR_DISTANCE_CLOSE
        // Only the side on screen has a platform three tiles apart.
        val hidden = if (distance == BanimInit.EKR_DISTANCE_FARFAR) 1 - viewSide() else -1
        for (side in 1 downTo 0) {
            val floor = prep.floorfx[side]
            if (floor == -1 || side == hidden) continue
            val entry = TERRAIN_TABLE + floor * TERRAIN_ENTRY_SIZE
            rom.decompressInto(rom.u32(entry + 12), terrain, 0)
            val from = if (near) 0 else TERRAIN_BYTES
            val tile = TERRAIN_TILE + side * TERRAIN_TILES
            terrain.copyInto(hw.vram, OBJ_VRAM + tile * TILE_BYTES, from, from + TERRAIN_BYTES)
            val bank = TERRAIN_BANK + side
            copyColors(rom.u32(entry + 16), 16 + bank)
            val x = when {
                side == 1 -> if (near) 0xA8 else 0xB0
                near -> 0x48
                else -> if (distance == BanimInit.EKR_DISTANCE_FARFAR) 0x40 else 0x20
            }
            val script = when {
                side == 0 -> if (near) SCRIPT_GROUND_R_CLOSE else SCRIPT_GROUND_R_FAR
                near -> SCRIPT_GROUND_L_CLOSE
                else -> SCRIPT_GROUND_L_FAR
            }
            val oam2 = (bank shl 12) or tile or (3 shl 10)
            grounds.add(emulator(x, TERRAIN_Y, script, HOLD_LAST, oam2))
        }
        hw.enablePaletteSync()
    }

    override fun setBgPriorities(bg0: Int, bg1: Int, bg2: Int, bg3: Int) {
        setPriority(0, bg0)
        setPriority(1, bg1)
        setPriority(2, bg2)
        setPriority(3, bg3)
    }

    override fun setLvupScrollPositions(pos1: Int, pos2: Int) = setScrollPositions(pos1, pos2)

    override fun setScrollPositions(pos1: Int, pos2: Int) {
        scroll.scrollPos1 = pos1
        scroll.scrollPos2 = pos2
    }

    override fun setBgPosition(bg: Int, x: Int, y: Int) = hw.lcd.setBgPosition(bg, x, y)
    override fun setBgMapDataOffset(bg: Int, offset: Int) = hw.setMapDataOffset(bg, offset)
    override fun setBgScreenSize(bg: Int, size: Int) = hw.setScreenSize(bg, size)

    override fun startScrollAndHBlankProcs() {
        scroll.newEfxLevelupHb()
        scrollRunning = true
        scroll.efxUpdatePartsofScroll()
        effects.addEffect {
            if (scrollRunning) scroll.efxPartsofScrollMain()
            !scrollRunning
        }
    }

    override fun ekrGaugeSetup44(mode: Int) = host.setGaugePriority(mode)

    override fun disableBattleHudEffects() = pauseHud(true)
    override fun enableBattleHudEffects() = pauseHud(false)

    override fun resetWindowsAndBlend() {
        hw.lcd.setWinEnable(0, 0, 0)
        effects.pictures.setDefaultColorEffects()
    }

    override fun loadLevelUpBoxAndApGfx() {
        rom.decompressInto(IMG_BOX, hw.vram, BOX_VRAM)
        rom.decompressInto(TSA_BOX, tsa, 0)
        val map = hw.mapBuffer(1)
        for (i in 0 until BOX_ROWS * 32) {
            val entry = (tsa[i * 2].toInt() and 0xFF) or (tsa[i * 2 + 1].toInt() shl 8)
            map[BOX_ROW * 32 + i] = (entry + (BOX_PALETTE shl 12) + BOX_CHR).toShort()
        }
        copyColors(PAL_BOX, BOX_PALETTE)
        rom.decompressInto(IMG_ARROW_SHEET, hw.vram, OBJ_VRAM + ARROW_SHEET)
        copyColors(PAL_ARROW_SHEET, 16 + ARROW_PALETTE)
    }

    override fun startUnitFace(portraitId: Int, x: Int, y: Int, disp: Int, yPos: Int) {
        val portrait = PortraitData.of(portraitId)
        copyColors(rom.u32(portrait + 8), 16 + FACE_PALETTE)
        rom.decompressInto(rom.u32(portrait), hw.vram, OBJ_VRAM)
        faceX = x
        faceY = yPos
        faceShown = true
    }

    override fun setFaceYPos(yPos: Int) {
        faceY = yPos
    }

    override fun endFace0() {
        faceShown = false
    }

    override fun setPrimaryHBlankHandler() = hw.hblank.setPrimary(hblank)
    override fun enableBgSync(mask: Int) = hw.enableBgSyncByMask(mask)
    override fun enablePaletteSync() = hw.enablePaletteSync()

    override fun backupBgPalette() {
        hw.palette.copyInto(colors)
    }

    override fun applyWindowFadePalette(ref: Int) {
        colors.copyInto(hw.palette)
        // The boxes and platforms behind, and every sprite palette but the face's.
        EfxUtils.efxPalBlackInOut(hw.palette, 2, 4, ref)
        EfxUtils.efxPalBlackInOut(hw.palette, 0x13, 0xC, ref)
        hw.enablePaletteSync()
    }

    // The texts.

    override fun drawInitialStatusTexts(
        snapshot: EkrLevelUpInit.UnitStatSnapshot,
        preLevel: Int,
    ) {
        val system = host.text
        val map = hw.mapBuffer(2)
        system.initTextFont(font, BG_VRAM + TEXT_CHR * TILE_BYTES, TEXT_CHR, 0)
        val table = if (snapshot.hasMagicRank) LABELS_MAGIC else LABELS
        for (i in labels.indices) {
            val text = labels[i]
            system.initText(text, 3)
            system.setColor(text, TextSystem.COLOR_SYSTEM_GOLD)
            system.drawString(text, string(rom.u32(rom.u32(table + 4 * i))))
            system.putText(text, map, EkrLevelUpMain.PARTS_POS[i])
        }
        for (i in values.indices) {
            system.initText(values[i], 2)
            drawValue(values[i], baseStats[i], EkrLevelUpMain.PARTS_POS[i] + 3)
        }
        system.initText(classText, 8)
        system.drawString(classText, string(snapshot.classNameTextId))
        system.putText(classText, map, TEXT_ROW + 3)
        system.initText(levelLabel, 3)
        system.setColor(levelLabel, TextSystem.COLOR_SYSTEM_GOLD)
        system.drawString(levelLabel, string(rom.u32(MESSAGE_LEVEL)))
        system.putText(levelLabel, map, TEXT_ROW + 10)
        system.initText(levelText, 2)
        drawValue(levelText, preLevel, TEXT_ROW + 13)
        system.setTextFont(null)
    }

    override fun drawUnitNameText(nameTextId: Int, tileX: Int, tileY: Int) {
        val system = host.text
        system.setTextFont(font)
        system.clearText(classText)
        system.drawString(classText, string(nameTextId))
        system.putText(classText, hw.mapBuffer(2), tileY * 32 + tileX)
        system.setTextFont(null)
    }

    override fun drawLevelValue(value: Int, tileX: Int, tileY: Int) =
        redraw(levelText, value, tileY * 32 + tileX)

    override fun drawStatValue(index: Int, value: Int) =
        redraw(values[index], value, EkrLevelUpMain.PARTS_POS[index] + 3)

    private fun redraw(text: Text, value: Int, at: Int) {
        host.text.setTextFont(font)
        host.text.clearText(text)
        drawValue(text, value, at)
        host.text.setTextFont(null)
    }

    private fun drawValue(text: Text, value: Int, at: Int) {
        val system = host.text
        system.setCursor(text, 8)
        system.setColor(text, TextSystem.COLOR_SYSTEM_BLUE)
        system.drawNumber(text, value)
        system.putText(text, hw.mapBuffer(2), at)
    }

    private fun string(id: Int): ByteArray = host.messages.getStringFromIndex(id)

    // The stat arrows.

    override fun newEkrLvupApfx(oamBase: Int, palBank: Int) {
        val proc = EkrLevelUpFinish.newEkrLvupApfx(this, oamBase, palBank)
        effects.addEffect {
            if (!apfxUnexist) EkrLevelUpFinish.ekrLvupApfxMain(this, proc)
            apfxUnexist
        }
    }

    override fun clearStatApFlags() = Unit

    override fun drawStatupAp(oamBase: Int, palBank: Int, x: Int, y: Int, index: Int, diff: Int) {
        arrowX = x
        arrowY = y
        EkrLevelUpFinish.banimDrawStatupAp(this, oamBase, palBank, x, y, index, diff)
    }

    override fun playLvupSfx(songId: Int, volume: Int, x: Int) {
        effects.sound.efxPlaySe(songId, volume)
        effects.sound.m4aPlayWithPostionCtrl(songId, x, 0)
    }

    override fun updateRightMaxHpGauge(maxHp: Int) = host.showRightMaxHp(maxHp)
    override fun endEachLvupApfx() = EkrLevelUpFinish.ekrLvupApfxEndEach(this)

    override fun decompressApfxImg(chr: Int) {
        rom.decompressInto(IMG_STAT_GAIN, hw.vram, OBJ_VRAM + (chr and 0x3FF) * TILE_BYTES)
    }

    override fun applyApfxPalette(bank: Int) = copyColors(PAL_STAT_GAIN, bank)

    /** The last seven colours of both arrow palettes step along the cycle. */
    override fun copyApfxCyclePalette(pal: Int, colorOffset: Int) {
        for (bank in 0..1) {
            val from = PAL_STAT_CYCLE + (colorOffset + bank * 0x20) * 2
            val to = (16 + pal + bank) * 16 + CYCLE_FIRST
            for (i in 0 until 16 - CYCLE_FIRST) {
                hw.palette[to + i] = rom.u16(from + i * 2).toShort()
            }
        }
        hw.enablePaletteSync()
    }

    /** The arrows end by [apfxUnexist], which the caller sets. */
    override fun endEachApfxProc() = Unit

    override fun startStatupEmulator(x: Int, y: Int, scriptId: Int, type: Int, oam2Base: Int) {
        arrows.add(emulator(x, y, SCRIPT_ARROW_FLASH, type, oam2Base))
    }

    /** `ProcScr_eobjLvup`: the arrow beside a stat, then the `+n` that appears by it. */
    override fun startEobjLvupProc(index: Int, gain: Int) {
        val x = arrowX
        val y = arrowY
        val chr = ARROW_CHR + 2 * (index - 1)
        val rise = (1 shl 12) or (1 shl 10)
        var label: Emulator? = null
        val arrow: Emulator
        if (gain >= 0) {
            arrow = emulator(x, y, SCRIPT_ARROW_UP, HOLD_LAST, rise or ARROW_CHR)
        } else {
            label = emulator(x - 3, y, SCRIPT_LOSS_LABEL, HOLD_LAST, rise or chr)
            arrows.add(label)
            arrow = emulator(x, y, SCRIPT_ARROW_DOWN, HOLD_LAST, rise or ARROW_CHR)
            putGainDigit(gain, chr)
        }
        arrows.add(arrow)
        var part = 0
        var timer = 0
        effects.addEffect {
            when {
                part < 2 && gain < 0 -> part++
                part == 0 -> if (++timer == LABEL_FRAMES) {
                    timer = 0
                    val number = emulator(x - 3, y, SCRIPT_GAIN_LABEL, HOLD_LAST, rise or chr)
                    label = number
                    effects.addEffect {
                        number.ended || EkrMissRound.ekrsubAnimeEmulatorMain(number.proc, draw)
                    }
                    putGainLabel(gain, chr)
                    part = 1
                }
                part == 1 -> if (++timer == LABEL_FRAMES) {
                    timer = 0
                    putGainDigit(gain, chr)
                    part = 2
                }
                apfxUnexist -> {
                    label?.ended = true
                    arrow.ended = true
                    part = 3
                }
            }
            part == 3
        }
    }

    /** `PutEkrLvupStatGainLabelGfx1`: the large number, two tiles a row. */
    private fun putGainLabel(gain: Int, chr: Int) {
        val from = kotlin.math.abs((gain - 1) * 2)
        copyTiles(IMG_BIG_NUMBERS, from, chr + 0x2C, 2)
        copyTiles(IMG_BIG_NUMBERS, from + 0x20, chr + 0x4C, 2)
    }

    /** `PutEkrLvupStatGainLabelGfx2`: the sign, and the small number over its second tile. */
    private fun putGainDigit(gain: Int, chr: Int) {
        val sign = if (gain >= 0) 0x18 else 0x1A
        copyTiles(IMG_BIG_NUMBERS, sign, chr + 0x2C, 2)
        copyTiles(IMG_BIG_NUMBERS, sign + 0x20, chr + 0x4C, 2)
        val digit = kotlin.math.abs(gain)
        copyTiles(IMG_DIGITS, digit, chr + 0x2D, 1)
        copyTiles(IMG_DIGITS, digit + 0x20, chr + 0x4D, 1)
    }

    private fun copyTiles(sheet: Int, from: Int, to: Int, count: Int) {
        val at = OBJ_VRAM + to * TILE_BYTES
        for (i in 0 until count * TILE_BYTES) {
            hw.vram[at + i] = rom.u8(sheet + from * TILE_BYTES + i).toByte()
        }
    }

    private fun emulator(x: Int, y: Int, script: Int, type: Int, oam2Base: Int): Emulator =
        Emulator(
            EkrMissRound.newEkrsubAnimeEmulator(x, y, words(script), type, oam2Base, 0),
        )

    /** The script at [address] up to its stop command. */
    private fun words(address: Int): IntArray = scripts.getOrPut(address) {
        var last = 0
        while (!isStop(rom.u32(address + 4 * last))) last++
        IntArray(last + 1) { rom.u32(address + 4 * it) }
    }

    private fun isStop(word: Int): Boolean =
        word and EkrMissRound.ANFMT_NOT_FORCESPRITE != 0 &&
            (word ushr 24) and 0x3F == EkrMissRound.ANIM_INS_TYPE_STOP

    // The end.

    override fun endTerrainFx() {
        grounds.clear()
    }

    override fun restartTerrainFxForBattle() {
        hw.lcd.setBgPosition(2, 0, 0)
        platforms.load(viewSide())
    }

    override fun clearAndSyncBg1() {
        hw.fill(hw.mapBuffer(1), 0)
        hw.enableBgSyncByMask(1 shl 1)
    }

    override fun endScrollAndHBlankProcs() {
        scrollRunning = false
        hw.hblank.setPrimary(null)
    }

    override fun endLevelUpProc() = end()

    private fun pauseHud(paused: Boolean) {
        effects.pauseHud(paused, listOfNotNull(init.aisMain, init.aisCore))
    }

    private fun setPriority(bg: Int, priority: Int) {
        hw.lcd.bgCnt[bg] = (hw.lcd.bgCnt[bg] and 3.inv()) or priority
    }

    /** The 16 colours at [address] into palette [row] (the sprites' start at 16). */
    private fun copyColors(address: Int, row: Int) {
        for (i in 0 until 16) hw.palette[row * 16 + i] = rom.u16(address + i * 2).toShort()
        hw.enablePaletteSync()
    }

    private fun pointer(bytes: ByteArray, at: Int): Int {
        var value = 0
        for (i in 3 downTo 0) value = (value shl 8) or (bytes[at + i].toInt() and 0xFF)
        return value
    }

    private fun put16(io: ByteArray, at: Int, value: Int) {
        io[at] = value.toByte()
        io[at + 1] = (value shr 8).toByte()
    }

    private companion object {
        const val POS_RIGHT = 1 shl 9
        const val VOLUME = 0x100
        const val VOLUME_DUCKED = 0x80
        const val FANFARE_AT = 0x10
        const val FANFARE_END = 0x74
        const val FANFARE_X = 0x78
        const val ARROWS_SLEEP = 20
        const val REG_BG1HOFS = 0x14
        const val REG_BG2HOFS = 0x18
        const val PALETTE_COLORS = 0x200

        const val TILE_BYTES = 0x20
        const val BG_VRAM = 0x06000000
        const val OBJ_VRAM = 0x10000
        const val SCREEN_BLOCK = 0x800
        const val BG1_SECOND_BLOCK = 0x7000
        const val BG2_SECOND_BLOCK = 0x5800

        /** maxHP, pow, skl, spd, lck, def and res of `struct Unit`. */
        val STAT_OFFSETS = intArrayOf(0x12, 0x14, 0x15, 0x16, 0x19, 0x17, 0x18)
        const val CHARACTER_PORTRAIT = 6
        const val CHARACTER_CON = 0x13
        const val CLASS_CON = 0x11

        /** `Img_LevelUpBoxFrame`, `Tsa_LevelUpBoxFrame` and `Pal_LevelUpBoxFrame`. */
        const val IMG_BOX = 0x088035B0
        const val TSA_BOX = 0x088039E8
        const val PAL_BOX = 0x08803B10
        const val BOX_VRAM = 0x2000
        const val BOX_CHR = 0x100
        const val BOX_PALETTE = 1
        const val BOX_ROW = 6
        const val BOX_ROWS = 20
        const val BOX_TSA_BYTES = 0x800

        /** `EkrLvupMsgsStr`, `EkrLvupMsgsMag` and `gMid_Lv`. */
        const val LABELS = 0x087592EC
        const val LABELS_MAGIC = 0x0875930C
        const val MESSAGE_LEVEL = 0x08A01158
        const val TEXT_CHR = 0x146
        const val TEXT_ROW = 7 * 32

        /** `StartFace` of the 96x80 kind without mouth: tiles 0, palette 15, front layer. */
        const val FACE_SPRITE = 0x08591040
        const val FACE_PALETTE = 15
        const val FACE_OAM2 = FACE_PALETTE shl 12
        const val FACE_LAYER = 5

        /** `Img_LvupApfx` and `Pal_LvupApfx`. */
        const val IMG_ARROW_SHEET = 0x085BB0C8
        const val PAL_ARROW_SHEET = 0x085BB2DC
        const val ARROW_SHEET = 0x1400
        const val ARROW_PALETTE = 1
        const val ARROW_CHR = 0xA0

        const val IMG_STAT_GAIN = 0x089ACA08
        const val PAL_STAT_GAIN = 0x089AC9A8
        const val PAL_STAT_CYCLE = 0x089AC5CC
        const val CYCLE_FIRST = 9
        const val IMG_BIG_NUMBERS = 0x085C8278
        const val IMG_DIGITS = 0x089ACC98
        const val LABEL_FRAMES = 0xF

        /** `AnimScr_LvupStatupfx1`, `2`, `3`, `5` and `AnimScr_LvupStatupObj`. */
        const val SCRIPT_ARROW_FLASH = 0x085C9270
        const val SCRIPT_ARROW_UP = 0x085C92A0
        const val SCRIPT_ARROW_DOWN = 0x085C92D0
        const val SCRIPT_LOSS_LABEL = 0x085C92EC
        const val SCRIPT_GAIN_LABEL = 0x085C9328
        const val HOLD_LAST = 2

        /** The platforms' sprites: tiles 0x100 and 0x140, palettes 3 and 4. */
        const val TERRAIN_TABLE = 0x08EE0008
        const val TERRAIN_ENTRY_SIZE = 24
        const val TERRAIN_SHEET_BYTES = 0x2000
        const val TERRAIN_BYTES = 0x800
        const val TERRAIN_TILE = 0x100
        const val TERRAIN_TILES = 0x40
        const val TERRAIN_BANK = 3
        const val TERRAIN_Y = 0x68

        /** `AnimScr_EkrMainMini_*`. */
        const val SCRIPT_GROUND_L_FAR = 0x085C72AC
        const val SCRIPT_GROUND_R_FAR = 0x085C7338
        const val SCRIPT_GROUND_L_CLOSE = 0x085C73B8
        const val SCRIPT_GROUND_R_CLOSE = 0x085C7438
    }
}
