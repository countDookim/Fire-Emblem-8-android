package fe8.game.bm

import fe8.game.RomView
import fe8.game.SoundWrapper
import gbafe.anim.Anim
import gbafe.anim.AnimPool
import gbafe.anim.ScriptReader
import gbafe.anim.updateAll
import gbafe.render.BgHardware
import gbafe.render.OamBuffer

/**
 * The fighters of the full-screen battle screen: it loads each side's animation from the ROM, runs
 * the animation scripts and their commands, keeps the battle's round sequence and draws the
 * fighters. [BattleFighterEffects] holds what a landed or missed blow starts.
 *
 * Fights between two units are played, adjacent or ranged ([isPlayable]); in the others the
 * fighters stand. Script and sprite addresses are the ones the game uses in RAM, so they can be
 * compared with a capture.
 *
 * Spec: `src/banim-ekrmain.c`, `src/banim-main.c`, `src/banim-ekrbattle.c`, `src/animedrv.c`.
 *
 * @param prep the values of the battle, filled before [load].
 * @param units the units as they stand, whose stats a level-up shows.
 * @param gaugeHp `gEkrGaugeHp[2]`, the HP the gauge shows.
 * @param startFlashProc starts the VBlank proc of the white flash.
 * @param expBar draws the experience bar the battle ends on.
 * @param startNamewinExit starts the name boxes sliding off as the fight ends.
 * @param platforms the terrain under the fighters.
 * @param levelUpHost what a level-up asks of the screen around the fighters. The popups take
 *   its text system.
 */
