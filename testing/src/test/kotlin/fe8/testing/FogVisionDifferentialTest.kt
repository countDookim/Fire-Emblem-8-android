package fe8.testing

import fe8.game.RomView
import fe8.game.bm.ActiveUnit
import fe8.game.bm.FogMap
import fe8.game.bm.PlaySt
import fe8.game.bm.UnitTable
import gba.core.VerifiesPort
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential test for `C14-fog-p1` against `ram_trace_ch6_fog`.
 */
class FogVisionDifferentialTest {
    private val assetsRoot: Path = Path.of(System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"))
    private val runDir: Path = assetsRoot.resolve("reference/out/ram_trace_ch6_fog")
    private val rom: RomView by lazy {
        RomView(listOf(0x08000000 to Files.readAllBytes(assetsRoot.resolve("baserom.gba"))))
    }

    @Test
    @VerifiesPort("GetUnitFogViewRange")
    fun fogVisionAndTorchHelpersMatchChapter6FogState() {
        val ewram = Files.readAllBytes(runDir.resolve("f01170.ewram.bin"))
        val units = UnitTable(rom)
        units.loadFrom(ewram)
        val playSt = PlaySt().apply {
            chapterIndex = ewram[0x2BCF0 + 0x0E].toInt() and 0xFF
            chapterVisionRange = ewram[0x2BCF0 + 0x0D].toInt() and 0xFF
        }
        assertEquals(3, playSt.chapterVisionRange)

        val active = ActiveUnit().apply {
            action.xMove = 6
            action.yMove = 9
        }
        val fog = FogMap(units, playSt, active)
        val log = mutableListOf<String>()
        fog.hooks.getUnitAttributes = FogMap.UnitAttrLookup { if (it == 2) FogMap.CA_THIEF else 0 }
        fog.hooks.forEachTrap = { cb ->
            cb(FogMap.TRAP_TORCHLIGHT, 5, 6, 4)
            cb(0x01, 2, 2, 0)
        }
        fog.hooks.mapAddInRange = { x, y, r, v -> log += "add:$x,$y,$r,$v" }
        fog.hooks.battleInitItemEffect = { u, s -> log += "init:$u,$s" }
        fog.hooks.battleApplyItemEffect = { log += "apply" }
        fog.hooks.beginBattleAnimations = { log += "anim" }

        // Set barrierDuration (high nibble of byte 0x31) to 5; torchDuration (low nibble) is 0.
        units.bytes[units.unitOffset(1) + 0x31] = 0x50.toByte()
        assertEquals(3, fog.getUnitFogViewRange(1))
        assertEquals(8, fog.getUnitFogViewRange(2)) // +5 for CA_THIEF

        fog.refreshTorchlightsOnBmMap()
        assertEquals(listOf("add:5,6,4,1"), log)
        log.clear()

        assertTrue(fog.canUnitUseTorchItem(1))
        fog.execTorchItem(1, 3)
        assertEquals(0x54, units.bytes[units.unitOffset(1) + 0x31].toInt() and 0xFF)
        assertEquals(7, fog.getUnitFogViewRange(1)) // 3 base + 4 torch
        assertEquals(6, active.action.xOther)
        assertEquals(9, active.action.yOther)
        assertFalse(fog.canUnitUseTorchItem(1))
        assertEquals(listOf("init:1,3", "apply", "anim"), log)
    }
}
