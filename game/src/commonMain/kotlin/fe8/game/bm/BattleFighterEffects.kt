package fe8.game.bm

import fe8.game.RomView
import fe8.game.SoundWrapper
import fe8.game.SpacialSe
import gbafe.anim.Anim
import gbafe.anim.AnimPool
import gbafe.render.BgHardware
import gbafe.render.OamBuffer

/**
 * What a blow starts on the full-screen battle screen: the HP bar running down (and then the
 * drainer's running up), the struck fighter and its HP bar flashing, the screen shaking, the
 * dodge wait of a miss, the shudder of a blow that does no damage, the death blink and fade, and
 * the battle sounds. The HP bars pulse ([BattleHpBarPulse]), an effective weapon's icon flashes
 * ([BattleWeaponFlash]), a status colours its fighter ([status]), [pictures] draws the flash, the
 * impact, critical, MISS and NO DAMAGE pictures, [skills] the casting and skill ones,
 * [projectiles] flies the thrown weapons and arrows and [startFarAttack] pans a ranged fight.
 *
 * Spec: `src/banim-ekrutils.c`, `src/banim-efxhpbar.c`, `src/banim-efxbattle.c`,
 * `src/banim-efxflashunit.c`, `src/banim-efxdeath.c`, `src/banim-efxsound.c`,
 * `src/banim-efxstatusunit.c`.
 *
 * @param gaugeHp `gEkrGaugeHp[2]`, lowered by the HP bar.
 * @param init the fighters' anims and positions.
 * @param valid `gBanimValid[2]`, cleared for a fighter that has died.
 * @param soundLocation `GetProperAnimSoundLocation`, which reads the fighters' sprite lists.
 * @param startFlashProc starts the VBlank proc of the white flash.
 * @param platforms the terrain under the fighters, which pans and shakes with them.
 */
