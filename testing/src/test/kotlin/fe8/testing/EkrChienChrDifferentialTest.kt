package fe8.testing

import fe8.game.bm.EkrChienChr
import gba.core.VerifiesPort
import gbafe.anim.Anim
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Differential verification for `src/banim-ekrmain.c` deferred sheet loading, palette selection,
 * battle-animation frame reloading, and layer ID queries (`BA-p9g`) against `BA-cap1`.
 */
class EkrChienChrDifferentialTest {
    private val assetsDir: Path = Path.of(
        System.getenv("FE8_ASSETS") ?: error("FE8_ASSETS not set"),
    )

    private fun ewram(run: String, name: String): ByteArray =
        Files.readAllBytes(assetsDir.resolve("reference/out/$run/$name"))

    private fun rom(): ByteArray = Files.readAllBytes(assetsDir.resolve("baserom.gba"))

    private fun u16(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xFF) or ((buf[off + 1].toInt() and 0xFF) shl 8)

    private fun s16(buf: ByteArray, off: Int): Int = u16(buf, off).toShort().toInt()

    private fun s32(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xFF) or
            ((buf[off + 1].toInt() and 0xFF) shl 8) or
            ((buf[off + 2].toInt() and 0xFF) shl 16) or
            ((buf[off + 3].toInt() and 0xFF) shl 24)

    private fun u32(buf: ByteArray, off: Int): Int = s32(buf, off)

    private fun readBanimEntry(romBytes: ByteArray, bid: Int): EkrChienChr.BanimEntry {
        val off = 0xC00008 + bid * 0x20 + 12
        return EkrChienChr.BanimEntry(
            modes = u32(romBytes, off),
            script = u32(romBytes, off + 4),
            oamR = u32(romBytes, off + 8),
            oamL = u32(romBytes, off + 12),
            pal = u32(romBytes, off + 16),
        )
    }

    private fun readCharaPalPtr(romBytes: ByteArray, charaPal: Int): Int {
        val off = 0xEF8008 + charaPal * 0x10 + 12
        return u32(romBytes, off)
    }

    private fun hasProc(watch: ByteArray, frame: Int, scriptAddr: Int): Boolean {
        val base = frame * 6912
        val target = byteArrayOf(
            (scriptAddr and 0xFF).toByte(),
            ((scriptAddr ushr 8) and 0xFF).toByte(),
            ((scriptAddr ushr 16) and 0xFF).toByte(),
            ((scriptAddr ushr 24) and 0xFF).toByte(),
        )
        for (i in base until base + 6912 - 3) {
            if (watch[i] == target[0] &&
                watch[i + 1] == target[1] &&
                watch[i + 2] == target[2] &&
                watch[i + 3] == target[3]
            ) {
                return true
            }
        }
        return false
    }

