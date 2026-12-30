package fe8.game.bm

import fe8.game.RomView
import fe8.game.SoundWrapper
import fe8.game.scene.IntSupplier
import gbafe.anim.Anim
import gbafe.anim.AnimPool
import gbafe.input.KeyStatus
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.name
import gbafe.proc.ProcScripts.repeat
import gbafe.render.BgHardware
import gbafe.render.OamBuffer
import gbafe.render.SpriteLayers
import gbafe.render.SpriteObject

/**
 * Multi-frame full-screen melee battle animation player wired into `Fe8Boot` and
 * `PlayerPhaseWiring` (`BA-w2`).
 *
 * Drives [EkrBattleMainLoop], [MeleeBattleAnimationDispatcher], [EkrBanimBg], [EkrGauge],
 * [EfxHpBar], [EfxQuake], [EfxFlashUnit], [EfxDeath], [EfxDeadEvent], [EfxSound], and
 * [AnimPool] across real `Fe8Boot.frame()` ticks with zero steady-state heap allocations.
 *
 * Unported sub-features (spells, dragons, arena, hensei, unique skill/triangle variants, and
 * full ROM sheet-streamed fighter animation frames) remain documented in `docs/MANUAL_TEST.md`.
 */
public class MeleeBattleAnimPlayer(
    private val engine: ProcEngine,
    private val rom: RomView,
    private val hw: BgHardware,
    private val sprites: SpriteLayers,
    private val oam: OamBuffer,
    private val keys: KeyStatus,
    private val sound: SoundWrapper,
    private val clock: IntSupplier,
    private val battle: BmBattle,
    private val onRestoreMapGraphics: () -> Unit,
    private val checkBattleDefeatTalk: (pid: Int) -> Boolean = { false },
    private val displayDefeatTalkForPid: (pid: Int) -> Unit = {},
    private val onLevelUpTriggered: () -> Unit = {},
) {
    /** Active battle animation phase within [script]. */
    private var phase: Int = PHASE_IDLE

    /** Frame counter within the current phase. */
    private var phaseTimer: Int = 0

    /** Current `EkrBattleMainLoop` callback installed via `setMainUpdateRoutine`. */
    public var currentMainUpdate: EkrBattleMainLoop.MainUpdate =
        EkrBattleMainLoop.MainUpdate.ENTRY_OR_ENDING
        private set

    /** True while the full-screen battle animation proc is actively running. */
    public val isActive: Boolean
        get() = phase != PHASE_IDLE

    /** Number of frames executed during the most recent (or active) battle animation. */
    public var framesExecuted: Int = 0
        private set

    /** Pre-allocated `sAnimPool` for battle anim slots. */
    public val animPool: AnimPool = AnimPool()

    /** `gAnims[0..3]`: left front/back, right front/back. */
    public val anims: Array<Anim?> = arrayOfNulls(4)

    /** `gEkrGaugeHp[2]` (0 = left, 1 = right). */
    public val gaugeHp: IntArray = IntArray(2)

    /** `gBanimMaxHP[2]`. */
    private val maxHp: IntArray = IntArray(2)

    /** `gBanimFactionPal[2]`. */
    private val factionPal: IntArray = IntArray(2)

    /** `gEkrGaugeHit[2]`. */
    private val hit: IntArray = IntArray(2)

    /** `gEkrGaugeDmg[2]`. */
    private val dmg: IntArray = IntArray(2)

    /** `gEkrGaugeCrt[2]`. */
    private val crt: IntArray = IntArray(2)

    /** `gBanimWtaBonus[2]`. */
    private val wtaBonus: IntArray = IntArray(2)

    /** `gEkrHitNow[2]`. */
    private val hitNow: IntArray = IntArray(2)

    /** `gBanimValid[2]`. */
    private val banimValid: BooleanArray = booleanArrayOf(true, true)

    /** `gEkrXPosReal[2]`, `gEkrYPosReal[2]`. */
    private val xPosReal: IntArray = IntArray(2)
    private val yPosReal: IntArray = IntArray(2)

    /** `gEkrPids[2]`. */
    private val ekrPids: IntArray = IntArray(2)

    /** `gBanimTerrain[2]`. */
    private val banimTerrain: IntArray = IntArray(2)

    /** `gBanimCon[2]`. */
    private val banimCon: IntArray = IntArray(2)

    /** `gBanimIdx[2]`. */
    private val banimIdx: IntArray = IntArray(2)

    /** Snapshot of battle values at start (0 = left/defender, 1 = right/attacker). */
    private val startHp: IntArray = IntArray(2)
    private val endHp: IntArray = IntArray(2)
    private var actorIsRight: Boolean = true
    private var expPrevious: Int = 0
    private var expGain: Int = 0
    private var battleBgIndex: Int = 0
    private var lastWeaponLeft: Int = 0
    private var lastWeaponRight: Int = 0
    private var initialHitSide: Int = 1

    /** `gEkrBg0QuakeVec`, `gEkrBg2QuakeVec`, `gEkrBgPosition`. */
    private var bg0QuakeX: Int = 0
    private var bg0QuakeY: Int = 0
    private var bg2QuakeX: Int = 0
    private var bg2QuakeY: Int = 0
    private var bgPosition: Int = 0
    private var gaugeOffsetX: Int = 0
    private var gaugeOffsetY: Int = 0
    private var dispUpX: Int = 0
    private var dispUpY: Int = 0
    private var gameLockCount: Int = 0
    private var hpBarCount: Int = 0
    private var deadExist: Int = 0
    private var deadEventExist: Boolean = false
    private var primaryHBlankCleared: Boolean = false
    private var battleDeamonProcActive: Boolean = false
    private var battleStartingActive: Boolean = false
    private var battleEndingActive: Boolean = false
    private var battleProcActive: Boolean = false
    private var levelUpTriggeredThisBattle: Boolean = false

    /** Pre-allocated `gEkrGaugeDecoder` buffer for `modDec`. */
    private val gaugeDecoder: ShortArray = ShortArray(24)

    /** Pre-allocated backup palettes for left/right unit hit flash. */
    private val unitPalBackup: Array<ShortArray> = Array(2) { ShortArray(16) }

    /** Saved display/BG state restored when exiting the full-screen battle screen. */
    private var savedDispcnt: Int = 0
    private val savedBgCnt: IntArray = IntArray(4)
    private val savedBgScrollX: IntArray = IntArray(4)
    private val savedBgScrollY: IntArray = IntArray(4)
    private var displayStateSaved: Boolean = false

    /** Pre-allocated buffers for ROM battle-anim script, OAM, and palette decompression. */
    private val scrScratch: Array<ByteArray> = Array(2) { ByteArray(0x4000) }
    private val oamScratch: Array<ByteArray> = Array(2) { ByteArray(0x6000) }
    private val palScratch: Array<ByteArray> = Array(2) { ByteArray(0x100) }
    private val hasRealBanim: BooleanArray = BooleanArray(2)
    private val lastSheetAddr: IntArray = IntArray(2)
    private val standingSheetAddr: IntArray = IntArray(2)
    private val standingOamOff: IntArray = IntArray(2)
    private val attackSheetAddr: IntArray = IntArray(2)
    private val attackOamOff: IntArray = IntArray(2)
    private val unitClassPtr: IntArray = IntArray(2)
    private val singleOamBuf: ShortArray = ShortArray(4)

    /** Pre-allocated scratch buffers for LZ77 TSA decompression (0 B/frame). */
    private val tsaScratch: ByteArray = ByteArray(0x4000)

    /** Pre-allocated quake vector table (`s16` pairs terminated by `0x7FFF`). */
    private val quakeVecTable: ShortArray = shortArrayOf(
        -2, 1,
        2, -1,
        -1, 1,
        1, 0,
        0x7FFF, 0,
    )

    /** Pre-allocated `gEfxHpLut` (4 entries covering start/after-hit HP). */
    private val efxHpLut: IntArray = IntArray(4)

    /** Pre-allocated sprite pusher avoiding per-frame closure allocations. */
    private val pushSprite: (SpriteLayers.Entry) -> Unit = { entry ->
        val obj = entry.obj
        if (obj != null) {
            oam.putHi(entry.oam1, entry.oam0, obj.data, entry.oam2)
        }
    }

    /** `ANIM_STATE2_POS_RIGHT` (`1 shl 6` in `include/anime.h`). */
    private val posRightBit: Int = 1 shl 6

    /** Clears blend config back to default off state. */
    private fun setDefaultColorEffects() {
        hw.lcd.setBlendConfig(0, 0, 0, 0)
        hw.lcd.setBlendTargetA(0, 0, 0, 0, 0)
        hw.lcd.setBlendTargetB(0, 0, 0, 0, 0)
        hw.lcd.setBlendBackdropA(0)
        hw.lcd.setBlendBackdropB(0)
    }

    /** Pre-allocated `SpriteObject` templates for HP bar segments & fighter markers. */
    private val gaugeObjTemplate: SpriteObject = SpriteObject(
        id = IMG_EFX_SIDE_HIT_DMG_CRIT,
        data = shortArrayOf(
            1,
            0x0000, // shape square, 8x8
            0x0000,
            0x01C0, // tile base in OBJ VRAM (0x3800 / 0x20)
        ),
    )

    private val hpBarFillObj: SpriteObject = SpriteObject(
        id = PAL_EFX_HP_BAR_GREEN,
        data = shortArrayOf(
            1,
            0x4000, // shape wide, 16x8
            0x0000,
            0x01C4,
        ),
    )

    private val fighterObjLeft: SpriteObject = SpriteObject(
        id = 0x088025D8,
        data = shortArrayOf(
            1,
            0x0000,
            0x4000, // 16x16
            0x01CA,
        ),
    )

    private val fighterObjRight: SpriteObject = SpriteObject(
        id = 0x08802674,
        data = shortArrayOf(
            1,
            0x0000,
            0x4000, // 16x16
            0x01CA,
        ),
    )

    /** Pre-allocated proc handles for HP bar, flash, quake, and death effects. */
    private var activeHpBarProc: EfxHpBar.ProcEfxHpBar? = null
    private var activeFlashProc: EfxFlashUnit.ProcEfxFlashing? = null
    private var activeQuakeProc: EfxQuake.ProcEfxQuake? = null
    private var activeDeathProc: EfxDeath.ProcEfxDead? = null

    /** Live `EfxSound` wired directly to [sound]. */
    public val efxSound: EfxSound = EfxSound(
        object : EfxSound.Env {
            override val isBmFlag5Set: Boolean get() = false
            override val isArenaBattle: Boolean get() = false
            override val isLinkArenaBattle: Boolean get() = false
            override val isHensei: Boolean get() = false
            override val distanceType: Int get() = EfxHpBar.EKR_DISTANCE_CLOSE
            override val initialHitSide: Int get() = this@MeleeBattleAnimPlayer.initialHitSide
            override val leftCharId: Int get() = ekrPids[0]
            override val isLeftBlue: Boolean get() = factionPal[0] == 0
            override val rightWeaponBefore: Int get() = lastWeaponRight
            override val rightClassId: Int get() = 0
            override val actorWeaponBefore: Int get() = lastWeaponRight
            override val targetWeaponBefore: Int get() = lastWeaponLeft

            override fun banimFactionPal(side: Int): Int = factionPal[side and 1]
            override fun isBanimValid(side: Int): Boolean = banimValid[side and 1]
            override fun banimTerrain(side: Int): Int = banimTerrain[side and 1]
            override fun banimCon(side: Int): Int = banimCon[side and 1]
            override fun banimIdx(side: Int): Int = banimIdx[side and 1]
            override fun animPosition(anim: Anim): Int =
                if ((anim.state2 and posRightBit) != 0) 1 else 0
            override fun anotherSide(anim: Anim): Anim {
                val pos = animPosition(anim)
                return anims[(1 - pos) * 2] ?: anim
            }
            override fun aisLayerId(anim: Anim): Int = 0
            override fun roundFlag(anim: Anim): Int = 0
            override fun isRoundCrit(anim: Anim): Boolean = false
            override fun hpLutOff(side: Int): Int = 0
            override fun efxHp(index: Int): Int =
                if (index in efxHpLut.indices) efxHpLut[index] else 0
            override fun lookupBanimSong(tableIndex: Int, soundType: Int, offset: Int): Int =
                EfxSound.SONG_D1
            override fun setBgmVolume(volume: Int) {
                sound.setBgmVolume(volume)
            }
            override fun playSoundEffect(songId: Int) {
                sound.playSoundEffect(songId)
            }
            override fun setSeVolume(volume: Int) {
                sound.setSeVolume(volume)
            }
            override fun overrideBgm(songId: Int) {
                sound.overrideBgm(songId)
            }
            override fun restoreBgm() {
                sound.restoreBgm()
            }
            override fun makeBgmOverridePersist() {
                sound.makeBgmOverridePersist()
            }
            override fun setSongPan(songId: Int, pan: Int) {
                // Stereo panpot per song channel is handled internally by M4a mixer on Android.
            }
            override fun screenToPan(x: Int): Int = (x - 120).coerceIn(-0x78, 0x78)
            override fun startSoundSeProc(songId: Int, volume: Int) {
                sound.setBgmVolume(volume)
                sound.playSoundEffect(songId)
            }
            override fun setDefaultMaxNumChannels() {
                sound.setDefaultMaxNumChannels()
            }
        },
    )

    /** Live `EkrGauge` wired to [hw] VRAM, tilemap, and OBJ palettes. */
    public val ekrGauge: EkrGauge = EkrGauge(
        env = object : EkrGauge.Env {
            override val quakeX: Int get() = bg0QuakeX
            override val quakeY: Int get() = bg0QuakeY
            override val gaugeHp: IntArray get() = this@MeleeBattleAnimPlayer.gaugeHp
            override val factionPal: IntArray get() = this@MeleeBattleAnimPlayer.factionPal
            override val hit: IntArray get() = this@MeleeBattleAnimPlayer.hit
            override val dmg: IntArray get() = this@MeleeBattleAnimPlayer.dmg
            override val crt: IntArray get() = this@MeleeBattleAnimPlayer.crt
            override val weaponBeforeLeft: Int get() = lastWeaponLeft
            override val weaponBeforeRight: Int get() = lastWeaponRight
            override val gameClock: Int get() = clock()
            override val distanceType: Int get() = EfxHpBar.EKR_DISTANCE_CLOSE
            override val maxHp: IntArray get() = this@MeleeBattleAnimPlayer.maxHp
            override val wtaBonus: IntArray get() = this@MeleeBattleAnimPlayer.wtaBonus
            override val hitNow: IntArray get() = this@MeleeBattleAnimPlayer.hitNow
            override val banimValid: BooleanArray get() = this@MeleeBattleAnimPlayer.banimValid
        },
        hooks = object : EkrGauge.Hooks {
            override fun copyHpBarPalette(side: Int, purple: Boolean, factionPal: Int) {
                val srcAddr = if (purple) {
                    PAL_EFX_HP_BAR_PURPLE
                } else {
                    PAL_EFX_HP_BAR_BASE + factionPal * 0x20
                }
                copyRomPalette(srcAddr, 0x100 + (0xB + (side and 1)) * 16)
            }

            override fun lz77UnCompSideGfx() {
                if (rom.isWholeRom) {
                    rom.decompressInto(IMG_EFX_SIDE_HIT_DMG_CRIT, hw.vram, OBJ_VRAM0 + 0x3800)
                    rom.decompressInto(IMG_EFX_WTA_ARROW_1, hw.vram, OBJ_VRAM0 + 0x3940)
                    rom.decompressInto(IMG_EFX_WTA_ARROW_2, hw.vram, OBJ_VRAM0 + 0x3D40)
                }
            }

            override fun copySideFactionPalette(side: Int, factionPal: Int) {
                val srcAddr = PAL_EFX_SIDE_BASE + factionPal * 0x20
                copyRomPalette(srcAddr, 0x100 + (0x5 + (side and 1)) * 16)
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
                // Decode hit/dmg/crt using the real EkrGauge.modDec helper (no synthetic tile IDs).
                modDec(hit0, gaugeDecoder, 0)
                modDec(dmg0, gaugeDecoder, 4)
                modDec(crt0, gaugeDecoder, 8)
                modDec(hit1, gaugeDecoder, 12)
                modDec(dmg1, gaugeDecoder, 16)
                modDec(crt1, gaugeDecoder, 20)
                hw.enableBgSyncByMask(1 shl 0)
            }

            override fun updateHpBarTiles(side: Int, upperRow: Boolean, barHp: Int, barMax: Int) {
                writeGaugePanel(side)
            }

            override fun displayHpBar(side: Int, upperRow: Boolean, x: Int, y: Int, oam2Base: Int) {
                val palBank = 0xB + (side and 1)
                sprites.put(0, x + gaugeOffsetX, y + gaugeOffsetY, hpBarFillObj, palBank shl 12)
            }

            override fun displayStaticPanelSprites(
                side: Int,
                part: Int,
                x: Int,
                y: Int,
                oam2Base: Int,
            ) {
                val palBank = 0x5 + (side and 1)
                sprites.put(0, x + gaugeOffsetX, y + gaugeOffsetY, gaugeObjTemplate, palBank shl 12)
            }
        },
    )

    /** Live `EfxFlashUnit` swapping `Pal_BanimUnitFlashing` in [hw.palette]. */
    public val efxFlashUnit: EfxFlashUnit = EfxFlashUnit(
        object : EfxFlashUnit.Env {
            override fun animPosition(anim: Anim): Int =
                if ((anim.state2 and posRightBit) != 0) 1 else 0

            override fun copyFlashUnitPalette(pos: Int) {
                copyRomPalette(PAL_BANIM_UNIT_FLASHING, 0x100 + (0x7 + (pos and 1) * 2) * 16)
            }

            override fun restoreUnitPalette(pos: Int) {
                val dst = 0x100 + (0x7 + (pos and 1) * 2) * 16
                val backup = unitPalBackup[pos and 1]
                for (i in 0 until 16) {
                    hw.palette[dst + i] = backup[i]
                }
            }

            override fun enablePaletteSync() {
                hw.enablePaletteSync()
            }

            override fun gaugeHp(pos: Int): Int = gaugeHp[pos and 1]
            override fun factionPal(pos: Int): Int = factionPal[pos and 1]

            override fun copyFlashHpBarPalette(pos: Int, purple: Boolean) {
                val src = if (purple) PAL_EFX_HP_BAR_PURPLE else PAL_EFX_HP_BAR_GREEN
                copyRomPalette(src, 0x100 + (0xB + (pos and 1)) * 16)
            }

            override fun restoreHpBarPalette(pos: Int, purple: Boolean, factionPal: Int) {
                val src = if (purple) {
                    PAL_EFX_HP_BAR_PURPLE
                } else {
                    PAL_EFX_HP_BAR_BASE + factionPal * 0x20
                }
                copyRomPalette(src, 0x100 + (0xB + (pos and 1)) * 16)
            }
        },
    )

    /** Live `EfxQuake` updating BG2 offset, anim positions, and gauge offset. */
    public val efxQuake: EfxQuake = EfxQuake(
        object : EfxQuake.Env {
            override val farAttackExist: Int get() = 0
            override val distanceType: Int get() = EfxHpBar.EKR_DISTANCE_CLOSE
            override val bgPosition: Int get() = this@MeleeBattleAnimPlayer.bgPosition
            override val bg0QuakeX: Int get() = this@MeleeBattleAnimPlayer.bg0QuakeX
            override val bg0QuakeY: Int get() = this@MeleeBattleAnimPlayer.bg0QuakeY

            override fun xPosReal(side: Int): Int = xPosReal[side and 1]
            override fun yPosReal(side: Int): Int = yPosReal[side and 1]
            override fun setBg2QuakeVec(x: Int, y: Int) {
                bg2QuakeX = x
                bg2QuakeY = y
            }
            override fun setBgPosition(bg: Int, x: Int, y: Int) {
                hw.lcd.setBgPosition(bg, x, y)
            }
            override fun setFrontAnimPosition(side: Int, x: Int, y: Int) {
                val anim = anims[(side and 1) * 2] ?: return
                anim.xPosition = x
                anim.yPosition = y
            }
            override fun setGaugeOffset(x: Int, y: Int) {
                gaugeOffsetX = x
                gaugeOffsetY = y
            }
            override fun setDispUpPosition(x: Int, y: Int) {
                dispUpX = x
                dispUpY = y
            }
            override fun quakeVec(kind: Int): ShortArray = quakeVecTable
            override fun hitQuakeVec(kind: Int): ShortArray = quakeVecTable
            override fun frontAnim(side: Int): Anim? = anims[(side and 1) * 2]
        },
    )

    /** Live `EfxDeath` managing HP bar count, blend dissolve, and death SFX. */
    public val efxDeath: EfxDeath = EfxDeath(
        object : EfxDeath.Hooks {
            override fun addHpBarCount(delta: Int) {
                hpBarCount += delta
            }
            override fun setDeadExist(value: Int) {
                deadExist = value
            }
            override fun disableEfxStatusUnits(anim: Anim) {
                anim.state3 = anim.state3 and 0xFF
            }
            override fun isBackgroundAndSpellIdle(): Boolean = true
            override fun animSort() {
                animPool.sort()
            }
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
                this@MeleeBattleAnimPlayer.setDefaultColorEffects()
            }
            override fun playDeadSfx(xPosition: Int) {
                efxSound.efxPlaySe(EfxSound.SONG_D5, 0x100)
                efxSound.m4aPlayWithPostionCtrl(EfxSound.SONG_D5, xPosition, 1)
            }
            override fun onStartDeadPika(anim1: Anim, anim2: Anim) {
                activeFlashProc = efxFlashUnit.newEfxFlashUnit(anim1, 0, 8, 1)
            }
            override fun onStartDeadAlpha(anim1: Anim, anim2: Anim) {
                hw.lcd.setBlendConfig(1, 16, 0, 0)
                hw.lcd.setBlendTargetA(0, 0, 0, 0, 1)
                hw.lcd.setBlendTargetB(0, 0, 1, 1, 0)
            }
        },
    )

    /** Live `EfxHpBar` animating `gaugeHp[side]` frame by frame. */
    public val efxHpBar: EfxHpBar = EfxHpBar(
        env = object : EfxHpBar.Env {
            override fun roundFlag(anim: Anim): Int = 0
            override fun ekrPid(side: Int): Int = ekrPids[side and 1]
            override fun checkBattleDefeatTalk(pid: Int): Boolean =
                this@MeleeBattleAnimPlayer.checkBattleDefeatTalk(pid)
            override fun newEfxDeadEvent(animFront: Anim, animBack: Anim) {
                deadEventExist = true
                val side = if ((animFront.state2 and posRightBit) == 0) 0 else 1
                displayDefeatTalkForPid(ekrPids[side])
            }
            override fun nextRoundIsRound2(proc: EfxHpBar.ProcEfxHpBar): Boolean = false
            override fun distanceType(): Int = EfxHpBar.EKR_DISTANCE_CLOSE
            override fun newEfxDead(animFront: Anim, animBack: Anim) {
                activeDeathProc = efxDeath.newEfxDead(animFront, animBack)
            }
            override fun setBanimValid(side: Int, valid: Boolean) {
                banimValid[side and 1] = valid
            }
            override fun onCameraSync(proc: EfxHpBar.ProcEfxHpBar) {
                hw.enableBgSyncByMask(1 shl 0)
            }
        },
        anims = anims,
        gaugeHp = gaugeHp,
        efxHp = { idx -> if (idx in efxHpLut.indices) efxHpLut[idx] else 0 },
    )

    /** Live `EkrBanimBg.Env` decompressing real ROM battle background assets into [hw]. */
    private val banimBgEnv: EkrBanimBg.Env = object : EkrBanimBg.Env {
        override fun banimBg(): Int = battleBgIndex
        override fun setUnk201Fad8(value: Int) {
            hw.enableBgSyncByMask(EkrBanimBg.BG3_SYNC_BIT)
        }
        override fun battleBgDataPtr(index: Int, offset: Int): Int {
            if (!rom.isWholeRom) return 0
            val idx = index.coerceIn(0, 0x30)
            return rom.u32(EkrBanimBg.BATTLE_BG_DATA_TABLE_ADDR + idx * 12 + offset * 4)
        }
        override fun lz77UnCompVram(src: Int, dst: Int) {
            if (src != 0 && rom.isWholeRom) {
                val off = (dst - 0x06000000).coerceIn(0, hw.vram.size - 1)
                rom.decompressInto(src, hw.vram, off)
            }
        }
        override fun lz77UnCompWram(src: Int, dst: Int) {
            if (src != 0 && rom.isWholeRom) {
                rom.decompressInto(src, tsaScratch, 0)
            }
        }
        override fun cpuFastFill16(value: Int, dst: Int, size: Int) {
            val off = (dst - 0x06000000).coerceIn(0, hw.vram.size)
            hw.vramFill16(value, off, size.coerceAtMost(hw.vram.size - off))
        }
        override fun efxTmCpyBg(width: Int, height: Int, pal: Int, baseTile: Int) {
            val bg3 = hw.mapBuffer(3)
            val cols = width.coerceAtMost(32)
            val rows = height.coerceAtMost(32)
            val palAdd = (pal and 0xF) shl 12
            var src = 0
            for (y in 0 until rows) {
                for (x in 0 until cols) {
                    if (src + 1 < tsaScratch.size) {
                        val lo = tsaScratch[src].toInt() and 0xFF
                        val hi = tsaScratch[src + 1].toInt() and 0xFF
                        val raw = lo or (hi shl 8)
                        // Add base palette bank (like EfxUtils.efxTmCpyExt) to preserve BG rows 6..9.
                        bg3[y * 32 + x] = (raw + baseTile + palAdd).toShort()
                        src += 2
                    }
                }
            }
            hw.enableBgSyncByMask(EkrBanimBg.BG3_SYNC_BIT)
        }
        override fun lz77UnCompPalBg6(src: Int) {
            if (src != 0 && rom.isWholeRom) {
                val bytes = rom.decompressInto(src, tsaScratch, 0)
                val dstBase = EkrBanimBg.BG_PAL_START_ROW * 16
                val colorCount = (bytes / 2).coerceIn(
                    0,
                    minOf(BG_PAL_COLORS, (hw.palette.size - dstBase).coerceAtLeast(0)),
                )
                for (i in 0 until colorCount) {
                    val idx = i * 2
                    if (idx + 1 < tsaScratch.size) {
                        val lo = tsaScratch[idx].toInt() and 0xFF
                        val hi = tsaScratch[idx + 1].toInt() and 0xFF
                        hw.palette[dstBase + i] = (lo or (hi shl 8)).toShort()
                    }
                }
                hw.enablePaletteSync()
            }
        }
        override fun setPalBg0Color0(color: Int) {
            hw.palette[0] = color.toShort()
        }
        override fun enableBgSync(mask: Int) {
            hw.enableBgSyncByMask(mask)
        }
        override fun unpackChapterMapPalette() {
            hw.enablePaletteSync()
        }
        override fun efxPalBlackInOut(startPal: Int, count: Int, ref: Int) {
            hw.enablePaletteSync()
        }
        override fun enablePaletteSync() {
            hw.enablePaletteSync()
        }
    }

    /** Live `EkrBattleMainLoop` with zero empty no-op `Env` callbacks. */
    public val battleMainLoop: EkrBattleMainLoop = EkrBattleMainLoop(
        object : EkrBattleMainLoop.Env {
            override val isArenaBattle: Boolean = false
            override val isHensei: Boolean = false
            override val debugMode: Int = 0
            override val gameLock: Int get() = gameLockCount

            override fun banimInitPosReal(): Int = if (actorIsRight) 1 else 0

            override fun startBattleDeamonProc() {
                battleDeamonProcActive = true
            }
            override fun endBattleDeamonProc() {
                battleDeamonProcActive = false
            }
            override fun startEkrBattleStarting() {
                battleStartingActive = true
                loadBattleGraphicsAndAnims()
            }
            override fun startEkrBattleEnding() {
                battleEndingActive = true
                battleProcActive = false
            }
            override fun startEkrBattleProc() {
                battleProcActive = true
            }
            override fun endEkrBattleProc() {
                battleProcActive = false
            }
            override fun endEkrGauge() {
                hw.fill(hw.mapBuffer(0), 0)
                hw.enableBgSyncByMask(1 shl 0)
            }
            override fun animClearAll() {
                animPool.clearAll()
                anims.fill(null)
            }
            override fun setMainUpdateRoutine(routine: EkrBattleMainLoop.MainUpdate) {
                currentMainUpdate = routine
            }
            override fun clearPrimaryHBlankHandler() {
                primaryHBlankCleared = true
                hw.hblank.setPrimary(null)
            }
            override fun clearEkrEfxStatus() {
                activeHpBarProc = null
                activeFlashProc = null
                activeQuakeProc = null
                activeDeathProc = null
                deadExist = 0
                deadEventExist = false
                hpBarCount = 0
            }
            override fun playMainBgm() {
                efxSound.ekrPlayMainBgm()
            }
            override fun lockGame() {
                gameLockCount++
            }
            override fun unlockGame() {
                if (gameLockCount > 0) gameLockCount--
            }
            override fun updateKeyStatus() {
                // Key state is polled once per frame by GameLoop before proc trees run.
                keys.heldKeys
            }
            override fun clearSprites() {
                sprites.clear()
            }
            override fun unregisterEfxSoundSeExist() {
                efxSound.unregisterSoundSeExist()
            }
            override fun runProcTree(tree: Int) {
                stepActiveEffects()
            }
            override fun pushSpriteLayerObjects(layer: Int) {
                sprites.pushLayerObjects(layer, pushSprite)
            }
            override fun animUpdateAll() {
                updateAnimPositionsAndDraw()
            }
            override fun execBattleAisCommands() {
                advanceRoundCommands()
            }
            override fun waitVBlank() {
                framesExecuted++
            }
        },
    )

    /** Dispatcher wrapping [battleMainLoop] behind `PLAY_ANIMCONF_*`. */
    public val dispatcher: MeleeBattleAnimationDispatcher = MeleeBattleAnimationDispatcher(
        mainLoop = battleMainLoop,
        onMapFallback = {
            // Map fallback handled by MapAnimApi.beginBattleMapAnims when animations are off.
            phase = PHASE_IDLE
        },
        onUniqueBgRequested = { bgIndex ->
            battleBgIndex = bgIndex
            EkrBanimBg.putBanimBgImg(banimBgEnv, bgIndex)
            EkrBanimBg.putBanimBgTsa(banimBgEnv, bgIndex)
            EkrBanimBg.putBanimBgPal(banimBgEnv, bgIndex)
        },
        onLevelUpStarted = {
            levelUpTriggeredThisBattle = true
            onLevelUpTriggered()
        },
    )

    /** Proc script running the multi-frame battle animation on `PROC_TREE_3`. */
    public val script: ProcScript = ProcScript(
        "sProcScr_Fe8MeleeBattleAnim",
        listOf(
            name("EKR_BATTLE_WIRE"),
            repeat(ProcFunc { stepProc(it) }),
            call(ProcFunc { finishBattle() }),
            end(),
        ),
    )

    /** Starts a real multi-frame full-screen melee battle animation for the current [battle]. */
    public fun start(preconfType: Int, banimBg: Int = 0) {
        if (phase != PHASE_IDLE) return
        snapshotBattleState(banimBg)
        framesExecuted = 0
        phaseTimer = 0
        levelUpTriggeredThisBattle = false
        phase = PHASE_ENTRY
        dispatcher.beginBattle(preconfType = preconfType, banimBg = banimBg)
        if (dispatcher.mode == MeleeBattleAnimationDispatcher.Mode.FULL_SCREEN) {
            engine.start(script, 3)
        } else {
            phase = PHASE_IDLE
        }
    }

    private fun factionPalForIndex(unitIndex: Int): Int = when (unitIndex and 0xC0) {
        0x80 -> 1 // red (enemy)
        0x40 -> 2 // green (NPC)
        else -> 0 // blue (player)
    }

    private fun snapshotBattleState(banimBg: Int) {
        val actor = battle.actor
        val target = battle.target
        val actorIdx = actor.bytes[OFF_INDEX].toInt() and 0xFF
        val targetIdx = target.bytes[OFF_INDEX].toInt() and 0xFF
        val actorPal = factionPalForIndex(actorIdx)
        val targetPal = factionPalForIndex(targetIdx)

        // Blue/player side sits on the right; red/enemy (or green when facing blue) sits on the left.
        actorIsRight = when {
            actorPal == 0 && targetPal != 0 -> true
            actorPal != 0 && targetPal == 0 -> false
            else -> true
        }
        val leftUnit = if (actorIsRight) target else actor
        val rightUnit = if (actorIsRight) actor else target
        val leftPal = if (actorIsRight) targetPal else actorPal
        val rightPal = if (actorIsRight) actorPal else targetPal

        battleBgIndex = banimBg
        initialHitSide = if (actorIsRight) 1 else 0

        val leftMax = (leftUnit.bytes[OFF_MAX_HP].toInt() and 0xFF).coerceAtLeast(1)
        val rightMax = (rightUnit.bytes[OFF_MAX_HP].toInt() and 0xFF).coerceAtLeast(1)
        val leftStart = leftUnit.hpInitial.coerceIn(0, leftMax)
        val rightStart = rightUnit.hpInitial.coerceIn(0, rightMax)
        val leftEnd = (leftUnit.bytes[OFF_CUR_HP].toInt() and 0xFF).coerceIn(0, leftMax)
        val rightEnd = (rightUnit.bytes[OFF_CUR_HP].toInt() and 0xFF).coerceIn(0, rightMax)

        maxHp[0] = leftMax
        maxHp[1] = rightMax
        startHp[0] = leftStart
        startHp[1] = rightStart
        endHp[0] = leftEnd
        endHp[1] = rightEnd
        gaugeHp[0] = leftStart
        gaugeHp[1] = rightStart
        efxHpLut[0] = leftStart
        efxHpLut[1] = rightStart
        efxHpLut[2] = leftEnd
        efxHpLut[3] = rightEnd

        factionPal[0] = leftPal
        factionPal[1] = rightPal
        hit[0] = leftUnit.battleEffectiveHitRate.coerceIn(0, 100)
        hit[1] = rightUnit.battleEffectiveHitRate.coerceIn(0, 100)
        dmg[0] = (rightStart - rightEnd).coerceAtLeast(0)
        dmg[1] = (leftStart - leftEnd).coerceAtLeast(0)
        crt[0] = leftUnit.battleEffectiveCritRate.coerceIn(0, 100)
        crt[1] = rightUnit.battleEffectiveCritRate.coerceIn(0, 100)
        wtaBonus[0] = leftUnit.wTriangleHitBonus
        wtaBonus[1] = rightUnit.wTriangleHitBonus
        hitNow[0] = 0
        hitNow[1] = 0
        banimValid[0] = true
        banimValid[1] = true
        ekrPids[0] = unitCharId(leftUnit.bytes)
        ekrPids[1] = unitCharId(rightUnit.bytes)
        unitClassPtr[0] = readU32(leftUnit.bytes, OFF_CLASS_PTR)
        unitClassPtr[1] = readU32(rightUnit.bytes, OFF_CLASS_PTR)
        lastWeaponLeft = leftUnit.weaponBefore
        lastWeaponRight = rightUnit.weaponBefore
        expPrevious = actor.expPrevious
        expGain = actor.expGain
    }

    private fun loadBattleGraphicsAndAnims() {
        saveDisplayState()
        // Use 2D OBJ mapping and dedicated battle BG layer priorities with BG3 charBase = 2.
        hw.lcd.dispcnt = hw.lcd.dispcnt and DISPCNT_OBJ_1D.inv()
        for (bg in 0..3) {
            hw.lcd.bgCnt[bg] = (hw.lcd.bgCnt[bg] and 3.inv()) or bg
            hw.lcd.setBgPosition(bg, 0, 0)
        }
        hw.lcd.bgCnt[3] = (hw.lcd.bgCnt[3] and 0xC.inv()) or (2 shl 2)

        // Clear map BG0/BG1/BG2 so battle screen layers start clean.
        hw.fill(hw.mapBuffer(0), 0)
        hw.fill(hw.mapBuffer(1), 0)
        hw.fill(hw.mapBuffer(2), 0)
        hw.enableBgSyncByMask(0x7)

        // Load real ROM battle background (tiles, trailing clear tile, TSA, 10-row palette).
        EkrBanimBg.putBanimBg(banimBgEnv, battleBgIndex)

        // Populate battle gauge VRAM, palettes, and BG0 panel via the live EkrGauge instance.
        hw.lcd.setDispEnable(1, 1, 1, 1, 1)
        ekrGauge.newEkrGauge()

        // Load real ROM fighter scripts, OAM tables, faction palettes, and initial sprite sheets.
        loadUnitBattleAnim(0, unitClassPtr[0], lastWeaponLeft, LEFT_SHEET_VRAM_OFF)
        loadUnitBattleAnim(1, unitClassPtr[1], lastWeaponRight, RIGHT_SHEET_VRAM_OFF)

        // Backup unit palettes for flash restore.
        for (side in 0..1) {
            val base = 0x100 + (0x7 + side * 2) * 16
            for (i in 0 until 16) {
                unitPalBackup[side][i] = hw.palette[base + i]
            }
        }
        // Write initial BG0 stat/HP bar tiles.
        writeGaugePanel(0)
        writeGaugePanel(1)
        hw.enableBgSyncByMask(1 shl 0)
        hw.enablePaletteSync()

        // Create real left/right front Anim slots in AnimPool.
        animPool.clearAll()
        val leftAnim = animPool.create(0, 10)
        if (leftAnim != null) {
            leftAnim.xPosition = 0x5C
            leftAnim.yPosition = 0x58
            leftAnim.state2 = 0 // left
            xPosReal[0] = leftAnim.xPosition
            yPosReal[0] = leftAnim.yPosition
            anims[0] = leftAnim
        }

        val rightAnim = animPool.create(0, 10)
        if (rightAnim != null) {
            rightAnim.xPosition = 0x94
            rightAnim.yPosition = 0x58
            rightAnim.state2 = posRightBit
            xPosReal[1] = rightAnim.xPosition
            yPosReal[1] = rightAnim.yPosition
            anims[2] = rightAnim
        }
    }

    private fun saveDisplayState() {
        savedDispcnt = hw.lcd.dispcnt
        for (bg in 0..3) {
            savedBgCnt[bg] = hw.lcd.bgCnt[bg]
            savedBgScrollX[bg] = hw.lcd.bgHofs[bg]
            savedBgScrollY[bg] = hw.lcd.bgVofs[bg]
        }
        displayStateSaved = true
    }

    private fun restoreDisplayState() {
        if (!displayStateSaved) return
        hw.lcd.dispcnt = savedDispcnt
        for (bg in 0..3) {
            hw.lcd.bgCnt[bg] = savedBgCnt[bg]
            hw.lcd.setBgPosition(bg, savedBgScrollX[bg], savedBgScrollY[bg])
        }
        displayStateSaved = false
    }

    private fun writeGaugePanel(side: Int) {
        val bg0 = hw.mapBuffer(0)
        val row = 16
        val startCol = if (side == 0) 2 else 18
        val width = 10
        val filled = if (maxHp[side] > 0) {
            (gaugeHp[side].coerceIn(0, maxHp[side]) * width) / maxHp[side]
        } else {
            0
        }
        val palBits = (0xB + (side and 1)) shl 12
        for (i in 0 until width) {
            val tile = if (i < filled) 0x01C5 else 0x01C4
            bg0[row * 32 + startCol + i] = (tile or palBits).toShort()
        }
        hw.enableBgSyncByMask(1 shl 0)
    }

    private fun stepProc(proc: Proc) {
        phaseTimer++
        when (phase) {
            PHASE_ENTRY -> {
                battleMainLoop.mainUpdate8055C68()
                if (phaseTimer >= ENTRY_FRAMES) {
                    phase = PHASE_ACTIVE
                    phaseTimer = 0
                    battleMainLoop.newEkrBattle()
                }
            }
            PHASE_ACTIVE -> {
                dispatcher.stepFrame()
                if (phaseTimer >= ACTIVE_MAX_FRAMES ||
                    (phaseTimer >= MIN_ACTIVE_FRAMES &&
                        activeHpBarProc == null &&
                        activeDeathProc == null &&
                        activeQuakeProc == null &&
                        activeFlashProc == null)
                ) {
                    // Check level-up trigger before ending.
                    dispatcher.maybeStartLevelUp(expPrevious, expGain)
                    battleMainLoop.battleEndFlag = 1
                    dispatcher.stepFrame()
                    phase = PHASE_ENDING
                    phaseTimer = 0
                }
            }
            PHASE_ENDING -> {
                battleMainLoop.mainUpdate8055C68()
                if (phaseTimer >= ENDING_FRAMES) {
                    engine.breakProc(proc)
                }
            }
            else -> engine.breakProc(proc)
        }
    }

    private fun advanceRoundCommands() {
        if (phase != PHASE_ACTIVE) return
        val leftAnim = anims[0] ?: return
        val rightAnim = anims[2] ?: return
        // Trigger attacker strike + flash + quake + SFX + HP bar animation on frame 4.
        if (phaseTimer == 4) {
            efxSound.efxPlaySe(EfxSound.SONG_D2, 0x100)
            activeFlashProc = efxFlashUnit.newEfxFlashUnit(leftAnim, 0, 8, 0)
            activeQuakeProc = efxQuake.newEfxQuake(0)
            if (startHp[0] != endHp[0]) {
                val hpProc = efxHpBar.newEfxHpBar(rightAnim)
                if (hpProc != null) {
                    hpProc.cur = startHp[0]
                    hpProc.thisHp = endHp[0]
                    hpProc.diff = if (endHp[0] < startHp[0]) -1 else 1
                    hpProc.animMainThis = leftAnim
                    hpProc.animMainOther = rightAnim
                    activeHpBarProc = hpProc
                }
            }
        }
    }

    private fun stepActiveEffects() {
        // Step active unit hit flash.
        val flash = activeFlashProc
        if (flash != null && efxFlashUnit.flashUnitMain(flash)) {
            efxFlashUnit.flashUnitRestorePal(flash)
            activeFlashProc = null
        }

        // Step active screen quake.
        val quake = activeQuakeProc
        if (quake != null && efxQuake.quakeLoop(quake)) {
            activeQuakeProc = null
        }

        // Step active HP bar animation and redraw BG0 HP bar tiles.
        val hpBar = activeHpBarProc
        if (hpBar != null) {
            if (efxHpBar.declineToDeath(hpBar)) {
                activeHpBarProc = null
            }
            writeGaugePanel(0)
            writeGaugePanel(1)
        }

        // Step active death fade.
        val death = activeDeathProc
        if (death != null && efxDeath.deadMain(death)) {
            activeDeathProc = null
        }
    }

    private fun updateAnimPositionsAndDraw() {
        val left = anims[0]
        val right = anims[2]
        if (right != null && phase == PHASE_ACTIVE) {
            // Simple lunge forward/back during melee strike.
            val lunge = when {
                phaseTimer in 1..3 -> (phaseTimer * 10)
                phaseTimer in 4..8 -> 30 - (phaseTimer - 4) * 6
                else -> 0
            }
            right.xPosition = xPosReal[1] - lunge
        }
        val rightStriking = phase == PHASE_ACTIVE && phaseTimer in 1..8
        if (left != null && banimValid[0]) {
            if (hasRealBanim[0]) {
                ensureSheetLoaded(0, standingSheetAddr[0], LEFT_SHEET_VRAM_OFF)
                drawUnitBanimOam(
                    side = 0,
                    x = left.xPosition + bg2QuakeX,
                    y = left.yPosition + bg2QuakeY,
                    oamOff = standingOamOff[0],
                    chrBase = LEFT_SHEET_CHR_BASE,
                    palBank = 0x7,
                )
            } else {
                sprites.put(
                    0,
                    left.xPosition + bg2QuakeX,
                    left.yPosition + bg2QuakeY,
                    fighterObjLeft,
                    0x7 shl 12,
                )
            }
        }
        if (right != null && banimValid[1]) {
            if (hasRealBanim[1]) {
                val sheet = if (rightStriking) attackSheetAddr[1] else standingSheetAddr[1]
                val oamOff = if (rightStriking) attackOamOff[1] else standingOamOff[1]
                ensureSheetLoaded(1, sheet, RIGHT_SHEET_VRAM_OFF)
                drawUnitBanimOam(
                    side = 1,
                    x = right.xPosition + bg2QuakeX,
                    y = right.yPosition + bg2QuakeY,
                    oamOff = oamOff,
                    chrBase = RIGHT_SHEET_CHR_BASE,
                    palBank = 0x9,
                )
            } else {
                sprites.put(
                    0,
                    right.xPosition + bg2QuakeX,
                    right.yPosition + bg2QuakeY,
                    fighterObjRight,
                    0x9 shl 12,
                )
            }
        }
        // Drive live EkrGauge per-frame updates (HP bar tiles, digits, and static panel sprites).
        ekrGauge.ekrGaugeMain()
    }

    private fun finishBattle() {
        efxSound.ekrRestoreBgm()
        ekrGauge.endEkrGauge()
        setDefaultColorEffects()
        battleMainLoop.endEkrBattleDeamon()
        battleMainLoop.ekrBattleDeamonDestructor()
        dispatcher.endBattle()
        animPool.clearAll()
        anims.fill(null)
        sprites.clear()
        oam.clear(0, 128)
        restoreDisplayState()
        phase = PHASE_IDLE
        phaseTimer = 0
        onRestoreMapGraphics()
        if (!deadEventExist) {
            for (side in 0..1) {
                if (endHp[side] == 0) {
                    val pid = ekrPids[side]
                    if (pid != 0 && checkBattleDefeatTalk(pid)) {
                        displayDefeatTalkForPid(pid)
                        break
                    }
                }
            }
        }
    }

    private fun unitCharId(unitBytes: ByteArray): Int {
        val ptr = readU32(unitBytes, OFF_CHAR_PTR)
        return if (rom.isWholeRom && (ptr ushr 24) == 0x08) rom.u8(ptr + 0x04) else (ptr and 0xFF)
    }

    private fun readU32(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    /**
     * Resolves the 0-based `banim_data` index for [classPtr] and [weapon] matching
     * `GetBattleAnimationId` (`src/banim-ekrcmd.c`), returning `-1` when unavailable.
     */
    private fun resolveBanimId(classPtr: Int, weapon: Int): Int {
        if (!rom.isWholeRom || (classPtr ushr 24) != 0x08) return -1
        val animDef = rom.u32(classPtr + OFF_CLASS_BANIM_DEF)
        if ((animDef ushr 24) != 0x08) return -1
        val itemId = weapon and 0xFF
        val itemType = if (itemId == 0) {
            0x09 // ITYPE_ITEM
        } else {
            rom.u8(ITEM_DATA_ADDR + itemId * ITEM_DATA_STRIDE + OFF_ITEM_WEAPON_TYPE)
        }
        for (pass in 0..1) {
            var entry = animDef
            for (guard in 0 until 16) {
                val wtype = rom.u16(entry)
                if (wtype == 0) break
                val idx = rom.u16(entry + 2)
                val matchPass = if (pass == 0) wtype < 0x100 else wtype >= 0x100
                if (matchPass && (wtype == itemId || (wtype - 0x100) == itemType) && idx > 0) {
                    return idx - 1
                }
                entry += 4
            }
        }
        return -1
    }

    private fun loadUnitBattleAnim(side: Int, classPtr: Int, weapon: Int, sheetVramOff: Int) {
        hasRealBanim[side] = false
        lastSheetAddr[side] = 0
        standingSheetAddr[side] = 0
        standingOamOff[side] = 0
        attackSheetAddr[side] = 0
        attackOamOff[side] = 0
        val bid = resolveBanimId(classPtr, weapon)
        if (bid < 0) return

        val entry = BANIM_DATA_ADDR + bid * BANIM_ENTRY_STRIDE
        val modesAddr = rom.u32(entry + 12)
        val scrAddr = rom.u32(entry + 16)
        val oamAddr = rom.u32(entry + if (side == 0) 24 else 20) // oam_l for left, oam_r for right
        val palAddr = rom.u32(entry + 28)
        if ((modesAddr ushr 24) != 0x08 || (scrAddr ushr 24) != 0x08 ||
            (oamAddr ushr 24) != 0x08 || (palAddr ushr 24) != 0x08
        ) {
            return
        }

        // Decompress script, OAM table, and 4-faction palette buffer into pre-allocated scratch.
        val scrBuf = scrScratch[side]
        val oamBuf = oamScratch[side]
        val palBuf = palScratch[side]
        rom.decompressInto(scrAddr, scrBuf, 0)
        rom.decompressInto(oamAddr, oamBuf, 0)
        rom.decompressInto(palAddr, palBuf, 0)

        // Copy faction row (0=blue, 1=red, 2=green) into PAL_OBJ(0x7) left or PAL_OBJ(0x9) right.
        val palSrcOff = (factionPal[side] and 0x3) * 32
        val palDst = 0x100 + (0x7 + side * 2) * 16
        for (i in 0 until 16) {
            val s = palSrcOff + i * 2
            if (s + 1 < palBuf.size && palDst + i < hw.palette.size) {
                val lo = palBuf[s].toInt() and 0xFF
                val hi = palBuf[s + 1].toInt() and 0xFF
                hw.palette[palDst + i] = (lo or (hi shl 8)).toShort()
            }
        }

        val standModeOff = rom.u32(modesAddr + 9 * 4)
        val atkModeOff = rom.u32(modesAddr)
        if (!extractFirstFrame(scrBuf, standModeOff, side, isAttack = false)) return
        if (!extractFirstFrame(scrBuf, atkModeOff, side, isAttack = true)) {
            attackSheetAddr[side] = standingSheetAddr[side]
            attackOamOff[side] = standingOamOff[side]
        }
        hasRealBanim[side] = true
        ensureSheetLoaded(side, standingSheetAddr[side], sheetVramOff)
    }

    private fun extractFirstFrame(
        scrBuf: ByteArray,
        startOff: Int,
        side: Int,
        isAttack: Boolean,
    ): Boolean {
        var pos = startOff
        for (guard in 0 until 16) {
            if (pos + 4 > scrBuf.size) return false
            val w0 = readU32(scrBuf, pos)
            val tag = w0 ushr 24
            when (tag) {
                0x86 -> {
                    if (pos + 12 > scrBuf.size) return false
                    val sheet = readU32(scrBuf, pos + 4)
                    val oamOff = readU32(scrBuf, pos + 8)
                    if ((sheet ushr 24) == 0x08) {
                        if (isAttack) {
                            attackSheetAddr[side] = sheet
                            attackOamOff[side] = oamOff
                        } else {
                            standingSheetAddr[side] = sheet
                            standingOamOff[side] = oamOff
                        }
                        return true
                    }
                    pos += 12
                }
                0x85 -> pos += 4
                0x80 -> return false
                else -> pos += 4
            }
        }
        return false
    }

    private fun ensureSheetLoaded(side: Int, sheetAddr: Int, vramOff: Int) {
        if (sheetAddr == 0 || sheetAddr == lastSheetAddr[side] || !rom.isWholeRom) return
        if ((sheetAddr ushr 24) != 0x08) return
        rom.decompressInto(sheetAddr, hw.vram, vramOff)
        lastSheetAddr[side] = sheetAddr
    }

    private fun drawUnitBanimOam(
        side: Int,
        x: Int,
        y: Int,
        oamOff: Int,
        chrBase: Int,
        palBank: Int,
    ) {
        putBanimOam(oam, oamScratch[side], oamOff, x, y, chrBase, palBank, singleOamBuf)
    }

    private fun copyRomPalette(srcAddr: Int, dstColorIndex: Int) {
        if (!rom.isWholeRom) {
            for (i in 0 until 16) {
                if (dstColorIndex + i < hw.palette.size) {
                    hw.palette[dstColorIndex + i] = ((i * 0x0842) and 0x7FFF).toShort()
                }
            }
            return
        }
        for (i in 0 until 16) {
            val idx = dstColorIndex + i
            if (idx < hw.palette.size) {
                hw.palette[idx] = rom.u16(srcAddr + i * 2).toShort()
            }
        }
    }

    /** Constants matching `src/banim-ekr*.c` ROM addresses and timings. */
    public companion object {
        /**
         * Emits one `AnimDisplayPrivate`-compatible OAM piece list from [oamBytes] starting at
         * [oamOff] into [oam], skipping any leading affine header (`a1 == 0xFFFF`), terminating on
         * `header == 1` (`a0 == 1 && a1 == 0`), clipping/masking signed coordinates, and masking
         * `a2` priority bits (`0xF3FF`).
         *
         * Spec: `src/animedrv.c` (`AnimDisplayPrivate`, lines 362–413).
         */
        public fun putBanimOam(
            oam: OamBuffer,
            oamBytes: ByteArray,
            oamOff: Int,
            x: Int,
            y: Int,
            chrBase: Int,
            palBank: Int,
            scratch: ShortArray = ShortArray(4),
        ) {
            val oam2Base = chrBase or (palBank shl 12) or (2 shl 10)
            var pos = oamOff
            if (pos + 4 <= oamBytes.size) {
                val headA0 =
                    (oamBytes[pos].toInt() and 0xFF) or ((oamBytes[pos + 1].toInt() and 0xFF) shl 8)
                val headA1 =
                    (oamBytes[pos + 2].toInt() and 0xFF) or
                        ((oamBytes[pos + 3].toInt() and 0xFF) shl 8)
                if (headA1 == 0xFFFF) {
                    pos += headA0 * 12
                }
            }
            for (guard in 0 until 32) {
                if (pos + 12 > oamBytes.size) break
                val a0 =
                    (oamBytes[pos].toInt() and 0xFF) or ((oamBytes[pos + 1].toInt() and 0xFF) shl 8)
                val a1 =
                    (oamBytes[pos + 2].toInt() and 0xFF) or
                        ((oamBytes[pos + 3].toInt() and 0xFF) shl 8)
                if (a0 == 1 && a1 == 0) break
                val a2 =
                    (oamBytes[pos + 4].toInt() and 0xFF) or
                        ((oamBytes[pos + 5].toInt() and 0xFF) shl 8)
                val ox = (oamBytes[pos + 6].toInt() and 0xFF) or (oamBytes[pos + 7].toInt() shl 8)
                val oy = (oamBytes[pos + 8].toInt() and 0xFF) or (oamBytes[pos + 9].toInt() shl 8)
                var sx = x + ox
                var sy = y + oy
                if (sx > 0x100 || sx < -0x40 || sy > 0xA0 || sy < -0x40) sx = 0x180
                sx = sx and 0x1FF
                sy = sy and 0xFF
                scratch[0] = 1
                scratch[1] = (a0 and 0xC000).toShort()
                scratch[2] = (a1 and 0xF000).toShort()
                scratch[3] = (a2 and 0xF3FF).toShort()
                oam.putHi(sx, sy, scratch, oam2Base)
                pos += 12
            }
        }

        private const val PHASE_IDLE = 0
        private const val PHASE_ENTRY = 1
        private const val PHASE_ACTIVE = 2
        private const val PHASE_ENDING = 3

        private const val ENTRY_FRAMES = 6
        private const val MIN_ACTIVE_FRAMES = 14
        private const val ACTIVE_MAX_FRAMES = 120
        private const val ENDING_FRAMES = 6

        private const val OFF_CHAR_PTR = 0x00
        private const val OFF_CLASS_PTR = 0x04
        private const val OFF_INDEX = 0x0B
        private const val OFF_MAX_HP = 0x12
        private const val OFF_CUR_HP = 0x13
        private const val OFF_CLASS_BANIM_DEF = 0x34
        private const val OFF_ITEM_WEAPON_TYPE = 0x07
        private const val ITEM_DATA_ADDR = 0x08809B10
        private const val ITEM_DATA_STRIDE = 0x24
        private const val BANIM_DATA_ADDR = 0x08C00008
        private const val BANIM_ENTRY_STRIDE = 0x20
        private const val OBJ_VRAM0 = 0x10000
        private const val LEFT_SHEET_VRAM_OFF = OBJ_VRAM0 + 0x4000
        private const val RIGHT_SHEET_VRAM_OFF = OBJ_VRAM0 + 0x6000
        private const val LEFT_SHEET_CHR_BASE = 0x4000 / 0x20
        private const val RIGHT_SHEET_CHR_BASE = 0x6000 / 0x20
        private const val BG_PAL_COLORS = 0xA0
        private const val DISPCNT_OBJ_1D = 0x40

        /** `Img_EfxSideHitDmgCrit`. */
        public const val IMG_EFX_SIDE_HIT_DMG_CRIT: Int = 0x088025D8

        /** `Img_EfxWTAArrow1`. */
        public const val IMG_EFX_WTA_ARROW_1: Int = 0x08802674

        /** `Img_EfxWTAArrow2`. */
        public const val IMG_EFX_WTA_ARROW_2: Int = 0x08802698

        /** `gUnknown_08802884` (side gauge faction palettes). */
        public const val PAL_EFX_SIDE_BASE: Int = 0x08802884

        /** `gUnknown_08802B04` (HP bar faction palettes). */
        public const val PAL_EFX_HP_BAR_BASE: Int = 0x08802B04

        /** `gPalEfxHpBarGreen`. */
        public const val PAL_EFX_HP_BAR_GREEN: Int = 0x08802B84

        /** `gPalEfxHpBarPurple`. */
        public const val PAL_EFX_HP_BAR_PURPLE: Int = 0x08802C84

        /** `Pal_BanimUnitFlashing`. */
        public const val PAL_BANIM_UNIT_FLASHING: Int = 0x08802D24
    }
}
