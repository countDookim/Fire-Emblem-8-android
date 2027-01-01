package fe8.game.bm

import fe8.game.RomView
import gbafe.anim.Anim
import gbafe.anim.AnimPool
import gbafe.anim.AnimRenderer
import gbafe.anim.ScriptReader
import gbafe.anim.updateAll
import gbafe.render.BgHardware

/**
 * The way into and out of the full-screen battle screen. Coming in, a window closes on the two
 * units while the map darkens, the units grow into the fighters over a turning platform, and the
 * platform, gauge and name boxes slide in. Going out runs the other way, and a window opens back
 * onto the map.
 *
 * [EkrBattleStarting], [EkrBattleEnding], [EkrBattleAppear], [EkrUnitKakudai] and [EkrBaseKaiten]
 * keep the timing; this class does what they ask of the screen. Call [step] once a frame while
 * the screen opens or closes.
 *
 * The frames the console loses loading graphics are not reproduced. Only a fight between
 * adjacent units zooms: the ranged platforms are not ported (`BUG-dev13c7`). A unit-colour
 * background (`gBanimBG`) is neither faded in nor out.
 *
 * Spec: `src/banim-ekrbattlestarting.c`, `src/banim-ekrbattleending.c`,
 * `src/banim-ekrbattleintro.c`.
 */
