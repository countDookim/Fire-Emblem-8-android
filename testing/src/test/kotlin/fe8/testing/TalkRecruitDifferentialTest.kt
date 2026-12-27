package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.TalkRecruit
import fe8.game.bm.UnitTable
import gba.core.VerifiesPort
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-recruit-p1` against `ram_trace_ch2_recruit`.
 */
class TalkRecruitDifferentialTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch2_recruit",
    )

    private fun loadUnitTable(fileName: String): UnitTable {
        val ewram = Files.readAllBytes(runDir.resolve(fileName))
        val units = UnitTable(RomView(emptyList()))
        units.loadFrom(ewram)
        return units
    }

    @Test
    @VerifiesPort(
        "MakeTalkTargetList",
        "TalkCommandUsability",
        "TalkCommandEffect",
        "TalkSupportSelection_OnInit",
        "TalkSupportSelection_OnChange",
        "TalkSelection_OnSelect",
        "ActionTalk",
        "UnitChangeFaction",
    )
    fun matchesTalkAndRecruitCapture() {
        val units = loadUnitTable("call_UnitChangeFaction_1_entry.ewram.bin")
        val afterRef = loadUnitTable("after_recruit.ewram.bin")
        val active = ActiveUnit()
        active.unitId = 2 // Eirika
        active.action.subjectIndex = 2
        val talk = TalkRecruit(units, active)

        val log = mutableListOf<String>()
        var targets = 0
        talk.hooks.clearRangeMap = { targets = 0; log += "clearRange" }
        talk.hooks.getUnitCharId = { id ->
            when (id) {
                2 -> 1 // CHARACTER_EIRIKA
                0x41 -> 3 // CHARACTER_ROSS
                else -> 0
            }
        }
        talk.hooks.forEachAdjacentUnit = { x, y, visitor ->
            if (x == 4 && y == 4) visitor(0x41)
        }
        talk.hooks.checkForCharacterEvents = { a, b -> (a == 1 && b == 3) || (a == 3 && b == 1) }
        talk.hooks.addTarget = { x, y, uid, extra ->
            targets++
            log += "target:$x,$y,$uid,$extra"
        }
        talk.hooks.getSelectTargetCount = { targets }
        talk.hooks.newTargetSelection = { log += "select:0x${it.toString(16)}" }
        talk.hooks.menuFrozenHelpBox = { log += "frozen:0x${it.toString(16)}" }
        talk.hooks.startUnitHpInfoWindow = { log += "hpWin" }
        talk.hooks.startSubtitleHelp = { log += "help:0x${it.toString(16)}" }
        talk.hooks.changeActiveUnitFacing = { tx, ty -> log += "face:$tx,$ty" }
        talk.hooks.refreshUnitHpInfoWindow = { log += "hpInfo:$it" }
        talk.hooks.startCharacterEvent = { a, b -> log += "event:$a,$b" }
        talk.hooks.getFreeUnit = { faction -> if (faction == TalkRecruit.FACTION_BLUE) 7 else 0 }

        assertEquals(1, talk.talkCommandUsability())
        assertEquals(0x07, talk.talkCommandEffect(1))
        talk.talkSupportSelectionOnInit()
        talk.talkSupportSelectionOnChange(0x41, 4, 3)
        assertEquals(0x17, talk.talkSelectionOnSelect(0x41))
        assertEquals(TalkRecruit.UNIT_ACTION_TALK, active.action.unitActionType)
        assertEquals(0x41, active.action.targetIndex)
        assertEquals(0, talk.actionTalk())

        val newId = talk.unitChangeFaction(0x41, TalkRecruit.FACTION_BLUE)
        assertEquals(7, newId)
        assertEquals(false, units.isValid(0x41))
        assertEquals(true, units.isValid(7))
        assertEquals(
            afterRef.currentHp(7),
            units.currentHp(7),
        )
        assertEquals(
            listOf(
                "clearRange", "target:4,3,65,3",
                "clearRange", "target:4,3,65,3",
                "select:0x859d338",
                "hpWin", "help:0x86f",
                "face:4,3", "hpInfo:65",
                "event:1,3",
            ),
            log,
        )
    }
}