    private class FakeEnv(
        val valid: BooleanArray,
        val idx: IntArray,
        val fpal: IntArray,
        val upal: IntArray,
        val upalDis: IntArray,
        val classIds: IntArray,
        val statuses: IntArray,
        val romBytes: ByteArray,
    ) : EkrChienChr.Env {
        val events = mutableListOf<String>()
        val imgSheetPtrs = IntArray(2) { -1 }
        val banimModes = IntArray(2)
        val oamLoaded = BooleanArray(2)
        val palBufs = Array(2) { IntArray(40) }
        val backupFpal = IntArray(2) { -1 }
        val objPalCopied = mutableListOf<Triple<Int, Int, Int>>()
        val triPalCopied = mutableListOf<Pair<Int, Int>>()
        val lz77Calls = mutableListOf<Pair<Int, Int>>()
        val dmaCalls = mutableListOf<Triple<Int, Int, Int>>()
        var paletteSyncCount = 0

        override fun banimValid(pos: Int): Boolean = valid[pos]
        override fun banimIdx(pos: Int): Int = idx[pos]
        override fun banimFactionPal(pos: Int): Int = fpal[pos]
        override fun banimUniquePal(pos: Int): Int = upal[pos]
        override fun banimUniquePaletteDisabled(pos: Int): Int = upalDis[pos]
        override fun battleUnitClassId(pos: Int): Int = classIds[pos]
        override fun battleUnitStatusIndex(pos: Int): Int = statuses[pos]

        override fun banimEntry(bid: Int): EkrChienChr.BanimEntry {
            val off = 0xC00008 + bid * 0x20 + 12
            return EkrChienChr.BanimEntry(
                modes = (romBytes[off].toInt() and 0xFF) or
                    ((romBytes[off + 1].toInt() and 0xFF) shl 8) or
                    ((romBytes[off + 2].toInt() and 0xFF) shl 16) or
                    ((romBytes[off + 3].toInt() and 0xFF) shl 24),
                script = (romBytes[off + 4].toInt() and 0xFF) or
                    ((romBytes[off + 5].toInt() and 0xFF) shl 8) or
                    ((romBytes[off + 6].toInt() and 0xFF) shl 16) or
                    ((romBytes[off + 7].toInt() and 0xFF) shl 24),
                oamR = (romBytes[off + 8].toInt() and 0xFF) or
                    ((romBytes[off + 9].toInt() and 0xFF) shl 8) or
                    ((romBytes[off + 10].toInt() and 0xFF) shl 16) or
                    ((romBytes[off + 11].toInt() and 0xFF) shl 24),
                oamL = (romBytes[off + 12].toInt() and 0xFF) or
                    ((romBytes[off + 13].toInt() and 0xFF) shl 8) or
                    ((romBytes[off + 14].toInt() and 0xFF) shl 16) or
                    ((romBytes[off + 15].toInt() and 0xFF) shl 24),
                pal = (romBytes[off + 16].toInt() and 0xFF) or
                    ((romBytes[off + 17].toInt() and 0xFF) shl 8) or
                    ((romBytes[off + 18].toInt() and 0xFF) shl 16) or
                    ((romBytes[off + 19].toInt() and 0xFF) shl 24),
            )
        }

        override fun charaPalPtr(charaPal: Int): Int {
            val off = 0xEF8008 + charaPal * 0x10 + 12
            return (romBytes[off].toInt() and 0xFF) or
                ((romBytes[off + 1].toInt() and 0xFF) shl 8) or
                ((romBytes[off + 2].toInt() and 0xFF) shl 16) or
                ((romBytes[off + 3].toInt() and 0xFF) shl 24)
        }

        override fun setImgSheetPtr(pos: Int, value: Int) {
            imgSheetPtrs[pos] = value
        }

        override fun setBanimModes(pos: Int, value: Int) {
            banimModes[pos] = value
        }

        override fun startEkrChienChrProc(anim: Anim): EkrChienChr.ProcState {
            events.add("startProc")
            return EkrChienChr.ProcState(anim = anim)
        }

        override fun lz77UnCompWram(src: Int, dst: Int) {
            lz77Calls.add(src to dst)
        }

        override fun registerDataMove(src: Int, dst: Int, size: Int) {
            dmaCalls.add(Triple(src, dst, size))
        }

        override fun banimPaletteBuf(pos: Int): IntArray = palBufs[pos]

        override fun copyPaletteToObj(pos: Int, factionPal: Int, objBank: Int) {
            objPalCopied.add(Triple(pos, factionPal, objBank))
        }

        override fun copyTriAtkPaletteToObj(pos: Int, objBank: Int) {
            triPalCopied.add(pos to objBank)
        }

        override fun setUnitPaletteBackup(pos: Int, factionPal: Int) {
            backupFpal[pos] = factionPal
        }

        override fun applyPetrifyEffect(objBank: Int) {
            events.add("petrify:$objBank")
        }

        override fun enablePaletteSync() {
            paletteSyncCount++
        }

        override fun banimOamBufAddr(pos: Int): Int =
            if (pos == EkrChienChr.POS_L) 0x020041C8 else 0x020099C8

        override fun markOamLoaded(pos: Int) {
            oamLoaded[pos] = true
        }
    }