internal class BattleFighterEffects(
    private val rom: RomView,
    private val hw: BgHardware,
    oam: OamBuffer,
    private val prep: BanimPrepare,
    private val battle: BmBattle,
    private val items: ItemInfo,
    music: SoundWrapper,
    private val gaugeHp: IntArray,
    private val init: BanimInit,
    private val pool: AnimPool,
    private val valid: BooleanArray,
    private val soundLocation: (Anim) -> Int,
    startFlashProc: () -> Unit,
    private val platforms: BattlePlatforms,
) {
    /** The effect procs of `PROC_TREE_3`, each returning true when it ends. */
    private val tree3 = ArrayList<() -> Boolean>(16)

    /** The flash procs of `PROC_TREE_4`, run after the animation commands. */
    private val tree4 = ArrayList<() -> Boolean>(8)

    private val paletteBackup = Array(2) { ShortArray(16) }

    /** `DisableEfxWeaponIcon` and `DisableEfxHpBarColorChange`. */
    private var hudPaused = false

    /** The running HP bar pulse and weapon icon flash of [tree3]. */
    private var pulse: (() -> Boolean)? = null
    private var iconFlash: (() -> Boolean)? = null

    /** The status colours of the fighters. */
    val status = BattleStatusFlash(hw, { unitOf(it).unitStatusIndex }, paletteBackup)

    /** How far a hit's shake moves the gauge sideways. */
    var gaugeX: Int = 0
        private set

    /** Vertical part of [gaugeX]. */
    var gaugeY: Int = 0
        private set

    val sound = EfxSound(SoundEnv(music))
    private val flash = EfxFlashUnit(FlashEnv())
    private val quake = EfxQuake(QuakeEnv())
    private val death = EfxDeath(DeathHooks())
    private val hpBar = EfxHpBar(HpBarEnv(), init.anims, gaugeHp) { prep.efxHp(it) }
    private val hits: EfxHitEffects = EfxHitEffects(HitEnv())
    private val hpBarPulse = BattleHpBarPulse(rom, hw, prep.factionPal, gaugeHp)
    private val weaponFlash = BattleWeaponFlash(rom, hw, prep.effectiveness)

    /** The pictures of the blows. */
    val pictures: BattleHitPictures = BattleHitPictures(
        rom, hw, oam, { hits }, hpBar, ::roundFlag, ::otherSide, { prep.distanceType },
        { tree3.add(it) }, startFlashProc,
    )

    /** The casting and skill pictures. */
    val skills = BattleSkillPictures(
        rom, hw, pictures, hpBar, init.anims, { prep.idx[it] }, status::setDebuff, ::playAt,
        { tree3.add(it) }, { startFarAttack(it) }, ::panFrames,
    )

    /** The weapons that fly. */
    val projectiles = BattleProjectiles(rom, hw, pool, hpBar, ProjectileHost())

    /** `gEfxFarAttackExist`: the view is panning. */
    private var farAttackExists = false
    private val farEnv = FarEnv()

    /** `gEkrHitNow[2]`: 1 while a side's HP bar runs. */
    val hitNow: IntArray get() = hpBar.hitNow

    /** `gEkrHpBarCount`: not 0 while a blow is still playing. */
    val hpBarCount: Int get() = hpBar.hpBarCount

    /** `CheckEkrHitDone`. */
    val isHitDone: Boolean get() = hpBar.checkEkrHitDone()

    /** The number of running `PROC_TREE_3` effects, for [run]. */
    val count: Int get() = tree3.size

    /** `EkrEfxStatusClear`. */
    fun reset() {
        tree3.clear()
        tree4.clear()
        quake.reset()
        hudPaused = false
        hpBar.hpBarCount = 0
        hpBar.hpLutOff.fill(0)
        hpBar.hitNow.fill(0)
        hpBar.bgSemaphore = 0
        pictures.reset()
        status.reset()
        projectiles.reset()
        hpBar.spellAnimExists = 0
        farAttackExists = false
        gaugeX = 0
        gaugeY = 0
    }

    /** Keeps the fighter palette of [side] for the end of a flash. */
    fun backUpPalette(side: Int) {
        val base = 0x100 + (0x7 + side * 2) * 16
        for (i in 0 until 16) paletteBackup[side][i] = hw.palette[base + i]
        status.tintPetrified(side)
    }

    /** Runs the first [running] effects of `PROC_TREE_3`; those they start wait a frame. */
    fun run(running: Int) {
        var left = minOf(running, tree3.size) // The round may just have ended one.
        var i = 0
        while (i < left) {
            if (tree3[i]()) {
                tree3.removeAt(i)
                left--
            } else {
                i++
            }
        }
    }

    /** Runs the flash procs (`PROC_TREE_4`). */
    fun runFlashes() {
        var i = 0
        while (i < tree4.size) {
            if (tree4[i]()) tree4.removeAt(i) else i++
        }
    }

    /** `GetBattleAnimRoundType`: the round type at [index] of `gAnimRoundData`, -1 for none. */
    fun roundType(index: Int): Int {
        val word = roundData(index)
        return if (word == NO_ROUND) -1 else word and 0xFF
    }

    /** `GetRoundFlagByAnim`: the `ANIM_ROUND_*` flags of the round [anim] is in. */
    fun roundFlag(anim: Anim): Int {
        val word = roundData((anim.nextRoundId - 1) * 2 + position(anim))
        return if (word == NO_ROUND) 0 else word and 0xFF00
    }

    /** `GetAnimRoundTypeAnotherSide`. */
    fun roundTypeOfOtherSide(anim: Anim): Int =
        roundType((anim.nextRoundId - 1) * 2 + (1 xor position(anim)))

    /** `GetEfxHpChangeType` of [anim]'s side for the next blow it takes. */
    fun hpChangeType(anim: Anim): Int = sound.getEfxHpChangeType(anim)

    /**
     * The effects of a blow on the struck fighter [anim]. A blow that drains HP fills the
     * attacker's bar too (`StartBattleAnimResireHitEffects`): the game picks that from the spell
     * animation of Runesword and Nosferatu, the two weapons that drain; here it follows the
     * battle's own hit, which is what gives both sides an HP step.
     */
    fun startHit(anim: Anim, miss: Boolean) {
        val type = if (miss) 1 else 0
        if (prep.isDrainRound(otherSide(anim).nextRoundId - 1)) {
            hits.startBattleAnimResireHitEffects(anim, type)
        } else {
            hits.startBattleAnimHitEffectsDefault(anim, type)
        }
    }

    private fun unitOf(side: Int): BattleUnit =
        if ((side == 0) == prep.leftIsActor) battle.actor else battle.target

    /** `NewEfxHpBarColorChange`, which runs until [endHpBarPulse]. */
    fun startHpBarPulse() {
        val proc = pausable(hpBarPulse.start())
        pulse = proc
        tree3.add(proc)
    }

    /** `EndEfxHPBarColorChange`: the bars keep the colours they have. */
    fun endHpBarPulse() {
        pulse?.let { tree3.remove(it) }
        pulse = null
    }

    /** `NewEfxWeaponIcon`, which runs until [endWeaponFlash]. */
    fun startWeaponFlash() {
        val proc = pausable(weaponFlash.start())
        iconFlash = proc
        tree3.add(proc)
    }

    /** `EndProcEfxWeaponIcon`, to be called when the fight is over. */
    fun endWeaponFlash() {
        iconFlash?.let { tree3.remove(it) }
        iconFlash = null
        weaponFlash.end()
    }

    private fun pausable(proc: () -> Boolean): () -> Boolean = { !hudPaused && proc() }

    /**
     * Holds the HP bar pulse, the weapon icon's flash and the status colours of [fighters] still
     * while a level-up is up, and lets them go on after it.
     */
    fun pauseHud(paused: Boolean, fighters: List<Anim>) {
        hudPaused = paused
        for (fighter in fighters) {
            if (paused) status.disable(fighter) else status.enable(fighter)
        }
    }

    /** Adds a proc of `PROC_TREE_3`, which returns true when it ends. */
    fun addEffect(proc: () -> Boolean) {
        tree3.add(proc)
    }

    /** Adds a proc of `PROC_TREE_4`, which returns true when it ends. */
    fun addFlash(proc: () -> Boolean) {
        tree4.add(proc)
    }

    /** `NewEfxStatusUnit`, which runs until [BattleStatusFlash.end]. */
    fun startStatusFlash(anim: Anim) {
        tree3.add(status.start(anim))
    }

    /**
     * `NewEfxFarAttackWithDistance`: pans the view of a ranged fight away from [anim]'s side,
     * which takes [arg] frames, or the distance's usual time for -1. Nothing in an adjacent one.
     */
    fun startFarAttack(anim: Anim, arg: Int = -1) {
        val proc = EfxFarAttack.newEfxFarAttackWithDistance(farEnv, anim, arg) ?: return
        var step = 0
        tree3.add {
            proc.broken = false
            when (step) {
                0 -> EfxFarAttack.initOffset(farEnv, proc)
                1 -> EfxFarAttack.panHalf1(farEnv, proc)
                else -> EfxFarAttack.panHalf2(farEnv, proc)
            }
            if (proc.broken) step++
            step == PAN_STEPS
        }
    }

    /** `EfxGetCamMovDuration`. */
    private fun panFrames(): Int = when (prep.distanceType) {
        BanimInit.EKR_DISTANCE_FARFAR -> 0x18
        BanimInit.EKR_DISTANCE_FAR -> 0x10
        else -> 0
    }

    /** `NewEfxQuake(kind)`. */
    fun startQuake(kind: Int) {
        val proc = quake.newEfxQuake(kind) ?: return
        tree3.add { quake.quakeLoop(proc) }
    }

    private fun roundData(index: Int): Int =
        if (index < 0 || index >= prep.animRoundData.size) NO_ROUND else prep.animRoundData[index]

    private fun position(anim: Anim): Int = if (anim.state2 and POS_RIGHT == 0) 0 else 1

    private fun otherSide(anim: Anim): Anim = init.anims[(1 xor position(anim)) * 2] ?: anim

    private fun playAt(songId: Int, x: Int) {
        sound.efxPlaySe(songId, 0x100)
        sound.m4aPlayWithPostionCtrl(songId, x, 1)
    }

    /** `EfxHpBar_MoveCameraOnEnd` and `EfxHpBar_WaitCameraMove`, the tail of three procs. */
    private fun cameraSteps(anim: Anim): () -> Boolean {
        val proc = EfxHpBar.ProcEfxHpBar()
        proc.animThis = anim
        proc.scrCur = 3
        return { !hpBar.step(proc) }
    }

    /** `NewEfxAvoid`. */
    private fun startAvoid(anim: Anim) {
        val proc = EkrMissRound.newEfxAvoid(anim, AvoidEnv()) ?: return
        val tail = cameraSteps(anim)
        var done = false
        tree3.add {
            if (done) {
                tail()
            } else {
                done = EkrMissRound.efxAvoidMain(proc)
                false
            }
        }
    }

    /**
     * `NewEfxNoDamage` and `NewEfxNoDamageYure` on the struck fighter [anim]. After a draining
     * blow ([drain]) the attacker's HP step is passed too.
     */
    private fun startNoDamage(anim: Anim, drain: Boolean) {
        if (roundFlag(anim) and GREAT_SHIELD != 0) return
        val side = position(anim)
        val attacker = unitOf(1 xor side)
        if (items.getItemIndex(attacker.weaponBefore) == ITEM_MONSTER_STONE) return
        hpBar.hpBarCount++
        val tail = cameraSteps(anim)
        var timer = 0
        tree3.add {
            if (timer < NO_DAMAGE_FRAMES) {
                if (++timer == NO_DAMAGE_FRAMES) {
                    hpBar.hpLutOff[side]++
                    if (drain) hpBar.hpLutOff[1 xor side]++
                }
                false
            } else {
                tail()
            }
        }
        pictures.startDamageLetters(anim, 0)
        var step = 0
        tree3.add {
            val offset = rom.u16(NO_DAMAGE_SHAKE + step * 2).toShort().toInt()
            val shake = if (offset == -1) 0 else if (side == 1) -offset else offset
            for (i in side * 2..side * 2 + 1) {
                init.anims[i]?.xPosition = init.xPosReal[side] - init.bgPosition + shake
            }
            step++
            offset == -1
        }
    }

    private fun quakeVector(address: Int): ShortArray {
        var length = 0
        while (rom.u16(address + length * 2) != 0x7FFF) length += 2
        return ShortArray(length + 2) { rom.u16(address + it * 2).toShort() }
    }

    /** What a blow asks for. */
    private inner class HitEnv : EfxHitEffects.Env {
        override fun animPosition(anim: Anim): Int = position(anim)

        override fun anotherSide(anim: Anim): Anim = otherSide(anim)

        override fun unitEfxDebuff(anim: Anim): Int = status.debuff(anim)

        override fun setUnitEfxDebuff(anim: Anim, debuff: Int) = status.setDebuff(anim, debuff)

        override fun animAt(index: Int): Anim = checkNotNull(init.anims[index])

        override fun roundFlag(anim: Anim): Int = this@BattleFighterEffects.roundFlag(anim)

        override fun isRoundCrit(anim: Anim): Boolean =
            EfxCriticalAndRoundChecks.checkRoundCrit(anim)

        override fun hpLutOff(side: Int): Int = hpBar.hpLutOff[side]

        override fun efxHp(index: Int): Int = prep.efxHp(index)

        override val distanceType: Int get() = prep.distanceType

        override fun startHpBar(anim: Anim) {
            val proc = hpBar.newEfxHpBar(anim) ?: return
            tree3.add { !hpBar.step(proc) }
        }

        override fun startHitQuake(animTarget: Anim, animAttacker: Anim, kind: Int) {
            val proc = quake.newEfxHitQuake(animTarget, animAttacker, kind) ?: return
            tree3.add { quake.hitQuakeLoop(proc) }
        }

        override fun startFlashHpBar(anim: Anim, duration1: Int, duration2: Int) {
            // Without a delay the proc goes straight to the flash.
            val proc = flash.newEfxFlashHpBar(anim, duration1, duration2)
            var flashed = false
            tree4.add {
                if (flashed) {
                    flash.flashHpBarRestorePal(proc)
                } else {
                    flashed = flash.flashHpBarMain1(proc)
                    false
                }
            }
        }

        override fun startFlashUnit(anim: Anim, duration1: Int, duration2: Int, colorKind: Int) {
            val proc = flash.newEfxFlashUnit(anim, duration1, duration2, colorKind)
            var flashed = false
            tree4.add {
                if (flashed) {
                    flash.flashUnitRestorePal(proc)
                } else {
                    flashed = flash.flashUnitMain(proc)
                    false
                }
            }
        }

        override fun startAvoid(anim: Anim) = this@BattleFighterEffects.startAvoid(anim)

        override fun startNoDamage(anim: Anim) =
            this@BattleFighterEffects.startNoDamage(anim, drain = false)

        override fun startNoDamageDrain(anim: Anim) =
            this@BattleFighterEffects.startNoDamage(anim, drain = true)

        override fun startHpBarResire(anim: Anim) {
            val proc = hpBar.newEfxHpBarResire(anim) ?: return
            tree3.add { !hpBar.stepResire(proc) }
        }

        override fun clearBg1Position() = pictures.clearBg1Position()

        override fun startFlashBgWhite(anim: Anim, duration: Int) = pictures.startFlash()

        override fun startNormalEffectBg(anim: Anim) = pictures.startImpact(anim)

        override fun startDamageMojiObj(anim: Anim, hitted: Int) =
            pictures.startLetterAnim(anim, hitted)

        override fun loadNoDamageMissGfx() = pictures.loadLetters()

        override fun initNormalEffectBgGfx() {
            hpBar.bgSemaphore++
            pictures.loadImpact()
        }

        override fun writeBgMap(anim: Anim, frameIndex: Int) =
            pictures.writeImpactMap(anim, frameIndex)

        override fun clearBg1() {
            hpBar.bgSemaphore--
            pictures.clearBg1()
        }

        override fun setDefaultColorEffects() = pictures.setDefaultColorEffects()

        /** `EfxAdvanceFrameLut` over `(value, duration)` pairs ending in -1. */
        override fun advanceFrameLut(proc: EfxHitEffects.ProcEfxBg): Int {
            if (proc.timer > 0) {
                proc.timer--
                return LUT_WAIT
            }
            val value = proc.frameConfig[proc.frame * 2].toInt()
            if (value == -1) return -1
            proc.timer = proc.frameConfig[proc.frame * 2 + 1] - 1
            proc.frame++
            return value
        }
    }

    private inner class HpBarEnv : EfxHpBar.Env {
        override fun roundFlag(anim: Anim): Int = this@BattleFighterEffects.roundFlag(anim)

        override fun ekrPid(side: Int): Int = prep.pids[side]

        override fun newEfxDead(animFront: Anim, animBack: Anim) {
            val proc = death.newEfxDead(animFront, animBack)
            var waiting = true
            tree3.add {
                if (waiting) {
                    waiting = !death.deadWaitAndStartPika(proc)
                    false
                } else {
                    death.deadMain(proc)
                }
            }
        }

        override fun setBanimValid(side: Int, valid: Boolean) {
            this@BattleFighterEffects.valid[side] = valid
        }

        override fun nextRoundIsRound2(proc: EfxHpBar.ProcEfxHpBar): Boolean {
            val other = otherSide(checkNotNull(proc.animThis))
            val next = roundType(other.nextRoundId * 2 + position(other))
            return EfxCriticalAndRoundChecks.checkRound2(next)
        }

        override fun distanceType(): Int = prep.distanceType

        override fun playDrainSe(xPosition: Int) = playAt(SONG_75, xPosition)

        override fun newEfxFarAttackWithDistance(anim: Anim, distance: Int) =
            startFarAttack(anim, distance)

        override fun onCameraSync(proc: EfxHpBar.ProcEfxHpBar) {
            hw.enableBgSyncByMask(1 shl 2)
        }
    }

    private inner class AvoidEnv : EkrMissRound.AvoidEnv {
        override var hpBarCount: Int
            get() = hpBar.hpBarCount
            set(value) {
                hpBar.hpBarCount = value
            }
        override val gAnims: Array<Anim?> get() = init.anims

        override fun startDamageMojiEffect(anim: Anim?, hitted: Int) {
            anim?.let { pictures.startDamageLetters(it, hitted) }
        }

        override fun playSeAt(songId: Int, volume: Int, x: Int) = playAt(songId, x)
    }

    private inner class DeathHooks : EfxDeath.Hooks {
        override fun addHpBarCount(delta: Int) {
            hpBar.hpBarCount += delta
        }

        override fun setDeadExist(value: Int) = Unit

        override fun disableEfxStatusUnits(anim: Anim) = status.disable(anim)

        override fun isBackgroundAndSpellIdle(): Boolean = hpBar.bgSemaphore == 0

        override fun animSort() = pool.sort()

        override fun setBlendConfig(effect: Int, coeffA: Int, coeffB: Int, coeffY: Int) {
            hw.lcd.setBlendConfig(effect, coeffA, coeffB, coeffY)
        }

        override fun setBlendTargetA(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int) {
            hw.lcd.setBlendTargetA(bg0, bg1, bg2, bg3, obj)
        }

        override fun setBlendTargetB(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int) {
            hw.lcd.setBlendTargetB(bg0, bg1, bg2, bg3, obj)
        }

        override fun setTarget2BackdropOn(enabled: Boolean) {
            hw.lcd.setBlendBackdropB(if (enabled) 1 else 0)
        }

        override fun setDefaultColorEffects() {
            hw.lcd.setBlendConfig(0, 0, 0, 0)
            hw.lcd.setBlendTargetA(0, 0, 0, 0, 0)
            hw.lcd.setBlendTargetB(0, 0, 0, 0, 0)
            hw.lcd.setBlendBackdropA(0)
            hw.lcd.setBlendBackdropB(0)
        }

        override fun playDeadSfx(xPosition: Int) = playAt(SONG_D6, xPosition)

        override fun onStartDeadPika(anim1: Anim, anim2: Anim) {
            val proc = death.newEfxDeadPika(anim1, anim2)
            tree3.add { death.deadPikaMain(proc) }
        }

        override fun onStartDeadAlpha(anim1: Anim, anim2: Anim) {
            val proc = death.newEfxDeadAlpha(anim1, anim2)
            tree3.add { death.deadAlphaMain(proc) }
        }
    }

    private inner class FlashEnv : EfxFlashUnit.Env {
        override fun animPosition(anim: Anim): Int = position(anim)

        override fun copyFlashUnitPalette(pos: Int) {
            copyPalette(PAL_UNIT_FLASHING, 0x100 + (0x7 + pos * 2) * 16)
        }

        override fun restoreUnitPalette(pos: Int) {
            val destination = 0x100 + (0x7 + pos * 2) * 16
            for (i in 0 until 16) hw.palette[destination + i] = paletteBackup[pos][i]
        }

        override fun enablePaletteSync() = hw.enablePaletteSync()

        override fun gaugeHp(pos: Int): Int = this@BattleFighterEffects.gaugeHp[pos]

        override fun factionPal(pos: Int): Int = prep.factionPal[pos]

        override fun copyFlashHpBarPalette(pos: Int, purple: Boolean) {
            val source = if (purple) PAL_HP_BAR_PURPLE else PAL_HP_BAR_GREEN
            copyPalette(source, 0x100 + (0xB + pos) * 16)
        }

        override fun restoreHpBarPalette(pos: Int, purple: Boolean, factionPal: Int) {
            val source = if (purple) PAL_HP_BAR_PURPLE else PAL_HP_BAR + factionPal * 0x20
            copyPalette(source, 0x100 + (0xB + pos) * 16)
        }

        private fun copyPalette(source: Int, destination: Int) {
            for (i in 0 until 16) hw.palette[destination + i] = rom.u16(source + i * 2).toShort()
        }
    }

    private inner class QuakeEnv : EfxQuake.Env {
        override val farAttackExist: Int get() = if (farAttackExists) 1 else 0
        override val distanceType: Int get() = prep.distanceType
        override val bgPosition: Int get() = init.bgPosition
        override val bg0QuakeX: Int get() = 0
        override val bg0QuakeY: Int get() = 0

        override fun xPosReal(side: Int): Int = init.xPosReal[side]

        override fun yPosReal(side: Int): Int = init.yPosReal[side]

        override fun setBg2QuakeVec(x: Int, y: Int) = Unit

        override fun setBgPosition(bg: Int, x: Int, y: Int) = hw.lcd.setBgPosition(bg, x, y)

        override fun setFrontAnimPosition(side: Int, x: Int, y: Int) {
            for (i in side * 2..side * 2 + 1) {
                val anim = init.anims[i] ?: continue
                anim.xPosition = x.toShort().toInt()
                anim.yPosition = y.toShort().toInt()
            }
        }

        override fun setGaugeOffset(x: Int, y: Int) {
            gaugeX = x
            gaugeY = y
        }

        /** The original keeps these and only redraws the boxes, which BG0 already moves. */
        override fun setDispUpPosition(x: Int, y: Int) = Unit

        override fun quakeVec(kind: Int): ShortArray =
            quakeVector(QUAKE_VECTORS[if (kind in 0..6) kind else 0])

        override fun hitQuakeVec(kind: Int): ShortArray =
            quakeVector(HIT_QUAKE_VECTORS[if (kind in 0..5) kind else 0])

        override fun frontAnim(side: Int): Anim? = init.anims[side * 2]

        override fun animPosition(anim: Anim): Int = position(anim)

        override fun liftTerrain(side: Int): Anim? {
            platforms.lift(side, init.bgPosition)
            val script = if (side == 0) TERRAIN_SCRIPT_LEFT else TERRAIN_SCRIPT_RIGHT
            val sprite = pool.create(script, TERRAIN_PRIORITY) ?: return null
            sprite.oam2Base = TERRAIN_OAM2
            sprite.pSpriteData = 0
            moveTerrain(sprite, side, 0, 0)
            return sprite
        }

        override fun clearTerrainRows(side: Int) = platforms.clearRows(side)

        override fun moveTerrain(sprite: Anim, side: Int, x: Int, y: Int) {
            val column = if (side == 0) TERRAIN_X_LEFT else TERRAIN_X_RIGHT
            sprite.xPosition = column + x - (init.bgPosition - init.xPosBase[side])
            sprite.yPosition = TERRAIN_Y - y
        }

        override fun scrollTerrain() = platforms.scroll(init.bgPosition)

        override fun restoreTerrain(sprite: Anim) {
            pool.delete(sprite)
            platforms.put(init.initPosReal)
        }
    }

    /** What the view's pan moves. */
    private inner class FarEnv : EfxFarAttack.Env {
        override fun distanceType(): Int = prep.distanceType
        override fun animPosition(anim: Anim): Int = position(anim)
        override fun anim(index: Int): Anim? = init.anims[index]
        override fun ekrXPosReal(side: Int): Int = init.xPosReal[side]

        override fun setBgPosition(value: Int) {
            init.bgPosition = value
        }

        override fun setFarAttackExist(value: Boolean) {
            farAttackExists = value
        }

        override fun setInitPosReal(value: Int) {
            init.initPosReal = value
        }

        /** Only a dragon's body is on BG3. */
        override fun copyDragonTm(x: Int) = Unit

        override fun updateBgPositions(x: Int) = platforms.scroll(x)
    }

    private inner class ProjectileHost : BattleProjectiles.Host {
        override fun panFrom(anim: Anim) = startFarAttack(anim)

        override fun land(attacker: Anim, miss: Boolean) {
            val struck = otherSide(attacker)
            struck.state3 = struck.state3 or TAKE_BACK or HIT_APPLIED
            hits.startBattleAnimHitEffectsDefault(struck, if (miss) 1 else 0)
            if (sound.getEfxHpChangeType(struck) != HP_NOT_CHANGED) {
                if (EfxCriticalAndRoundChecks.checkRoundCrit(attacker)) {
                    pictures.startCritical(struck)
                } else if (miss) {
                    return
                } else {
                    pictures.startNormalEffect(attacker)
                }
            }
            if (!miss) sound.efxPlayHittedSfx(struck)
        }

        override fun playSound(songId: Int, x: Int) = playAt(songId, x)

        override fun soundLocation(anim: Anim): Int =
            this@BattleFighterEffects.soundLocation(anim)

        override fun startEffect(effect: () -> Boolean) {
            tree3.add(effect)
        }

        override val panFrames: Int get() = this@BattleFighterEffects.panFrames()

        override val isAdjacent: Boolean
            get() = prep.distanceType == BanimInit.EKR_DISTANCE_CLOSE
    }

    private inner class SoundEnv(private val music: SoundWrapper) : EfxSound.Env {
        private val spatial = SpacialSe(music)

        override val isBmFlag5Set: Boolean get() = false
        override val isArenaBattle: Boolean get() = false
        override val isLinkArenaBattle: Boolean get() = false
        override val isHensei: Boolean get() = false
        override val distanceType: Int get() = prep.distanceType
        override val initialHitSide: Int get() = prep.initialHitSide
        override val leftCharId: Int get() = prep.pids[0]
        override val isLeftBlue: Boolean get() = prep.factionPal[0] == 0
        override val rightWeaponBefore: Int get() = unitOf(1).weaponBefore
        override val actorWeaponBefore: Int get() = battle.actor.weaponBefore
        override val targetWeaponBefore: Int get() = battle.target.weaponBefore

        override fun banimFactionPal(side: Int): Int = prep.factionPal[side]
        override fun isBanimValid(side: Int): Boolean = valid[side]
        override fun banimTerrain(side: Int): Int = prep.terrain[side]
        override fun banimCon(side: Int): Int = prep.con[side]
        override fun banimIdx(side: Int): Int = prep.idx[side]
        override fun animPosition(anim: Anim): Int = position(anim)
        override fun anotherSide(anim: Anim): Anim = otherSide(anim)
        override fun aisLayerId(anim: Anim): Int = if (anim.state2 and FRONT_FRAME == 0) 0 else 1
        override fun roundFlag(anim: Anim): Int = this@BattleFighterEffects.roundFlag(anim)
        override fun isRoundCrit(anim: Anim): Boolean =
            EfxCriticalAndRoundChecks.checkRoundCrit(anim)
        override fun hpLutOff(side: Int): Int = hpBar.hpLutOff[side]
        override fun efxHp(index: Int): Int = prep.efxHp(index)

        override fun lookupBanimSong(tableIndex: Int, soundType: Int, offset: Int): Int =
            EfxSound.lookupBanimSong(rom, tableIndex, soundType, offset)

        override fun setBgmVolume(volume: Int) = music.setBgmVolume(volume)

        override fun playSoundEffect(songId: Int) = music.playSoundEffect(songId)

        override fun setSeVolume(volume: Int) = music.setSeVolume(volume)

        override fun overrideBgm(songId: Int) = music.overrideBgm(songId)

        override fun restoreBgm() = music.restoreBgm()

        override fun makeBgmOverridePersist() = music.makeBgmOverridePersist()

        override fun animSoundLocation(anim: Anim): Int = soundLocation(anim)

        override fun setSongPan(songId: Int, pan: Int) = music.panSong(songId, pan)

        override fun screenToPan(x: Int): Int = spatial.screen2Pan(x)

        override fun startSoundSeProc(songId: Int, volume: Int) {
            val proc = EfxSound.ProcSoundSe(songId, volume)
            tree3.add { sound.loop6CEfxSoundSe(proc) }
        }

        override fun setDefaultMaxNumChannels() = music.setDefaultMaxNumChannels()
    }

    private companion object {
        /** `sub_80534E4`, `sub_8053514` and `sub_8053584`. */
        const val PAN_STEPS = 3
        const val TAKE_BACK = 1 shl 0
        const val HIT_APPLIED = 1 shl 3
        const val HP_NOT_CHANGED = 2

        /** `AnimScr_EkrMainMini_R_Far` for the left side and `L_Far` for the right one. */
        const val TERRAIN_SCRIPT_LEFT = 0x085C7338
        const val TERRAIN_SCRIPT_RIGHT = 0x085C72AC
        const val TERRAIN_PRIORITY = 5
        const val TERRAIN_OAM2 = (3 shl 12) or (3 shl 10) or 0xC0
        const val TERRAIN_X_LEFT = 64
        const val TERRAIN_X_RIGHT = 176
        const val TERRAIN_Y = 104

        const val NO_ROUND = 0xFFFF
        const val FRONT_FRAME = 1 shl 8
        const val POS_RIGHT = 1 shl 9
        const val GREAT_SHIELD = 0x0400
        const val ITEM_MONSTER_STONE = 0xB5
        const val NO_DAMAGE_FRAMES = 8
        const val NO_DAMAGE_SHAKE = 0x080DA438
        const val SONG_D6 = 0xD6
        const val SONG_75 = 0x75
        const val LUT_WAIT = -7

        const val PAL_HP_BAR = 0x08802B04
        const val PAL_HP_BAR_GREEN = 0x08802B84
        const val PAL_HP_BAR_PURPLE = 0x08802C84
        const val PAL_UNIT_FLASHING = 0x08802D24

        /** The offset lists of `NewEfxQuake`'s kinds. */
        val QUAKE_VECTORS = intArrayOf(
            0x080DA4BA, 0x080DA4DC, 0x080DA526, 0x080DA570, 0x080DA5BA, 0x080DA604, 0x080DA66E,
        )

        /** The offset lists of `NewEfxHitQuake`'s kinds. */
        val HIT_QUAKE_VECTORS = intArrayOf(
            0x080DA4BA, 0x080DA4DC, 0x080DA526, 0x080DA570, 0x080DA9F8, 0x080DAA8E,
        )
    }
}
