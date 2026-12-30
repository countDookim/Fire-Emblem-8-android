package fe8.game.worldmap

import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcFunc
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts.call
import gbafe.proc.ProcScripts.end
import gbafe.proc.ProcScripts.mark
import gbafe.proc.ProcScripts.name
import gbafe.proc.ProcScripts.repeat
import gbafe.proc.ProcScripts.setEndCb
import gbafe.proc.ProcScripts.yield
import gbafe.render.BgHardware

/**
 * State of `gProcScr_GmapBaseEntry` (`struct GmapBaseEntryProc`, `src/worldmap_entry.c`):
 * fades a newly unlocked world map node icon in while saving and restoring the blend registers.
 */
public class GmapBaseEntryProc {
    /** Node id being revealed (`unk_29`, +0x29). */
    public var nodeId: Int = 0

    /** Fade speed mode (`unk_2a`, +0x2A): 0 = step 1 every 2 frames, 1 = step 2 every frame. */
    public var speedMode: Int = 0

    /** Reload value for [frameDelay] (`unk_2b`, +0x2B). */
    public var frameDelayMax: Int = 0

    /** Frames remaining before the next blend increment (`unk_2c`, +0x2C). */
    public var frameDelay: Int = 0

    /** Current EVA blend coefficient from 0..0x10 (`unk_2d`, +0x2D). */
    public var blendEva: Int = 0

    /** Saved `BLDCNT` register (`unk_30.blendCnt`). */
    public var savedBldCnt: Int = 0

    /** Saved `BLDALPHA` coefficient A (`unk_30.blendCoeffA`). */
    public var savedCoeffA: Int = 0

    /** Saved `BLDALPHA` coefficient B (`unk_30.blendCoeffB`). */
    public var savedCoeffB: Int = 0

    /** Saved `BLDY` value (`unk_30.blendY`). */
    public var savedBlendY: Int = 0
}

/**
 * Reveals a world map node icon with a blend ramp (`src/worldmap_entry.c: StartGmBaseEntry`,
 * `EndGmBaseEntry`, `GmBaseEntryExists`, `gProcScr_GmapBaseEntry`).
 *
 * Spec: `src/worldmap_entry.c`.
 *
 * @param engine the proc scheduler
 * @param hardware LCD blend registers
 * @param gmData `gGMData` node states
 * @param gmIcon active [GmNodeIconDisplayProc] provider, or null when no world map main proc runs
 * @param onEffectStart optional hook fired when the reveal effect starts (`StartGmapEffect`)
 * @param onEffectEnd optional hook fired when the reveal proc ends (`EndGmapEffect`)
 */
