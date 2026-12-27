package fe8.testing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Inventory test for `C14-item-inv` over `ram_trace_ch1_item_use` (`C14-item-cap`).
 * Zero `@VerifiesPort` tags; freezes exact observed procs, calls, and item/HP transitions
 * for `C14-item-p1..p3`.
 *
 * Observed active procs (relative to watch step 0 = frame 1213):
 * - `sProc_Menu` (0x085B64D0) / `sProc_MenuItem` (0x085B6510): steps 41..130
 * - `gProcScr_E_FACE` (0x08591154) / `gProcScr_FaceBlink` (0x08591264): steps 58..130
 * - `gProcCmd_MenuItemPanel` (0x0859AE88): steps 58..130
 * - `sProcScr_BattleAnimSimpleLock` (0x0859BAC4): steps 135..314
 * - `ProcScr_MapAnimBattle` (0x089A3508): steps 136..313
 * - `ProcScr_MapBattleInfoBox` (0x089A3688): steps 145..299
 * - `ProcScr_MapAnimEffectAnimator` (0x089A3BA4): steps 191..254
 * - `ProcScr_PaletteAnimator` (0x0859A0F8): steps 193..254
 *
 * Observed `tracecall` sequence:
 * `ItemCommandEffect` -> `ItemSubMenu_EquipItem` -> `ItemSubMenu_UseItem` -> `DoItemUse`
 * -> `ActionStaffDoorChestUseItem` -> `ExecVulneraryItem`.
 */
class ConsumableItemInventoryTest {
    private val runDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
        "reference/out/ram_trace_ch1_item_use",
    )

    private fun readProcRange(procs: ByteBuffer, addr: Int): Pair<Int, Int>? {
        val nSteps = procs.capacity() / 0x1B00
        var first = -1
        var last = -1
        for (s in 0 until nSteps) {
            val base = s * 0x1B00
            for (i in 0 until 64) {
                if (procs.getInt(base + i * 0x6C) == addr) {
                    if (first == -1) first = s
                    last = s
                    break
                }
            }
        }
        return if (first == -1) null else first to last
    }

    @Test
    fun inventoriesItemMenuAndVulneraryExecution() {
        val procs = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("procs.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val franz = ByteBuffer.wrap(Files.readAllBytes(runDir.resolve("franz.watch.bin")))
            .order(ByteOrder.LITTLE_ENDIAN)
        val calls = Files.readAllLines(runDir.resolve("calls.txt"))

        assertTrue(calls.any { it.startsWith("call_ItemCommandEffect_1_entry 1272 ") })
        assertTrue(calls.any { it.startsWith("call_ItemSubMenu_EquipItem_1_entry 1305 ") })
        assertTrue(calls.any { it.startsWith("call_ItemSubMenu_UseItem_1_entry 1345 ") })
        assertTrue(calls.any { it.startsWith("call_DoItemUse_1_entry 1345 ") })
        assertTrue(calls.any { it.startsWith("call_ActionStaffDoorChestUseItem_1_entry 1349 ") })
        assertTrue(calls.any { it.startsWith("call_ExecVulneraryItem_1_entry 1349 ") })

        assertEquals(41 to 130, readProcRange(procs, 0x085B64D0))
        assertEquals(58 to 130, readProcRange(procs, 0x0859AE88))
        assertEquals(135 to 314, readProcRange(procs, 0x0859BAC4))
        assertEquals(136 to 313, readProcRange(procs, 0x089A3508))
        assertEquals(145 to 299, readProcRange(procs, 0x089A3688))
        assertEquals(191 to 254, readProcRange(procs, 0x089A3BA4))

        // Franz start: 15/20 HP, [ITEM_LANCE_IRON 0x2B14, ITEM_SWORD_IRON 0x2E01, ITEM_VULNERARY 0x036C, 0x036C].
        assertEquals(15, franz.get(0x13).toInt() and 0xFF)
        assertEquals(0x2B14, franz.getShort(0x1E).toInt() and 0xFFFF)
        assertEquals(0x2E01, franz.getShort(0x20).toInt() and 0xFFFF)
        assertEquals(0x036C, franz.getShort(0x22).toInt() and 0xFFFF)

        // Franz end: 20/20 HP, [ITEM_SWORD_IRON 0x2E01, ITEM_LANCE_IRON 0x2B14, ITEM_VULNERARY 0x026C, 0x036C].
        val endBase = (franz.capacity() / 0x48 - 1) * 0x48
        assertEquals(20, franz.get(endBase + 0x13).toInt() and 0xFF)
        assertEquals(0x2E01, franz.getShort(endBase + 0x1E).toInt() and 0xFFFF)
        assertEquals(0x2B14, franz.getShort(endBase + 0x20).toInt() and 0xFFFF)
        assertEquals(0x026C, franz.getShort(endBase + 0x22).toInt() and 0xFFFF)
    }
}
