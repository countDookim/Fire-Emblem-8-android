package fe8.testing

import fe8.game.RomView
import fe8.game.bm.BmSt
import fe8.game.bm.Mu
import fe8.game.bm.MuConfig
import fe8.game.bm.MuHooks
import fe8.game.bm.MuProc
import fe8.game.bm.PlaySt
import fe8.game.mapanim.MapSpellAssocFx
import gba.core.VerifiesPort
import gba.testkit.ReferenceData
import gbafe.input.KeyStatus
import gbafe.core.rng.LcgRng
import gbafe.proc.Proc
import gbafe.proc.ProcEngine
import gbafe.proc.ProcScript
import gbafe.proc.ProcScripts
import gbafe.render.BgHardware
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `EP-23b` against `ram_trace_mapanim_crit` (`assets-102f447`):
 * covers all 5 `MuCritFlash` functions (`src/mu.c`) and all 3 `BG0Shaker` functions
 * (`src/mapanim_spellassocfx.c`).
 */
class MapAnimCritFlashDifferentialTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assetsDir = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )

    private fun u16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun s16(b: ByteArray, off: Int): Int = u16(b, off).toShort().toInt()

    private fun u32(b: ByteArray, off: Int): Int =
        u16(b, off) or (u16(b, off + 2) shl 16)

    @Test
    @VerifiesPort(
        "StartMuCritFlash",
        "MuCritFlash_Init",
        "MuCritFlash_SetFadedPalette",
        "MuCritFlash_SetRegularPalette",
        "MuCritFlash_SpriteShakeLoop",
        "NewBG0Shaker",
        "BG0Shaker_Init",
        "BG0Shaker_Loop",
    )
    fun critFlashAndBg0ShakerMatchCapture() {
        val romFile = File(assetsDir, "baserom.gba")
        assumeTrue(romFile.isFile, "Missing $romFile")
        val dir = File(ref.root, "ram_trace_mapanim_crit")
        assumeTrue(File(dir, "calls.txt").isFile, "Missing ram_trace_mapanim_crit calls.txt")

        val rom = RomView.ofRom(romFile.readBytes())
        val procs = ProcEngine()
        val hw = BgHardware()
        val lcg = LcgRng()

        var lastTileBase = -1
        val appliedPalettes = mutableListOf<Pair<Int, Int>>()
        val hooks = object : MuHooks {
            override fun applyPalette(src: Int, bank: Int) {
                appliedPalettes.add(src to bank)
                val base = bank * 16
                for (i in 0 until 16) {
                    hw.palette[base + i] = rom.u16(src + 2 * i).toShort()
                }
            }

            override fun setSpriteAnimTileBase(anim: Int, tileBase: Int) {
                lastTileBase = tileBase
            }
        }
        val camDummy = ProcScript("CamDummy", listOf(ProcScripts.end()))
        val muSystem = Mu(procs, BmSt(), PlaySt(), KeyStatus(), camDummy, hooks, rom)
        val fx = MapSpellAssocFx(procs, hw, lcg)

        // MuCritFlash palette & tileBase verification from captured gPaletteBuffer / tileBase.
        val owner = procs.start(
            ProcScript("Owner", listOf(ProcScripts.sleep(100), ProcScripts.end())),
            0,
        )
        val mu = MuProc().apply {
            this.owner = owner
            spriteAnim = 1
            layer = 0x0B00
            config = MuConfig().apply {
                pal = 0x0D
                chr = 0
            }
        }
        val critStartExit = File(dir, "call_StartMuCritFlash_1_exit.ewram.bin").readBytes()
        val critProc: Proc = muSystem.startMuCritFlash(mu, 0)
        assertEquals(1, appliedPalettes.size, "StartMuCritFlash applies palette once")
        assertEquals(0x10 + Mu.OBPAL_MU_FADE, appliedPalettes[0].second, "OBPAL_MU_FADE bank")
        val palBufOff = 0x228A8 + (0x10 + Mu.OBPAL_MU_FADE) * 32
        for (i in 0 until 16) {
            assertEquals(
                u16(critStartExit, palBufOff + 2 * i).toShort(),
                hw.palette[(0x10 + Mu.OBPAL_MU_FADE) * 16 + i],
                "fade palette color $i",
            )
        }

        val critState = critProc.state as Mu.MuFlashState
        muSystem.muCritFlashInit(critProc)
        assertEquals(0, critState.timer, "MuCritFlash_Init timer = 0")

        // Verify all 3 SetFadedPalette and 2 SetRegularPalette calls against IWRAM tileBase byte.
        for (i in 1..3) {
            val iwExit = File(dir, "call_MuCritFlash_SetFadedPalette_${i}_exit.iwram.bin").readBytes()
            muSystem.muCritFlashSetFadedPalette(critProc)
            assertEquals(iwExit[0x12B].toInt() and 0xFF, (lastTileBase ushr 8) and 0xFF, "faded $i")
        }
        for (i in 1..2) {
            val iwExit = File(dir, "call_MuCritFlash_SetRegularPalette_${i}_exit.iwram.bin").readBytes()
            muSystem.muCritFlashSetRegularPalette(critProc)
            assertEquals(iwExit[0x12B].toInt() and 0xFF, (lastTileBase ushr 8) and 0xFF, "regular $i")
        }

        // Verify all 12 MuCritFlash_SpriteShakeLoop calls against captured MuProc.xOffsetQ4 (+0x50).
        for (k in 1..12) {
            val ewExit = File(dir, "call_MuCritFlash_SpriteShakeLoop_${k}_exit.ewram.bin").readBytes()
            muSystem.muCritFlashSpriteShakeLoop(critProc)
            assertEquals(ewExit[0x025084 + 0x30].toInt() and 0xFF, critState.timer, "shake timer $k")
            assertEquals(s16(ewExit, 0x02530C + 0x50), mu.xOffsetQ4, "shake xOffsetQ4 $k")
        }

        // Verify NewBG0Shaker + BG0Shaker_Init + all 17 BG0Shaker_Loop calls.
        val shakerProc = fx.newBg0Shaker()
        assertEquals(MapSpellAssocFx.TREE_SHAKER, shakerProc.rootIndex, "PROC_TREE_3")
        val shakerState = shakerProc.state as MapSpellAssocFx.ShakeState
        fx.bg0ShakerInit(shakerProc)
        assertEquals(0, shakerState.timer, "BG0Shaker_Init timer = 0")

        val iwLoop1In = File(dir, "call_BG0Shaker_Loop_1_entry.iwram.bin").readBytes()
        lcg.set(u32(iwLoop1In, 0x0008))
        for (k in 1..17) {
            val ewOut = File(dir, "call_BG0Shaker_Loop_${k}_exit.ewram.bin").readBytes()
            val iwOut = File(dir, "call_BG0Shaker_Loop_${k}_exit.iwram.bin").readBytes()
            fx.bg0ShakerLoop(shakerProc)
            val expTimer = if (k < 17) s16(ewOut, 0x025528 + 0x64) else 17
            assertEquals(expTimer, shakerState.timer, "shaker timer $k")
            assertEquals(
                u16(iwOut, 0x3080 + 0x1C),
                hw.lcd.bgHofs[0],
                "BG0HOFS loop $k",
            )
            assertEquals(
                u16(iwOut, 0x3080 + 0x1E),
                hw.lcd.bgVofs[0],
                "BG0VOFS loop $k",
            )
            assertEquals(
                u16(iwOut, 0x3080 + 0x20),
                hw.lcd.bgHofs[1],
                "BG1HOFS loop $k",
            )
            assertEquals(
                u16(iwOut, 0x3080 + 0x22),
                hw.lcd.bgVofs[1],
                "BG1VOFS loop $k",
            )
        }
        procs.run(procs.root(MapSpellAssocFx.TREE_SHAKER))
        assertNull(procs.find(fx.bgShakerScript), "BG0Shaker proc ends after loop 17")
    }
}
