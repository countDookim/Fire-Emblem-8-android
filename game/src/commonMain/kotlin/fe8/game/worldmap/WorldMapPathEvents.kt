package fe8.game.worldmap

import fe8.game.event.EventConst.EVC_ADVANCE_CONTINUE
import fe8.game.event.EventConst.EVC_ADVANCE_YIELD
import fe8.game.event.EventConst.EVC_STOP_YIELD
import fe8.game.event.EventConst.EV_STATE_SKIPPING
import fe8.game.event.EventEngine
import fe8.game.event.EventEngineProc
import fe8.game.event.EventHandler
import fe8.game.event.ScriptMemory

/**
 * World map path and story-node event commands `Event90..Event9B` (`src/eventscr_gmap.c`),
 * used by chapter beginning events such as `EventScrWM_Ch2_Beginning` and
 * `EventScrWM_Ch3_Beginning` to reveal the next destination node and draw the connecting road.
 *
 * Spec: `src/eventscr_gmap.c`.
 *
 * @param memory script word memory for reading command arguments
 * @param gmData `gGMData` node states and open paths
 * @param pathData `gWMPathData` endpoint lookup
 * @param path [WorldMapPath] helper for `AddGmPath`, `AddAndDrawGmPath`, and `ResetGmStoryNode`
 * @param links shared `GmNodeLinks` table rebuilt when open paths change
 * @param nodes `gWMNodeData` for `WMLoc_GetNextLocId`
 * @param chapterModeIndex `gPlaySt.chapterModeIndex`
 * @param checkFlag `CheckFlag` predicate for conditional next-node lookup
 * @param gmIcon active [GmNodeIconDisplayProc] provider
 * @param beginRouteTransition starts `MapRoute_BeginRouteTransition(gmroute, frames)`
 * @param markRouteDirty sets `GM_SCREEN->gmroute->flags |= 3`
 * @param startGmBaseEntry starts the node-reveal animation (`StartGmBaseEntry(nodeId, 0, NULL)`)
 * @param endGmBaseEntry stops any running node-reveal animation (`EndGmBaseEntry()`)
 * @param gmBaseEntryExists whether a node-reveal animation is running (`GmBaseEntryExists()`)
 */
