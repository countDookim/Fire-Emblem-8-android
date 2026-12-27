package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.RescueActions
import fe8.game.bm.TakeGiveActions
import fe8.game.bm.UnitTable
import gba.core.VerifiesPort
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-transfer-p1` & `C14-transfer-p2` against `ram_trace_ch1_take_give`.
 */
class TakeAndGiveDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch1_take_give",
    )

    private fun loadUnitTable(fileName: String): UnitTable {
        val ewram = Files.readAllBytes(runDir.resolve(fileName))
        val units = UnitTable(RomView(emptyList()))
        units.loadFrom(ewram)
        return units
    }

    @Test
    @VerifiesPort(
        "UnitGive",
        "TakeEffect",
        "TakeSelection_OnInit",
        "TakeSelection_OnChange",
        "TakeSelection_OnSelect",
        "GiveEffect",
        "GiveSelection_OnInit",
        "GiveSelection_OnSelect",
    )
    fun matchesTakeAndGiveTransferCapture() {
        val entryUnits = loadUnitTable("call_UnitGive_1_entry.ewram.bin")
        val afterTakeRef = loadUnitTable("after_take.ewram.bin")
        val afterGiveRef = loadUnitTable("after_give.ewram.bin")
        val active = ActiveUnit()
        val rescue = RescueActions(entryUnits, active)
        val takeGive = TakeGiveActions(entryUnits, active, rescue)

        val log = mutableListOf<String>()
        takeGive.hooks.makeTakeTargetList = { log += "makeTake:$it" }
        takeGive.hooks.makeGiveTargetList = { log += "makeGive:$it" }
        takeGive.hooks.newTargetSelection = { log += "select:0x${it.toString(16)}" }
        takeGive.hooks.refreshUnitTakeRescueInfoWindows = { log += "takeWin" }
        takeGive.hooks.startUnitGiveInfoWindows = { log += "giveWin" }
        takeGive.hooks.startSubtitleHelp = { log += "help:0x${it.toString(16)}" }
        takeGive.hooks.changeActiveUnitFacing = { tx, ty -> log += "face:$tx,$ty" }
        takeGive.hooks.refreshUnitTakeInfoWindows = { log += "takeInfo:$it" }
        takeGive.hooks.unitFinalizeMovement = { log += "final:$it" }
        takeGive.hooks.makeUnitRescueTransferGraphics = { f, t -> log += "gfx:$f->$t" }

        // Take: Seth (1) takes Gilliam (4) from Franz (3)
        active.unitId = 1
        active.action.subjectIndex = 1
        assertEquals(0x07, takeGive.takeEffect())
        takeGive.takeSelectionOnInit()
        takeGive.takeSelectionOnChange(3, 7, 3)
        assertEquals(0x17, takeGive.takeSelectionOnSelect(3))
        assertEquals(TakeGiveActions.UNIT_ACTION_TAKE, active.action.unitActionType)
        assertEquals(3, active.action.targetIndex)
        assertEquals(
            afterTakeRef.bytes[afterTakeRef.unitOffset(1) + 0x1B],
            entryUnits.bytes[entryUnits.unitOffset(1) + 0x1B],
        )
        assertEquals(
            afterTakeRef.bytes[afterTakeRef.unitOffset(3) + 0x1B],
            entryUnits.bytes[entryUnits.unitOffset(3) + 0x1B],
        )
        assertEquals(
            afterTakeRef.bytes[afterTakeRef.unitOffset(4) + 0x1B],
            entryUnits.bytes[entryUnits.unitOffset(4) + 0x1B],
        )

        // Give: Seth (1) gives Gilliam (4) back to Franz (3)
        assertEquals(0x07, takeGive.giveEffect())
        takeGive.giveSelectionOnInit()
        assertEquals(0x17, takeGive.giveSelectionOnSelect(3))
        assertEquals(TakeGiveActions.UNIT_ACTION_GIVE, active.action.unitActionType)
        assertEquals(3, active.action.targetIndex)
        assertEquals(
            afterGiveRef.bytes[afterGiveRef.unitOffset(1) + 0x1B],
            entryUnits.bytes[entryUnits.unitOffset(1) + 0x1B],
        )
        assertEquals(
            afterGiveRef.bytes[afterGiveRef.unitOffset(3) + 0x1B],
            entryUnits.bytes[entryUnits.unitOffset(3) + 0x1B],
        )
        assertEquals(
            afterGiveRef.bytes[afterGiveRef.unitOffset(4) + 0x1B],
            entryUnits.bytes[entryUnits.unitOffset(4) + 0x1B],
        )

        assertEquals(
            listOf(
                "makeTake:1", "select:0x859d2f8", "takeWin", "help:0x86a",
                "face:7,3", "takeInfo:3", "final:3", "gfx:3->1",
                "makeGive:1", "select:0x859d318", "giveWin", "help:0x86b",
                "final:1", "gfx:1->3",
            ),
            log,
        )
    }
}