    @Test
    @VerifiesPort(
        "NewEkrChienCHR",
        "EkrChienCHRMain",
        "RegisterAISSheetGraphics",
        "ApplyBanimUniquePalette",
        "GetBanimPalette",
        "UpdateBanimFrame",
        "GetAISLayerId",
    )
    fun verifiesEkrChienChrAndUpdateBanimFrameAgainstBaCap1() {
        val atk = "ram_trace_prologue_attack_gfx"
        val bg = "ram_trace_prologue_battle_gfx"
        val romBytes = rom()

        // 1. Verify gProc_ekrChienCHR (0x085B9D94) runs in BA-cap1 attack_gfx (0-indexed f1749..1751)
        val atkProcs = ewram(atk, "procs.watch.bin")
        assertTrue(hasProc(atkProcs, 1749, 0x085B9D94), "ekrChienCHR active at f1749")
        assertTrue(hasProc(atkProcs, 1751, 0x085B9D94), "ekrChienCHR active at f1751")

        // 2. Verify RegisterAISSheetGraphics + NewEkrChienCHR + EkrChienCHRMain + GetAISLayerId
        //    against f01577 and f01784 EWRAM/VRAM dumps.
        val ew1577 = ewram(atk, "f01577.ewram.bin")
        val vr1577 = ewram(atk, "f01577.vram.bin")
        val pal1577 = ewram(atk, "f01577.pal.bin")
        val ew1784 = ewram(atk, "f01784.ewram.bin")
        val vr1784 = ewram(atk, "f01784.vram.bin")

        val valid = booleanArrayOf(
            s16(ew1577, 0x3E104) != 0,
            s16(ew1577, 0x3E106) != 0,
        )
        val idx = intArrayOf(s16(ew1577, 0x3E182), s16(ew1577, 0x3E184))
        val fpal = intArrayOf(s16(ew1577, 0x3E114), s16(ew1577, 0x3E116))
        val upal = intArrayOf(s16(ew1577, 0x3E110), s16(ew1577, 0x3E112))
        val upalDis = intArrayOf(s16(ew1577, 0x3E1DC), s16(ew1577, 0x3E1DE))

        val env = FakeEnv(
            valid = valid,
            idx = idx,
            fpal = fpal,
            upal = upal,
            upalDis = upalDis,
            classIds = intArrayOf(0x0F, 0x02), // Fighter vs Eirika Lord (non-archer/sniper)
            statuses = intArrayOf(0, 0),
            romBytes = romBytes,
        )

        val animPtrs = IntArray(4) { u32(ew1577, it * 4) }
        val expectedLayerIds = intArrayOf(0, 1, 0, 1)
        for (i in 0 until 4) {
            val off = animPtrs[i] - 0x02000000
            val anim = Anim().apply {
                oam2Base = u16(ew1577, off + 0x08)
                state2 = u16(ew1577, off + 0x0C)
                pImgSheet = u32(ew1577, off + 0x28)
                pImgSheetBuf = u32(ew1577, off + 0x2C)
            }
            assertEquals(expectedLayerIds[i], EkrChienChr.getAisLayerId(anim), "layerId[$i]")
            if (i == 0 || i == 2) {
                val proc = EkrChienChr.newEkrChienChr(env, anim)
                assertEquals(anim, proc.anim)
                assertEquals(false, proc.broken)
                EkrChienChr.ekrChienChrMain(env, proc)
                assertEquals(true, proc.broken)

                val vramDst = 0x06010000 + (anim.oam2Base and 0x3FF) * 0x20
                assertEquals(anim.pImgSheet to anim.pImgSheetBuf, env.lz77Calls.last())
                assertEquals(Triple(anim.pImgSheetBuf, vramDst, 0x2000), env.dmaCalls.last())

                // Verify the actual captured OBJ VRAM sheet matches gBanimImgSheetBuf
                val vOff = vramDst - 0x06000000
                val bOff = anim.pImgSheetBuf - 0x02000000
                assertArrayEquals(
                    ew1577.copyOfRange(bOff, bOff + 0x2000),
                    vr1577.copyOfRange(vOff, vOff + 0x2000),
                    "f01577 VRAM sheet[$i]",
                )
                assertArrayEquals(
                    ew1784.copyOfRange(bOff, bOff + 0x2000),
                    vr1784.copyOfRange(vOff, vOff + 0x2000),
                    "f01784 VRAM sheet[$i]",
                )
            }
        }

        // 3. Verify UpdateBanimFrame + GetBanimPalette on attack_gfx (no unique pal)
        env.lz77Calls.clear()
        EkrChienChr.updateBanimFrame(env)
        val leftEntry = readBanimEntry(romBytes, idx[0])
        val rightEntry = readBanimEntry(romBytes, idx[1])
        assertEquals(0, env.imgSheetPtrs[0])
        assertEquals(0, env.imgSheetPtrs[1])
        assertEquals(idx[0], EkrChienChr.getBanimPalette(env, idx[0], EkrChienChr.POS_L))
        assertEquals(idx[1], EkrChienChr.getBanimPalette(env, idx[1], EkrChienChr.POS_R))
        assertEquals(leftEntry.modes, env.banimModes[0])
        assertEquals(rightEntry.modes, env.banimModes[1])
        assertTrue(env.oamLoaded[0] && env.oamLoaded[1])
        assertEquals(1, s32(ew1577, 0x41C8 + 0x57F0))
        assertEquals(1, s32(ew1577, 0x99C8 + 0x57F0))
        assertEquals(2, env.paletteSyncCount)
        assertEquals(
            listOf(
                leftEntry.script to EkrChienChr.SCR_LEFT_ADDR,
                leftEntry.pal to EkrChienChr.PAL_LEFT_ADDR,
                leftEntry.oamL to 0x020041C8,
                rightEntry.script to EkrChienChr.SCR_RIGHT_ADDR,
                rightEntry.pal to EkrChienChr.PAL_RIGHT_ADDR,
                rightEntry.oamR to 0x020099C8,
            ),
            env.lz77Calls,
        )
        assertEquals(
            listOf(
                Triple(0, fpal[0], EkrChienChr.PAL_OBJ_LEFT),
                Triple(1, fpal[1], EkrChienChr.PAL_OBJ_RIGHT),
            ),
            env.objPalCopied,
        )
        assertEquals(
            listOf(0 to EkrChienChr.PAL_OBJ_LEFT_TRI, 1 to EkrChienChr.PAL_OBJ_RIGHT_TRI),
            env.triPalCopied,
        )
        assertEquals(fpal[0], env.backupFpal[0])
        assertEquals(fpal[1], env.backupFpal[1])

        // Captured PAL_OBJ(7) and PAL_OBJ(9) match gBanimPaletteLeft[fpal[0]] / Right[fpal[1]]
        assertArrayEquals(
            ew1577.copyOfRange(0x4088 + fpal[0] * 32, 0x4088 + (fpal[0] + 1) * 32),
            pal1577.copyOfRange(0x200 + 7 * 32, 0x200 + 8 * 32),
        )
        assertArrayEquals(
            ew1577.copyOfRange(0x4128 + fpal[1] * 32, 0x4128 + (fpal[1] + 1) * 32),
            pal1577.copyOfRange(0x200 + 9 * 32, 0x200 + 10 * 32),
        )

        // 4. Verify UpdateBanimFrame unique palette path against Seth/Valter battle_gfx (f14730)
        val ewBg = ewram(bg, "f14730.ewram.bin")
        val bgIdx = intArrayOf(s16(ewBg, 0x3E182), s16(ewBg, 0x3E184))
        val bgUpal = intArrayOf(s16(ewBg, 0x3E110), s16(ewBg, 0x3E112))
        val bgEnv = FakeEnv(
            valid = booleanArrayOf(true, true),
            idx = bgIdx,
            fpal = intArrayOf(s16(ewBg, 0x3E114), s16(ewBg, 0x3E116)),
            upal = bgUpal,
            upalDis = intArrayOf(s16(ewBg, 0x3E1DC), s16(ewBg, 0x3E1DE)),
            classIds = intArrayOf(0x07, 0x21),
            statuses = intArrayOf(0, 0),
            romBytes = romBytes,
        )
        EkrChienChr.updateBanimFrame(bgEnv)
        assertTrue(
            bgEnv.lz77Calls.contains(
                readCharaPalPtr(romBytes, bgUpal[0]) to EkrChienChr.PAL_LEFT_ADDR,
            ),
        )
        assertTrue(
            bgEnv.lz77Calls.contains(
                readCharaPalPtr(romBytes, bgUpal[1]) to EkrChienChr.PAL_RIGHT_ADDR,
            ),
        )

        // 5. Verify ApplyBanimUniquePalette enabled arm copies words 0x20..0x27 into 0..7
        val disEnv = FakeEnv(
            valid = booleanArrayOf(false, false),
            idx = intArrayOf(0, 0),
            fpal = intArrayOf(0, 0),
            upal = intArrayOf(-1, -1),
            upalDis = intArrayOf(1, 0),
            classIds = intArrayOf(0, 0),
            statuses = intArrayOf(0, 0),
            romBytes = romBytes,
        )
        val palWords = IntArray(40) { it + 100 }
        EkrChienChr.applyBanimUniquePalette(disEnv, palWords, EkrChienChr.POS_L)
        for (i in 0 until 8) {
            assertEquals(100 + i + 0x20, palWords[i])
        }
        // Disabled == 0 leaves buffer untouched
        val untouched = IntArray(40) { it + 200 }
        EkrChienChr.applyBanimUniquePalette(disEnv, untouched, EkrChienChr.POS_R)
        assertEquals(200, untouched[0])
    }
}