public class WorldMapPathEvents(
    private val memory: ScriptMemory,
    private val gmData: GmData,
    private val pathData: WmPathData,
    private val path: WorldMapPath,
    private val links: GmNodeLinks,
    private val nodes: WmNodeData,
    private val chapterModeIndex: () -> Int,
    private val checkFlag: (Int) -> Boolean,
    private val gmIcon: () -> GmNodeIconDisplayProc?,
    private val beginRouteTransition: (frames: Int) -> Unit,
    private val markRouteDirty: () -> Unit,
    private val startGmBaseEntry: (nodeId: Int) -> Unit,
    private val endGmBaseEntry: () -> Unit,
    private val gmBaseEntryExists: () -> Boolean,
) {
    /** Registers `0x90..0x9B` on [engine]. */
    public fun registerOn(engine: EventEngine) {
        engine.register(0x90, event90WmAddPathDisplayed)
        engine.register(0x91, event91WmAddPath)
        engine.register(0x92, event92WmRemovePath)
        engine.register(0x93, event93WmEnableNode)
        engine.register(0x94, event94WmDisableNode)
        engine.register(0x95, event95WmEnableNodeDisplayed)
        engine.register(0x96, event96WmEnablePathTargetDisplayed)
        engine.register(0x97, event97WmInitNextStoryNode)
        engine.register(0x98, event98WmSetNextStoryNodePath)
        engine.register(0x99, event99GmNodeDisplayWait)
        engine.register(0x9A, event9AWmSetStoryNodeSilent)
        engine.register(0x9B, event9BWmSetNextStoryNodeSilentNoFlag)
    }

    /** `Event90_WmAddPathDisplayed` (`WM_DRAWPATH`): opens and fades in a world map road. */
    public val event90WmAddPathDisplayed: EventHandler = EventHandler { proc ->
        val pathId = arg32(proc)
        if (isSkipping(proc)) {
            path.addAndDrawGmPath(pathId, 0, links, beginRouteTransition)
            EVC_ADVANCE_CONTINUE
        } else {
            path.addAndDrawGmPath(pathId, DEFAULT_PATH_FADE_FRAMES, links, beginRouteTransition)
            EVC_ADVANCE_YIELD
        }
    }

    /** `Event91_WmAddPath` (`WM_DRAWPATH2`): opens a road immediately without transition. */
    public val event91WmAddPath: EventHandler = EventHandler { proc ->
        val pathId = arg32(proc)
        path.addGmPath(pathId, links)
        markRouteDirty()
        EVC_ADVANCE_CONTINUE
    }

    /** `Event92_WmRemovePath` (`WM_REMOVEPATH`): removes an open road and refreshes links. */
    public val event92WmRemovePath: EventHandler = EventHandler { proc ->
        val pathId = arg32(proc)
        removeGmPath(pathId)
        markRouteDirty()
        EVC_ADVANCE_CONTINUE
    }

    /** `Event93_WmEnableNode` (`WM_LOADLOCATION2`): marks a node valid immediately. */
    public val event93WmEnableNode: EventHandler = EventHandler { proc ->
        val nodeId = arg32(proc)
        gmData.setNodeState(nodeId, gmData.nodeState(nodeId) or NODE_VALID)
        EVC_ADVANCE_CONTINUE
    }

    /** `Event94_WmDisableNode` (`WM_REMOVELOCATION`): clears a node's valid flag. */
    public val event94WmDisableNode: EventHandler = EventHandler { proc ->
        val nodeId = arg32(proc)
        gmData.setNodeState(nodeId, gmData.nodeState(nodeId) and NODE_VALID.inv())
        EVC_ADVANCE_CONTINUE
    }

    /** `Event95_WmEnableNodeDisplayed` (`WM_LOADLOCATION3`): reveals a node with fade-in. */
    public val event95WmEnableNodeDisplayed: EventHandler = EventHandler { proc ->
        val nodeId = arg32(proc)
        if (isSkipping(proc)) {
            gmData.setNodeState(nodeId, gmData.nodeState(nodeId) or NODE_VALID)
        } else if (gmData.nodeState(nodeId) and NODE_VALID == 0) {
            startGmBaseEntry(nodeId)
        }
        EVC_ADVANCE_CONTINUE
    }

    /** `Event96_WmEnablePathTargetDisplayed`: reveals the first unvisited endpoint of a path. */
    public val event96WmEnablePathTargetDisplayed: EventHandler = EventHandler { proc ->
        val nodeId = firstInvalidPathNode(arg32(proc)) ?: return@EventHandler EVC_ADVANCE_CONTINUE
        if (isSkipping(proc)) {
            gmData.setNodeState(nodeId, gmData.nodeState(nodeId) or NODE_VALID)
        } else {
            startGmBaseEntry(nodeId)
        }
        EVC_ADVANCE_CONTINUE
    }

    /**
     * `Event97_WmInitNextStoryNode` (`WM_CREATENEXTDESTINATION`): reveals the next chapter node
     * following `gGMData.current_node` and marks it as the active story destination.
     */
    public val event97WmInitNextStoryNode: EventHandler = EventHandler { proc ->
        val nodeId = nodes.nextLocId(gmData.currentNode, chapterModeIndex(), checkFlag)
        if (nodeId < 0) return@EventHandler EVC_ADVANCE_CONTINUE
        if (isSkipping(proc)) {
            path.resetGmStoryNode()
            gmData.setNodeState(nodeId, gmData.nodeState(nodeId) or NODE_VALID or NODE_STORY)
            setMergeNextNode(nodeId)
        } else if (gmData.nodeState(nodeId) and NODE_VALID == 0) {
            startGmBaseEntry(nodeId)
            path.resetGmStoryNode()
            gmData.setNodeState(nodeId, gmData.nodeState(nodeId) or NODE_STORY)
        }
        EVC_ADVANCE_CONTINUE
    }

    /** `Event98_WmSetNextStoryNodePath`: sets the next story node from a path's new endpoint. */
    public val event98WmSetNextStoryNodePath: EventHandler = EventHandler { proc ->
        val nodeId = firstInvalidPathNode(arg32(proc)) ?: return@EventHandler EVC_ADVANCE_CONTINUE
        if (isSkipping(proc)) {
            gmData.setNodeState(nodeId, gmData.nodeState(nodeId) or NODE_VALID or NODE_STORY)
            setMergeNextNode(nodeId)
        } else {
            startGmBaseEntry(nodeId)
            path.resetGmStoryNode()
            gmData.setNodeState(nodeId, gmData.nodeState(nodeId) or NODE_STORY)
        }
        EVC_ADVANCE_CONTINUE
    }

    /**
     * `Event99_GmNodeDisplayWait` (`WM_WAITFORFX`): stalls event execution until the node reveal
     * animation finishes, or ends it immediately when skipping.
     */
    public val event99GmNodeDisplayWait: EventHandler = EventHandler { proc ->
        if (isSkipping(proc)) {
            if (gmBaseEntryExists()) endGmBaseEntry()
            EVC_ADVANCE_CONTINUE
        } else if (!gmBaseEntryExists()) {
            EVC_ADVANCE_YIELD
        } else {
            EVC_STOP_YIELD
        }
    }

    /** `Event9A_WmSetStoryNodeSilent` (`WM_SETDESTINATION`): marks a story node without fade-in. */
    public val event9AWmSetStoryNodeSilent: EventHandler = EventHandler { proc ->
        val nodeId = arg32(proc)
        gmData.setNodeState(nodeId, gmData.nodeState(nodeId) or NODE_STORY)
        setMergeNextNode(nodeId)
        if (isSkipping(proc)) EVC_ADVANCE_CONTINUE else EVC_ADVANCE_YIELD
    }

    /** `Event9B_WmSetNextStoryNodeSilentNoFlag`: sets the story bit without moving the flag. */
    public val event9BWmSetNextStoryNodeSilentNoFlag: EventHandler = EventHandler { proc ->
        val nodeId = arg32(proc)
        gmData.setNodeState(nodeId, gmData.nodeState(nodeId) or NODE_STORY)
        EVC_ADVANCE_CONTINUE
    }

    private fun removeGmPath(pathId: Int) {
        val len = gmData.openPathsLength
        if (len <= 0) return
        if (pathId < 0) {
            gmData.openPathsLength = len - 1
            gmData.setOpenPath(len - 1, 0xFF)
            path.refreshGmNodeLinks(links)
            return
        }
        for (i in 0 until len) {
            if (gmData.openPath(i) != pathId) continue
            for (j in i until len - 1) {
                gmData.setOpenPath(j, gmData.openPath(j + 1))
            }
            gmData.openPathsLength = len - 1
            gmData.setOpenPath(len - 1, 0xFF)
            path.refreshGmNodeLinks(links)
            return
        }
    }

    private fun firstInvalidPathNode(pathId: Int): Int? {
        for (i in 0 until 2) {
            val nodeId = pathData.node(pathId, i)
            if (gmData.nodeState(nodeId) and NODE_VALID == 0) return nodeId
        }
        return null
    }

    private fun setMergeNextNode(nodeId: Int) {
        gmIcon()?.let { icon ->
            icon.nodeId = nodeId
            icon.mergeNextNode = true
        }
    }

    private fun isSkipping(proc: EventEngineProc): Boolean =
        proc.evStateBits and EV_STATE_SKIPPING != 0

    private fun arg32(proc: EventEngineProc): Int =
        memory.u16(proc.pEventCurrent + 4) or (memory.u16(proc.pEventCurrent + 6) shl 16)

    private companion object {
        const val NODE_VALID = 1
        const val NODE_STORY = 2
        const val DEFAULT_PATH_FADE_FRAMES = 0x1E
    }
}