internal class BattleFighters(
    private val rom: RomView,
    private val hw: BgHardware,
    oam: OamBuffer,
    /** Puts the fighters' sprite lists. */
    private val painter: BattleSprites,
    private val prep: BanimPrepare,
    private val battle: BmBattle,
    units: UnitTable,
    items: ItemInfo,
    private val music: SoundWrapper,
    gaugeHp: IntArray,
    private val expBar: BattleExpBar,
    private val startNamewinExit: () -> Unit,
    startFlashProc: () -> Unit,
    platforms: BattlePlatforms,
    levelUpHost: BattleLevelUp.Host,
) {
    /** `sAnimPool`. */
    val pool = AnimPool()

    /** `gBanimScrLeft` / `Right`. */
    private val scripts = Array(2) { ByteArray(SCRIPT_BYTES) }

    /** `gBanimOaml` / `gBanimOamr2`. */
    private val sprites = Array(2) { ByteArray(SPRITE_BYTES) }
    private val palette = ByteArray(0x100)

    /** `gpBanimModesLeft` / `Right`: the ROM table of script offsets per mode. */
    private val modes = IntArray(2)

    /** Whether the side's animation is loaded (`gBanimValid` at the start). */
    private val valid = BooleanArray(2)

    private val init = BanimInit(
        rom,
        pool,
        BanimInit.Buffers(
            modesLeft = { frame -> rom.u32(modes[0] + 4 * frame) },
            modesRight = { frame -> rom.u32(modes[1] + 4 * frame) },
            scrLeft = SCRIPT_ADDR,
            scrRight = SCRIPT_ADDR + SCRIPT_STRIDE,
            defaultAnimScr = DEFAULT_ANIM_SCRIPT,
            imgSheetBufLeft = SHEET_BUF_ADDR,
            imgSheetBufRight = SHEET_BUF_ADDR + SHEET_BUF_STRIDE,
            oaml = SPRITE_ADDR,
            oamr2 = SPRITE_ADDR + SPRITE_STRIDE,
        ),
    )

    /** `gAnims[0..3]`: left front/back, right front/back. */
    val anims: Array<Anim?> get() = init.anims

    /** What the blows start. Defeat talk waits until the battle screen closes. */
    val effects = BattleFighterEffects(
        rom, hw, oam, prep, battle, items, music, gaugeHp, init, pool, valid, ::soundLocation,
        startFlashProc, platforms,
    )

    /** The level-up that follows the experience bar. */
    val levelUp = BattleLevelUp(
        rom, hw, painter, prep, battle, units, pool, init.anims, effects, platforms, music,
        { init.initPosReal }, levelUpHost,
    )

    /** The popups that follow the experience bar and the level-up. */
    private val popup = BattlePopup(
        rom, hw, prep, battle, items, pool, effects, music, levelUpHost.text,
        levelUpHost.messages,
    )

    private val reader = ScriptReader { address -> scriptWord(address) }
    private val ais = BattleAisCommands(AisHooks(), init.anims)
    private val round =
        EkrBattleRound(init.anims, valid, ais.banimDoneFlag, RoundEnv(), RoundHooks())

    /** Sheets `NewEkrChienCHR` shows on the next frame. */
    private val pendingSheet = arrayOfNulls<Anim>(2)

    /** Sheets the next VBlank copies (`RegisterDataMove`), with the sprites that use them. */
    private val queuedSheet = arrayOfNulls<Anim>(2)
    private var initPending = false
    private var waitFlag = 0

    private val display: (Anim) -> Unit = { draw(it) }
    private val sort: () -> Unit = { pool.sort() }

    /**
     * True when the fight is one the scripts can play: both fighters, adjacent or ranged, with a
     * blow, and neither the dragon of the dragonstone, whose attack scripts hold no hit
     * (`LG-dragons`).
     */
    val isPlayable: Boolean
        get() = prep.distanceType <= BanimInit.EKR_DISTANCE_FARFAR && valid[0] && valid[1] &&
            (prep.animRoundData[0] != NO_ROUND || prep.animRoundData[1] != NO_ROUND) &&
            prep.idx[0] != BANIM_DRAGONSTONE && prep.idx[1] != BANIM_DRAGONSTONE

    /** `ekrBattle` has set `gEkrBattleEndFlag`: the screen closes. */
    val isOver: Boolean
        get() = round.idleCb == EkrBattleRound.IdleCb.NULLSUB_69

    /** `UpdateBanimFrame`: each side's scripts, sprite lists and palette. */
    fun prepare() {
        for (side in 0..1) valid[side] = loadSide(side)
        effects.reset()
        levelUp.reset()
        pendingSheet.fill(null)
        queuedSheet.fill(null)
        waitFlag = 0
    }

    /** `gBanimValid`: a fighter that has died is not one any more. */
    fun isValid(side: Int): Boolean = valid[side]

    /** Where [side]'s sprite lists are (`gBanimOaml` / `gBanimOamr2`). */
    fun spriteBase(side: Int): Int = SPRITE_ADDR + side * SPRITE_STRIDE

    /** The bytes of [side]'s sprite lists, which [spriteBase] addresses. */
    fun spriteLists(side: Int): ByteArray = sprites[side]

    /** `gpBanimModesLeft[mode]` / `Right`: where [side]'s script of [mode] starts. */
    fun modeOffset(side: Int, mode: Int): Int = rom.u32(modes[side] + 4 * mode)

    /** The word [offset] bytes into [side]'s scripts. */
    fun modeWord(side: Int, offset: Int): Int =
        scriptWord(SCRIPT_ADDR + side * SCRIPT_STRIDE + offset)

    /**
     * The fighters of [prepare] waiting in `BANIM_MODE_STANDING` where the fight's distance
     * places them, seen from the side the view starts on, with their sheets in video memory.
     */
    fun stand(initialViewSide: Int) {
        init.distanceType = prep.distanceType
        // `GetBanimInitPosReal`: an adjacent fight is seen from the right.
        init.initPosReal =
            if (prep.distanceType == BanimInit.EKR_DISTANCE_CLOSE) 1 else initialViewSide
        init.bgPosition = when {
            initialViewSide == 1 -> 0
            prep.distanceType == DISTANCE_FAR -> -0x20
            prep.distanceType == DISTANCE_FARFAR -> -0xF0
            else -> 0
        }
        createAnims()
        pool.updateAll(reader, sort = sort)
        for (i in 0 until 4 step 2) anims[i]?.let { registerSheet(it) }
    }

    /** `ekrBattle`'s start: the first [step] creates the fighters and begins the round wait. */
    fun begin() {
        initPending = true
        effects.reset()
        round.idleCb = EkrBattleRound.IdleCb.MAIN
    }

    /** One run of the battle procs (`PROC_TREE_3`). */
    fun step() {
        if (initPending) {
            initPending = false
            initBattle()
            return
        }
        for (side in 0..1) {
            queuedSheet[side] = pendingSheet[side] ?: continue
            pendingSheet[side] = null
        }
        // The effects started by this run of `ekrBattle` run from the next one.
        val running = effects.count
        if (!isOver) round.runIdle()
        effects.run(running)
    }

    /** The VBlank copy of the sheets the last [step] asked for. */
    fun syncSheets() {
        for (side in 0..1) {
            registerSheet(queuedSheet[side] ?: continue)
            queuedSheet[side] = null
        }
    }

    /** `AnimUpdateAll`: advances the scripts and draws the fighters. */
    fun update() {
        pool.updateAll(reader, display, sort)
    }

    /** `BattleAIS_ExecCommands`. */
    fun execCommands() {
        ais.execCommands()
    }

    /** Draws the fighters as they are, without advancing them. */
    fun draw() {
        var anim = pool.first
        while (anim != null) {
            if (anim.state != 0 && anim.state and ANIM_HIDDEN == 0) draw(anim)
            anim = anim.pNext
        }
    }

    /** `AnimClearAll`. */
    fun clear() {
        pool.clearAll()
        init.anims.fill(null)
    }

    private fun createAnims() {
        pool.clearAll()
        init.valid[0] = valid[0]
        init.valid[1] = valid[1]
        init.initMainAnims()
    }

    /** `ekrBattle_Init`. */
    private fun initBattle() {
        createAnims()
        ais.imgSheet.fill(0)
        ais.banimDoneFlag.fill(0)
        ais.ctrlC01Blocking = 1
        round.procSpeedup = false
        round.procIsQuote = 0
        round.procUnk58 = 0
        round.procTimer = 0x1E
        round.idleCb = EkrBattleRound.IdleCb.MAIN
    }

    /** `UpdateBanimFrame` for one side: its scripts, sprite table and palette. */
    private fun loadSide(side: Int): Boolean {
        val bid = prep.idx[side]
        if (prep.valid[side] == 0 || bid < 0) return false

        val entry = BANIM_DATA_ADDR + bid * BANIM_ENTRY_STRIDE
        modes[side] = rom.u32(entry + 12)
        val unit = if ((side == 0) == prep.leftIsActor) battle.actor else battle.target
        var classData = 0
        for (i in 3 downTo 0) {
            classData = (classData shl 8) or (unit.bytes[OFF_CLASS_PTR + i].toInt() and 0xFF)
        }
        val unique = prep.uniquePal[side]
        val palAddr = if (unique != -1) {
            rom.u32(CHARACTER_PALETTES + unique * CHARACTER_PALETTE_STRIDE + 12)
        } else {
            val palBid = when (rom.u8(classData + OFF_CLASS_NUMBER)) { // `GetBanimPalette`
                CLASS_ARCHER -> 0x25
                CLASS_ARCHER_F -> 0x27
                CLASS_SNIPER -> 0x29
                CLASS_SNIPER_F -> 0x2B
                else -> bid
            }
            rom.u32(BANIM_DATA_ADDR + palBid * BANIM_ENTRY_STRIDE + 28)
        }

        rom.decompressInto(rom.u32(entry + 16), scripts[side], 0)
        // `oam_l` for the left side, `oam_r` for the right one.
        rom.decompressInto(rom.u32(entry + if (side == 0) 24 else 20), sprites[side], 0)
        sprites[side][DEFAULT_SPRITE_OFF] = 1 // The empty list the default anim shows.
        rom.decompressInto(palAddr, palette, 0)
        // `ApplyBanimUniquePalette`: the unit colour setting takes the fifth row instead.
        if (unique != -1 && prep.uniquePaletteDisabled[side] != 0) {
            palette.copyInto(palette, 0, 0x80, 0xA0)
        }

        // The faction row into PAL_OBJ(0x7) left or PAL_OBJ(0x9) right.
        val source = (prep.factionPal[side] and 0x3) * 32
        val destination = 0x100 + (0x7 + side * 2) * 16
        for (i in 0 until 16) {
            val low = palette[source + i * 2].toInt() and 0xFF
            val high = palette[source + i * 2 + 1].toInt() and 0xFF
            hw.palette[destination + i] = (low or (high shl 8)).toShort()
        }
        effects.backUpPalette(side)
        hw.enablePaletteSync()
        return true
    }

    /** `RegisterAISSheetGraphics`. */
    private fun registerSheet(anim: Anim) {
        val sheet = anim.pImgSheet
        if (sheet ushr 24 != 0x08 || !rom.isWholeRom) return
        rom.decompressInto(sheet, hw.vram, OBJ_VRAM + (anim.oam2Base and 0x3FF) * 0x20)
    }

    private fun scriptWord(address: Int): Int {
        if (address >= RomView.ROM_BASE) return rom.u32(address)
        val offset = address - SCRIPT_ADDR
        val bytes = scripts[offset / SCRIPT_STRIDE]
        val at = offset % SCRIPT_STRIDE
        return (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8) or
            ((bytes[at + 2].toInt() and 0xFF) shl 16) or ((bytes[at + 3].toInt() and 0xFF) shl 24)
    }

    /** `GetProperAnimSoundLocation` of the frame [anim] shows. */
    private fun soundLocation(anim: Anim): Int {
        if (anim.pSpriteData >= RomView.ROM_BASE) {
            val list = anim.pSpriteData - RomView.ROM_BASE
            return EfxSound.properAnimSoundLocation(rom.wholeRomBytes(), list)
        }
        val side = position(anim)
        val at = anim.pSpriteData - (SPRITE_ADDR + side * SPRITE_STRIDE)
        if (at < 0 || at + SPRITE_ENTRY_BYTES > sprites[side].size) return Int.MAX_VALUE
        return EfxSound.properAnimSoundLocation(sprites[side], at)
    }

    /**
     * The affine matrices and objects of the frame [anim] shows. The weapons and the platform
     * sprite have their lists in the ROM, the fighters in their side's buffer.
     */
    private fun draw(anim: Anim) {
        val list = anim.pSpriteData
        if (list == 0) return
        val fromRom = list >= RomView.ROM_BASE
        val side = position(anim)
        painter.display(
            if (fromRom) rom.wholeRomBytes() else sprites[side],
            list - if (fromRom) RomView.ROM_BASE else SPRITE_ADDR + side * SPRITE_STRIDE,
            anim.xPosition,
            anim.yPosition,
            anim.oamBase,
            anim.oam2Base,
        )
    }

    private fun position(anim: Anim): Int = if (anim.state2 and POS_RIGHT == 0) 0 else 1

    /** What `BattleAIS_ExecCommands` asks of the rest of the battle. */
    private inner class AisHooks : BattleAisHooks {
        override fun battleAnimRoundType(index: Int): Int = effects.roundType(index)

        override fun defaultModeConfig(index: Int): Int = rom.u8(MODE_CONFIG + index)

        override fun defaultStandingType(): Int = rom.u8(STANDING_TYPES + prep.distanceType)

        override fun defaultAnimScript(): Int = DEFAULT_ANIM_SCRIPT

        override fun banimModeOffset(pos: Int, frame: Int): Int = rom.u32(modes[pos] + 4 * frame)

        override fun banimScriptBase(pos: Int): Int = SCRIPT_ADDR + pos * SCRIPT_STRIDE

        override fun spriteDataPoolBase(pos: Int): Int = SPRITE_ADDR + pos * SPRITE_STRIDE

        override fun scriptWord(address: Int): Int = this@BattleFighters.scriptWord(address)

        override fun sortAnims() = pool.sort()

        /** Dragon bodies are not drawn (`LG-dragons`). */
        override fun dragonBodyAnimeSet54(anim: Anim) = Unit

        override fun newEkrChienChr(anim: Anim) {
            pendingSheet[position(anim)] = anim
        }

        override fun efxHpChangeType(anim: Anim): Int = effects.hpChangeType(anim)

        /** The silencer's chill is not drawn. */
        override fun newEfxChillEffect(anim: Anim) = Unit

        override fun newEfxNormalEffect(anim: Anim) = effects.pictures.startNormalEffect(anim)

        override fun registerSheetGraphics(anim: Anim) {
            queuedSheet[position(anim)] = anim
        }

        override fun checkEkrHitDone(): Boolean = effects.isHitDone

        override fun get0201FAC8(): Int = waitFlag

        override fun set0201FAC8(value: Int) {
            waitFlag = value
        }

        override fun unitEfxDebuff(anim: Anim): Int = effects.status.debuff(anim)

        override fun setUnitEfxDebuff(anim: Anim, value: Int) =
            effects.status.setDebuff(anim, value)

        /** The legendary weapons' shine is not drawn, so the wait for it ends at once. */
        override fun newEfxSpecialEffect(anim: Anim) = endBlocking(anim)

        override fun startHitEffectsDefault(anim: Anim, miss: Boolean) =
            effects.startHit(anim, miss)

        override fun roundFlag(anim: Anim): Int = effects.roundFlag(anim)

        override fun newEfxSkillType01Bg(anim: Anim) = effects.skills.startSkill(anim)

        /** [kind] is always the Great Shield's, which marks its user. */
        override fun newEfxSkillCommonBg(anim: Anim, kind: Int) =
            effects.skills.startGreatShield(anim)

        override fun command(anim: Anim, id: Int, state: BattleAisHooks.ExecState) {
            when (id) {
                CMD_WAIT_02 -> if (anim.state3 and TAKE_BACK != 0) {
                    anim.state3 = anim.state3 and TAKE_BACK.inv()
                    anim.pScrCurrent += 4
                }
                CMD_CALL_SPELL -> callSpell(anim)
                // `NewEfxMagfcast` plays the sound, so a circle that does not start is silent.
                CMD_CAST, CMD_CAST_CRITICAL -> if (isBackLayer(anim) &&
                    effects.skills.startCasting(anim, critical = id == CMD_CAST_CRITICAL)
                ) {
                    effects.sound.playCommandSound(anim, id)
                }
                in CMD_CRITICAL_FIRST..CMD_CRITICAL_LAST -> criticalHit(anim, state)
                // The thrower waits for the axe to come back.
                CMD_WAIT_THROW -> if (anim.state3 and BLOCKING == 0) {
                    anim.state3 = anim.state3 or BLOCKING
                } else if (effects.projectiles.takeReturnedAxe()) {
                    anim.state3 = anim.state3 and BLOCKING.inv()
                    anim.pScrCurrent += 4
                }
                CMD_HEAVY_QUAKE -> if (isBackLayer(anim)) effects.startQuake(3)
                CMD_LIGHT_QUAKE -> if (isBackLayer(anim)) effects.startQuake(0)
                CMD_DODGE -> if (anim.state3 and TAKE_BACK != 0) {
                    anim.state3 = anim.state3 and TAKE_BACK.inv()
                    anim.pScrCurrent += 4
                    anim.oam2Base = (anim.oam2Base and 0xF3FF) or (1 shl 10)
                    anim.drawLayerPriority = 0x8C
                    pool.sort()
                }
                // Waits of the silencer and of boss effects that are not drawn.
                CMD_WAIT_CHILL, CMD_WAIT_CHILL_ALT, CMD_WAIT_KING -> anim.pScrCurrent += 4
                CMD_LAYER_LOW -> setPriority(anim, 0x14)
                CMD_LAYER_HIGH -> setPriority(anim, 0x64)
                // The sounds. Dust, cloaks and the other decorations are not drawn.
                else -> effects.sound.playCommandSound(anim, id)
            }
        }
    }

    private fun isBackLayer(anim: Anim): Boolean = anim.state2 and FRONT_FRAME == 0

    private fun setPriority(anim: Anim, priority: Int) {
        if (!isBackLayer(anim)) return
        anim.drawLayerPriority = priority
        pool.sort()
    }

    private fun endBlocking(anim: Anim) {
        val first = position(anim) * 2
        for (i in first..first + 1) anims[i]?.let { it.state3 = it.state3 or BLOCK_END }
    }

    /**
     * `C05`: a thrown weapon or arrow flies ([BattleProjectiles]). Spell animations are not drawn
     * (`LG-spells`): the view of a ranged fight pans as a spell starts it, and the blow lands at
     * once, as the end of the spell does.
     */
    private fun callSpell(anim: Anim) {
        anim.pScrCurrent += 4
        anim.state3 = anim.state3 or TAKE_BACK or HIT_APPLIED
        if (waitFlag != 0) waitFlag = 2
        if (!isBackLayer(anim)) return
        val other = anims[(1 xor position(anim)) * 2] ?: return
        val spell = prep.spellAnimIndex[position(anim)]
        val miss = isMiss(effects.roundTypeOfOtherSide(anim))
        if (effects.projectiles.start(spell, anim, miss)) return
        effects.startFarAttack(anim)
        other.state3 = other.state3 or TAKE_BACK or HIT_APPLIED
        effects.startHit(other, miss)
    }

    /** `C08`..`C0C`, the critical hit. The silencer's chill is not drawn. */
    private fun criticalHit(anim: Anim, state: BattleAisHooks.ExecState) {
        if (!isBackLayer(anim)) return
        val other = anims[(1 xor position(anim)) * 2] ?: return
        val type = effects.roundTypeOfOtherSide(anim)
        if (!isMiss(type) && effects.hpChangeType(other) != HP_NOT_CHANGED &&
            effects.roundFlag(anim) and ROUND_SILENCER == 0
        ) {
            effects.pictures.startCritical(other)
        }
        other.state3 = other.state3 or TAKE_BACK or HIT_APPLIED
        state.type = type
        effects.startHit(other, isMiss(type))
    }

    private fun isMiss(type: Int): Boolean =
        type == ROUND_TAKING_MISS_CLOSE || type == ROUND_TAKING_MISS_FAR

    /** What the `ekrBattle` proc reads of the battle. */
    private inner class RoundEnv : EkrBattleRound.Env {
        override val initialHitSide: Int get() = prep.initialHitSide

        override val initPosReal: Int get() = init.initPosReal
        override val banimLinkArenaFlag: Int get() = 0
        override val triangleUnitPresent: Boolean get() = false
        override val battleConfigRefresh: Boolean
            get() = battle.stats.config and CONFIG_REFRESH != 0
        override val distanceType: Int get() = prep.distanceType
        override val bButtonHeld: Boolean get() = false
        override val battleAnimArenaFlag: Boolean get() = false
        override val hpBarCount: Int get() = effects.hpBarCount
        override val deadEventExist: Int get() = 0
        override val namewinAppearUnexist: Boolean get() = true
        override val dragonDead: Boolean get() = false
        override val banimExpGain: IntArray get() = prep.expGain
        override var ctrlC01Blocking: Int
            get() = ais.ctrlC01Blocking
            set(value) {
                ais.ctrlC01Blocking = value
            }
        override val banimExpPrevious: IntArray get() = prep.expPrevious
        override val popupEnded: Boolean get() = popup.isEnded
    }

    /** What the `ekrBattle` proc starts before the first blow. */
    private inner class RoundHooks : EkrBattleRound.Hooks {
        override fun newEfxFarAttackWithDistance(anim: Anim, arg: Int) =
            effects.startFarAttack(anim, arg)

        override fun newEfxStatusUnit(anim: Anim) = effects.startStatusFlash(anim)

        override fun newEfxWeaponIcon() = effects.startWeaponFlash()

        override fun disableEfxStatusUnits(anim: Anim) = effects.status.disable(anim)

        override fun newEfxHpBarColorChange(anim: Anim) = effects.startHpBarPulse()

        /** No dragon reaches the battle screen, so the dragon priority order is not kept. */
        override fun drawExpBar(expValue: Int, dragonPriority: Boolean) = expBar.show(expValue)

        override fun setWin0Box(left: Int, top: Int, right: Int, bottom: Int) {
            hw.lcd.setWin0Box(left, top, right, bottom)
        }

        override fun startExpBarSong() {
            effects.sound.efxPlaySe(SONG_EXP_BAR, 0x100)
            effects.sound.m4aPlayWithPostionCtrl(SONG_EXP_BAR, 0x78, 0)
        }

        override fun stopExpBarSong() {
            music.sound?.songNumStop(SONG_EXP_BAR)
        }

        override fun drawExpBarValue(exp: Int) = expBar.setValue(exp)

        override fun newEkrLvlupFan() = levelUp.startFanfare()

        override fun newEkrLevelup(anim: Anim) = levelUp.start(anim)

        override fun checkEkrLvupDone(): Boolean = levelUp.isFinished

        override fun endEkrLevelUp() = levelUp.end()

        override fun newEkrPopup() = popup.start()

        override fun deleteAnimsOnPopup() = popup.delete()

        override fun clearLvupBg(dragonPriority: Boolean) = expBar.hide()

        override fun endProcEfxWeaponIcon() = effects.endWeaponFlash()

        override fun endEfxHpBarColorChange() = effects.endHpBarPulse()

        override fun newEkrNamewinAppear(a: Int, b: Int, c: Int) = startNamewinExit()

        override fun ekrRestoreBgm() = effects.sound.ekrRestoreBgm()
    }

    private companion object {
        const val SCRIPT_ADDR = 0x0200F1C8
        const val SCRIPT_STRIDE = 0x2A00
        const val SCRIPT_BYTES = 0x4000
        const val SPRITE_ADDR = 0x020041C8
        const val SPRITE_STRIDE = 0x5800
        const val SPRITE_BYTES = 0x6000
        const val SPRITE_ENTRY_BYTES = 12
        const val DEFAULT_SPRITE_OFF = 0x57F0
        const val SHEET_BUF_ADDR = 0x02000088
        const val SHEET_BUF_STRIDE = 0x2000
        const val DEFAULT_ANIM_SCRIPT = 0x085B9D5C
        const val MODE_CONFIG = 0x080DAEF0
        const val STANDING_TYPES = 0x080DAF18
        const val BANIM_DATA_ADDR = 0x08C00008
        const val BANIM_ENTRY_STRIDE = 0x20
        const val CHARACTER_PALETTES = 0x08EF8008
        const val CHARACTER_PALETTE_STRIDE = 16
        const val OBJ_VRAM = 0x10000
        const val SONG_EXP_BAR = 0x74

        const val OFF_CLASS_PTR = 0x04
        const val OFF_CLASS_NUMBER = 0x04
        const val CLASS_ARCHER = 0x19
        const val CLASS_ARCHER_F = 0x1A
        const val CLASS_SNIPER = 0x1B
        const val CLASS_SNIPER_F = 0x1C

        const val DISTANCE_FAR = 1
        const val DISTANCE_FARFAR = 2
        const val NO_ROUND = 0xFFFF
        const val BANIM_DRAGONSTONE = 0xC6
        const val CONFIG_REFRESH = 1 shl 6
        const val HP_NOT_CHANGED = 2
        const val ROUND_SILENCER = 0x1000
        const val ROUND_TAKING_MISS_CLOSE = 4
        const val ROUND_TAKING_MISS_FAR = 5

        const val ANIM_HIDDEN = 1 shl 1
        const val FRONT_FRAME = 1 shl 8
        const val POS_RIGHT = 1 shl 9

        const val TAKE_BACK = 1 shl 0
        const val HIT_APPLIED = 1 shl 3
        const val BLOCKING = 1 shl 5
        const val BLOCK_END = 1 shl 6

        const val CMD_WAIT_02 = 0x02
        const val CMD_CALL_SPELL = 0x05
        const val CMD_CAST = 0x2E
        const val CMD_CAST_CRITICAL = 0x2F
        const val CMD_CRITICAL_FIRST = 0x08
        const val CMD_CRITICAL_LAST = 0x0C
        const val CMD_WAIT_THROW = 0x13
        const val CMD_HEAVY_QUAKE = 0x14
        const val CMD_LIGHT_QUAKE = 0x15
        const val CMD_DODGE = 0x18
        const val CMD_WAIT_CHILL = 0x2D
        const val CMD_WAIT_KING = 0x39
        const val CMD_WAIT_CHILL_ALT = 0x52
        const val CMD_LAYER_LOW = 0x71
        const val CMD_LAYER_HIGH = 0x72
    }
}