public class WorldMapBaseEntry(
    private val engine: ProcEngine,
    private val hardware: BgHardware,
    private val gmData: GmData,
    private val gmIcon: () -> GmNodeIconDisplayProc?,
    private val onEffectStart: (nodeId: Int) -> Unit = {},
    private val onEffectEnd: () -> Unit = {},
) {
    /** `gProcScr_GmapBaseEntry` (`PROC_MARK_WMSTUFF`). */
    public val script: ProcScript = ProcScript(
        "gProcScr_GmapBaseEntry",
        listOf(
            name("Gmap Base Entry"),
            mark(PROC_MARK_WMSTUFF),
            setEndCb(ProcFunc { onEnd(it.state as GmapBaseEntryProc) }),
            call(ProcFunc { init(it.state as GmapBaseEntryProc) }),
            yield(),
            call(ProcFunc { onEffectStart((it.state as GmapBaseEntryProc).nodeId) }),
            yield(),
            call(ProcFunc { startRamp(it.state as GmapBaseEntryProc) }),
            repeat(ProcFunc { stepRamp(it) }),
            end(),
        ),
    ) { GmapBaseEntryProc() }

    /**
     * Starts `gProcScr_GmapBaseEntry` for [nodeId] with speed [speedMode] (0 or 1).
     *
     * Spec: `src/worldmap_entry.c: StartGmBaseEntry`.
     */
    public fun startGmBaseEntry(nodeId: Int, speedMode: Int = 0, parent: Proc? = null): Proc? {
        val proc = if (parent != null) {
            engine.startBlocking(script, parent)
        } else {
            engine.start(script, TREE_3)
        } ?: return null
        val state = proc.state as GmapBaseEntryProc
        state.nodeId = nodeId
        state.speedMode = speedMode
        return proc
    }

    /**
     * Ends every running `gProcScr_GmapBaseEntry` proc.
     *
     * Spec: `src/worldmap_entry.c: EndGmBaseEntry`.
     */
    public fun endGmBaseEntry() {
        engine.endEach(script)
    }

    /**
     * Returns whether a `gProcScr_GmapBaseEntry` proc is currently running.
     *
     * Spec: `src/worldmap_entry.c: GmBaseEntryExists`.
     */
    public fun gmBaseEntryExists(): Boolean = engine.find(script) != null

    private fun init(proc: GmapBaseEntryProc) {
        val lcd = hardware.lcd
        proc.savedBldCnt = lcd.bldcnt
        proc.savedCoeffA = lcd.blendCoeffA
        proc.savedCoeffB = lcd.blendCoeffB
        proc.savedBlendY = lcd.blendY
        lcd.setBlendTargetA(0, 0, 0, 0, 0)
        lcd.setBlendTargetB(1, 1, 1, 1, 0)
        lcd.setBlendBackdropA(0)
        lcd.setBlendBackdropB(0)
    }

    private fun startRamp(proc: GmapBaseEntryProc) {
        val node = proc.nodeId
        gmData.setNodeState(node, gmData.nodeState(node) or NODE_VALID)
        gmIcon()?.let { icon ->
            icon.unk34 = icon.unk34 or (1 shl node)
            if (gmData.nodeState(node) and NODE_STORY != 0) {
                icon.nodeId = node
                icon.mergeNextNode = true
            }
        }
        hardware.lcd.setBlendConfig(0, 0, BLEND_MAX, 0)
        proc.frameDelayMax = if (proc.speedMode == 1) 1 else 2
        proc.frameDelay = proc.frameDelayMax
        proc.blendEva = 0
    }

    private fun stepRamp(proc: Proc) {
        val state = proc.state as GmapBaseEntryProc
        state.frameDelay--
        if (state.frameDelay > 0) return

        state.blendEva += if (state.speedMode == 1) 2 else 1
        if (state.blendEva < BLEND_MAX) {
            hardware.lcd.setBlendConfig(0, state.blendEva, BLEND_MAX - state.blendEva, 0)
            state.frameDelay = state.frameDelayMax
        } else {
            gmIcon()?.let { icon ->
                icon.unk34 = icon.unk34 and (1 shl state.nodeId).inv()
            }
            engine.breakProc(proc)
        }
    }

    private fun onEnd(proc: GmapBaseEntryProc) {
        val node = proc.nodeId
        gmIcon()?.let { icon ->
            icon.unk34 = icon.unk34 and (1 shl node).inv()
            if (gmData.nodeState(node) and NODE_STORY != 0) {
                icon.nodeId = node
                icon.mergeNextNode = true
            }
        }
        hardware.enablePaletteSync()
        gmData.setNodeState(node, gmData.nodeState(node) or NODE_VALID)
        onEffectEnd()
        val lcd = hardware.lcd
        lcd.bldcnt = proc.savedBldCnt
        lcd.blendCoeffA = proc.savedCoeffA
        lcd.blendCoeffB = proc.savedCoeffB
        lcd.blendY = proc.savedBlendY
    }

    private companion object {
        const val TREE_3 = 3
        const val PROC_MARK_WMSTUFF = 8
        const val NODE_VALID = 1
        const val NODE_STORY = 2
        const val BLEND_MAX = 0x10
    }
}
