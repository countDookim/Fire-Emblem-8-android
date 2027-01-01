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
import gbafe.text.MsgStrings
import gbafe.text.TextSystem

/**
 * Multi-frame full-screen melee battle animation player wired into `Fe8Boot` and
 * `PlayerPhaseWiring` (`BA-w2`).
 *
 * Drives [EkrBattleMainLoop], [MeleeBattleAnimationDispatcher], [BattleTransition],
 * [BattleStandingScreen] and the fighters with their hit effects across real `Fe8Boot.frame()`
 * ticks, allocating only when a blow starts an effect.
 *
 * A fight between two units plays its blows, panning the view when they are apart, and the
 * level-up it earns ([BattleLevelUp]). Spells, dragons, arena, hensei and the triangle variants
 * are not done (`docs/TASKS.md`, `docs/MANUAL_TEST.md`).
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
    /** The units as they stand, whose stats a level-up shows. */
    units: UnitTable,
    /** `gBmSt`: the game is locked while the battle screen runs. */
    private val bm: BmSt,
    /** `PrepareBattleGraphicsMaybe`: the values of the battle shown. */
    private val prep: BanimPrepare,
    text: TextSystem,
    messages: MsgStrings,
    items: ItemInfo,
    private val onRestoreMapGraphics: () -> Unit,
    /** `EndAllMus` and `BMapDispSuspend`: stops the map units and display. */
    private val onSuspendMap: () -> Unit = {},
    /** `BMapDispResume`. */
    private val onResumeMap: () -> Unit = {},
    private val checkBattleDefeatTalk: (pid: Int) -> Boolean = { false },
    private val displayDefeatTalkForPid: (pid: Int) -> Unit = {},
) {
    /** Active battle animation phase within [script]: opening, fighting or closing. */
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

    /** `gEkrGaugeHp[2]` (0 = left, 1 = right). */
    public val gaugeHp: IntArray = IntArray(2)

    /** Puts the sprite lists of the fighters and the gauge's scaled figure. */
    private val battleSprites = BattleSprites(oam)

    private val expBar: BattleExpBar = BattleExpBar(rom, hw) { standingScreen.setGaugePriority(it) }

    private val platforms = BattlePlatforms(rom, hw, prep)

    private val fighters: BattleFighters = BattleFighters(
        rom, hw, oam, battleSprites, prep, battle, units, items, sound, gaugeHp, expBar,
        { transition.slideNameBoxesOut() },
        { engine.start(flashScript, VSYNC_TREE) },
        platforms,
        LevelUpHost(text, messages),
    )

    /** What a level-up asks of the screen around the fighters. */
    private inner class LevelUpHost(
        override val text: TextSystem,
        override val messages: MsgStrings,
    ) : BattleLevelUp.Host {
        override val sprites: SpriteLayers get() = this@MeleeBattleAnimPlayer.sprites
        override fun setGaugePriority(levels: Int) = standingScreen.setGaugePriority(levels)
        override fun showRightMaxHp(hp: Int) = standingScreen.showRightMaxHp(hp)
    }

    /** `ProcScr_efxFlashBG`, run by the VBlank before the display sync. */
    private val flashScript: ProcScript by lazy {
        val step = ProcFunc {
            if (fighters.effects.pictures.flashVBlank()) engine.breakProc(it)
        }
        ProcScript("efxFlashBG", listOf(repeat(step), end()))
    }

    /** `sAnimPool`, the fighters' anim slots. */
    public val animPool: AnimPool get() = fighters.pool

    /** `gAnims[0..3]`: left front/back, right front/back. */
    public val anims: Array<Anim?> get() = fighters.anims

    /** `gAnimRoundData`: per round the type and `ANIM_ROUND_*` flags of each side, 0xFFFF none. */
    public val animRoundData: IntArray get() = prep.animRoundData

    /** Whether the fighters of the current battle play their blows. */
    private var playing: Boolean = false

    /** `gEkrPids[2]`. */
    private val ekrPids: IntArray = IntArray(2)

    private val endHp: IntArray = IntArray(2)
    /** The unit-colour background picture, read by [banimBgEnv] while it is loaded. */
    private var battleBgIndex: Int = 0

    /** A unit-colour background waits for the fight to start. */
    private var pendingBg: Boolean = false

    /** The map's display and graphics are back (`BMapDispResume_FromBattleDelayed`). */
    private var mapRestored: Boolean = true

    /** Saved display/BG state restored when exiting the full-screen battle screen. */
    private var savedDispcnt: Int = 0
    private val savedBgCnt: IntArray = IntArray(4)
    private val savedBgScrollX: IntArray = IntArray(4)
    private val savedBgScrollY: IntArray = IntArray(4)
    private var displayStateSaved: Boolean = false

    /** Pre-allocated buffers for LZ77 TSA decompression (0 B/frame). */
    private val tsaScratch: ByteArray = ByteArray(0x4000)

    /** Pre-allocated sprite pusher avoiding per-frame closure allocations. */
    private val pushSprite: (SpriteLayers.Entry) -> Unit = { entry ->
        val obj = entry.obj
        if (obj != null) {
            oam.putHi(entry.oam1, entry.oam0, obj.data, entry.oam2)
        }
    }

    /** The platforms, boxes and gauge around the fighters. */
    private val standingScreen: BattleStandingScreen = BattleStandingScreen(
        rom, hw, oam, battleSprites, text, messages, items, prep, battle, gaugeHp,
        { fighters.effects.hitNow }, clock, platforms,
    )

    /** The way into and out of the screen. */
    private val transition: BattleTransition = BattleTransition(
        rom, hw, battleSprites, prep, standingScreen, fighters,
        object : BattleTransition.Host {
            override fun suspendMap() {
                mapRestored = false
                onSuspendMap()
            }

            override fun openScreen() {
                standingScreen.open()
                fighters.prepare()
                playing = fighters.isPlayable
            }

            override fun startBattle() {
                phase = PHASE_ACTIVE
                phaseTimer = 0
                battleMainLoop.newEkrBattle()
            }

            override fun restoreMap() {
                restoreMapDisplay()
            }
        },
    )

    /** Live `EkrBanimBg.Env` decompressing real ROM battle background assets into [hw]. */
    private val banimBgEnv: EkrBanimBg.Env = object : EkrBanimBg.Env {
        override fun banimBg(): Int = battleBgIndex
        override fun setUnk201Fad8(value: Int) {
            hw.enableBgSyncByMask(EkrBanimBg.BG3_SYNC_BIT)
        }
        override fun battleBgDataPtr(index: Int, offset: Int): Int {
            if (!rom.isWholeRom) return 0
            require(index in 0 until EkrBanimBg.BATTLE_BG_COUNT) { "no battle background $index" }
            return rom.u32(EkrBanimBg.BATTLE_BG_DATA_TABLE_ADDR + index * 12 + offset * 4)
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

    /** Live `EkrBattleMainLoop`, driving the screen, the fighters and their effects. */
    public val battleMainLoop: EkrBattleMainLoop = EkrBattleMainLoop(
        object : EkrBattleMainLoop.Env {
            override val isArenaBattle: Boolean = false
            override val isHensei: Boolean = false
            override val debugMode: Int = 0
            override val gameLock: Int get() = bm.lock and 0xFF

            /** `GetBanimInitPosReal`; battle quotes are not asked. */
            override fun banimInitPosReal(): Int =
                if (prep.distanceType == DISTANCE_FAR || prep.distanceType == DISTANCE_FARFAR) {
                    prep.initialHitSide
                } else {
                    1
                }

            override fun startBattleDeamonProc() = Unit
            override fun endBattleDeamonProc() = Unit
            override fun startEkrBattleStarting() {
                transition.open()
            }
            override fun startEkrBattleEnding() {
                // [MeleeBattleAnimationDispatcher.endBattle] asks again once it has closed.
                if (phase != PHASE_ACTIVE) return
                phase = PHASE_ENDING
                phaseTimer = 0
                transition.close()
            }
            override fun startEkrBattleProc() {
                fighters.stand(prep.initialHitSide)
                if (playing) {
                    fighters.clear() // `ekrBattle_Init` makes them again; the sheets stay.
                    fighters.begin()
                }
                if (pendingBg) EkrBanimBg.putBanimBg(banimBgEnv, battleBgIndex)
                pendingBg = false
            }
            override fun endEkrBattleProc() = Unit
            override fun endEkrGauge() {
                standingScreen.close()
                hw.fill(hw.mapBuffer(0), 0)
                hw.enableBgSyncByMask(1 shl 0)
            }
            override fun animClearAll() {
                // Standing fighters stay; the ones that play are made again by the battle proc.
                if (playing) fighters.clear()
            }
            override fun setMainUpdateRoutine(routine: EkrBattleMainLoop.MainUpdate) {
                currentMainUpdate = routine
            }
            override fun clearPrimaryHBlankHandler() {
                hw.hblank.setPrimary(null)
            }
            override fun clearEkrEfxStatus() = Unit
            override fun playMainBgm() {
                fighters.effects.sound.ekrPlayMainBgm()
            }
            // The event that plays a fight waits for the lock to fall back (`ScriptBattleDeamon`).
            override fun lockGame() {
                bm.lock = (bm.lock + 1).toByte().toInt()
            }
            override fun unlockGame() {
                bm.lock = (bm.lock - 1).toByte().toInt()
            }
            override fun updateKeyStatus() {
                // Key state is polled once per frame by GameLoop before proc trees run.
                keys.heldKeys
            }
            override fun clearSprites() {
                // The step starts: the VBlank before it copied the queued tiles.
                fighters.syncSheets()
                standingScreen.syncTiles()
                expBar.syncTiles()
                fighters.levelUp.vblank()
                sprites.clear()
                battleSprites.resetAffine()
            }
            override fun unregisterEfxSoundSeExist() {
                fighters.effects.sound.unregisterSoundSeExist()
            }
            override fun runProcTree(tree: Int) {
                when (tree) {
                    // `ekrGauge`: during the battle it runs after the effects of tree 3, so it
                    // shakes with the frame's panels.
                    1 -> standingScreen.drawGauge(fighters.effects.gaugeX, fighters.effects.gaugeY)
                    3 -> when {
                        phase != PHASE_ACTIVE -> transition.step()
                        fightersRun -> {
                            fighters.step()
                            if (fighters.isOver) battleMainLoop.battleEndFlag = 1
                        }
                    }
                    4 -> if (fightersRun) {
                        fighters.effects.runFlashes()
                        fighters.levelUp.drawPlatforms()
                    }
                    5 -> {
                        standingScreen.drawNameBoxes()
                        if (fightersRun) fighters.levelUp.drawSprites()
                    }
                }
            }
            override fun pushSpriteLayerObjects(layer: Int) {
                sprites.pushLayerObjects(layer, pushSprite)
                // The battle's update stands for `OnMain`, whose own push follows this proc:
                // what was pushed here (the level-up's face) must not go out twice.
                if (layer == LAST_SPRITE_LAYER_HEAD) sprites.clear()
            }
            override fun animUpdateAll() {
                when {
                    fightersRun -> fighters.update()
                    phase != PHASE_ENTRY -> fighters.draw()
                }
                if (phase != PHASE_ACTIVE) transition.updateAnims()
            }
            override fun execBattleAisCommands() {
                if (fightersRun) fighters.execCommands()
            }
            override fun waitVBlank() {
                framesExecuted++
            }
        },
    )

    /** Dispatcher wrapping [battleMainLoop]. */
    public val dispatcher: MeleeBattleAnimationDispatcher = MeleeBattleAnimationDispatcher(
        mainLoop = battleMainLoop,
        onUniqueBgRequested = { bgIndex ->
            // Put over the battle screen once it is open, hiding the map.
            battleBgIndex = bgIndex
            pendingBg = true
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

    /** True while the battle proc and the fighters' scripts advance. */
    private val fightersRun: Boolean get() = playing && phase == PHASE_ACTIVE

    /**
     * `BeginAnimsOnBattleAnimations`: starts the full-screen battle animation for the current
     * [battle]. Whether the battle is shown this way is the caller's question (`sub_8055BC4`).
     */
    public fun start() {
        if (phase != PHASE_IDLE) return
        // Fills the values again; the answer was the caller's.
        prep.prepareBattleGraphicsMaybe()
        snapshotBattleState()
        framesExecuted = 0
        phaseTimer = 0
        phase = PHASE_ENTRY
        playing = false
        pendingBg = false
        saveDisplayState()
        battleSprites.resetAffine()
        // `gBanimBG` is set only for the animation setting with backgrounds (and hensei).
        dispatcher.beginBattle(banimBg = prep.banimBg)
        engine.start(script, 3)
    }

    private fun snapshotBattleState() {
        val actor = battle.actor
        for (side in 0..1) {
            val unit = if ((side == 0) == prep.leftIsActor) actor else battle.target
            val max = (unit.bytes[OFF_MAX_HP].toInt() and 0xFF).coerceAtLeast(1)
            gaugeHp[side] = unit.hpInitial.coerceIn(0, max)
            endHp[side] = (unit.bytes[OFF_CUR_HP].toInt() and 0xFF).coerceIn(0, max)
            ekrPids[side] = prep.pids[side]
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

    private fun stepProc(proc: Proc) {
        phaseTimer++
        when (phase) {
            PHASE_ENTRY -> battleMainLoop.mainUpdate8055C68()
            PHASE_ACTIVE -> {
                // Fighters that only stand have no `ekrBattle` to end the fight.
                val limit = if (playing) PLAY_MAX_FRAMES else STAND_FRAMES
                if (phaseTimer >= limit) {
                    fighters.effects.endWeaponFlash()
                    fighters.effects.sound.ekrRestoreBgm()
                    transition.slideNameBoxesOut()
                    battleMainLoop.battleEndFlag = 1
                }
                dispatcher.stepFrame()
            }
            PHASE_ENDING -> {
                battleMainLoop.mainUpdate8055C68()
                if (transition.isClosed) engine.breakProc(proc)
            }
            else -> engine.breakProc(proc)
        }
    }

    /** The map display and its graphics, which the battle screen had taken over. */
    private fun restoreMapDisplay() {
        if (mapRestored) return
        mapRestored = true
        restoreDisplayState()
        onResumeMap()
        onRestoreMapGraphics()
    }

    /** Clears blend config back to default off state. */
    private fun setDefaultColorEffects() {
        hw.lcd.setBlendConfig(0, 0, 0, 0)
        hw.lcd.setBlendTargetA(0, 0, 0, 0, 0)
        hw.lcd.setBlendTargetB(0, 0, 0, 0, 0)
        hw.lcd.setBlendBackdropA(0)
        hw.lcd.setBlendBackdropB(0)
    }

    private fun finishBattle() {
        standingScreen.close()
        setDefaultColorEffects()
        battleMainLoop.endEkrBattleDeamon()
        battleMainLoop.ekrBattleDeamonDestructor()
        dispatcher.endBattle()
        fighters.levelUp.reset()
        fighters.clear()
        restoreMapDisplay()
        phase = PHASE_IDLE
        phaseTimer = 0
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
            putAnimSprites(oam, oamBytes, oamOff, x, y, oam2Base, scratch)
        }

        /** [putBanimOam] for any attr2 base (`anim->oam2Base`). */
        internal fun putAnimSprites(
            oam: OamBuffer,
            oamBytes: ByteArray,
            oamOff: Int,
            x: Int,
            y: Int,
            oam2Base: Int,
            scratch: ShortArray,
        ) {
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

        private const val VSYNC_TREE = 0
        private const val LAST_SPRITE_LAYER_HEAD = 0x0D
        private const val PHASE_IDLE = 0
        private const val PHASE_ENTRY = 1
        private const val PHASE_ACTIVE = 2
        private const val PHASE_ENDING = 3

        private const val STAND_FRAMES = 14

        /** Longer than any fight: stops a script that never releases its wait. */
        private const val PLAY_MAX_FRAMES = 1800

        private const val OFF_MAX_HP = 0x12
        private const val OFF_CUR_HP = 0x13
        private const val DISTANCE_FAR = 1
        private const val DISTANCE_FARFAR = 2
        private const val BG_PAL_COLORS = 0xA0
    }
}
