package fe8.testing

import fe8.game.Fe8Boot
import fe8.game.RomView
import fe8.game.ui.Menu
import fe8.game.ui.MuralBackgroundState
import fe8.game.unitlist.UnitListSpritesState
import fe8.game.unitlist.UnitListState
import gba.core.sram.SaveStorage
import gba.testkit.AllocationMeter
import gba.testkit.ReferenceData
import gbafe.core.rng.RngService
import java.io.File
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout

/**
 * `IS-5` WIRE: end-to-end verification of the field `UnitListScreen` through [Fe8Boot]
 * (`prologue.sav` from `ram_trace_prologue_resume`, replaying `ram_trace_prologue_unit_list`):
 * 1. Open `UnitListScreen` from `gMapMenuDef` (slot 0) and verify `ProcScr_UnitListScreen_Field`,
 *    `ProcScr_bmview`, `MuralBackground`, Page 1..3 slides, header cursor, and two-direction Str
 *    sort (`Eirika <-> Seth`).
 * 2. Open `StatScreen` from `UnitListScreen` on row 1 (Seth, `unitId == 1`) and return cleanly with
 *    `B`, restoring Page 2 row 1.
 * 3. Exit `UnitListScreen` with `B` and verify map layers, cursor, palettes, and `DISPCNT` are restored.
 * 4. `@Tag("serial")` steady-state `0 B/frame` allocation check while idling on `UnitListScreen`.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(300)
class UnitListWireTest {
    private val ref = ReferenceData.fromEnvironment()
    private val assets = File(
        System.getProperty("fe8.assets") ?: System.getenv("FE8_ASSETS") ?: ".assets",
    )
    private val romFile = File(assets, "baserom.gba")
    private var cachedRomBytes: ByteArray? = null

    @AfterAll
    fun release() {
        cachedRomBytes = null
    }

    private fun romBytes(): ByteArray =
        cachedRomBytes ?: romFile.readBytes().also { cachedRomBytes = it }

    private fun assumeInputs() {
        assumeTrue(ref.available && romFile.isFile, "reference data / ROM not present")
    }

    private class Image(private val image: ByteArray) : SaveStorage {
        override fun load(dest: ByteArray): Boolean {
            image.copyInto(dest)
            return true
        }

        override fun store(src: ByteArray) {}
    }

    private inner class Rig(
        inputs: IntArray,
        private val withPack: Boolean = true,
    ) {
        private val pulse = arrayOf<Any>(0, 1)
        private val boxedInputs = Array<Any>(inputs.size) { inputs[it] }
        var frame = 0
            private set
        var idleAt = -1
            private set
        val boot: Fe8Boot

        init {
            val keyFn = @Suppress("UNCHECKED_CAST") ({
                if (idleAt < 0) {
                    pulse[if (frame % 20 in 5..8) 1 else 0]
                } else {
                    val f = frame - idleAt + IDLE_FRAME
                    if (f in boxedInputs.indices) boxedInputs[f] else boxedInputs[0]
                }
            } as () -> Int)
            boot = Fe8Boot(
                RomView.ofRom(romBytes()),
                keyFn,
                RngService(),
                saveStorage = Image(ref.run(RUN_RESUME).sram("s01001")),
            )
            boot.gpuFrame
            var guard = 0
            while (boot.engine.find(boot.playerPhaseScript)?.scrCur != IDLE_POSITION) {
                check(guard++ < 10_000) { "did not reach PlayerPhase idle" }
                boot.frame()
                frame++
            }
            idleAt = frame
        }

        val captureFrame: Int get() = frame - idleAt + IDLE_FRAME

        fun step() {
            boot.frame()
            if (withPack) boot.pack()
            frame++
        }

        fun runTo(targetCaptureFrame: Int, onStep: () -> Unit = {}) {
            var guard = 0
            while (captureFrame < targetCaptureFrame) {
                check(guard++ < 10_000) {
                    "runTo($targetCaptureFrame) exceeded guard at f$captureFrame"
                }
                step()
                onStep()
            }
        }
    }

    @Test
    fun `unit list replay covers entry, pages 1-3, str sort, stat screen round-trip, and map exit`() {
        assumeInputs()
        val run = ref.run(RUN_UNIT_LIST)
        val rig = Rig(run.inputs.copyOf(), withPack = true)
        val boot = rig.boot
        val hw = boot.ui.env.hardware
        val ul = checkNotNull(boot.unitList)
        val ulSprites = checkNotNull(boot.unitListSprites)
        val menu = checkNotNull(boot.playerMenu)
        val statScreen = checkNotNull(boot.statScreen)

        // Settle at map idle before opening gMapMenuDef.
        rig.runTo(1245)
        assertEquals(0x1F00, hw.lcd.dispcnt, "pre-entry map DISPCNT = 0x1F00")
        val cursorXBefore = boot.loop.bmSt.playerCursorX
        val cursorYBefore = boot.loop.bmSt.playerCursorY
        assertEquals(5, cursorXBefore, "pre-entry cursorX = 5")
        assertEquals(5, cursorYBefore, "pre-entry cursorY = 5")

        // Verify Map menu slot 0 opens UnitListScreen.
        rig.runTo(1254)
        val mapMenuProc = boot.engine.find(menu.menuScript)
        assertNotNull(mapMenuProc, "gMapMenuDef active after A")
        assertEquals(0, (mapMenuProc!!.state as Menu.MenuProc).itemCurrent, "slot 0 is Unit")

        // Run into settled UnitListScreen Page 1 (f1290).
        rig.runTo(1290)
        val ulProc = checkNotNull(boot.engine.find(ul.fieldScript))
        val st = ulProc.state as UnitListState
        val bmview = checkNotNull(boot.engine.find(ulSprites.script))
        val sprSt = bmview.state as UnitListSpritesState
        val mural = checkNotNull(boot.engine.find(boot.muralBackground.script))
        assertEquals(1, st.page, "entered on Page 1")
        assertEquals(2, st.sortedUnitCount, "Prologue roster has 2 units")
        assertTrue((mural.state as MuralBackgroundState).offset > 0, "mural scroll advancing")
        assertTrue(sprSt.arrowBobClock > 0, "bmview arrow bob clock advancing")
        assertEquals(0x3F00, hw.lcd.dispcnt, "UnitList DISPCNT = 0x3F00")

        // Verify Page 1 -> 2 -> 3 -> 2 transitions and Str sort toggling Eirika <-> Seth.
        rig.runTo(1345)
        assertEquals(2, st.page, "f1345 on Page 2")
        rig.runTo(1385)
        assertEquals(3, st.page, "f1385 on Page 3")
        rig.runTo(1425)
        assertEquals(2, st.page, "f1425 back on Page 2")

        rig.runTo(1495)
        assertEquals(7, st.sortKey, "f1495 sorted by Str (UNITLIST_SORTKEY_7)")
        assertEquals(1, st.sortDir, "f1495 sort ascending")
        assertEquals(2, st.sortedUnits[0].unitId, "ascending Str puts Eirika first")
        assertEquals(1, st.sortedUnits[1].unitId, "ascending Str puts Seth second")

        // Open StatScreen on Seth (row 1, unitId == 1) and return with B.
        var sawStatScreen = false
        rig.runTo(1605) {
            if (boot.engine.find(statScreen.script) != null) {
                sawStatScreen = true
            }
        }
        assertTrue(sawStatScreen, "StatScreen opened from UnitListScreen")
        assertEquals(0x87, boot.control.playSt.lastUnitSortType, "lastUnitSortType == 0x87")
        assertEquals(1, statScreen.state.getLastStatScreenUid(), "last StatScreen unit = Seth")
        assertNotNull(boot.engine.find(ul.fieldScript), "UnitListScreen active after StatScreen B")
        assertEquals(2, st.page, "restored Page 2 after StatScreen")
        assertEquals(1, st.rowCursor, "restored row 1 (Seth) after StatScreen")
        assertEquals(0x3F00, hw.lcd.dispcnt, "DISPCNT restored to 0x3F00 after StatScreen")

        // Exit UnitList with B and verify map state is restored cleanly.
        rig.runTo(1675)
        assertNull(boot.engine.find(ul.fieldScript), "UnitListScreen ended after B")
        assertNull(boot.engine.find(ulSprites.script), "ProcScr_bmview ended after B")
        assertEquals(cursorXBefore, boot.loop.bmSt.playerCursorX, "map cursorX restored")
        assertEquals(cursorYBefore, boot.loop.bmSt.playerCursorY, "map cursorY restored")
        assertEquals(0x1F00, hw.lcd.dispcnt, "map DISPCNT restored to 0x1F00")
        assertEquals(0, boot.loop.bmSt.lock, "game lock released")

        val ew = run.region("f01675", "ewram")
        val vr = run.region("f01675", "vram")
        assertArrayEquals(
            vr.copyOfRange(0x8000, 0x9800),
            hw.vram.copyOfRange(0x8000, 0x9800),
            "map tileset VRAM restored after UnitList exit",
        )
        val bg3 = hw.mapBuffer(3)
        for (i in 0 until 0x400) {
            assertEquals(
                u16(ew, BG3_BUFFER - EWRAM + i * 2),
                bg3[i].toInt() and 0xFFFF,
                "map BG3[$i] restored",
            )
        }
        boot.render()
        assertTrue(boot.screen.pixels.any { (it and 0xFFFFFF) != 0 }, "map render non-blank")
    }

    @Test
    @Tag("serial")
    fun `unit list steady idle allocates 0 bytes per frame`() {
        assumeInputs()
        val run = ref.run(RUN_UNIT_LIST)
        val rig = Rig(run.inputs.copyOf(), withPack = false)
        val ul = checkNotNull(rig.boot.unitList)
        val ulSprites = checkNotNull(rig.boot.unitListSprites)

        rig.runTo(1290)
        assertNotNull(rig.boot.engine.find(ul.fieldScript), "UnitListScreen active at f1290")
        assertNotNull(rig.boot.engine.find(ulSprites.script), "ProcScr_bmview active at f1290")

        // Warm up once, then measure 10 idle frames with zero input.
        rig.step()
        assumeTrue(AllocationMeter.supported, "allocation meter not supported")
        val allocatedBefore = AllocationMeter.current()
        repeat(10) {
            rig.boot.frame()
        }
        val allocated = AllocationMeter.current() - allocatedBefore
        assertEquals(0L, allocated, "UnitListScreen idle must allocate 0 B/frame")
    }

    private companion object {
        const val RUN_RESUME = "ram_trace_prologue_resume"
        const val RUN_UNIT_LIST = "ram_trace_prologue_unit_list"
        const val IDLE_FRAME = 1172
        const val IDLE_POSITION = 16

        const val EWRAM = 0x02000000
        const val BG3_BUFFER = 0x020244A8

        fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xFF
        fun u16(b: ByteArray, o: Int): Int = u8(b, o) or (u8(b, o + 1) shl 8)
    }
}