internal class BattleTransition(
    private val rom: RomView,
    private val hw: BgHardware,
    private val painter: BattleSprites,
    private val prep: BanimPrepare,
    private val screen: BattleStandingScreen,
    private val fighters: BattleFighters,
    private val host: Host,
) {
    /** What the transition asks of the battle's owner. */
    interface Host {
        /** `BMapDispSuspend` and `EndAllMus`. */
        fun suspendMap()

        /** The battle screen takes the display over (`InitBattleScreen`). */
        fun openScreen()

        /** `NewEkrBattle`. */
        fun startBattle()

        /** The map's graphics and display again, under the window that is still shut. */
        fun restoreMap()
    }

    private val starting = EkrBattleStarting(StartingEnv(), StartingHooks())
    private val ending = EkrBattleEnding(EndingEnv(), EndingHooks())
    private val appear = EkrBattleAppear(hooks = AppearHooks())
    private val zoom = EkrUnitKakudai(rom, ZoomEnv(), ZoomHooks())
    private val base = EkrBaseKaiten(rom, BaseEnv(), BaseHooks())

    /** The turning platform's own anim, the only one up while it is. */
    private val basePool = AnimPool()
    private var baseAnim: Anim? = null
    private val baseReader = ScriptReader { rom.u32(it) }
    private val baseDisplay: (Anim) -> Unit = { drawBase(it) }
    private val baseSort: () -> Unit = { basePool.sort() }

    private var closing = false

    /** Frames to wait before the procs just started take their first run. */
    private var wait = 0

    /** This frame only finishes the screen setup, as on the console, where it overruns. */
    private var spilling = false

    private val valid = BooleanArray(2)

    /** The sprite list each side grows from, and its scaled copy. */
    private val zoomSource = arrayOf(ArrayList<AnimRenderer.SpriteEntry>(), ArrayList())
    private val zoomAt = IntArray(2)
    private val scaled = IntArray((MAX_ENTRIES + 4) * 5)
    private val scaledBytes = ByteArray((MAX_ENTRIES + 4) * ENTRY_BYTES)

    /** The closing of the screen has run its last command. */
    val isClosed: Boolean
        get() = closing && ending.callback == null &&
            ending.cursor == EkrBattleEnding.Callback.C_8056484.cursor

    /** `NewEkrBattleStarting`. */
    fun open() {
        closing = false
        spilling = false
        wait = 0
        zoomAt.fill(0)
        basePool.clearAll()
        baseAnim = null
        starting.start()
    }

    /** `NewEkrbattleending`. */
    fun close() {
        closing = true
        spilling = false
        wait = 0
        zoomAt.fill(0)
        ending.start()
    }

    /** `NewEkrNamewinAppear(2, 7, 0)`: the name boxes slide off. */
    fun slideNameBoxesOut() {
        appear.namewinAppear.start(2, NAMEWIN_EXIT_FRAMES, 0)
    }

    /** One run of the transition's procs (`PROC_TREE_3`). */
    fun step() {
        // Older than the ending and its procs, so it runs first.
        if (appear.namewinAppear.isRunning()) appear.namewinAppear.runStep()
        if (closing) {
            if (!ending.ended) ending.runStep()
        } else if (!starting.ended) {
            starting.runStep()
        }
        spilling = !closing && wait == 1
        if (wait > 0) {
            wait--
            return
        }
        if (zoom.cursor != 0 && !zoom.ended) zoom.runStep()
        if (base.cursor != 0 && !base.ended) base.runStep()
        if (appear.windowAppear.cursor != 0 && !appear.windowAppear.ended) {
            appear.windowAppear.runStep()
        }
        if (appear.baseAppear.cursor != 0 && !appear.baseAppear.ended) appear.baseAppear.runStep()
    }

    /** `AnimUpdateAll` for the turning platform. */
    fun updateAnims() {
        if (!spilling) {
            basePool.updateAll(baseReader, baseDisplay, baseSort)
        } else {
            baseAnim?.let { drawBase(it) }
        }
    }

    private fun EkrBattleAppear.EkrNamewinAppear.isRunning(): Boolean = cursor != 0 && !ended

    private fun isAdjacent(): Boolean = prep.distanceType == BanimInit.EKR_DISTANCE_CLOSE

    private fun validSides(): BooleanArray {
        for (side in 0..1) valid[side] = fighters.isValid(side)
        return valid
    }

    private fun drawBase(anim: Anim) {
        if (anim.pSpriteData < RomView.ROM_BASE) return
        painter.display(
            rom.wholeRomBytes(),
            anim.pSpriteData - RomView.ROM_BASE,
            anim.xPosition,
            anim.yPosition,
            anim.oamBase,
            anim.oam2Base,
        )
    }

    /** Reads the list of [side] that starts at [address], up to and with its terminator. */
    private fun readZoomSource(side: Int, address: Int) {
        val bytes = fighters.spriteLists(side)
        var at = address - fighters.spriteBase(side)
        val list = zoomSource[side]
        list.clear()
        fun half(offset: Int) =
            (bytes[at + offset].toInt() and 0xFF) or (bytes[at + offset + 1].toInt() shl 8)
        while (list.size < MAX_ENTRIES && at + ENTRY_BYTES <= bytes.size) {
            val header = (half(0) and 0xFFFF) or (half(2) shl 16)
            list += AnimRenderer.SpriteEntry(
                header = header,
                word1 = half(4).toShort(),
                word2 = half(6).toShort(),
                word3 = half(8).toShort(),
                word4 = half(10).toShort(),
            )
            if (header == 1) break
            at += ENTRY_BYTES
        }
        zoomAt[side] = address
    }

    private fun writeScaled(count: Int) {
        scaledBytes.fill(0)
        var at = 0
        for (entry in 0 until count) {
            val from = entry * 5
            at = put(at, scaled[from])
            at = put(at, scaled[from] ushr 16)
            for (word in 1..4) at = put(at, scaled[from + word])
        }
    }

    private fun put(at: Int, value: Int): Int {
        scaledBytes[at] = value.toByte()
        scaledBytes[at + 1] = (value shr 8).toByte()
        return at + 2
    }

    private inner class StartingEnv : EkrBattleStarting.Env {
        override val bmLocation: IntArray get() = prep.bmLocation
        override val distanceType: Int get() = prep.distanceType
        override val banimValid: BooleanArray get() = validSides()
    }

    private inner class StartingHooks : EkrBattleStarting.Hooks {
        override fun clearBg2Tilemap() {
            hw.fill(hw.mapBuffer(2), 0)
            hw.enableBgSyncByMask(1 shl 2)
        }

        override fun setBlendConfig(effect: Int, a: Int, b: Int, y: Int) {
            hw.lcd.setBlendConfig(effect, a, b, y)
        }

        override fun setBlendTargetA(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int) {
            hw.lcd.setBlendTargetA(bg0, bg1, bg2, bg3, obj)
        }

        override fun setWinEnable(win0: Int, win1: Int, objWin: Int) {
            hw.lcd.setWinEnable(win0, win1, objWin)
        }

        override fun setWin0Box(left: Int, top: Int, right: Int, bottom: Int) {
            hw.lcd.setWin0Box(left, top, right, bottom)
        }

        override fun setWin0Layers(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int) {
            hw.lcd.setWin0Layers(bg0, bg1, bg2, bg3, obj)
        }

        override fun setWOutLayers(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int) {
            hw.lcd.setWOutLayers(bg0, bg1, bg2, bg3, obj)
        }

        override fun setWinEnableBlend(win0: Int, wout: Int) {
            setWindowBlend(win0, wout)
        }

        override fun initOam(lo: Int) {
            painter.clearObjects()
        }

        override fun bmapDispSuspend() {
            host.suspendMap()
        }

        override fun efxPalBlackInOut(line: Int, length: Int, ref: Int) {
            EfxUtils.efxPalBlackInOut(hw.palette, line, length, ref)
        }

        override fun enablePaletteSync() {
            hw.enablePaletteSync()
        }

        override fun efxClearScreenFx() {
            host.openScreen()
        }

        override fun newEkrUnitKakudai(arg: Int) {
            wait = OPENING_WAIT
            if (isAdjacent()) zoom.start(arg)
        }

        override fun newEkrBaseKaiten(arg: Int) {
            if (isAdjacent()) base.start(arg)
        }

        override fun newEkrWindowAppear(arg: Int, duration: Int) {
            appear.windowAppear.start(arg, duration)
        }

        override fun newEkrNamewinAppear(arg: Int, duration: Int, delay: Int) {
            appear.namewinAppear.start(arg, duration, delay)
        }

        override fun newEkrBaseAppear(arg: Int, duration: Int) {
            appear.baseAppear.start(arg, duration)
        }

        override fun newEkrBattle() {
            // The name boxes would take their last step after this one.
            screen.settleNameBoxes(true)
            host.startBattle()
        }
    }

    private inner class EndingEnv : EkrBattleEnding.Env {
        /** The unit-colour background is not faded out, so the ordinary way out is taken. */
        override val banimBg: Int get() = 0
        override val bmLocation: IntArray get() = prep.bmLocation
    }

    private inner class EndingHooks : EkrBattleEnding.Hooks {
        override fun animClearAll() {
            fighters.clear()
        }

        override fun newEkrUnitKakudai(arg: Int) {
            wait = CLOSING_WAIT
            if (isAdjacent()) zoom.start(arg) else fighters.effects.status.end()
        }

        override fun newEkrBaseKaiten(arg: Int) {
            if (isAdjacent()) base.start(arg)
        }

        override fun newEkrWindowAppear(arg: Int, duration: Int) {
            appear.windowAppear.start(arg, duration)
        }

        override fun newEkrBaseAppear(arg: Int, duration: Int) {
            appear.baseAppear.start(arg, duration)
        }

        override fun endEkrGauge() {
            screen.endGauge()
            hw.fill(hw.mapBuffer(0), 0)
            hw.enableBgSyncByMask(1 shl 0)
        }

        override fun initBmBgLayers() {
            for (bg in 0..3) hw.lcd.bgCnt[bg] = (hw.lcd.bgCnt[bg] and 3.inv()) or bg
        }

        override fun setWinEnable(win0: Int, win1: Int, objWin: Int) {
            hw.lcd.setWinEnable(win0, win1, objWin)
        }

        override fun setWin0Box(left: Int, top: Int, right: Int, bottom: Int) {
            hw.lcd.setWin0Box(left, top, right, bottom)
        }

        override fun setWin0Layers(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int) {
            hw.lcd.setWin0Layers(bg0, bg1, bg2, bg3, obj)
        }

        override fun setWOutLayers(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int) {
            hw.lcd.setWOutLayers(bg0, bg1, bg2, bg3, obj)
        }

        override fun bmapDispResumeFromBattleDelayed() {
            host.restoreMap()
            // Restoring the map's display drops the window it opens through.
            hw.lcd.setWinEnable(1, 0, 0)
        }

        override fun setBlendConfig(effect: Int, a: Int, b: Int, y: Int) {
            hw.lcd.setBlendConfig(effect, a, b, y)
        }

        override fun setBlendTargetA(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int) {
            hw.lcd.setBlendTargetA(bg0, bg1, bg2, bg3, obj)
        }

        override fun setWinEnableBlend(win0: Int, wout: Int) {
            setWindowBlend(win0, wout)
        }

        override fun clearBg2Tilemap() {
            hw.fill(hw.mapBuffer(2), 0)
            hw.enableBgSyncByMask(1 shl 2)
        }

        override fun enablePaletteSync() {
            hw.enablePaletteSync()
        }

        override fun refreshBMapDisplayFromBattle() {
            hw.lcd.setWinEnable(0, 0, 0)
            hw.lcd.setBlendConfig(0, 0x10, 0, 0)
            hw.lcd.setBlendTargetA(0, 0, 0, 0, 0)
            hw.lcd.setBlendTargetB(0, 0, 0, 0, 0)
            hw.lcd.setBlendBackdropB(0)
        }
    }

    private fun setWindowBlend(win0: Int, wout: Int) {
        hw.lcd.setWincntBit(WIN0_BLEND_BIT, win0 != 0)
        hw.lcd.setWincntBit(WOUT_BLEND_BIT, wout != 0)
    }

    private inner class AppearHooks : EkrBattleAppear.Hooks {
        override fun ekrGaugeClr323A(x: Int, y: Int) = screen.moveGauge(x, y)
        override fun ekrGaugeClrInitFlag() = screen.settleGauge(false)
        override fun ekrGaugeSetInitFlag() = screen.settleGauge(true)
        override fun ekrDispUpSetPositionUnsync(x: Int, y: Int) = screen.moveNameBoxes(x, y)
        override fun unsyncEkrDispUp() = screen.settleNameBoxes(false)
        override fun syncEkrDispUp() = screen.settleNameBoxes(true)
        override fun endEkrDispUp() = screen.endNameBoxes()
        override fun bgSetPosition(bg: Int, x: Int, y: Int) = hw.lcd.setBgPosition(bg, x, y)
    }

    private inner class ZoomEnv : EkrUnitKakudai.Env {
        override val bmLocation: IntArray get() = prep.bmLocation
        override val distanceType: Int get() = prep.distanceType
        override val banimValid: BooleanArray get() = validSides()
        override val battleEndFlag: Int get() = if (closing) 1 else 0
        override fun oamPoolBase(side: Int): Int = fighters.spriteBase(side)
        override fun banimModeOffset(side: Int, frontMode: Int): Int =
            fighters.modeOffset(side, frontMode)
        override fun banimModeImg(side: Int, modeOffset: Int): Int =
            fighters.modeWord(side, modeOffset + 4)
        override fun banimModeOamOffset(side: Int, modeOffset: Int): Int =
            fighters.modeWord(side, modeOffset + 8)
    }

    private inner class ZoomHooks : EkrUnitKakudai.Hooks {
        override fun deleteEachEfxStatusUnit() = fighters.effects.status.end()

        /** The sheets go straight to where `RegisterDataMove` takes them. */
        override fun lz77UnCompWram(target: Int, src: Int) {
            if (target > EkrUnitKakudai.SHEET_RIGHT || src < RomView.ROM_BASE) return
            rom.decompressInto(src, hw.vram, ZOOM_VRAM + target * SHEET_BYTES)
        }

        override fun banimUpdateSpriteRotScale(
            oamPtr: Int,
            xScale: Int,
            yScale: Int,
            affineSlot: Int,
        ) {
            if (zoomAt[affineSlot] != oamPtr) readZoomSource(affineSlot, oamPtr)
            val count = EfxUtils.banimUpdateSpriteRotScaleInto(
                zoomSource[affineSlot], xScale, yScale, scaled,
            )
            writeScaled(count)
        }

        override fun animDisplay(x: Int, y: Int, state2: Int, oam2Base: Int, oamBase: Int) {
            painter.display(scaledBytes, 0, x, y, oamBase, oam2Base)
        }
    }

    private inner class BaseEnv : EkrBaseKaiten.Env {
        override val bmLocation: IntArray get() = prep.bmLocation
        override val distanceType: Int get() = prep.distanceType
    }

    private inner class BaseHooks : EkrBaseKaiten.Hooks {
        override fun setBlendConfig(effect: Int, a: Int, b: Int, y: Int) {
            hw.lcd.setBlendConfig(effect, a, b, y)
        }

        override fun setBlendTargetA(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int) {
            hw.lcd.setBlendTargetA(bg0, bg1, bg2, bg3, obj)
        }

        override fun setBlendTargetB(bg0: Int, bg1: Int, bg2: Int, bg3: Int, obj: Int) {
            hw.lcd.setBlendTargetB(bg0, bg1, bg2, bg3, obj)
        }

        override fun setBlendTarget2Backdrop(on: Int) {
            hw.lcd.setBlendBackdropB(on)
        }

        override fun lz77UnCompVram(src: Int, dst: Int) {
            rom.decompressInto(src, hw.vram, dst - VRAM_BASE)
        }

        override fun cpuFastCopyPalette(src: Int, palBank: Int, words: Int) {
            for (i in 0 until 16) {
                hw.palette[OBJ_PALETTE + palBank * 16 + i] = rom.u16(src + i * 2).toShort()
            }
        }

        override fun enablePaletteSync() {
            hw.enablePaletteSync()
        }

        override fun animCreate(
            script: Int,
            displayPriority: Int,
            oam2Base: Int,
            oamBaseFlag: Int,
            x: Int,
            y: Int,
        ) {
            basePool.clearAll()
            val anim = checkNotNull(basePool.create(script, displayPriority))
            anim.oam2Base = oam2Base
            anim.oamBase = anim.oamBase or oamBaseFlag
            anim.xPosition = x
            anim.yPosition = y
            anim.pSpriteData = 0
            baseAnim = anim
        }

        override fun setAnimPosition(x: Int, y: Int) {
            val anim = baseAnim ?: return
            anim.xPosition = x
            anim.yPosition = y
        }

        override fun animDelete() {
            val anim = baseAnim ?: return
            basePool.delete(anim)
            baseAnim = null
        }
    }

    private companion object {
        /** The step that starts the procs and the one the screen setup spills into. */
        const val OPENING_WAIT = 2
        const val CLOSING_WAIT = 1
        const val NAMEWIN_EXIT_FRAMES = 7

        const val VRAM_BASE = 0x06000000

        /** `OBJ_VRAM1`, and the size of one side's sheet in it. */
        const val ZOOM_VRAM = 0x14000
        const val SHEET_BYTES = 0x2000
        const val OBJ_PALETTE = 0x100

        const val WIN0_BLEND_BIT = 5
        const val WOUT_BLEND_BIT = 21

        const val ENTRY_BYTES = 12

        /** The entries of a sprite list the zoom reads (`sprite_data[0x40]`). */
        const val MAX_ENTRIES = 0x3C
    }
}
