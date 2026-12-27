package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-ma`: audits which `BattleHit` attributes and map-battle effects
 * are actually exercised across `ram_trace_prologue_attack_noanim`, `ram_trace_prologue_kill`,
 * and `ram_trace_prologue_levelup`. Zero `@VerifiesPort` tags.
 *
 * Confirmed gaps in `MapAnimApi.kt` / `MapAnimInfoBox.kt` beyond M6-D2 (`EP-21..24`):
 * - `MapAnim_ShowPoisonEffectIfAny`: no `BATTLE_HIT_ATTR_POISON` (0x40) in Prologue captures.
 * - `MapAnim_StoleItemPopup`: covered by `C14-steal-p2`.
 * - `Hooks.newPopupWeaponBroke` / `Hooks.newPopupWRankIncrease`: unexercised in Prologue captures.
 * - `MapAnimInfoBox` `sub_807BCA8`: rising HP healing unexercised (covered by `C14-item-p3` / `C14-heal-p3`).
 * - `MapAnimApi.mapAnimGetRoundProcScript`: `specialProcScr != 0` arm still marked `TODO("EP-23b")`.
 */
class MapBattleCoverageInventoryTest {
    private val refRoot: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out",
    )

    private fun collectHitAttributes(runName: String): Pair<Int, Int> {
        val bhits = ByteBuffer.wrap(
            Files.readAllBytes(refRoot.resolve(runName).resolve("bhits.watch.bin")),
        ).order(ByteOrder.LITTLE_ENDIAN)
        val nFrames = bhits.capacity() / 32
        var attrOr = 0
        var infoOr = 0
        for (f in 0 until nFrames) {
            val base = f * 32
            for (i in 0 until 8) {
                val attr = bhits.getShort(base + i * 4).toInt() and 0xFFFF
                val info = bhits.get(base + i * 4 + 2).toInt() and 0xFF
                if ((info and BATTLE_HIT_INFO_END) != 0) break
                attrOr = attrOr or attr
                infoOr = infoOr or info
            }
        }
        return attrOr to infoOr
    }

    private fun hasAnyNonZeroBattleFlag(runName: String, offset: Int): Boolean {
        val bactor = Files.readAllBytes(refRoot.resolve(runName).resolve("bactor.watch.bin"))
        val btarget = Files.readAllBytes(refRoot.resolve(runName).resolve("btarget.watch.bin"))
        val nFrames = bactor.size / 128
        for (f in 0 until nFrames) {
            if (bactor[f * 128 + offset].toInt() != 0) return true
            if (btarget[f * 128 + offset].toInt() != 0) return true
        }
        return false
    }

    @Test
    fun auditsPrologueMapBattleAttributesAndKnownGaps() {
        val (noAnimAttr, noAnimInfo) = collectHitAttributes("ram_trace_prologue_attack_noanim")
        val (killAttr, killInfo) = collectHitAttributes("ram_trace_prologue_kill")
        val (lvlAttr, lvlInfo) = collectHitAttributes("ram_trace_prologue_levelup")

        val allAttr = noAnimAttr or killAttr or lvlAttr
        val allInfo = noAnimInfo or killInfo or lvlInfo

        // Only CRIT, MISS, FOLLOWUP, RETALIATION bits are exercised in Prologue map-battle runs.
        assertEquals(0, noAnimAttr and (BATTLE_HIT_ATTR_POISON or BATTLE_HIT_ATTR_DEVIL or BATTLE_HIT_ATTR_HPSTEAL))
        assertEquals(0, killAttr and (BATTLE_HIT_ATTR_POISON or BATTLE_HIT_ATTR_DEVIL or BATTLE_HIT_ATTR_HPSTEAL))
        assertEquals(0, lvlAttr and (BATTLE_HIT_ATTR_POISON or BATTLE_HIT_ATTR_DEVIL or BATTLE_HIT_ATTR_HPSTEAL))
        assertTrue((allAttr and BATTLE_HIT_ATTR_CRIT) != 0, "expected CRIT in prologue_levelup")
        assertTrue((allAttr and BATTLE_HIT_ATTR_MISS) != 0, "expected MISS in prologue_kill/levelup")
        assertTrue((allInfo and BATTLE_HIT_INFO_FINISHES) != 0, "expected FINISHES in kill/levelup")
        assertTrue((allInfo and BATTLE_HIT_INFO_KILLS_TARGET) != 0, "expected KILLS_TARGET in kill/levelup")

        // Verify unexercised attributes that remain outside Prologue map-battle coverage.
        assertEquals(0, allAttr and BATTLE_HIT_ATTR_POISON)
        assertEquals(0, allAttr and BATTLE_HIT_ATTR_DEVIL)
        assertEquals(0, allAttr and BATTLE_HIT_ATTR_HPSTEAL)
        assertEquals(0, allAttr and BATTLE_HIT_ATTR_HPHALVE)
        assertEquals(0, allAttr and BATTLE_HIT_ATTR_TATTACK)
        assertEquals(0, allAttr and BATTLE_HIT_ATTR_SILENCER)
        assertEquals(0, allAttr and BATTLE_HIT_ATTR_SURESHOT)

        // Check BattleUnit.wexpMultiplier (0x7B) / weaponBroke (0x7D) / wexpGained (0x7C) — 0x7D is never set.
        assertEquals(false, hasAnyNonZeroBattleFlag("ram_trace_prologue_attack_noanim", 0x7D))
        assertEquals(false, hasAnyNonZeroBattleFlag("ram_trace_prologue_kill", 0x7D))
        assertEquals(false, hasAnyNonZeroBattleFlag("ram_trace_prologue_levelup", 0x7D))
    }

    private companion object {
        const val BATTLE_HIT_ATTR_CRIT = 0x0001
        const val BATTLE_HIT_ATTR_MISS = 0x0002
        const val BATTLE_HIT_ATTR_POISON = 0x0040
        const val BATTLE_HIT_ATTR_DEVIL = 0x0080
        const val BATTLE_HIT_ATTR_HPSTEAL = 0x0100
        const val BATTLE_HIT_ATTR_HPHALVE = 0x0200
        const val BATTLE_HIT_ATTR_TATTACK = 0x0400
        const val BATTLE_HIT_ATTR_SILENCER = 0x0800
        const val BATTLE_HIT_ATTR_SURESHOT = 0x4000

        const val BATTLE_HIT_INFO_KILLS_TARGET = 0x10
        const val BATTLE_HIT_INFO_FINISHES = 0x40
        const val BATTLE_HIT_INFO_END = 0x80
    }
}
