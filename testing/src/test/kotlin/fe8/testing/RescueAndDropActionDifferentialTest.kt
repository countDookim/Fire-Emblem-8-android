package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.PlaySt
import fe8.game.bm.RescueActions
import fe8.game.bm.UnitTable
import gba.core.VerifiesPort
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-rescue-p1` and `C14-rescue-p2` against `ram_trace_ch1_rescue_drop`.
 */
class RescueAndDropActionDifferentialTest {
    private val assetsRoot: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))
    private val runDir: Path = assetsRoot.resolve("reference/out/ram_trace_ch1_rescue_drop")
    private val rom: RomView by lazy {
        RomView(listOf(0x08000000 to Files.readAllBytes(assetsRoot.resolve("baserom.gba"))))
    }

    private fun setup(): Triple<UnitTable, ActiveUnit, RescueActions> {
        val franz = Files.readAllBytes(runDir.resolve("franz.watch.bin"))
        val gilliam = Files.readAllBytes(runDir.resolve("gilliam.watch.bin"))
        val units = UnitTable(rom)
        System.arraycopy(franz, 0, units.bytes, units.unitOffset(3), 0x48)
        System.arraycopy(gilliam, 0, units.bytes, units.unitOffset(4), 0x48)
        val active = ActiveUnit().apply {
            unitId = 3
            action.subjectIndex = 3
            action.targetIndex = 4
        }
        return Triple(units, active, RescueActions(units, active, PlaySt().apply { faction = 0 }))
    }

    @Test
    @VerifiesPort(
        "CanUnitRescue",
        "UnitRescue",
        "RescueEffect",
        "RescueSelection_OnConstruction",
        "RescueSelection_OnChange",
        "RescueSelection_OnSelect",
    )
    fun rescueSelectAndUnitRescueMatchCapturedState() {
        val (units, active, rescue) = setup()
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        val rescueRet = calls.first { it.startsWith("call_RescueEffect_1_exit ") }
            .split(" ")[3].toInt(16)
        val log = mutableListOf<String>()
        rescue.hooks.getUnitAid = { 16 }
        rescue.hooks.getUnitCon = { 14 }
        rescue.hooks.makeRescueTargetList = { log += "rtargets:$it" }
        rescue.hooks.newTargetSelection = { log += "sel:${it.toString(16)}" }
        rescue.hooks.startSubtitleHelp = { log += "sub:${it.toString(16)}" }
        rescue.hooks.changeActiveUnitFacing = { x, y -> log += "face:$x,$y" }
        rescue.hooks.drawUnitInfoWindow = { log += "info:$it" }
        rescue.hooks.endTargetSelection = { log += "endSel" }
        rescue.hooks.fillBg2Zero = { log += "fillBg2" }
        rescue.hooks.enableBg2Sync = { log += "syncBg2" }
        rescue.hooks.resetTextFont = { log += "resetFont" }
        rescue.hooks.hideMoveRangeGraphics = { log += "hideRange" }
        rescue.hooks.ensureCameraOntoUnitMenu = { x, y -> log += "cam:$x,$y" }

        assertTrue(rescue.canUnitRescue(3, 4))
        assertEquals(rescueRet, rescue.rescueEffect())
        assertEquals(0x07, rescueRet)
        rescue.rescueSelectionOnConstruction()
        assertEquals(0, rescue.rescueSelectionOnChange(4, 7, 2))
        assertEquals(0x17, rescue.rescueSelectionOnSelect(4))
        assertEquals(RescueActions.UNIT_ACTION_RESCUE, active.action.unitActionType)
        assertEquals(0x19, rescue.genericSelectionBackToUm())
        assertTrue(log.contains("endSel"))
        assertTrue(log.contains("hideRange"))
        assertTrue(log.contains("rtargets:3"))
        assertTrue(log.contains("sub:875"))
        assertTrue(log.contains("info:4"))

        rescue.unitRescue(3, 4)
        // CanUnitRescue checks Aid >= Con only; verify negative case with insufficient Aid.
        rescue.hooks.getUnitAid = { 10 }
        assertFalse(rescue.canUnitRescue(3, 4))
        assertEquals(4, units.bytes[units.unitOffset(3) + 0x1B].toInt() and 0xFF)
        assertEquals(3, units.bytes[units.unitOffset(4) + 0x1B].toInt() and 0xFF)
        assertTrue((units.state(3) and RescueActions.US_RESCUING) != 0)
        assertTrue((units.state(4) and RescueActions.US_RESCUED) != 0)
    }

    @Test
    @VerifiesPort(
        "TryAddToDropTargetList",
        "MakeDropTargetList",
        "DropEffect",
        "DropSelection_OnConstruction",
        "DropSelection_OnSelect",
        "UnitDrop",
        "ActionRescue",
        "ActionDrop",
    )
    fun actionRescueAndActionDropMatchCapturedEndState() {
        val (units, active, rescue) = setup()
        val franzAll = Files.readAllBytes(runDir.resolve("franz.watch.bin"))
        val gilliamAll = Files.readAllBytes(runDir.resolve("gilliam.watch.bin"))
        val endBase = franzAll.size - 0x48
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))
        val dropRet = calls.first { it.startsWith("call_DropEffect_1_exit ") }
            .split(" ")[3].toInt(16)

        val dropped = mutableListOf<Pair<Int, Int>>()
        val log = mutableListOf<String>()
        rescue.hooks.getBmMapUnitAt = { _, _ -> 0 }
        rescue.hooks.canCrossTerrain = { _, _, _ -> true }
        rescue.hooks.addDropTarget = { x, y -> dropped += x to y }
        rescue.hooks.makeDropTargetList = { rescue.makeDropTargetList(it) }
        rescue.hooks.clearBg0Bg1 = { log += "clearBg" }
        rescue.hooks.newTargetSelection = { log += "sel:${it.toString(16)}" }
        rescue.hooks.startSubtitleHelp = { log += "sub:${it.toString(16)}" }
        rescue.hooks.tryRemoveUnitFromBallista = { log += "ballista:$it" }
        rescue.hooks.getSomeFacingDirection = { _, _, _, _ -> 3 }
        rescue.hooks.make6CKoido = { t, f, m -> log += "koido:$t,$f,$m" }
        rescue.hooks.hideUnitSprite = { log += "hide:$it" }
        rescue.hooks.unitFinalizeMovement = { log += "fin:$it" }
        rescue.hooks.startAfterDropAction = { log += "afterDrop:$it" }

        assertEquals(0, rescue.actionRescue())
        assertTrue(log.contains("hide:4"))
        assertTrue(log.contains("koido:4,3,0"))
        assertEquals(dropRet, rescue.dropEffect())
        assertEquals(0x17, dropRet)
        assertEquals(4, dropped.size)
        rescue.dropSelectionOnConstruction()
        assertTrue(log.contains("sub:876"))
        active.action.targetIndex = 0
        assertEquals(0x17, rescue.dropSelectionOnSelect(7, 2))
        assertEquals(RescueActions.UNIT_ACTION_DROP, active.action.unitActionType)
        assertEquals(4, active.action.targetIndex)

        assertEquals(0, rescue.actionDrop())
        assertEquals(0, units.bytes[units.unitOffset(3) + 0x1B].toInt() and 0xFF)
        assertEquals(0, units.bytes[units.unitOffset(4) + 0x1B].toInt() and 0xFF)
        assertEquals(
            gilliamAll[endBase + 0x10].toInt() and 0xFF,
            units.bytes[units.unitOffset(4) + 0x10].toInt() and 0xFF,
        )
        assertEquals(
            gilliamAll[endBase + 0x11].toInt() and 0xFF,
            units.bytes[units.unitOffset(4) + 0x11].toInt() and 0xFF,
        )
        assertTrue((units.state(4) and RescueActions.US_UNSELECTABLE) != 0)
        assertTrue(log.contains("fin:3"))
        assertTrue(log.contains("koido:4,3,2"))
        assertTrue(log.contains("afterDrop:4"))
    }
}
